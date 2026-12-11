package com.agentmonitor.live;

import org.json.JSONArray;
import org.json.JSONObject;
import java.net.URLDecoder;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Offline, zero-server interactive Demo Mode so new users and Google Play reviewers
 * can explore the full Agent Monitor workbench without deploying a self-hosted server first.
 * Never persists tokens to SessionStore and never opens network sockets.
 */
public final class NativeDemoMode {
    private static volatile boolean active = false;
    private static final Set<String> archivedIds = new HashSet<>();
    private static volatile boolean approvalResolved = false;
    private static final List<String> userReplies = new ArrayList<>();
    private static volatile String toolFilter = "all";
    private static volatile boolean syncOutput = true;
    private static volatile String streamDepth = "light";

    private static final String DEV_MAC = "11111111-2222-4333-8444-555555555555";
    private static final String DEV_WS = "66666666-7777-4888-8999-aaaaaaaaaaaa";
    private static final String PROJ_MON = "0123456789abcdef01234567";
    private static final String PROJ_GW = "89abcdef0123456789abcdef";

    public static final String TASK_CODEX = DEV_MAC + ":codex:demo-pkce-refactor";
    public static final String TASK_CLAUDE = DEV_MAC + ":claude:demo-billing-audit";
    public static final String TASK_AGY = DEV_WS + ":antigravity:demo-i18n-play";
    public static final String TASK_DONE = DEV_WS + ":codex:demo-sse-stream";
    private static final String DEMO_RESULT_ID = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90";
    private static final String DEMO_STREAM_ID = "f0e1d2c3b4a5968778695a4b3c2d1e0ff0e1d2c3b4a5968778695a4b3c2d1e0f";
    private static final String DEMO_REQ_ID = "99999999-aaaa-4bbb-8ccc-dddddddddddd";

    private NativeDemoMode() { }

    public static boolean active() { return active; }

    public static synchronized void enter() {
        archivedIds.clear();
        userReplies.clear();
        approvalResolved = false;
        toolFilter = "all";
        syncOutput = true;
        streamDepth = "light";
        active = true;
    }

    public static synchronized void exit() {
        active = false;
    }

    private static String pick(String zh, String en, String tw, String ja, String ko) {
        String lang = MonitorI18n.currentLanguage();
        if ("en".equals(lang)) return en;
        if ("zh-TW".equals(lang)) return tw;
        if ("ja".equals(lang)) return ja;
        if ("ko".equals(lang)) return ko;
        return zh;
    }

