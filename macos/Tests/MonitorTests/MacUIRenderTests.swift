import AppKit
import SwiftUI
import XCTest
@testable import Monitor

@MainActor
final class MacUIRenderTests: XCTestCase {
    private func decodeWire<T: Decodable>(_ type: T.Type, _ json: String) throws -> T {
        let decoder = JSONDecoder()
        decoder.keyDecodingStrategy = .convertFromSnakeCase
        return try decoder.decode(type, from: Data(json.utf8))
    }

    private func buildPopulatedStore() throws -> (store: MonitorStore, runningTask: MonitorTask, handoff: TaskHandoffPayload) {
        let nowSec = Int64(Date().timeIntervalSince1970)
        let resetFiveHour = nowSec + 7200
        let resetWeekly = nowSec + 240_000
        let nowIso = ISO8601DateFormatter().string(from: Date())
        let projA = "0123456789abcdef01234567"
        let projB = "89abcdef0123456789abcdef"
        let devId = "11111111-2222-3333-4444-555555555555"

        let workbenchJSON = """
        {
          "devices": [
            {
              "id": "\(devId)",
              "name": "Mac Studio",
              "platform": "Darwin",
              "online": true,
              "local": true,
              "last_seen": "\(nowIso)",
              "supported_tools": ["codex", "claude", "antigravity"],
              "projects": [
                {"id": "\(projA)", "name": "agent-monitor-cross-platform-suite", "tools": ["codex", "claude", "antigravity"]},
                {"id": "\(projB)", "name": "billing-gateway-continuation-service", "tools": ["codex", "claude"]}
              ],
              "preview_hosts": ["100.88.12.34"],
              "dev_ports": [
                {"port": 5173, "bind_scope": "network", "process": "vite", "project_id": "\(projA)"}
              ],
              "sources": []
            }
          ],
          "tasks": [
            {
              "id": "\(devId):claude:approval-1",
              "title": "执行数据库迁移前请求写入权限确认",
              "tool": "claude",
              "status": "running",
              "pending_interaction_kind": "approval",
              "device_id": "\(devId)",
              "device_name": "Mac Studio",
              "project": "/Users/dev/work/billing-gateway-continuation-service",
              "project_id": "\(projB)",
              "updated_at": "\(nowIso)",
              "preview": "即将执行 alembic upgrade head 并写入本地开发库",
              "archived": false,
              "stale": false
            },
            {
              "id": "\(devId):codex:run-1",
              "title": "跨端界面布局实测与组件回归验证",
              "tool": "codex",
              "status": "running",
              "device_id": "\(devId)",
              "device_name": "Mac Studio",
              "project": "/Users/dev/work/agent-monitor-cross-platform-suite",
              "project_id": "\(projA)",
              "updated_at": "\(nowIso)",
              "final_result_id": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
              "preview": "正在执行全平台 UI 布局回归测试并检查按钮自适应折行",
              "usage": {"total_tokens": 28450000, "input_tokens": 26100000, "output_tokens": 350000, "cached_input_tokens": 22400000, "observed_at": "\(nowIso)"},
              "archived": false,
              "stale": false
            },
            {
              "id": "\(devId):antigravity:err-1",
              "title": "重构多项目归因统计与进度条归一化",
              "tool": "antigravity",
              "status": "error",
              "device_id": "\(devId)",
              "device_name": "Mac Studio",
              "project": "/Users/dev/work/agent-monitor-cross-platform-suite",
              "project_id": "\(projA)",
              "updated_at": "\(nowIso)",
              "archived": false,
              "stale": false
            }
          ],
          "preferences": {"sync_output": true, "tool_filter": "all"},
          "generated_at": "\(nowIso)"
        }
        """

        let usageJSON = """
        {
          "day": "2026-09-27",
          "timezone": "Asia/Shanghai",
          "loading": false,
          "history_included": true,
          "providers": [
            {
              "tool": "codex",
              "today_tokens": 32400000,
              "session_count": 4,
              "observed_at": "\(nowIso)",
              "coverage": "full",
              "history": {
                "start_day": "2026-09-25",
                "end_day": "2026-09-27",
                "timezone": "Asia/Shanghai",
                "days": [
                  {"day": "2026-09-25", "tokens": 18200000, "coverage": "full", "models": [{"model": "gpt-5.2-codex", "tokens": 18200000}], "unknown_model_tokens": 0},
                  {"day": "2026-09-26", "tokens": 26500000, "coverage": "full", "models": [{"model": "gpt-5.2-codex", "tokens": 26500000}], "unknown_model_tokens": 0},
                  {"day": "2026-09-27", "tokens": 32400000, "coverage": "full", "models": [{"model": "gpt-5.2-codex", "tokens": 32400000}], "unknown_model_tokens": 0}
                ]
              },
              "quotas": [
                {"key": "five_hour", "label": "5 小时额度", "source_device_id": "\(devId)", "source_name": "Mac Studio", "window_minutes": 300, "used_percent": 16, "remaining_percent": 84, "resets_at": \(resetFiveHour), "observed_at": "\(nowIso)", "stale": false}
              ]
            },
            {
              "tool": "claude",
              "today_tokens": 19800000,
              "session_count": 3,
              "observed_at": "\(nowIso)",
              "coverage": "full",
              "history": {
                "start_day": "2026-09-25",
                "end_day": "2026-09-27",
                "timezone": "Asia/Shanghai",
                "days": [
                  {"day": "2026-09-25", "tokens": 12400000, "coverage": "full", "models": [{"model": "claude-sonnet-4-5", "tokens": 12400000}], "unknown_model_tokens": 0},
                  {"day": "2026-09-26", "tokens": 15900000, "coverage": "full", "models": [{"model": "claude-sonnet-4-5", "tokens": 15900000}], "unknown_model_tokens": 0},
                  {"day": "2026-09-27", "tokens": 19800000, "coverage": "full", "models": [{"model": "claude-sonnet-4-5", "tokens": 19800000}], "unknown_model_tokens": 0}
                ]
              },
              "quotas": [
                {"key": "five_hour", "label": "5 小时额度", "source_device_id": "\(devId)", "source_name": "Mac Studio", "window_minutes": 300, "used_percent": 76, "remaining_percent": 24, "resets_at": \(nowSec + 14400), "observed_at": "\(nowIso)", "stale": false}
              ]
            },
            {
              "tool": "antigravity",
              "today_tokens": 17550000,
              "session_count": 2,
              "observed_at": "\(nowIso)",
              "coverage": "full",
              "history": {
                "start_day": "2026-09-25",
                "end_day": "2026-09-27",
                "timezone": "Asia/Shanghai",
                "days": [
                  {"day": "2026-09-25", "tokens": 9100000, "coverage": "full", "models": [{"model": "gemini-2.5-pro", "tokens": 9100000}], "unknown_model_tokens": 0},
                  {"day": "2026-09-26", "tokens": 14200000, "coverage": "full", "models": [{"model": "gemini-2.5-pro", "tokens": 14200000}], "unknown_model_tokens": 0},
                  {"day": "2026-09-27", "tokens": 17550000, "coverage": "full", "models": [{"model": "gemini-2.5-pro", "tokens": 17550000}], "unknown_model_tokens": 0}
                ]
              },
              "quotas": [
                {"key": "weekly", "label": "每周额度", "source_device_id": "\(devId)", "source_name": "Mac Studio", "window_minutes": 10080, "used_percent": 100, "remaining_percent": 0, "resets_at": \(resetWeekly), "observed_at": "\(nowIso)", "stale": false}
              ]
            }
          ],
          "quota_checks": [],
          "project_attribution": {
            "window_days": 7,
            "attributed_week_tokens": 1970000000,
            "projects": [
              {
                "project": "agent-monitor-cross-platform-suite",
                "week_tokens": 490000000,
                "today_tokens": 38800000,
                "week_usd": 84.6,
                "today_usd": 7.2,
                "cache_hit_percent": 89.4,
                "share_percent": 10.3,
                "task_count": 4,
                "by_tool": [
                  {"tool": "codex", "week_tokens": 260000000, "today_tokens": 21000000, "week_usd": 38.2, "cache_hit_percent": 91.5},
                  {"tool": "antigravity", "week_tokens": 140000000, "today_tokens": 11000000, "week_usd": 22.0, "cache_hit_percent": 86.0},
                  {"tool": "claude", "week_tokens": 90000000, "today_tokens": 6800000, "week_usd": 24.4, "cache_hit_percent": 88.2}
                ]
              },
              {
                "project": "billing-gateway-continuation-service",
                "week_tokens": 310000000,
                "today_tokens": 12800000,
                "share_percent": 6.5,
                "task_count": 2,
                "by_tool": [
                  {"tool": "claude", "week_tokens": 210000000, "today_tokens": 8800000},
                  {"tool": "codex", "week_tokens": 100000000, "today_tokens": 4000000}
                ]
              },
              {
                "project": "realtime-telemetry-indexer",
                "week_tokens": 180000000,
                "today_tokens": 6400000,
                "share_percent": 3.8,
                "task_count": 3,
                "by_tool": [
                  {"tool": "codex", "week_tokens": 180000000, "today_tokens": 6400000}
                ]
              }
            ]
          },
          "token_analytics": {
            "window_days": 7,
            "today": {
              "total_tokens": 69750000,
              "total_input_tokens": 65400000,
              "cached_input_tokens": 58100000,
              "output_tokens": 4350000,
              "cache_hit_percent": 88.8,
              "estimated_usd": 21.85,
              "uncached_usd": 94.3,
              "cache_saved_usd": 72.45
            },
            "week": {
              "total_tokens": 980000000,
              "total_input_tokens": 925000000,
              "cached_input_tokens": 822000000,
              "output_tokens": 55000000,
              "cache_hit_percent": 88.9,
              "estimated_usd": 286.4,
              "uncached_usd": 1240.8,
              "cache_saved_usd": 954.4
            },
            "by_tool": [
              {"tool": "codex", "week": {"total_tokens": 540000000, "cache_hit_percent": 91.2, "estimated_usd": 142.0, "cache_saved_usd": 538.2}},
              {"tool": "claude", "week": {"total_tokens": 300000000, "cache_hit_percent": 86.4, "estimated_usd": 102.4, "cache_saved_usd": 298.0}},
              {"tool": "antigravity", "week": {"total_tokens": 140000000, "cache_hit_percent": 85.1, "estimated_usd": 42.0, "cache_saved_usd": 118.2}}
            ]
          }
        }
        """

        let handoffJSON = """
        {
          "task_id": "\(devId):antigravity:err-1",
          "source_tool": "antigravity",
          "device_id": "\(devId)",
          "device_name": "Mac Studio",
          "project_id": "\(projA)",
          "project_name": "agent-monitor-cross-platform-suite",
          "project_exact": true,
          "supported_tools": ["codex", "claude", "antigravity"],
          "target_tools": ["codex", "claude"],
          "recommended_tool": "codex",
          "advisor_summary": "Antigravity 额度已耗尽，推荐优先调度 Codex（5 小时额度余 84%）",
          "tool_advice": [
            {"tool": "codex", "state": "healthy", "remaining_percent": 84, "window_label": "5 小时额度", "badge": "余 84%"},
            {"tool": "claude", "state": "overpace", "remaining_percent": 24, "window_label": "5 小时额度", "badge": "超速 · 余 24%"},
            {"tool": "antigravity", "state": "exhausted", "remaining_percent": 0, "window_label": "每周额度", "badge": "额度耗尽"}
          ],
          "handoff_prompt": "【跨工具接力】接手刚才的跨端界面布局实测，运行 SwiftUI 与 WPF 测试套件确认全部通过。"
        }
        """

        let approvalTaskId = "\(devId):claude:approval-1"
        let controlsJSON = """
        {
          "available": true,
          "observed_at": \(Double(nowSec)),
          "pending": [
            {
              "id": "req-approve-1",
              "revision": "rev-1",
              "turn_id": "turn-1",
              "provider": "claude",
              "kind": "approval",
              "title": "允许执行数据库迁移脚本",
              "detail": "将在本地开发数据库应用 2 条迁移变更",
              "operation": "alembic upgrade head",
              "questions": [],
              "expires_at": \(Double(nowSec + 600)),
              "state": "pending"
            }
          ]
        }
        """

        let bench = try decodeWire(Workbench.self, workbenchJSON)
        let usage = try decodeWire(UsageSummary.self, usageJSON)
        let handoff = try decodeWire(TaskHandoffPayload.self, handoffJSON)
        let controls = try decodeWire(TaskControlsResponse.self, controlsJSON)

        let store = MonitorStore()
        store.tool = .all
        store.scope = .all
        store.viewMode = .list
        store.applyPreviewSnapshotForTesting(
            workbench: bench,
            usage: usage,
            pendingControls: [approvalTaskId: controls],
            syncOutput: true
        )
        let runningTask = try XCTUnwrap(bench.tasks.first(where: { $0.tool == "codex" }))
        return (store, runningTask, handoff)
    }

