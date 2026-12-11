import AppKit
import SwiftUI

/// Feedback, support and download destinations. Diagnostics never include server addresses,
/// tokens, account names, task titles or paths.
enum FeedbackChannel {
    static let repository = "https://github.com/Makabaka-zxh/agent-monitor"
    static let releases = repository + "/releases/latest"
    static let issues = repository + "/issues"
    static let deploymentGuide = repository + "/blob/main/docs/DEPLOYMENT.md"
    /// Maintainer support inbox. Leave empty to hide the e-mail option until one is configured.
    static let supportEmail = "monitor_support@makabaka.dev"

    static var emailAvailable: Bool { supportEmail.contains("@") }

    static var appVersion: String {
        let short = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String
        return "v" + (short ?? "dev")
    }

    static func diagnostics(appVersion: String, os: String, language: String, connected: Bool) -> String {
        func clean(_ value: String) -> String {
            let trimmed = value.replacingOccurrences(of: "\n", with: " ").trimmingCharacters(in: .whitespaces)
            return trimmed.isEmpty ? "unknown" : String(trimmed.prefix(64))
        }
        return "App: Monitor \(clean(appVersion)) (macos)\nOS: \(clean(os))\nLanguage: \(clean(language))\nConnected: \(connected ? "yes" : "no")"
    }

    static func currentDiagnostics(connected: Bool) -> String {
        diagnostics(appVersion: appVersion, os: ProcessInfo.processInfo.operatingSystemVersionString,
                    language: MonitorI18n.currentLanguage, connected: connected)
    }

    static func issueURL(kind: String, diagnostics: String) -> URL? {
        let feature = kind == "feature"
        let body = feature
            ? "### 想要的功能 / Feature\n\n\n### 使用场景 / Use case\n\n\n---\n" + diagnostics
            : "### 问题描述 / What happened\n\n\n### 复现步骤 / Steps to reproduce\n1. \n2. \n\n### 期望结果 / Expected\n\n\n---\n" + diagnostics
        var comps = URLComponents(string: issues + "/new")
        comps?.queryItems = [
            URLQueryItem(name: "labels", value: feature ? "enhancement" : "bug"),
            URLQueryItem(name: "title", value: feature ? "[Feature] " : "[Bug] "),
            URLQueryItem(name: "body", value: body)
        ]
        return comps?.url
    }

    static func mailtoURL(diagnostics: String) -> URL? {
        guard emailAvailable else { return nil }
        var comps = URLComponents()
        comps.scheme = "mailto"
        comps.path = supportEmail
        comps.queryItems = [URLQueryItem(name: "subject", value: "Monitor Feedback"), URLQueryItem(name: "body", value: "\n\n\n---\n" + diagnostics)]
        return comps.url
    }
}

enum OnboardingScene: Int, CaseIterable { case welcome, features, server, pair, phone, ready }

struct OnboardingPage {
    let title: String
    let body: String
    let scene: OnboardingScene

    static let all: [OnboardingPage] = [
        OnboardingPage(title: "欢迎使用 Monitor", body: "在桌面上统一查看所有电脑的 AI 编程任务，离开座位后也能用手机继续跟进。", scene: .welcome),
        OnboardingPage(title: "离开电脑，也不错过进度", body: "实时查看对话流与代码变更，远程回复、回答提问、单次批准操作；实况通知会提醒等待处理的任务。", scene: .features),
        OnboardingPage(title: "第 1 步：部署你的服务", body: "在一台常开的电脑或服务器上运行 Monitor 服务，并通过 HTTPS 地址访问。所有数据只保存在你自己的服务器上。", scene: .server),
        OnboardingPage(title: "第 2 步：连接这台电脑", body: "填写服务器地址后，登录页会显示二维码。用手机 Monitor 扫一下即可登录并连接这台电脑；手机首次使用时也会自动填好服务器地址。", scene: .pair),
        OnboardingPage(title: "第 3 步：安装手机 App", body: "在 Android 手机上安装 Monitor，随时接收实况通知，远程回复与审批。", scene: .phone),
        OnboardingPage(title: "一切就绪", body: "填写服务器地址即可开始使用。之后可随时在「我的 → 帮助与反馈」重新打开本引导。", scene: .ready)
    ]
}