    private static String queryParam(String path, String key) {
        int q = path.indexOf('?');
        if (q < 0) return "";
        for (String pair : path.substring(q + 1).split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && key.equals(pair.substring(0, eq))) {
                try { return URLDecoder.decode(pair.substring(eq + 1), "UTF-8"); }
                catch (Exception ignored) { return ""; }
            }
        }
        return "";
    }

    public static synchronized JSONObject handle(String method, String path, JSONObject body) throws NativeApi.Failure {
        try {
            long nowMs = System.currentTimeMillis();
            String nowIso = Instant.ofEpochMilli(nowMs).toString();
            if ("GET".equals(method) && "/api/native/workbench".equals(path)) {
                return buildWorkbench(nowMs, nowIso);
            }
            if ("GET".equals(method) && "/api/native/usage".equals(path)) {
                return buildUsage(nowMs, true);
            }
            if ("GET".equals(method) && "/api/native/account".equals(path)) {
                return buildAccount(nowIso);
            }
            if ("GET".equals(method) && "/api/native/profile".equals(path)) {
                return new JSONObject().put("user", demoUser());
            }
            if ("GET".equals(method) && "/api/native/session".equals(path)) {
                return new JSONObject().put("ok", true);
            }
            if ("PATCH".equals(method) && "/api/native/preferences".equals(path)) {
                if (body != null) {
                    if (body.has("tool_filter")) toolFilter = body.optString("tool_filter", toolFilter);
                    if (body.has("sync_output")) syncOutput = body.optBoolean("sync_output", syncOutput);
                    if (body.has("stream_depth")) streamDepth = body.optString("stream_depth", streamDepth);
                }
                return currentPreferences();
            }
            if ("PATCH".equals(method) && "/api/native/tasks/archive".equals(path)) {
                if (body != null) {
                    String tid = body.optString("task_id", "");
                    if (body.optBoolean("archived", false)) archivedIds.add(tid);
                    else archivedIds.remove(tid);
                }
                return new JSONObject().put("ok", true);
            }
            if ("GET".equals(method) && path.startsWith("/api/native/tasks/stream?")) {
                return buildStream(queryParam(path, "task_id"));
            }
            if ("GET".equals(method) && path.startsWith("/api/native/tasks/result?")) {
                return buildResult(queryParam(path, "task_id"), nowIso);
            }
            if ("GET".equals(method) && path.startsWith("/api/native/tasks/controls?")) {
                return buildControls(queryParam(path, "task_id"), nowIso);
            }
            if ("POST".equals(method) && "/api/native/tasks/controls/decision".equals(path)) {
                approvalResolved = true;
                return new JSONObject().put("status", "delivered").put("ok", true);
            }
            if ("GET".equals(method) && path.startsWith("/api/native/tasks/reply?")) {
                return new JSONObject()
                        .put("supported", true)
                        .put("can_send", true)
                        .put("can_queue", true)
                        .put("queued", new JSONArray());
            }
            if ("POST".equals(method) && "/api/native/tasks/reply".equals(path)) {
                String txt = body == null ? "" : body.optString("text", "").trim();
                if (!txt.isEmpty()) userReplies.add(txt);
                return new JSONObject().put("state", "delivered").put("ok", true);
            }
            if ("GET".equals(method) && path.startsWith("/api/native/tasks/actions?")) {
                return new JSONObject()
                        .put("supported", true)
                        .put("runner_label", "pytest -q")
                        .put("git_available", true)
                        .put("dirty_count", 2);
            }
            if ("POST".equals(method) && "/api/native/tasks/actions".equals(path)) {
                return new JSONObject()
                        .put("state", "succeeded")
                        .put("passed", true)
                        .put("runner_label", "pytest -q")
                        .put("summary", pick("42 项测试全部通过 (0.84s)", "42 tests passed (0.84s)", "42 項測試全部通過 (0.84s)", "42件のテストがすべて成功 (0.84s)", "42개 테스트 모두 통과 (0.84s)"))
                        .put("output", ".......................................... [100%]\n42 passed in 0.84s");
            }
            if ("GET".equals(method) && path.startsWith("/api/native/tasks/handoff?")) {
                return new JSONObject()
                        .put("supported", true)
                        .put("recommended_tool", "codex")
                        .put("advisor_summary", pick("Codex 5h 额度余 78%，适合接力验证", "Codex has 78% 5h quota remaining", "Codex 5h 額度餘 78%，適合接力驗證", "Codex 5時間枠の残り78%・引き継ぎ推奨", "Codex 5시간 한도 78% 남음 · 인계 추천"));
            }
            return new JSONObject().put("ok", true);
        } catch (Exception e) {
            throw new NativeApi.Failure(500, "Demo data error");
        }
    }

    private static JSONObject currentPreferences() throws Exception {
        return new JSONObject()
                .put("tool_filter", toolFilter)
                .put("sync_output", syncOutput)
                .put("stream_depth", streamDepth);
    }

    private static JSONObject demoUser() throws Exception {
        return new JSONObject()
                .put("username", "demo")
                .put("display_name", pick("演示工作台 (Demo)", "Demo Workspace", "展示工作台 (Demo)", "デモワークスペース", "데모 워크스페이스"))
                .put("avatar", "");
    }

    private static JSONObject buildAccount(String nowIso) throws Exception {
        JSONArray sessions = new JSONArray()
                .put(new JSONObject().put("id", DEV_MAC).put("name", "Web Workbench · Studio").put("last_seen", nowIso).put("current", false));
        JSONArray nativeDevs = new JSONArray()
                .put(new JSONObject().put("id", "ABCDEFGHIJKLMNOPQRSTUVWXYZ012345").put("name", "Android Demo").put("mode", "full_app").put("last_seen", nowIso).put("current", true));
        return new JSONObject()
                .put("user", demoUser())
                .put("preferences", currentPreferences())
                .put("sync_mode", "self_hosted")
                .put("google_login", false)
                .put("google_linked", false)
                .put("sessions", sessions)
                .put("native_devices", nativeDevs)
                .put("current_reader_id", "ABCDEFGHIJKLMNOPQRSTUVWXYZ012345");
    }

    private static JSONObject buildWorkbench(long nowMs, String nowIso) throws Exception {
        JSONArray projectsMac = new JSONArray()
                .put(new JSONObject().put("id", PROJ_MON).put("name", "agent-monitor").put("tools", new JSONArray().put("codex").put("claude")).put("updated_at", nowIso))
                .put(new JSONObject().put("id", PROJ_GW).put("name", "cloud-gateway").put("tools", new JSONArray().put("claude")).put("updated_at", nowIso));
        JSONArray projectsWs = new JSONArray()
                .put(new JSONObject().put("id", PROJ_MON).put("name", "agent-monitor").put("tools", new JSONArray().put("antigravity").put("codex")).put("updated_at", nowIso));

        JSONArray sourcesAll = new JSONArray()
                .put(new JSONObject().put("tool", "codex").put("available", true).put("mode", "local_log"))
                .put(new JSONObject().put("tool", "claude").put("available", true).put("mode", "hook"))
                .put(new JSONObject().put("tool", "antigravity").put("available", true).put("mode", "local_log"));

        JSONArray toolsArr = new JSONArray().put("codex").put("claude").put("antigravity");

        JSONArray devices = new JSONArray()
                .put(new JSONObject()
                        .put("id", DEV_MAC)
                        .put("name", "MacBook Pro · Studio")
                        .put("platform", "Darwin")
                        .put("online", true)
                        .put("local", false)
                        .put("last_seen", nowIso)
                        .put("collected_at", nowIso)
                        .put("sources", sourcesAll)
                        .put("projects", projectsMac)
                        .put("supported_tools", toolsArr)
                        .put("dev_ports", new JSONArray())
                        .put("preview_hosts", new JSONArray()))
                .put(new JSONObject()
                        .put("id", DEV_WS)
                        .put("name", "Workstation · Linux")
                        .put("platform", "Linux")
                        .put("online", true)
                        .put("local", false)
                        .put("last_seen", nowIso)
                        .put("collected_at", nowIso)
                        .put("sources", sourcesAll)
                        .put("projects", projectsWs)
                        .put("supported_tools", toolsArr)
                        .put("dev_ports", new JSONArray())
                        .put("preview_hosts", new JSONArray()));

        String claudeStatus = approvalResolved ? "running" : "waiting";
        JSONArray tasks = new JSONArray()
                .put(taskObj(TASK_AGY, DEV_WS, "Workstation · Linux", "antigravity",
                        pick("多语言 i18n 国际化引擎与 Google Play 合规适配",
                                "5-Language i18n Engine & Google Play Store Compliance",
                                "多語言 i18n 國際化引擎與 Google Play 合規適配",
                                "5言語 i18n エンジンと Google Play ストア準拠対応",
                                "5개국어 i18n 엔진 및 Google Play 스토어 규정 준수"),
                        "running", Instant.ofEpochMilli(nowMs - 25_000L).toString(), "agent-monitor", PROJ_MON, "", "continuable"))
                .put(taskObj(TASK_CLAUDE, DEV_MAC, "MacBook Pro · Studio", "claude",
                        pick("核查账单 Webhook 幂等锁与重试队列边界",
                                "Audit Billing Webhook Idempotency Lock & Retry Queue",
                                "核查帳單 Webhook 冪等鎖與重試佇列邊界",
                                "課金 Webhook のべき等ロックと再試行キューの検証",
                                "결제 Webhook 멱등성 잠금 및 재시도 대기열 검증"),
                        claudeStatus, Instant.ofEpochMilli(nowMs - 90_000L).toString(), "cloud-gateway", PROJ_GW,
                        approvalResolved ? "" : "approval", "continuable"))
                .put(taskObj(TASK_CODEX, DEV_MAC, "MacBook Pro · Studio", "codex",
                        pick("重构 PKCE 配对状态机并补充离线并发单测",
                                "Refactor PKCE Pairing State Machine & Concurrency Tests",
                                "重構 PKCE 配對狀態機並補充離線並行單測",
                                "PKCE ペアリング状態マシンのリファクタリングと並行テスト追加",
                                "PKCE 페어링 상태 머신 리팩터링 및 동시성 단위 테스트 추가"),
                        "running", Instant.ofEpochMilli(nowMs - 180_000L).toString(), "agent-monitor", PROJ_MON, "", "continuable"))
                .put(taskObj(TASK_DONE, DEV_WS, "Workstation · Linux", "codex",
                        pick("优化 SSE 实时事件流重连退避与增量快照传输",
                                "Optimize SSE Live Stream Reconnect Backoff & Delta Sync",
                                "最佳化 SSE 即時事件流重連退避與增量快照傳輸",
                                "SSE リアルタイムストリーム再接続バックオフと差分同期の最適化",
                                "SSE 실시간 스트림 재연결 백오프 및 증분 동기화 최적화"),
                        "completed", Instant.ofEpochMilli(nowMs - 1800_000L).toString(), "agent-monitor", PROJ_MON, "", "continuable")
                        .put("final_result_id", DEMO_RESULT_ID)
                        .put("final_result_at", Instant.ofEpochMilli(nowMs - 1800_000L).toString()));

        JSONObject compactUsage = buildUsage(nowMs, false);
        JSONObject timings = new JSONObject()
                .put("computer_completed_at", nowIso)
                .put("server_received_at", nowIso)
                .put("server_generated_at", nowIso);

        return new JSONObject()
                .put("devices", devices)
                .put("tasks", tasks)
                .put("usage", compactUsage)
                .put("preferences", currentPreferences())
                .put("sync_timings", timings)
                .put("server_time", nowIso)
                .put("generated_at", nowIso)
                .put("mode", "full_app");
    }

    private static JSONObject taskObj(String id, String devId, String devName, String tool, String title,
                                      String status, String updatedAt, String project, String projectId,
                                      String pendingKind, String contState) throws Exception {
        JSONObject t = new JSONObject()
                .put("id", id)
                .put("device_id", devId)
                .put("device_name", devName)
                .put("tool", tool)
                .put("title", title)
                .put("status", status)
                .put("updated_at", updatedAt)
                .put("project", project)
                .put("project_id", projectId)
                .put("archived", archivedIds.contains(id))
                .put("stale", false)
                .put("continuation_state", contState);
        if (!pendingKind.isEmpty()) t.put("pending_interaction_kind", pendingKind);
        return t;
    }

    private static JSONObject buildControls(String taskId, String nowIso) throws Exception {
        JSONObject caps = new JSONObject()
                .put("approval", true)
                .put("question", true)
                .put("model_selection", true);
        JSONArray pending = new JSONArray();
        if (TASK_CLAUDE.equals(taskId) && !approvalResolved) {
            pending.put(new JSONObject()
                    .put("id", DEMO_REQ_ID)
                    .put("revision", "rev-1")
                    .put("kind", "approval")
                    .put("title", pick("请求执行集成验证测试套件", "Run integration verification test suite", "請求執行整合驗證測試套件", "統合検証テストスイートの実行許可", "통합 검증 테스트 스위트 실행 승인 요청"))
                    .put("command", "pytest tests/test_webhook_idempotency.py -q")
                    .put("cwd", "~/workspace/cloud-gateway")
                    .put("created_at", nowIso));
        }
        return new JSONObject()
                .put("capabilities", caps)
                .put("requests", pending)
                .put("pending", pending.length() > 0 ? pending.optJSONObject(0) : JSONObject.NULL);
    }

    private static JSONObject buildStream(String taskId) throws Exception {
        String model = TASK_CLAUDE.equals(taskId) ? "claude-sonnet-4-6"
                : TASK_AGY.equals(taskId) ? "gemini-3.1-pro" : "gpt-5.4";
        JSONArray items = new JSONArray();
        items.put(new JSONObject()
                .put("id", "msg-1").put("seq", 1).put("kind", "user")
                .put("text", pick("请审查当前模块的边界条件与并发安全，完成修复并运行单元测试确认无回归。",
                        "Review edge cases and concurrency safety in this module, apply fixes, and run unit tests to confirm zero regressions.",
                        "請審查目前模組的邊界條件與並行安全，完成修復並執行單元測試確認無回歸。",
                        "このモジュールの境界条件と並行安全性を確認し、修正後にユニットテストを実行してください。",
                        "현재 모듈의 엣지 케이스와 동시성 안전성을 점검하고 수정한 뒤 단위 테스트를 실행해 주세요.")));
        items.put(new JSONObject()
                .put("id", "think-2").put("seq", 2).put("kind", "reasoning")
                .put("summary", pick("分析状态转换锁与幂等校验路径", "Analyzing state transition lock & idempotency path", "分析狀態轉換鎖與冪等校驗路徑", "状態遷移ロックとべき等検証パスの分析", "상태 전이 잠금 및 멱등성 검증 경로 분석"))
                .put("text", pick("检查并发轮询下的竞态窗口：需在事务起始阶段执行原子比对，防止同一请求被重复消费。",
                        "Checking race window under concurrent polling: enforce atomic compare-and-set inside transaction start so duplicate claims fail cleanly.",
                        "檢查並行輪詢下的競態視窗：需在交易起始階段執行原子比對，防止同一請求被重複消費。",
                        "並行ポーリング時の競合ウィンドウを確認：トランザクション開始時にアトミック検証を行い重複処理を防止します。",
                        "동시 폴링 시 경쟁 조건 확인: 트랜잭션 시작 시 원자적 검증을 수행하여 중복 처리를 방지합니다.")));
        items.put(new JSONObject()
                .put("id", "edit-3").put("seq", 3).put("kind", "edit")
                .put("title", "src/auth/pkce_verifier.ts")
                .put("path", "src/auth/pkce_verifier.ts")
                .put("additions", 34).put("deletions", 9)
                .put("summary", pick("更新 PKCE 一次性令牌原子校验逻辑 (+34 -9)", "Updated atomic PKCE single-use token verification (+34 -9)", "更新 PKCE 一次性權杖原子校驗邏輯 (+34 -9)", "PKCE ワンタイムトークンのアトミック検証を更新 (+34 -9)", "PKCE 일회용 토큰 원자적 검증 로직 업데이트 (+34 -9)")));
        items.put(new JSONObject()
                .put("id", "cmd-4").put("seq", 4).put("kind", "command")
                .put("command", "npm test -- tests/pkce.test.ts")
                .put("exit_code", 0)
                .put("status", "completed")
                .put("output", "PASS tests/pkce.test.ts (18 tests · 0.42s)\n  ✓ enforces S256 challenge digest\n  ✓ rejects concurrent duplicate claim"));
        items.put(new JSONObject()
                .put("id", "msg-5").put("seq", 5).put("kind", "assistant")
                .put("text", pick("已完成原子事务锁加固并补充了并发单测，18 项测试全部通过。你可以在顶部切换「代码变更」查看完整 Diff，或在下方继续派发下一步指令。",
                        "Completed atomic transaction lock hardening and added concurrency tests — all 18 tests pass. Switch to the Changes tab above to inspect the diff, or send follow-up instructions below.",
                        "已完成原子交易鎖加固並補充了並行單測，18 項測試全部通過。你可以在頂部切換「程式碼變更」檢視完整 Diff，或在下方繼續派發下一步指令。",
                        "アトミックロックの強化と並行テストの追加が完了し、全18件のテストに合格しました。上部の「コード変更」タブで差分を確認できます。",
                        "원자적 트랜잭션 잠금 강화 및 동시성 테스트 추가를 완료했으며 18개 테스트를 모두 통과했습니다. 상단 '코드 변경' 탭에서 Diff를 확인하세요.")));

        int seq = 6;
        for (int i = 0; i < userReplies.size(); i++) {
            items.put(new JSONObject().put("id", "usr-dyn-" + i).put("seq", seq++).put("kind", "user").put("text", userReplies.get(i)));
            items.put(new JSONObject().put("id", "ast-dyn-" + i).put("seq", seq++).put("kind", "assistant")
                    .put("text", pick("演示模式已收到您的指令：「" + userReplies.get(i) + "」。连接真实自建服务器后，该指令会实时下发至您的开发电脑执行。",
                            "Demo Mode received your reply: \"" + userReplies.get(i) + "\". Once connected to your self-hosted server, replies execute live on your paired computer.",
                            "展示模式已收到您的指令：「" + userReplies.get(i) + "」。連線真實自建伺服器後，該指令會即時下發至您的開發電腦執行。",
                            "デモモードで指示を受信しました：「" + userReplies.get(i) + "」。実サーバー接続時はPCへ即時送信されます。",
                            "데모 모드에서 지시를 수신했습니다: \"" + userReplies.get(i) + "\". 실제 서버 연결 시 컴퓨터로 즉시 전달됩니다.")));
        }

        JSONArray diffFiles = new JSONArray()
                .put(new JSONObject()
                        .put("path", "src/auth/pkce_verifier.ts")
                        .put("status", "modified")
                        .put("additions", 34)
                        .put("deletions", 9)
                        .put("patch", "@@ -42,9 +42,16 @@ export async function claimPairing(reqId: string, verifier: string) {\n-  const row = await db.findPairing(reqId);\n+  return db.transaction(async (tx) => {\n+    const row = await tx.lockPairingForUpdate(reqId);\n+    if (!row || row.status !== 'approved') throw new PairingExpiredError();\n+    verifyS256Challenge(verifier, row.challengeHash);\n+    await tx.markConsumed(reqId);\n+    return issueScopedReaderToken(tx, row);\n+  });\n }"))
                .put(new JSONObject()
                        .put("path", "tests/pkce.test.ts")
                        .put("status", "modified")
                        .put("additions", 14)
                        .put("deletions", 3)
                        .put("patch", "@@ -88,3 +88,14 @@ describe('PKCE atomic claim', () => {\n+  it('allows exactly one winner under parallel claim race', async () => {\n+    const results = await Promise.allSettled([claim(), claim()]);\n+    expect(results.filter(r => r.status === 'fulfilled')).toHaveLength(1);\n+  });\n });"));

        JSONObject sessionDiff = new JSONObject()
                .put("total_files", 2)
                .put("total_additions", 48)
                .put("total_deletions", 12)
                .put("uncommitted", true)
                .put("files", diffFiles);

        return new JSONObject()
                .put("available", true)
                .put("reset", true)
                .put("unchanged", false)
                .put("stream_id", DEMO_STREAM_ID + "-" + userReplies.size())
                .put("depth", streamDepth)
                .put("model", model)
                .put("history_truncated", false)
                .put("live_activity", pick("正在校验并发测试输出…", "Verifying concurrency test results…", "正在校驗並行測試輸出…", "並行テスト出力を検証中…", "동시성 테스트 결과 검증 중…"))
                .put("items", items)
                .put("session_diff", sessionDiff);
    }

    private static JSONObject buildResult(String taskId, String nowIso) throws Exception {
        return new JSONObject()
                .put("available", true)
                .put("result_id", DEMO_RESULT_ID)
                .put("completed_at", nowIso)
                .put("truncated", false)
                .put("text", pick(
                        "已完成 SSE 实时事件流退避重连与增量快照优化：\n1. 新增指数退避（1s → 16s）与网络恢复即时唤醒；\n2. 仅在任务摘要变更时推送轻量增量事件，空闲待机流量降低 86%；\n3. 全部 42 项回归测试验证通过。",
                        "Completed SSE live event stream backoff & delta snapshot optimization:\n1. Added exponential backoff (1s → 16s) with instant network-recovery wake;\n2. Emits lightweight delta notifications only when digests change (-86% idle bandwidth);\n3. All 42 regression tests passed.",
                        "已完成 SSE 即時事件流退避重連與增量快照最佳化：\n1. 新增指數退避（1s → 16s）與網路恢復即時喚醒；\n2. 僅在任務摘要變更時推送輕量增量事件，閒置流量降低 86%；\n3. 全部 42 項回歸測試驗證通過。",
                        "SSE リアルタイムストリームの再接続バックオフと差分最適化を完了しました：\n1. 指数バックオフ（1秒〜16秒）とネットワーク復帰時の即時再接続を実装\n2. ダイジェスト変更時のみ差分イベントを配信し待機通信量を86%削減\n3. 全42件の回帰テストに合格",
                        "SSE 실시간 이벤트 스트림 재연결 백오프 및 증분 스냅샷 최적화를 완료했습니다:\n1. 지수 백오프(1초~16초) 및 네트워크 복구 즉시 재연결 추가\n2. 요약 변경 시에만 경량 증분 이벤트를 전송하여 대기 트래픽 86% 절감\n3. 전체 42개 회귀 테스트 통과"))
                .put("files", new JSONArray());
    }

    private static JSONObject buildUsage(long nowMs, boolean includeHistory) throws Exception {
        long nowSec = nowMs / 1000L;
        String nowIso = Instant.ofEpochMilli(nowMs).toString();
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));

        JSONArray providers = new JSONArray()
                .put(providerUsage("codex", "gpt-5.4", 22, 34, 4_820_000L, 28_400_000L, nowSec, nowIso, today, includeHistory))
                .put(providerUsage("claude", "claude-sonnet-4-6", 38, 46, 3_150_000L, 19_600_000L, nowSec, nowIso, today, includeHistory))
                .put(providerUsage("antigravity", "gemini-3.1-pro", 18, 29, 2_430_000L, 14_900_000L, nowSec, nowIso, today, includeHistory));

        JSONObject result = new JSONObject()
                .put("day", today.toString())
                .put("timezone", "Asia/Shanghai")
                .put("coverage", "full")
                .put("source", "local_logs")
                .put("semantics", "observed_tokens_including_cache")
                .put("loading", false)
                .put("history_included", includeHistory)
                .put("providers", providers);

        if (includeHistory) {
            JSONObject todayBucket = analyticsBucket(10_400_000L, 9_120_000L, 7_480_000L, 380_000L, 1_280_000L, 8.42, 14.18, 5.76, 82.0);
            JSONObject weekBucket = analyticsBucket(62_900_000L, 55_400_000L, 45_100_000L, 2_150_000L, 7_500_000L, 48.60, 79.80, 31.20, 81.4);
            JSONArray byTool = new JSONArray()
                    .put(new JSONObject().put("tool", "codex")
                            .put("today", analyticsBucket(4_820_000L, 4_300_000L, 3_650_000L, 0L, 520_000L, 3.65, 6.40, 2.75, 84.9))
                            .put("week", analyticsBucket(28_400_000L, 25_200_000L, 21_100_000L, 0L, 3_200_000L, 21.10, 36.50, 15.40, 83.7)))
                    .put(new JSONObject().put("tool", "claude")
                            .put("today", analyticsBucket(3_150_000L, 2_720_000L, 2_180_000L, 240_000L, 430_000L, 3.12, 5.10, 1.98, 80.1))
                            .put("week", analyticsBucket(19_600_000L, 17_100_000L, 13_500_000L, 1_450_000L, 2_500_000L, 18.40, 29.10, 10.70, 78.9)))
                    .put(new JSONObject().put("tool", "antigravity")
                            .put("today", analyticsBucket(2_430_000L, 2_100_000L, 1_650_000L, 140_000L, 330_000L, 1.65, 2.68, 1.03, 78.6))
                            .put("week", analyticsBucket(14_900_000L, 13_100_000L, 10_500_000L, 700_000L, 1_800_000L, 9.10, 14.20, 5.10, 80.2)));

            result.put("token_analytics", new JSONObject()
                    .put("today", todayBucket)
                    .put("week", weekBucket)
                    .put("by_tool", byTool));

            JSONArray projArr = new JSONArray()
                    .put(new JSONObject()
                            .put("project", "agent-monitor")
                            .put("week_tokens", 42_300_000L)
                            .put("today_tokens", 7_250_000L)
                            .put("week_usd", 32.40)
                            .put("today_usd", 5.80)
                            .put("cache_hit_percent", 82.6)
                            .put("tools", new JSONArray().put("codex").put("antigravity").put("claude")))
                    .put(new JSONObject()
                            .put("project", "cloud-gateway")
                            .put("week_tokens", 20_600_000L)
                            .put("today_tokens", 3_150_000L)
                            .put("week_usd", 16.20)
                            .put("today_usd", 2.62)
                            .put("cache_hit_percent", 79.1)
                            .put("tools", new JSONArray().put("claude")));
            result.put("project_attribution", new JSONObject()
                    .put("window_days", 7)
                    .put("start_day", today.minusDays(6).toString())
                    .put("end_day", today.toString())
                    .put("total_week_tokens", 62_900_000L)
                    .put("total_today_tokens", 10_400_000L)
                    .put("attributed_week_tokens", 62_900_000L)
                    .put("projects", projArr));
        }
        return result;
    }

    private static JSONObject analyticsBucket(long total, long totalIn, long cachedIn, long cacheWrite,
                                              long out, double estUsd, double uncachedUsd, double savedUsd, double hitPct) throws Exception {
        return new JSONObject()
                .put("total_tokens", total)
                .put("total_input_tokens", totalIn)
                .put("cached_input_tokens", cachedIn)
                .put("cache_write_tokens", cacheWrite)
                .put("output_tokens", out)
                .put("estimated_usd", estUsd)
                .put("uncached_usd", uncachedUsd)
                .put("cache_saved_usd", savedUsd)
                .put("cache_hit_percent", hitPct);
    }

    private static JSONObject providerUsage(String tool, String primaryModel, int used5h, int usedWeek,
                                            long todayTokens, long weekTokens, long nowSec, String nowIso,
                                            LocalDate today, boolean includeHistory) throws Exception {
        JSONArray quotas = new JSONArray()
                .put(new JSONObject()
                        .put("key", "five_hour_" + tool)
                        .put("used_percent", used5h)
                        .put("remaining_percent", 100 - used5h)
                        .put("window_minutes", 300)
                        .put("resets_at", nowSec + 9400L)
                        .put("observed_at", nowIso)
                        .put("source_device_id", DEV_MAC)
                        .put("source_name", "MacBook Pro · Studio"))
                .put(new JSONObject()
                        .put("key", "weekly_" + tool)
                        .put("used_percent", usedWeek)
                        .put("remaining_percent", 100 - usedWeek)
                        .put("window_minutes", 10080)
                        .put("resets_at", nowSec + 312_000L)
                        .put("observed_at", nowIso)
                        .put("source_device_id", DEV_MAC)
                        .put("source_name", "MacBook Pro · Studio"));

        JSONObject prov = new JSONObject()
                .put("tool", tool)
                .put("coverage", "full")
                .put("today_tokens", todayTokens)
                .put("week_tokens", weekTokens)
                .put("quotas", quotas);

        if (includeHistory) {
            JSONArray days = new JSONArray();
            for (int d = 13; d >= 0; d--) {
                LocalDate date = today.minusDays(d);
                long tok = d == 0 ? todayTokens : Math.round(todayTokens * (0.55 + ((d * 37) % 70) / 100.0));
                JSONArray models = new JSONArray()
                        .put(new JSONObject().put("model", primaryModel).put("tokens", tok));
                days.put(new JSONObject()
                        .put("day", date.toString())
                        .put("total_tokens", tok)
                        .put("coverage", "full")
                        .put("models", models));
            }
            prov.put("history", new JSONObject().put("days", days));
        }
        return prov;
    }
}