    private func buildPopulatedDetailModel(task: MonitorTask, store: MonitorStore) throws -> TaskDetailModel {
        let resultJSON = """
        {
          "available": true,
          "text": "已完成桌面端与移动端导航栏、项目归因进度条及跨工具转交卡片的对齐校验。",
          "result_id": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
          "txt_size": 128,
          "txt_sha256": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
          "diff": {
            "source": "git_head",
            "commit_title": "fix(ui): refine responsive workbench and usage attribution bars",
            "total_files": 3,
            "additions": 64,
            "deletions": 21,
            "files": [
              {"path": "macos/Sources/Monitor/Views.swift", "status": "modified", "additions": 48, "deletions": 17},
              {"path": "macos/Sources/Monitor/UsageView.swift", "status": "modified", "additions": 16, "deletions": 4}
            ]
          }
        }
        """
        let wsJSON = """
        {
          "available": true,
          "status_available": true,
          "sync_output": true,
          "latest": {
            "id": "wa-1",
            "action": "run_tests",
            "action_label": "一键跑测",
            "state": "failed",
            "passed": false,
            "exit_code": 1,
            "runner_label": "swift test",
            "summary": "swift test 未通过（退出码 1）",
            "output": "Test Case 'MacUIRenderTests.testLayout' failed (0.12 seconds)\\nExpected non-truncated button width >= 24pt"
          }
        }
        """
        let stagedJSON = """
        [
          {"id": "stg-1", "preview": "先跑完单元测试，确认没有引入回归后再整理变更摘要"},
          {"id": "stg-2", "preview": "检查深浅色材质下的文字对比度与胶囊折行间距"}
        ]
        """
        let controlsJSON = """
        {
          "available": true,
          "recent_used_model": "gpt-5.2-codex",
          "recent_used_effort": "high"
        }
        """
        let streamJSON = """
        {
          "task_id": "\(task.id)",
          "available": true,
          "supported": true,
          "stream_id": "stream-1",
          "depth": "light",
          "model": "gpt-5.2-codex",
          "live_activity": "正在校验跨端桌面布局与按钮自适应折行…",
          "items": [
            {"id": "s-1", "seq": 1, "kind": "user", "text": "升级桌面端清爽三栏工作台、实时对话流与双栏等值 API 折算用量页", "image_count": 0},
            {"id": "s-2", "seq": 2, "kind": "reasoning", "summary": "梳理三栏布局断点与按钮流式折行约束"},
            {"id": "s-3", "seq": 3, "kind": "explore", "read_count": 4, "search_count": 2, "steps": [{"id": "e-1", "is_read": true, "label": "Views.swift"}]},
            {"id": "s-4", "seq": 4, "kind": "edit", "path": "macos/Sources/Monitor/Views.swift", "additions": 48, "deletions": 17},
            {"id": "s-5", "seq": 5, "kind": "command", "command": "swift test", "status": "completed", "total_lines": 24, "has_full": true},
            {"id": "s-6", "seq": 6, "kind": "assistant", "text": "已完成桌面端三栏对话流与双栏用量页同步升级。"}
          ]
        }
        """

        let detail = TaskDetailModel(task: task, store: store)
        detail.applyPreviewSnapshotForTesting(
            result: try decodeWire(TaskResult.self, resultJSON),
            replyAvailable: false,
            canStageReply: true,
            stagedQueue: try decodeWire([StagedReplyItem].self, stagedJSON),
            replyMessage: "运行中可排入接力队列",
            workspaceActions: try decodeWire(WorkspaceActionStatus.self, wsJSON),
            controls: try decodeWire(TaskControlsResponse.self, controlsJSON),
            stream: try decodeWire(TaskStreamResponse.self, streamJSON)
        )
        return detail
    }

