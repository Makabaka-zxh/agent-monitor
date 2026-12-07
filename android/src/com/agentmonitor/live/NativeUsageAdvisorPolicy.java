package com.agentmonitor.live;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Pure quota headroom and pace evaluation for selecting the optimal coding agent
 * when dispatching a new task or handing off an existing session on a computer.
 */
public final class NativeUsageAdvisorPolicy {
    public static final String STATE_HEALTHY = "healthy";
    public static final String STATE_OVERPACE = "overpace";
    public static final String STATE_EXHAUSTED = "exhausted";
    public static final String STATE_UNOBSERVED = "unobserved";

    private static final String[] TOOL_ORDER = {"codex", "claude", "antigravity"};

    private NativeUsageAdvisorPolicy() { }

    public static final class ToolAdvice {
        public final String tool;
        public final String state;
        public final int remainingPercent;
        public final String windowLabel;
        public final String badge;

        ToolAdvice(String tool, String state, int remainingPercent, String windowLabel, String badge) {
            this.tool = tool;
            this.state = state;
            this.remainingPercent = remainingPercent;
            this.windowLabel = windowLabel;
            this.badge = badge;
        }
    }

    public static final class Advice {
        public final String recommendedTool;
        public final String summary;
        public final Map<String, ToolAdvice> byTool;

        Advice(String recommendedTool, String summary, Map<String, ToolAdvice> byTool) {
            this.recommendedTool = recommendedTool;
            this.summary = summary;
            this.byTool = Collections.unmodifiableMap(byTool);
        }
    }

