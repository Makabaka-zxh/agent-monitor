import AppKit
import SwiftUI
import UniformTypeIdentifiers

private enum MonitorPage: String, CaseIterable, Identifiable {
    case tasks, devices, usage, account
    var id: String { rawValue }
    var title: String { switch self { case .tasks: L("任务"); case .devices: L("电脑"); case .usage: L("用量"); case .account: L("我的") } }
    var symbol: String { switch self { case .tasks: "square.stack.3d.up"; case .devices: "desktopcomputer"; case .usage: "chart.bar.xaxis"; case .account: "person.crop.circle" } }
}
struct GlassCard<Content: View>: View {
    let content: Content
    init(@ViewBuilder content: () -> Content) {
        self.content = content()
    }
    var body: some View {
        content.padding(18).frame(maxWidth: .infinity, alignment: .leading)
            .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            .overlay { RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(.quaternary, lineWidth: 0.7) }
    }
}

struct FlowWrapLayout: Layout {
    var hSpacing: CGFloat = 7
    var vSpacing: CGFloat = 6

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let maxW = proposal.width ?? .infinity
        var x: CGFloat = 0
        var y: CGFloat = 0
        var rowH: CGFloat = 0
        var usedW: CGFloat = 0
        for sub in subviews {
            let sz = sub.sizeThatFits(.unspecified)
            if x > 0 && x + sz.width > maxW {
                usedW = max(usedW, x - hSpacing)
                x = 0
                y += rowH + vSpacing
                rowH = 0
            }
            x += sz.width + hSpacing
            rowH = max(rowH, sz.height)
        }
        if x > 0 { usedW = max(usedW, x - hSpacing) }
        return CGSize(width: proposal.width ?? usedW, height: y + rowH)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var x = bounds.minX
        var y = bounds.minY
        var rowH: CGFloat = 0
        for sub in subviews {
            let sz = sub.sizeThatFits(.unspecified)
            if x > bounds.minX && x + sz.width > bounds.maxX {
                x = bounds.minX
                y += rowH + vSpacing
                rowH = 0
            }
            sub.place(at: CGPoint(x: x, y: y), proposal: ProposedViewSize(sz))
            x += sz.width + hSpacing
            rowH = max(rowH, sz.height)
        }
    }
}
struct BrandIcon: View {
    let tool: String
    var size: CGFloat = 32
    var body: some View {
        Group {
            if let image = MonitorResources.image(tool == "claude" ? "Claude" : tool == "codex" ? "Codex" : tool == "antigravity" ? "Antigravity" : "AppIcon") { Image(nsImage: image).resizable().scaledToFit() }
            else { Image(systemName: "terminal").resizable().scaledToFit() }
        }.frame(width: size, height: size).accessibilityLabel(MonitorTask.brand(for: tool))
    }
}
private struct StatusBadge: View {
    let task: MonitorTask
    let fresh: Bool
    var tint: Color {
        guard fresh && task.stale != true else { return .secondary }
        switch task.effectiveStatus { case "running": return .green; case "waiting", "error": return .orange; default: return .secondary }
    }
    var body: some View {
        HStack(spacing: 6) { Circle().fill(tint).frame(width: 6, height: 6); Text(fresh && task.stale != true ? task.statusTitle : L("状态待更新")) }
            .font(.custom("MiSans-Regular", size: 12)).foregroundStyle(tint)
    }
}

