import Foundation

struct ProjectToolUsage: Codable, Equatable, Identifiable {
    var id: String { tool }
    let tool: String
    let weekTokens: Int64
    let todayTokens: Int64
    var weekUsd: Double? = nil
    var todayUsd: Double? = nil
    var cacheHitPercent: Double? = nil
}

struct ProjectAttributionItem: Codable, Equatable, Identifiable {
    var id: String { project }
    let project: String
    let weekTokens: Int64
    let todayTokens: Int64
    var weekUsd: Double? = nil
    var todayUsd: Double? = nil
    var cacheHitPercent: Double? = nil
    let sharePercent: Double
    let taskCount: Int
    let byTool: [ProjectToolUsage]?
}

struct ProjectAttribution: Codable, Equatable {
    let windowDays: Int?
    let attributedWeekTokens: Int64?
    let projects: [ProjectAttributionItem]?
}

struct TokenAnalyticsBucket: Codable, Equatable {
    var totalTokens: Int64? = nil
    var uncachedInputTokens: Int64? = nil
    var cachedInputTokens: Int64? = nil
    var cacheWriteTokens: Int64? = nil
    var totalInputTokens: Int64? = nil
    var outputTokens: Int64? = nil
    var cacheHitPercent: Double? = nil
    var estimatedUsd: Double? = nil
    var uncachedUsd: Double? = nil
    var cacheSavedUsd: Double? = nil
}

struct ToolTokenAnalytics: Codable, Equatable, Identifiable {
    var id: String { tool }
    let tool: String
    let today: TokenAnalyticsBucket?
    let week: TokenAnalyticsBucket?
}

struct TokenAnalytics: Codable, Equatable {
    let windowDays: Int?
    let today: TokenAnalyticsBucket?
    let week: TokenAnalyticsBucket?
    let byTool: [ToolTokenAnalytics]?
}

// Daily observed tokens and a provider's rolling quota are separate measurements.
struct UsageSummary: Codable {
    var day: String?
    var timezone: String?
    var loading: Bool
    var historyIncluded: Bool
    var providers: [UsageProvider]
    var quotaChecks: [UsageQuotaCheck]
    var quotaChecksIncluded: Bool
    var projectAttribution: ProjectAttribution? = nil
    var tokenAnalytics: TokenAnalytics? = nil

    private enum CodingKeys: String, CodingKey {
        case day, timezone, loading, historyIncluded, providers, quotaChecks, projectAttribution, tokenAnalytics
    }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        day = try? c.decode(String.self, forKey: .day)
        timezone = try? c.decode(String.self, forKey: .timezone)
        loading = (try? c.decode(Bool.self, forKey: .loading)) ?? false
        historyIncluded = (try? c.decode(Bool.self, forKey: .historyIncluded)) ?? false
        let decoded = (try? c.decode([UsageProvider].self, forKey: .providers)) ?? []
        let counts = Dictionary(grouping: decoded, by: \.tool).mapValues(\.count)
        providers = decoded.filter { ["codex", "claude", "antigravity"].contains($0.tool) && counts[$0.tool] == 1 }
        quotaChecksIncluded = c.contains(.quotaChecks)
        quotaChecks = (try? c.decode([UsageQuotaCheck].self, forKey: .quotaChecks)) ?? []
        projectAttribution = try? c.decode(ProjectAttribution.self, forKey: .projectAttribution)
        tokenAnalytics = try? c.decode(TokenAnalytics.self, forKey: .tokenAnalytics)
    }
    var hasCompleteHistory: Bool {
        !loading && historyIncluded && timezone == UsageCalendar.timezone.identifier
            && UsageCalendar.date(day) != nil && providers.allSatisfy { $0.history?.isValid == true }
    }
    func provider(tool: String) -> UsageProvider? { providers.first { $0.tool == tool } }

    /// Account and request-generation checks belong to the caller. Never combine different logins.
    func merging(previous: UsageSummary?) -> UsageSummary {
        guard let previous else { return self }
        if loading {
            // The startup placeholder has no authority to erase a previously received chart.
            // Retain the snapshot day as well as each history's endDay: after midnight,
            // yesterday's cached todayTokens must not masquerade as today's measurement.
            var retained = previous
            retained.loading = true
            if quotaChecksIncluded { retained.quotaChecks = quotaChecks; retained.quotaChecksIncluded = true }
            return retained
        }
        if hasCompleteHistory { return self }
        var merged = self
        // Only providers present in the new authorized response survive. Quotas are never copied.
        merged.providers = providers.map { provider in
            var value = provider
            value.history = previous.provider(tool: provider.tool)?.history
            return value
        }
        if merged.projectAttribution == nil {
            merged.projectAttribution = previous.projectAttribution
        }
        if merged.tokenAnalytics == nil {
            merged.tokenAnalytics = previous.tokenAnalytics
        }
        if !quotaChecksIncluded {
            merged.quotaChecks = previous.quotaChecks.filter { check in
                guard let source = check.sourceDeviceId, !source.isEmpty else { return false }
                return providers.first { $0.tool == check.tool }?.quotas.contains { $0.sourceDeviceId == source } == true
            }
        }
        return merged
    }
}

