package com.tirso.tirsolador;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.os.Bundle;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

public class MainActivity extends Activity {
    private Library library;
    private Artwork artwork;
    private LinearLayout root, body, content;
    private ControllerProfiles controllers;
    private android.hardware.input.InputManager inputManager;
    private android.hardware.input.InputManager.InputDeviceListener inputListener;
    private ScrollView activeScroll;
    private int libraryScroll;
    private String libraryFocus = "";
    private TirsoDrive drive;
    private TirsoDrive.Listener driveListener;
    private TextView downloadLabel,downloadButton;
    private TextView catalogStatus;
    private android.widget.ProgressBar playProgress;
    private String pendingPlay="";
    private int visibleGames=60;
    private android.graphics.Bitmap qrBitmap;
    private String renderedQr="";
    private String lastDriveError="";
    private int text, muted, surface, background, accent, strokeColor;
    private Typeface fontRegular, fontBold;
    private boolean pixel;
    private String page = "home", query = "";
    private String embedded = null;
    private Console console;
    private Game selected;
    private boolean favorites;
    private String lastFocus = "";
    private boolean switchLaunchPending, switchSleeping;
    private int mode;
    private LinearLayout infoPanel;

    // Keep one HDMI window as the TV renderer replaces its root for each page.
    private DockPanel dockPanel;
    private FrameLayout tvStage;
    private boolean dockedTV() { return tvStage != null; }
    private android.util.DisplayMetrics screenMetrics() {
        return dockedTV() ? dockPanel.getMetrics() : getResources().getDisplayMetrics();
    }
    private View tvFocus() { return dockedTV() && root != null ? root.findFocus() : getCurrentFocus(); }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        T.init(this);
        TemporaryRoms.sweep(this);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        library = new Library(this); artwork = new Artwork(this); controllers = new ControllerProfiles(this);
        if (BuildConfig.PHONE && PhoneGames.scanOn(this) && !PhoneGames.folders(this).isEmpty() && PhoneGames.canReadFolders()) scanFolders(false);
        if (getIntent() != null && getIntent().hasExtra("play_game")) getWindow().getDecorView().post(this::playFromShortcut);
        String embedAction = getIntent() == null ? null : getIntent().getStringExtra("embed_action");
        if (embedAction != null) getWindow().getDecorView().post(() -> {
            // Phone app: a settings action opened straight from the phone's own Settings; closing it returns there.
            switch (embedAction) {
                case "updates": checkUpdates(); break;
                case "report": crashReport(); break;
                case "licenses": licenses(); break;
                case "controllers": controllers(); break;
                case "system_files": importSystemFile(); break;
            }
        });
        drive=TirsoDrive.get(this);
        inputManager=(android.hardware.input.InputManager)getSystemService(INPUT_SERVICE);
        inputListener=new android.hardware.input.InputManager.InputDeviceListener(){
            public void onInputDeviceAdded(int id) { }
            public void onInputDeviceChanged(int id) { controllers.disconnect(id); }
            public void onInputDeviceRemoved(int id) { controllers.disconnect(id); }
        };
        inputManager.registerInputDeviceListener(inputListener,null);
        // Phone app: opened from PhoneActivity for one settings-type page; going back from it closes it.
        if (getIntent() != null && getIntent().hasExtra("embed_page")) { embedded = getIntent().getStringExtra("embed_page"); page = embedded; }
        if (state != null) {
            page = state.getString("page", "home"); query = state.getString("query", "");
            favorites = state.getBoolean("favorites"); lastFocus = state.getString("focus", "");
            libraryFocus=state.getString("libraryFocus","");libraryScroll=state.getInt("libraryScroll",0);
            try { console = Console.valueOf(state.getString("console", "")); } catch (IllegalArgumentException ignored) { }
            for (Game g : library.games) if (g.id.equals(state.getString("game"))) selected = g;
        }
        if(!drive.onboarded()&&!drive.skipped()&&embedded==null)page="welcome";
        if (BuildConfig.PHONE && getIntent().hasExtra("dockTV")) {
            dockPanel = new DockPanel(this);
            tvStage = new FrameLayout(this);
            if (!dockPanel.mount(tvStage, getIntent().getIntExtra("dockTV", -1), "")) {
                tvStage = null;
                Toast.makeText(this, "HDMI no disponible", Toast.LENGTH_SHORT).show();
                finish();
            }
        }
        render();
        scrape();
        driveListener=catalog->{
            if(switchSleeping)return;
            if(catalog){rememberLibrary();library=new Library(this);scrape();}
            if(!drive.skipped()&&(drive.stage==TirsoDrive.Stage.QR||drive.stage==TirsoDrive.Stage.PHONE||drive.stage==TirsoDrive.Stage.PASSWORD||drive.stage==TirsoDrive.Stage.CODE))page="welcome";
            if(page.equals("welcome")||catalog)render();
            else if(page.equals("loading"))updateDownload();
            else if(!drive.error.isEmpty()&&!drive.error.equals(lastDriveError))Toast.makeText(this,drive.error,Toast.LENGTH_LONG).show();
            lastDriveError=drive.error;
            if(catalogStatus!=null&&page.equals("library"))catalogStatus.setText(catalogMessage());
        };
        drive.attach(driveListener);drive.start();
        if(!BuildConfig.PHONE)Remote.start(this);   // the phone app can find this TV on the Wi-Fi and start games on it
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("page", page); state.putString("query", query); state.putBoolean("favorites", favorites);
        state.putString("console", console == null ? "" : console.name());
        state.putString("game", selected == null ? "" : selected.id); state.putString("focus", lastFocus);
        rememberLibrary();state.putString("libraryFocus",libraryFocus);state.putInt("libraryScroll",libraryScroll);
    }
    private LinearLayout vertical() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private LinearLayout horizontal() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.HORIZONTAL); l.setGravity(Gravity.CENTER_VERTICAL); return l; }
    // ---------------------------------------------------------------- design system (drawn in 1920x1080 units)
    private float u = 1f;
    private String th = "midnight";
    private boolean mono;
    private Typeface fHead, fBody, fMono, fWord;
    private int dp(float n) { return Math.round(n * 2f * u); }
    private int px(float n) { return Math.round(n * u); }
    private Typeface font(int id) { try { return getResources().getFont(id); } catch (Exception e) { return null; } }
    private String themeKey() { String t = library.theme(); return t.equals("GBA clásico") ? "gba" : t.equals("Mosaico") ? "tiles" : t.equals("Consola completa") ? "console" : "midnight"; }
    private boolean dark;
    private int ink, tilesRing;
    private int ov(int c) { return (c & 0xFF000000) | (dark ? 0xFFFFFF : 0x000000); }
    private int ring() { return th.equals("midnight") ? (dark ? Color.WHITE : 0xFF142238) : th.equals("tiles") ? tilesRing : accent; }
    private int focusRing() { return th.equals("midnight") ? accent : th.equals("tiles") ? tilesRing : ink; }
    private int logoTint() { return th.equals("tiles") ? Color.WHITE : th.equals("midnight") ? (dark ? Color.WHITE : Color.BLACK) : ink; }
    private void applyTheme() {
        th = themeKey(); mono = !th.equals("midnight"); dark = library.dark(th);
        switch (th) {
            case "gba":
                if (dark) { background = 0xFF14142A; surface = 0xFF222240; text = 0xFFF1EFE9; muted = 0xFFA6A6C0; accent = 0xFF9D7BFF; ink = 0xFFF1EFE9; }
                else { ink = 0xFF1B1745; background = 0xFFF1EFE9; surface = Color.WHITE; text = ink; muted = 0xFF5A5A70; accent = 0xFF7A4DFF; }
                strokeColor = ink; break;
            case "tiles":
                if (dark) { background = 0xFF1C2447; surface = 0xFF2A3560; text = Color.WHITE; muted = 0xFFC8D1F5; accent = Color.WHITE; tilesRing = Color.WHITE; strokeColor = 0x33FFFFFF; }
                else { background = 0xFFEEF1FA; surface = Color.WHITE; text = 0xFF1C2447; muted = 0xFF4A5680; accent = 0xFF1C2447; tilesRing = 0xFF1C2447; strokeColor = 0x331C2447; }
                ink = text; break;
            case "console":
                if (dark) { background = 0xFF16161D; surface = 0xFF24242E; text = 0xFFF4F1EC; muted = 0xFFA0A0B0; accent = 0xFFFF5A4D; ink = 0xFFF4F1EC; }
                else { ink = 0xFF16161D; background = 0xFFF4F1EC; surface = Color.WHITE; text = ink; muted = 0xFF6B6B7A; accent = 0xFFE5382B; }
                strokeColor = ink; break;
            default:
                if (dark) { background = 0xFF07101F; surface = ov(0x12FFFFFF); text = 0xFFF4F7FC; muted = 0xFF8FA3BF; accent = 0xFF2DE2C8; strokeColor = ov(0x1FFFFFFF); }
                else { background = 0xFFF3F6FC; surface = Color.WHITE; text = 0xFF142238; muted = 0xFF52657A; accent = 0xFF007E89; strokeColor = 0x22142238; }
                ink = text;
        }
        fBody = font(R.font.inter_regular);
        fMono = font(R.font.dejavu_mono_bold);
        fHead = mono ? fMono : font(R.font.poppins_bold);
        fWord = (th.equals("tiles") || th.equals("console")) ? font(R.font.poppins_bolditalic) : mono ? fMono : font(R.font.poppins_bold);
        fontRegular = fBody; fontBold = fHead; pixel = false;
    }
    private TextView tv(String s, float size, int color, Typeface face) {
        TextView t = new TextView(this); t.setText(s); t.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * u); t.setTextColor(color);
        if (face != null) t.setTypeface(face); t.setIncludeFontPadding(false); return t;
    }
    private TextView label(String s, int size, int color, boolean bold) {
        TextView t = tv(s, size * 2f, color, bold ? fHead : fBody); t.setPadding(0, dp(3), 0, dp(3)); return t;
    }
    private GradientDrawable panel(int color, boolean focused) {
        GradientDrawable g = new GradientDrawable(); g.setColor(color);
        g.setCornerRadius(px(th.equals("midnight") ? 26 : th.equals("tiles") ? 30 : 22));
        int ring = focused ? (th.equals("midnight") ? accent : th.equals("tiles") ? Color.WHITE : strokeColor) : strokeColor;
        g.setStroke(Math.max(1, px(focused ? 5 : th.equals("midnight") || th.equals("tiles") ? 1.5f : 3.5f)), ring);
        return g;
    }
    private void focusable(View v, String key, int color, Runnable click) { focusableWith(v, key, f -> panel(color, f), click); }
    private TextView button(String title, String key, Runnable click) {
        TextView t = label(title, 14, text, true); t.setGravity(Gravity.CENTER);
        t.setPadding(px(30), px(14), px(30), px(14)); focusable(t, key, surface, click);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, px(84)); p.setMargins(px(8), px(8), px(8), px(8));
        t.setLayoutParams(p); return t;
    }
    private Drawable iconBg(boolean f) {
        GradientDrawable g = new GradientDrawable(); g.setShape(GradientDrawable.OVAL);
        g.setColor(th.equals("midnight") ? ov(0x14FFFFFF) : th.equals("tiles") ? ov(0x22FFFFFF) : 0x00000000);
        if (f) g.setStroke(px(4), th.equals("midnight") ? accent : th.equals("tiles") ? Color.WHITE : strokeColor);
        else if (th.equals("midnight")) g.setStroke(px(1.5f), ov(0x24FFFFFF));
        return g;
    }
    private View icon(String name, String label, String key, Runnable click) {
        IconView v = new IconView(this, name, label, text); focusableWith(v, key, this::iconBg, click);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(px(60), px(60)); p.setMargins(px(7), 0, px(7), 0);
        v.setLayoutParams(p); return v;
    }
    private View friendsIcon() {
        View v = icon("users", T.t("Amigos"), "nav_friends", () -> route("friends"));
        if (drive.friendsChat() != 0) ((IconView) v).badge(drive.friendsOnline());
        return v;
    }
    private GradientDrawable round(int color, float radius) { GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(px(radius)); return g; }
    private GradientDrawable gradient(int a, int b, float radius, GradientDrawable.Orientation o) {
        GradientDrawable g = new GradientDrawable(o, new int[]{a, b}); g.setCornerRadius(px(radius)); return g;
    }
    private View spacer() { return new View(this); }
    private int hsv(float h, float s, float v) { return Color.HSVToColor(new float[]{((h % 360) + 360) % 360, s, v}); }
    private int[] gameColors(Game g) {
        float h = Math.abs(g.title.hashCode()) % 360;
        return new int[]{hsv(h, .66f, .96f), hsv(h + 38, .74f, .88f)};
    }
    private String coreName(Console c) {
        switch (c) {
            case N64: return "Mupen64Plus-Next"; case NDS: return "melonDS"; case GBA: case GB: case GBC: return "mGBA";
            case SNES: return "Snes9x"; case NES: return "FCEUmm"; case MD: return "Genesis Plus GX";
            case SWITCH: return "Switch Native"; case PSP: return "PPSSPP"; case PS2: return "ARMSX2"; case GC: case WII: return "Dolphin"; default: return "MAME 2003-Plus";
        }
    }
    private String heroSubtitle(Console c) {
        switch (c) {
            case N64: return "NINTENDO 64"; case GBA: return "GAME BOY ADVANCE"; case GBC: return "GAME BOY COLOR"; case GB: return "GAME BOY";
            case NDS: return "NINTENDO DS"; case SNES: return "SUPER NINTENDO"; case NES: return "ENTERTAINMENT SYSTEM"; case MD: return "MEGA DRIVE";
            case SWITCH: return "NINTENDO SWITCH"; case PSP: return "PLAYSTATION PORTABLE"; case PS2: return "PLAYSTATION 2"; case GC: return "NINTENDO GAMECUBE"; case WII: return "NINTENDO WII";
            default: return T.english() ? "ARCADE" : "ARCADE";
        }
    }
    /** "color" (original colored logos), "mono" (white/black with outline) or "text". */
    private String logoStyle() { android.content.SharedPreferences p = getSharedPreferences("ui", MODE_PRIVATE); String v = p.getString("logo_style", null); if (v != null) return v; return p.getBoolean("logos", true) ? "color" : "text"; }
    private boolean logoMode() { return !logoStyle().equals("text"); }
    /** Puts the console logo in the view: original colors, or a monochrome one (white with a black outline, or tinted). */
    private void setLogo(ImageView iv, Console c, int tint) {
        String pkg = getPackageName(); int id;
        if (c != Console.SWITCH && logoStyle().equals("color") && (id = getResources().getIdentifier("logoc_" + c.logo, "drawable", pkg)) != 0) { iv.setImageResource(id); iv.clearColorFilter(); return; }
        if (tint == Color.WHITE && (id = getResources().getIdentifier("logom_" + c.logo, "drawable", pkg)) != 0) { iv.setImageResource(id); iv.clearColorFilter(); return; }
        id = getResources().getIdentifier("logo_" + c.logo, "drawable", pkg); if (id != 0) iv.setImageResource(id);
        iv.setColorFilter(tint, android.graphics.PorterDuff.Mode.SRC_IN);
    }

    private TextView pill(String s, int size, int color, int bg) {
        TextView t = tv(s, size, color, fBody); t.setPadding(px(22), px(9), px(22), px(9)); t.setBackground(round(bg, 40)); return t;
    }
    private View keyChip(String key, String name) {
        LinearLayout row = horizontal();
        if (mono) {
            row.addView(tv("● ", 22, text, fMono)); row.addView(tv((name).toUpperCase(java.util.Locale.ROOT), 22, text, fMono));
            ((TextView) row.getChildAt(1)).setLetterSpacing(.12f);
        } else {
            TextView k = tv(key, 22, text, fHead); k.setGravity(Gravity.CENTER); k.setPadding(px(18), px(6), px(18), px(6)); k.setBackground(round(ov(0x1FFFFFFF), 12));
            row.addView(k); TextView n = tv(name, 24, muted, fBody); n.setPadding(px(12), 0, px(26), 0); row.addView(n);
        }
        if (mono) row.setPadding(0, 0, px(44), 0);
        return row;
    }
    private void footer(String[][] hints, String note) {
        LinearLayout f = horizontal(); f.setPadding(0, px(14), 0, 0);
        for (String[] h : hints) f.addView(keyChip(h[0], h[1]));
        f.addView(spacer(), new LinearLayout.LayoutParams(0, 1, 1));
        if (note != null && !mono) { TextView n = tv(note, 22, muted, fBody); n.setSingleLine(true); n.setEllipsize(android.text.TextUtils.TruncateAt.END); f.addView(n, new LinearLayout.LayoutParams(-2, -2)); }
        root.addView(f, new LinearLayout.LayoutParams(-1, -2));
    }
    private LinearLayout buildHeader(String monoTitle, String monoRight) {
        LinearLayout h = horizontal(); h.setPadding(0, 0, 0, px(14));
        android.widget.TextClock clock = new android.widget.TextClock(this); clock.setFormat24Hour("HH:mm"); clock.setFormat12Hour("h:mm a");
        clock.setTextColor(text); clock.setTextSize(TypedValue.COMPLEX_UNIT_PX, (mono ? 30 : 34) * u); if (fHead != null) clock.setTypeface(fHead); clock.setIncludeFontPadding(false);
        boolean welcome = page.equals("welcome");
        if (!mono) {
            View mark = new View(this); mark.setBackground(gradient(0xFF2DE2C8, 0xFF2A7BFF, 13, GradientDrawable.Orientation.TL_BR));
            h.addView(mark, new LinearLayout.LayoutParams(px(46), px(46)));
            TextView name = tv("RetroStream", 34, text, fHead); name.setPadding(px(20), 0, 0, 0); h.addView(name);
            h.addView(spacer(), new LinearLayout.LayoutParams(0, 1, 1));
            boolean ok = drive.stage == TirsoDrive.Stage.READY;
            View st = new View(this);
            st.setContentDescription(ok ? T.t("TirsoDrive · conectado") : T.t("TirsoDrive · sin conectar"));
            final int dotColor = ok ? 0xFF3DDC84 : 0xFFFFB84D;
            focusableWith(st, "nav_drive", f -> { GradientDrawable g = new GradientDrawable(); g.setShape(GradientDrawable.OVAL); g.setColor(dotColor); if (f) g.setStroke(px(5), Color.WHITE); return g; }, this::connectScreen);
            LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(px(30), px(30)); sl.rightMargin = px(26); h.addView(st, sl);
            if (!welcome) {
                if (page.equals("library")) { h.addView(icon("sort", T.t("Ordenar por"), "sort", this::sortGames)); h.addView(icon("refresh", T.t("Refrescar catálogo"), "refresh", this::refreshCatalog)); }
                if(dockedTV() && page.equals("home")) h.addView(button("Switch","nav_switch",()->{console=Console.SWITCH; collection=null; favorites=false; mode=0; query=""; libraryFocus=""; libraryScroll=0; route("library");}));
                h.addView(icon("search", T.t("Buscar juegos"), "search", this::search));
                h.addView(icon("star", T.t("Favoritos"), "nav_favorites", this::openFavorites));
                h.addView(friendsIcon());
                h.addView(icon("photos", T.t("Capturas"), "nav_media", () -> route("media")));
                h.addView(icon("history", T.t("Historial de juego"), "nav_history", () -> route("history")));
                h.addView(icon("settings", T.t("Ajustes"), "nav_settings", () -> route("settings")));
            }
            clock.setPadding(px(22), 0, 0, 0); h.addView(clock);
        } else {
            h.addView(clock, new LinearLayout.LayoutParams(px(240), -2));
            TextView title = tv(monoTitle, 28, text, fMono); title.setLetterSpacing(.14f); title.setGravity(Gravity.CENTER); title.setSingleLine(true); title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            h.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
            LinearLayout right = horizontal(); right.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            TextView r = tv(monoRight, 24, muted, fMono); r.setLetterSpacing(.1f); r.setSingleLine(true); r.setPadding(px(14), 0, px(14), 0); if (!monoRight.isEmpty()) right.addView(r);
            if (!welcome) {
                if(dockedTV() && page.equals("home")) right.addView(button("Switch","nav_switch",()->{console=Console.SWITCH; collection=null; favorites=false; mode=0; query=""; libraryFocus=""; libraryScroll=0; route("library");}));
                right.addView(icon("search", T.t("Buscar juegos"), "search", this::search));
                right.addView(icon("star", T.t("Favoritos"), "nav_favorites", this::openFavorites));
                right.addView(friendsIcon());
                right.addView(icon("photos", T.t("Capturas"), "nav_media", () -> route("media")));
                right.addView(icon("history", T.t("Historial de juego"), "nav_history", () -> route("history")));
                right.addView(icon("settings", T.t("Ajustes"), "nav_settings", () -> route("settings")));
            }
            h.addView(right, new LinearLayout.LayoutParams(-2, -2));
        }
        return h;
    }
    private void openFavorites() { collection = null; console = null; favorites = true; mode = 0; query = ""; libraryFocus = ""; libraryScroll = 0; route("library"); }

    private void scrape() {
        GameMeta.refresh(this, library.games, () -> {
            if (isFinishing() || isDestroyed()) return;
            rememberLibrary(); library = new Library(this);
            if (page.equals("home") || page.equals("library")) render();
        });
    }
    private void rememberLibrary() {
        if(switchSleeping)return;
        if(page.equals("library")) {
            libraryScroll=activeScroll==null?0:activeScroll.getScrollY();
            if(lastFocus.startsWith("game_"))libraryFocus=lastFocus;
        }
    }
    private void cancelPending(){discFor="";discParts=null;if(!pendingPlay.isEmpty()&&selected!=null&&pendingPlay.equals(selected.id)){org.drinkless.tdlib.TdApi.File f=drive.file(selected);if(f!=null&&f.local.isDownloadingActive)drive.cancelDownload(selected);}pendingPlay="";}
    private void route(String target) { if (embedded != null && target.equals("home")) { finish(); return; } cancelPending();rememberLibrary();if (!target.equals("library")) collection = null;page = target; lastFocus = ""; heroEntry = true; render(); }
    private void backToLibrary() {cancelPending();page="library";lastFocus=libraryFocus;heroEntry=true;render();}
    private void render() {
        if(switchSleeping)return;
        if (BuildConfig.PHONE && !dockedTV()) { int want = PhoneGames.lockLandscape(this) ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_USER; if (getRequestedOrientation() != want) setRequestedOrientation(want); }
        android.util.DisplayMetrics dm = screenMetrics();
        // TV: the 1920x1080 design scaled to the screen. Phone: fit both sides (wide phones are taller than 16:9 allows),
        // and upright the same design is shown narrower.
        u = (!BuildConfig.PHONE || dockedTV()) ? dm.widthPixels / 1920f
            : dm.widthPixels >= dm.heightPixels ? Math.min(dm.widthPixels / 1920f, dm.heightPixels / 1080f) : dm.widthPixels / 1180f;
        applyTheme();
        root = vertical();
        int sidePad = px(mono ? 80 : 70);
        root.setPadding(sidePad, px(mono ? 38 : 34), sidePad, px(mono ? 30 : 28));
        if (th.equals("midnight") && dark) root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFF0C2442, 0xFF07101F, 0xFF07101F, 0xFF0A2A33}));
        else root.setBackgroundColor(background);
        if (dockedTV()) {
            tvStage.removeAllViews();
            tvStage.addView(root, new FrameLayout.LayoutParams(-1,-1));
        } else setContentView(root);
        content = null; activeScroll = null; catalogStatus = null; infoPanel = null;
        String monoTitle, monoRight;
        int systems = 0; for (Console c : Console.all()) if (library.visible(c)) systems++;
        switch (page) {
            case "library": monoTitle = favorites ? T.t("FAVORITOS") : console == null ? T.t("BIBLIOTECA") : console.title.toUpperCase(java.util.Locale.ROOT);
                monoRight = library.filtered(console, favorites || mode == 1, query).size() + T.t(" JUEGOS"); break;
            case "switch_shelf": monoTitle="NINTENDO SWITCH"; monoRight="SWITCH NATIVE"; break;
            case "settings": monoTitle = T.t("AJUSTES"); monoRight = ""; break;
            case "backups": monoTitle = T.t("COPIAS"); monoRight = ""; break;
            case "history": monoTitle = T.t("HISTORIAL"); monoRight = ""; break;
            case "media": monoTitle = T.t("CAPTURAS"); monoRight = ""; break;
            case "friends": monoTitle = T.t("AMIGOS"); monoRight = drive.friendsChat() != 0 ? drive.friendsOnline() + T.t(" EN LÍNEA") : ""; break;
            case "artwork": monoTitle = T.t("IMÁGENES"); monoRight = ""; break;
            case "resolution": monoTitle = T.t("RESOLUCIÓN"); monoRight = ""; break;
            case "phone": monoTitle = T.t("TELÉFONO"); monoRight = ""; break;
            case "consoles": monoTitle = T.t("CONSOLAS"); monoRight = ""; break;
            case "welcome": monoTitle = "TIRSODRIVE"; monoRight = ""; break;
            case "loading": monoTitle = T.t("CARGANDO"); monoRight = ""; break;
            case "home_layout": monoTitle = T.t("PANTALLA DE INICIO"); monoRight = ""; break;
            default:
                if ((!BuildConfig.PHONE || dockedTV()) && HomeLayout.tvStyle(this).equals("a")) { monoTitle = T.t("INICIO"); monoRight = ""; break; }
                monoTitle = T.t("CONSOLAS");
                monoRight = th.equals("console") ? (heroIndex() + 1) + T.t(" DE ") + systems : systems + T.t(" SISTEMAS");
        }
        if (!page.equals("loading")) root.addView(buildHeader(monoTitle, monoRight));
        body = vertical(); root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        if (page.equals("welcome")) welcome();
        else if (page.equals("switch_shelf")) switchShelf();
        else if (page.equals("settings")) settings();
        else if (page.equals("backups")) backupsScreen();
        else if (page.equals("history")) historyScreen();
        else if (page.equals("media")) mediaScreen();
        else if (page.equals("friends")) friendsScreen();
        else if (page.equals("artwork")) artworkScreen();
        else if (page.equals("resolution")) resolutionScreen();
        else if (page.equals("phone")) phoneScreen();
        else if (page.equals("consoles")) consolesScreen();
        else if (page.equals("home_layout")) homeLayoutScreen();
        else if (page.equals("loading") && selected != null) loadingScreen();
        else if (page.equals("library")) libraryScreen();
        else home();
        if (page.equals("library")) footer(new String[][]{{"A", T.t("Jugar")}, {"B", T.t("Volver")}, {"Y", T.t("Buscar")}, {"X", T.t("Favorito")}}, T.t("Carátulas de libretro · guardadas en la TV"));
        else if (page.equals("settings") || page.equals("welcome") || page.equals("backups") || page.equals("artwork") || page.equals("resolution") || page.equals("friends") || page.equals("phone") || page.equals("consoles") || page.equals("home_layout")) footer(new String[][]{{"A", T.t("Elegir")}, {"B", T.t("Volver")}}, null);
        root.post(() -> {
            View target = lastFocus.isEmpty() ? null : root.findViewWithTag(lastFocus);
            if (target == null) target = firstContentFocusable(content == null ? body : content);
            if (target != null) { if(dockedTV()) target.requestFocusFromTouch(); else target.requestFocus(); }
            if (page.equals("library") && activeScroll != null) activeScroll.scrollTo(0, libraryScroll);
        });
    }
    private View firstContentFocusable(View v) {
        if (v.isFocusable()) return v;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
            View f = firstContentFocusable(((ViewGroup) v).getChildAt(i)); if (f != null) return f;
        }
        return null;
    }
    private void connectScreen(){page="welcome";lastFocus="";drive.enterConnection();render();}
    private void welcome(){
        if(drive.stage!=TirsoDrive.Stage.READY){signInCard();return;}
        heading(T.t("Tu biblioteca, conectada"),drive.status);
        if(!drive.error.isEmpty())body.addView(label(drive.error,13,library.dark()?0xFFFFADB5:0xFFB0263D,false));
        if(drive.stage==TirsoDrive.Stage.READY){
            content=scrollContent();
            for(Console c:Console.coreConsoles()){
                TirsoDrive.Source source=drive.sources.get(c);
                Integer files=source.chatId==0?null:drive.fileCounts.get(source.chatId);
                content.addView(button(c.title+"  ·  "+(source.chatId==0?source.issue:source.title+(files!=null?" · "+files+T.t(" archivos"):"")),"source_"+c.name(),()->chooseSource(c)));
            }
            if(drive.discovering||drive.syncing)content.addView(button(T.t("Cancelar actualización"),"cancel_sync",drive::cancelSync));
            else{
                content.addView(button(T.t("Escanear todos los canales"),"scan_sources",drive::scanAll));
                content.addView(button(T.t("Actualizar catálogo"),"sync_sources",drive::sync));
                content.addView(button(T.t("Borrar todas las asignaciones"),"clear_sources",()->new AlertDialog.Builder(this).setTitle(T.t("Borrar todas las asignaciones"))
                    .setMessage(T.t("Se quitarán los canales de todas las consolas y la lista de juegos de Telegram. Tus partidas guardadas y los juegos del teléfono no se tocan."))
                    .setPositiveButton(T.t("Borrar"),(dd,ww)->drive.clearAssignments()).setNegativeButton(T.t("Cancelar"),null).show()));
                content.addView(button(T.t("Ir a mi biblioteca"),"open_connected_library",()->{drive.finishOnboarding();library=new Library(this);route("home");}));
            }
            content.addView(button(T.t("Cerrar sesión"),"logout",()->new AlertDialog.Builder(this).setTitle(T.t("Cerrar sesión de Telegram"))
                .setMessage(T.t("Se quitará la biblioteca sincronizada de esta cuenta en la TV. Podrás volver a conectar."))
                .setPositiveButton(T.t("Cerrar sesión"),(d,w)->drive.logout()).setNegativeButton(T.t("Cancelar"),null).show()));return;
        }
        signInCard();
    }
    // ------------------------------------------------------------------ sign in (QR code or phone number)
    private String signTab="qr", phoneCc="", phoneDraft="", authDraft="";
    private void signInCard(){
        body.removeAllViews();
        boolean phoneFlow=drive.stage==TirsoDrive.Stage.PHONE||drive.stage==TirsoDrive.Stage.CODE||drive.stage==TirsoDrive.Stage.PASSWORD;
        if(phoneFlow)signTab="phone";
        if(phoneCc.isEmpty())phoneCc=getSharedPreferences("ui",MODE_PRIVATE).getString("phone_cc","+1");
        LinearLayout columns=horizontal();columns.setGravity(Gravity.CENTER_VERTICAL);columns.setPadding(px(40),0,px(40),0);
        body.addView(columns,new LinearLayout.LayoutParams(-1,0,1));

        // Left: what this is.
        LinearLayout left=vertical();left.setPadding(0,0,px(70),0);
        android.widget.FrameLayout badge=new android.widget.FrameLayout(this);badge.setBackground(round(accent,26));
        IconView pad=new IconView(this,"gamepad",T.t("RetroStream"),onAccent());badge.addView(pad,new android.widget.FrameLayout.LayoutParams(px(64),px(64),Gravity.CENTER));
        left.addView(badge,new LinearLayout.LayoutParams(px(104),px(104)));
        TextView title=tv(T.t("Tu biblioteca retro, ahora en tu TV"),66,text,fHead);title.setPadding(0,px(30),0,0);title.setLineSpacing(0,1.05f);left.addView(title);
        TextView sub=tv(T.t("Inicia sesión con la misma cuenta de Telegram que en tu teléfono y tu PC. Tus canales, favoritos y partidas vienen contigo."),27,muted,fBody);
        sub.setPadding(0,px(22),0,px(30));sub.setLineSpacing(0,1.3f);left.addView(sub);
        LinearLayout steps=horizontal();
        String[] names={T.t("Conectar"),T.t("Encontrar consolas"),T.t("Biblioteca")};
        for(int i=0;i<3;i++){
            TextView st=tv((i+1)+"  "+names[i],22,i==0?onAccent():muted,fHead);st.setPadding(px(18),px(10),px(18),px(10));st.setBackground(round(i==0?accent:ov(0x14FFFFFF),30));
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,-2);lp.rightMargin=px(12);steps.addView(st,lp);
        }
        left.addView(steps);
        LinearLayout actions=horizontal();actions.setPadding(0,px(36),0,0);
        actions.addView(button(T.t("Continuar sin conexión"),"continue_offline",()->{drive.skip();route("home");}));
        if(!drive.error.isEmpty()&&drive.stage!=TirsoDrive.Stage.CONFIG)actions.addView(button(T.t("Revisar configuración"),"repair_credentials",this::configureCredentials));
        left.addView(actions);
        columns.addView(left,new LinearLayout.LayoutParams(0,-2,1));

        // Right: the card with the two ways in.
        LinearLayout card=vertical();card.setPadding(px(36),px(32),px(36),px(32));card.setBackground(round(surface,40));
        columns.addView(card,new LinearLayout.LayoutParams(px(760),-2));
        if(drive.stage==TirsoDrive.Stage.CONFIG){
            card.addView(tv(T.t("Configuración inicial"),34,text,fHead));
            TextView m=tv(T.t("Configuración inicial de la aplicación. Tu sesión de Telegram se autoriza después con el QR."),24,muted,fBody);m.setPadding(0,px(14),0,px(20));card.addView(m);
            card.addView(primary(T.t("Configurar TirsoDrive"),"configure_credentials",this::configureCredentials));
            return;
        }
        LinearLayout tabs=horizontal();tabs.setPadding(px(6),px(6),px(6),px(6));tabs.setBackground(round(ov(0x22000000),26));
        String[][] tabList={{"qr",T.t("Código QR")},{"phone",T.t("Número de teléfono")}};
        for(String[] tb:tabList){
            boolean on=signTab.equals(tb[0]);
            TextView b=tv(tb[1],26,on?onAccent():text,fHead);b.setGravity(Gravity.CENTER);b.setPadding(px(10),px(18),px(10),px(18));
            final int ringColor=focusRing();
            focusableWith(b,"tab_"+tb[0],f->{GradientDrawable g=round(on?accent:0,20);if(f)g.setStroke(px(5),ringColor);return g;},()->{
                if(signTab.equals(tb[0]))return;signTab=tb[0];lastFocus="tab_"+tb[0];
                if(tb[0].equals("qr")&&drive.stage!=TirsoDrive.Stage.QR)drive.useQr();
                render();
            });
            tabs.addView(b,new LinearLayout.LayoutParams(0,-2,1));
        }
        card.addView(tabs);
        LinearLayout pane=vertical();pane.setPadding(0,px(28),0,0);card.addView(pane);
        if(signTab.equals("qr")){
            LinearLayout row=horizontal();row.setGravity(Gravity.CENTER_VERTICAL);
            android.widget.FrameLayout qrBox=new android.widget.FrameLayout(this);qrBox.setBackground(round(Color.WHITE,24));qrBox.setPadding(px(18),px(18),px(18),px(18));
            if(drive.stage==TirsoDrive.Stage.QR&&!drive.qrLink.isEmpty()){
                try{
                    if(!drive.qrLink.equals(renderedQr)){qrBitmap=QrCode.encode(drive.qrLink,480);renderedQr=drive.qrLink;}
                    ImageView qr=new ImageView(this);qr.setImageBitmap(qrBitmap);qr.setContentDescription(T.t("Código QR para vincular Telegram"));qr.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    qrBox.addView(qr,new android.widget.FrameLayout.LayoutParams(-1,-1));
                }catch(Exception e){qrBox.addView(tv(T.t("No se pudo dibujar el QR. Reintenta la conexión."),22,0xFF333333,fBody));}
            }else{TextView wait=tv(T.t("Preparando…"),24,0xFF555555,fBody);wait.setGravity(Gravity.CENTER);qrBox.addView(wait,new android.widget.FrameLayout.LayoutParams(-1,-1));}
            row.addView(qrBox,new LinearLayout.LayoutParams(px(300),px(300)));
            LinearLayout how=vertical();how.setPadding(px(30),0,0,0);
            String[] lines={T.t("Abre Telegram en tu teléfono"),T.t("Ajustes › Dispositivos › Vincular dispositivo"),T.t("Apunta la cámara a este código")};
            for(int i=0;i<3;i++){
                LinearLayout l=horizontal();l.setGravity(Gravity.CENTER_VERTICAL);l.setPadding(0,px(10),0,px(10));
                TextView n=tv(String.valueOf(i+1),22,onAccent(),fHead);n.setGravity(Gravity.CENTER);n.setBackground(round(accent,20));l.addView(n,new LinearLayout.LayoutParams(px(40),px(40)));
                TextView tx=tv(lines[i],24,text,fBody);tx.setPadding(px(16),0,0,0);l.addView(tx,new LinearLayout.LayoutParams(0,-2,1));
                how.addView(l);
            }
            row.addView(how,new LinearLayout.LayoutParams(0,-2,1));
            pane.addView(row);
            pane.addView(statusLine(drive.stage==TirsoDrive.Stage.QR?T.t("Esperando a Telegram… el código se renueva solo"):drive.status));
            pane.addView(button(T.t("Reintentar conexión"),"retry_connection",drive::retry));
        }else if(drive.stage==TirsoDrive.Stage.CODE||drive.stage==TirsoDrive.Stage.PASSWORD){
            boolean pw=drive.stage==TirsoDrive.Stage.PASSWORD;
            pane.addView(tv(pw?T.t("Verificación en dos pasos"):T.t("Escribe el código"),34,text,fHead));
            TextView m=tv(pw?T.t("Tu cuenta tiene contraseña. Escríbela para terminar."):T.t("Telegram te envió un código. Búscalo en la app de Telegram de tu teléfono (un mensaje de «Telegram») o en tus SMS."),24,muted,fBody);
            m.setPadding(0,px(12),0,px(22));m.setLineSpacing(0,1.25f);pane.addView(m);
            EditText input=signField(pw?T.t("Contraseña"):"12345","auth_input",authDraft,pw?android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD:android.text.InputType.TYPE_CLASS_NUMBER,v->authDraft=v);
            if(!pw){input.setTextSize(TypedValue.COMPLEX_UNIT_PX,px(48));input.setLetterSpacing(.4f);input.setGravity(Gravity.CENTER);}
            pane.addView(input,new LinearLayout.LayoutParams(-1,px(110)));
            Runnable go=()->{String v=input.getText().toString().trim();if(v.isEmpty())return;authDraft="";if(pw)drive.password(v);else drive.code(v);};
            input.setOnEditorActionListener((x,a,e)->{go.run();return true;});
            TextView send=primary(T.t("Continuar"),"auth_go",go);LinearLayout.LayoutParams sl=new LinearLayout.LayoutParams(-1,-2);sl.topMargin=px(20);pane.addView(send,sl);
            pane.addView(button(T.t("Usar otro número"),"auth_restart",()->{authDraft="";drive.useQr();signTab="phone";lastFocus="phone_number";render();}));
        }else{
            pane.addView(tv(T.t("Tu número de Telegram"),34,text,fHead));
            TextView m=tv(T.t("Telegram enviará un código a tu app de Telegram (o por SMS). Escribe el código de país y el número."),24,muted,fBody);m.setPadding(0,px(12),0,px(22));m.setLineSpacing(0,1.25f);pane.addView(m);
            LinearLayout nums=horizontal();
            EditText cc=signField("+1","phone_cc",phoneCc,android.text.InputType.TYPE_CLASS_PHONE,v->phoneCc=v);cc.setGravity(Gravity.CENTER);
            nums.addView(cc,new LinearLayout.LayoutParams(px(150),px(100)));
            EditText number=signField("809 555 0123","phone_number",phoneDraft,android.text.InputType.TYPE_CLASS_PHONE,v->phoneDraft=v);
            LinearLayout.LayoutParams nl=new LinearLayout.LayoutParams(0,px(100),1);nl.leftMargin=px(14);nums.addView(number,nl);
            pane.addView(nums);
            Runnable go=()->{
                String c=phoneCc.replaceAll("[^0-9]",""),n=phoneDraft.replaceAll("[^0-9]","");
                if(n.length()<6){Toast.makeText(this,T.t("Escribe tu número completo."),Toast.LENGTH_SHORT).show();return;}
                String full=phoneDraft.trim().startsWith("+")?"+"+n:"+"+(c.isEmpty()?"1":c)+n;
                getSharedPreferences("ui",MODE_PRIVATE).edit().putString("phone_cc","+"+(c.isEmpty()?"1":c)).apply();
                lastFocus="auth_input";drive.phoneNumber(full);
            };
            number.setOnEditorActionListener((x,a,e)->{go.run();return true;});
            boolean sending=drive.stage==TirsoDrive.Stage.CONNECTING;
            TextView send=primary(sending?T.t("Enviando el código…"):T.t("Enviar código"),"phone_go",go);LinearLayout.LayoutParams sl=new LinearLayout.LayoutParams(-1,-2);sl.topMargin=px(20);pane.addView(send,sl);
            pane.addView(statusLine(T.t("Usa el control remoto: pulsa el campo para abrir el teclado.")));
        }
        if(!drive.error.isEmpty()){TextView err=tv(drive.error,24,library.dark()?0xFFFFADB5:0xFFB0263D,fBody);err.setPadding(0,px(18),0,0);err.setLineSpacing(0,1.2f);card.addView(err);}
    }
    private View statusLine(String s){
        LinearLayout l=horizontal();l.setGravity(Gravity.CENTER_VERTICAL);l.setPadding(0,px(22),0,px(6));
        View dot=new View(this);dot.setBackground(round(0xFFF0B455,8));l.addView(dot,new LinearLayout.LayoutParams(px(16),px(16)));
        TextView t=tv(s,22,muted,fBody);t.setPadding(px(14),0,0,0);l.addView(t,new LinearLayout.LayoutParams(0,-2,1));return l;
    }
    /** A text box for the remote: focus ring like the buttons, keeps what was typed when the screen redraws. */
    private EditText signField(String hint,String key,String value,int type,java.util.function.Consumer<String> keep){
        EditText e=new EditText(this);e.setSingleLine(true);e.setInputType(type);e.setHint(hint);e.setText(value);e.setSelection(value.length());
        e.setTextColor(text);e.setHintTextColor(muted);e.setTextSize(TypedValue.COMPLEX_UNIT_PX,px(34));e.setTypeface(fBody);e.setPadding(px(26),0,px(26),0);
        e.setTag(key);e.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE|android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        final int ringColor=focusRing();
        e.setBackground(fieldBg(false,ringColor));
        e.setOnFocusChangeListener((x,has)->{x.setBackground(fieldBg(has,ringColor));if(has)lastFocus=key;});
        e.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int c){} public void onTextChanged(CharSequence s,int a,int b,int c){}
            public void afterTextChanged(android.text.Editable s){keep.accept(s.toString());}
        });
        return e;
    }
    private GradientDrawable fieldBg(boolean focused,int ring){GradientDrawable g=round(ov(0x26000000),20);g.setStroke(px(focused?5:2),focused?ring:ov(0x33FFFFFF));return g;}
    private void configureCredentials(){
        EditText hash=new EditText(this);hash.setSingleLine(true);hash.setHint(T.t("API hash de TirsoDrive"));
        hash.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        new AlertDialog.Builder(this).setTitle(T.t("Configurar TirsoDrive"))
            .setMessage("API ID: "+BuildConfig.TELEGRAM_API_ID+T.t(". Introduce el API hash una sola vez; se guarda cifrado en esta TV."))
            .setView(hash).setPositiveButton(T.t("Guardar"),(d,w)->{String value=hash.getText().toString().trim();hash.setText("");drive.configureHash(value);})
            .setNegativeButton(T.t("Cancelar"),(d,w)->hash.setText("")).show();
    }
    private void phoneInput(){
        android.content.SharedPreferences ui=getSharedPreferences("ui",MODE_PRIVATE);
        LinearLayout box=horizontal();box.setPadding(dp(20),dp(8),dp(20),0);
        EditText code=new EditText(this);code.setSingleLine(true);code.setInputType(android.text.InputType.TYPE_CLASS_PHONE);code.setText(ui.getString("phone_cc","+1"));
        EditText number=new EditText(this);number.setSingleLine(true);number.setInputType(android.text.InputType.TYPE_CLASS_PHONE);number.setHint("809 555 0123");
        box.addView(code,new LinearLayout.LayoutParams(dp(80),-2));box.addView(number,new LinearLayout.LayoutParams(0,-2,1));
        new AlertDialog.Builder(this).setTitle(T.t("Tu número de Telegram")).setMessage(T.t("Código de país y número, por ejemplo +1 y 809 555 0123."))
            .setView(box).setPositiveButton(T.t("Enviar código"),(d,w)->{
                String cc=code.getText().toString().replaceAll("[^0-9]","");String n=number.getText().toString().replaceAll("[^0-9]","");
                if(n.isEmpty())return;
                String full=number.getText().toString().trim().startsWith("+")?"+"+n:"+"+(cc.isEmpty()?"1":cc)+n;
                ui.edit().putString("phone_cc","+"+(cc.isEmpty()?"1":cc)).apply();drive.phoneNumber(full);
            }).setNegativeButton(T.t("Cancelar"),null).show();
        number.requestFocus();
    }
    private void authInput(boolean password){
        EditText input=new EditText(this);input.setSingleLine(true);
        input.setInputType(password?android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD:android.text.InputType.TYPE_CLASS_NUMBER);
        new AlertDialog.Builder(this).setTitle(password?T.t("Verificación en dos pasos"):T.t("Código de Telegram")).setView(input)
            .setPositiveButton(T.t("Continuar"),(d,w)->{String value=input.getText().toString();input.setText("");if(password)drive.password(value);else drive.code(value);})
            .setNegativeButton(T.t("Cancelar"),(d,w)->input.setText("")).show();
    }
    private void chooseSource(Console console){
        if(drive.syncing||drive.discovering)return;
        java.util.List<org.drinkless.tdlib.TdApi.Chat> choices=drive.choices(console);
        String[] labels=new String[choices.size()+1];labels[0]=T.t("Sin grupo asignado");
        for(int i=0;i<choices.size();i++)labels[i+1]=choices.get(i).title+"  ·  "+drive.describe(choices.get(i));
        new AlertDialog.Builder(this).setTitle(console.title).setItems(labels,(d,w)->{
            if(w==0)drive.unbind(console);else drive.bind(console,choices.get(w-1).id);
        }).setNegativeButton(T.t("Cancelar"),null).show();
    }
    private LinearLayout scrollContent() {
        ScrollView scroll = new ScrollView(this); scroll.setClipToPadding(false); scroll.setFillViewport(true);activeScroll=scroll;
        content = vertical(); content.setPadding(0, dp(10), 0, dp(8)); scroll.addView(content);
        body.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1)); return content;
    }
    private ImageView logo(Console c) {
        ImageView image = new ImageView(this); image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setContentDescription(c.title);
        int id = getResources().getIdentifier("logo_" + c.logo, "drawable", getPackageName());
        if (id != 0) image.setImageResource(id);
        image.setPadding(dp(14), dp(9), dp(14), dp(9)); return image;
    }
    private String gameCount(int count) { return count+ (count==1?T.t(" juego"):T.t(" juegos")); }
    private String themeName(){String t=library.theme();return t.equals("GBA clásico")||t.equals("Mosaico")||t.equals("Consola completa")?t:"Moderno";}
    private boolean hasGamepad(){
        for(int id:InputDevice.getDeviceIds()){InputDevice d=InputDevice.getDevice(id);if(d!=null&&((d.getSources()&InputDevice.SOURCE_GAMEPAD)==InputDevice.SOURCE_GAMEPAD||(d.getSources()&InputDevice.SOURCE_JOYSTICK)==InputDevice.SOURCE_JOYSTICK))return true;}
        return false;
    }
    private int brand(Console c){
        switch(c){
            case N64:return 0xFF2F6DF6;case GBA:return 0xFF7A4DFF;case GBC:return 0xFFFF9A2E;case GB:return 0xFF4DB36B;case NDS:return 0xFFFF4D73;
            case SNES:return 0xFFA06BFF;case NES:return 0xFFFF4040;case MD:return 0xFF2AA8FF;
            case SWITCH:return 0xFFE60012;case PSP:return 0xFF6B7280;case PS2:return 0xFF2F5BD3;case GC:return 0xFF7C5CFF;case WII:return 0xFF38BDF8;default:return 0xFF14C9AA;
        }
    }
    private int shade(int color,float f){return 0xFF000000|((int)(((color>>16)&255)*f)<<16)|((int)(((color>>8)&255)*f)<<8)|(int)((color&255)*f);}
    private int blend(int a,int b,float t){
        int r=(int)(((a>>16)&255)*t+((b>>16)&255)*(1-t)),g=(int)(((a>>8)&255)*t+((b>>8)&255)*(1-t)),bl=(int)((a&255)*t+(b&255)*(1-t));
        return 0xFF000000|(r<<16)|(g<<8)|bl;
    }
    private void focusableWith(View v,String key,java.util.function.Function<Boolean,android.graphics.drawable.Drawable> bg,Runnable click){
        v.setTag(key);v.setFocusable(true);v.setClickable(true);v.setBackground(bg.apply(false));v.setOnClickListener(x->click.run());
        v.setOnFocusChangeListener((x,has)->{x.setBackground(bg.apply(has));if(has)lastFocus=key;});
    }
    private void heading(String title, String subtitle) {
        TextView t = tv(title, mono ? 58 : 60, text, fHead); t.setPadding(0, px(6), 0, 0); body.addView(t);
        TextView s = tv(subtitle, 26, muted, fBody); s.setPadding(0, px(10), 0, px(14)); body.addView(s);
    }
    private int onAccent() { return th.equals("midnight") ? 0xFF04121F : th.equals("gba") || th.equals("console") ? (dark ? 0xFF14142A : Color.WHITE) : 0xFF1C2447; }
    private TextView primary(String title, String key, Runnable click) {
        TextView t = tv(title, 30, onAccent(), fHead); t.setGravity(Gravity.CENTER); t.setPadding(px(40), px(20), px(40), px(20));
        focusableWith(t, key, focused -> {
            GradientDrawable g = th.equals("midnight") ? gradient(0xFF2DE2C8, 0xFF2A9BFF, 24, GradientDrawable.Orientation.LEFT_RIGHT) : round(th.equals("tiles") ? 0xFFFFC857 : ink, th.equals("tiles") ? 26 : 18);
            if (focused) g.setStroke(px(5), ring());
            return g;
        }, click);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, px(92)); p.setMargins(px(4), px(6), px(4), px(6)); t.setLayoutParams(p); return t;
    }
    private String wordmark(Console c) { return c.name(); }
    private int heroIndex() {
        java.util.ArrayList<Console> v = new java.util.ArrayList<>(); for (Console c : Console.all()) if (library.visible(c)) v.add(c);
        if (v.isEmpty()) return 0; int i = v.indexOf(heroConsole(v)); return Math.max(0, i);
    }
    private Drawable tileBg(Console c, boolean focused) {
        int brand = brand(c);
        if (th.equals("gba")) {
            GradientDrawable face = round(focused ? brand : surface, 28); face.setStroke(px(focused ? 5 : 3.5f), ink);
            if (!focused) return face;
            GradientDrawable shadow = round(ink, 28);
            android.graphics.drawable.LayerDrawable l = new android.graphics.drawable.LayerDrawable(new Drawable[]{shadow, face});
            l.setLayerInset(0, px(14), px(14), 0, 0); l.setLayerInset(1, 0, 0, px(14), px(14)); return l;
        }
        if (th.equals("tiles")) {
            GradientDrawable g = gradient(blend(0xFFFFFFFF, brand, .14f), shade(brand, .82f), 34, GradientDrawable.Orientation.TL_BR);
            if (focused) g.setStroke(px(7), tilesRing); return g;
        }
        int base = dark ? 0xFF0E1A2C : 0xFFFFFFFF;
        GradientDrawable g = gradient(blend(brand, base, focused ? .42f : .24f), base, 30, GradientDrawable.Orientation.TL_BR);
        g.setStroke(px(focused ? 4 : 1.5f), focused ? accent : ov(0x1FFFFFFF)); return g;
    }
    private View consoleTile(Console c) {
        LinearLayout tile = vertical(); tile.setGravity(Gravity.CENTER); tile.setPadding(px(20), px(16), px(20), px(24));
        boolean gba = th.equals("gba");
        View mark;
        if (logoMode()) {
            ImageView logo = logo(c); setLogo(logo, c, logoTint());
            mark = logo; tile.addView(mark, new LinearLayout.LayoutParams(-1, 0, 1));
        } else {
            TextView wm = tv(wordmark(c), th.equals("midnight") ? 90 : th.equals("tiles") ? 124 : 92, gba ? ink : th.equals("midnight") ? text : Color.WHITE, fWord);
            wm.setGravity(Gravity.CENTER); wm.setSingleLine(true);
            if (th.equals("midnight") && dark) wm.setShadowLayer(px(30), 0, 0, brand(c));
            else if (th.equals("tiles")) wm.setShadowLayer(px(2), 0, px(7), 0x55000000);
            tile.addView(wm, new LinearLayout.LayoutParams(-1, 0, 1)); mark = wm;
            if (!gba) wm.setGravity(Gravity.CENTER);
        }
        TextView name = null;
        if (th.equals("midnight")) { name = tv(c.title, 27, text, fBody); name.setGravity(Gravity.CENTER); name.setSingleLine(true); tile.addView(name, new LinearLayout.LayoutParams(-1, -2)); }
        String countText = gameCount(library.count(c)); if (mono) countText = countText.toUpperCase(java.util.Locale.ROOT);
        TextView count = tv(countText, th.equals("tiles") ? 27 : 23, th.equals("tiles") ? 0xE6FFFFFF : muted, mono ? fMono : fBody);
        count.setGravity(Gravity.CENTER); if (mono) count.setLetterSpacing(.12f);
        if (th.equals("midnight")) { count.setPadding(px(24), px(8), px(24), px(8)); count.setBackground(round(dark ? 0x66000000 : 0x14000000, 40)); }
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2); cp.gravity = Gravity.CENTER_HORIZONTAL; cp.topMargin = px(12); tile.addView(count, cp);
        tile.setContentDescription(c.title + ", " + library.count(c) + T.t(" juegos"));
        focusableWith(tile, "console_" + c.name(), focused -> tileBg(c, focused), () -> openConsole(c));
        if (gba) {
            View.OnFocusChangeListener base = tile.getOnFocusChangeListener();
            tile.setOnFocusChangeListener((v, has) -> {
                base.onFocusChange(v, has);
                if (mark instanceof TextView) ((TextView) mark).setTextColor(has ? Color.WHITE : ink);
                count.setTextColor(has ? 0xFFEDE6FF : muted); v.setScaleX(1f); v.setScaleY(1f);
            });
        }
        return tile;
    }
    private void home() {
        java.util.ArrayList<Console> visible = new java.util.ArrayList<>();
        for (Console c : Console.all()) if (library.visible(c)) visible.add(c);
        if (visible.isEmpty()) {
            content = scrollContent(); content.addView(label(T.t("No hay consolas visibles"), 20, text, true));
            content.addView(button(T.t("Elegir consolas"), "empty_settings", () -> route("settings"))); return;
        }
        if ((!BuildConfig.PHONE || dockedTV()) && HomeLayout.tvStyle(this).equals("a")) { homeA(visible); return; }
        if (th.equals("console")) { heroHome(visible); return; }
        if (th.equals("midnight")) {
            TextView t = tv(T.t("Tu biblioteca retro"), 62, text, fHead); t.setPadding(0, px(18), 0, 0); body.addView(t);
            body.addView(spacer(), new LinearLayout.LayoutParams(-1, px(24)));
        }
        int cols = th.equals("midnight") ? 5 : 3, gap = px(th.equals("midnight") ? 38 : 30);
        content = vertical(); content.setPadding(0, th.equals("midnight") ? 0 : px(12), 0, 0); body.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        int rows = (visible.size() + cols - 1) / cols;
        LinearLayout row = null; int index = 0;
        for (Console c : visible) {
            if (index % cols == 0) { row = horizontal(); content.addView(row, new LinearLayout.LayoutParams(-1, 0, 1)); }
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1); p.setMargins(gap / 2, gap / 2, gap / 2, gap / 2);
            row.addView(consoleTile(c), p); index++;
        }
        while (index % cols != 0) { row.addView(new View(this), new LinearLayout.LayoutParams(0, -1, 1)); index++; }
    }
    private void openConsole(Console c) {
        collection = null; console = c; library.homeConsole(c); favorites = false; mode = 0; query = ""; libraryFocus = ""; libraryScroll = 0; visibleGames = 60; route("library");
        drive.refresh(c);
    }
    private Console heroConsole(java.util.List<Console> consoles) {
        for (Console c : consoles) if (c.name().equals(library.homeConsole())) return c; return consoles.get(0);
    }
    private void moveHero(int delta) {
        java.util.ArrayList<Console> consoles = new java.util.ArrayList<>(); for (Console c : Console.all()) if (library.visible(c)) consoles.add(c);
        if (consoles.isEmpty()) return;
        int index = consoles.indexOf(heroConsole(consoles));
        heroDir = delta > 0 ? 1 : -1; library.homeConsole(consoles.get((index + delta + consoles.size()) % consoles.size())); lastFocus = "hero_console"; render();
    }
    // ---- Big Console: ambient + transition animations (no scale-on-focus)
    private ImageView heroLogo; private TextView heroWord; private int heroDir; private boolean heroEntry = true; private float heroPhase;
    private Drawable heroBg(Console c, boolean focused) {
        float p = heroPhase;
        GradientDrawable g = gradient(blend(0xFFFFFFFF, brand(c), .10f + .12f * p), shade(brand(c), .72f + .12f * (1f - p)), 58, GradientDrawable.Orientation.TL_BR);
        if (focused) g.setStroke(px(7), ink); return g;
    }
    private void bindCancel(View v, android.animation.Animator... anims) {
        v.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            public void onViewAttachedToWindow(View x) { }
            public void onViewDetachedFromWindow(View x) { for (android.animation.Animator a : anims) a.cancel(); }
        });
    }
    private void animateHero(LinearLayout hero, View logoOrWord, View sub, View info, View chipOn) {
        android.view.animation.Interpolator soft = new android.view.animation.AccelerateDecelerateInterpolator();
        // slow shifting gradient behind the logo
        android.animation.ValueAnimator bg = android.animation.ValueAnimator.ofFloat(0f, 1f);
        bg.setDuration(4600); bg.setRepeatCount(android.animation.ValueAnimator.INFINITE); bg.setRepeatMode(android.animation.ValueAnimator.REVERSE); bg.setInterpolator(soft);
        final Console shown = heroConsole(visibleConsoles());
        bg.addUpdateListener(a -> { heroPhase = (float) a.getAnimatedValue(); hero.setBackground(heroBg(shown, hero.isFocused())); });
        bg.start();
        // the logo floats and breathes
        android.animation.ObjectAnimator floatY = android.animation.ObjectAnimator.ofFloat(logoOrWord, View.TRANSLATION_Y, -px(11), px(11));
        floatY.setDuration(3200); floatY.setRepeatCount(android.animation.ValueAnimator.INFINITE); floatY.setRepeatMode(android.animation.ValueAnimator.REVERSE); floatY.setInterpolator(soft);
        android.animation.ObjectAnimator breatheX = android.animation.ObjectAnimator.ofFloat(logoOrWord, View.SCALE_X, 1f, 1.035f), breatheY = android.animation.ObjectAnimator.ofFloat(logoOrWord, View.SCALE_Y, 1f, 1.035f);
        for (android.animation.ObjectAnimator a : new android.animation.ObjectAnimator[]{breatheX, breatheY}) { a.setDuration(3200); a.setRepeatCount(android.animation.ValueAnimator.INFINITE); a.setRepeatMode(android.animation.ValueAnimator.REVERSE); a.setInterpolator(soft); }
        floatY.start(); breatheX.start(); breatheY.start();
        bindCancel(hero, bg, floatY, breatheX, breatheY);
        // entrance: slide in from the side we moved towards, label and count rise in after it
        if (heroEntry || heroDir != 0) {
            hero.setAlpha(0f); hero.setTranslationX(heroDir != 0 ? heroDir * px(150) : 0); hero.setTranslationY(heroDir != 0 ? 0 : px(50));
            hero.animate().alpha(1f).translationX(0).translationY(0).setDuration(380).setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f)).start();
            View[] rise = {sub, info}; long delay = 140;
            for (View v : rise) { v.setAlpha(0f); v.setTranslationY(px(26)); v.animate().alpha(1f).translationY(0).setStartDelay(delay).setDuration(340).setInterpolator(new android.view.animation.DecelerateInterpolator()).start(); delay += 90; }
            if (chipOn != null) { chipOn.setScaleX(.8f); chipOn.setScaleY(.8f); chipOn.animate().scaleX(1f).scaleY(1f).setDuration(380).setInterpolator(new android.view.animation.OvershootInterpolator(2.2f)).start(); }
        }
        heroEntry = false; heroDir = 0;
    }
    private java.util.List<Console> visibleConsoles() { java.util.ArrayList<Console> v = new java.util.ArrayList<>(); for (Console c : Console.all()) if (library.visible(c)) v.add(c); return v; }
    private void heroHome(java.util.List<Console> consoles) {
        Console current = heroConsole(consoles); heroLogo = null; heroWord = null;
        if (lastFocus.isEmpty()) lastFocus = "hero_console";
        content = vertical(); body.addView(content, new LinearLayout.LayoutParams(-1, -1));
        LinearLayout hero = vertical(); hero.setGravity(Gravity.CENTER); hero.setPadding(px(40), px(30), px(40), px(30));
        if (logoMode()) { ImageView hl = logo(current); setLogo(hl, current, Color.WHITE); heroLogo = hl; hero.addView(hl, new LinearLayout.LayoutParams(px(900), px(360))); }
        else { TextView wm = tv(wordmark(current), 330, Color.WHITE, fWord); wm.setGravity(Gravity.CENTER); wm.setSingleLine(true); wm.setShadowLayer(px(2), 0, px(8), 0x33000000); hero.addView(wm, new LinearLayout.LayoutParams(-2, -2)); heroLogo = null; heroWord = wm; }
        TextView sub = tv(heroSubtitle(current), 46, brand(current), fMono); sub.setLetterSpacing(.06f); sub.setPadding(px(34), px(10), px(34), px(10)); sub.setBackgroundColor(Color.WHITE);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-2, -2); sp.topMargin = px(10); hero.addView(sub, sp);
        LinearLayout info = horizontal(); info.setGravity(Gravity.CENTER_VERTICAL); info.setPadding(px(36), px(12), px(36), px(12));
        GradientDrawable pill = round(0x47000000, 60); info.setBackground(pill);
        TextView num = tv(String.valueOf(library.count(current)), 58, Color.WHITE, fHead); info.addView(num);
        TextView unit = tv(T.t("JUEGOS"), 26, 0xCCFFFFFF, fMono); unit.setLetterSpacing(.18f); unit.setPadding(px(16), px(14), 0, 0); info.addView(unit);
        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(-2, -2); infoLp.topMargin = px(34); hero.addView(info, infoLp);
        hero.setContentDescription(current.title + ", " + library.count(current) + T.t(" juegos. Abrir biblioteca"));
        focusableWith(hero, "hero_console", f -> heroBg(current, f), () -> openConsole(current));
        View.OnFocusChangeListener heroBase = hero.getOnFocusChangeListener();
        hero.setOnFocusChangeListener((v, has) -> { heroBase.onFocusChange(v, has); v.setScaleX(1f); v.setScaleY(1f); v.setElevation(0); });
        hero.setOnKeyListener((v, key, e) -> {
            if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (key == KeyEvent.KEYCODE_DPAD_LEFT) { moveHero(-1); return true; }
            if (key == KeyEvent.KEYCODE_DPAD_RIGHT) { moveHero(1); return true; }
            return false;
        });
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, 0, 1); hp.bottomMargin = px(24); content.addView(hero, hp);
        LinearLayout strip = horizontal(); strip.setGravity(Gravity.CENTER); View chipOn = null;
        for (Console c : consoles) {
            boolean on = c == current;
            TextView chip = tv(c.name(), 27, on ? Color.WHITE : muted, fMono); chip.setLetterSpacing(.1f); chip.setGravity(Gravity.CENTER);
            focusableWith(chip, "chip_" + c.name(), f -> { GradientDrawable g = round(on ? brand(c) : surface, 20); if (f) g.setStroke(px(5), ink); return g; }, () -> { heroDir = consoles.indexOf(c) >= consoles.indexOf(current) ? 1 : -1; library.homeConsole(c); lastFocus = "hero_console"; render(); });
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(px(120), px(78)); cp.setMargins(px(8), 0, px(8), 0); strip.addView(chip, cp); if (on) chipOn = chip;
        }
        content.addView(strip, new LinearLayout.LayoutParams(-1, -2));
        animateHero(hero, heroLogo != null ? heroLogo : heroWord, sub, info, chipOn);
    }
    private String catalogMessage(){
        if(console==Console.SWITCH)return T.english()?"Games from the integrated engine":"Juegos del motor integrado";
        if(drive.stage!=TirsoDrive.Stage.READY)return T.t("Conecta TirsoDrive para actualizar tu colección");
        if(drive.syncing||drive.discovering)return T.t("Actualizando tu colección…");
        if(!drive.error.isEmpty())return drive.error;
        if(console!=null&&drive.sources.get(console)!=null&&drive.sources.get(console).chatId==0)return T.t("Vincula ")+TelegramCatalog.expectedTitle(console)+T.t(" en TirsoDrive");
        return T.t("Actualizada automáticamente");
    }
    /** Box art shape per console (width / height): DVD cases tall, N64/SNES boxes wide. Same as the phone app. */
    private static float coverRatio(Console c) {
        switch (c) {
            case PS2: case GC: case WII: return 0.71f; case PSP: return 0.58f;
            case NES: case MD: case MAME: return 0.72f; case NDS: return 0.89f;
            case GB: case GBC: case GBA: case SWITCH: return 1.0f; default: return 1.38f;   // N64, SNES
        }
    }
    /** Cover picture shown whole (never stretched); the white placeholder and title disappear once it arrives. */
    private ImageView coverImage(View frame, View placeholder) {
        ImageView iv = new ImageView(this) {
            private void arrived() { if (placeholder != null) placeholder.setVisibility(View.INVISIBLE); frame.setBackground(round(0, 18)); }
            @Override public void setImageBitmap(android.graphics.Bitmap bm) { super.setImageBitmap(bm); if (bm != null) arrived(); }
            @Override public void setImageDrawable(android.graphics.drawable.Drawable d) { super.setImageDrawable(d); if (d != null) arrived(); }
        };
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER); return iv;
    }
    private void libraryScreen() {
        List<Game> games;
        if (mode == 2) {
            games = new java.util.ArrayList<>(); java.util.List<String> ids = library.recent();
            for (String id : ids) for (Game g : library.games) if (g.id.equals(id) && (console == null || g.console == console) && library.visible(g.console)
                    && g.title.toLowerCase(java.util.Locale.ROOT).contains(query.toLowerCase(java.util.Locale.ROOT))) games.add(g);
        } else if (mode == 3) { games = new java.util.ArrayList<>(); for (Game g : library.laterGames(query)) if (console == null || g.console == console) games.add(g);
        } else if (collection != null) { java.util.Set<String> ids = library.collection(collection); games = new java.util.ArrayList<>(); for (Game g : library.filtered(null, false, query)) if (ids.contains(g.id)) games.add(g); }
        else games = library.filtered(console, favorites || mode == 1, query);
        boolean gba = th.equals("gba");
        LinearLayout split = horizontal(); split.setGravity(Gravity.TOP); body.addView(split, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout left = vertical(); split.addView(left, new LinearLayout.LayoutParams(0, -1, 1));
        // title row
        LinearLayout titleRow = horizontal(); titleRow.setPadding(0, 0, 0, px(14));
        LinearLayout titles = vertical();
        String cname = collection != null ? collection : console == null ? (favorites ? T.t("Favoritos") : T.t("Biblioteca")) : console.title;
        if (gba) {
            TextView code = tv(console == null ? "ALL" : console.name(), 24, accent, fMono); code.setLetterSpacing(.1f); titles.addView(code);
        }
        String src = console != null && drive.sources.get(console) != null && drive.sources.get(console).chatId != 0 ? drive.sources.get(console).title : "";
        TextView sub = tv(games.size() + T.t(" juegos · ") + (!library.sort().equals("name") ? T.t(library.sort().equals("added") ? "Añadidos recientemente" : library.sort().equals("played") ? "Más jugados" : "Jugados recientemente") : library.descending() ? "Z–A" : "A–Z") + (src.isEmpty() ? "" : T.t(" · de «") + src + "»") + (query.isEmpty() ? "" : " · " + query), 24, muted, fBody);
        sub.setSingleLine(true); sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        if (!gba) {
            LinearLayout nameRow = horizontal();
            if (console == Console.SWITCH) { ImageView mark=new ImageView(this); mark.setScaleType(ImageView.ScaleType.FIT_CENTER); setLogo(mark,console,text); LinearLayout.LayoutParams ml=new LinearLayout.LayoutParams(px(64),px(64)); ml.rightMargin=px(18); nameRow.addView(mark,ml); }
            else if (console != null && !mono) { TextView wm = tv(console.name(), 58, brand(console), fWord); wm.setPadding(0, 0, px(22), 0); nameRow.addView(wm); }
            nameRow.addView(tv(cname, 52, text, fHead)); titles.addView(nameRow);
        } else { TextView big = tv(games.isEmpty() ? cname : games.get(0).title, 46, text, fHead); big.setSingleLine(true); big.setEllipsize(android.text.TextUtils.TruncateAt.END); titles.addView(big); libBigTitle = big; }
        titles.addView(sub); titleRow.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
        String[] names = {T.t("Todos"), T.t("Favoritos"), T.t("Recientes"), T.t("Jugar después")};
        for (int i = 0; i < 4; i++) {
            final int m = i; boolean on = (favorites ? 1 : mode) == i;
            TextView chip = tv(names[i], 25, on ? onAccent() : text, fBody); chip.setGravity(Gravity.CENTER); chip.setPadding(px(30), px(12), px(30), px(12));
            focusableWith(chip, "mode_" + i, f -> { GradientDrawable g = round(on ? (focusRing()) : (th.equals("midnight") ? ov(0x14FFFFFF) : ov(0x22FFFFFF)), 40); if (f) g.setStroke(px(4), th.equals("midnight") ? Color.WHITE : accent); return g; },
                () -> { favorites = false; mode = m; libraryScroll = 0; libraryFocus = ""; lastFocus = "mode_" + m; render(); });
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, px(64)); cp.leftMargin = px(12); titleRow.addView(chip, cp);
        }
        left.addView(titleRow);
        if(console==Console.SWITCH) left.addView(button(T.english()?"Manage Switch games":"Gestionar juegos de Switch","switch_manage",()->{switchShelfReturn="library";route("switch_shelf");}));
        catalogStatus = tv(catalogMessage(), 20, muted, fBody); catalogStatus.setPadding(0, 0, 0, px(10)); left.addView(catalogStatus);
        ScrollView scroll = new ScrollView(this); scroll.setClipToPadding(false); scroll.setFillViewport(true); activeScroll = scroll;
        LinearLayout grid = vertical(); grid.setPadding(px(8), px(8), px(8), px(24)); scroll.addView(grid);
        left.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        content = grid;
        int columns = gba ? 3 : 4; int gap = px(gba ? 26 : 24);
        int panelW = px(gba ? 600 : 560);
        int gridW = screenMetrics().widthPixels - 2 * px(mono ? 80 : 70) - panelW - px(40) - px(16);
        int cardW = (gridW - columns * (gap + px(14))) / columns - 2; int cardH = Math.round(cardW * (gba ? .66f : .72f));
        LinearLayout row = null; int index = 0;
        for (Game game : games) {
            if (index % columns == 0) { row = horizontal(); row.setGravity(Gravity.TOP); grid.addView(row); }
            LinearLayout cell = vertical();
            FrameLayout art = new FrameLayout(this); art.setClipToOutline(true);
            art.setBackground(round(Color.WHITE, 18));
            TextView ph = tv(game.title, 26, 0xFF1A1A2E, fHead); ph.setGravity(Gravity.CENTER); ph.setPadding(px(16), px(12), px(16), px(12)); ph.setMaxLines(3); ph.setEllipsize(android.text.TextUtils.TruncateAt.END);
            art.addView(ph, new FrameLayout.LayoutParams(-1, -1));
            ImageView image = coverImage(art, ph); image.setContentDescription(game.title);
            art.addView(image, new FrameLayout.LayoutParams(-1, -1)); artwork.loadFirst(game, image, "Named_Boxarts", "Named_Titles", "Named_Logos");
            if (library.favorite(game)) { TextView fav = tv("★", 30, 0xFFFFB400, fHead); fav.setPadding(px(10), px(4), px(12), 0); art.addView(fav, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END)); }
            if (library.completed(game)) { TextView done = tv("🏆", 24, Color.WHITE, fBody); done.setPadding(px(8), px(3), px(8), px(3)); done.setBackground(round(0xCC14161E, 12)); FrameLayout.LayoutParams dl = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END); dl.setMargins(0, 0, px(8), px(8)); art.addView(done, dl); }
            cell.addView(art, new LinearLayout.LayoutParams(cardW, Math.round(cardW / coverRatio(game.console))));
            cell.setPadding(px(7), px(7), px(7), px(7));
            final int ringColor = focusRing();
            focusableWith(cell, "game_" + game.id, f -> { GradientDrawable g = round(0, 28); if (f) g.setStroke(px(6), ringColor); return g; }, () -> selectGame(game));
            cell.setOnLongClickListener(v -> { gameMore(game); return true; });
            View.OnFocusChangeListener base = cell.getOnFocusChangeListener();
            cell.setOnFocusChangeListener((v, has) -> { base.onFocusChange(v, has); if (has) showInfo(game); });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2); p.setMargins(gap / 2, gap / 4, gap / 2, gap / 4); row.addView(cell, p); index++;
        }
        if (index == 0) grid.addView(tv(favorites || mode == 1 ? T.t("Guarda juegos con X para verlos aquí.") : mode == 2 ? T.t("Aún no has jugado a nada.") : mode == 3 ? T.t("Elige «Jugar después» en el menú de un juego para guardarlo aquí.") : T.t("No hay juegos que coincidan."), 30, muted, fBody));
        // right panel
        infoPanel = vertical(); infoPanel.setPadding(px(32), px(32), px(32), px(32));
        if (gba) { GradientDrawable g = round(surface, 26); g.setStroke(px(4), ink); infoPanel.setBackground(g); }
        else infoPanel.setBackground(round(th.equals("midnight") ? ov(0x0FFFFFFF) : ov(0x22FFFFFF), 34));
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(panelW, -1); ip.leftMargin = px(40); split.addView(infoPanel, ip);
        Game first = games.isEmpty() ? null : games.get(0);
        if (!libraryFocus.isEmpty()) for (Game g : games) if (("game_" + g.id).equals(libraryFocus)) first = g;
        if (first != null) showInfo(first);
    }
    private TextView libBigTitle;
    private void showInfo(Game game) {
        if (infoPanel == null) return;
        infoPanel.removeAllViews(); focusedGame = game;
        if (libBigTitle != null) libBigTitle.setText(game.title);
        boolean gba = th.equals("gba");
        int[] gc = gameColors(game);
        FrameLayout art = new FrameLayout(this); art.setBackground(gradient(gc[0], gc[1], 28, GradientDrawable.Orientation.TL_BR));
        TextView ph = tv(game.title, 36, Color.WHITE, fHead); ph.setGravity(Gravity.CENTER); ph.setPadding(px(20), px(20), px(20), px(20)); art.addView(ph, new FrameLayout.LayoutParams(-1, -1));
        ImageView image = new ImageView(this); image.setScaleType(ImageView.ScaleType.FIT_CENTER); art.addView(image, new FrameLayout.LayoutParams(-1, -1)); artwork.load(game, image);
        infoPanel.addView(art, new LinearLayout.LayoutParams(-1, px(gba ? 250 : 340)));
        TextView title = tv(game.title, 38, gba ? ink : text, fHead); title.setMaxLines(2); title.setEllipsize(android.text.TextUtils.TruncateAt.END); title.setPadding(0, px(22), 0, 0); infoPanel.addView(title);
        String size = game.fileSize > 0 ? android.text.format.Formatter.formatFileSize(this, game.fileSize) : "—";
        TextView meta = tv(game.console.title + " · " + (game.console==Console.SWITCH ? (game.fileName.isEmpty()?"Switch Native":"v"+game.fileName) : size), 24, gba ? 0xFF5A5A70 : muted, fBody); meta.setPadding(0, px(8), 0, px(10)); infoPanel.addView(meta);
        TextView desc = tv(game.description.isEmpty() ? T.t("Sin descripción disponible") : game.description, 24, gba ? 0xFF3A3A50 : muted, fBody); desc.setMaxLines(4); desc.setEllipsize(android.text.TextUtils.TruncateAt.END); infoPanel.addView(desc, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout chips = horizontal(); chips.setPadding(0, px(10), 0, px(14));
        if(game.fileSize>0 || game.console!=Console.SWITCH) chips.addView(pill(T.t("Tamaño ") + size, 22, gba ? ink : text, gba ? ov(0x14FFFFFF) : ov(0x14FFFFFF)));
        TextView core = pill(T.t("Núcleo ") + coreName(game.console), 22, gba ? ink : text, gba ? ov(0x14FFFFFF) : ov(0x14FFFFFF));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2); cp.leftMargin = px(12); chips.addView(core, cp);
        infoPanel.addView(chips);
        LinearLayout actions = horizontal();
        TextView play = primary(T.t("▶  Jugar"), "panel_play", () -> startPlay(game));
        play.setSingleLine(true); play.setPadding(px(12), 0, px(12), 0); play.setTextSize(TypedValue.COMPLEX_UNIT_PX, 28 * u);
        actions.addView(play, new LinearLayout.LayoutParams(0, px(92), 1));
        TextView infoBtn = tv("i", 40, gba ? ink : text, fHead); infoBtn.setGravity(Gravity.CENTER); infoBtn.setContentDescription(T.t("Más información"));
        focusableWith(infoBtn, "panel_info", f -> { GradientDrawable g = round(ov(0x14FFFFFF), 26); if (f) g.setStroke(px(5), focusRing()); return g; }, () -> showFullInfo(game));
        LinearLayout.LayoutParams ip2 = new LinearLayout.LayoutParams(px(80), px(92)); ip2.leftMargin = px(10); actions.addView(infoBtn, ip2);
        TextView star = tv(library.favorite(game) ? "★" : "☆", 40, gba ? ink : text, fHead); star.setGravity(Gravity.CENTER);
        focusableWith(star, "panel_fav", f -> { GradientDrawable g = round(gba ? ov(0x14FFFFFF) : ov(0x14FFFFFF), 26); if (f) g.setStroke(px(5), focusRing()); return g; }, () -> { library.toggleFavorite(game); libraryFocus = "game_" + game.id; lastFocus = "panel_fav"; render(); });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(px(80), px(92)); sp.leftMargin = px(10); actions.addView(star, sp);
        TextView more = tv("⋯", 40, gba ? ink : text, fHead); more.setGravity(Gravity.CENTER); more.setContentDescription(T.t("Más opciones"));
        focusableWith(more, "panel_more", f -> { GradientDrawable g = round(ov(0x14FFFFFF), 26); if (f) g.setStroke(px(5), focusRing()); return g; }, () -> gameMore(game));
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(px(80), px(92)); mp.leftMargin = px(10); actions.addView(more, mp);
        infoPanel.addView(actions);
    }
    // ------------------------------------------------------------------ more options: screenshots, home screen shortcut
    private boolean freshStart;   // "Play from the start": don't load where you left off
    private String assistGame = "", assistRoot = null;   // Friend assist: game id + separate save folder (null = your own, no Telegram check)
    private void playAssist(Game g, String root) { assistGame = g.id; assistRoot = root; freshStart = false; startPlay(g); }
    private final GameMenu.Host menuHost = new GameMenu.Host() {
        @Override public void refresh() { if (isFinishing()) return; rememberLibrary(); library = new Library(MainActivity.this); render(); }
        @Override public void play(Game g, boolean fresh) { freshStart = fresh; startPlay(g); }
        @Override public void shots(Game g) { showShots(g); }
        @Override public void pin(Game g) { pinShortcut(g); }
        @Override public void openCollection(String name) { collection = name; console = null; favorites = false; mode = 0; query = ""; libraryFocus = ""; libraryScroll = 0; route("library"); }
        @Override public void open(Game g) { collection = null; console = g.console; favorites = false; mode = 0; query = ""; libraryFocus = "game_" + g.id; libraryScroll = 0; route("library"); }
    };
    private String collection;   // the library shows only this collection
    private void gameMore(Game game) { gameMore(game, false); }
    private void gameMore(Game game, boolean recent) { GameMenu.show(this, game, library, drive, recent, menuHost); }
    private void pinShortcut(Game game) {
        if (android.os.Build.VERSION.SDK_INT < 26) return;
        android.content.pm.ShortcutManager sm = getSystemService(android.content.pm.ShortcutManager.class);
        android.graphics.drawable.Icon icon = null;
        try { java.io.File f = artwork.cachedCover(game); if (f != null) { android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeFile(f.getPath());
            if (b != null) { int s = Math.min(b.getWidth(), b.getHeight()); android.graphics.Bitmap sq = android.graphics.Bitmap.createBitmap(b, (b.getWidth() - s) / 2, (b.getHeight() - s) / 2, s, s);
                icon = android.graphics.drawable.Icon.createWithAdaptiveBitmap(android.graphics.Bitmap.createScaledBitmap(sq, 432, 432, true)); } } } catch (Exception ignored) { }
        if (icon == null) icon = android.graphics.drawable.Icon.createWithResource(this, R.drawable.app_icon);
        Intent open = new Intent(this, MainActivity.class).setAction(Intent.ACTION_VIEW).putExtra("play_game", game.id).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        android.content.pm.ShortcutInfo info = new android.content.pm.ShortcutInfo.Builder(this, "game_" + Integer.toHexString(game.id.hashCode()))
            .setShortLabel(game.title.length() > 24 ? game.title.substring(0, 24) : game.title).setLongLabel(game.title).setIcon(icon).setIntent(open).build();
        sm.requestPinShortcut(info, null);
    }
    @Override protected void onNewIntent(Intent intent) { super.onNewIntent(intent); setIntent(intent); playFromShortcut(); }
    /** A home screen shortcut opens its game straight away. */
    private void playFromShortcut() {
        String id = getIntent() == null ? null : getIntent().getStringExtra("play_game");
        if (id == null) return;
        getIntent().removeExtra("play_game");
        if (getIntent().getBooleanExtra("play_fresh", false)) { freshStart = true; getIntent().removeExtra("play_fresh"); }
        for (Game g : library.games) if (g.id.equals(id)) { console = g.console; page = "library"; render(); startWhenReady(g, 0); return; }
        Toast.makeText(this, T.t("Ese juego ya no está en tu biblioteca."), Toast.LENGTH_LONG).show();
    }
    /** Telegram games wait (up to ~20 s) for the Telegram connection before starting. */
    private void startWhenReady(Game g, int tries) {
        if (g.telegramAccount == 0 || drive.ready() || tries > 40) { startPlay(g); return; }
        root.postDelayed(() -> startWhenReady(g, tries + 1), 500);
    }
    private void showShots(Game game) {
        LinearLayout grid = vertical(); grid.setPadding(dp(8), dp(8), dp(8), dp(8));
        TextView status = tv(T.t("Cargando capturas…"), 26, 0xFF8C93A8, fBody); grid.addView(status);
        ScrollView sv = new ScrollView(this); sv.addView(grid);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(T.t("Capturas · ") + game.title).setView(sv).setNegativeButton(T.t("Cerrar"), null).create();
        dialog.show();
        if (!drive.ready()) { status.setText(T.t("Conecta TirsoDrive para ver las capturas.")); return; }
        drive.listShots(game.id, (list, err) -> {
            if (!dialog.isShowing()) return;
            if (list == null || list.isEmpty()) { status.setText(err != null ? err : T.t("Aún no hay capturas de este juego. En el juego: menú > Captura de pantalla, o Select + R1.")); return; }
            status.setText(list.size() + T.t(" capturas"));
            LinearLayout row = null; int i = 0;
            for (TirsoDrive.Shot s : list) {
                if (i++ % 2 == 0) { row = horizontal(); grid.addView(row); }
                ImageView iv = new ImageView(this); iv.setScaleType(ImageView.ScaleType.CENTER_CROP); iv.setBackgroundColor(0xFF1A1E2B);
                iv.setFocusable(true); iv.setClickable(true);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(110), 1); lp.setMargins(dp(4), dp(4), dp(4), dp(4)); row.addView(iv, lp);
                drive.downloadPicture(s.thumbId, (path, e) -> { if (path != null) iv.setImageBitmap(android.graphics.BitmapFactory.decodeFile(path)); });
                iv.setOnClickListener(v -> drive.downloadPicture(s.fullId, (path, e) -> {
                    if (path == null) return; ImageView big = new ImageView(this); big.setAdjustViewBounds(true); big.setImageBitmap(android.graphics.BitmapFactory.decodeFile(path));
                    AlertDialog.Builder b = new AlertDialog.Builder(this).setView(big).setPositiveButton(T.t("Cerrar"), null);
                    if (BuildConfig.PHONE) b.setNeutralButton(T.t("Compartir"), (d, w) -> Screenshots.shareToApps(this, path, game.title));
                    if (drive.friendsChat() != 0) b.setNegativeButton(T.t("Enviar al grupo de amigos"), (d, w) -> Screenshots.shareToFriends(this, drive, path, game.title));
                    b.show();
                }));
            }
            if (row != null && row.getChildCount() == 1) row.addView(new View(this), new LinearLayout.LayoutParams(0, dp(110), 1));
        });
    }
    private void showFullInfo(Game game) { GameMenu.info(this, game); }
    private void selectGame(Game game) {
        libraryFocus = "game_" + game.id; showInfo(game);
        if (infoPanel != null) { View play = infoPanel.findViewWithTag("panel_play"); if (play != null) play.requestFocusFromTouch(); }
    }
    private void startPlay(Game game) {
        if (game.console == Console.SWITCH) { selected=game; freshStart=false; if(PeanutsShelf.launch(this,SwitchLibrary.titleId(game),dockedTV()?dockPanel.getDisplayId():-1)) {switchLaunchPending=true;library.addRecent(game);} return; }
        if (!BuildConfig.PHONE) Remote.loading(game);
        selected = game; drive.inspectFile(game); playSelected();
    }
    private void loadingScreen() {
        boolean gba = th.equals("gba");
        LinearLayout center = vertical(); center.setGravity(Gravity.CENTER_HORIZONTAL); body.addView(center, new LinearLayout.LayoutParams(-1, -1));
        TextView wm = tv(selected.console.name(), 66, brand(selected.console), fWord); wm.setPadding(0, px(10), 0, px(22)); center.addView(wm);
        int[] gc = gameColors(selected);
        FrameLayout art = new FrameLayout(this); art.setBackground(gradient(gc[0], gc[1], 30, GradientDrawable.Orientation.TL_BR));
        TextView ph = tv(selected.title, 44, Color.WHITE, fHead); ph.setGravity(Gravity.CENTER); ph.setPadding(px(30), px(30), px(30), px(30)); art.addView(ph, new FrameLayout.LayoutParams(-1, -1));
        ImageView image = new ImageView(this); image.setScaleType(ImageView.ScaleType.FIT_CENTER); art.addView(image, new FrameLayout.LayoutParams(-1, -1)); artwork.load(selected, image);
        center.addView(art, new LinearLayout.LayoutParams(px(600), px(330)));
        TextView t = tv(selected.title, 40, text, fHead); t.setPadding(0, px(22), 0, 0); center.addView(t);
        loadingTitle = tv(T.t("Cargando…"), 30, muted, fBody); loadingTitle.setPadding(0, px(6), 0, px(18)); center.addView(loadingTitle);
        playProgress = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal); playProgress.setMax(1000);
        GradientDrawable track = round(th.equals("gba") ? ov(0x22FFFFFF) : ov(0x22FFFFFF), 12);
        android.graphics.drawable.ClipDrawable fill = new android.graphics.drawable.ClipDrawable(gradient(th.equals("midnight") ? 0xFF2DE2C8 : accent, th.equals("midnight") ? 0xFF2A9BFF : accent, 12, GradientDrawable.Orientation.LEFT_RIGHT), Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL);
        android.graphics.drawable.LayerDrawable ld = new android.graphics.drawable.LayerDrawable(new Drawable[]{track, fill}); ld.setId(0, android.R.id.background); ld.setId(1, android.R.id.progress);
        playProgress.setProgressDrawable(ld);
        center.addView(playProgress, new LinearLayout.LayoutParams(px(760), px(22)));
        downloadLabel = tv("", 26, muted, fBody); downloadLabel.setPadding(0, px(14), 0, px(8)); center.addView(downloadLabel);
        stepsRow = horizontal(); stepsRow.setPadding(0, px(8), 0, px(20)); center.addView(stepsRow);
        TextView cancel = tv("B  " + T.t("Cancelar descarga"), 28, text, fHead); cancel.setPadding(px(34), px(14), px(34), px(14));
        focusableWith(cancel, "cancel_load", f -> { GradientDrawable g = round(th.equals("midnight") ? ov(0x14FFFFFF) : ov(0x22FFFFFF), 30); if (f) g.setStroke(px(4), th.equals("midnight") ? accent : text); return g; }, this::backToLibrary);
        center.addView(cancel);
        TextView note = tv(T.t("La ROM se elimina de esta TV al salir"), 22, muted, fBody); note.setPadding(0, px(14), 0, 0); center.addView(note);
        for (int i = 0; i < center.getChildCount(); i++) {
            View k = center.getChildAt(i); ViewGroup.LayoutParams lp0 = k.getLayoutParams();
            LinearLayout.LayoutParams lp = lp0 instanceof LinearLayout.LayoutParams ? (LinearLayout.LayoutParams) lp0 : new LinearLayout.LayoutParams(-2, -2);
            lp.gravity = Gravity.CENTER_HORIZONTAL; if (lp.width == -1) lp.width = -2; k.setLayoutParams(lp);
            if (k instanceof TextView) ((TextView) k).setGravity(Gravity.CENTER);
        }
        updateDownload();
    }
    private TextView loadingTitle; private LinearLayout stepsRow; private Game focusedGame; private long lastBytes, lastBytesAt; private double speed;
    private void setSteps(int active) {
        if (stepsRow == null) return; stepsRow.removeAllViews();
        String[] names = {T.t("Descargar de Telegram"), T.t("Restaurar partidas"), T.t("Iniciar núcleo"), T.t("Jugar")};
        for (int i = 0; i < names.length; i++) {
            TextView s = tv((i < active ? "✓ " : i == active ? "● " : "○ ") + names[i], 22, i <= active ? text : muted, fBody); s.setPadding(px(18), 0, px(18), 0); stepsRow.addView(s);
        }
    }
    private void updateDownload() {
        if (selected == null || selected.telegramAccount == 0 || downloadLabel == null) return;
        if (updateDisc()) return;
        org.drinkless.tdlib.TdApi.File file = drive.file(selected);
        if (file != null && file.local.isDownloadingCompleted) {
            setSteps(1); playProgress.setProgress(1000); downloadLabel.setText(T.t("Listo"));
            if (pendingPlay.equals(selected.id) && page.equals("loading")) { pendingPlay = ""; playDownloaded(file.local.path); }
        } else if (file != null && file.local.isDownloadingActive) {
            long total = Math.max(1, Math.max(file.size, file.expectedSize)), done = file.local.downloadedSize;
            long now = android.os.SystemClock.elapsedRealtime();
            if (lastBytesAt != 0 && now > lastBytesAt && done >= lastBytes) { double inst = (done - lastBytes) * 1000.0 / (now - lastBytesAt); speed = speed == 0 ? inst : speed * .7 + inst * .3; }
            lastBytes = done; lastBytesAt = now;
            setSteps(0); playProgress.setProgress((int) (done * 1000 / total));
            String a = android.text.format.Formatter.formatFileSize(this, done), b = android.text.format.Formatter.formatFileSize(this, total);
            downloadLabel.setText(a + T.t(" de ") + b + (speed > 0 ? " · " + android.text.format.Formatter.formatFileSize(this, (long) speed) + "/s" : "") + " · " + (int) (done * 100 / total) + "%");
        } else {
            setSteps(0); downloadLabel.setText(drive.error.isEmpty() ? T.t("Preparando tu juego…") : drive.error);
        }
    }
    private void playSelected() {
        if (selected == null) return;
        if (TemporaryRoms.busy()) { String id = selected.id; root.postDelayed(() -> { if (selected != null && selected.id.equals(id)) playSelected(); }, 120); return; }
        org.drinkless.tdlib.TdApi.File file = drive.file(selected);
        if (file != null && file.local.isDownloadingCompleted) { playDownloaded(file.local.path); return; }
        String cached = cachedRom(selected); if (cached != null) { playDownloaded(cached); return; }
        if (selected.id.startsWith("local:")) { Toast.makeText(this, T.t("Ese archivo ya no está en tu teléfono. Busca juegos de nuevo en Ajustes."), Toast.LENGTH_LONG).show(); return; }
        if (!drive.owns(selected)) { connectScreen(); return; }
        if (PhoneGames.wifiOnly(this) && !PhoneGames.onWifi(this)) { Toast.makeText(this, T.t("Solo Wi-Fi está activado: conéctate a una red Wi-Fi para descargar este juego."), Toast.LENGTH_LONG).show(); return; }
        pendingPlay = selected.id; lastBytes = 0; lastBytesAt = 0; speed = 0; rememberLibrary(); page = "loading"; lastFocus = "cancel_load"; render();
        drive.download(selected); updateDownload();
    }
    private void refreshCatalog() {
        if(drive.stage==TirsoDrive.Stage.READY){
            boolean assigned=false;for(TirsoDrive.Source s:drive.sources.values())if(s.chatId!=0)assigned=true;
            if(!assigned){connectScreen();return;}
            if(console!=null&&!favorites)drive.refresh(console);else drive.sync();Toast.makeText(this,drive.syncing?T.t("Actualizando colección…"):drive.status,Toast.LENGTH_SHORT).show();
        }
        else connectScreen();
    }
    private void sortGames() {
        String[] keys={"name","name_desc","added","played","recent"};
        String[] labels={T.t("Nombre A-Z"),T.t("Nombre Z-A"),T.t("Añadidos recientemente"),T.t("Más jugados"),T.t("Jugados recientemente")};
        String now=library.sort().equals("name")&&library.descending()?"name_desc":library.sort();
        new AlertDialog.Builder(this).setTitle(T.t("Ordenar por"))
            .setSingleChoiceItems(labels,java.util.Arrays.asList(keys).indexOf(now),(dialog,which)->{
                String k=keys[which];if(k.startsWith("name")){library.sort("name");library.descending(k.equals("name_desc"));}else library.sort(k);
                libraryScroll=0;lastFocus="sort";dialog.dismiss();render();
            }).setNegativeButton(T.t("Cancelar"),null).show();
    }
    private String cachedRom(Game game){
        if(game.id.startsWith("local:")){String p=PhoneGames.path(this,game.id);return p!=null&&new java.io.File(p).isFile()?p:null;}
        String path=getSharedPreferences("downloaded_roms",MODE_PRIVATE).getString(game.id,null);
        if(path==null)return null;
        try{java.io.File f=new java.io.File(path).getCanonicalFile();return f.isFile()&&f.getPath().startsWith(getFilesDir().getCanonicalPath()+java.io.File.separator)?f.getPath():null;}
        catch(java.io.IOException e){return null;}
    }
    // BIN/CUE discs: the .cue is downloaded first, then the tracks it lists; the player gets all of them.
    private java.util.List<Object[]> discParts;   // {file name, file id}
    private String discFor="",discCue="",discJson=null;
    private void prepareDisc(String cuePath){
        java.util.ArrayList<String> names=new java.util.ArrayList<>();
        try{for(String line:new String(java.nio.file.Files.readAllBytes(new java.io.File(cuePath).toPath()),StandardCharsets.UTF_8).split("\\r?\\n")){
            java.util.regex.Matcher m=java.util.regex.Pattern.compile("^\\s*FILE\\s+\"?(.+?)\"?\\s+\\S+\\s*$",java.util.regex.Pattern.CASE_INSENSITIVE).matcher(line);
            if(m.find()){String n=new java.io.File(m.group(1).replace('\\','/')).getName();if(!names.contains(n))names.add(n);}
        }}catch(Exception e){Toast.makeText(this,T.t("No se pudo leer el archivo .cue"),Toast.LENGTH_LONG).show();return;}
        if(names.isEmpty()){Toast.makeText(this,T.t("El archivo .cue no lista ninguna pista"),Toast.LENGTH_LONG).show();return;}
        Game game=selected;discFor=game.id;discCue=cuePath;discJson=null;discParts=null;
        pendingPlay=game.id;page="loading";lastFocus="cancel_load";render();
        drive.findParts(game,names,(list,error)->{
            if(selected!=game||!discFor.equals(game.id))return;
            if(error!=null||list==null){pendingPlay="";discFor="";Toast.makeText(this,error==null?T.t("No se encontraron las pistas del disco"):error,Toast.LENGTH_LONG).show();backToLibrary();return;}
            discParts=new java.util.ArrayList<>();
            for(int i=0;i<list.size();i++){discParts.add(new Object[]{names.get(i),list.get(i).id});if(!list.get(i).local.isDownloadingCompleted)drive.downloadPart(list.get(i).id);}
            updateDownload();
        });
    }
    /** Progress of the disc's tracks; true while they are still coming. */
    private boolean updateDisc(){
        if(selected==null||!discFor.equals(selected.id)||discJson!=null)return false;
        if(discParts==null){if(downloadLabel!=null)downloadLabel.setText(T.t("Buscando las pistas del disco…"));return true;}   // still looking (don't start the .cue again)
        long total=0,done=0;boolean all=true;org.json.JSONArray arr=new org.json.JSONArray();
        for(Object[] p:discParts){org.drinkless.tdlib.TdApi.File f=drive.part((Integer)p[1]);if(f==null){all=false;continue;}
            long size=Math.max(1,Math.max(f.size,f.expectedSize));total+=size;done+=f.local.isDownloadingCompleted?size:f.local.downloadedSize;
            if(!f.local.isDownloadingCompleted||!new java.io.File(f.local.path).isFile())all=false;
            else{try{arr.put(new org.json.JSONObject().put("name",(String)p[0]).put("path",f.local.path));}catch(org.json.JSONException ignored){}}}
        if(all){discJson=arr.toString();if(pendingPlay.equals(selected.id)&&page.equals("loading"))playDownloaded(discCue);return true;}
        setSteps(0);playProgress.setProgress((int)(done*1000/Math.max(1,total)));
        downloadLabel.setText(T.t("Pistas del disco: ")+android.text.format.Formatter.formatFileSize(this,done)+T.t(" de ")+android.text.format.Formatter.formatFileSize(this,total)+" · "+(int)(done*100/Math.max(1,total))+"%");
        return true;
    }
    private void playDownloaded(String path){
        if(path.toLowerCase(java.util.Locale.ROOT).endsWith(".cue")&&!(discCue.equals(path)&&discJson!=null&&selected!=null&&discFor.equals(selected.id))){prepareDisc(path);return;}
        String parts=path.toLowerCase(java.util.Locale.ROOT).endsWith(".cue")?discJson:null;
        if(PhoneGames.keep(this)&&selected!=null&&selected.telegramAccount!=0){PhoneGames.remember(this,selected,path);
            if(parts!=null)try{org.json.JSONArray a=new org.json.JSONArray(parts);for(int i=0;i<a.length();i++){String tp=a.getJSONObject(i).getString("path");PhoneGames.remember(this,new Game(selected.id+"#"+i,selected.title,selected.console,"",""),tp);}}catch(Exception ignored){}}
        pendingPlay="";library.addRecent(selected);page="library";lastFocus="game_"+selected.id;libraryFocus=lastFocus;render();
        Intent intent=new Intent(this,Console.ownProcess(selected.console)?GameActivityN64.class:GameActivity.class).putExtra("rom",path).putExtra("filename",selected.fileName).putExtra("title",selected.title).putExtra("description",selected.description).putExtra("console",selected.console.name()).putExtra("cover",selected.coverName).putExtra("gameid",selected.id).putExtra("meta",GameMeta.info(this,selected).toString()).putExtra("fileId",selected.fileId).putExtra("account",selected.telegramAccount);
        if(dockedTV()) intent.putExtra("dockDisplay",dockPanel.getDisplayId());
        if(parts!=null)intent.putExtra("parts",parts);
        if(freshStart){intent.putExtra("fresh",true);freshStart=false;}
        boolean assist=assistGame.equals(selected.id);String aRoot=assistRoot;assistGame="";assistRoot=null;
        if(assist&&aRoot!=null)intent.putExtra("saveroot",aRoot);
        drive.playing(selected);
        if(assist){startActivity(intent);return;}
        launchWithNewestSave(intent,selected);
    }
    /** Before a game starts: if Telegram has a newer save of it (from the TV or another phone), it is restored first. */
    private void launchWithNewestSave(Intent intent,Game game){
        String sha=SaveBackups.shaOf(this,game.id);
        if(sha==null||!drive.ready()){startActivity(intent);return;}
        final boolean[] state={false,false};   // started, restoring
        Runnable go=()->{if(state[0])return;state[0]=true;startActivity(intent);};
        root.postDelayed(()->{if(!state[1])go.run();},7000);
        Toast.makeText(this,T.t("Buscando tu partida más reciente…"),Toast.LENGTH_SHORT).show();
        SaveBackups.pullNewest(this,drive,game.console,sha,()->{if(state[0])return false;state[1]=true;return true;},
            msg->{if(msg!=null)Toast.makeText(this,msg,Toast.LENGTH_LONG).show();go.run();return kotlin.Unit.INSTANCE;});
    }
    private void search() {
        EditText input = new EditText(this); input.setSingleLine(true); input.setText(query); input.setHint(T.t("Nombre del juego"));
        new AlertDialog.Builder(this).setTitle(T.t("Buscar juego")).setView(input)
                .setPositiveButton(T.t("Buscar"), (d,w) -> { query = input.getText().toString().trim();libraryScroll=0;libraryFocus="";lastFocus="search";if(!page.equals("library")){page="library";if(console==null&&!favorites){/* all consoles */}}render(); })
                .setNegativeButton(T.t("Cancelar"), null).show();
    }
    private LinearLayout sRow() { LinearLayout r = horizontal(); r.setClipChildren(false); r.setClipToPadding(false); content.addView(r, new LinearLayout.LayoutParams(-1, -2)); return r; }
    private void sSection(String title) {
        TextView t = tv(mono ? title.toUpperCase(java.util.Locale.ROOT) : title, mono ? 22 : 28, mono ? muted : text, mono ? fMono : fHead);
        if (mono) t.setLetterSpacing(.14f); t.setPadding(px(10), px(20), 0, px(6)); content.addView(t);
    }
    private Drawable cardBg(boolean f) {
        GradientDrawable g;
        if (th.equals("midnight")) { g = gradient(ov(0x1AFFFFFF), ov(0x0DFFFFFF), 28, GradientDrawable.Orientation.TL_BR); g.setStroke(px(f ? 4 : 1.5f), f ? accent : ov(0x1FFFFFFF)); }
        else if (th.equals("tiles")) { g = round(f ? ov(0x44FFFFFF) : ov(0x24FFFFFF), 30); if (f) g.setStroke(px(5), tilesRing); }
        else { g = round(f ? (dark ? 0xFF33335A : 0xFFEDE6FF) : surface, 24); g.setStroke(px(f ? 5 : 3.5f), f ? accent : ink); }
        return g;
    }
    private void sCard(LinearLayout row, String title, String value, String code, int tint, String tag, Runnable action) {
        LinearLayout card = horizontal(); card.setPadding(px(22), px(14), px(22), px(14));
        TextView badge = tv(code, 24, Color.WHITE, fMono); badge.setGravity(Gravity.CENTER); badge.setBackground(gradient(tint, shade(tint, .72f), 16, GradientDrawable.Orientation.TL_BR));
        card.addView(badge, new LinearLayout.LayoutParams(px(68), px(68)));
        LinearLayout col = vertical(); col.setPadding(px(22), 0, 0, 0);
        TextView t = tv(title, 28, text, fHead); t.setSingleLine(true); t.setEllipsize(android.text.TextUtils.TruncateAt.END); col.addView(t);
        TextView v = tv(value, 22, muted, fBody); v.setSingleLine(true); v.setEllipsize(android.text.TextUtils.TruncateAt.END); v.setPadding(0, px(4), 0, 0); col.addView(v);
        card.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
        focusableWith(card, tag, this::cardBg, action);
        View.OnFocusChangeListener base = card.getOnFocusChangeListener();
        card.setOnFocusChangeListener((x, has) -> { base.onFocusChange(x, has); x.setScaleX(1f); x.setScaleY(1f); });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, px(104), 1); p.setMargins(px(10), px(6), px(10), px(6)); row.addView(card, p);
    }
    private void sFiller(LinearLayout row, int n) { for (int i = 0; i < n; i++) row.addView(new View(this), new LinearLayout.LayoutParams(0, px(104), 1)); }
    // ------------------------------------------------------------------ Settings: grouped rows (same look as the phone app)
    private int listSurface() { return th.equals("gba") && !dark ? Color.WHITE : th.equals("midnight") ? ov(0x14FFFFFF) : surface; }
    /** A titled group: the section name, then a rounded card the rows go into. */
    private LinearLayout sGroup(String title) {
        TextView t = tv(title.toUpperCase(java.util.Locale.ROOT), 21, muted, fMono); t.setLetterSpacing(.12f); t.setPadding(px(8), px(26), 0, px(10)); content.addView(t);
        LinearLayout g = vertical(); g.setPadding(0, px(4), 0, px(4)); g.setClipChildren(false); g.setClipToPadding(false);
        GradientDrawable bg = round(listSurface(), 28); if (th.equals("gba")) bg.setStroke(px(3), ink); g.setBackground(bg);
        content.addView(g, new LinearLayout.LayoutParams(-1, -2));
        return g;
    }
    /** One row: colored dot, title, value under it, and a switch or a chevron. */
    private void sItem(LinearLayout g, String title, String value, String tag, int color, Boolean toggle, Runnable click) {
        if (g.getChildCount() > 0) { View line = new View(this); line.setBackgroundColor(ov(0x14FFFFFF) == 0 ? 0x22808080 : (dark ? 0x1FFFFFFF : 0x1F000000)); LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, px(2))); lp.leftMargin = px(96); g.addView(line, lp); }
        LinearLayout r = horizontal(); r.setGravity(Gravity.CENTER_VERTICAL); r.setPadding(px(28), px(20), px(28), px(20));
        View dot = new View(this); dot.setBackground(round(color, 14)); r.addView(dot, new LinearLayout.LayoutParams(px(46), px(46)));
        LinearLayout tx = vertical(); tx.setPadding(px(24), 0, px(16), 0);
        tx.addView(tv(title, 30, text, fBody));
        if (value != null && !value.isEmpty()) { TextView v = tv(value, 22, muted, fBody); v.setPadding(0, px(4), 0, 0); tx.addView(v); }
        r.addView(tx, new LinearLayout.LayoutParams(0, -2, 1));
        if (toggle != null) {
            FrameLayout track = new FrameLayout(this); track.setBackground(round(toggle ? 0xFF22C55E : (dark ? 0x33FFFFFF : 0x22000000), 24));
            View knob = new View(this); knob.setBackground(round(Color.WHITE, 18));
            FrameLayout.LayoutParams kp = new FrameLayout.LayoutParams(px(36), px(36), (toggle ? Gravity.END : Gravity.START) | Gravity.CENTER_VERTICAL); kp.setMargins(px(6), 0, px(6), 0); track.addView(knob, kp);
            r.addView(track, new LinearLayout.LayoutParams(px(88), px(48)));
        } else r.addView(tv("›", 40, muted, fBody));
        focusableWith(r, tag, f -> { GradientDrawable d = round(0, 24); if (f) d.setStroke(px(5), focusRing()); return d; }, click);
        View.OnFocusChangeListener base = r.getOnFocusChangeListener(); r.setOnFocusChangeListener((x, has) -> { base.onFocusChange(x, has); x.setScaleX(1f); x.setScaleY(1f); });
        g.addView(r, new LinearLayout.LayoutParams(-1, -2));
    }
    /** The settings column, centered at a comfortable reading width. */
    private void sPage(String title) {
        ScrollView scroll = new ScrollView(this); scroll.setClipToPadding(false); scroll.setFillViewport(true); activeScroll = scroll;
        FrameLayout wrap = new FrameLayout(this); wrap.setClipChildren(false);
        content = vertical(); content.setPadding(px(6), 0, px(6), px(30)); content.setClipChildren(false);
        wrap.addView(content, new FrameLayout.LayoutParams(Math.min(px(1180), screenMetrics().widthPixels - px(160)), -2, Gravity.CENTER_HORIZONTAL));
        scroll.addView(wrap);
        if (!mono) { TextView h = tv(title, 50, text, fHead); h.setPadding(px(10), px(4), 0, 0); content.addView(h); }
        body.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    }
    private String switchShelfReturn="settings";
    private void pickPeanutsFolder() {
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), 84);
        } catch (RuntimeException e) {
            Toast.makeText(this,"Selector de carpetas no disponible",Toast.LENGTH_LONG).show();
        }
    }
    private void switchShelf() {
        sPage("Nintendo Switch");
        LinearLayout group=sGroup("Nintendo Switch");
        sItem(group,T.english()?"Add game":"Añadir juego",T.english()?"Select your own game files":"Selecciona tus archivos de juego","switch_add",0xFFE60035,null,()->PeanutsShelf.openAdd(this));
        sItem(group,T.english()?"Preparation queue":"Cola de preparación",T.english()?"Game preparation and shader progress":"Preparación y progreso de sombreadores","switch_builds",0xFFE60035,null,()->PeanutsShelf.openBuilds(this));
        sItem(group,T.english()?"Build kits":"Kits de compilación",T.english()?"Download, import and manage signed .pnk kits":"Descarga, importa y gestiona kits .pnk firmados","switch_kits",0xFFE60035,null,()->PeanutsShelf.openKits(this));
        sItem(group,T.english()?"Graphics and GPU driver":"Gráficos y controlador GPU","", "switch_graphics",0xFFE60035,null,()->PeanutsShelf.openSettingsSection(this,"GPU driver"));
        sItem(group,T.english()?"Controllers":"Mandos","", "switch_controls",0xFFE60035,null,()->PeanutsShelf.openSettingsSection(this,"Controllers"));
        sItem(group,T.english()?"Keys and firmware":"Claves y firmware","", "switch_firmware",0xFFE60035,null,()->PeanutsShelf.openSettingsSection(this,"Firmware"));
        sItem(group,T.english()?"Game folders":"Carpetas de juegos","", "switch_folders",0xFFE60035,null,()->PeanutsShelf.openSettingsSection(this,"Game folder"));
        sItem(group,T.english()?"Advanced settings":"Ajustes avanzados",T.english()?"All runtime options and credits":"Todas las opciones del motor y créditos","switch_settings",0xFFE60035,null,()->PeanutsShelf.openSettings(this));
        sItem(group,"Importar juegos y partidas","Transferir packs y partidas","switch_migrate",0xFFE60035,null,()->PeanutsShelf.openMigration(this));
        String folder=getSharedPreferences("dock",MODE_PRIVATE).getString("peanutsTree",null);
        sItem(group,"Carpeta Frontend",folder==null?"En Switch, usa Settings › Library › Add folder › Frontend. Elige aquí la misma carpeta desde el teléfono.":"Cambiar carpeta desde el teléfono","switch_folder",0xFFE60035,null,this::pickPeanutsFolder);
        sItem(group,"Actualizar juegos","Leer la biblioteca integrada","switch_scan",0xFF4BB6F0,null,()->{library=new Library(this);render();});

    }

    private void settings() {
        sPage(T.t("Ajustes"));
        if (dockedTV()) {
            LinearLayout dockGroup=sGroup("RetroStream Dock");
            sItem(dockGroup,"Dock Mode","HDMI · Panel","s_dock",0xFF7A4DFF,null,()->dockPanel.settings());
            sItem(dockGroup,"Nintendo Switch","Switch Native","s_peanuts",0xFFE60035,null,()->{switchShelfReturn="settings";route("switch_shelf");});
        }
        LinearLayout a = sGroup(T.t("Apariencia"));
        sItem(a, T.t("Tema"), T.t(themeName()), "visual_theme", 0xFF7A4DFF, null, () -> {
            String[] themes = {"Consola completa", "Moderno", "Mosaico", "GBA clásico"};
            String[] shown = new String[themes.length]; for (int i = 0; i < themes.length; i++) shown[i] = T.t(themes[i]);
            int current = java.util.Arrays.asList(themes).indexOf(themeName());
            new AlertDialog.Builder(this).setTitle(T.t("Tema visual")).setSingleChoiceItems(shown, current, (d, w) -> { library.theme(themes[w]); d.dismiss(); lastFocus = "visual_theme"; render(); }).show();
        });
        sItem(a, T.t("Modo oscuro"), null, "color_mode", 0xFF4DB36B, dark, () -> { library.dark(th, !dark); lastFocus = "color_mode"; render(); });
        sItem(a, T.t("Logotipos"), logoStyle().equals("color") ? T.t("Logos a color") : logoStyle().equals("mono") ? T.t("Logos monocromo") : T.t("Texto"), "logo_mode", 0xFFFF9A2E, null,
            () -> { String n = logoStyle().equals("color") ? "mono" : logoStyle().equals("mono") ? "text" : "color"; getSharedPreferences("ui", MODE_PRIVATE).edit().putString("logo_style", n).apply(); lastFocus = "logo_mode"; render(); });
        sItem(a, "Idioma / Language", T.english() ? "English" : "Español", "language", 0xFF2AA8FF, null, () -> {
            String[] codes = {"es", "en"}; String[] names = {"Español", "English"};
            new AlertDialog.Builder(this).setTitle("Idioma / Language").setSingleChoiceItems(names, T.english() ? 1 : 0, (d, w) -> { T.set(this, codes[w]); d.dismiss(); recreate(); }).show();
        });
        sItem(a, T.t("Pantalla de inicio"), T.t("Qué secciones se muestran"), "home_layout", 0xFF14C9AA, null, () -> route("home_layout"));

        LinearLayout b = sGroup(T.t("Biblioteca"));
        sItem(b, "TirsoDrive", drive.stage == TirsoDrive.Stage.READY ? T.t("Conectado · gestionar grupos") : T.t("Vincular colección"), "telegram", 0xFF14C9AA, null, this::connectScreen);
        int shownConsoles = 0; for (Console cn : Console.all()) if (library.visible(cn)) shownConsoles++;
        sItem(b, T.t("Consolas"), shownConsoles + T.t(" de ") + Console.all().length + T.t(" visibles"), "consoles_page", 0xFF2F6DF6, null, () -> route("consoles"));
        sItem(b, T.t("Descargar imágenes"), T.t("Logos y carátulas"), "artwork_dl", 0xFFFF9A2E, null, () -> route("artwork"));
        sItem(b, T.t("Limpiar grupos vacíos"), T.t("Borra grupos TD duplicados sin archivos"), "cleanup_groups", 0xFFFF4D73, null, this::cleanupGroups);
        sItem(b, T.t("Colecciones"), library.collections().size() + T.t(" listas"), "collections", 0xFF7A4DFF, null, () -> GameMenu.collections(this, menuHost));
        sItem(b, T.t("Estadísticas de juego"), T.t("Horas por consola y más jugados"), "play_stats", 0xFF2AA8FF, null, () -> GameMenu.stats(this));
        sItem(b, T.t("Juegos sin información"), T.t("Busca a mano la información o portada que falta"), "missing_info", 0xFFF0B455, null, () -> GameMenu.missing(this, menuHost));
        sItem(b, T.t("Juegos ocultos"), library.hidden().size() + T.t(" ocultos"), "hidden_games", 0xFF8C93A8, null, () -> GameMenu.hidden(this, menuHost));
        sItem(b, T.t("Espacio usado"), T.t("Descargas, portadas, partidas · liberar espacio"), "space_used", 0xFF22C55E, null, () -> GameMenu.storage(this, drive, menuHost));

        LinearLayout c = sGroup(T.t("Juegos"));
        String resSummary = null; boolean resMixed = false;
        for (Console cn : Console.all()) { if (!library.visible(cn) || cn == Console.MAME || cn == Console.SWITCH) continue; String v = Presets.resolution(this, cn); if (resSummary == null) resSummary = v; else if (!resSummary.equals(v)) resMixed = true; }
        String resShown = resMixed ? T.t("Personalizada") : T.t("high".equals(resSummary) ? "Alta" : "low".equals(resSummary) ? "Baja" : "Media");
        sItem(c, T.t("Resolución"), resShown + " · " + T.t("Por consola"), "resolution", 0xFF2F6DF6, null, () -> route("resolution"));
        if (BuildConfig.PHONE) {
            sItem(c, T.t("Archivos BIOS"), Bios.ps2(this) != null ? T.t("BIOS de PS2 lista") : T.t("Añade tu BIOS de PS2"), "system_files", 0xFF4DB36B, null, this::biosFiles);
            sItem(c, T.t("Controlador de GPU"), PhoneGames.driverName(this).isEmpty() ? T.t("El del teléfono") : PhoneGames.driverName(this), "gpu_driver", 0xFFA06BFF, null, this::gpuDriver);
        } else sItem(c, T.t("Archivos del sistema"), T.t("BIOS y archivos compartidos"), "system_files", 0xFF4DB36B, null, this::importSystemFile);
        sItem(c, T.t("Mandos"), T.t("Perfiles independientes"), "controllers", 0xFFFF4D73, null, this::controllers);
        sItem(c, T.t("Copias de partidas"), T.t("Guardadas en tu canal de Telegram"), "backups", 0xFF2DE2C8, null, this::openBackups);
        if (BuildConfig.PHONE) sItem(c, T.t("Teléfono y almacenamiento"), T.t("Carpetas, juegos guardados, Wi-Fi"), "phone_page", 0xFF38BDF8, null, () -> route("phone"));

        LinearLayout d = sGroup(T.t("Aplicación"));
        sItem(d, T.t("Actualizaciones"), T.t("Buscar e instalar la última versión"), "updates", 0xFF7A4DFF, null, this::checkUpdates);
        sItem(d, T.t("Informe de problemas"), T.t("Qué registró Android si un juego falla"), "crash_report", 0xFFFF9A2E, null, this::crashReport);
        sItem(d, T.t("Licencias y créditos"), T.t("Motores, fuentes y bases de datos"), "licenses", 0xFF4DB36B, null, this::licenses);
        sItem(d, "RetroStream", BuildConfig.VERSION_NAME + " · build " + BuildConfig.VERSION_CODE, "about", 0xFF2AA8FF, null, () -> message("RetroStream " + BuildConfig.VERSION_NAME, T.t("Nueve consolas integradas. Las ROMs se preparan al pulsar Jugar y se eliminan al salir. Tus partidas y estados permanecen en la TV y se copian a tu canal de Telegram.\n\nMAME: ROMs compatibles con MAME 2003-Plus; ciertos juegos requieren BIOS o archivos parent. Puedes añadirlos en Archivos del sistema.\n\nCódigo y licencias de los núcleos incluidos en la release y en los avisos de esta aplicación.")));
    }

    // ------------------------------------------------------------------ save backups (Telegram)
    private java.util.List<TirsoDrive.Backup> backupList;
    private String backupStatus = "";
    private TextView backupStatusView;
    private boolean backupBusy;
    private void openBackups() { backupList = null; backupStatus = ""; route("backups"); loadBackups(); }
    private void setBackupStatus(String s) { backupStatus = s; if (backupStatusView != null) backupStatusView.setText(s); }
    private void loadBackups() {
        setBackupStatus(T.t("Leyendo tu canal de Telegram…"));
        SaveBackups.fetch(drive, null, (list, err) -> {
            if (list != null) { backupList = list; backupStatus = list.isEmpty() ? T.t("Aún no hay copias. Se crean solas al salir de un juego.") : ""; }
            else backupStatus = err == null ? "" : err;
            if (page.equals("backups")) { lastFocus = "bk_reload"; render(); }
            return kotlin.Unit.INSTANCE;
        });
    }
    private TextView actionButton(String title, String tag, boolean primary, Runnable click) {
        TextView t = tv(title, 28, primary ? onAccent() : text, fHead); t.setGravity(Gravity.CENTER); t.setPadding(px(34), px(16), px(34), px(16));
        focusableWith(t, tag, f -> {
            GradientDrawable g = primary ? (th.equals("midnight") ? gradient(0xFF2DE2C8, 0xFF2A9BFF, 26, GradientDrawable.Orientation.LEFT_RIGHT) : round(th.equals("tiles") ? 0xFFFFC857 : ink, 26))
                : round(th.equals("midnight") ? ov(0x18FFFFFF) : th.equals("tiles") ? ov(0x24FFFFFF) : surface, 26);
            if (!primary && !th.equals("midnight") && !th.equals("tiles")) g.setStroke(px(3.5f), ink);
            if (f) g.setStroke(px(5), ring()); return g; }, click);
        View.OnFocusChangeListener base = t.getOnFocusChangeListener(); t.setOnFocusChangeListener((x, has) -> { base.onFocusChange(x, has); x.setScaleX(1f); x.setScaleY(1f); });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, px(88)); p.setMargins(px(8), px(6), px(8), px(6)); t.setLayoutParams(p); return t;
    }
    private void backupsScreen() {
        sPage(T.t("Copias de partidas"));
        TextView sub = tv(T.t("Canal de Telegram: ") + TirsoDrive.BACKUP_TITLE, 24, muted, fBody); sub.setPadding(px(10), px(8), 0, 0); content.addView(sub);
        LinearLayout a = sGroup(T.t("Acciones"));
        sItem(a, T.t("Copiar todas las partidas"), T.t("Sube a Telegram las que cambiaron"), "bk_all", 0xFF2DE2C8, null, this::backupAll);
        sItem(a, T.t("Restaurar todas las partidas"), T.t("Trae la copia más reciente de cada juego"), "bk_restore_all", 0xFF2F6DF6, null, this::restoreAll);
        sItem(a, T.t("Actualizar lista"), null, "bk_reload", 0xFF7A4DFF, null, this::loadBackups);
        backupStatusView = tv(backupStatus, 24, accent, fBody); backupStatusView.setPadding(px(10), px(14), 0, 0); content.addView(backupStatusView);
        if (backupList == null || backupList.isEmpty()) return;
        java.util.List<TirsoDrive.Backup> latest = SaveBackups.latestPerGame(backupList);
        LinearLayout g = sGroup(T.t("Juegos con copia") + " · " + latest.size());
        int idx = 0;
        for (TirsoDrive.Backup b : latest) {
            final int i = idx++;
            int olderCount = 0; for (TirsoDrive.Backup x : backupList) if (x.sha.equals(b.sha)) olderCount++;
            Console cn = null; try { cn = Console.valueOf(b.console); } catch (Exception ignored) { }
            String meta = (cn == null ? b.console : cn.title) + " · " + SaveBackups.describe(this, b) + (olderCount > 1 ? " · " + olderCount + T.t(" copias") : "");
            final int older = olderCount;
            sItem(g, b.title, meta, "bk_r_" + i, cn == null ? 0xFF8C93A8 : brand(cn), null, () -> {
                if (older > 1) new AlertDialog.Builder(this).setTitle(b.title).setItems(new String[]{T.t("Restaurar la más reciente"), T.t("Ver copias anteriores")}, (d, w) -> { if (w == 0) confirmRestore(b); else showHistory(b); }).show();
                else confirmRestore(b);
            });
        }
    }

    // ---------------------------------------------------------------- played history
    private String dayLabel(long time) {
        java.util.Calendar now = java.util.Calendar.getInstance(), then = java.util.Calendar.getInstance(); then.setTimeInMillis(time);
        if (now.get(java.util.Calendar.YEAR) == then.get(java.util.Calendar.YEAR) && now.get(java.util.Calendar.DAY_OF_YEAR) == then.get(java.util.Calendar.DAY_OF_YEAR)) return T.t("Hoy");
        now.add(java.util.Calendar.DAY_OF_YEAR, -1);
        if (now.get(java.util.Calendar.YEAR) == then.get(java.util.Calendar.YEAR) && now.get(java.util.Calendar.DAY_OF_YEAR) == then.get(java.util.Calendar.DAY_OF_YEAR)) return T.t("Ayer");
        return java.text.DateFormat.getDateInstance(java.text.DateFormat.LONG).format(new java.util.Date(time));
    }


    // ------------------------------------------------------------------ phone & storage (phone app)
    private java.util.List<String> unsorted = new java.util.ArrayList<>();
    private boolean scanning;
    private void scanFolders(boolean tell) {
        if (scanning) return; scanning = true;
        new Thread(() -> {
            PhoneGames.Result r = null; try { r = PhoneGames.scan(this); } catch (Exception ignored) { }
            PhoneGames.Result res = r;
            runOnUiThread(() -> {
                scanning = false; if (res == null) return;
                rememberLibrary(); library.replaceLocal(res.getGames()); library = new Library(this); unsorted = res.getUnsorted();
                if (tell) Toast.makeText(this, res.getGames().size() + T.t(" juegos encontrados en tu teléfono") + (unsorted.isEmpty() ? "" : " · " + unsorted.size() + T.t(" sin clasificar")), Toast.LENGTH_LONG).show();
                if (page.equals("phone") || page.equals("home") || page.equals("library")) render();
            });
        }).start();
    }
    private LinearLayout rowGroup;
    private void phoneSection(String title) { rowGroup = sGroup(title); }
    private void phoneRow(String title, String value, String tag, Runnable click) {
        if (rowGroup == null || rowGroup.getParent() != content) rowGroup = sGroup("");
        sItem(rowGroup, title, value, tag, 0xFF2F6DF6, null, click);
    }
    private String onOff(boolean on) { return on ? T.t("Sí") : T.t("No"); }
    // ------------------------------------------------------------------ Settings > Home screen
    private void homeLayoutScreen() {
        sPage(T.t("Pantalla de inicio"));
        if (!BuildConfig.PHONE || dockedTV()) {
            LinearLayout d = sGroup(T.t("Diseño"));
            boolean a = HomeLayout.tvStyle(this).equals("a");
            sItem(d, T.t("Continuar y filas"), a ? T.t("Tarjeta Continuar, recientes, consolas y amigos") : T.t("Apagado: las pantallas de consolas de antes, según el tema"), "home_style", 0xFF7A4DFF, a,
                () -> { HomeLayout.tvStyle(this, a ? "classic" : "a"); lastFocus = "home_style"; render(); });
        } else {
            LinearLayout d = sGroup(T.t("Consolas"));
            boolean g = HomeLayout.consoleGrid(this);
            sItem(d, T.t("Consolas en cuadrícula"), g ? T.t("Las primeras 9 y «Ver todo»") : T.t("Una fila que se desliza (como antes)"), "home_grid", 0xFF2F6DF6, g, () -> { HomeLayout.consoleGrid(this, !g); lastFocus = "home_grid"; render(); });
        }
        LinearLayout sec = sGroup(T.t("Secciones"));
        String[][] names = {{"continue", T.t("Continuar")}, {"recent", T.t("Jugados recientemente")}, {"new", T.t("Nuevos en tus canales")}, {"consoles", T.t("Consolas")}, {"friends", T.t("Amigos")}, {"suggested", T.t("Juegos sugeridos")}};
        for (String[] n : names) {
            if (n[0].equals("suggested") && !BuildConfig.PHONE) continue;
            boolean on = HomeLayout.shown(this, n[0]);
            sItem(sec, n[1], n[0].equals("suggested") ? T.t("Solo con el teléfono en vertical") : null, "home_" + n[0], 0xFF14C9AA, on, () -> { HomeLayout.shown(this, n[0], !on); lastFocus = "home_" + n[0]; render(); });
        }
    }

    // ------------------------------------------------------------------ TV home, option A: Continue card + rows
    private void homeA(java.util.List<Console> visible) {
        java.util.List<Object[]> plays = library.recentPlays();
        java.util.LinkedHashMap<String, Game> recent = new java.util.LinkedHashMap<>();
        for (Object[] r : plays) { Game g = (Game) r[0]; if (!recent.containsKey(g.id)) recent.put(g.id, g); if (recent.size() >= 12) break; }
        java.util.List<Game> rec = new java.util.ArrayList<>(recent.values());
        Game last = rec.isEmpty() ? null : rec.get(0);
        LinearLayout row = horizontal(); row.setGravity(Gravity.TOP); row.setClipChildren(false); row.setClipToPadding(false); row.setPadding(0, px(14), 0, 0);
        body.addView(row, new LinearLayout.LayoutParams(-1, 0, 1));
        if (HomeLayout.shown(this, "continue")) row.addView(continueCardTv(last, visible), new LinearLayout.LayoutParams(px(740), -1));
        LinearLayout right = vertical(); right.setClipChildren(false); right.setPadding(px(40), 0, 0, 0);
        content = right;
        ScrollView sc = new ScrollView(this); sc.setClipChildren(false); sc.setClipToPadding(false); sc.addView(right);
        row.addView(sc, new LinearLayout.LayoutParams(0, -1, 1));
        if (HomeLayout.shown(this, "recent") && rec.size() > 1) {
            LinearLayout head = horizontal(); head.addView(homeSection(T.t("Jugados recientemente")), new LinearLayout.LayoutParams(0, -2, 1));
            TextView all = tv(T.t("Ver todo"), 24, accent, fBody); all.setPadding(px(14), px(6), px(14), px(6));
            focusableWith(all, "home_recent_all", f -> { GradientDrawable g = round(0, 14); if (f) g.setStroke(px(4), focusRing()); return g; }, () -> route("history"));
            head.addView(all); right.addView(head);
            LinearLayout r = horizontal(); r.setGravity(Gravity.TOP); r.setClipChildren(false); r.setClipToPadding(false); r.setPadding(px(6), px(6), px(6), px(6));
            for (Game g : rec.subList(1, rec.size())) r.addView(recentCardTv(g), new LinearLayout.LayoutParams(Math.max(px(190), Math.round(px(230) * coverRatio(g.console)) + px(16)), -2));
            right.addView(hscroll(r));
        }
        java.util.List<Game> fresh = HomeLayout.shown(this, "new") ? library.newGames(14) : new java.util.ArrayList<>();
        if (!fresh.isEmpty()) {
            right.addView(homeSection(T.t("Nuevos en tus canales") + " · " + fresh.size()));
            LinearLayout r = horizontal(); r.setGravity(Gravity.TOP); r.setClipChildren(false); r.setClipToPadding(false); r.setPadding(px(6), px(6), px(6), px(6));
            for (Game g : fresh.subList(0, Math.min(15, fresh.size()))) {
                View cell = recentCardTv(g);
                cell.setOnClickListener(v -> menuHost.open(g)); cell.setOnLongClickListener(v -> { gameMore(g); return true; });
                r.addView(cell, new LinearLayout.LayoutParams(Math.max(px(190), Math.round(px(230) * coverRatio(g.console)) + px(16)), -2));
            }
            right.addView(hscroll(r));
        }
        if (HomeLayout.shown(this, "consoles")) {
            LinearLayout ch = horizontal(); ch.setGravity(Gravity.BOTTOM); ch.addView(homeSection(T.t("Consolas")), new LinearLayout.LayoutParams(0, -2, 1));
            TextView dice = tv("🎲  " + T.t("Sorpréndeme"), 24, accent, fBody); dice.setPadding(px(14), px(6), px(14), px(6));
            focusableWith(dice, "home_surprise", f -> { GradientDrawable g = round(0, 14); if (f) g.setStroke(px(4), focusRing()); return g; }, () -> GameMenu.surprise(this, menuHost));
            ch.addView(dice); right.addView(ch);
            LinearLayout r = horizontal(); r.setClipChildren(false); r.setClipToPadding(false); r.setPadding(px(6), px(6), px(6), px(6));
            for (Console c : visible) r.addView(consoleChipTv(c), new LinearLayout.LayoutParams(px(250), px(150)));
            right.addView(hscroll(r));
        }
        if (HomeLayout.shown(this, "friends") && drive.friendsChat() != 0) {
            right.addView(homeSection(T.t("Amigos")));
            int shown = 0;
            for (TirsoDrive.Friend f : drive.friends.values()) {
                if (f.userId == drive.accountId || !f.online()) continue;
                LinearLayout fr = horizontal(); fr.setPadding(px(10), px(8), px(10), px(8));
                String name = f.name.isEmpty() ? "…" : f.name;
                TextView av = tv(name.substring(0, 1).toUpperCase(java.util.Locale.ROOT), 24, 0xFF06210F, fHead); av.setGravity(Gravity.CENTER); av.setBackground(round(f.playing() ? 0xFF22C55E : 0xFF3B82F6, 24));
                fr.addView(av, new LinearLayout.LayoutParams(px(48), px(48)));
                TextView t = tv(name + " · " + (f.playing() ? f.game : T.t("En el menú")), 26, text, fBody); t.setPadding(px(16), 0, 0, 0); fr.addView(t);
                right.addView(fr); if (++shown >= 4) break;
            }
            if (shown == 0) { TextView t = tv(T.t("Nadie conectado ahora"), 24, muted, fBody); t.setPadding(px(10), 0, 0, 0); right.addView(t); }
        }
    }
    private TextView homeSection(String title) {
        TextView t = tv(title.toUpperCase(java.util.Locale.ROOT), 21, muted, fMono); t.setLetterSpacing(.12f); t.setPadding(px(6), px(22), 0, px(8)); return t;
    }
    private android.widget.HorizontalScrollView hscroll(View inner) {
        android.widget.HorizontalScrollView h = new android.widget.HorizontalScrollView(this); h.setHorizontalScrollBarEnabled(false); h.setClipChildren(false); h.setClipToPadding(false); h.addView(inner); return h;
    }
    private boolean filledCards() { return th.equals("console") || th.equals("tiles"); }
    private View continueCardTv(Game g, java.util.List<Console> visible) {
        Console c = g != null ? g.console : visible.isEmpty() ? Console.GBA : heroConsole(visible);
        boolean filled = filledCards();
        int radius = th.equals("tiles") ? 44 : 34;
        FrameLayout card = new FrameLayout(this); card.setClipToOutline(true);
        int ink2 = filled ? Color.WHITE : text, soft = filled ? 0xD9FFFFFF : muted;
        if (g != null) {
            FrameLayout cover = new FrameLayout(this); cover.setBackground(round(0xFFF2EEE4, 16)); cover.setClipToOutline(true);
            ImageView iv = coverImage(cover, null); cover.addView(iv, new FrameLayout.LayoutParams(-1, -1));
            artwork.loadFirst(g, iv, "Named_Boxarts", "Named_Titles"); cover.setRotation(6f);
            int cw = Math.min(Math.round(px(340) * coverRatio(g.console)), px(330));
            FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(cw, Math.round(cw / coverRatio(g.console)), Gravity.END | Gravity.CENTER_VERTICAL); cl.rightMargin = px(-14); card.addView(cover, cl);
        }
        LinearLayout texts = vertical(); texts.setPadding(px(36), px(36), px(36), 0);
        TextView k = tv(g != null ? T.t("CONTINUAR") + " · " + c.title.toUpperCase(java.util.Locale.ROOT) : T.t("EMPIEZA A JUGAR"), 21, soft, fMono); k.setLetterSpacing(.08f); texts.addView(k);
        TextView ttl = tv(g != null ? g.title : T.t("Elige una consola"), 50, ink2, fHead); ttl.setMaxLines(2); ttl.setEllipsize(android.text.TextUtils.TruncateAt.END); ttl.setPadding(0, px(12), 0, 0);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-1, -2); tl.rightMargin = px(250); texts.addView(ttl, tl);
        if (g != null && !PlayTime.label(this, g.id).isEmpty()) {
            TextView pt = tv(PlayTime.label(this, g.id) + T.t(" jugadas"), 24, ink2, fBody); pt.setPadding(px(18), px(8), px(18), px(8)); pt.setBackground(round(filled ? 0x2EFFFFFF : ov(0x14FFFFFF), 20));
            LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(-2, -2); pl.topMargin = px(18); texts.addView(pt, pl);
        }
        card.addView(texts, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        if (g != null) { TextView resume = tv("▶  " + T.t("Reanudar"), 30, filled ? 0xFF14161E : (dark ? 0xFF14161E : Color.WHITE), fHead); resume.setPadding(px(32), px(16), px(32), px(16)); resume.setBackground(round(filled ? Color.WHITE : (dark ? Color.WHITE : ink), 24));
            FrameLayout.LayoutParams rl = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START); rl.setMargins(px(36), 0, 0, px(36)); card.addView(resume, rl); }
        int bg = filled ? c.color : surface;
        focusableWith(card, "home_continue", f -> { GradientDrawable d = round(bg, radius); if (f) d.setStroke(px(6), focusRing()); else if (!filled) d.setStroke(px(th.equals("gba") ? 4 : 2), th.equals("gba") ? ink : c.color); return d; },
            () -> { if (g != null) startPlay(g); else openConsole(c); });
        if (g != null) card.setOnLongClickListener(v -> { gameMore(g, true); return true; });
        return card;
    }
    private View recentCardTv(Game g) {
        LinearLayout cell = vertical(); cell.setPadding(px(8), px(8), px(8), px(8));
        FrameLayout art = new FrameLayout(this); art.setBackground(round(0xFFF2EEE4, 14)); art.setClipToOutline(true);
        TextView ph = tv(g.title, 20, 0xFF2B2B2B, fHead); ph.setGravity(Gravity.CENTER); ph.setPadding(px(8), px(8), px(8), px(8)); art.addView(ph, new FrameLayout.LayoutParams(-1, -1));
        ImageView iv = coverImage(art, ph); art.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        artwork.loadFirst(g, iv, "Named_Boxarts", "Named_Titles");
        cell.addView(art, new LinearLayout.LayoutParams(Math.round(px(230) * coverRatio(g.console)), px(230)));
        TextView t = tv(g.title, 21, text, fBody); t.setSingleLine(true); t.setEllipsize(android.text.TextUtils.TruncateAt.END); t.setPadding(px(2), px(8), px(2), 0); cell.addView(t);
        String pt = PlayTime.label(this, g.id); if (!pt.isEmpty()) { TextView m = tv(pt, 18, muted, fBody); m.setPadding(px(2), px(2), 0, 0); cell.addView(m); }
        focusableWith(cell, "home_recent_" + g.id, f -> { GradientDrawable d = round(0, 20); if (f) d.setStroke(px(5), focusRing()); return d; }, () -> startPlay(g));
        cell.setOnLongClickListener(v -> { gameMore(g, true); return true; });
        return cell;
    }
    private View consoleChipTv(Console c) {
        boolean filled = filledCards();
        FrameLayout tile = new FrameLayout(this); tile.setPadding(px(16), px(12), px(16), px(12));
        if (logoMode()) { ImageView iv = new ImageView(this); iv.setScaleType(ImageView.ScaleType.FIT_CENTER); setLogo(iv, c, filled || dark ? Color.WHITE : ink);
            FrameLayout.LayoutParams il = new FrameLayout.LayoutParams(-1, -1); il.setMargins(px(4), px(4), px(4), px(34)); tile.addView(iv, il); }
        else { TextView n = tv(c.title, 26, filled ? Color.WHITE : text, fHead); n.setGravity(Gravity.CENTER); tile.addView(n, new FrameLayout.LayoutParams(-1, -1)); }
        tile.addView(tv(c.name(), 21, filled ? Color.WHITE : text, fHead), new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START));
        int n = library.count(c); if (n > 0) tile.addView(tv(String.valueOf(n), 18, filled ? 0xCCFFFFFF : muted, fBody), new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END));
        int bg = filled ? c.color : surface;
        focusableWith(tile, "home_console_" + c.name(), f -> { GradientDrawable d = round(bg, th.equals("tiles") ? 30 : 22); if (f) d.setStroke(px(5), focusRing()); else if (!filled) d.setStroke(px(th.equals("gba") ? 3 : 2), th.equals("gba") ? ink : c.color); return d; },
            () -> openConsole(c));
        FrameLayout wrap = new FrameLayout(this); wrap.setPadding(px(8), 0, px(8), 0); wrap.addView(tile, new FrameLayout.LayoutParams(-1, -1)); return wrap;
    }

    private void consolesScreen() {
        sPage(T.t("Consolas"));
        LinearLayout g = sGroup(T.t("Consolas visibles"));
        for (Console cn : Console.all()) {
            boolean on = library.visible(cn);
            sItem(g, cn.title, gameCount(library.count(cn)), "visible_" + cn.name(), on ? brand(cn) : 0x44808080, on, () -> { library.visible(cn, !library.visible(cn)); lastFocus = "visible_" + cn.name(); render(); });
        }
        LinearLayout all = horizontal(); all.setPadding(0, px(18), 0, 0); content.addView(all);
        all.addView(button(T.t("Mostrar todas"), "show_all", () -> { for (Console cn : Console.all()) library.visible(cn, true); lastFocus = "show_all"; render(); }));
    }
    /** Deletes empty "TD - " groups and channels this account created (duplicates with no game files, saves or pictures). */
    private void cleanupGroups() {
        if (!drive.ready()) { message(T.t("Limpiar grupos vacíos"), T.t("Conecta TirsoDrive primero.")); return; }
        Toast.makeText(this, T.t("Buscando grupos vacíos…"), Toast.LENGTH_SHORT).show();
        drive.emptyGroups((list, err) -> {
            if (err != null) { message(T.t("Limpiar grupos vacíos"), err); return; }
            if (list == null || list.isEmpty()) { message(T.t("Limpiar grupos vacíos"), T.t("No hay grupos vacíos que borrar.")); return; }
            StringBuilder names = new StringBuilder(); for (org.drinkless.tdlib.TdApi.Chat c : list) names.append("• ").append(c.title).append("\n");
            new AlertDialog.Builder(this).setTitle(T.t("Borrar ") + list.size() + T.t(" grupos vacíos"))
                .setMessage(T.t("Estos grupos los creaste tú y no tienen juegos, partidas ni capturas. Se borrarán de Telegram:\n\n") + names)
                .setPositiveButton(T.t("Borrar"), (d, w) -> drive.deleteGroups(list, (n, e2) -> message(T.t("Limpiar grupos vacíos"), e2 != null ? e2 : n + T.t(" grupos borrados."))))
                .setNegativeButton(T.t("Cancelar"), null).show();
        });
    }
    private void phoneScreen() {
        ScrollView scroll = new ScrollView(this); scroll.setClipToPadding(false); scroll.setFillViewport(true); activeScroll = scroll;
        content = vertical(); content.setClipChildren(false); content.setPadding(px(8), px(4), px(8), px(20)); scroll.addView(content);
        if (!mono) { TextView h = tv(T.t("Teléfono y almacenamiento"), 62, text, fHead); h.setPadding(px(10), px(10), 0, px(6)); body.addView(h); }
        body.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        phoneSection(T.t("CARPETAS DEL TELÉFONO"));
        if (!PhoneGames.canReadFolders()) phoneRow(T.t("Permitir acceso a los archivos"), T.t("Necesario para encontrar juegos en tus carpetas"), "allow_files", () -> {
            try { startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, android.net.Uri.parse("package:" + getPackageName()))); }
            catch (Exception e) { startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); }
        });
        phoneRow(T.t("Buscar juegos en carpetas: ") + onOff(PhoneGames.scanOn(this)), T.t("Al abrir la app y con «Buscar ahora»"), "scan_on", () -> { PhoneGames.scanOn(this, !PhoneGames.scanOn(this)); render(); });
        for (String f : PhoneGames.folders(this)) phoneRow(f, T.t("Toca para quitar esta carpeta"), "folder_" + f.hashCode(), () -> new AlertDialog.Builder(this).setTitle(T.t("Quitar carpeta")).setMessage(f)
            .setPositiveButton(T.t("Quitar"), (d, w) -> { PhoneGames.removeFolder(this, f); scanFolders(false); render(); }).setNegativeButton(T.t("Cancelar"), null).show());
        phoneRow(T.t("Añadir carpeta"), T.t("Elige una carpeta con juegos (se buscan también sus subcarpetas)"), "add_folder", () -> {
            try { startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), 33); } catch (Exception e) { Toast.makeText(this, T.t("No hay un selector de archivos en este teléfono."), Toast.LENGTH_LONG).show(); }
        });
        phoneRow(scanning ? T.t("Buscando…") : T.t("Buscar ahora"), library.games.stream().filter(g -> g.id.startsWith("local:")).count() + T.t(" juegos del teléfono en la biblioteca"), "scan_now", () -> {
            if (!PhoneGames.canReadFolders()) { Toast.makeText(this, T.t("Primero permite el acceso a los archivos."), Toast.LENGTH_LONG).show(); return; }
            scanFolders(true); render(); });
        for (String u : unsorted) phoneRow(new java.io.File(u).getName(), T.t("Sin clasificar · toca para elegir la consola"), "unsorted_" + u.hashCode(), () -> {
            Console[] all = Console.coreConsoles(); String[] names = new String[all.length]; for (int i = 0; i < all.length; i++) names[i] = all[i].title;
            new AlertDialog.Builder(this).setTitle(new java.io.File(u).getName()).setItems(names, (d, w) -> { PhoneGames.choose(this, u, all[w]); scanFolders(false); }).show();
        });
        phoneSection(T.t("JUEGOS DE TELEGRAM"));
        phoneRow(T.t("Guardar juegos descargados: ") + onOff(PhoneGames.keep(this)), T.t("Se quedan en el teléfono para jugar sin volver a descargarlos"), "keep_games", () -> { PhoneGames.keep(this, !PhoneGames.keep(this)); render(); });
        phoneRow(T.t("Descargar solo con Wi-Fi: ") + onOff(PhoneGames.wifiOnly(this)), T.t("No usa datos móviles para descargar juegos"), "wifi_only", () -> { PhoneGames.wifiOnly(this, !PhoneGames.wifiOnly(this)); render(); });
        java.util.List<Object[]> kept = PhoneGames.kept(this); long total = 0; for (Object[] k : kept) total += (Long) k[4];
        if (!kept.isEmpty()) {
            phoneRow(T.t("Borrar todos los juegos guardados"), android.text.format.Formatter.formatFileSize(this, total) + T.t(" en uso"), "kept_all", () -> new AlertDialog.Builder(this).setTitle(T.t("Borrar juegos guardados"))
                .setMessage(T.t("Se borran del teléfono; siguen en Telegram.")).setPositiveButton(T.t("Borrar"), (d, w) -> { for (Object[] k : PhoneGames.kept(this)) deleteKept(k); render(); }).setNegativeButton(T.t("Cancelar"), null).show());
            for (Object[] k : kept) {
                String id = (String) k[0]; String title = new java.io.File((String) k[3]).getName();
                for (Game g : library.games) if (g.id.equals(id)) { title = g.title + " · " + g.console.name(); break; }
                String shown = title;
                phoneRow(shown, android.text.format.Formatter.formatFileSize(this, (Long) k[4]) + T.t(" · toca para borrar"), "kept_" + id.hashCode(), () -> new AlertDialog.Builder(this).setTitle(shown)
                    .setMessage(T.t("Se borra del teléfono; sigue en Telegram.")).setPositiveButton(T.t("Borrar"), (d, w) -> { deleteKept(k); render(); }).setNegativeButton(T.t("Cancelar"), null).show());
            }
        }
        phoneSection(T.t("RENDIMIENTO"));
        phoneRow(T.t("Modo de rendimiento: ") + (PhoneGames.perfMax(this) ? T.t("Máximo") : T.t("Equilibrado")), PhoneGames.perfMax(this) ? T.t("Toda la potencia del teléfono") : T.t("Más frío y estable en sesiones largas"), "perf_mode", () -> { PhoneGames.perfMax(this, !PhoneGames.perfMax(this)); render(); });
        phoneSection(T.t("PANTALLA"));
        phoneRow(T.t("Bloquear en horizontal: ") + onOff(PhoneGames.lockLandscape(this)), T.t("La app no gira al inclinar el teléfono"), "lock_landscape", () -> { PhoneGames.lockLandscape(this, !PhoneGames.lockLandscape(this)); render(); });
    }
    private void deleteKept(Object[] k) {
        PhoneGames.forget(this, (String) k[0]);
        drive.releaseRom((Integer) k[1], (Long) k[2]);
        new java.io.File((String) k[3]).delete();
    }
    private void gpuDriver() {
        String now = PhoneGames.driverName(this);
        String[] items = {T.t("Elegir controlador (.zip)"), T.t("Usar el del teléfono")};
        new AlertDialog.Builder(this).setTitle(T.t("Controlador de GPU") + (now.isEmpty() ? "" : " · " + now))
            .setMessage(T.t("Para PS2, GameCube y Wii (Vulkan). Elige un ZIP de controlador como Turnip de Mr. Purple."))
            .setItems(items, (d, w) -> {
                if (w == 0) { try { startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE), 34); } catch (Exception e) { Toast.makeText(this, T.t("No hay un selector de archivos en este teléfono."), Toast.LENGTH_LONG).show(); } }
                else { PhoneGames.removeDriver(this); render(); }
            }).setNegativeButton(T.t("Cancelar"), null).show();
    }
    // ------------------------------------------------------------------ friends
    private Runnable friendsRender;
    private void friendsRefreshSoon() {
        if (friendsRender != null) return;
        friendsRender = () -> { friendsRender = null; if (page.equals("friends")) render(); };
        root.postDelayed(friendsRender, 500);
    }
    private String sinceText(long since) {
        long m = Math.max(0, (System.currentTimeMillis() - since) / 60000);
        return m < 1 ? T.t("ahora") : m < 60 ? m + " min" : (m / 60) + " h " + (m % 60) + " min";
    }
    private Game gameByTitle(String title) { for (Game g : library.games) if (g.title.equalsIgnoreCase(title)) return g; return null; }
    private View avatar(String name, int status, int size) {
        FrameLayout box = new FrameLayout(this);
        TextView av = tv(name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(java.util.Locale.ROOT), Math.round(size * .42f), Color.WHITE, fHead); av.setGravity(Gravity.CENTER);
        int base = 0xFF000000 | (Math.abs(name.hashCode()) & 0x7F7F7F) | 0x404040;
        GradientDrawable d = new GradientDrawable(); d.setShape(GradientDrawable.OVAL); d.setColor(base); d.setStroke(px(5), status); av.setBackground(d);
        box.addView(av, new FrameLayout.LayoutParams(px(size), px(size)));
        View dot = new View(this); GradientDrawable dd = new GradientDrawable(); dd.setShape(GradientDrawable.OVAL); dd.setColor(status); dd.setStroke(px(4), background); dot.setBackground(dd);
        box.addView(dot, new FrameLayout.LayoutParams(px(size / 3), px(size / 3), Gravity.BOTTOM | Gravity.END));
        return box;
    }
    /** A friend who is playing: the game's cover, their avatar, the game and console, how long. */
    private View playingCard(TirsoDrive.Friend f) {
        LinearLayout card = horizontal(); card.setGravity(Gravity.CENTER_VERTICAL); card.setPadding(px(22), px(22), px(28), px(22));
        Console c = null; try { c = Console.valueOf(f.console); } catch (Exception ignored) { }
        Game g = gameByTitle(f.game);
        FrameLayout art = new FrameLayout(this); art.setClipToOutline(true); art.setBackground(round(c == null ? 0xFF475569 : brand(c), 14));
        TextView ph = tv(c == null ? f.console : c.name(), 22, Color.WHITE, fHead); ph.setGravity(Gravity.CENTER); art.addView(ph, new FrameLayout.LayoutParams(-1, -1));
        if (g != null) { ImageView iv = coverImage(art, ph); art.addView(iv, new FrameLayout.LayoutParams(-1, -1)); artwork.loadFirst(g, iv, "Named_Boxarts", "Named_Titles"); }
        float ratio = c == null ? .72f : coverRatio(c);
        card.addView(art, new LinearLayout.LayoutParams(Math.round(px(150) * ratio), px(150)));
        LinearLayout tx = vertical(); tx.setPadding(px(26), 0, 0, 0);
        LinearLayout who = horizontal(); who.addView(avatar(f.name, 0xFF22C55E, 52));
        TextView n = tv((f.name.isEmpty() ? "…" : f.name) + (f.userId == drive.accountId ? T.t("  (tú)") : ""), 28, text, fHead); n.setPadding(px(14), 0, 0, 0); who.addView(n);
        tx.addView(who);
        TextView game = tv(f.game, 34, text, fHead); game.setMaxLines(2); game.setEllipsize(android.text.TextUtils.TruncateAt.END); game.setPadding(0, px(12), 0, 0); tx.addView(game);
        TextView meta = tv((c == null ? f.console : c.title) + " · " + T.t("jugando desde hace ") + sinceText(f.since), 22, 0xFF22C55E, fBody); meta.setPadding(0, px(6), 0, 0); tx.addView(meta);
        card.addView(tx, new LinearLayout.LayoutParams(0, -2, 1));
        focusableWith(card, "friend_" + f.userId, x -> { GradientDrawable d = round(listSurface(), 28); if (th.equals("gba")) d.setStroke(px(3), ink); if (x) d.setStroke(px(5), focusRing()); return d; }, () -> { if (g != null) startPlay(g); });
        return card;
    }
    /** Online or offline friends as avatar tiles. */
    private View friendTile(TirsoDrive.Friend f) {
        LinearLayout t = vertical(); t.setGravity(Gravity.CENTER_HORIZONTAL); t.setPadding(px(12), px(20), px(12), px(18));
        boolean on = f.online();
        t.addView(avatar(f.name, on ? 0xFF3B82F6 : 0xFF6B7280, 96));
        TextView n = tv((f.name.isEmpty() ? "…" : f.name), 24, on ? text : muted, fHead); n.setSingleLine(true); n.setEllipsize(android.text.TextUtils.TruncateAt.END); n.setGravity(Gravity.CENTER); n.setPadding(0, px(12), 0, 0); t.addView(n);
        TextView st = tv(on ? T.t("En el menú") : T.t("Desconectado"), 20, on ? 0xFF3B82F6 : muted, fBody); st.setGravity(Gravity.CENTER); t.addView(st);
        focusableWith(t, "friend_" + f.userId, x -> { GradientDrawable d = round(listSurface(), 26); if (th.equals("gba")) d.setStroke(px(3), ink); if (x) d.setStroke(px(5), focusRing()); return d; }, () -> { });
        return t;
    }
    private void friendsScreen() {
        drive.friendsListener(this::friendsRefreshSoon);
        sPage(T.t("Amigos"));
        if (!drive.ready()) { content.addView(tv(T.t("Conecta TirsoDrive para ver a tus amigos."), 28, muted, fBody)); return; }
        if (drive.friendsChat() == 0 && (drive.friendsLooking || !drive.friendsLookedUp)) {
            if (!drive.friendsLooking) drive.findFriends((ok, e) -> { if ("friends".equals(page) && !isFinishing()) render(); });
            content.addView(tv(T.t("Buscando tu grupo de amigos…"), 28, muted, fBody)); return;
        }
        if (drive.friendsChat() == 0) {
            LinearLayout hero = vertical(); hero.setGravity(Gravity.CENTER_HORIZONTAL); hero.setPadding(px(40), px(50), px(40), px(40));
            GradientDrawable hb = round(listSurface(), 34); if (th.equals("gba")) hb.setStroke(px(3), ink); hero.setBackground(hb);
            IconView big = new IconView(this, "users", T.t("Amigos"), text); hero.addView(big, new LinearLayout.LayoutParams(px(120), px(120)));
            TextView t = tv(T.t("Juega con tus amigos"), 44, text, fHead); t.setPadding(0, px(20), 0, 0); hero.addView(t);
            TextView d = tv(T.t("Mira quién está conectado y a qué juega. Todos entran al mismo grupo privado de Telegram."), 26, muted, fBody); d.setGravity(Gravity.CENTER); d.setPadding(0, px(10), 0, px(26)); hero.addView(d);
            LinearLayout b = horizontal(); b.setGravity(Gravity.CENTER);
            b.addView(actionButton(T.t("Pegar enlace de invitación"), "friends_join", true, this::friendsJoinDialog));
            b.addView(actionButton(T.t("Crear grupo de amigos"), "friends_create", false, () -> {
                Toast.makeText(this, T.t("Creando grupo…"), Toast.LENGTH_SHORT).show();
                drive.friendsCreate((link, error) -> { if (error != null) Toast.makeText(this, error, Toast.LENGTH_LONG).show(); else { Toast.makeText(this, T.t("Grupo creado. Comparte el enlace con tus amigos."), Toast.LENGTH_LONG).show(); render(); } });
            }));
            hero.addView(b);
            LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, -2); hp.topMargin = px(20); content.addView(hero, hp);
            return;
        }
        java.util.ArrayList<TirsoDrive.Friend> playing = new java.util.ArrayList<>(), online = new java.util.ArrayList<>(), offline = new java.util.ArrayList<>();
        for (TirsoDrive.Friend f : drive.friends.values()) (f.playing() ? playing : f.online() ? online : offline).add(f);
        java.util.Comparator<TirsoDrive.Friend> byName = (a, b) -> a.name.compareToIgnoreCase(b.name);
        playing.sort(byName); online.sort(byName); offline.sort(byName);
        // summary strip
        LinearLayout sum = horizontal(); sum.setPadding(px(4), px(18), 0, 0);
        sum.addView(pill(playing.size() + " " + T.t("jugando"), 24, 0xFF06210F, 0xFF22C55E));
        TextView on2 = pill(online.size() + " " + T.t("en el menú"), 24, Color.WHITE, 0xFF3B82F6); LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-2, -2); sp.leftMargin = px(12); sum.addView(on2, sp);
        TextView off = pill(offline.size() + " " + T.t("desconectados"), 24, text, ov(0x22FFFFFF)); LinearLayout.LayoutParams sp2 = new LinearLayout.LayoutParams(-2, -2); sp2.leftMargin = px(12); sum.addView(off, sp2);
        content.addView(sum);
        if (playing.size() + online.size() + offline.size() <= 1) { TextView t = tv(T.t("Aún no hay amigos aquí. Comparte el enlace de invitación."), 26, muted, fBody); t.setPadding(px(8), px(20), 0, 0); content.addView(t); }
        if (!playing.isEmpty() || !online.isEmpty()) {
            TextView h = tv(T.t("EN LÍNEA AHORA"), 21, muted, fMono); h.setLetterSpacing(.12f); h.setPadding(px(8), px(26), 0, px(10)); content.addView(h);
            for (TirsoDrive.Friend f : playing) { LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.bottomMargin = px(14); content.addView(playingCard(f), lp); }
            friendTiles(online);
        }
        assistSectionTv();
        // Recommended for you
        java.util.List<TirsoDrive.Rec> recs = new java.util.ArrayList<>(); java.util.Set<String> seenRec = new java.util.HashSet<>();
        java.util.List<TirsoDrive.Rec> allRecs = new java.util.ArrayList<>(drive.recs.values()); allRecs.sort((a, b) -> Long.compare(b.ts, a.ts));
        for (TirsoDrive.Rec r : allRecs) if (r.from != drive.accountId && seenRec.add(r.console + "|" + r.title.toLowerCase(java.util.Locale.ROOT)) && recs.size() < 20) recs.add(r);
        if (!recs.isEmpty()) {
            LinearLayout rg = sGroup(T.t("Recomendado para ti"));
            for (TirsoDrive.Rec r : recs) {
                Game mine = library.match(r.gameId, r.title, r.console); Console c = null; try { c = Console.valueOf(r.console); } catch (Exception ignored) { }
                sItem(rg, r.title, (c != null ? c.title : r.console) + " · " + T.t("de ") + (r.fromName.isEmpty() ? "…" : r.fromName) + (mine == null ? " · " + T.t("No está en tu biblioteca") : ""), "rec_" + r.msgId, c != null ? c.color : 0xFF475569, null,
                    () -> { if (mine != null) openGameOnTv(mine); else Toast.makeText(this, T.t("No está en tu biblioteca") + ": " + r.title, Toast.LENGTH_SHORT).show(); });
            }
        }
        // Shared collections
        drive.refreshSharedCollections(library);
        java.util.List<TirsoDrive.SharedCol> shared = new java.util.ArrayList<>(drive.sharedCols.values());
        shared.sort((a, b) -> a.owner == drive.accountId && b.owner != drive.accountId ? 1 : a.owner != drive.accountId && b.owner == drive.accountId ? -1 : a.name.compareToIgnoreCase(b.name));
        LinearLayout cg = sGroup(T.t("Colecciones compartidas"));
        for (TirsoDrive.SharedCol c : shared) {
            boolean mineCol = c.owner == drive.accountId; int have = 0; for (String[] g : c.games) if (library.match(g[3], g[1], g[0]) != null) have++;
            sItem(cg, c.name, (mineCol ? T.t("Tuya") : T.t("de ") + (c.ownerName.isEmpty() ? "…" : c.ownerName)) + " · " + c.games.size() + " " + T.t("juegos") + (mineCol ? "" : " · " + have + " " + T.t("en tu biblioteca")), "col_" + c.msgId, 0xFF7A4DFF, null, () -> sharedCollectionTv(c));
        }
        java.util.List<String> notShared = new java.util.ArrayList<>(); for (String n : library.collections()) if (drive.mySharedCol(n) == null) notShared.add(n);
        if (!notShared.isEmpty()) sItem(cg, "+ " + T.t("Compartir una colección"), null, "col_share", 0xFF22C55E, null, () -> new AlertDialog.Builder(this).setTitle(T.t("Compartir una colección"))
            .setItems(notShared.toArray(new String[0]), (d, w) -> { String n = notShared.get(w); java.util.Set<String> ids = library.collection(n); java.util.List<Game> list = new java.util.ArrayList<>(); for (Game g : library.games) if (ids.contains(g.id)) list.add(g);
                drive.shareCollection(n, list, (ok, e) -> { Toast.makeText(this, Boolean.TRUE.equals(ok) ? T.t("Colección compartida con tus amigos") : e != null ? e : T.t("No se pudo compartir"), Toast.LENGTH_SHORT).show(); render(); }); })
            .setNegativeButton(T.t("Cancelar"), null).show());
        else if (shared.isEmpty()) sItem(cg, T.t("Crea una colección para compartirla aquí."), null, "col_none", 0xFF8C95AA, null, () -> { });
        if (!offline.isEmpty()) {
            TextView h = tv(T.t("DESCONECTADOS"), 21, muted, fMono); h.setLetterSpacing(.12f); h.setPadding(px(8), px(26), 0, px(10)); content.addView(h);
            friendTiles(offline);
        }
        LinearLayout o = sGroup(T.t("Opciones"));
        boolean share = drive.shareActivity();
        sItem(o, T.t("Mostrar mi actividad"), T.t("Tus amigos ven si estás conectado y a qué juegas"), "friends_share", 0xFF22C55E, share, () -> { drive.shareActivity(!share); lastFocus = "friends_share"; render(); });
        if (!drive.friendsLink().isEmpty()) sItem(o, T.t("Copiar enlace de invitación"), drive.friendsLink(), "friends_copy", 0xFF2AA8FF, null, () -> {
            ((android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(android.content.ClipData.newPlainText("RetroStream", drive.friendsLink()));
            Toast.makeText(this, T.t("Enlace copiado: ") + drive.friendsLink(), Toast.LENGTH_LONG).show();
        });
        sItem(o, T.t("Actualizar"), null, "friends_refresh", 0xFF7A4DFF, null, () -> { drive.loadFriends(); Toast.makeText(this, T.t("Actualizando…"), Toast.LENGTH_SHORT).show(); });
        sItem(o, T.t("Salir del grupo"), null, "friends_leave", 0xFFFF4D73, null, () -> new AlertDialog.Builder(this).setTitle(T.t("Salir de amigos"))
            .setMessage(T.t("Dejarás de ver y de mostrar actividad. Puedes volver a unirte con el enlace."))
            .setPositiveButton(T.t("Salir"), (d, w) -> { drive.friendsLeave(); render(); }).setNegativeButton(T.t("Cancelar"), null).show());
    }
    /** "Friends need help" and your own requests: tap one for its actions. */
    private void assistSectionTv() {
        FriendAssist.cleanup(this, drive);
        java.util.List<TirsoDrive.Assist> list = drive.assistList(); java.util.List<TirsoDrive.Assist> shown = new java.util.ArrayList<>();
        for (TirsoDrive.Assist x : list) if (x.from == drive.accountId || x.takenBy == 0 || x.takenBy == drive.accountId) shown.add(x);
        if (shown.isEmpty()) return;
        LinearLayout g = sGroup(T.t("Amigos que necesitan ayuda"));
        for (TirsoDrive.Assist x : shown) {
            String who = x.fromName.isEmpty() ? T.t("Un amigo") : x.fromName, helper = x.helperName.isEmpty() ? T.t("Un amigo") : x.helperName;
            String title, sub; int color; java.util.List<String> labels = new java.util.ArrayList<>(); java.util.List<Runnable> acts = new java.util.ArrayList<>();
            Runnable help = () -> FriendAssist.help(this, drive, library, x, (game, root) -> { playAssist(game, root); return kotlin.Unit.INSTANCE; });
            Runnable send = () -> FriendAssist.sendBack(this, drive, x, () -> { render(); return kotlin.Unit.INSTANCE; });
            Runnable close = () -> { drive.closeAssist(x); render(); };
            if (x.from != drive.accountId) {
                if (x.takenBy == 0) { title = who + T.t(" necesita ayuda con ") + x.title; sub = T.t("Nadie está ayudando aún"); color = 0xFFF59E0B; labels.add(T.t("Ayudar")); acts.add(help); }
                else if (x.doneBy == drive.accountId) { title = T.t("Ayudaste a ") + who + T.t(" con ") + x.title; sub = T.t("Enviada · esperando a que continúe"); color = 0xFF22C55E; labels.add(T.t("Jugar otra vez")); acts.add(help); labels.add(T.t("Enviar de nuevo")); acts.add(send); }
                else { title = T.t("Estás ayudando a ") + who + T.t(" con ") + x.title; sub = T.t("Cuando termines, toca Enviar"); color = 0xFF3B82F6; labels.add(T.t("Enviar")); acts.add(send); labels.add(T.t("Jugar")); acts.add(help); }
            } else {
                if (x.doneMsg != 0) { title = helper + T.t(" terminó de ayudarte con ") + x.title; sub = T.t("Tu partida actual se guarda como copia antes"); color = 0xFF22C55E;
                    labels.add(T.t("Continuar")); acts.add(() -> FriendAssist.continueAssist(this, drive, library, x, game -> { playAssist(game, null); return kotlin.Unit.INSTANCE; })); labels.add(T.t("Descartar")); acts.add(close); }
                else if (x.takenBy != 0) { title = helper + T.t(" te está ayudando con ") + x.title; sub = T.t("Te avisaremos cuando termine"); color = 0xFF3B82F6; labels.add(T.t("Cancelar pedido")); acts.add(close); }
                else { title = T.t("Pediste ayuda con ") + x.title; sub = T.t("Esperando a un amigo"); color = 0xFF8C95AA; labels.add(T.t("Cancelar pedido")); acts.add(close); }
            }
            sItem(g, title, sub, "as_" + x.req, color, null, () -> {
                if (acts.size() == 1 && !labels.get(0).equals(T.t("Cancelar pedido"))) { acts.get(0).run(); return; }
                new AlertDialog.Builder(this).setTitle(title).setItems(labels.toArray(new String[0]), (d, w) -> acts.get(w).run()).setNegativeButton(T.t("Cancelar"), null).show();
            });
        }
    }
    private void friendTiles(java.util.List<TirsoDrive.Friend> list) {
        LinearLayout row = null; int i = 0;
        for (TirsoDrive.Friend f : list) {
            if (i++ % 4 == 0) { row = horizontal(); row.setClipChildren(false); content.addView(row, new LinearLayout.LayoutParams(-1, -2)); }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1); lp.setMargins(px(8), px(8), px(8), px(8)); row.addView(friendTile(f), lp);
        }
        while (row != null && i++ % 4 != 0) row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
    }
    private void openGameOnTv(Game g) { collection = null; console = g.console; favorites = false; mode = 0; query = ""; libraryFocus = "game_" + g.id; libraryScroll = 0; route("library"); }
    /** A shared collection: pick a game you have to open it. Your own: stop sharing. */
    private void sharedCollectionTv(TirsoDrive.SharedCol c) {
        boolean mine = c.owner == drive.accountId; String[] labels = new String[c.games.size()]; Game[] found = new Game[c.games.size()];
        for (int i = 0; i < labels.length; i++) { String[] g = c.games.get(i); found[i] = library.match(g[3], g[1], g[0]); String cn = g[0]; try { cn = Console.valueOf(g[0]).title; } catch (Exception ignored) { } labels[i] = (found[i] != null ? "▶ " : "○ ") + g[1] + " · " + cn; }
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(c.name + (mine ? "" : " · " + c.ownerName))
            .setItems(labels, (d, w) -> { if (found[w] != null) openGameOnTv(found[w]); else Toast.makeText(this, T.t("No está en tu biblioteca") + ": " + c.games.get(w)[1], Toast.LENGTH_SHORT).show(); });
        if (mine) b.setNegativeButton(T.t("Dejar de compartir"), (d, w) -> { drive.unshareCollection(c.name); render(); }); else b.setNegativeButton(T.t("Cerrar"), null);
        b.show();
    }
    private void friendsJoinDialog() {
        EditText input = new EditText(this); input.setSingleLine(true); input.setHint("https://t.me/+…");
        new AlertDialog.Builder(this).setTitle(T.t("Enlace de invitación")).setView(input)
            .setPositiveButton(T.t("Unirme"), (d, w) -> drive.friendsJoin(input.getText().toString(), (id, error) -> {
                if (error != null) Toast.makeText(this, error, Toast.LENGTH_LONG).show(); else render();
            })).setNegativeButton(T.t("Cancelar"), null).show();
    }
    /** Media: every screenshot from the phone, TV and PC (the Telegram screenshots channel), newest first. */
    private void mediaScreen() {
        LinearLayout col = vertical(); body.addView(col, new LinearLayout.LayoutParams(-1, 0, 1));
        if (!mono) { TextView h = tv(T.t("Capturas"), 62, text, fHead); h.setPadding(px(10), px(10), 0, px(10)); col.addView(h); }
        ScrollView scroll = new ScrollView(this); scroll.setClipToPadding(false); scroll.setFillViewport(true); activeScroll = scroll;
        content = vertical(); content.setClipChildren(false); content.setPadding(px(8), px(4), px(8), px(20)); scroll.addView(content); col.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        TextView status = tv(T.t("Cargando capturas…"), 30, muted, fBody); content.addView(status);
        if (!drive.ready()) { status.setText(T.t("Conecta TirsoDrive para ver las capturas.")); return; }
        drive.listAllShots((list, err) -> {
            if (!page.equals("media")) return;
            if (list == null || list.isEmpty()) { status.setText(err != null ? err : T.t("Aún no hay capturas. En un juego: menú > Captura de pantalla, o Select + R1.")); return; }
            status.setText(list.size() + T.t(" capturas"));
            mediaGrid(list, 0);
        });
    }
    private void mediaGrid(java.util.List<TirsoDrive.Shot> list, int from) {
        int cols = BuildConfig.PHONE && !dockedTV() ? 3 : 4, upto = Math.min(list.size(), from + 48);
        LinearLayout row = null; final int ringColor = focusRing();
        for (int i = from; i < upto; i++) {
            TirsoDrive.Shot s = list.get(i);
            if ((i - from) % cols == 0) { row = horizontal(); row.setClipChildren(false); content.addView(row); }
            LinearLayout cell = vertical(); cell.setPadding(px(8), px(8), px(8), px(8));
            ImageView iv = new ImageView(this); iv.setScaleType(ImageView.ScaleType.CENTER_CROP); iv.setBackground(round(0xFF1A1E2B, 14)); iv.setClipToOutline(true);
            cell.addView(iv, new LinearLayout.LayoutParams(-1, px(220)));
            TextView name = tv(s.title, 22, text, fBody); name.setSingleLine(true); name.setEllipsize(android.text.TextUtils.TruncateAt.END); name.setPadding(px(4), px(8), 0, 0); cell.addView(name);
            TextView when = tv(s.console + " · " + java.text.DateFormat.getDateInstance(java.text.DateFormat.SHORT).format(new java.util.Date(s.date * 1000L)), 18, muted, fMono); when.setPadding(px(4), px(2), 0, 0); cell.addView(when);
            drive.downloadPicture(s.thumbId, (path, e) -> { if (path != null) iv.setImageBitmap(android.graphics.BitmapFactory.decodeFile(path)); });
            focusableWith(cell, "media_" + i, f -> { GradientDrawable g = round(0, 22); if (f) g.setStroke(px(6), ringColor); return g; }, () -> openShot(s));
            row.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
        }
        if (row != null) for (int k = row.getChildCount(); k < cols; k++) row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        if (upto < list.size()) {
            TextView more = tv(T.t("Ver más"), 28, text, fHead); more.setGravity(Gravity.CENTER); more.setPadding(px(30), px(16), px(30), px(16));
            focusableWith(more, "media_more", f -> { GradientDrawable g = round(surface, 30); if (f) g.setStroke(px(5), focusRing()); return g; }, () -> { content.removeView(more); mediaGrid(list, upto); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2); lp.gravity = Gravity.CENTER_HORIZONTAL; lp.topMargin = px(16); content.addView(more, lp);
        }
    }
    private void openShot(TirsoDrive.Shot s) {
        drive.downloadPicture(s.fullId, (path, e) -> {
            if (path == null) return; ImageView big = new ImageView(this); big.setAdjustViewBounds(true); big.setImageBitmap(android.graphics.BitmapFactory.decodeFile(path));
            AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(s.title).setView(big).setPositiveButton(T.t("Cerrar"), null);
            if (BuildConfig.PHONE) b.setNeutralButton(T.t("Compartir"), (d, w) -> Screenshots.shareToApps(this, path, s.title));
            if (drive.friendsChat() != 0) b.setNegativeButton(T.t("Enviar al grupo de amigos"), (d, w) -> Screenshots.shareToFriends(this, drive, path, s.title));
            b.show();
        });
    }
    private void historyScreen() {
        LinearLayout col = vertical(); body.addView(col, new LinearLayout.LayoutParams(-1, 0, 1));
        if (!mono) { TextView h = tv(T.t("Historial de juego"), 62, text, fHead); h.setPadding(px(10), px(10), 0, px(10)); col.addView(h); }
        ScrollView scroll = new ScrollView(this); scroll.setClipToPadding(false); scroll.setFillViewport(true); activeScroll = scroll;
        content = vertical(); content.setClipChildren(false); content.setPadding(px(8), px(4), px(8), px(20)); scroll.addView(content); col.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        java.util.List<Object[]> plays = library.plays();
        if (plays.isEmpty()) { content.addView(tv(T.t("Aún no has jugado a nada."), 32, muted, fBody)); return; }
        TextView recentTitle = tv(T.t("Jugados recientemente"), 26, muted, fMono); recentTitle.setLetterSpacing(.14f); recentTitle.setPadding(px(6), px(6), 0, px(14)); content.addView(recentTitle);
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this); hs.setHorizontalScrollBarEnabled(false); hs.setClipChildren(false); hs.setClipToPadding(false);
        LinearLayout strip = horizontal(); strip.setClipChildren(false); hs.addView(strip);
        java.util.HashSet<String> seen = new java.util.HashSet<>(); int shown = 0;
        for (Object[] play : plays) {
            Game game = (Game) play[0]; if (!seen.add(game.id) || shown >= 8) continue;
            LinearLayout cell = vertical(); cell.setPadding(px(7), px(7), px(7), px(7));
            FrameLayout art = new FrameLayout(this); art.setClipToOutline(true); art.setBackground(round(Color.WHITE, 18));
            TextView ph = tv(game.title, 26, 0xFF1A1A2E, fHead); ph.setGravity(Gravity.CENTER); ph.setPadding(px(16), px(12), px(16), px(12)); ph.setMaxLines(3); ph.setEllipsize(android.text.TextUtils.TruncateAt.END);
            art.addView(ph, new FrameLayout.LayoutParams(-1, -1));
            ImageView image = coverImage(art, ph);
            art.addView(image, new FrameLayout.LayoutParams(-1, -1)); artwork.loadFirst(game, image, "Named_Boxarts", "Named_Titles", "Named_Logos");
            cell.addView(art, new LinearLayout.LayoutParams(Math.round(px(300) * coverRatio(game.console)), px(300)));
            TextView when = tv(game.console.name() + " · " + java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(new java.util.Date((Long) play[1])), 22, muted, fMono); when.setPadding(px(6), px(10), 0, 0); cell.addView(when);
            final int ringColor = focusRing(); final int idx = shown;
            focusableWith(cell, "hist_recent_" + idx, f -> { GradientDrawable g = round(0, 28); if (f) g.setStroke(px(6), ringColor); return g; }, () -> startPlay(game));
            strip.addView(cell, new LinearLayout.LayoutParams(-2, -2)); shown++;
        }
        content.addView(hs, new LinearLayout.LayoutParams(-1, -2));
        String lastDay = "";
        for (int i = 0; i < plays.size(); i++) {
            Game game = (Game) plays.get(i)[0]; long time = (Long) plays.get(i)[1];
            String day = dayLabel(time);
            if (!day.equals(lastDay)) { lastDay = day; TextView d = tv(day.toUpperCase(java.util.Locale.ROOT), 26, muted, fMono); d.setLetterSpacing(.14f); d.setPadding(px(6), px(28), 0, px(12)); content.addView(d); }
            LinearLayout row = horizontal(); row.setGravity(Gravity.CENTER_VERTICAL); row.setPadding(px(22), px(14), px(26), px(14));
            TextView badge = tv(game.console.name(), 22, Color.WHITE, fMono); badge.setPadding(px(14), px(6), px(14), px(6)); badge.setBackground(round(brand(game.console), 12)); row.addView(badge);
            TextView name = tv(game.title, 30, text, fHead); name.setSingleLine(true); name.setEllipsize(android.text.TextUtils.TruncateAt.END); name.setPadding(px(22), 0, px(12), 0); row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            row.addView(tv(java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(new java.util.Date(time)), 26, muted, fMono));
            final int ringColor = focusRing();
            focusableWith(row, "hist_" + i, f -> { GradientDrawable g = round(th.equals("midnight") ? ov(0x14FFFFFF) : surface, 22); if (f) g.setStroke(px(5), ringColor); else if (!th.equals("midnight")) g.setStroke(px(2), strokeColor); return g; }, () -> startPlay(game));
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2); rp.setMargins(0, px(5), 0, px(5)); content.addView(row, rp);
        }
    }


    // ---------------------------------------------------------------- resolution per console
    private void resolutionScreen() {
        sPage(T.t("Resolución"));
        TextView sub = tv(T.t("En N64, PSP, PS2, GameCube y Wii cambia el tamaño del dibujo; en las consolas 2D, cómo se escala la imagen."), 24, muted, fBody); sub.setPadding(px(10), px(8), 0, 0); content.addView(sub);
        String[] ids = {"low", "medium", "high"}, labels = {T.t("Baja"), T.t("Media"), T.t("Alta")};
        LinearLayout all = sGroup(T.t("Todas"));
        sItem(all, T.t("Todas las consolas"), T.t("Cambia todas a la vez"), "res_ALL", 0xFF2F6DF6, null, () ->
            new AlertDialog.Builder(this).setTitle(T.t("Todas las consolas")).setItems(labels, (d, w) -> { for (Console x : Console.coreConsoles()) Presets.setResolution(this, x, ids[w]); lastFocus = "res_ALL"; render(); }).show());
        LinearLayout g = sGroup(T.t("Por consola"));
        for (Console c : Console.all()) {
            if (!library.visible(c) || c == Console.MAME || c == Console.SWITCH) continue;
            String v = Presets.resolution(this, c); int idx = java.util.Arrays.asList(ids).indexOf(v);
            sItem(g, c.title, idx < 0 ? v : labels[idx], "res_" + c.name(), brand(c), null, () ->
                new AlertDialog.Builder(this).setTitle(c.title).setSingleChoiceItems(labels, idx, (d, w) -> { Presets.setResolution(this, c, ids[w]); d.dismiss(); lastFocus = "res_" + c.name(); render(); }).show());
        }
    }

    // ---------------------------------------------------------------- download all artwork
    private final java.util.Set<Console> artSel = new java.util.LinkedHashSet<>(); private boolean artInit, artRunning;
    private java.util.concurrent.atomic.AtomicBoolean artCancel = new java.util.concurrent.atomic.AtomicBoolean();
    private String artText = ""; private int artDone, artTotal; private TextView artStatusView; private android.widget.ProgressBar artBar;
    private void artworkScreen() {
        if (!artInit) { artInit = true; for (Console c : Console.all()) if (library.visible(c) && library.count(c) > 0) artSel.add(c); }
        sPage(T.t("Descargar imágenes"));
        TextView sub = tv(T.t("Elige las consolas de las que descargar carátulas y logos. Se guardan en este dispositivo."), 24, muted, fBody); sub.setPadding(px(10), px(8), 0, 0); content.addView(sub);
        LinearLayout g = sGroup(T.t("Consolas"));
        sItem(g, T.t("Seleccionar todo"), null, "art_all", 0xFF22C55E, null, () -> { for (Console c : Console.all()) if (library.visible(c) && library.count(c) > 0) artSel.add(c); lastFocus = "art_all"; render(); });
        sItem(g, T.t("Ninguna"), null, "art_none", 0xFF8C93A8, null, () -> { artSel.clear(); lastFocus = "art_none"; render(); });
        for (Console c : Console.all()) {
            if (!library.visible(c)) continue;
            boolean on = artSel.contains(c);
            sItem(g, c.title, gameCount(library.count(c)), "art_" + c.name(), brand(c), on, () -> { if (on) artSel.remove(c); else artSel.add(c); lastFocus = "art_" + c.name(); render(); });
        }
        artStatusView = tv(artText, 24, accent, fBody); artStatusView.setPadding(px(10), px(22), 0, px(8)); content.addView(artStatusView);
        artBar = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal); artBar.setMax(Math.max(1, artTotal)); artBar.setProgress(artDone);
        artBar.setProgressTintList(android.content.res.ColorStateList.valueOf(accent)); artBar.setVisibility(artRunning ? View.VISIBLE : View.INVISIBLE);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, px(14)); bp.setMargins(px(10), 0, px(10), px(18)); content.addView(artBar, bp);
        TextView go = actionButton(artRunning ? T.t("Cancelar descarga") : T.t("Descargar imágenes de ") + artSel.size() + T.t(" consolas"), "art_go", !artRunning, this::toggleArtworkDownload);
        content.addView(go);
    }
    private void toggleArtworkDownload() {
        if (artRunning) { artCancel.set(true); return; }
        java.util.ArrayList<Game> list = new java.util.ArrayList<>();
        for (Game g : library.games) if (artSel.contains(g.console) && library.visible(g.console)) list.add(g);
        if (list.isEmpty()) { artText = T.t("Elige al menos una consola"); lastFocus = "art_go"; render(); return; }
        artRunning = true; artCancel = new java.util.concurrent.atomic.AtomicBoolean(); artDone = 0; artTotal = list.size(); artText = T.t("Descargando…"); lastFocus = "art_go"; render();
        artwork.prefetch(list, artCancel, (done, total, found) -> {
            artDone = done; artTotal = total; artText = T.t("Descargando…") + " " + done + " / " + total + " · " + found + T.t(" con imagen");
            if (page.equals("artwork") && artStatusView != null && artBar != null) { artStatusView.setText(artText); artBar.setMax(Math.max(1, total)); artBar.setProgress(done); }
        }, () -> {
            artRunning = false; artText = T.t("Descarga terminada") + " · " + artDone + " / " + artTotal;
            if (!isFinishing() && !isDestroyed() && page.equals("artwork")) { lastFocus = "art_go"; render(); }
        });
    }
    private void confirmRestore(TirsoDrive.Backup b) {
        new AlertDialog.Builder(this).setTitle(T.t("Restaurar partidas")).setMessage(b.title + "\n" + SaveBackups.describe(this, b) + "\n\n" + T.t("Se reemplazarán las partidas actuales de este juego en esta TV."))
            .setPositiveButton(T.t("Restaurar"), (d, w) -> {
                setBackupStatus(T.t("Restaurando…"));
                SaveBackups.restore(this, drive, b, (ok, msg) -> { setBackupStatus(b.title + ": " + msg); return kotlin.Unit.INSTANCE; });
            }).setNegativeButton(T.t("Cancelar"), null).show();
    }
    private void showHistory(TirsoDrive.Backup latest) {
        java.util.ArrayList<TirsoDrive.Backup> list = new java.util.ArrayList<>();
        for (TirsoDrive.Backup x : backupList) if (x.sha.equals(latest.sha)) list.add(x);
        String[] labels = new String[list.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = (i == 0 ? T.t("Última") + " · " : "") + SaveBackups.describe(this, list.get(i));
        new AlertDialog.Builder(this).setTitle(latest.title).setItems(labels, (d, w) -> confirmRestore(list.get(w))).setNegativeButton(T.t("Cerrar"), null).show();
    }
    private void backupAll() {
        if (backupBusy) return; backupBusy = true;
        setBackupStatus(T.t("Preparando copias…"));
        SaveBackups.uploadAll(this, drive, p -> { setBackupStatus(T.t("Subiendo ") + p); return kotlin.Unit.INSTANCE; },
            (ok, msg) -> { backupBusy = false; setBackupStatus(msg); loadBackupsQuiet(); return kotlin.Unit.INSTANCE; });
    }
    private void loadBackupsQuiet() {
        SaveBackups.fetch(drive, null, (list, err) -> { if (list != null) { backupList = list; if (page.equals("backups")) { String keep = backupStatus; render(); setBackupStatus(keep); } } return kotlin.Unit.INSTANCE; });
    }
    private void restoreAll() {
        if (backupBusy) return;
        if (backupList == null || backupList.isEmpty()) { setBackupStatus(T.t("No hay copias que restaurar.")); return; }
        java.util.List<TirsoDrive.Backup> latest = SaveBackups.latestPerGame(backupList);
        new AlertDialog.Builder(this).setTitle(T.t("Restaurar todas las partidas")).setMessage(latest.size() + T.t(" juegos se restaurarán con su copia más reciente. Se reemplazarán las partidas actuales de esos juegos."))
            .setPositiveButton(T.t("Restaurar"), (d, w) -> { backupBusy = true; restoreNext(latest, 0, 0); }).setNegativeButton(T.t("Cancelar"), null).show();
    }
    private void restoreNext(java.util.List<TirsoDrive.Backup> list, int i, int ok) {
        if (i >= list.size()) { backupBusy = false; setBackupStatus(ok + "/" + list.size() + " " + T.t("juegos restaurados")); return; }
        setBackupStatus(T.t("Restaurando ") + (i + 1) + "/" + list.size() + " · " + list.get(i).title);
        SaveBackups.restore(this, drive, list.get(i), (success, msg) -> { restoreNext(list, i + 1, ok + (success ? 1 : 0)); return kotlin.Unit.INSTANCE; });
    }
    private void crashReport(){
        Toast.makeText(this,T.t("Preparando informe…"),Toast.LENGTH_SHORT).show();
        new Thread(()->{
            String report=CrashReport.build(this);
            runOnUiThread(()->{
                String preview=report.length()>1800?report.substring(0,1800)+"\n…":report;
                new AlertDialog.Builder(this).setTitle(T.t("Informe de problemas")).setMessage(preview)
                    .setPositiveButton(T.t("Guardar en Descargas"),(d,w)->{String where=CrashReport.save(this,report);Toast.makeText(this,where==null?T.t("No se pudo guardar el informe"):T.t("Guardado en ")+where,Toast.LENGTH_LONG).show();})
                    .setNegativeButton(T.t("Cerrar"),null).show();
            });
        },"crash-report").start();
    }
    private void checkUpdates(){
        if(getPackageName().endsWith(".phone.beta")){new AlertDialog.Builder(this).setTitle("RetroStream Beta").setMessage(T.english()?"Private beta: install the next signed APK over this app. Your data is preserved.":"Beta privada: instala el siguiente APK firmado sobre esta app. Se conservan tus datos.").setPositiveButton("OK",null).show();return;}
        if (getPackageName().endsWith(".dock6")) { Toast.makeText(this,"RetroStream Dock 6",Toast.LENGTH_SHORT).show(); return; }
        Toast.makeText(this,T.t("Buscando actualizaciones…"),Toast.LENGTH_SHORT).show();
        new Thread(()->{
            try{
                Updater.Info info=Updater.check();
                runOnUiThread(()->{
                    if(info.build<=BuildConfig.VERSION_CODE){message(T.t("Actualizaciones"),T.t("Ya tienes la última versión (build ")+BuildConfig.VERSION_CODE+").");return;}
                    new AlertDialog.Builder(this).setTitle(T.t("Nueva versión disponible"))
                        .setMessage("Build "+info.build+" · "+(info.size/(1024*1024))+" MB\n\n"+info.notes+T.t("\n\nTus partidas y la sesión de Telegram se conservan."))
                        .setPositiveButton(T.t("Actualizar ahora"),(d,w)->startUpdate(info)).setNegativeButton(T.t("Más tarde"),null).show();
                });
            }catch(Exception e){runOnUiThread(()->message(T.t("Actualizaciones"),T.t("No se pudo comprobar: ")+e.getMessage()));}
        },"update-check").start();
    }
    private void startUpdate(Updater.Info info){
        if(!getPackageManager().canRequestPackageInstalls()){
            new AlertDialog.Builder(this).setTitle(T.t("Permiso necesario")).setMessage(T.t("Android pide permiso una sola vez para que RetroStream pueda instalar su propia actualización. Activa «Permitir de esta fuente» y vuelve a pulsar Actualizar."))
                .setPositiveButton(T.t("Abrir ajustes"),(d,w)->{try{startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,android.net.Uri.parse("package:"+getPackageName())));}catch(Exception e){message(T.t("Permiso necesario"),T.t("Abre Ajustes de Android → Aplicaciones → RetroStream → Instalar apps desconocidas y permítelo."));}})
                .setNegativeButton(T.t("Cancelar"),null).show();
            return;
        }
        android.widget.ProgressBar bar=new android.widget.ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);bar.setMax(100);
        LinearLayout box=vertical();box.setPadding(dp(24),dp(16),dp(24),dp(8));box.addView(bar);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(T.t("Descargando actualización…")).setView(box).setCancelable(false).show();
        new Thread(()->{
            try{
                java.io.File apk=Updater.download(this,info,(done,total)->{int percent=(int)(done*100/Math.max(1,total));runOnUiThread(()->bar.setProgress(percent));});
                runOnUiThread(()->{dialog.dismiss();Toast.makeText(this,T.t("Instalando…"),Toast.LENGTH_LONG).show();});
                Updater.install(this,apk);
            }catch(Exception e){runOnUiThread(()->{dialog.dismiss();message(T.t("Actualizaciones"),e.getMessage());});}
        },"update-download").start();
    }
    private void settingsSection(String title){TextView view=label(title,19,text,true);view.setPadding(dp(5),dp(18),0,dp(8));content.addView(view);}
    private void settingTile(LinearLayout row,String title,String value,String tag,Runnable action){
        LinearLayout card=vertical();card.setPadding(dp(20),dp(14),dp(20),dp(14));card.addView(label(title,16,text,true));TextView subtitle=label(value,12,muted,false);subtitle.setSingleLine(true);subtitle.setEllipsize(android.text.TextUtils.TruncateAt.END);card.addView(subtitle);
        focusable(card,tag,surface,action);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,dp(84),1);p.setMargins(dp(5),dp(5),dp(5),dp(5));row.addView(card,p);
    }
    private void licenses(){try{String[] files=getAssets().list("licenses");new AlertDialog.Builder(this).setTitle(T.t("Licencias y créditos")).setItems(files,(d,w)->{
        try(InputStream in=getAssets().open("licenses/"+files[w])){message(files[w],new String(GameStorage.read(in,1024*1024),StandardCharsets.UTF_8));}catch(Exception e){message(T.t("Licencias"),T.t("No se pudo abrir este aviso"));}
    }).show();}catch(Exception e){message(T.t("Licencias"),T.t("Los avisos están disponibles en el código fuente de esta release"));}}
    private void importSystemFile(){
        new AlertDialog.Builder(this).setTitle(T.t("Archivos del sistema")).setMessage(T.t("Añade disksys.rom para Famicom Disk System o archivos ZIP de BIOS/parent para MAME. Conserva sus nombres originales. Usa archivos de los que dispongas legítimamente."))
            .setPositiveButton(T.t("Elegir archivo"),(d,w)->{try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE),31);}catch(android.content.ActivityNotFoundException e){message(T.t("Archivos del sistema"),T.t("Esta TV necesita un selector de documentos compatible para importar archivos."));}}).setNegativeButton(T.t("Cancelar"),null).show();
    }
    /** Phone app: each person adds their own BIOS (PS2 needs one); FDS and MAME files as before. */
    private void biosFiles(){
        java.io.File ps2=Bios.ps2(this);
        String[] items={T.t("BIOS de PS2: ")+(ps2!=null?ps2.getName():T.t("no añadida")),T.t("Quitar la BIOS de PS2"),T.t("Otros archivos (Famicom Disk System, MAME)")};
        new AlertDialog.Builder(this).setTitle(T.t("Archivos BIOS")).setItems(items,(d,w)->{
            if(w==0){try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE),32);}catch(android.content.ActivityNotFoundException e){message(T.t("Archivos BIOS"),T.t("No hay un selector de archivos en este teléfono."));}}
            else if(w==1){Bios.removePs2(this);render();}
            else importSystemFile();
        }).setNegativeButton(T.t("Cancelar"),null).show();
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        if(request==84){
            super.onActivityResult(request,result,data);
            if(result!=RESULT_OK||data==null||data.getData()==null)return;
            try{
                getContentResolver().takePersistableUriPermission(data.getData(),Intent.FLAG_GRANT_READ_URI_PERMISSION);
                getSharedPreferences("dock",MODE_PRIVATE).edit().putString("peanutsTree",data.getData().toString()).apply();
                if("switch_shelf".equals(page))render();
            } catch(SecurityException ex) { Toast.makeText(this,"No se pudo conservar el permiso de lectura",Toast.LENGTH_LONG).show(); }
            return;
        }
        if(request==33){super.onActivityResult(request,result,data);if(result!=RESULT_OK||data==null||data.getData()==null)return;
            String path=PhoneGames.pathOf(data.getData());if(path==null){Toast.makeText(this,T.t("No se pudo usar esa carpeta."),Toast.LENGTH_LONG).show();return;}
            PhoneGames.addFolder(this,path);if(PhoneGames.canReadFolders())scanFolders(true);render();return;}
        if(request==34){super.onActivityResult(request,result,data);if(result!=RESULT_OK||data==null||data.getData()==null)return;android.net.Uri uri=data.getData();
            String name="driver";try(android.database.Cursor c=getContentResolver().query(uri,new String[]{android.provider.OpenableColumns.DISPLAY_NAME},null,null,null)){if(c!=null&&c.moveToFirst())name=c.getString(0);}catch(Exception ignored){}
            String fname=name;new Thread(()->{String err;try{err=PhoneGames.addDriver(this,uri,fname);}catch(Exception e){err=e.getMessage();}String fe=err;
                runOnUiThread(()->{Toast.makeText(this,fe==null?T.t("Controlador de GPU instalado"):fe,Toast.LENGTH_LONG).show();render();});}).start();return;}
        if(request==32){super.onActivityResult(request,result,data);if(result!=RESULT_OK||data==null||data.getData()==null)return;android.net.Uri uri=data.getData();
            new Thread(()->{String err;try{err=Bios.addPs2(this,uri);}catch(Exception e){err=e.getMessage();}String fe=err;
                runOnUiThread(()->{Toast.makeText(this,fe==null?T.t("BIOS de PS2 añadida"):fe,Toast.LENGTH_LONG).show();render();});}).start();return;}
        super.onActivityResult(request,result,data);if(request!=31||result!=RESULT_OK||data==null||data.getData()==null)return;
        android.net.Uri uri=data.getData();new Thread(()->{try{
            String filename=null;try(android.database.Cursor cursor=getContentResolver().query(uri,new String[]{android.provider.OpenableColumns.DISPLAY_NAME},null,null,null)){if(cursor!=null&&cursor.moveToFirst())filename=cursor.getString(0);}
            if(filename==null||(!filename.equalsIgnoreCase("disksys.rom")&&!filename.toLowerCase(java.util.Locale.ROOT).matches("[a-z0-9_+.\\-]+\\.zip")))throw new java.io.IOException(T.t("Selecciona disksys.rom o un ZIP con su nombre original"));
            java.io.File folder=new java.io.File(getFilesDir(),"bios");if(!folder.isDirectory()&&!folder.mkdirs())throw new java.io.IOException(T.t("No se pudo crear la carpeta del sistema"));
            java.io.File temp=java.io.File.createTempFile("system-",".tmp",getCacheDir());try{
                try(InputStream in=getContentResolver().openInputStream(uri);java.io.OutputStream out=new java.io.FileOutputStream(temp)){if(in==null)throw new java.io.IOException(T.t("No se pudo abrir el archivo"));GameStorage.copy(in,out,64L*1024*1024);}
                GameStorage.copyAtomic(temp,new java.io.File(folder,filename.toLowerCase(java.util.Locale.ROOT)));
            }finally{temp.delete();}runOnUiThread(()->Toast.makeText(this,T.t("Archivo del sistema añadido"),Toast.LENGTH_LONG).show());
        }catch(Exception e){runOnUiThread(()->message(T.t("Archivos del sistema"),e.getMessage()));}},"system-import").start();
    }
    private void controllers() {
        java.util.ArrayList<InputDevice> devices=new java.util.ArrayList<>();
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice device = InputDevice.getDevice(id);
            if (device != null && ((device.getSources() & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                    || (device.getSources() & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK)) devices.add(device);
        }
        if(devices.isEmpty()){message(T.t("Perfiles de controles"),T.t("No se detectaron mandos. Vincula uno por Bluetooth o USB desde los ajustes de Android TV."));return;}
        String[] names=new String[devices.size()];
        for(int i=0;i<names.length;i++)names[i]=ControllerProfiles.model(devices.get(i))+" · "+devices.get(i).getName();
        new AlertDialog.Builder(this).setTitle(T.t("Perfil por control")).setItems(names,(d,w)->controllerProfile(devices.get(w))).show();
    }
    private void controllerProfile(InputDevice device) {
        float[] values={.20f,.40f,.60f};String[] choices={T.t("Zona muerta: baja (20%)"),T.t("Zona muerta: media (40%)"),T.t("Zona muerta: alta (60%)")};
        int choice=0;float current=controllers.deadzone(device);for(int i=0;i<values.length;i++)if(Math.abs(values[i]-current)<.05f)choice=i;
        new AlertDialog.Builder(this).setTitle(ControllerProfiles.model(device))
            .setSingleChoiceItems(choices,choice,(dialog,which)->{
                controllers.deadzone(device,values[which]);Toast.makeText(this,T.t("Perfil guardado para este dispositivo"),Toast.LENGTH_SHORT).show();
            })
            .setNeutralButton(T.t("Diagnóstico"),(d,w)->{
                ControllerProfiles.State s=controllers.state(device.getId());
                message(T.t("Entradas independientes"),String.format(java.util.Locale.ROOT,
                    T.t("ID: %04x:%04x\nD-pad teclas: %d, %d\nD-pad HAT: %d, %d\nStick izquierdo: %.2f, %.2f\nStick derecho: %.2f, %.2f\n\nCada origen mantiene su estado separado. Los núcleos usan perfiles independientes por control y por jugador, sin mezclar D-pad y joystick."),
                    device.getVendorId(),device.getProductId(),s.keyX,s.keyY,s.hatX,s.hatY,s.leftX,s.leftY,s.rightX,s.rightY));
            }).setNegativeButton(T.t("Jugador"),(d,w)->new AlertDialog.Builder(this).setTitle(T.t("Asignar mando"))
                .setSingleChoiceItems(new String[]{T.t("Automático"),T.t("Jugador 1"),T.t("Jugador 2"),T.t("Jugador 3"),T.t("Jugador 4")},controllers.player(device)+1,(x,which)->{controllers.player(device,which-1);x.dismiss();}).show()).setPositiveButton(T.t("Listo"),null).show();
    }
    private void message(String title, String body) { new AlertDialog.Builder(this).setTitle(title).setMessage(body).setPositiveButton(T.t("Entendido"), null).show(); }
    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (dockedTV() && root!=null) {
            int key=event.getKeyCode();
            int dir=key==KeyEvent.KEYCODE_DPAD_LEFT?View.FOCUS_LEFT:
                key==KeyEvent.KEYCODE_DPAD_RIGHT?View.FOCUS_RIGHT:
                key==KeyEvent.KEYCODE_DPAD_UP?View.FOCUS_UP:
                key==KeyEvent.KEYCODE_DPAD_DOWN?View.FOCUS_DOWN:0;
            if(dir!=0 || key==KeyEvent.KEYCODE_DPAD_CENTER || key==KeyEvent.KEYCODE_ENTER || key==KeyEvent.KEYCODE_BUTTON_A) {
                if(event.getAction()==KeyEvent.ACTION_DOWN) {
                    View f=tvFocus();
                    if(f==null) {
                        f=firstContentFocusable(root);
                        if(f!=null) f.requestFocusFromTouch();
                    }
                    if(f!=null) {
                        if(dir==0) { if(event.getRepeatCount()==0) f.performClick(); }
                        else if(!f.dispatchKeyEvent(event)) {
                            View next=f.focusSearch(dir);
                            if(next!=null) next.requestFocusFromTouch();
                        }
                    }
                }
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }
    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if(controllers.key(event,true))return true;
        if (keyCode == KeyEvent.KEYCODE_BUTTON_B) { onBackPressed(); return true; }
        if (keyCode == KeyEvent.KEYCODE_BUTTON_A) {
            View focus = tvFocus(); if (focus != null && event.getRepeatCount() == 0) focus.performClick(); return true;
        }
        if (keyCode == KeyEvent.KEYCODE_BUTTON_START) { route("settings"); return true; }
        if (keyCode == KeyEvent.KEYCODE_BUTTON_Y && (page.equals("library")||page.equals("home"))) { search(); return true; }
        if (keyCode == KeyEvent.KEYCODE_BUTTON_X && page.equals("library")) { if (focusedGame != null) { library.toggleFavorite(focusedGame); libraryFocus = "game_" + focusedGame.id; lastFocus = libraryFocus; render(); } return true; }
        if (keyCode == KeyEvent.KEYCODE_BUTTON_X && !page.equals("welcome") && !page.equals("loading")) { openFavorites(); return true; }
        return super.onKeyDown(keyCode, event);
    }
    @Override public boolean onKeyUp(int keyCode,KeyEvent event) {
        controllers.key(event,false);
        if(keyCode==KeyEvent.KEYCODE_BUTTON_A||keyCode==KeyEvent.KEYCODE_BUTTON_B||keyCode==KeyEvent.KEYCODE_BUTTON_START||keyCode==KeyEvent.KEYCODE_BUTTON_X||(keyCode==KeyEvent.KEYCODE_BUTTON_Y&&(page.equals("library")||page.equals("home"))))return true;
        return super.onKeyUp(keyCode,event);
    }
    @Override public boolean onGenericMotionEvent(MotionEvent event) {
        if(event.getAction()==MotionEvent.ACTION_MOVE && (event.getSource()&InputDevice.SOURCE_JOYSTICK)==InputDevice.SOURCE_JOYSTICK) {
            int direction=controllers.motion(event);
            if(direction!=0) {
                View focused=tvFocus();
                if(focused!=null&&"hero_console".equals(focused.getTag())&&(direction==View.FOCUS_LEFT||direction==View.FOCUS_RIGHT))moveHero(direction==View.FOCUS_RIGHT?1:-1);
                else if(focused!=null){View next=focused.focusSearch(direction);if(next!=null){if(dockedTV())next.requestFocusFromTouch();else next.requestFocus();}}
            }
            return true;
        }
        return super.onGenericMotionEvent(event);
    }
    @Override public void onBackPressed() {
        if (embedded != null && (page.equals(embedded) || page.equals("home") || page.equals("welcome"))) { finish(); return; }
        if(page.equals("welcome")){drive.skip();route("home");return;}
        if (page.equals("switch_shelf")) { if(switchShelfReturn.equals("library")) backToLibrary(); else route("settings"); }
        else if (page.equals("loading")) backToLibrary();
        else if (page.equals("backups") || page.equals("artwork") || page.equals("resolution") || page.equals("phone") || page.equals("consoles") || page.equals("home_layout")) route("settings");
        else if (!page.equals("home")) route("home");
        else new AlertDialog.Builder(this).setTitle(T.t("Salir de RetroStream"))
                    .setPositiveButton(T.t("Salir"), (d,w) -> finish()).setNegativeButton(T.t("Cancelar"), null).show();
    }
    @Override protected void onDestroy() {if(dockPanel!=null)dockPanel.release();drive.detach(driveListener);inputManager.unregisterInputDeviceListener(inputListener);artCancel.set(true); artwork.close(); if (isFinishing() && embedded == null && dockPanel==null) { drive.releaseAll(); TemporaryRoms.purge(getApplicationContext()); } super.onDestroy(); }
    private final Runnable syncRedraw=()->{if(!isFinishing()&&root!=null&&page!=null&&!page.equals("welcome")&&!page.equals("loading")){rememberLibrary();library=new Library(this);render();}};
    @Override protected void onPause(){Sync.unwatch(syncRedraw);cancelPending();super.onPause();}
    @Override public void onConfigurationChanged(android.content.res.Configuration c){super.onConfigurationChanged(c);if(dockPanel!=null)dockPanel.rotate();if(!dockedTV()&&root!=null)render();}
    @Override protected void onStart(){super.onStart();if(dockPanel!=null)dockPanel.resume();if(drive!=null)drive.appVisible(true);}
    @Override protected void onStop(){
        if(dockPanel!=null)dockPanel.stop();
        if(drive!=null)drive.appVisible(false);
        if(switchLaunchPending && root!=null) {
            rememberLibrary();
            switchSleeping=true;
            artwork.suspendForGame();
            // Keep the presentation container, not the decoded library views.
            // onResume reconstructs the library and restores its focus and scroll.
            root.removeAllViews();
            activeScroll=null;infoPanel=null;content=null;body=null;catalogStatus=null;
        }
        super.onStop();
    }
    @Override public void onTrimMemory(int level){
        super.onTrimMemory(level);
        if(artwork!=null && level>=android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) artwork.trimDecoded();
    }
    @Override protected void onResume(){
        super.onResume();
        boolean resumeSwitch=switchSleeping;
        if(resumeSwitch){switchSleeping=false;artwork.resumeAfterGame();}
        switchLaunchPending=false;
        if(resumeSwitch && library!=null){library=new Library(this);render();}
        if (!resumeSwitch && BuildConfig.PHONE && library!=null && root!=null && page!=null && !page.equals("loading")) { library=new Library(this); if(console==Console.SWITCH || page.equals("home")) render(); }
        if(BuildConfig.PHONE&&page!=null&&page.equals("phone")&&root!=null)render();   // back from the file access setting
        if(drive!=null)Screenshots.uploadPending(this,drive);
        if(drive!=null)drive.inMenu();
        Sync.watch(this,syncRedraw);
        // Saves changed while playing are copied to the Telegram channel in the background.
        if(drive!=null&&drive.ready()&&page!=null&&!page.equals("welcome"))SaveBackups.uploadAll(this,drive,p->kotlin.Unit.INSTANCE,(ok,msg)->kotlin.Unit.INSTANCE);
    }
}