@MainActor
struct RootView: View {
    @EnvironmentObject private var store: MonitorStore
    @Environment(\.openWindow) private var openWindow
    @AppStorage(MonitorI18n.prefsKey) private var appLanguage = "system"
    @State private var page: MonitorPage? = .tasks
    @State private var taskSelection: String?
    @State private var search = ""
    @State private var showingHelp = false
    @State private var showingNewTask = false
    @State private var newTaskPreferredDevice: String? = nil
    @State private var newTaskPreferredProject: String? = nil
    @State private var handoffPayload: TaskHandoffPayload? = nil
    private var filteredTasks: [MonitorTask] {
        store.visibleTasks.filter { search.isEmpty || ($0.title + " " + ($0.project ?? "") + " " + ($0.deviceName ?? "")).localizedCaseInsensitiveContains(search) }
    }
    var body: some View {
        Group {
            if store.connected { workspace } else { LoginView() }
        }
        .id(appLanguage)
        .onChange(of: appLanguage) { _, _ in MonitorI18n.clearCache() }
        .alert("Monitor", isPresented: Binding(get: { store.notice != nil }, set: { if !$0 { store.notice = nil } })) { Button(L("知道了"), role: .cancel) { store.notice = nil } } message: { Text(L(store.notice ?? "")) }
        .onAppear {
            store.openMainWindow = { openWindow(id: "main") }
            if store.usageNavigationRequest != nil { page = .usage }
            AcceptanceProbe.shared.rootDisplayed((page ?? .tasks).rawValue)
        }
        .onChange(of: page) { _, value in AcceptanceProbe.shared.rootDisplayed((value ?? .tasks).rawValue) }
        .onReceive(NotificationCenter.default.publisher(for: AcceptanceProbe.navigation)) { event in
            guard AcceptanceProbe.shared.active, let target = event.object as? String else { return }
            if target == "tasks" { page = .tasks }
            if target == "usage" { page = .usage }
        }
        .onChange(of: store.usageNavigationRequest) { _, request in
            if request != nil { page = .usage }
        }
    }
    private var workspace: some View {
        NavigationSplitView {
            List(MonitorPage.allCases, selection: $page) { item in Label(item.title, systemImage: item.symbol).tag(item).padding(.vertical, 5) }
                .listStyle(.sidebar)
                .navigationTitle("Monitor")
                .navigationSplitViewColumnWidth(min: 155, ideal: 175, max: 220)
                .safeAreaInset(edge: .top) {
                    HStack(spacing: 10) {
                        if let image = MonitorResources.image("AppIcon") { Image(nsImage: image).resizable().scaledToFit().frame(width: 44, height: 44) }
                        Text("Monitor").font(.custom("MiSans-Regular", size: 15)).fontWeight(.semibold)
                        Spacer()
                    }.padding(.horizontal, 14).padding(.bottom, 8).accessibilityElement(children: .combine)
                }
                .safeAreaInset(edge: .bottom) {
                    HStack(spacing: 8) { Circle().fill(store.fresh ? Color.green : Color.secondary).frame(width: 6, height: 6); Text(store.fresh ? L("\(store.onlineCount) 台在线") : L("连接待更新")).foregroundStyle(.secondary); Spacer() }
                        .font(.custom("MiSans-Regular", size: 12)).padding(18)
                }
        } detail: {
            switch page ?? .tasks {
            case .tasks:
                HSplitView {
                    taskList.frame(minWidth: 310, idealWidth: 360, maxWidth: 440)
                    Group {
                        if let id = taskSelection, let task = store.task(id) {
                            TaskDetailView(
                                task: task,
                                store: store,
                                onViewComputer: { page = .devices },
                                onStartHandoff: { payload in handoffPayload = payload }
                            ).id(store.tokenFingerprint + id)
                        } else {
                            ContentUnavailableView {
                                Label(L("选择一个任务"), systemImage: "square.stack.3d.up")
                            } description: {
                                Text(L("查看最终结果、继续回复，或选择电脑与项目目录直接远程发起新任务"))
                            } actions: {
                                Button(L("新建远程任务")) {
                                    newTaskPreferredDevice = nil
                                    newTaskPreferredProject = nil
                                    showingNewTask = true
                                }
                                .buttonStyle(.borderedProminent)
                            }
                        }
                    }.frame(minWidth: 390, maxWidth: .infinity, maxHeight: .infinity)
                }
            case .devices: ComputersView(onStartNewTask: { deviceId in
                newTaskPreferredDevice = deviceId
                newTaskPreferredProject = nil
                showingNewTask = true
            }).frame(maxWidth: .infinity, maxHeight: .infinity)
            case .usage: UsageView(store: store).id(store.tokenFingerprint).frame(maxWidth: .infinity, maxHeight: .infinity)
            case .account: AccountView(onUsage: { page = .usage }).frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .navigationSplitViewStyle(.balanced)
        .toolbar {
            ToolbarItemGroup {
                if page != .usage {
                Button {
                    newTaskPreferredDevice = nil
                    newTaskPreferredProject = nil
                    showingNewTask = true
                } label: { Image(systemName: "plus") }.help("新建远程任务")
                if store.refreshing { ProgressView().controlSize(.small) }
                Button { Task { await store.refresh() } } label: { Image(systemName: "arrow.clockwise") }.help("刷新").disabled(store.refreshing)
                Button { showingHelp = true } label: { Image(systemName: "info.circle") }.help("关于连接")
                }
            }
        }
        .sheet(isPresented: $showingNewTask) {
            NewTaskSheet(
                store: store,
                preferredDeviceId: newTaskPreferredDevice,
                preferredProjectId: newTaskPreferredProject
            ) { createdId in
                page = .tasks
                store.scope = .active
                taskSelection = createdId
            }
        }
        .sheet(item: $handoffPayload) { payload in
            NewTaskSheet(
                store: store,
                preferredDeviceId: payload.deviceId,
                preferredProjectId: payload.projectId,
                handoff: payload
            ) { createdId in
                page = .tasks
                store.scope = .active
                taskSelection = createdId
            }
        }
        .sheet(isPresented: $showingHelp) {
            VStack(alignment: .leading, spacing: 20) {
                Text("保持连接").font(.custom("MiSans-Regular", size: 24)).fontWeight(.semibold)
                Text("电脑连接后会同步任务状态。最终结果与回复沿用账号已授予的权限。")
                Text("离线时保留上次记录，恢复连接后自动更新。").foregroundStyle(.secondary)
                Button("知道了") { showingHelp = false }.buttonStyle(.borderedProminent).controlSize(.large).frame(maxWidth: .infinity, alignment: .trailing)
            }.padding(30).frame(width: 400)
        }
    }
    @ViewBuilder
    private func taskRowView(_ task: MonitorTask, showProject: Bool) -> some View {
        let pendingReq = (store.fresh && task.effectiveStatus == "waiting") ? store.activePendingRequest(for: task.id) : nil
        let sendingQuick = store.quickDecisionSendingIds.contains(task.id)
        VStack(alignment: .leading, spacing: 6) {
            HStack(alignment: .top, spacing: 10) {
                BrandIcon(tool: task.tool, size: 26)
                VStack(alignment: .leading, spacing: 4) {
                    Text(task.title).fontWeight(.medium).lineLimit(2)
                    HStack(spacing: 6) {
                        StatusBadge(task: task, fresh: store.fresh)
                        let projSuffix = (showProject && (task.project?.isEmpty == false))
                            ? "· \(ProjectGroupPolicy.shortProjectLabel(task.project))"
                            : ""
                        Text("· " + (task.deviceName ?? "电脑") + (projSuffix.isEmpty ? "" : " \(projSuffix)"))
                            .font(.custom("MiSans-Regular", size: 11.5))
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }
                Spacer(minLength: 0)
            }
            if let req = pendingReq, req.kind == "approval", req.state == "pending" {
                let rawOp = (req.operation ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                let requiresFullReview = rawOp.isEmpty || rawOp.contains("\n") || rawOp.contains("\r") || rawOp.count > 64
                if !rawOp.isEmpty {
                    Text(rawOp)
                        .font(.system(size: 11, design: .monospaced))
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                        .padding(.leading, 36)
                }
                HStack(spacing: 8) {
                    Button(sendingQuick ? "处理中…" : (requiresFullReview ? "查看并批准…" : "允许一次")) {
                        if requiresFullReview {
                            taskSelection = task.id
                        } else {
                            Task { await store.submitQuickApproval(task: task, request: req, allowOnce: true) }
                        }
                    }
                    .buttonStyle(.borderedProminent)
                    .controlSize(.small)
                    .disabled(sendingQuick)
                    .help(req.operation ?? req.title)

                    Button("拒绝") {
                        Task { await store.submitQuickApproval(task: task, request: req, allowOnce: false) }
                    }
                    .buttonStyle(.bordered)
                    .controlSize(.small)
                    .disabled(sendingQuick)
                }
                .padding(.leading, 36)
            }
        }
        .padding(.vertical, 5)
        .tag(task.id)
        .contextMenu {
            if task.supportsReply {
                Button("跨工具接力转交…") {
                    Task {
                        let outcome = await store.fetchHandoff(taskId: task.id)
                        if let payload = outcome.payload { handoffPayload = payload }
                        else if let err = outcome.error { store.notice = err }
                    }
                }
            }
            Button(task.archived ? "取消归档" : "归档") { Task { await store.archive(task) } }
                .disabled(store.mutating)
        }
    }

    private var taskList: some View {
        VStack(spacing: 0) {
            VStack(spacing: 8) {
                Picker("工具", selection: $store.tool) {
                    ForEach(ToolFilter.allCases) { Text($0.shortTitle).tag($0) }
                }
                .pickerStyle(.segmented)
                .labelsHidden()
                .controlSize(.small)

                HStack(spacing: 8) {
                    Picker("任务范围", selection: $store.scope) {
                        ForEach(TaskScope.allCases) { Text($0.shortTitle).tag($0) }
                    }
                    .pickerStyle(.segmented)
                    .labelsHidden()
                    .controlSize(.small)

                    let byProject = store.viewMode == .projects
                    Button {
                        store.viewMode = byProject ? .list : .projects
                    } label: {
                        HStack(spacing: 4) {
                            Image(systemName: byProject ? "folder.fill" : "folder")
                                .font(.system(size: 10.5, weight: .semibold))
                            Text(L("按项目"))
                                .font(.custom("MiSans-Regular", size: 11.5))
                        }
                        .foregroundStyle(byProject ? Color.accentColor : Color.secondary)
                        .padding(.horizontal, 9)
                        .padding(.vertical, 4)
                        .background(
                            byProject ? Color.accentColor.opacity(0.13) : Color.primary.opacity(0.05),
                            in: RoundedRectangle(cornerRadius: 6, style: .continuous)
                        )
                    }
                    .buttonStyle(.plain)
                    .fixedSize(horizontal: true, vertical: false)
                    .help("切换按项目分组视图")
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 10)
            if !store.connectionMessage.isEmpty {
                Button { Task { await store.refresh() } } label: { Label(store.connectionMessage, systemImage: "wifi.exclamationmark").font(.custom("MiSans-Regular", size: 12)).frame(maxWidth: .infinity) }
                    .buttonStyle(.plain).padding(.bottom, 12).disabled(store.refreshing)
            }
            List(selection: $taskSelection) {
                if store.viewMode == .projects {
                    let groups = ProjectGroupPolicy.buildGroups(tasks: filteredTasks, devices: store.devices, fresh: store.fresh)
                    ForEach(groups) { group in
                        Section {
                            ForEach(group.tasks) { task in
                                taskRowView(task, showProject: false)
                            }
                        } header: {
                            projectSectionHeader(group)
                        }
                    }
                } else {
                    ForEach(filteredTasks) { task in
                        taskRowView(task, showProject: true)
                    }
                }
            }
            .listStyle(.inset)
            .overlay { if filteredTasks.isEmpty { ContentUnavailableView(L(search.isEmpty ? "这里很清爽" : "没有找到任务"), systemImage: "tray", description: Text(L(search.isEmpty ? "切换任务范围，查看其他工作" : "试试其他关键词"))) } }
        }
        .searchable(text: $search, placement: .toolbar, prompt: L("搜索任务"))
        .navigationTitle(L("工作台"))
    }

    private func projectSectionHeader(_ group: ProjectGroupItem) -> some View {
        HStack(spacing: 6) {
            Text(group.projectName)
                .font(.custom("MiSans-Regular", size: 13))
                .fontWeight(.semibold)
                .foregroundStyle(.primary)
                .lineLimit(1)
                .truncationMode(.middle)
            Text("· \(group.deviceName)")
                .font(.custom("MiSans-Regular", size: 11.5))
                .foregroundStyle(.secondary)
                .lineLimit(1)
            if group.waitingCount > 0 {
                Text("待处理 \(group.waitingCount)")
                    .font(.custom("MiSans-Regular", size: 11))
                    .foregroundStyle(.orange)
                    .lineLimit(1)
                    .fixedSize(horizontal: true, vertical: false)
            }
            Spacer(minLength: 4)
            if let firstPreview = group.previewItems.first, let openURL = firstPreview.openURL {
                Button {
                    _ = store.openDevPreview(openURL, allowLoopback: firstPreview.localMachine)
                } label: {
                    Text(verbatim: ":\(firstPreview.port)")
                }
                .buttonStyle(.plain)
                .font(.system(size: 11, weight: .semibold, design: .monospaced))
                .foregroundStyle(Color.accentColor)
                .fixedSize(horizontal: true, vertical: false)
            }
            if group.deviceOnline && !group.projectId.isEmpty {
                Button {
                    newTaskPreferredDevice = group.deviceId
                    newTaskPreferredProject = group.projectId
                    showingNewTask = true
                } label: {
                    Image(systemName: "plus.circle")
                        .font(.system(size: 12))
                        .foregroundStyle(Color.accentColor)
                }
                .buttonStyle(.plain)
                .fixedSize(horizontal: true, vertical: false)
                .help("在 \(group.projectName) 新建远程任务")
            }
        }
    }
}

@MainActor
private struct LoginView: View {
    @EnvironmentObject var store: MonitorStore
    @AppStorage(MonitorI18n.prefsKey) private var appLanguage = "system"
    @State private var serverDraft = ""
    @State private var editingServer = false
    @State private var copiedLink = false
    @AppStorage(OnboardingView.doneKey) private var onboardingDone = false
    @State private var showingOnboarding = false

    private var envLocked: Bool { ServerOrigin.isEnvironmentControlled }
    private var showingEditor: Bool { !envLocked && !store.pendingLogin && (store.origin.isEmpty || editingServer) }
    private var canSubmitLogin: Bool {
        guard !store.loginBusy else { return false }
        if store.pendingLogin { return !store.origin.isEmpty }
        if envLocked { return !store.origin.isEmpty }
        if showingEditor {
            return ServerOrigin.normalize(serverDraft.trimmingCharacters(in: .whitespacesAndNewlines)) != nil
        }
        return !store.origin.isEmpty
    }

    var body: some View {
        ZStack {
            LinearGradient(colors: [Color.accentColor.opacity(0.06), Color.clear, Color.purple.opacity(0.05)], startPoint: .topLeading, endPoint: .bottomTrailing)
            VStack(spacing: 18) {
                if let image = MonitorResources.image("AppIcon") {
                    Image(nsImage: image).resizable().scaledToFit().frame(width: 72, height: 72)
                }
                Text(L("工作，尽在眼前")).font(.custom("MiSans-Regular", size: 30)).fontWeight(.semibold)
                Text(L(envLocked && store.origin.isEmpty
                     ? "环境变量 MONITOR_SERVER_URL 无效，请改为有效的 HTTPS 根地址后重启 Monitor。"
                     : store.pendingLogin
                     ? "请在打开的浏览器页面确认本次连接，确认后自动进入工作台"
                     : !store.origin.isEmpty && !showingEditor
                     ? (store.qrLogin?.includeCollector == true
                        ? "打开手机 Monitor 点右上角「扫一扫」，一键登录并连接这台 Mac"
                        : "打开手机 Monitor 点右上角「扫一扫」，确认登录桌面端")
                     : "查看每台电脑上的 Claude Code、Codex 与 Antigravity"))
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .frame(maxWidth: 460)

                if showingEditor {
                    VStack(alignment: .leading, spacing: 8) {
                        Text(L("自建服务器 HTTPS 地址"))
                            .font(.custom("MiSans-Regular", size: 13))
                            .foregroundStyle(.secondary)
                        TextField("https://monitor.example.com", text: $serverDraft)
                            .textFieldStyle(.roundedBorder)
                            .controlSize(.large)
                            .frame(width: 340)
                            .disabled(store.loginBusy || store.qrBusy)
                            .onSubmit {
                                guard canSubmitLogin else { return }
                                Task {
                                    await store.startQRLogin(serverInput: serverDraft)
                                    if !store.origin.isEmpty { editingServer = false }
                                }
                            }
                        if !store.origin.isEmpty && editingServer {
                            HStack {
                                Button("取消修改") {
                                    serverDraft = store.origin
                                    editingServer = false
                                    if store.qrLogin == nil { Task { await store.startQRLogin() } }
                                }
                                .buttonStyle(.plain)
                                .font(.custom("MiSans-Regular", size: 12))
                                .foregroundStyle(.secondary)
                                Spacer()
                                Button("仅保存地址") {
                                    if store.saveServerOrigin(serverDraft) {
                                        editingServer = false
                                        Task { await store.startQRLogin() }
                                    }
                                }
                                .buttonStyle(.plain)
                                .font(.custom("MiSans-Regular", size: 12))
                                .foregroundStyle(Color.accentColor)
                            }
                            .frame(width: 340)
                        }
                    }
                    HStack(spacing: 14) {
                        Button {
                            Task {
                                await store.startQRLogin(serverInput: serverDraft)
                                if !store.origin.isEmpty { editingServer = false }
                            }
                        } label: {
                            HStack(spacing: 8) {
                                if store.qrBusy { ProgressView().controlSize(.small) }
                                Text(L("扫码登录"))
                            }
                            .frame(width: 150)
                        }
                        .buttonStyle(.borderedProminent)
                        .controlSize(.large)
                        .disabled(!canSubmitLogin || store.qrBusy)

                        Button(L("浏览器登录")) {
                            Task {
                                await store.beginLogin(serverInput: serverDraft)
                                if !store.origin.isEmpty { editingServer = false }
                            }
                        }
                        .controlSize(.large)
                        .disabled(!canSubmitLogin || store.qrBusy)
                    }
                } else if !store.origin.isEmpty {
                    HStack(spacing: 8) {
                        Image(systemName: "lock.shield")
                            .font(.system(size: 12))
                            .foregroundStyle(.secondary)
                        Text(store.origin)
                            .font(.custom("MiSans-Regular", size: 13))
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                        if !envLocked && !store.pendingLogin {
                            Button("更改") {
                                serverDraft = store.origin
                                store.clearQRLogin()
                                editingServer = true
                            }
                            .buttonStyle(.plain)
                            .font(.custom("MiSans-Regular", size: 13))
                            .foregroundStyle(Color.accentColor)
                            .disabled(store.loginBusy || store.qrBusy)
                        }
                    }

                    if store.pendingLogin {
                        Button {
                            Task { await store.beginLogin() }
                        } label: {
                            HStack(spacing: 8) {
                                if store.loginBusy { ProgressView().controlSize(.small) }
                                Text("重新打开浏览器确认")
                            }
                            .frame(width: 210)
                        }
                        .buttonStyle(.borderedProminent)
                        .controlSize(.large)
                        .disabled(!canSubmitLogin)

                        HStack(spacing: 18) {
                            Button(copiedLink ? "已复制确认链接" : "复制确认链接") {
                                store.copyVerificationURL()
                                copiedLink = true
                            }
                            .buttonStyle(.plain)
                            .foregroundStyle(Color.accentColor)
                            Button("改用手机扫码") {
                                copiedLink = false
                                store.cancelLogin()
                                Task { await store.startQRLogin() }
                            }
                            .buttonStyle(.plain)
                            .foregroundStyle(.secondary)
                            .disabled(store.loginBusy)
                        }
                        .font(.custom("MiSans-Regular", size: 13))
                    } else {
                        if let qr = store.qrLogin {
                            QRCodeCardView(payload: qr.verificationURL, size: 188)
                        } else if store.qrBusy {
                            ZStack {
                                RoundedRectangle(cornerRadius: 18, style: .continuous)
                                    .fill(.regularMaterial)
                                VStack(spacing: 10) {
                                    ProgressView()
                                    Text("正在生成二维码…")
                                        .font(.custom("MiSans-Regular", size: 12))
                                        .foregroundStyle(.secondary)
                                }
                            }
                            .frame(width: 188, height: 188)
                        } else if !store.qrError.isEmpty {
                            Text(store.qrError)
                                .font(.custom("MiSans-Regular", size: 13))
                                .foregroundStyle(.orange)
                                .multilineTextAlignment(.center)
                                .frame(maxWidth: 360)
                        }

                        HStack(spacing: 18) {
                            Button(L(store.qrLogin == nil ? "生成二维码" : "刷新二维码")) {
                                Task { await store.startQRLogin() }
                            }
                            .buttonStyle(.plain)
                            .foregroundStyle(Color.accentColor)
                            .disabled(store.qrBusy || store.loginBusy)

                            Button(L("改用浏览器确认登录")) {
                                Task { await store.beginLogin() }
                            }
                            .buttonStyle(.plain)
                            .foregroundStyle(.secondary)
                            .disabled(store.loginBusy || store.qrBusy)
                        }
                        .font(.custom("MiSans-Regular", size: 13))
                    }
                }

                HStack(spacing: 14) {
                    Picker(L("界面语言"), selection: $appLanguage) {
                        ForEach(MonitorI18n.supportedPreferences, id: \.self) { code in
                            Text(MonitorI18n.preferenceLabel(code)).tag(code)
                        }
                    }
                    .pickerStyle(.menu)
                    .fixedSize()
                    Text("·").foregroundStyle(.secondary)
                    Button(L("新手引导")) { showingOnboarding = true }
                        .buttonStyle(.plain)
                        .foregroundStyle(.secondary)
                    Text("·").foregroundStyle(.secondary)
                    Button(L("隐私政策")) { store.openPrivacyPolicy() }
                        .buttonStyle(.plain)
                        .foregroundStyle(.secondary)
                }
                .font(.custom("MiSans-Regular", size: 12.5))
                .padding(.top, 6)
            }
            .padding(36)
            .sheet(isPresented: $showingOnboarding) { OnboardingView() }
            .onAppear {
                if !onboardingDone && !AcceptanceProbe.shared.active { showingOnboarding = true }
                if !store.origin.isEmpty {
                    serverDraft = store.origin
                    if !store.pendingLogin && store.qrLogin == nil && !store.qrBusy {
                        Task { await store.startQRLogin() }
                    }
                } else if serverDraft.isEmpty, let suggested = ServerOrigin.suggestedCollectorOrigin() {
                    serverDraft = suggested
                }
            }
        }
    }
}

@MainActor
struct TaskDetailView: View {
    let task: MonitorTask
    @ObservedObject var store: MonitorStore
    var onViewComputer: (() -> Void)? = nil
    var onStartHandoff: ((TaskHandoffPayload) -> Void)? = nil
    @StateObject private var model: TaskDetailModel
    @State private var showingModelSettings = false
    @State private var showingTaskUsage = false
    @State private var sessionInfoExpanded = false
    @State private var handoffBusy = false
    @State private var inspectorOpen: Bool
    @State private var detailSubTab = "stream"

    init(
        task: MonitorTask,
        store: MonitorStore,
        onViewComputer: (() -> Void)? = nil,
        onStartHandoff: ((TaskHandoffPayload) -> Void)? = nil,
        initialModel: TaskDetailModel? = nil,
        initialInspectorOpen: Bool = false
    ) {
        self.task = task
        self.store = store
        self.onViewComputer = onViewComputer
        self.onStartHandoff = onStartHandoff
        _inspectorOpen = State(initialValue: initialInspectorOpen)
        _model = StateObject(wrappedValue: initialModel ?? TaskDetailModel(task: task, store: store))
    }

    private var liveTask: MonitorTask { store.task(task.id) ?? task }

    private func exactOrMissing(_ value: Int64?) -> String {
        value.map { UsageFormat.exact($0) } ?? "未提供"
    }

    private func shortProjectName(_ raw: String?) -> String? {
        guard let raw = raw?.trimmingCharacters(in: .whitespacesAndNewlines), !raw.isEmpty else { return nil }
        let trimmed = raw.trimmingCharacters(in: CharacterSet(charactersIn: "/\\"))
        if trimmed.isEmpty { return raw }
        let parts = trimmed.split(whereSeparator: { $0 == "/" || $0 == "\\" })
        return parts.last.map(String.init) ?? trimmed
    }

    private var accordionSummary: String {
        var parts: [String] = []
        if let total = liveTask.usage?.totalTokens {
            parts.append("\(UsageFormat.compact(total)) Token")
        }
        if let shortDir = shortProjectName(liveTask.project) {
            parts.append("目录 \(shortDir)")
        } else if let devName = liveTask.deviceName, !devName.isEmpty {
            parts.append(devName)
        }
        return parts.isEmpty ? "展开查看用量与目录" : parts.joined(separator: " · ")
    }

    private func taskUsageHelp(_ usage: TaskUsageSummary?) -> String {
        guard let usage else { return "这台电脑暂未提供此对话的用量记录。\n未提供不代表没有使用。" }
        var lines = [
            "总量：\(exactOrMissing(usage.totalTokens)) Token",
            "输入：\(exactOrMissing(usage.inputTokens))",
            "输出：\(exactOrMissing(usage.outputTokens))",
            "缓存读取：\(exactOrMissing(usage.cachedInputTokens))",
            "缓存写入：\(exactOrMissing(usage.cacheWriteTokens))"
        ]
        if let hit = UsageFormat.taskCacheHitPercent(
            tool: usage.tool ?? liveTask.tool,
            input: usage.inputTokens,
            cached: usage.cachedInputTokens,
            cacheWrite: usage.cacheWriteTokens
        ) {
            lines.append("缓存命中率：\(UsageFormat.percentage(hit))")
        }
        if let raw = usage.observedAt, let date = MonitorDate.parse(raw) {
            lines.append("最近记录：" + UsageViewText.observed(date))
        }
        return lines.joined(separator: "\n") + "\n\n这是已采集到的对话记录，可能不是完整历史。\n缓存相关分类依工具定义，总量由采集端去重计算，不把分类重复相加。"
    }

    private func detailSubTabPill(key: String, label: String, badge: String? = nil) -> some View {
        let selected = detailSubTab == key
        return Button {
            detailSubTab = key
        } label: {
            HStack(spacing: 5) {
                Text(label)
                    .font(.custom("MiSans-Regular", size: 12))
                    .fontWeight(selected ? .semibold : .regular)
                if let badge, !badge.isEmpty {
                    Text(badge)
                        .font(.system(size: 10.5, weight: .semibold, design: .monospaced))
                        .foregroundStyle(selected ? Color.accentColor : Color.secondary)
                }
            }
            .foregroundStyle(selected ? Color.primary : Color.secondary)
            .padding(.horizontal, 10)
            .padding(.vertical, 4.5)
            .background(
                selected ? Color.accentColor.opacity(0.14) : Color.primary.opacity(0.045),
                in: RoundedRectangle(cornerRadius: 7, style: .continuous)
            )
        }
        .buttonStyle(.plain)
        .fixedSize(horizontal: true, vertical: false)
    }

    private func streamActionPill(title: String, symbol: String, active: Bool = false, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 4) {
                Image(systemName: symbol)
                    .font(.system(size: 10.5, weight: .semibold))
                Text(title)
                    .font(.custom("MiSans-Regular", size: 11.5))
            }
            .foregroundStyle(active ? Color.accentColor : Color.secondary)
            .padding(.horizontal, 9)
            .padding(.vertical, 4)
            .background(
                active ? Color.accentColor.opacity(0.12) : Color.primary.opacity(0.04),
                in: RoundedRectangle(cornerRadius: 6, style: .continuous)
            )
        }
        .buttonStyle(.plain)
        .fixedSize(horizontal: true, vertical: false)
    }

    var body: some View {
        let owningComputer = store.device(liveTask.deviceId)
        let previewItems = DevPreviewPolicy.items(for: liveTask, computer: owningComputer, fresh: store.fresh)
        let diff = model.effectiveDiff
        let diffBadge: String? = {
            guard let diff, diff.totalFiles > 0 || (diff.files?.isEmpty == false) else { return nil }
            let count = max(diff.totalFiles, diff.files?.count ?? 0)
            return "\(count)"
        }()

        GeometryReader { geo in
            let canShowInspector = geo.size.width >= 620
            let showInspector = canShowInspector && inspectorOpen
            HStack(alignment: .top, spacing: 0) {
                ScrollViewReader { scrollProxy in
                    VStack(spacing: 0) {
                        compactTaskHeader(
                            canShowInspector: canShowInspector,
                            diffBadge: diffBadge,
                            onScrollTop: {
                                withAnimation(.easeOut(duration: 0.2)) {
                                    scrollProxy.scrollTo("detail-scroll-top", anchor: .top)
                                }
                            },
                            onScrollBottom: {
                                withAnimation(.easeOut(duration: 0.2)) {
                                    scrollProxy.scrollTo("detail-scroll-bottom", anchor: .bottom)
                                }
                            }
                        )
                        Divider()
                        ScrollView {
                            VStack(alignment: .leading, spacing: 14) {
                                Color.clear.frame(height: 0).id("detail-scroll-top")

                                if liveTask.supportsReply {
                                    TaskAttentionSection(model: model, waiting: liveTask.effectiveStatus == "waiting")
                                }
                                if !showInspector, !previewItems.isEmpty, let owningComputer {
                                    DevPreviewCardView(
                                        items: previewItems,
                                        computer: owningComputer,
                                        matchedTask: true,
                                        store: store,
                                        onPrefillPrompt: liveTask.supportsReply ? { prompt in model.draft = prompt } : nil
                                    )
                                }

                                if detailSubTab == "changes" {
                                    if store.syncOutput, let diff, let files = diff.files, !files.isEmpty {
                                        DiffSummaryCardView(diff: diff, files: files)
                                    } else {
                                        GlassCard {
                                            VStack(alignment: .leading, spacing: 10) {
                                                Text("暂无代码变更摘要")
                                                    .font(.custom("MiSans-Regular", size: 15))
                                                    .fontWeight(.semibold)
                                                Text(store.syncOutput ? "当前会话尚未产生可采集的 Git Diff，可点击下方按钮刷新工作区 Git 状态。" : "开启「账号结果同步」后可在此实时查看代码变更与 Diff Hunks。")
                                                    .font(.custom("MiSans-Regular", size: 12.5))
                                                    .foregroundStyle(.secondary)
                                                if liveTask.supportsReply && !liveTask.archived {
                                                    Button("查看工作区 Git 状态") {
                                                        Task { await model.runWorkspaceAction("git_status", label: "Git 状态") }
                                                    }
                                                    .buttonStyle(.bordered)
                                                    .controlSize(.small)
                                                    .disabled(model.workspaceActionBusy)
                                                }
                                            }
                                        }
                                    }
                                    if liveTask.supportsReply && !liveTask.archived {
                                        WorkspaceActionsCardView(model: model)
                                    }
                                } else if detailSubTab == "files" {
                                    finalResultCard
                                    if liveTask.supportsReply && !liveTask.archived {
                                        WorkspaceActionsCardView(model: model)
                                    }
                                    if !showInspector {
                                        sessionDetailsAccordionCard(owningComputer: owningComputer)
                                    }
                                } else {
                                    TaskLiveStreamSectionView(
                                        model: model,
                                        liveTask: liveTask,
                                        syncOutput: store.syncOutput
                                    )
                                    if !model.streamAvailable || model.streamItems.isEmpty || (model.result?.files?.isEmpty == false) {
                                        finalResultCard
                                    }
                                }

                                Color.clear.frame(height: 0).id("detail-scroll-bottom")
                            }
                            .padding(.horizontal, 22)
                            .padding(.vertical, 16)
                            .frame(maxWidth: 820, alignment: .leading)
                            .frame(maxWidth: .infinity)
                        }
                        if liveTask.supportsReply {
                            composerBar(previewItems: previewItems)
                        }
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                }

                if showInspector {
                    Divider()
                    ScrollView {
                        VStack(alignment: .leading, spacing: 14) {
                            if !previewItems.isEmpty, let owningComputer {
                                inspectorCard(title: "本地开发预览", symbol: "globe") {
                                    DevPreviewRowsView(
                                        items: previewItems,
                                        computer: owningComputer,
                                        store: store,
                                        onPrefillPrompt: liveTask.supportsReply ? { prompt in model.draft = prompt } : nil
                                    )
                                }
                            }
                            inspectorCard(title: "会话环境与用量", symbol: "cpu") {
                                environmentMetaContent(owningComputer: owningComputer)
                            }
                        }
                        .padding(16)
                    }
                    .frame(width: 268)
                }
            }
        }
        .navigationTitle(liveTask.brand)
        .toolbar {
            ToolbarItemGroup {
                Button {
                    inspectorOpen.toggle()
                } label: {
                    Label("环境", systemImage: "sidebar.trailing")
                }
                .help("展开或收起会话环境栏")

                Button(liveTask.archived ? "取消归档" : "归档", systemImage: "archivebox") {
                    Task { await store.archive(liveTask) }
                }
                .disabled(store.mutating)
            }
        }
        .sheet(isPresented: $showingModelSettings) { SessionModelSettingsSheet(model: model) }
        .sheet(isPresented: $showingTaskUsage) { UsageHelpSheet(title: "对话用量", text: taskUsageHelp(liveTask.usage)) }
        .onChange(of: liveTask.effectivePendingKind) { _, nextKind in
            model.observePendingKind(nextKind)
        }
        .task { await model.run() }
    }

    private func compactTaskHeader(
        canShowInspector: Bool,
        diffBadge: String?,
        onScrollTop: @escaping () -> Void,
        onScrollBottom: @escaping () -> Void
    ) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .center, spacing: 12) {
                BrandIcon(tool: liveTask.tool, size: 32)
                VStack(alignment: .leading, spacing: 4) {
                    Text(liveTask.title)
                        .font(.custom("MiSans-Regular", size: 17.5))
                        .fontWeight(.semibold)
                        .lineLimit(2)
                        .textSelection(.enabled)
                    HStack(spacing: 6) {
                        Text(liveTask.brand)
                        Text("·")
                        Text(liveTask.deviceName ?? "电脑")
                        if let shortDir = shortProjectName(liveTask.project) {
                            Text("·")
                            Text(shortDir).lineLimit(1)
                        }
                        if let total = liveTask.usage?.totalTokens {
                            Text("·")
                            Button {
                                showingTaskUsage = true
                            } label: {
                                Text("\(UsageFormat.compact(total)) Token")
                                    .underline(false)
                            }
                            .buttonStyle(.plain)
                            .fixedSize(horizontal: true, vertical: false)
                        }
                        Text("·")
                        StatusBadge(task: liveTask, fresh: store.fresh)
                    }
                    .font(.custom("MiSans-Regular", size: 12))
                    .foregroundStyle(.secondary)
                }
                Spacer(minLength: 6)
                if canShowInspector {
                    streamActionPill(title: "环境", symbol: "sidebar.right", active: inspectorOpen) {
                        inspectorOpen.toggle()
                    }
                }
            }
            .contentShape(Rectangle())
            .onTapGesture(count: 2) {
                onScrollTop()
            }
            .help("双击空白标题栏快速回到顶部")

            FlowWrapLayout(hSpacing: 6, vSpacing: 6) {
                detailSubTabPill(key: "stream", label: "对话流", badge: model.streamItems.isEmpty ? nil : "\(model.streamItems.count)")
                detailSubTabPill(key: "changes", label: "代码变更", badge: diffBadge)
                detailSubTabPill(key: "files", label: "文件与验证", badge: model.result?.files?.isEmpty == false ? "\(model.result!.files!.count)" : nil)

                if detailSubTab == "stream" && !model.streamItems.isEmpty {
                    streamActionPill(
                        title: model.streamCollapsed ? "展开对话 (\(model.streamItems.count))" : "收起对话",
                        symbol: model.streamCollapsed ? "chevron.down" : "chevron.up",
                        active: model.streamCollapsed
                    ) {
                        model.streamCollapsed.toggle()
                    }
                    streamActionPill(title: "到顶", symbol: "arrow.up.to.line") {
                        onScrollTop()
                    }
                    streamActionPill(title: "最新", symbol: "arrow.down.to.line") {
                        onScrollBottom()
                    }
                    streamActionPill(
                        title: model.streamDepth == "full" ? "完整输出" : "精简流",
                        symbol: "text.alignleft",
                        active: model.streamDepth == "full"
                    ) {
                        let next = model.streamDepth == "full" ? "light" : "full"
                        Task { await model.setStreamDepth(next) }
                    }
                }
            }
        }
        .padding(.horizontal, 22)
        .padding(.vertical, 12)
    }

    private var finalResultCard: some View {
        GlassCard {
            VStack(alignment: .leading, spacing: 16) {
                HStack(spacing: 10) {
                    Text("最终结果")
                        .font(.custom("MiSans-Regular", size: 17))
                        .fontWeight(.semibold)
                    Spacer()
                    if model.loading { ProgressView().controlSize(.small) }
                    if store.syncOutput, let result = model.result, result.available, result.text != nil {
                        Button("复制", systemImage: "doc.on.doc") { model.copyResult() }
                            .controlSize(.small)
                        Button("保存 TXT", systemImage: "arrow.down.document") { Task { await model.saveTXT() } }
                            .controlSize(.small)
                            .disabled(model.downloading || !model.canSaveTXT)
                    }
                    Button {
                        Task { await model.loadResult(force: true) }
                    } label: {
                        Image(systemName: "arrow.clockwise")
                    }
                    .buttonStyle(.plain)
                    .help("更新最终结果")
                    .disabled(model.loading || !store.syncOutput)
                }

                if store.syncOutput, let result = model.result, result.available, let text = result.text {
                    if !model.resultError.isEmpty {
                        Label(model.resultError, systemImage: "exclamationmark.triangle")
                            .font(.custom("MiSans-Regular", size: 12.5))
                            .foregroundStyle(.secondary)
                    } else if model.resultIsStale {
                        Text("正在更新，显示上次结果")
                            .font(.custom("MiSans-Regular", size: 12.5))
                            .foregroundStyle(.secondary)
                    }
                    Text(text)
                        .textSelection(.enabled)
                        .lineSpacing(5)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    if result.truncated == true {
                        Text("内容较长，完整结果请在电脑查看")
                            .font(.custom("MiSans-Regular", size: 12.5))
                            .foregroundStyle(.secondary)
                    }
                    if let files = result.files, !files.isEmpty {
                        Divider()
                        VStack(alignment: .leading, spacing: 6) {
                            Text("配套交付文件 (\(files.count))")
                                .font(.custom("MiSans-Regular", size: 12))
                                .foregroundStyle(.secondary)
                            ForEach(files) { file in
                                Button {
                                    Task { await model.saveFile(file) }
                                } label: {
                                    HStack {
                                        Image(systemName: "doc")
                                        Text(file.name).lineLimit(2)
                                        Spacer()
                                        Text(file.ready == false ? "同步中" : ByteCountFormatter.string(fromByteCount: Int64(file.size), countStyle: .file))
                                            .foregroundStyle(.secondary)
                                        Image(systemName: "arrow.down")
                                    }
                                }
                                .buttonStyle(.plain)
                                .padding(.vertical, 4)
                                .disabled(file.ready == false || model.downloading)
                            }
                        }
                    }
                } else {
                    if let preview = liveTask.preview, !preview.isEmpty {
                        Text(preview)
                            .foregroundStyle(.secondary)
                            .lineLimit(4)
                    }
                    Text(model.resultError.isEmpty ? model.result?.reason ?? (model.loading ? "正在读取…" : "还没有最终结果") : model.resultError)
                        .font(.custom("MiSans-Regular", size: 13))
                        .foregroundStyle(.secondary)
                }
            }
        }
    }

    private func sessionDetailsAccordionCard(owningComputer: Computer?) -> some View {
        GlassCard {
            DisclosureGroup(isExpanded: $sessionInfoExpanded) {
                environmentMetaContent(owningComputer: owningComputer)
                    .padding(.top, 12)
            } label: {
                HStack(spacing: 10) {
                    Text("会话详情")
                        .font(.custom("MiSans-Regular", size: 14.5))
                        .fontWeight(.semibold)
                    Spacer()
                    if !sessionInfoExpanded {
                        Text(accordionSummary)
                            .font(.custom("MiSans-Regular", size: 12))
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }
            }
        }
    }

    private func inspectorCard<Content: View>(title: String, symbol: String, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Label(title, systemImage: symbol)
                .font(.custom("MiSans-Regular", size: 13.5))
                .fontWeight(.semibold)
            content()
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay {
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .strokeBorder(.quaternary, lineWidth: 0.7)
        }
    }

    private func environmentMetaContent(owningComputer: Computer?) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            if let usage = liveTask.usage, let total = usage.totalTokens {
                HStack(alignment: .center, spacing: 10) {
                    VStack(alignment: .leading, spacing: 3) {
                        Text("本次对话已记录")
                            .font(.custom("MiSans-Regular", size: 11.5))
                            .foregroundStyle(.secondary)
                        Text(UsageFormat.compact(total) + " Token" + (usage.coverage == "complete" ? "" : " · 部分记录"))
                            .font(.custom("MiSans-Regular", size: 15))
                            .fontWeight(.semibold)
                            .monospacedDigit()
                    }
                    Spacer()
                    Button("查看明细") { showingTaskUsage = true }
                        .controlSize(.small)
                }
            } else {
                Text("本次对话用量：暂未提供记录")
                    .font(.custom("MiSans-Regular", size: 12))
                    .foregroundStyle(.secondary)
            }

            Divider()

            HStack(spacing: 8) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("来源电脑")
                        .font(.custom("MiSans-Regular", size: 11.5))
                        .foregroundStyle(.secondary)
                    let onlineText = (store.fresh && owningComputer?.online == true) ? "在线" : "状态待更新/离线"
                    Text("\(liveTask.deviceName ?? owningComputer?.name ?? "电脑") · \(onlineText)")
                        .font(.custom("MiSans-Regular", size: 12.5))
                }
                Spacer()
                if let onViewComputer {
                    Button("查看电脑") { onViewComputer() }
                        .controlSize(.small)
                }
            }

