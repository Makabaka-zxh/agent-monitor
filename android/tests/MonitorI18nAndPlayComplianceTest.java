package com.agentmonitor.live;

import org.json.JSONArray;
import org.json.JSONObject;

/** Offline JVM verification for 5-language localization, Demo Mode, and Google Play compliance routes. */
public final class MonitorI18nAndPlayComplianceTest {
    private static int checks;

    private static void check(boolean cond, String label) {
        checks++;
        if (!cond) throw new AssertionError(label);
    }

    public static void main(String[] args) throws Exception {
        // 1. Default uninitialized runtime stays zh-CN for backward test compatibility
        check("zh-CN".equals(MonitorI18n.currentLanguage()), "uninitialized language defaults to zh-CN");
        check("全部".equals(MonitorI18n.tr("全部")), "zh-CN passthrough");

        // 2. English translation + 万/亿 unit conversion
        MonitorI18n.setLanguageForTest("en");
        check("Tasks".equals(MonitorI18n.tr("任务")), "en exact Tasks");
        check("Try Demo Mode".equals(MonitorI18n.tr("体验演示模式")), "en Demo Mode button");
        check("Delete Account & Data".equals(MonitorI18n.tr("注销并删除账号")), "en Account Deletion button");
        check("Privacy Policy".equals(MonitorI18n.tr("隐私政策")), "en Privacy Policy");
        String enCompound = MonitorI18n.tr("输入 12.5 万 · 输出 3.2 万");
        check(enCompound.contains("125K") && enCompound.contains("32K"), "en 万 -> K conversion: " + enCompound);
        String enYi = MonitorI18n.tr("1.5 亿 Token");
        check(enYi.contains("150M"), "en 亿 -> M conversion: " + enYi);

        // 3. Traditional Chinese (zh-TW), Japanese (ja), Korean (ko)
        MonitorI18n.setLanguageForTest("zh-TW");
        check("任務".equals(MonitorI18n.tr("任务")), "zh-TW Tasks");
        check("註銷並刪除帳號".equals(MonitorI18n.tr("注销并删除账号")), "zh-TW Account Deletion");
        check(MonitorI18n.tr("12.5 万").contains("萬"), "zh-TW 萬 unit");

        MonitorI18n.setLanguageForTest("ja");
        check("タスク".equals(MonitorI18n.tr("任务")), "ja Tasks");
        check("プライバシーポリシー".equals(MonitorI18n.tr("隐私政策")), "ja Privacy Policy");

        MonitorI18n.setLanguageForTest("ko");
        check("작업".equals(MonitorI18n.tr("任务")), "ko Tasks");
        check("개인정보처리방침".equals(MonitorI18n.tr("隐私政策")), "ko Privacy Policy");
        check(MonitorI18n.tr("12.5 万").contains("12.5만"), "ko 만 unit");

        // 4. NativeApi Google Play Account Deletion route & Demo Mode offline interception
        check(NativeApi.allowedRequest("POST", "/api/native/account/delete"), "POST /api/native/account/delete allowed");
        check(!NativeApi.allowedRequest("GET", "/api/native/account/delete"), "GET /api/native/account/delete rejected");

        MonitorI18n.setLanguageForTest("en");
        NativeDemoMode.enter();
        check(NativeDemoMode.active(), "Demo Mode active after enter()");
        JSONObject wb = NativeDemoMode.handle("GET", "/api/native/workbench", null);
        JSONArray devs = wb.optJSONArray("devices");
        JSONArray tasks = wb.optJSONArray("tasks");
        check(devs != null && devs.length() == 2, "Demo Mode provides 2 sample computers");
        check(tasks != null && tasks.length() >= 4, "Demo Mode provides 4 sample tasks");
        check(tasks.optJSONObject(0).optString("title").contains("i18n"), "Demo task title localized in English");

        JSONObject usage = NativeDemoMode.handle("GET", "/api/native/usage", null);
        check(usage.optJSONObject("token_analytics") != null, "Demo Mode usage includes token_analytics");
        JSONObject stream = NativeDemoMode.handle("GET", "/api/native/tasks/stream?task_id=" + NativeDemoMode.TASK_CODEX, null);
        check(stream.optBoolean("available") && stream.optJSONArray("items").length() >= 5, "Demo Mode stream items available");
        NativeDemoMode.exit();
        check(!NativeDemoMode.active(), "Demo Mode inactive after exit()");

        // 5. Feedback channel: anonymous diagnostics, GitHub issue prefill, optional e-mail
        String diag = FeedbackChannel.diagnostics("v1.9.0", "google-play", 36, "16", "Google", "Pixel 9\nPro", "en", false);
        check(diag.contains("Monitor v1.9.0 (google-play)") && diag.contains("API 36") && diag.contains("Pixel 9 Pro"), "diagnostics summary: " + diag);
        check(!diag.contains("http") && !diag.contains("token"), "diagnostics exclude server and credentials");
        String bug = FeedbackChannel.issueUrl("bug", diag);
        check(bug.startsWith(FeedbackChannel.REPOSITORY + "/issues/new?labels=bug&title="), "bug issue url");
        check(!bug.contains(" ") && !bug.contains("\n") && bug.contains("%20"), "issue url percent-encoded");
        check(FeedbackChannel.issueUrl("feature", diag).contains("labels=enhancement"), "feature issue url");
        check(FeedbackChannel.emailAvailable() && FeedbackChannel.mailtoUrl(diag).startsWith("mailto:monitor_support@makabaka.dev?"), "support inbox is published for Play contact");
        check(FeedbackChannel.RELEASES.endsWith("/releases/latest"), "desktop download points to latest release");

        // 6. Usage tabs and first-run guide copy are localized
        check("Trends".equals(MonitorI18n.tr("每日趋势")), "en daily trends tab");
        check("Tokens".equals(MonitorI18n.tr("Token 统计")), "en tokens tab");
        check("Welcome to Monitor".equals(MonitorI18n.tr("欢迎使用 Monitor")), "en onboarding welcome");
        check("Feedback".equals(MonitorI18n.tr("反馈与建议")), "en feedback entry");
        MonitorI18n.setLanguageForTest("ja");
        check("日次推移".equals(MonitorI18n.tr("每日趋势")), "ja daily trends tab");

        // 7. Bounded SSE UTF-8 line reader protects against newline-starved stream OOM
        java.io.ByteArrayOutputStream sseBuf = new java.io.ByteArrayOutputStream();
        java.io.ByteArrayInputStream validSse = new java.io.ByteArrayInputStream(
                "event: update\r\ndata: {\"kind\":\"任务\"}\n\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        check("event: update".equals(NativeEventStream.readBoundedLine(validSse, sseBuf, 64)), "bounded SSE reads CRLF event line");
        check("data: {\"kind\":\"任务\"}".equals(NativeEventStream.readBoundedLine(validSse, sseBuf, 64)), "bounded SSE preserves UTF-8 payload");
        check("".equals(NativeEventStream.readBoundedLine(validSse, sseBuf, 64)), "bounded SSE reads blank frame separator");
        check(NativeEventStream.readBoundedLine(validSse, sseBuf, 64) == null, "bounded SSE signals EOF cleanly");
        boolean rejectedOversized = false;
        try {
            NativeEventStream.readBoundedLine(new java.io.ByteArrayInputStream(new byte[128]), sseBuf, 64);
        } catch (java.io.IOException expected) {
            rejectedOversized = true;
        }
        check(rejectedOversized, "bounded SSE aborts oversized newline-starved stream");

        // Reset to zh-CN
        MonitorI18n.setLanguageForTest("zh-CN");
        System.out.println("MonitorI18nAndPlayComplianceTest: " + checks + " checks passed");
    }
}