/// First-run guide with looping Canvas animations; honours Reduce Motion with a static frame.
@MainActor
struct OnboardingView: View {
    static let doneKey = "onboardingDoneV1"
    @AppStorage(OnboardingView.doneKey) private var done = false
    @Environment(\.dismiss) private var dismiss
    @State private var page = 0

    var body: some View {
        let current = OnboardingPage.all[page]
        VStack(spacing: 0) {
            HStack {
                Image(systemName: "waveform.path.ecg").foregroundStyle(Color.accentColor)
                Text("Monitor").fontWeight(.semibold)
                Spacer()
                if page < OnboardingPage.all.count - 1 {
                    Button(L("跳过")) { finish() }.buttonStyle(.plain).foregroundStyle(.secondary)
                }
            }
            .padding(.bottom, 8)

            OnboardingSceneView(scene: current.scene)
                .frame(height: 250)
                .id(current.scene)
                .transition(.opacity)

            Text(L(current.title))
                .font(.custom("MiSans-Regular", size: 24)).fontWeight(.semibold)
                .multilineTextAlignment(.center)
                .padding(.top, 10)
            Text(L(current.body))
                .font(.custom("MiSans-Regular", size: 14))
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .frame(maxWidth: 470)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.top, 8)

            Group {
                if current.scene == .server, let url = URL(string: FeedbackChannel.deploymentGuide) {
                    Link(L("查看部署指南"), destination: url)
                } else if current.scene == .phone, let url = URL(string: FeedbackChannel.releases) {
                    Link(L("打开下载页"), destination: url)
                }
            }
            .padding(.top, 12)

            Spacer(minLength: 12)

            HStack {
                if page == 0 {
                    Button(L("跳过")) { finish() }
                } else {
                    Button(L("上一步")) { withAnimation(.easeOut(duration: 0.25)) { page -= 1 } }
                }
                Spacer()
                HStack(spacing: 7) {
                    ForEach(0..<OnboardingPage.all.count, id: \.self) { i in
                        Capsule()
                            .fill(i == page ? Color.accentColor : Color.secondary.opacity(0.35))
                            .frame(width: i == page ? 20 : 7, height: 7)
                    }
                }
                Spacer()
                Button(L(page == OnboardingPage.all.count - 1 ? "开始使用" : page == 0 ? "开始了解" : "下一步")) {
                    if page < OnboardingPage.all.count - 1 {
                        withAnimation(.easeOut(duration: 0.25)) { page += 1 }
                    } else {
                        finish()
                    }
                }
                .keyboardShortcut(.defaultAction)
                .buttonStyle(.borderedProminent)
            }
        }
        .padding(28)
        .frame(width: 600, height: 620)
    }

    private func finish() {
        done = true
        dismiss()
    }
}

@MainActor
struct OnboardingSceneView: View {
    let scene: OnboardingScene
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 30.0, paused: reduceMotion)) { context in
            let t = reduceMotion ? 0.62 : context.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 3.6) / 3.6
            Canvas { ctx, size in
                OnboardingPainter(t: t, size: size).draw(scene, in: &ctx)
            }
        }
        .accessibilityHidden(true)
    }
}

private struct OnboardingPainter {
    let t: Double
    let size: CGSize
    let accent = Color.accentColor
    let ok = Color(red: 0.18, green: 0.62, blue: 0.42)
    let amber = Color(red: 0.86, green: 0.6, blue: 0.16)
    let cyan = Color(red: 0.12, green: 0.6, blue: 0.75)
    let tints = [Color(red: 0.2, green: 0.24, blue: 0.3), Color(red: 0.85, green: 0.47, blue: 0.34), Color(red: 0.36, green: 0.42, blue: 0.9)]