            if let project = liveTask.project, !project.isEmpty {
                VStack(alignment: .leading, spacing: 2) {
                    Text("项目目录")
                        .font(.custom("MiSans-Regular", size: 11.5))
                        .foregroundStyle(.secondary)
                    Text(project)
                        .font(.custom("MiSans-Regular", size: 12))
                        .foregroundStyle(.secondary)
                        .textSelection(.enabled)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }

            HStack {
                Text(liveTask.supportsReply ? "支持远程继续回复与审批" : "仅可查看状态")
                    .font(.custom("MiSans-Regular", size: 11.5))
                    .foregroundStyle(.secondary)
                Spacer()
                Button(liveTask.archived ? "取消归档" : "归档任务") {
                    Task { await store.archive(liveTask) }
                }
                .controlSize(.small)
                .disabled(store.mutating)
            }
        }
    }

    private func composerBar(previewItems: [DevPreviewItem]) -> some View {
        let firstLoopback = previewItems.first(where: { $0.loopbackFixPrompt != nil })
        let hasErr = liveTask.errorAnalysis?.summary?.isEmpty == false
        let diffCount = model.effectiveDiff?.files?.count ?? 0
        let wasPlan = model.replySettingsSummary.contains("计划")
        let suggestions = QuickReplySuggestionPolicy.suggestions(
            status: liveTask.effectiveStatus,
            hasError: hasErr,
            diffFiles: diffCount,
            planMode: wasPlan,
            loopbackPort: firstLoopback?.port ?? 0,
            loopbackPrompt: firstLoopback?.loopbackFixPrompt
        )
        return VStack(alignment: .leading, spacing: 0) {
            VStack(alignment: .leading, spacing: 8) {
                if !model.stagedQueue.isEmpty {
                    VStack(alignment: .leading, spacing: 6) {
                        HStack(spacing: 6) {
                            Image(systemName: "arrow.triangle.2.circlepath")
                                .font(.system(size: 11, weight: .semibold))
                                .foregroundStyle(Color.accentColor)
                            Text("接力队列 (\(model.stagedQueue.count)/2) · 本轮完成后自动接续")
                                .font(.custom("MiSans-Regular", size: 11.5))
                                .foregroundStyle(.secondary)
                            Spacer()
                        }
                        ForEach(model.stagedQueue) { item in
                            HStack(spacing: 8) {
                                Text(item.preview.isEmpty ? "（图片指令）" : item.preview)
                                    .font(.custom("MiSans-Regular", size: 12))
                                    .lineLimit(1)
                                if item.hasImages == true {
                                    Image(systemName: "photo")
                                        .font(.system(size: 10.5))
                                        .foregroundStyle(.secondary)
                                }
                                Spacer()
                                Button("撤回") {
                                    Task { await model.cancelStagedReply(item.id) }
                                }
                                .buttonStyle(.borderless)
                                .controlSize(.small)
                                .disabled(model.sending)
                            }
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(Color.accentColor.opacity(0.07), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                        }
                    }
                }

                if !suggestions.isEmpty {
                    FlowWrapLayout(hSpacing: 7, vSpacing: 6) {
                        ForEach(suggestions) { item in
                            Button {
                                model.draft = item.prompt
                            } label: {
                                Text(item.label)
                                    .font(.custom("MiSans-Regular", size: 11.5))
                                    .foregroundStyle(Color.accentColor)
                                    .lineLimit(1)
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 4)
                                    .background(Color.accentColor.opacity(0.1), in: Capsule())
                            }
                            .buttonStyle(.plain)
                            .fixedSize(horizontal: true, vertical: false)
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }

                VStack(alignment: .leading, spacing: 8) {
                    if !model.draftImages.isEmpty {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(model.draftImages) { img in
                                    HStack(spacing: 6) {
                                        Image(systemName: "photo")
                                            .font(.system(size: 11))
                                            .foregroundStyle(Color.accentColor)
                                        Text(img.label)
                                            .font(.custom("MiSans-Regular", size: 11.5))
                                        if !model.sending && !model.unresolved {
                                            Button {
                                                model.draftImages.removeAll(where: { $0.id == img.id })
                                            } label: {
                                                Image(systemName: "xmark.circle.fill")
                                                    .font(.system(size: 12))
                                                    .foregroundStyle(.secondary)
                                            }
                                            .buttonStyle(.plain)
                                        }
                                    }
                                    .padding(.horizontal, 9)
                                    .padding(.vertical, 4)
                                    .background(Color.primary.opacity(0.06), in: Capsule())
                                }
                            }
                        }
                    }

                    TextEditor(text: $model.draft)
                        .font(.custom("MiSans-Regular", size: 13.5))
                        .scrollContentBackground(.hidden)
                        .padding(.horizontal, 4)
                        .padding(.vertical, 2)
                        .frame(minHeight: 38, maxHeight: 96)
                        .disabled(model.unresolved || model.sending)
                        .overlay(alignment: .topLeading) {
                            if model.draft.isEmpty {
                                Text((!model.replyAvailable && model.canStageReply) ? "会话运行中，输入下一步指令排入接力队列…" : "继续交代下一步任务…")
                                    .font(.custom("MiSans-Regular", size: 13.5))
                                    .foregroundStyle(.tertiary)
                                    .padding(.top, 3)
                                    .padding(.leading, 9)
                                    .allowsHitTesting(false)
                            }
                        }

                    let hasComposerFooterStatus = (model.recentUsedModelSummary != nil)
                        || model.sending
                        || (!model.unresolved && !model.canSendReplySelection)
                        || !model.replyMessage.isEmpty

                    ViewThatFits(in: .horizontal) {
                        HStack(spacing: 8) {
                            composerFooterActionPills
                            if let used = model.recentUsedModelSummary {
                                Text("本轮：\(used)")
                                    .font(.custom("MiSans-Regular", size: 11.5))
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                                    .fixedSize(horizontal: true, vertical: false)
                            }
                            Spacer(minLength: 8)
                            composerFooterTrailingStatus
                                .fixedSize(horizontal: true, vertical: false)
                            Button(model.sendTitle) {
                                Task { await model.send() }
                            }
                            .buttonStyle(.borderedProminent)
                            .controlSize(.small)
                            .fixedSize(horizontal: true, vertical: false)
                            .disabled(!model.canSend)
                        }

                        VStack(alignment: .leading, spacing: 6) {
                            HStack(spacing: 8) {
                                composerFooterActionPills
                                Spacer(minLength: 4)
                                Button(model.sendTitle) {
                                    Task { await model.send() }
                                }
                                .buttonStyle(.borderedProminent)
                                .controlSize(.small)
                                .fixedSize(horizontal: true, vertical: false)
                                .disabled(!model.canSend)
                            }
                            if hasComposerFooterStatus {
                                HStack(spacing: 8) {
                                    if let used = model.recentUsedModelSummary {
                                        Text("本轮：\(used)")
                                            .font(.custom("MiSans-Regular", size: 11.5))
                                            .foregroundStyle(.secondary)
                                            .lineLimit(1)
                                    }
                                    Spacer(minLength: 6)
                                    composerFooterTrailingStatus
                                }
                            }
                        }
                    }
                }
                .padding(10)
                .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                .overlay {
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .strokeBorder(Color.primary.opacity(0.11), lineWidth: 0.8)
                }
            }
            .frame(maxWidth: 820)
            .padding(.horizontal, 20)
            .padding(.top, 8)
            .padding(.bottom, 12)
            .frame(maxWidth: .infinity)
        }
    }

    @ViewBuilder
    private var composerFooterActionPills: some View {
        Button {
            showingModelSettings = true
        } label: {
            HStack(spacing: 5) {
                Image(systemName: "slider.horizontal.3")
                    .font(.system(size: 11))
                Text(model.replySettingsSummary)
                    .lineLimit(1)
                Image(systemName: "chevron.down")
                    .font(.system(size: 9, weight: .semibold))
            }
            .font(.custom("MiSans-Regular", size: 12))
            .foregroundStyle(model.canSendReplySelection ? Color.primary : Color.orange)
            .padding(.horizontal, 10)
            .padding(.vertical, 4)
            .background(Color.primary.opacity(0.06), in: Capsule())
        }
        .buttonStyle(.plain)
        .fixedSize(horizontal: true, vertical: false)

        Button {
            chooseReplyImages()
        } label: {
            HStack(spacing: 4) {
                Image(systemName: "photo.badge.plus")
                    .font(.system(size: 11))
                Text(model.draftImages.isEmpty ? "附带图片" : "图片 \(model.draftImages.count)")
                    .lineLimit(1)
            }
            .font(.custom("MiSans-Regular", size: 12))
            .foregroundStyle(Color.accentColor)
            .padding(.horizontal, 10)
            .padding(.vertical, 4)
            .background(Color.primary.opacity(0.06), in: Capsule())
        }
        .buttonStyle(.plain)
        .fixedSize(horizontal: true, vertical: false)
        .disabled(model.unresolved || model.sending || model.draftImages.count >= QuickReplySuggestionPolicy.maxAttachments)

        if onStartHandoff != nil && !liveTask.archived {
            Button {
                guard !handoffBusy else { return }
                handoffBusy = true
                Task {
                    let res = await store.fetchHandoff(taskId: liveTask.id)
                    handoffBusy = false
                    if let payload = res.payload {
                        onStartHandoff?(payload)
                    } else if let err = res.error, !err.isEmpty {
                        store.notice = err
                    }
                }
            } label: {
                HStack(spacing: 4) {
                    Image(systemName: "arrow.left.arrow.right")
                        .font(.system(size: 10.5, weight: .semibold))
                    Text(handoffBusy ? "准备中…" : "转交")
                        .lineLimit(1)
                }
                .font(.custom("MiSans-Regular", size: 12))
                .foregroundStyle(Color.accentColor)
                .padding(.horizontal, 10)
                .padding(.vertical, 4)
                .background(Color.primary.opacity(0.06), in: Capsule())
            }
            .buttonStyle(.plain)
            .fixedSize(horizontal: true, vertical: false)
            .disabled(handoffBusy || model.sending)
            .help("携带当前会话上下文与最新结果摘要，转交给其他工具继续")
        }
    }

    @ViewBuilder
    private var composerFooterTrailingStatus: some View {
        HStack(spacing: 6) {
            if model.sending {
                ProgressView().controlSize(.small)
            }
            if !model.unresolved && !model.canSendReplySelection {
                Text("模型选项已变化，请重选")
                    .font(.custom("MiSans-Regular", size: 11.5))
                    .foregroundStyle(.orange)
                    .lineLimit(1)
            } else if !model.replyMessage.isEmpty {
                Text(model.replyMessage)
                    .font(.custom("MiSans-Regular", size: 11.5))
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
        }
    }

    private func chooseReplyImages() {
        let rem = QuickReplySuggestionPolicy.maxAttachments - model.draftImages.count
        guard rem > 0 else { return }
        let panel = NSOpenPanel()
        panel.allowedContentTypes = [.png, .jpeg, .webP]
        panel.allowsMultipleSelection = rem > 1
        guard panel.runModal() == .OK else { return }
        for url in panel.urls.prefix(rem) {
            if let encoded = TaskDetailModel.encodeImageAttachment(from: url, index: model.draftImages.count + 1) {
                model.draftImages.append(encoded)
            } else {
                store.notice = "无法读取或压缩所选图片"
            }
        }
    }
}

