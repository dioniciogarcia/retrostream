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
        }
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