struct UsageProvider: Codable, Identifiable {
    let tool: String
    let todayTokens: Int64?
    let sessionCount: Int64?
    let observedAt: String?
    let coverage: String?
    let quotas: [UsageQuota]
    var history: UsageHistory?
    var id: String { tool }
    var brand: String { tool == "claude" ? "Claude Code" : tool == "antigravity" ? "Antigravity" : "Codex" }

    private enum CodingKeys: String, CodingKey { case tool, todayTokens, sessionCount, observedAt, coverage, quotas, history }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        tool = (try? c.decode(String.self, forKey: .tool)) ?? ""
        coverage = try? c.decode(String.self, forKey: .coverage)
        todayTokens = coverage == "unavailable" ? nil : UsageFormat.count(try? c.decode(Int64.self, forKey: .todayTokens))
        sessionCount = UsageFormat.count(try? c.decode(Int64.self, forKey: .sessionCount))
        observedAt = try? c.decode(String.self, forKey: .observedAt)
        quotas = Array(((try? c.decode([UsageQuota].self, forKey: .quotas)) ?? []).prefix(200))
        history = try? c.decode(UsageHistory.self, forKey: .history)
    }
    func sources(now: Date = Date()) -> [UsageSource] {
        var ordered: [UsageSource] = []
        for (index, quota) in quotas.enumerated() {
            let source = quota.sourceDeviceId?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            // Missing identity cannot authorize combining records by a shared display name.
            let id = source.isEmpty ? "unknown:\(quota.key):\(index)" : "device:\(source)"
            if let at = ordered.firstIndex(where: { $0.id == id }) {
                if !ordered[at].quotas.contains(where: { $0.id == quota.id }) { ordered[at].quotas.append(quota) }
            } else {
                let name = quota.sourceName?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                ordered.append(UsageSource(id: id, name: name.isEmpty ? "来源未命名" : name, quotas: [quota]))
            }
        }
        return ordered.sorted {
            let left = $0.bestQuota(now: now), right = $1.bestQuota(now: now)
            if let left, let right {
                if left.rank(now: now) != right.rank(now: now) { return left.rank(now: now) > right.rank(now: now) }
                if left.observedDate != right.observedDate { return (left.observedDate ?? .distantPast) > (right.observedDate ?? .distantPast) }
            }
            return $0.id < $1.id
        }
    }
    func visibleSources(now: Date = Date()) -> [UsageSource] {
        sources(now: now).filter { !$0.visibleQuotas(now: now).isEmpty }
    }
    var hasRecordedHistory: Bool {
        history?.days.contains(where: { $0.tokens != nil }) == true || todayTokens != nil
    }
}

struct UsageHistory: Codable {
    let startDay: String?
    let endDay: String?
    let timezone: String?
    let days: [UsageDay]
    var isValid: Bool {
        guard timezone == UsageCalendar.timezone.identifier, let start = UsageCalendar.date(startDay), let end = UsageCalendar.date(endDay) else { return false }
        let span = UsageCalendar.calendar.dateComponents([.day], from: start, to: end).day ?? -1
        return (0..<90).contains(span)
    }
    private enum CodingKeys: String, CodingKey { case startDay, endDay, timezone, days }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        startDay = try? c.decode(String.self, forKey: .startDay)
        endDay = try? c.decode(String.self, forKey: .endDay)
        timezone = try? c.decode(String.self, forKey: .timezone)
        let decoded = (try? c.decode([UsageDay].self, forKey: .days)) ?? []
        let counts = Dictionary(grouping: decoded, by: \.day).mapValues(\.count)
        if timezone == UsageCalendar.timezone.identifier, let start = UsageCalendar.date(startDay), let end = UsageCalendar.date(endDay), start <= end {
            // Contradictory duplicate days stay unknown instead of silently double-counting.
            days = Array(decoded.filter {
                guard let date = UsageCalendar.date($0.day) else { return false }
                return date >= start && date <= end && counts[$0.day] == 1
            }.sorted { $0.day < $1.day }.suffix(90))
        } else { days = [] }
    }
    func dayEntry(on date: Date, now: Date = Date()) -> UsageDay? {
        guard isValid, UsageCalendar.today(now: date) <= UsageCalendar.today(now: now) else { return nil }
        return days.first { $0.day == UsageCalendar.day(date) }
    }
    func tokens(on date: Date, now: Date = Date()) -> Int64? {
        dayEntry(on: date, now: now)?.tokens
    }
}

struct UsageDayModel: Codable, Equatable {
    let model: String
    let tokens: Int64?
    private enum CodingKeys: String, CodingKey { case model, tokens }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        model = (try? c.decode(String.self, forKey: .model)) ?? ""
        tokens = UsageFormat.count(try? c.decode(Int64.self, forKey: .tokens))
    }
}