@MainActor
private struct DiffSummaryCardView: View {
    let diff: DiffSummary
    let files: [DiffFile]
    @State private var expandedPaths: Set<String> = []
    @State private var didInitDefault = false

    var body: some View {
        GlassCard {
            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 8) {
                    Label("代码变更", systemImage: "chevron.left.forwardslash.chevron.right")
                        .font(.custom("MiSans-Regular", size: 17))
                        .fontWeight(.semibold)
                        .lineLimit(1)
                        .fixedSize(horizontal: true, vertical: false)
                    Text(diff.source == "last_commit" ? "本轮提交" : "未提交")
                        .lineLimit(1)
                        .fixedSize(horizontal: true, vertical: false)
                        .font(.custom("MiSans-Regular", size: 11))
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 7)
                        .padding(.vertical, 2.5)
                        .background(Color.primary.opacity(0.06), in: Capsule())
                    Spacer(minLength: 4)
                    Text("\(max(files.count, diff.totalFiles)) 文件")
                        .font(.custom("MiSans-Regular", size: 12))
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                        .fixedSize(horizontal: true, vertical: false)
                    if diff.additions > 0 || diff.deletions > 0 {
                        Text(verbatim: "+\(diff.additions)")
                            .font(.system(size: 12.5, weight: .bold, design: .monospaced))
                            .foregroundStyle(.green)
                            .fixedSize(horizontal: true, vertical: false)
                        Text(verbatim: "-\(diff.deletions)")
                            .font(.system(size: 12.5, weight: .bold, design: .monospaced))
                            .foregroundStyle(.red)
                            .fixedSize(horizontal: true, vertical: false)
                    }
                }

                if let commitTitle = diff.commitTitle, !commitTitle.isEmpty {
                    Text("提交：\(commitTitle)")
                        .font(.custom("MiSans-Regular", size: 12))
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }

                ForEach(files) { file in
                    let hasHunks = (file.binary != true) && (file.hunks?.isEmpty == false)
                    let isOpen = hasHunks && expandedPaths.contains(file.path)
                    VStack(alignment: .leading, spacing: 0) {
                        Button {
                            guard hasHunks else { return }
                            if expandedPaths.contains(file.path) {
                                expandedPaths.remove(file.path)
                            } else {
                                expandedPaths.insert(file.path)
                            }
                        } label: {
                            HStack(spacing: 8) {
                                Text(badgeLabel(file.status))
                                    .font(.system(size: 11, weight: .bold, design: .monospaced))
                                    .foregroundStyle(badgeColor(file.status))
                                    .padding(.horizontal, 5)
                                    .padding(.vertical, 2)
                                    .background(Color.primary.opacity(0.06), in: RoundedRectangle(cornerRadius: 4, style: .continuous))
                                Text(file.path)
                                    .font(.system(size: 12.2, design: .monospaced))
                                    .lineLimit(1)
                                    .truncationMode(.middle)
                                Spacer()
                                if file.binary == true {
                                    Text("二进制").font(.custom("MiSans-Regular", size: 11)).foregroundStyle(.secondary)
                                } else {
                                    if file.additions > 0 {
                                        Text("+\(file.additions)")
                                            .font(.system(size: 11.5, weight: .bold, design: .monospaced))
                                            .foregroundStyle(.green)
                                    }
                                    if file.deletions > 0 {
                                        Text("-\(file.deletions)")
                                            .font(.system(size: 11.5, weight: .bold, design: .monospaced))
                                            .foregroundStyle(.red)
                                    }
                                }
                                if hasHunks {
                                    Image(systemName: isOpen ? "chevron.up" : "chevron.down")
                                        .font(.system(size: 11, weight: .semibold))
                                        .foregroundStyle(.secondary)
                                }
                            }
                            .padding(.horizontal, 11)
                            .padding(.vertical, 9)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)

                        if isOpen, let hunks = file.hunks {
                            Divider()
                            ScrollView(.horizontal, showsIndicators: true) {
                                VStack(alignment: .leading, spacing: 0) {
                                    ForEach(Array(hunks.enumerated()), id: \.offset) { _, hunk in
                                        if !hunk.header.isEmpty {
                                            Text(hunk.header)
                                                .font(.system(size: 11.2, design: .monospaced))
                                                .foregroundStyle(Color.accentColor)
                                                .padding(.horizontal, 10)
                                                .padding(.vertical, 3)
                                                .frame(maxWidth: .infinity, alignment: .leading)
                                                .background(Color.accentColor.opacity(0.09))
                                        }
                                        if let lines = hunk.lines {
                                            ForEach(Array(lines.enumerated()), id: \.offset) { _, line in
                                                let num = line.kind == "del" ? line.oldLine : (line.newLine ?? line.oldLine)
                                                let numCol = num.map { String(format: "%4d ", $0) } ?? "     "
                                                let pfx = line.kind == "add" ? "+" : (line.kind == "del" ? "-" : " ")
                                                Text("\(numCol)\(pfx) \(line.text)")
                                                    .font(.system(size: 11.5, design: .monospaced))
                                                    .foregroundStyle(line.kind == "add" ? Color.green : (line.kind == "del" ? Color.red : Color.secondary))
                                                    .padding(.horizontal, 8)
                                                    .padding(.vertical, 1.5)
                                                    .frame(maxWidth: .infinity, alignment: .leading)
                                                    .background(
                                                        line.kind == "add" ? Color.green.opacity(0.11)
                                                        : (line.kind == "del" ? Color.red.opacity(0.11) : Color.clear)
                                                    )
                                            }
                                        }
                                    }
                                    if file.truncated == true {
                                        Text("   … 其余差异行已折叠")
                                            .font(.custom("MiSans-Regular", size: 11))
                                            .foregroundStyle(.secondary)
                                            .padding(.horizontal, 8)
                                            .padding(.vertical, 4)
                                    }
                                }
                            }
                        }
                    }
                    .background(Color.primary.opacity(0.035), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                }

                if diff.truncated == true || diff.totalFiles > files.count {
                    Text("已展示前 \(files.count) / \(max(files.count, diff.totalFiles)) 个文件的精简差异，完整 Diff 请在仓库查看")
                        .font(.custom("MiSans-Regular", size: 11.5))
                        .foregroundStyle(.secondary)
                }
            }
        }
        .onAppear {
            if !didInitDefault {
                didInitDefault = true
                if files.count == 1, files[0].binary != true {
                    expandedPaths.insert(files[0].path)
                }
            }
        }
    }

    private func badgeLabel(_ status: String) -> String {
        guard let c = status.uppercased().first else { return "M" }
        switch c {
        case "A", "U", "?": return "A"
        case "D": return "D"
        case "R": return "R"
        default: return "M"
        }
    }

    private func badgeColor(_ status: String) -> Color {
        let b = badgeLabel(status)
        if b == "A" { return .green }
        if b == "D" { return .red }
        return .accentColor
    }
}

