package dev.nxnative.android;

/** Pure policy: optional limits are never allowed to increase the player's render scale. */
final class RetroPerformancePolicy {
    static final String[] MODES = {"current", "balanced", "performance", "eco"};
    static int mode(String value) {
        for (int i = 0; i < MODES.length; i++) if (MODES[i].equals(value)) return i;
        return 0;
    }
    static int renderQuarters(String value, int current) {
        switch (mode(value)) {
            case 1: return Math.min(current, 4);
            case 2: return Math.min(current, 3);
            case 3: return Math.min(current, 2);
            default: return current;
        }
    }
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