    static func clamp(_ v: Double) -> Double { max(0, min(1, v)) }
    func phase(_ a: Double, _ b: Double) -> Double { Self.clamp((t - a) / (b - a)) }
    static func ease(_ x: Double) -> Double { 1 - pow(1 - x, 3) }

    func draw(_ scene: OnboardingScene, in ctx: inout GraphicsContext) {
        let c = CGPoint(x: size.width / 2, y: size.height / 2)
        switch scene {
        case .welcome: welcome(&ctx, c)
        case .features: features(&ctx, c)
        case .server: server(&ctx, c)
        case .pair: pair(&ctx, c)
        case .phone: phoneInstall(&ctx, c)
        case .ready: ready(&ctx, c)
        }
    }

    func laptop(_ ctx: inout GraphicsContext, _ cx: Double, _ cy: Double, _ w: Double, _ tint: Color) {
        let h = w * 0.62
        let screen = CGRect(x: cx - w / 2, y: cy - h / 2, width: w, height: h)
        ctx.fill(Path(roundedRect: screen, cornerRadius: 7), with: .color(Color(nsColor: .windowBackgroundColor)))
        ctx.stroke(Path(roundedRect: screen, cornerRadius: 7), with: .color(.primary.opacity(0.6)), lineWidth: 2)
        ctx.fill(Path(roundedRect: screen.insetBy(dx: 5, dy: 5), cornerRadius: 4), with: .color(tint.opacity(0.16)))
        var base = Path()
        base.move(to: CGPoint(x: cx - w * 0.6, y: cy + h / 2 + 8))
        base.addLine(to: CGPoint(x: cx + w * 0.6, y: cy + h / 2 + 8))
        base.addLine(to: CGPoint(x: cx + w * 0.5, y: cy + h / 2 + 2))
        base.addLine(to: CGPoint(x: cx - w * 0.5, y: cy + h / 2 + 2))
        base.closeSubpath()
        ctx.fill(base, with: .color(.primary.opacity(0.6)))
    }

    @discardableResult
    func phone(_ ctx: inout GraphicsContext, _ cx: Double, _ cy: Double, _ h: Double) -> CGRect {
        let w = h * 0.52
        let frame = CGRect(x: cx - w / 2, y: cy - h / 2, width: w, height: h)
        ctx.fill(Path(roundedRect: frame, cornerRadius: 16), with: .color(Color(nsColor: .windowBackgroundColor)))
        ctx.stroke(Path(roundedRect: frame, cornerRadius: 16), with: .color(.primary), lineWidth: 2.4)
        ctx.fill(Path(roundedRect: CGRect(x: cx - 14, y: frame.minY + 7, width: 28, height: 4), cornerRadius: 2), with: .color(.primary.opacity(0.65)))
        return CGRect(x: frame.minX + 7, y: frame.minY + 16, width: w - 14, height: h - 26)
    }

    func check(_ ctx: inout GraphicsContext, _ cx: Double, _ cy: Double, _ r: Double, _ progress: Double, _ color: Color) {
        let rr = r * Self.ease(Self.clamp(progress * 1.6))
        ctx.fill(Path(ellipseIn: CGRect(x: cx - rr, y: cy - rr, width: rr * 2, height: rr * 2)), with: .color(color))
        guard progress > 0.25 else { return }
        let p = Self.clamp((progress - 0.25) / 0.6)
        let a = CGPoint(x: cx - r * 0.42, y: cy + r * 0.02), b = CGPoint(x: cx - r * 0.1, y: cy + r * 0.34), e = CGPoint(x: cx + r * 0.46, y: cy - r * 0.3)
        var path = Path()
        path.move(to: a)
        if p < 0.4 {
            let q = p / 0.4
            path.addLine(to: CGPoint(x: a.x + (b.x - a.x) * q, y: a.y + (b.y - a.y) * q))
        } else {
            let q = (p - 0.4) / 0.6
            path.addLine(to: b)
            path.addLine(to: CGPoint(x: b.x + (e.x - b.x) * q, y: b.y + (e.y - b.y) * q))
        }
        ctx.stroke(path, with: .color(.white), style: StrokeStyle(lineWidth: r * 0.22, lineCap: .round, lineJoin: .round))
    }