@MainActor
private struct ComputersView: View {
    @EnvironmentObject var store: MonitorStore
    let onStartNewTask: (String) -> Void
    var body: some View {
        ComputersContentView(collector: store.localCollector, onStartNewTask: onStartNewTask)
    }
}

@MainActor
private struct ComputersContentView: View {
    @EnvironmentObject var store: MonitorStore
    @ObservedObject var collector: LocalCollector
    let onStartNewTask: (String) -> Void
    @State private var showingPairing = false
    @State private var showingCollectorSettings = false
    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                GlassCard {
                    VStack(alignment: .leading, spacing: 16) {
                        Label("这台 Mac", systemImage: "macmini").font(.custom("MiSans-Regular", size: 20)).fontWeight(.medium)
                        if let status = collector.status {
                            Text(status.paired ? (status.service == "running" ? "正在同步 · \(status.selectedMode?.title ?? "模式未知")" : "已连接 · 同步已暂停") : "连接后，手机也能看到这台 Mac 的任务").foregroundStyle(.secondary)
                            if status.paired {
                                HStack {
                                    Button(status.service == "running" ? "暂停同步" : "开始同步") { Task { await collector.setRunning(status.service != "running") } }.disabled(collector.busy)
                                    Button("同步设置", systemImage: "slider.horizontal.3") { showingCollectorSettings = true }.disabled(collector.busy)
                                }
                            } else {
                                Button("一键连接这台 Mac") {
                                    Task {
                                        store.pairingCode = nil
                                        await store.createPairingCode()
                                        if let code = store.pairingCode, MonitorDate.parse(code.expiresAt).map({ $0 > Date() }) == true {
                                            await collector.pair(code: code.code)
                                            store.pairingCode = nil
                                            await store.refresh()
                                        }
                                    }
                                }.buttonStyle(.borderedProminent).disabled(collector.busy || store.mutating)
                            }
                        } else { Text("本机连接器尚未安装").foregroundStyle(.secondary) }
                        if !collector.message.isEmpty { Text(collector.message).foregroundStyle(.secondary) }
                    }
                }
                ForEach(store.devices) { device in
                    GlassCard {
                        VStack(alignment: .leading, spacing: 14) {
                            HStack(spacing: 15) {
                                Image(systemName: device.symbol).font(.system(size: 28)).frame(width: 38)
                                VStack(alignment: .leading, spacing: 7) {
                                    Text(device.name).fontWeight(.medium)
                                    Text(store.fresh && device.online ? "在线" : "离线")
                                        .foregroundStyle(store.fresh && device.online ? Color.green : .secondary)
                                }
                                Spacer()
                                if store.fresh && device.online {
                                    Button("新建任务", systemImage: "plus") { onStartNewTask(device.id) }
                                        .controlSize(.regular)
                                }
                            }
                            let devPreviews = DevPreviewPolicy.items(for: nil, computer: device, fresh: store.fresh)
                            if !devPreviews.isEmpty {
                                Divider()
                                DevPreviewRowsView(items: devPreviews, computer: device, store: store, onPrefillPrompt: nil)
                            }
                        }
                    }
                }
                Button("添加其他电脑", systemImage: "plus") { showingPairing = true }.controlSize(.large)
            }.padding(28).frame(maxWidth: 780).frame(maxWidth: .infinity)
        }
        .navigationTitle("我的电脑")
        .task { await collector.refresh() }
        .sheet(isPresented: $showingPairing) { PairingCodeView() }
        .sheet(isPresented: $showingCollectorSettings) { CollectorSettingsView(collector: collector) }
    }
}

@MainActor
private struct PairingCodeView: View {
    @EnvironmentObject var store: MonitorStore
    @Environment(\.dismiss) var dismiss
    var body: some View {
        VStack(alignment: .leading, spacing: 20) {
            Text("添加其他电脑").font(.custom("MiSans-Regular", size: 25)).fontWeight(.semibold)
            Text("推荐方式：在要连接的 Windows 或 Mac 电脑上打开 Monitor 桌面端，直接用手机 Monitor 右上角「扫一扫」即可一键登录并绑定采集器。")
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
            Divider()
            Text("备用方式：在命令行采集器输入一次性配对码")
                .font(.custom("MiSans-Regular", size: 13))
                .foregroundStyle(.secondary)
            if let code = store.pairingCode {
                Text(code.code).font(.system(size: 28, weight: .medium, design: .monospaced)).tracking(3).textSelection(.enabled).frame(maxWidth: .infinity).padding(.vertical, 8)
                Text("10 分钟内有效，仅可使用一次").foregroundStyle(.secondary)
            }
            HStack {
                Button(store.pairingCode == nil ? "生成配对码" : "重新生成") { Task { await store.createPairingCode() } }.disabled(store.mutating)
                Spacer()
                Button("完成") { dismiss() }.buttonStyle(.borderedProminent)
            }.controlSize(.large)
        }.padding(30).frame(width: 420)
    }
}

@MainActor
private struct AccountView: View {
    let onUsage: () -> Void
    @EnvironmentObject var store: MonitorStore
    @AppStorage(MonitorI18n.prefsKey) private var appLanguage = "system"
    @State private var editing = false
    @State private var confirmingLogout = false
    @State private var confirmingDeleteAccount = false
    @State private var showingAlerts = false
    @State private var showingOnboarding = false
    var body: some View {
        ScrollView {
            VStack(spacing: 20) {
                GlassCard {
                    HStack(spacing: 18) {
                        AvatarView(dataURL: store.account?.user.avatar ?? "", size: 64)
                        VStack(alignment: .leading, spacing: 7) {
                            Text(store.account?.user.name ?? L("我的账号")).font(.custom("MiSans-Regular", size: 23)).fontWeight(.medium)
                            Text(store.account?.user.username ?? "").foregroundStyle(.secondary).lineLimit(1)
                        }
                        Spacer()
                    }
                }
                GlassCard {
                    HStack {
                        Label(L("界面语言"), systemImage: "globe")
                            .font(.custom("MiSans-Regular", size: 15))
                            .fontWeight(.medium)
                        Spacer()
                        Picker(L("界面语言"), selection: $appLanguage) {
                            ForEach(MonitorI18n.supportedPreferences, id: \.self) { code in
                                Text(MonitorI18n.preferenceLabel(code)).tag(code)
                            }
                        }
                        .labelsHidden()
                        .pickerStyle(.menu)
                        .frame(width: 190)
                    }
                }
                Button(L("编辑资料"), systemImage: "pencil") { editing = true }.controlSize(.large).disabled(store.account == nil)
                Button(L("用量"), systemImage: "chart.bar.xaxis", action: onUsage).controlSize(.large)
                Button(L("额度提醒"), systemImage: "bell") { showingAlerts = true }.controlSize(.large)
                if let connections = store.account?.nativeDevices, !connections.isEmpty {
                    GlassCard {
                        VStack(alignment: .leading, spacing: 17) {
                            Text(L("已登录设备")).font(.custom("MiSans-Regular", size: 18)).fontWeight(.medium)
                            ForEach(connections) { connection in
                                HStack { Text(connection.name); Spacer(); if connection.current == true { Text(L("当前")).foregroundStyle(.secondary) } }
                            }
                        }
                    }
                }
                HStack(spacing: 16) {
                    Button(L("退出登录"), role: .destructive) { confirmingLogout = true }.disabled(store.mutating)
                    Button(L("注销并删除账号"), role: .destructive) { confirmingDeleteAccount = true }.disabled(store.mutating)
                }
                GlassCard {
                    HelpFeedbackCard(connected: store.connected, showingOnboarding: $showingOnboarding)
                }
                GlassCard {
                    VStack(alignment: .leading, spacing: 12) {
                        Text(L("开源与许可")).font(.custom("MiSans-Regular", size: 18)).fontWeight(.medium)
                        Text(L("本应用使用 MiSans 字体，由小米提供，按 MiSans 字体知识产权许可协议授权。Monitor 源码采用 MIT；第三方组件和商标遵循各自条款。"))
                            .font(.custom("MiSans-Regular", size: 14)).foregroundStyle(.secondary)
                        HStack(spacing: 14) {
                            Button(L("隐私政策")) { store.openPrivacyPolicy() }
                                .buttonStyle(.link)
                            Text("·").foregroundStyle(.secondary)
                            Link(L("查看开源与第三方许可"), destination: URL(string: "https://github.com/Makabaka-zxh/agent-monitor/blob/main/THIRD_PARTY_NOTICES.md")!)
                        }
                    }
                }
            }.padding(28).frame(maxWidth: 780).frame(maxWidth: .infinity)
        }
        .navigationTitle(L("我的"))
        .task { await store.refreshAccount() }
        .sheet(isPresented: $editing) { ProfileEditor(profile: store.account?.user) }
        .sheet(isPresented: $showingAlerts) { UsageAlertSettingsView(alerts: store.usageAlerts) }
        .sheet(isPresented: $showingOnboarding) { OnboardingView() }
        .confirmationDialog(L("退出这台 Mac 的登录？"), isPresented: $confirmingLogout) { Button(L("退出登录"), role: .destructive) { Task { await store.logout() } }; Button(L("取消"), role: .cancel) {} }
        .confirmationDialog(L("注销并删除账号"), isPresented: $confirmingDeleteAccount, titleVisibility: .visible) {
            Button(L("确认永久删除账号"), role: .destructive) { Task { await store.deleteAccount() } }
            Button(L("取消"), role: .cancel) {}
        } message: {
            Text(L("永久删除此服务器上的账号、所有已配对电脑连接、会话历史与本地凭证。此操作不可撤销。"))
        }
    }
}

private struct AvatarView: View {
    let dataURL: String
    let size: CGFloat
    private var image: NSImage? {
        guard dataURL.hasPrefix("data:image/"), let comma = dataURL.firstIndex(of: ","), let data = Data(base64Encoded: String(dataURL[dataURL.index(after: comma)...])), data.count <= 1024 * 1024 else { return nil }
        return NSImage(data: data)
    }
    var body: some View {
        Group { if let image { Image(nsImage: image).resizable().scaledToFill() } else { Image(systemName: "person.crop.circle.fill").resizable().foregroundStyle(.secondary.opacity(0.45)) } }
            .frame(width: size, height: size).clipShape(Circle())
    }
}

@MainActor
private struct ProfileEditor: View {
    @EnvironmentObject var store: MonitorStore
    @Environment(\.dismiss) var dismiss
    @State private var name: String
    @State private var avatar: String
    init(profile: Profile?) {
        _name = State(initialValue: profile?.name ?? "")
        _avatar = State(initialValue: profile?.avatar ?? "")
    }
    var body: some View {
        VStack(spacing: 22) {
            Text("个人资料").font(.custom("MiSans-Regular", size: 25)).fontWeight(.semibold).frame(maxWidth: .infinity, alignment: .leading)
            AvatarView(dataURL: avatar, size: 88)
            HStack { Button("更换头像") { chooseAvatar() }; if !avatar.isEmpty { Button("移除") { avatar = "" } } }
            TextField("名字", text: $name).textFieldStyle(.roundedBorder).controlSize(.large)
            HStack { Button("取消") { dismiss() }; Spacer(); Button("保存") { Task { if await store.saveProfile(name: name, avatar: avatar) { dismiss() } } }.buttonStyle(.borderedProminent).disabled(store.mutating || name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty) }.controlSize(.large)
        }.padding(30).frame(width: 370)
    }
    private func chooseAvatar() {
        let panel = NSOpenPanel()
        panel.allowedContentTypes = [.png, .jpeg, .heic]
        panel.allowsMultipleSelection = false
        guard panel.runModal() == .OK, let url = panel.url,
              let size = try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize, size <= 20 * 1024 * 1024,
              let original = NSImage(contentsOf: url), original.size.width > 0, original.size.height > 0,
              let bitmap = NSBitmapImageRep(bitmapDataPlanes: nil, pixelsWide: 256, pixelsHigh: 256, bitsPerSample: 8, samplesPerPixel: 4, hasAlpha: true, isPlanar: false, colorSpaceName: .deviceRGB, bytesPerRow: 0, bitsPerPixel: 0),
              let context = NSGraphicsContext(bitmapImageRep: bitmap) else { store.notice = "无法读取这张图片"; return }
        NSGraphicsContext.saveGraphicsState()
        NSGraphicsContext.current = context
        let side = min(original.size.width, original.size.height)
        original.draw(in: NSRect(x: 0, y: 0, width: 256, height: 256), from: NSRect(x: (original.size.width - side) / 2, y: (original.size.height - side) / 2, width: side, height: side), operation: .copy, fraction: 1)
        NSGraphicsContext.restoreGraphicsState()
        guard let data = bitmap.representation(using: .png, properties: [:]) else { return }
        avatar = "data:image/png;base64," + data.base64EncodedString()
    }
}

@MainActor
private struct DevPreviewCardView: View {
    let items: [DevPreviewItem]
    let computer: Computer
    let matchedTask: Bool
    @ObservedObject var store: MonitorStore
    let onPrefillPrompt: ((String) -> Void)?

