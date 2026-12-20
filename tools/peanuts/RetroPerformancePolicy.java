package dev.nxnative.android;

/** Pure policy: optional limits are never allowed to increase the player's render scale. */
final class RetroPerformancePolicy {
    static final String[] MODES = {"current", "balanced", "performance", "eco", "device"};
    static int mode(String value) {
        for (int i = 0; i < MODES.length; i++) if (MODES[i].equals(value)) return i;
        return 0;
    }
    static int renderQuarters(String value, int current) {
        return renderQuarters(value, current, 4);
    }
    static int renderQuarters(String value, int current, int suggested) {
        switch (mode(value)) {
            case 1: return Math.min(current, 4);
            case 2: return Math.min(current, 3);
            case 3: return Math.min(current, 2);
            case 4: return Math.min(current, suggested == 2 || suggested == 3 || suggested == 4 ? suggested : 4);
            default: return current;
        }
    }

    // Only use hardware facts or known SoC identifiers; never infer Snapdragon from a product name.
    static final String ADRENO_650 = "adreno650", ADRENO_660 = "adreno660", ADRENO_740 = "adreno740",
            OTHER = "other", UNKNOWN = "unknown";
    static String norm(String s) {
        return s == null ? "" : s.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }
    static String gpuTier(String soc, String board, String gpu, String vendor) {
        String g = norm(gpu).replace("adrenotm", "adreno").replace("adrenor", "adreno"), s = norm(soc), b = norm(board);
        // A recorded non-Qualcomm vendor takes precedence over model or board hints.
        if (vendor != null && !vendor.trim().isEmpty()) {
            try { if (Long.decode(vendor.trim()) != 0x5143L) return OTHER; }
            catch (NumberFormatException ignored) { /* malformed/unknown */ }
        }
        if (g.contains("adreno650")) return ADRENO_650;
        if (g.contains("adreno660")) return ADRENO_660;
        if (g.contains("adreno740")) return ADRENO_740;
        if (!g.isEmpty() && !g.contains("unknown") && !g.contains("notreported")) return OTHER;
        if (s.startsWith("exynos") || s.startsWith("mt") || s.startsWith("tensor") || b.startsWith("exynos")) return OTHER;
        if (s.startsWith("sm8250") || s.contains("snapdragon865") || b.equals("kona")) return ADRENO_650;
        if (s.startsWith("sm8350") || s.contains("snapdragon888") || b.equals("lahaina")) return ADRENO_660;
        if (s.startsWith("sm8550") || s.contains("snapdragon8gen2") || b.equals("kalama")) return ADRENO_740;
        return UNKNOWN;
    }
    static int suggestedQuarters(String tier, long ramMiB, boolean lowRam) {
        // Android reports usable physical memory, not the marketed RAM capacity.
        if (lowRam || (ramMiB > 0 && ramMiB <= 4608)) return 2;
        if (ramMiB > 0 && ramMiB < 7168) return 3;
        if (ADRENO_650.equals(tier) || ADRENO_660.equals(tier)) return 3;
        return 4;
    }
    static boolean s20Fe(String manufacturer, String model, String tier) {
        String m = norm(model);
        return "samsung".equals(norm(manufacturer)) && (m.startsWith("smg780g") || m.startsWith("smg781"))
                && ADRENO_650.equals(tier);
    }
    static boolean preferLightSettings(int suggested) { return suggested <= 3; }
    static boolean title(String id) { return id != null && id.matches("[0-9A-Fa-f]{16}"); }
    static boolean pipeline(String name) {
        return name != null && name.matches("vk_pipelines(?:-[^/]+)?\\.bin");
    }
    static boolean cacheFile(String name) {
        if (name == null || name.contains("/") || name.endsWith(".tmp")) return false;
        return pipeline(name)
                || name.matches("vk_pipelines(?:-[^/]+)?\\.bin\\.(?:lib|heavy|keys|parts(?:\\.done|\\.delta)?)")
                || name.matches("vk_pipelines\\.keys(?:\\.programs2|\\.[^/]+\\.(?:hot|tf))?");
    }
}
