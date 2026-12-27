#!/usr/bin/env python3
"""Turn the pinned Peanuts Android application into an AAR, without altering its guest
runtime or disabling its packer consistency checks. Reuse the native packer toolchain
from the exact official release; compile the game host, JNI and Android code from source."""
import hashlib, io, pathlib, re, sys, zipfile, xml.etree.ElementTree as ET
root, apk, stage = map(pathlib.Path, sys.argv[1:4])
assert hashlib.sha256(apk.read_bytes()).hexdigest() == "c4155d4eff2910bfb1953eab5c0eb49ae7a78eca31fba0151b5e867199eb64bd"
stage.mkdir(parents=True, exist_ok=True)
with zipfile.ZipFile(apk) as src:
    (stage / "lib").mkdir(exist_ok=True)
    for n in src.namelist():
        if n.startswith("lib/arm64-v8a/") and n.endswith(".so"):
            (stage / "lib" / pathlib.PurePosixPath(n).name).write_bytes(src.read(n))
    with zipfile.ZipFile(io.BytesIO(src.read("assets/pack/python.zip"))) as py:
        py.extractall(stage / "python")
    # The official release already contains its captured Vulkan prewarm keys.
    # Reuse only those runtime metadata assets, checked against the exact source's
    # release manifest. Never silently substitute an empty seed for a supported title.
    seed_dir = stage / "prewarm"
    seed_dir.mkdir(exist_ok=True)
    expected = (root / "release/prewarm-sha256.tsv").read_text().splitlines()
    for line in expected:
        title, digest = line.split("\t")
        assert re.fullmatch(r"[0-9A-F]{16}", title) and re.fullmatch(r"[0-9a-f]{64}", digest)
        data = src.read(f"assets/profiles/{title}.seed")
        assert data and hashlib.sha256(data).hexdigest() == digest, f"Prewarm seed mismatch: {title}"
        (seed_dir / f"{title}.seed").write_bytes(data)
    print(f"Verified {len(expected)} official Vulkan prewarm seeds")
app=root/"app"
gradle=app/"build.gradle"
t=gradle.read_text()
def replace(old,new):
    global t
    if old not in t: raise RuntimeError("Missing expected Gradle line "+old)
    t=t.replace(old,new,1)
replace("id 'com.android.application' version '8.13.2'", "id 'com.android.library' version '8.13.2'")
replace('        applicationId nxApp ? "dev.nxnative.android.$nxAppId" : \'dev.nxnative.android\'', '        buildConfigField "String", "APPLICATION_ID", \'"com.tirso.retrostream.phone.beta"\'')
replace('        versionCode nxVersionCode', '        buildConfigField "int", "VERSION_CODE", "$nxVersionCode"')
replace('        versionName nxVersion', '''        buildConfigField 'String', 'VERSION_NAME', '"'+nxVersion+'"' ''')
t=re.sub(r"(?ms)^    signingConfigs \{.*?^    \}\n","",t)
t=re.sub(r"(?m)^            signingConfig nxRelease.*\n","",t)
t=re.sub(r"(?m)^            debuggable !nxRelease.*\n","",t)
t=t.replace("            minifyEnabled false","            minifyEnabled false")
# Match the stable runtime flags, but this AAR is not a standalone signed APK.
# The enclosing RetroStream APK retains its own signing key and package identity.
# Updater.sources also requires the official application ID; release mode disables
# update.txt overrides, and the workflow continues to disable Nextendo.
replace("if (nxRelease && !(signStore && signAlias && signPass && new File(signStore).isFile()))\n    throw new GradleException('nxRelease needs the release key: NX_SIGN_STORE (an existing keystore), NX_SIGN_ALIAS and NX_SIGN_PASS')", "// RetroStream signs the enclosing APK, not this embedded library.")

gradle.write_text(t)