struct UsageModelShare: Equatable, Identifiable {
    let model: String?
    let displayName: String
    let tokens: Int64
    let percent: Double
    let variantNote: String?
    var id: String { model ?? "__unknown__" }
}

struct UsageDay: Codable, Identifiable {
    let day: String
    let tokens: Int64?
    let coverage: String?
    let models: [UsageDayModel]
    let unknownModelTokens: Int64?
    var id: String { day }
    private enum CodingKeys: String, CodingKey { case day, tokens, coverage, models, unknownModelTokens }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        day = (try? c.decode(String.self, forKey: .day)) ?? ""
        coverage = try? c.decode(String.self, forKey: .coverage)
        tokens = coverage == "unavailable" ? nil : UsageFormat.count(try? c.decode(Int64.self, forKey: .tokens))
        models = Array(((try? c.decode([UsageDayModel].self, forKey: .models)) ?? []).prefix(101))
        unknownModelTokens = coverage == "unavailable" ? nil : UsageFormat.count(try? c.decode(Int64.self, forKey: .unknownModelTokens))
    }

    func modelShares() -> [UsageModelShare] {
        guard let total = tokens, total > 0, !models.isEmpty, models.count <= 100,
              let unknown = unknownModelTokens, unknown >= 0 else { return [] }
        var seen = Set<String>()
        var sum = unknown
        var rawItems: [(model: String, displayName: String, tokens: Int64, percent: Double)] = []
        for entry in models {
            let raw = entry.model
            let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !raw.isEmpty, raw == trimmed, raw.count <= 120, seen.insert(raw).inserted,
                  let amount = entry.tokens, amount >= 0 else { return [] }
            if raw.unicodeScalars.contains(where: { $0.value <= 0x1F || (0x7F...0x9F).contains($0.value) }) {
                return []
            }
            guard amount <= Int64.max - sum else { return [] }
            sum += amount
            rawItems.append((raw, UsageFormat.modelName(raw), amount, Double(amount) / Double(total) * 100))
        }
        guard sum == total else { return [] }
        let sorted = rawItems.enumerated().sorted { lhs, rhs in
            if lhs.element.tokens != rhs.element.tokens { return lhs.element.tokens > rhs.element.tokens }
            return lhs.offset < rhs.offset
        }.map(\.element)
        var nameCounts: [String: Int] = [:]
        var variantCounts: [String: Int] = [:]
        for item in sorted {
            let variant = UsageFormat.modelVariant(item.model)
            nameCounts[item.displayName, default: 0] += 1
            variantCounts[item.displayName + "\n" + variant, default: 0] += 1
        }
        var shares: [UsageModelShare] = sorted.map { item in
            let note: String?
            if (nameCounts[item.displayName] ?? 0) >= 2 {
                let variant = UsageFormat.modelVariant(item.model)
                note = (variantCounts[item.displayName + "\n" + variant] == 1) ? variant : item.model
            } else {
                note = nil
            }
            return UsageModelShare(model: item.model, displayName: item.displayName,
                                   tokens: item.tokens, percent: item.percent, variantNote: note)
        }
        if unknown > 0 {
            shares.append(UsageModelShare(model: nil, displayName: "其他模型",
                                          tokens: unknown, percent: Double(unknown) / Double(total) * 100, variantNote: nil))
        }
        return shares
    }
}

