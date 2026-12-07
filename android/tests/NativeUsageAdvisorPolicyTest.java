package com.agentmonitor.live;

import java.util.Arrays;
import java.util.Collections;
import org.json.JSONArray;
import org.json.JSONObject;

/** Offline unit tests for real-time quota headroom and cross-agent scheduling advice. */
public final class NativeUsageAdvisorPolicyTest {
    private static int checks;

    private static void check(boolean ok, String label) {
        checks++;
        if (!ok) throw new AssertionError(label);
    }

    private static JSONObject quota(String deviceId, int usedPct, long windowMins, long resetsAtSec, boolean stale, String label) {
        return new JSONObject()
                .put("source_device_id", deviceId)
                .put("used_percent", Integer.valueOf(usedPct))
                .put("remaining_percent", Integer.valueOf(Math.max(0, 100 - usedPct)))
                .put("window_minutes", Long.valueOf(windowMins))
                .put("resets_at", Long.valueOf(resetsAtSec))
                .put("stale", Boolean.valueOf(stale))
                .put("availability", "observed")
                .put("label", label);
    }

    private static JSONObject provider(String tool, JSONObject... quotas) {
        JSONArray arr = new JSONArray();
        for (JSONObject q : quotas) arr.put(q);
        return new JSONObject().put("tool", tool).put("quotas", arr);
    }

    public static void main(String[] args) {
        long nowMs = 1_760_000_000_000L;
        long nowSec = nowMs / 1000L;

        // 1. Claude exhausted (99% used), Antigravity overpace (65% used with 90% of 5h window still remaining), Codex healthy (18% used).
        JSONArray providers = new JSONArray()
                .put(provider("claude", quota("dev-1", 99, 300, nowSec + 7200, false, "5 小时")))
                .put(provider("antigravity", quota("dev-1", 65, 300, nowSec + 16200, false, "5 小时")))
                .put(provider("codex", quota("dev-1", 18, 300, nowSec + 10800, false, "5 小时")));
        JSONObject usage = new JSONObject().put("providers", providers);

        NativeUsageAdvisorPolicy.Advice advice = NativeUsageAdvisorPolicy.evaluate(
                usage,
                "dev-1",
                Arrays.asList("claude", "codex", "antigravity"),
                Collections.singletonList("claude"),
                "",
                nowMs);
        check("codex".equals(advice.recommendedTool), "recommends healthiest tool Codex over exhausted Claude and overpace Antigravity");
        check(NativeUsageAdvisorPolicy.STATE_EXHAUSTED.equals(advice.byTool.get("claude").state), "Claude marked exhausted");
        check("额度耗尽".equals(advice.byTool.get("claude").badge), "Claude badge");
        check(NativeUsageAdvisorPolicy.STATE_OVERPACE.equals(advice.byTool.get("antigravity").state), "Antigravity pace deficit detected");
        check(NativeUsageAdvisorPolicy.STATE_HEALTHY.equals(advice.byTool.get("codex").state), "Codex marked healthy");
        check("余 82%".equals(advice.byTool.get("codex").badge), "Codex headroom badge");
        check(advice.summary.contains("Claude Code") && advice.summary.contains("Codex"), "summary highlights why Codex is preferred");

        // 2. Cross-agent handoff excludes the source tool even when source tool has high headroom.
        NativeUsageAdvisorPolicy.Advice handoffFromCodex = NativeUsageAdvisorPolicy.evaluate(
                usage,
                "dev-1",
                Arrays.asList("codex", "claude", "antigravity"),
                Collections.<String>emptyList(),
                "codex",
                nowMs);
        check("antigravity".equals(handoffFromCodex.recommendedTool), "handoff from Codex picks Antigravity over exhausted Claude");

        // 3. Quotas from a different device must never leak or bias the selected device.
        NativeUsageAdvisorPolicy.Advice otherDevice = NativeUsageAdvisorPolicy.evaluate(
                usage,
                "dev-2",
                Arrays.asList("claude", "codex"),
                Collections.singletonList("claude"),
                "",
                nowMs);
        check("claude".equals(otherDevice.recommendedTool), "unobserved device falls back to project history preference");
        check(NativeUsageAdvisorPolicy.STATE_UNOBSERVED.equals(otherDevice.byTool.get("claude").state), "other device quotas isolated");
        check(otherDevice.summary.isEmpty(), "no noisy banner when no quotas observed and all tools ready");

        System.out.println("NativeUsageAdvisorPolicyTest: " + checks + " checks passed");
    }
}