    @discardableResult
    private func renderOffscreen<V: View>(
        _ view: V,
        name: String,
        size: NSSize
    ) throws -> (window: NSWindow, rootView: NSView, pngData: Data) {
        _ = NSApplication.shared
        let hosting = NSHostingView(rootView: view.frame(width: size.width, height: size.height))
        hosting.frame = NSRect(origin: .zero, size: size)

        let window = NSWindow(
            contentRect: NSRect(origin: NSPoint(x: -4000, y: -4000), size: size),
            styleMask: [.titled, .closable, .resizable],
            backing: .buffered,
            defer: false
        )
        window.appearance = NSAppearance(named: .aqua)
        window.contentView = hosting
        window.layoutIfNeeded()

        RunLoop.main.run(until: Date().addingTimeInterval(0.08))
        hosting.layoutSubtreeIfNeeded()
        hosting.displayIfNeeded()

        let bounds = hosting.bounds
        XCTAssertGreaterThanOrEqual(bounds.width, size.width - 2, "\(name) width collapsed")
        XCTAssertGreaterThanOrEqual(bounds.height, size.height - 2, "\(name) height collapsed")

        let bitmap = try XCTUnwrap(hosting.bitmapImageRepForCachingDisplay(in: bounds), "\(name) bitmap allocation failed")
        hosting.cacheDisplay(in: bounds, to: bitmap)

        var opaqueSamples = 0
        var distinctColors = Set<String>()
        let stepX = max(1, bitmap.pixelsWide / 40)
        let stepY = max(1, bitmap.pixelsHigh / 40)
        for y in stride(from: 0, to: bitmap.pixelsHigh, by: stepY) {
            for x in stride(from: 0, to: bitmap.pixelsWide, by: stepX) {
                guard let c = bitmap.colorAt(x: x, y: y)?.usingColorSpace(.deviceRGB), c.alphaComponent > 0.05 else { continue }
                opaqueSamples += 1
                distinctColors.insert("\(Int(c.redComponent * 32)),\(Int(c.greenComponent * 32)),\(Int(c.blueComponent * 32))")
            }
        }
        XCTAssertGreaterThan(opaqueSamples, 50, "\(name) rendered empty/transparent canvas")
        XCTAssertGreaterThan(distinctColors.count, 3, "\(name) rendered monochrome blank canvas")

        let pngData = try XCTUnwrap(bitmap.representation(using: .png, properties: [:]), "\(name) PNG encoding failed")
        if let dirPath = ProcessInfo.processInfo.environment["MONITOR_UI_SNAPSHOT_DIR"], !dirPath.isEmpty {
            let dirURL = URL(fileURLWithPath: dirPath, isDirectory: true)
            try FileManager.default.createDirectory(at: dirURL, withIntermediateDirectories: true)
            try pngData.write(to: dirURL.appendingPathComponent("\(name).png"), options: .atomic)
        }
        return (window, hosting, pngData)
    }

