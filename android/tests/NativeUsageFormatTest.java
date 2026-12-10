package com.agentmonitor.live;

public final class NativeUsageFormatTest {
    private static int checks;
    private static void equal(Object expected, Object actual) {
        checks++; if (expected == null ? actual != null : !expected.equals(actual)) throw new AssertionError("Expected " + expected + ", got " + actual);
    }
    public static void main(String[] args) {
        equal(null, NativeUsageFormat.count(null));
        equal(null, NativeUsageFormat.count("12"));
        equal(null, NativeUsageFormat.count(-1));
        equal(null, NativeUsageFormat.count(1.5));
        equal(0L, NativeUsageFormat.count(0));
        equal(9007199254740993L, NativeUsageFormat.count(9007199254740993L));
        equal(null, NativeUsageFormat.count(Double.NaN));
        equal(null, NativeUsageFormat.count(Double.POSITIVE_INFINITY));
        equal("—", NativeUsageFormat.compact(null));
        equal("0", NativeUsageFormat.compact(0L));
        equal("9,999", NativeUsageFormat.compact(9999L));
        equal("1 万", NativeUsageFormat.compact(10000L));
        equal("12.3 万", NativeUsageFormat.compact(123999L));
        equal("9999.9 万", NativeUsageFormat.compact(99999999L));
        equal("1 亿", NativeUsageFormat.compact(100000000L));
        equal("9,007,199,254,740,993", NativeUsageFormat.exact(9007199254740993L));
        equal("未提供", NativeUsageFormat.exact(null));
        equal(null, NativeUsageFormat.percent(null));
        equal(null, NativeUsageFormat.percent(101));
        equal(null, NativeUsageFormat.percent(Double.NaN));
        equal("0%", NativeUsageFormat.percentage(0d));
        equal("7.5%", NativeUsageFormat.percentage(7.49));
        equal("5 小时额度", NativeUsageFormat.window(300, ""));
        equal("每周额度", NativeUsageFormat.window(10080, "primary"));
        equal("30 分钟额度", NativeUsageFormat.window(30, ""));
        equal("7 小时额度", NativeUsageFormat.window(420, ""));
        equal("套餐额度", NativeUsageFormat.window(0, ""));
        equal("自定义", NativeUsageFormat.window(0, "自定义"));
        long now = 1790000000000L;
        equal(now, NativeUsageFormat.epochMillis(1790000000L));
        equal(0L, NativeUsageFormat.epochMillis(1790000000000L));
        equal(0L, NativeUsageFormat.epochMillis(null));
        equal("暂未提供", NativeUsageFormat.remaining(null, null, false, now + 1000, now));
        equal("剩余 0%", NativeUsageFormat.remaining(0d, 100d, false, now + 1000, now));
        equal("剩余 12%", NativeUsageFormat.remaining(null, 88d, false, now + 1000, now));
        equal("上次剩余 12%", NativeUsageFormat.remaining(12d, 88d, true, now + 1000, now));
        equal("待更新", NativeUsageFormat.remaining(100d, 0d, false, now, now));
        equal("待更新", NativeUsageFormat.remaining(null, null, true, now - 1, now));
        equal("未提供重置时间", NativeUsageFormat.reset(0, now, false));
        equal("额度信息待更新", NativeUsageFormat.reset(0, now, true));
        equal("1 分钟后重置", NativeUsageFormat.reset(now + 1, now, false));
        equal("1 小时 1 分钟后重置", NativeUsageFormat.reset(now + 3600001, now, false));
        equal("预计 1 天 0 小时后重置 · 待更新", NativeUsageFormat.reset(now + 86400000, now, true));
        equal("已到重置时间，等待新额度", NativeUsageFormat.reset(now, now, false));
        equal("1970-01-01", NativeUsageFormat.day(57599999));
        equal("1970-01-02", NativeUsageFormat.day(57600000));
        equal("服务方暂未返回新额度", NativeUsageFormat.quotaCheck("no_live_data"));
        equal("最近一次读取成功", NativeUsageFormat.quotaCheck("updated"));
        equal("暂时无法读取新额度", NativeUsageFormat.quotaCheck("PRIVATE token /path"));
        equal("暂时无法读取新额度", NativeUsageFormat.quotaCheck(null));
        equal(true, NativeUsageFormat.quotaCheckSource("device:windows", "windows"));
        equal(false, NativeUsageFormat.quotaCheckSource("device:mac", "windows"));
        equal(false, NativeUsageFormat.quotaCheckSource("unknown:windows", "windows"));
        equal(false, NativeUsageFormat.quotaCheckSource(null, ""));
        equal(false, NativeUsageFormat.quotaCheckSource(null, "   "));
        equal(true, NativeUsageFormat.quotaCheckSource(null, "windows"));

        // QuotaPace: 5-hour window (300 min = 18_000_000 ms), 3 hours left (40% elapsed, idealRemaining=60%, idealUsed=40%)
        long windowEnd = now + 180L * 60_000L;
        NativeUsageFormat.QuotaPace reserve = NativeUsageFormat.computePace(80d, 20d, 300, windowEnd, now, false);
        equal("reserve", reserve.state);
        equal("富余 +20%", reserve.compactLabel);
        equal(40L, Math.round(reserve.idealUsedPercent));

        NativeUsageFormat.QuotaPace balanced = NativeUsageFormat.computePace(58d, 42d, 300, windowEnd, now, false);
        equal("on_track", balanced.state);
        equal("均速", balanced.compactLabel);

        NativeUsageFormat.QuotaPace deficit = NativeUsageFormat.computePace(30d, 70d, 300, windowEnd, now, false);
        equal("deficit", deficit.state);
        equal("超速 · 约 52 分钟耗尽", deficit.compactLabel);

        NativeUsageFormat.QuotaPace stalePace = NativeUsageFormat.computePace(30d, 70d, 300, windowEnd, now, true);
        equal("unavailable", stalePace.state);
        equal(false, stalePace.hasTick());

        // USD formatting & task cache hit calculation
        equal(null, NativeUsageFormat.money(null));
        equal(null, NativeUsageFormat.money(-0.01));
        equal(null, NativeUsageFormat.money(Double.NaN));
        equal("—", NativeUsageFormat.usd(null));
        equal("—", NativeUsageFormat.usd(-1.0));
        equal("$0.00", NativeUsageFormat.usd(0.0));
        equal("<$0.01", NativeUsageFormat.usd(0.004));
        equal("$0.01", NativeUsageFormat.usd(0.01));
        equal("$12.35", NativeUsageFormat.usd(12.345));
        equal("$342.60", NativeUsageFormat.usd(342.6));
        equal("$1,000", NativeUsageFormat.usd(999.999));
        equal("$1,429", NativeUsageFormat.usd(1428.6));

        // Codex input already includes cached_input_tokens
        equal("80%", NativeUsageFormat.percentage(NativeUsageFormat.taskCacheHitPercent("codex", 10000L, 8000L, 0L)));
        equal(null, NativeUsageFormat.taskCacheHitPercent("codex", 5000L, 8000L, 0L));
        // Claude / Antigravity input is uncached; total input = uncached + cached + cache_write
        equal("80%", NativeUsageFormat.percentage(NativeUsageFormat.taskCacheHitPercent("claude", 1000L, 8000L, 1000L)));
        equal("75%", NativeUsageFormat.percentage(NativeUsageFormat.taskCacheHitPercent("antigravity", 2500L, 7500L, null)));

        System.out.println("NativeUsageFormatTest: " + checks + " checks passed");
    }
}
