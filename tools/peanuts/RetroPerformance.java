package dev.peanuts.app;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.format.Formatter;
import android.os.Build;
import java.util.Map;
import android.widget.Toast;
import dev.peanuts.ui.Sheet;
import java.io.File;
import java.util.List;
import java.util.Locale;

/** RetroStream's opt-in per-title render limits. Device-aware, opt-in render limits and explicit per-title tuning. No automatic driver or cache changes. */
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
        return spanish(c) ? new String[]{"Actual", "Equilibrado", "Rendimiento", "Ahorro de batería", "Recomendado para el dispositivo"}
                : new String[]{"Current", "Balanced", "Performance", "Battery saver", "Device recommended"};
    }
    public static String label(Context c, String id) {
        return labels(c)[RetroPerformancePolicy.mode(mode(c,id))];
    }

    private static final class Device {
        final long ramMiB;
        final String tier, soc, gpu;
        final int cap;
        final boolean s20fe;
        Device(Context c) {
            long ram = 0;
            boolean low = false;
            try {
                ActivityManager am = (ActivityManager)c.getSystemService(Context.ACTIVITY_SERVICE);
                if (am != null) {
                    ActivityManager.MemoryInfo mem = new ActivityManager.MemoryInfo();
                    am.getMemoryInfo(mem);
                    ram = mem.totalMem / (1024L * 1024L);
                    low = am.isLowRamDevice();
                }
            } catch (RuntimeException ignored) {}
            ramMiB = ram;
            Map<String,String> facts = Prefs.facts(c, GpuDriver.SYSTEM);
            soc = Build.VERSION.SDK_INT >= 31 && Build.SOC_MODEL != null ? Build.SOC_MODEL : "";
            gpu = facts.getOrDefault("gpu.name", "");
            tier = RetroPerformancePolicy.gpuTier(soc, Build.BOARD, gpu, facts.get("gpu.vendor"));
            cap = RetroPerformancePolicy.suggestedQuarters(tier, ramMiB, low);
            s20fe = RetroPerformancePolicy.s20Fe(Build.MANUFACTURER, Build.MODEL, tier);
        }
        String gpuLabel(Context c) {
            if (!gpu.isEmpty()) return gpu;
            if (RetroPerformancePolicy.ADRENO_650.equals(tier)) return "Adreno 650 (SoC)";
            if (RetroPerformancePolicy.ADRENO_660.equals(tier)) return "Adreno 660 (SoC)";
            if (RetroPerformancePolicy.ADRENO_740.equals(tier)) return "Adreno 740 (SoC)";
            return tr(c,"Not confirmed","Sin confirmar");
        }
    }
    private static String scale(int q) {
        return java.math.BigDecimal.valueOf(q).divide(java.math.BigDecimal.valueOf(4)).stripTrailingZeros().toPlainString() + "×";
    }
    private static boolean save(Activity a, String id, String value, Runnable changed) {
        boolean ok = prefs(a).edit().putString(key(id), value).commit();
        if (ok) {
            Toast.makeText(a,tr(a,"Applies on the next start. Driver and game speed unchanged.","Se aplica en el próximo inicio. Controlador y velocidad sin cambios."),Toast.LENGTH_LONG).show();
            if (changed != null) changed.run();
        } else Toast.makeText(a,tr(a,"Could not save profile.","No se pudo guardar el perfil."),Toast.LENGTH_LONG).show();
        return ok;
    }
    /** Preview recommendations; no settings are changed by opening this page. */
    private static void deviceDetails(Activity a, String id, String name, Runnable changed) {
        Device d = new Device(a);
        int base = ResScale.quarters(a,id);
        boolean light = RetroPerformancePolicy.preferLightSettings(d.cap);
        boolean canChooseConsole = Profile.of(id) != null && ScreenMode.fixed(id) == null;
        GpuDriver.Info selected = GpuDriver.selected(a,id);
        String driver = selected == null ? tr(a,"System","Sistema") : selected.label();
        String advice = d.s20fe
                ? tr(a,"TurnipZ v0.3.0 worked on the tested S20 FE; keep your working driver. No driver is installed or selected here.",
                    "TurnipZ v0.3.0 funcionó en el S20 FE probado; conserva el controlador que te funciona. Aquí no se instala ni se selecciona ninguno.")
                : tr(a,"Keep a known-good driver for this game. No automatic driver selection.",
                    "Conserva un controlador que funcione con este juego. No hay selección automática de controlador.");
        String console = canChooseConsole ? ScreenMode.SHORT[ScreenMode.mode(a,id)] : tr(a,"Managed by the game's profile","Gestionado por el perfil del juego");
        String message = Build.MANUFACTURER + " " + Build.MODEL
                + "\n" + tr(a,"SoC: ","Procesador: ") + (d.soc.isEmpty() ? tr(a,"Unknown","Desconocido") : d.soc)
                + "\nGPU: " + d.gpuLabel(a)
                + "\n" + tr(a,"Usable physical RAM: ","RAM física utilizable: ") + (d.ramMiB > 0 ? Formatter.formatShortFileSize(a,d.ramMiB * 1024L * 1024L) : tr(a,"Unknown","Desconocida"))
                + "\n\n" + tr(a,"Configured engine scale: ","Escala configurada del motor: ") + scale(base)
                + "\n" + tr(a,"Suggested ceiling: ","Límite recomendado: ") + scale(d.cap)
                + "\n" + tr(a,"With device profile: ","Con perfil del dispositivo: ") + scale(Math.min(base,d.cap))
                + "\n\n" + tr(a,"Selected driver: ","Controlador seleccionado: ") + driver + "\n" + advice
                + "\n\n" + tr(a,"Console mode: ","Modo de consola: ") + console
                + "\n" + tr(a,"Frame generation: ","Generación de fotogramas: ") + (Lsfg.on(a,id) ? FrameGenChoice.name(Lsfg.choice(a,id)) : tr(a,"Off","Desactivada"))
                + (light ? "\n" + tr(a,"For a lighter setup, use Handheld where available and turn off frame generation.",
                                         "Para reducir la carga, usa modo portátil si está disponible y desactiva la generación de fotogramas.") : "")
                + "\n\n" + tr(a,"A starting recommendation, not a benchmark. Advanced environment overrides still take precedence. The profile never raises your scale.",
                                 "Es una recomendación inicial, no una prueba de rendimiento. Los ajustes avanzados tienen prioridad. El perfil nunca aumenta tu escala.");
        Sheet sheet = new Sheet(a, android.R.style.Theme_DeviceDefault_Dialog_Alert);
        sheet.setTitle(tr(a,"Device recommendations · ","Recomendaciones del dispositivo · ") + name)
                .setMessage(message)
                .setPositiveButton(tr(a,"Use device profile","Usar perfil del dispositivo"),(x,w)->save(a,id,"device",changed))
                .setNegativeButton(tr(a,"Close","Cerrar"),null);
        if (light) sheet.setNeutralButton(tr(a,"Lightweight options","Opciones ligeras"),(x,w)->lightSettings(a,id,name,canChooseConsole,changed));
        sheet.show();
    }
    /** Explicit additional tuning only. Write only per-title engine settings, in a single commit. */
    private static void lightSettings(Activity a, String id, String name, boolean canChooseConsole, Runnable changed) {
        String body = canChooseConsole
                ? tr(a,"Set this game's console mode to Handheld and turn frame generation off?",
                    "¿Configurar este juego en modo portátil y desactivar la generación de fotogramas?")
                : tr(a,"Turn frame generation off for this game? Its required console mode will be kept.",
                    "¿Desactivar la generación de fotogramas de este juego? Se conserva su modo de consola obligatorio.");
        new Sheet(a, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(tr(a,"Lightweight options · ","Opciones ligeras · ") + name)
                .setMessage(body + "\n\n" + tr(a,"This changes the game's existing engine settings. The GPU driver, resolution, saves and cache stay the same. You can change these options again in Game settings.",
                    "Se modifican los ajustes del motor de este juego. No cambian el controlador, la resolución, las partidas ni la caché. Puedes volver a cambiar estas opciones en Ajustes del juego."))
                .setPositiveButton(tr(a,"Apply","Aplicar"),(x,w)->{
                    SharedPreferences.Editor e = Prefs.of(a).edit().putInt(Prefs.gameKey(FrameGenChoice.KEY,id),FrameGenChoice.OFF);
                    if (canChooseConsole) e.putInt(Prefs.gameKey(ScreenMode.KEY,id),1);
                    boolean ok = e.commit();
                    Toast.makeText(a,ok ? tr(a,"Saved for this game. Restart it to apply.","Guardado para este juego. Reinícialo para aplicar.")
                            : tr(a,"Could not save settings.","No se pudieron guardar los ajustes."),Toast.LENGTH_LONG).show();
                    if (ok && changed != null) changed.run();
                }).setNegativeButton(tr(a,"Cancel","Cancelar"),null).show();
    }

    /**
     * The native runtime's own resolution scale path, with an optional ceiling.
     * Current mode delegates byte-for-byte to the original function. The game
     * retains its own recommendation and driver; user env overrides still win.
     * Shader preparation boots are intentionally excluded by the caller.
     */
    static void scaleEnv(Context c, String id, List<String> env) {
        int original = ResScale.quarters(c,id);
        String selected = mode(c,id);
        int q = RetroPerformancePolicy.renderQuarters(selected,original,
                "device".equals(selected) ? new Device(c).cap : 4);
        if (q == original) { ResScale.env(c,id,env); return; }
        env.add("DM_RES_SCALE=" + (q == 4 ? "1" : q == 3 ? "0.75" : "0.5"));
    }

    public static void picker(Activity a, String id, String name, Runnable changed) {
        if (!RetroPerformancePolicy.title(id)) return;
        String[] shortLabels = labels(a);
        String[] details = spanish(a)
                ? new String[]{"Conserva tus ajustes y las recomendaciones del motor.", "Escala máxima 1×; evita el supermuestreo.", "Escala máxima 0.75×; reduce el trabajo de la GPU.", "Escala máxima 0.5×; imagen más suave, menor carga gráfica."}
                : new String[]{"Keep your settings and engine recommendations.", "Render scale at most 1×; avoids supersampling.", "Render scale at most 0.75×; reduces GPU work.", "Render scale at most 0.5×; softer image, less GPU work."};
        Device device = new Device(a);
        String[] rows = new String[shortLabels.length];
        for (int i = 0; i < details.length; i++) rows[i] = shortLabels[i] + "\n" + details[i];
        rows[4] = shortLabels[4] + "\n" + tr(a,"Suggested ceiling: ","Límite recomendado: ") + scale(device.cap)
                + tr(a," · Review device details below."," · Consulta los datos del dispositivo abajo.");
        new Sheet(a, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(tr(a,"Performance profile · ","Perfil de rendimiento · ") + name)
                .setSingleChoiceItems(rows, RetroPerformancePolicy.mode(mode(a,id)), (d,w) -> {
                    d.dismiss();
                    if (w == 4) deviceDetails(a,id,name,changed);
                    else save(a,id,RetroPerformancePolicy.MODES[w],changed);
                })
                .setPositiveButton(tr(a,"Device details","Datos del dispositivo"),(d,w)->deviceDetails(a,id,name,changed))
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