ns="http://schemas.android.com/apk/res/android"
ET.register_namespace("android",ns)
a=lambda name:"{"+ns+"}"+name
for manifest in (app/"src/main/AndroidManifest.xml",app/"src/ondevice/AndroidManifest.xml"):
    doc=ET.parse(manifest); base=doc.getroot()
    application=base.find("application")
    if manifest.parent.name=="main":
        # Relative Android class names must refer to Peanuts' Java namespace.
        # Single RetroStream launcher, and internal entry points only.
        for k in list(application.attrib):
            application.attrib.pop(k)
        application.set(a("name"),"dev.peanuts.app.NxApp")
        for element in list(application):
            for key in ("name","targetActivity"):
                val=element.get(a(key),"")
                if val.startswith("."):element.set(a(key),"dev.peanuts.app"+val)
            if element.tag=="activity-alias":
                # Retain only the previous internal class names for existing shortcuts.
                # No second launcher or externally reachable activity.
                if element.get(a("name")) not in ("dev.nxnative.android.MainActivity", "dev.nxnative.android.FrontendLaunch"):
                    application.remove(element);continue
                element.set(a("exported"),"false")
                for item in list(element.findall("intent-filter")):element.remove(item)
                continue
            if element.tag=="activity":
                element.set(a("exported"),"false")
                for item in list(element.findall("intent-filter")):element.remove(item)
        # Management tools are pushed onto the existing RetroStream navigation stack.
        # The native game host retains one isolated task for display routing and single-instance safety,
        # but never presents a second app card in Android Recents.
        for element in application.findall("activity"):
            if element.get(a("name"))=="dev.peanuts.app.MainActivity":
                element.set(a("taskAffinity"),"com.tirso.retrostream.phone.beta.library")
                element.set(a("launchMode"),"singleTop")
                element.set(a("label"),"RetroStream")
            elif element.get(a("name"))=="dev.peanuts.app.GameActivity":
                element.set(a("label"),"RetroStream")
                element.set(a("taskAffinity"),"com.tirso.retrostream.phone.beta.switch_game")
                element.set(a("excludeFromRecents"),"true")
                element.set(a("theme"),"@style/Theme.RsSwitchGame")
            elif element.get(a("name"))=="dev.peanuts.ui.ClearDataPage":
                element.set(a("label"),"RetroStream Switch storage")
            elif element.get(a("name"))=="dev.peanuts.mii.MiiActivity":
                element.set(a("label"),"Miis")
    else:
        for element in application:
            val=element.get(a("name"),"")
            if val.startswith("."):element.set(a("name"),"dev.peanuts.app"+val)
    doc.write(manifest,encoding="utf-8",xml_declaration=True)

# libadrenotools hook filenames conflict with RetroStream's existing cores. Keep the
# upstream targets but consistently rename the filenames where the loader requests them.
for directory in (root/"app",root/"engine",root/"third_party/libadrenotools"):
    for p in directory.rglob("*"):
        if not p.is_file() or p.suffix not in (".java",".c",".cc",".cpp",".h",".hpp",".kt",".S"):continue
        try:s=p.read_text()
        except UnicodeError:continue
        new=s.replace("libhook_impl.so","libpn_hook_impl.so").replace("libmain_hook.so","libpn_main_hook.so")
        new=new.replace('"hook_impl"','"pn_hook_impl"').replace('"main_hook"','"pn_main_hook"')
        if new!=s:p.write_text(new)
with (app/"src/main/cpp/CMakeLists.txt").open("a") as out:
    out.write("\nset_target_properties(hook_impl PROPERTIES OUTPUT_NAME pn_hook_impl)\nset_target_properties(main_hook PROPERTIES OUTPUT_NAME pn_main_hook)\n")

# Upstream lifecycle callbacks should never alter RetroStream's own UI windows.
p=app/"src/main/java/dev/peanuts/ui/SystemBars.java"
s=p.read_text()
s=s.replace("watch(a.getWindow());", 'if (a.getClass().getName().startsWith("dev.")) watch(a.getWindow());')
p.write_text(s)
print("Pinned Peanuts module prepared; official native packer checks remain enabled")

# Wire the shared-folder migration wizard into the embedded library only.
here=pathlib.Path(__file__).resolve().parent
for filename, package in (("RetroMigration.java", "dev/peanuts/ui"), ("RetroMigrationBridge.java", "dev/peanuts/app")):
    (app/"src/main/java"/package/filename).write_text((here/filename).read_text())
def inject(path, old, new):
    p=app/"src/main/java"/path
    t=p.read_text()
    assert t.count(old)==1, (path,old)
    p.write_text(t.replace(old,new,1))
inject("dev/peanuts/app/MainActivity.java", "private void fromIntent(Intent i) {", """private void fromIntent(Intent i) {
        if(i!=null && i.getBooleanExtra("retrostream_library",false)){
            i.removeExtra("retrostream_library");
            retroStreamDirect=false;
            page(false);
            return;
        }
        if(i!=null && i.hasExtra("retrostream_game")){
            String id=i.getStringExtra("retrostream_game");
            i.removeExtra("retrostream_game");
            for(Game g:Game.load(this))if(g.titleId.equalsIgnoreCase(id)){
                retroStreamDirect=true;
                gameSettings(g);
                if(i.getBooleanExtra("retrostream_driver",false))dev.peanuts.ui.DriverActivity.openForGame(this,g.titleId,g.name);
                return;
            }
            error("That Switch game is not available. Import or prepare it from the Switch library.");
            return;
        }
        if(i!=null && i.getBooleanExtra("retrostream_settings",false)){
            i.removeExtra("retrostream_settings");
            retroStreamDirect=true;
            page(true);
            String section=i.getStringExtra("retrostream_section");
            if(section!=null)getWindow().getDecorView().post(()->dev.peanuts.ui.SettingsPage.go(this,section));
            return;
        }
        if(i!=null && i.getBooleanExtra("retrostream_kits",false)){
            i.removeExtra("retrostream_kits");
            retroStreamDirect=true;
            page(true);
            getWindow().getDecorView().post(()->dev.peanuts.ui.KitsPage.open(this,false));
            return;
        }
        if(i!=null && i.getBooleanExtra("retrostream_add",false)){
            i.removeExtra("retrostream_add");
            retroStreamDirect=true;
            if(!onHome()) page(false);
            getWindow().getDecorView().post(this::addGame);
            return;
        }
        if(i!=null && i.getBooleanExtra("retrostream_builds",false)){
            i.removeExtra("retrostream_builds");
            retroStreamDirect=true;
            getIntent().putExtra("rs_builds_direct",true);
            dev.peanuts.ui.BuildsPage.open(this,null);
            return;
        }
        if(i!=null && i.getBooleanExtra("retrostream_migrate",false)){
            i.removeExtra("retrostream_migrate");
            retroStreamDirect=true;
            if(!onHome()) page(false);
            getWindow().getDecorView().post(()->dev.peanuts.ui.RetroMigration.open(this));
            return;
        }""")