    func dot(_ ctx: inout GraphicsContext, _ p: CGPoint, _ r: Double, _ color: Color) {
        ctx.fill(Path(ellipseIn: CGRect(x: p.x - r, y: p.y - r, width: r * 2, height: r * 2)), with: .color(color))
    }

    func welcome(_ ctx: inout GraphicsContext, _ c: CGPoint) {
        let laptops = [CGPoint(x: c.x - 150, y: c.y - 30), CGPoint(x: c.x + 150, y: c.y - 30), CGPoint(x: c.x, y: c.y - 92)]
        let target = CGPoint(x: c.x, y: c.y + 10)
        for p in laptops {
            var line = Path(); line.move(to: p); line.addLine(to: target)
            ctx.stroke(line, with: .color(.secondary.opacity(0.45)), style: StrokeStyle(lineWidth: 1.6, dash: [3, 3]))
        }
        for i in 0..<3 { laptop(&ctx, laptops[i].x, laptops[i].y, i == 2 ? 64 : 80, tints[i]) }
        let screen = phone(&ctx, c.x, c.y + 34, 150)
        for i in 0..<3 {
            let local = (t + Double(i) / 3).truncatingRemainder(dividingBy: 1)
            let e = Self.ease(local)
            dot(&ctx, CGPoint(x: laptops[i].x + (target.x - laptops[i].x) * e, y: laptops[i].y + (target.y - laptops[i].y) * e), 4.5, tints[i])
            let card = CGRect(x: screen.minX + 4, y: screen.minY + 8 + Double(i) * 28, width: screen.width - 8, height: 22)
            let glow = local > 0.85 ? (local - 0.85) / 0.15 : 0
            ctx.fill(Path(roundedRect: card, cornerRadius: 6), with: .color(tints[i].opacity(0.14 + glow * 0.35)))
            dot(&ctx, CGPoint(x: card.minX + 10, y: card.midY), 4, tints[i])
            ctx.fill(Path(roundedRect: CGRect(x: card.minX + 20, y: card.midY - 2, width: card.width - 30, height: 4), cornerRadius: 2), with: .color(.primary.opacity(0.4)))
        }
    }

    func features(_ ctx: inout GraphicsContext, _ c: CGPoint) {
        let screen = phone(&ctx, c.x, c.y, 236)
        let user = Self.ease(phase(0.02, 0.14))
        if user > 0 {
            ctx.fill(Path(roundedRect: CGRect(x: screen.maxX - 78, y: screen.minY + 12 + (1 - user) * 10, width: 72, height: 24), cornerRadius: 10), with: .color(accent.opacity(0.9 * user)))
        }
        let assistant = Self.ease(phase(0.18, 0.32))
        if assistant > 0 {
            let r = CGRect(x: screen.minX + 6, y: screen.minY + 44, width: screen.width - 36, height: 38)
            ctx.fill(Path(roundedRect: r, cornerRadius: 10), with: .color(.secondary.opacity(0.18 * assistant)))
            for i in 0..<2 {
                ctx.fill(Path(roundedRect: CGRect(x: r.minX + 10, y: r.minY + 10 + Double(i) * 12, width: r.width - 24 - Double(i) * 20, height: 4), cornerRadius: 2), with: .color(.primary.opacity(0.4 * assistant)))
            }
        }
        let tool = Self.ease(phase(0.34, 0.46))
        if tool > 0 {
            let r = CGRect(x: screen.minX + 6, y: screen.minY + 90, width: screen.width - 12, height: 30)
            ctx.fill(Path(roundedRect: r, cornerRadius: 8), with: .color(cyan.opacity(0.16 * tool)))
            ctx.fill(Path(roundedRect: CGRect(x: r.minX + 8, y: r.maxY - 9, width: max(0.1, (r.width - 16) * phase(0.4, 0.7)), height: 4), cornerRadius: 2), with: .color(cyan))
            ctx.draw(Text(">_ npm test").font(.system(size: 9, design: .monospaced)).foregroundColor(cyan), at: CGPoint(x: r.minX + 36, y: r.minY + 9))
        }
        let drop = Self.ease(phase(0.55, 0.68))
        if drop > 0 {
            let r = CGRect(x: screen.minX - 6, y: screen.minY - 26 + drop * 40, width: screen.width + 12, height: 40)
            ctx.fill(Path(roundedRect: r, cornerRadius: 14), with: .color(Color(nsColor: .windowBackgroundColor)))
            ctx.stroke(Path(roundedRect: r, cornerRadius: 14), with: .color(amber), lineWidth: 1.6)
            dot(&ctx, CGPoint(x: r.minX + 16, y: r.midY), 5, amber)
            let approved = t > 0.8
            let pill = CGRect(x: r.maxX - 46, y: r.midY - 9, width: 36, height: 18)
            ctx.fill(Path(roundedRect: pill, cornerRadius: 9), with: .color(approved ? ok : ok.opacity(0.3)))
            if approved { check(&ctx, pill.midX, pill.midY, 7, phase(0.8, 0.92), ok) }
            ctx.fill(Path(roundedRect: CGRect(x: r.minX + 28, y: r.midY - 2, width: r.width - 84, height: 4), cornerRadius: 2), with: .color(.primary.opacity(0.45)))
        }
    }