struct UsageQuota: Codable, Identifiable {
    let key: String
    let label: String?
    let bucketId: String?
    let bucketLabel: String?
    let model: String?
    let usedPercent: Double?
    let remainingPercent: Double?
    let windowMinutes: Int64?
    let resetsAt: Int64?
    let observedAt: String?
    let sourceDeviceId: String?
    let sourceName: String?
    let stale: Bool
    let availability: String?
    var id: String {
        let parts: [String] = [
            sourceDeviceId ?? "",
            bucketId ?? "",
            key,
            String(windowMinutes ?? 0),
            String(resetsAt ?? 0),
            observedAt ?? ""
        ]
        return parts.map { "\($0.utf8.count):\($0)" }.joined()
    }
    var remaining: Double? { remainingPercent ?? usedPercent.map { 100 - $0 } }
    var used: Double? { usedPercent ?? remainingPercent.map { 100 - $0 } }
    var resetDate: Date? { UsageFormat.epochDate(resetsAt) }
    var observedDate: Date? { observedAt.flatMap(MonitorDate.parse) }
    var windowTitle: String { UsageFormat.window(windowMinutes, fallback: label) }
    var displayTitle: String {
        let rawBucket = bucketLabel?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let rawModel = model?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let target = rawBucket.isEmpty ? rawModel : rawBucket
        let formatted = UsageFormat.modelName(target)
        return formatted.isEmpty ? windowTitle : "\(formatted) · \(windowTitle)"
    }
    private enum CodingKeys: String, CodingKey {
        case key, label, bucketId, bucketLabel, model, usedPercent, remainingPercent
        case windowMinutes, resetsAt, observedAt, sourceDeviceId, sourceName, stale, availability
    }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        key = (try? c.decode(String.self, forKey: .key)) ?? ""
        label = try? c.decode(String.self, forKey: .label)
        bucketId = try? c.decode(String.self, forKey: .bucketId)
        bucketLabel = try? c.decode(String.self, forKey: .bucketLabel)
        model = try? c.decode(String.self, forKey: .model)
        usedPercent = UsageFormat.percent(try? c.decode(Double.self, forKey: .usedPercent))
        remainingPercent = UsageFormat.percent(try? c.decode(Double.self, forKey: .remainingPercent))
        windowMinutes = UsageFormat.positive(try? c.decode(Int64.self, forKey: .windowMinutes))
        let reset = UsageFormat.positive(try? c.decode(Int64.self, forKey: .resetsAt))
        resetsAt = UsageFormat.epochDate(reset) == nil ? nil : reset
        observedAt = try? c.decode(String.self, forKey: .observedAt)
        sourceDeviceId = try? c.decode(String.self, forKey: .sourceDeviceId)
        sourceName = try? c.decode(String.self, forKey: .sourceName)
        stale = (try? c.decode(Bool.self, forKey: .stale)) ?? true
        availability = try? c.decode(String.self, forKey: .availability)
    }
    func isExpired(now: Date = Date()) -> Bool { availability == "expired" || resetDate.map { $0 <= now } == true }
    func isVisible(now: Date = Date()) -> Bool { remaining != nil && !isExpired(now: now) }
    func isStale(now: Date = Date()) -> Bool {
        stale || isExpired(now: now) || !UsageFormat.observationFresh(observedDate, now: now)
    }
    func rank(now: Date) -> Int {
        guard remaining != nil else { return 0 }
        return isExpired(now: now) ? 1 : isStale(now: now) ? 2 : 3
    }
    func quotaIdentity(ordinal: Int) -> String {
        let group = bucketId?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let window = key.trimmingCharacters(in: .whitespacesAndNewlines)
        let mins = windowMinutes ?? 0
        return "\(group.count):\(group)\(window.count):\(window):\(mins)" + (group.isEmpty && window.isEmpty ? ":\(ordinal)" : "")
    }
    func usedText(now: Date = Date(), failed: Bool = false) -> String {
        if isExpired(now: now) { return "待更新" }
        guard let used else { return "未提供" }
        return (failed || isStale(now: now) ? "上次已用 " : "已用 ") + UsageFormat.percentage(used)
    }
    func remainingText(now: Date = Date(), failed: Bool = false) -> String {
        if isExpired(now: now) { return "待更新" }
        guard let remaining else { return "未提供" }
        return (failed || isStale(now: now) ? "上次剩余 " : "剩余 ") + UsageFormat.percentage(remaining)
    }
    func resetText(now: Date = Date(), failed: Bool = false) -> String {
        if isExpired(now: now) { return "已到重置时间，等待新额度" }
        return UsageFormat.reset(resetDate, now: now, stale: failed || isStale(now: now))
    }
    func pace(now: Date = Date(), failed: Bool = false) -> QuotaPace? {
        guard !failed, !isStale(now: now),
              let rem = remaining, rem.isFinite,
              let reset = resetDate,
              let winMin = windowMinutes, winMin > 0, winMin <= 100800 else { return nil }
        let windowSec = Double(winMin) * 60.0
        let remSec = reset.timeIntervalSince(now)
        let clampedRem = min(100.0, max(0.0, rem))
        if clampedRem <= 0.05, remSec > windowSec, winMin <= 360 {
            return QuotaPace(idealRemainingPercent: -1, deltaPercent: 0, state: "exhausted", label: "受周额度限制")
        }
        guard remSec > 0, remSec <= windowSec else { return nil }
        let usedPct = 100.0 - clampedRem
        let elapsedSec = windowSec - remSec
        let idealRem = min(100.0, max(0.0, (remSec / windowSec) * 100.0))
        let delta = clampedRem - idealRem
        if clampedRem <= 0.05 {
            return QuotaPace(idealRemainingPercent: idealRem, deltaPercent: delta, state: "exhausted", label: "额度已用尽")
        }
        if elapsedSec < max(180.0, windowSec * 0.03) {
            return QuotaPace(idealRemainingPercent: idealRem, deltaPercent: delta, state: "steady", label: "窗口刚开启")
        }
        if delta >= 5.0 {
            return QuotaPace(idealRemainingPercent: idealRem, deltaPercent: delta, state: "ahead", label: "富余 +\(Int(delta.rounded()))%")
        }
        if delta >= -5.0 {
            return QuotaPace(idealRemainingPercent: idealRem, deltaPercent: delta, state: "steady", label: "配速均衡")
        }
        let ratePerSec = usedPct / max(1.0, elapsedSec)
        if ratePerSec > 0 {
            let secToEmpty = clampedRem / ratePerSec
            if secToEmpty < remSec {
                return QuotaPace(idealRemainingPercent: idealRem, deltaPercent: delta, state: "behind", label: "超速 · 约 \(UsageFormat.paceDuration(secToEmpty))耗尽")
            }
        }
        return QuotaPace(idealRemainingPercent: idealRem, deltaPercent: delta, state: "behind", label: "偏快 \(Int(delta.rounded()))%")
    }
}