inject("dev/peanuts/ui/KitsPage.java", "    static void open(Activity a, boolean companions) {", "    public static void open(Activity a, boolean companions) {")
inject("dev/peanuts/ui/LibrarySettings.java", "public static boolean result(Activity a, int request, int result, Intent data) {", """public static boolean result(Activity a, int request, int result, Intent data) {
        if (RetroMigration.result(a, request, result, data)) return true;""")

# RetroStream beta's original interface skin. Preserve protocols, copyright and licenses.
import shutil
res = app / "src/main/res"
brand = res / "drawable-nodpi/rs_switch_brand.png"
brand.parent.mkdir(parents=True, exist_ok=True)
shutil.copyfile(here.parents[1] / "app/src/main/res/drawable-nodpi/app_icon.png", brand)
bitmap = '<bitmap xmlns:android="http://schemas.android.com/apk/res/android" android:src="@drawable/rs_switch_brand" android:gravity="fill" />\n'
for name in ("ic_banana.xml", "ic_banana_happy.xml", "ic_banana_happy_mono.xml", "ic_banana_mono.xml", "ic_launcher_badge.xml", "ic_launcher_badge_mono.xml"):
    path=res/"drawable"/name
    if path.is_file(): path.write_text(bitmap)
for path in (res/"drawable").glob("pn_icon_*.xml"): path.write_text(bitmap)
for name in ("ic_launcher_badge.xml", "ic_launcher_badge_mono.xml"):
    path=app/"src/peanuts/res/drawable"/name
    if path.is_file(): path.write_text(bitmap)
palette = {"pnBg":"#FF0D1017","pnCard":"#FF171C27","pnCardStroke":"#FF293346","pnTint":"#FF263753",
           "pnBanana":"#FF5084EF","pnBananaDeep":"#FF3767D0","pnOnBanana":"#FFFFFFFF","pnText":"#FFF3F5F9",
           "pnText2":"#FFB1BCD0","pnAccent":"#FF7CA7FF","pnLeaf":"#FF53D69B","pnOnLeaf":"#FF10251D",
           "pnDanger":"#FFFF7C8A","pnDangerTint":"#FF38212A","pnWarnTint":"#FF383025"}
theme=res/"values/peanuts_themes.xml"
tree=ET.parse(theme)
black=next(e for e in tree.getroot().findall("style") if e.get("name")=="PeanutsColors.Black")
for item in black.findall("item"):
    if item.get("name") in palette:item.text=palette[item.get("name")]