    func server(_ ctx: inout GraphicsContext, _ c: CGPoint) {
        let left = c.x - 150, right = c.x + 150
        for (a, b) in [(left + 42, c.x - 40), (c.x + 40, right - 26)] {
            var line = Path(); line.move(to: CGPoint(x: a, y: c.y)); line.addLine(to: CGPoint(x: b, y: c.y))
            ctx.stroke(line, with: .color(accent.opacity(0.6)), style: StrokeStyle(lineWidth: 1.8, dash: [5, 5], dashPhase: -t * 40))
        }
        laptop(&ctx, left, c.y - 6, 80, tints[0])
        phone(&ctx, right, c.y, 100)
        let box = CGRect(x: c.x - 38, y: c.y - 56, width: 76, height: 112)
        ctx.fill(Path(roundedRect: box, cornerRadius: 10), with: .color(Color(nsColor: .windowBackgroundColor)))
        ctx.stroke(Path(roundedRect: box, cornerRadius: 10), with: .color(.primary), lineWidth: 2.2)
        for i in 0..<3 {
            let slot = CGRect(x: box.minX + 8, y: box.minY + 12 + Double(i) * 32, width: box.width - 16, height: 22)
            ctx.fill(Path(roundedRect: slot, cornerRadius: 5), with: .color(.secondary.opacity(0.18)))
            let on = (Int(t * 12) + i) % 3 != 0
            dot(&ctx, CGPoint(x: slot.maxX - 9, y: slot.midY), 3.5, on ? ok : ok.opacity(0.25))
        }
        let pulse = (t * 2).truncatingRemainder(dividingBy: 1)
        dot(&ctx, CGPoint(x: left + 42 + (c.x - 40 - left - 42) * pulse, y: c.y), 4, accent)
        dot(&ctx, CGPoint(x: right - 26 - (right - 26 - c.x - 40) * pulse, y: c.y), 4, accent)
        let badge = CGRect(x: c.x - 30, y: box.minY - 30, width: 60, height: 22)
        ctx.fill(Path(roundedRect: badge, cornerRadius: 11), with: .color(ok))
        ctx.draw(Text("HTTPS").font(.system(size: 11, weight: .semibold)).foregroundColor(.white), at: CGPoint(x: badge.midX, y: badge.midY))
    }