struct QuotaPace: Equatable {
    let idealRemainingPercent: Double
    let deltaPercent: Double
    let state: String
    let label: String
    var isWarning: Bool { state == "behind" || state == "exhausted" }
}

struct UsageSource: Identifiable {
    let id: String
    let name: String
    var quotas: [UsageQuota]
    func preferredQuota(minutes: Int64, now: Date = Date()) -> UsageQuota? {
        best(quotas.filter { $0.windowMinutes == minutes }, now: now)
    }
    func visibleQuotas(now: Date = Date()) -> [UsageQuota] {
        var orderedKeys: [String] = []
        var bestByKey: [String: UsageQuota] = [:]
        var ordinal = 0
        for candidate in quotas {
            guard candidate.isVisible(now: now) else { continue }
            let identity = candidate.quotaIdentity(ordinal: ordinal)
            ordinal += 1
            if let previous = bestByKey[identity] {
                let cRank = candidate.rank(now: now), pRank = previous.rank(now: now)
                if cRank > pRank || (cRank == pRank && (candidate.observedDate ?? .distantPast) > (previous.observedDate ?? .distantPast)) {
                    bestByKey[identity] = candidate
                }
            } else {
                orderedKeys.append(identity)
                bestByKey[identity] = candidate
            }
        }
        return orderedKeys.compactMap { bestByKey[$0] }
    }

    static func hasDualHorizons(_ items: [UsageQuota]) -> Bool {
        guard items.count >= 2 else { return false }
        let hasShort = items.contains { ($0.windowMinutes ?? 0) > 0 && ($0.windowMinutes ?? 0) < 10080 }
        let hasWeekly = items.contains { ($0.windowMinutes ?? 0) >= 10080 }
        return hasShort && hasWeekly
    }

    static func orderAntigravityQuotas(_ items: [UsageQuota]) -> [UsageQuota] {
        items.sorted { a, b in
            let rankA = a.bucketLabel?.hasPrefix("Gemini") == true ? 0 : (a.bucketLabel?.hasPrefix("Claude") == true ? 1 : 2)
            let rankB = b.bucketLabel?.hasPrefix("Gemini") == true ? 0 : (b.bucketLabel?.hasPrefix("Claude") == true ? 1 : 2)
            if rankA != rankB { return rankA < rankB }
            return (a.windowMinutes ?? 0) < (b.windowMinutes ?? 0)
        }
    }

    static func filterByHorizon(_ items: [UsageQuota], horizon: String) -> [UsageQuota] {
        let filtered = items.filter { q in
            let m = q.windowMinutes ?? 0
            return horizon == "weekly" ? m >= 10080 : (m > 0 && m < 10080)
        }
        return filtered.isEmpty ? items : filtered
    }
    func bestQuota(now: Date = Date()) -> UsageQuota? { best(quotas, now: now) }
    private func best(_ items: [UsageQuota], now: Date) -> UsageQuota? {
        items.max {
            if $0.rank(now: now) != $1.rank(now: now) { return $0.rank(now: now) < $1.rank(now: now) }
            return ($0.observedDate ?? .distantPast) < ($1.observedDate ?? .distantPast)
        }
    }
}

struct UsageQuotaCheck: Codable {
    let tool: String
    let sourceDeviceId: String?
    let sourceName: String?
    let state: String
    let lastAttemptAt: String?
    let retryAfterSeconds: Int64?
    private enum CodingKeys: String, CodingKey { case tool, sourceDeviceId, sourceName, state, lastAttemptAt, retryAfterSeconds }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        tool = (try? c.decode(String.self, forKey: .tool)) ?? ""
        sourceDeviceId = try? c.decode(String.self, forKey: .sourceDeviceId)
        sourceName = try? c.decode(String.self, forKey: .sourceName)
        state = (try? c.decode(String.self, forKey: .state)) ?? "unavailable"
        lastAttemptAt = try? c.decode(String.self, forKey: .lastAttemptAt)
        let interval = try? c.decode(Int64.self, forKey: .retryAfterSeconds)
        retryAfterSeconds = interval.flatMap { (300...3600).contains($0) ? $0 : nil }
    }
    func matches(tool: String, sourceId: String?) -> Bool {
        guard self.tool == tool, let sourceDeviceId, !sourceDeviceId.isEmpty else { return false }
        return sourceId == nil || sourceId == "device:" + sourceDeviceId
    }
    var title: String { UsageFormat.quotaCheck(state) }
}