    var body: some View {
        GlassCard {
            VStack(alignment: .leading, spacing: 13) {
                HStack {
                    Label("本地开发预览", systemImage: "globe")
                        .font(.custom("MiSans-Regular", size: 17))
                        .fontWeight(.semibold)
                    Spacer()
                    Text(matchedTask && items.first?.matchedProject == true ? "当前项目监听端口" : "电脑活跃开发端口")
                        .font(.custom("MiSans-Regular", size: 12))
                        .foregroundStyle(.secondary)
                }
                DevPreviewRowsView(items: items, computer: computer, store: store, onPrefillPrompt: onPrefillPrompt)
            }
        }
    }
}

@MainActor
private struct DevPreviewRowsView: View {
    let items: [DevPreviewItem]
    let computer: Computer
    @ObservedObject var store: MonitorStore
    let onPrefillPrompt: ((String) -> Void)?

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            ForEach(items) { item in
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 12) {
                        previewInfoBlock(for: item)
                            .frame(minWidth: 165, alignment: .leading)
                        Spacer(minLength: 8)
                        previewActionButtons(for: item, fixedHorizontal: true)
                    }

                    VStack(alignment: .leading, spacing: 8) {
                        previewInfoBlock(for: item)
                        FlowWrapLayout(hSpacing: 6, vSpacing: 6) {
                            previewActionButtons(for: item, fixedHorizontal: true)
                        }
                    }
                }
                .padding(10)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Color.primary.opacity(0.035), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
            }
        }
    }

    private func previewInfoBlock(for item: DevPreviewItem) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(verbatim: "端口 :\(item.port)")
                .font(.custom("MiSans-Regular", size: 13.5))
                .fontWeight(.medium)
                .lineLimit(1)
            Text(item.subtitle)
                .font(.custom("MiSans-Regular", size: 12))
                .foregroundStyle(item.openURL == nil ? Color.orange : Color.secondary)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    @ViewBuilder
    private func previewActionButtons(for item: DevPreviewItem, fixedHorizontal: Bool) -> some View {
        if let shareURL = item.shareURL, item.localMachine {
            Button("复制真机链接") {
                NSPasteboard.general.clearContents()
                NSPasteboard.general.setString(shareURL, forType: .string)
                store.notice = "已复制真机预览地址：\(shareURL)"
            }
            .controlSize(.small)
            .fixedSize(horizontal: fixedHorizontal, vertical: false)
        }
        if let fixPrompt = item.loopbackFixPrompt {
            Button(onPrefillPrompt != nil ? "让 AI 改为 0.0.0.0" : "复制开放指令") {
                if let onPrefillPrompt {
                    onPrefillPrompt(fixPrompt)
                } else {
                    NSPasteboard.general.clearContents()
                    NSPasteboard.general.setString(fixPrompt, forType: .string)
                    store.notice = "已复制改为绑定 0.0.0.0 的提示指令"
                }
            }
            .controlSize(.small)
            .fixedSize(horizontal: fixedHorizontal, vertical: false)
        }
        if let openURL = item.openURL {
            Button(item.buttonLabel) {
                _ = store.openDevPreview(openURL, allowLoopback: computer.local)
            }
            .buttonStyle(.borderedProminent)
            .controlSize(.small)
            .fixedSize(horizontal: fixedHorizontal, vertical: false)
        }
    }
}

@MainActor
struct NewTaskSheet: View {
    @ObservedObject var store: MonitorStore
    let preferredDeviceId: String?
    var preferredProjectId: String? = nil
    var handoff: TaskHandoffPayload? = nil
    let onCreated: (String) -> Void
    @Environment(\.dismiss) private var dismiss

    @State private var selectedDeviceId = ""
    @State private var selectedProjectId = ""
    @State private var selectedTool = "codex"
    @State private var userPickedTool = false
    @State private var prompt = ""
    @State private var draftImages: [DraftImageAttachment] = []
    @State private var submitting = false
    @State private var statusMessage = ""
    @State private var statusIsWarning = false

    private var onlineComputers: [Computer] {
        store.fresh ? store.devices.filter(\.online) : []
    }
    private var activeComputer: Computer? {
        onlineComputers.first(where: { $0.id == selectedDeviceId }) ?? onlineComputers.first
    }
    private var projects: [ProjectSummary] {
        DevPreviewPolicy.verifiedProjects(for: activeComputer)
    }
    private var activeProject: ProjectSummary? {
        projects.first(where: { $0.id == selectedProjectId })
    }
    private var supportedTools: [String] {
        DevPreviewPolicy.supportedTools(for: activeComputer)
    }
    private var advisor: ToolAdvisorRecommendation {
        let exclude = (handoff != nil && supportedTools.count > 1) ? handoff?.sourceTool : nil
        return UsageAdvisorPolicy.evaluate(
            usage: store.usage,
            deviceId: activeComputer?.id,
            supportedTools: supportedTools,
            projectTools: activeProject?.tools ?? [],
            excludeTool: exclude
        )
    }
    private var displayedAdvisorSummary: String {
        if store.usage != nil, !advisor.advisorSummary.isEmpty {
            return advisor.advisorSummary
        }
        if let hSummary = handoff?.advisorSummary, !hSummary.isEmpty {
            return hSummary
        }
        return advisor.advisorSummary
    }
    private var displayedToolBadges: [(tool: String, state: String, badge: String)] {
        if store.usage != nil {
            return advisor.tools.compactMap { item in
                guard !item.badge.isEmpty, !(item.state == "unobserved" && item.badge == "就绪") else { return nil }
                return (item.tool, item.state, item.badge)
            }
        }
        return (handoff?.toolAdvice ?? []).compactMap { item in
            guard !item.badge.isEmpty, !(item.state == "unobserved" && item.badge == "就绪") else { return nil }
            return (item.tool, item.state, item.badge)
        }
    }
    private func advisorTint(for state: String) -> Color {
        switch state {
        case "exhausted": return .red
        case "overpace": return .orange
        case "healthy": return .accentColor
        default: return .secondary
        }
    }
    private var canSubmit: Bool {
        !submitting
            && activeComputer != nil
            && supportedTools.contains(selectedTool)
            && MonitorSecurity.matches(selectedProjectId, "[0-9a-f]{24}")
            && (!prompt.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || !draftImages.isEmpty)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text(handoff == nil ? "新建远程任务" : "跨工具转交任务")
                .font(.custom("MiSans-Regular", size: 22))
                .fontWeight(.semibold)
            Text(handoff.map {
                "源自 \(MonitorTask.brand(for: $0.sourceTool)) · 已自动提取会话上下文与最新进度摘要，可切换至额度更充裕的工具无缝接续。"
            } ?? "无需提前在电脑打开终端窗口：选择在线电脑与历史活跃项目目录，发送首条指令即可启动全新会话。")
                .font(.custom("MiSans-Regular", size: 13))
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)

            if onlineComputers.isEmpty {
                Text("当前没有在线的已连接电脑，请先开启目标电脑的同步服务后再试。")
                    .font(.custom("MiSans-Regular", size: 13.5))
                    .foregroundStyle(.orange)
                    .padding(.vertical, 12)
            } else {
                Picker("目标电脑", selection: $selectedDeviceId) {
                    ForEach(onlineComputers) { dev in
                        Text(dev.local ? "\(dev.name)（这台电脑）" : "\(dev.name) · \(dev.platform)").tag(dev.id)
                    }
                }
                .disabled(submitting)
                .onChange(of: selectedDeviceId) { _, _ in syncSelectionForDevice() }

                if projects.isEmpty {
                    Text("这台电脑暂未同步到历史活跃项目目录；先在电脑端对应文件夹打开一次工具会话后即可在此选用。")
                        .font(.custom("MiSans-Regular", size: 12.5))
                        .foregroundStyle(.orange)
                        .fixedSize(horizontal: false, vertical: true)
                } else {
                    Picker("项目目录", selection: $selectedProjectId) {
                        ForEach(projects) { proj in
                            Text(proj.name).tag(proj.id)
                        }
                    }
                    .disabled(submitting)
                }

                if supportedTools.isEmpty {
                    Text("这台电脑尚未开启「结果、文件与回复」同步模式，或未安装可用的 Codex / Claude Code / Antigravity 命令程序。")
                        .font(.custom("MiSans-Regular", size: 12.5))
                        .foregroundStyle(.orange)
                        .fixedSize(horizontal: false, vertical: true)
                } else {
                    Picker("编程工具", selection: Binding(
                        get: { selectedTool },
                        set: { next in
                            userPickedTool = true
                            selectedTool = next
                        }
                    )) {
                        ForEach(supportedTools, id: \.self) { t in
                            Text(MonitorTask.brand(for: t)).tag(t)
                        }
                    }
                    .pickerStyle(.segmented)
                    .disabled(submitting)

                    let badges = displayedToolBadges
                    if !badges.isEmpty || !displayedAdvisorSummary.isEmpty {
                        VStack(alignment: .leading, spacing: 6) {
                            if !badges.isEmpty {
                                FlowWrapLayout(hSpacing: 6, vSpacing: 6) {
                                    ForEach(badges, id: \.tool) { item in
                                        let tint = advisorTint(for: item.state)
                                        HStack(spacing: 4) {
                                            BrandIcon(tool: item.tool, size: 12)
                                            Text("\(MonitorTask.brand(for: item.tool)) · \(item.badge)")
                                                .font(.custom("MiSans-Regular", size: 11))
                                                .fontWeight(.medium)
                                                .foregroundStyle(tint)
                                                .lineLimit(1)
                                        }
                                        .padding(.horizontal, 8)
                                        .padding(.vertical, 3)
                                        .background(tint.opacity(0.11), in: Capsule())
                                        .fixedSize(horizontal: true, vertical: false)
                                    }
                                }
                            }
                            if !displayedAdvisorSummary.isEmpty {
                                HStack(spacing: 7) {
                                    Image(systemName: "sparkles")
                                        .font(.system(size: 11.5, weight: .semibold))
                                        .foregroundStyle(Color.accentColor)
                                    Text("调度参谋 · \(displayedAdvisorSummary)")
                                        .font(.custom("MiSans-Regular", size: 12))
                                        .foregroundStyle(.secondary)
                                        .fixedSize(horizontal: false, vertical: true)
                                }
                            }
                        }
                        .padding(.horizontal, 11)
                        .padding(.vertical, 8)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(Color.accentColor.opacity(0.08), in: RoundedRectangle(cornerRadius: 9, style: .continuous))
                    }
                }

                VStack(alignment: .leading, spacing: 6) {
                    HStack {
                        Text(handoff == nil ? "首条任务指令" : "接续上下文与下一步指令")
                            .font(.custom("MiSans-Regular", size: 12.5))
                            .foregroundStyle(.secondary)
                        Spacer()
                        Button {
                            chooseNewTaskImages()
                        } label: {
                            Label(draftImages.isEmpty ? "附带图片" : "附带图片 (\(draftImages.count))", systemImage: "photo.badge.plus")
                                .font(.custom("MiSans-Regular", size: 12))
                        }
                        .controlSize(.small)
                        .disabled(submitting || draftImages.count >= QuickReplySuggestionPolicy.maxAttachments)
                    }
                    if !draftImages.isEmpty {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(draftImages) { img in
                                    HStack(spacing: 5) {
                                        Image(systemName: "photo").font(.system(size: 11)).foregroundStyle(Color.accentColor)
                                        Text(img.label).font(.custom("MiSans-Regular", size: 11.5))
                                        if !submitting {
                                            Button {
                                                draftImages.removeAll(where: { $0.id == img.id })
                                            } label: {
                                                Image(systemName: "xmark.circle.fill").font(.system(size: 12)).foregroundStyle(.secondary)
                                            }
                                            .buttonStyle(.plain)
                                        }
                                    }
                                    .padding(.horizontal, 9)
                                    .padding(.vertical, 4)
                                    .background(Color.primary.opacity(0.06), in: Capsule())
                                }
                            }
                        }
                    }
                    TextEditor(text: $prompt)
                        .font(.custom("MiSans-Regular", size: 13.5))
                        .scrollContentBackground(.hidden)
                        .padding(8)
                        .frame(minHeight: 96, maxHeight: 170)
                        .background(Color.primary.opacity(0.045), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                        .disabled(submitting)
                }

                if !statusMessage.isEmpty {
                    Text(statusMessage)
                        .font(.custom("MiSans-Regular", size: 12.5))
                        .foregroundStyle(statusIsWarning ? Color.orange : Color.accentColor)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }

            HStack {
                Button("取消") { dismiss() }
                    .keyboardShortcut(.cancelAction)
                Spacer()
                if !onlineComputers.isEmpty {
                    if submitting { ProgressView().controlSize(.small) }
                    Button(submitting ? "正在启动…" : (handoff == nil ? "启动新任务" : "转交并启动")) {
                        Task { await submit() }
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(!canSubmit)
                }
            }
            .controlSize(.large)
        }
        .padding(26)
        .frame(width: 500)
        .onAppear {
            let targetDev = preferredDeviceId ?? handoff?.deviceId
            if let targetDev, onlineComputers.contains(where: { $0.id == targetDev }) {
                selectedDeviceId = targetDev
            } else if let first = onlineComputers.first {
                selectedDeviceId = first.id
            }
            if let targetProj = preferredProjectId ?? handoff?.projectId, !targetProj.isEmpty {
                selectedProjectId = targetProj
            }
            if prompt.isEmpty, let hp = handoff?.handoffPrompt, !hp.isEmpty {
                prompt = hp
            }
            syncSelectionForDevice(applyRecommendation: true)
            if store.usage == nil {
                Task { await store.refreshUsage() }
            }
        }
        .onChange(of: advisor.recommendedTool) { _, newRec in
            if !userPickedTool, handoff == nil, !newRec.isEmpty, supportedTools.contains(newRec) {
                selectedTool = newRec
            }
        }
    }

    private func syncSelectionForDevice(applyRecommendation: Bool = false) {
        let projs = projects
        if !projs.contains(where: { $0.id == selectedProjectId }) {
            selectedProjectId = projs.first?.id ?? ""
        }
        let tools = supportedTools
        if applyRecommendation || !tools.contains(selectedTool) {
            if let hRec = handoff?.recommendedTool, tools.contains(hRec) {
                selectedTool = hRec
            } else if !advisor.recommendedTool.isEmpty, tools.contains(advisor.recommendedTool) {
                selectedTool = advisor.recommendedTool
            } else if let projTools = activeProject?.tools ?? projs.first?.tools,
                      let match = projTools.first(where: { tools.contains($0) }) {
                selectedTool = match
            } else if let first = tools.first {
                selectedTool = first
            }
        }
    }

    private func submit() async {
        guard canSubmit, let comp = activeComputer else { return }
        submitting = true
        statusIsWarning = false
        statusMessage = "正在向电脑发送新建任务请求…"
        let outcome = await store.startNewTask(
            deviceId: comp.id,
            projectId: selectedProjectId,
            tool: selectedTool,
            prompt: prompt,
            images: draftImages,
            onProgress: { msg in
                statusIsWarning = false
                statusMessage = msg
            }
        )
        if let createdId = outcome.createdTaskId, !createdId.isEmpty {
            dismiss()
            onCreated(createdId)
            return
        }
        submitting = false
        if let err = outcome.error, !err.isEmpty {
            statusIsWarning = true
            statusMessage = err
        }
    }

    private func chooseNewTaskImages() {
        let rem = QuickReplySuggestionPolicy.maxAttachments - draftImages.count
        guard rem > 0 else { return }
        let panel = NSOpenPanel()
        panel.allowedContentTypes = [.png, .jpeg, .webP]
        panel.allowsMultipleSelection = rem > 1
        guard panel.runModal() == .OK else { return }
        for url in panel.urls.prefix(rem) {
            if let encoded = TaskDetailModel.encodeImageAttachment(from: url, index: draftImages.count + 1) {
                draftImages.append(encoded)
            } else {
                statusIsWarning = true
                statusMessage = "无法读取或压缩所选图片"
            }
        }
    }
}

