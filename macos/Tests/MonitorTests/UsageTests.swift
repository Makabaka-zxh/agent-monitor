import Foundation
import XCTest
@testable import Monitor

final class UsageTests: XCTestCase {
    private func decode<T: Decodable>(_ type: T.Type, _ text: String) throws -> T {
        let decoder = JSONDecoder(); decoder.keyDecodingStrategy = .convertFromSnakeCase
        return try decoder.decode(type, from: Data(text.utf8))
    }
    private func date(_ value: String) throws -> Date { try XCTUnwrap(MonitorDate.parse(value)) }
    private let full = #"""
    {"day":"2026-09-27","timezone":"Asia/Shanghai","loading":false,"history_included":true,
     "providers":[
       {"tool":"codex","today_tokens":0,"session_count":1,"observed_at":"2026-09-27T00:00:00Z","coverage":"partial",
        "history":{"start_day":"2026-09-26","end_day":"2026-09-27","timezone":"Asia/Shanghai","days":[
          {"day":"2026-09-26","tokens":null,"coverage":"unavailable"},{"day":"2026-09-27","tokens":0,"coverage":"partial"}]},
        "quotas":[{"key":"weekly","label":"7 天","source_device_id":"mac","source_name":"Mac mini","window_minutes":10080,"used_percent":88,"remaining_percent":12,"resets_at":1790899200,"observed_at":"2026-09-27T00:00:00Z","stale":false}]},
       {"tool":"claude","today_tokens":41,"session_count":2,"coverage":"partial",
        "history":{"start_day":"2026-09-26","end_day":"2026-09-27","timezone":"Asia/Shanghai","days":[
          {"day":"2026-09-26","tokens":40,"coverage":"partial"},{"day":"2026-09-27","tokens":41,"coverage":"partial"}]},
        "quotas":[{"key":"five_hour","source_device_id":"pc","source_name":"Makabaka","window_minutes":300,"used_percent":100,"remaining_percent":0,"resets_at":1790460000,"observed_at":"2026-09-27T00:00:00Z","stale":false}]}],
     "quota_checks":[{"tool":"claude","source_device_id":"pc","source_name":"Makabaka","state":"no_live_data","last_attempt_at":"2026-09-27T00:05:00Z","retry_after_seconds":600}]}
    """#

    func testServerShapePreservesObservedZeroAndSeparatesAttempts() throws {
        let value = try decode(UsageSummary.self, full)
        XCTAssertTrue(value.hasCompleteHistory)
        let codex = try XCTUnwrap(value.provider(tool: "codex"))
        XCTAssertEqual(codex.todayTokens, 0)
        XCTAssertEqual(codex.history?.days.count, 2)
        XCTAssertNil(codex.history?.days.first?.tokens)
        XCTAssertEqual(codex.history?.days.last?.tokens, 0)
        let quota = try XCTUnwrap(codex.quotas.first)
        XCTAssertEqual(quota.sourceDeviceId, "mac")
        XCTAssertEqual(quota.remaining, 12)
        XCTAssertEqual(quota.windowMinutes, 10080)
        XCTAssertEqual(quota.windowTitle, "每周额度")
        let check = try XCTUnwrap(value.quotaChecks.first)
        XCTAssertEqual(check.lastAttemptAt, "2026-09-27T00:05:00Z")
        XCTAssertEqual(value.provider(tool: "claude")?.quotas.first?.observedAt, "2026-09-27T00:00:00Z")
        XCTAssertEqual(check.retryAfterSeconds, 600)
        XCTAssertTrue(check.matches(tool: "claude", sourceId: "device:pc"))
        XCTAssertFalse(check.matches(tool: "claude", sourceId: "device:mac"))
        XCTAssertFalse(check.matches(tool: "codex", sourceId: nil))
        let withAntigravity = try decode(UsageSummary.self, #"""
        {"day":"2026-09-27","timezone":"Asia/Shanghai","loading":false,"history_included":true,
         "providers":[{"tool":"antigravity","today_tokens":1280,"session_count":1,"coverage":"partial","quotas":[],
           "history":{"start_day":"2026-09-27","end_day":"2026-09-27","timezone":"Asia/Shanghai",
                      "days":[{"day":"2026-09-27","tokens":1280,"coverage":"partial"}]}}]}
        """#)
        let ag = try XCTUnwrap(withAntigravity.provider(tool: "antigravity"))
        XCTAssertEqual(ag.brand, "Antigravity")
        XCTAssertEqual(ag.todayTokens, 1280)
        XCTAssertTrue(ag.quotas.isEmpty)
    }

    func testInvalidNumericReadingsRemainUnknownRatherThanZero() throws {
        for raw in ["null", "-1", "1.5", "true", #""3""#, "9223372036854775808"] {
            let day = try decode(UsageDay.self, "{\"day\":\"2026-09-27\",\"coverage\":\"partial\",\"tokens\":\(raw)}")
            XCTAssertNil(day.tokens, raw)
        }
        XCTAssertEqual(try decode(UsageDay.self, #"{"day":"2026-09-27","tokens":0}"#).tokens, 0)
        XCTAssertNil(try decode(UsageDay.self, #"{"day":"2026-09-27","tokens":0,"coverage":"unavailable"}"#).tokens)
        let invalid = try decode(UsageQuota.self, #"{"key":"x","used_percent":101,"remaining_percent":-1,"window_minutes":-5,"resets_at":1790460000000,"stale":"false"}"#)
        XCTAssertNil(invalid.remaining)
        XCTAssertNil(invalid.windowMinutes)
        XCTAssertNil(invalid.resetDate)
        XCTAssertTrue(invalid.stale)
        let fallback = try decode(UsageQuota.self, #"{"key":"x","used_percent":0,"remaining_percent":"80"}"#)
        XCTAssertEqual(fallback.remaining, 100)
        XCTAssertNil(UsageFormat.percent(.nan))
        XCTAssertNil(UsageFormat.percent(.infinity))
        XCTAssertEqual(UsageFormat.percentage(0), "0%")
    }

    func testCompactResponseKeepsChartButCannotResurrectProviderOrQuotaSource() throws {
        let previous = try decode(UsageSummary.self, full)
        let compact = try decode(UsageSummary.self, #"""
        {"day":"2026-09-28","timezone":"Asia/Shanghai","history_included":false,"loading":false,
         "providers":[{"tool":"codex","today_tokens":7,"coverage":"partial","quotas":[
            {"key":"weekly","source_device_id":"replacement","source_name":"New Mac","window_minutes":10080,"remaining_percent":20,"stale":false}]}]}
        """#)
        let merged = compact.merging(previous: previous)
        XCTAssertEqual(merged.day, "2026-09-28")
        XCTAssertNil(merged.provider(tool: "claude"))
        let codex = try XCTUnwrap(merged.provider(tool: "codex"))
        XCTAssertEqual(codex.todayTokens, 7)
        XCTAssertEqual(codex.history?.endDay, "2026-09-27")
        XCTAssertEqual(codex.quotas.map(\.sourceDeviceId), ["replacement"])
        XCTAssertEqual(codex.history?.days.last?.tokens, 0)
        XCTAssertNil(codex.history?.tokens(on: try date("2026-09-28T00:00:00Z"), now: try date("2026-09-28T01:00:00Z")))
        XCTAssertTrue(merged.quotaChecks.isEmpty)
        XCTAssertFalse(merged.hasCompleteHistory)
    }

    func testLoadingPlaceholderRetainsHistoryWithoutClaimingNewHistory() throws {
        let previous = try decode(UsageSummary.self, full)
        let loading = try decode(UsageSummary.self, #"{"day":"2026-09-28","timezone":"Asia/Shanghai","loading":true,"history_included":false,"providers":[],"quota_checks":[]}"#)
        let merged = loading.merging(previous: previous)
        XCTAssertTrue(merged.loading)
        XCTAssertFalse(merged.hasCompleteHistory)
        XCTAssertEqual(merged.day, "2026-09-27")
        XCTAssertNotEqual(merged.day, loading.day)
        XCTAssertEqual(merged.provider(tool: "claude")?.history?.days.last?.tokens, 41)
        XCTAssertEqual(merged.provider(tool: "claude")?.history?.endDay, "2026-09-27")
        XCTAssertTrue(merged.quotaChecks.isEmpty)
        XCTAssertTrue(loading.merging(previous: nil).providers.isEmpty)
        let removed = try decode(UsageSummary.self, #"{"day":"2026-09-28","timezone":"Asia/Shanghai","loading":false,"history_included":false,"providers":[]}"#)
        XCTAssertTrue(removed.merging(previous: previous).providers.isEmpty)
    }

    func testFullHistoryReplacesCachedHistoryAndExplicitEmptyChecksClear() throws {
        let previous = try decode(UsageSummary.self, full)
        let next = try decode(UsageSummary.self, #"""
        {"day":"2026-09-28","timezone":"Asia/Shanghai","history_included":true,"loading":false,"quota_checks":[],
         "providers":[{"tool":"codex","today_tokens":9,"quotas":[],"history":{"start_day":"2026-09-28","end_day":"2026-09-28","timezone":"Asia/Shanghai","days":[{"day":"2026-09-28","tokens":9,"coverage":"partial"}]}}]}
        """#)
        let merged = next.merging(previous: previous)
        XCTAssertTrue(merged.hasCompleteHistory)
        XCTAssertEqual(merged.provider(tool: "codex")?.history?.days.count, 1)
        XCTAssertEqual(merged.provider(tool: "codex")?.history?.days.first?.tokens, 9)
        XCTAssertNil(merged.provider(tool: "claude"))
        XCTAssertTrue(merged.quotaChecks.isEmpty)
        XCTAssertTrue(merged.provider(tool: "codex")?.quotas.isEmpty == true)
    }

    func testSourceGroupingDoesNotMergeAnonymousOrSameNamedComputers() throws {
        let provider = try decode(UsageProvider.self, #"""
        {"tool":"codex","quotas":[
          {"key":"weekly","source_name":"Same","window_minutes":10080,"remaining_percent":10},
          {"key":"weekly","source_name":"Same","window_minutes":10080,"remaining_percent":20},
          {"key":"weekly","source_device_id":"a","source_name":"Same","window_minutes":10080,"remaining_percent":30},
          {"key":"five_hour","source_device_id":"a","source_name":"Same","window_minutes":300,"remaining_percent":40},
          {"key":"weekly","source_device_id":"b","source_name":"Same","window_minutes":10080,"remaining_percent":50}]}
        """#)
        let sources = provider.sources()
        XCTAssertEqual(sources.count, 4)
        XCTAssertEqual(Set(sources.map(\.id)).count, 4)
        let a = try XCTUnwrap(sources.first { $0.id == "device:a" })
        XCTAssertEqual(a.quotas.count, 2)
        XCTAssertEqual(a.preferredQuota(minutes: 10080)?.remaining, 30)
        XCTAssertEqual(a.preferredQuota(minutes: 300)?.remaining, 40)
        XCTAssertNil(a.preferredQuota(minutes: 60))
    }

    func testQuotaFreshnessExpiresLocallyAndNeverAssumesResetRestoresBalance() throws {
        let now = try date("2026-09-27T00:00:00Z")
        let reset = Int64(now.timeIntervalSince1970 + 3600)
        let quota = try decode(UsageQuota.self, "{\"key\":\"five_hour\",\"remaining_percent\":0,\"window_minutes\":300,\"resets_at\":\(reset),\"observed_at\":\"2026-09-27T00:00:00Z\",\"stale\":false}")
        XCTAssertFalse(quota.isStale(now: now.addingTimeInterval(900)))
        XCTAssertTrue(quota.isStale(now: now.addingTimeInterval(900.001)))
        XCTAssertEqual(quota.remainingText(now: now), "剩余 0%")
        XCTAssertEqual(quota.remainingText(now: now.addingTimeInterval(901)), "上次剩余 0%")
        XCTAssertTrue(quota.resetText(now: now.addingTimeInterval(901)).contains("预计"))
        XCTAssertEqual(quota.remainingText(now: now.addingTimeInterval(3600)), "待更新")
        XCTAssertEqual(quota.remaining, 0)
        XCTAssertEqual(quota.resetText(now: now.addingTimeInterval(3600)), "已到重置时间，等待新额度")
        XCTAssertTrue(quota.isStale(now: now.addingTimeInterval(-61)))
        XCTAssertFalse(quota.isStale(now: now.addingTimeInterval(-60)))
        XCTAssertEqual(quota.remainingText(now: now, failed: true), "上次剩余 0%")
        let unavailable = try decode(UsageQuota.self, #"{"key":"missing"}"#)
        XCTAssertTrue(unavailable.isStale(now: now))
        XCTAssertEqual(unavailable.remainingText(now: now), "未提供")
    }

    func testPreferredWindowUsesFreshnessBeforeRecencyAndExactWindowLength() throws {
        let now = try date("2026-09-27T00:00:00Z")
        let provider = try decode(UsageProvider.self, #"""
        {"tool":"claude","quotas":[
          {"key":"older-fresh","source_device_id":"a","window_minutes":300,"remaining_percent":20,"observed_at":"2026-09-26T23:59:00Z","stale":false},
          {"key":"newer-stale","source_device_id":"a","window_minutes":300,"remaining_percent":70,"observed_at":"2026-09-27T00:00:00Z","stale":true},
          {"key":"model-specific","source_device_id":"a","window_minutes":60,"remaining_percent":95,"observed_at":"2026-09-27T00:00:00Z","stale":false}]}
        """#)
        let source = try XCTUnwrap(provider.sources(now: now).first)
        XCTAssertEqual(source.preferredQuota(minutes: 300, now: now)?.key, "older-fresh")
        XCTAssertNil(source.preferredQuota(minutes: 10080, now: now))
    }

    func testShanghaiDateWeekAndSelectionBoundaries() throws {
        let utcBeforeMidnight = try date("2026-09-26T15:59:59Z")
        let utcAfterMidnight = try date("2026-09-26T16:00:00Z")
        XCTAssertEqual(UsageCalendar.day(utcBeforeMidnight), "2026-09-26")
        XCTAssertEqual(UsageCalendar.day(utcAfterMidnight), "2026-09-27")
        let sunday = try XCTUnwrap(UsageCalendar.date("2026-09-27"))
        let monday = UsageCalendar.monday(sunday)
        XCTAssertEqual(UsageCalendar.day(monday), "2026-09-21")
        XCTAssertEqual(UsageCalendar.range(monday), "9.21 – 9.27")
        for invalid in ["2026-02-30", "2026-13-01", "2026-9-27", "0000-01-01", "2026-09-27extra"] { XCTAssertNil(UsageCalendar.date(invalid)) }
        let start = try XCTUnwrap(UsageCalendar.date("2026-09-24"))
        XCTAssertEqual(UsageCalendar.clampWeek(selected: UsageCalendar.date("2020-01-01"), start: start, today: sunday), monday)
        XCTAssertEqual(UsageCalendar.clampWeek(selected: UsageCalendar.date("2030-01-01"), start: start, today: sunday), monday)
        XCTAssertEqual(UsageCalendar.selection(selected: start, week: monday, start: start, end: sunday), start)
        XCTAssertEqual(UsageCalendar.selection(selected: monday, week: monday, start: start, end: sunday), sunday)
    }

    func testMalformedHistoryAndFutureDaysDoNotBecomeMeasuredValues() throws {
        let history = try decode(UsageHistory.self, #"""
        {"start_day":"2026-09-26","end_day":"2026-09-28","timezone":"Asia/Shanghai","days":[
          {"day":"2026-09-26","tokens":7},{"day":"2026-09-26","tokens":8},
          {"day":"2026-09-27","tokens":0},{"day":"2026-09-28","tokens":99},
          {"day":"2026-09-99","tokens":5},{"day":"2026-09-25","tokens":5}]}
        """#)
        let now = try date("2026-09-27T00:00:00Z")
        XCTAssertTrue(history.isValid)
        XCTAssertEqual(history.days.map(\.day), ["2026-09-27", "2026-09-28"])
        XCTAssertNil(history.tokens(on: try date("2026-09-26T00:00:00Z"), now: now))
        XCTAssertEqual(history.tokens(on: now, now: now), 0)
        XCTAssertNil(history.tokens(on: try date("2026-09-28T00:00:00Z"), now: now))
        let wrongZone = try decode(UsageHistory.self, #"{"start_day":"2026-09-27","end_day":"2026-09-27","timezone":"UTC","days":[{"day":"2026-09-27","tokens":1}]}"#)
        XCTAssertFalse(wrongZone.isValid)
        XCTAssertTrue(wrongZone.days.isEmpty)
        let tooLong = try decode(UsageHistory.self, #"{"start_day":"2025-09-27","end_day":"2026-09-27","timezone":"Asia/Shanghai","days":[]}"#)
        XCTAssertFalse(tooLong.isValid)
    }

    func testFormattingDoesNotRoundTokensUpOrInventQuotaPercent() {
        XCTAssertEqual(UsageFormat.compact(nil), "—")
        XCTAssertEqual(UsageFormat.compact(0), "0")
        XCTAssertEqual(UsageFormat.compact(19999), "1.9 万")
        XCTAssertEqual(UsageFormat.compact(100000000), "1 亿")
        XCTAssertEqual(UsageFormat.exact(1234567), "1,234,567")
        XCTAssertEqual(UsageFormat.percentage(nil), "未提供")
        XCTAssertEqual(UsageFormat.percentage(12.34), "12.3%")
        XCTAssertEqual(UsageFormat.ratio(nil, maximum: 100), 0)
        XCTAssertEqual(UsageFormat.ratio(100, maximum: 200), 0.5)
        XCTAssertEqual(UsageFormat.ratio(300, maximum: 200), 1)
        XCTAssertEqual(UsageFormat.quotaCheck("raw diagnostic or path"), "暂时无法读取新额度")
        XCTAssertEqual(UsageFormat.modelName("claude-opus-5-5-high"), "Claude Opus 5.5 (High)")
        XCTAssertEqual(UsageFormat.modelName("gemini-4-neon-high"), "Gemini 4 Neon (High)")
        XCTAssertEqual(UsageFormat.modelName("gemini-flash-worker-agy"), "Gemini Flash Worker")
        XCTAssertEqual(UsageFormat.modelName("gpt-oss-120b-medium"), "GPT-OSS 120B (Medium)")
    }

    func testMultiBucketQuotasAndPerDayModelSharesMatchAndroidSemantics() throws {
        let now = try date("2026-11-19T12:00:00Z")
        let fiveHourReset = Int64(now.timeIntervalSince1970 + 7200)
        let weeklyReset = Int64(now.timeIntervalSince1970 + 500000)
        let expiredReset = Int64(now.timeIntervalSince1970 - 60)
        let ag = try decode(UsageProvider.self, """
        {"tool":"antigravity","today_tokens":24500,"coverage":"partial",
         "quotas":[
           {"key":"k1","bucket_id":"b1","bucket_label":"Gemini","source_device_id":"pc","source_name":"Studio","window_minutes":300,"used_percent":12,"remaining_percent":88,"resets_at":\(fiveHourReset),"observed_at":"2026-11-19T12:00:00Z","stale":false},
           {"key":"k2","bucket_id":"b2","bucket_label":"Claude / GPT-OSS","source_device_id":"pc","source_name":"Studio","window_minutes":10080,"used_percent":100,"remaining_percent":0,"resets_at":\(weeklyReset),"observed_at":"2026-11-19T12:00:00Z","stale":false},
           {"key":"k3","bucket_id":"b3","bucket_label":"Old","source_device_id":"pc","source_name":"Studio","window_minutes":300,"used_percent":50,"remaining_percent":50,"resets_at":\(expiredReset),"observed_at":"2026-11-19T11:00:00Z","stale":true}
         ],
         "history":{"start_day":"2026-11-19","end_day":"2026-11-19","timezone":"Asia/Shanghai",
           "days":[{"day":"2026-11-19","tokens":24500,"unknown_model_tokens":1000,"coverage":"partial",
             "models":[{"model":"gemini-4-carbon","tokens":10500},{"model":"claude-opus-5-5-high","tokens":13000}]}]}}
        """)
        let sources = ag.visibleSources(now: now)
        XCTAssertEqual(sources.count, 1)
        let visible = sources[0].visibleQuotas(now: now)
        XCTAssertEqual(visible.map(\.displayTitle), ["Gemini · 5 小时额度", "Claude / GPT-OSS · 每周额度"])
        XCTAssertEqual(visible.map { $0.remainingText(now: now) }, ["剩余 88%", "剩余 0%"])
        XCTAssertEqual(visible.map { $0.usedText(now: now) }, ["已用 12%", "已用 100%"])

        let shares = try XCTUnwrap(ag.history?.days.first?.modelShares())
        XCTAssertEqual(shares.count, 3)
        XCTAssertEqual(shares[0].displayName, "Claude Opus 5.5 (High)")
        XCTAssertEqual(shares[0].tokens, 13000)
        XCTAssertEqual(shares[1].displayName, "Gemini 4 Carbon")
        XCTAssertEqual(shares[1].tokens, 10500)
        XCTAssertEqual(shares[2].displayName, "其他模型")
        XCTAssertEqual(shares[2].tokens, 1000)

        // Mismatched partial model sum fails closed rather than normalizing a misleading 100%.
        let mismatched = try decode(UsageDay.self, #"{"day":"2026-11-19","tokens":100,"unknown_model_tokens":0,"coverage":"partial","models":[{"model":"gemini-4-carbon","tokens":80}]}"#)
        XCTAssertTrue(mismatched.modelShares().isEmpty)

        // Task usage decoding preserves exact numbers and omits negative/invalid fields.
        let task = try decode(MonitorTask.self, #"{"id":"pc:antigravity:1","title":"Demo","tool":"antigravity","status":"idle","device_id":"pc","archived":false,"usage":{"tool":"antigravity","coverage":"partial","total_tokens":24500,"input_tokens":5400,"output_tokens":1600,"cached_input_tokens":17500,"cache_write_tokens":null}}"#)
        XCTAssertEqual(task.usage?.totalTokens, 24500)
        XCTAssertEqual(task.usage?.cachedInputTokens, 17500)
        XCTAssertNil(task.usage?.cacheWriteTokens)
    }

    func testQuotaPaceComputesIdealTickReserveAndExhaustionCountdown() throws {
        let now = try date("2026-11-24T12:00:00Z")
        let aheadReset = Int64(now.timeIntervalSince1970 + 180 * 60)
        let ahead = try decode(UsageQuota.self, """
        {"key":"five_hour","remaining_percent":80,"window_minutes":300,"resets_at":\(aheadReset),"observed_at":"2026-11-24T12:00:00Z","stale":false}
        """)
        let aheadPace = try XCTUnwrap(ahead.pace(now: now))
        XCTAssertEqual(aheadPace.idealRemainingPercent, 60.0, accuracy: 0.1)
        XCTAssertEqual(aheadPace.state, "ahead")
        XCTAssertFalse(aheadPace.isWarning)
        XCTAssertEqual(aheadPace.label, "富余 +20%")

        let behindReset = Int64(now.timeIntervalSince1970 + 240 * 60)
        let behind = try decode(UsageQuota.self, """
        {"key":"five_hour","remaining_percent":40,"window_minutes":300,"resets_at":\(behindReset),"observed_at":"2026-11-24T12:00:00Z","stale":false}
        """)
        let behindPace = try XCTUnwrap(behind.pace(now: now))
        XCTAssertEqual(behindPace.idealRemainingPercent, 80.0, accuracy: 0.1)
        XCTAssertEqual(behindPace.state, "behind")
        XCTAssertTrue(behindPace.isWarning)
        XCTAssertEqual(behindPace.label, "超速 · 约 40 分钟耗尽")

        XCTAssertNil(behind.pace(now: now, failed: true))
    }

    func testProjectAttributionDecodingAndCompactMergePreservation() throws {
        let withAttr = try decode(UsageSummary.self, #"""
        {"day":"2026-11-24","timezone":"Asia/Shanghai","loading":false,"history_included":true,
         "providers":[{"tool":"codex","today_tokens":35000,"session_count":2,"coverage":"partial","quotas":[],
           "history":{"start_day":"2026-11-24","end_day":"2026-11-24","timezone":"Asia/Shanghai",
                      "days":[{"day":"2026-11-24","tokens":35000,"coverage":"partial"}]}}],
         "project_attribution":{
           "window_days":7,
           "attributed_week_tokens":180000,
           "projects":[
             {"project":"agent-monitor","week_tokens":120000,"today_tokens":35000,"share_percent":66.7,"task_count":5,
              "by_tool":[{"tool":"claude","week_tokens":80000,"today_tokens":20000},{"tool":"codex","week_tokens":40000,"today_tokens":15000}]}
           ]
         }}
        """#)
        XCTAssertEqual(withAttr.projectAttribution?.windowDays, 7)
        XCTAssertEqual(withAttr.projectAttribution?.attributedWeekTokens, 180000)
        XCTAssertEqual(withAttr.projectAttribution?.projects?.first?.project, "agent-monitor")
        XCTAssertEqual(withAttr.projectAttribution?.projects?.first?.byTool?.count, 2)

        let compact = try decode(UsageSummary.self, #"""
        {"day":"2026-11-24","timezone":"Asia/Shanghai","loading":false,"history_included":false,
         "providers":[{"tool":"codex","today_tokens":36000,"coverage":"partial","quotas":[]}]}
        """#)
        let merged = compact.merging(previous: withAttr)
        XCTAssertEqual(merged.projectAttribution?.projects?.first?.weekTokens, 120000)
    }

    func testUsageAdvisorPolicyRecommendsHealthyToolOverExhaustedOrOverpace() throws {
        let now = try date("2026-11-24T12:00:00Z")
        let reset = Int64(now.timeIntervalSince1970 + 7200)
        let summary = try decode(UsageSummary.self, """
        {"day":"2026-11-24","timezone":"Asia/Shanghai","loading":false,"history_included":false,
         "providers":[
           {"tool":"codex","quotas":[{"key":"five_hour","label":"5 小时","source_device_id":"pc","window_minutes":300,"used_percent":18,"remaining_percent":82,"resets_at":\(reset),"observed_at":"2026-11-24T11:59:00Z","stale":false}]},
           {"tool":"claude","quotas":[{"key":"five_hour","label":"5 小时","source_device_id":"pc","window_minutes":300,"used_percent":100,"remaining_percent":0,"resets_at":\(reset),"observed_at":"2026-11-24T11:59:00Z","stale":false}]}
         ]}
        """)

        let rec = UsageAdvisorPolicy.evaluate(
            usage: summary,
            deviceId: "pc",
            supportedTools: ["codex", "claude", "antigravity"],
            projectTools: ["claude"],
            now: now
        )
        XCTAssertEqual(rec.recommendedTool, "codex")
        XCTAssertEqual(rec.tools.first(where: { $0.tool == "claude" })?.state, "exhausted")
        XCTAssertEqual(rec.tools.first(where: { $0.tool == "codex" })?.state, "healthy")
        XCTAssertTrue(rec.advisorSummary.contains("Claude Code"))

        let handoffRec = UsageAdvisorPolicy.evaluate(
            usage: summary,
            deviceId: "pc",
            supportedTools: ["codex", "claude", "antigravity"],
            excludeTool: "codex",
            now: now
        )
        XCTAssertEqual(handoffRec.recommendedTool, "antigravity")
    }

    func testTokenAnalyticsUsdAndCacheHitFormatting() throws {
        XCTAssertEqual(UsageFormat.usd(nil), "—")
        XCTAssertEqual(UsageFormat.usd(0), "$0.00")
        XCTAssertEqual(UsageFormat.usd(0.004), "<$0.01")
        XCTAssertEqual(UsageFormat.usd(18.426), "$18.43")
        XCTAssertEqual(UsageFormat.usd(245.84), "$245.8")

        let codexHit = try XCTUnwrap(UsageFormat.taskCacheHitPercent(tool: "codex", input: 100_000, cached: 80_000, cacheWrite: nil))
        XCTAssertEqual(codexHit, 80.0, accuracy: 0.01)
        let claudeHit = try XCTUnwrap(UsageFormat.taskCacheHitPercent(tool: "claude", input: 20_000, cached: 70_000, cacheWrite: 10_000))
        XCTAssertEqual(claudeHit, 70.0, accuracy: 0.01)

        let withAnalytics = try decode(UsageSummary.self, #"""
        {"day":"2026-11-24","timezone":"Asia/Shanghai","loading":false,"history_included":false,"providers":[],
         "token_analytics":{
           "window_days":7,
           "today":{"total_tokens":38800000,"total_input_tokens":36000000,"cached_input_tokens":31200000,"output_tokens":2800000,"cache_hit_percent":86.7,"estimated_usd":14.25,"uncached_usd":56.8,"cache_saved_usd":42.55},
           "week":{"total_tokens":490000000,"total_input_tokens":462000000,"cached_input_tokens":410000000,"output_tokens":28000000,"cache_hit_percent":88.7,"estimated_usd":162.4,"uncached_usd":684.9,"cache_saved_usd":522.5},
           "by_tool":[{"tool":"codex","week":{"total_tokens":260000000,"cache_hit_percent":91.2,"estimated_usd":78.5,"cache_saved_usd":290.1}}]
         }}
        """#)
        XCTAssertEqual(withAnalytics.tokenAnalytics?.week?.totalTokens, 490_000_000)
        XCTAssertEqual(withAnalytics.tokenAnalytics?.week?.estimatedUsd, 162.4)
        XCTAssertEqual(withAnalytics.tokenAnalytics?.byTool?.first?.tool, "codex")

        let compact = try decode(UsageSummary.self, #"{"day":"2026-11-24","timezone":"Asia/Shanghai","loading":false,"history_included":false,"providers":[]}"#)
        let merged = compact.merging(previous: withAnalytics)
        XCTAssertEqual(merged.tokenAnalytics?.week?.cacheSavedUsd, 522.5)
    }
}