    func qr(_ ctx: inout GraphicsContext, _ area: CGRect) {
        let cells = 9
        let cell = min(area.width, area.height) / Double(cells)
        let bits = [0x1F3, 0x105, 0x175, 0x0B5, 0x14A, 0x1A9, 0x076, 0x0C3, 0x1D5]
        for y in 0..<cells {
            for x in 0..<cells {
                let finder = (x < 3 && y < 3) || (x > 5 && y < 3) || (x < 3 && y > 5)
                let on = finder ? !(x % 6 == 1 && y % 6 == 1) : ((bits[y] >> x) & 1) == 1
                if on { ctx.fill(Path(CGRect(x: area.minX + Double(x) * cell, y: area.minY + Double(y) * cell, width: cell * 0.88, height: cell * 0.88)), with: .color(Color(red: 0.11, green: 0.14, blue: 0.19))) }
            }
        }
    }

    func pair(_ ctx: inout GraphicsContext, _ c: CGPoint) {
        let lx = c.x - 80
        laptop(&ctx, lx, c.y - 10, 170, accent)
        let area = CGRect(x: lx - 32, y: c.y - 50, width: 64, height: 64)
        ctx.fill(Path(roundedRect: area.insetBy(dx: -4, dy: -4), cornerRadius: 4), with: .color(.white))
        qr(&ctx, area)
        let px = c.x + 170 - Self.ease(phase(0.02, 0.32)) * 64
        let screen = phone(&ctx, px, c.y + 8, 170)
        if t <= 0.72 {
            let f = CGRect(x: screen.minX + 8, y: screen.minY + 26, width: screen.width - 16, height: screen.width - 16)
            var corners = Path()
            let s = 14.0
            for (p, dx, dy) in [(CGPoint(x: f.minX, y: f.minY), s, s), (CGPoint(x: f.maxX, y: f.minY), -s, s), (CGPoint(x: f.minX, y: f.maxY), s, -s), (CGPoint(x: f.maxX, y: f.maxY), -s, -s)] {
                corners.move(to: CGPoint(x: p.x + dx, y: p.y)); corners.addLine(to: p); corners.addLine(to: CGPoint(x: p.x, y: p.y + dy))
            }
            ctx.stroke(corners, with: .color(accent), style: StrokeStyle(lineWidth: 2.4, lineCap: .round))
            let scan = phase(0.34, 0.7)
            if scan > 0 {
                let sweep = scan < 0.5 ? scan * 2 : (1 - scan) * 2
                let y = f.minY + 4 + (f.height - 8) * sweep
                var line = Path(); line.move(to: CGPoint(x: f.minX + 4, y: y)); line.addLine(to: CGPoint(x: f.maxX - 4, y: y))
                ctx.stroke(line, with: .color(ok), lineWidth: 2)
            }
        } else {
            let p = phase(0.72, 0.9)
            let linkStart: CGFloat = lx + 86
            let linkSpan: CGFloat = px - 46 - linkStart
            let linkEnd: CGFloat = linkStart + linkSpan * CGFloat(Self.ease(p))
            var link = Path(); link.move(to: CGPoint(x: linkStart, y: c.y - 10)); link.addLine(to: CGPoint(x: linkEnd, y: c.y - 10))
            ctx.stroke(link, with: .color(ok), lineWidth: 2.4)
            let ring = 20 + p * 26
            ctx.fill(Path(ellipseIn: CGRect(x: px - ring, y: screen.minY + 56 - ring, width: ring * 2, height: ring * 2)), with: .color(ok.opacity(0.28 * (1 - p))))
            check(&ctx, px, screen.minY + 56, 20, p, ok)
        }
    }