@MainActor
struct WorkspaceActionsCardView: View {
    @ObservedObject var model: TaskDetailModel
    @State private var confirmCheckpoint = false
    @State private var confirmStash = false

    private var status: WorkspaceActionStatus? { model.workspaceActions }
    private var latest: WorkspaceActionRecord? { status?.latest }
    private var inFlight: Bool {
        model.workspaceActionBusy || ["queued", "dispatching", "running"].contains(latest?.state ?? "")
    }
    private var canStatus: Bool {
        !inFlight && (status?.statusAvailable ?? true)
    }
    private var canMutate: Bool {
        !inFlight && (status?.available == true)
    }

    private var latestTint: Color {
        guard let latest else { return .secondary }
        if ["queued", "dispatching", "running"].contains(latest.state) { return .accentColor }
        if latest.state == "succeeded" && latest.passed != false { return .green }
        if latest.state == "failed" { return .orange }
        return .secondary
    }

    var body: some View {
        GlassCard {
            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 8) {
                    Image(systemName: "checkmark.shield")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(Color.accentColor)
                    Text("验证与检查点")
                        .font(.custom("MiSans-Regular", size: 15))
                        .fontWeight(.semibold)
                    Spacer()
                    if inFlight {
                        ProgressView().controlSize(.small)
                    }
                }

                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 8) {
                        statusActionButton.fixedSize(horizontal: true, vertical: false)
                        runTestsActionButton.fixedSize(horizontal: true, vertical: false)
                        checkpointActionButton.fixedSize(horizontal: true, vertical: false)
                        stashActionButton.fixedSize(horizontal: true, vertical: false)
                    }

                    Grid(alignment: .leading, horizontalSpacing: 8, verticalSpacing: 8) {
                        GridRow {
                            statusActionButton
                            runTestsActionButton
                        }
                        GridRow {
                            checkpointActionButton
                            stashActionButton
                        }
                    }
                }

                if status == nil {
                    Text("正在同步工作区验证与 Git 状态…")
                        .font(.custom("MiSans-Regular", size: 11.5))
                        .foregroundStyle(.secondary)
                } else if status?.available == false, let reason = status?.reason, !reason.isEmpty {
                    Text(reason)
                        .font(.custom("MiSans-Regular", size: 11.5))
                        .foregroundStyle(.secondary)
                }

                if !model.workspaceActionFeedback.isEmpty {
                    Text(model.workspaceActionFeedback)
                        .font(.custom("MiSans-Regular", size: 12))
                        .foregroundStyle(.orange)
                }

                if let latest {
                    VStack(alignment: .leading, spacing: 8) {
                        HStack(spacing: 6) {
                            Circle().fill(latestTint).frame(width: 7, height: 7)
                            Text(latest.summary ?? latest.actionLabel ?? latest.action)
                                .font(.custom("MiSans-Regular", size: 12.5))
                                .fontWeight(.medium)
                                .foregroundStyle(latestTint == .secondary ? Color.primary : latestTint)
                            Spacer()
                        }

                        if let output = latest.output, !output.isEmpty {
                            ScrollView {
                                Text(output)
                                    .font(.system(size: 11.5, design: .monospaced))
                                    .textSelection(.enabled)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                            }
                            .frame(maxHeight: 165)
                            .padding(10)
                            .background(Color.primary.opacity(0.05), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                        } else if status?.syncOutput == false, latest.state == "succeeded" || latest.state == "failed" {
                            Text("开启「结果、文件与回复」同步后可在此查看完整测试与 Git 输出。")
                                .font(.custom("MiSans-Regular", size: 11.5))
                                .foregroundStyle(.secondary)
                        }

                        if latest.action == "run_tests" && latest.state == "failed" {
                            Button("填入会话让代理修复 →") {
                                let out = (latest.output ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                                let snippet = out.isEmpty ? "" : "\n\n```\n\(String(out.suffix(1400)))\n```"
                                model.draft = "刚才运行测试未通过（\(latest.summary ?? "测试失败")），请定位原因并修复：\(snippet)"
                            }
                            .buttonStyle(.borderless)
                            .controlSize(.small)
                        }
                    }
                    .padding(11)
                    .background(Color.primary.opacity(0.03), in: RoundedRectangle(cornerRadius: 11, style: .continuous))
                }
            }
        }
        .confirmationDialog("创建本地 Git 检查点？", isPresented: $confirmCheckpoint, titleVisibility: .visible) {
            Button("保存本地检查点") {
                Task { await model.runWorkspaceAction("git_checkpoint", label: "macOS 工作台检查点") }
            }
            Button("取消", role: .cancel) {}
        } message: {
            Text("仅在本地 Git 仓库生成安全提交（自动跳过 .env / 密钥等敏感文件，绝不向远端 push）。")
        }
        .confirmationDialog("安全暂存回退未提交改动？", isPresented: $confirmStash, titleVisibility: .visible) {
            Button("暂存并回退工作区", role: .destructive) {
                Task { await model.runWorkspaceAction("git_stash", label: "macOS 安全暂存回退") }
            }
            Button("取消", role: .cancel) {}
        } message: {
            Text("将当前未提交变更安全收起至本地 git stash（随时可在电脑端 git stash pop 无损恢复）。")
        }
    }

    private var statusActionButton: some View {
        Button {
            Task { await model.runWorkspaceAction("git_status") }
        } label: {
            Label("状态", systemImage: "arrow.triangle.branch")
        }
        .buttonStyle(.bordered)
        .controlSize(.small)
        .disabled(!canStatus)
    }

    private var runTestsActionButton: some View {
        Button {
            Task { await model.runWorkspaceAction("run_tests") }
        } label: {
            Label("一键跑测", systemImage: "play.fill")
        }
        .buttonStyle(.borderedProminent)
        .controlSize(.small)
        .disabled(!canMutate)
    }

    private var checkpointActionButton: some View {
        Button {
            confirmCheckpoint = true
        } label: {
            Label("本地检查点", systemImage: "checkmark.circle")
        }
        .buttonStyle(.bordered)
        .controlSize(.small)
        .disabled(!canMutate)
    }

    private var stashActionButton: some View {
        Button {
            confirmStash = true
        } label: {
            Label("暂存回退", systemImage: "arrow.uturn.backward")
        }
        .buttonStyle(.bordered)
        .controlSize(.small)
        .disabled(!canMutate)
    }
}

@MainActor
struct MenuBarQuickView: View {
    @EnvironmentObject private var store: MonitorStore
    @Environment(\.openWindow) private var openWindow

    private var activeTasks: [MonitorTask] {
        let isFresh = store.fresh
        let candidates = store.tasks.filter { !$0.archived && $0.matches(tool: .all, scope: .active, fresh: isFresh) }
        return candidates.sorted { lhs, rhs in
            func rank(_ t: MonitorTask) -> Int {
                switch isFresh && t.stale != true ? t.effectiveStatus : t.status {
                case "waiting": return 0
                case "error": return 1
                case "running": return 2
                default: return 3
                }
            }
            let rL = rank(lhs), rR = rank(rhs)
            if rL != rR { return rL < rR }
            let dL = lhs.updatedAt.flatMap(MonitorDate.parse) ?? .distantPast
            let dR = rhs.updatedAt.flatMap(MonitorDate.parse) ?? .distantPast
            return dL > dR
        }
    }

    private var lowestQuotaSummary: String {
        guard let providers = store.usage?.providers else { return "额度待同步" }
        let now = Date()
        var lowest: (tool: String, rem: Double)? = nil
        for p in providers {
            for q in p.quotas where !q.stale && !q.isExpired(now: now) {
                guard let rem = q.remaining, rem.isFinite else { continue }
                if lowest == nil || rem < lowest!.rem {
                    lowest = (p.tool, rem)
                }
            }
        }
        guard let lowest else { return "额度就绪" }
        return "\(MonitorTask.brand(for: lowest.tool)) 最低余 \(Int(lowest.rem.rounded()))%"
    }

    private var todayTokensSummary: String {
        guard let providers = store.usage?.providers else { return "今日 —" }
        let values = providers.compactMap(\.todayTokens)
        guard !values.isEmpty else { return "今日 —" }
        let sum = values.reduce(Int64(0), +)
        return "今日 \(UsageFormat.compact(sum)) Token"
    }

    private func focusMainWorkbench() {
        openWindow(id: "main")
        NSApplication.shared.activate(ignoringOtherApps: true)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 8) {
                Circle()
                    .fill(store.connected && store.fresh ? Color.green : Color.secondary)
                    .frame(width: 7, height: 7)
                Text("Monitor")
                    .font(.custom("MiSans-Regular", size: 14))
                    .fontWeight(.semibold)
                Text(store.connected
                     ? (store.eventStreamConnected ? "实时推送 · \(store.onlineCount) 台在线" : "\(store.onlineCount) 台在线")
                     : "未登录")
                    .font(.custom("MiSans-Regular", size: 11.5))
                    .foregroundStyle(.secondary)
                Spacer()
                if store.connected {
                    Button {
                        Task {
                            await store.refresh()
                            await store.refreshUsage()
                        }
                    } label: {
                        Image(systemName: "arrow.clockwise")
                            .font(.system(size: 11.5, weight: .semibold))
                    }
                    .buttonStyle(.plain)
                    .disabled(store.refreshing)
                    .help("立即同步")
                }
            }

            if !store.connected {
                Text("请先打开主工作台完成扫码或浏览器配对连接。")
                    .font(.custom("MiSans-Regular", size: 12))
                    .foregroundStyle(.secondary)
                    .padding(.vertical, 6)
            } else {
                HStack(spacing: 8) {
                    Label(lowestQuotaSummary, systemImage: "gauge.with.dots.needle.50percent")
                        .lineLimit(1)
                    Spacer(minLength: 6)
                    Text(todayTokensSummary)
                        .monospacedDigit()
                        .lineLimit(1)
                }
                .font(.custom("MiSans-Regular", size: 11.5))
                .foregroundStyle(.secondary)
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .background(Color.primary.opacity(0.05), in: RoundedRectangle(cornerRadius: 8, style: .continuous))

                Divider()

                if activeTasks.isEmpty {
                    Text("当前没有运行中或待处理的活跃任务")
                        .font(.custom("MiSans-Regular", size: 12))
                        .foregroundStyle(.secondary)
                        .frame(maxWidth: .infinity, alignment: .center)
                        .padding(.vertical, 14)
                } else {
                    VStack(alignment: .leading, spacing: 8) {
                        ForEach(Array(activeTasks.prefix(6))) { task in
                            let pendingReq = (store.fresh && task.effectiveStatus == "waiting")
                                ? store.activePendingRequest(for: task.id)
                                : nil
                            let sendingQuick = store.quickDecisionSendingIds.contains(task.id)

                            VStack(alignment: .leading, spacing: 6) {
                                HStack(spacing: 8) {
                                    BrandIcon(tool: task.tool, size: 20)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(task.title)
                                            .font(.custom("MiSans-Regular", size: 12.5))
                                            .fontWeight(.medium)
                                            .lineLimit(1)
                                        HStack(spacing: 6) {
                                            StatusBadge(task: task, fresh: store.fresh)
                                            if let proj = task.project, !proj.isEmpty {
                                                Text("· \(ProjectGroupPolicy.shortProjectLabel(proj))")
                                                    .font(.custom("MiSans-Regular", size: 11))
                                                    .foregroundStyle(.secondary)
                                                    .lineLimit(1)
                                            }
                                        }
                                    }
                                    Spacer(minLength: 0)
                                }

                                if let req = pendingReq, req.kind == "approval", req.state == "pending" {
                                    let rawOp = (req.operation ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                                    let requiresFullReview = rawOp.isEmpty || rawOp.contains("\n") || rawOp.contains("\r") || rawOp.count > 56
                                    if !rawOp.isEmpty {
                                        Text(rawOp)
                                            .font(.system(size: 11, design: .monospaced))
                                            .foregroundStyle(.secondary)
                                            .lineLimit(1)
                                            .padding(.leading, 28)
                                    }
                                    HStack(spacing: 6) {
                                        Button(sendingQuick ? "处理中…" : (requiresFullReview ? "查看并批准…" : "✓ 允许一次")) {
                                            if requiresFullReview {
                                                focusMainWorkbench()
                                            } else {
                                                Task { await store.submitQuickApproval(task: task, request: req, allowOnce: true) }
                                            }
                                        }
                                        .buttonStyle(.borderedProminent)
                                        .controlSize(.small)
                                        .disabled(sendingQuick)

                                        Button("✕ 拒绝") {
                                            Task { await store.submitQuickApproval(task: task, request: req, allowOnce: false) }
                                        }
                                        .buttonStyle(.bordered)
                                        .controlSize(.small)
                                        .disabled(sendingQuick)
                                    }
                                    .padding(.leading, 28)
                                } else if let req = pendingReq, req.kind == "question", req.state == "pending" {
                                    Button("待回答问题 · 打开工作台处理 →") {
                                        focusMainWorkbench()
                                    }
                                    .buttonStyle(.borderless)
                                    .controlSize(.small)
                                    .padding(.leading, 28)
                                }
                            }
                            .padding(8)
                            .background(Color.primary.opacity(0.04), in: RoundedRectangle(cornerRadius: 9, style: .continuous))
                        }
                    }
                }
            }

            Divider()

            HStack {
                Button("打开工作台") {
                    focusMainWorkbench()
                }
                .buttonStyle(.borderedProminent)
                .controlSize(.small)
                Spacer()
                Button("退出") {
                    NSApplication.shared.terminate(nil)
                }
                .buttonStyle(.borderless)
                .controlSize(.small)
                .foregroundStyle(.secondary)
            }
        }
        .padding(14)
        .frame(width: 340)
        .onAppear {
            if store.connected {
                if store.usage == nil {
                    Task { await store.refreshUsage() }
                }
                Task { await store.refreshPendingControlsForWaitingTasks(force: false) }
            }
        }
    }
}

@MainActor
private struct TaskLiveStreamSectionView: View {
    @ObservedObject var model: TaskDetailModel
    let liveTask: MonitorTask
    let syncOutput: Bool