tree.write(theme,encoding="utf-8",xml_declaration=True)
inject("dev/peanuts/PeanutsPrefs.java", 'getString("theme", "classic")', 'getString("theme", "black")')
inject("dev/peanuts/ui/Themes.java", 'case BLACK: return "Black";', 'case BLACK: return "RetroStream";')
inject("dev/peanuts/ui/Themes.java", 'case GAMEART: return "GameArt";', 'case BLACK: return "Black";\n            case GAMEART: return "GameArt";')
inject("dev/peanuts/ui/Themes.java", 'return CLASSIC.equals(k) ? 0 : id(c, "pn_icon_" + k, "drawable");', 'return id(c, "rs_switch_brand", "drawable");')
inject("dev/peanuts/ui/Themes.java", 'case BLACK: return "True black, and nothing moves.";', 'case BLACK: return "RetroStream dark. Still background with blue controls.";')
inject("dev/peanuts/app/MainActivity.java", 'private boolean onHome() {', 'private boolean retroStreamDirect;\n    private boolean onHome() {')
inject("dev/peanuts/app/MainActivity.java", 'else if (settingsPage || settingsGame != null) page(false);', 'else if (settingsPage || settingsGame != null) { if(retroStreamDirect)finish(); else page(false); }')
inject("dev/peanuts/app/MainActivity.java", 'this::gameSettingsAgain, () -> page(false)', 'this::gameSettingsAgain, () -> { if(retroStreamDirect)finish(); else page(false); }')
inject("dev/peanuts/app/MainActivity.java", 'Ui.back(this, v -> page(false)), "Settings", null', 'Ui.back(this, v -> { if(retroStreamDirect)finish(); else page(false); }), "Switch settings", null')
inject("dev/peanuts/app/MainActivity.java", 'Ui.badge(this, 44), "Peanuts Native"', 'Ui.badge(this, 44), "Nintendo Switch"')
inject("dev/peanuts/app/MainActivity.java", 'updateRow.value("Peanuts Native " + Updater.version(this)', 'updateRow.value("Integrated Switch runtime " + Updater.version(this)')
inject("dev/peanuts/ui/SettingsPage.java", 'PUi.text(a, "Peanuts Native", 20', 'PUi.text(a, "RetroStream", 20')
inject("dev/peanuts/ui/SettingsPage.java", '", Peanuts Native. " + line.getText()', '", RetroStream. " + line.getText()')
# The credits and licenses tabs still identify Peanuts Native and upstream authors.
inject("dev/peanuts/ui/AboutPage.java", 'PUi.text(a, "Peanuts Native", 24', 'PUi.text(a, "RetroStream · Switch", 24')
# Direct launch keeps pack, shader and mod validation. Present the driver choice here,
# rather than redirecting into a second launcher simply because the system driver is selected.
inject("dev/peanuts/app/FrontendLaunch.java",
       'if (GpuDriver.launchesSystem(this, g.titleId)) { home(new File(g.gameDir)); return; }',
       '''if (GpuDriver.launchesSystem(this, g.titleId) && !getIntent().getBooleanExtra("rs_driver_confirmed", false)) {
            new dev.peanuts.ui.Sheet(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("RetroStream · GPU driver")
                .setMessage("This game uses the system GPU driver. If your device supports a custom driver, Turnip may improve compatibility.")
                .setPositiveButton("Play", (d,w)->{getIntent().putExtra("rs_driver_confirmed",true); play(g);})
                .setNeutralButton("Choose driver", (d,w)->{
                    Intent h=new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
                        .putExtra("retrostream_game",g.titleId).putExtra("retrostream_driver",true);
                    startActivity(h); finish();
                }).setNegativeButton("Cancel",(d,w)->finish()).setOnCancelListener(d->finish()).show();
            return;
        }''')
print("RetroStream Switch skin and direct navigation prepared")

# Keep the Android launch transition from looking like a second application.
# The separate :game process is intentional: the engine exits that process when
# a title stops, and its singleTask game window must work independently on HDMI.
theme_dir=app/"src/main/res/values"
(theme_dir/"rs_switch_window.xml").write_text("""<resources>
  <style name="Theme.RsSwitchGame" parent="@android:style/Theme.DeviceDefault.NoActionBar.Fullscreen">
    <item name="android:windowBackground">#FF0D1017</item>
    <item name="android:windowDisablePreview">true</item>
    <item name="android:windowAnimationStyle">@null</item>
  </style>
</resources>
""")
inject("dev/peanuts/app/MainActivity.java", 'if (saved != null) settingsPage = saved.getBoolean("settings");', 'if (saved != null) { settingsPage = saved.getBoolean("settings"); retroStreamDirect=saved.getBoolean("rs_direct"); }')
inject("dev/peanuts/app/MainActivity.java", 'out.putBoolean("settings", settingsPage);', 'out.putBoolean("settings", settingsPage); out.putBoolean("rs_direct",retroStreamDirect);')
inject("dev/peanuts/app/MainActivity.java", 'super.onNewIntent(i);', 'super.onNewIntent(i); setIntent(i);')
inject("dev/peanuts/app/MainActivity.java", 'else if (!backFromPad) super.onBackPressed();', 'else if(retroStreamDirect) finish(); else if (!backFromPad) super.onBackPressed();')
# A game that needs shaders/repair opens its own settings and runs the original
# validation flow there, instead of dumping the player into the other library.
inject("dev/peanuts/app/FrontendLaunch.java",
       'Intent h = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);\n        if (game != null) h.putExtra("frontend_game", game.getPath());',
       '''Intent h = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION);
        if (game != null) h.putExtra("frontend_game", game.getPath()).putExtra("retrostream_fallback",true);
        else h.putExtra("retrostream_settings",true).putExtra("retrostream_section","Game folder");''')
inject("dev/peanuts/app/MainActivity.java", 'if (fg != null) { fromFrontend(new File(fg)); return; }',
       'if (fg != null) { retroStreamDirect=i.getBooleanExtra("retrostream_fallback",false); fromFrontend(new File(fg)); return; }')
inject("dev/peanuts/app/MainActivity.java", 'for (Game g : games) if (GameList.samePath(g.gameDir, game.getPath())) { launch(g); return; }',
       'for (Game g : games) if (GameList.samePath(g.gameDir, game.getPath())) { if(retroStreamDirect) gameSettings(g); launch(g); return; }')
inject("dev/peanuts/app/FrontendLaunch.java",
       'Intent play = new Intent(this, GameActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)',
       'Intent play = new Intent(this, GameActivity.class).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)')
# The game's task is distinct when necessary; the profile picker and management pages
# stay with the caller. No duplicate launcher task or animation is needed.
inject("dev/peanuts/app/FrontendLaunch.java",
       'dev.peanuts.screens.Screens.startGame(this, play);',
       'dev.peanuts.screens.Screens.startGame(this, play); overridePendingTransition(0,0);')
