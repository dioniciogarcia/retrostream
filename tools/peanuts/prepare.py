#!/usr/bin/env python3
"""Turn the pinned Peanuts Android application into an AAR, without altering its guest
runtime or disabling its packer consistency checks. Reuse the native packer toolchain
from the exact official release; compile the game host, JNI and Android code from source."""
import hashlib, io, pathlib, re, sys, zipfile, xml.etree.ElementTree as ET
root, apk, stage = map(pathlib.Path, sys.argv[1:4])
assert hashlib.sha256(apk.read_bytes()).hexdigest() == "b7d182697136782c591feb3d60549852894e720fc859a2019f5be028411d6300"
stage.mkdir(parents=True, exist_ok=True)
with zipfile.ZipFile(apk) as src:
    (stage / "lib").mkdir(exist_ok=True)
    for n in src.namelist():
        if n.startswith("lib/arm64-v8a/") and n.endswith(".so"):
            (stage / "lib" / pathlib.PurePosixPath(n).name).write_bytes(src.read(n))
    with zipfile.ZipFile(io.BytesIO(src.read("assets/pack/python.zip"))) as py:
        py.extractall(stage / "python")
app=root/"android/app"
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
# use the upstream generic host; disable self-updates via nxRelease=false, no Nextendo identity.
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
        application.set(a("name"),"dev.nxnative.android.NxApp")
        for element in list(application):
            for key in ("name","targetActivity"):
                val=element.get(a(key),"")
                if val.startswith("."):element.set(a(key),"dev.nxnative.android"+val)
            if element.tag=="activity-alias":
                # Same-app launches explicitly target FrontendLaunch.
                application.remove(element);continue
            if element.tag=="activity":
                element.set(a("exported"),"false")
                for item in list(element.findall("intent-filter")):element.remove(item)
        # Explicit same-package entry point keeps the Peanuts home in its own task.
        for element in application.findall("activity"):
            if element.get(a("name"))=="dev.nxnative.android.MainActivity":
                element.set(a("taskAffinity"),"com.tirso.retrostream.phone.beta.switch")
                element.set(a("excludeFromRecents"),"true")
                element.set(a("label"),"RetroStream · Switch")
            elif element.get(a("name"))=="dev.nxnative.android.GameActivity":
                element.set(a("label"),"RetroStream")
    else:
        for element in application:
            val=element.get(a("name"),"")
            if val.startswith("."):element.set(a("name"),"dev.nxnative.android"+val)
    doc.write(manifest,encoding="utf-8",xml_declaration=True)

# libadrenotools hook filenames conflict with RetroStream's existing cores. Keep the
# upstream targets but consistently rename the filenames where the loader requests them.
for directory in (root/"android",root/"dm"):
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
for filename, package in (("RetroMigration.java", "dev/peanuts/ui"), ("RetroMigrationBridge.java", "dev/nxnative/android")):
    (app/"src/main/java"/package/filename).write_text((here/filename).read_text())
def inject(path, old, new):
    p=app/"src/main/java"/path
    t=p.read_text()
    assert t.count(old)==1, (path,old)
    p.write_text(t.replace(old,new,1))
inject("dev/nxnative/android/MainActivity.java", "private void fromIntent(Intent i) {", """private void fromIntent(Intent i) {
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
            return;
        }
        if(i!=null && i.getBooleanExtra("retrostream_migrate",false)){
            i.removeExtra("retrostream_migrate");
            if(!onHome()) page(false);
            getWindow().getDecorView().post(()->dev.peanuts.ui.RetroMigration.open(this));
            return;
        }""")
inject("dev/peanuts/ui/LibrarySettings.java", "public static boolean result(Activity a, int request, int result, Intent data) {", """public static boolean result(Activity a, int request, int result, Intent data) {
        if (RetroMigration.result(a, request, result, data)) return true;""")

# RetroStream beta's original interface skin. Preserve protocols, copyright and licenses.
import shutil
res = app / "src/peanuts/res"
brand = res / "drawable-nodpi/rs_switch_brand.png"
brand.parent.mkdir(parents=True, exist_ok=True)
shutil.copyfile(here.parents[1] / "app/src/main/res/drawable-nodpi/app_icon.png", brand)
bitmap = '<bitmap xmlns:android="http://schemas.android.com/apk/res/android" android:src="@drawable/rs_switch_brand" android:gravity="fill" />\n'
for name in ("ic_banana.xml", "ic_banana_happy.xml", "ic_banana_happy_mono.xml", "ic_banana_mono.xml", "ic_launcher_badge.xml", "ic_launcher_badge_mono.xml"):
    path=res/"drawable"/name
    if path.is_file(): path.write_text(bitmap)
for path in (res/"drawable").glob("pn_icon_*.xml"): path.write_text(bitmap)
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
inject("dev/nxnative/android/MainActivity.java", 'private boolean onHome() {', 'private boolean retroStreamDirect;\n    private boolean onHome() {')
inject("dev/nxnative/android/MainActivity.java", 'else if (settingsPage || settingsGame != null) page(false);', 'else if (settingsPage || settingsGame != null) { if(retroStreamDirect)finish(); else page(false); }')
inject("dev/nxnative/android/MainActivity.java", 'this::gameSettingsAgain, () -> page(false)', 'this::gameSettingsAgain, () -> { if(retroStreamDirect)finish(); else page(false); }')
inject("dev/nxnative/android/MainActivity.java", 'Ui.back(this, v -> page(false)), "Settings", null', 'Ui.back(this, v -> { if(retroStreamDirect)finish(); else page(false); }), "Switch settings", null')
inject("dev/nxnative/android/MainActivity.java", 'Ui.badge(this, 44), "Peanuts Native"', 'Ui.badge(this, 44), "Nintendo Switch"')
inject("dev/nxnative/android/MainActivity.java", 'updateRow.value("Peanuts Native " + Updater.version(this)', 'updateRow.value("Integrated Switch runtime " + Updater.version(this)')
inject("dev/peanuts/ui/SettingsPage.java", 'PUi.text(a, "Peanuts Native", 20', 'PUi.text(a, "RetroStream", 20')
inject("dev/peanuts/ui/SettingsPage.java", '", Peanuts Native. " + line.getText()', '", RetroStream. " + line.getText()')
# The credits and licenses tabs still identify Peanuts Native and upstream authors.
inject("dev/peanuts/ui/AboutPage.java", 'PUi.text(a, "Peanuts Native", 24', 'PUi.text(a, "RetroStream · Switch", 24')
# Direct launch keeps pack, shader and mod validation. Present the driver choice here,
# rather than redirecting into a second launcher simply because the system driver is selected.
inject("dev/nxnative/android/FrontendLaunch.java",
       'if (GpuDriver.launchesSystem(this, g.titleId)) { home(new File(g.gameDir)); return; }',
       '''if (GpuDriver.launchesSystem(this, g.titleId) && !getIntent().getBooleanExtra("rs_driver_confirmed", false)) {
            new dev.peanuts.ui.Sheet(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("RetroStream · GPU driver")
                .setMessage("This game uses the system GPU driver. If your device supports a custom driver, Turnip may improve compatibility.")
                .setPositiveButton("Play", (d,w)->{getIntent().putExtra("rs_driver_confirmed",true); play(g);})
                .setNeutralButton("Choose driver", (d,w)->{
                    Intent h=new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        .putExtra("retrostream_game",g.titleId).putExtra("retrostream_driver",true);
                    startActivity(h); finish();
                }).setNegativeButton("Cancel",(d,w)->finish()).setOnCancelListener(d->finish()).show();
            return;
        }''')
print("RetroStream Switch skin and direct navigation prepared")