    public static Advice evaluate(
            JSONObject usageSnapshot,
            String deviceId,
            List<String> supportedTools,
            List<String> projectTools,
            String excludeTool,
            long nowMillis) {
        if (supportedTools == null || supportedTools.isEmpty()) {
            return new Advice("", "", Collections.<String, ToolAdvice>emptyMap());
        }
        List<String> ordered = new ArrayList<>();
        for (String t : TOOL_ORDER) {
            if (supportedTools.contains(t) && !ordered.contains(t)) {
                ordered.add(t);
            }
        }
        if (ordered.isEmpty()) {
            return new Advice("", "", Collections.<String, ToolAdvice>emptyMap());
        }

        Map<String, JSONObject> providersByTool = new LinkedHashMap<>();
        JSONArray providers = usageSnapshot == null ? null : usageSnapshot.optJSONArray("providers");
        for (int i = 0; providers != null && i < Math.min(providers.length(), 16); i++) {
            JSONObject prov = providers.optJSONObject(i);
            if (prov == null) continue;
            String t = prov.optString("tool", "");
            if (!t.isEmpty()) providersByTool.put(t, prov);
        }

        long nowSeconds = nowMillis > 0 ? nowMillis / 1000L : 0L;
        Map<String, ToolAdvice> byTool = new LinkedHashMap<>();
        Map<String, Double> scores = new LinkedHashMap<>();

        for (int idx = 0; idx < ordered.size(); idx++) {
            String tool = ordered.get(idx);
            JSONObject prov = providersByTool.get(tool);
            JSONArray quotas = prov == null ? null : prov.optJSONArray("quotas");

            int bestTier = 99;
            int tightestRem = -1;
            String tightestWindow = "";
            boolean tightestOverpace = false;

            for (int qIdx = 0; quotas != null && qIdx < Math.min(quotas.length(), 64); qIdx++) {
                JSONObject q = quotas.optJSONObject(qIdx);
                if (q == null) continue;
                String src = q.optString("source_device_id", "").trim();
                if (deviceId == null || !deviceId.equals(src)) continue;
                if (q.optBoolean("stale", false)) continue;
                if ("expired".equals(q.optString("availability", ""))) continue;

                long resetsAtSec = numberLong(q.opt("resets_at"), -1L);
                if (resetsAtSec > 0 && nowSeconds > 0 && resetsAtSec <= nowSeconds) continue;

                Double remNum = numberDouble(q.opt("remaining_percent"));
                Double usedNum = numberDouble(q.opt("used_percent"));
                if (remNum == null) {
                    if (usedNum != null) {
                        remNum = Double.valueOf(Math.max(0.0, Math.min(100.0, 100.0 - usedNum.doubleValue())));
                    } else {
                        continue;
                    }
                }
                int rem = (int) Math.round(Math.max(0.0, Math.min(100.0, remNum.doubleValue())));
                double used = usedNum != null ? usedNum.doubleValue() : (100.0 - rem);
                long winMins = numberLong(q.opt("window_minutes"), 0L);

                boolean overpace = rem <= 15;
                if (!overpace && winMins > 0 && resetsAtSec > 0 && nowSeconds > 0) {
                    double winSec = winMins * 60.0;
                    double leftSec = Math.max(0.0, resetsAtSec - nowSeconds);
                    if (leftSec <= winSec) {
                        double elapsedPct = Math.max(0.0, Math.min(100.0, 100.0 * (1.0 - leftSec / winSec)));
                        if (used >= 50.0 && (used - elapsedPct) >= 18.0) {
                            overpace = true;
                        }
                    }
                }

                int tier = rem <= 2 ? 0 : overpace ? 1 : 2;
                if (tightestRem < 0 || tier < bestTier || (tier == bestTier && rem < tightestRem)) {
                    bestTier = tier;
                    tightestRem = rem;
                    tightestOverpace = overpace;
                    tightestWindow = q.optString("label", "").trim();
                }
            }

            String state;
            String badge;
            double score;
            if (tightestRem < 0) {
                state = STATE_UNOBSERVED;
                badge = "就绪";
                score = 240.0;
            } else if (tightestRem <= 2) {
                state = STATE_EXHAUSTED;
                badge = "额度耗尽";
                score = 0.0;
            } else if (tightestOverpace) {
                state = STATE_OVERPACE;
                badge = "超速 · 余 " + tightestRem + "%";
                score = 100.0 + tightestRem;
            } else {
                state = STATE_HEALTHY;
                badge = "余 " + tightestRem + "%";
                score = 300.0 + tightestRem;
            }

            if (projectTools != null && projectTools.contains(tool)) {
                score += 4.0;
            }
            score -= idx * 0.1;
            scores.put(tool, Double.valueOf(score));
            byTool.put(tool, new ToolAdvice(tool, state, tightestRem, tightestWindow, badge));
        }

        List<ToolAdvice> candidates = new ArrayList<>();
        for (String tool : ordered) {
            if (excludeTool == null || excludeTool.isEmpty() || !excludeTool.equals(tool)) {
                candidates.add(byTool.get(tool));
            }
        }
        if (candidates.isEmpty()) {
            for (String tool : ordered) candidates.add(byTool.get(tool));
        }

        ToolAdvice best = candidates.get(0);
        for (int i = 1; i < candidates.size(); i++) {
            ToolAdvice candidate = candidates.get(i);
            if (scores.get(candidate.tool).doubleValue() > scores.get(best.tool).doubleValue()) {
                best = candidate;
            }
        }

        String recName = toolLabel(best.tool);
        ToolAdvice warned = null;
        for (String tool : ordered) {
            if (tool.equals(best.tool)) continue;
            ToolAdvice ta = byTool.get(tool);
            if (STATE_EXHAUSTED.equals(ta.state) || STATE_OVERPACE.equals(ta.state)) {
                warned = ta;
                break;
            }
        }

        String summary;
        if (STATE_HEALTHY.equals(best.state)) {
            String winPrefix = best.windowLabel.isEmpty() ? "额度" : best.windowLabel;
            if (warned != null) {
                String wName = toolLabel(warned.tool);
                String wReason = STATE_EXHAUSTED.equals(warned.state)
                        ? "额度已耗尽" : "消耗超速（余 " + warned.remainingPercent + "%）";
                summary = wName + " " + wReason + "，推荐调度 " + recName + "（" + winPrefix + "余 " + best.remainingPercent + "%）";
            } else {
                summary = "调度建议：优先 " + recName + "（" + winPrefix + "余 " + best.remainingPercent + "% · 配速充裕）";
            }
        } else if (STATE_UNOBSERVED.equals(best.state)) {
            if (warned != null) {
                String wName = toolLabel(warned.tool);
                String wReason = STATE_EXHAUSTED.equals(warned.state)
                        ? "额度已耗尽" : "消耗超速（余 " + warned.remainingPercent + "%）";
                summary = wName + " " + wReason + "，建议改用 " + recName;
            } else {
                summary = "";
            }
        } else if (STATE_OVERPACE.equals(best.state)) {
            summary = "额度提醒：" + recName + " 当前窗口偏紧（余 " + best.remainingPercent + "%）";
        } else {
            summary = "额度提醒：当前电脑各工具额度均已接近上限，建议等待窗口重置";
        }

        return new Advice(best.tool, summary, byTool);
    }

    private static String toolLabel(String tool) {
        if ("codex".equals(tool)) return "Codex";
        if ("claude".equals(tool)) return "Claude Code";
        if ("antigravity".equals(tool)) return "Antigravity";
        return tool;
    }

    private static long numberLong(Object raw, long fallback) {
        if (raw instanceof Number) return ((Number) raw).longValue();
        if (raw instanceof String) {
            try { return Long.parseLong(((String) raw).trim()); } catch (NumberFormatException ignored) { }
        }
        return fallback;
    }

    private static Double numberDouble(Object raw) {
        if (raw instanceof Number) {
            double v = ((Number) raw).doubleValue();
            if (!Double.isNaN(v) && !Double.isInfinite(v)) return Double.valueOf(v);
        }
        return null;
    }
}