inject("dev/peanuts/app/MainActivity.java",
       'dev.peanuts.screens.Screens.startGame(this, intent);',
       '''if(retroStreamDirect) intent.putExtra("frontend",true).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION);
        dev.peanuts.screens.Screens.startGame(this, intent);
        if(retroStreamDirect) { finish(); overridePendingTransition(0,0); }''')
inject("dev/peanuts/app/GameActivity.java",
       'void backToFrontend() { if (getIntent().getBooleanExtra("frontend", false)) moveTaskToBack(true); }',
       '''void backToFrontend() {
        if (getIntent().getBooleanExtra("frontend", false)) {
            if(isTaskRoot()) finishAndRemoveTask(); else finish();
            overridePendingTransition(0,0);
        }
    }''')
# The dedicated Builds tool goes back to RetroStream, not to the engine's library.
inject("dev/peanuts/ui/BuildsPage.java",
       'observer = null;\n        dev.peanuts.app.GamePagePort.showHome(a);',
       'observer = null;\n        if(a.getIntent().getBooleanExtra("rs_builds_direct",false)) { a.finish(); a.overridePendingTransition(0,0); } else dev.peanuts.app.GamePagePort.showHome(a);')
# A plain, artwork-led startup and shader screen, with no mascot animation.
# Retain all progress, abort, crash-log and play-anyway controls.
for path,act,size in (("dev/peanuts/ui/StartCover.java","act","COVER_DP"),("dev/peanuts/ui/PrepareCover.java","a","176")):
    inject(path, f'int side = PUi.dp({act}, {size}), nut = PUi.dp({act}, icon != null ? 104 : 140), out = PUi.dp({act}, 44);',
           f'int side = PUi.dp({act}, {size}), nut = PUi.dp({act}, icon != null ? 0 : 112), out = 0;')
    inject(path, 'PUi.dp('+act+', 420), -2);', 'Math.min(PUi.dp('+act+', 420), '+act+'.getResources().getDisplayMetrics().widthPixels-PUi.dp('+act+', 48)), -2);') if path.endswith("PrepareCover.java") else None
# Both decorations become a static fallback logo if the game has no artwork.
for path,cls in (("dev/peanuts/ui/StartCover.java","Shell"),("dev/peanuts/ui/PrepareCover.java","Peanut")):
    f=app/"src/main/java"/path
    code=f.read_text()
    begin=code.index("private static final class "+cls+" extends View")
    marker="        @Override protected void onDraw(Canvas c) {"
    start=code.index(marker,begin)
    end=code.index("\n        }",start)+len("\n        }")
    code=code[:start]+'''        @Override protected void onDraw(Canvas c) {
            if(getWidth()<=0 || getHeight()<=0)return;
            android.graphics.drawable.Drawable mark=getContext().getDrawable(R.drawable.rs_switch_brand);
            if(mark==null)return;
            int inset=Math.min(getWidth(),getHeight())/8;
            mark.setBounds(inset,inset,getWidth()-inset,getHeight()-inset);
            mark.draw(c);
        }'''+code[end:]
    # The artwork is enough, and the static logo is only a fallback.
    code=code.replace('peanut.setElevation(PUi.dp('+("act" if cls=="Shell" else "a")+', 10));','peanut.setElevation(0);')
    f.write_text(code)
inject("dev/peanuts/ui/StartCover.java", '        } else title = null;\n        setContentDescription',
       '''        } else title = null;
        TextView status=PUi.text(act, "es".equals(act.getSharedPreferences("language",0).getString("lang",java.util.Locale.getDefault().getLanguage())) ? "Iniciando juego…" : "Starting game…", 15, R.color.pn_text_2, 500);
        status.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams sp=new LinearLayout.LayoutParams(-2,-2);
        sp.topMargin=PUi.dp(act,16);
        col.addView(status,sp);
        setContentDescription''')
# Align fixed quick-menu colors and icon accents with the same blue RetroStream palette.
look=app/"src/main/java/dev/peanuts/ingame/Look.java"
t=look.read_text()
for old,new in {"0xF5202124":"0xF5171C27","0xFF2D2E31":"0xFF263753","0xFF3A3B3E":"0xFF293346","0xFFE8EAED":"0xFFF3F5F9","0xFFB0B3B8":"0xFFB1BCD0","0xFFFFD54F":"0xFF7CA7FF","0xFF2A1D0C":"0xFF101725","0xFF151618":"0xFF0D1017","0xFF2A2B2E":"0xFF293346","0xFF4A3920":"0xFF263753","0xFFCDB48C":"0xFFB1BCD0","0x26FFD54F":"0x267CA7FF"}.items():t=t.replace(old,new)
look.write_text(t)
ingame=res/"values/peanuts_ingame.xml"
t=ingame.read_text()
for old,new in {"#FFD9B45A":"#FF7CA7FF","#FFFFF1D2":"#FFF3F5F9","#FFFFD54F":"#FF7CA7FF"}.items():t=t.replace(old,new)
ingame.write_text(t)
# Preserve the internal tab identifier for all existing quick-menu routing, change only its visible title.
inject("dev/peanuts/ingame/Rail.java", 'return "General".equals(tab) ? "Menu settings" : tab;', 'return "General".equals(tab) ? "Menu settings" : "Peanuts".equals(tab) ? "Session" : tab;')
inject("dev/peanuts/app/InGamePanel.java", 'new GameMenu.Item("stop", "Stop the game", false,', 'new GameMenu.Item("stop", "Return to library", false,')
print("Unified Switch navigation, startup artwork, and game menu prepared")

