package dev.nxnative.android;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.format.Formatter;
import android.widget.Toast;
import dev.peanuts.ui.Sheet;
import java.io.File;
import java.util.List;
import java.util.Locale;

/** RetroStream's opt-in per-title render limits. No driver, FPS or cache path changes. */
public final class RetroPerformance {
    private RetroPerformance() {}
    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("rs_switch_profiles", Context.MODE_PRIVATE); }
    private static String key(String id) { return id.toUpperCase(Locale.ROOT); }
    private static boolean spanish(Context c) {
        return "es".equals(c.getSharedPreferences("language", Context.MODE_PRIVATE).getString("lang", Locale.getDefault().getLanguage()));
    }
    private static String tr(Context c, String en, String es) { return spanish(c) ? es : en; }
    private static String mode(Context c, String id) {
        return RetroPerformancePolicy.title(id) ? prefs(c).getString(key(id), "current") : "current";
    }
    private static String[] labels(Context c) {
        return spanish(c) ? new String[]{"Actual", "Equilibrado", "Rendimiento", "Ahorro de batería"}
                : new String[]{"Current", "Balanced", "Performance", "Battery saver"};
    }
    public static String label(Context c, String id) {
        return labels(c)[RetroPerformancePolicy.mode(mode(c,id))];
    }

    /**
     * The native runtime's own resolution scale path, with an optional ceiling.
     * Current mode delegates byte-for-byte to the original function. The game
     * retains its own recommendation and driver; user env overrides still win.
     * Shader preparation boots are intentionally excluded by the caller.
     */
    static void scaleEnv(Context c, String id, List<String> env) {
        int original = ResScale.quarters(c,id);
        int q = RetroPerformancePolicy.renderQuarters(mode(c,id),original);
        if (q == original) { ResScale.env(c,id,env); return; }
        env.add("DM_RES_SCALE=" + (q == 4 ? "1" : q == 3 ? "0.75" : "0.5"));
    }

    public static void picker(Activity a, String id, String name, Runnable changed) {
        if (!RetroPerformancePolicy.title(id)) return;
        String[] shortLabels = labels(a);
        String[] details = spanish(a)
                ? new String[]{"Conserva tus ajustes y las recomendaciones del motor.", "Escala máxima 1×; evita el supermuestreo.", "Escala máxima 0.75×; reduce el trabajo de la GPU.", "Escala máxima 0.5×; imagen más suave, menor carga gráfica."}
                : new String[]{"Keep your settings and engine recommendations.", "Render scale at most 1×; avoids supersampling.", "Render scale at most 0.75×; reduces GPU work.", "Render scale at most 0.5×; softer image, less GPU work."};
        String[] rows = new String[shortLabels.length];
        for (int i = 0; i < rows.length; i++) rows[i] = shortLabels[i] + "\n" + details[i];
        new Sheet(a, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(tr(a,"Performance profile · ","Perfil de rendimiento · ") + name)
                .setSingleChoiceItems(rows, RetroPerformancePolicy.mode(mode(a,id)), (d,w) -> {
                    boolean ok = prefs(a).edit().putString(key(id), RetroPerformancePolicy.MODES[w]).commit();
                    d.dismiss();
                    if (ok) {
                        Toast.makeText(a,tr(a,"Applies on the next start. Driver and game speed unchanged.","Se aplica en el próximo inicio. Controlador y velocidad sin cambios."),Toast.LENGTH_LONG).show();
                        if (changed != null) changed.run();
                    } else Toast.makeText(a,tr(a,"Could not save profile.","No se pudo guardar el perfil."),Toast.LENGTH_LONG).show();
                })
                .setNeutralButton(tr(a,"Shader cache","Caché de sombreadores"),(d,w)->showCache(a,id,name))
                .setNegativeButton(tr(a,"Cancel","Cancelar"),null).show();
    }

    public static void showCache(Activity a, String id, String name) {
        if (!RetroPerformancePolicy.title(id)) return;
        File home = a.getExternalFilesDir(null);
        File dir = home == null ? null : new File(home,"temp/" + key(id));
        File[] files = dir == null ? null : dir.listFiles();
        long bytes = 0, latest = 0;
        int blobs = 0, count = 0;
        if (files != null) for (File f : files) {
            if (!RetroPerformancePolicy.cacheFile(f.getName()) || !f.isFile() || f.length() == 0) continue;
            count++; bytes += f.length(); latest = Math.max(latest,f.lastModified());
            if (RetroPerformancePolicy.pipeline(f.getName())) blobs++;
        }
        boolean seed = false;
        try (java.io.InputStream in = a.getAssets().open("profiles/" + key(id) + ".seed")) { seed = in.read() != -1; } catch (java.io.IOException ignored) {}
        String status = home == null || (dir != null && dir.exists() && files == null)
                ? tr(a,"Cache folder unavailable.","Carpeta de caché no disponible.")
                : count == 0 ? tr(a,"No saved pipeline-cache data in the default folder yet.","Todavía no hay datos de caché guardados en la carpeta predeterminada.")
                : tr(a,"Cache on disk: ","Caché en disco: ") + Formatter.formatShortFileSize(a,bytes) + "\n"
                  + tr(a,"Pipeline files: ","Archivos de pipelines: ") + blobs + "\n"
                  + tr(a,"Cache and metadata files: ","Archivos de caché y metadatos: ") + count
                  + (latest > 0 ? "\n" + tr(a,"Last updated: ","Última actualización: ") + java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(latest)) : "");
        status += "\n\n" + tr(a,"Bundled prewarm data: ","Datos de precalentamiento incluidos: ") + (seed ? tr(a,"Available","Disponible") : tr(a,"Not supplied for this title","No incluidos para este juego"));
        status += "\n" + tr(a,"Saved profile: ","Perfil guardado: ") + label(a,id);
        status += "\n\n" + tr(a,"This checks existing files only. The engine validates driver and shader compatibility at startup. No caches, games or saves are modified.",
                "Solo se comprueban los archivos existentes. El motor valida la compatibilidad al iniciar. No se modifica la caché ni los juegos ni las partidas.");
        new Sheet(a, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(tr(a,"Shader cache · ","Caché de sombreadores · ") + name)
                .setMessage(status).setPositiveButton(tr(a,"Close","Cerrar"),null).show();
    }
}