enum UsageCalendar {
    static let timezone = TimeZone(identifier: "Asia/Shanghai")!
    static var calendar: Calendar {
        var result = Calendar(identifier: .gregorian)
        result.timeZone = timezone; result.locale = Locale(identifier: "en_US_POSIX"); result.firstWeekday = 2
        return result
    }
    static func date(_ text: String?) -> Date? {
        guard let text, text.range(of: #"^[0-9]{4}-[0-9]{2}-[0-9]{2}$"#, options: .regularExpression) != nil else { return nil }
        let parts = text.split(separator: "-").compactMap { Int($0) }
        guard parts.count == 3, parts[0] >= 1,
              let value = calendar.date(from: DateComponents(year: parts[0], month: parts[1], day: parts[2])), day(value) == text else { return nil }
        return value
    }
    static func day(_ date: Date) -> String {
        let parts = calendar.dateComponents([.year, .month, .day], from: date)
        return String(format: "%04d-%02d-%02d", parts.year ?? 0, parts.month ?? 0, parts.day ?? 0)
    }
    static func today(now: Date = Date()) -> Date { calendar.startOfDay(for: now) }
    static func addingDays(_ days: Int, to date: Date) -> Date { calendar.date(byAdding: .day, value: days, to: date) ?? date }
    static func monday(_ date: Date) -> Date { addingDays(-((calendar.component(.weekday, from: date) + 5) % 7), to: today(now: date)) }
    static func clampWeek(selected: Date?, start: Date, today: Date) -> Date {
        min(max(monday(selected ?? today), monday(start)), monday(today))
    }
    static func selection(selected: Date?, week: Date, start: Date, end: Date) -> Date {
        let lower = max(week, start), upper = min(addingDays(6, to: week), end)
        if let selected, selected >= lower && selected <= upper { return selected }
        return upper
    }
    static func shortDay(_ date: Date) -> String { "\(calendar.component(.month, from: date)).\(calendar.component(.day, from: date))" }
    static func range(_ week: Date) -> String { "\(shortDay(week)) – \(shortDay(addingDays(6, to: week)))" }
}

enum UsageFormat {
    private static let datedIdRegex = try! NSRegularExpression(pattern: #"\A.*-([0-9]{4})-?([0-9]{2})-?([0-9]{2})\z"#)
    static func modelName(_ value: String) -> String { SessionControlPolicy.modelName(value) }
    static func modelVariant(_ id: String) -> String {
        let range = NSRange(id.startIndex..<id.endIndex, in: id)
        let version: String
        if let match = datedIdRegex.firstMatch(in: id, range: range),
           let y = Range(match.range(at: 1), in: id),
           let m = Range(match.range(at: 2), in: id),
           let d = Range(match.range(at: 3), in: id) {
            version = "\(id[y])-\(id[m])-\(id[d])"
        } else {
            version = id.hasSuffix("-latest") ? "最新版" : "未指定快照"
        }
        if id.hasPrefix("openai/") { return "OpenAI · " + version }
        if id.hasPrefix("anthropic/") { return "Anthropic · " + version }
        if id.hasPrefix("google/") { return "Google · " + version }
        return version
    }
    static func count(_ value: Int64?) -> Int64? { value.flatMap { $0 >= 0 ? $0 : nil } }
    static func positive(_ value: Int64?) -> Int64? { value.flatMap { $0 > 0 ? $0 : nil } }
    static func percent(_ value: Double?) -> Double? { value.flatMap { $0.isFinite && (0...100).contains($0) ? $0 : nil } }
    static func epochDate(_ seconds: Int64?) -> Date? {
        guard let seconds, (1...253402300799).contains(seconds) else { return nil }
        return Date(timeIntervalSince1970: TimeInterval(seconds))
    }
    static func observationFresh(_ observed: Date?, now: Date) -> Bool {
        guard let observed, observed.timeIntervalSince1970 > 0 else { return false }
        let age = now.timeIntervalSince(observed)
        return age >= -60 && age <= 900
    }
    static func compact(_ tokens: Int64?) -> String {
        guard let tokens = count(tokens) else { return "—" }
        if tokens < 10000 { return exact(tokens) }
        let divisor: Int64 = tokens < 100000000 ? 10000 : 100000000
        let fraction = (tokens % divisor) / (divisor / 10)
        return "\(tokens / divisor)" + (fraction == 0 ? "" : ".\(fraction)") + (divisor == 10000 ? " 万" : " 亿")
    }
    static func exact(_ tokens: Int64?) -> String {
        guard let tokens = count(tokens) else { return "—" }
        let formatter = NumberFormatter(); formatter.locale = Locale(identifier: "zh_CN"); formatter.numberStyle = .decimal; formatter.maximumFractionDigits = 0
        return formatter.string(from: NSNumber(value: tokens)) ?? String(tokens)
    }
    static func percentage(_ value: Double?) -> String {
        guard let value = percent(value) else { return "未提供" }
        let rounded = (value * 10).rounded() / 10
        return (rounded.rounded() == rounded ? String(format: "%.0f", rounded) : String(format: "%.1f", rounded)) + "%"
    }
    static func usd(_ value: Double?) -> String {
        guard let value, value.isFinite, value >= 0 else { return "—" }
        if value == 0 { return "$0.00" }
        if value < 0.01 { return "<$0.01" }
        if value < 100 { return String(format: "$%.2f", value) }
        let formatter = NumberFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.numberStyle = .decimal
        formatter.minimumFractionDigits = value < 1000 ? 1 : 0
        formatter.maximumFractionDigits = value < 1000 ? 1 : 0
        return "$" + (formatter.string(from: NSNumber(value: value)) ?? String(format: "%.0f", value))
    }
    static func taskCacheHitPercent(tool: String?, input: Int64?, cached: Int64?, cacheWrite: Int64?) -> Double? {
        let inp = max(0, input ?? 0)
        let hit = max(0, cached ?? 0)
        let cw = max(0, cacheWrite ?? 0)
        let totalIn = (tool == "claude") ? (inp + hit + cw) : max(inp, hit)
        guard totalIn > 0 else { return nil }
        return min(100.0, max(0.0, Double(hit) / Double(totalIn) * 100.0))
    }
    static func ratio(_ value: Int64?, maximum: Int64) -> Double {
        guard let value = count(value), maximum > 0 else { return 0 }
        return min(1, max(0, Double(value) / Double(maximum)))
    }
    static func window(_ minutes: Int64?, fallback: String?) -> String {
        guard let minutes = positive(minutes) else { return fallback?.isEmpty == false ? fallback! : "套餐额度" }
        if minutes % 10080 == 0 { return minutes == 10080 ? "每周额度" : "\(minutes / 10080) 周额度" }
        if minutes % 1440 == 0 { return "\(minutes / 1440) 天额度" }
        if minutes % 60 == 0 { return "\(minutes / 60) 小时额度" }
        return "\(minutes) 分钟额度"
    }
    static func reset(_ reset: Date?, now: Date, stale: Bool) -> String {
        guard let reset else { return stale ? "额度信息待更新" : "未提供重置时间" }
        if reset <= now { return "已到重置时间，等待新额度" }
        let minutes = max(1, Int(ceil(reset.timeIntervalSince(now) / 60)))
        let duration = minutes >= 1440 ? "\(minutes / 1440) 天 \(minutes % 1440 / 60) 小时"
            : minutes >= 60 ? "\(minutes / 60) 小时 \(minutes % 60) 分钟" : "\(minutes) 分钟"
        return (stale ? "预计 " : "") + duration + "后重置" + (stale ? " · 待更新" : "")
    }
    static func paceDuration(_ seconds: Double) -> String {
        let minutes = max(1, Int((seconds / 60.0).rounded()))
        if minutes >= 1440 {
            let days = minutes / 1440
            let hours = (minutes % 1440) / 60
            return hours > 0 ? "\(days) 天 \(hours) 小时" : "\(days) 天"
        }
        if minutes >= 60 {
            let hours = minutes / 60
            let rem = minutes % 60
            return rem > 0 ? "\(hours) 小时 \(rem) 分钟" : "\(hours) 小时"
        }
        return "\(minutes) 分钟"
    }
    static func quotaCheck(_ state: String) -> String {
        switch state {
        case "waiting": "等待后台读取"
        case "updated": "最近一次读取成功"
        case "no_live_data": "服务方暂未返回新额度"
        case "sign_in_required": "需要在来源电脑登录 Claude Code"
        case "update_required": "来源电脑的额度读取组件需要更新"
        default: "暂时无法读取新额度"
        }
    }
}

struct ToolAdvisorEvaluation: Equatable, Identifiable {
    var id: String { tool }
    let tool: String
    let state: String
    let remainingPercent: Int?
    let windowLabel: String
    let badge: String
}

struct ToolAdvisorRecommendation: Equatable {
    let recommendedTool: String
    let advisorSummary: String
    let tools: [ToolAdvisorEvaluation]
}

enum UsageAdvisorPolicy {
    private static let canonicalOrder = ["codex", "claude", "antigravity"]