# The original menu killed the process immediately, before onStop could drain
# the host and synchronously save its Vulkan pipeline cache. Reuse the upstream
# lifecycle transition (dm_gfx_suspend -> mtl_drain -> vka_pso_save(1)), not an
# arbitrary delay. A game already suspended has already completed the drain.
inject("dev/peanuts/app/GameActivity.java", "    /** A game a frontend started (FrontendLaunch):",
       """    void flushShaderCacheBeforeExit() {
        if (!started) return;
        Native.note("RetroStream: draining host and persisting pipeline cache before exit");
        Native.lifecycle(1);
        Native.note("RetroStream: host suspended; pipeline cache flush finished");
    }

    /** A game a frontend started (FrontendLaunch):""")
inject("dev/peanuts/app/InGamePanel.java", '            Native.note("stopped by the user");',
       '''            if (a instanceof GameActivity) ((GameActivity) a).flushShaderCacheBeforeExit();
            Native.note("stopped by the user");''')
print("Cache-safe Return to library prepared")

# Optional per-title performance profiles. Capture/builds always use the original
# engine settings; we never rewrite existing preferences, caches or game data.
for filename in ("RetroPerformance.java", "RetroPerformancePolicy.java"):
    (app/"src/main/java/dev/peanuts/app"/filename).write_text((here/filename).read_text())
inject("dev/peanuts/app/GameActivity.java",
       '        ResScale.env(this, id, env);',
       '        if (dev.peanuts.build.ShaderCapture.active(this)) ResScale.env(this, id, env); else RetroPerformance.scaleEnv(this, id, env);')
inject("dev/peanuts/app/GameSettings.java",
       '        if (perf) Ui.add(content, Ui.statusChip(a, chipText(a, id)), 12, Ui.wrap());',
       '''        if (perf) {
            Ui.add(content, Ui.statusChip(a, chipText(a, id)), 12, Ui.wrap());
            LinearLayout optimization = Ui.add(content, Ui.listCard(a), 12);
            optimization.addView(new Ui.Setting(a, "⚡", "Performance profile", v -> RetroPerformance.picker(a, id, g.name, again))
                    .value(RetroPerformance.label(a,id)).note("Optional render limit or device recommendation; next startup only. No automatic driver or FPS changes.").chevron(a).view);
            optimization.addView(new Ui.Setting(a, "💾", "Shader cache", v -> RetroPerformance.showCache(a,id,g.name))
                    .note("View saved pipeline cache size and prewarm data.").chevron(a).view);
        }''')
# Read-only inspection also works from the game process. Editing profiles is
# deliberately done from the library process to avoid cross-process preference
# races; the game's next process sees the committed value.
inject("dev/peanuts/app/InGamePanel.java",
       '        rows.add(new GameMenu.Item("log", "Share log", false, () -> {',
       '''        rows.add(new GameMenu.Item("log", "Shader cache", true, () -> menu.close(() -> RetroPerformance.showCache(a,id,name))));
        rows.add(new GameMenu.Item("log", "Share log", false, () -> {''')
print("RetroStream performance profiles and read-only cache inspection prepared")

inject("dev/peanuts/app/GameActivity.java",
       '            Native.note(gpuNote + " (picked in the launcher; a DM_VK_DRIVER line in env.txt wins, the host\'s [vk] driver line says which ran)");',
       '''            Native.note(gpuNote + " (picked in the launcher; a DM_VK_DRIVER line in env.txt wins, the host's [vk] driver line says which ran)");
            if (!dev.peanuts.build.ShaderCapture.active(this)) Native.note("RetroStream performance profile: " + RetroPerformance.label(this,id) + " (optional render scale ceiling; user env overrides take precedence)");''')


# Beta dock: preserve the actual RetroStream presentation display through the
# frontend validation / user picker / fallback and keep the native game's activity
# on the phone. A Samsung mirror-only HDMI display may refuse an activity launch
# even when it accepts a Presentation.
(app/"src/main/java/dev/peanuts/app/RetroDock.java").write_text((here/"RetroDock.java").read_text())
inject("dev/peanuts/app/FrontendLaunch.java",
       '        dev.peanuts.screens.Screens.startGame(this, play); overridePendingTransition(0,0);',
       '''        if(getIntent().hasExtra("rs_dock_display")) play.putExtra("rs_dock_display",getIntent().getIntExtra("rs_dock_display",-1)).putExtra("console","SWITCH");
        dev.peanuts.screens.Screens.startGame(this, play); overridePendingTransition(0,0);''')