    func phoneInstall(_ ctx: inout GraphicsContext, _ c: CGPoint) {
        let screen = phone(&ctx, c.x, c.y - 10, 190)
        let progress = Self.ease(phase(0.05, 0.7))
        let done = t > 0.72
        let mid = CGPoint(x: screen.midX, y: screen.minY + 60)
        if !done {
            let bob = sin(t * .pi * 4) * 4
            var arrow = Path()
            arrow.move(to: CGPoint(x: mid.x, y: mid.y - 22 + bob)); arrow.addLine(to: CGPoint(x: mid.x, y: mid.y + 10 + bob))
            arrow.move(to: CGPoint(x: mid.x - 12, y: mid.y - 2 + bob)); arrow.addLine(to: CGPoint(x: mid.x, y: mid.y + 10 + bob)); arrow.addLine(to: CGPoint(x: mid.x + 12, y: mid.y - 2 + bob))
            ctx.stroke(arrow, with: .color(accent), style: StrokeStyle(lineWidth: 4, lineCap: .round, lineJoin: .round))
        } else {
            check(&ctx, mid.x, mid.y, 20, phase(0.72, 0.88), ok)
        }
        let track = CGRect(x: screen.minX + 12, y: screen.minY + 104, width: screen.width - 24, height: 6)
        ctx.fill(Path(roundedRect: track, cornerRadius: 3), with: .color(.secondary.opacity(0.28)))
        ctx.fill(Path(roundedRect: CGRect(x: track.minX, y: track.minY, width: max(0.1, track.width * progress), height: track.height), cornerRadius: 3), with: .color(done ? ok : accent))
        let firstActive = Int(t * 2) % 2 == 0
        for (i, label) in ["Android", "Google Play"].enumerated() {
            let x = c.x + (i == 0 ? -64 : 64)
            let chip = CGRect(x: x - 52, y: c.y + 96, width: 104, height: 26)
            let active = (i == 0) == firstActive
            ctx.fill(Path(roundedRect: chip, cornerRadius: 13), with: .color(active ? accent.opacity(0.18) : .secondary.opacity(0.14)))
            ctx.draw(Text(label).font(.system(size: 12, weight: .medium)).foregroundColor(active ? accent : .secondary), at: CGPoint(x: chip.midX, y: chip.midY))
        }
    }

    func ready(_ ctx: inout GraphicsContext, _ c: CGPoint) {
        ctx.stroke(Path(ellipseIn: CGRect(x: c.x - 100, y: c.y - 55, width: 200, height: 110)), with: .color(.secondary.opacity(0.3)), lineWidth: 1.4)
        for i in 0..<3 {
            let angle = (t + Double(i) / 3) * .pi * 2
            dot(&ctx, CGPoint(x: c.x + cos(angle) * 100, y: c.y + sin(angle) * 55), 8, tints[i])
        }
        check(&ctx, c.x, c.y, 46, phase(0, 0.35), accent)
    }
}

/// Account-page card: replay the guide, open GitHub issues prefilled with anonymous diagnostics, copy diagnostics.
@MainActor
struct HelpFeedbackCard: View {
    let connected: Bool
    @Binding var showingOnboarding: Bool
    @State private var copied = false

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(L("帮助与反馈")).font(.custom("MiSans-Regular", size: 18)).fontWeight(.medium)
            Text(L("遇到问题或有新想法？提交时会自动附带应用版本与系统信息，不包含服务器地址、账号或任务内容。"))
                .font(.custom("MiSans-Regular", size: 13)).foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
            HStack(spacing: 10) {
                Button(L("新手引导"), systemImage: "questionmark.circle") { showingOnboarding = true }
                Button(L("报告问题"), systemImage: "ladybug") { open(FeedbackChannel.issueURL(kind: "bug", diagnostics: diag)) }
                Button(L("功能建议"), systemImage: "lightbulb") { open(FeedbackChannel.issueURL(kind: "feature", diagnostics: diag)) }
                if FeedbackChannel.emailAvailable {
                    Button(L("邮件反馈"), systemImage: "envelope") { open(FeedbackChannel.mailtoURL(diagnostics: diag)) }
                }
            }
            HStack(spacing: 10) {
                Button(L(copied ? "已复制" : "复制诊断信息"), systemImage: "doc.on.doc") {
                    NSPasteboard.general.clearContents()
                    NSPasteboard.general.setString(diag, forType: .string)
                    copied = true
                }
                Button(L("下载手机 App"), systemImage: "iphone.and.arrow.forward") { open(URL(string: FeedbackChannel.releases)) }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var diag: String { FeedbackChannel.currentDiagnostics(connected: connected) }
    private func open(_ url: URL?) { if let url { NSWorkspace.shared.open(url) } }
}
