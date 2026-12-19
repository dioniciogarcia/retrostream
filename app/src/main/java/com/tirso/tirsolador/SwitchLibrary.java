package com.tirso.tirsolador;

import android.content.Context;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The embedded engine owns all game files. RetroStream only presents its catalog. */
final class SwitchLibrary {
    private static final String PREFIX = "local:switch:";
    static List<Game> games(Context context) {
        List<Game> out = new ArrayList<>();
        if (!BuildConfig.PHONE) return out;
        try {
            Class<?> bridge = Class.forName("dev.nxnative.android.RetroMigrationBridge");
            Object rows = bridge.getMethod("library", Context.class).invoke(null, context);
            if (rows instanceof Iterable<?>) for (Object row : (Iterable<?>) rows) {
                if (!(row instanceof String[])) continue;
                String[] r = (String[]) row;
                if (r.length < 4 || !valid(r[0]) || r[1].trim().isEmpty()) continue;
                String id = r[0].toUpperCase(Locale.ROOT);
                long size = 0; try { size = Long.parseLong(r[3]); } catch (NumberFormatException ignored) {}
                out.add(new Game(PREFIX + id, r[1], Console.SWITCH, "", id, 0, 0, 0, 0, r[2], size));
            }
        } catch (Exception | LinkageError e) {
            android.util.Log.w("RetroStream", "Switch catalog unavailable", e);
        }
        return out;
    }
    private static boolean valid(String id) { return id != null && id.matches("[0-9A-Fa-f]{16}"); }
    static String titleId(Game g) { return g.id.startsWith(PREFIX) ? g.id.substring(PREFIX.length()) : ""; }
    static File cover(Context c, String id) {
        if (!valid(id)) return null;
        File shown = new File(new File(c.getFilesDir(), "icons"), id.toUpperCase(Locale.ROOT) + ".png");
        if (shown.isFile()) return shown;
        File original = new File(new File(new File(c.getFilesDir(), "peanuts-pictures"), id.toUpperCase(Locale.ROOT)), "game-cover.png");
        return original.isFile() ? original : null;
    }
    static File image(Context c, Game g, String... kinds) {
        String id = titleId(g);
        for (String kind : kinds) {
            if ("Named_Logos".equals(kind) || "Named_Titles".equals(kind) || "Named_Boxarts".equals(kind)) {
                File file = cover(c, id);
                if (file != null) return file;
            }
        }
        return null;
    }
}
