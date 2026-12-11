import XCTest
@testable import Monitor

final class MonitorTests: XCTestCase {
    private let testOrigin = "https://monitor.example.com"
    func testUsageUsesTheExistingAuthenticatedOriginWithoutQuery() throws {
        let url = try Endpoint.usage.url(origin: testOrigin)
        XCTAssertEqual(url.absoluteString, testOrigin + "/api/native/usage")
        XCTAssertNil(URLComponents(url: url, resolvingAgainstBaseURL: false)?.query)
    }
    private func decode<T: Decodable>(_ type: T.Type, _ text: String) throws -> T {
        let decoder = JSONDecoder()
        decoder.keyDecodingStrategy = .convertFromSnakeCase
        return try decoder.decode(type, from: Data(text.utf8))
    }
    func testTaskIdentityCannotChangeOriginOrRoute() throws {
        let identity = "computer:codex:/a?x=1&result_id=evil#任务"
        let url = try Endpoint.result(identity).url(origin: testOrigin)
        let components = try XCTUnwrap(URLComponents(url: url, resolvingAgainstBaseURL: false))
        XCTAssertEqual(components.scheme, "https")
        XCTAssertEqual(components.host, "monitor.example.com")
        XCTAssertEqual(components.path, "/api/native/tasks/result")
        XCTAssertEqual(components.queryItems, [URLQueryItem(name: "task_id", value: identity)])
        XCTAssertNil(components.fragment)
        XCTAssertNil(components.user)
        XCTAssertThrowsError(try Endpoint.result("").url(origin: testOrigin))
        XCTAssertThrowsError(try Endpoint.result(String(repeating: "x", count: 501)).url(origin: testOrigin))
    }
    func testOnlyBoundedCanonicalIdentitiesReachPathAndDownloadQueries() throws {
        XCTAssertThrowsError(try Endpoint.pairingPoll("../session").url(origin: testOrigin))
        XCTAssertThrowsError(try Endpoint.pairingPoll(String(repeating: "a", count: 31)).url(origin: testOrigin))
        XCTAssertNoThrow(try Endpoint.pairingPoll(String(repeating: "a", count: 32)).url(origin: testOrigin))
        XCTAssertThrowsError(try Endpoint.resultTXT("task", "../../secret").url(origin: testOrigin))
        let hash = String(repeating: "a", count: 64)
        XCTAssertNoThrow(try Endpoint.file("task:/with:punc", hash, hash).url(origin: testOrigin))
        XCTAssertThrowsError(try Endpoint.file("task", hash, String(repeating: "A", count: 64)).url(origin: testOrigin))
        XCTAssertThrowsError(try Endpoint.reply("task", "bad").url(origin: testOrigin))
        XCTAssertNoThrow(try Endpoint.reply("task", "12345678-1234-1234-1234-123456789abc").url(origin: testOrigin))
    }
    func testServerWorkbenchShapeAndStatusFiltering() throws {
        let fixture = #"{"devices":[{"id":"device","name":"Mac mini","platform":"Darwin","online":true,"local":false,"last_seen":"2026-09-18T12:00:00+00:00","sources":[]}],"tasks":[{"id":"device:codex:abc","title":"任务","tool":"codex","status":"running","device_id":"device","device_name":"Mac mini","updated_at":"2026-09-18T12:00:00+00:00","final_result_id":"abc","archived":false,"stale":false}],"preferences":{"sync_output":false,"tool_filter":"claude"},"generated_at":"2026-09-18T12:00:00Z"}"#
        let value = try decode(Workbench.self, fixture)
        let task = try XCTUnwrap(value.tasks.first)
        XCTAssertEqual(task.deviceId, "device")
        XCTAssertEqual(task.finalResultId, "abc")
        XCTAssertEqual(value.preferences.toolFilter, "claude")
        XCTAssertTrue(task.matches(tool: .codex, scope: .active, fresh: true))
        XCTAssertFalse(task.matches(tool: .claude, scope: .all, fresh: true))
        XCTAssertFalse(task.matches(tool: .codex, scope: .active, fresh: false))
        XCTAssertTrue(task.matches(tool: .codex, scope: .all, fresh: false))
        var archived = task
        archived.archived = true
        XCTAssertFalse(archived.matches(tool: .all, scope: .all, fresh: true))
        XCTAssertTrue(archived.matches(tool: .codex, scope: .archived, fresh: false))
    }
    func testAntigravityTaskSupportsFilteringAndReply() throws {
        let task = try decode(MonitorTask.self, #"{"id":"device:antigravity:1","title":"Build","tool":"antigravity","status":"completed","device_id":"device","archived":false,"stale":false}"#)
        XCTAssertEqual(task.brand, "Antigravity")
        XCTAssertTrue(task.matches(tool: .antigravity, scope: .all, fresh: true))
        XCTAssertFalse(task.matches(tool: .codex, scope: .all, fresh: true))
        XCTAssertTrue(task.supportsReply)
        let unknown = try decode(MonitorTask.self, #"{"id":"device:other:1","title":"Build","tool":"other","status":"completed","device_id":"device","archived":false,"stale":false}"#)
        XCTAssertFalse(unknown.supportsReply)
    }
    func testResultAndReplyProtocolNames() throws {
        let result = try decode(TaskResult.self, #"{"available":true,"text":"完成","result_id":"abc","txt_size":6,"txt_sha256":"hash","files":[{"id":"f","name":"报告.txt","size":6,"sha256":"hash","ready":false}]}"#)
        XCTAssertEqual(result.txtSize, 6)
        XCTAssertEqual(result.txtSha256, "hash")
        XCTAssertEqual(result.files?.first?.ready, false)
        let state = try decode(ReplyState.self, #"{"available":false,"reason":"忙碌","latest":{"id":"123","state":"running","reason":"正在回复","delivery_ms":700}}"#)
        XCTAssertEqual(state.latest?.deliveryMs, 700)
        let notFound = try decode(ReplyState.self, #"{"found":false,"state":"not_found"}"#)
        XCTAssertEqual(notFound.found, false)
        XCTAssertNil(notFound.id)
    }
    func testRepliesNeverBecomeAutomaticallyResendable() {
        let now = Date()
        var record = PendingReply(id: "id", taskId: "task", text: "继续", createdAt: now, state: "uncertain")
        XCTAssertTrue(record.unresolved)
        XCTAssertFalse(record.mayRetry)
        for state in ["queued", "dispatching", "running"] { record.state = state; XCTAssertFalse(record.mayRetry) }
        record.state = "not_found"
        XCTAssertTrue(record.mayRetry)
        let expired = PendingReply(id: "id", taskId: "task", text: "继续", createdAt: now.addingTimeInterval(-90000), state: "not_found")
        XCTAssertFalse(expired.mayRetry)
        for state in ["succeeded", "failed", "blocked"] { record.state = state; XCTAssertFalse(record.unresolved); XCTAssertFalse(record.mayRetry) }
        record.state = "uncertain"
        XCTAssertTrue(record.unresolved)
    }
    func testPKCEAndSafeDownloads() throws {
        XCTAssertEqual(MonitorSecurity.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"), "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM")
        XCTAssertEqual(MonitorSecurity.hash(Data("abc".utf8)), "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
        XCTAssertEqual(MonitorSecurity.safeName("../../secret\n.txt"), "_.._secret_.txt")
        XCTAssertEqual(MonitorSecurity.safeName("..."), "附件")
        XCTAssertNotNil(MonitorDate.parse("2026-09-18T12:34:56.123456+00:00"))
        XCTAssertNotNil(MonitorDate.parse("2026-09-18T12:34:56Z"))
        let verifier = try MonitorSecurity.verifier()
        XCTAssertTrue(MonitorSecurity.matches(verifier, "[A-Za-z0-9_-]{43}"))
    }
    func testUnifiedQRPairingEndpointsAndRendering() throws {
        let startURL = try Endpoint.qrPairingStart.url(origin: testOrigin)
        XCTAssertEqual(startURL.absoluteString, testOrigin + "/api/agent/pairing/start")
        let validId = String(repeating: "b", count: 32)
        let pollURL = try Endpoint.qrPairingPoll(validId).url(origin: testOrigin)
        XCTAssertEqual(pollURL.absoluteString, testOrigin + "/api/agent/pairing/\(validId)/poll")
        XCTAssertThrowsError(try Endpoint.qrPairingPoll("../evil").url(origin: testOrigin))
        let start = try decode(QRPairingStartResponse.self, #"{"request_id":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","poll_secret":"cccccccccccccccccccccccccccccccc","verification_url":"https://monitor.example.com/#/pairing-confirm/bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","expires_at":"2026-09-18T12:00:00Z","interval":3,"include_collector":true,"include_reader":true}"#)
        XCTAssertEqual(start.includeCollector, true)
        XCTAssertEqual(start.includeReader, true)
        let poll = try decode(QRPairingPollResponse.self, #"{"status":"approved","reader_token":"nrd_ddddddddddddddddddddddddddddddddddddddddddd","reader_expires_at":"2026-10-18T12:00:00Z","reader_mode":"full_app","collector_code":"AABBCCDDEEFF"}"#)
        XCTAssertEqual(poll.readerMode, "full_app")
        XCTAssertEqual(poll.collectorCode, "AABBCCDDEEFF")
        XCTAssertNotNil(QRCodeRenderer.image(for: start.verificationUrl))
        XCTAssertNil(QRCodeRenderer.image(for: ""))
    }
    func testPendingInteractionKindSurfacesQuestionAndApprovalAcrossRunningOrIdleTasks() throws {
        let questionTask = try decode(MonitorTask.self, #"{"id":"device:claude:q1","title":"确认迁移策略","tool":"claude","status":"running","pending_interaction_kind":"question","device_id":"device","archived":false,"stale":false}"#)
        XCTAssertEqual(questionTask.effectivePendingKind, "question")
        XCTAssertEqual(questionTask.effectiveStatus, "waiting")
        XCTAssertEqual(questionTask.statusTitle, "等待回答")
        XCTAssertTrue(questionTask.matches(tool: .all, scope: .active, fresh: true))

        let approvalTask = try decode(MonitorTask.self, #"{"id":"device:codex:a1","title":"执行脚本","tool":"codex","status":"idle","pending_interaction_kind":"approval","device_id":"device","archived":false,"stale":false}"#)
        XCTAssertEqual(approvalTask.effectivePendingKind, "approval")
        XCTAssertEqual(approvalTask.effectiveStatus, "waiting")
        XCTAssertEqual(approvalTask.statusTitle, "等待批准")
        XCTAssertTrue(approvalTask.matches(tool: .all, scope: .active, fresh: true))
    }

    func testNewTaskEndpointAndDevPreviewPolicyValidation() throws {
        let startTaskURL = try Endpoint.startTask.url(origin: testOrigin)
        XCTAssertEqual(startTaskURL.absoluteString, testOrigin + "/api/native/tasks/start")

        let replyWithCreated = try decode(ReplyState.self, #"{"id":"req-1","state":"running","created_task_id":"dev-1:codex:11111111-2222-3333-4444-555555555555"}"#)
        XCTAssertEqual(replyWithCreated.createdTaskId, "dev-1:codex:11111111-2222-3333-4444-555555555555")

        XCTAssertEqual(DevPreviewPolicy.validNetworkHost("DevBox.Example-Tailnet.ts.net"), "devbox.example-tailnet.ts.net")
        XCTAssertEqual(DevPreviewPolicy.validNetworkHost("100.88.12.34"), "100.88.12.34")
        XCTAssertEqual(DevPreviewPolicy.validNetworkHost("192.168.1.25"), "192.168.1.25")
        XCTAssertNil(DevPreviewPolicy.validNetworkHost("8.8.8.8"))
        XCTAssertNil(DevPreviewPolicy.validNetworkHost("127.0.0.1"))
        XCTAssertNil(DevPreviewPolicy.validNetworkHost("evil.com"))

        XCTAssertNotNil(DevPreviewPolicy.validPreviewURL("http://127.0.0.1:5173/", allowLoopback: true))
        XCTAssertNil(DevPreviewPolicy.validPreviewURL("http://127.0.0.1:5173/", allowLoopback: false))
        XCTAssertNotNil(DevPreviewPolicy.validPreviewURL("http://100.90.1.2:3000/", allowLoopback: false))
        XCTAssertNil(DevPreviewPolicy.validPreviewURL("https://evil.com:3000/", allowLoopback: true))

        let projId = "0123456789abcdef01234567"
        let bench = try decode(Workbench.self, """
        {"devices":[{"id":"11111111-2222-3333-4444-555555555555","name":"Remote PC","platform":"Windows","online":true,"local":false,
          "supported_tools":["claude","codex"],
          "projects":[{"id":"\(projId)","name":"web-app","tools":["codex"]},{"id":"invalid","name":"bad"}],
          "preview_hosts":["100.101.2.3","8.8.8.8"],
          "dev_ports":[{"port":5173,"bind_scope":"network","process":"node","project_id":"\(projId)"},
                       {"port":3000,"bind_scope":"loopback","process":"bun","project_id":""}]}],
         "tasks":[{"id":"t1","title":"Web","tool":"codex","status":"running","device_id":"11111111-2222-3333-4444-555555555555","project_id":"\(projId)","archived":false,"stale":false}],
         "preferences":{"sync_output":true}}
        """)
        let computer = try XCTUnwrap(bench.devices.first)
        let task = try XCTUnwrap(bench.tasks.first)
        XCTAssertEqual(DevPreviewPolicy.supportedTools(for: computer), ["codex", "claude"])
        XCTAssertEqual(DevPreviewPolicy.verifiedProjects(for: computer).map(\.id), [projId])

        let matched = DevPreviewPolicy.items(for: task, computer: computer, fresh: true)
        XCTAssertEqual(matched.count, 1)
        XCTAssertTrue(matched[0].matchedProject)
        XCTAssertEqual(matched[0].openURL, "http://100.101.2.3:5173/")

        let allItems = DevPreviewPolicy.items(for: nil, computer: computer, fresh: true)
        XCTAssertEqual(allItems.count, 2)
        XCTAssertNil(allItems[1].openURL)
        XCTAssertTrue(allItems[1].loopbackFixPrompt?.contains("0.0.0.0:3000") == true)
    }

    func testDiffSummaryAndQuickSuggestions() throws {
        let errChips = QuickReplySuggestionPolicy.suggestions(status: "error", hasError: true, diffFiles: 0, planMode: false, loopbackPort: 5173, loopbackPrompt: "bind 0.0.0.0")
        XCTAssertEqual(errChips.count, 3)
        XCTAssertTrue(errChips[0].label.contains(":5173"))
        XCTAssertTrue(errChips[1].label.contains("定位报错"))

        let diffChips = QuickReplySuggestionPolicy.suggestions(status: "completed", hasError: false, diffFiles: 2, planMode: false)
        XCTAssertEqual(diffChips.count, 3)
        XCTAssertTrue(diffChips[0].label.contains("运行测试验证改动"))

        let res = try decode(TaskResult.self, """
        {"available":true,"text":"ok","diff":{"source":"working_tree","commit_title":null,"total_files":1,"additions":3,"deletions":1,"truncated":false,
          "files":[{"path":"src/main.swift","status":"M","additions":3,"deletions":1,"binary":false,"truncated":false,
            "hunks":[{"header":"@@ -1,2 +1,4 @@","lines":[{"kind":"add","new_line":2,"text":"let ok = true"}]}]}]}}
        """)
        XCTAssertEqual(res.diff?.source, "working_tree")
        XCTAssertEqual(res.diff?.additions, 3)
        XCTAssertEqual(res.diff?.files?.first?.path, "src/main.swift")
        XCTAssertEqual(res.diff?.files?.first?.hunks?.first?.lines?.first?.newLine, 2)

        let errTask = try decode(MonitorTask.self, #"{"id":"device:codex:e1","title":"Build","tool":"codex","status":"error","error_analysis":{"summary":"Exit code 1"},"device_id":"device","archived":false,"stale":false}"#)
        XCTAssertEqual(errTask.errorAnalysis?.summary, "Exit code 1")
    }

    func testAntigravityDualQuotaHorizonsAndWeeklyCapPace() throws {
        let now = Date(timeIntervalSince1970: 1_795_800_000)
        let nowIso = ISO8601DateFormatter().string(from: now.addingTimeInterval(-10))
        let r5h = Int64(now.addingTimeInterval(4 * 3600).timeIntervalSince1970)
        let r7d = Int64(now.addingTimeInterval(5 * 86400).timeIntervalSince1970)
        let raw = """
        [
          {"key":"k1","bucket_label":"Claude / GPT-OSS","used_percent":100,"remaining_percent":0,"window_minutes":10080,"resets_at":\(r7d),"observed_at":"\(nowIso)","stale":false},
          {"key":"k2","bucket_label":"Gemini","used_percent":3,"remaining_percent":97,"window_minutes":300,"resets_at":\(r5h),"observed_at":"\(nowIso)","stale":false},
          {"key":"k3","bucket_label":"Gemini","used_percent":8,"remaining_percent":92,"window_minutes":10080,"resets_at":\(r7d),"observed_at":"\(nowIso)","stale":false},
          {"key":"k4","bucket_label":"Claude / GPT-OSS","used_percent":100,"remaining_percent":0,"window_minutes":300,"resets_at":\(r7d),"observed_at":"\(nowIso)","stale":false}
        ]
        """
        let quotas = try decode([UsageQuota].self, raw)
        let ordered = UsageSource.orderAntigravityQuotas(quotas)
        XCTAssertTrue(UsageSource.hasDualHorizons(ordered))
        let fiveHour = UsageSource.filterByHorizon(ordered, horizon: "5h")
        XCTAssertEqual(fiveHour.count, 2)
        XCTAssertEqual(fiveHour[0].bucketLabel, "Gemini")
        XCTAssertEqual(fiveHour[1].bucketLabel, "Claude / GPT-OSS")
        let cappedPace = fiveHour[1].pace(now: now, failed: false)
        XCTAssertEqual(cappedPace?.label, "受周额度限制")
        XCTAssertTrue((cappedPace?.idealRemainingPercent ?? 0) < 0)
        let weekly = UsageSource.filterByHorizon(ordered, horizon: "weekly")
        XCTAssertEqual(weekly.count, 2)
        XCTAssertTrue(weekly.allSatisfy { $0.windowMinutes == 10080 })
    }

    func testRelayQueueHandoffWorkspaceActionEndpointsAndDecoding() throws {
        XCTAssertEqual(try Endpoint.cancelReply.url(origin: testOrigin).absoluteString, testOrigin + "/api/native/tasks/reply/cancel")
        XCTAssertEqual(try Endpoint.runAction.url(origin: testOrigin).absoluteString, testOrigin + "/api/native/tasks/actions")
        XCTAssertEqual(try Endpoint.events.url(origin: testOrigin).absoluteString, testOrigin + "/api/native/events")

        let handoffURL = try Endpoint.handoff("dev:codex:1").url(origin: testOrigin)
        XCTAssertEqual(URLComponents(url: handoffURL, resolvingAgainstBaseURL: false)?.path, "/api/native/tasks/handoff")
        XCTAssertThrowsError(try Endpoint.handoff("").url(origin: testOrigin))

        let actionsURL = try Endpoint.actions("dev:codex:1").url(origin: testOrigin)
        XCTAssertEqual(URLComponents(url: actionsURL, resolvingAgainstBaseURL: false)?.path, "/api/native/tasks/actions")

        let stagedState = try decode(ReplyState.self, """
        {"available":false,"can_stage":true,"reason":"代理正在执行","staged_queue":[{"id":"11111111-2222-3333-4444-555555555555","preview":"继续补测试","has_images":true}]}
        """)
        XCTAssertEqual(stagedState.canStage, true)
        XCTAssertEqual(stagedState.stagedQueue?.count, 1)
        XCTAssertEqual(stagedState.stagedQueue?.first?.preview, "继续补测试")
        XCTAssertEqual(stagedState.stagedQueue?.first?.hasImages, true)

        let now = Date()
        let stagedPending = PendingReply(id: "id", taskId: "task", text: "接力", createdAt: now, state: "staged")
        XCTAssertFalse(stagedPending.unresolved)
        XCTAssertFalse(stagedPending.mayRetry)
        let cancelledPending = PendingReply(id: "id", taskId: "task", text: "撤回", createdAt: now, state: "cancelled")
        XCTAssertFalse(cancelledPending.unresolved)

        let handoff = try decode(TaskHandoffPayload.self, """
        {"task_id":"dev:claude:1","source_tool":"claude","device_id":"11111111-2222-3333-4444-555555555555","device_name":"Studio",
         "project_id":"0123456789abcdef01234567","project_name":"agent-hub","project_exact":true,
         "supported_tools":["codex","claude"],"target_tools":["codex"],"recommended_tool":"codex",
         "advisor_summary":"Claude Code 额度偏紧，推荐 Codex","handoff_prompt":"请继续完成剩余接口",
         "tool_advice":[{"tool":"codex","state":"healthy","remaining_percent":84,"window_label":"5 小时","badge":"余 84%"}]}
        """)
        XCTAssertEqual(handoff.recommendedTool, "codex")
        XCTAssertEqual(handoff.toolAdvice?.first?.badge, "余 84%")

        let actionStatus = try decode(WorkspaceActionStatus.self, """
        {"available":true,"status_available":true,"reason":"","sync_output":true,
         "latest":{"id":"11111111-2222-3333-4444-555555555555","task_id":"dev:claude:1","action":"run_tests",
                   "action_label":"一键跑测验证","state":"succeeded","passed":true,"exit_code":0,
                   "runner_label":"pytest -q","summary":"pytest -q 测试通过（0.5s）","output":"12 passed"}}
        """)
        XCTAssertEqual(actionStatus.available, true)
        XCTAssertEqual(actionStatus.latest?.passed, true)
        XCTAssertEqual(actionStatus.latest?.runnerLabel, "pytest -q")
    }

    func testProjectGroupPolicyOrdersWaitingFirstAndResolvesDevPreview() throws {
        XCTAssertEqual(ProjectGroupPolicy.shortProjectLabel("/Users/dev/work/agent-hub/"), "agent-hub")
        XCTAssertEqual(ProjectGroupPolicy.shortProjectLabel("C:\\work\\mobile-client"), "mobile-client")
        XCTAssertEqual(ProjectGroupPolicy.shortProjectLabel(""), "未归类会话")

        let pidA = "0123456789abcdef01234567"
        let pidB = "89abcdef0123456701234567"
        let devId = "11111111-2222-3333-4444-555555555555"
        let bench = try decode(Workbench.self, """
        {"devices":[{"id":"\(devId)","name":"Studio Mac","platform":"macOS","online":true,"local":false,
          "supported_tools":["codex","claude"],
          "projects":[{"id":"\(pidA)","name":"agent-hub","tools":["codex"]},{"id":"\(pidB)","name":"billing-ui","tools":["claude"]}],
          "preview_hosts":["100.88.1.9"],
          "dev_ports":[{"port":5173,"bind_scope":"network","process":"vite","project_id":"\(pidB)"}]}],
         "tasks":[
           {"id":"t1","title":"Refactor store","tool":"codex","status":"running","device_id":"\(devId)","project_id":"\(pidA)","project":"/work/agent-hub","updated_at":"2026-11-20T12:00:00Z","archived":false,"stale":false},
           {"id":"t2","title":"Approve migration","tool":"claude","status":"running","pending_interaction_kind":"approval","device_id":"\(devId)","project_id":"\(pidB)","project":"/work/billing-ui","updated_at":"2026-11-20T11:00:00Z","archived":false,"stale":false}
         ],
         "preferences":{"sync_output":true}}
        """)
        let groups = ProjectGroupPolicy.buildGroups(tasks: bench.tasks, devices: bench.devices, fresh: true)
        XCTAssertEqual(groups.count, 2)
        XCTAssertEqual(groups[0].projectName, "billing-ui")
        XCTAssertEqual(groups[0].waitingCount, 1)
        XCTAssertEqual(groups[0].previewItems.first?.port, 5173)
        XCTAssertEqual(groups[1].projectName, "agent-hub")
        XCTAssertEqual(groups[1].runningCount, 1)
    }

    func testLiveSessionStreamEndpointsAndResponseDecoding() throws {
        let streamURL = try Endpoint.taskStream("dev:codex:run-1", 12, "stream-rev-1", "light").url(origin: testOrigin)
        let components = try XCTUnwrap(URLComponents(url: streamURL, resolvingAgainstBaseURL: false))
        XCTAssertEqual(components.path, "/api/native/tasks/stream")
        XCTAssertEqual(components.queryItems, [
            URLQueryItem(name: "task_id", value: "dev:codex:run-1"),
            URLQueryItem(name: "after_seq", value: "12"),
            URLQueryItem(name: "depth", value: "light"),
            URLQueryItem(name: "stream_id", value: "stream-rev-1")
        ])

        let itemURL = try Endpoint.taskStreamItem("dev:codex:run-1", "cmd-7").url(origin: testOrigin)
        let itemComps = try XCTUnwrap(URLComponents(url: itemURL, resolvingAgainstBaseURL: false))
        XCTAssertEqual(itemComps.path, "/api/native/tasks/stream/item")
        XCTAssertEqual(itemComps.queryItems, [
            URLQueryItem(name: "task_id", value: "dev:codex:run-1"),
            URLQueryItem(name: "item_id", value: "cmd-7")
        ])
        XCTAssertThrowsError(try Endpoint.taskStreamItem("dev:codex:run-1", "").url(origin: testOrigin))

        let streamRes = try decode(TaskStreamResponse.self, """
        {"task_id":"dev:codex:run-1","available":true,"supported":true,"stream_id":"s1","depth":"light","model":"gpt-5.2-codex","live_activity":"正在运行 swift test","items":[
          {"id":"u1","seq":1,"kind":"user","text":"升级桌面端三栏工作台","image_count":0},
          {"id":"e1","seq":2,"kind":"explore","read_count":3,"search_count":1,"steps":[{"id":"st1","is_read":true,"label":"Views.swift"}]},
          {"id":"c1","seq":3,"kind":"command","command":"swift test","status":"completed","total_lines":18,"has_full":true},
          {"id":"a1","seq":4,"kind":"assistant","text":"已完成重构并跑通全部测试。"}
        ]}
        """)
        XCTAssertEqual(streamRes.available, true)
        XCTAssertEqual(streamRes.items?.count, 4)
        XCTAssertEqual(streamRes.items?.last?.kind, "assistant")
    }

    func testMonitorI18nFiveLanguagesAndAccountDeleteEndpoint() throws {
        defer { MonitorI18n.setLanguageForTesting(nil) }

        let delURL = try Endpoint.accountDelete.url(origin: testOrigin)
        XCTAssertEqual(delURL.path, "/api/native/account/delete")
        XCTAssertNil(delURL.query)

        MonitorI18n.setLanguageForTesting("en")
        XCTAssertEqual(MonitorI18n.currentLanguage, "en")
        XCTAssertEqual(L("工作台"), "Workbench")
        XCTAssertEqual(L("注销并删除账号"), "Delete Account & Data")
        XCTAssertEqual(L("隐私政策"), "Privacy Policy")
        XCTAssertEqual(L("12.5 万"), "125.0K")

        MonitorI18n.setLanguageForTesting("zh-TW")
        XCTAssertEqual(MonitorI18n.currentLanguage, "zh-TW")
        XCTAssertEqual(L("注销并删除账号"), "註銷並刪除帳號")
        XCTAssertEqual(L("隐私政策"), "隱私權政策")
        XCTAssertTrue(L("12.5 万").contains("12.5 萬"))

        MonitorI18n.setLanguageForTesting("ja")
        XCTAssertEqual(MonitorI18n.currentLanguage, "ja")
        XCTAssertEqual(L("工作台"), "ワークベンチ")
        XCTAssertEqual(L("隐私政策"), "プライバシーポリシー")
        XCTAssertEqual(L("12.5 万"), "12.5万")

        MonitorI18n.setLanguageForTesting("ko")
        XCTAssertEqual(MonitorI18n.currentLanguage, "ko")
        XCTAssertEqual(L("工作台"), "워크벤치")
        XCTAssertEqual(L("隐私政策"), "개인정보처리방침")
        XCTAssertEqual(L("12.5 万"), "12.5만")
    }

    func testFeedbackChannelAndOnboardingCopy() throws {
        defer { MonitorI18n.setLanguageForTesting(nil) }
        let diag = FeedbackChannel.diagnostics(appVersion: "v1.9.0", os: "Version 15.2\n", language: "en", connected: false)
        XCTAssertTrue(diag.contains("Monitor v1.9.0 (macos)"))
        XCTAssertFalse(diag.contains("http"))
        let bug = try XCTUnwrap(FeedbackChannel.issueURL(kind: "bug", diagnostics: diag))
        XCTAssertEqual(bug.host, "github.com")
        XCTAssertEqual(bug.path, "/Makabaka-zxh/agent-monitor/issues/new")
        let items = URLComponents(url: bug, resolvingAgainstBaseURL: false)?.queryItems ?? []
        XCTAssertEqual(items.first(where: { $0.name == "labels" })?.value, "bug")
        XCTAssertTrue(items.first(where: { $0.name == "body" })?.value?.contains(diag) == true)
        XCTAssertTrue(FeedbackChannel.emailAvailable || FeedbackChannel.mailtoURL(diagnostics: diag) == nil)
        XCTAssertEqual(OnboardingPage.all.count, 6)

        MonitorI18n.setLanguageForTesting("en")
        XCTAssertEqual(L("每日趋势"), "Trends")
        XCTAssertEqual(L("欢迎使用 Monitor"), "Welcome to Monitor")
        XCTAssertEqual(L("帮助与反馈"), "Help & Feedback")
    }
}