inject("dev/peanuts/app/FrontendLaunch.java",
       '        if (game != null) h.putExtra("frontend_game", game.getPath()).putExtra("retrostream_fallback",true);',
       '''        if(getIntent().hasExtra("rs_dock_display")) h.putExtra("rs_dock_display",getIntent().getIntExtra("rs_dock_display",-1));
        if (game != null) h.putExtra("frontend_game", game.getPath()).putExtra("retrostream_fallback",true);''')
inject("dev/peanuts/app/MainActivity.java",
       '        if(retroStreamDirect) intent.putExtra("frontend",true).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION);',
       '''        if(retroStreamDirect) {
            intent.putExtra("frontend",true).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION);
            if(getIntent().hasExtra("rs_dock_display")) intent.putExtra("rs_dock_display",getIntent().getIntExtra("rs_dock_display",-1)).putExtra("console","SWITCH");
        }''')
inject("dev/peanuts/screens/Screens.java",
       '        int own = displayOf(launcher);',
       '''        if(intent.hasExtra("rs_dock_display")) {
            GameReturn.startedOn(launcher, Display.INVALID_DISPLAY);
            launcher.startActivity(new Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return;
        }
        int own = displayOf(launcher);''')
# Keep the required pack upgrade and session start clock. The embedded dock
# presentation owns HDMI; no second companion or automatic display move can
# compete for that window in this launch. Normal handheld starts are untouched.
inject("dev/peanuts/companion/Companion.java",
       '        startedAt = android.os.SystemClock.elapsedRealtime();',
       '''        startedAt = android.os.SystemClock.elapsedRealtime();
        if(game.getIntent().hasExtra("rs_dock_display")) { stopped=true; return; }''')
inject("dev/peanuts/companion/Companion.java",
       '    public static boolean inMenu(Activity game) {',
       '''    public static boolean inMenu(Activity game) {
        if(game.getIntent().hasExtra("rs_dock_display")) return false;''')
inject("dev/peanuts/app/GameActivity.java",
       '    private SurfaceView gameSurface;',
       '    private RetroDock rsDock;\n    private boolean rsResumeAfterDock;\n    private int rsDockHandoff;\n    private SurfaceView gameSurface;')
inject("dev/peanuts/app/GameActivity.java",
       '        dev.peanuts.companion.CompanionBeside.attach(this, root, surface, controls);',
       '        if(!getIntent().hasExtra("rs_dock_display")) dev.peanuts.companion.CompanionBeside.attach(this, root, surface, controls);')
inject("dev/peanuts/app/GameActivity.java",
       '        setContentView(root);\n        dev.peanuts.screens.TvPicture.fit(this);',
       '''        if(getIntent().hasExtra("rs_dock_display") && !dev.peanuts.build.ShaderCapture.active(this))
            rsDock=new RetroDock(this,root,surface);
        if(rsDock==null || !rsDock.initial()) { if(root.getParent()==null) setContentView(root); }
        if(rsDock==null || !rsDock.active()) dev.peanuts.screens.TvPicture.fit(this);''')
inject("dev/peanuts/app/GameActivity.java",
       '        dev.peanuts.companion.Companion.env(this, id, env);',
       '''        if(rsDock!=null) env.add("PN_COMPANION=off"); else dev.peanuts.companion.Companion.env(this, id, env);''')
inject("dev/peanuts/app/GameActivity.java",
       '        super.onStart();\n        if (!started) return;',
       '''        super.onStart();
        if(rsDock!=null) rsDock.resume();
        if (!started) return;''')
inject("dev/peanuts/app/GameActivity.java",
       '        super.onResume();\n        resumedNow = true;',
       '''        super.onResume();
        resumedNow = true;
        if(rsDock!=null) { if(rsDock.pending()) restoreHdmi(); rsDock.resume(); }''')
inject("dev/peanuts/app/GameActivity.java",
       '        super.onStop();\n    }\n    @Override public void onConfigurationChanged',
       '''        if(rsDock!=null) rsDock.stop();
        super.onStop();
    }
    @Override public void onConfigurationChanged''')
# The native host is still on the phone. While its content is presented on HDMI,
# the phone orientation belongs exclusively to RetroStream's dashboard.
inject("dev/peanuts/app/GameActivity.java",
       '    private void fitOrientation() {',
       '''    private void fitOrientation() {
        if(rsDock!=null && rsDock.active()) return;''')
inject("dev/peanuts/app/GameActivity.java",
       '            android.graphics.Rect b = getWindowManager().getCurrentWindowMetrics().getBounds();\n            String shape = ScreenShape.ratio(b.width(), b.height(), orientationFixed());',
       '''            android.graphics.Rect b = rsDock==null ? null : rsDock.pictureBounds();
            boolean hdmiShape = b!=null;
            if(b==null) b = getWindowManager().getCurrentWindowMetrics().getBounds();
            String shape = ScreenShape.ratio(b.width(), b.height(), !hdmiShape && orientationFixed());''')
