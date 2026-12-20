package dev.nxnative.android;
final class RetroPerformancePolicyTest {
    private static void check(boolean result) { if (!result) throw new AssertionError(); }
    public static void main(String[] args) {
        for (int q : new int[]{2,3,4,5,6,8}) {
            check(RetroPerformancePolicy.renderQuarters("current",q)==q);
            check(RetroPerformancePolicy.renderQuarters("unknown",q)==q);
            check(RetroPerformancePolicy.renderQuarters("balanced",q)==Math.min(q,4));
            check(RetroPerformancePolicy.renderQuarters("performance",q)==Math.min(q,3));
            check(RetroPerformancePolicy.renderQuarters("eco",q)==Math.min(q,2));
            for (int cap : new int[]{2,3,4}) check(RetroPerformancePolicy.renderQuarters("device", q, cap)==Math.min(q,cap));
            check(RetroPerformancePolicy.renderQuarters("device",q,99)==Math.min(q,4));
        }
        check(RetroPerformancePolicy.mode("device")==4);
        check(RetroPerformancePolicy.gpuTier("SM8250", "kona", "", "").equals("adreno650"));
        check(RetroPerformancePolicy.gpuTier("SM8350", "lahaina", "Adreno (TM) 660", "0x5143").equals("adreno660"));
        check(RetroPerformancePolicy.gpuTier("SM8550-AC", "kalama", "", "").equals("adreno740"));
        check(RetroPerformancePolicy.gpuTier("Exynos 2100", "", "Mali-G78", "").equals("other"));
        check(RetroPerformancePolicy.gpuTier("SM8250", "kona", "Adreno 650", "0x13b5").equals("other"));
        check(RetroPerformancePolicy.gpuTier("", "", "", "").equals("unknown"));
        check(RetroPerformancePolicy.gpuTier("EXYNOS990", "kona", "", "").equals("other"));
        check(RetroPerformancePolicy.s20Fe("Samsung","SM-G781B","adreno650"));
        check(RetroPerformancePolicy.s20Fe("Samsung","SM-G780G","adreno650"));
        check(!RetroPerformancePolicy.s20Fe("Samsung","SM-G780F","adreno650"));
        check(!RetroPerformancePolicy.s20Fe("Samsung","SM-G781B","other"));
        check(RetroPerformancePolicy.suggestedQuarters("adreno650", 5500, false)==3);
        check(RetroPerformancePolicy.suggestedQuarters("adreno660", 10500, false)==3);
        check(RetroPerformancePolicy.suggestedQuarters("adreno740", 7500, false)==4);
        check(RetroPerformancePolicy.suggestedQuarters("adreno740", 4300, false)==2);
        check(RetroPerformancePolicy.suggestedQuarters("unknown", 6000, false)==3);
        check(RetroPerformancePolicy.suggestedQuarters("unknown", 0, false)==4);
        check(RetroPerformancePolicy.suggestedQuarters("adreno740", 7500, true)==2);
        check(RetroPerformancePolicy.preferLightSettings(3));
        check(!RetroPerformancePolicy.preferLightSettings(4));
        check(RetroPerformancePolicy.title("0100152000022000"));
        check(!RetroPerformancePolicy.title("../not-a-title"));
        check(RetroPerformancePolicy.pipeline("vk_pipelines-turnip-fp0.bin"));
        for (String n : new String[]{"vk_pipelines-fp0.bin","vk_pipelines-fp0.bin.lib","vk_pipelines-a-fp0.bin.parts.done","vk_pipelines-a-fp0.bin.parts.delta","vk_pipelines.keys","vk_pipelines.keys.programs2","vk_pipelines.keys.turnip.hot"})
            check(RetroPerformancePolicy.cacheFile(n));
        for (String n : new String[]{"save.bin","profile.bin","vk_pipelines-fp0.bin.tmp","../vk_pipelines-fp0.bin","romfs.nsp"})
            check(!RetroPerformancePolicy.cacheFile(n));
        System.out.println("RetroStream profile and cache policy tests passed");
    }
}