    static func evaluate(
        usage: UsageSummary?,
        deviceId: String?,
        supportedTools: [String],
        projectTools: [String] = [],
        excludeTool: String? = nil,
        now: Date = Date()
    ) -> ToolAdvisorRecommendation {
        let supSet = Set(supportedTools)
        let ordered = canonicalOrder.filter { supSet.contains($0) }
        guard !ordered.isEmpty else {
            return ToolAdvisorRecommendation(recommendedTool: "", advisorSummary: "", tools: [])
        }
        let projSet = Set(projectTools)
        var evaluations: [ToolAdvisorEvaluation] = []
        var scores: [String: Double] = [:]

        for (idx, tool) in ordered.enumerated() {
            let prov = usage?.provider(tool: tool)
            var tightest: (tier: Int, remInt: Int, winLabel: String, overpace: Bool)? = nil

            for q in prov?.quotas ?? [] {
                if q.stale || q.isExpired(now: now) { continue }
                if let devId = deviceId, !devId.isEmpty,
                   let srcId = q.sourceDeviceId, !srcId.isEmpty,
                   srcId != devId {
                    continue
                }
                guard let rawRem = q.remaining, rawRem.isFinite else { continue }
                let remInt = Int(min(100.0, max(0.0, rawRem)).rounded())
                let usedNum = q.used ?? Double(100 - remInt)
                var overpace = remInt <= 15
                if !overpace, let winMin = q.windowMinutes, winMin > 0, let reset = q.resetDate {
                    let winSec = Double(winMin) * 60.0
                    let leftSec = max(0.0, reset.timeIntervalSince(now))
                    if leftSec <= winSec {
                        let elapsedPct = min(100.0, max(0.0, 100.0 * (1.0 - leftSec / winSec)))
                        if usedNum >= 50.0 && (usedNum - elapsedPct) >= 18.0 {
                            overpace = true
                        }
                    }
                }
                let tier = remInt <= 2 ? 0 : (overpace ? 1 : 2)
                if let cur = tightest {
                    if tier < cur.tier || (tier == cur.tier && remInt < cur.remInt) {
                        tightest = (tier, remInt, q.label ?? "", overpace)
                    }
                } else {
                    tightest = (tier, remInt, q.label ?? "", overpace)
                }
            }

            let state: String
            let remVal: Int?
            let badge: String
            let winLbl: String
            var score: Double

            if let t = tightest {
                remVal = t.remInt
                winLbl = t.winLabel
                if t.remInt <= 2 {
                    state = "exhausted"
                    badge = "额度耗尽"
                    score = 0.0
                } else if t.overpace {
                    state = "overpace"
                    badge = "超速 · 余 \(t.remInt)%"
                    score = 100.0 + Double(t.remInt)
                } else {
                    state = "healthy"
                    badge = "余 \(t.remInt)%"
                    score = 300.0 + Double(t.remInt)
                }
            } else {
                state = "unobserved"
                remVal = nil
                badge = "就绪"
                winLbl = ""
                score = 240.0
            }

            if projSet.contains(tool) { score += 4.0 }
            score -= Double(idx) * 0.1
            scores[tool] = score
            evaluations.append(ToolAdvisorEvaluation(
                tool: tool,
                state: state,
                remainingPercent: remVal,
                windowLabel: winLbl,
                badge: badge
            ))
        }

        let filtered = (excludeTool?.isEmpty == false)
            ? evaluations.filter { $0.tool != excludeTool }
            : evaluations
        let candidates = filtered.isEmpty ? evaluations : filtered
        let best = candidates.max { (scores[$0.tool] ?? 0) < (scores[$1.tool] ?? 0) } ?? evaluations[0]
        let recTool = best.tool
        let recName = MonitorTask.brand(for: recTool)
        let warned = evaluations
            .filter { ($0.state == "exhausted" || $0.state == "overpace") && $0.tool != recTool }
            .min { lhs, rhs in
                let lScore = (lhs.tool == excludeTool ? 0 : 10) + (lhs.state == "exhausted" ? 0 : 1)
                let rScore = (rhs.tool == excludeTool ? 0 : 10) + (rhs.state == "exhausted" ? 0 : 1)
                return lScore < rScore
            }

        let summary: String
        if best.state == "healthy" {
            let winPrefix = best.windowLabel.isEmpty ? "额度" : best.windowLabel
            if let w = warned {
                let wName = MonitorTask.brand(for: w.tool)
                let wReason = w.state == "exhausted" ? "额度已耗尽" : "消耗超速（余 \(w.remainingPercent ?? 0)%）"
                summary = "\(wName) \(wReason)，推荐优先调度 \(recName)（\(winPrefix)余 \(best.remainingPercent ?? 0)%）"
            } else {
                summary = "推荐 \(recName)（\(winPrefix)余 \(best.remainingPercent ?? 0)% · 配速充裕）"
            }
        } else if best.state == "unobserved" {
            if let w = warned {
                let wName = MonitorTask.brand(for: w.tool)
                let wReason = w.state == "exhausted" ? "额度已耗尽" : "消耗超速（余 \(w.remainingPercent ?? 0)%）"
                summary = "\(wName) \(wReason)，建议改用 \(recName)"
            } else {
                summary = "推荐 \(recName)（当前电脑在线就绪）"
            }
        } else if best.state == "overpace" {
            summary = "可用工具额度偏紧，\(recName) 当前余 \(best.remainingPercent ?? 0)%"
        } else {
            summary = "当前电脑各工具额度均已接近上限，建议等待窗口重置"
        }

        return ToolAdvisorRecommendation(recommendedTool: recTool, advisorSummary: summary, tools: evaluations)
    }
}