inject("dev/peanuts/app/GameActivity.java",
       '        dev.peanuts.screens.TvPicture.fit(this);   // the game moved to a TV or back to the device\'s screen (#358)',
       '''        if(rsDock!=null && rsDock.active()) rsDock.rotate(); else dev.peanuts.screens.TvPicture.fit(this);''')
inject("dev/peanuts/app/GameActivity.java",
       '        super.onDestroy();\n    }\n\n    /** Play on another game',
       '''        if(rsDock!=null) rsDock.release();
        super.onDestroy();
    }

    /** Play on another game''')
inject("dev/peanuts/app/GameActivity.java",
       '        if (want == null || want.equals(have)) return;',
       '''        if (want == null || want.equals(have)) {
            if(rsDock!=null && i.hasExtra("rs_dock_display")) rsDock.request(i.getIntExtra("rs_dock_display",-1));
            return;
        }''')
inject("dev/peanuts/app/GameActivity.java",
       '    /** The in-game panel\'s Pause */',
       '''    void restoreHdmi() {
        if(rsDock==null) return;
        if(rsDock.active()) { rsDock.send(); rsDock.resume(); return; }
        if(dev.peanuts.local.LocalStart.active()) {
            android.widget.Toast.makeText(this,"HDMI output cannot move during a local multiplayer session.",android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        if(started) { releaseGameInput(); pause(); }
        rsDock.send();
    }

    /**
     * Reconnect the existing game surface, not the game process. The engine's
     * pause/resume lifecycle protects a running guest while the window moves.
     * A game already paused remains paused; automatic resume requires a
     * valid newly attached surface on the intended display.
     */
    boolean restoreHdmiAutomatically() {
        if(rsDock==null || isFinishing() || isDestroyed() || !resumedNow || !started) return false;
        if(rsDock.active()) return true;
        if(dev.peanuts.local.LocalStart.active() || controls.editing() || prewarmCover!=null) return false;
        releaseGameInput();
        boolean wasRunning=!paused || rsResumeAfterDock;
        pause();
        int handoff=++rsDockHandoff;
        rsResumeAfterDock=wasRunning;
        boolean moved=rsDock.send(false);
        if(wasRunning) ui.postDelayed(() -> {
            if(rsDockHandoff==handoff) rsResumeAfterDock=false;
        },4000); // if the surface never arrives, leave normal A/Start-to-resume
        return moved;
    }

    private void rsDockSurfaceReady(SurfaceHolder h) {
        if(!rsResumeAfterDock) return;
        int handoff=rsDockHandoff;
        ui.post(() -> {
            if(handoff!=rsDockHandoff || !rsResumeAfterDock || !resumedNow || !started
                    || isFinishing() || isDestroyed() || !h.getSurface().isValid()) return;
            android.view.Display actual=gameSurface.getDisplay();
            android.view.Display phone=getDisplay();
            int expected=rsDock.active()?rsDock.displayId():(phone==null?android.view.Display.DEFAULT_DISPLAY:phone.getDisplayId());
            if(actual==null || actual.getDisplayId()!=expected) return;
            rsResumeAfterDock=false;
            if(paused) unpause();
        });
    }

    /** The in-game panel's Pause */''')
# New SurfaceHolder callbacks run only after the original native callback.
inject("dev/peanuts/app/GameActivity.java",
       '    @Override public void surfaceCreated(SurfaceHolder h) { Native.setSurface(h.getSurface()); }',
       '    @Override public void surfaceCreated(SurfaceHolder h) { Native.setSurface(h.getSurface()); rsDockSurfaceReady(h); }')
inject("dev/peanuts/app/GameActivity.java",
       '    @Override public void surfaceChanged(SurfaceHolder h, int format, int w, int ht) { Native.setSurface(h.getSurface()); }',
       '    @Override public void surfaceChanged(SurfaceHolder h, int format, int w, int ht) { Native.setSurface(h.getSurface()); rsDockSurfaceReady(h); }')
inject("dev/peanuts/app/GameActivity.java",
       '    private void unpause() {\n        if (!paused) return;',
       '    private void unpause() {\n        rsResumeAfterDock=false;\n        if (!paused) return;')
inject("dev/peanuts/app/GameActivity.java",
       '        resumedNow = false;\n        if (usbPads != null)',
       '        resumedNow = false;\n        rsResumeAfterDock=false;\n        if (usbPads != null)')
inject("dev/peanuts/app/InGamePanel.java",
       '        rows.add(new GameMenu.Item("play", "Back to the game", false, () -> menu.close(null)));',
       '''        rows.add(new GameMenu.Item("play", "Back to the game", false, () -> menu.close(null)));
        if(a instanceof GameActivity && a.getIntent().hasExtra("rs_dock_display"))
            rows.add(new GameMenu.Item("display", "Restore HDMI output", false, () -> menu.close(() -> ((GameActivity)a).restoreHdmi())));''')
print("Embedded Switch independent HDMI presentation and reconnect controls prepared")