    private func collectSubviews<T: NSView>(of type: T.Type, in root: NSView) -> [T] {
        var found: [T] = []
        if let match = root as? T { found.append(match) }
        for child in root.subviews {
            found.append(contentsOf: collectSubviews(of: type, in: child))
        }
        return found
    }

    func testLiveAppKitRenderAndLayoutAcrossAllMacScreens() throws {
        let savedTool = UserDefaults.standard.string(forKey: "tool")
        let savedScope = UserDefaults.standard.string(forKey: "scope")
        let savedViewMode = UserDefaults.standard.string(forKey: "viewMode")
        defer {
            if let savedTool { UserDefaults.standard.set(savedTool, forKey: "tool") }
            if let savedScope { UserDefaults.standard.set(savedScope, forKey: "scope") }
            if let savedViewMode { UserDefaults.standard.set(savedViewMode, forKey: "viewMode") }
        }

        let (store, runningTask, handoff) = try buildPopulatedStore()

        // 1. RootView in List mode & Project Mother Card mode
        store.viewMode = .list
        _ = try renderOffscreen(RootView().environmentObject(store), name: "mac_01_root_list", size: NSSize(width: 1140, height: 760))

        store.viewMode = .projects
        _ = try renderOffscreen(RootView().environmentObject(store), name: "mac_01a_root_projects", size: NSSize(width: 1140, height: 760))

        // 2. TaskDetailView at narrow split threshold (636pt both 3-col default and with 268pt Inspector open) & wide desktop width (920pt)
        let detailNarrowModel = try buildPopulatedDetailModel(task: runningTask, store: store)
        let narrowRender = try renderOffscreen(
            TaskDetailView(task: runningTask, store: store, onStartHandoff: { _ in }, initialModel: detailNarrowModel, initialInspectorOpen: true),
            name: "mac_01b_task_detail_narrow",
            size: NSSize(width: 636, height: 780)
        )
        let narrowButtons = collectSubviews(of: NSButton.self, in: narrowRender.rootView).filter { !$0.isHidden && $0.bounds.width > 0 }
        for btn in narrowButtons {
            XCTAssertGreaterThanOrEqual(btn.bounds.width, 16, "Clipped NSButton in narrow TaskDetailView: \(btn.title)")
        }

        let detailWideModel = try buildPopulatedDetailModel(task: runningTask, store: store)
        _ = try renderOffscreen(
            TaskDetailView(task: runningTask, store: store, onStartHandoff: { _ in }, initialModel: detailWideModel),
            name: "mac_01c_task_detail_wide",
            size: NSSize(width: 920, height: 780)
        )

        // 3. UsageView across both top halves: Official Quota + Token Analytics & Equivalent API Pricing
        _ = try renderOffscreen(
            UsageView(store: store, initialTopTab: "quota"),
            name: "mac_02_usage_quota",
            size: NSSize(width: 1040, height: 840)
        )
        _ = try renderOffscreen(
            UsageView(store: store, initialTopTab: "tokens"),
            name: "mac_02b_usage_tokens_pricing",
            size: NSSize(width: 1040, height: 880)
        )

        // 4. NewTaskSheet in Cross-Agent Handoff mode with 3 tools & UsageAdvisorPolicy
        let sheetRender = try renderOffscreen(
            NewTaskSheet(
                store: store,
                preferredDeviceId: runningTask.deviceId,
                preferredProjectId: runningTask.projectId,
                handoff: handoff,
                onCreated: { _ in }
            ),
            name: "mac_03_new_task_handoff",
            size: NSSize(width: 510, height: 590)
        )
        let segmentedControls = collectSubviews(of: NSSegmentedControl.self, in: sheetRender.rootView)
        if let toolSeg = segmentedControls.first(where: { $0.segmentCount == 3 }) {
            XCTAssertGreaterThanOrEqual(toolSeg.bounds.width, 180, "3-tool NSSegmentedControl squeezed")
            for idx in 0..<3 {
                let segLabel = toolSeg.label(forSegment: idx) ?? ""
                XCTAssertFalse(segLabel.contains("("), "Segment \(idx) should not inline quota badge: \(segLabel)")
                XCTAssertFalse(segLabel.contains("…"), "Segment \(idx) truncated: \(segLabel)")
            }
        }

        // 5. MenuBarQuickView with active tasks & inline Quick Approval buttons
        _ = try renderOffscreen(
            MenuBarQuickView().environmentObject(store),
            name: "mac_04_menubar_quick_approve",
            size: NSSize(width: 348, height: 460)
        )
    }
}