    var body: some View {
        if !syncOutput {
            EmptyView()
        } else if model.streamAvailable && !model.streamItems.isEmpty {
            VStack(alignment: .leading, spacing: 10) {
                if !model.liveActivity.isEmpty {
                    HStack(spacing: 8) {
                        ProgressView().controlSize(.small)
                        Text(model.liveActivity)
                            .font(.custom("MiSans-Regular", size: 12))
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                        Spacer()
                        if !model.streamModel.isEmpty {
                            Text(UsageFormat.modelName(model.streamModel))
                                .font(.custom("MiSans-Regular", size: 11))
                                .foregroundStyle(.secondary)
                        }
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(Color.accentColor.opacity(0.08), in: RoundedRectangle(cornerRadius: 9, style: .continuous))
                }

                if model.streamCollapsed {
                    HStack(spacing: 10) {
                        Image(systemName: "rectangle.compress.vertical")
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundStyle(.secondary)
                        Text("已收起 \(model.streamItems.count) 条实时对话与工具执行记录")
                            .font(.custom("MiSans-Regular", size: 12.5))
                            .foregroundStyle(.secondary)
                        Spacer()
                        Button("展开对话") {
                            model.streamCollapsed = false
                        }
                        .buttonStyle(.bordered)
                        .controlSize(.small)
                    }
                    .padding(14)
                    .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 11, style: .continuous))
                    .overlay { RoundedRectangle(cornerRadius: 11, style: .continuous).strokeBorder(.quaternary, lineWidth: 0.7) }
                } else {
                    if model.historyTruncated {
                        Text("较早对话已折叠，仅展示近期实时执行流")
                            .font(.custom("MiSans-Regular", size: 11.5))
                            .foregroundStyle(.secondary)
                            .padding(.horizontal, 4)
                    }
                    ForEach(model.streamItems) { item in
                        StreamItemCardView(item: item, tool: liveTask.tool, model: model)
                    }
                }
            }
        } else if !model.streamReason.isEmpty && model.result?.available != true {
            HStack(spacing: 8) {
                if model.streamLoading { ProgressView().controlSize(.small) }
                Text(model.streamReason)
                    .font(.custom("MiSans-Regular", size: 12.5))
                    .foregroundStyle(.secondary)
                Spacer()
            }
            .padding(14)
            .background(Color.primary.opacity(0.035), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
        }
    }
}

@MainActor
private struct StreamItemCardView: View {
    let item: StreamItem
    let tool: String
    @ObservedObject var model: TaskDetailModel

    private var expanded: Bool { model.expandedStreamIds.contains(item.id) }
    private var loadedDetail: StreamItemDetail? { model.loadedStreamDetails[item.id] }
    private var loadingDetail: Bool { model.loadingStreamDetailIds.contains(item.id) }

    var body: some View {
        switch item.kind {
        case "user":
            userBubble
        case "assistant":
            assistantBlock
        case "reasoning":
            reasoningPod
        case "explore":
            explorePod
        case "edit":
            editPod
        case "command":
            commandPod
        case "plan":
            planPod
        case "error":
            errorPod
        default:
            toolPod
        }
    }

    private var userBubble: some View {
        HStack {
            Spacer(minLength: 48)
            VStack(alignment: .trailing, spacing: 5) {
                if let text = item.text, !text.isEmpty {
                    Text(text)
                        .font(.custom("MiSans-Regular", size: 13.5))
                        .lineSpacing(4)
                        .textSelection(.enabled)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 10)
                        .background(Color.accentColor.opacity(0.13), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                        .overlay {
                            RoundedRectangle(cornerRadius: 12, style: .continuous)
                                .strokeBorder(Color.accentColor.opacity(0.26), lineWidth: 0.7)
                        }
                }
                if let imgs = item.imageCount, imgs > 0 {
                    Label("附带 \(imgs) 张图片", systemImage: "photo")
                        .font(.custom("MiSans-Regular", size: 11))
                        .foregroundStyle(.secondary)
                }
            }
        }
    }

    private var assistantBlock: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 7) {
                BrandIcon(tool: tool, size: 18)
                Text(MonitorTask.brand(for: tool))
                    .font(.custom("MiSans-Regular", size: 12))
                    .fontWeight(.semibold)
                    .foregroundStyle(.secondary)
                if item.status == "running" {
                    Text("输出中…")
                        .font(.custom("MiSans-Regular", size: 11))
                        .foregroundStyle(Color.accentColor)
                }
                Spacer()
            }
            let bodyText = loadedDetail?.content ?? item.text ?? ""
            if !bodyText.isEmpty {
                Text(bodyText)
                    .font(.custom("MiSans-Regular", size: 13.5))
                    .lineSpacing(5)
                    .textSelection(.enabled)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            if item.hasFull == true && loadedDetail == nil {
                loadFullButton
            }
        }
        .padding(14)
        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay { RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(.quaternary, lineWidth: 0.7) }
    }

    private var reasoningPod: some View {
        VStack(alignment: .leading, spacing: 6) {
            Button {
                model.toggleStreamItemExpanded(item.id)
            } label: {
                HStack(spacing: 7) {
                    Image(systemName: "sparkles")
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(.secondary)
                    Text(item.summary?.isEmpty == false ? item.summary! : "思考推理过程")
                        .font(.custom("MiSans-Regular", size: 12))
                        .foregroundStyle(.secondary)
                        .lineLimit(expanded ? 3 : 1)
                    Spacer()
                    Image(systemName: expanded ? "chevron.up" : "chevron.down")
                        .font(.system(size: 10, weight: .semibold))
                        .foregroundStyle(.tertiary)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            if expanded {
                let fullText = loadedDetail?.content ?? item.text ?? item.summary ?? ""
                if !fullText.isEmpty {
                    Text(fullText)
                        .font(.custom("MiSans-Regular", size: 12.5))
                        .foregroundStyle(.secondary)
                        .lineSpacing(4)
                        .textSelection(.enabled)
                }
                if item.hasFull == true && loadedDetail == nil {
                    loadFullButton
                }
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background(Color.primary.opacity(0.035), in: RoundedRectangle(cornerRadius: 9, style: .continuous))
    }

    private var explorePod: some View {
        let reads = item.readCount ?? 0
        let searches = item.searchCount ?? 0
        let summaryParts: [String] = [
            reads > 0 ? "读取 \(reads) 个文件" : nil,
            searches > 0 ? "搜索 \(searches) 次" : nil
        ].compactMap { $0 }
        let title = summaryParts.isEmpty ? (item.title ?? "浏览与检索代码") : summaryParts.joined(separator: " · ")

        return VStack(alignment: .leading, spacing: 6) {
            Button {
                model.toggleStreamItemExpanded(item.id)
            } label: {
                HStack(spacing: 7) {
                    Image(systemName: "magnifyingglass")
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(.secondary)
                    Text(title)
                        .font(.custom("MiSans-Regular", size: 12))
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                    Spacer()
                    if let steps = item.steps, !steps.isEmpty {
                        Image(systemName: expanded ? "chevron.up" : "chevron.down")
                            .font(.system(size: 10, weight: .semibold))
                            .foregroundStyle(.tertiary)
                    }
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            if expanded, let steps = item.steps, !steps.isEmpty {
                Divider()
                VStack(alignment: .leading, spacing: 4) {
                    ForEach(steps) { step in
                        HStack(spacing: 6) {
                            Image(systemName: step.isRead == true ? "doc.text" : "magnifyingglass")
                                .font(.system(size: 10))
                                .foregroundStyle(.tertiary)
                            Text(step.label ?? "")
                                .font(.system(size: 11.5, design: .monospaced))
                                .lineLimit(1)
                                .truncationMode(.middle)
                            if let detail = step.detail, !detail.isEmpty {
                                Text(detail)
                                    .font(.custom("MiSans-Regular", size: 11))
                                    .foregroundStyle(.tertiary)
                                    .lineLimit(1)
                            }
                        }
                    }
                }
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background(Color.primary.opacity(0.035), in: RoundedRectangle(cornerRadius: 9, style: .continuous))
    }

    private var editPod: some View {
        let hunks = loadedDetail?.hunks ?? item.hunks ?? []
        let adds = item.additions ?? 0
        let dels = item.deletions ?? 0
        return VStack(alignment: .leading, spacing: 8) {
            Button {
                model.toggleStreamItemExpanded(item.id)
            } label: {
                HStack(spacing: 8) {
                    Image(systemName: "pencil.line")
                        .font(.system(size: 11.5, weight: .semibold))
                        .foregroundStyle(Color.accentColor)
                    Text(item.path ?? item.title ?? "修改文件")
                        .font(.system(size: 12, weight: .medium, design: .monospaced))
                        .lineLimit(1)
                        .truncationMode(.middle)
                    Spacer()
                    if adds > 0 {
                        Text("+\(adds)")
                            .font(.system(size: 11.5, weight: .bold, design: .monospaced))
                            .foregroundStyle(.green)
                    }
                    if dels > 0 {
                        Text("-\(dels)")
                            .font(.system(size: 11.5, weight: .bold, design: .monospaced))
                            .foregroundStyle(.red)
                    }
                    if !hunks.isEmpty || item.hasFull == true {
                        Image(systemName: expanded ? "chevron.up" : "chevron.down")
                            .font(.system(size: 10, weight: .semibold))
                            .foregroundStyle(.secondary)
                    }
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            if let err = item.errorText, !err.isEmpty {
                Text(err)
                    .font(.custom("MiSans-Regular", size: 11.5))
                    .foregroundStyle(.red)
            }
            if expanded {
                if !hunks.isEmpty {
                    StreamDiffHunksInlineView(hunks: hunks)
                }
                if item.hasFull == true && loadedDetail == nil {
                    loadFullButton
                }
            }
        }
        .padding(11)
        .background(Color.primary.opacity(0.038), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
    }

    private var commandPod: some View {
        let output = loadedDetail?.content ?? item.previewOutput ?? ""
        return VStack(alignment: .leading, spacing: 7) {
            Button {
                model.toggleStreamItemExpanded(item.id)
            } label: {
                HStack(spacing: 8) {
                    Image(systemName: "terminal")
                        .font(.system(size: 11.5, weight: .semibold))
                        .foregroundStyle(item.status == "failed" ? Color.red : Color.secondary)
                    Text(item.command ?? item.title ?? "终端命令")
                        .font(.system(size: 12, design: .monospaced))
                        .lineLimit(1)
                        .truncationMode(.tail)
                    Spacer()
                    if item.status == "running" {
                        ProgressView().controlSize(.mini)
                    } else if let lines = item.totalLines, lines > 0 {
                        Text("\(lines) 行")
                            .font(.custom("MiSans-Regular", size: 11))
                            .foregroundStyle(.tertiary)
                    }
                    if !output.isEmpty || item.hasFull == true {
                        Image(systemName: expanded ? "chevron.up" : "chevron.down")
                            .font(.system(size: 10, weight: .semibold))
                            .foregroundStyle(.tertiary)
                    }
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            if expanded {
                if !output.isEmpty {
                    ScrollView(.horizontal, showsIndicators: true) {
                        Text(output)
                            .font(.system(size: 11.5, design: .monospaced))
                            .foregroundStyle(.secondary)
                            .textSelection(.enabled)
                            .padding(8)
                    }
                    .background(Color.black.opacity(0.06), in: RoundedRectangle(cornerRadius: 7, style: .continuous))
                }
                if item.hasFull == true && loadedDetail == nil {
                    loadFullButton
                }
            }
        }
        .padding(11)
        .background(Color.primary.opacity(0.038), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
    }

    private var planPod: some View {
        let entries = item.items ?? []
        let doneCount = item.completedCount ?? entries.filter { $0.status == "done" || $0.status == "completed" }.count
        let total = max(item.totalCount ?? entries.count, entries.count)
        return VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 7) {
                Image(systemName: "checklist")
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundStyle(Color.accentColor)
                Text("执行计划")
                    .font(.custom("MiSans-Regular", size: 12.5))
                    .fontWeight(.semibold)
                Spacer()
                if total > 0 {
                    Text("\(doneCount)/\(total)")
                        .font(.system(size: 11.5, weight: .semibold, design: .monospaced))
                        .foregroundStyle(.secondary)
                }
            }
            ForEach(Array(entries.enumerated()), id: \.offset) { _, entry in
                let isDone = entry.status == "done" || entry.status == "completed"
                let isRunning = entry.status == "in_progress" || entry.status == "running"
                HStack(spacing: 7) {
                    Image(systemName: isDone ? "checkmark.circle.fill" : (isRunning ? "record.circle" : "circle"))
                        .font(.system(size: 11.5))
                        .foregroundStyle(isDone ? Color.green : (isRunning ? Color.accentColor : Color.secondary))
                    Text(entry.title ?? "")
                        .font(.custom("MiSans-Regular", size: 12.5))
                        .foregroundStyle(isDone ? .secondary : .primary)
                }
            }
        }
        .padding(12)
        .background(Color.primary.opacity(0.035), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
    }

    private var errorPod: some View {
        HStack(alignment: .top, spacing: 8) {
            Image(systemName: "exclamationmark.triangle.fill")
                .font(.system(size: 12.5))
                .foregroundStyle(.orange)
            VStack(alignment: .leading, spacing: 3) {
                Text(item.title ?? "执行提示")
                    .font(.custom("MiSans-Regular", size: 12.5))
                    .fontWeight(.semibold)
                if let msg = item.text ?? item.summary, !msg.isEmpty {
                    Text(msg)
                        .font(.custom("MiSans-Regular", size: 12))
                        .foregroundStyle(.secondary)
                        .textSelection(.enabled)
                }
            }
            Spacer()
        }
        .padding(12)
        .background(Color.orange.opacity(0.09), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
    }

    private var toolPod: some View {
        HStack(spacing: 8) {
            Image(systemName: "wrench.and.screwdriver")
                .font(.system(size: 11))
                .foregroundStyle(.secondary)
            Text(item.title ?? item.tool ?? "工具调用")
                .font(.custom("MiSans-Regular", size: 12))
                .foregroundStyle(.secondary)
                .lineLimit(1)
            if let sub = item.subtitle, !sub.isEmpty {
                Text("· \(sub)")
                    .font(.custom("MiSans-Regular", size: 11.5))
                    .foregroundStyle(.tertiary)
                    .lineLimit(1)
            }
            Spacer()
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 7)
        .background(Color.primary.opacity(0.03), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
    }

    private var loadFullButton: some View {
        Button {
            Task { await model.fetchStreamItemDetail(item.id) }
        } label: {
            HStack(spacing: 5) {
                if loadingDetail { ProgressView().controlSize(.mini) }
                Text(loadingDetail ? "正在加载完整内容…" : "加载完整输出")
                    .font(.custom("MiSans-Regular", size: 11.5))
            }
        }
        .buttonStyle(.borderless)
        .controlSize(.small)
        .disabled(loadingDetail)
    }
}

@MainActor
private struct StreamDiffHunksInlineView: View {
    let hunks: [DiffHunk]

    var body: some View {
        ScrollView(.horizontal, showsIndicators: true) {
            VStack(alignment: .leading, spacing: 0) {
                ForEach(Array(hunks.enumerated()), id: \.offset) { _, hunk in
                    if !hunk.header.isEmpty {
                        Text(hunk.header)
                            .font(.system(size: 11, design: .monospaced))
                            .foregroundStyle(Color.accentColor)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 2.5)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .background(Color.accentColor.opacity(0.09))
                    }
                    if let lines = hunk.lines {
                        ForEach(Array(lines.enumerated()), id: \.offset) { _, line in
                            let num = line.kind == "del" ? line.oldLine : (line.newLine ?? line.oldLine)
                            let numCol = num.map { String(format: "%4d ", $0) } ?? "     "
                            let pfx = line.kind == "add" ? "+" : (line.kind == "del" ? "-" : " ")
                            Text("\(numCol)\(pfx) \(line.text)")
                                .font(.system(size: 11.2, design: .monospaced))
                                .foregroundStyle(line.kind == "add" ? Color.green : (line.kind == "del" ? Color.red : Color.secondary))
                                .padding(.horizontal, 8)
                                .padding(.vertical, 1.5)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .background(
                                    line.kind == "add" ? Color.green.opacity(0.1)
                                    : (line.kind == "del" ? Color.red.opacity(0.1) : Color.clear)
                                )
                        }
                    }
                }
            }
        }
        .background(Color.primary.opacity(0.03), in: RoundedRectangle(cornerRadius: 7, style: .continuous))
    }
}
