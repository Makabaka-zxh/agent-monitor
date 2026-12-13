using System.ComponentModel;
using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Input;
using System.Windows.Interop;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Media.Imaging;
using System.Windows.Shell;
using System.Windows.Threading;
using Microsoft.Win32;
using MonitorApp.Core;

namespace MonitorApp.UI;

public partial class MainWindow : Window
{
    private enum NavPage { Tasks, Devices, Usage, Account }

    private readonly MonitorController _controller = new();
    private readonly DispatcherTimer _timer;
    private readonly DispatcherTimer _secondTicker;
    private System.Windows.Forms.NotifyIcon? _trayIcon;
    private System.Drawing.Icon? _trayIconSource;
    private bool _allowExit;

    private const double SetupWindowWidth = 660.0;
    private const double SetupWindowHeight = 536.0;
    private const double DefaultWorkspaceWidth = 1180.0;
    private const double DefaultWorkspaceHeight = 768.0;
    private const int WM_SYSCOMMAND = 0x0112;
    private const int SC_MAXIMIZE = 0xF030;

    private NavPage _page = NavPage.Tasks;
    private bool _compactMode;
    private bool _inSetupSmallWindow;
    private bool _inlineOnboardingActive;
    private int _inlineOnboardingPage;
    private InlineOnboardingView? _mountedInlineOnboarding;
    private bool _windowMorphing;
    private double _morphTargetWidth = DefaultWorkspaceWidth;
    private int _compactCardIndex;
    private int _compactSlideDirection;
    private DateTimeOffset _lastCompactWheelAt = DateTimeOffset.MinValue;
    private bool _dwmBackdropActive;
    private double _savedLeft = double.NaN;
    private double _savedTop = double.NaN;
    private double _savedWidth = 1180;
    private double _savedHeight = 768;

    private BitmapSource? _customWallpaper;
    private BingWallpaperInfo? _bingInfo;
    private bool _bingFetching;
    private double _accountScrollOffset;
    private double _usageScrollOffset;
    private double _devicesScrollOffset;
    private string _lastTitleBarSignature = "";
    private string _lastSidebarSignature = "";
    private string _lastTaskListSignature = "";
    private string _lastUsageSignature = "";
    private string _lastDevicesSignature = "";
    private string _lastAccountSignature = "";

    private bool _editingServer;
    private string _serverDraft = "";

    private string? _selectedTaskId;
    private string? _selectedDeviceId;
    private TaskDetailController? _taskDetail;

    // Per-tool Usage state matching macOS UsageView.swift
    private readonly Dictionary<string, string> _selectedQuotaSource = new();
    private readonly Dictionary<string, DateOnly> _selectedUsageWeek = new();
    private readonly Dictionary<string, DateOnly> _selectedUsageDay = new();

    // Persistent controls so typing is never interrupted by background polls
    private bool? _mountedConnectedState;
    private bool? _mountedCompactState;
    private NavPage? _mountedPage;
    private ColumnDefinition? _sidebarColDef;
    private Grid? _sidebarRailBorder;
    private DockPanel? _sidebarDockPanel;
    private StackPanel? _sidebarNavHost;
    private StackPanel? _sidebarBottomHost;
    private ColumnDefinition? _taskListColDef;
    private MainShellPlan? _lastMainPlan;
    private TextBox? _taskSearchBox;
    private TextBlock? _searchMatchSummary;
    private ContentControl? _telemetryDeckHost;
    private ContentControl? _pendingEntryHost;
    private StackPanel? _taskFilterHost;
    private StackPanel? _taskListHost;
    private ContentControl? _taskDetailRightHost;
    private string? _mountedDetailTaskId;
    private string _mountedTaskCardsSignature = "";
    private ContentControl? _taskDetailHeaderCardHost;
    private StackPanel? _taskDetailHeaderHost;
    private StackPanel? _taskDetailCardsHost;
    private StackPanel? _taskDetailInspectorHost;
    private ColumnDefinition? _taskDetailInspectorDivCol;
    private ColumnDefinition? _taskDetailInspectorCol;
    private WrapPanel? _replyQuickChipsHost;
    private WrapPanel? _replyAttachmentsHost;
    private StackPanel? _stagedQueueHost;
    private Button? _replyAttachImgBtn;
    private string _mountedQuickChipsSignature = "";
    private string _mountedAttachmentsSignature = "";
    private string _mountedStagedQueueSignature = "";
    private int _sseSkipTicks;
    private readonly HashSet<string> _expandedDiffFiles = new(StringComparer.Ordinal);
    private bool _diffDefaultInitialized;
    private bool _taskInfoAccordionExpanded;
    private bool _inspectorDrawerOpen;
    private string _taskDetailSubTab = "stream";
    private ScrollViewer? _taskDetailScroll;
    private string _usageTopTab = "quota";
    private string _tokenAnalyticsWindow = "week";
    private Button? _replyModelCapsuleBtn;
    private TextBlock? _replyStatusText;
    private Border? _replyReceiptBadge;
    private TextBlock? _replyReceiptText;
    private TextBlock? _replyAppliedText;
    private TextBox? _replyInputBox;
    private Button? _replySendBtn;
    private ContentControl? _pageBodyHost;
    private readonly Dictionary<string, Dictionary<string, (HashSet<string> Choices, string FreeText)>> _attentionDrafts = new();

    public MainWindow()
    {
        InitializeComponent();

        SyncTheme(applyDwm: false);

        _serverDraft = !string.IsNullOrEmpty(_controller.Origin)
            ? _controller.Origin
            : (ServerOrigin.SuggestedOrigin() ?? "");

        if (!_controller.Connected)
        {
            _inSetupSmallWindow = true;
            Width = SetupWindowWidth;
            Height = SetupWindowHeight;
            MinWidth = SetupWindowWidth;
            MinHeight = 480;
            if (WindowChrome.GetWindowChrome(this) is { } initChrome)
                initChrome.ResizeBorderThickness = new Thickness(0);

            if (!_controller.ReadUiSettings().OnboardingDone && TryGetSelfTestOutputDir() is null)
            {
                _inlineOnboardingActive = true;
                _inlineOnboardingPage = 0;
            }
        }

        SetupSystemTray();

        _controller.StateChanged += OnControllerStateChanged;
        _controller.LoginCompleted += () =>
        {
            if (Dispatcher.CheckAccess()) RestoreMainWindow();
            else _ = Dispatcher.InvokeAsync(RestoreMainWindow);
        };
        _controller.QuotaAlertTriggered += OnQuotaAlertTriggered;
        SystemEvents.UserPreferenceChanged += OnSystemPreferenceChanged;

        _timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(3500) };
        _timer.Tick += async (_, _) => await OnHeartbeatTickAsync();
        _timer.Start();

        _secondTicker = new DispatcherTimer { Interval = TimeSpan.FromSeconds(30) };
        _secondTicker.Tick += async (_, _) =>
        {
            if (!_controller.Connected) return;
            if (_page == NavPage.Usage)
                await _controller.RefreshUsageAsync();
            else if (_compactMode)
                RenderAll(forceShell: false);
        };
        _secondTicker.Start();

        SourceInitialized += (_, _) =>
        {
            var hwnd = new WindowInteropHelper(this).Handle;
            if (hwnd != IntPtr.Zero)
                HwndSource.FromHwnd(hwnd)?.AddHook(SetupWindowWndProc);
            ApplyMaximizedFramePadding();
            _dwmBackdropActive = DwmInterop.ApplyWindowStyling(this, UiKit.IsDark, transientAcrylic: _compactMode);
            Background = _dwmBackdropActive ? UiKit.MicaCanvasBrush : UiKit.CanvasBrush;
            ApplySetupOrWorkspaceSurface();
        };
        StateChanged += (_, _) =>
        {
            ApplyMaximizedFramePadding();
            RebuildTitleBar();
        };
        SizeChanged += (_, _) =>
        {
            if (!_controller.Connected || _windowMorphing) return;
            if (_compactMode)
            {
                RebuildTitleBar();
                RootHost.Content = BuildCompactView();
            }
            else
            {
                ApplyResponsiveMainShellInPlace();
            }
        };
        RootHost.SizeChanged += (_, e) =>
        {
            if (!_controller.Connected || !_compactMode || _windowMorphing) return;
            if (Math.Abs(e.NewSize.Width - e.PreviousSize.Width) >= 0.5
                || Math.Abs(e.NewSize.Height - e.PreviousSize.Height) >= 0.5)
            {
                RootHost.Content = BuildCompactView();
            }
        };
        PreviewKeyDown += OnWindowPreviewKeyDown;

        Loaded += async (_, _) =>
        {
            _ = RefreshBingWallpaperIfNeededAsync(force: false);
            var firstRunUi = _controller.ReadUiSettings();
            if (!firstRunUi.OnboardingDone && _controller.Connected && TryGetSelfTestOutputDir() is null)
            {
                firstRunUi.OnboardingDone = true;
                _controller.SaveUiSettings(firstRunUi);
            }
            RenderAll(forceShell: true);
            if (_controller.Connected)
            {
                await Task.WhenAll(
                    _controller.RefreshWorkbenchAsync(),
                    _controller.RefreshAccountAsync(),
                    _controller.RefreshUsageAsync(),
                    _controller.Collector.RefreshAsync(_controller.Origin));
            }
            else if (!_inlineOnboardingActive && !string.IsNullOrEmpty(_controller.Origin) && !_controller.PendingBrowserLogin)
            {
                await _controller.StartQrLoginAsync();
            }

            if (TryGetSelfTestOutputDir() is { } selfTestDir)
            {
                await RunUiSelfTestAsync(selfTestDir);
            }
        };
    }

    private static string? TryGetSelfTestOutputDir()
    {
        var args = Environment.GetCommandLineArgs();
        for (var i = 1; i + 1 < args.Length; i++)
        {
            if (string.Equals(args[i], "--ui-self-test", StringComparison.Ordinal))
            {
                var candidate = args[i + 1];
                if (string.IsNullOrWhiteSpace(candidate)) return null;
                try
                {
                    var full = Path.GetFullPath(candidate);
                    var root = Path.GetPathRoot(full);
                    if (string.IsNullOrEmpty(root)
                        || string.Equals(full.TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar),
                            root.TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar),
                            StringComparison.OrdinalIgnoreCase))
                    {
                        return null;
                    }
                    if (MonitorSecurity.HasReparsePoint(full))
                        return null;
                    return full;
                }
                catch
                {
                    return null;
                }
            }
        }
        return null;
    }

    private async Task RunUiSelfTestAsync(string outDir)
    {
        var originalUi = _controller.ReadUiSettings();
        try
        {
            Directory.CreateDirectory(outDir);
            if (_controller.Connected)
            {
                await _controller.RefreshWorkbenchAsync();
                RenderAll(forceShell: true);
                await Task.Delay(950);
                RenderAll(forceShell: false);
            }

            CaptureElementPng(OuterFrame, Path.Combine(outDir, "win_01_workbench.png"), 1220, 780, applyWindowSize: true);

            // Also verify default solid Cloud Light palette alongside user's active background mode
            var cloudUi = _controller.ReadUiSettings();
            if (cloudUi.BackgroundMode != "cloud" || cloudUi.ThemeMode == "dark")
            {
                var solidTmp = _controller.ReadUiSettings();
                solidTmp.ThemeMode = "light";
                solidTmp.BackgroundMode = "cloud";
                _controller.SaveUiSettings(solidTmp);
                SyncTheme(applyDwm: true);
                RenderAll(forceShell: true);
                await Task.Delay(150);
                CaptureElementPng(OuterFrame, Path.Combine(outDir, "win_00_solid_cloud_workbench.png"), 1220, 780, applyWindowSize: true);
                _controller.SaveUiSettings(originalUi);
                SyncTheme(applyDwm: true);
                RenderAll(forceShell: true);
                await Task.Delay(120);
            }

            if (_controller.Connected)
            {
                var savedScope = _controller.Scope;
                var savedViewMode = _controller.ViewMode;
                _controller.Scope = TaskScope.All;
                _controller.SetViewMode(TaskViewMode.ByProject);
                UpdateTasksPageInPlace(force: true);
                await Task.Delay(320);
                CaptureElementPng(OuterFrame, Path.Combine(outDir, "win_01a_workbench_projects.png"), 1220, 780, applyWindowSize: true);
                _controller.Scope = savedScope;
                _controller.SetViewMode(savedViewMode);
                UpdateTasksPageInPlace(force: true);
                await Task.Delay(120);

                var candidateTask = _controller.Tasks.FirstOrDefault(t => t.SupportsReply && !t.Archived && t.Project?.Contains("agent-monitor", StringComparison.OrdinalIgnoreCase) == true)
                    ?? _controller.Tasks.FirstOrDefault(t => t.SupportsReply && !t.Archived)
                    ?? _controller.Tasks.FirstOrDefault(t => !t.Archived)
                    ?? _controller.Tasks.FirstOrDefault();
                if (candidateTask is not null)
                {
                    SelectTask(candidateTask);
                    for (var w = 0; w < 25; w++)
                    {
                        await Task.Delay(220);
                        if (_taskDetail is { StreamLoading: false } && (_taskDetail.StreamItems.Count > 0 || _taskDetail.Result is not null))
                            break;
                    }
                    await Task.Delay(180);
                    RenderAll(forceShell: false);
                    CaptureElementPng(OuterFrame, Path.Combine(outDir, "win_01b_task_detail.png"), 1220, 780, applyWindowSize: true);

                    // Narrow responsive desktop layout (collapsed icon-only sidebar rail + narrow split detail)
                    CaptureElementPng(OuterFrame, Path.Combine(outDir, "win_07_narrow_collapsed_rail.png"), 740, 620, applyWindowSize: true);
                    CaptureElementPng(OuterFrame, Path.Combine(outDir, "win_01b_task_detail.png"), 1220, 780, applyWindowSize: true);

                    // Switch to Code Changes tab + live WorkspaceActions git_status round-trip
                    _taskDetailSubTab = "changes";
                    RefreshMountedTaskDetail();
                    if (_taskDetail is not null && (_taskDetail.WorkspaceActions?.StatusAvailable == true || _taskDetail.WorkspaceActions?.Available == true))
                    {
                        await _taskDetail.RunWorkspaceActionAsync("git_status");
                        for (var gw = 0; gw < 18; gw++)
                        {
                            await Task.Delay(250);
                            if (_taskDetail.WorkspaceActions?.Latest?.State is "succeeded" or "failed" or "blocked")
                                break;
                        }
                    }
                    RenderAll(forceShell: false);
                    await Task.Delay(120);
                    CaptureElementPng(OuterFrame, Path.Combine(outDir, "win_01c_task_detail_live_git.png"), 1220, 780, applyWindowSize: true);
                    _taskDetailSubTab = "stream";
                    RefreshMountedTaskDetail();
                }

                await _controller.RefreshUsageAsync();
                _usageTopTab = "quota";
                SwitchPage(NavPage.Usage);
                await Task.Delay(350);
                RenderAll(forceShell: false);
                await Task.Delay(120);
                CaptureElementPng(OuterFrame, Path.Combine(outDir, "win_02_usage.png"), 1220, 780, applyWindowSize: true);

                _usageTopTab = "tokens";
                _lastUsageSignature = "";
                RenderAll(forceShell: false);
                await Task.Delay(180);
                CaptureElementPng(OuterFrame, Path.Combine(outDir, "win_02b_usage_tokens.png"), 1220, 780, applyWindowSize: true);
                _usageTopTab = "quota";

                _accountScrollOffset = 9000;
                SwitchPage(NavPage.Account);
                await Task.Delay(250);
                if (_pageBodyHost?.Content is ScrollViewer sv)
                {
                    sv.UpdateLayout();
                    sv.ScrollToBottom();
                }
                CaptureElementPng(OuterFrame, Path.Combine(outDir, "win_03_account_devices.png"), 1220, 780, applyWindowSize: true);

                SwitchPage(NavPage.Tasks);
                ToggleCompactMode();
                await Task.Delay(200);
                CaptureElementPng(OuterFrame, Path.Combine(outDir, "win_04_compact_mini.png"), Width, Height, applyWindowSize: true);
                _compactCardIndex = 1;
                _compactSlideDirection = 0;
                RootHost.Content = BuildCompactView();
                await Task.Delay(100);
                CaptureElementPng(OuterFrame, Path.Combine(outDir, "win_04b_compact_task_card.png"), Width, Height, applyWindowSize: true);
                _compactCardIndex = 0;

                // Large Compact WideBento 2-column preset (648 x 436)
                var bentoUi = _controller.ReadUiSettings();
                bentoUi.CompactSizePreset = "large";
                _controller.SaveUiSettings(bentoUi);
                ApplyCompactSettingsLive();
                await Task.Delay(180);
                CaptureElementPng(OuterFrame, Path.Combine(outDir, "win_08_compact_wide_bento.png"), Width, Height, applyWindowSize: true);
                ToggleCompactMode();

                // Dark Mode end-to-end visual verification (Workbench + Usage + Compact Nano)
                var darkUi = _controller.ReadUiSettings();
                darkUi.ThemeMode = "dark";
                darkUi.CompactSizePreset = "nano";
                _controller.SaveUiSettings(darkUi);
                SyncTheme(applyDwm: true);
                SwitchPage(NavPage.Tasks);
                RenderAll(forceShell: true);
                await Task.Delay(220);
                CaptureElementPng(OuterFrame, Path.Combine(outDir, "win_09_dark_workbench.png"), 1220, 780, applyWindowSize: true);

                _usageTopTab = "quota";
                SwitchPage(NavPage.Usage);
                await Task.Delay(220);
                CaptureElementPng(OuterFrame, Path.Combine(outDir, "win_10_dark_usage.png"), 1220, 780, applyWindowSize: true);

                _usageTopTab = "tokens";
                _lastUsageSignature = "";
                RenderAll(forceShell: false);
                await Task.Delay(160);
                CaptureElementPng(OuterFrame, Path.Combine(outDir, "win_10b_dark_usage_tokens.png"), 1220, 780, applyWindowSize: true);
                _usageTopTab = "quota";

                SwitchPage(NavPage.Tasks);
                ToggleCompactMode();
                await Task.Delay(180);
                CaptureElementPng(OuterFrame, Path.Combine(outDir, "win_11_dark_compact_nano.png"), Width, Height, applyWindowSize: true);
                ToggleCompactMode();

                var darkGuide = Onboarding.BuildSelfTestVisual(0);
                CaptureElementPng(darkGuide, Path.Combine(outDir, "win_15_dark_onboarding_welcome.png"), 660, 488, applyWindowSize: false);

                // English (en) end-to-end 5-language visual verification (Workbench + Usage + Account)
                var enUi = _controller.ReadUiSettings();
                enUi.ThemeMode = "light";
                enUi.BackgroundMode = "cloud";
                enUi.Language = "en";
                _controller.SaveUiSettings(enUi);
                SyncTheme(applyDwm: true);
                SwitchPage(NavPage.Tasks);
                RenderAll(forceShell: true);
                await Task.Delay(220);
                CaptureElementPng(OuterFrame, Path.Combine(outDir, "win_12_en_workbench.png"), 1220, 780, applyWindowSize: true);

                _usageTopTab = "tokens";
                SwitchPage(NavPage.Usage);
                _lastUsageSignature = "";
                RenderAll(forceShell: false);
                await Task.Delay(200);
                CaptureElementPng(OuterFrame, Path.Combine(outDir, "win_13_en_usage_tokens.png"), 1220, 780, applyWindowSize: true);

                _usageTopTab = "trends";
                _lastUsageSignature = "";
                RenderAll(forceShell: false);
                await Task.Delay(200);
                CaptureElementPng(OuterFrame, Path.Combine(outDir, "win_13b_en_usage_trends.png"), 1220, 780, applyWindowSize: true);
                _usageTopTab = "quota";

                foreach (var (idx, label) in new[] { (0, "welcome"), (3, "pair"), (5, "ready") })
                {
                    var guide = Onboarding.BuildSelfTestVisual(idx);
                    CaptureElementPng(guide, Path.Combine(outDir, $"win_15_en_onboarding_{label}.png"), 660, 488, applyWindowSize: false);
                }

                _accountScrollOffset = 0;
                SwitchPage(NavPage.Account);
                _lastAccountSignature = "";
                RenderAll(forceShell: false);
                await Task.Delay(200);
                CaptureElementPng(OuterFrame, Path.Combine(outDir, "win_14_en_account.png"), 1220, 780, applyWindowSize: true);
            }

            AppI18n.SetPreference("zh-CN");
            foreach (var (idx, label) in new[] { (0, "welcome"), (1, "features"), (2, "server"), (3, "pair"), (4, "phone"), (5, "ready") })
            {
                var guideZh = Onboarding.BuildSelfTestVisual(idx);
                CaptureElementPng(guideZh, Path.Combine(outDir, $"win_15_zh_onboarding_{label}.png"), 660, 488, applyWindowSize: false);
            }

            // Verify unified 660x536 compact setup window (Inline Step 1 -> Inline Sign-In -> Animated Expand to 1180x768)
            var savedEdit = _editingServer;
            try
            {
                _inSetupSmallWindow = true;
                _inlineOnboardingActive = true;
                _inlineOnboardingPage = 0;
                ApplySetupOrWorkspaceSurface();
                RebuildTitleBar(force: true);
                var inlineStep1 = Onboarding.CreateInline(0, null, () => { });
                RootHost.Content = inlineStep1;
                CaptureElementPng(OuterFrame, Path.Combine(outDir, "win_16_setup_small_step1.png"), SetupWindowWidth, SetupWindowHeight, applyWindowSize: true);

                _inlineOnboardingActive = false;
                _editingServer = true;
                RebuildTitleBar(force: true);
                RootHost.Content = BuildLoginScreen();
                CaptureElementPng(OuterFrame, Path.Combine(outDir, "win_16b_setup_small_signin_url.png"), SetupWindowWidth, SetupWindowHeight, applyWindowSize: true);

                // Exercise live VSync morph expansion from 660x536 -> 1180x768
                _editingServer = savedEdit;
                _inSetupSmallWindow = false;
                ApplySetupOrWorkspaceSurface();
                RenderAll(forceShell: true);
                PlaySetupToWorkspaceExpandAnimation(DefaultWorkspaceWidth, DefaultWorkspaceHeight, animate: true);
                await Task.Delay(540);
            }
            finally
            {
                _editingServer = savedEdit;
                _inSetupSmallWindow = !_controller.Connected;
                _inlineOnboardingActive = false;
                _windowMorphing = false;
                ApplySetupOrWorkspaceSurface();
                RenderAll(forceShell: true);
            }

            var banner = NotificationBanner.BuildBannerVisual(
                "Codex 额度提醒",
                "5 小时额度剩余 18%（低于 20% 提醒线），约 1 小时 12 分钟后重置");
            banner.Measure(new Size(364, double.PositiveInfinity));
            var bannerH = Math.Max(88, Math.Ceiling(banner.DesiredSize.Height));
            CaptureElementPng(banner, Path.Combine(outDir, "win_05_notification_banner.png"), 364, bannerH, applyWindowSize: false);

            var newTaskPreview = Dialogs.BuildNewTaskSelfTestVisual();
            newTaskPreview.Measure(new Size(486, double.PositiveInfinity));
            var newTaskH = Math.Max(380, Math.Ceiling(newTaskPreview.DesiredSize.Height));
            CaptureElementPng(newTaskPreview, Path.Combine(outDir, "win_06_new_task_handoff.png"), 486, newTaskH, applyWindowSize: false);
        }
        finally
        {
            try
            {
                _controller.SaveUiSettings(originalUi);
                AppI18n.SetPreference(originalUi.Language);
            }
            catch { }
            _allowExit = true;
            Close();
            Application.Current?.Shutdown(0);
        }
    }

    private void CaptureElementPng(FrameworkElement element, string filePath, double dipWidth, double dipHeight, bool applyWindowSize)
    {
        double renderW = dipWidth;
        double renderH = dipHeight;
        if (applyWindowSize)
        {
            WindowState = WindowState.Normal;
            Width = dipWidth;
            Height = dipHeight;
            UpdateLayout();
            Dispatcher.Invoke(() => { }, DispatcherPriority.ContextIdle);
            if (element.ActualWidth > 40 && element.ActualHeight > 40)
            {
                renderW = element.ActualWidth;
                renderH = element.ActualHeight;
            }
        }
        else
        {
            element.Measure(new Size(dipWidth, dipHeight));
            element.Arrange(new Rect(0, 0, dipWidth, dipHeight));
            element.UpdateLayout();
            Dispatcher.Invoke(() => { }, DispatcherPriority.Render);
        }

        const double dpi = 144.0;
        var scale = dpi / 96.0;
        var pxW = Math.Max(1, (int)Math.Round(renderW * scale));
        var pxH = Math.Max(1, (int)Math.Round(renderH * scale));

        var rtb = new RenderTargetBitmap(pxW, pxH, dpi, dpi, PixelFormats.Pbgra32);
        var bgVisual = new DrawingVisual();
        using (var dc = bgVisual.RenderOpen())
        {
            dc.DrawRectangle(UiKit.CanvasBrush, null, new Rect(0, 0, renderW, renderH));
        }
        rtb.Render(bgVisual);
        rtb.Render(element);
        var encoder = new PngBitmapEncoder();
        encoder.Frames.Add(BitmapFrame.Create(rtb));
        using var fs = File.Create(filePath);
        encoder.Save(fs);
    }

    private void SyncTheme(bool applyDwm = true, bool rebuildBackdrop = true)
    {
        var ui = _controller.ReadUiSettings();
        AppI18n.SetPreference(ui.Language);
        var dark = ui.ThemeMode switch
        {
            "dark" => true,
            "light" => false,
            _ => DwmInterop.IsSystemDarkTheme()
        };

        BitmapSource? activeWp = null;
        if (ui.BackgroundMode == "custom")
        {
            _customWallpaper ??= WallpaperService.LoadCustomWallpaper();
            activeWp = _customWallpaper;
        }
        else if (ui.BackgroundMode == "bing")
        {
            _bingInfo ??= WallpaperService.TryReadCachedBing();
            activeWp = _bingInfo?.Image;
        }

        UiKit.ApplyTheme(
            dark,
            ui.BackgroundMode,
            ui.WallpaperStyle,
            activeWp,
            ui.GetEffectiveWallpaperOpacity(),
            ui.GetEffectiveWallpaperBlur());

        if (rebuildBackdrop && BackdropHost is not null)
            UiKit.PopulateBackdrop(BackdropHost, compact: _compactMode);

        if (applyDwm)
            _dwmBackdropActive = DwmInterop.ApplyWindowStyling(this, dark, transientAcrylic: _compactMode);
        Background = _dwmBackdropActive ? UiKit.MicaCanvasBrush : UiKit.CanvasBrush;
        ApplySetupOrWorkspaceSurface();
    }

    private IntPtr SetupWindowWndProc(IntPtr hwnd, int msg, IntPtr wParam, IntPtr lParam, ref bool handled)
    {
        if (_inSetupSmallWindow && msg == WM_SYSCOMMAND && (wParam.ToInt32() & 0xFFF0) == SC_MAXIMIZE)
        {
            handled = true;
            return IntPtr.Zero;
        }
        return IntPtr.Zero;
    }

    private void ApplySetupOrWorkspaceSurface()
    {
        if (OuterFrame is null || BackdropHost is null) return;
        if (_inSetupSmallWindow)
        {
            BackdropHost.Visibility = Visibility.Collapsed;
            OuterFrame.Background = Onboarding.SolidSurfaceBg();
        }
        else
        {
            BackdropHost.Visibility = Visibility.Visible;
            OuterFrame.Background = Brushes.Transparent;
        }
    }

    private async Task RefreshBingWallpaperIfNeededAsync(bool force)
    {
        var ui = _controller.ReadUiSettings();
        if (ui.BackgroundMode != "bing" || _bingFetching) return;
        _bingFetching = true;
        try
        {
            var info = await WallpaperService.LoadBingWallpaperAsync(forceRefresh: force);
            _bingInfo = info;
            if (_controller.ReadUiSettings().BackgroundMode == "bing")
            {
                SyncTheme(applyDwm: false);
                RenderAll(forceShell: true);
            }
        }
        finally
        {
            _bingFetching = false;
        }
    }

    private void OnSystemPreferenceChanged(object sender, UserPreferenceChangedEventArgs e)
    {
        if (e.Category is not (UserPreferenceCategory.General or UserPreferenceCategory.Color or UserPreferenceCategory.VisualStyle))
            return;
        Dispatcher.InvokeAsync(() =>
        {
            if (_controller.ReadUiSettings().ThemeMode != "system") return;
            var prev = UiKit.IsDark;
            SyncTheme(applyDwm: true);
            if (prev != UiKit.IsDark)
                RenderAll(forceShell: true);
        });
    }

    private void ApplyMaximizedFramePadding()
    {
        if (WindowState == WindowState.Maximized)
        {
            var frame = SystemParameters.WindowResizeBorderThickness;
            OuterFrame.Padding = new Thickness(frame.Left + 4, frame.Top + 4, frame.Right + 4, frame.Bottom + 4);
        }
        else
        {
            OuterFrame.Padding = new Thickness(0);
        }
    }

    private async void OnWindowPreviewKeyDown(object sender, KeyEventArgs e)
    {
        if (!_controller.Connected)
        {
            if (_inlineOnboardingActive && _mountedInlineOnboarding is { } guide)
            {
                if (e.Key == Key.Right)
                {
                    e.Handled = true;
                    guide.StepForward();
                }
                else if (e.Key == Key.Left)
                {
                    e.Handled = true;
                    guide.StepBackward();
                }
                else if (e.Key == Key.Escape)
                {
                    e.Handled = true;
                    guide.Skip();
                }
            }
            return;
        }
        if (_compactMode)
        {
            if (e.Key is Key.Up or Key.PageUp)
            {
                e.Handled = true;
                StepCompactCard(-1);
                return;
            }
            if (e.Key is Key.Down or Key.PageDown)
            {
                e.Handled = true;
                StepCompactCard(1);
                return;
            }
        }
        var ctrl = (Keyboard.Modifiers & ModifierKeys.Control) == ModifierKeys.Control;
        if (ctrl && e.Key == Key.F && !_compactMode && _page == NavPage.Tasks && _taskSearchBox is not null)
        {
            e.Handled = true;
            _taskSearchBox.Focus();
            _taskSearchBox.SelectAll();
            return;
        }
        if (e.Key == Key.F5 || (ctrl && e.Key == Key.R))
        {
            e.Handled = true;
            await _controller.RefreshWorkbenchAsync();
            if (_page == NavPage.Usage || _compactMode) await _controller.RefreshUsageAsync();
            if (_page == NavPage.Account) await _controller.RefreshAccountAsync();
        }
    }

    private void StepCompactCard(int delta)
    {
        if (!_compactMode) return;
        _compactCardIndex += delta;
        _compactSlideDirection = delta < 0 ? -1 : 1;
        RootHost.Content = BuildCompactView();
        _compactSlideDirection = 0;
    }

    private void JumpCompactCard(int targetIndex)
    {
        if (!_compactMode || targetIndex == _compactCardIndex) return;
        _compactSlideDirection = targetIndex < _compactCardIndex ? -1 : 1;
        _compactCardIndex = targetIndex;
        RootHost.Content = BuildCompactView();
        _compactSlideDirection = 0;
    }

    // ==================== LIQUID GLASS TITLEBAR ====================

    private void RebuildTitleBar(bool force = false)
    {
        var effectiveW = ActualWidth > 180 ? ActualWidth : Width;
        var setupBadgeKey = _inSetupSmallWindow
            ? (_inlineOnboardingActive ? $"guide:{_inlineOnboardingPage}" : "signin")
            : "work";
        var titleSig = $"{AppI18n.CurrentLanguage}|{_controller.Connected}|{_compactMode}|{_inSetupSmallWindow}|{setupBadgeKey}|{Topmost}|{WindowState}|{_controller.IsFresh}|{_controller.OnlineDeviceCount}|{(effectiveW < 340 ? 0 : effectiveW < 348 ? 1 : 2)}|{UiKit.IsDark}";
        if (!force && TitleBarHost.Child is not null && titleSig == _lastTitleBarSignature)
            return;
        _lastTitleBarSignature = titleSig;

        var barH = _compactMode ? 32.0 : 38.0;
        TitleBarHost.Height = barH;
        TitleBarHost.Background = _inSetupSmallWindow ? Onboarding.SolidSurfaceBg() : UiKit.GlassHeaderBrush;
        TitleBarHost.BorderThickness = new Thickness(0);
        if (WindowChrome.GetWindowChrome(this) is { } chrome && Math.Abs(chrome.CaptionHeight - barH) > 0.5)
            chrome.CaptionHeight = barH;

        // Strict 2-column [*, Auto] Grid guarantees left identity and right controls NEVER collide or overlap at any width
        var barGrid = new Grid();
        barGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        barGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

        var compactSideInset = effectiveW < 340 ? 10.0 : 12.0;

        var leftGrid = new Grid
        {
            VerticalAlignment = VerticalAlignment.Center,
            Margin = new Thickness(_compactMode ? compactSideInset : _inSetupSmallWindow ? 20 : 16, 0, 8, 0),
            ClipToBounds = true
        };
        leftGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        leftGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        leftGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

        var appIcon = UiKit.BrandImage("app", _compactMode ? 15.5 : 19);
        Grid.SetColumn(appIcon, 0);
        leftGrid.Children.Add(appIcon);

        var appTitle = new TextBlock
        {
            Text = "Monitor",
            FontFamily = UiKit.AppFont,
            FontSize = _compactMode ? 12.2 : 13.5,
            FontWeight = FontWeights.SemiBold,
            Foreground = UiKit.TextBrush,
            VerticalAlignment = VerticalAlignment.Center,
            Margin = new Thickness(7, 0, 0, 0)
        };
        Grid.SetColumn(appTitle, 1);
        leftGrid.Children.Add(appTitle);

        if (_inSetupSmallWindow && !_controller.Connected)
        {
            var badgeLabel = _inlineOnboardingActive
                ? $"{_inlineOnboardingPage + 1} / {Onboarding.PageCount}"
                : AppI18n.Tr("连接服务");
            var stepTxt = UiKit.RawBody(badgeLabel, 11.5, UiKit.MutedBrush);
            stepTxt.FontWeight = FontWeights.Medium;
            var stepBadge = new Border
            {
                Background = UiKit.SoftBrush,
                CornerRadius = new CornerRadius(9),
                Padding = new Thickness(8, 2, 8, 2),
                Margin = new Thickness(10, 0, 0, 0),
                HorizontalAlignment = HorizontalAlignment.Left,
                VerticalAlignment = VerticalAlignment.Center,
                Child = stepTxt
            };
            Grid.SetColumn(stepBadge, 2);
            leftGrid.Children.Add(stepBadge);
        }
        else if (_compactMode && _controller.Connected)
        {
            var online = _controller.IsFresh && _controller.OnlineDeviceCount > 0;
            var statusTip = AppI18n.Tr(_controller.IsFresh ? $"{_controller.OnlineDeviceCount} 台电脑在线" : "等待同步");

            var statusRow = new StackPanel
            {
                Orientation = Orientation.Horizontal,
                HorizontalAlignment = HorizontalAlignment.Left,
                VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(7, 0, 0, 0),
                Background = Brushes.Transparent,
                ToolTip = statusTip
            };
            WindowChrome.SetIsHitTestVisibleInChrome(statusRow, true);
            statusRow.Children.Add(new Border
            {
                Width = 6,
                Height = 6,
                CornerRadius = new CornerRadius(3),
                Background = online ? UiKit.GreenBrush : UiKit.MutedBrush,
                VerticalAlignment = VerticalAlignment.Center
            });
            if (effectiveW >= 348)
            {
                statusRow.Children.Add(new TextBlock
                {
                    Text = AppI18n.Tr(_controller.IsFresh ? $"{_controller.OnlineDeviceCount} 在线" : "待同步"),
                    FontFamily = UiKit.AppFont,
                    FontSize = 10.8,
                    FontWeight = FontWeights.Medium,
                    Foreground = UiKit.MutedBrush,
                    VerticalAlignment = VerticalAlignment.Center,
                    Margin = new Thickness(4.5, 0, 0, 0)
                });
            }
            Grid.SetColumn(statusRow, 2);
            leftGrid.Children.Add(statusRow);
        }

        Grid.SetColumn(leftGrid, 0);
        barGrid.Children.Add(leftGrid);

        // Right: Quiet toolbar actions + flush native Windows 11 caption controls
        var right = new StackPanel
        {
            Orientation = Orientation.Horizontal,
            HorizontalAlignment = HorizontalAlignment.Right,
            VerticalAlignment = VerticalAlignment.Stretch,
            Margin = new Thickness(0)
        };
        WindowChrome.SetIsHitTestVisibleInChrome(right, true);

        if (_controller.Connected)
        {
            var quickRow = new StackPanel
            {
                Orientation = Orientation.Horizontal,
                VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(0, 0, _compactMode ? 4 : 6, 0)
            };

            if (_compactMode)
            {
                var pinBtn = UiKit.IconButton("pin", Topmost ? "取消窗口置顶" : "窗口置顶", () =>
                {
                    Topmost = !Topmost;
                    RebuildTitleBar();
                }, selected: Topmost, boxSize: 22, iconSize: 12.2, highContrast: false, inCapsule: true);
                pinBtn.Margin = new Thickness(0, 0, 2, 0);
                quickRow.Children.Add(pinBtn);

                var cfgBtn = UiKit.IconButton("settings", "调整小窗尺寸与显示内容", () =>
                    Dialogs.ShowCompactWindowSettings(this, _controller, ApplyCompactSettingsLive), boxSize: 22, iconSize: 12.2, highContrast: false, inCapsule: true);
                cfgBtn.Margin = new Thickness(0, 0, 2, 0);
                quickRow.Children.Add(cfgBtn);

                var refBtn = UiKit.IconButton("refresh", "立即同步刷新", async () =>
                {
                    await _controller.RefreshWorkbenchAsync();
                    await _controller.RefreshUsageAsync();
                }, boxSize: 22, iconSize: 12.2, highContrast: false, inCapsule: true);
                quickRow.Children.Add(refBtn);
            }
            else
            {
                var miniBtn = UiKit.IconButton("mini", "切换桌面精简小窗", ToggleCompactMode, boxSize: 28, iconSize: 14.0, highContrast: false, inCapsule: true);
                miniBtn.Margin = new Thickness(0, 0, 3, 0);
                quickRow.Children.Add(miniBtn);

                var refBtn = UiKit.IconButton("refresh", "立即同步刷新 (F5)", async () =>
                {
                    await _controller.RefreshWorkbenchAsync();
                    if (_page == NavPage.Usage) await _controller.RefreshUsageAsync();
                    if (_page == NavPage.Account) await _controller.RefreshAccountAsync();
                }, boxSize: 28, iconSize: 14.0, highContrast: false, inCapsule: true);
                refBtn.Margin = new Thickness(0, 0, 3, 0);
                quickRow.Children.Add(refBtn);

                quickRow.Children.Add(UiKit.IconButton("help", "查看当前页面说明", ShowCurrentPageHelp, boxSize: 28, iconSize: 14.0, highContrast: false, inCapsule: true));
            }

            right.Children.Add(quickRow);
            right.Children.Add(new Border
            {
                Width = 1,
                Height = _compactMode ? 12 : 14,
                Background = UiKit.LineBrush,
                VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(0, 0, _compactMode ? 2 : 4, 0)
            });
        }

        var winControls = UiKit.WindowsCaptionControls(
            onMinimize: () => WindowState = WindowState.Minimized,
            onZoomOrRestore: _compactMode
                ? ToggleCompactMode
                : () => WindowState = WindowState == WindowState.Maximized ? WindowState.Normal : WindowState.Maximized,
            onClose: Close,
            isMaximized: !_compactMode && !_inSetupSmallWindow && WindowState == WindowState.Maximized,
            compact: _compactMode,
            zoomTooltip: _compactMode ? "展开完整工作台" : null,
            showZoom: !_inSetupSmallWindow);
        right.Children.Add(winControls);

        Grid.SetColumn(right, 1);
        barGrid.Children.Add(right);

        TitleBarHost.Child = barGrid;
    }

    private void ShowCurrentPageHelp()
    {
        var (title, text) = _page switch
        {
            NavPage.Tasks => ("工作台说明",
                "• 「进行中」展示正在运行、等待批准和需要关注的错误；归档只整理列表，不会停止电脑上的原会话。\n\n" +
                "• 支持查看最终结果、SHA-256 完整性校验下载配套文件、调整下轮模型与思考强度，以及远程批准单轮操作。"),
            NavPage.Devices => ("电脑连接说明",
                "• 每台 Windows 或 Mac 电脑配对一次后，任务状态与本地 Token 会自动汇总到同一账号工作台。\n\n" +
                "• 连接程序仅按本机设定的同步范围工作，不会读取或复制 AI 工具的账号密码。"),
            NavPage.Usage => ("用量与官方额度说明",
                "• 「官方额度」展示服务方真实返回的剩余比例与重置时间，不同来源电脑可能登录不同账号，不进行混合推算。\n\n" +
                "• 「本地 Token」按北京时间（周一至周日）展示最近 90 天去重记录与模型占比，未提供归属的计入「其他模型」。"),
            _ => ("账号与安全说明",
                "• 原生桌面端使用 Windows DPAPI 当前用户加密凭据存储，并按服务器根地址严格隔离。\n\n" +
                "• 可在「已登录设备」随时撤销任意手机、桌面端或浏览器连接。")
        };
        Dialogs.ShowMessage(this, title, text);
    }

    // ==================== SYSTEM TRAY ====================

    private void SetupSystemTray()
    {
        try
        {
            var menu = new System.Windows.Forms.ContextMenuStrip();
            menu.Items.Add("打开工作台", null, (_, _) => Dispatcher.Invoke(RestoreMainWindow));
            menu.Items.Add("切换精简小窗", null, (_, _) => Dispatcher.Invoke(ToggleCompactMode));
            menu.Items.Add("查看官方额度与 Token", null, (_, _) => Dispatcher.Invoke(() =>
            {
                RestoreMainWindow();
                if (_compactMode) ToggleCompactMode();
                SwitchPage(NavPage.Usage);
            }));
            menu.Items.Add(new System.Windows.Forms.ToolStripSeparator());
            menu.Items.Add("退出 Monitor", null, (_, _) => Dispatcher.Invoke(() =>
            {
                _allowExit = true;
                Close();
            }));

            try
            {
                var streamInfo = Application.GetResourceStream(new Uri("pack://application:,,,/Resources/AppIcon.ico"));
                if (streamInfo?.Stream is { } s)
                {
                    using (s)
                    {
                        _trayIconSource = new System.Drawing.Icon(s);
                    }
                }
            }
            catch { }

            if (_trayIconSource is null && Environment.ProcessPath is { Length: > 0 } procPath)
            {
                try { _trayIconSource = System.Drawing.Icon.ExtractAssociatedIcon(procPath); }
                catch { }
            }

            _trayIcon = new System.Windows.Forms.NotifyIcon
            {
                Text = "Monitor · AI 工作台",
                Icon = _trayIconSource ?? System.Drawing.SystemIcons.Application,
                ContextMenuStrip = menu,
                Visible = true
            };
            _trayIcon.DoubleClick += (_, _) => Dispatcher.Invoke(RestoreMainWindow);
            _trayIcon.BalloonTipClicked += (_, _) => Dispatcher.Invoke(() =>
            {
                RestoreMainWindow();
                if (_compactMode) ToggleCompactMode();
                SwitchPage(NavPage.Usage);
            });
        }
        catch { }
    }

    private void OnQuotaAlertTriggered(string title, string body)
    {
        try
        {
            NotificationBanner.Show(title, body, () =>
            {
                RestoreMainWindow();
                if (_compactMode) ToggleCompactMode();
                SwitchPage(NavPage.Usage);
            });
        }
        catch { }
    }

    private void RestoreMainWindow()
    {
        Show();
        if (WindowState == WindowState.Minimized)
            WindowState = WindowState.Normal;
        Activate();
    }

    protected override void OnClosing(CancelEventArgs e)
    {
        if (!_allowExit && _trayIcon is not null && _controller.ReadUiSettings().CloseToTray)
        {
            e.Cancel = true;
            Hide();
            return;
        }
        DwmInterop.CancelActiveMorph();
        NotificationBanner.CloseAll();
        SystemEvents.UserPreferenceChanged -= OnSystemPreferenceChanged;
        _timer.Stop();
        _secondTicker.Stop();
        _taskDetail?.Dispose();
        if (_trayIcon is not null)
        {
            _trayIcon.Visible = false;
            _trayIcon.Dispose();
        }
        _trayIconSource?.Dispose();
        _controller.Dispose();
        base.OnClosing(e);
    }

    private async Task OnHeartbeatTickAsync()
    {
        if (!_controller.Connected) return;
        if (_controller.EventStreamConnected && _controller.LastSuccess is { } last && (DateTimeOffset.UtcNow - last).TotalSeconds < 10.0)
        {
            _sseSkipTicks++;
            if (_sseSkipTicks < 3) return;
        }
        _sseSkipTicks = 0;
        await _controller.RefreshWorkbenchAsync();
    }

    private void OnControllerStateChanged()
    {
        if (!Dispatcher.CheckAccess())
        {
            _ = Dispatcher.InvokeAsync(OnControllerStateChanged);
            return;
        }
        if (!_controller.Connected)
        {
            _attentionDrafts.Clear();
            _expandedDiffFiles.Clear();
            _selectedDeviceId = null;
        }
        if (!string.IsNullOrEmpty(_controller.Notice))
        {
            var msg = _controller.Notice!;
            _controller.Notice = null;
            _ = Dispatcher.BeginInvoke(System.Windows.Threading.DispatcherPriority.Background, new Action(() =>
            {
                if (IsLoaded) Dialogs.ShowMessage(this, "Monitor", msg);
            }));
        }
        _taskDetail?.ObserveWorkbench();
        RenderAll(forceShell: false);
    }

    private void SwitchPage(NavPage next)
    {
        if (_page == next && _selectedDeviceId is null) return;
        _page = next;
        if (next != NavPage.Devices) _selectedDeviceId = null;
        RenderAll(forceShell: true);
        if (next == NavPage.Devices)
            _ = _controller.Collector.RefreshAsync(_controller.Origin).ContinueWith(t => { _ = Dispatcher.InvokeAsync(() => RenderAll(false)); });
        else if (next == NavPage.Usage)
            _ = _controller.RefreshUsageAsync();
        else if (next == NavPage.Account)
            _ = _controller.RefreshAccountAsync();
    }

    private Rect GetCurrentMonitorWorkAreaDip()
    {
        try
        {
            var hwnd = new WindowInteropHelper(this).Handle;
            if (hwnd != IntPtr.Zero)
            {
                var screen = System.Windows.Forms.Screen.FromHandle(hwnd);
                var dpi = VisualTreeHelper.GetDpi(this);
                var sx = dpi.DpiScaleX > 0 ? dpi.DpiScaleX : 1.0;
                var sy = dpi.DpiScaleY > 0 ? dpi.DpiScaleY : 1.0;
                var wa = screen.WorkingArea;
                return new Rect(wa.Left / sx, wa.Top / sy, wa.Width / sx, wa.Height / sy);
            }
        }
        catch { }
        return SystemParameters.WorkArea;
    }

    private void ApplyCompactSettingsLive()
    {
        var ui = _controller.ReadUiSettings();
        if (_compactMode)
        {
            var (targetW, targetH) = ui.GetCompactDimensions();
            var work = GetCurrentMonitorWorkAreaDip();
            var curW = ActualWidth > 120 ? ActualWidth : Width;
            var curH = ActualHeight > 100 ? ActualHeight : Height;
            var cx = Left + curW / 2.0;
            var cy = Top + curH / 2.0;
            Width = targetW;
            Height = targetH;
            Left = Math.Round(Math.Clamp(cx - targetW / 2.0, work.Left + 8, Math.Max(work.Left + 8, work.Right - targetW - 8)));
            Top = Math.Round(Math.Clamp(cy - targetH / 2.0, work.Top + 8, Math.Max(work.Top + 8, work.Bottom - targetH - 8)));
        }
        RenderAll(forceShell: true);
    }

    private void ToggleCompactMode()
    {
        _compactMode = !_compactMode;
        var work = GetCurrentMonitorWorkAreaDip();
        if (_compactMode)
        {
            var normalBounds = WindowState == WindowState.Maximized ? RestoreBounds : new Rect(Left, Top, Width, Height);
            if (normalBounds.Width >= 600 && normalBounds.Height >= 400)
            {
                _savedLeft = normalBounds.Left;
                _savedTop = normalBounds.Top;
                _savedWidth = normalBounds.Width;
                _savedHeight = normalBounds.Height;
            }
            if (WindowState == WindowState.Maximized) WindowState = WindowState.Normal;
            MinWidth = 280;
            MinHeight = 175;
            var (targetW, targetH) = _controller.ReadUiSettings().GetCompactDimensions();
            Width = targetW;
            Height = targetH;
            Left = Math.Round(work.Left + (work.Width - targetW) / 2.0);
            Top = Math.Round(work.Top + (work.Height - targetH) / 2.0);
            Topmost = true;
            if (_controller.Usage is null)
                _ = _controller.RefreshUsageAsync();
        }
        else
        {
            Topmost = false;
            var targetW = Math.Min(Math.Max(1040, _savedWidth), Math.Max(660, work.Width));
            var targetH = Math.Min(Math.Max(700, _savedHeight), Math.Max(480, work.Height));
            Width = targetW;
            Height = targetH;
            MinWidth = 660;
            MinHeight = 480;
            var restoredLeft = !double.IsNaN(_savedLeft) ? _savedLeft : work.Left + (work.Width - targetW) / 2.0;
            var restoredTop = !double.IsNaN(_savedTop) ? _savedTop : work.Top + (work.Height - targetH) / 2.0;
            Left = Math.Round(Math.Clamp(restoredLeft, work.Left, Math.Max(work.Left, work.Right - targetW)));
            Top = Math.Round(Math.Clamp(restoredTop, work.Top, Math.Max(work.Top, work.Bottom - targetH)));
        }
        SyncTheme(applyDwm: true);
        RenderAll(forceShell: true);
    }

    private MainShellPlan CurrentMainShellPlan()
    {
        var effW = _windowMorphing
            ? _morphTargetWidth
            : (ActualWidth >= 560 ? ActualWidth : Math.Max(600, Width));
        return ResponsiveLayoutPolicy.PlanMainShell(effW);
    }

    private void ApplyResponsiveMainShellInPlace()
    {
        if (_compactMode || !_controller.Connected || _mountedConnectedState != true)
            return;

        var plan = CurrentMainShellPlan();
        var prev = _lastMainPlan;
        if (prev is { } prevVal && prevVal == plan)
            return;

        _lastMainPlan = plan;

        if (_sidebarColDef is not null)
            _sidebarColDef.Width = new GridLength(plan.SidebarWidth);
        if (_sidebarDockPanel is not null)
            _sidebarDockPanel.Margin = plan.CollapseSidebar ? new Thickness(0, 2, 0, 2) : new Thickness(4);
        if (_sidebarRailBorder is not null)
            _sidebarRailBorder.Margin = plan.CollapseSidebar ? new Thickness(10, 6, 4, 12) : new Thickness(12, 6, 6, 12);

        if (prev is null || prev.Value.CollapseSidebar != plan.CollapseSidebar)
            UpdateSidebarState();

        if (_page == NavPage.Tasks && _taskListColDef is not null)
        {
            _taskListColDef.Width = new GridLength(plan.TaskListWidth);
            if (prev is null
                || (prev.Value.TaskListWidth < 340) != (plan.TaskListWidth < 340)
                || (prev.Value.TaskListWidth >= 380) != (plan.TaskListWidth >= 380)
                || prev.Value.TaskDetailInspector != plan.TaskDetailInspector)
            {
                UpdateTasksPageInPlace();
            }
        }
        else if (_page == NavPage.Devices && _selectedDeviceId is null && _pageBodyHost is not null && prev?.DevicesColumns != plan.DevicesColumns)
        {
            _lastDevicesSignature = "";
            _pageBodyHost.Content = BuildDevicesContent();
        }
        else if (_page == NavPage.Usage && _pageBodyHost is not null && prev?.UsageColumns != plan.UsageColumns)
        {
            _lastUsageSignature = "";
            _pageBodyHost.Content = BuildUsageContent();
        }
        else if (_page == NavPage.Account && _pageBodyHost is not null && prev?.AccountTwoColumnBento != plan.AccountTwoColumnBento)
        {
            _lastAccountSignature = "";
            _pageBodyHost.Content = BuildAccountContent();
        }
    }

    private string ComputeUsagePageSignature(MainShellPlan plan)
    {
        var ui = _controller.ReadUiSettings();
        var ta = _controller.Usage?.TokenAnalytics;
        var sb = new System.Text.StringBuilder(320);
        sb.Append(AppI18n.CurrentLanguage).Append('|')
          .Append(plan.UsageColumns).Append('|')
          .Append(UiKit.IsDark).Append('|')
          .Append(_usageTopTab).Append('|')
          .Append(_tokenAnalyticsWindow).Append('|')
          .Append(_controller.UsageRefreshing).Append('|')
          .Append(_controller.UsageError).Append('|')
          .Append(_controller.Usage?.Day).Append('|')
          .Append(ui.ClaudeQuotaHorizon).Append('|')
          .Append(ui.AntigravityQuotaHorizon).Append('|')
          .Append(ta?.Week?.TotalTokens).Append(':')
          .Append(ta?.Week?.EstimatedUsd.ToString("F2", System.Globalization.CultureInfo.InvariantCulture)).Append(':')
          .Append(ta?.Today?.TotalTokens).Append(':')
          .Append(ta?.Today?.EstimatedUsd.ToString("F2", System.Globalization.CultureInfo.InvariantCulture)).Append('|')
          .Append(DateTimeOffset.UtcNow.ToUnixTimeSeconds() / 60).Append('|');
        foreach (var kv in _selectedQuotaSource) sb.Append(kv.Key).Append('=').Append(kv.Value).Append(';');
        foreach (var kv in _selectedUsageWeek) sb.Append(kv.Key).Append('=').Append(kv.Value).Append(';');
        foreach (var kv in _selectedUsageDay) sb.Append(kv.Key).Append('=').Append(kv.Value).Append(';');
        if (_controller.Usage?.Providers is { } provs)
        {
            foreach (var p in provs)
            {
                sb.Append(p.Tool).Append(':').Append(p.TodayTokens).Append(':');
                if (p.Quotas is { } qs)
                {
                    foreach (var q in qs)
                        sb.Append(q.Key).Append(',').Append(q.BucketId).Append(',').Append(q.Remaining).Append(',').Append(q.ResetsAt).Append(',').Append(q.Stale).Append(';');
                }
                if (p.History?.Days is { Count: > 0 } ds)
                {
                    var last = ds[^1];
                    sb.Append(ds.Count).Append(',').Append(last.Day).Append(',').Append(last.Tokens).Append(';');
                }
            }
        }
        if (_controller.Usage?.QuotaChecks is { } chks)
        {
            foreach (var c in chks) sb.Append(c.Tool).Append(':').Append(c.EffectiveState).Append(';');
        }
        if (_controller.Usage?.ProjectAttribution?.Projects is { Count: > 0 } pjs)
        {
            sb.Append("PA:").Append(_controller.Usage.ProjectAttribution.AttributedWeekTokens).Append(':');
            foreach (var pj in pjs) sb.Append(pj.Project).Append('=').Append(pj.WeekTokens).Append(';');
        }
        return sb.ToString();
    }

    private string ComputeDevicesPageSignature(MainShellPlan plan)
    {
        var sb = new System.Text.StringBuilder(192);
        sb.Append(AppI18n.CurrentLanguage).Append('|')
          .Append(plan.DevicesColumns).Append('|')
          .Append(UiKit.IsDark).Append('|')
          .Append(_selectedDeviceId).Append('|')
          .Append(_controller.IsFresh).Append('|')
          .Append(_controller.Collector.Status?.Paired).Append('|')
          .Append(_controller.Collector.Status?.Service).Append('|')
          .Append(_controller.Collector.Status?.Mode).Append('|')
          .Append(_controller.ActivePairingCode?.Code).Append('|');
        foreach (var d in _controller.Devices)
            sb.Append(d.Id).Append(':').Append(d.Name).Append(':').Append(d.Online).Append(':').Append(d.LastSeen).Append(':').Append(d.DevPorts?.Count ?? 0).Append(';');
        return sb.ToString();
    }

    private string ComputeAccountPageSignature(MainShellPlan plan)
    {
        var ui = _controller.ReadUiSettings();
        var u = _controller.Account?.User;
        return $"{AppI18n.CurrentLanguage}|{ui.Language}|{plan.AccountTwoColumnBento}|{UiKit.IsDark}|{ui.ThemeMode}|{ui.BackgroundMode}|{ui.WallpaperStyle}|{ui.WallpaperOpacity:F2}|{ui.WallpaperBlur:F1}|{ui.CloseToTray}|{_controller.SyncOutput}|{u?.Username}|{u?.DisplayName}|{u?.Avatar?.Length ?? 0}|{_controller.Account?.GoogleLinked}|{_controller.Account?.Sessions?.Count ?? -1}|{_controller.Account?.NativeDevices?.Count ?? -1}|{_controller.OnlineDeviceCount}|{_controller.IsFresh}";
    }

    private void RenderAll(bool forceShell)
    {
        if (!_controller.Connected)
        {
            var enteringSetupFromWorkspace = !_inSetupSmallWindow;
            if (enteringSetupFromWorkspace)
            {
                EnterSetupSmallWindowFromWorkspace(animate: IsLoaded && TryGetSelfTestOutputDir() is null);
            }

            RebuildTitleBar(force: forceShell || enteringSetupFromWorkspace);

            _taskDetail?.Dispose();
            _taskDetail = null;
            _selectedTaskId = null;
            _mountedConnectedState = false;
            _mountedPage = null;
            _lastMainPlan = null;
            _lastSidebarSignature = "";
            _lastTaskListSignature = "";
            _lastUsageSignature = "";
            _lastDevicesSignature = "";
            _lastAccountSignature = "";

            if (_inlineOnboardingActive)
            {
                if (_mountedInlineOnboarding is null || forceShell)
                {
                    _mountedInlineOnboarding = Onboarding.CreateInline(
                        _inlineOnboardingPage,
                        onPageChanged: idx =>
                        {
                            _inlineOnboardingPage = idx;
                            RebuildTitleBar(force: true);
                        },
                        onCompleted: CompleteInlineOnboarding);
                }
                if (!ReferenceEquals(RootHost.Content, _mountedInlineOnboarding))
                    RootHost.Content = _mountedInlineOnboarding;
            }
            else
            {
                _mountedInlineOnboarding = null;
                RootHost.Content = BuildLoginScreen();
            }
            return;
        }

        var expandingFromSetup = _inSetupSmallWindow;
        double expandTargetW = DefaultWorkspaceWidth;
        double expandTargetH = DefaultWorkspaceHeight;
        var shouldAnimateExpand = false;

        if (expandingFromSetup)
        {
            _inSetupSmallWindow = false;
            _inlineOnboardingActive = false;
            _mountedInlineOnboarding = null;
            if (WindowChrome.GetWindowChrome(this) is { } expandChrome)
                expandChrome.ResizeBorderThickness = new Thickness(6);
            ApplySetupOrWorkspaceSurface();

            var work = GetCurrentMonitorWorkAreaDip();
            expandTargetW = Math.Min(Math.Max(1040, _savedWidth), Math.Max(660, work.Width));
            expandTargetH = Math.Min(Math.Max(700, _savedHeight), Math.Max(480, work.Height));
            shouldAnimateExpand = IsLoaded && TryGetSelfTestOutputDir() is null && SystemParameters.ClientAreaAnimation;
            if (shouldAnimateExpand)
            {
                _windowMorphing = true;
                _morphTargetWidth = expandTargetW;
            }
        }

        RebuildTitleBar(force: forceShell || expandingFromSetup);

        if (_compactMode)
        {
            _mountedConnectedState = true;
            _mountedCompactState = true;
            _lastMainPlan = null;
            RootHost.Content = BuildCompactView();
            return;
        }

        var shellChanged = forceShell
                           || expandingFromSetup
                           || _mountedConnectedState != true
                           || _mountedCompactState != false
                           || _mountedPage != _page;

        var plan = CurrentMainShellPlan();
        _lastMainPlan = plan;

        if (shellChanged)
        {
            _mountedConnectedState = true;
            _mountedCompactState = false;
            _mountedPage = _page;
            _lastSidebarSignature = "";
            _lastTaskListSignature = "";
            _lastUsageSignature = "";
            _lastDevicesSignature = "";
            _lastAccountSignature = "";
            RootHost.Content = BuildWorkspaceShell();
        }

        UpdateSidebarState(force: shellChanged);
        switch (_page)
        {
            case NavPage.Tasks:
                UpdateTasksPageInPlace(force: shellChanged);
                break;
            case NavPage.Devices:
                if (_pageBodyHost is not null)
                {
                    var devSig = ComputeDevicesPageSignature(plan);
                    if (shellChanged || _pageBodyHost.Content is null || devSig != _lastDevicesSignature)
                    {
                        _lastDevicesSignature = devSig;
                        _pageBodyHost.Content = _selectedDeviceId is null ? BuildDevicesContent() : BuildDeviceDetailContent(_selectedDeviceId);
                    }
                }
                break;
            case NavPage.Usage:
                if (_pageBodyHost is not null)
                {
                    var usageSig = ComputeUsagePageSignature(plan);
                    if (shellChanged || _pageBodyHost.Content is null || usageSig != _lastUsageSignature)
                    {
                        _lastUsageSignature = usageSig;
                        _pageBodyHost.Content = BuildUsageContent();
                    }
                }
                break;
            case NavPage.Account:
                if (_pageBodyHost is not null)
                {
                    var accSig = ComputeAccountPageSignature(plan);
                    if (shellChanged || _pageBodyHost.Content is null || accSig != _lastAccountSignature)
                    {
                        _lastAccountSignature = accSig;
                        _pageBodyHost.Content = BuildAccountContent();
                    }
                }
                break;
        }

        if (expandingFromSetup)
        {
            PlaySetupToWorkspaceExpandAnimation(expandTargetW, expandTargetH, shouldAnimateExpand);
        }
    }

    private void CompleteInlineOnboarding()
    {
        var ui = _controller.ReadUiSettings();
        if (!ui.OnboardingDone)
        {
            ui.OnboardingDone = true;
            _controller.SaveUiSettings(ui);
        }
        _inlineOnboardingActive = false;
        _mountedInlineOnboarding = null;
        RebuildTitleBar(force: true);
        var loginView = BuildLoginScreen();
        RootHost.Content = loginView;
        AnimateSetupStepSlide(loginView, forward: true);
        if (!_controller.Connected && !string.IsNullOrEmpty(_controller.Origin) && !_controller.PendingBrowserLogin && _controller.QrLogin is null)
        {
            _ = _controller.StartQrLoginAsync();
        }
    }

    private static void AnimateSetupStepSlide(UIElement view, bool forward)
    {
        if (!SystemParameters.ClientAreaAnimation) return;
        var tt = new TranslateTransform(forward ? 28 : -28, 0);
        view.RenderTransform = tt;
        view.Opacity = 0;
        var ease = new CubicEase { EasingMode = EasingMode.EaseOut };
        tt.BeginAnimation(TranslateTransform.XProperty, new DoubleAnimation(0, TimeSpan.FromMilliseconds(250)) { EasingFunction = ease });
        view.BeginAnimation(UIElement.OpacityProperty, new DoubleAnimation(1, TimeSpan.FromMilliseconds(230)) { EasingFunction = ease });
    }

    private void PlaySetupToWorkspaceExpandAnimation(double targetW, double targetH, bool animate)
    {
        if (!animate)
        {
            _windowMorphing = false;
            var work = GetCurrentMonitorWorkAreaDip();
            Width = targetW;
            Height = targetH;
            MinWidth = 660;
            MinHeight = 480;
            Left = Math.Round(work.Left + (work.Width - targetW) / 2.0);
            Top = Math.Round(work.Top + (work.Height - targetH) / 2.0);
            ApplyResponsiveMainShellInPlace();
            return;
        }

        var cubic = new CubicEase { EasingMode = EasingMode.EaseOut };
        var quint = new QuinticEase { EasingMode = EasingMode.EaseOut };

        if (BackdropHost is not null)
        {
            BackdropHost.Opacity = 0;
            BackdropHost.BeginAnimation(UIElement.OpacityProperty, new DoubleAnimation(1.0, TimeSpan.FromMilliseconds(420)) { EasingFunction = cubic });
        }

        var scale = new ScaleTransform(0.955, 0.955);
        var lift = new TranslateTransform(0, 10);
        var tg = new TransformGroup();
        tg.Children.Add(scale);
        tg.Children.Add(lift);

        RootHost.RenderTransformOrigin = new Point(0.5, 0.5);
        RootHost.RenderTransform = tg;
        RootHost.Opacity = 0;

        scale.BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(1.0, TimeSpan.FromMilliseconds(460)) { EasingFunction = quint });
        scale.BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(1.0, TimeSpan.FromMilliseconds(460)) { EasingFunction = quint });
        lift.BeginAnimation(TranslateTransform.YProperty, new DoubleAnimation(0.0, TimeSpan.FromMilliseconds(440)) { EasingFunction = quint });
        RootHost.BeginAnimation(UIElement.OpacityProperty, new DoubleAnimation(1.0, TimeSpan.FromMilliseconds(340)) { EasingFunction = cubic });

        DwmInterop.AnimateWindowBounds(
            this,
            targetW,
            targetH,
            TimeSpan.FromMilliseconds(460),
            onCompleted: () =>
            {
                _windowMorphing = false;
                RootHost.RenderTransform = Transform.Identity;
                MinWidth = 660;
                MinHeight = 480;
                ApplyResponsiveMainShellInPlace();
                RebuildTitleBar(force: true);
            });
    }

    private void EnterSetupSmallWindowFromWorkspace(bool animate)
    {
        if (!_compactMode && WindowState == WindowState.Normal && Width >= 800 && Height >= 560)
        {
            _savedLeft = Left;
            _savedTop = Top;
            _savedWidth = Width;
            _savedHeight = Height;
        }
        if (_compactMode)
        {
            _compactMode = false;
            Topmost = false;
        }
        if (WindowState == WindowState.Maximized)
            WindowState = WindowState.Normal;

        _inSetupSmallWindow = true;
        _inlineOnboardingActive = false;
        _mountedInlineOnboarding = null;
        MinWidth = SetupWindowWidth;
        MinHeight = 480;
        if (WindowChrome.GetWindowChrome(this) is { } setupChrome)
            setupChrome.ResizeBorderThickness = new Thickness(0);
        ApplySetupOrWorkspaceSurface();

        if (animate && SystemParameters.ClientAreaAnimation)
        {
            RootHost.Opacity = 0;
            RootHost.BeginAnimation(UIElement.OpacityProperty, new DoubleAnimation(1.0, TimeSpan.FromMilliseconds(280))
            {
                EasingFunction = new CubicEase { EasingMode = EasingMode.EaseOut }
            });
            DwmInterop.AnimateWindowBounds(this, SetupWindowWidth, SetupWindowHeight, TimeSpan.FromMilliseconds(360));
        }
        else
        {
            var work = GetCurrentMonitorWorkAreaDip();
            Width = SetupWindowWidth;
            Height = SetupWindowHeight;
            Left = Math.Round(work.Left + (work.Width - SetupWindowWidth) / 2.0);
            Top = Math.Round(work.Top + (work.Height - SetupWindowHeight) / 2.0);
        }
    }

    // ==================== LOGIN SCREEN (COMPACT SETUP STEP) ====================

    private UIElement BuildLoginScreen()
    {
        var root = new Grid { Background = Brushes.Transparent };
        root.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });

        var envLocked = ServerOrigin.IsEnvironmentControlled;
        var showEditor = !envLocked && !_controller.PendingBrowserLogin && (string.IsNullOrEmpty(_controller.Origin) || _editingServer);

        var stage = new StackPanel
        {
            HorizontalAlignment = HorizontalAlignment.Center,
            VerticalAlignment = VerticalAlignment.Center,
            MaxWidth = 540,
            Margin = new Thickness(28, 4, 28, 4)
        };

        if (showEditor || string.IsNullOrEmpty(_controller.Origin))
        {
            var iconBadge = new Border
            {
                Width = 58,
                Height = 58,
                CornerRadius = new CornerRadius(15),
                Background = UiKit.SoftBrush,
                BorderBrush = UiKit.LineBrush,
                BorderThickness = new Thickness(1),
                HorizontalAlignment = HorizontalAlignment.Center,
                Margin = new Thickness(0, 0, 0, 14),
                Child = UiKit.BrandImage("app", 38)
            };
            stage.Children.Add(iconBadge);
        }

        var headingText = _controller.PendingBrowserLogin
            ? "等待浏览器确认"
            : (!string.IsNullOrEmpty(_controller.Origin) && !showEditor)
            ? "扫码登录桌面端"
            : "工作，尽在眼前";

        var heading = UiKit.Heading(headingText, 22);
        heading.HorizontalAlignment = HorizontalAlignment.Center;
        stage.Children.Add(heading);

        var subtitleText = envLocked && string.IsNullOrEmpty(_controller.Origin)
            ? "环境变量 MONITOR_SERVER_URL 无效，请改为有效的 HTTPS 根地址后重启。"
            : _controller.PendingBrowserLogin
            ? "请在打开的浏览器页面确认本次连接，确认后将自动展开完整工作台"
            : !string.IsNullOrEmpty(_controller.Origin) && !showEditor
            ? (_controller.QrLogin?.IncludeCollector == true
                ? "打开手机 Monitor 点右上角「扫一扫」，一键登录并连接这台电脑"
                : "打开手机 Monitor 点右上角「扫一扫」，确认登录桌面端")
            : "填写你的服务器地址，连接每台电脑上的 Claude Code、Codex 与 Antigravity";

        var sub = UiKit.Body(subtitleText, 13, UiKit.MutedBrush);
        sub.TextAlignment = TextAlignment.Center;
        sub.MaxWidth = 500;
        sub.Margin = new Thickness(0, 6, 0, showEditor ? 18 : 12);
        stage.Children.Add(sub);

        if (showEditor)
        {
            var label = UiKit.Body("自建服务器 HTTPS 地址", 12, UiKit.MutedBrush);
            label.HorizontalAlignment = HorizontalAlignment.Center;
            label.Margin = new Thickness(0, 0, 0, 6);
            stage.Children.Add(label);

            var serverBox = UiKit.StyledTextBox(_serverDraft, "https://monitor.example.com");
            serverBox.Width = 384;
            serverBox.HorizontalAlignment = HorizontalAlignment.Center;
            serverBox.TextChanged += (_, _) => _serverDraft = serverBox.Text;
            serverBox.KeyDown += async (_, ke) =>
            {
                if (ke.Key == Key.Enter && !_controller.QrBusy)
                {
                    ke.Handled = true;
                    await _controller.StartQrLoginAsync(_serverDraft);
                    if (!string.IsNullOrEmpty(_controller.Origin)) _editingServer = false;
                    RenderAll(forceShell: true);
                }
            };
            stage.Children.Add(serverBox);

            var btnRow = new StackPanel
            {
                Orientation = Orientation.Horizontal,
                HorizontalAlignment = HorizontalAlignment.Center,
                Margin = new Thickness(0, 16, 0, 0)
            };
            var qrBtn = UiKit.PrimaryButton("扫码登录", async () =>
            {
                await _controller.StartQrLoginAsync(_serverDraft);
                if (!string.IsNullOrEmpty(_controller.Origin)) _editingServer = false;
                RenderAll(forceShell: true);
            }, !_controller.QrBusy, glyph: "scan");
            qrBtn.MinWidth = 122;
            btnRow.Children.Add(qrBtn);

            var browserBtn = UiKit.SecondaryButton("浏览器登录", async () =>
            {
                await _controller.BeginBrowserLoginAsync(_serverDraft);
                if (!string.IsNullOrEmpty(_controller.Origin)) _editingServer = false;
                RenderAll(forceShell: true);
            }, !_controller.LoginBusy);
            browserBtn.MinWidth = 114;
            browserBtn.Margin = new Thickness(10, 0, 0, 0);
            btnRow.Children.Add(browserBtn);
            stage.Children.Add(btnRow);

            if (!string.IsNullOrEmpty(_controller.Origin) && _editingServer)
            {
                var cancelLink = UiKit.LinkButton("取消修改", () =>
                {
                    _serverDraft = _controller.Origin;
                    _editingServer = false;
                    if (_controller.QrLogin is null) _ = _controller.StartQrLoginAsync();
                    RenderAll(forceShell: true);
                }, color: UiKit.MutedBrush);
                cancelLink.HorizontalAlignment = HorizontalAlignment.Center;
                cancelLink.Margin = new Thickness(0, 10, 0, 0);
                stage.Children.Add(cancelLink);
            }
        }
        else if (!string.IsNullOrEmpty(_controller.Origin))
        {
            var originPillInner = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            originPillInner.Children.Add(new MonitorIcon("shield", UiKit.MutedBrush, 13) { Margin = new Thickness(0, 0, 5, 0) });
            originPillInner.Children.Add(UiKit.Body(_controller.Origin, 12, UiKit.MutedBrush));
            if (!envLocked && !_controller.PendingBrowserLogin)
            {
                var changeBtn = UiKit.LinkButton("更改", () =>
                {
                    _serverDraft = _controller.Origin;
                    _controller.ClearQrLogin();
                    _editingServer = true;
                    RenderAll(forceShell: true);
                });
                changeBtn.Margin = new Thickness(8, 0, 0, 0);
                originPillInner.Children.Add(changeBtn);
            }
            var originPill = new Border
            {
                Background = UiKit.SoftBrush,
                CornerRadius = new CornerRadius(12),
                Padding = new Thickness(12, 4, 12, 4),
                HorizontalAlignment = HorizontalAlignment.Center,
                Margin = new Thickness(0, 0, 0, 14),
                Child = originPillInner
            };
            stage.Children.Add(originPill);

            if (_controller.PendingBrowserLogin)
            {
                var reopenBtn = UiKit.PrimaryButton("重新打开浏览器确认", async () => await _controller.BeginBrowserLoginAsync(), !_controller.LoginBusy);
                reopenBtn.HorizontalAlignment = HorizontalAlignment.Center;
                stage.Children.Add(reopenBtn);

                var backQr = UiKit.LinkButton("改用手机扫码一键登录", async () =>
                {
                    _controller.ClearPendingBrowserLogin();
                    await _controller.StartQrLoginAsync();
                });
                backQr.HorizontalAlignment = HorizontalAlignment.Center;
                backQr.Margin = new Thickness(0, 12, 0, 0);
                stage.Children.Add(backQr);
            }
            else
            {
                if (_controller.QrLogin is { } qr && QrDrawing.CreateImage(qr.VerificationUrl) is { } qrSource)
                {
                    var qrImg = new Image { Source = qrSource, Width = 164, Height = 164, Stretch = Stretch.Uniform };
                    RenderOptions.SetBitmapScalingMode(qrImg, BitmapScalingMode.NearestNeighbor);
                    var qrPad = new Border
                    {
                        Background = Brushes.White,
                        BorderBrush = Onboarding.SolidSurfaceRim(),
                        BorderThickness = new Thickness(1),
                        CornerRadius = new CornerRadius(14),
                        Padding = new Thickness(12),
                        HorizontalAlignment = HorizontalAlignment.Center,
                        Child = qrImg
                    };
                    stage.Children.Add(qrPad);
                }
                else if (_controller.QrBusy)
                {
                    var loadingBox = new Border
                    {
                        Width = 190,
                        Height = 190,
                        Background = UiKit.SoftBrush,
                        CornerRadius = new CornerRadius(14),
                        HorizontalAlignment = HorizontalAlignment.Center,
                        Child = new TextBlock
                        {
                            Text = AppI18n.Tr("正在生成登录二维码…"),
                            FontFamily = UiKit.AppFont,
                            FontSize = 13,
                            Foreground = UiKit.MutedBrush,
                            HorizontalAlignment = HorizontalAlignment.Center,
                            VerticalAlignment = VerticalAlignment.Center
                        }
                    };
                    stage.Children.Add(loadingBox);
                }
                else if (!string.IsNullOrEmpty(_controller.QrError))
                {
                    var err = UiKit.Body(_controller.QrError, 12.5, UiKit.WarningBrush);
                    err.TextAlignment = TextAlignment.Center;
                    err.Margin = new Thickness(0, 10, 0, 10);
                    stage.Children.Add(err);
                }

                var links = new StackPanel
                {
                    Orientation = Orientation.Horizontal,
                    HorizontalAlignment = HorizontalAlignment.Center,
                    Margin = new Thickness(0, 12, 0, 0)
                };
                links.Children.Add(UiKit.LinkButton(_controller.QrLogin is null ? "生成二维码" : "刷新二维码", async () => await _controller.StartQrLoginAsync(), !_controller.QrBusy));
                var sep = UiKit.Body(" · ", 12.5, UiKit.MutedBrush);
                sep.Margin = new Thickness(8, 0, 8, 0);
                links.Children.Add(sep);
                links.Children.Add(UiKit.LinkButton("改用浏览器确认登录", async () => await _controller.BeginBrowserLoginAsync(), !_controller.LoginBusy, UiKit.MutedBrush));
                stage.Children.Add(links);
            }
        }

        Grid.SetRow(stage, 0);
        root.Children.Add(stage);

        var footerStack = new StackPanel
        {
            HorizontalAlignment = HorizontalAlignment.Center,
            Margin = new Thickness(24, 4, 24, 16)
        };

        var loginUi = _controller.ReadUiSettings();
        var langSeg = UiKit.SegmentedControl(
            AppI18n.SupportedPreferences.Select(code =>
            {
                var captured = code;
                return (AppI18n.PreferenceLabel(code), loginUi.Language == code, (Action)(() =>
                {
                    var next = _controller.ReadUiSettings();
                    next.Language = captured;
                    _controller.SaveUiSettings(next);
                    SyncTheme(applyDwm: false);
                    RenderAll(forceShell: true);
                }));
            }).ToList(),
            equalColumns: false,
            compact: true);
        langSeg.Margin = new Thickness(0, 0, 0, 8);
        langSeg.HorizontalAlignment = HorizontalAlignment.Center;
        footerStack.Children.Add(langSeg);

        var privRow = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Center };
        privRow.Children.Add(UiKit.LinkButton("新手引导", ShowOnboardingGuide, color: UiKit.MutedBrush));
        var privSep = UiKit.Body(" · ", 12.5, UiKit.MutedBrush);
        privSep.Margin = new Thickness(8, 0, 8, 0);
        privRow.Children.Add(privSep);
        privRow.Children.Add(UiKit.LinkButton("隐私政策", OpenPrivacyPolicy, color: UiKit.MutedBrush));
        footerStack.Children.Add(privRow);

        Grid.SetRow(footerStack, 1);
        root.Children.Add(footerStack);
        return root;
    }

    private void ShowOnboardingGuide()
    {
        if (!IsLoaded) return;
        if (!_controller.Connected && _inSetupSmallWindow)
        {
            _inlineOnboardingActive = true;
            _inlineOnboardingPage = 0;
            _mountedInlineOnboarding = null;
            RenderAll(forceShell: true);
            if (RootHost.Content is UIElement inlineEl)
                AnimateSetupStepSlide(inlineEl, forward: false);
            return;
        }
        if (OwnedWindows.Count > 0) return;
        Onboarding.Show(this);
        var ui = _controller.ReadUiSettings();
        if (!ui.OnboardingDone)
        {
            ui.OnboardingDone = true;
            _controller.SaveUiSettings(ui);
        }
    }

    private Border BuildHelpFeedbackCard()
    {
        var stack = new StackPanel();
        stack.Children.Add(UiKit.Heading("帮助与反馈", 17));
        var desc = UiKit.Body("遇到问题或有新想法？提交时会自动附带应用版本与系统信息，不包含服务器地址、账号或任务内容。", 13, UiKit.MutedBrush);
        desc.Margin = new Thickness(0, 8, 0, 12);
        stack.Children.Add(desc);
        var row = new WrapPanel { Orientation = Orientation.Horizontal };
        void Add(Button b) { b.Margin = new Thickness(0, 0, 10, 8); row.Children.Add(b); }
        Add(UiKit.SecondaryButton("新手引导", ShowOnboardingGuide, glyph: "help"));
        Add(UiKit.SecondaryButton("报告问题", () => MonitorController.OpenBrowserUrl(FeedbackChannel.IssueUrl("bug", FeedbackChannel.CurrentDiagnostics(_controller.Connected)))));
        Add(UiKit.SecondaryButton("功能建议", () => MonitorController.OpenBrowserUrl(FeedbackChannel.IssueUrl("feature", FeedbackChannel.CurrentDiagnostics(_controller.Connected)))));
        if (FeedbackChannel.EmailAvailable)
            Add(UiKit.SecondaryButton("邮件反馈", () => MonitorController.OpenMailto(FeedbackChannel.MailtoUrl(FeedbackChannel.CurrentDiagnostics(_controller.Connected)))));
        Add(UiKit.SecondaryButton("复制诊断信息", () =>
        {
            try { Clipboard.SetText(FeedbackChannel.CurrentDiagnostics(_controller.Connected)); } catch { return; }
            _controller.Notice = AppI18n.Tr("已复制");
            RenderAll(false);
        }, glyph: "copy"));
        Add(UiKit.SecondaryButton("下载手机 App", () => MonitorController.OpenBrowserUrl(FeedbackChannel.Releases)));
        stack.Children.Add(row);
        var card = UiKit.Card(stack, 22);
        card.Margin = new Thickness(0, 0, 0, 18);
        return card;
    }

    private void OpenPrivacyPolicy()
    {
        if (!string.IsNullOrEmpty(_controller.Origin))
        {
            MonitorController.OpenBrowserUrl($"{_controller.Origin}/privacy.html?lang={Uri.EscapeDataString(AppI18n.CurrentLanguage)}");
            return;
        }
        Dialogs.ShowMessage(
            this,
            "隐私政策",
            "Agent Monitor 采用自托管架构，无任何第三方广告或追踪 SDK。\n\n" +
            "• 账号与同步记录仅存储在您自己部署的个人同步服务中；\n" +
            "• 桌面端凭据使用 Windows DPAPI 当前用户加密保存在本机；\n" +
            "• 登录后随时可在「我的 → 注销并删除账号」一键永久删除全部账号及关联数据。");
    }

    // ==================== LIQUID GLASS DESKTOP HUD (COMPACT MINI-WINDOW) ====================

    private static FrameworkElement BuildResponsiveCardGrid(IReadOnlyList<FrameworkElement> items, int columns, double gap = 14.0)
    {
        if (items.Count == 0) return new Border();
        foreach (var item in items)
        {
            if (item.Parent is Panel priorPanel)
                priorPanel.Children.Remove(item);
        }
        var cols = Math.Max(1, Math.Min(columns, items.Count));
        if (cols == 1)
        {
            var stack = new StackPanel();
            for (var i = 0; i < items.Count; i++)
            {
                items[i].Margin = new Thickness(0, 0, 0, i < items.Count - 1 ? gap : 0);
                stack.Children.Add(items[i]);
            }
            return stack;
        }

        var grid = new Grid();
        for (var c = 0; c < cols; c++)
        {
            grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            if (c < cols - 1)
                grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(gap) });
        }

        var rows = (int)Math.Ceiling(items.Count / (double)cols);
        for (var r = 0; r < rows; r++)
            grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });

        for (var idx = 0; idx < items.Count; idx++)
        {
            var r = idx / cols;
            var c = idx % cols;
            var el = items[idx];
            el.VerticalAlignment = VerticalAlignment.Top;
            el.Margin = new Thickness(0, 0, 0, r < rows - 1 ? gap : 0);
            Grid.SetRow(el, r);
            Grid.SetColumn(el, c * 2);
            grid.Children.Add(el);
        }
        return grid;
    }

    private UIElement BuildCompactView()
    {
        var ui = _controller.ReadUiSettings();
        var (presetW, presetH) = ui.GetCompactDimensions();
        var winW = ActualWidth > 180 ? ActualWidth : presetW;
        var winH = ActualHeight > 130 ? ActualHeight : presetH;

        var plan = ResponsiveLayoutPolicy.PlanCompact(winW, winH, ui.CompactShowTaskMeta);
        var isNano = plan.Kind is CompactLayoutKind.MicroCapsule or CompactLayoutKind.WideRibbon;
        var sidePad = winW < 340 ? 9.0 : 11.0;
        var cardPad = isNano ? 10.5 : 13.0;

        // Exact client viewport derived from RootHost (eliminates WindowChrome non-client border estimation drift)
        var frameDeltaW = (ActualWidth > 140 && OuterFrame.ActualWidth > 140)
            ? Math.Clamp(ActualWidth - OuterFrame.ActualWidth, 0.0, 28.0)
            : 16.0;
        var frameDeltaH = (ActualHeight > 120 && OuterFrame.ActualHeight > 100)
            ? Math.Clamp(ActualHeight - OuterFrame.ActualHeight, 0.0, 28.0)
            : 16.0;
        var rootW = (RootHost.ActualWidth > 140 && Math.Abs(ActualWidth - winW) < 24.0)
            ? RootHost.ActualWidth
            : Math.Max(180.0, winW - frameDeltaW);
        var rootH = (RootHost.ActualHeight > 80 && Math.Abs(ActualHeight - winH) < 24.0)
            ? RootHost.ActualHeight
            : Math.Max(96.0, winH - frameDeltaH - 34.0);

        var footerTopMargin = isNano ? 5.5 : 7.5;
        var footerDivMargin = isNano ? 3.5 : 4.5;
        var footerBarH = isNano ? 19.0 : 21.0;
        var footerReservedH = footerTopMargin + 1.0 + footerDivMargin + footerBarH;
        var breathingBuffer = isNano ? 5.0 : 8.0;

        var exactBodyW = Math.Max(140.0, Math.Floor(rootW - sidePad * 2.0 - 2.0 - cardPad * 2.0));
        var exactBodyH = Math.Max(64.0, Math.Floor(rootH - (2.0 + sidePad) - 2.0 - cardPad * 2.0 - footerReservedH - breathingBuffer));

        static double MeasureH(UIElement el, double availW)
        {
            el.Measure(new Size(Math.Max(64.0, availW), double.PositiveInfinity));
            return Math.Ceiling(el.DesiredSize.Height);
        }

        var now = DateTimeOffset.UtcNow;
        var providers = _controller.Usage?.Providers ?? [];
        var checks = _controller.Usage?.QuotaChecks ?? [];
        var lowest = FindLowestQuota(now);
        var todayTotal = providers.Sum(p => p.TodayTokens ?? 0);

        // Priority-order active tasks: waiting for answer/approval first, then errors, then running
        var activeTasks = _controller.Tasks
            .Where(t => !t.Archived && t.EffectiveStatus is "running" or "waiting" or "error")
            .OrderBy(t => t.EffectiveStatus switch { "waiting" => 0, "error" => 1, _ => 2 })
            .Take(24)
            .ToList();

        FrameworkElement BuildCompactTaskPod(MonitorTask task, bool showMetaRow, bool showPreviewRow, bool expandedDetail = false, bool tightPad = false)
        {
            var captured = task;
            var isFreshTask = _controller.IsFresh && task.Stale != true;
            var effStatus = isFreshTask ? task.EffectiveStatus : "unknown";
            var statusColor = TaskStatusColor(task);
            var statusText = isFreshTask ? task.StatusTitle : "待更新";
            var isWaiting = isFreshTask && effStatus == "waiting";

            var row1 = new Grid();
            row1.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            row1.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            row1.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            row1.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            var tIcon = UiKit.BrandImage(task.Tool, expandedDetail ? 15 : 14);
            tIcon.Margin = new Thickness(0, 0, 6, 0);
            tIcon.VerticalAlignment = VerticalAlignment.Center;
            Grid.SetColumn(tIcon, 0);
            row1.Children.Add(tIcon);

            var titleBlock = new TextBlock
            {
                Text = task.Title,
                FontFamily = UiKit.AppFont,
                FontSize = isNano ? 12.0 : (expandedDetail ? 13.0 : 12.5),
                FontWeight = FontWeights.SemiBold,
                Foreground = UiKit.TextBrush,
                TextWrapping = TextWrapping.NoWrap,
                TextTrimming = TextTrimming.CharacterEllipsis,
                VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(0, 0, 8, 0)
            };
            Grid.SetColumn(titleBlock, 1);
            row1.Children.Add(titleBlock);

            if (expandedDetail)
            {
                var devOnline = _controller.Devices.Any(d => d.Id == task.DeviceId && d.Online);
                var contState = task.EffectiveContinuation(_controller.IsFresh, devOnline);
                var contLabel = MonitorTask.ContinuationTitleFor(contState);
                if (!string.IsNullOrEmpty(contLabel))
                {
                    var contBadge = new Border
                    {
                        Background = UiKit.SurfaceBrush,
                        BorderBrush = UiKit.GlassSubtleRimBrush,
                        BorderThickness = new Thickness(0.8),
                        CornerRadius = new CornerRadius(4.5),
                        Padding = new Thickness(5.5, 1, 5.5, 1),
                        Margin = new Thickness(0, 0, 7, 0),
                        VerticalAlignment = VerticalAlignment.Center,
                        Opacity = 0.88,
                        Child = new TextBlock
                        {
                            Text = AppI18n.Tr(contLabel),
                            FontFamily = UiKit.AppFont,
                            FontSize = 10.0,
                            Foreground = contState == "continuable" ? UiKit.AccentBrush : UiKit.MutedBrush
                        }
                    };
                    Grid.SetColumn(contBadge, 2);
                    row1.Children.Add(contBadge);
                }
            }

            var statusChip = UiKit.StatusCallsignBadge(effStatus, task.EffectivePendingKind, statusText, compact: true);
            Grid.SetColumn(statusChip, 3);
            row1.Children.Add(statusChip);

            var podCol = new StackPanel();
            podCol.Children.Add(row1);

            if ((showPreviewRow || expandedDetail) && !string.IsNullOrWhiteSpace(task.Preview))
            {
                var cleanPreview = task.Preview!.Replace("\r", " ").Replace("\n", " ").Trim();
                podCol.Children.Add(new TextBlock
                {
                    Text = cleanPreview,
                    FontFamily = UiKit.AppFont,
                    FontSize = 11.1,
                    Foreground = UiKit.TextBrush,
                    Opacity = 0.80,
                    TextWrapping = expandedDetail ? TextWrapping.Wrap : TextWrapping.NoWrap,
                    MaxHeight = expandedDetail ? 31.0 : 17.5,
                    TextTrimming = TextTrimming.CharacterEllipsis,
                    Margin = new Thickness(20, 2.5, 0, 0)
                });
            }

            if (showMetaRow || expandedDetail)
            {
                var row2 = new Grid { Margin = new Thickness(20, expandedDetail ? 3.5 : 2.0, 0, 0) };
                row2.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                row2.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

                var projShort = string.IsNullOrWhiteSpace(task.Project)
                    ? ""
                    : (expandedDetail ? task.Project!.Trim() : Path.GetFileName(task.Project!.TrimEnd('/', '\\')));
                if (string.IsNullOrWhiteSpace(projShort) && !string.IsNullOrWhiteSpace(task.Project))
                    projShort = task.Project!.Trim();

                var leftSub = MonitorTask.BrandFor(task.Tool)
                              + (string.IsNullOrWhiteSpace(task.DeviceName) ? "" : $" · {task.DeviceName!.Trim()}")
                              + (string.IsNullOrWhiteSpace(projShort) ? "" : $" · {projShort}");
                var leftSubBlock = new TextBlock
                {
                    Text = leftSub,
                    FontFamily = UiKit.AppFont,
                    FontSize = 10.5,
                    Foreground = UiKit.MutedBrush,
                    TextWrapping = TextWrapping.NoWrap,
                    TextTrimming = TextTrimming.CharacterEllipsis,
                    VerticalAlignment = VerticalAlignment.Center,
                    Margin = new Thickness(0, 0, 8, 0)
                };
                Grid.SetColumn(leftSubBlock, 0);
                row2.Children.Add(leftSubBlock);

                var rightMetaParts = new List<string>();
                if (expandedDetail && task.Usage is { TotalTokens: > 0 } tu)
                {
                    if (tu.InputTokens is > 0 && tu.OutputTokens is > 0)
                        rightMetaParts.Add(AppI18n.Tr($"输入 {UsageFormatting.CompactTokens(tu.InputTokens)} · 输出 {UsageFormatting.CompactTokens(tu.OutputTokens)}"));
                    else
                        rightMetaParts.Add(AppI18n.Tr($"{UsageFormatting.CompactTokens(tu.TotalTokens)} Token"));
                }
                else if (task.Usage?.TotalTokens is > 0)
                {
                    rightMetaParts.Add(AppI18n.Tr(UsageFormatting.CompactTokens(task.Usage.TotalTokens)));
                }
                if (!string.IsNullOrEmpty(task.UpdatedAt))
                    rightMetaParts.Add(AppI18n.Tr(UsageFormatting.RelativeTime(task.UpdatedAt)));
                if (rightMetaParts.Count > 0)
                {
                    var rightMeta = new TextBlock
                    {
                        Text = string.Join(" · ", rightMetaParts),
                        FontFamily = UiKit.MonoFont,
                        FontSize = 10.2,
                        Foreground = UiKit.MutedBrush,
                        TextWrapping = TextWrapping.NoWrap,
                        VerticalAlignment = VerticalAlignment.Center
                    };
                    Grid.SetColumn(rightMeta, 1);
                    row2.Children.Add(rightMeta);
                }
                podCol.Children.Add(row2);
            }

            var defaultRim = isWaiting ? UiKit.GateAmberBrush : UiKit.GlassSubtleRimBrush;
            var pad = isNano
                ? new Thickness(11, 4.8, 9, 4.8)
                : expandedDetail
                ? new Thickness(12.5, 8.5, 11, 8.5)
                : tightPad
                ? new Thickness(11.5, 5.0, 9.5, 5.0)
                : new Thickness(12, 6.0, 10, 6.0);

            void ExpandToFullWorkbench()
            {
                _selectedTaskId = captured.Id;
                _page = NavPage.Tasks;
                ToggleCompactMode();
            }

            void OpenQuickPopover()
            {
                Dialogs.ShowCompactQuickActionDialog(this, _controller, captured, ExpandToFullWorkbench);
            }

            Button BuildMiniPillButton(string label, Brush fg, Brush rim, Action onClick, bool enabled = true, string? tooltip = null)
            {
                var pillBd = new Border
                {
                    Background = UiKit.SurfaceBrush,
                    BorderBrush = rim,
                    BorderThickness = new Thickness(0.9),
                    CornerRadius = new CornerRadius(5.0),
                    Padding = new Thickness(isNano ? 6.5 : 8.0, isNano ? 1.8 : 2.4, isNano ? 6.5 : 8.0, isNano ? 1.8 : 2.4),
                    Margin = new Thickness(0, 0, 5.5, 0),
                    Opacity = enabled ? 1.0 : 0.55,
                    SnapsToDevicePixels = true,
                    Child = new TextBlock
                    {
                        Text = AppI18n.Tr(label),
                        FontFamily = UiKit.AppFont,
                        FontSize = isNano ? 10.2 : 10.8,
                        FontWeight = FontWeights.SemiBold,
                        Foreground = fg,
                        VerticalAlignment = VerticalAlignment.Center
                    }
                };
                var pBtn = UiKit.BareButton(pillBd, () =>
                {
                    if (enabled) onClick();
                });
                pBtn.IsEnabled = enabled;
                if (!string.IsNullOrEmpty(tooltip)) pBtn.ToolTip = AppI18n.Tr(tooltip);
                if (enabled)
                {
                    pBtn.MouseEnter += (_, _) => pillBd.Background = UiKit.GlassCardHoverBrush;
                    pBtn.MouseLeave += (_, _) => pillBd.Background = UiKit.SurfaceBrush;
                }
                return pBtn;
            }

            UIElement? inlineActionStrip = null;
            if (isWaiting && task.SupportsReply)
            {
                var pendingReq = _controller.GetActivePendingRequest(task.Id);
                var sendingQuick = _controller.IsQuickDecisionSending(task.Id);
                var actionWrap = new StackPanel { Margin = new Thickness(20, isNano ? 3.5 : 5.0, 0, 0) };

                if (CompactQuickActionPolicy.CanInlineApprove(task, pendingReq, _controller.IsFresh))
                {
                    var reqSnap = pendingReq!;
                    var opSummary = CompactQuickActionPolicy.SummarizeOperation(reqSnap.Operation, reqSnap.Title, isNano ? 42 : 62);
                    if (!isNano && !string.IsNullOrEmpty(opSummary))
                    {
                        actionWrap.Children.Add(new Border
                        {
                            Background = UiKit.SoftBrush,
                            BorderBrush = UiKit.GlassSubtleRimBrush,
                            BorderThickness = new Thickness(0.8),
                            CornerRadius = new CornerRadius(4.5),
                            Padding = new Thickness(6.5, 2.5, 6.5, 2.5),
                            Margin = new Thickness(0, 0, 0, 4.5),
                            ToolTip = reqSnap.Operation ?? reqSnap.Title,
                            Child = new TextBlock
                            {
                                Text = opSummary,
                                FontFamily = UiKit.MonoFont,
                                FontSize = 10.2,
                                Foreground = UiKit.TextBrush,
                                TextWrapping = TextWrapping.NoWrap,
                                TextTrimming = TextTrimming.CharacterEllipsis
                            }
                        });
                    }

                    var requiresFullReview = CompactQuickActionPolicy.RequiresPopoverForAllow(reqSnap, isNano, isNano ? 42 : 62);
                    var pills = new WrapPanel { Orientation = Orientation.Horizontal };
                    pills.Children.Add(BuildMiniPillButton(
                        sendingQuick ? "处理中…" : (requiresFullReview ? "⋯ 查看并批准" : "✓ 允许一次"),
                        UiKit.GreenBrush,
                        UiKit.GreenBrush,
                        async () =>
                        {
                            if (requiresFullReview)
                            {
                                OpenQuickPopover();
                                return;
                            }
                            var (ok, err) = await _controller.SubmitQuickDecisionAsync(captured, reqSnap, "allow_once");
                            if (!ok && !string.IsNullOrWhiteSpace(err))
                                Dialogs.ShowMessage(this, "快捷批准", err!);
                        },
                        enabled: !sendingQuick,
                        tooltip: requiresFullReview
                            ? "命令较长或当前小窗已折叠，请先查看完整操作内容后确认"
                            : $"免展开仅允许这一次：{reqSnap.Operation ?? reqSnap.Title}"));

                    pills.Children.Add(BuildMiniPillButton(
                        "✕ 拒绝",
                        UiKit.WarningBrush,
                        UiKit.WarningBrush,
                        async () =>
                        {
                            var (ok, err) = await _controller.SubmitQuickDecisionAsync(captured, reqSnap, "deny");
                            if (!ok && !string.IsNullOrWhiteSpace(err))
                                Dialogs.ShowMessage(this, "快捷拒绝", err!);
                        },
                        enabled: !sendingQuick,
                        tooltip: "免展开拒绝本次请求"));

                    pills.Children.Add(BuildMiniPillButton(
                        "⋯ 详情",
                        UiKit.AccentBrush,
                        UiKit.GlassSubtleRimBrush,
                        OpenQuickPopover,
                        enabled: !sendingQuick,
                        tooltip: "在小窗浮层查看完整命令或发送自定义回复（不展开大窗）"));
                    actionWrap.Children.Add(pills);
                }
                else
                {
                    var qChips = !isNano ? CompactQuickActionPolicy.BuildInlineQuestionChips(pendingReq, 3) : [];
                    var pills = new WrapPanel { Orientation = Orientation.Horizontal };
                    if (qChips.Count > 0 && pendingReq is not null)
                    {
                        var reqSnap = pendingReq;
                        foreach (var chip in qChips)
                        {
                            var chipSnap = chip;
                            pills.Children.Add(BuildMiniPillButton(
                                chipSnap.Label,
                                UiKit.AccentBrush,
                                UiKit.AccentBrush,
                                async () =>
                                {
                                    var ans = new List<SessionAnswerPayloadDto>
                                    {
                                        new() { QuestionId = chipSnap.QuestionId, Choices = [chipSnap.OptionId] }
                                    };
                                    var (ok, err) = await _controller.SubmitQuickDecisionAsync(captured, reqSnap, "answer", ans);
                                    if (!ok && !string.IsNullOrWhiteSpace(err))
                                        Dialogs.ShowMessage(this, "快捷答复", err!);
                                },
                                enabled: !sendingQuick,
                                tooltip: $"免展开直接选答：{chipSnap.Label}"));
                        }
                    }

                    pills.Children.Add(BuildMiniPillButton(
                        pendingReq?.Kind == "question" ? "✎ 小窗答复…" : "⚡ 免展开处理…",
                        UiKit.WarningBrush,
                        UiKit.WarningBrush,
                        OpenQuickPopover,
                        enabled: !sendingQuick,
                        tooltip: "直接在小窗浮层处理提问/审批或发送回复，无需展开主窗口"));
                    actionWrap.Children.Add(pills);
                }

                inlineActionStrip = actionWrap;
            }

            var headerBtn = UiKit.BareButton(podCol, () =>
            {
                if (isWaiting && captured.SupportsReply)
                    OpenQuickPopover();
                else
                    ExpandToFullWorkbench();
            });
            headerBtn.HorizontalContentAlignment = HorizontalAlignment.Stretch;
            headerBtn.ToolTip = isWaiting && task.SupportsReply
                ? $"{task.Title}\n点击在小窗直接审批/答复（右键可展开完整工作台）"
                : $"{task.Title}\n点击展开完整工作台查看（右键可小窗快回）";

            var podContentStack = new StackPanel();
            podContentStack.Children.Add(headerBtn);
            if (inlineActionStrip is not null)
                podContentStack.Children.Add(inlineActionStrip);

            var podInner = new Grid();
            podInner.Children.Add(new Border
            {
                Width = 2.6,
                HorizontalAlignment = HorizontalAlignment.Left,
                Margin = new Thickness(-pad.Left, -pad.Top + 4, 0, -pad.Bottom + 4),
                CornerRadius = new CornerRadius(0, 1.4, 1.4, 0),
                Background = UiKit.RailBrush(effStatus, task.Tool),
                IsHitTestVisible = false
            });
            podInner.Children.Add(podContentStack);

            var podMenu = new ContextMenu();
            if (task.SupportsReply)
            {
                var quickMenu = new MenuItem { Header = "小窗快捷审批 / 回复（免展开）…" };
                quickMenu.Click += (_, _) => OpenQuickPopover();
                podMenu.Items.Add(quickMenu);
            }
            var fullMenu = new MenuItem { Header = "展开完整工作台查看" };
            fullMenu.Click += (_, _) => ExpandToFullWorkbench();
            podMenu.Items.Add(fullMenu);

            var podBorder = new Border
            {
                Background = UiKit.GlassTrackBrush,
                BorderBrush = defaultRim,
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(UiKit.PodRadius),
                Padding = pad,
                ClipToBounds = true,
                SnapsToDevicePixels = true,
                ContextMenu = podMenu,
                Child = podInner
            };
            podBorder.MouseEnter += (_, _) =>
            {
                podBorder.Background = UiKit.GlassCardHoverBrush;
                podBorder.BorderBrush = isWaiting ? UiKit.WarningBrush : UiKit.AccentBrush;
            };
            podBorder.MouseLeave += (_, _) =>
            {
                podBorder.Background = UiKit.GlassTrackBrush;
                podBorder.BorderBrush = defaultRim;
            };
            return podBorder;
        }

        UIElement BuildProgressBar(double remPercent, Brush fillBrush, double height = 5.0, double? idealTickPercent = null, bool tickWarning = false)
        {
            var solid = fillBrush as SolidColorBrush ?? UiKit.AccentBrush;
            return UiKit.SegmentedQuotaBar(
                remPercent,
                solid,
                height: Math.Max(4.2, height),
                idealTickPercent: idealTickPercent,
                tickWarning: tickWarning,
                stale: false,
                segments: 18);
        }

        FrameworkElement BuildQuotaItemRow(string? toolIcon, string titleText, UsageQuotaDto q)
        {
            var rem = Math.Clamp(q.Remaining ?? 0.0, 0.0, 100.0);
            var low = rem <= 15.0;
            var barColor = rem <= 5.0 ? UiKit.DangerBrush : low ? UiKit.WarningBrush : UiKit.AccentBrush;
            var pace = UsageFormatting.ComputeQuotaPace(q, now);

            var itemStack = new StackPanel();
            var qTop = new Grid { Margin = new Thickness(0, 0, 0, 2.5) };
            qTop.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            qTop.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            qTop.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            if (!string.IsNullOrEmpty(toolIcon))
            {
                var ico = UiKit.BrandImage(toolIcon, 13);
                ico.Margin = new Thickness(0, 0, 5, 0);
                ico.VerticalAlignment = VerticalAlignment.Center;
                Grid.SetColumn(ico, 0);
                qTop.Children.Add(ico);
            }

            var qTitleBlock = new TextBlock
            {
                Text = AppI18n.Tr(titleText),
                ToolTip = AppI18n.Tr(titleText),
                FontFamily = UiKit.AppFont,
                FontSize = isNano ? 11.2 : 11.5,
                FontWeight = !string.IsNullOrEmpty(toolIcon) ? FontWeights.Medium : FontWeights.Normal,
                Foreground = UiKit.TextBrush,
                TextWrapping = TextWrapping.NoWrap,
                TextTrimming = TextTrimming.CharacterEllipsis,
                VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(0, 0, 8, 0)
            };
            Grid.SetColumn(qTitleBlock, 1);
            qTop.Children.Add(qTitleBlock);

            var qPct = new TextBlock
            {
                Text = AppI18n.Tr($"剩余 {UsageFormatting.Percentage(rem)}"),
                FontFamily = UiKit.AppFont,
                FontSize = isNano ? 11.2 : 11.5,
                FontWeight = FontWeights.SemiBold,
                Foreground = low ? barColor : UiKit.TextBrush,
                VerticalAlignment = VerticalAlignment.Center
            };
            Grid.SetColumn(qPct, 2);
            qTop.Children.Add(qPct);
            itemStack.Children.Add(qTop);

            var bar = BuildProgressBar(rem, barColor, 4.6, pace?.IdealRemainingPercent, pace?.IsWarning == true);
            if (bar is FrameworkElement bfe) bfe.Margin = new Thickness(0, 0, 0, 2.0);
            itemStack.Children.Add(bar);

            var subGrid = new Grid();
            subGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            subGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            var resetBlock = new TextBlock
            {
                Text = AppI18n.Tr(UsageFormatting.ResetText(q, now)),
                FontFamily = UiKit.AppFont,
                FontSize = 10.2,
                Foreground = UiKit.MutedBrush,
                TextWrapping = TextWrapping.NoWrap,
                TextTrimming = TextTrimming.CharacterEllipsis,
                Margin = new Thickness(0, 0, 6, 0)
            };
            Grid.SetColumn(resetBlock, 0);
            subGrid.Children.Add(resetBlock);

            if (!string.IsNullOrEmpty(pace?.CompactLabel))
            {
                var paceBrush = pace.State == "exhausted"
                    ? UiKit.DangerBrush
                    : pace.IsWarning
                        ? UiKit.WarningBrush
                        : pace.State == "ahead"
                            ? UiKit.GreenBrush
                            : UiKit.MutedBrush;
                var paceBlock = new TextBlock
                {
                    Text = AppI18n.Tr(pace.CompactLabel),
                    ToolTip = AppI18n.Tr($"线性时间基准剩余 {UsageFormatting.Percentage(pace.IdealRemainingPercent)} · {pace.Label}"),
                    FontFamily = UiKit.AppFont,
                    FontSize = 10.0,
                    FontWeight = pace.IsWarning ? FontWeights.SemiBold : FontWeights.Normal,
                    Foreground = paceBrush,
                    TextWrapping = TextWrapping.NoWrap
                };
                Grid.SetColumn(paceBlock, 1);
                subGrid.Children.Add(paceBlock);
            }

            itemStack.Children.Add(subGrid);
            return itemStack;
        }

        // Collect all visible cross-provider quotas for Bento / Quota pages
        var allFlatQuotas = new List<(string Tool, string Brand, string? SourceLabel, UsageQuotaDto Quota)>();
        var displayedTools = new List<string> { "codex", "claude" };
        if (providers.Any(p => p.Tool == "antigravity") || checks.Any(c => c.Tool == "antigravity"))
            displayedTools.Add("antigravity");
        foreach (var tool in displayedTools)
        {
            var p = providers.FirstOrDefault(x => x.Tool == tool);
            var brand = MonitorTask.BrandFor(tool);
            var sources = UsageFormatting.VisibleSources(p, now);
            foreach (var src in sources)
            {
                var srcLbl = sources.Count > 1 ? src.Name : null;
                foreach (var q in src.Quotas)
                    allFlatQuotas.Add((tool, brand, srcLbl, q));
            }
        }

        var cards = new List<(string Title, UIElement Content)>();
        var toolFirstQuotaCardIndex = new Dictionary<string, int>(StringComparer.Ordinal);

        var wantOverview = ui.CompactContentMode != "tasks"
                           && (ui.CompactShowLowestQuota || ui.CompactShowTodayTokens || ui.CompactShowToolStrip);
        var wantTasks = ui.CompactContentMode is "overview" or "tasks";
        var wantQuotas = ui.CompactContentMode is "overview" or "quotas";

        if (wantOverview)
            cards.Add(("总览", new Border()));
        var firstTaskCardIdx = cards.Count;

        string? GetProviderTopModelsLine(UsageProviderDto? p)
        {
            if (p?.History?.Days is not { Count: > 0 } days) return null;
            var todayStr = UsageCalendar.FormatDay(UsageCalendar.TodayBeijing(now));
            var targetDay = days.FirstOrDefault(d => d.Day == todayStr && (d.Tokens ?? 0) > 0)
                            ?? days.LastOrDefault(d => (d.Tokens ?? 0) > 0);
            if (targetDay is null) return null;
            var shares = UsageFormatting.ComputeModelShares(targetDay);
            if (shares.Count == 0) return null;
            var topParts = shares.Take(2)
                .Select(s => $"{s.DisplayName} {UsageFormatting.Percentage(s.Percent)}")
                .ToList();
            return string.Join(" · ", topParts);
        }

        FrameworkElement BuildSevenDayTrendPod(double barHeight = 44.0, bool stretchVertical = false)
        {
            var bjToday = UsageCalendar.TodayBeijing(now);
            var dates = Enumerable.Range(0, 7).Select(i => bjToday.AddDays(i - 6)).ToList();
            var dayTotals = new long[7];
            for (var i = 0; i < 7; i++)
            {
                var ds = UsageCalendar.FormatDay(dates[i]);
                long sum = 0;
                foreach (var p in providers)
                {
                    var match = p.History?.Days?.FirstOrDefault(x => x.Day == ds);
                    if (match?.Tokens is > 0) sum += match.Tokens.Value;
                }
                if (i == 6 && sum == 0 && todayTotal > 0)
                    sum = todayTotal;
                dayTotals[i] = sum;
            }

            var maxTok = Math.Max(1L, dayTotals.Max());
            var weekSum = dayTotals.Sum();
            string WeekdayShort(DayOfWeek dow) => AppI18n.CurrentLanguage switch
            {
                "en" => dow switch
                {
                    DayOfWeek.Monday => "Mon",
                    DayOfWeek.Tuesday => "Tue",
                    DayOfWeek.Wednesday => "Wed",
                    DayOfWeek.Thursday => "Thu",
                    DayOfWeek.Friday => "Fri",
                    DayOfWeek.Saturday => "Sat",
                    _ => "Sun"
                },
                "ja" => dow switch
                {
                    DayOfWeek.Monday => "月",
                    DayOfWeek.Tuesday => "火",
                    DayOfWeek.Wednesday => "水",
                    DayOfWeek.Thursday => "木",
                    DayOfWeek.Friday => "金",
                    DayOfWeek.Saturday => "土",
                    _ => "日"
                },
                "ko" => dow switch
                {
                    DayOfWeek.Monday => "월",
                    DayOfWeek.Tuesday => "화",
                    DayOfWeek.Wednesday => "수",
                    DayOfWeek.Thursday => "목",
                    DayOfWeek.Friday => "금",
                    DayOfWeek.Saturday => "토",
                    _ => "일"
                },
                _ => dow switch
                {
                    DayOfWeek.Monday => "一",
                    DayOfWeek.Tuesday => "二",
                    DayOfWeek.Wednesday => "三",
                    DayOfWeek.Thursday => "四",
                    DayOfWeek.Friday => "五",
                    DayOfWeek.Saturday => "六",
                    _ => "日"
                }
            };

            var rootGrid = new Grid();
            rootGrid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
            rootGrid.RowDefinitions.Add(new RowDefinition { Height = stretchVertical ? new GridLength(1, GridUnitType.Star) : GridLength.Auto });

            var head = new Grid { Margin = new Thickness(0, 0, 0, 5.5) };
            head.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            head.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            head.Children.Add(new TextBlock
            {
                Text = AppI18n.Tr("近 7 日总 Token 趋势"),
                FontFamily = UiKit.AppFont,
                FontSize = 11.6,
                FontWeight = FontWeights.SemiBold,
                Foreground = UiKit.TextBrush,
                VerticalAlignment = VerticalAlignment.Center
            });
            var sumTxt = new TextBlock
            {
                Text = AppI18n.Tr($"7 日 {UsageFormatting.CompactTokens(weekSum)}"),
                FontFamily = UiKit.AppFont,
                FontSize = 10.8,
                FontWeight = FontWeights.Medium,
                Foreground = UiKit.AccentBrush,
                VerticalAlignment = VerticalAlignment.Center
            };
            Grid.SetColumn(sumTxt, 1);
            head.Children.Add(sumTxt);
            Grid.SetRow(head, 0);
            rootGrid.Children.Add(head);

            var chartGrid = new UniformGrid
            {
                Columns = 7,
                VerticalAlignment = stretchVertical ? VerticalAlignment.Bottom : VerticalAlignment.Top
            };
            for (var i = 0; i < 7; i++)
            {
                var isToday = i == 6;
                var tok = dayTotals[i];
                var hRatio = tok > 0 ? Math.Max(0.12, tok / (double)maxTok) : 0.06;
                var fillH = Math.Round(barHeight * hRatio, 1);

                var slot = new Grid { Height = barHeight, Margin = new Thickness(2.5, 0, 2.5, 0) };
                slot.Children.Add(new Border
                {
                    Background = UiKit.SurfaceBrush,
                    CornerRadius = new CornerRadius(3.5),
                    Opacity = 0.42
                });
                slot.Children.Add(new Border
                {
                    Height = fillH,
                    VerticalAlignment = VerticalAlignment.Bottom,
                    Background = isToday ? UiKit.AccentBrush : (tok > 0 ? UiKit.MutedBrush : UiKit.LineBrush),
                    CornerRadius = new CornerRadius(3.5),
                    Opacity = isToday ? 0.96 : (tok > 0 ? 0.48 : 0.35)
                });

                var col = new StackPanel
                {
                    Background = Brushes.Transparent,
                    ToolTip = $"{UsageCalendar.ShortDay(dates[i])}：{UsageFormatting.ExactTokens(tok)} Token"
                };
                col.Children.Add(slot);
                col.Children.Add(new TextBlock
                {
                    Text = WeekdayShort(dates[i].DayOfWeek),
                    FontFamily = UiKit.AppFont,
                    FontSize = 10.0,
                    FontWeight = isToday ? FontWeights.SemiBold : FontWeights.Normal,
                    Foreground = isToday ? UiKit.AccentBrush : UiKit.MutedBrush,
                    HorizontalAlignment = HorizontalAlignment.Center,
                    Margin = new Thickness(0, 3.0, 0, 0)
                });
                chartGrid.Children.Add(col);
            }
            Grid.SetRow(chartGrid, 1);
            rootGrid.Children.Add(chartGrid);

            return new Border
            {
                Background = UiKit.GlassTrackBrush,
                BorderBrush = UiKit.GlassSubtleRimBrush,
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(UiKit.PodRadius),
                Padding = new Thickness(10, 7.5, 10, 7.0),
                SnapsToDevicePixels = true,
                Child = rootGrid
            };
        }

        FrameworkElement? BuildTodayModelBreakdownPod(int maxModels = 3)
        {
            var todayStr = UsageCalendar.FormatDay(UsageCalendar.TodayBeijing(now));
            var aggregated = new List<(string Tool, string DisplayName, long Tokens)>();
            var usingToday = false;

            foreach (var p in providers)
            {
                if (p.History?.Days is not { Count: > 0 } days) continue;
                var todayEntry = days.FirstOrDefault(d => d.Day == todayStr && (d.Tokens ?? 0) > 0);
                if (todayEntry is not null)
                {
                    usingToday = true;
                    foreach (var s in UsageFormatting.ComputeModelShares(todayEntry))
                        if (s.Key != "__other__" && s.Tokens > 0)
                            aggregated.Add((p.Tool, s.DisplayName, s.Tokens));
                }
            }

            if (aggregated.Count == 0)
            {
                foreach (var p in providers)
                {
                    var latest = p.History?.Days?.LastOrDefault(d => (d.Tokens ?? 0) > 0);
                    if (latest is null) continue;
                    foreach (var s in UsageFormatting.ComputeModelShares(latest))
                        if (s.Key != "__other__" && s.Tokens > 0)
                            aggregated.Add((p.Tool, s.DisplayName, s.Tokens));
                }
            }

            if (aggregated.Count == 0) return null;

            var merged = aggregated
                .GroupBy(x => (x.Tool, x.DisplayName))
                .Select(g => (g.Key.Tool, g.Key.DisplayName, Tokens: g.Sum(v => v.Tokens)))
                .OrderByDescending(x => x.Tokens)
                .ToList();

            var totalTok = Math.Max(1L, merged.Sum(x => x.Tokens));
            var topRows = merged.Take(Math.Max(1, maxModels)).ToList();

            var stack = new StackPanel();
            var head = new Grid { Margin = new Thickness(0, 0, 0, 5.5) };
            head.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            head.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            head.Children.Add(new TextBlock
            {
                Text = usingToday ? "今日主力模型占比" : "最近主力模型占比",
                FontFamily = UiKit.AppFont,
                FontSize = 11.6,
                FontWeight = FontWeights.SemiBold,
                Foreground = UiKit.TextBrush,
                VerticalAlignment = VerticalAlignment.Center
            });
            var sumLabel = new TextBlock
            {
                Text = $"{UsageFormatting.CompactTokens(totalTok)} Token",
                FontFamily = UiKit.AppFont,
                FontSize = 10.6,
                FontWeight = FontWeights.Medium,
                Foreground = UiKit.AccentBrush,
                VerticalAlignment = VerticalAlignment.Center
            };
            Grid.SetColumn(sumLabel, 1);
            head.Children.Add(sumLabel);
            stack.Children.Add(head);

            for (var i = 0; i < topRows.Count; i++)
            {
                var item = topRows[i];
                var pct = item.Tokens * 100.0 / totalTok;
                var rowWrap = new StackPanel { Margin = new Thickness(0, 0, 0, i < topRows.Count - 1 ? 5.0 : 0) };
                var line = new Grid { Margin = new Thickness(0, 0, 0, 2.0) };
                line.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                line.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                line.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

                var ico = UiKit.BrandImage(item.Tool, 12);
                ico.Margin = new Thickness(0, 0, 5, 0);
                ico.VerticalAlignment = VerticalAlignment.Center;
                Grid.SetColumn(ico, 0);
                line.Children.Add(ico);

                var mName = new TextBlock
                {
                    Text = item.DisplayName,
                    FontFamily = UiKit.AppFont,
                    FontSize = 10.8,
                    Foreground = UiKit.TextBrush,
                    TextWrapping = TextWrapping.NoWrap,
                    TextTrimming = TextTrimming.CharacterEllipsis,
                    VerticalAlignment = VerticalAlignment.Center,
                    Margin = new Thickness(0, 0, 8, 0)
                };
                Grid.SetColumn(mName, 1);
                line.Children.Add(mName);

                var mRight = new TextBlock
                {
                    Text = $"{UsageFormatting.CompactTokens(item.Tokens)} · {UsageFormatting.Percentage(pct)}",
                    FontFamily = UiKit.AppFont,
                    FontSize = 10.4,
                    FontWeight = FontWeights.Medium,
                    Foreground = UiKit.MutedBrush,
                    VerticalAlignment = VerticalAlignment.Center
                };
                Grid.SetColumn(mRight, 2);
                line.Children.Add(mRight);
                rowWrap.Children.Add(line);

                rowWrap.Children.Add(BuildProgressBar(pct, UiKit.AccentBrush, 3.6));
                stack.Children.Add(rowWrap);
            }

            return new Border
            {
                Background = UiKit.GlassTrackBrush,
                BorderBrush = UiKit.GlassSubtleRimBrush,
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(UiKit.PodRadius),
                Padding = new Thickness(10, 7.5, 10, 7.5),
                SnapsToDevicePixels = true,
                Child = stack
            };
        }

        FrameworkElement BuildClusterSummaryFillerTile()
        {
            var waitingCnt = activeTasks.Count(t => t.EffectiveStatus == "waiting");
            var runningCnt = activeTasks.Count(t => t.EffectiveStatus == "running");
            var col = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
            var top = new Grid();
            top.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            top.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            top.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            var dot = new Border
            {
                Width = 6,
                Height = 6,
                CornerRadius = new CornerRadius(3),
                Background = _controller.OnlineDeviceCount > 0 ? UiKit.GreenBrush : UiKit.MutedBrush,
                VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(0, 0, 6, 0)
            };
            Grid.SetColumn(dot, 0);
            top.Children.Add(dot);
            var title = new TextBlock
            {
                Text = $"在线电脑 {_controller.OnlineDeviceCount} 台",
                FontFamily = UiKit.AppFont,
                FontSize = 12.0,
                FontWeight = FontWeights.SemiBold,
                Foreground = UiKit.TextBrush,
                VerticalAlignment = VerticalAlignment.Center
            };
            Grid.SetColumn(title, 1);
            top.Children.Add(title);
            var tok = new TextBlock
            {
                Text = $"今日 {UsageFormatting.CompactTokens(todayTotal)}",
                FontFamily = UiKit.AppFont,
                FontSize = 10.8,
                Foreground = UiKit.AccentBrush,
                VerticalAlignment = VerticalAlignment.Center
            };
            Grid.SetColumn(tok, 2);
            top.Children.Add(tok);
            col.Children.Add(top);

            var sub = waitingCnt > 0
                ? $"待处理 {waitingCnt} 项 · 运行中 {runningCnt} 项 · 点击任一任务展开处理"
                : $"运行中 {runningCnt} 项 · 点击任一任务直达详情或继续对话";
            col.Children.Add(new TextBlock
            {
                Text = sub,
                FontFamily = UiKit.AppFont,
                FontSize = 10.5,
                Foreground = UiKit.MutedBrush,
                TextWrapping = TextWrapping.NoWrap,
                TextTrimming = TextTrimming.CharacterEllipsis,
                Margin = new Thickness(12, 3, 0, 0)
            });

            return new Border
            {
                Background = UiKit.GlassTrackBrush,
                BorderBrush = UiKit.GlassSubtleRimBrush,
                BorderThickness = new Thickness(0.8),
                CornerRadius = new CornerRadius(UiKit.PodRadius),
                Padding = new Thickness(10, 6.0, 10, 6.0),
                Opacity = 0.88,
                SnapsToDevicePixels = true,
                Child = col
            };
        }

        Grid BuildCompactSectionHeader(string leftTitle, string rightLabel, double bottomMargin = 6.5)
        {
            var headGrid = new Grid { Margin = new Thickness(0, 0, 0, bottomMargin) };
            headGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            headGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            headGrid.Children.Add(new TextBlock
            {
                Text = leftTitle,
                FontFamily = UiKit.AppFont,
                FontSize = 12.6,
                FontWeight = FontWeights.SemiBold,
                Foreground = UiKit.TextBrush,
                VerticalAlignment = VerticalAlignment.Center
            });
            var hRight = new TextBlock
            {
                Text = rightLabel,
                FontFamily = UiKit.AppFont,
                FontSize = 10.8,
                Foreground = UiKit.MutedBrush,
                VerticalAlignment = VerticalAlignment.Center
            };
            Grid.SetColumn(hRight, 1);
            headGrid.Children.Add(hRight);
            return headGrid;
        }

        // 1. Measured + Balanced DP Active Task Cards (Zero bottom clipping, zero 1-item orphans!)
        if (wantTasks)
        {
            if (activeTasks.Count == 0)
            {
                if (!wantOverview || ui.CompactContentMode == "tasks")
                {
                    var emptyCol = new StackPanel
                    {
                        HorizontalAlignment = HorizontalAlignment.Center,
                        VerticalAlignment = VerticalAlignment.Center
                    };
                    var t1 = UiKit.Heading("当前没有进行中的任务", 13.5);
                    t1.HorizontalAlignment = HorizontalAlignment.Center;
                    emptyCol.Children.Add(t1);
                    if (!isNano)
                    {
                        var t2 = UiKit.Body("所有已连接电脑会话均已完成或待命", 11.5, UiKit.MutedBrush);
                        t2.HorizontalAlignment = HorizontalAlignment.Center;
                        t2.Margin = new Thickness(0, 4, 0, 10);
                        emptyCol.Children.Add(t2);
                        var openBtn = UiKit.SecondaryButton("展开工作台", ToggleCompactMode, glyph: "mini");
                        openBtn.HorizontalAlignment = HorizontalAlignment.Center;
                        emptyCol.Children.Add(openBtn);
                    }
                    cards.Add(("活跃任务 (0)", emptyCol));
                }
            }
            else if (plan.Columns >= 2)
            {
                var showHeader = !isNano;
                var headerH = showHeader ? MeasureH(BuildCompactSectionHeader("活跃任务双栏看板", "99/99"), exactBodyW) : 0.0;
                var availTaskH = Math.Max(52.0, exactBodyH - headerH);
                var colGap = isNano ? 5.0 : 6.5;
                var colW = Math.Max(80.0, (exactBodyW - colGap) / 2.0);

                var rowPairs = new List<(MonitorTask Left, MonitorTask? Right, FrameworkElement LeftPod, FrameworkElement? RightPod, double RowH)>();
                for (var idx = 0; idx < activeTasks.Count; idx += 2)
                {
                    var leftTask = activeTasks[idx];
                    var rightTask = idx + 1 < activeTasks.Count ? activeTasks[idx + 1] : null;
                    var leftPod = BuildCompactTaskPod(leftTask, plan.ShowTaskMeta, plan.ShowTaskPreview);
                    var rightPod = rightTask is not null ? BuildCompactTaskPod(rightTask, plan.ShowTaskMeta, plan.ShowTaskPreview) : null;
                    var rH = Math.Max(MeasureH(leftPod, colW), rightPod is not null ? MeasureH(rightPod, colW) : 0.0);
                    rowPairs.Add((leftTask, rightTask, leftPod, rightPod, rH));
                }

                var rowPages = ResponsiveLayoutPolicy.PartitionBalanced(rowPairs, r => r.RowH, availTaskH, colGap);
                var startOffset = 0;
                for (var pIdx = 0; pIdx < rowPages.Count; pIdx++)
                {
                    var pageRows = rowPages[pIdx];
                    var sliceTasks = new List<MonitorTask>();
                    var slicePods = new List<FrameworkElement>();
                    foreach (var rp in pageRows)
                    {
                        sliceTasks.Add(rp.Left);
                        slicePods.Add(rp.LeftPod);
                        if (rp.Right is not null && rp.RightPod is not null)
                        {
                            sliceTasks.Add(rp.Right);
                            slicePods.Add(rp.RightPod);
                        }
                    }

                    var startNo = startOffset + 1;
                    var endNo = startOffset + sliceTasks.Count;
                    startOffset = endNo;
                    var rangeLabel = rowPages.Count == 1
                        ? $"共 {activeTasks.Count} 项"
                        : $"{startNo}–{endNo} / {activeTasks.Count}";

                    var pageCol = new StackPanel { ClipToBounds = true };
                    if (showHeader)
                        pageCol.Children.Add(BuildCompactSectionHeader("活跃任务双栏看板", rangeLabel));

                    var naturalGridH = pageRows.Sum(r => r.RowH) + Math.Max(0, pageRows.Count - 1) * colGap;
                    var usedGridH = naturalGridH;

                    if (!isNano && sliceTasks.Count <= 4 && naturalGridH < availTaskH * 0.62)
                    {
                        var richPods = sliceTasks.Select(t => BuildCompactTaskPod(t, plan.ShowTaskMeta, showPreviewRow: true, expandedDetail: true)).ToList();
                        if (richPods.Count % 2 == 1 && richPods.Count >= 3)
                            richPods.Add(BuildClusterSummaryFillerTile());
                        var richGrid = BuildResponsiveCardGrid(richPods, 2, gap: colGap);
                        var richH = MeasureH(richGrid, exactBodyW);
                        if (richH <= availTaskH)
                        {
                            slicePods = richPods;
                            usedGridH = richH;
                        }
                    }

                    if (!isNano && slicePods.Count % 2 == 1 && slicePods.Count >= 3)
                    {
                        var filler = BuildClusterSummaryFillerTile();
                        var fillerH = MeasureH(filler, colW);
                        var lastRowDelta = Math.Max(0.0, fillerH - pageRows[^1].RowH);
                        if (usedGridH + lastRowDelta <= availTaskH)
                        {
                            slicePods.Add(filler);
                            usedGridH += lastRowDelta;
                        }
                    }

                    var finalGrid = BuildResponsiveCardGrid(slicePods, 2, gap: colGap);
                    usedGridH = MeasureH(finalGrid, exactBodyW);
                    pageCol.Children.Add(finalGrid);

                    if (!isNano && sliceTasks.Count <= 2 && availTaskH - usedGridH >= 106.0)
                    {
                        var trend = BuildSevenDayTrendPod(barHeight: 36.0);
                        var trendH = MeasureH(trend, exactBodyW);
                        if (usedGridH + 7.5 + trendH <= availTaskH)
                        {
                            trend.Margin = new Thickness(0, 7.5, 0, 0);
                            pageCol.Children.Add(trend);
                        }
                    }

                    var pageTitle = rowPages.Count > 1
                        ? $"活跃任务 ({startNo}–{endNo}/{activeTasks.Count})"
                        : $"活跃任务 ({activeTasks.Count})";
                    cards.Add((pageTitle, pageCol));
                }
            }
            else
            {
                // 1-Column Exact-Measured Balanced DP Packer (eliminates bottom clipping AND 1-item tail orphans!)
                var showHeader = plan.Kind != CompactLayoutKind.MicroCapsule;
                var headerH = showHeader ? MeasureH(BuildCompactSectionHeader("活跃任务", "99/99"), exactBodyW) : 0.0;
                var availTaskH = Math.Max(48.0, exactBodyH - headerH);
                var rowGap = isNano ? 5.0 : 5.5;

                var measuredTasks = activeTasks.Select(t =>
                {
                    var pod = BuildCompactTaskPod(t, plan.ShowTaskMeta, plan.ShowTaskPreview);
                    return (Task: t, Pod: pod, Height: MeasureH(pod, exactBodyW));
                }).ToList();

                var taskPages = ResponsiveLayoutPolicy.PartitionBalanced(measuredTasks, x => x.Height, availTaskH, rowGap);
                var startOffset = 0;
                for (var pIdx = 0; pIdx < taskPages.Count; pIdx++)
                {
                    var slice = taskPages[pIdx];
                    var startNo = startOffset + 1;
                    var endNo = startOffset + slice.Count;
                    startOffset = endNo;
                    var rangeLabel = taskPages.Count == 1
                        ? $"共 {activeTasks.Count} 项"
                        : $"{startNo}–{endNo} / {activeTasks.Count}";

                    var pageCol = new StackPanel { ClipToBounds = true };
                    if (showHeader)
                        pageCol.Children.Add(BuildCompactSectionHeader("活跃任务", rangeLabel));

                    var naturalH = slice.Sum(x => x.Height) + Math.Max(0, slice.Count - 1) * rowGap;
                    FrameworkElement chosenList = BuildResponsiveCardGrid(slice.Select(x => x.Pod).ToList(), 1, gap: rowGap);
                    var usedListH = naturalH;

                    // Only upgrade sparse pages to rich expanded detail when exact measurement confirms zero clipping!
                    if (!isNano && slice.Count <= 3 && naturalH < availTaskH * 0.62)
                    {
                        var richPods = slice.Select(x => BuildCompactTaskPod(x.Task, plan.ShowTaskMeta, showPreviewRow: true, expandedDetail: true)).ToList();
                        var richList = BuildResponsiveCardGrid(richPods, 1, gap: 6.5);
                        var richH = MeasureH(richList, exactBodyW);
                        if (richH <= availTaskH)
                        {
                            chosenList = richList;
                            usedListH = richH;
                        }
                    }

                    pageCol.Children.Add(chosenList);

                    if (!isNano && slice.Count <= 3 && usedListH < availTaskH * 0.66)
                    {
                        var filler = BuildClusterSummaryFillerTile();
                        var fillerH = MeasureH(filler, exactBodyW);
                        if (usedListH + 7.0 + fillerH <= availTaskH)
                        {
                            filler.Margin = new Thickness(0, 7.0, 0, 0);
                            pageCol.Children.Add(filler);
                        }
                    }

                    var pageTitle = taskPages.Count > 1
                        ? $"活跃任务 ({startNo}–{endNo}/{activeTasks.Count})"
                        : $"活跃任务 ({activeTasks.Count})";
                    cards.Add((pageTitle, pageCol));
                }
            }
        }

        var firstQuotaCardIdx = cards.Count;

        // 2. Measured + Balanced DP Quota & Local Usage Cards (Zero empty orphan pages, zero bottom clipping!)
        if (wantQuotas)
        {
            List<(string? SourceLabel, UsageQuotaDto Quota)> CollectToolQuotas(string tool)
            {
                var p = providers.FirstOrDefault(x => x.Tool == tool);
                var sources = UsageFormatting.VisibleSources(p, now);
                var list = new List<(string? SourceLabel, UsageQuotaDto Quota)>();
                foreach (var src in sources)
                {
                    var srcLabel = sources.Count > 1 ? src.Name : null;
                    foreach (var q in src.Quotas)
                        list.Add((srcLabel, q));
                }
                return list;
            }

            FrameworkElement BuildSingleProviderPod(
                string tool,
                IReadOnlyList<(string? SourceLabel, UsageQuotaDto Quota)> shownQuotas,
                bool allowTopModels,
                bool stretchForBento,
                int partIdx = 0,
                int partTotal = 1)
            {
                var p = providers.FirstOrDefault(x => x.Tool == tool);
                var brand = MonitorTask.BrandFor(tool);
                var titleLabel = partTotal > 1 ? $"{brand} ({partIdx + 1}/{partTotal})" : brand;

                var col = new StackPanel { VerticalAlignment = stretchForBento ? VerticalAlignment.Center : VerticalAlignment.Top };
                var hGrid = new Grid { Margin = new Thickness(0, 0, 0, isNano ? 3.5 : 5.5) };
                hGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                hGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                hGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

                var icon = UiKit.BrandImage(tool, isNano ? 13.5 : 14.5);
                icon.Margin = new Thickness(0, 0, 6, 0);
                icon.VerticalAlignment = VerticalAlignment.Center;
                Grid.SetColumn(icon, 0);
                hGrid.Children.Add(icon);

                var bTxt = new TextBlock
                {
                    Text = titleLabel,
                    FontFamily = UiKit.AppFont,
                    FontSize = isNano ? 12.0 : 12.4,
                    FontWeight = FontWeights.SemiBold,
                    Foreground = UiKit.TextBrush,
                    TextWrapping = TextWrapping.NoWrap,
                    TextTrimming = TextTrimming.CharacterEllipsis,
                    VerticalAlignment = VerticalAlignment.Center,
                    Margin = new Thickness(0, 0, 6, 0)
                };
                Grid.SetColumn(bTxt, 1);
                hGrid.Children.Add(bTxt);

                var tokRight = p?.TodayTokens is > 0
                    ? $"今日 {UsageFormatting.CompactTokens(p.TodayTokens)}"
                    : "今日 0";
                var tokTxt = new TextBlock
                {
                    Text = tokRight,
                    FontFamily = UiKit.AppFont,
                    FontSize = 10.6,
                    FontWeight = FontWeights.Medium,
                    Foreground = p?.TodayTokens is > 0 ? UiKit.AccentBrush : UiKit.MutedBrush,
                    VerticalAlignment = VerticalAlignment.Center
                };
                Grid.SetColumn(tokTxt, 2);
                hGrid.Children.Add(tokTxt);
                col.Children.Add(hGrid);

                if (shownQuotas.Count == 0)
                {
                    var chk = checks.FirstOrDefault(c => c.Tool == tool);
                    var toolActiveCnt = activeTasks.Count(t => t.Tool == tool);
                    var fallbackMsg = chk is not null
                        ? UsageFormatting.QuotaCheckText(chk.EffectiveState)
                        : (toolActiveCnt > 0 ? $"当前 {toolActiveCnt} 个活跃会话 · 暂无官方窗口读数" : "暂未收到官方额度窗口读数");
                    col.Children.Add(new TextBlock
                    {
                        Text = fallbackMsg,
                        FontFamily = UiKit.AppFont,
                        FontSize = 10.6,
                        Foreground = UiKit.MutedBrush,
                        TextWrapping = TextWrapping.NoWrap,
                        TextTrimming = TextTrimming.CharacterEllipsis,
                        Margin = new Thickness(0, 1, 0, 1.5)
                    });
                }
                else
                {
                    for (var qi = 0; qi < shownQuotas.Count; qi++)
                    {
                        var (srcLbl, q) = shownQuotas[qi];
                        var rawTitle = UsageFormatting.QuotaDisplayTitle(q);
                        var fullTitle = string.IsNullOrEmpty(srcLbl) ? rawTitle : $"{srcLbl} · {rawTitle}";
                        var row = BuildQuotaItemRow(null, fullTitle, q);
                        if (qi < shownQuotas.Count - 1)
                            row.Margin = new Thickness(0, 0, 0, isNano ? 3.8 : 5.5);
                        col.Children.Add(row);
                    }
                }

                var topModels = allowTopModels && !isNano && shownQuotas.Count <= 2 ? GetProviderTopModelsLine(p) : null;
                if (!string.IsNullOrEmpty(topModels))
                {
                    col.Children.Add(new TextBlock
                    {
                        Text = $"今日模型：{topModels}",
                        FontFamily = UiKit.AppFont,
                        FontSize = 10.2,
                        Foreground = UiKit.MutedBrush,
                        TextWrapping = TextWrapping.NoWrap,
                        TextTrimming = TextTrimming.CharacterEllipsis,
                        Margin = new Thickness(0, 4.5, 0, 0)
                    });
                }

                return new Border
                {
                    Background = UiKit.GlassTrackBrush,
                    BorderBrush = UiKit.GlassSubtleRimBrush,
                    BorderThickness = new Thickness(1),
                    CornerRadius = new CornerRadius(UiKit.PodRadius),
                    Padding = isNano ? new Thickness(9.5, 6.2, 9.5, 6.2) : new Thickness(10, 7.2, 10, 7.2),
                    SnapsToDevicePixels = true,
                    Child = col
                };
            }

            List<(FrameworkElement Element, double Height, int ShownCount)> BuildProviderSummaryPods(
                string tool,
                double maxPodH,
                double availW,
                bool stretchForBento = false,
                int hardCapPerPod = 4)
            {
                var flatQuotas = CollectToolQuotas(tool);
                if (flatQuotas.Count == 0)
                {
                    var emptyPod = BuildSingleProviderPod(tool, [], allowTopModels: !isNano, stretchForBento);
                    var eh = MeasureH(emptyPod, availW);
                    if (eh > maxPodH && !isNano)
                    {
                        emptyPod = BuildSingleProviderPod(tool, [], allowTopModels: false, stretchForBento);
                        eh = MeasureH(emptyPod, availW);
                    }
                    return [(emptyPod, eh, 0)];
                }

                if (flatQuotas.Count <= hardCapPerPod)
                {
                    if (!isNano)
                    {
                        var richPod = BuildSingleProviderPod(tool, flatQuotas, allowTopModels: true, stretchForBento);
                        var richH = MeasureH(richPod, availW);
                        if (richH <= maxPodH)
                            return [(richPod, richH, flatQuotas.Count)];
                    }

                    var compactPod = BuildSingleProviderPod(tool, flatQuotas, allowTopModels: false, stretchForBento);
                    var compactH = MeasureH(compactPod, availW);
                    if (compactH <= maxPodH || flatQuotas.Count == 1)
                        return [(compactPod, compactH, flatQuotas.Count)];
                }

                // Automatically chunk multi-quota providers so NO pod ever clips at the bottom!
                var chosenChunk = 1;
                for (var cand = Math.Min(hardCapPerPod, flatQuotas.Count - 1); cand >= 2; cand--)
                {
                    var allFit = true;
                    var totalParts = (int)Math.Ceiling(flatQuotas.Count / (double)cand);
                    for (var pi = 0; pi < totalParts; pi++)
                    {
                        var sub = flatQuotas.Skip(pi * cand).Take(cand).ToList();
                        var probe = BuildSingleProviderPod(tool, sub, allowTopModels: false, stretchForBento, pi, totalParts);
                        if (MeasureH(probe, availW) > maxPodH)
                        {
                            allFit = false;
                            break;
                        }
                    }
                    if (allFit)
                    {
                        chosenChunk = cand;
                        break;
                    }
                }

                var result = new List<(FrameworkElement Element, double Height, int ShownCount)>();
                var parts = (int)Math.Ceiling(flatQuotas.Count / (double)chosenChunk);
                for (var pi = 0; pi < parts; pi++)
                {
                    var sub = flatQuotas.Skip(pi * chosenChunk).Take(chosenChunk).ToList();
                    var pod = BuildSingleProviderPod(tool, sub, allowTopModels: false, stretchForBento, pi, parts);
                    result.Add((pod, MeasureH(pod, availW), sub.Count));
                }
                return result;
            }

            (FrameworkElement Tile, int ShownCount) BuildBentoProviderQuadrant(string tool, double quadrantW, double quadrantH)
            {
                var allQ = CollectToolQuotas(tool);
                for (var cap = Math.Min(2, allQ.Count); cap >= 1; cap--)
                {
                    var slice = allQ.Take(cap).ToList();
                    var withModels = BuildSingleProviderPod(tool, slice, allowTopModels: true, stretchForBento: true);
                    if (MeasureH(withModels, quadrantW) <= quadrantH)
                        return (withModels, cap);

                    var plain = BuildSingleProviderPod(tool, slice, allowTopModels: false, stretchForBento: true);
                    if (MeasureH(plain, quadrantW) <= quadrantH || cap == 1)
                        return (plain, cap);
                }

                var fallback = BuildSingleProviderPod(tool, [], allowTopModels: true, stretchForBento: true);
                if (MeasureH(fallback, quadrantW) > quadrantH)
                    fallback = BuildSingleProviderPod(tool, [], allowTopModels: false, stretchForBento: true);
                return (fallback, 0);
            }

            if (plan.Kind == CompactLayoutKind.WideBento)
            {
                // Exact-Measured 2×2 Executive Bento Matrix: [Codex | Antigravity] over [Claude Code | 7-Day Trend]
                var matrixCardIdx = cards.Count;
                foreach (var t in new[] { "codex", "claude", "antigravity" })
                    toolFirstQuotaCardIndex[t] = matrixCardIdx;

                var bentoGap = 9.0;
                var quadrantW = Math.Max(110.0, (exactBodyW - bentoGap) / 2.0);
                var quadrantH = Math.Max(76.0, Math.Floor((exactBodyH - bentoGap) / 2.0));

                var matrixGrid = new Grid
                {
                    Height = Math.Min(exactBodyH, quadrantH * 2.0 + bentoGap),
                    ClipToBounds = true
                };
                matrixGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                matrixGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(bentoGap) });
                matrixGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                matrixGrid.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
                matrixGrid.RowDefinitions.Add(new RowDefinition { Height = new GridLength(bentoGap) });
                matrixGrid.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });

                var shownByTool = new Dictionary<string, int>(StringComparer.Ordinal);

                var (codexTile, codexShown) = BuildBentoProviderQuadrant("codex", quadrantW, quadrantH);
                shownByTool["codex"] = codexShown;
                Grid.SetRow(codexTile, 0);
                Grid.SetColumn(codexTile, 0);
                matrixGrid.Children.Add(codexTile);

                var secondRightTool = providers.Any(p => p.Tool == "antigravity") || checks.Any(c => c.Tool == "antigravity")
                    ? "antigravity"
                    : "claude";
                var (trTile, trShown) = BuildBentoProviderQuadrant(secondRightTool, quadrantW, quadrantH);
                shownByTool[secondRightTool] = trShown;
                Grid.SetRow(trTile, 0);
                Grid.SetColumn(trTile, 2);
                matrixGrid.Children.Add(trTile);

                var bottomLeftTool = secondRightTool == "antigravity" ? "claude" : "antigravity";
                var (blTile, blShown) = BuildBentoProviderQuadrant(bottomLeftTool, quadrantW, quadrantH);
                shownByTool[bottomLeftTool] = blShown;
                Grid.SetRow(blTile, 2);
                Grid.SetColumn(blTile, 0);
                matrixGrid.Children.Add(blTile);

                var trendBarH = Math.Clamp(quadrantH - 54.0, 22.0, 60.0);
                var brTrend = BuildSevenDayTrendPod(barHeight: trendBarH, stretchVertical: true);
                Grid.SetRow(brTrend, 2);
                Grid.SetColumn(brTrend, 2);
                matrixGrid.Children.Add(brTrend);

                cards.Add(("额度与今日用量", matrixGrid));

                // Spill any unshown quota windows onto measured 2-column overflow pages so zero windows are lost or clipped
                var overflowQuotas = new List<(string Tool, string Brand, string? SourceLabel, UsageQuotaDto Quota)>();
                foreach (var tool in displayedTools)
                {
                    var brand = MonitorTask.BrandFor(tool);
                    var list = CollectToolQuotas(tool);
                    var skipCnt = shownByTool.GetValueOrDefault(tool, 0);
                    foreach (var extra in list.Skip(skipCnt))
                        overflowQuotas.Add((tool, brand, extra.SourceLabel, extra.Quota));
                }
                if (overflowQuotas.Count > 0)
                {
                    var colGap = 7.0;
                    var colW = Math.Max(90.0, (exactBodyW - colGap) / 2.0);
                    var extraTiles = overflowQuotas.Select(entry =>
                    {
                        var raw = UsageFormatting.QuotaDisplayTitle(entry.Quota);
                        var lbl = string.IsNullOrEmpty(entry.SourceLabel) ? $"{entry.Brand} · {raw}" : $"{entry.Brand} ({entry.SourceLabel}) · {raw}";
                        return (FrameworkElement)new Border
                        {
                            Background = UiKit.GlassTrackBrush,
                            BorderBrush = UiKit.GlassSubtleRimBrush,
                            BorderThickness = new Thickness(1),
                            CornerRadius = new CornerRadius(UiKit.PodRadius),
                            Padding = new Thickness(9.5, 6.5, 9.5, 6.5),
                            Child = BuildQuotaItemRow(entry.Tool, lbl, entry.Quota)
                        };
                    }).ToList();

                    var extraRows = new List<(FrameworkElement Left, FrameworkElement? Right, double RowH)>();
                    for (var idx = 0; idx < extraTiles.Count; idx += 2)
                    {
                        var l = extraTiles[idx];
                        var r = idx + 1 < extraTiles.Count ? extraTiles[idx + 1] : null;
                        var rH = Math.Max(MeasureH(l, colW), r is not null ? MeasureH(r, colW) : 0.0);
                        extraRows.Add((l, r, rH));
                    }

                    var extraPages = ResponsiveLayoutPolicy.PartitionBalanced(extraRows, x => x.RowH, exactBodyH, colGap);
                    for (var ep = 0; ep < extraPages.Count; ep++)
                    {
                        var pageTiles = new List<FrameworkElement>();
                        foreach (var row in extraPages[ep])
                        {
                            pageTiles.Add(row.Left);
                            if (row.Right is not null) pageTiles.Add(row.Right);
                        }
                        var title = extraPages.Count == 1 ? "更多额度窗口" : $"更多额度窗口 ({ep + 1}/{extraPages.Count})";
                        cards.Add((title, BuildResponsiveCardGrid(pageTiles, 2, gap: colGap)));
                    }
                }
            }
            else if (plan.Columns >= 2 && allFlatQuotas.Count > 0)
            {
                // WideRibbon (< 250h, >= 450w): exact-measured 2-column quota rows
                var colGap = 6.5;
                var colW = Math.Max(90.0, (exactBodyW - colGap) / 2.0);
                var rowItems = new List<(List<string> Tools, FrameworkElement Left, FrameworkElement? Right, double RowH)>();
                for (var idx = 0; idx < allFlatQuotas.Count; idx += 2)
                {
                    FrameworkElement MakeTile((string Tool, string Brand, string? SourceLabel, UsageQuotaDto Quota) entry)
                    {
                        var raw = UsageFormatting.QuotaDisplayTitle(entry.Quota);
                        var lbl = string.IsNullOrEmpty(entry.SourceLabel) ? $"{entry.Brand} · {raw}" : $"{entry.Brand} ({entry.SourceLabel}) · {raw}";
                        return new Border
                        {
                            Background = UiKit.GlassTrackBrush,
                            BorderBrush = UiKit.GlassSubtleRimBrush,
                            BorderThickness = new Thickness(1),
                            CornerRadius = new CornerRadius(UiKit.PodRadius),
                            Padding = new Thickness(9, 6, 9, 6),
                            Child = BuildQuotaItemRow(entry.Tool, lbl, entry.Quota)
                        };
                    }

                    var eL = allFlatQuotas[idx];
                    var tL = MakeTile(eL);
                    var tools = new List<string> { eL.Tool };
                    FrameworkElement? tR = null;
                    if (idx + 1 < allFlatQuotas.Count)
                    {
                        var eR = allFlatQuotas[idx + 1];
                        tR = MakeTile(eR);
                        tools.Add(eR.Tool);
                    }
                    var rH = Math.Max(MeasureH(tL, colW), tR is not null ? MeasureH(tR, colW) : 0.0);
                    rowItems.Add((tools, tL, tR, rH));
                }

                var ribbonPages = ResponsiveLayoutPolicy.PartitionBalanced(rowItems, r => r.RowH, exactBodyH, colGap);
                for (var qp = 0; qp < ribbonPages.Count; qp++)
                {
                    var cardIdx = cards.Count;
                    var tiles = new List<FrameworkElement>();
                    foreach (var row in ribbonPages[qp])
                    {
                        foreach (var t in row.Tools)
                            toolFirstQuotaCardIndex.TryAdd(t, cardIdx);
                        tiles.Add(row.Left);
                        if (row.Right is not null) tiles.Add(row.Right);
                    }
                    cards.Add((ribbonPages.Count > 1 ? $"官方额度 ({qp + 1}/{ribbonPages.Count})" : "官方额度",
                        BuildResponsiveCardGrid(tiles, 2, gap: colGap)));
                }
            }
            else
            {
                // 1-Column Exact-Measured + Balanced DP Quota & Usage Pods + Sparse-Page Enrichment
                var packGap = isNano ? 5.0 : 6.5;
                var podEntries = new List<(List<string> Tools, string Kind, FrameworkElement Element, double Height)>();

                foreach (var tool in displayedTools)
                {
                    var p = providers.FirstOrDefault(x => x.Tool == tool);
                    var hasData = (p?.Quotas?.Any(q => !q.Stale && !q.IsExpired(now)) == true)
                                  || (p?.TodayTokens is > 0)
                                  || checks.Any(c => c.Tool == tool)
                                  || ui.CompactContentMode == "quotas";
                    if (!hasData) continue;

                    var pods = BuildProviderSummaryPods(tool, maxPodH: exactBodyH, availW: exactBodyW, hardCapPerPod: isNano ? 2 : 4);
                    foreach (var (podEl, podH, _) in pods)
                        podEntries.Add(([tool], "provider", podEl, podH));
                }

                if (!isNano && exactBodyH >= 150.0 && (todayTotal > 0 || providers.Any(p => p.History?.Days?.Count > 0)))
                {
                    var trendPod = BuildSevenDayTrendPod(barHeight: 38.0);
                    var trendH = MeasureH(trendPod, exactBodyW);
                    if (trendH <= exactBodyH)
                        podEntries.Add(([], "trend", trendPod, trendH));
                }

                var packedPages = ResponsiveLayoutPolicy.PartitionBalanced(podEntries, e => e.Height, exactBodyH, packGap);
                var modelBreakdownPlaced = false;

                for (var pi = 0; pi < packedPages.Count; pi++)
                {
                    var pack = packedPages[pi];
                    var usedH = pack.Sum(x => x.Height) + Math.Max(0, pack.Count - 1) * packGap;

                    // Enrich sparse pages (< 65% fill) with cross-provider Today Model Share Breakdown when measured to fit!
                    if (!isNano && !modelBreakdownPlaced && usedH < exactBodyH * 0.65)
                    {
                        for (var maxM = 3; maxM >= 1; maxM--)
                        {
                            var modelPod = BuildTodayModelBreakdownPod(maxModels: maxM);
                            if (modelPod is null) break;
                            var mH = MeasureH(modelPod, exactBodyW);
                            if (usedH + packGap + mH <= exactBodyH)
                            {
                                pack.Add(([], "models", modelPod, mH));
                                usedH += packGap + mH;
                                modelBreakdownPlaced = true;
                                break;
                            }
                        }
                    }

                    // If this page holds the 7-day trend chart and still has clean vertical room, scale chart bar height proportionally!
                    var trendIdx = pack.FindIndex(x => x.Kind == "trend");
                    if (!isNano && trendIdx >= 0 && exactBodyH - usedH >= 20.0)
                    {
                        var extraBar = Math.Min(64.0, 38.0 + Math.Floor((exactBodyH - usedH) * 0.55));
                        if (extraBar > 40.0)
                        {
                            var tallerTrend = BuildSevenDayTrendPod(barHeight: extraBar);
                            var tallerH = MeasureH(tallerTrend, exactBodyW);
                            var newTotal = usedH - pack[trendIdx].Height + tallerH;
                            if (newTotal <= exactBodyH)
                            {
                                pack[trendIdx] = ([], "trend", tallerTrend, tallerH);
                                usedH = newTotal;
                            }
                        }
                    }

                    var cardIdx = cards.Count;
                    var pageCol = new StackPanel { ClipToBounds = true };
                    for (var ei = 0; ei < pack.Count; ei++)
                    {
                        foreach (var t in pack[ei].Tools)
                            toolFirstQuotaCardIndex.TryAdd(t, cardIdx);
                        pack[ei].Element.Margin = new Thickness(0, 0, 0, ei < pack.Count - 1 ? packGap : 0);
                        pageCol.Children.Add(pack[ei].Element);
                    }

                    var title = packedPages.Count == 1
                        ? "额度与今日用量"
                        : $"额度与用量 ({pi + 1}/{packedPages.Count})";
                    cards.Add((title, pageCol));
                }
            }
        }

        // 3. Populate Slot 0 Adaptive Overview Card — Exact-Measured Across All 5 Breakpoint Archetypes!
        if (wantOverview)
        {
            StackPanel BuildLowestQuotaBlock(bool includeTodayRight = true)
            {
                var block = new StackPanel();
                if (ui.CompactShowLowestQuota && lowest is { } lq)
                {
                    var rem = Math.Clamp(lq.Quota.Remaining ?? 0.0, 0.0, 100.0);
                    var isCritical = rem <= 5.0;
                    var isLow = rem <= 20.0;
                    var meterBrush = isCritical ? UiKit.DangerBrush : isLow ? UiKit.WarningBrush : UiKit.AccentBrush;

                    var topGrid = new Grid();
                    topGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                    topGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                    topGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

                    var bIcon = UiKit.BrandImage(lq.Tool, 15);
                    bIcon.Margin = new Thickness(0, 0, 6, 0);
                    bIcon.VerticalAlignment = VerticalAlignment.Center;
                    Grid.SetColumn(bIcon, 0);
                    topGrid.Children.Add(bIcon);

                    var fullQuotaTitle = AppI18n.Tr($"{lq.Brand} · {UsageFormatting.QuotaDisplayTitle(lq.Quota)}");
                    var bTitle = new TextBlock
                    {
                        Text = fullQuotaTitle,
                        ToolTip = fullQuotaTitle,
                        FontFamily = UiKit.AppFont,
                        FontSize = 12.0,
                        FontWeight = FontWeights.SemiBold,
                        Foreground = UiKit.TextBrush,
                        TextWrapping = TextWrapping.NoWrap,
                        TextTrimming = TextTrimming.CharacterEllipsis,
                        VerticalAlignment = VerticalAlignment.Center,
                        Margin = new Thickness(0, 0, 8, 0)
                    };
                    Grid.SetColumn(bTitle, 1);
                    topGrid.Children.Add(bTitle);

                    var pctBadge = new Border
                    {
                        Background = UiKit.GlassTrackBrush,
                        BorderBrush = isLow ? meterBrush : UiKit.GlassSubtleRimBrush,
                        BorderThickness = new Thickness(0.8),
                        CornerRadius = new CornerRadius(4.5),
                        Padding = new Thickness(5.5, 1, 5.5, 1),
                        VerticalAlignment = VerticalAlignment.Center,
                        Child = new TextBlock
                        {
                            Text = AppI18n.Tr($"剩余 {UsageFormatting.Percentage(rem)}"),
                            FontFamily = UiKit.AppFont,
                            FontSize = 10.6,
                            FontWeight = FontWeights.SemiBold,
                            Foreground = isLow ? meterBrush : UiKit.TextBrush
                        }
                    };
                    Grid.SetColumn(pctBadge, 2);
                    topGrid.Children.Add(pctBadge);
                    block.Children.Add(topGrid);

                    var heroPace = UsageFormatting.ComputeQuotaPace(lq.Quota, now);
                    var bar = BuildProgressBar(rem, meterBrush, 4.8, heroPace?.IdealRemainingPercent, heroPace?.IsWarning == true);
                    if (bar is FrameworkElement bfe)
                        bfe.Margin = new Thickness(0, isNano ? 5.0 : 6.5, 0, isNano ? 4.0 : 5.5);
                    block.Children.Add(bar);

                    var metaGrid = new Grid();
                    metaGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                    metaGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

                    var baseReset = AppI18n.Tr(UsageFormatting.ResetText(lq.Quota, now));
                    var resetLine = !string.IsNullOrEmpty(heroPace?.CompactLabel)
                        ? $"{baseReset} · {AppI18n.Tr(heroPace.CompactLabel)}"
                        : baseReset;
                    var resetTxt = new TextBlock
                    {
                        Text = resetLine,
                        ToolTip = heroPace is not null
                            ? $"{baseReset} · {AppI18n.Tr(heroPace.Label)}"
                            : baseReset,
                        FontFamily = UiKit.AppFont,
                        FontSize = 10.6,
                        Foreground = heroPace?.IsWarning == true ? UiKit.WarningBrush : UiKit.MutedBrush,
                        TextWrapping = TextWrapping.NoWrap,
                        TextTrimming = TextTrimming.CharacterEllipsis,
                        VerticalAlignment = VerticalAlignment.Center,
                        Margin = new Thickness(0, 0, 8, 0)
                    };
                    Grid.SetColumn(resetTxt, 0);
                    metaGrid.Children.Add(resetTxt);

                    if (includeTodayRight && ui.CompactShowTodayTokens)
                    {
                        var tokLabel = new TextBlock
                        {
                            Text = AppI18n.Tr($"今日 {UsageFormatting.CompactTokens(todayTotal)} Token"),
                            FontFamily = UiKit.AppFont,
                            FontSize = 10.6,
                            FontWeight = FontWeights.Medium,
                            Foreground = UiKit.AccentBrush,
                            VerticalAlignment = VerticalAlignment.Center
                        };
                        Grid.SetColumn(tokLabel, 1);
                        metaGrid.Children.Add(tokLabel);
                    }
                    block.Children.Add(metaGrid);
                }
                else if (ui.CompactShowTodayTokens)
                {
                    block.Children.Add(UiKit.Body("今日已记录本地用量", 11.2, UiKit.MutedBrush));
                    var bigTok = UiKit.Heading($"{UsageFormatting.CompactTokens(todayTotal)} Token", isNano ? 17.5 : 19.5);
                    bigTok.Margin = new Thickness(0, 3, 0, 0);
                    block.Children.Add(bigTok);
                }
                return block;
            }

            if (plan.Kind == CompactLayoutKind.WideRibbon)
            {
                // Archetype 2: 2-Column Horizontal Status Ribbon ([Left: Quota | Right: Focus Task])
                var ribbonGrid = new Grid { ClipToBounds = true };
                ribbonGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1.05, GridUnitType.Star) });
                ribbonGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(12) });
                ribbonGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1.0, GridUnitType.Star) });

                var leftBox = BuildLowestQuotaBlock(includeTodayRight: true);
                leftBox.VerticalAlignment = VerticalAlignment.Center;
                Grid.SetColumn(leftBox, 0);
                ribbonGrid.Children.Add(leftBox);

                var vSep = new Border { Width = 1, Background = UiKit.SplitDividerBrush, HorizontalAlignment = HorizontalAlignment.Center };
                Grid.SetColumn(vSep, 1);
                ribbonGrid.Children.Add(vSep);

                var rightColW = Math.Max(90.0, (exactBodyW - 12.0) * (1.0 / 2.05));
                var rightStack = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
                if (activeTasks.Count > 0)
                {
                    var maxCand = Math.Min(Math.Max(1, plan.OverviewTaskCount), activeTasks.Count);
                    var fittedPods = new List<FrameworkElement>();
                    var usedR = 0.0;
                    for (var i = 0; i < maxCand; i++)
                    {
                        var pod = BuildCompactTaskPod(activeTasks[i], showMetaRow: plan.ShowTaskMeta && maxCand == 1, showPreviewRow: false);
                        var pH = MeasureH(pod, rightColW);
                        var needed = fittedPods.Count == 0 ? pH : pH + 4.5;
                        if (fittedPods.Count > 0 && usedR + needed > exactBodyH)
                            break;
                        fittedPods.Add(pod);
                        usedR += needed;
                    }
                    for (var i = 0; i < fittedPods.Count; i++)
                    {
                        if (i < fittedPods.Count - 1) fittedPods[i].Margin = new Thickness(0, 0, 0, 4.5);
                        rightStack.Children.Add(fittedPods[i]);
                    }
                }
                else
                {
                    var idleTxt = UiKit.Body("当前没有活跃任务\n所有电脑会话待命中", 11.2, UiKit.MutedBrush);
                    idleTxt.TextAlignment = TextAlignment.Center;
                    rightStack.Children.Add(idleTxt);
                }
                Grid.SetColumn(rightStack, 2);
                ribbonGrid.Children.Add(rightStack);

                cards[0] = ("横向双栏速览", ribbonGrid);
            }
            else if (plan.Kind == CompactLayoutKind.WideBento)
            {
                // Archetype 5: Exact-Measured 2-Column Bento Dashboard ([Quota | Stats] + [All Quotas | Active Tasks])!
                var bentoRoot = new Grid { ClipToBounds = true };
                bentoRoot.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
                bentoRoot.RowDefinitions.Add(new RowDefinition { Height = new GridLength(9) });
                bentoRoot.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });

                var topBento = new Grid();
                topBento.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1.15, GridUnitType.Star) });
                topBento.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(9) });
                topBento.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(0.85, GridUnitType.Star) });

                var tlTile = new Border
                {
                    Background = UiKit.GlassTrackBrush,
                    BorderBrush = UiKit.GlassSubtleRimBrush,
                    BorderThickness = new Thickness(1),
                    CornerRadius = new CornerRadius(UiKit.PodRadius),
                    Padding = new Thickness(10.5, 8, 10.5, 8),
                    Child = BuildLowestQuotaBlock(includeTodayRight: false)
                };
                Grid.SetColumn(tlTile, 0);
                topBento.Children.Add(tlTile);

                var waitingCount = activeTasks.Count(t => t.EffectiveStatus == "waiting");
                var runningCount = activeTasks.Count(t => t.EffectiveStatus == "running");
                var statsStack = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
                statsStack.Children.Add(new TextBlock
                {
                    Text = "今日本地总用量",
                    FontFamily = UiKit.AppFont,
                    FontSize = 10.6,
                    Foreground = UiKit.MutedBrush
                });
                statsStack.Children.Add(new TextBlock
                {
                    Text = $"{UsageFormatting.CompactTokens(todayTotal)} Token",
                    FontFamily = UiKit.AppFont,
                    FontSize = 16.0,
                    FontWeight = FontWeights.SemiBold,
                    Foreground = UiKit.TextBrush,
                    TextWrapping = TextWrapping.NoWrap,
                    TextTrimming = TextTrimming.CharacterEllipsis,
                    Margin = new Thickness(0, 1.5, 0, 3.5)
                });
                var statMeta = waitingCount > 0
                    ? $"待处理 {waitingCount} · 运行中 {runningCount}"
                    : $"活跃任务 {activeTasks.Count} · 在线 {_controller.OnlineDeviceCount} 台";
                statsStack.Children.Add(new TextBlock
                {
                    Text = statMeta,
                    FontFamily = UiKit.AppFont,
                    FontSize = 10.6,
                    FontWeight = waitingCount > 0 ? FontWeights.SemiBold : FontWeights.Normal,
                    Foreground = waitingCount > 0 ? UiKit.WarningBrush : UiKit.AccentBrush,
                    TextWrapping = TextWrapping.NoWrap,
                    TextTrimming = TextTrimming.CharacterEllipsis
                });

                var trTile = new Border
                {
                    Background = UiKit.GlassTrackBrush,
                    BorderBrush = waitingCount > 0 ? UiKit.WarningBrush : UiKit.GlassSubtleRimBrush,
                    BorderThickness = new Thickness(1),
                    CornerRadius = new CornerRadius(UiKit.PodRadius),
                    Padding = new Thickness(10.5, 8, 10.5, 8),
                    Child = statsStack
                };
                Grid.SetColumn(trTile, 2);
                topBento.Children.Add(trTile);

                Grid.SetRow(topBento, 0);
                bentoRoot.Children.Add(topBento);

                var topBentoH = MeasureH(topBento, exactBodyW);
                var remSplitH = exactBodyH - topBentoH - 9.0;

                if (remSplitH >= 68.0)
                {
                    var bottomSplit = new Grid { ClipToBounds = true };
                    bottomSplit.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                    bottomSplit.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(11) });
                    bottomSplit.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1.08, GridUnitType.Star) });

                    var leftColW = Math.Max(96.0, (exactBodyW - 11.0) * (1.0 / 2.08));
                    var rightColW = Math.Max(96.0, (exactBodyW - 11.0) * (1.08 / 2.08));

                    // Bottom-Left: Exact-Measured Official Quotas Column
                    var qCol = new StackPanel { ClipToBounds = true };
                    var qHead = new Grid { Margin = new Thickness(2, 0, 2, 5.5) };
                    qHead.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                    qHead.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                    qHead.Children.Add(new TextBlock
                    {
                        Text = "各工具官方额度",
                        FontFamily = UiKit.AppFont,
                        FontSize = 11.4,
                        FontWeight = FontWeights.SemiBold,
                        Foreground = UiKit.MutedBrush
                    });
                    var qHeadH = MeasureH(qHead, leftColW);
                    var availLeftH = Math.Max(36.0, remSplitH - qHeadH);

                    var fittedQuotaBoxes = new List<Border>();
                    var usedLeftH = 0.0;
                    for (var qi = 0; qi < allFlatQuotas.Count; qi++)
                    {
                        var entry = allFlatQuotas[qi];
                        var shortLbl = $"{entry.Brand} · {UsageFormatting.QuotaDisplayTitle(entry.Quota)}";
                        var qRowBox = new Border
                        {
                            Background = UiKit.GlassTrackBrush,
                            BorderBrush = UiKit.GlassSubtleRimBrush,
                            BorderThickness = new Thickness(1),
                            CornerRadius = new CornerRadius(UiKit.PodRadius),
                            Padding = new Thickness(9, 5.8, 9, 5.8),
                            Child = BuildQuotaItemRow(entry.Tool, shortLbl, entry.Quota)
                        };
                        var boxH = MeasureH(qRowBox, leftColW);
                        var needed = fittedQuotaBoxes.Count == 0 ? boxH : boxH + 5.0;
                        if (fittedQuotaBoxes.Count > 0 && usedLeftH + needed > availLeftH)
                            break;
                        if (fittedQuotaBoxes.Count == 0 && boxH > availLeftH)
                            break;
                        fittedQuotaBoxes.Add(qRowBox);
                        usedLeftH += needed;
                    }

                    if (allFlatQuotas.Count > fittedQuotaBoxes.Count && cards.Count > firstQuotaCardIdx)
                    {
                        var moreQ = UiKit.LinkButton($"全部 {allFlatQuotas.Count} 项 →", () => JumpCompactCard(firstQuotaCardIdx));
                        Grid.SetColumn(moreQ, 1);
                        qHead.Children.Add(moreQ);
                    }
                    qCol.Children.Add(qHead);

                    if (fittedQuotaBoxes.Count == 0)
                    {
                        var barH = Math.Clamp(availLeftH - 54.0, 22.0, 46.0);
                        var trend = BuildSevenDayTrendPod(barHeight: barH);
                        if (MeasureH(trend, leftColW) <= availLeftH)
                            qCol.Children.Add(trend);
                    }
                    else
                    {
                        for (var qi = 0; qi < fittedQuotaBoxes.Count; qi++)
                        {
                            fittedQuotaBoxes[qi].Margin = new Thickness(0, 0, 0, qi < fittedQuotaBoxes.Count - 1 ? 5.0 : 0);
                            qCol.Children.Add(fittedQuotaBoxes[qi]);
                        }
                        var leftRem = availLeftH - usedLeftH - 6.0;
                        if (fittedQuotaBoxes.Count <= 2 && leftRem >= 78.0)
                        {
                            var barH = Math.Clamp(leftRem - 54.0, 22.0, 42.0);
                            var miniTrend = BuildSevenDayTrendPod(barHeight: barH);
                            if (MeasureH(miniTrend, leftColW) <= leftRem)
                            {
                                miniTrend.Margin = new Thickness(0, 6, 0, 0);
                                qCol.Children.Add(miniTrend);
                            }
                        }
                    }
                    Grid.SetColumn(qCol, 0);
                    bottomSplit.Children.Add(qCol);

                    var midLine = new Border { Width = 1, Background = UiKit.SplitDividerBrush, HorizontalAlignment = HorizontalAlignment.Center };
                    Grid.SetColumn(midLine, 1);
                    bottomSplit.Children.Add(midLine);

                    // Bottom-Right: Exact-Measured Active Tasks Column
                    var tCol = new StackPanel { ClipToBounds = true };
                    var tHead = new Grid { Margin = new Thickness(2, 0, 2, 5.5) };
                    tHead.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                    tHead.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                    tHead.Children.Add(new TextBlock
                    {
                        Text = $"活跃会话 ({activeTasks.Count})",
                        FontFamily = UiKit.AppFont,
                        FontSize = 11.4,
                        FontWeight = FontWeights.SemiBold,
                        Foreground = UiKit.MutedBrush
                    });
                    var tHeadH = MeasureH(tHead, rightColW);
                    var availRightH = Math.Max(36.0, remSplitH - tHeadH);

                    var fittedRightTasks = new List<FrameworkElement>();
                    var usedRightH = 0.0;
                    for (var ti = 0; ti < activeTasks.Count; ti++)
                    {
                        var pod = BuildCompactTaskPod(activeTasks[ti], plan.ShowTaskMeta, showPreviewRow: false);
                        var pH = MeasureH(pod, rightColW);
                        var needed = fittedRightTasks.Count == 0 ? pH : pH + 5.0;
                        if (fittedRightTasks.Count > 0 && usedRightH + needed > availRightH)
                            break;
                        if (fittedRightTasks.Count == 0 && pH > availRightH)
                            break;
                        fittedRightTasks.Add(pod);
                        usedRightH += needed;
                    }

                    if (activeTasks.Count > fittedRightTasks.Count && cards.Count > firstTaskCardIdx)
                    {
                        var moreT = UiKit.LinkButton("翻页 →", () => JumpCompactCard(firstTaskCardIdx));
                        Grid.SetColumn(moreT, 1);
                        tHead.Children.Add(moreT);
                    }
                    tCol.Children.Add(tHead);

                    if (activeTasks.Count == 0)
                    {
                        var emptyBox = new Border
                        {
                            Background = UiKit.GlassTrackBrush,
                            BorderBrush = UiKit.GlassSubtleRimBrush,
                            BorderThickness = new Thickness(1),
                            CornerRadius = new CornerRadius(UiKit.PodRadius),
                            Padding = new Thickness(12, 14, 12, 14),
                            Child = UiKit.Body("当前没有进行中的任务\n电脑会话均已完成或待命", 11.4, UiKit.MutedBrush)
                        };
                        if (MeasureH(emptyBox, rightColW) <= availRightH)
                            tCol.Children.Add(emptyBox);
                    }
                    else
                    {
                        for (var ti = 0; ti < fittedRightTasks.Count; ti++)
                        {
                            fittedRightTasks[ti].Margin = new Thickness(0, 0, 0, ti < fittedRightTasks.Count - 1 ? 5.0 : 0);
                            tCol.Children.Add(fittedRightTasks[ti]);
                        }
                    }
                    Grid.SetColumn(tCol, 2);
                    bottomSplit.Children.Add(tCol);

                    Grid.SetRow(bottomSplit, 2);
                    bentoRoot.Children.Add(bottomSplit);
                }

                cards[0] = ("双栏全览看板", bentoRoot);
            }
            else
            {
                // Archetypes 1, 3, 4: Exact-Measured Single-Column MicroCapsule / CompactTile / StandardStack
                var heroCol = new StackPanel { ClipToBounds = true };
                var usedHeroH = 0.0;

                var primaryBlock = BuildLowestQuotaBlock(includeTodayRight: true);
                var hasPrimary = primaryBlock.Children.Count > 0;
                if (hasPrimary)
                {
                    heroCol.Children.Add(primaryBlock);
                    usedHeroH += MeasureH(primaryBlock, exactBodyW);
                }

                if (ui.CompactShowToolStrip)
                {
                    var toolSummaries = new List<(string Tool, string ShortLabel, string Metric, double? RemPct, bool Low)>();
                    foreach (var (toolId, shortName) in new[] { ("codex", "Codex"), ("claude", "Claude"), ("antigravity", "AGY") })
                    {
                        var p = providers.FirstOrDefault(x => x.Tool == toolId);
                        var minQuota = p?.Quotas?
                            .Where(q => !q.Stale && !q.IsExpired(now) && q.Remaining.HasValue)
                            .OrderBy(q => q.Remaining!.Value)
                            .FirstOrDefault();
                        if (minQuota?.Remaining is { } r)
                            toolSummaries.Add((toolId, shortName, UsageFormatting.Percentage(r), r, r <= 15.0));
                        else if (p?.TodayTokens is > 0)
                            toolSummaries.Add((toolId, shortName, UsageFormatting.CompactTokens(p.TodayTokens), null, false));
                    }

                    if (toolSummaries.Count > 0)
                    {
                        FrameworkElement BuildPillChipStrip()
                        {
                            var chipList = toolSummaries.Select(item =>
                            {
                                var capturedTool = item.Tool;
                                var cellGrid = new Grid { VerticalAlignment = VerticalAlignment.Center };
                                cellGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                                cellGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                                cellGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

                                var ico = UiKit.BrandImage(item.Tool, 12.5);
                                ico.Margin = new Thickness(0, 0, 4.5, 0);
                                ico.VerticalAlignment = VerticalAlignment.Center;
                                Grid.SetColumn(ico, 0);
                                cellGrid.Children.Add(ico);

                                var nameTxt = new TextBlock
                                {
                                    Text = item.ShortLabel,
                                    FontFamily = UiKit.AppFont,
                                    FontSize = 10.8,
                                    Foreground = UiKit.MutedBrush,
                                    TextWrapping = TextWrapping.NoWrap,
                                    TextTrimming = TextTrimming.CharacterEllipsis,
                                    VerticalAlignment = VerticalAlignment.Center
                                };
                                Grid.SetColumn(nameTxt, 1);
                                cellGrid.Children.Add(nameTxt);

                                var valTxt = new TextBlock
                                {
                                    Text = item.Metric,
                                    FontFamily = UiKit.AppFont,
                                    FontSize = 11,
                                    FontWeight = FontWeights.SemiBold,
                                    Foreground = item.Low ? UiKit.WarningBrush : UiKit.TextBrush,
                                    VerticalAlignment = VerticalAlignment.Center,
                                    Margin = new Thickness(4, 0, 0, 0)
                                };
                                Grid.SetColumn(valTxt, 2);
                                cellGrid.Children.Add(valTxt);

                                var chipBd = new Border
                                {
                                    Background = UiKit.GlassTrackBrush,
                                    BorderBrush = UiKit.GlassSubtleRimBrush,
                                    BorderThickness = new Thickness(0.8),
                                    CornerRadius = new CornerRadius(5.5),
                                    Padding = new Thickness(7.5, 4.2, 7.5, 4.2),
                                    SnapsToDevicePixels = true,
                                    Child = cellGrid
                                };

                                var microBtn = UiKit.BareButton(chipBd, () =>
                                {
                                    if (toolFirstQuotaCardIndex.TryGetValue(capturedTool, out var targetIdx))
                                        JumpCompactCard(targetIdx);
                                });
                                microBtn.ToolTip = $"点击跳转至 {MonitorTask.BrandFor(item.Tool)} 额度卡片";
                                return (FrameworkElement)microBtn;
                            }).ToList();

                            return BuildResponsiveCardGrid(chipList, Math.Min(3, chipList.Count), gap: 6.0);
                        }

                        FrameworkElement? chosenStrip = null;
                        var divTop = isNano ? 4.5 : 7.0;
                        var divBottom = isNano ? 4.0 : 6.0;
                        var divTotalH = hasPrimary ? (1.0 + divTop + divBottom) : 0.0;

                        if (plan.ShowVisualToolTiles)
                        {
                            var tileList = toolSummaries.Select(item =>
                            {
                                var capturedTool = item.Tool;
                                var tStack = new StackPanel();
                                var top = new Grid();
                                top.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                                top.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                                top.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

                                var ico = UiKit.BrandImage(item.Tool, 12.5);
                                ico.Margin = new Thickness(0, 0, 4.5, 0);
                                Grid.SetColumn(ico, 0);
                                top.Children.Add(ico);

                                var nm = new TextBlock
                                {
                                    Text = item.ShortLabel,
                                    FontFamily = UiKit.AppFont,
                                    FontSize = 11,
                                    Foreground = UiKit.MutedBrush,
                                    TextWrapping = TextWrapping.NoWrap,
                                    TextTrimming = TextTrimming.CharacterEllipsis
                                };
                                Grid.SetColumn(nm, 1);
                                top.Children.Add(nm);

                                var val = new TextBlock
                                {
                                    Text = item.Metric,
                                    FontFamily = UiKit.AppFont,
                                    FontSize = 11,
                                    FontWeight = FontWeights.SemiBold,
                                    Foreground = item.Low ? UiKit.WarningBrush : UiKit.TextBrush,
                                    Margin = new Thickness(4, 0, 0, 0)
                                };
                                Grid.SetColumn(val, 2);
                                top.Children.Add(val);
                                tStack.Children.Add(top);

                                if (item.RemPct is { } rp)
                                {
                                    var miniBar = BuildProgressBar(rp, rp <= 5 ? UiKit.DangerBrush : item.Low ? UiKit.WarningBrush : UiKit.AccentBrush, 3.5);
                                    if (miniBar is FrameworkElement mb) mb.Margin = new Thickness(0, 4.0, 0, 0);
                                    tStack.Children.Add(miniBar);
                                }

                                var tileBd = new Border
                                {
                                    Background = UiKit.GlassTrackBrush,
                                    BorderBrush = UiKit.GlassSubtleRimBrush,
                                    BorderThickness = new Thickness(1),
                                    CornerRadius = new CornerRadius(5.5),
                                    Padding = new Thickness(7.5, 5.0, 7.5, 5.0),
                                    Child = tStack
                                };
                                var btn = UiKit.BareButton(tileBd, () =>
                                {
                                    if (toolFirstQuotaCardIndex.TryGetValue(capturedTool, out var targetIdx))
                                        JumpCompactCard(targetIdx);
                                });
                                btn.ToolTip = $"点击查看 {MonitorTask.BrandFor(item.Tool)} 详细官方额度";
                                return (FrameworkElement)btn;
                            }).ToList();

                            var visualStrip = BuildResponsiveCardGrid(tileList, Math.Min(3, tileList.Count), gap: 6.0);
                            if (usedHeroH + divTotalH + MeasureH(visualStrip, exactBodyW) <= exactBodyH)
                                chosenStrip = visualStrip;
                        }

                        if (chosenStrip is null)
                        {
                            var pillStrip = BuildPillChipStrip();
                            if (usedHeroH + divTotalH + MeasureH(pillStrip, exactBodyW) <= exactBodyH)
                                chosenStrip = pillStrip;
                        }

                        if (chosenStrip is not null)
                        {
                            if (hasPrimary)
                            {
                                heroCol.Children.Add(new Border
                                {
                                    Height = 1,
                                    Background = UiKit.GlassSubtleRimBrush,
                                    Margin = new Thickness(0, divTop, 0, divBottom),
                                    Opacity = 0.65
                                });
                            }
                            heroCol.Children.Add(chosenStrip);
                            usedHeroH += divTotalH + MeasureH(chosenStrip, exactBodyW);
                        }
                    }
                }

                if (ui.CompactContentMode == "overview" && plan.OverviewTaskCount > 0 && activeTasks.Count > 0)
                {
                    var secDivH = heroCol.Children.Count > 0 ? (isNano ? 9.5 : 14.5) : 0.0;
                    var spotHeader = new Grid { Margin = new Thickness(0, 0, 0, 5.0) };
                    spotHeader.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                    spotHeader.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                    var shLeft = new TextBlock
                    {
                        Text = $"当前焦点任务（共 {activeTasks.Count} 项）",
                        FontFamily = UiKit.AppFont,
                        FontSize = 11.2,
                        FontWeight = FontWeights.Medium,
                        Foreground = UiKit.MutedBrush,
                        TextWrapping = TextWrapping.NoWrap,
                        TextTrimming = TextTrimming.CharacterEllipsis,
                        VerticalAlignment = VerticalAlignment.Center
                    };
                    Grid.SetColumn(shLeft, 0);
                    spotHeader.Children.Add(shLeft);

                    var showSpotHeader = !isNano;
                    var spotHeadH = showSpotHeader ? MeasureH(spotHeader, exactBodyW) : 0.0;
                    var remForTasks = exactBodyH - usedHeroH - secDivH - spotHeadH;
                    var spotGap = 5.0;

                    var fittedSpotTasks = new List<(MonitorTask Task, FrameworkElement Pod, double Height)>();
                    var usedSpotH = 0.0;
                    var maxOverviewTasks = Math.Min(5, Math.Max(1, plan.OverviewTaskCount));
                    for (var si = 0; si < activeTasks.Count && fittedSpotTasks.Count < maxOverviewTasks; si++)
                    {
                        var pod = BuildCompactTaskPod(activeTasks[si], !isNano && plan.ShowTaskMeta, showPreviewRow: false, tightPad: isNano);
                        var pH = MeasureH(pod, exactBodyW);
                        var needed = fittedSpotTasks.Count == 0 ? pH : pH + spotGap;
                        if (usedSpotH + needed > remForTasks)
                            break;
                        fittedSpotTasks.Add((activeTasks[si], pod, pH));
                        usedSpotH += needed;
                    }

                    if (fittedSpotTasks.Count > 0)
                    {
                        if (heroCol.Children.Count > 0)
                        {
                            heroCol.Children.Add(new Border
                            {
                                Height = 1,
                                Background = UiKit.GlassSubtleRimBrush,
                                Margin = new Thickness(0, isNano ? 5.0 : 7.5, 0, isNano ? 4.5 : 6.0),
                                Opacity = 0.65
                            });
                        }

                        if (showSpotHeader)
                        {
                            if (activeTasks.Count > fittedSpotTasks.Count && cards.Count > firstTaskCardIdx)
                            {
                                var jumpTasksBtn = UiKit.LinkButton("更多 ↓", () => JumpCompactCard(firstTaskCardIdx));
                                Grid.SetColumn(jumpTasksBtn, 1);
                                spotHeader.Children.Add(jumpTasksBtn);
                            }
                            heroCol.Children.Add(spotHeader);
                        }

                        IReadOnlyList<FrameworkElement> finalSpotPods = fittedSpotTasks.Select(x => x.Pod).ToList();
                        if (!isNano && fittedSpotTasks.Count <= 2 && usedSpotH < remForTasks * 0.68)
                        {
                            var richPods = fittedSpotTasks
                                .Select(x => BuildCompactTaskPod(x.Task, plan.ShowTaskMeta, showPreviewRow: true, expandedDetail: true))
                                .ToList();
                            var richStack = BuildResponsiveCardGrid(richPods, 1, gap: 5.5);
                            if (MeasureH(richStack, exactBodyW) <= remForTasks)
                                finalSpotPods = richPods;
                        }

                        heroCol.Children.Add(BuildResponsiveCardGrid(finalSpotPods, 1, gap: spotGap));
                        usedHeroH += secDivH + spotHeadH + MeasureH(heroCol.Children[^1], exactBodyW);
                    }
                }
                else if (ui.CompactContentMode == "overview" && activeTasks.Count == 0 && exactBodyH - usedHeroH >= 104.0)
                {
                    var remIdle = exactBodyH - usedHeroH - 9.0;
                    var barH = Math.Clamp(remIdle - 54.0, 24.0, 48.0);
                    var idleTrend = BuildSevenDayTrendPod(barHeight: barH);
                    if (MeasureH(idleTrend, exactBodyW) <= remIdle)
                    {
                        idleTrend.Margin = new Thickness(0, 9, 0, 0);
                        heroCol.Children.Add(idleTrend);
                    }
                }

                cards[0] = ("今日额度总览", heroCol);
            }
        }

        if (cards.Count == 0)
        {
            var fallback = UiKit.Body("所有显示模块均已关闭，点击右上角齿轮开启要展示的卡片。", 12, UiKit.MutedBrush);
            fallback.VerticalAlignment = VerticalAlignment.Center;
            fallback.TextAlignment = TextAlignment.Center;
            cards.Add(("精简小窗", fallback));
        }

        var totalCards = cards.Count;
        _compactCardIndex = ((_compactCardIndex % totalCards) + totalCards) % totalCards;
        var activeCard = cards[_compactCardIndex];

        var hudGrid = new Grid
        {
            Background = Brushes.Transparent,
            ClipToBounds = true
        };

        hudGrid.PreviewMouseWheel += (_, e) =>
        {
            if (totalCards <= 1) return;
            var ts = DateTimeOffset.UtcNow;
            if ((ts - _lastCompactWheelAt).TotalMilliseconds < 140)
            {
                e.Handled = true;
                return;
            }
            _lastCompactWheelAt = ts;
            StepCompactCard(e.Delta < 0 ? 1 : -1);
            e.Handled = true;
        };

        UIElement centeredBodyHost = (activeTasks.Count == 0 && allFlatQuotas.Count == 0)
            ? UiKit.SafeVerticalCenterHost(activeCard.Content)
            : new Border { VerticalAlignment = VerticalAlignment.Top, ClipToBounds = true, Child = activeCard.Content };
        if (_compactSlideDirection != 0)
        {
            var slideTransform = new TranslateTransform(0, _compactSlideDirection * 10.0);
            centeredBodyHost.RenderTransform = slideTransform;
            centeredBodyHost.Opacity = 0.38;
            var ease = new CubicEase { EasingMode = EasingMode.EaseOut };
            slideTransform.BeginAnimation(TranslateTransform.YProperty, new DoubleAnimation(0.0, TimeSpan.FromMilliseconds(145)) { EasingFunction = ease });
            centeredBodyHost.BeginAnimation(UIElement.OpacityProperty, new DoubleAnimation(1.0, TimeSpan.FromMilliseconds(145)) { EasingFunction = ease });
        }

        // Single unified sculpted Liquid Glass card with integrated slim footer & unified 8.5px window-matched curvature!
        var unifiedCardGrid = new Grid();
        unifiedCardGrid.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        unifiedCardGrid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });

        Grid.SetRow(centeredBodyHost, 0);
        unifiedCardGrid.Children.Add(centeredBodyHost);

        var footerStack = new StackPanel
        {
            Margin = new Thickness(0, footerTopMargin, 0, -2)
        };
        footerStack.Children.Add(new Border
        {
            Height = 1,
            Background = UiKit.GlassSubtleRimBrush,
            Opacity = 0.48,
            Margin = new Thickness(0, 0, 0, footerDivMargin)
        });

        var showCenterDots = totalCards > 1 && winW >= 364;
        var bottomBarGrid = new Grid { Height = footerBarH };
        if (showCenterDots)
        {
            bottomBarGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            bottomBarGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            bottomBarGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        }
        else
        {
            bottomBarGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            bottomBarGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        }

        var pageText = new TextBlock
        {
            FontFamily = UiKit.AppFont,
            FontSize = 10.6,
            TextWrapping = TextWrapping.NoWrap,
            TextTrimming = TextTrimming.CharacterEllipsis,
            VerticalAlignment = VerticalAlignment.Center,
            Margin = new Thickness(0, 0, 6, 0)
        };
        if (totalCards > 1)
        {
            pageText.Inlines.Add(new System.Windows.Documents.Run($"{_compactCardIndex + 1}/{totalCards}")
            {
                FontWeight = FontWeights.SemiBold,
                Foreground = UiKit.AccentBrush
            });
            pageText.Inlines.Add(new System.Windows.Documents.Run($" · {AppI18n.Tr(activeCard.Title)}")
            {
                FontWeight = FontWeights.Normal,
                Foreground = UiKit.MutedBrush
            });
        }
        else
        {
            pageText.Text = AppI18n.Tr(activeCard.Title);
            pageText.Foreground = UiKit.MutedBrush;
        }

        var pageLabelBtn = UiKit.BareButton(pageText, () =>
        {
            if (totalCards > 1) StepCompactCard(1);
        });
        pageLabelBtn.HorizontalAlignment = HorizontalAlignment.Left;
        pageLabelBtn.VerticalAlignment = VerticalAlignment.Center;
        if (totalCards > 1)
            pageLabelBtn.ToolTip = "滚轮上下滑动或点右侧 ▲ / ▼ 切换卡片；拖动小窗边缘可智能重排单栏/双栏布局";
        Grid.SetColumn(pageLabelBtn, 0);
        bottomBarGrid.Children.Add(pageLabelBtn);

        if (showCenterDots)
        {
            var dotsRow = new StackPanel
            {
                Orientation = Orientation.Horizontal,
                HorizontalAlignment = HorizontalAlignment.Center,
                VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(4, 0, 4, 0)
            };
            var maxDots = Math.Min(totalCards, 7);
            var startDot = totalCards <= maxDots
                ? 0
                : Math.Clamp(_compactCardIndex - maxDots / 2, 0, totalCards - maxDots);

            for (var di = startDot; di < startDot + maxDots; di++)
            {
                var capturedIdx = di;
                var isCurrent = di == _compactCardIndex;
                var dotVisual = new Border
                {
                    Width = isCurrent ? 11.0 : 4.5,
                    Height = 4.5,
                    CornerRadius = new CornerRadius(2.25),
                    Background = isCurrent ? UiKit.AccentBrush : UiKit.MutedBrush,
                    Opacity = isCurrent ? 0.95 : 0.36
                };
                var dotHit = new Border
                {
                    Background = Brushes.Transparent,
                    Padding = new Thickness(2, 4, 2, 4),
                    Child = dotVisual
                };
                var dotBtn = UiKit.BareButton(dotHit, () => JumpCompactCard(capturedIdx));
                dotBtn.ToolTip = $"{di + 1} / {totalCards} · {cards[di].Title}";
                if (!isCurrent)
                {
                    dotBtn.MouseEnter += (_, _) => dotVisual.Opacity = 0.85;
                    dotBtn.MouseLeave += (_, _) => dotVisual.Opacity = 0.36;
                }
                dotsRow.Children.Add(dotBtn);
            }
            Grid.SetColumn(dotsRow, 1);
            bottomBarGrid.Children.Add(dotsRow);
        }

        var navCluster = new StackPanel
        {
            Orientation = Orientation.Horizontal,
            HorizontalAlignment = HorizontalAlignment.Right,
            VerticalAlignment = VerticalAlignment.Center
        };
        var stepBtnSize = 19.0;
        var upBtn = UiKit.IconButton("chevron-up", "上一张卡片 (滚轮向上 / ↑)", () => StepCompactCard(-1), enabled: totalCards > 1, boxSize: stepBtnSize, iconSize: 11.5, highContrast: true, inCapsule: true);
        upBtn.Margin = new Thickness(0, 0, 1.5, 0);
        var downBtn = UiKit.IconButton("chevron-down", "下一张卡片 (滚轮向下 / ↓)", () => StepCompactCard(1), enabled: totalCards > 1, boxSize: stepBtnSize, iconSize: 11.5, highContrast: true, inCapsule: true);
        navCluster.Children.Add(upBtn);
        navCluster.Children.Add(downBtn);

        Grid.SetColumn(navCluster, showCenterDots ? 2 : 1);
        bottomBarGrid.Children.Add(navCluster);

        footerStack.Children.Add(bottomBarGrid);
        Grid.SetRow(footerStack, 1);
        unifiedCardGrid.Children.Add(footerStack);

        var glassCard = UiKit.ElevatedGlass(unifiedCardGrid, padding: cardPad, radius: UiKit.CardRadius);
        glassCard.Margin = new Thickness(sidePad, 2, sidePad, sidePad);
        hudGrid.Children.Add(glassCard);

        return hudGrid;
    }

    private (string Tool, string Brand, UsageQuotaDto Quota)? FindLowestQuota(DateTimeOffset now)
    {
        if (_controller.Usage?.Providers is null) return null;
        (string Tool, string Brand, UsageQuotaDto Quota)? best = null;
        foreach (var p in _controller.Usage.Providers)
        {
            if (p.Quotas is null) continue;
            foreach (var q in p.Quotas)
            {
                if (q.Stale || q.IsExpired(now) || q.Remaining is not { } rem) continue;
                if (best is null || rem < best.Value.Quota.Remaining)
                    best = (p.Tool, p.Brand, q);
            }
        }
        return best;
    }

    // ==================== WORKSPACE SHELL & FLOATING LIQUID GLASS RAIL ====================

    private UIElement BuildWorkspaceShell()
    {
        var plan = _lastMainPlan ?? CurrentMainShellPlan();
        var grid = new Grid { Background = Brushes.Transparent };
        _sidebarColDef = new ColumnDefinition { Width = new GridLength(plan.SidebarWidth) };
        grid.ColumnDefinitions.Add(_sidebarColDef);
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

        _sidebarDockPanel = new DockPanel
        {
            LastChildFill = true,
            Margin = plan.CollapseSidebar ? new Thickness(0, 2, 0, 2) : new Thickness(4)
        };

        _sidebarBottomHost = new StackPanel { Margin = new Thickness(2, 8, 2, 2) };
        DockPanel.SetDock(_sidebarBottomHost, Dock.Bottom);
        _sidebarDockPanel.Children.Add(_sidebarBottomHost);

        _sidebarNavHost = new StackPanel { Margin = new Thickness(2, 4, 2, 0) };
        _sidebarDockPanel.Children.Add(_sidebarNavHost);

        _sidebarRailBorder = UiKit.ElevatedGlass(_sidebarDockPanel, padding: 6, radius: UiKit.CardRadius, fill: UiKit.GlassRailBrush);
        _sidebarRailBorder.Margin = plan.CollapseSidebar ? new Thickness(10, 6, 4, 12) : new Thickness(12, 6, 6, 12);
        Grid.SetColumn(_sidebarRailBorder, 0);
        grid.Children.Add(_sidebarRailBorder);

        if (_page == NavPage.Tasks)
        {
            var tasksLayout = BuildTasksSplitShell();
            Grid.SetColumn(tasksLayout, 1);
            grid.Children.Add(tasksLayout);
        }
        else
        {
            _taskListColDef = null;
            _pageBodyHost = new ContentControl { HorizontalContentAlignment = HorizontalAlignment.Stretch, VerticalContentAlignment = VerticalAlignment.Stretch };
            Grid.SetColumn(_pageBodyHost, 1);
            grid.Children.Add(_pageBodyHost);
        }

        return grid;
    }

    private void UpdateSidebarState(bool force = false)
    {
        var plan = _lastMainPlan ?? CurrentMainShellPlan();
        var collapsed = plan.CollapseSidebar;
        var activeTaskCount = _controller.IsFresh
            ? _controller.Tasks.Count(t => !t.Archived && t.Stale != true && t.EffectiveStatus is "running" or "waiting" or "error")
            : 0;
        var hasWaitingTask = _controller.IsFresh
            && _controller.Tasks.Any(t => !t.Archived && t.Stale != true && t.EffectiveStatus == "waiting");
        var onlineDevCount = _controller.IsFresh ? _controller.OnlineDeviceCount : 0;
        var userLabel = _controller.Account?.User?.DisplayOrUsername;
        var sideSig = $"{AppI18n.CurrentLanguage}|{_page}|{collapsed}|{_controller.IsFresh}|{activeTaskCount}|{hasWaitingTask}|{onlineDevCount}|{userLabel}|{UiKit.IsDark}";
        if (!force && sideSig == _lastSidebarSignature && _sidebarNavHost is { Children.Count: > 0 })
            return;
        _lastSidebarSignature = sideSig;

        if (_sidebarNavHost is not null)
        {
            _sidebarNavHost.Children.Clear();

            foreach (var (nav, glyph, label) in new[]
                     {
                         (NavPage.Tasks, "tasks", "任务"),
                         (NavPage.Devices, "devices", "电脑"),
                         (NavPage.Usage, "usage", "用量"),
                         (NavPage.Account, "account", "我的")
                     })
            {
                var active = _page == nav;
                var ink = active ? UiKit.AccentBrush : UiKit.TextBrush;
                var badgeCount = nav == NavPage.Tasks ? activeTaskCount : nav == NavPage.Devices ? onlineDevCount : 0;
                var isAttention = nav == NavPage.Tasks && hasWaitingTask;

                Border box;
                if (collapsed)
                {
                    var iconCell = new Grid { Width = 38, Height = 36 };
                    if (active)
                    {
                        iconCell.Children.Add(new Border
                        {
                            Width = 3,
                            Height = 15,
                            CornerRadius = new CornerRadius(1.5),
                            Background = UiKit.AccentBrush,
                            HorizontalAlignment = HorizontalAlignment.Left,
                            VerticalAlignment = VerticalAlignment.Center,
                            Margin = new Thickness(-2, 0, 0, 0)
                        });
                    }
                    iconCell.Children.Add(new MonitorIcon(glyph, active ? UiKit.AccentBrush : UiKit.MutedBrush, 18.5)
                    {
                        HorizontalAlignment = HorizontalAlignment.Center,
                        VerticalAlignment = VerticalAlignment.Center
                    });

                    if (badgeCount > 0)
                    {
                        iconCell.Children.Add(new Border
                        {
                            Background = isAttention ? UiKit.WarningBrush : UiKit.AccentBrush,
                            CornerRadius = new CornerRadius(6.5),
                            MinWidth = 13,
                            Height = 13,
                            Padding = new Thickness(3, 0, 3, 0),
                            HorizontalAlignment = HorizontalAlignment.Right,
                            VerticalAlignment = VerticalAlignment.Top,
                            Margin = new Thickness(0, 2, 1, 0),
                            Child = new TextBlock
                            {
                                Text = badgeCount > 9 ? "9+" : badgeCount.ToString(),
                                FontFamily = UiKit.AppFont,
                                FontSize = 8.5,
                                FontWeight = FontWeights.Bold,
                                Foreground = UiKit.OnAccentBrush,
                                HorizontalAlignment = HorizontalAlignment.Center,
                                VerticalAlignment = VerticalAlignment.Center
                            }
                        });
                    }

                    box = new Border
                    {
                        Background = active ? UiKit.GlassTrayBrush : Brushes.Transparent,
                        BorderBrush = active ? UiKit.GlassTrayRimBrush : Brushes.Transparent,
                        BorderThickness = new Thickness(1),
                        CornerRadius = new CornerRadius(UiKit.PodRadius),
                        Padding = new Thickness(1),
                        Margin = new Thickness(0, 0, 0, 5),
                        HorizontalAlignment = HorizontalAlignment.Center,
                        SnapsToDevicePixels = true,
                        Child = iconCell
                    };
                }
                else
                {
                    var itemDock = new DockPanel { LastChildFill = true };
                    if (badgeCount > 0)
                    {
                        var badgePill = new Border
                        {
                            Background = isAttention ? UiKit.WarningBrush : UiKit.GlassTrackBrush,
                            BorderBrush = isAttention ? Brushes.Transparent : UiKit.GlassSubtleRimBrush,
                            BorderThickness = new Thickness(1),
                            CornerRadius = new CornerRadius(5.5),
                            Padding = new Thickness(6.5, 1.5, 6.5, 1.5),
                            VerticalAlignment = VerticalAlignment.Center,
                            Margin = new Thickness(6, 0, 0, 0),
                            Child = new TextBlock
                            {
                                Text = badgeCount.ToString(),
                                FontFamily = UiKit.AppFont,
                                FontSize = 11,
                                FontWeight = FontWeights.SemiBold,
                                Foreground = isAttention ? UiKit.OnAccentBrush : (active ? UiKit.AccentBrush : UiKit.MutedBrush)
                            }
                        };
                        DockPanel.SetDock(badgePill, Dock.Right);
                        itemDock.Children.Add(badgePill);
                    }

                    var itemGrid = new Grid();
                    if (active)
                    {
                        itemGrid.Children.Add(new Border
                        {
                            Width = 3,
                            Height = 15,
                            CornerRadius = new CornerRadius(1.5),
                            Background = UiKit.AccentBrush,
                            HorizontalAlignment = HorizontalAlignment.Left,
                            VerticalAlignment = VerticalAlignment.Center,
                            Margin = new Thickness(-6, 0, 0, 0)
                        });
                    }

                    var locLabel = AppI18n.Tr(label);
                    var row = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
                    row.Children.Add(new MonitorIcon(glyph, active ? UiKit.AccentBrush : UiKit.MutedBrush, 17.5) { Margin = new Thickness(2, 0, 11, 0) });
                    row.Children.Add(new TextBlock
                    {
                        Text = locLabel,
                        FontFamily = UiKit.AppFont,
                        FontSize = 14,
                        FontWeight = active ? FontWeights.SemiBold : FontWeights.Normal,
                        Foreground = ink,
                        VerticalAlignment = VerticalAlignment.Center
                    });
                    itemGrid.Children.Add(row);
                    itemDock.Children.Add(itemGrid);

                    box = new Border
                    {
                        Background = active ? UiKit.GlassTrayBrush : Brushes.Transparent,
                        BorderBrush = active ? UiKit.GlassTrayRimBrush : Brushes.Transparent,
                        BorderThickness = new Thickness(1),
                        CornerRadius = new CornerRadius(UiKit.PodRadius),
                        Padding = new Thickness(12, 9.5, 12, 9.5),
                        Margin = new Thickness(0, 0, 0, 4),
                        SnapsToDevicePixels = true,
                        Child = itemDock
                    };
                }

                var target = nav;
                var btn = UiKit.BareButton(box, () => SwitchPage(target));
                if (collapsed)
                {
                    var tipLabel = AppI18n.Tr(label);
                    btn.ToolTip = badgeCount > 0 ? $"{tipLabel} ({badgeCount})" : tipLabel;
                }
                if (!active)
                {
                    btn.MouseEnter += (_, _) => box.Background = UiKit.HoverBrush;
                    btn.MouseLeave += (_, _) => box.Background = Brushes.Transparent;
                }
                _sidebarNavHost.Children.Add(btn);
            }
        }

        if (_sidebarBottomHost is not null)
        {
            _sidebarBottomHost.Children.Clear();
            var onlinePart = AppI18n.Tr(_controller.IsFresh
                ? $"● {_controller.OnlineDeviceCount} 台在线"
                : "○ 连接待更新");
            var fullStatus = string.IsNullOrWhiteSpace(userLabel)
                ? onlinePart
                : $"{onlinePart} · {userLabel}";

            if (collapsed)
            {
                _sidebarBottomHost.Margin = new Thickness(0, 6, 0, 2);
                var miniIconBtn = UiKit.IconButton("mini", "切换精简小窗", ToggleCompactMode, boxSize: 36, iconSize: 16.5);
                miniIconBtn.HorizontalAlignment = HorizontalAlignment.Center;
                miniIconBtn.Margin = new Thickness(0, 0, 0, 8);
                _sidebarBottomHost.Children.Add(miniIconBtn);

                var dotHolder = new Border
                {
                    Width = 30,
                    Height = 20,
                    Background = Brushes.Transparent,
                    HorizontalAlignment = HorizontalAlignment.Center,
                    ToolTip = fullStatus,
                    Child = new Border
                    {
                        Width = 8,
                        Height = 8,
                        CornerRadius = new CornerRadius(4),
                        Background = _controller.IsFresh ? UiKit.GreenBrush : UiKit.MutedBrush,
                        HorizontalAlignment = HorizontalAlignment.Center,
                        VerticalAlignment = VerticalAlignment.Center
                    }
                };
                _sidebarBottomHost.Children.Add(dotHolder);
            }
            else
            {
                _sidebarBottomHost.Margin = new Thickness(4, 8, 4, 2);
                var miniBtn = UiKit.SecondaryButton("切换精简小窗", ToggleCompactMode, glyph: "mini");
                miniBtn.Margin = new Thickness(0, 0, 0, 12);
                _sidebarBottomHost.Children.Add(miniBtn);

                var statusTxt = UiKit.RawBody(fullStatus, 12, _controller.IsFresh ? UiKit.GreenBrush : UiKit.MutedBrush);
                statusTxt.Margin = new Thickness(6, 0, 4, 2);
                statusTxt.TextTrimming = TextTrimming.CharacterEllipsis;
                statusTxt.TextWrapping = TextWrapping.NoWrap;
                statusTxt.ToolTip = fullStatus;
                _sidebarBottomHost.Children.Add(statusTxt);
            }
        }
    }

    // ==================== TASKS MASTER-DETAIL ====================

    private UIElement BuildTasksSplitShell()
    {
        var plan = _lastMainPlan ?? CurrentMainShellPlan();
        var split = new Grid();
        _taskListColDef = new ColumnDefinition { Width = new GridLength(plan.TaskListWidth) };
        split.ColumnDefinitions.Add(_taskListColDef);
        split.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1) });
        split.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

        var leftPane = new DockPanel { Background = Brushes.Transparent };
        var topControls = new StackPanel { Margin = new Thickness(14, 12, 14, 8) };

        var headerRow = new DockPanel { Margin = new Thickness(2, 0, 2, 8), LastChildFill = true };
        var headerRight = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right, VerticalAlignment = VerticalAlignment.Center };
        _searchMatchSummary = UiKit.Body("", 11.5, UiKit.MutedBrush);
        _searchMatchSummary.VerticalAlignment = VerticalAlignment.Center;
        _searchMatchSummary.Margin = new Thickness(0, 0, 5, 0);
        headerRight.Children.Add(_searchMatchSummary);
        _pendingEntryHost = new ContentControl { VerticalAlignment = VerticalAlignment.Center };
        headerRight.Children.Add(_pendingEntryHost);
        var newTaskBtn = UiKit.IconButton("plus", "在已连接电脑新建远程任务", () => OpenNewTaskFlow(), boxSize: 27, iconSize: 15, highContrast: true);
        newTaskBtn.Margin = new Thickness(5, 0, 0, 0);
        headerRight.Children.Add(newTaskBtn);
        DockPanel.SetDock(headerRight, Dock.Right);
        headerRow.Children.Add(headerRight);

        var headerLeft = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        headerLeft.Children.Add(UiKit.Heading("工作台", 19.5));
        _telemetryDeckHost = new ContentControl { VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(8, 1, 0, 0) };
        headerLeft.Children.Add(_telemetryDeckHost);
        headerRow.Children.Add(headerLeft);
        topControls.Children.Add(headerRow);

        // Slim Search Bar with icon + placeholder + clear button
        var searchDock = new DockPanel();
        var searchIcon = new MonitorIcon("search", UiKit.MutedBrush, 14.5) { Margin = new Thickness(9, 0, 5, 0), VerticalAlignment = VerticalAlignment.Center };
        DockPanel.SetDock(searchIcon, Dock.Left);
        searchDock.Children.Add(searchIcon);

        var searchInputLayer = new Grid();
        var searchPlaceholder = new TextBlock
        {
            Text = AppI18n.Tr("搜索任务、项目或电脑"),
            FontFamily = UiKit.AppFont,
            FontSize = 12.5,
            Foreground = UiKit.MutedBrush,
            Padding = new Thickness(3, 5.5, 6, 5.5),
            VerticalAlignment = VerticalAlignment.Center,
            IsHitTestVisible = false,
            Visibility = string.IsNullOrEmpty(_controller.SearchQuery) ? Visibility.Visible : Visibility.Collapsed
        };
        var searchBox = new TextBox
        {
            Text = _controller.SearchQuery,
            ToolTip = AppI18n.Tr("支持空格分隔多关键词组合搜索 (Ctrl + F)"),
            FontFamily = UiKit.AppFont,
            FontSize = 12.8,
            Foreground = UiKit.TextBrush,
            CaretBrush = UiKit.AccentBrush,
            Background = Brushes.Transparent,
            BorderThickness = new Thickness(0),
            Padding = new Thickness(2, 5.5, 6, 5.5),
            VerticalContentAlignment = VerticalAlignment.Center
        };
        _taskSearchBox = searchBox;
        searchInputLayer.Children.Add(searchPlaceholder);
        searchInputLayer.Children.Add(searchBox);

        var clearBtn = UiKit.IconButton("close", "清除搜索", () => searchBox.Text = "", boxSize: 24, iconSize: 13);
        clearBtn.Visibility = string.IsNullOrEmpty(searchBox.Text) ? Visibility.Collapsed : Visibility.Visible;
        DockPanel.SetDock(clearBtn, Dock.Right);
        searchDock.Children.Add(clearBtn);
        searchDock.Children.Add(searchInputLayer);

        var searchContainer = new Border
        {
            Background = UiKit.GlassInputBrush,
            BorderBrush = UiKit.GlassSubtleRimBrush,
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(UiKit.ControlRadius),
            Padding = new Thickness(2, 0, 4, 0),
            Margin = new Thickness(0, 0, 0, 8),
            SnapsToDevicePixels = true,
            Child = searchDock
        };

        searchBox.GotKeyboardFocus += (_, _) => searchContainer.BorderBrush = UiKit.AccentBrush;
        searchBox.LostKeyboardFocus += (_, _) => searchContainer.BorderBrush = UiKit.GlassSubtleRimBrush;
        searchBox.KeyDown += (_, e) =>
        {
            if (e.Key == Key.Escape && !string.IsNullOrEmpty(searchBox.Text))
            {
                e.Handled = true;
                searchBox.Text = "";
            }
        };
        searchBox.TextChanged += (_, _) =>
        {
            _controller.SearchQuery = searchBox.Text;
            var empty = string.IsNullOrEmpty(searchBox.Text);
            searchPlaceholder.Visibility = empty ? Visibility.Visible : Visibility.Collapsed;
            clearBtn.Visibility = empty ? Visibility.Collapsed : Visibility.Visible;
            UpdateTasksPageInPlace();
        };
        topControls.Children.Add(searchContainer);

        _taskFilterHost = new StackPanel();
        topControls.Children.Add(_taskFilterHost);

        DockPanel.SetDock(topControls, Dock.Top);
        leftPane.Children.Add(topControls);

        var listScroll = new ScrollViewer { VerticalScrollBarVisibility = ScrollBarVisibility.Auto, Padding = new Thickness(14, 2, 14, 18) };
        _taskListHost = new StackPanel();
        listScroll.Content = _taskListHost;
        leftPane.Children.Add(listScroll);

        Grid.SetColumn(leftPane, 0);
        split.Children.Add(leftPane);

        var divider = new Border { Background = UiKit.SplitDividerBrush, Margin = new Thickness(0, 14, 0, 14) };
        Grid.SetColumn(divider, 1);
        split.Children.Add(divider);

        _taskDetailRightHost = new ContentControl { HorizontalContentAlignment = HorizontalAlignment.Stretch, VerticalContentAlignment = VerticalAlignment.Stretch };
        _mountedDetailTaskId = null;
        Grid.SetColumn(_taskDetailRightHost, 2);
        split.Children.Add(_taskDetailRightHost);

        return split;
    }

    private Brush TaskStatusColor(MonitorTask task)
    {
        if (!_controller.IsFresh || task.Stale == true) return UiKit.MutedBrush;
        return task.EffectiveStatus switch
        {
            "running" => UiKit.LiveCyanBrush,
            "waiting" => UiKit.GateAmberBrush,
            "error" => UiKit.ErrCoralBrush,
            _ => UiKit.MutedBrush
        };
    }

    private FrameworkElement BuildStatusDotRow(MonitorTask task, bool includeContinuation = true, bool includeUpdatedTime = true, bool includePulse = false)
    {
        var isFreshTask = _controller.IsFresh && task.Stale != true;
        var effStatus = isFreshTask ? task.EffectiveStatus : "unknown";
        var statusText = isFreshTask ? task.StatusTitle : "状态待更新";

        var row = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        row.Children.Add(UiKit.StatusCallsignBadge(effStatus, task.EffectivePendingKind, statusText));

        if (includeContinuation)
        {
            var contMode = task.EffectiveContinuation(_controller.IsFresh, _controller.IsDeviceOnline(task.DeviceId));
            var contLabel = MonitorTask.ContinuationTitleFor(contMode);
            if (!string.IsNullOrEmpty(contLabel))
            {
                var isContinuable = contMode == "continuable";
                row.Children.Add(new Border
                {
                    Background = UiKit.GlassTrackBrush,
                    BorderBrush = isContinuable ? UiKit.AccentBrush : UiKit.GlassSubtleRimBrush,
                    BorderThickness = new Thickness(1),
                    CornerRadius = new CornerRadius(5.5),
                    Padding = new Thickness(6.5, 1.5, 6.5, 1.5),
                    Margin = new Thickness(7, 0, 0, 0),
                    VerticalAlignment = VerticalAlignment.Center,
                    Child = new TextBlock
                    {
                        Text = AppI18n.Tr(contLabel),
                        FontFamily = UiKit.AppFont,
                        FontSize = 11,
                        FontWeight = isContinuable ? FontWeights.SemiBold : FontWeights.Normal,
                        Foreground = isContinuable ? UiKit.AccentBrush : UiKit.MutedBrush
                    }
                });
            }
        }
        if (includeUpdatedTime && !string.IsNullOrEmpty(task.UpdatedAt))
        {
            row.Children.Add(new TextBlock
            {
                Text = " · " + AppI18n.Tr(UsageFormatting.RelativeTime(task.UpdatedAt)),
                FontFamily = UiKit.MonoFont,
                FontSize = 11.2,
                Foreground = UiKit.MutedBrush,
                VerticalAlignment = VerticalAlignment.Center
            });
        }
        if (!includePulse) return row;

        var dock = new DockPanel { LastChildFill = true };
        var activePulse = effStatus is "running" or "waiting" or "error";
        var pulseTint = activePulse ? UiKit.StatusAccentBrush(effStatus) : UiKit.ToolAccentBrush(task.Tool);
        var pulse = UiKit.DotMatrixPulse(6, activePulse ? effStatus : "standby", pulseTint);
        pulse.VerticalAlignment = VerticalAlignment.Center;
        pulse.Margin = new Thickness(10, 0, 0, 0);
        DockPanel.SetDock(pulse, Dock.Right);
        dock.Children.Add(pulse);
        dock.Children.Add(row);
        return dock;
    }

    private FrameworkElement BuildTelemetryCockpitCard(bool compactLabels)
    {
        var fresh = _controller.IsFresh;
        var onlineCount = fresh ? _controller.OnlineDeviceCount : 0;
        var runningCount = 0;
        var waitingCount = 0;
        var errorCount = 0;
        if (fresh)
        {
            foreach (var t in _controller.Tasks)
            {
                if (t.Archived || t.Stale == true || !_controller.IsDeviceOnline(t.DeviceId)) continue;
                switch (t.EffectiveStatus)
                {
                    case "waiting": waitingCount++; break;
                    case "running": runningCount++; break;
                    case "error": errorCount++; break;
                }
            }
        }

        SolidColorBrush dotBrush;
        string statusLabel;
        if (!fresh)
        {
            dotBrush = UiKit.MutedBrush;
            statusLabel = "同步中";
        }
        else if (errorCount > 0)
        {
            dotBrush = UiKit.ErrCoralBrush;
            statusLabel = compactLabels ? $"{errorCount} 异常" : $"{errorCount} 异常 · {onlineCount} 在线";
        }
        else if (runningCount > 0)
        {
            dotBrush = UiKit.LiveCyanBrush;
            statusLabel = compactLabels ? $"{runningCount} 执行中" : $"{runningCount} 执行中 · {onlineCount} 在线";
        }
        else if (onlineCount > 0)
        {
            dotBrush = UiKit.OkEmeraldBrush;
            statusLabel = $"{onlineCount} 台在线";
        }
        else
        {
            dotBrush = UiKit.MutedBrush;
            statusLabel = "暂无在线";
        }

        var row = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        row.Children.Add(new Border
        {
            Width = 6,
            Height = 6,
            CornerRadius = new CornerRadius(3),
            Background = dotBrush,
            VerticalAlignment = VerticalAlignment.Center,
            Margin = new Thickness(0, 0, 5, 0)
        });
        row.Children.Add(new TextBlock
        {
            Text = AppI18n.Tr(statusLabel),
            FontFamily = UiKit.AppFont,
            FontSize = 11.2,
            FontWeight = FontWeights.Medium,
            Foreground = runningCount > 0 || errorCount > 0 ? dotBrush : UiKit.MutedBrush,
            VerticalAlignment = VerticalAlignment.Center
        });

        var pill = new Border
        {
            Background = UiKit.GlassTrackBrush,
            BorderBrush = UiKit.GlassSubtleRimBrush,
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(11),
            Padding = new Thickness(8, 2.5, 8.5, 2.5),
            SnapsToDevicePixels = true,
            Child = row
        };
        var btn = UiKit.BareButton(pill, () => SwitchPage(NavPage.Devices));
        btn.ToolTip = AppI18n.Tr("点击查看已连接电脑与采集器状态");
        btn.MouseEnter += (_, _) => pill.Background = UiKit.HoverBrush;
        btn.MouseLeave += (_, _) => pill.Background = UiKit.GlassTrackBrush;
        return btn;
    }

    private void UpdateTasksPageInPlace(bool force = false)
    {
        var plan = _lastMainPlan ?? CurrentMainShellPlan();
        var narrowList = plan.TaskListWidth < 340;
        var visible = _controller.VisibleTasks;
        if (_searchMatchSummary is not null)
        {
            _searchMatchSummary.Text = string.IsNullOrWhiteSpace(_controller.SearchQuery)
                ? ""
                : AppI18n.Tr($"匹配 {visible.Count} 项");
        }

        var sigBuilder = new System.Text.StringBuilder(256);
        sigBuilder.Append(AppI18n.CurrentLanguage).Append('|')
                  .Append(narrowList).Append('|')
                  .Append(UiKit.IsDark).Append('|')
                  .Append(_controller.IsFresh).Append('|')
                  .Append(_controller.OnlineDeviceCount).Append('|')
                  .Append(_controller.Tool).Append('|')
                  .Append(_controller.Scope).Append('|')
                  .Append(_controller.ViewMode).Append('|')
                  .Append(_controller.SearchQuery).Append('|')
                  .Append(_controller.ConnectionMessage).Append('|')
                  .Append(_selectedTaskId).Append('|')
                  .Append(_controller.PendingTasks.Count).Append('|');
        foreach (var tf in Enum.GetValues<ToolFilter>())
            sigBuilder.Append(_controller.Tasks.Count(t => t.Matches(tf, _controller.Scope, _controller.IsFresh, _controller.SearchQuery))).Append(',');
        var nowForSig = DateTimeOffset.UtcNow;
        var lowestForSig = FindLowestQuota(nowForSig);
        sigBuilder.Append(lowestForSig?.Tool).Append(':').Append(lowestForSig?.Quota.Remaining).Append('|')
                  .Append((_controller.Usage?.Providers ?? []).Sum(p => p.TodayTokens ?? 0)).Append('|');
        foreach (var t in visible)
        {
            sigBuilder.Append(t.Id).Append(':')
                      .Append(t.Title).Append(':')
                      .Append(t.EffectiveStatus).Append(':')
                      .Append(t.EffectivePendingKind).Append(':')
                      .Append(t.Archived).Append(':')
                      .Append(t.Stale).Append(':')
                      .Append(t.Project).Append(':')
                      .Append(t.DeviceName).Append(':')
                      .Append(UsageFormatting.RelativeTime(t.UpdatedAt, nowForSig)).Append(';');
        }
        var nextListSig = sigBuilder.ToString();
        var skipLeftListRebuild = !force && nextListSig == _lastTaskListSignature && _taskListHost is { Children.Count: > 0 };
        _lastTaskListSignature = nextListSig;

        if (!skipLeftListRebuild && _telemetryDeckHost is not null)
        {
            _telemetryDeckHost.Content = BuildTelemetryCockpitCard(narrowList);
        }

        if (!skipLeftListRebuild && _pendingEntryHost is not null)
        {
            var pendingTasks = _controller.PendingTasks;
            if (pendingTasks.Count > 0)
            {
                var pillBorder = new Border
                {
                    Background = UiKit.GlassTrackBrush,
                    BorderBrush = UiKit.WarningBrush,
                    BorderThickness = new Thickness(1),
                    CornerRadius = new CornerRadius(UiKit.ControlRadius),
                    Padding = new Thickness(9, 3.5, 9, 3.5),
                    Child = new TextBlock
                    {
                        Text = AppI18n.Tr($"待处理 {pendingTasks.Count}"),
                        FontFamily = UiKit.AppFont,
                        FontSize = 12,
                        FontWeight = FontWeights.SemiBold,
                        Foreground = UiKit.WarningBrush
                    }
                };
                var pendingBtn = UiKit.BareButton(pillBorder, () =>
                    Dialogs.ShowPendingTasksDialog(this, _controller, SelectTask));
                pendingBtn.ToolTip = AppI18n.Tr("查看所有在线电脑待批准或待回复选项的任务（不改动当前筛选）");
                pendingBtn.MouseEnter += (_, _) => pillBorder.Background = UiKit.GlassCardHoverBrush;
                pendingBtn.MouseLeave += (_, _) => pillBorder.Background = UiKit.GlassTrackBrush;
                _pendingEntryHost.Content = pendingBtn;
            }
            else
            {
                _pendingEntryHost.Content = null;
            }
        }

        if (!skipLeftListRebuild && _taskFilterHost is not null)
        {
            _taskFilterHost.Children.Clear();

            var toolItems = Enum.GetValues<ToolFilter>().Select(tf =>
            {
                var target = tf;
                var countInScope = _controller.Tasks.Count(t => t.Matches(tf, _controller.Scope, _controller.IsFresh, _controller.SearchQuery));
                var shortTitle = tf == ToolFilter.Claude
                    ? "Claude"
                    : (narrowList && tf == ToolFilter.Antigravity ? "AGY" : AppI18n.Tr(tf.Title()));
                var label = countInScope > 0 ? $"{shortTitle} {countInScope}" : shortTitle;
                return (label, _controller.Tool == tf, (Action)(() => _ = _controller.SaveToolFilterAsync(target)));
            }).ToList();
            _taskFilterHost.Children.Add(UiKit.SegmentedControl(toolItems, equalColumns: false, compact: true));

            var scopeRow = new Grid { Margin = new Thickness(0, 6, 0, 2) };
            scopeRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            scopeRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            var scopeItems = Enum.GetValues<TaskScope>().Select(sc =>
            {
                var target = sc;
                var shortScope = sc switch
                {
                    TaskScope.Active => "进行中",
                    TaskScope.All => "全部",
                    _ => "已归档"
                };
                return (shortScope, _controller.Scope == sc, (Action)(() =>
                {
                    _controller.Scope = target;
                    UpdateTasksPageInPlace();
                }));
            }).ToList();
            var scopeTabs = UiKit.FilterTabsRow(scopeItems, compact: true);
            scopeTabs.VerticalAlignment = VerticalAlignment.Center;
            Grid.SetColumn(scopeTabs, 0);
            scopeRow.Children.Add(scopeTabs);

            var byProject = _controller.ViewMode == TaskViewMode.ByProject;
            var projPillTxt = new TextBlock
            {
                Text = AppI18n.Tr("按项目"),
                FontFamily = UiKit.AppFont,
                FontSize = 11.8,
                FontWeight = byProject ? FontWeights.SemiBold : FontWeights.Medium,
                Foreground = byProject ? UiKit.AccentBrush : UiKit.MutedBrush,
                VerticalAlignment = VerticalAlignment.Center
            };
            var projPillBd = new Border
            {
                Background = byProject ? UiKit.GlassSelectedCardBrush : UiKit.GlassTrackBrush,
                BorderBrush = byProject ? UiKit.AccentBrush : UiKit.GlassSubtleRimBrush,
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(UiKit.ControlRadius),
                Padding = new Thickness(10, 4.5, 10, 4.5),
                SnapsToDevicePixels = true,
                Child = projPillTxt
            };
            var viewToggle = UiKit.BareButton(projPillBd, () =>
            {
                _controller.SetViewMode(byProject ? TaskViewMode.List : TaskViewMode.ByProject);
                UpdateTasksPageInPlace(force: true);
            });
            viewToggle.ToolTip = AppI18n.Tr(byProject ? "切换回按时间排序列表" : "按项目文件夹聚合展示任务");
            viewToggle.HorizontalAlignment = HorizontalAlignment.Right;
            viewToggle.VerticalAlignment = VerticalAlignment.Center;
            viewToggle.Margin = new Thickness(6, 0, 0, 0);
            if (!byProject)
            {
                viewToggle.MouseEnter += (_, _) => { projPillBd.Background = UiKit.HoverBrush; projPillTxt.Foreground = UiKit.TextBrush; };
                viewToggle.MouseLeave += (_, _) => { projPillBd.Background = UiKit.GlassTrackBrush; projPillTxt.Foreground = UiKit.MutedBrush; };
            }
            Grid.SetColumn(viewToggle, 1);
            scopeRow.Children.Add(viewToggle);
            _taskFilterHost.Children.Add(scopeRow);
        }

        if (!skipLeftListRebuild && _taskListHost is not null)
        {
            _taskListHost.Children.Clear();
            if (!string.IsNullOrEmpty(_controller.ConnectionMessage))
            {
                var warnBtn = UiKit.SecondaryButton(_controller.ConnectionMessage, async () => await _controller.RefreshWorkbenchAsync(), textBrush: UiKit.WarningBrush);
                warnBtn.Margin = new Thickness(0, 0, 0, 10);
                _taskListHost.Children.Add(warnBtn);
            }

            if (visible.Count == 0)
            {
                var hidden = WorkbenchVisibilityPolicy.HiddenFilterSummary(
                    _controller.Tasks, _controller.Devices, _controller.Tool, _controller.Scope,
                    _controller.SearchQuery, _controller.IsFresh, visible.Count);
                if (hidden.ShowResetAction && hidden.HiddenCount > 0)
                {
                    var hiddenStack = new StackPanel { HorizontalAlignment = HorizontalAlignment.Center };
                    var hiddenMsg = UiKit.Body(hidden.Message, 13.0, UiKit.TextBrush);
                    hiddenMsg.Opacity = 0.88;
                    hiddenMsg.TextAlignment = TextAlignment.Center;
                    hiddenStack.Children.Add(hiddenMsg);

                    var showAllBtn = UiKit.SecondaryButton("查看全部", () =>
                    {
                        _controller.Scope = TaskScope.All;
                        _controller.SearchQuery = "";
                        if (_taskSearchBox is not null && !string.IsNullOrEmpty(_taskSearchBox.Text))
                            _taskSearchBox.Text = "";
                        _ = _controller.SaveToolFilterAsync(ToolFilter.All);
                        UpdateTasksPageInPlace();
                    });
                    showAllBtn.HorizontalAlignment = HorizontalAlignment.Center;
                    showAllBtn.Margin = new Thickness(0, 12, 0, 0);
                    hiddenStack.Children.Add(showAllBtn);
                    var hiddenCard = UiKit.Card(hiddenStack, 18, UiKit.CardRadius);
                    hiddenCard.Margin = new Thickness(0, 10, 0, 0);
                    _taskListHost.Children.Add(hiddenCard);
                }
                else
                {
                    var emptyText = !string.IsNullOrWhiteSpace(_controller.SearchQuery)
                        ? "没有匹配的任务\n试试其他关键词，或调整来源与状态筛选"
                        : _controller.Scope == TaskScope.Archived
                        ? "暂无归档任务"
                        : "这里很清爽\n切换「全部任务」可查看历史记录";
                    var empty = UiKit.Body(emptyText, 13.0, UiKit.MutedBrush);
                    empty.TextAlignment = TextAlignment.Center;
                    var emptyCard = UiKit.Card(empty, 20, UiKit.CardRadius);
                    emptyCard.Margin = new Thickness(0, 10, 0, 0);
                    _taskListHost.Children.Add(emptyCard);
                }
            }
            else
            {
                Button BuildTaskCardButton(MonitorTask task, bool compactInGroup = false)
                {
                    var isSelected = task.Id == _selectedTaskId;
                    var isFreshTask = _controller.IsFresh && task.Stale != true;
                    var effStatus = isFreshTask ? task.EffectiveStatus : "unknown";
                    var isWaiting = isFreshTask && effStatus == "waiting";
                    var isActivePulse = isFreshTask && effStatus is "running" or "waiting" or "error";
                    var railBrush = isSelected ? UiKit.AccentBrush : UiKit.RailBrush(effStatus, task.Tool);
                    var col = new StackPanel();

                    var topMetaGrid = new Grid();
                    topMetaGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                    topMetaGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                    var idBadge = UiKit.TaskIdentityBadge(task.Tool, task.DeviceName ?? AppI18n.Tr("电脑"), compactInGroup ? 14 : 15);
                    Grid.SetColumn(idBadge, 0);
                    topMetaGrid.Children.Add(idBadge);
                    if (!string.IsNullOrEmpty(task.UpdatedAt))
                    {
                        var relTxt = new TextBlock
                        {
                            Text = AppI18n.Tr(UsageFormatting.RelativeTime(task.UpdatedAt)),
                            FontFamily = UiKit.MonoFont,
                            FontSize = 11.2,
                            Foreground = UiKit.MutedBrush,
                            VerticalAlignment = VerticalAlignment.Center,
                            Margin = new Thickness(8, 0, 0, 0)
                        };
                        Grid.SetColumn(relTxt, 1);
                        topMetaGrid.Children.Add(relTxt);
                    }
                    col.Children.Add(topMetaGrid);

                    var titleBlock = UiKit.RawHeading(task.Title, compactInGroup ? 13.4 : 14.0);
                    titleBlock.LineHeight = compactInGroup ? 18 : 19;
                    titleBlock.MaxHeight = compactInGroup ? 36 : 38;
                    titleBlock.TextTrimming = TextTrimming.CharacterEllipsis;
                    titleBlock.Margin = new Thickness(0, compactInGroup ? 4 : 5, 0, compactInGroup ? 5 : 6.5);
                    col.Children.Add(titleBlock);

                    var bottomGrid = new Grid();
                    bottomGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                    bottomGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                    bottomGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                    var statusDot = BuildStatusDotRow(task, includeContinuation: false, includeUpdatedTime: false);
                    Grid.SetColumn(statusDot, 0);
                    bottomGrid.Children.Add(statusDot);

                    if (!compactInGroup && !string.IsNullOrWhiteSpace(task.Project))
                    {
                        var proj = Path.GetFileName(task.Project!.TrimEnd('/', '\\'));
                        if (string.IsNullOrWhiteSpace(proj)) proj = task.Project.Trim();
                        var projTxt = new TextBlock
                        {
                            Text = $" · {proj}",
                            ToolTip = task.Project,
                            FontFamily = UiKit.AppFont,
                            FontSize = 11.5,
                            Foreground = UiKit.MutedBrush,
                            TextWrapping = TextWrapping.NoWrap,
                            TextTrimming = TextTrimming.CharacterEllipsis,
                            VerticalAlignment = VerticalAlignment.Center
                        };
                        Grid.SetColumn(projTxt, 1);
                        bottomGrid.Children.Add(projTxt);
                    }

                    col.Children.Add(bottomGrid);

                    var box = UiKit.SpecularCard(
                        col,
                        compactInGroup ? new Thickness(12, 9, 11.5, 9) : new Thickness(13.5, 10.5, 13, 10.5),
                        compactInGroup ? UiKit.PodRadius : UiKit.CardRadius,
                        rail: railBrush,
                        activeGlow: isActivePulse && !isSelected,
                        selected: isSelected);
                    box.Margin = new Thickness(0, 0, 0, compactInGroup ? 6 : 7.5);
                    var defaultBorder = box.BorderBrush;
                    var captured = task;
                    var menu = new ContextMenu();
                    if (captured.SupportsReply)
                    {
                        var handoffItem = new MenuItem { Header = AppI18n.Tr("跨工具接力转交…") };
                        handoffItem.Click += async (_, _) => await OpenHandoffFlowAsync(captured);
                        menu.Items.Add(handoffItem);
                    }
                    var archiveItem = new MenuItem { Header = AppI18n.Tr(captured.Archived ? "恢复任务" : "归档任务") };
                    archiveItem.Click += async (_, _) => await _controller.ArchiveTaskAsync(captured);
                    menu.Items.Add(archiveItem);
                    if (!string.IsNullOrEmpty(captured.DeviceId))
                    {
                        var devItem = new MenuItem { Header = AppI18n.Tr("查看所属电脑") };
                        devItem.Click += (_, _) =>
                        {
                            _selectedDeviceId = captured.DeviceId;
                            _page = NavPage.Devices;
                            RenderAll(forceShell: true);
                        };
                        menu.Items.Add(devItem);
                    }
                    box.ContextMenu = menu;

                    var btn = UiKit.BareButton(box, () => SelectTask(captured));
                    if (!isSelected)
                    {
                        btn.MouseEnter += (_, _) =>
                        {
                            box.Background = UiKit.GlassCardHoverBrush;
                            box.BorderBrush = isWaiting ? UiKit.GateAmberBrush : UiKit.AccentBrush;
                        };
                        btn.MouseLeave += (_, _) =>
                        {
                            box.Background = UiKit.GlassCardBrush;
                            box.BorderBrush = defaultBorder;
                        };
                    }
                    return btn;
                }

                if (_controller.ViewMode == TaskViewMode.ByProject)
                {
                    var groups = ProjectGroupPolicy.BuildGroups(visible, _controller.Devices, _controller.IsFresh);
                    foreach (var grp in groups)
                    {
                        var capturedGrp = grp;
                        var motherStack = new StackPanel();

                        var headDock = new DockPanel { Margin = new Thickness(0, 0, 0, 8), LastChildFill = true };
                        var rightCluster = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
                        if (grp.PreviewItems is { Count: > 0 } pItems && !string.IsNullOrEmpty(pItems[0].OpenUrl))
                        {
                            var p0 = pItems[0];
                            var portBtn = UiKit.SecondaryButton($":{p0.Port}", () =>
                                MonitorController.OpenDevPreviewUrl(p0.OpenUrl, p0.LocalMachine), glyph: "globe");
                            portBtn.Margin = new Thickness(0, 0, 6, 0);
                            portBtn.ToolTip = p0.Subtitle;
                            rightCluster.Children.Add(portBtn);
                        }
                        if (grp.DeviceOnline && !string.IsNullOrEmpty(grp.ProjectId))
                        {
                            var newInProjBtn = UiKit.SecondaryButton("新建", () =>
                                OpenNewTaskFlow(capturedGrp.DeviceId, capturedGrp.ProjectId), glyph: "plus");
                            newInProjBtn.ToolTip = $"在 {grp.ProjectName} 发起新任务";
                            rightCluster.Children.Add(newInProjBtn);
                        }
                        DockPanel.SetDock(rightCluster, Dock.Right);
                        headDock.Children.Add(rightCluster);

                        var leftInfo = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
                        var titleRow = new DockPanel { LastChildFill = true, Margin = new Thickness(0, 0, 8, 0) };
                        if (grp.ActiveTools.Count > 0)
                        {
                            var iconRow = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
                            foreach (var toolKey in grp.ActiveTools.Take(3))
                            {
                                var ico = UiKit.BrandImage(toolKey, 14.5);
                                ico.Margin = new Thickness(0, 0, 5, 0);
                                iconRow.Children.Add(ico);
                            }
                            DockPanel.SetDock(iconRow, Dock.Left);
                            titleRow.Children.Add(iconRow);
                        }
                        var pTitle = UiKit.RawHeading(grp.ProjectName, 15.0);
                        pTitle.TextWrapping = TextWrapping.NoWrap;
                        pTitle.TextTrimming = TextTrimming.CharacterEllipsis;
                        pTitle.VerticalAlignment = VerticalAlignment.Center;
                        titleRow.Children.Add(pTitle);
                        leftInfo.Children.Add(titleRow);

                        var summaryParts = new List<string> { grp.DeviceName, AppI18n.Tr($"{grp.Tasks.Count} 个会话") };
                        if (grp.WaitingCount > 0) summaryParts.Add(AppI18n.Tr($"待处理 {grp.WaitingCount}"));
                        if (grp.RunningCount > 0) summaryParts.Add(AppI18n.Tr($"运行中 {grp.RunningCount}"));
                        if (grp.ErrorCount > 0) summaryParts.Add(AppI18n.Tr($"异常 {grp.ErrorCount}"));
                        var subLine = new TextBlock
                        {
                            Text = string.Join(" · ", summaryParts),
                            FontFamily = UiKit.AppFont,
                            FontSize = 11.3,
                            Foreground = grp.WaitingCount > 0 ? UiKit.WarningBrush : UiKit.MutedBrush,
                            FontWeight = grp.WaitingCount > 0 ? FontWeights.SemiBold : FontWeights.Normal,
                            TextTrimming = TextTrimming.CharacterEllipsis,
                            Margin = new Thickness(0, 2.5, 6, 0)
                        };
                        leftInfo.Children.Add(subLine);
                        headDock.Children.Add(leftInfo);
                        motherStack.Children.Add(headDock);

                        for (var ti = 0; ti < grp.Tasks.Count; ti++)
                        {
                            var tBtn = BuildTaskCardButton(grp.Tasks[ti], compactInGroup: true);
                            if (ti == grp.Tasks.Count - 1 && tBtn.Content is FrameworkElement innerFe)
                                innerFe.Margin = new Thickness(0);
                            motherStack.Children.Add(tBtn);
                        }

                        var motherCard = UiKit.Card(motherStack, 13, UiKit.CardRadius);
                        if (grp.WaitingCount > 0) motherCard.BorderBrush = UiKit.GateAmberBrush;
                        motherCard.Margin = new Thickness(0, 0, 0, 12);
                        _taskListHost.Children.Add(motherCard);
                    }
                }
                else
                {
                    foreach (var task in visible)
                        _taskListHost.Children.Add(BuildTaskCardButton(task, compactInGroup: false));
                }
            }
        }

        var selectedTask = _selectedTaskId is null ? null : _controller.Tasks.FirstOrDefault(t => t.Id == _selectedTaskId);
        if (selectedTask is null)
        {
            _taskDetail?.Dispose();
            _taskDetail = null;
            _mountedDetailTaskId = null;
            _mountedTaskCardsSignature = "";
            _mountedQuickChipsSignature = "";
            _taskDetailHeaderCardHost = null;
            _taskDetailHeaderHost = null;
            _taskDetailCardsHost = null;
            _taskDetailScroll = null;
            _taskDetailInspectorHost = null;
            _taskDetailInspectorDivCol = null;
            _taskDetailInspectorCol = null;
            _replyQuickChipsHost = null;
            _replyModelCapsuleBtn = null;
            _replySendBtn = null;
            if (_taskDetailRightHost is not null)
            {
                var emptyCardInner = new StackPanel
                {
                    HorizontalAlignment = HorizontalAlignment.Center,
                    MaxWidth = 360
                };
                var iconRing = new Border
                {
                    Width = 54,
                    Height = 54,
                    CornerRadius = new CornerRadius(UiKit.CardRadius),
                    Background = UiKit.GlassTrackBrush,
                    BorderBrush = UiKit.GlassSubtleRimBrush,
                    BorderThickness = new Thickness(1),
                    HorizontalAlignment = HorizontalAlignment.Center,
                    Margin = new Thickness(0, 0, 0, 14),
                    Child = new MonitorIcon("tasks", UiKit.AccentBrush, 24)
                };
                emptyCardInner.Children.Add(iconRing);

                var t1 = UiKit.Heading("选择一个任务", 19);
                t1.HorizontalAlignment = HorizontalAlignment.Center;
                emptyCardInner.Children.Add(t1);

                var t2 = UiKit.Body("在左侧点选任意电脑会话查看详情或继续对话，也可直接选择电脑与项目目录远程发起全新任务。", 13, UiKit.MutedBrush);
                t2.TextAlignment = TextAlignment.Center;
                t2.Margin = new Thickness(0, 7, 0, 14);
                emptyCardInner.Children.Add(t2);

                var startEmptyBtn = UiKit.PrimaryButton("新建远程任务", () => OpenNewTaskFlow());
                startEmptyBtn.HorizontalAlignment = HorizontalAlignment.Center;
                startEmptyBtn.Margin = new Thickness(0, 0, 0, 14);
                emptyCardInner.Children.Add(startEmptyBtn);

                var kbdRow = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Center };
                foreach (var hint in new[] { "Ctrl + F 搜索任务", "F5 立即刷新" })
                {
                    kbdRow.Children.Add(new Border
                    {
                        Background = UiKit.GlassTrackBrush,
                        BorderBrush = UiKit.GlassSubtleRimBrush,
                        BorderThickness = new Thickness(1),
                        CornerRadius = new CornerRadius(7),
                        Padding = new Thickness(9, 4, 9, 4),
                        Margin = new Thickness(4, 0, 4, 0),
                        Child = new TextBlock
                        {
                            Text = AppI18n.Tr(hint),
                            FontFamily = UiKit.AppFont,
                            FontSize = 11.5,
                            Foreground = UiKit.MutedBrush
                        }
                    });
                }
                emptyCardInner.Children.Add(kbdRow);

                var emptyGlass = UiKit.ElevatedGlass(emptyCardInner, 28, UiKit.CardRadius);
                emptyGlass.HorizontalAlignment = HorizontalAlignment.Center;
                emptyGlass.VerticalAlignment = VerticalAlignment.Center;
                emptyGlass.Margin = new Thickness(32);
                _taskDetailRightHost.Content = emptyGlass;
            }
            return;
        }

        if (_mountedDetailTaskId != selectedTask.Id || _taskDetail is null)
        {
            _taskDetail?.Dispose();
            _taskDetail = new TaskDetailController(selectedTask, _controller);
            _taskDetail.Changed += () => Dispatcher.Invoke(RefreshMountedTaskDetail);
            _mountedDetailTaskId = selectedTask.Id;
            _mountedTaskCardsSignature = "";
            _mountedQuickChipsSignature = "";
            _taskInfoAccordionExpanded = false;
            _taskDetailSubTab = "stream";
            _replySendBtn = null;
            if (_taskDetailRightHost is not null)
                _taskDetailRightHost.Content = BuildTaskDetailPane(selectedTask, _taskDetail);
            _taskDetail.StartPolling();
        }
        else
        {
            RefreshMountedTaskDetail();
        }
    }

    private void SelectTask(MonitorTask task)
    {
        if (_selectedTaskId == task.Id) return;
        _selectedTaskId = task.Id;
        UpdateTasksPageInPlace();
    }

    private void OpenNewTaskFlow(string? preferredDeviceId = null, string? preferredProjectId = null, TaskHandoffDto? handoff = null)
    {
        Dialogs.ShowNewTaskDialog(this, _controller, preferredDeviceId, createdTaskId =>
        {
            _selectedDeviceId = null;
            _page = NavPage.Tasks;
            _selectedTaskId = createdTaskId;
            if (_controller.Tasks.All(t => t.Id != createdTaskId))
                _controller.Scope = TaskScope.Active;
            RenderAll(forceShell: true);
        }, preferredProjectId, handoff);
    }

    private async Task OpenHandoffFlowAsync(MonitorTask task)
    {
        var (handoff, err) = await _controller.FetchTaskHandoffAsync(task.Id);
        if (handoff is null)
        {
            Dialogs.ShowMessage(this, "跨工具接力转交", err ?? "暂时无法读取该会话的转交上下文，请确认目标电脑在线。");
            return;
        }
        OpenNewTaskFlow(handoff.DeviceId, handoff.ProjectId, handoff);
    }

    private bool IsLocalLoopbackVerified() =>
        _controller.Collector.Status?.Paired == true || ServerOrigin.IsLocalCollectorPairedTo(_controller.Origin);

    private Border? BuildDevPreviewCard(MonitorTask? task, Computer? computer, Action<string>? onPrefillPrompt = null)
    {
        var items = DevPreviewPolicy.ItemsFor(task, computer, _controller.IsFresh, allowLocalLoopback: IsLocalLoopbackVerified());
        if (items.Count == 0 || computer is null) return null;

        var stack = new StackPanel();
        var headerRow = new DockPanel { Margin = new Thickness(0, 0, 0, 8), LastChildFill = true };
        var scopeHint = task is not null && items[0].MatchedProject
            ? "当前项目监听端口"
            : "电脑活跃开发端口";
        var hintLbl = UiKit.Body(scopeHint, 12, UiKit.MutedBrush);
        DockPanel.SetDock(hintLbl, Dock.Right);
        hintLbl.Margin = new Thickness(8, 0, 0, 0);
        hintLbl.HorizontalAlignment = HorizontalAlignment.Right;
        hintLbl.VerticalAlignment = VerticalAlignment.Center;
        headerRow.Children.Add(hintLbl);

        var leftHead = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        leftHead.Children.Add(new MonitorIcon("globe", UiKit.AccentBrush, 17) { Margin = new Thickness(0, 0, 7, 0) });
        leftHead.Children.Add(UiKit.Heading("本地开发预览", 16.5));
        headerRow.Children.Add(leftHead);
        stack.Children.Add(headerRow);

        foreach (var item in items)
        {
            var captured = item;
            var podCol = new StackPanel();
            var portHeadline = string.IsNullOrWhiteSpace(captured.Process)
                ? $"端口 :{captured.Port}"
                : $"端口 :{captured.Port} ({captured.Process})";
            podCol.Children.Add(new TextBlock
            {
                Text = portHeadline,
                FontFamily = UiKit.AppFont,
                FontSize = 13.2,
                FontWeight = FontWeights.SemiBold,
                Foreground = UiKit.TextBrush
            });
            podCol.Children.Add(new TextBlock
            {
                Text = captured.Subtitle,
                FontFamily = UiKit.AppFont,
                FontSize = 12,
                Foreground = captured.OpenUrl is null ? UiKit.WarningBrush : UiKit.MutedBrush,
                TextWrapping = TextWrapping.Wrap,
                Margin = new Thickness(0, 2, 0, 0)
            });

            var actionBtns = new WrapPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 8, 0, -4) };
            if (!string.IsNullOrEmpty(captured.OpenUrl))
            {
                var openBtn = UiKit.PrimaryButton(captured.ButtonLabel, () =>
                {
                    MonitorController.OpenDevPreviewUrl(captured.OpenUrl, allowLoopback: computer.Local);
                });
                openBtn.Margin = new Thickness(0, 0, 8, 4);
                actionBtns.Children.Add(openBtn);
            }

            if (!string.IsNullOrEmpty(captured.LoopbackFixPrompt))
            {
                var fixLabel = onPrefillPrompt is not null ? "让 AI 改为 0.0.0.0" : "复制开放指令";
                var fixBtn = UiKit.SecondaryButton(fixLabel, () =>
                {
                    if (onPrefillPrompt is not null)
                    {
                        onPrefillPrompt(captured.LoopbackFixPrompt!);
                    }
                    else
                    {
                        try
                        {
                            Clipboard.SetText(captured.LoopbackFixPrompt!);
                            _controller.Notice = "已复制改为绑定 0.0.0.0 的提示指令，可粘贴给对应会话";
                            RenderAll(false);
                        }
                        catch { }
                    }
                });
                fixBtn.Margin = new Thickness(0, 0, 8, 4);
                actionBtns.Children.Add(fixBtn);
            }

            if (!string.IsNullOrEmpty(captured.ShareUrl) && captured.LocalMachine)
            {
                var copyBtn = UiKit.SecondaryButton("复制真机链接", () =>
                {
                    try
                    {
                        Clipboard.SetText(captured.ShareUrl!);
                        _controller.Notice = $"已复制真机预览地址：{captured.ShareUrl}";
                        RenderAll(false);
                    }
                    catch { }
                }, glyph: "copy");
                copyBtn.Margin = new Thickness(0, 0, 8, 4);
                actionBtns.Children.Add(copyBtn);
            }

            if (actionBtns.Children.Count > 0)
                podCol.Children.Add(actionBtns);

            stack.Children.Add(new Border
            {
                Background = UiKit.GlassTrackBrush,
                BorderBrush = UiKit.GlassSubtleRimBrush,
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(UiKit.PodRadius),
                Padding = new Thickness(13, 9.5, 13, 9.5),
                Margin = new Thickness(0, 6, 0, 0),
                SnapsToDevicePixels = true,
                Child = podCol
            });
        }

        return UiKit.Card(stack, 18, UiKit.CardRadius);
    }

    private void PrefillTaskReplyComposer(string prompt)
    {
        if (_replyInputBox is null || string.IsNullOrWhiteSpace(prompt)) return;
        _replyInputBox.Text = prompt;
        _replyInputBox.Focus();
        _replyInputBox.CaretIndex = _replyInputBox.Text.Length;
    }

    private UIElement BuildTaskDetailPane(MonitorTask task, TaskDetailController detail)
    {
        _expandedDiffFiles.Clear();
        _diffDefaultInitialized = false;
        _mountedAttachmentsSignature = "";
        _mountedStagedQueueSignature = "";
        var plan = _lastMainPlan ?? CurrentMainShellPlan();
        var showInspector = plan.TaskDetailInspector && _inspectorDrawerOpen;
        var outerSplit = new Grid();
        outerSplit.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        _taskDetailInspectorDivCol = new ColumnDefinition { Width = new GridLength(showInspector ? 1 : 0) };
        _taskDetailInspectorCol = new ColumnDefinition { Width = new GridLength(showInspector ? 268 : 0) };
        outerSplit.ColumnDefinitions.Add(_taskDetailInspectorDivCol);
        outerSplit.ColumnDefinitions.Add(_taskDetailInspectorCol);

        // Main Workspace Column: [Row 0: Clean Top Workspace Bar] + [Row 1: Scrollable Stream/Diff/Files] + [Row 2: Floating Rounded Composer]
        var mainGrid = new Grid();
        mainGrid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        mainGrid.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        mainGrid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });

        var headerOuter = new Border
        {
            Background = Brushes.Transparent,
            BorderBrush = UiKit.SplitDividerBrush,
            BorderThickness = new Thickness(0, 0, 0, 1),
            Padding = new Thickness(24, 12, 24, 10),
            SnapsToDevicePixels = true
        };
        headerOuter.MouseLeftButtonDown += (_, e) =>
        {
            if (e.ClickCount == 2)
            {
                _taskDetailScroll?.ScrollToTop();
                e.Handled = true;
            }
        };
        _taskDetailHeaderHost = new StackPanel();
        _taskDetailHeaderCardHost = new ContentControl
        {
            MaxWidth = 800,
            HorizontalAlignment = HorizontalAlignment.Stretch,
            HorizontalContentAlignment = HorizontalAlignment.Stretch
        };
        headerOuter.Child = _taskDetailHeaderCardHost;
        Grid.SetRow(headerOuter, 0);
        mainGrid.Children.Add(headerOuter);

        var scroll = new ScrollViewer
        {
            VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
            Padding = new Thickness(24, 14, 24, 18)
        };
        _taskDetailScroll = scroll;
        _taskDetailCardsHost = new StackPanel { MaxWidth = 800, HorizontalAlignment = HorizontalAlignment.Stretch };
        scroll.Content = _taskDetailCardsHost;
        Grid.SetRow(scroll, 1);
        mainGrid.Children.Add(scroll);

        if (task.SupportsReply)
        {
            var outerComposerWrap = new StackPanel
            {
                MaxWidth = 800,
                HorizontalAlignment = HorizontalAlignment.Stretch
            };

            // Compact Single-Row Wrapping Quick Suggestion Pills right above floating input card
            _replyQuickChipsHost = new WrapPanel
            {
                Orientation = Orientation.Horizontal,
                Margin = new Thickness(2, 0, 0, 5),
                Visibility = Visibility.Collapsed
            };
            outerComposerWrap.Children.Add(_replyQuickChipsHost);

            var cardInner = new StackPanel();

            // Staged Relay Queue (up to 2 queued follow-up commands while busy)
            _stagedQueueHost = new StackPanel
            {
                Margin = new Thickness(0, 0, 0, 6),
                Visibility = Visibility.Collapsed
            };
            cardInner.Children.Add(_stagedQueueHost);

            // Attached Screenshot / Image Pills
            _replyAttachmentsHost = new WrapPanel
            {
                Orientation = Orientation.Horizontal,
                Margin = new Thickness(0, 0, 0, 5),
                Visibility = Visibility.Collapsed
            };
            cardInner.Children.Add(_replyAttachmentsHost);

            _replyInputBox = UiKit.StyledTextBox(detail.DraftText, "继续交代下一步指令（Ctrl + Enter 发送，Ctrl + V 粘贴图片）…", multiline: true);
            _replyInputBox.MinHeight = 36;
            _replyInputBox.MaxHeight = 112;
            _replyInputBox.Background = Brushes.Transparent;
            _replyInputBox.BorderThickness = new Thickness(0);
            _replyInputBox.Padding = new Thickness(2, 4, 2, 6);
            CommandManager.AddPreviewExecutedHandler(_replyInputBox, (_, e) =>
            {
                if (e.Command == ApplicationCommands.Paste && !detail.ReplySending && !Clipboard.ContainsText())
                {
                    var rem = QuickReplySuggestionPolicy.MaxAttachments - detail.DraftImages.Count;
                    var pasted = UiKit.TryReadClipboardImageAttachments(detail.DraftImages.Count + 1, rem);
                    if (pasted.Count > 0)
                    {
                        foreach (var img in pasted) detail.AddDraftImage(img);
                        e.Handled = true;
                    }
                }
            });
            _replyInputBox.TextChanged += (_, _) =>
            {
                detail.DraftText = _replyInputBox.Text;
                UpdateReplyComposerControls(detail);
            };
            _replyInputBox.KeyDown += async (_, e) =>
            {
                if (e.Key == Key.Enter && (Keyboard.Modifiers & ModifierKeys.Control) == ModifierKeys.Control)
                {
                    e.Handled = true;
                    await detail.SendReplyAsync(_replyInputBox.Text);
                    if (string.IsNullOrEmpty(detail.DraftText) && _replyInputBox is not null)
                        _replyInputBox.Text = "";
                }
            };
            cardInner.Children.Add(_replyInputBox);

            // Unified inline bottom toolbar: [Model ▾] [图片] [⇄ 转交] [status] ... [发送回复]
            static void CompactFooterCapsule(Button btn)
            {
                if (btn.Content is Border bd)
                {
                    bd.Padding = new Thickness(8.5, 4, 8.5, 4);
                    bd.Background = UiKit.GlassTrackBrush;
                }
            }

            var toolbarDock = new DockPanel { Margin = new Thickness(0, 4, 0, 0), LastChildFill = true };
            var sendBtn = UiKit.PrimaryButton("发送回复", async () =>
            {
                await detail.SendReplyAsync(_replyInputBox.Text);
                if (string.IsNullOrEmpty(detail.DraftText) && _replyInputBox is not null)
                    _replyInputBox.Text = "";
            });
            if (sendBtn.Content is Border sbd)
                sbd.Padding = new Thickness(13, 5.5, 13, 5.5);
            _replySendBtn = sendBtn;
            sendBtn.VerticalAlignment = VerticalAlignment.Center;
            sendBtn.Margin = new Thickness(8, 0, 0, 0);
            DockPanel.SetDock(sendBtn, Dock.Right);
            toolbarDock.Children.Add(sendBtn);

            var footerControls = new WrapPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            _replyModelCapsuleBtn = UiKit.SecondaryButton(
                AppI18n.Tr(detail.ModelSettingsSummary) + " ▾",
                () =>
                {
                    var currentTask = _controller.Tasks.FirstOrDefault(t => t.Id == task.Id) ?? task;
                    Dialogs.ShowModelSettings(this, currentTask, detail);
                },
                glyph: "settings");
            CompactFooterCapsule(_replyModelCapsuleBtn);
            _replyModelCapsuleBtn.Margin = new Thickness(0, 0, 5, 2);
            _replyModelCapsuleBtn.VerticalAlignment = VerticalAlignment.Center;
            footerControls.Children.Add(_replyModelCapsuleBtn);

            _replyAttachImgBtn = UiKit.SecondaryButton(
                "图片",
                () => PickReplyImages(detail),
                glyph: "image");
            CompactFooterCapsule(_replyAttachImgBtn);
            _replyAttachImgBtn.ToolTip = AppI18n.Tr("选择截图或图片直传电脑会话（支持 Ctrl + V 直接粘贴截图）");
            _replyAttachImgBtn.Margin = new Thickness(0, 0, 5, 2);
            _replyAttachImgBtn.VerticalAlignment = VerticalAlignment.Center;
            footerControls.Children.Add(_replyAttachImgBtn);

            var handoffBtn = UiKit.SecondaryButton(
                "⇄ 转交",
                async () =>
                {
                    var currentTask = _controller.Tasks.FirstOrDefault(t => t.Id == task.Id) ?? task;
                    await OpenHandoffFlowAsync(currentTask);
                });
            CompactFooterCapsule(handoffBtn);
            handoffBtn.ToolTip = AppI18n.Tr("提取当前进展与代码差异，结合额度参谋跨工具接力启动新会话");
            handoffBtn.Margin = new Thickness(0, 0, 7, 2);
            handoffBtn.VerticalAlignment = VerticalAlignment.Center;
            footerControls.Children.Add(handoffBtn);

            _replyReceiptText = new TextBlock
            {
                FontFamily = UiKit.AppFont,
                FontSize = 11.4,
                FontWeight = FontWeights.SemiBold,
                Foreground = UiKit.AccentBrush
            };
            _replyReceiptBadge = new Border
            {
                Background = UiKit.GlassTrackBrush,
                BorderBrush = UiKit.GlassSubtleRimBrush,
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(UiKit.ControlRadius),
                Padding = new Thickness(8, 2.5, 8, 2.5),
                Margin = new Thickness(0, 0, 6, 2),
                VerticalAlignment = VerticalAlignment.Center,
                Visibility = Visibility.Collapsed,
                Child = _replyReceiptText
            };
            footerControls.Children.Add(_replyReceiptBadge);

            _replyAppliedText = UiKit.Body("", 11.4, UiKit.AccentBrush);
            _replyAppliedText.FontWeight = FontWeights.SemiBold;
            _replyAppliedText.TextWrapping = TextWrapping.NoWrap;
            _replyAppliedText.TextTrimming = TextTrimming.CharacterEllipsis;
            _replyAppliedText.VerticalAlignment = VerticalAlignment.Center;
            _replyAppliedText.Margin = new Thickness(0, 0, 6, 2);
            _replyAppliedText.Visibility = Visibility.Collapsed;
            footerControls.Children.Add(_replyAppliedText);

            _replyStatusText = new TextBlock
            {
                Text = detail.ReplyMessage,
                FontFamily = UiKit.AppFont,
                FontSize = 11.4,
                Foreground = UiKit.MutedBrush,
                TextWrapping = TextWrapping.NoWrap,
                TextTrimming = TextTrimming.CharacterEllipsis,
                VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(0, 0, 4, 2),
                Visibility = string.IsNullOrWhiteSpace(detail.ReplyMessage) ? Visibility.Collapsed : Visibility.Visible
            };
            footerControls.Children.Add(_replyStatusText);

            toolbarDock.Children.Add(footerControls);
            cardInner.Children.Add(toolbarDock);

            var floatingCard = new Border
            {
                Background = UiKit.GlassCardBrush,
                BorderBrush = UiKit.GlassRimBrush,
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(11),
                Padding = new Thickness(12, 8, 10, 8),
                SnapsToDevicePixels = true,
                Child = cardInner
            };
            _replyInputBox.GotKeyboardFocus += (_, _) => floatingCard.BorderBrush = UiKit.AccentBrush;
            _replyInputBox.LostKeyboardFocus += (_, _) => floatingCard.BorderBrush = UiKit.GlassRimBrush;
            outerComposerWrap.Children.Add(floatingCard);

            var composerDock = new Border
            {
                Background = Brushes.Transparent,
                Padding = new Thickness(24, 2, 24, 14),
                SnapsToDevicePixels = true,
                Child = outerComposerWrap
            };
            Grid.SetRow(composerDock, 2);
            mainGrid.Children.Add(composerDock);
        }

        Grid.SetColumn(mainGrid, 0);
        outerSplit.Children.Add(mainGrid);

        var inspectorDivider = new Border
        {
            Background = UiKit.SplitDividerBrush,
            Margin = new Thickness(0, 10, 0, 10)
        };
        Grid.SetColumn(inspectorDivider, 1);
        outerSplit.Children.Add(inspectorDivider);

        var inspectorScroll = new ScrollViewer
        {
            VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
            Padding = new Thickness(14, 14, 16, 20)
        };
        _taskDetailInspectorHost = new StackPanel();
        inspectorScroll.Content = _taskDetailInspectorHost;
        Grid.SetColumn(inspectorScroll, 2);
        outerSplit.Children.Add(inspectorScroll);

        RefreshMountedTaskDetail();
        return outerSplit;
    }

    private void PickReplyImages(TaskDetailController detail)
    {
        if (detail.ReplySending) return;
        if (detail.DraftImages.Count >= QuickReplySuggestionPolicy.MaxAttachments)
        {
            Dialogs.ShowMessage(this, "图片数量已达上限", $"单次最多可附带 {QuickReplySuggestionPolicy.MaxAttachments} 张图片。");
            return;
        }
        var dlg = new OpenFileDialog
        {
            Filter = "图片文件 (*.png;*.jpg;*.jpeg;*.webp)|*.png;*.jpg;*.jpeg;*.webp",
            Multiselect = detail.DraftImages.Count < QuickReplySuggestionPolicy.MaxAttachments - 1
        };
        if (dlg.ShowDialog(this) == true)
        {
            foreach (var path in dlg.FileNames)
            {
                if (detail.DraftImages.Count >= QuickReplySuggestionPolicy.MaxAttachments) break;
                try
                {
                    detail.AddDraftImage(UiKit.LoadImageAttachmentFromFile(path, detail.DraftImages.Count + 1));
                }
                catch (Exception ex)
                {
                    Dialogs.ShowMessage(this, "无法添加图片", ex.Message);
                    break;
                }
            }
        }
    }

    private void UpdateReplyComposerControls(TaskDetailController detail)
    {
        if (_replyModelCapsuleBtn is not null)
        {
            UiKit.SetButtonState(_replyModelCapsuleBtn, AppI18n.Tr(detail.ModelSettingsSummary) + " ▾", !detail.ReplySending, primary: false);
        }
        if (_replyAttachImgBtn is not null)
        {
            var imgCount = detail.DraftImages.Count;
            var imgLabel = imgCount > 0 ? $"{AppI18n.Tr("图片")} ({imgCount})" : "图片";
            UiKit.SetButtonState(_replyAttachImgBtn, imgLabel, !detail.ReplySending && imgCount < QuickReplySuggestionPolicy.MaxAttachments, primary: false);
        }
        if (_replyAttachmentsHost is not null)
        {
            var attachSig = (detail.ReplySending ? "1:" : "0:") + string.Join("|", detail.DraftImages.Select(x => x.Label));
            if (attachSig != _mountedAttachmentsSignature)
            {
                _mountedAttachmentsSignature = attachSig;
                _replyAttachmentsHost.Children.Clear();
                for (var i = 0; i < detail.DraftImages.Count; i++)
                {
                    var capturedIdx = i;
                    _replyAttachmentsHost.Children.Add(UiKit.BuildImageAttachmentPill(
                        detail.DraftImages[i],
                        detail.ReplySending ? null : () => detail.RemoveDraftImageAt(capturedIdx)));
                }
                _replyAttachmentsHost.Visibility = detail.DraftImages.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
            }
        }
        if (_stagedQueueHost is not null)
        {
            var stagedSig = (detail.ReplySending ? "1:" : "0:") + string.Join("|", detail.StagedQueue.Select(s => s.Id + "=" + s.Preview));
            if (stagedSig != _mountedStagedQueueSignature)
            {
                _mountedStagedQueueSignature = stagedSig;
                _stagedQueueHost.Children.Clear();
                if (detail.StagedQueue.Count > 0)
                {
                    var boxStack = new StackPanel();
                    var qHead = UiKit.Body($"接力队列 ({detail.StagedQueue.Count}/2) · 当前轮停稳后自动发出，遇报错自动熔断", 11.5, UiKit.AccentBrush);
                    qHead.FontWeight = FontWeights.SemiBold;
                    qHead.Margin = new Thickness(0, 0, 0, 4);
                    boxStack.Children.Add(qHead);

                    for (var si = 0; si < detail.StagedQueue.Count; si++)
                    {
                        var item = detail.StagedQueue[si];
                        var capturedId = item.Id;
                        var rowDock = new DockPanel { Margin = new Thickness(0, si > 0 ? 4 : 0, 0, 0), LastChildFill = true };
                        var cancelBtn = UiKit.LinkButton("撤回", async () => await detail.CancelStagedReplyAsync(capturedId), !detail.ReplySending, UiKit.WarningBrush);
                        DockPanel.SetDock(cancelBtn, Dock.Right);
                        cancelBtn.Margin = new Thickness(10, 0, 0, 0);
                        rowDock.Children.Add(cancelBtn);

                        var prevTxt = new TextBlock
                        {
                            Text = $"{si + 1}. {item.Preview}",
                            FontFamily = UiKit.AppFont,
                            FontSize = 12,
                            Foreground = UiKit.TextBrush,
                            TextWrapping = TextWrapping.NoWrap,
                            TextTrimming = TextTrimming.CharacterEllipsis,
                            VerticalAlignment = VerticalAlignment.Center
                        };
                        rowDock.Children.Add(prevTxt);
                        boxStack.Children.Add(rowDock);
                    }

                    _stagedQueueHost.Children.Add(new Border
                    {
                        Background = UiKit.GlassTrackBrush,
                        BorderBrush = UiKit.GlassSubtleRimBrush,
                        BorderThickness = new Thickness(1),
                        CornerRadius = new CornerRadius(UiKit.PodRadius),
                        Padding = new Thickness(11, 7, 11, 7),
                        Child = boxStack
                    });
                    _stagedQueueHost.Visibility = Visibility.Visible;
                }
                else
                {
                    _stagedQueueHost.Visibility = Visibility.Collapsed;
                }
            }
        }
        if (_replyStatusText is not null)
        {
            var fallback = detail.ReplyAvailable && string.IsNullOrEmpty(detail.ReplyReceiptTrail) && string.IsNullOrEmpty(detail.ReplyMessage)
                ? ""
                : detail.CanStageReply && !detail.ReplyAvailable && string.IsNullOrEmpty(detail.ReplyReceiptTrail)
                ? "运行中可排入接力队列"
                : detail.ReplyMessage;
            var locFallback = AppI18n.Tr(fallback);
            _replyStatusText.Text = locFallback;
            _replyStatusText.ToolTip = string.IsNullOrWhiteSpace(locFallback) ? null : locFallback;
            _replyStatusText.Visibility = string.IsNullOrWhiteSpace(locFallback) ? Visibility.Collapsed : Visibility.Visible;
        }
        if (_replyReceiptBadge is not null && _replyReceiptText is not null)
        {
            _replyReceiptText.Text = AppI18n.Tr(detail.ReplyReceiptTrail);
            _replyReceiptText.Foreground = detail.ReplyDelivered ? UiKit.AccentBrush : UiKit.TextBrush;
            _replyReceiptBadge.Visibility = string.IsNullOrEmpty(detail.ReplyReceiptTrail)
                ? Visibility.Collapsed
                : Visibility.Visible;
        }
        if (_replyAppliedText is not null)
        {
            _replyAppliedText.Text = AppI18n.Tr(detail.SettingsReceiptText);
            _replyAppliedText.Visibility = string.IsNullOrEmpty(detail.SettingsReceiptText)
                ? Visibility.Collapsed
                : Visibility.Visible;
        }
        if (_replySendBtn is not null)
        {
            var mayRetry = detail.PendingReply?.MayRetry == true;
            var stageMode = !detail.ReplyAvailable && detail.CanStageReply;
            var label = detail.ReplySending
                ? "正在发送…"
                : mayRetry
                ? "重试原消息"
                : stageMode
                ? "排入接力"
                : "发送回复";
            var hasDraft = !string.IsNullOrWhiteSpace(_replyInputBox?.Text ?? detail.DraftText) || detail.DraftImages.Count > 0;
            var enabled = !detail.ReplySending && (mayRetry || ((detail.ReplyAvailable || detail.CanStageReply) && hasDraft));
            UiKit.SetButtonState(_replySendBtn, label, enabled, primary: true);
        }
    }

    private void SyncComposerQuickChips(MonitorTask task, Computer? computer)
    {
        if (_replyQuickChipsHost is null || !task.SupportsReply) return;
        var previewItems = DevPreviewPolicy.ItemsFor(task, computer, _controller.IsFresh, allowLocalLoopback: IsLocalLoopbackVerified());
        var firstLoopback = previewItems.FirstOrDefault(x => !string.IsNullOrEmpty(x.LoopbackFixPrompt));
        var hasError = task.ErrorAnalysis is not null && !string.IsNullOrWhiteSpace(task.ErrorAnalysis.Summary);
        var diffFiles = _taskDetail?.EffectiveDiff?.Files?.Count ?? 0;
        var wasPlanMode = _taskDetail?.SettingsReceiptText.Contains("计划模式") == true;

        var chips = QuickReplySuggestionPolicy.SuggestionsFor(
            task.EffectiveStatus,
            hasError,
            diffFiles,
            wasPlanMode,
            firstLoopback?.Port ?? 0,
            firstLoopback?.LoopbackFixPrompt);

        var sig = AppI18n.CurrentLanguage + "|" + string.Join("|", chips.Select(c => c.Label + "=" + c.Prompt));
        if (sig == _mountedQuickChipsSignature) return;
        _mountedQuickChipsSignature = sig;

        _replyQuickChipsHost.Children.Clear();
        if (chips.Count == 0)
        {
            _replyQuickChipsHost.Visibility = Visibility.Collapsed;
            return;
        }

        foreach (var chip in chips)
        {
            var captured = chip;
            var row = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            row.Children.Add(new MonitorIcon("chevron-right", UiKit.AccentBrush, 10) { Margin = new Thickness(0, 0, 3.5, 0) });
            row.Children.Add(new TextBlock
            {
                Text = AppI18n.Tr(captured.Label),
                FontFamily = UiKit.AppFont,
                FontSize = 11.3,
                FontWeight = FontWeights.Medium,
                Foreground = UiKit.AccentBrush
            });
            var pillBorder = new Border
            {
                Background = UiKit.GlassTrackBrush,
                BorderBrush = UiKit.GlassSubtleRimBrush,
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(10),
                Padding = new Thickness(8.5, 2.5, 9, 2.5),
                Margin = new Thickness(0, 0, 6, 3),
                SnapsToDevicePixels = true,
                Child = row
            };
            var chipBtn = UiKit.BareButton(pillBorder, () => PrefillTaskReplyComposer(captured.Prompt));
            chipBtn.MouseEnter += (_, _) => { pillBorder.Background = UiKit.GlassCardHoverBrush; pillBorder.BorderBrush = UiKit.AccentBrush; };
            chipBtn.MouseLeave += (_, _) => { pillBorder.Background = UiKit.GlassTrackBrush; pillBorder.BorderBrush = UiKit.GlassSubtleRimBrush; };
            _replyQuickChipsHost.Children.Add(chipBtn);
        }
        _replyQuickChipsHost.Visibility = Visibility.Visible;
    }

    private string ComputeTaskDetailSignature(MonitorTask task, TaskDetailController detail, bool showInspector)
    {
        var planForSubNav = _lastMainPlan ?? CurrentMainShellPlan();
        var compactSubNav = planForSubNav.CollapseSidebar || planForSubNav.TaskListWidth < 340;
        var sb = new System.Text.StringBuilder(384);
        sb.Append(UiKit.IsDark ? 'D' : 'L').Append('|')
          .Append(showInspector ? 'W' : 'N').Append('|')
          .Append(compactSubNav ? 'S' : 'F').Append('|')
          .Append(_inspectorDrawerOpen ? 'O' : 'X').Append('|')
          .Append(_taskDetailSubTab).Append('|')
          .Append(_taskInfoAccordionExpanded ? 'E' : 'C').Append('|')
          .Append(_controller.IsFresh ? '1' : '0').Append('|')
          .Append(_controller.Mutating ? '1' : '0').Append('|')
          .Append(_controller.SyncOutput ? '1' : '0').Append('|')
          .Append(task.Id).Append('|')
          .Append(task.Title).Append('|')
          .Append(task.Status).Append('|')
          .Append(task.EffectivePendingKind).Append('|')
          .Append(task.ContinuationState).Append('|')
          .Append(task.Archived ? '1' : '0').Append('|')
          .Append(task.Stale == true ? '1' : '0').Append('|')
          .Append(UsageFormatting.RelativeTime(task.UpdatedAt)).Append('|')
          .Append(task.DeviceName).Append('|')
          .Append(task.Project).Append('|')
          .Append(task.Preview).Append('|')
          .Append(task.ErrorAnalysis?.Summary).Append('|')
          .Append(task.ErrorAnalysis?.Suggestion).Append('|')
          .Append(task.Usage?.TotalTokens).Append('|')
          .Append(task.Usage?.CachedInputTokens).Append('|')
          .Append(task.Usage?.Coverage).Append('|')
          .Append(detail.ResultLoading ? '1' : '0').Append('|')
          .Append(detail.Downloading ? '1' : '0').Append('|')
          .Append(detail.ResultError).Append('|')
          .Append(detail.Result?.Available == true ? '1' : '0').Append('|')
          .Append(detail.Result?.ResultId).Append('|')
          .Append(detail.Result?.Reason).Append('|')
          .Append(detail.SettingsReceiptText).Append('|')
          .Append(detail.Controls is not null ? '1' : '0').Append('|')
          .Append(detail.Controls?.Reason).Append('|')
          .Append(detail.DecisionSending ? '1' : '0').Append('|')
          .Append(detail.ControlsFeedback).Append('|')
          .Append(task.ProjectId).Append('|')
          .Append("ST:").Append(detail.StreamAvailable ? '1' : '0').Append(':')
          .Append(detail.StreamLoading ? '1' : '0').Append(':')
          .Append(detail.StreamCollapsed ? '1' : '0').Append(':')
          .Append(detail.StreamDepth).Append(':')
          .Append(detail.StreamId).Append(':')
          .Append(detail.StreamMaxSeq).Append(':')
          .Append(detail.StreamItems.Count).Append(':')
          .Append(detail.StreamModel).Append(':')
          .Append(detail.LiveActivity).Append(':')
          .Append(detail.StreamReason).Append(':')
          .Append(detail.ExpandedStreamIds.Count).Append(':')
          .Append(detail.LoadedStreamDetails.Count).Append(':')
          .Append(detail.LoadingStreamDetailIds.Count).Append('|');

        foreach (var expId in detail.ExpandedStreamIds.OrderBy(x => x, StringComparer.Ordinal))
            sb.Append(expId).Append(',');
        sb.Append('|');

        var dev = _controller.Devices.FirstOrDefault(d => d.Id == task.DeviceId);
        if (dev is not null)
        {
            sb.Append(dev.Online ? '1' : '0').Append(':');
            if (dev.DevPorts is { Count: > 0 } dps)
            {
                foreach (var dp in dps)
                    sb.Append(dp.Port).Append(',').Append(dp.BindScope).Append(',').Append(dp.ProjectId).Append(';');
            }
            if (dev.PreviewHosts is { Count: > 0 } phs)
            {
                foreach (var ph in phs)
                    sb.Append(ph).Append(',');
            }
            sb.Append('|');
        }

        if (detail.Result?.Files is { Count: > 0 } files)
        {
            foreach (var f in files)
                sb.Append(f.Id).Append(':').Append(f.Ready == false ? '0' : '1').Append(';');
        }
        if (detail.EffectiveDiff is { Files.Count: > 0 } diff)
        {
            sb.Append("DIFF:").Append(diff.Source).Append(':').Append(diff.TotalFiles)
              .Append(':').Append(diff.Additions).Append(':').Append(diff.Deletions).Append(':');
            foreach (var df in diff.Files)
            {
                sb.Append(df.Path).Append(',').Append(df.Additions).Append(',').Append(df.Deletions)
                  .Append(',').Append(_expandedDiffFiles.Contains(df.Path) ? '1' : '0').Append(';');
            }
        }
        if (detail.Controls?.Pending is { Count: > 0 } pendings)
        {
            foreach (var p in pendings)
                sb.Append(SessionControlPolicy.AttentionFingerprint(p)).Append(':').Append(p.State)
                  .Append(':').Append(p.Delivered == true ? '1' : '0').Append(':').Append(p.Outcome).Append(';');
        }
        sb.Append("WA:").Append(detail.WorkspaceActionBusy ? '1' : '0').Append(':')
          .Append(detail.WorkspaceActions?.Available == true ? '1' : '0').Append(':')
          .Append(detail.WorkspaceActions?.StatusAvailable == true ? '1' : '0').Append(':')
          .Append(detail.WorkspaceActions?.Reason).Append(':')
          .Append(detail.WorkspaceActions?.Latest?.Id).Append(':')
          .Append(detail.WorkspaceActions?.Latest?.State).Append(':')
          .Append(detail.WorkspaceActions?.Latest?.Summary).Append(':')
          .Append(detail.WorkspaceActionFeedback).Append(';');
        return sb.ToString();
    }

    private void RefreshMountedTaskDetail()
    {
        if (_taskDetailCardsHost is null || _taskDetail is null || _selectedTaskId is null) return;
        var liveTask = _controller.Tasks.FirstOrDefault(t => t.Id == _selectedTaskId);
        if (liveTask is null) return;

        var plan = _lastMainPlan ?? CurrentMainShellPlan();
        var showInspector = plan.TaskDetailInspector && _inspectorDrawerOpen;
        if (_taskDetailInspectorDivCol is not null)
            _taskDetailInspectorDivCol.Width = new GridLength(showInspector ? 1 : 0);
        if (_taskDetailInspectorCol is not null)
            _taskDetailInspectorCol.Width = new GridLength(showInspector ? 268 : 0);

        var taskComputer = _controller.Devices.FirstOrDefault(d => d.Id == liveTask.DeviceId);
        UpdateReplyComposerControls(_taskDetail);
        SyncComposerQuickChips(liveTask, taskComputer);

        var nextSignature = AppI18n.CurrentLanguage + "|" + ComputeTaskDetailSignature(liveTask, _taskDetail, showInspector);
        if (nextSignature == _mountedTaskCardsSignature && _taskDetailCardsHost.Children.Count > 0)
            return;
        _mountedTaskCardsSignature = nextSignature;

        var activeDiff = _taskDetail.EffectiveDiff;
        var diffFileCount = Math.Max(activeDiff?.Files?.Count ?? 0, activeDiff?.TotalFiles ?? 0);
        var deliverableCount = _taskDetail.Result?.Files?.Count ?? 0;
        var devPreviews = DevPreviewPolicy.ItemsFor(liveTask, taskComputer, _controller.IsFresh, allowLocalLoopback: IsLocalLoopbackVerified());

        static Button BuildHeaderPillButton(string label, Action onClick, bool active = false, string? tooltip = null, bool enabled = true)
        {
            var txt = new TextBlock
            {
                Text = AppI18n.Tr(label),
                FontFamily = UiKit.AppFont,
                FontSize = 11.6,
                FontWeight = active ? FontWeights.SemiBold : FontWeights.Medium,
                Foreground = active ? UiKit.AccentBrush : UiKit.MutedBrush,
                VerticalAlignment = VerticalAlignment.Center
            };
            var bd = new Border
            {
                Background = active ? UiKit.GlassSelectedCardBrush : UiKit.GlassTrackBrush,
                BorderBrush = active ? UiKit.AccentBrush : UiKit.GlassSubtleRimBrush,
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(UiKit.ControlRadius),
                Padding = new Thickness(9, 3.5, 9, 3.5),
                SnapsToDevicePixels = true,
                Opacity = enabled ? 1.0 : 0.45,
                Child = txt
            };
            var btn = UiKit.BareButton(bd, onClick, enabled);
            if (!string.IsNullOrEmpty(tooltip)) btn.ToolTip = AppI18n.Tr(tooltip);
            if (enabled && !active)
            {
                btn.MouseEnter += (_, _) => { bd.Background = UiKit.HoverBrush; txt.Foreground = UiKit.TextBrush; };
                btn.MouseLeave += (_, _) => { bd.Background = UiKit.GlassTrackBrush; txt.Foreground = UiKit.MutedBrush; };
            }
            return btn;
        }

        // 1. Clean Top Workspace Bar (Zero floating-card seam, 100% aligned with MaxWidth = 800)
        if (_taskDetailHeaderHost is not null)
        {
            _taskDetailHeaderHost.Children.Clear();
            var topIdentityRow = new DockPanel { Margin = new Thickness(0, 0, 0, 5), LastChildFill = true };

            var topRightActions = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            var envLabel = devPreviews.Count > 0 ? $"环境 · :{devPreviews[0].Port}" : "环境";
            var envBtn = BuildHeaderPillButton(
                envLabel,
                () =>
                {
                    _inspectorDrawerOpen = !_inspectorDrawerOpen;
                    RefreshMountedTaskDetail();
                },
                active: _inspectorDrawerOpen,
                tooltip: "展开或收起本地开发端口预览、对话 Token 与目录详情");
            envBtn.Margin = new Thickness(6, 0, 0, 0);
            topRightActions.Children.Add(envBtn);

            var archBtn = BuildHeaderPillButton(
                liveTask.Archived ? "取消归档" : "归档",
                async () => await _controller.ArchiveTaskAsync(liveTask),
                enabled: !_controller.Mutating,
                tooltip: "仅在工作台整理列表，不会终止原电脑上的会话");
            archBtn.Margin = new Thickness(6, 0, 0, 0);
            topRightActions.Children.Add(archBtn);

            DockPanel.SetDock(topRightActions, Dock.Right);
            topIdentityRow.Children.Add(topRightActions);

            var leftMeta = new WrapPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            var idBadge = UiKit.TaskIdentityBadge(liveTask.Tool, liveTask.DeviceName ?? "电脑", 15);
            var idBtn = UiKit.BareButton(idBadge, () =>
            {
                if (!string.IsNullOrEmpty(liveTask.DeviceId))
                {
                    _selectedDeviceId = liveTask.DeviceId;
                    _page = NavPage.Devices;
                    RenderAll(forceShell: true);
                }
            });
            idBtn.ToolTip = "查看所属电脑详情";
            idBtn.VerticalAlignment = VerticalAlignment.Center;
            leftMeta.Children.Add(idBtn);

            if (!string.IsNullOrWhiteSpace(liveTask.Project))
            {
                var shortProj = Path.GetFileName(liveTask.Project!.TrimEnd('/', '\\'));
                if (string.IsNullOrWhiteSpace(shortProj)) shortProj = liveTask.Project.Trim();
                leftMeta.Children.Add(new TextBlock
                {
                    Text = " · " + shortProj,
                    ToolTip = liveTask.Project,
                    FontFamily = UiKit.AppFont,
                    FontSize = 12,
                    Foreground = UiKit.MutedBrush,
                    VerticalAlignment = VerticalAlignment.Center,
                    Margin = new Thickness(0, 0, 8, 0)
                });
            }

            var isFreshHero = _controller.IsFresh && liveTask.Stale != true;
            var heroStatus = isFreshHero ? liveTask.EffectiveStatus : "unknown";
            var statusBadge = UiKit.StatusCallsignBadge(heroStatus, liveTask.EffectivePendingKind, isFreshHero ? liveTask.StatusTitle : "状态待更新", compact: true);
            statusBadge.Margin = new Thickness(6, 0, 0, 0);
            leftMeta.Children.Add(statusBadge);

            var displayModel = !string.IsNullOrWhiteSpace(_taskDetail.StreamModel)
                ? UsageFormatting.FormatModelName(_taskDetail.StreamModel)
                : (!string.IsNullOrWhiteSpace(_taskDetail.Controls?.Catalog?.CurrentModel)
                    ? UsageFormatting.FormatModelName(_taskDetail.Controls!.Catalog!.CurrentModel)
                    : "");
            if (!string.IsNullOrEmpty(displayModel) && displayModel != UsageFormatting.OtherModelLabel)
            {
                leftMeta.Children.Add(new Border
                {
                    Background = UiKit.GlassTrackBrush,
                    BorderBrush = UiKit.GlassSubtleRimBrush,
                    BorderThickness = new Thickness(1),
                    CornerRadius = new CornerRadius(4.5),
                    Padding = new Thickness(6, 1.5, 6, 1.5),
                    Margin = new Thickness(6, 0, 0, 0),
                    VerticalAlignment = VerticalAlignment.Center,
                    Child = new TextBlock
                    {
                        Text = displayModel,
                        FontFamily = UiKit.AppFont,
                        FontSize = 10.8,
                        Foreground = UiKit.MutedBrush
                    }
                });
            }
            topIdentityRow.Children.Add(leftMeta);
            _taskDetailHeaderHost.Children.Add(topIdentityRow);

            var titleBlock = UiKit.RawHeading(liveTask.Title, 17.5);
            titleBlock.MaxHeight = 46;
            titleBlock.TextTrimming = TextTrimming.CharacterEllipsis;
            titleBlock.Margin = new Thickness(0, 1, 0, 9);
            _taskDetailHeaderHost.Children.Add(titleBlock);

            // Sub-tab bar + Quick Stream Controls ([对话流] [代码变更] [文件与验证] ... [收起对话] [↑ 到顶] [↓ 最新] [精简/完整])
            var compactSubNav = plan.CollapseSidebar || plan.TaskListWidth < 340;
            var rightTools = new WrapPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };

            if (_taskDetailSubTab == "stream")
            {
                if (_taskDetail.StreamItems.Count > 0)
                {
                    var collapseBtn = BuildHeaderPillButton(
                        _taskDetail.StreamCollapsed ? $"展开对话 ({_taskDetail.StreamItems.Count})" : "收起对话",
                        () =>
                        {
                            _taskDetail.StreamCollapsed = !_taskDetail.StreamCollapsed;
                            RefreshMountedTaskDetail();
                        },
                        active: _taskDetail.StreamCollapsed,
                        tooltip: "一键折叠或展开中间对话与工具执行步骤");
                    collapseBtn.Margin = new Thickness(0, 0, 5, 0);
                    rightTools.Children.Add(collapseBtn);

                    var topBtn = BuildHeaderPillButton(
                        "↑ 到顶",
                        () => _taskDetailScroll?.ScrollToTop(),
                        tooltip: "跳到会话顶部（也可双击顶部标题栏空白处）");
                    topBtn.Margin = new Thickness(0, 0, 5, 0);
                    rightTools.Children.Add(topBtn);

                    var bottomBtn = BuildHeaderPillButton(
                        "↓ 最新",
                        () => _taskDetailScroll?.ScrollToBottom(),
                        tooltip: "跳到最新会话进度");
                    bottomBtn.Margin = new Thickness(0, 0, 5, 0);
                    rightTools.Children.Add(bottomBtn);
                }

                var isFullDepth = _taskDetail.StreamDepth == "full";
                var depthBtn = BuildHeaderPillButton(
                    isFullDepth ? "完整输出" : "精简流",
                    async () => await _taskDetail.SetStreamDepthAsync(isFullDepth ? "light" : "full"),
                    active: isFullDepth,
                    tooltip: "切换轻量摘要流与完整命令行/差异输出");
                depthBtn.Margin = new Thickness(0, 0, 4, 0);
                rightTools.Children.Add(depthBtn);
            }

            var syncBtn = UiKit.IconButton(
                "refresh",
                "刷新实时对话流与结果",
                async () =>
                {
                    await _taskDetail.LoadStreamAsync(forceReset: true);
                    await _taskDetail.LoadResultAsync(force: true);
                },
                enabled: !_taskDetail.StreamLoading && !_taskDetail.ResultLoading,
                boxSize: 26,
                iconSize: 13.5);
            rightTools.Children.Add(syncBtn);

            var changesTabTitle = diffFileCount > 0 ? $"代码变更 ({diffFileCount})" : "代码变更";
            var filesTabTitle = deliverableCount > 0 ? $"文件与验证 ({deliverableCount})" : "文件与验证";
            var subTabs = UiKit.FilterTabsRow(
                new (string, bool, Action)[]
                {
                    ("对话流", _taskDetailSubTab == "stream", () => { _taskDetailSubTab = "stream"; RefreshMountedTaskDetail(); }),
                    (changesTabTitle, _taskDetailSubTab == "changes", () => { _taskDetailSubTab = "changes"; RefreshMountedTaskDetail(); }),
                    (filesTabTitle, _taskDetailSubTab == "files", () => { _taskDetailSubTab = "files"; RefreshMountedTaskDetail(); })
                },
                compact: true);
            subTabs.HorizontalAlignment = HorizontalAlignment.Left;

            if (compactSubNav)
            {
                var stackedSubNav = new StackPanel();
                stackedSubNav.Children.Add(subTabs);
                rightTools.Margin = new Thickness(0, 6, 0, 0);
                stackedSubNav.Children.Add(rightTools);
                _taskDetailHeaderHost.Children.Add(stackedSubNav);
            }
            else
            {
                var subNavGrid = new Grid();
                subNavGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                subNavGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                Grid.SetColumn(subTabs, 0);
                subNavGrid.Children.Add(subTabs);
                rightTools.HorizontalAlignment = HorizontalAlignment.Right;
                Grid.SetColumn(rightTools, 1);
                subNavGrid.Children.Add(rightTools);
                _taskDetailHeaderHost.Children.Add(subNavGrid);
            }

            if (_taskDetailHeaderCardHost is not null && !ReferenceEquals(_taskDetailHeaderCardHost.Content, _taskDetailHeaderHost))
            {
                if (_taskDetailHeaderHost.Parent is Panel oldP) oldP.Children.Remove(_taskDetailHeaderHost);
                else if (_taskDetailHeaderHost.Parent is Decorator oldD) oldD.Child = null;
                _taskDetailHeaderCardHost.Content = _taskDetailHeaderHost;
            }
        }

        // 2. Main Scrollable Canvas
        _taskDetailCardsHost.Children.Clear();

        // Priority Slot 1: Pending Approvals / Questions (Always visible at top so user never misses an interactive gate)
        if (_taskDetail.Controls?.Pending is { Count: > 0 } pendings)
        {
            foreach (var req in pendings.Where(p => p.State is "pending" or "submitted" or "forwarded" or "acknowledged"
                                                    || p.Outcome == "handled_on_desktop"))
            {
                var attCard = BuildAttentionCard(req, _taskDetail);
                attCard.Margin = new Thickness(0, 0, 0, 12);
                _taskDetailCardsHost.Children.Add(attCard);
            }
        }
        else if (liveTask.SupportsReply && (!string.IsNullOrEmpty(liveTask.EffectivePendingKind) || liveTask.EffectiveStatus == "waiting"))
        {
            var waitStack = new StackPanel();
            var waitHead = new DockPanel { Margin = new Thickness(0, 0, 0, 6), LastChildFill = true };
            var refreshWaitBtn = UiKit.IconButton("refresh", "刷新提问和批准状态", async () => await _taskDetail.RefreshControlsAsync(), enabled: !_taskDetail.DecisionSending, boxSize: 26, iconSize: 13.5);
            DockPanel.SetDock(refreshWaitBtn, Dock.Right);
            waitHead.Children.Add(refreshWaitBtn);
            var headTitle = liveTask.EffectivePendingKind == "question" ? "等待回答" : "待你处理";
            waitHead.Children.Add(UiKit.Heading(headTitle, 15));
            waitStack.Children.Add(waitHead);

            var waitMsg = _taskDetail.Controls is null
                ? "正在读取电脑提出的问题和选项…"
                : (!string.IsNullOrWhiteSpace(_taskDetail.Controls.Reason)
                    ? _taskDetail.Controls.Reason!
                    : "尚未收到可在此处理的请求，可先到电脑查看");
            waitStack.Children.Add(UiKit.Body(waitMsg, 12.8, UiKit.MutedBrush));
            if (!string.IsNullOrEmpty(_taskDetail.ControlsFeedback))
            {
                var fb = UiKit.Body(_taskDetail.ControlsFeedback, 12.2, UiKit.WarningBrush);
                fb.Margin = new Thickness(0, 5, 0, 0);
                waitStack.Children.Add(fb);
            }

            var waitCard = UiKit.Card(waitStack, 14, UiKit.CardRadius);
            waitCard.BorderBrush = UiKit.WarningBrush;
            waitCard.Margin = new Thickness(0, 0, 0, 12);
            _taskDetailCardsHost.Children.Add(waitCard);
        }

        // Priority Slot 2: Error Analysis
        if (liveTask.ErrorAnalysis is { } err && !string.IsNullOrWhiteSpace(err.Summary))
        {
            var errStack = new StackPanel();
            errStack.Children.Add(UiKit.Heading("错误报告摘要", 14.5));
            var sum = UiKit.Body(err.Summary!, 12.8, UiKit.WarningBrush);
            sum.Margin = new Thickness(0, 4, 0, 0);
            errStack.Children.Add(sum);
            if (!string.IsNullOrWhiteSpace(err.Suggestion))
            {
                var sug = UiKit.Body("建议核查：" + err.Suggestion!, 12.2, UiKit.MutedBrush);
                sug.Margin = new Thickness(0, 4, 0, 0);
                errStack.Children.Add(sug);
            }
            var errCard = UiKit.Card(errStack, 14, UiKit.CardRadius);
            errCard.BorderBrush = UiKit.WarningBrush;
            errCard.Margin = new Thickness(0, 0, 0, 12);
            _taskDetailCardsHost.Children.Add(errCard);
        }

        // Inline Environment Drawer when user toggled [环境] on narrow viewport (where right drawer column isn't open)
        if (_inspectorDrawerOpen && !showInspector)
        {
            var inlinePrev = BuildDevPreviewCard(liveTask, taskComputer, liveTask.SupportsReply ? PrefillTaskReplyComposer : null);
            if (inlinePrev is not null)
            {
                inlinePrev.Margin = new Thickness(0, 0, 0, 12);
                _taskDetailCardsHost.Children.Add(inlinePrev);
            }
            var inlineEnv = UiKit.Card(BuildTaskEnvironmentMetaContent(liveTask, taskComputer, includeArchiveButton: false), 15, UiKit.CardRadius);
            inlineEnv.Margin = new Thickness(0, 0, 0, 12);
            _taskDetailCardsHost.Children.Add(inlineEnv);
        }

        if (_taskDetailSubTab == "changes")
        {
            if (_controller.SyncOutput && activeDiff is { Files.Count: > 0 })
            {
                var diffCard = BuildDiffSummaryCard(activeDiff);
                diffCard.Margin = new Thickness(0, 0, 0, 12);
                _taskDetailCardsHost.Children.Add(diffCard);
            }
            else
            {
                var emptyDiff = UiKit.Body(
                    !_controller.SyncOutput
                        ? "开启「电脑 -> 同步设置 -> 结果与文件」后，可在此查看实时代码变更差异。"
                        : "当前会话工作区暂未检测到未提交或本轮提交的 Git 代码差异。",
                    13, UiKit.MutedBrush);
                var emptyCard = UiKit.Card(emptyDiff, 18, UiKit.CardRadius);
                emptyCard.Margin = new Thickness(0, 0, 0, 12);
                _taskDetailCardsHost.Children.Add(emptyCard);
            }

            if (liveTask.SupportsReply && !liveTask.Archived)
            {
                var waCard = BuildWorkspaceActionsCard(liveTask, _taskDetail);
                _taskDetailCardsHost.Children.Add(waCard);
            }
        }
        else if (_taskDetailSubTab == "files")
        {
            _taskDetailCardsHost.Children.Add(BuildDeliverablesSectionCard(liveTask, _taskDetail));
            if (liveTask.SupportsReply && !liveTask.Archived)
            {
                var waCard = BuildWorkspaceActionsCard(liveTask, _taskDetail);
                waCard.Margin = new Thickness(0, 12, 0, 0);
                _taskDetailCardsHost.Children.Add(waCard);
            }
            var envCard = UiKit.Card(BuildTaskEnvironmentMetaContent(liveTask, taskComputer, includeArchiveButton: false), 16, UiKit.CardRadius);
            envCard.Margin = new Thickness(0, 12, 0, 0);
            _taskDetailCardsHost.Children.Add(envCard);
        }
        else
        {
            // Default Primary Tab: Live Real-Time Session Stream
            BuildLiveSessionStreamSection(_taskDetailCardsHost, liveTask, _taskDetail);
        }

        // 3. Optional On-Demand Right Environment Drawer (only visible when user clicks [环境] on wide window)
        if (_taskDetailInspectorHost is not null)
        {
            _taskDetailInspectorHost.Children.Clear();
            if (showInspector)
            {
                var railHead = new DockPanel { Margin = new Thickness(2, 0, 0, 10), LastChildFill = true };
                var closeDrawerBtn = UiKit.IconButton("close", "收起环境侧栏", () =>
                {
                    _inspectorDrawerOpen = false;
                    RefreshMountedTaskDetail();
                }, boxSize: 24, iconSize: 12.5);
                DockPanel.SetDock(closeDrawerBtn, Dock.Right);
                railHead.Children.Add(closeDrawerBtn);
                railHead.Children.Add(UiKit.Heading("环境与会话", 14.5));
                _taskDetailInspectorHost.Children.Add(railHead);

                var prevStack = new StackPanel();
                var prevHead = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 0, 0, 8) };
                prevHead.Children.Add(new MonitorIcon("globe", UiKit.AccentBrush, 15) { Margin = new Thickness(0, 0, 6, 0) });
                prevHead.Children.Add(UiKit.Heading("本地开发预览", 13.5));
                prevStack.Children.Add(prevHead);

                if (devPreviews.Count == 0 || taskComputer is null)
                {
                    prevStack.Children.Add(UiKit.Body(
                        _controller.IsFresh && taskComputer?.Online == true
                            ? "当前未检测到活跃的前端或 Web 监听端口。"
                            : "电脑在线并启动本地开发服务后，可在此一键打开预览。",
                        12, UiKit.MutedBrush));
                }
                else
                {
                    foreach (var item in devPreviews)
                    {
                        var captured = item;
                        var pCol = new StackPanel();
                        pCol.Children.Add(new TextBlock
                        {
                            Text = $"端口 :{captured.Port} ({captured.Process})",
                            FontFamily = UiKit.AppFont,
                            FontSize = 12.5,
                            FontWeight = FontWeights.SemiBold,
                            Foreground = UiKit.TextBrush
                        });
                        pCol.Children.Add(new TextBlock
                        {
                            Text = captured.Subtitle,
                            FontFamily = UiKit.AppFont,
                            FontSize = 11.4,
                            Foreground = captured.OpenUrl is null ? UiKit.WarningBrush : UiKit.MutedBrush,
                            TextWrapping = TextWrapping.Wrap,
                            Margin = new Thickness(0, 2, 0, 6)
                        });
                        var pBtns = new WrapPanel { Orientation = Orientation.Horizontal };
                        if (!string.IsNullOrEmpty(captured.OpenUrl))
                        {
                            var openBtn = UiKit.PrimaryButton(captured.ButtonLabel, () =>
                                MonitorController.OpenDevPreviewUrl(captured.OpenUrl, allowLoopback: taskComputer.Local));
                            openBtn.Margin = new Thickness(0, 0, 6, 4);
                            pBtns.Children.Add(openBtn);
                        }
                        if (!string.IsNullOrEmpty(captured.ShareUrl) && captured.LocalMachine)
                        {
                            var cpBtn = UiKit.SecondaryButton("复制真机链接", () =>
                            {
                                try
                                {
                                    Clipboard.SetText(captured.ShareUrl!);
                                    _controller.Notice = $"已复制真机预览地址：{captured.ShareUrl}";
                                    RenderAll(false);
                                }
                                catch { }
                            });
                            cpBtn.Margin = new Thickness(0, 0, 6, 4);
                            pBtns.Children.Add(cpBtn);
                        }
                        if (!string.IsNullOrEmpty(captured.LoopbackFixPrompt))
                        {
                            var fixBtn = UiKit.SecondaryButton(liveTask.SupportsReply ? "改为 0.0.0.0" : "复制开放指令", () =>
                            {
                                if (liveTask.SupportsReply) PrefillTaskReplyComposer(captured.LoopbackFixPrompt!);
                                else
                                {
                                    try { Clipboard.SetText(captured.LoopbackFixPrompt!); } catch { }
                                }
                            });
                            fixBtn.Margin = new Thickness(0, 0, 0, 4);
                            pBtns.Children.Add(fixBtn);
                        }
                        pCol.Children.Add(pBtns);
                        prevStack.Children.Add(new Border
                        {
                            Background = UiKit.GlassTrackBrush,
                            BorderBrush = UiKit.GlassSubtleRimBrush,
                            BorderThickness = new Thickness(1),
                            CornerRadius = new CornerRadius(UiKit.PodRadius),
                            Padding = new Thickness(10, 8, 10, 6),
                            Margin = new Thickness(0, 0, 0, 6),
                            Child = pCol
                        });
                    }
                }
                var inspectorPrevCard = UiKit.Card(prevStack, 14, UiKit.CardRadius);
                inspectorPrevCard.Margin = new Thickness(0, 0, 0, 10);
                _taskDetailInspectorHost.Children.Add(inspectorPrevCard);

                var metaCard = UiKit.Card(BuildTaskEnvironmentMetaContent(liveTask, taskComputer, includeArchiveButton: false), 14, UiKit.CardRadius);
                _taskDetailInspectorHost.Children.Add(metaCard);
            }
        }
    }

    private static TextBox CreateSelectableStreamText(string text, double fontSize = 13.4, bool mono = false, Brush? fg = null) => new()
    {
        Text = text,
        IsReadOnly = true,
        FontFamily = mono ? UiKit.MonoFont : UiKit.AppFont,
        FontSize = fontSize,
        Foreground = fg ?? UiKit.TextBrush,
        Background = Brushes.Transparent,
        BorderThickness = new Thickness(0),
        Padding = new Thickness(0),
        TextWrapping = TextWrapping.Wrap
    };

    private UIElement BuildInlineDiffHunksView(IReadOnlyList<DiffHunkDto> hunks)
    {
        var greenInk = new SolidColorBrush(UiKit.IsDark ? Color.FromRgb(0x5A, 0xD4, 0x8A) : Color.FromRgb(0x1D, 0x7A, 0x46));
        var redInk = new SolidColorBrush(UiKit.IsDark ? Color.FromRgb(0xF4, 0x7B, 0x7B) : Color.FromRgb(0xC2, 0x3B, 0x3B));
        var addBg = new SolidColorBrush(UiKit.IsDark ? Color.FromArgb(0x28, 0x2E, 0x8B, 0x57) : Color.FromArgb(0x18, 0x2E, 0x8B, 0x57));
        var delBg = new SolidColorBrush(UiKit.IsDark ? Color.FromArgb(0x2A, 0xC9, 0x4A, 0x4A) : Color.FromArgb(0x18, 0xC9, 0x4A, 0x4A));
        var hunkBg = new SolidColorBrush(UiKit.IsDark ? Color.FromArgb(0x22, 0x50, 0x6B, 0x8D) : Color.FromArgb(0x12, 0x50, 0x6B, 0x8D));
        greenInk.Freeze(); redInk.Freeze(); addBg.Freeze(); delBg.Freeze(); hunkBg.Freeze();

        var stack = new StackPanel();
        foreach (var hunk in hunks)
        {
            if (!string.IsNullOrWhiteSpace(hunk.Header))
            {
                stack.Children.Add(new Border
                {
                    Background = hunkBg,
                    Padding = new Thickness(8, 2.5, 8, 2.5),
                    Child = UiKit.Mono(hunk.Header, 11.0, false, UiKit.AccentBrush)
                });
            }
            if (hunk.Lines is { Count: > 0 } lines)
            {
                foreach (var ln in lines)
                {
                    var lineNo = ln.Kind == "del" ? ln.OldLine : (ln.NewLine ?? ln.OldLine);
                    var numPrefix = lineNo.HasValue ? $"{lineNo.Value,4} " : "     ";
                    var sign = ln.Kind == "add" ? "+" : ln.Kind == "del" ? "-" : " ";
                    var lineFg = ln.Kind == "add" ? greenInk : ln.Kind == "del" ? redInk : UiKit.MutedBrush;
                    var lineBg = ln.Kind == "add" ? addBg : ln.Kind == "del" ? delBg : Brushes.Transparent;
                    stack.Children.Add(new Border
                    {
                        Background = lineBg,
                        Padding = new Thickness(8, 1.2, 8, 1.2),
                        Child = new TextBlock
                        {
                            Text = $"{numPrefix}{sign} {ln.Text}",
                            FontFamily = UiKit.MonoFont,
                            FontSize = 11.4,
                            Foreground = lineFg,
                            TextWrapping = TextWrapping.NoWrap
                        }
                    });
                }
            }
        }
        return new ScrollViewer
        {
            HorizontalScrollBarVisibility = ScrollBarVisibility.Auto,
            VerticalScrollBarVisibility = ScrollBarVisibility.Disabled,
            MaxHeight = 320,
            Content = stack
        };
    }

    private void BuildLiveSessionStreamSection(StackPanel host, MonitorTask liveTask, TaskDetailController detail)
    {
        if (!_controller.SyncOutput)
        {
            var lockMsg = UiKit.Body("尚未开启账号结果同步（可在「电脑 -> 同步设置」中开启后查看实时对话流与工具动态）。", 13, UiKit.MutedBrush);
            host.Children.Add(UiKit.Card(lockMsg, 18, UiKit.CardRadius));
            return;
        }

        var items = detail.StreamItems;
        if (items.Count == 0)
        {
            if (detail.Result is { Available: true, Text: { Length: > 0 } })
            {
                host.Children.Add(BuildFinalResultCard(liveTask, detail));
                return;
            }

            var waitCol = new StackPanel();
            if (!string.IsNullOrWhiteSpace(liveTask.Preview) && liveTask.EffectiveStatus is "running" or "waiting" or "error")
            {
                var prev = CreateSelectableStreamText(liveTask.Preview!, 13.4);
                prev.Margin = new Thickness(0, 0, 0, 8);
                waitCol.Children.Add(prev);
            }
            var statusHint = !string.IsNullOrWhiteSpace(detail.StreamReason)
                ? detail.StreamReason
                : (detail.StreamLoading ? "正在同步实时会话流…" : "等待电脑同步会话记录…");
            waitCol.Children.Add(UiKit.Body(statusHint, 12.8, UiKit.MutedBrush));
            host.Children.Add(UiKit.Card(waitCol, 18, UiKit.CardRadius));
            return;
        }

        if (detail.StreamCollapsed)
        {
            var bannerRow = new DockPanel { LastChildFill = true };
            var expandHint = new TextBlock
            {
                Text = AppI18n.Tr("展开对话 ▾"),
                FontFamily = UiKit.AppFont,
                FontSize = 12,
                FontWeight = FontWeights.SemiBold,
                Foreground = UiKit.AccentBrush,
                VerticalAlignment = VerticalAlignment.Center
            };
            DockPanel.SetDock(expandHint, Dock.Right);
            bannerRow.Children.Add(expandHint);
            bannerRow.Children.Add(UiKit.Body($"已收起 {items.Count} 条实时对话与工具动态", 12.8, UiKit.TextBrush));

            var bannerCard = UiKit.Card(bannerRow, 13, UiKit.PodRadius);
            var bannerBtn = UiKit.BareButton(bannerCard, () =>
            {
                detail.StreamCollapsed = false;
                RefreshMountedTaskDetail();
            });
            bannerBtn.HorizontalContentAlignment = HorizontalAlignment.Stretch;
            bannerBtn.Margin = new Thickness(0, 0, 0, 12);
            bannerBtn.MouseEnter += (_, _) => bannerCard.BorderBrush = UiKit.AccentBrush;
            bannerBtn.MouseLeave += (_, _) => bannerCard.BorderBrush = UiKit.GlassRimBrush;
            host.Children.Add(bannerBtn);

            var lastAssistant = items.LastOrDefault(x => x.Kind == "assistant_text" && !string.IsNullOrWhiteSpace(x.Text));
            if (lastAssistant is not null)
                host.Children.Add(BuildStreamAssistantItem(liveTask, lastAssistant, forceCard: true));
            else if (detail.Result is { Available: true, Text.Length: > 0 })
                host.Children.Add(BuildFinalResultCard(liveTask, detail));
            return;
        }

        if (detail.HistoryTruncated)
        {
            var truncPill = new Border
            {
                Background = UiKit.GlassTrackBrush,
                BorderBrush = UiKit.GlassSubtleRimBrush,
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(10),
                Padding = new Thickness(12, 4, 12, 4),
                Margin = new Thickness(0, 0, 0, 10),
                HorizontalAlignment = HorizontalAlignment.Center,
                Child = UiKit.Body("较早历史已折叠，当前展示近期实时对话与工具执行轨迹", 11.5, UiKit.MutedBrush)
            };
            host.Children.Add(truncPill);
        }

        foreach (var item in items)
        {
            var elem = BuildSingleStreamItem(liveTask, detail, item);
            if (elem is not null)
                host.Children.Add(elem);
        }

        var isTaskLive = _controller.IsFresh && liveTask.Stale != true && liveTask.EffectiveStatus is "running" or "waiting";
        if (isTaskLive && !string.IsNullOrWhiteSpace(detail.LiveActivity))
        {
            var liveStrip = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            liveStrip.Children.Add(new Border
            {
                Width = 7,
                Height = 7,
                CornerRadius = new CornerRadius(3.5),
                Background = UiKit.LiveCyanBrush,
                VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(0, 0, 8, 0)
            });
            liveStrip.Children.Add(UiKit.Body(detail.LiveActivity, 12.4, UiKit.LiveCyanBrush));
            host.Children.Add(new Border
            {
                Background = UiKit.GlassTrackBrush,
                BorderBrush = UiKit.TintPillFill(UiKit.LiveCyanBrush, 0x66, 0x44),
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(UiKit.PodRadius),
                Padding = new Thickness(12, 7.5, 12, 7.5),
                Margin = new Thickness(0, 2, 0, 6),
                Child = liveStrip
            });
        }
    }

    private FrameworkElement BuildStreamAssistantItem(MonitorTask liveTask, StreamItemDto item, bool forceCard = false)
    {
        var bodyText = (item.Text ?? "").Trim();
        var isFinal = forceCard || string.Equals(item.Phase, "final", StringComparison.OrdinalIgnoreCase);
        if (!isFinal)
        {
            var commentaryRow = new Border
            {
                BorderBrush = UiKit.ToolAccentBrush(liveTask.Tool),
                BorderThickness = new Thickness(2.5, 0, 0, 0),
                Padding = new Thickness(11, 2, 4, 2),
                Margin = new Thickness(2, 0, 0, 10),
                Child = CreateSelectableStreamText(bodyText, 13.0)
            };
            return commentaryRow;
        }

        var col = new StackPanel();
        var head = new DockPanel { Margin = new Thickness(0, 0, 0, 8), LastChildFill = true };
        Button? cpBtn = null;
        cpBtn = UiKit.SecondaryButton("复制", async () =>
        {
            try { Clipboard.SetText(bodyText); } catch { return; }
            if (cpBtn is not null)
            {
                UiKit.SetButtonState(cpBtn, "已复制", true, primary: false);
                await Task.Delay(1200);
                UiKit.SetButtonState(cpBtn, "复制", true, primary: false);
            }
        }, glyph: "copy");
        if (cpBtn.Content is Border cpBd)
            cpBd.Padding = new Thickness(8.5, 3.5, 8.5, 3.5);
        DockPanel.SetDock(cpBtn, Dock.Right);
        head.Children.Add(cpBtn);
        head.Children.Add(UiKit.TaskIdentityBadge(liveTask.Tool, null, 15));
        col.Children.Add(head);
        col.Children.Add(CreateSelectableStreamText(bodyText, 13.5));

        var card = UiKit.Card(col, 15, UiKit.CardRadius);
        card.Margin = new Thickness(0, 0, 0, 10);
        return card;
    }

    private FrameworkElement? BuildSingleStreamItem(MonitorTask liveTask, TaskDetailController detail, StreamItemDto item)
    {
        var itemKey = !string.IsNullOrEmpty(item.Id) ? item.Id : $"seq_{item.Seq}";
        var isExpanded = detail.ExpandedStreamIds.Contains(itemKey);
        var loadedDetail = !string.IsNullOrEmpty(item.Id) && detail.LoadedStreamDetails.TryGetValue(item.Id, out var dt) ? dt : null;
        var loadingDetail = !string.IsNullOrEmpty(item.Id) && detail.LoadingStreamDetailIds.Contains(item.Id);

        switch (item.Kind)
        {
            case "user_turn":
            {
                var uStack = new StackPanel();
                if (!string.IsNullOrWhiteSpace(item.Text))
                    uStack.Children.Add(CreateSelectableStreamText(item.Text.Trim(), 13.4));
                if (item.ImageCount > 0)
                {
                    var imgTag = UiKit.Body($"[附带 {item.ImageCount} 张图片]", 11.5, UiKit.AccentBrush);
                    imgTag.Margin = new Thickness(0, string.IsNullOrWhiteSpace(item.Text) ? 0 : 4, 0, 0);
                    uStack.Children.Add(imgTag);
                }
                return new Border
                {
                    MaxWidth = 580,
                    HorizontalAlignment = HorizontalAlignment.Right,
                    Background = UiKit.GlassSelectedCardBrush,
                    BorderBrush = UiKit.TintPillFill(UiKit.AccentBrush, 0x72, 0x4A),
                    BorderThickness = new Thickness(1),
                    CornerRadius = new CornerRadius(11, 11, 3, 11),
                    Padding = new Thickness(13, 9, 13, 9),
                    Margin = new Thickness(48, 2, 0, 10),
                    SnapsToDevicePixels = true,
                    Child = uStack
                };
            }

            case "assistant_text":
                return string.IsNullOrWhiteSpace(item.Text) ? null : BuildStreamAssistantItem(liveTask, item);

            case "thinking":
            {
                var summary = !string.IsNullOrWhiteSpace(item.Summary) ? item.Summary!.Trim() : AppI18n.Tr("推理与规划过程");
                var col = new StackPanel();
                var header = new DockPanel { LastChildFill = true };
                var chev = new TextBlock
                {
                    Text = isExpanded ? "▴" : "▾",
                    FontFamily = UiKit.AppFont,
                    FontSize = 11.5,
                    Foreground = UiKit.MutedBrush,
                    VerticalAlignment = VerticalAlignment.Center,
                    Margin = new Thickness(8, 0, 0, 0)
                };
                DockPanel.SetDock(chev, Dock.Right);
                header.Children.Add(chev);
                header.Children.Add(new TextBlock
                {
                    Text = AppI18n.Tr("✦ 思考 · ") + summary,
                    FontFamily = UiKit.AppFont,
                    FontSize = 12.2,
                    Foreground = UiKit.MutedBrush,
                    TextTrimming = TextTrimming.CharacterEllipsis,
                    TextWrapping = TextWrapping.NoWrap
                });
                var toggleBtn = UiKit.BareButton(header, () =>
                {
                    if (!detail.ExpandedStreamIds.Remove(itemKey))
                    {
                        detail.ExpandedStreamIds.Add(itemKey);
                        if (item.HasFull && !string.IsNullOrEmpty(item.Id))
                            _ = detail.FetchStreamItemDetailAsync(item.Id);
                    }
                    RefreshMountedTaskDetail();
                });
                toggleBtn.HorizontalContentAlignment = HorizontalAlignment.Stretch;
                col.Children.Add(toggleBtn);

                if (isExpanded)
                {
                    var fullThink = loadedDetail?.Content ?? item.Text ?? summary;
                    var thinkBox = CreateSelectableStreamText(
                        loadingDetail && string.IsNullOrWhiteSpace(item.Text) ? AppI18n.Tr("正在读取完整思考内容…") : fullThink.Trim(),
                        12.3, fg: UiKit.MutedBrush);
                    thinkBox.Margin = new Thickness(0, 7, 0, 0);
                    col.Children.Add(thinkBox);
                }

                return new Border
                {
                    Background = UiKit.GlassTrackBrush,
                    BorderBrush = UiKit.GlassSubtleRimBrush,
                    BorderThickness = new Thickness(1),
                    CornerRadius = new CornerRadius(UiKit.PodRadius),
                    Padding = new Thickness(11, 6.5, 11, 6.5),
                    Margin = new Thickness(0, 0, 0, 8),
                    Child = col
                };
            }

            case "explore_group":
            {
                var parts = new List<string>();
                if (item.ReadCount > 0) parts.Add(AppI18n.Tr($"读取 {item.ReadCount} 项"));
                if (item.SearchCount > 0) parts.Add(AppI18n.Tr($"搜索 {item.SearchCount} 次"));
                var headLabel = !string.IsNullOrWhiteSpace(item.Title)
                    ? AppI18n.Tr(item.Title!)
                    : (parts.Count > 0 ? AppI18n.Tr("浏览代码库 · ") + string.Join(", ", parts) : AppI18n.Tr("浏览与检索文件"));

                var col = new StackPanel();
                var header = new DockPanel { LastChildFill = true };
                var chev = new TextBlock
                {
                    Text = isExpanded ? "▴" : "▾",
                    FontFamily = UiKit.AppFont,
                    FontSize = 11.5,
                    Foreground = UiKit.MutedBrush,
                    Margin = new Thickness(8, 0, 0, 0)
                };
                DockPanel.SetDock(chev, Dock.Right);
                header.Children.Add(chev);
                header.Children.Add(new TextBlock
                {
                    Text = "⌕ " + headLabel,
                    FontFamily = UiKit.AppFont,
                    FontSize = 12.2,
                    FontWeight = FontWeights.Medium,
                    Foreground = UiKit.TextBrush,
                    Opacity = 0.88,
                    TextTrimming = TextTrimming.CharacterEllipsis
                });

                var toggleBtn = UiKit.BareButton(header, () =>
                {
                    if (!detail.ExpandedStreamIds.Remove(itemKey))
                        detail.ExpandedStreamIds.Add(itemKey);
                    RefreshMountedTaskDetail();
                });
                toggleBtn.HorizontalContentAlignment = HorizontalAlignment.Stretch;
                col.Children.Add(toggleBtn);

                if (isExpanded && item.Steps is { Count: > 0 } steps)
                {
                    var stepsPanel = new StackPanel { Margin = new Thickness(0, 7, 0, 0) };
                    foreach (var st in steps)
                    {
                        var stepLine = string.IsNullOrWhiteSpace(st.Detail) ? AppI18n.Tr(st.Label) : $"{AppI18n.Tr(st.Label)}  {st.Detail}";
                        var stepTxt = UiKit.Mono("• " + stepLine, 11.4, false, UiKit.MutedBrush);
                        stepTxt.TextTrimming = TextTrimming.CharacterEllipsis;
                        stepTxt.Margin = new Thickness(0, 1.5, 0, 1.5);
                        stepsPanel.Children.Add(stepTxt);
                    }
                    col.Children.Add(stepsPanel);
                }

                return new Border
                {
                    Background = UiKit.GlassTrackBrush,
                    BorderBrush = UiKit.GlassSubtleRimBrush,
                    BorderThickness = new Thickness(1),
                    CornerRadius = new CornerRadius(UiKit.PodRadius),
                    Padding = new Thickness(11, 6.5, 11, 6.5),
                    Margin = new Thickness(0, 0, 0, 8),
                    Child = col
                };
            }

            case "file_edit":
            {
                var greenInk = new SolidColorBrush(UiKit.IsDark ? Color.FromRgb(0x5A, 0xD4, 0x8A) : Color.FromRgb(0x1D, 0x7A, 0x46));
                var redInk = new SolidColorBrush(UiKit.IsDark ? Color.FromRgb(0xF4, 0x7B, 0x7B) : Color.FromRgb(0xC2, 0x3B, 0x3B));
                greenInk.Freeze(); redInk.Freeze();

                var verb = AppI18n.Tr(item.Action == "create" ? "新建" : "修改");
                var pathText = string.IsNullOrWhiteSpace(item.Path) ? AppI18n.Tr("文件变更") : item.Path!;
                var hunks = loadedDetail?.Hunks is { Count: > 0 } fullHunks ? fullHunks : item.Hunks;
                var canExpand = (hunks is { Count: > 0 } || item.HasFull || !string.IsNullOrWhiteSpace(item.ErrorText)) && !item.Sensitive;

                var outer = new StackPanel();
                var topRow = new Grid();
                topRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                topRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                topRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

                var verbLbl = new TextBlock
                {
                    Text = $"✎ {verb} ",
                    FontFamily = UiKit.AppFont,
                    FontSize = 12,
                    FontWeight = FontWeights.SemiBold,
                    Foreground = UiKit.AccentBrush,
                    VerticalAlignment = VerticalAlignment.Center
                };
                Grid.SetColumn(verbLbl, 0);
                topRow.Children.Add(verbLbl);

                var pLbl = UiKit.Mono(pathText, 12.0, false, UiKit.TextBrush);
                pLbl.TextTrimming = TextTrimming.CharacterEllipsis;
                pLbl.TextWrapping = TextWrapping.NoWrap;
                pLbl.VerticalAlignment = VerticalAlignment.Center;
                pLbl.Margin = new Thickness(0, 0, 10, 0);
                Grid.SetColumn(pLbl, 1);
                topRow.Children.Add(pLbl);

                var rightMeta = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
                if (item.Additions > 0)
                    rightMeta.Children.Add(UiKit.Mono($"+{item.Additions}", 11.5, true, greenInk));
                if (item.Deletions > 0)
                {
                    var dTxt = UiKit.Mono($"-{item.Deletions}", 11.5, true, redInk);
                    dTxt.Margin = new Thickness(6, 0, 0, 0);
                    rightMeta.Children.Add(dTxt);
                }
                if (canExpand)
                {
                    rightMeta.Children.Add(new TextBlock
                    {
                        Text = isExpanded ? " ▴" : " ▾",
                        FontSize = 11.5,
                        Foreground = UiKit.MutedBrush,
                        Margin = new Thickness(5, 0, 0, 0)
                    });
                }
                Grid.SetColumn(rightMeta, 2);
                topRow.Children.Add(rightMeta);

                var hdrPad = new Border { Padding = new Thickness(11, 7.5, 11, 7.5), Child = topRow };
                if (canExpand)
                {
                    var btn = UiKit.BareButton(hdrPad, () =>
                    {
                        if (!detail.ExpandedStreamIds.Remove(itemKey))
                        {
                            detail.ExpandedStreamIds.Add(itemKey);
                            if (item.HasFull && !string.IsNullOrEmpty(item.Id))
                                _ = detail.FetchStreamItemDetailAsync(item.Id);
                        }
                        RefreshMountedTaskDetail();
                    });
                    btn.HorizontalContentAlignment = HorizontalAlignment.Stretch;
                    outer.Children.Add(btn);
                }
                else
                {
                    outer.Children.Add(hdrPad);
                }

                if (isExpanded && canExpand)
                {
                    outer.Children.Add(new Border { Height = 1, Background = UiKit.GlassSubtleRimBrush });
                    if (!string.IsNullOrWhiteSpace(item.ErrorText))
                    {
                        var errBox = CreateSelectableStreamText(item.ErrorText!, 12.0, mono: true, fg: UiKit.ErrCoralBrush);
                        errBox.Margin = new Thickness(11, 7, 11, 7);
                        outer.Children.Add(errBox);
                    }
                    else if (hunks is { Count: > 0 })
                    {
                        outer.Children.Add(BuildInlineDiffHunksView(hunks));
                    }
                    else if (loadingDetail)
                    {
                        var loadLbl = UiKit.Body("正在加载完整代码差异…", 12, UiKit.MutedBrush);
                        loadLbl.Margin = new Thickness(11, 7, 11, 7);
                        outer.Children.Add(loadLbl);
                    }
                }

                return new Border
                {
                    Background = UiKit.GlassCardBrush,
                    BorderBrush = UiKit.GlassRimBrush,
                    BorderThickness = new Thickness(1),
                    CornerRadius = new CornerRadius(UiKit.PodRadius),
                    Margin = new Thickness(0, 0, 0, 8),
                    ClipToBounds = true,
                    Child = outer
                };
            }

            case "command_run":
            {
                var cmdTitle = !string.IsNullOrWhiteSpace(item.Description) ? item.Description!.Trim() : (item.Command ?? AppI18n.Tr("执行终端命令"));
                var outText = loadedDetail?.Content ?? item.PreviewOutput ?? "";
                var isFailed = item.Status is "error" or "failed";
                var isRunningCmd = item.Status == "running";

                var col = new StackPanel();
                var topRow = new DockPanel { LastChildFill = true };
                var stText = AppI18n.Tr(isRunningCmd ? "运行中" : isFailed ? "失败" : "完成");
                var stBrush = isRunningCmd ? UiKit.LiveCyanBrush : isFailed ? UiKit.ErrCoralBrush : UiKit.MutedBrush;
                var stLbl = new TextBlock
                {
                    Text = stText,
                    FontFamily = UiKit.AppFont,
                    FontSize = 11.2,
                    FontWeight = isRunningCmd || isFailed ? FontWeights.SemiBold : FontWeights.Normal,
                    Foreground = stBrush,
                    VerticalAlignment = VerticalAlignment.Center,
                    Margin = new Thickness(8, 0, 0, 0)
                };
                DockPanel.SetDock(stLbl, Dock.Right);
                topRow.Children.Add(stLbl);

                topRow.Children.Add(new TextBlock
                {
                    Text = ">_ " + cmdTitle,
                    FontFamily = UiKit.MonoFont,
                    FontSize = 12.0,
                    FontWeight = FontWeights.SemiBold,
                    Foreground = UiKit.TextBrush,
                    TextTrimming = TextTrimming.CharacterEllipsis
                });
                col.Children.Add(topRow);

                if (!string.IsNullOrWhiteSpace(item.Command) && !string.Equals(item.Command.Trim(), cmdTitle, StringComparison.Ordinal))
                {
                    var cmdLine = CreateSelectableStreamText("$ " + item.Command.Trim(), 11.5, mono: true, fg: UiKit.MutedBrush);
                    cmdLine.Margin = new Thickness(0, 4, 0, 0);
                    col.Children.Add(cmdLine);
                }

                if (!string.IsNullOrWhiteSpace(outText))
                {
                    var outScroll = new ScrollViewer
                    {
                        MaxHeight = loadedDetail is not null ? 320 : 165,
                        VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
                        Content = CreateSelectableStreamText(outText.TrimEnd(), 11.4, mono: true)
                    };
                    col.Children.Add(new Border
                    {
                        Background = UiKit.GlassTrackBrush,
                        BorderBrush = UiKit.GlassSubtleRimBrush,
                        BorderThickness = new Thickness(1),
                        CornerRadius = new CornerRadius(6),
                        Padding = new Thickness(9, 6, 9, 6),
                        Margin = new Thickness(0, 6, 0, 0),
                        Child = outScroll
                    });
                }

                if (item.HasFull && loadedDetail is null && !string.IsNullOrEmpty(item.Id))
                {
                    var loadMoreLabel = loadingDetail
                        ? "正在读取完整输出…"
                        : (item.TotalLines > 0 ? $"查看完整输出（共 {item.TotalLines} 行）" : "查看完整输出");
                    var moreBtn = UiKit.LinkButton(loadMoreLabel, () => _ = detail.FetchStreamItemDetailAsync(item.Id), !loadingDetail);
                    moreBtn.Margin = new Thickness(0, 5, 0, 0);
                    col.Children.Add(moreBtn);
                }

                return new Border
                {
                    Background = UiKit.GlassCardBrush,
                    BorderBrush = isFailed ? UiKit.ErrCoralBrush : UiKit.GlassRimBrush,
                    BorderThickness = new Thickness(1),
                    CornerRadius = new CornerRadius(UiKit.PodRadius),
                    Padding = new Thickness(11, 8, 11, 8),
                    Margin = new Thickness(0, 0, 0, 8),
                    Child = col
                };
            }

            case "plan_update":
            {
                var pCol = new StackPanel();
                pCol.Children.Add(new TextBlock
                {
                    Text = AppI18n.Tr($"✓ 执行计划 ({item.CompletedCount}/{Math.Max(item.TotalCount, item.Items?.Count ?? 0)})"),
                    FontFamily = UiKit.AppFont,
                    FontSize = 12.4,
                    FontWeight = FontWeights.SemiBold,
                    Foreground = UiKit.AccentBrush,
                    Margin = new Thickness(0, 0, 0, 5)
                });
                if (item.Items is { Count: > 0 } planEntries)
                {
                    foreach (var pe in planEntries)
                    {
                        var done = pe.Status is "completed" or "done";
                        var active = pe.Status == "in_progress";
                        var mark = done ? "✓ " : active ? "● " : "○ ";
                        var ink = done ? UiKit.OkEmeraldBrush : active ? UiKit.TextBrush : UiKit.MutedBrush;
                        pCol.Children.Add(new TextBlock
                        {
                            Text = mark + pe.Title,
                            FontFamily = UiKit.AppFont,
                            FontSize = 12.2,
                            FontWeight = active ? FontWeights.SemiBold : FontWeights.Normal,
                            Foreground = ink,
                            TextWrapping = TextWrapping.Wrap,
                            Margin = new Thickness(0, 1.5, 0, 1.5)
                        });
                    }
                }
                return new Border
                {
                    Background = UiKit.GlassCardBrush,
                    BorderBrush = UiKit.GlassRimBrush,
                    BorderThickness = new Thickness(1),
                    CornerRadius = new CornerRadius(UiKit.PodRadius),
                    Padding = new Thickness(12, 8.5, 12, 8.5),
                    Margin = new Thickness(0, 0, 0, 8),
                    Child = pCol
                };
            }

            case "error_banner":
            {
                if (string.IsNullOrWhiteSpace(item.Text)) return null;
                return new Border
                {
                    Background = UiKit.GlassCardBrush,
                    BorderBrush = UiKit.ErrCoralBrush,
                    BorderThickness = new Thickness(1),
                    CornerRadius = new CornerRadius(UiKit.PodRadius),
                    Padding = new Thickness(12, 9, 12, 9),
                    Margin = new Thickness(0, 0, 0, 8),
                    Child = CreateSelectableStreamText(item.Text.Trim(), 12.6, fg: UiKit.ErrCoralBrush)
                };
            }

            default:
            {
                var title = !string.IsNullOrWhiteSpace(item.Title) ? item.Title! : (!string.IsNullOrWhiteSpace(item.Category) ? item.Category! : "工具调用");
                var sub = !string.IsNullOrWhiteSpace(item.Subtitle) ? " · " + item.Subtitle : "";
                var outBody = loadedDetail?.Content ?? item.PreviewOutput ?? "";
                var hasBody = !string.IsNullOrWhiteSpace(outBody) || item.HasFull;

                var col = new StackPanel();
                var row = new DockPanel { LastChildFill = true };
                if (hasBody)
                {
                    var ch = new TextBlock { Text = isExpanded ? "▴" : "▾", FontSize = 11.5, Foreground = UiKit.MutedBrush, Margin = new Thickness(8, 0, 0, 0) };
                    DockPanel.SetDock(ch, Dock.Right);
                    row.Children.Add(ch);
                }
                row.Children.Add(new TextBlock
                {
                    Text = "⚙ " + title + sub,
                    FontFamily = UiKit.AppFont,
                    FontSize = 12.0,
                    Foreground = UiKit.MutedBrush,
                    TextTrimming = TextTrimming.CharacterEllipsis
                });

                if (hasBody)
                {
                    var tBtn = UiKit.BareButton(row, () =>
                    {
                        if (!detail.ExpandedStreamIds.Remove(itemKey))
                        {
                            detail.ExpandedStreamIds.Add(itemKey);
                            if (item.HasFull && !string.IsNullOrEmpty(item.Id))
                                _ = detail.FetchStreamItemDetailAsync(item.Id);
                        }
                        RefreshMountedTaskDetail();
                    });
                    tBtn.HorizontalContentAlignment = HorizontalAlignment.Stretch;
                    col.Children.Add(tBtn);
                    if (isExpanded && !string.IsNullOrWhiteSpace(outBody))
                    {
                        var bodyBox = CreateSelectableStreamText(outBody.TrimEnd(), 11.4, mono: true, fg: UiKit.MutedBrush);
                        bodyBox.Margin = new Thickness(0, 6, 0, 0);
                        col.Children.Add(bodyBox);
                    }
                }
                else
                {
                    col.Children.Add(row);
                }

                return new Border
                {
                    Background = UiKit.GlassTrackBrush,
                    BorderBrush = UiKit.GlassSubtleRimBrush,
                    BorderThickness = new Thickness(1),
                    CornerRadius = new CornerRadius(UiKit.PodRadius),
                    Padding = new Thickness(11, 6, 11, 6),
                    Margin = new Thickness(0, 0, 0, 7),
                    Child = col
                };
            }
        }
    }

    private Border BuildFinalResultCard(MonitorTask liveTask, TaskDetailController detail)
    {
        var resStack = new StackPanel();
        var resHeader = new DockPanel { Margin = new Thickness(0, 0, 0, 10) };
        var reloadResBtn = UiKit.IconButton("refresh", "刷新最终结果", async () => await detail.LoadResultAsync(true), enabled: !detail.ResultLoading, boxSize: 26, iconSize: 13.5);
        DockPanel.SetDock(reloadResBtn, Dock.Right);
        resHeader.Children.Add(reloadResBtn);

        var resLeftTitle = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        resLeftTitle.Children.Add(UiKit.Heading("最终结果", 16));
        if (!string.IsNullOrEmpty(detail.Result?.CompletedAt))
        {
            resLeftTitle.Children.Add(new TextBlock
            {
                Text = " · " + UsageFormatting.RelativeTime(detail.Result.CompletedAt),
                FontFamily = UiKit.AppFont,
                FontSize = 12,
                Foreground = UiKit.MutedBrush,
                VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(4, 1, 0, 0)
            });
        }
        resHeader.Children.Add(resLeftTitle);
        resStack.Children.Add(resHeader);

        if (_controller.SyncOutput && detail.Result is { Available: true, Text: { } resultText } resDto)
        {
            resStack.Children.Add(CreateSelectableStreamText(resultText, 13.5));
            if (resDto.Truncated == true)
            {
                var trunc = UiKit.Body("内容较长，完整输出可在「文件与验证」标签页保存 TXT 或在原电脑查看", 12, UiKit.MutedBrush);
                trunc.Margin = new Thickness(0, 8, 0, 0);
                resStack.Children.Add(trunc);
            }
            var actionRow = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 10, 0, 0) };
            Button? copyBtn = null;
            copyBtn = UiKit.SecondaryButton("复制", async () =>
            {
                try { Clipboard.SetText(resultText); } catch { return; }
                if (copyBtn is not null)
                {
                    UiKit.SetButtonState(copyBtn, "已复制", true, primary: false);
                    await Task.Delay(1400);
                    UiKit.SetButtonState(copyBtn, "复制", true, primary: false);
                }
            }, glyph: "copy");
            actionRow.Children.Add(copyBtn);
            resStack.Children.Add(actionRow);
        }
        else
        {
            var reason = !string.IsNullOrEmpty(detail.ResultError)
                ? detail.ResultError
                : (detail.Result?.Reason ?? (detail.ResultLoading ? "正在读取…" : "还没有最终结果"));
            resStack.Children.Add(UiKit.Body(reason, 13, UiKit.MutedBrush));
        }
        return UiKit.Card(resStack, 16, UiKit.CardRadius);
    }

    private Border BuildDeliverablesSectionCard(MonitorTask liveTask, TaskDetailController detail)
    {
        var stack = new StackPanel();
        var head = new DockPanel { Margin = new Thickness(0, 0, 0, 10), LastChildFill = true };
        if (detail.CanSaveTxt)
        {
            var saveTxtBtn = UiKit.SecondaryButton("导出结果 TXT", async () =>
            {
                try
                {
                    var expectedToken = _controller.ActiveToken;
                    var bytes = await detail.DownloadTxtBytesAsync();
                    if (bytes is null || !_controller.Connected || !_controller.SyncOutput || _controller.ActiveToken != expectedToken)
                        return;
                    var sfd = new SaveFileDialog
                    {
                        FileName = MonitorSecurity.SafeFileName(liveTask.Title) + ".txt",
                        Filter = "文本文件 (*.txt)|*.txt"
                    };
                    if (sfd.ShowDialog(this) == true)
                    {
                        if (!_controller.Connected || !_controller.SyncOutput || _controller.ActiveToken != expectedToken)
                        {
                            Dialogs.ShowMessage(this, "保存已中止", "登录或结果同步状态已变更，未写入磁盘。");
                            return;
                        }
                        await MonitorSecurity.WriteBytesAtomicallyNoReparseAsync(sfd.FileName, bytes);
                    }
                }
                catch (Exception ex)
                {
                    Dialogs.ShowMessage(this, "导出失败", string.IsNullOrWhiteSpace(ex.Message) ? "无法写入目标文件，请检查目录权限与磁盘空间。" : ex.Message);
                }
            }, !detail.Downloading, glyph: "download");
            DockPanel.SetDock(saveTxtBtn, Dock.Right);
            head.Children.Add(saveTxtBtn);
        }
        head.Children.Add(UiKit.Heading("配套交付文件", 15.5));
        stack.Children.Add(head);

        if (_controller.SyncOutput && detail.Result?.Files is { Count: > 0 } files)
        {
            var sub = UiKit.Body("所有交付文件均经过端到端 SHA-256 完整性校验下载：", 12, UiKit.MutedBrush);
            sub.Margin = new Thickness(0, 0, 0, 8);
            stack.Children.Add(sub);

            foreach (var file in files)
            {
                var capturedFile = file;
                var fRow = new Grid();
                fRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                fRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

                var fileNameBlock = UiKit.RawBody(file.Name, 13);
                fileNameBlock.VerticalAlignment = VerticalAlignment.Center;
                fileNameBlock.Margin = new Thickness(0, 0, 12, 0);
                Grid.SetColumn(fileNameBlock, 0);
                fRow.Children.Add(fileNameBlock);

                var dlBtn = UiKit.SecondaryButton(
                    file.Ready == false ? "同步中" : $"下载 ({file.Size / 1024.0:0.#} KB)",
                    async () =>
                    {
                        try
                        {
                            var expectedToken = _controller.ActiveToken;
                            var bytes = await detail.DownloadDeliverableAsync(capturedFile);
                            if (bytes is null || !_controller.Connected || !_controller.SyncOutput || _controller.ActiveToken != expectedToken)
                                return;
                            var sfd = new SaveFileDialog { FileName = MonitorSecurity.SafeFileName(capturedFile.Name) };
                            if (sfd.ShowDialog(this) == true)
                            {
                                if (!_controller.Connected || !_controller.SyncOutput || _controller.ActiveToken != expectedToken)
                                {
                                    Dialogs.ShowMessage(this, "保存已中止", "登录或结果同步状态已变更，未写入磁盘。");
                                    return;
                                }
                                await MonitorSecurity.WriteBytesAtomicallyNoReparseAsync(sfd.FileName, bytes);
                            }
                        }
                        catch (Exception ex)
                        {
                            Dialogs.ShowMessage(this, "下载保存失败", string.IsNullOrWhiteSpace(ex.Message) ? "无法写入目标文件，请检查目录权限与磁盘空间。" : ex.Message);
                        }
                    },
                    file.Ready != false && !detail.Downloading,
                    glyph: "download");
                Grid.SetColumn(dlBtn, 1);
                fRow.Children.Add(dlBtn);

                stack.Children.Add(new Border
                {
                    Background = UiKit.GlassTrackBrush,
                    BorderBrush = UiKit.GlassSubtleRimBrush,
                    BorderThickness = new Thickness(1),
                    CornerRadius = new CornerRadius(UiKit.PodRadius),
                    Padding = new Thickness(12, 8, 12, 8),
                    Margin = new Thickness(0, 0, 0, 6),
                    Child = fRow
                });
            }
        }
        else
        {
            stack.Children.Add(UiKit.Body(
                !_controller.SyncOutput
                    ? "开启「电脑 -> 同步设置 -> 结果与文件」后，可在此下载会话生成的交付产物。"
                    : "当前会话暂无配套交付文件（当会话生成报告、构建包或截图附件时会自动列在此处）。",
                12.8, UiKit.MutedBrush));
        }
        return UiKit.Card(stack, 16, UiKit.CardRadius);
    }

    private UIElement BuildTaskEnvironmentMetaContent(MonitorTask liveTask, Computer? computer, bool includeArchiveButton)
    {
        var stack = new StackPanel();

        // Conversation Token + Cache Hit Block
        stack.Children.Add(UiKit.Body("本次对话用量", 11.8, UiKit.MutedBrush));
        if (liveTask.Usage?.TotalTokens is { } totalTokens)
        {
            var hitPct = UsageFormatting.TaskCacheHitPercent(
                liveTask.Usage.Tool ?? liveTask.Tool,
                liveTask.Usage.InputTokens,
                liveTask.Usage.CachedInputTokens,
                liveTask.Usage.CacheWriteTokens);
            var tokText = UsageFormatting.CompactTokens(totalTokens) + " Token";
            var subText = (hitPct.HasValue ? $"缓存命中 {UsageFormatting.Percentage(hitPct)}" : "")
                          + (liveTask.Usage.Coverage == "complete" ? "" : (hitPct.HasValue ? " · 部分记录" : "部分记录"));

            var tokRow = new DockPanel { Margin = new Thickness(0, 3, 0, 10), LastChildFill = true };
            var detailBtn = UiKit.SecondaryButton("明细", () => Dialogs.ShowTaskTokenBreakdown(this, liveTask.Usage));
            if (detailBtn.Content is Border dbd) dbd.Padding = new Thickness(10, 4.5, 10, 4.5);
            DockPanel.SetDock(detailBtn, Dock.Right);
            detailBtn.Margin = new Thickness(8, 0, 0, 0);
            detailBtn.VerticalAlignment = VerticalAlignment.Center;
            tokRow.Children.Add(detailBtn);

            var tokStack = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
            tokStack.Children.Add(UiKit.Heading(tokText, 15.5));
            if (!string.IsNullOrEmpty(subText))
                tokStack.Children.Add(UiKit.Body(subText, 11.5, UiKit.MutedBrush));
            tokRow.Children.Add(tokStack);
            stack.Children.Add(tokRow);
        }
        else
        {
            var emptyTok = UiKit.Body("暂未提供此对话的本地用量记录", 12.5, UiKit.MutedBrush);
            emptyTok.Margin = new Thickness(0, 3, 0, 10);
            stack.Children.Add(emptyTok);
        }

        stack.Children.Add(new Border
        {
            Height = 1,
            Background = UiKit.GlassSubtleRimBrush,
            Margin = new Thickness(0, 2, 0, 10)
        });

        // Environment Facts
        void AddFact(string key, string value, bool mono = false)
        {
            if (string.IsNullOrWhiteSpace(value)) return;
            var row = new StackPanel { Margin = new Thickness(0, 0, 0, 8) };
            row.Children.Add(UiKit.Body(key, 11.5, UiKit.MutedBrush));
            row.Children.Add(new TextBlock
            {
                Text = mono ? value : AppI18n.Tr(value),
                FontFamily = mono ? UiKit.MonoFont : UiKit.AppFont,
                FontSize = 12.5,
                Foreground = UiKit.TextBrush,
                TextWrapping = TextWrapping.Wrap,
                Margin = new Thickness(0, 2, 0, 0)
            });
            stack.Children.Add(row);
        }

        var online = _controller.IsFresh && computer?.Online == true;
        AddFact("所属电脑", $"{liveTask.DeviceName ?? computer?.Name ?? "电脑"} · {(online ? "在线" : "离线")}");
        if (!string.IsNullOrWhiteSpace(liveTask.Project))
            AddFact("项目目录", liveTask.Project!, mono: true);

        var contLabel = MonitorTask.ContinuationTitleFor(liveTask.EffectiveContinuation(_controller.IsFresh, online));
        if (!string.IsNullOrEmpty(contLabel))
            AddFact("接续状态", contLabel);

        var actions = new WrapPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 6, 0, 0) };
        if (!string.IsNullOrEmpty(liveTask.DeviceId))
        {
            var devBtn = UiKit.SecondaryButton("查看电脑", () =>
            {
                _selectedDeviceId = liveTask.DeviceId;
                _page = NavPage.Devices;
                RenderAll(forceShell: true);
            }, glyph: "devices");
            devBtn.Margin = new Thickness(0, 0, 8, 6);
            actions.Children.Add(devBtn);
        }
        if (includeArchiveButton)
        {
            var archBtn = UiKit.SecondaryButton(
                liveTask.Archived ? "取消归档" : "归档任务",
                async () => await _controller.ArchiveTaskAsync(liveTask),
                !_controller.Mutating,
                glyph: liveTask.Archived ? "restore" : "archive");
            archBtn.Margin = new Thickness(0, 0, 0, 6);
            actions.Children.Add(archBtn);
        }
        if (actions.Children.Count > 0)
            stack.Children.Add(actions);

        return stack;
    }

    private Border BuildDiffSummaryCard(DiffSummaryDto diff)
    {
        var files = diff.Files ?? [];
        if (!_diffDefaultInitialized && files.Count > 0)
        {
            _diffDefaultInitialized = true;
            if (files.Count == 1 && !files[0].Binary)
                _expandedDiffFiles.Add(files[0].Path);
        }

        var greenInk = new SolidColorBrush(UiKit.IsDark ? Color.FromRgb(0x5A, 0xD4, 0x8A) : Color.FromRgb(0x1D, 0x7A, 0x46));
        var redInk = new SolidColorBrush(UiKit.IsDark ? Color.FromRgb(0xF4, 0x7B, 0x7B) : Color.FromRgb(0xC2, 0x3B, 0x3B));
        var addBg = new SolidColorBrush(UiKit.IsDark ? Color.FromArgb(0x28, 0x2E, 0x8B, 0x57) : Color.FromArgb(0x1C, 0x2E, 0x8B, 0x57));
        var delBg = new SolidColorBrush(UiKit.IsDark ? Color.FromArgb(0x2A, 0xC9, 0x4A, 0x4A) : Color.FromArgb(0x1A, 0xC9, 0x4A, 0x4A));
        var hunkBg = new SolidColorBrush(UiKit.IsDark ? Color.FromArgb(0x24, 0x50, 0x6B, 0x8D) : Color.FromArgb(0x14, 0x50, 0x6B, 0x8D));
        greenInk.Freeze(); redInk.Freeze(); addBg.Freeze(); delBg.Freeze(); hunkBg.Freeze();

        var root = new StackPanel();
        var header = new DockPanel { Margin = new Thickness(0, 0, 0, string.IsNullOrWhiteSpace(diff.CommitTitle) ? 12 : 6) };

        var rightStats = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(10, 0, 0, 0) };
        var totalFiles = Math.Max(files.Count, diff.TotalFiles);
        rightStats.Children.Add(UiKit.Body($"{totalFiles} 文件", 12, UiKit.MutedBrush));
        if (diff.Additions > 0 || diff.Deletions > 0)
        {
            rightStats.Children.Add(new TextBlock
            {
                Text = $"+{diff.Additions}",
                FontFamily = UiKit.MonoFont,
                FontSize = 12.5,
                FontWeight = FontWeights.Bold,
                Foreground = greenInk,
                VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(8, 0, 0, 0)
            });
            rightStats.Children.Add(new TextBlock
            {
                Text = $"-{diff.Deletions}",
                FontFamily = UiKit.MonoFont,
                FontSize = 12.5,
                FontWeight = FontWeights.Bold,
                Foreground = redInk,
                VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(6, 0, 0, 0)
            });
        }
        DockPanel.SetDock(rightStats, Dock.Right);
        header.Children.Add(rightStats);

        var leftTitle = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        leftTitle.Children.Add(new MonitorIcon("code", UiKit.AccentBrush, 17) { Margin = new Thickness(0, 0, 7, 0) });
        leftTitle.Children.Add(UiKit.Heading("代码变更", 16.5));
        var srcBadge = new Border
        {
            Background = UiKit.SoftBrush,
            CornerRadius = new CornerRadius(5),
            Padding = new Thickness(6, 2, 6, 2),
            Margin = new Thickness(8, 0, 0, 0),
            VerticalAlignment = VerticalAlignment.Center,
            Child = new TextBlock
            {
                Text = AppI18n.Tr(diff.Source == "last_commit" ? "本轮提交" : "未提交"),
                FontFamily = UiKit.AppFont,
                FontSize = 11,
                FontWeight = FontWeights.Medium,
                Foreground = UiKit.MutedBrush
            }
        };
        leftTitle.Children.Add(srcBadge);
        header.Children.Add(leftTitle);
        root.Children.Add(header);

        if (!string.IsNullOrWhiteSpace(diff.CommitTitle))
        {
            var commitBlock = UiKit.Body("提交：" + diff.CommitTitle!.Trim(), 12, UiKit.MutedBrush);
            commitBlock.Margin = new Thickness(0, 0, 0, 10);
            root.Children.Add(commitBlock);
        }

        for (var i = 0; i < files.Count; i++)
        {
            var file = files[i];
            if (string.IsNullOrWhiteSpace(file.Path)) continue;
            var capturedPath = file.Path;
            var hasHunks = !file.Binary && file.Hunks is { Count: > 0 };
            var isOpen = hasHunks && _expandedDiffFiles.Contains(capturedPath);

            var statusChar = string.IsNullOrEmpty(file.Status) ? 'M' : char.ToUpperInvariant(file.Status[0]);
            var badgeText = statusChar switch { 'A' or 'U' or '?' => "A", 'D' => "D", 'R' => "R", _ => "M" };
            var badgeInk = badgeText == "A" ? greenInk : badgeText == "D" ? redInk : UiKit.AccentBrush;

            var rowGrid = new Grid();
            rowGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            rowGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            rowGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            rowGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            var statusPill = new Border
            {
                Background = UiKit.SoftBrush,
                CornerRadius = new CornerRadius(4),
                Padding = new Thickness(5, 1.5, 5, 1.5),
                Margin = new Thickness(0, 0, 8, 0),
                VerticalAlignment = VerticalAlignment.Center,
                Child = new TextBlock
                {
                    Text = badgeText,
                    FontFamily = UiKit.MonoFont,
                    FontSize = 11,
                    FontWeight = FontWeights.Bold,
                    Foreground = badgeInk
                }
            };
            Grid.SetColumn(statusPill, 0);
            rowGrid.Children.Add(statusPill);

            var pathText = new TextBlock
            {
                Text = file.Path,
                ToolTip = file.Path,
                FontFamily = UiKit.MonoFont,
                FontSize = 12.2,
                Foreground = UiKit.TextBrush,
                TextTrimming = TextTrimming.CharacterEllipsis,
                VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(0, 0, 10, 0)
            };
            Grid.SetColumn(pathText, 1);
            rowGrid.Children.Add(pathText);

            var statRow = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            if (file.Binary)
            {
                statRow.Children.Add(UiKit.Body("二进制", 11.2, UiKit.MutedBrush));
            }
            else
            {
                if (file.Additions > 0)
                {
                    statRow.Children.Add(new TextBlock
                    {
                        Text = $"+{file.Additions}",
                        FontFamily = UiKit.MonoFont,
                        FontSize = 11.6,
                        FontWeight = FontWeights.Bold,
                        Foreground = greenInk,
                        Margin = new Thickness(0, 0, 5, 0)
                    });
                }
                if (file.Deletions > 0)
                {
                    statRow.Children.Add(new TextBlock
                    {
                        Text = $"-{file.Deletions}",
                        FontFamily = UiKit.MonoFont,
                        FontSize = 11.6,
                        FontWeight = FontWeights.Bold,
                        Foreground = redInk
                    });
                }
            }
            Grid.SetColumn(statRow, 2);
            rowGrid.Children.Add(statRow);

            if (hasHunks)
            {
                var chev = new MonitorIcon(isOpen ? "chevron-up" : "chevron-down", UiKit.MutedBrush, 15)
                {
                    Margin = new Thickness(6, 0, 0, 0),
                    VerticalAlignment = VerticalAlignment.Center
                };
                Grid.SetColumn(chev, 3);
                rowGrid.Children.Add(chev);
            }

            var fileStack = new StackPanel();
            var headerPad = new Border { Padding = new Thickness(11, 8.5, 11, 8.5), Child = rowGrid };
            if (hasHunks)
            {
                var toggleBtn = UiKit.BareButton(headerPad, () =>
                {
                    if (!_expandedDiffFiles.Add(capturedPath))
                        _expandedDiffFiles.Remove(capturedPath);
                    RefreshMountedTaskDetail();
                });
                toggleBtn.HorizontalContentAlignment = HorizontalAlignment.Stretch;
                fileStack.Children.Add(toggleBtn);
            }
            else
            {
                fileStack.Children.Add(headerPad);
            }

            if (isOpen && file.Hunks is { Count: > 0 } hunks)
            {
                fileStack.Children.Add(new Border { Height = 1, Background = UiKit.GlassSubtleRimBrush });
                var linesPanel = new StackPanel { Margin = new Thickness(0, 3, 0, 4) };
                foreach (var hunk in hunks)
                {
                    if (!string.IsNullOrWhiteSpace(hunk.Header))
                    {
                        linesPanel.Children.Add(new Border
                        {
                            Background = hunkBg,
                            Padding = new Thickness(10, 2.5, 12, 2.5),
                            Child = new TextBlock
                            {
                                Text = hunk.Header.Trim(),
                                FontFamily = UiKit.MonoFont,
                                FontSize = 11.2,
                                Foreground = UiKit.AccentBrush
                            }
                        });
                    }
                    if (hunk.Lines is null) continue;
                    foreach (var line in hunk.Lines)
                    {
                        var num = line.Kind == "del" ? line.OldLine : (line.NewLine ?? line.OldLine);
                        var numStr = num is > 0 ? $"{num.Value,4} " : "     ";
                        var pfx = line.Kind == "add" ? '+' : line.Kind == "del" ? '-' : ' ';
                        var rowBg = line.Kind == "add" ? addBg : line.Kind == "del" ? delBg : Brushes.Transparent;
                        var rowFg = line.Kind == "add" ? greenInk : line.Kind == "del" ? redInk : UiKit.MutedBrush;
                        linesPanel.Children.Add(new Border
                        {
                            Background = rowBg,
                            Padding = new Thickness(8, 1.5, 12, 1.5),
                            Child = new TextBlock
                            {
                                Text = $"{numStr}{pfx} {line.Text}",
                                FontFamily = UiKit.MonoFont,
                                FontSize = 11.6,
                                Foreground = rowFg
                            }
                        });
                    }
                }
                if (file.Truncated)
                {
                    var more = UiKit.Body("   … 其余差异行已折叠", 11.2, UiKit.MutedBrush);
                    more.Margin = new Thickness(8, 4, 8, 2);
                    linesPanel.Children.Add(more);
                }
                var hScroll = new ScrollViewer
                {
                    HorizontalScrollBarVisibility = ScrollBarVisibility.Auto,
                    VerticalScrollBarVisibility = ScrollBarVisibility.Disabled,
                    Content = linesPanel
                };
                fileStack.Children.Add(hScroll);
            }

            root.Children.Add(new Border
            {
                Background = UiKit.GlassTrackBrush,
                BorderBrush = UiKit.GlassSubtleRimBrush,
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(UiKit.PodRadius),
                ClipToBounds = true,
                Margin = new Thickness(0, i == 0 ? 0 : 7, 0, 0),
                SnapsToDevicePixels = true,
                Child = fileStack
            });
        }

        if (diff.Truncated || totalFiles > files.Count)
        {
            var note = UiKit.Body(
                totalFiles > files.Count
                    ? $"已展示前 {files.Count} / {totalFiles} 个文件的精简变更，完整 Diff 请在仓库查看"
                    : "单文件较长部分已折叠，完整变更可在本地仓库查看",
                11.5, UiKit.MutedBrush);
            note.Margin = new Thickness(0, 10, 0, 0);
            root.Children.Add(note);
        }

        return UiKit.Card(root, 20, UiKit.CardRadius);
    }

    private Border BuildAttentionCard(SessionPendingRequestDto req, TaskDetailController detail)
    {
        var stack = new StackPanel();

        var headRow = new DockPanel { Margin = new Thickness(0, 0, 0, 8) };
        var kindLabel = req.Kind == "question" ? "等待回答" : "等待批准";
        headRow.Children.Add(UiKit.TaskIdentityBadge(req.Provider, kindLabel, 15));

        var rightHead = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        var stateChip = new TextBlock
        {
            Text = AppI18n.Tr(SessionControlPolicy.StateLabel(req.State, req.Outcome)),
            FontFamily = UiKit.AppFont,
            FontSize = 11.5,
            FontWeight = FontWeights.Medium,
            Foreground = req.State == "pending" ? UiKit.WarningBrush : UiKit.MutedBrush,
            VerticalAlignment = VerticalAlignment.Center,
            Margin = new Thickness(0, 0, 6, 0)
        };
        rightHead.Children.Add(stateChip);
        var refreshBtn = UiKit.IconButton("refresh", "刷新提问和批准状态", async () => await detail.RefreshControlsAsync(), enabled: !detail.DecisionSending);
        refreshBtn.Width = 26;
        refreshBtn.Height = 26;
        rightHead.Children.Add(refreshBtn);
        DockPanel.SetDock(rightHead, Dock.Right);
        rightHead.HorizontalAlignment = HorizontalAlignment.Right;
        headRow.Children.Add(rightHead);
        stack.Children.Add(headRow);

        detail.SessionDecisionMemos.TryGetValue(req.Id, out var memo);
        var defaultTitle = req.Kind == "question" ? "电脑正在等待你选择选项" : "等待确认操作";
        var displayTitle = string.IsNullOrWhiteSpace(req.Title)
            ? defaultTitle
            : (req.Title == "请求已结束" && !string.IsNullOrWhiteSpace(memo.Title) ? memo.Title : req.Title);
        stack.Children.Add(UiKit.Heading(displayTitle, 16.5));
        if (!string.IsNullOrWhiteSpace(req.Detail))
        {
            var d = UiKit.Body(req.Detail!, 13, UiKit.MutedBrush);
            d.Margin = new Thickness(0, 6, 0, 0);
            stack.Children.Add(d);
        }
        if (!string.IsNullOrWhiteSpace(req.Operation))
        {
            stack.Children.Add(new Border
            {
                Background = UiKit.SoftBrush,
                BorderBrush = UiKit.GlassSubtleRimBrush,
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(UiKit.PodRadius),
                Padding = new Thickness(12, 9, 12, 9),
                Margin = new Thickness(0, 8, 0, 0),
                Child = new TextBlock
                {
                    Text = req.Operation,
                    FontFamily = UiKit.MonoFont,
                    FontSize = 12.5,
                    Foreground = UiKit.TextBrush,
                    TextWrapping = TextWrapping.Wrap
                }
            });
        }

        var sendingThis = detail.DecisionSending && detail.DecisionSendingId == req.Id;
        var hasLocalRecord = detail.Decisions.ContainsKey(req.Id);
        var receiptTrail = SessionControlPolicy.ReceiptTrail(req, sendingThis, hasLocalRecord);

        if (req.State != "pending")
        {
            if (!string.IsNullOrWhiteSpace(memo.Summary))
            {
                var chosenTxt = UiKit.Body(memo.Summary, 13, UiKit.TextBrush);
                chosenTxt.Margin = new Thickness(0, 10, 0, 0);
                stack.Children.Add(chosenTxt);
            }
            var isRejected = (req.State is "acknowledged" or "cancelled") && req.Outcome == "rejected";
            var isAdopted = req.State == "acknowledged" && req.Outcome == "adopted";
            var receiptText = AppI18n.Tr(!string.IsNullOrEmpty(receiptTrail)
                ? receiptTrail
                : SessionControlPolicy.StateLabel(req.State, req.Outcome));
            var receiptBox = new Border
            {
                Background = UiKit.GlassTrackBrush,
                BorderBrush = isRejected ? UiKit.WarningBrush : isAdopted ? UiKit.AccentBrush : UiKit.GlassSubtleRimBrush,
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(UiKit.ControlRadius),
                Padding = new Thickness(12, 8.5, 12, 8.5),
                Margin = new Thickness(0, 10, 0, 0),
                HorizontalAlignment = HorizontalAlignment.Left,
                Child = new TextBlock
                {
                    Text = receiptText,
                    FontFamily = UiKit.AppFont,
                    FontSize = 12.8,
                    FontWeight = FontWeights.SemiBold,
                    Foreground = isRejected ? UiKit.WarningBrush : isAdopted ? UiKit.AccentBrush : UiKit.TextBrush
                }
            };
            stack.Children.Add(receiptBox);
        }
        else if (req.Kind == "question" && req.Questions is { Count: > 0 } questions)
        {
            var fingerprint = SessionControlPolicy.AttentionFingerprint(req);
            if (!_attentionDrafts.TryGetValue(fingerprint, out var draftMap))
            {
                draftMap = new Dictionary<string, (HashSet<string> Choices, string FreeText)>(StringComparer.Ordinal);
                _attentionDrafts[fingerprint] = draftMap;
            }

            var validationBanner = UiKit.Body("", 12.5, UiKit.WarningBrush);
            validationBanner.Margin = new Thickness(0, 10, 0, 0);
            validationBanner.Visibility = Visibility.Collapsed;

            var answerEditors = new List<(string QId, List<ToggleButton> Toggles, TextBox? FreeText)>();
            foreach (var q in questions)
            {
                if (!draftMap.TryGetValue(q.Id, out var qDraft))
                {
                    qDraft = (new HashSet<string>(StringComparer.Ordinal), "");
                    draftMap[q.Id] = qDraft;
                }
                var capturedQId = q.Id;

                var qHeader = new DockPanel { Margin = new Thickness(0, 14, 0, 6) };
                if (q.Options is { Count: > 1 })
                {
                    var modeHint = new TextBlock
                    {
                        Text = AppI18n.Tr(q.Multiple == true ? "可多选" : "单选"),
                        FontFamily = UiKit.AppFont,
                        FontSize = 11.5,
                        Foreground = UiKit.MutedBrush,
                        VerticalAlignment = VerticalAlignment.Center,
                        Margin = new Thickness(8, 0, 0, 0)
                    };
                    DockPanel.SetDock(modeHint, Dock.Right);
                    qHeader.Children.Add(modeHint);
                }
                var qTitle = UiKit.Body(q.Text, 13.5);
                qTitle.FontWeight = FontWeights.SemiBold;
                qHeader.Children.Add(qTitle);
                stack.Children.Add(qHeader);

                var toggles = new List<ToggleButton>();
                TextBox? freeBox = null;
                var syncing = false;
                var groupName = $"q_{req.Id}_{q.Id}";

                if (q.Options is { Count: > 0 })
                {
                    foreach (var opt in q.Options)
                    {
                        var isSavedChecked = qDraft.Choices.Contains(opt.Id) && string.IsNullOrWhiteSpace(qDraft.FreeText);

                        var optContent = new StackPanel { Margin = new Thickness(4, 0, 0, 0) };
                        optContent.Children.Add(new TextBlock
                        {
                            Text = opt.Label,
                            FontFamily = UiKit.AppFont,
                            FontSize = 13.5,
                            FontWeight = FontWeights.Medium,
                            Foreground = UiKit.TextBrush,
                            TextWrapping = TextWrapping.Wrap
                        });
                        if (!string.IsNullOrWhiteSpace(opt.Description))
                        {
                            optContent.Children.Add(new TextBlock
                            {
                                Text = opt.Description,
                                FontFamily = UiKit.AppFont,
                                FontSize = 12,
                                Foreground = UiKit.MutedBrush,
                                TextWrapping = TextWrapping.Wrap,
                                Margin = new Thickness(0, 2, 0, 0)
                            });
                        }

                        ToggleButton tb = q.Multiple == true
                            ? new CheckBox
                            {
                                Content = optContent,
                                Tag = opt.Id,
                                IsChecked = isSavedChecked,
                                Foreground = UiKit.TextBrush,
                                VerticalContentAlignment = VerticalAlignment.Top,
                                HorizontalAlignment = HorizontalAlignment.Stretch
                            }
                            : new RadioButton
                            {
                                Content = optContent,
                                GroupName = groupName,
                                Tag = opt.Id,
                                IsChecked = isSavedChecked,
                                Foreground = UiKit.TextBrush,
                                VerticalContentAlignment = VerticalAlignment.Top,
                                HorizontalAlignment = HorizontalAlignment.Stretch
                            };

                        var optCard = new Border
                        {
                            Background = isSavedChecked ? UiKit.GlassSelectedCardBrush : UiKit.GlassTrackBrush,
                            BorderBrush = isSavedChecked ? UiKit.AccentBrush : UiKit.GlassSubtleRimBrush,
                            BorderThickness = new Thickness(1),
                            CornerRadius = new CornerRadius(UiKit.PodRadius),
                            Padding = new Thickness(11, 8.5, 11, 8.5),
                            Margin = new Thickness(0, 0, 0, 6),
                            Cursor = Cursors.Hand,
                            SnapsToDevicePixels = true,
                            Child = tb
                        };

                        void SyncCardAppearance()
                        {
                            var active = tb.IsChecked == true;
                            optCard.Background = active ? UiKit.GlassSelectedCardBrush : UiKit.GlassTrackBrush;
                            optCard.BorderBrush = active ? UiKit.AccentBrush : UiKit.GlassSubtleRimBrush;
                        }

                        optCard.MouseLeftButtonUp += (_, e) =>
                        {
                            if (!e.Handled)
                            {
                                tb.IsChecked = q.Multiple == true ? !(tb.IsChecked == true) : true;
                                e.Handled = true;
                            }
                        };

                        tb.Checked += (_, _) =>
                        {
                            SyncCardAppearance();
                            if (syncing) return;
                            var entry = draftMap[capturedQId];
                            if (q.Multiple != true) entry.Choices.Clear();
                            entry.Choices.Add((string)tb.Tag);
                            draftMap[capturedQId] = (entry.Choices, "");
                            if (freeBox is not null && !string.IsNullOrEmpty(freeBox.Text))
                            {
                                syncing = true;
                                freeBox.Text = "";
                                syncing = false;
                            }
                            validationBanner.Visibility = Visibility.Collapsed;
                        };
                        tb.Unchecked += (_, _) =>
                        {
                            SyncCardAppearance();
                            if (syncing) return;
                            var entry = draftMap[capturedQId];
                            entry.Choices.Remove((string)tb.Tag);
                            draftMap[capturedQId] = (entry.Choices, entry.FreeText);
                        };

                        toggles.Add(tb);
                        stack.Children.Add(optCard);
                    }
                }

                if (q.AllowsText == true || toggles.Count == 0)
                {
                    var placeholder = toggles.Count > 0 ? "自定义回答（填写后代替上方选项）…" : "输入你的回答…";
                    freeBox = UiKit.StyledTextBox(qDraft.FreeText, placeholder);
                    freeBox.Margin = new Thickness(0, 2, 0, 4);
                    var capturedBox = freeBox;
                    freeBox.TextChanged += (_, _) =>
                    {
                        if (syncing) return;
                        var cur = draftMap[capturedQId];
                        if (!string.IsNullOrWhiteSpace(capturedBox.Text))
                        {
                            syncing = true;
                            foreach (var t in toggles) t.IsChecked = false;
                            cur.Choices.Clear();
                            syncing = false;
                        }
                        draftMap[capturedQId] = (cur.Choices, capturedBox.Text);
                        validationBanner.Visibility = Visibility.Collapsed;
                    };
                    stack.Children.Add(freeBox);
                }

                answerEditors.Add((q.Id, toggles, freeBox));
            }

            stack.Children.Add(validationBanner);

            var submitBtn = UiKit.PrimaryButton("发送回答", async () =>
            {
                var payload = answerEditors.Select(ed =>
                {
                    var selectedChoices = ed.Toggles.Where(c => c.IsChecked == true).Select(c => (string)c.Tag).ToList();
                    var customText = selectedChoices.Count > 0 || string.IsNullOrWhiteSpace(ed.FreeText?.Text)
                        ? null
                        : ed.FreeText!.Text.Trim();
                    return new SessionAnswerPayloadDto
                    {
                        QuestionId = ed.QId,
                        Choices = selectedChoices,
                        Text = customText
                    };
                }).ToList();

                if (!SessionControlPolicy.ValidAnswers(req, payload))
                {
                    validationBanner.Text = "请先为每个问题选择选项，或填写允许的自定义回答";
                    validationBanner.Visibility = Visibility.Visible;
                    return;
                }

                validationBanner.Visibility = Visibility.Collapsed;
                await detail.SubmitDecisionAsync(req, "answer", payload);
            }, !detail.DecisionSending && req.State == "pending", glyph: "check");
            submitBtn.HorizontalAlignment = HorizontalAlignment.Left;
            submitBtn.Margin = new Thickness(0, 12, 0, 0);
            stack.Children.Add(submitBtn);
        }
        else
        {
            var allowHint = UiKit.Body("允许后，电脑可执行当前列出的单次操作；此批准不适用于其他请求。", 12, UiKit.MutedBrush);
            allowHint.Margin = new Thickness(0, 8, 0, 0);
            stack.Children.Add(allowHint);

            var btnRow = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 12, 0, 0) };
            btnRow.Children.Add(UiKit.PrimaryButton("仅允许这一次", async () =>
            {
                var opSummary = string.IsNullOrWhiteSpace(req.Operation)
                    ? "允许后，电脑将继续执行本次请求的操作。此批准不适用于其他请求。"
                    : $"即将允许电脑执行：\n{req.Operation}\n\n此批准仅对当前这一次请求生效。";
                if (!Dialogs.Confirm(this, "确认本次批准？", opSummary, "仅允许这一次"))
                    return;
                await detail.SubmitDecisionAsync(req, "allow_once");
            }, !detail.DecisionSending && req.State == "pending", glyph: "check"));
            var rejectBtn = UiKit.SecondaryButton("拒绝", async () => await detail.SubmitDecisionAsync(req, "deny"), !detail.DecisionSending && req.State == "pending", UiKit.DangerBrush, glyph: "close");
            rejectBtn.Margin = new Thickness(10, 0, 0, 0);
            btnRow.Children.Add(rejectBtn);
            stack.Children.Add(btnRow);
        }

        if (req.State == "pending" && !string.IsNullOrEmpty(receiptTrail))
        {
            var liveReceiptBox = new Border
            {
                Background = UiKit.GlassTrackBrush,
                BorderBrush = UiKit.GlassSubtleRimBrush,
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(9),
                Padding = new Thickness(11, 6.5, 11, 6.5),
                Margin = new Thickness(0, 10, 0, 0),
                HorizontalAlignment = HorizontalAlignment.Left,
                Child = new TextBlock
                {
                    Text = receiptTrail,
                    FontFamily = UiKit.AppFont,
                    FontSize = 12.5,
                    FontWeight = FontWeights.SemiBold,
                    Foreground = UiKit.TextBrush
                }
            };
            stack.Children.Add(liveReceiptBox);
        }

        if (!string.IsNullOrEmpty(detail.ControlsFeedback))
        {
            var fb = UiKit.Body(detail.ControlsFeedback, 12.5, UiKit.MutedBrush);
            fb.Margin = new Thickness(0, 8, 0, 0);
            stack.Children.Add(fb);
        }

        var border = UiKit.Card(stack, 20, UiKit.CardRadius);
        border.BorderBrush = req.State == "pending" ? UiKit.WarningBrush : UiKit.GlassRimBrush;
        return border;
    }

    // ==================== COMPUTERS & DEVICE DETAIL ====================

    private UIElement BuildDevicesContent()
    {
        var plan = _lastMainPlan ?? CurrentMainShellPlan();
        var scroll = new ScrollViewer { VerticalScrollBarVisibility = ScrollBarVisibility.Auto, Padding = new Thickness(28, 24, 28, 30) };
        var savedOffset = _devicesScrollOffset;
        scroll.Loaded += (_, _) =>
        {
            if (savedOffset > 0)
                scroll.ScrollToVerticalOffset(savedOffset);
        };
        scroll.ScrollChanged += (_, _) =>
        {
            if (scroll.IsLoaded)
                _devicesScrollOffset = scroll.VerticalOffset;
        };
        var stack = new StackPanel { MaxWidth = 1180 };
        stack.Children.Add(UiKit.Heading("我的电脑", 24));

        // This Windows PC Card
        var localStack = new StackPanel();
        var localHead = new StackPanel { Orientation = Orientation.Horizontal };
        localHead.Children.Add(new MonitorIcon("devices", UiKit.AccentBrush, 20) { Margin = new Thickness(0, 0, 10, 0) });
        localHead.Children.Add(UiKit.Heading($"这台 Windows 电脑 ({Environment.MachineName})", 18.5));
        localStack.Children.Add(localHead);

        var hubLocal = _controller.BuiltInLocalHubComputer;
        var collectorStatus = _controller.Collector.Status;
        if (collectorStatus is not null)
        {
            var modeName = collectorStatus.Mode switch
            {
                "full" => "结果、文件与回复",
                "results" => "结果与文件",
                _ => "仅任务状态"
            };
            var statusDesc = collectorStatus.Paired
                ? (collectorStatus.Service == "running" ? $"正在同步 · {modeName}" : "已连接 · 同步已暂停")
                : "连接后，手机与其他桌面端也能查看这台电脑上的任务";
            var sub = UiKit.Body(statusDesc, 13.5, UiKit.MutedBrush);
            sub.Margin = new Thickness(0, 8, 0, 14);
            localStack.Children.Add(sub);

            if (collectorStatus.Paired)
            {
                var btns = new StackPanel { Orientation = Orientation.Horizontal };
                btns.Children.Add(UiKit.SecondaryButton(collectorStatus.Service == "running" ? "暂停同步" : "开始同步",
                    async () =>
                    {
                        await _controller.Collector.SetRunningAsync(_controller.Origin, collectorStatus.Service != "running");
                        RenderAll(false);
                    }, !_controller.Collector.Busy));
                var settingsBtn = UiKit.SecondaryButton("同步设置", () =>
                {
                    Dialogs.ShowCollectorSettings(this, _controller);
                    RenderAll(false);
                }, glyph: "settings");
                settingsBtn.Margin = new Thickness(10, 0, 0, 0);
                btns.Children.Add(settingsBtn);
                localStack.Children.Add(btns);
            }
            else
            {
                localStack.Children.Add(UiKit.PrimaryButton("一键连接这台电脑", async () =>
                {
                    var code = await _controller.CreatePairingCodeAsync();
                    if (code is not null)
                    {
                        await _controller.Collector.PairAsync(_controller.Origin, code.Code);
                        await _controller.RefreshWorkbenchAsync();
                        RenderAll(false);
                    }
                }, !_controller.Collector.Busy && !_controller.Mutating, glyph: "link"));
            }
        }
        else if (hubLocal is not null && string.Equals(hubLocal.Name, Environment.MachineName, StringComparison.OrdinalIgnoreCase))
        {
            var sub = UiKit.Body("本机正在直接运行个人同步服务 Hub，任务状态、官方额度与本地 Token 已自动实时汇总。", 13.5, UiKit.GreenBrush);
            sub.Margin = new Thickness(0, 8, 0, 14);
            localStack.Children.Add(sub);
            var syncBtn = UiKit.SecondaryButton(
                _controller.SyncOutput ? "账号结果同步：已开启" : "开启账号结果同步",
                async () =>
                {
                    if (!_controller.SyncOutput && !Dialogs.Confirm(this, "开启账号结果同步？", "开启后，可在所有已登录设备查看最终结果和下载配套文件。", "开启"))
                        return;
                    await _controller.SetResultSyncAsync(!_controller.SyncOutput);
                }, !_controller.Mutating, glyph: "settings");
            syncBtn.HorizontalAlignment = HorizontalAlignment.Left;
            localStack.Children.Add(syncBtn);
        }
        else
        {
            var sub = UiKit.Body("本机独立采集器尚未安装。如需在其他服务器下采集本机任务，可运行 windows/scripts/collector_service.py install。", 13, UiKit.MutedBrush);
            sub.Margin = new Thickness(0, 8, 0, 0);
            localStack.Children.Add(sub);
        }

        if (!string.IsNullOrEmpty(_controller.Collector.Message))
        {
            var msg = UiKit.Body(_controller.Collector.Message, 12.5, UiKit.MutedBrush);
            msg.Margin = new Thickness(0, 8, 0, 0);
            localStack.Children.Add(msg);
        }

        var localCard = UiKit.Card(localStack, 22);
        localCard.Margin = new Thickness(0, 18, 0, 20);
        stack.Children.Add(localCard);

        // Connected computers list (adaptive 1 / 2 column Bento grid)
        var devCards = new List<FrameworkElement>();
        foreach (var dev in _controller.Devices)
        {
            var captured = dev;
            var row = new DockPanel();
            row.Children.Add(new MonitorIcon("devices", UiKit.MutedBrush, 24) { Margin = new Thickness(0, 0, 14, 0), VerticalAlignment = VerticalAlignment.Center });
            var chevron = new MonitorIcon("chevron", UiKit.MutedBrush, 16) { VerticalAlignment = VerticalAlignment.Center };
            DockPanel.SetDock(chevron, Dock.Right);
            row.Children.Add(chevron);

            var info = new StackPanel();
            info.Children.Add(UiKit.RawHeading(dev.Name + (dev.Local ? " · " + AppI18n.Tr("这台电脑") : ""), 16));
            var online = _controller.IsFresh && dev.Online;
            var availableTools = dev.Sources?.Where(s => s.Available).Select(s => MonitorTask.BrandFor(s.Tool)).ToList() ?? [];
            var srcLabel = availableTools.Count > 0 ? $" · 来源：{string.Join("、", availableTools)}" : "";
            var status = UiKit.Body($"{dev.Platform} · {(online ? "在线" : "离线")}{srcLabel}", 13, online ? UiKit.GreenBrush : UiKit.MutedBrush);
            status.Margin = new Thickness(0, 4, 0, 0);
            info.Children.Add(status);
            row.Children.Add(info);

            var card = UiKit.Card(row, 18, UiKit.CardRadius);
            var btn = UiKit.BareButton(card, () =>
            {
                _selectedDeviceId = captured.Id;
                RenderAll(false);
            });
            btn.HorizontalContentAlignment = HorizontalAlignment.Stretch;
            btn.MouseEnter += (_, _) => card.Background = UiKit.GlassCardHoverBrush;
            btn.MouseLeave += (_, _) => card.Background = UiKit.GlassCardBrush;
            devCards.Add(btn);
        }
        if (devCards.Count > 0)
        {
            var devCols = devCards.Count == 1 ? 1 : Math.Min(plan.DevicesColumns, devCards.Count);
            var devGrid = BuildResponsiveCardGrid(devCards, devCols, gap: 12.0);
            devGrid.Margin = new Thickness(0, 0, 0, 12);
            stack.Children.Add(devGrid);
        }

        var addBtn = UiKit.SecondaryButton("添加其他电脑", () => Dialogs.ShowAddComputerDialog(this, _controller), glyph: "plus");
        addBtn.HorizontalAlignment = HorizontalAlignment.Left;
        addBtn.Margin = new Thickness(0, 8, 0, 0);
        stack.Children.Add(addBtn);

        scroll.Content = stack;
        return scroll;
    }

    private UIElement BuildDeviceDetailContent(string deviceId)
    {
        var scroll = new ScrollViewer { VerticalScrollBarVisibility = ScrollBarVisibility.Auto, Padding = new Thickness(28, 22, 28, 30) };
        var stack = new StackPanel { MaxWidth = 820 };

        var backBtn = UiKit.SecondaryButton("返回我的电脑", () =>
        {
            _selectedDeviceId = null;
            RenderAll(false);
        }, glyph: "back");
        backBtn.HorizontalAlignment = HorizontalAlignment.Left;
        backBtn.Margin = new Thickness(0, 0, 0, 16);
        stack.Children.Add(backBtn);

        var computer = _controller.Devices.FirstOrDefault(d => d.Id == deviceId);
        if (computer is null)
        {
            stack.Children.Add(UiKit.Card(UiKit.Body("未找到这台电脑或已断开连接。", 14, UiKit.MutedBrush), 22));
            scroll.Content = stack;
            return scroll;
        }

        var headStack = new StackPanel();
        var topRow = new DockPanel();
        topRow.Children.Add(UiKit.RawHeading(computer.Name, 23));
        var topRightBtns = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right, VerticalAlignment = VerticalAlignment.Center };
        if (_controller.IsFresh && computer.Online)
        {
            var startDevTaskBtn = UiKit.PrimaryButton("新建任务", () => OpenNewTaskFlow(computer.Id));
            if (!computer.Local)
                startDevTaskBtn.Margin = new Thickness(0, 0, 8, 0);
            topRightBtns.Children.Add(startDevTaskBtn);
        }
        if (!computer.Local)
        {
            var rmBtn = UiKit.SecondaryButton("移除电脑", async () =>
            {
                if (!Dialogs.Confirm(this, $"移除「{computer.Name}」？", "移除后，这台电脑需要重新配对才能同步；电脑上正在运行的任务不受影响。", "移除", danger: true))
                    return;
                if (await _controller.RemoveComputerAsync(computer.Id))
                {
                    _selectedDeviceId = null;
                    RenderAll(false);
                }
            }, !_controller.Mutating, UiKit.DangerBrush, "close");
            topRightBtns.Children.Add(rmBtn);
        }
        if (topRightBtns.Children.Count > 0)
        {
            DockPanel.SetDock(topRightBtns, Dock.Right);
            topRow.Children.Add(topRightBtns);
        }
        headStack.Children.Add(topRow);

        var online = _controller.IsFresh && computer.Online;
        var sub = UiKit.Body($"{computer.Platform} · {(online ? "在线" : "离线")} · 最近同步：{UsageFormatting.RelativeTime(computer.LastSeen)}", 13, online ? UiKit.GreenBrush : UiKit.MutedBrush);
        sub.Margin = new Thickness(0, 6, 0, 12);
        headStack.Children.Add(sub);

        if (computer.Sources is { Count: > 0 } sources)
        {
            foreach (var src in sources)
            {
                var line = UiKit.Body($"{MonitorTask.BrandFor(src.Tool)}：{(string.IsNullOrWhiteSpace(src.Detail) ? (src.Available ? "可读取任务记录" : "未发现本地会话") : src.Detail)}", 12.5, UiKit.MutedBrush);
                line.Margin = new Thickness(0, 2, 0, 2);
                headStack.Children.Add(line);
            }
        }

        var infoCard = UiKit.Card(headStack, 22);
        infoCard.Margin = new Thickness(0, 0, 0, 20);
        stack.Children.Add(infoCard);

        var devPreviewCard = BuildDevPreviewCard(null, computer);
        if (devPreviewCard is not null)
        {
            devPreviewCard.Margin = new Thickness(0, 0, 0, 20);
            stack.Children.Add(devPreviewCard);
        }

        var devTasks = _controller.Tasks.Where(t => t.DeviceId == computer.Id && !t.Archived).ToList();
        var taskHead = UiKit.Heading($"这台电脑上的任务 ({devTasks.Count})", 18);
        taskHead.Margin = new Thickness(0, 0, 0, 12);
        stack.Children.Add(taskHead);

        if (devTasks.Count == 0)
        {
            stack.Children.Add(UiKit.Card(UiKit.Body("暂无未归档的任务记录。", 13.5, UiKit.MutedBrush), 18));
        }
        else
        {
            foreach (var task in devTasks)
            {
                var captured = task;
                var col = new StackPanel();
                col.Children.Add(UiKit.TaskIdentityBadge(task.Tool, null, 15));
                var t = UiKit.RawHeading(task.Title, 14.5);
                t.Margin = new Thickness(0, 6, 0, 6);
                col.Children.Add(t);
                col.Children.Add(BuildStatusDotRow(task));

                var card = UiKit.Card(col, 16, UiKit.CardRadius);
                var btn = UiKit.BareButton(card, () =>
                {
                    _selectedTaskId = captured.Id;
                    _selectedDeviceId = null;
                    _page = NavPage.Tasks;
                    RenderAll(forceShell: true);
                });
                btn.Margin = new Thickness(0, 0, 0, 9);
                stack.Children.Add(btn);
            }
        }

        scroll.Content = stack;
        return scroll;
    }

    // ==================== USAGE PAGE (Balanced 3-Lane / Masonry Dashboard) ====================

    private static FrameworkElement BuildUsageCardLayout(IReadOnlyList<(FrameworkElement Card, int Weight)> items, int columns, double gap = 14.0)
    {
        if (items.Count == 0) return new Border();
        foreach (var (card, _) in items)
        {
            if (card.Parent is Panel priorPanel)
                priorPanel.Children.Remove(card);
        }

        var cols = Math.Max(1, Math.Min(columns, items.Count));
        if (cols == 1)
        {
            var stack = new StackPanel();
            for (var i = 0; i < items.Count; i++)
            {
                items[i].Card.Margin = new Thickness(0, 0, 0, i < items.Count - 1 ? gap : 0);
                stack.Children.Add(items[i].Card);
            }
            return stack;
        }

        // 2-column mode with 3+ unequal cards: balanced vertical masonry eliminates dead grid holes
        if (cols == 2 && items.Count > 2)
        {
            var masonry = new Grid();
            masonry.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            masonry.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(gap) });
            masonry.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

            var colStacks = new[] { new StackPanel(), new StackPanel() };
            var colWeights = new[] { 0, 0 };
            foreach (var (card, weight) in items)
            {
                var target = colWeights[0] <= colWeights[1] ? 0 : 1;
                if (colStacks[target].Children.Count > 0)
                    card.Margin = new Thickness(0, gap, 0, 0);
                else
                    card.Margin = new Thickness(0);
                colStacks[target].Children.Add(card);
                colWeights[target] += Math.Max(1, weight);
            }
            Grid.SetColumn(colStacks[0], 0);
            Grid.SetColumn(colStacks[1], 2);
            masonry.Children.Add(colStacks[0]);
            masonry.Children.Add(colStacks[1]);
            return masonry;
        }

        // Single-row 2 or 3 equal-width, equal-height stretched columns
        var grid = new Grid();
        for (var c = 0; c < cols; c++)
        {
            grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            if (c < cols - 1)
                grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(gap) });
        }

        var rows = (int)Math.Ceiling(items.Count / (double)cols);
        for (var r = 0; r < rows; r++)
            grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });

        for (var idx = 0; idx < items.Count; idx++)
        {
            var r = idx / cols;
            var c = idx % cols;
            var el = items[idx].Card;
            el.VerticalAlignment = VerticalAlignment.Stretch;
            el.Margin = new Thickness(0, 0, 0, r < rows - 1 ? gap : 0);
            Grid.SetRow(el, r);
            Grid.SetColumn(el, c * 2);
            grid.Children.Add(el);
        }
        return grid;
    }

    private UIElement BuildUsageContent()
    {
        var plan = _lastMainPlan ?? CurrentMainShellPlan();
        var scroll = new ScrollViewer { VerticalScrollBarVisibility = ScrollBarVisibility.Auto, Padding = new Thickness(24, 18, 24, 28) };
        var savedOffset = _usageScrollOffset;
        scroll.Loaded += (_, _) =>
        {
            if (savedOffset > 0)
                scroll.ScrollToVerticalOffset(savedOffset);
        };
        scroll.ScrollChanged += (_, _) =>
        {
            if (scroll.IsLoaded)
                _usageScrollOffset = scroll.VerticalOffset;
        };

        var stack = new StackPanel { MaxWidth = 1420 };

        var topBar = new DockPanel { Margin = new Thickness(2, 0, 2, 14) };
        topBar.Children.Add(UiKit.Heading("用量与折算", 22));

        var topActions = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right, VerticalAlignment = VerticalAlignment.Center };
        topActions.Children.Add(UiKit.SecondaryButton("额度提醒", () => Dialogs.ShowAlertSettings(this, _controller, OnQuotaAlertTriggered), glyph: "bell"));
        var refBtn = UiKit.SecondaryButton(_controller.UsageRefreshing ? "刷新中…" : "刷新", async () => await _controller.RefreshUsageAsync(), !_controller.UsageRefreshing, glyph: "refresh");
        refBtn.Margin = new Thickness(8, 0, 0, 0);
        topActions.Children.Add(refBtn);
        DockPanel.SetDock(topActions, Dock.Right);
        topBar.Children.Add(topActions);
        stack.Children.Add(topBar);

        if (!string.IsNullOrEmpty(_controller.UsageError))
        {
            var errBanner = UiKit.Body(_controller.UsageError, 12.5, UiKit.WarningBrush);
            errBanner.Margin = new Thickness(2, 0, 0, 12);
            stack.Children.Add(errBanner);
        }

        var now = DateTimeOffset.UtcNow;
        var providers = _controller.Usage?.Providers ?? [];
        var checks = _controller.Usage?.QuotaChecks ?? [];
        var tokenAnalytics = _controller.Usage?.TokenAnalytics;

        var displayedTools = new List<string> { "codex", "claude" };
        if (providers.Any(p => p.Tool == "antigravity")) displayedTools.Add("antigravity");

        var officialTools = displayedTools.Where(tool =>
        {
            var p = providers.FirstOrDefault(x => x.Tool == tool);
            var hasVisible = UsageFormatting.VisibleSources(p, now).Count > 0;
            var hasCheck = checks.Any(c => c.Tool == tool);
            var hasHistory = p?.TodayTokens is not null || p?.History?.Days?.Any(d => d.Tokens is not null) == true;
            return hasVisible || hasCheck || (hasHistory && tool is "claude" or "antigravity");
        }).ToList();

        // Top Two-Half Split Hero Switcher: [Left Half: 官方额度] | [Right Half: Token 统计]
        var lowestQ = FindLowestQuota(now);
        var activeQuotaToolsCount = providers.Count(p => UsageFormatting.VisibleSources(p, now).Count > 0);
        var quotaHeadline = lowestQ is { } lq && lq.Quota.Remaining is { } lqRem
            ? $"{MonitorTask.BrandFor(lq.Tool)} 最低余 {UsageFormatting.Percentage(lqRem)}"
            : (activeQuotaToolsCount > 0 ? $"{activeQuotaToolsCount} 个工具在线监控" : "等待同步额度");
        var quotaSubline = activeQuotaToolsCount > 0
            ? $"共监控 {activeQuotaToolsCount} 个工具官方窗口"
            : "各工具登录账号独立读取，不以 Token 混合估算";

        var summaryBucket = _tokenAnalyticsWindow == "today"
            ? (tokenAnalytics?.Today ?? tokenAnalytics?.Week)
            : (tokenAnalytics?.Week ?? tokenAnalytics?.Today);
        var windowName = _tokenAnalyticsWindow == "today" ? "今日" : $"近 {tokenAnalytics?.WindowDays ?? 7} 天";
        var fallbackTodaySum = providers.Sum(p => p.TodayTokens ?? 0);
        var tokenHeadline = summaryBucket is not null
            ? $"{windowName} {UsageFormatting.CompactTokens(summaryBucket.TotalTokens)} Token"
            : $"今日 {UsageFormatting.CompactTokens(fallbackTodaySum)} Token";
        var tokenSubline = summaryBucket is not null
            ? $"等值 API ≈ {UsageFormatting.Usd(summaryBucket.EstimatedUsd)} · 缓存命中 {UsageFormatting.Percentage(summaryBucket.CacheHitPercent)}"
            : "切换查看等值 API 价格换算、缓存命中率与 90 天趋势";

        var topSplitGrid = new Grid { Margin = new Thickness(0, 0, 0, 18) };
        topSplitGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        topSplitGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(12) });
        topSplitGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        topSplitGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(12) });
        topSplitGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

        Button BuildHalfSwitcherCard(string tabKey, string eyebrow, string headline, string subline, SolidColorBrush accentBrush)
        {
            var selected = _usageTopTab == tabKey;
            var col = new StackPanel();
            var eyeRow = new DockPanel { Margin = new Thickness(0, 0, 0, 5), LastChildFill = true };
            var stateTag = new Border
            {
                Background = selected ? UiKit.TintPillFill(accentBrush, 0x32, 0x1E) : UiKit.GlassTrackBrush,
                CornerRadius = new CornerRadius(5),
                Padding = new Thickness(7, 2, 7, 2),
                Child = new TextBlock
                {
                    Text = AppI18n.Tr(selected ? "当前视图" : "点击切换"),
                    FontFamily = UiKit.AppFont,
                    FontSize = 10.8,
                    FontWeight = selected ? FontWeights.SemiBold : FontWeights.Normal,
                    Foreground = selected ? accentBrush : UiKit.MutedBrush
                }
            };
            DockPanel.SetDock(stateTag, Dock.Right);
            eyeRow.Children.Add(stateTag);

            var eyeLeft = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            eyeLeft.Children.Add(new Border
            {
                Width = 7,
                Height = 7,
                CornerRadius = new CornerRadius(3.5),
                Background = selected ? accentBrush : UiKit.MutedBrush,
                VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(0, 0, 6, 0)
            });
            eyeLeft.Children.Add(new TextBlock
            {
                Text = AppI18n.Tr(eyebrow),
                FontFamily = UiKit.AppFont,
                FontSize = 12.8,
                FontWeight = FontWeights.SemiBold,
                Foreground = selected ? accentBrush : UiKit.TextBrush
            });
            eyeRow.Children.Add(eyeLeft);
            col.Children.Add(eyeRow);

            var hTxt = UiKit.Heading(headline, 18.5);
            hTxt.TextTrimming = TextTrimming.CharacterEllipsis;
            hTxt.Margin = new Thickness(0, 1, 0, 4);
            col.Children.Add(hTxt);

            var sTxt = UiKit.Body(subline, 12.0, UiKit.MutedBrush);
            sTxt.TextTrimming = TextTrimming.CharacterEllipsis;
            sTxt.TextWrapping = TextWrapping.NoWrap;
            col.Children.Add(sTxt);

            var card = UiKit.SpecularCard(
                col,
                new Thickness(16, 13, 16, 13),
                UiKit.CardRadius,
                rail: selected ? accentBrush : null,
                activeGlow: false,
                selected: selected);
            var btn = UiKit.BareButton(card, () =>
            {
                if (_usageTopTab == tabKey) return;
                _usageTopTab = tabKey;
                _usageScrollOffset = 0;
                _lastUsageSignature = "";
                if (_pageBodyHost is not null)
                    _pageBodyHost.Content = BuildUsageContent();
            });
            btn.HorizontalContentAlignment = HorizontalAlignment.Stretch;
            if (!selected)
            {
                btn.MouseEnter += (_, _) => { card.Background = UiKit.GlassCardHoverBrush; card.BorderBrush = accentBrush; };
                btn.MouseLeave += (_, _) => { card.Background = UiKit.GlassCardBrush; card.BorderBrush = UiKit.GlassRimBrush; };
            }
            return btn;
        }

        var leftHalfBtn = BuildHalfSwitcherCard("quota", "官方额度", quotaHeadline, quotaSubline, UiKit.AccentBrush);
        Grid.SetColumn(leftHalfBtn, 0);
        topSplitGrid.Children.Add(leftHalfBtn);

        var rightHalfBtn = BuildHalfSwitcherCard("tokens", "Token 统计", tokenHeadline, tokenSubline, UiKit.OkEmeraldBrush);
        Grid.SetColumn(rightHalfBtn, 2);
        topSplitGrid.Children.Add(rightHalfBtn);

        var trendTodaySum = providers.Sum(p => p.TodayTokens ?? 0);
        var trendHeadline = trendTodaySum > 0
            ? $"今日 {UsageFormatting.CompactTokens(trendTodaySum)} Token"
            : "90 天趋势";
        var trendSubline = "按周查看每日 Token 与模型构成";
        var trendsBtn = BuildHalfSwitcherCard("trends", "每日趋势", trendHeadline, trendSubline, UiKit.LiveCyanBrush);
        Grid.SetColumn(trendsBtn, 4);
        topSplitGrid.Children.Add(trendsBtn);

        stack.Children.Add(topSplitGrid);

        if (_usageTopTab == "quota")
        {
            if (officialTools.Count > 0)
            {
                var qCards = new List<(FrameworkElement Card, int Weight)>();
                foreach (var tool in officialTools)
                {
                    var p = providers.FirstOrDefault(x => x.Tool == tool);
                    var (card, rowWeight) = BuildOfficialQuotaCard(tool, p, checks, now);
                    qCards.Add((card, rowWeight));
                }
                var qCols = qCards.Count == 1
                    ? (plan.UsageColumns >= 2 ? 2 : 1)
                    : Math.Min(plan.UsageColumns, qCards.Count);
                var qGrid = BuildUsageCardLayout(qCards, qCols, gap: 14.0);
                stack.Children.Add(qGrid);
            }
            else
            {
                stack.Children.Add(UiKit.Card(
                    UiKit.Body("暂未读取到官方额度窗口。请确认已连接电脑在线并已登录 Codex / Claude Code / Antigravity。", 13, UiKit.MutedBrush),
                    20, UiKit.CardRadius));
            }
        }
        else if (_usageTopTab == "tokens")
        {
            // View 2: Token Analytics + Equivalent API Pricing + Cache Hit Rate + Project Attribution
            if (tokenAnalytics is not null)
            {
                var analyticsCard = BuildTokenAnalyticsOverviewCard(tokenAnalytics, plan.UsageColumns >= 3 ? 4 : 2);
                analyticsCard.Margin = new Thickness(0, 0, 0, 18);
                stack.Children.Add(analyticsCard);
            }

            if (_controller.Usage?.ProjectAttribution?.Projects is { Count: > 0 } projItems)
            {
                var pHead = new DockPanel { Margin = new Thickness(2, 0, 2, 9) };
                var pSub = UiKit.Body(
                    $"近 {_controller.Usage.ProjectAttribution.WindowDays} 天已归因 {UsageFormatting.CompactTokens(_controller.Usage.ProjectAttribution.AttributedWeekTokens)} Token",
                    12, UiKit.MutedBrush);
                DockPanel.SetDock(pSub, Dock.Right);
                pSub.VerticalAlignment = VerticalAlignment.Center;
                pHead.Children.Add(pSub);
                pHead.Children.Add(UiKit.Heading("项目消耗归因", 16));
                stack.Children.Add(pHead);

                var pCard = BuildProjectAttributionCard(projItems);
                pCard.Margin = new Thickness(0, 0, 0, 18);
                stack.Children.Add(pCard);
            }
        }
        else
        {
            var lHead = new DockPanel { Margin = new Thickness(2, 0, 2, 9) };
            var lSub = UiKit.Body("北京时间周一至周日 · 最近 90 天去重统计与模型构成", 12, UiKit.MutedBrush);
            DockPanel.SetDock(lSub, Dock.Right);
            lSub.VerticalAlignment = VerticalAlignment.Center;
            lHead.Children.Add(lSub);
            lHead.Children.Add(UiKit.Heading("每日趋势与模型构成", 16));
            stack.Children.Add(lHead);

            var lCards = new List<(FrameworkElement Card, int Weight)>();
            foreach (var tool in displayedTools)
            {
                var p = providers.FirstOrDefault(x => x.Tool == tool);
                var card = BuildLocalTokenProviderCard(tool, p, _controller.Usage?.Day);
                var modelCount = p?.History?.Days?.LastOrDefault()?.Models?.Count ?? 0;
                lCards.Add((card, 3 + Math.Min(3, modelCount)));
            }
            var lCols = lCards.Count == 1
                ? (plan.UsageColumns >= 2 ? 2 : 1)
                : Math.Min(plan.UsageColumns, lCards.Count);
            stack.Children.Add(BuildUsageCardLayout(lCards, lCols, gap: 14.0));
        }

        scroll.Content = stack;
        return scroll;
    }

    private Border BuildTokenAnalyticsOverviewCard(TokenAnalyticsDto analytics, int tileColumns)
    {
        var isToday = _tokenAnalyticsWindow == "today";
        var bucket = (isToday ? analytics.Today : analytics.Week) ?? new TokenAnalyticsBucketDto();
        var windowDays = Math.Max(1, analytics.WindowDays);

        var root = new StackPanel();
        var head = new Grid { Margin = new Thickness(0, 0, 0, 12) };
        head.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        head.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

        var headTitle = UiKit.Heading("Token 总览与等值 API 价格换算", 16);
        headTitle.VerticalAlignment = VerticalAlignment.Center;
        Grid.SetColumn(headTitle, 0);
        head.Children.Add(headTitle);

        var winTabs = UiKit.SegmentedControl(
            new (string, bool, Action)[]
            {
                ($"近 {windowDays} 天", !isToday, () =>
                {
                    if (_tokenAnalyticsWindow == "week") return;
                    _tokenAnalyticsWindow = "week";
                    _lastUsageSignature = "";
                    if (_pageBodyHost is not null) _pageBodyHost.Content = BuildUsageContent();
                }),
                ("今日", isToday, () =>
                {
                    if (_tokenAnalyticsWindow == "today") return;
                    _tokenAnalyticsWindow = "today";
                    _lastUsageSignature = "";
                    if (_pageBodyHost is not null) _pageBodyHost.Content = BuildUsageContent();
                })
            },
            equalColumns: false,
            compact: true);
        winTabs.VerticalAlignment = VerticalAlignment.Center;
        winTabs.HorizontalAlignment = HorizontalAlignment.Right;
        winTabs.MinWidth = 136;
        Grid.SetColumn(winTabs, 1);
        head.Children.Add(winTabs);
        root.Children.Add(head);

        Border BuildMetricPod(string title, string heroValue, Brush heroBrush, string subText, double? barPercent = null)
        {
            var col = new StackPanel();
            col.Children.Add(UiKit.Body(title, 11.8, UiKit.MutedBrush));
            var valTxt = new TextBlock
            {
                Text = AppI18n.Tr(heroValue),
                FontFamily = UiKit.MonoFont,
                FontSize = 20,
                FontWeight = FontWeights.SemiBold,
                Foreground = heroBrush,
                TextTrimming = TextTrimming.CharacterEllipsis,
                Margin = new Thickness(0, 4, 0, 4)
            };
            col.Children.Add(valTxt);
            if (barPercent.HasValue)
            {
                var bar = UiKit.SmoothQuotaBar(Math.Clamp(barPercent.Value, 0.0, 100.0), UiKit.AccentBrush, height: 5.0);
                bar.Margin = new Thickness(0, 1, 0, 5);
                col.Children.Add(bar);
            }
            var sub = UiKit.Body(subText, 11.4, UiKit.MutedBrush);
            sub.TextTrimming = TextTrimming.CharacterEllipsis;
            sub.TextWrapping = TextWrapping.NoWrap;
            col.Children.Add(sub);

            return new Border
            {
                Background = UiKit.GlassTrackBrush,
                BorderBrush = UiKit.GlassSubtleRimBrush,
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(UiKit.PodRadius),
                Padding = new Thickness(13, 10, 13, 10),
                SnapsToDevicePixels = true,
                Child = col
            };
        }

        var tiles = new List<FrameworkElement>
        {
            BuildMetricPod(
                "总 Token 消耗",
                UsageFormatting.CompactTokens(bucket.TotalTokens),
                UiKit.TextBrush,
                $"输入 {UsageFormatting.CompactTokens(bucket.TotalInputTokens)} · 输出 {UsageFormatting.CompactTokens(bucket.OutputTokens)}"),
            BuildMetricPod(
                "等值 API 价格",
                "≈ " + UsageFormatting.Usd(bucket.EstimatedUsd),
                UiKit.OkEmeraldBrush,
                $"无缓存原价 ≈ {UsageFormatting.Usd(bucket.UncachedUsd)}"),
            BuildMetricPod(
                "缓存命中率",
                UsageFormatting.Percentage(bucket.CacheHitPercent),
                UiKit.AccentBrush,
                $"缓存读取 {UsageFormatting.CompactTokens(bucket.CachedInputTokens)}",
                barPercent: bucket.CacheHitPercent ?? 0.0),
            BuildMetricPod(
                "缓存节省 API 费",
                "省 " + UsageFormatting.Usd(bucket.CacheSavedUsd),
                bucket.CacheSavedUsd >= 0.01 ? UiKit.OkEmeraldBrush : UiKit.TextBrush,
                bucket.CacheWriteTokens > 0
                    ? $"缓存写入 {UsageFormatting.CompactTokens(bucket.CacheWriteTokens)}"
                    : "高频复用上下文显著摊薄成本")
        };
        root.Children.Add(BuildResponsiveCardGrid(tiles, tileColumns, gap: 10.0));

        if (analytics.ByTool is { Count: > 0 } byTools)
        {
            var activeTools = byTools
                .Select(t => (t.Tool, Bucket: isToday ? t.Today : t.Week))
                .Where(x => x.Bucket is { TotalTokens: > 0 })
                .ToList();
            if (activeTools.Count > 0)
            {
                root.Children.Add(new Border
                {
                    Height = 1,
                    Background = UiKit.GlassSubtleRimBrush,
                    Margin = new Thickness(0, 12, 0, 10)
                });
                foreach (var (tool, tb) in activeTools)
                {
                    if (tb is null) continue;
                    var row = new DockPanel { Margin = new Thickness(0, 3, 0, 3), LastChildFill = true };
                    var hitLabel = tb.CacheHitPercent.HasValue ? $" · 命中 {UsageFormatting.Percentage(tb.CacheHitPercent)}" : "";
                    var rightMetric = UiKit.Mono(
                        AppI18n.Tr($"{UsageFormatting.CompactTokens(tb.TotalTokens)} · ≈ {UsageFormatting.Usd(tb.EstimatedUsd)}{hitLabel}"),
                        12.0, true, UiKit.TextBrush);
                    DockPanel.SetDock(rightMetric, Dock.Right);
                    rightMetric.VerticalAlignment = VerticalAlignment.Center;
                    row.Children.Add(rightMetric);

                    var leftTool = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
                    var ico = UiKit.BrandImage(tool, 15);
                    ico.Margin = new Thickness(0, 0, 7, 0);
                    leftTool.Children.Add(ico);
                    leftTool.Children.Add(UiKit.Body(MonitorTask.BrandFor(tool), 12.8, UiKit.TextBrush));
                    row.Children.Add(leftTool);
                    root.Children.Add(row);
                }
            }
        }

        var note = UiKit.Body("注：按各模型公开官方 API 费率（输入 / 缓存读取 / 缓存写入 / 输出）折算等值成本，用于直观衡量套餐额度含金量。", 11.3, UiKit.MutedBrush);
        note.Margin = new Thickness(0, 10, 0, 0);
        root.Children.Add(note);

        return UiKit.Card(root, 18, UiKit.CardRadius);
    }

    private (Border Card, int Weight) BuildOfficialQuotaCard(string tool, UsageProviderDto? provider, List<UsageQuotaCheckDto> checks, DateTimeOffset now)
    {
        var brand = MonitorTask.BrandFor(tool);
        var sources = UsageFormatting.VisibleSources(provider, now);
        var chosenSrcId = _selectedQuotaSource.TryGetValue(tool, out var savedId) ? savedId : null;
        var activeSource = sources.FirstOrDefault(s => s.Id == chosenSrcId) ?? sources.FirstOrDefault();

        var uiSettings = _controller.ReadUiSettings();
        var rawQuotas = activeSource is null
            ? []
            : (tool == "antigravity" ? UsageFormatting.OrderAntigravityQuotas(activeSource.Quotas) : activeSource.Quotas);
        var dualHorizons = (tool is "claude" or "antigravity") && UsageFormatting.HasDualQuotaHorizons(rawQuotas);
        var rawHorizonPref = tool == "claude" ? uiSettings.ClaudeQuotaHorizon : uiSettings.AntigravityQuotaHorizon;
        var horizon = UsageFormatting.NormalizeQuotaHorizon(rawHorizonPref);
        var displayedQuotas = dualHorizons
            ? UsageFormatting.FilterQuotasByHorizon(rawQuotas, horizon)
            : rawQuotas;

        var cardDock = new DockPanel { LastChildFill = true };

        // Bottom subtle footer anchors equal-height cards cleanly across the row
        var footerPanel = new StackPanel();
        footerPanel.Children.Add(new Border
        {
            Height = 1,
            Background = UiKit.GlassSubtleRimBrush,
            Opacity = 0.55,
            Margin = new Thickness(0, 10, 0, 8)
        });
        var footerDock = new DockPanel();
        var todayTok = provider?.TodayTokens;
        var footerLeftText = todayTok is > 0
            ? $"今日记录 {UsageFormatting.CompactTokens(todayTok)} Token"
            : (activeSource is not null ? $"来源 · {activeSource.Name}" : "等待同步额度");
        var footerRightText = activeSource is not null && todayTok is > 0
            ? activeSource.Name
            : (dualHorizons ? (horizon == "weekly" ? "周窗口" : "5h 窗口") : "实时读数");
        var footerRight = UiKit.Body(footerRightText, 11.2, UiKit.MutedBrush);
        footerRight.TextWrapping = TextWrapping.NoWrap;
        footerRight.TextTrimming = TextTrimming.CharacterEllipsis;
        DockPanel.SetDock(footerRight, Dock.Right);
        footerDock.Children.Add(footerRight);
        var footerLeft = UiKit.Body(footerLeftText, 11.2, UiKit.MutedBrush);
        footerLeft.TextWrapping = TextWrapping.NoWrap;
        footerLeft.TextTrimming = TextTrimming.CharacterEllipsis;
        footerDock.Children.Add(footerLeft);
        footerPanel.Children.Add(footerDock);
        DockPanel.SetDock(footerPanel, Dock.Bottom);
        cardDock.Children.Add(footerPanel);

        var col = new StackPanel();

        // Unified Header Row: [Icon + Brand] ...... [5 小时 | 周额度] [?]
        var head = new Grid { Margin = new Thickness(0, 0, 0, 12), MinHeight = 28 };
        head.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        head.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

        var brandRow = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        brandRow.Children.Add(UiKit.BrandImage(tool, 19));
        var bName = UiKit.Heading(brand, 15);
        bName.TextWrapping = TextWrapping.NoWrap;
        bName.TextTrimming = TextTrimming.CharacterEllipsis;
        bName.Margin = new Thickness(7, 0, 4, 0);
        brandRow.Children.Add(bName);
        Grid.SetColumn(brandRow, 0);
        head.Children.Add(brandRow);

        var headActions = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        if (dualHorizons)
        {
            var capturedTool = tool;
            var seg = UiKit.SegmentedControl(
                new[] { ("5h", "5 小时"), ("weekly", "周额度") }
                    .Select(opt =>
                    {
                        var key = opt.Item1;
                        return (opt.Item2, horizon == key, (Action)(() =>
                        {
                            if (horizon == key) return;
                            var next = _controller.ReadUiSettings();
                            if (capturedTool == "claude") next.ClaudeQuotaHorizon = key;
                            else next.AntigravityQuotaHorizon = key;
                            _controller.SaveUiSettings(next);
                        }));
                    }).ToList(),
                equalColumns: false,
                compact: true);
            seg.Margin = new Thickness(0, 0, 4, 0);
            headActions.Children.Add(seg);
        }

        var infoBtn = UiKit.IconButton("help", $"查看 {brand} 官方额度详情", () =>
        {
            var lines = new List<string>
            {
                "官方额度显示服务方实际返回的窗口及额度组，百分比只使用真实读数，不用 Token 推算。不同来源电脑可能登录不同账号，额度不合并。"
            };
            if (activeSource is not null)
            {
                foreach (var q in rawQuotas)
                {
                    var paceInfo = UsageFormatting.ComputeQuotaPace(q, now);
                    var paceLine = paceInfo is not null
                        ? (paceInfo.IdealRemainingPercent >= 0
                            ? $"\n线性基准剩余 {UsageFormatting.Percentage(paceInfo.IdealRemainingPercent)} · {paceInfo.Label}"
                            : $"\n{paceInfo.Label}")
                        : "";
                    lines.Add($"{UsageFormatting.QuotaDisplayTitle(q)}\n已用 {UsageFormatting.Percentage(q.Used)}（剩余 {UsageFormatting.Percentage(q.Remaining)}）\n{UsageFormatting.ResetText(q, now)}{paceLine}");
                }
            }
            foreach (var c in checks.Where(c => c.Tool == tool))
            {
                var src = string.IsNullOrWhiteSpace(c.SourceName) ? "" : $" · {c.SourceName}";
                lines.Add($"额度读取{src}：{UsageFormatting.QuotaCheckText(c.EffectiveState)}");
            }
            Dialogs.ShowMessage(this, $"{brand} 官方额度", string.Join("\n\n", lines));
        }, boxSize: 26, iconSize: 14.5);
        headActions.Children.Add(infoBtn);
        Grid.SetColumn(headActions, 1);
        head.Children.Add(headActions);
        col.Children.Add(head);

        if (activeSource is not null)
        {
            if (sources.Count > 1)
            {
                var picker = UiKit.StyledComboBox();
                foreach (var s in sources)
                {
                    var item = UiKit.AddComboItem(picker, $"来源 · {s.Name}", s.Id);
                    if (s.Id == activeSource.Id) picker.SelectedItem = item;
                }
                var capturedTool = tool;
                picker.SelectionChanged += (_, _) =>
                {
                    if (picker.SelectedItem is ComboBoxItem sel && sel.Tag is string id && id != activeSource.Id)
                    {
                        _selectedQuotaSource[capturedTool] = id;
                        RenderAll(false);
                    }
                };
                picker.Margin = new Thickness(0, 0, 0, 12);
                col.Children.Add(picker);
            }

            for (var idx = 0; idx < displayedQuotas.Count; idx++)
            {
                var q = displayedQuotas[idx];
                var isLast = idx == displayedQuotas.Count - 1;
                var qRow = new StackPanel { Margin = new Thickness(0, 0, 0, isLast ? 2 : 14) };

                // Line 1: [Clean Scope Title] ...... [剩余 75% (Bold Tabular Hero)]
                var l1 = new Grid();
                l1.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                l1.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

                var rowTitle = new TextBlock
                {
                    Text = AppI18n.Tr(UsageFormatting.QuotaRowTitle(q, dualHorizons)),
                    FontFamily = UiKit.AppFont,
                    FontSize = 13,
                    FontWeight = FontWeights.Medium,
                    Foreground = UiKit.TextBrush,
                    VerticalAlignment = VerticalAlignment.Bottom,
                    TextWrapping = TextWrapping.NoWrap,
                    TextTrimming = TextTrimming.CharacterEllipsis,
                    Margin = new Thickness(0, 0, 8, 0)
                };
                Grid.SetColumn(rowTitle, 0);
                l1.Children.Add(rowTitle);

                var remVal = Math.Clamp(q.Remaining ?? 0.0, 0.0, 100.0);
                var isCritical = remVal <= 5.0;
                var isLow = remVal <= 15.0;
                var numColor = q.Stale
                    ? UiKit.MutedBrush
                    : (isCritical ? UiKit.ErrCoralBrush : isLow ? UiKit.GateAmberBrush : UiKit.TextBrush);

                var remTxt = new TextBlock
                {
                    FontFamily = UiKit.AppFont,
                    VerticalAlignment = VerticalAlignment.Bottom,
                    HorizontalAlignment = HorizontalAlignment.Right
                };
                remTxt.Inlines.Add(new System.Windows.Documents.Run(AppI18n.Tr(q.Stale ? "上次 " : "剩余 "))
                {
                    Foreground = UiKit.MutedBrush,
                    FontSize = 11.2
                });
                remTxt.Inlines.Add(new System.Windows.Documents.Run(UsageFormatting.Percentage(q.Remaining))
                {
                    FontFamily = UiKit.MonoFont,
                    FontSize = 15.5,
                    FontWeight = FontWeights.SemiBold,
                    Foreground = numColor
                });
                Grid.SetColumn(remTxt, 1);
                l1.Children.Add(remTxt);
                qRow.Children.Add(l1);

                var pace = UsageFormatting.ComputeQuotaPace(q, now);
                var activeBarBrush = isCritical ? UiKit.ErrCoralBrush : isLow ? UiKit.GateAmberBrush : UiKit.ToolAccentBrush(tool);
                var meter = UiKit.SmoothQuotaBar(
                    remVal,
                    activeBarBrush,
                    height: 6.5,
                    idealTickPercent: pace is not null && pace.IdealRemainingPercent >= 0 ? pace.IdealRemainingPercent : null,
                    tickWarning: pace?.IsWarning == true,
                    stale: q.Stale);
                meter.Margin = new Thickness(0, 6.5, 0, 5.5);
                meter.ToolTip = AppI18n.Tr(pace is not null
                    ? (pace.IdealRemainingPercent >= 0
                        ? $"剩余 {UsageFormatting.Percentage(q.Remaining)}（已用 {UsageFormatting.Percentage(q.Used)}）· 线性基准剩余 {UsageFormatting.Percentage(pace.IdealRemainingPercent)}（{pace.Label}）"
                        : $"剩余 {UsageFormatting.Percentage(q.Remaining)}（已用 {UsageFormatting.Percentage(q.Used)}）· {pace.Label}")
                    : $"剩余 {UsageFormatting.Percentage(q.Remaining)}（已用 {UsageFormatting.Percentage(q.Used)}）");
                qRow.Children.Add(meter);

                // Line 2: [Reset Time Only] ...... [Pace Status]
                var subGrid = new Grid();
                subGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                subGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

                var resetTxt = new TextBlock
                {
                    Text = AppI18n.Tr(UsageFormatting.ResetText(q, now)),
                    FontFamily = UiKit.AppFont,
                    FontSize = 11.5,
                    Foreground = UiKit.MutedBrush,
                    VerticalAlignment = VerticalAlignment.Center,
                    TextWrapping = TextWrapping.NoWrap,
                    TextTrimming = TextTrimming.CharacterEllipsis
                };
                Grid.SetColumn(resetTxt, 0);
                subGrid.Children.Add(resetTxt);

                if (!string.IsNullOrEmpty(pace?.Label))
                {
                    var paceColor = pace.State == "exhausted"
                        ? UiKit.ErrCoralBrush
                        : pace.IsWarning
                            ? UiKit.GateAmberBrush
                            : pace.State == "ahead"
                                ? UiKit.OkEmeraldBrush
                                : UiKit.MutedBrush;
                    var paceTxt = new TextBlock
                    {
                        Text = AppI18n.Tr(pace.Label),
                        FontFamily = UiKit.AppFont,
                        FontSize = 11.4,
                        FontWeight = pace.IsWarning || pace.State == "exhausted" ? FontWeights.SemiBold : FontWeights.Normal,
                        Foreground = paceColor,
                        VerticalAlignment = VerticalAlignment.Center,
                        Margin = new Thickness(8, 0, 0, 0)
                    };
                    Grid.SetColumn(paceTxt, 1);
                    subGrid.Children.Add(paceTxt);
                }
                qRow.Children.Add(subGrid);
                col.Children.Add(qRow);
            }
        }
        else
        {
            var chk = checks.FirstOrDefault(c => c.Tool == tool);
            var note = chk is not null
                ? (string.IsNullOrWhiteSpace(chk.SourceName) ? "" : $"来源 · {chk.SourceName}\n") + UsageFormatting.QuotaCheckText(chk.EffectiveState)
                : tool == "claude"
                ? "暂未收到官方额度读数 · 在电脑端登录 Claude Code 后自动同步"
                : tool == "antigravity"
                ? "暂未收到官方额度读数 · 打开电脑端 Antigravity 后自动同步"
                : "等待电脑提供官方额度";
            var noteBlock = UiKit.Body(note, 12.5, UiKit.MutedBrush);
            noteBlock.Margin = new Thickness(0, 6, 0, 6);
            col.Children.Add(noteBlock);
        }

        cardDock.Children.Add(col);
        var cardBorder = UiKit.SpecularCard(cardDock, new Thickness(18, 16, 18, 14), UiKit.CardRadius, rail: UiKit.ToolAccentBrush(tool), activeGlow: false);
        return (cardBorder, Math.Max(1, displayedQuotas.Count));
    }

    private Border BuildLocalTokenProviderCard(string tool, UsageProviderDto? provider, string? reportDay)
    {
        var brand = MonitorTask.BrandFor(tool);
        var today = UsageCalendar.TodayBeijing();
        var days = provider?.History?.Days ?? [];
        var dayMap = new Dictionary<DateOnly, UsageDayDto>();
        foreach (var d in days)
        {
            if (UsageCalendar.ParseDay(d.Day) is { } parsed)
                dayMap[parsed] = d;
        }

        var rawStart = UsageCalendar.ParseDay(provider?.History?.StartDay) ?? today;
        var min90 = today.AddDays(-89);
        var firstDay = rawStart > min90 ? rawStart : min90;
        if (firstDay > today) firstDay = today;

        var selectedWeekPref = _selectedUsageWeek.TryGetValue(tool, out var sw) ? sw : (DateOnly?)null;
        var weekMonday = UsageCalendar.ClampWeek(selectedWeekPref, firstDay, today);
        var selectedDayPref = _selectedUsageDay.TryGetValue(tool, out var sd) ? sd : (DateOnly?)null;
        var activeDate = UsageCalendar.ClampDayInWeek(selectedDayPref, weekMonday, firstDay, today);

        long? TokensOn(DateOnly d)
        {
            if (d < firstDay || d > today) return null;
            if (dayMap.TryGetValue(d, out var entry) && entry.Coverage != "unavailable" && entry.Tokens is >= 0)
                return entry.Tokens;
            if (d == today && UsageCalendar.ParseDay(reportDay) == today)
                return provider?.TodayTokens;
            return null;
        }

        var col = new StackPanel();

        // Brand Header
        var head = new DockPanel { Margin = new Thickness(0, 0, 0, 10) };
        var brandRow = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        brandRow.Children.Add(UiKit.BrandImage(tool, 20));
        var bName = UiKit.Heading(brand, 15.5);
        bName.Margin = new Thickness(8, 0, 0, 0);
        brandRow.Children.Add(bName);
        head.Children.Add(brandRow);

        var helpBtn = UiKit.IconButton("help", $"查看 {brand} 本地用量说明", () =>
        {
            var helpText = "柱状图汇总所有已授权电脑采集到的本地对话记录，按北京时间（周一至周日）展示最近 90 天。\n\n" +
                           "点选任意柱状图可查看当日精确数字与模型 Token 占比；未提供模型标识的部分计入「其他模型」。";
            Dialogs.ShowMessage(this, $"{brand} 本地用量", helpText);
        }, boxSize: 26, iconSize: 14.5);
        DockPanel.SetDock(helpBtn, Dock.Right);
        helpBtn.HorizontalAlignment = HorizontalAlignment.Right;
        head.Children.Add(helpBtn);
        col.Children.Add(head);

        // Selected Day Headline
        var caption = activeDate == today ? "今日已记录" : $"{UsageCalendar.ShortDay(activeDate)} 已记录";
        col.Children.Add(UiKit.Body(caption, 11.8, UiKit.MutedBrush));

        var numRow = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 3, 0, 12) };
        var exactStr = UsageFormatting.ExactTokens(TokensOn(activeDate));
        numRow.Children.Add(new TextBlock
        {
            Text = exactStr,
            FontFamily = UiKit.MonoFont,
            FontSize = 22,
            FontWeight = FontWeights.SemiBold,
            Foreground = UiKit.TextBrush,
            VerticalAlignment = VerticalAlignment.Bottom
        });
        numRow.Children.Add(new TextBlock
        {
            Text = " Token",
            FontFamily = UiKit.AppFont,
            FontSize = 11.8,
            Foreground = UiKit.MutedBrush,
            VerticalAlignment = VerticalAlignment.Bottom,
            Margin = new Thickness(5, 0, 0, 3)
        });
        col.Children.Add(numRow);

        // Week Navigation Bar (< 上一周 | 本周 · M.d - M.d | 下一周 >)
        var capturedTool = tool;
        var navRow = new DockPanel { Margin = new Thickness(0, 0, 0, 8) };
        var canPrev = weekMonday > UsageCalendar.MondayOf(firstDay);
        var canNext = weekMonday < UsageCalendar.MondayOf(today);

        var prevBtn = UiKit.IconButton("chevron-left", "上一周", () =>
        {
            var nextW = UsageCalendar.ClampWeek(weekMonday.AddDays(-7), firstDay, today);
            _selectedUsageWeek[capturedTool] = nextW;
            _selectedUsageDay[capturedTool] = UsageCalendar.ClampDayInWeek(null, nextW, firstDay, today);
            RenderAll(false);
        }, enabled: canPrev);
        prevBtn.Width = 26; prevBtn.Height = 26;
        DockPanel.SetDock(prevBtn, Dock.Left);
        navRow.Children.Add(prevBtn);

        var nextBtn = UiKit.IconButton("chevron-right", "下一周", () =>
        {
            var nextW = UsageCalendar.ClampWeek(weekMonday.AddDays(7), firstDay, today);
            _selectedUsageWeek[capturedTool] = nextW;
            _selectedUsageDay[capturedTool] = UsageCalendar.ClampDayInWeek(null, nextW, firstDay, today);
            RenderAll(false);
        }, enabled: canNext);
        nextBtn.Width = 26; nextBtn.Height = 26;
        DockPanel.SetDock(nextBtn, Dock.Right);
        navRow.Children.Add(nextBtn);

        var weekBtn = UiKit.LinkButton(UsageCalendar.WeekRangeLabel(weekMonday, today), () =>
        {
            _selectedUsageWeek[capturedTool] = UsageCalendar.MondayOf(today);
            _selectedUsageDay[capturedTool] = today;
            RenderAll(false);
        }, color: UiKit.MutedBrush);
        weekBtn.HorizontalAlignment = HorizontalAlignment.Center;
        weekBtn.VerticalAlignment = VerticalAlignment.Center;
        weekBtn.ToolTip = "点击回到本周";
        navRow.Children.Add(weekBtn);
        col.Children.Add(navRow);

        // Mon-Sun 7-day interactive bar chart with subtle slot tracks & hover highlight
        var weekDates = Enumerable.Range(0, 7).Select(i => weekMonday.AddDays(i)).ToList();
        var weekMax = Math.Max(1L, weekDates.Select(TokensOn).Where(v => v.HasValue).Select(v => v!.Value).DefaultIfEmpty(0L).Max());
        var weekdays = AppI18n.CurrentLanguage switch
        {
            "en" => new[] { "Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun" },
            "ja" => new[] { "月", "火", "水", "木", "金", "土", "日" },
            "ko" => new[] { "월", "화", "수", "목", "금", "토", "일" },
            _ => new[] { "一", "二", "三", "四", "五", "六", "日" }
        };
        var barAccent = UiKit.ToolAccentBrush(tool);

        var chartGrid = new UniformGrid { Columns = 7, Height = 112, Margin = new Thickness(0, 2, 0, 10) };
        for (var i = 0; i < 7; i++)
        {
            var d = weekDates[i];
            var avail = d >= firstDay && d <= today;
            var isSel = d == activeDate;
            var tok = TokensOn(d);
            var barH = tok is > 0 ? Math.Max(7.0, (tok.Value / (double)weekMax) * 72.0) : 4.0;

            var slotGrid = new Grid { Height = 72, Margin = new Thickness(3, 0, 3, 0) };
            slotGrid.Children.Add(new Border
            {
                Background = UiKit.GlassTrackBrush,
                CornerRadius = new CornerRadius(5),
                Opacity = avail ? 0.55 : 0.22
            });

            var baseFill = !avail
                ? Brushes.Transparent
                : isSel
                ? barAccent
                : (tok is > 0 ? UiKit.MutedBrush : UiKit.LineBrush);
            var baseOpacity = !avail ? 0.2 : isSel ? 1.0 : (tok is > 0 ? 0.42 : 0.55);

            var fillBar = new Border
            {
                Height = barH,
                VerticalAlignment = VerticalAlignment.Bottom,
                Background = baseFill,
                CornerRadius = new CornerRadius(5),
                Opacity = baseOpacity
            };
            slotGrid.Children.Add(fillBar);

            var barCol = new StackPanel { VerticalAlignment = VerticalAlignment.Bottom };
            barCol.Children.Add(slotGrid);
            var wLbl = new TextBlock
            {
                Text = weekdays[i],
                FontFamily = UiKit.AppFont,
                FontSize = 11,
                FontWeight = isSel ? FontWeights.SemiBold : FontWeights.Normal,
                Foreground = isSel ? barAccent : UiKit.MutedBrush,
                HorizontalAlignment = HorizontalAlignment.Center,
                Margin = new Thickness(0, 6, 0, 0)
            };
            barCol.Children.Add(wLbl);

            var capturedDate = d;
            var cellBtn = UiKit.BareButton(barCol, () =>
            {
                _selectedUsageDay[capturedTool] = capturedDate;
                RenderAll(false);
            }, enabled: avail);
            if (avail && !isSel)
            {
                cellBtn.MouseEnter += (_, _) =>
                {
                    fillBar.Background = barAccent;
                    fillBar.Opacity = 0.78;
                    wLbl.Foreground = UiKit.TextBrush;
                };
                cellBtn.MouseLeave += (_, _) =>
                {
                    fillBar.Background = baseFill;
                    fillBar.Opacity = baseOpacity;
                    wLbl.Foreground = UiKit.MutedBrush;
                };
            }
            cellBtn.ToolTip = avail ? $"{UsageCalendar.FormatDay(d)}：{UsageFormatting.ExactTokens(tok)} Token" : "";
            chartGrid.Children.Add(cellBtn);
        }
        col.Children.Add(chartGrid);

        // Per-Model Token Breakdown with Proportional Progress Micro-Bars
        if (dayMap.TryGetValue(activeDate, out var selectedDayDto))
        {
            var shares = UsageFormatting.ComputeModelShares(selectedDayDto);
            if (shares.Count > 0)
            {
                col.Children.Add(new Border { Height = 1, Background = UiKit.LineBrush, Margin = new Thickness(0, 6, 0, 12) });
                var mHead = UiKit.Heading("模型 Token 占比", 14);
                mHead.Margin = new Thickness(0, 0, 0, 10);
                col.Children.Add(mHead);

                for (var idx = 0; idx < shares.Count; idx++)
                {
                    var s = shares[idx];
                    var itemCol = new StackPanel { Margin = new Thickness(0, 0, 0, 11) };
                    var top = new DockPanel();
                    top.Children.Add(UiKit.Body(s.DisplayName, 13));
                    var pct = new TextBlock
                    {
                        Text = UsageFormatting.Percentage(s.Percent),
                        FontFamily = UiKit.MonoFont,
                        FontSize = 12.8,
                        FontWeight = FontWeights.SemiBold,
                        Foreground = UiKit.TextBrush
                    };
                    DockPanel.SetDock(pct, Dock.Right);
                    pct.HorizontalAlignment = HorizontalAlignment.Right;
                    top.Children.Add(pct);
                    itemCol.Children.Add(top);

                    var shareBar = UiKit.SmoothQuotaBar(s.Percent, barAccent, height: 5.0);
                    shareBar.Margin = new Thickness(0, 4.5, 0, 4);
                    shareBar.Opacity = Math.Max(0.55, 1.0 - idx * 0.12);
                    itemCol.Children.Add(shareBar);

                    itemCol.Children.Add(UiKit.Mono($"{UsageFormatting.ExactTokens(s.Tokens)} Token", 11.2, false, UiKit.MutedBrush));
                    col.Children.Add(itemCol);
                }
            }
        }

        return UiKit.SpecularCard(col, new Thickness(18, 16, 18, 16), UiKit.CardRadius, rail: UiKit.ToolAccentBrush(tool), activeGlow: false);
    }

    // ==================== ACCOUNT & SETTINGS PAGE ====================

    private UIElement BuildAccountContent()
    {
        var plan = _lastMainPlan ?? CurrentMainShellPlan();
        var bento = plan.AccountTwoColumnBento;
        var scroll = new ScrollViewer { VerticalScrollBarVisibility = ScrollBarVisibility.Auto, Padding = new Thickness(28, 24, 28, 32) };
        var savedOffset = _accountScrollOffset;
        scroll.Loaded += (_, _) =>
        {
            if (savedOffset > 0)
                scroll.ScrollToVerticalOffset(savedOffset);
        };
        scroll.ScrollChanged += (_, _) =>
        {
            if (scroll.IsLoaded)
                _accountScrollOffset = scroll.VerticalOffset;
        };

        var stack = new StackPanel { MaxWidth = bento ? 1240 : 840 };
        stack.Children.Add(UiKit.Heading("我的", 24));

        // 1. Profile Card
        var user = _controller.Account?.User;
        var profileRow = new DockPanel();
        var avatar = UiKit.AvatarImage(user?.Avatar, 64);
        avatar.Margin = new Thickness(0, 0, 16, 0);
        DockPanel.SetDock(avatar, Dock.Left);
        profileRow.Children.Add(avatar);

        var editBtn = UiKit.SecondaryButton("编辑资料", () => Dialogs.ShowProfileEditor(this, _controller), _controller.Account is not null);
        DockPanel.SetDock(editBtn, Dock.Right);
        editBtn.VerticalAlignment = VerticalAlignment.Center;
        profileRow.Children.Add(editBtn);

        var nameCol = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
        nameCol.Children.Add(!string.IsNullOrEmpty(user?.DisplayOrUsername)
            ? UiKit.RawHeading(user!.DisplayOrUsername, 21)
            : UiKit.Heading("我的账号", 21));
        if (!string.IsNullOrEmpty(user?.Username))
        {
            var u = UiKit.RawBody(user!.Username, 13, UiKit.MutedBrush);
            u.Margin = new Thickness(0, 3, 0, 0);
            nameCol.Children.Add(u);
        }
        profileRow.Children.Add(nameCol);

        var profileCard = UiKit.Card(profileRow, 22);
        profileCard.Margin = new Thickness(0, 18, 0, 18);
        stack.Children.Add(profileCard);

        // 2. Appearance, Custom Wallpaper & Bing Daily Wallpaper Card
        var uiSettings = _controller.ReadUiSettings();
        var appStack = new StackPanel();
        appStack.Children.Add(UiKit.Heading("外观与个性化背景", 17));

        var langLbl = UiKit.Body("界面语言", 12.5, UiKit.MutedBrush);
        langLbl.Margin = new Thickness(0, 12, 0, 6);
        appStack.Children.Add(langLbl);

        var langSeg = UiKit.SegmentedControl(
            AppI18n.SupportedPreferences.Select(code =>
            {
                var captured = code;
                return (AppI18n.PreferenceLabel(code), uiSettings.Language == code, (Action)(() =>
                {
                    var next = _controller.ReadUiSettings();
                    next.Language = captured;
                    _controller.SaveUiSettings(next);
                    SyncTheme(applyDwm: false);
                    RenderAll(forceShell: true);
                }));
            }).ToList(),
            equalColumns: false);
        langSeg.HorizontalAlignment = HorizontalAlignment.Left;
        appStack.Children.Add(langSeg);

        var themeLbl = UiKit.Body("深浅模式", 12.5, UiKit.MutedBrush);
        themeLbl.Margin = new Thickness(0, 12, 0, 6);
        appStack.Children.Add(themeLbl);

        var themeSeg = UiKit.SegmentedControl(
            new[] { ("system", "跟随系统"), ("light", "浅色主题"), ("dark", "深色主题") }
                .Select(opt =>
                {
                    var captured = opt.Item1;
                    return (opt.Item2, uiSettings.ThemeMode == opt.Item1, (Action)(() =>
                    {
                        var next = _controller.ReadUiSettings();
                        next.ThemeMode = captured;
                        _controller.SaveUiSettings(next);
                        SyncTheme(applyDwm: true);
                        RenderAll(forceShell: true);
                    }));
                }).ToList(),
            equalColumns: false);
        themeSeg.MaxWidth = 440;
        themeSeg.HorizontalAlignment = HorizontalAlignment.Left;
        appStack.Children.Add(themeSeg);

        var bgLbl = UiKit.Body("背景风格与壁纸（仅应用内生效，不影响系统桌面）", 12.5, UiKit.MutedBrush);
        bgLbl.Margin = new Thickness(0, 14, 0, 6);
        appStack.Children.Add(bgLbl);

        void PickCustomWallpaperFile()
        {
            var dlg = new OpenFileDialog
            {
                Title = "选择喜欢的背景图片",
                Filter = "图片文件 (*.jpg;*.jpeg;*.png;*.bmp;*.webp)|*.jpg;*.jpeg;*.png;*.bmp;*.webp"
            };
            if (dlg.ShowDialog(this) == true)
            {
                try
                {
                    _customWallpaper = WallpaperService.ImportCustomWallpaper(dlg.FileName);
                    var next = _controller.ReadUiSettings();
                    next.BackgroundMode = "custom";
                    _controller.SaveUiSettings(next);
                    SyncTheme(applyDwm: false);
                    RenderAll(forceShell: true);
                }
                catch (Exception ex)
                {
                    Dialogs.ShowMessage(this, "无法设置背景图片", ex.Message);
                }
            }
        }

        var bgSeg = UiKit.SegmentedControl(
            new[]
            {
                ("cloud", "云白"),
                ("blue", "浅海"),
                ("sand", "暖砂"),
                ("mist", "雾青"),
                ("bing", bento ? "必应日图" : "Bing 每日壁纸"),
                ("custom", bento ? "本地图片" : "自定义图片")
            }.Select(opt =>
            {
                var key = opt.Item1;
                return (opt.Item2, uiSettings.BackgroundMode == key, (Action)(() =>
                {
                    if (key == "custom" && !WallpaperService.HasCustomWallpaper)
                    {
                        PickCustomWallpaperFile();
                        return;
                    }
                    var next = _controller.ReadUiSettings();
                    next.BackgroundMode = key;
                    _controller.SaveUiSettings(next);
                    SyncTheme(applyDwm: false);
                    RenderAll(forceShell: true);
                    if (key == "bing")
                        _ = RefreshBingWallpaperIfNeededAsync(force: false);
                }));
            }).ToList(),
            equalColumns: false);
        bgSeg.Margin = new Thickness(0, 0, 0, 10);
        appStack.Children.Add(bgSeg);

        if (uiSettings.BackgroundMode is "bing" or "custom")
        {
            var previewImageSource = uiSettings.BackgroundMode == "custom"
                ? (_customWallpaper ??= WallpaperService.LoadCustomWallpaper())
                : (_bingInfo ??= WallpaperService.TryReadCachedBing())?.Image;

            var previewDock = new DockPanel { Margin = new Thickness(0, 2, 0, 0) };
            if (previewImageSource is not null)
            {
                var thumbImg = new Image
                {
                    Source = previewImageSource,
                    Stretch = Stretch.UniformToFill,
                    HorizontalAlignment = HorizontalAlignment.Center,
                    VerticalAlignment = VerticalAlignment.Center
                };
                RenderOptions.SetBitmapScalingMode(thumbImg, BitmapScalingMode.HighQuality);

                var thumbFrame = new Border
                {
                    Width = 96,
                    Height = 58,
                    CornerRadius = new CornerRadius(UiKit.PodRadius),
                    BorderBrush = UiKit.GlassRimBrush,
                    BorderThickness = new Thickness(1),
                    Margin = new Thickness(0, 0, 14, 0),
                    ClipToBounds = true,
                    VerticalAlignment = VerticalAlignment.Center,
                    Child = new Border
                    {
                        CornerRadius = new CornerRadius(6),
                        Clip = new RectangleGeometry(new Rect(0, 0, 94, 56), 6, 6),
                        Child = thumbImg
                    }
                };
                DockPanel.SetDock(thumbFrame, Dock.Left);
                previewDock.Children.Add(thumbFrame);
            }

            var previewInfo = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
            if (uiSettings.BackgroundMode == "custom")
            {
                var dimText = previewImageSource is not null
                    ? $"已启用本地自定义壁纸（{previewImageSource.PixelWidth} × {previewImageSource.PixelHeight}）"
                    : "尚未选择本地壁纸图片";
                previewInfo.Children.Add(UiKit.Body(dimText, 12.5));
                var actRow = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 6, 0, 0) };
                actRow.Children.Add(UiKit.SecondaryButton("更换本地图片…", PickCustomWallpaperFile, glyph: "plus"));
                previewInfo.Children.Add(actRow);
            }
            else
            {
                var bingStatus = _bingInfo is { Image: not null } bi
                    ? (string.IsNullOrEmpty(bi.Copyright) ? bi.Title : $"{bi.Title} — {bi.Copyright}")
                    : (_bingFetching ? "正在拉取今日必应高清壁纸…" : "暂未读取到壁纸，检查网络后可点击刷新");
                previewInfo.Children.Add(UiKit.Body(bingStatus, 12, UiKit.MutedBrush));

                var actRow = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 6, 0, 0) };
                actRow.Children.Add(UiKit.SecondaryButton(_bingFetching ? "正在获取…" : "刷新今日壁纸",
                    async () => await RefreshBingWallpaperIfNeededAsync(force: true),
                    enabled: !_bingFetching, glyph: "refresh"));
                if (_bingInfo is { Link.Length: > 0 } bInfo)
                {
                    var linkBtn = UiKit.LinkButton("查看 Bing 图片详情", () => MonitorController.OpenBrowserUrl(bInfo.Link));
                    linkBtn.VerticalAlignment = VerticalAlignment.Center;
                    linkBtn.Margin = new Thickness(12, 0, 0, 0);
                    actRow.Children.Add(linkBtn);
                }
                previewInfo.Children.Add(actRow);
            }
            previewDock.Children.Add(previewInfo);

            appStack.Children.Add(new Border
            {
                Background = UiKit.GlassTrackBrush,
                BorderBrush = UiKit.GlassSubtleRimBrush,
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(UiKit.PodRadius),
                Padding = new Thickness(12, 10, 12, 10),
                Margin = new Thickness(0, 2, 0, 12),
                SnapsToDevicePixels = true,
                Child = previewDock
            });

            var presetLbl = UiKit.Body("快速预设（点选预设或下方无极微调）", 12.5, UiKit.MutedBrush);
            presetLbl.Margin = new Thickness(0, 0, 0, 6);
            appStack.Children.Add(presetLbl);

            var liveOp = uiSettings.GetEffectiveWallpaperOpacity();
            var liveBl = uiSettings.GetEffectiveWallpaperBlur();

            Action<double>? setOpSlider = null;
            Action<double>? setBlSlider = null;
            var opBadge = new TextBlock
            {
                Text = $"{Math.Round(liveOp * 100):0}%",
                FontFamily = UiKit.AppFont,
                FontSize = 12,
                FontWeight = FontWeights.SemiBold,
                Foreground = UiKit.AccentBrush,
                VerticalAlignment = VerticalAlignment.Center
            };
            var blBadge = new TextBlock
            {
                Text = liveBl < 0.5 ? "无虚化" : $"{liveBl:0} px",
                FontFamily = UiKit.AppFont,
                FontSize = 12,
                FontWeight = FontWeights.SemiBold,
                Foreground = UiKit.AccentBrush,
                VerticalAlignment = VerticalAlignment.Center
            };

            var presetHost = new ContentControl { Margin = new Thickness(0, 0, 0, 12) };
            void RebuildPresetControl(string matchedKey)
            {
                var seg = UiKit.SegmentedControl(
                    new[]
                    {
                        ("frosted", "轻雾隐约"),
                        ("balanced", "均衡沉浸"),
                        ("clear", "晶莹通透"),
                        ("vivid", "原画直显")
                    }.Select(opt =>
                    {
                        var k = opt.Item1;
                        return (opt.Item2, matchedKey == k, (Action)(() =>
                        {
                            var next = _controller.ReadUiSettings();
                            next.ApplyWallpaperPreset(k);
                            _controller.SaveUiSettings(next);
                            liveOp = next.GetEffectiveWallpaperOpacity();
                            liveBl = next.GetEffectiveWallpaperBlur();
                            opBadge.Text = $"{Math.Round(liveOp * 100):0}%";
                            blBadge.Text = liveBl < 0.5 ? "无虚化" : $"{liveBl:0} px";
                            setOpSlider?.Invoke(liveOp);
                            setBlSlider?.Invoke(liveBl);
                            UiKit.SetWallpaperVisualLive(liveOp, liveBl);
                            SyncTheme(applyDwm: false, rebuildBackdrop: false);
                            RenderAll(forceShell: true);
                        }));
                    }).ToList(),
                    equalColumns: false);
                seg.MaxWidth = 480;
                seg.HorizontalAlignment = HorizontalAlignment.Left;
                presetHost.Content = seg;
            }
            RebuildPresetControl(uiSettings.MatchingWallpaperPreset());
            appStack.Children.Add(presetHost);

            void CommitSteplessWallpaper()
            {
                var next = _controller.ReadUiSettings();
                next.WallpaperOpacity = liveOp;
                next.WallpaperBlur = liveBl;
                next.WallpaperStyle = next.MatchingWallpaperPreset();
                _controller.SaveUiSettings(next);
                RebuildPresetControl(next.WallpaperStyle);
                SyncTheme(applyDwm: false, rebuildBackdrop: false);
                RebuildTitleBar();
            }

            // Stepless Opacity Slider (5% - 95%)
            var opHead = new DockPanel { Margin = new Thickness(0, 0, 0, 2) };
            DockPanel.SetDock(opBadge, Dock.Right);
            opHead.Children.Add(opBadge);
            opHead.Children.Add(UiKit.Body("壁纸透明度（透出比例无极调节）", 12.5, UiKit.MutedBrush));
            appStack.Children.Add(opHead);

            var (opControl, opSetter) = UiKit.SteplessSlider(0.05, 0.95, liveOp,
                onLiveChange: val =>
                {
                    liveOp = val;
                    opBadge.Text = $"{Math.Round(val * 100):0}%";
                    UiKit.SetWallpaperVisualLive(liveOp, liveBl);
                },
                onCommit: _ => CommitSteplessWallpaper());
            setOpSlider = opSetter;
            opControl.Margin = new Thickness(0, 0, 0, 10);
            appStack.Children.Add(opControl);

            // Stepless Blur Slider (0 - 32 px)
            var blHead = new DockPanel { Margin = new Thickness(0, 0, 0, 2) };
            DockPanel.SetDock(blBadge, Dock.Right);
            blHead.Children.Add(blBadge);
            blHead.Children.Add(UiKit.Body("背景柔焦磨砂度（无极调节）", 12.5, UiKit.MutedBrush));
            appStack.Children.Add(blHead);

            var (blControl, blSetter) = UiKit.SteplessSlider(0.0, 32.0, liveBl,
                onLiveChange: val =>
                {
                    liveBl = val;
                    blBadge.Text = val < 0.5 ? "无虚化" : $"{val:0} px";
                    UiKit.SetWallpaperVisualLive(liveOp, liveBl);
                },
                onCommit: _ => CommitSteplessWallpaper());
            setBlSlider = blSetter;
            blControl.Margin = new Thickness(0, 0, 0, 12);
            appStack.Children.Add(blControl);
        }

        var trayToggle = UiKit.SettingToggleRow(
            "关闭窗口时最小化到系统托盘",
            "在后台静默保持连接与官方额度低余量提醒，双击托盘图标随时唤起",
            uiSettings.CloseToTray,
            v =>
            {
                var next = _controller.ReadUiSettings();
                next.CloseToTray = v;
                _controller.SaveUiSettings(next);
            });
        trayToggle.Margin = new Thickness(0, 4, 0, 14);
        appStack.Children.Add(trayToggle);

        var quickBtns = new StackPanel { Orientation = Orientation.Horizontal };
        quickBtns.Children.Add(UiKit.SecondaryButton("官方额度提醒设置", () => Dialogs.ShowAlertSettings(this, _controller, OnQuotaAlertTriggered), glyph: "bell"));
        var syncToggleBtn = UiKit.SecondaryButton(
            _controller.SyncOutput ? "账号结果同步：已开启" : "开启账号结果同步",
            async () =>
            {
                if (!_controller.SyncOutput && !Dialogs.Confirm(this, "同步最终结果？", "开启后，可在所有已登录设备查看最终结果和下载配套文件。", "开启"))
                    return;
                await _controller.SetResultSyncAsync(!_controller.SyncOutput);
            }, !_controller.Mutating, glyph: "shield");
        syncToggleBtn.Margin = new Thickness(10, 0, 0, 0);
        quickBtns.Children.Add(syncToggleBtn);
        appStack.Children.Add(quickBtns);

        var appCard = UiKit.Card(appStack, 22);

        // 2b. Compact Mini-Window Size & Content Customization Card
        var miniStack = new StackPanel();
        var miniHeadRow = new DockPanel { Margin = new Thickness(0, 0, 0, 10), LastChildFill = true };
        var previewMiniBtn = UiKit.SecondaryButton(bento ? "小窗预览" : "立即切换小窗预览", ToggleCompactMode, glyph: "mini");
        DockPanel.SetDock(previewMiniBtn, Dock.Right);
        previewMiniBtn.Margin = new Thickness(10, 0, 0, 0);
        previewMiniBtn.HorizontalAlignment = HorizontalAlignment.Right;
        miniHeadRow.Children.Add(previewMiniBtn);
        miniHeadRow.Children.Add(UiKit.Heading("精简小窗尺寸与显示内容", 17));
        miniStack.Children.Add(miniHeadRow);

        miniStack.Children.Add(UiKit.Body("小窗尺寸预设（支持手动拖拽窗口边缘，布局随宽高自动重排）", 12.5, UiKit.MutedBrush));
        var miniSizeSeg = UiKit.SegmentedControl(
            new[]
            {
                ("nano", bento ? "灵动胶囊" : "灵动胶囊 (368×240)"),
                ("small", bento ? "紧凑方卡" : "紧凑方卡 (384×356)"),
                ("medium", bento ? "标准小窗" : "标准小窗 (420×484)"),
                ("large", bento ? "双栏看板" : "双栏看板 (648×436)")
            }.Select(opt =>
            {
                var k = opt.Item1;
                return (opt.Item2, uiSettings.CompactSizePreset == k, (Action)(() =>
                {
                    var next = _controller.ReadUiSettings();
                    next.CompactSizePreset = k;
                    _controller.SaveUiSettings(next);
                    ApplyCompactSettingsLive();
                }));
            }).ToList(),
            equalColumns: false);
        miniSizeSeg.Margin = new Thickness(0, 6, 0, 12);
        miniStack.Children.Add(miniSizeSeg);

        miniStack.Children.Add(UiKit.Body("小窗默认显示模式", 12.5, UiKit.MutedBrush));
        var miniModeSeg = UiKit.SegmentedControl(
            new[]
            {
                ("overview", bento ? "智能总览" : "智能总览（额度 + 任务）"),
                ("tasks", bento ? "仅活跃任务" : "仅显示活跃任务"),
                ("quotas", bento ? "仅官方额度" : "仅显示官方额度")
            }.Select(opt =>
            {
                var k = opt.Item1;
                return (opt.Item2, uiSettings.CompactContentMode == k, (Action)(() =>
                {
                    var next = _controller.ReadUiSettings();
                    next.CompactContentMode = k;
                    _controller.SaveUiSettings(next);
                    ApplyCompactSettingsLive();
                }));
            }).ToList(),
            equalColumns: false);
        miniModeSeg.MaxWidth = 520;
        miniModeSeg.HorizontalAlignment = HorizontalAlignment.Left;
        miniModeSeg.Margin = new Thickness(0, 6, 0, 12);
        miniStack.Children.Add(miniModeSeg);

        var miniModLbl = UiKit.Body("小窗显示模块", 12.5, UiKit.MutedBrush);
        miniModLbl.Margin = new Thickness(0, 0, 0, 8);
        miniStack.Children.Add(miniModLbl);

        void SaveMiniToggle(Action<LocalUiSettings, bool> mutator, bool v)
        {
            var next = _controller.ReadUiSettings();
            mutator(next, v);
            _controller.SaveUiSettings(next);
        }

        miniStack.Children.Add(UiKit.SettingToggleRow("最低官方额度与重置倒计时", "在小窗顶部优先展示剩余比例最低的官方额度进度条", uiSettings.CompactShowLowestQuota, v => SaveMiniToggle((s, val) => s.CompactShowLowestQuota = val, v)));
        miniStack.Children.Add(UiKit.SettingToggleRow("Codex / Claude / AGY 多工具微缩速览条", "横向并排展示各工具实时剩余比例或当日用量", uiSettings.CompactShowToolStrip, v => SaveMiniToggle((s, val) => s.CompactShowToolStrip = val, v)));
        miniStack.Children.Add(UiKit.SettingToggleRow("今日本地已记录 Token 总量", "汇总各在线电脑今日采集到的本地 Token", uiSettings.CompactShowTodayTokens, v => SaveMiniToggle((s, val) => s.CompactShowTodayTokens = val, v)));
        miniStack.Children.Add(UiKit.SettingToggleRow("任务行显示来源电脑、目录与会话 Token", "在标准与双栏小窗中显示完整上下文与实时摘要", uiSettings.CompactShowTaskMeta, v => SaveMiniToggle((s, val) => s.CompactShowTaskMeta = val, v)));

        var miniCard = UiKit.Card(miniStack, 22);

        if (bento)
        {
            var settingsBento = BuildResponsiveCardGrid([appCard, miniCard], 2, gap: 18.0);
            settingsBento.Margin = new Thickness(0, 0, 0, 18);
            stack.Children.Add(settingsBento);
        }
        else
        {
            appCard.Margin = new Thickness(0, 0, 0, 18);
            miniCard.Margin = new Thickness(0, 0, 0, 18);
            stack.Children.Add(appCard);
            stack.Children.Add(miniCard);
        }

        // 2c. Sync Diagnostics Card (First-screen duration + 3 timestamps)
        var diagSample = _controller.SyncDiagnostics;
        var diagStack = new StackPanel();
        var diagHead = new DockPanel { Margin = new Thickness(0, 0, 0, 10), LastChildFill = true };
        var probeSyncBtn = UiKit.SecondaryButton(
            _controller.Refreshing ? "测速中…" : "立即测速同步",
            async () => await _controller.RefreshWorkbenchAsync(),
            !_controller.Refreshing,
            glyph: "refresh");
        DockPanel.SetDock(probeSyncBtn, Dock.Right);
        probeSyncBtn.Margin = new Thickness(10, 0, 0, 0);
        probeSyncBtn.HorizontalAlignment = HorizontalAlignment.Right;
        diagHead.Children.Add(probeSyncBtn);
        diagHead.Children.Add(UiKit.Heading("同步诊断", 17));
        diagStack.Children.Add(diagHead);

        void AddDiagRow(string keyLabel, string valLabel, bool highlight = false)
        {
            var r = new DockPanel { Margin = new Thickness(0, 4, 0, 4) };
            r.Children.Add(UiKit.Body(keyLabel, 13, UiKit.MutedBrush));
            var v = UiKit.Body(valLabel, 13, highlight ? UiKit.AccentBrush : UiKit.TextBrush);
            if (highlight) v.FontWeight = FontWeights.SemiBold;
            DockPanel.SetDock(v, Dock.Right);
            v.HorizontalAlignment = HorizontalAlignment.Right;
            r.Children.Add(v);
            diagStack.Children.Add(r);
        }

        AddDiagRow("最近一次首屏耗时", WorkbenchVisibilityPolicy.FormatDuration(diagSample.FirstScreenMs), highlight: true);
        AddDiagRow("最近一次刷新耗时", WorkbenchVisibilityPolicy.FormatDuration(diagSample.LastRefreshMs));
        diagStack.Children.Add(new Border { Height = 1, Background = UiKit.LineBrush, Margin = new Thickness(0, 8, 0, 8) });
        AddDiagRow("电脑完成", WorkbenchVisibilityPolicy.FormatTimestamp(diagSample.ComputerCompletedAt));
        AddDiagRow("服务收到", WorkbenchVisibilityPolicy.FormatTimestamp(diagSample.ServerReceivedAt));
        AddDiagRow("本机显示", WorkbenchVisibilityPolicy.FormatTimestamp(diagSample.ClientDisplayedAt), highlight: true);
        diagStack.Children.Add(new Border { Height = 1, Background = UiKit.LineBrush, Margin = new Thickness(0, 8, 0, 8) });
        AddDiagRow("电脑 → 服务", WorkbenchVisibilityPolicy.FormatLeg(diagSample.ComputerCompletedAt, diagSample.ServerReceivedAt));
        AddDiagRow("服务 → 本机", WorkbenchVisibilityPolicy.FormatLeg(diagSample.ServerReceivedAt, diagSample.ClientDisplayedAt));
        var diagExplain = UiKit.Body(WorkbenchVisibilityPolicy.Diagnosis(diagSample), 12.5, UiKit.MutedBrush);
        diagExplain.Margin = new Thickness(0, 8, 0, 0);
        diagStack.Children.Add(diagExplain);

        var diagCard = UiKit.Card(diagStack, 22);
        diagCard.Margin = new Thickness(0, 0, 0, 18);
        stack.Children.Add(diagCard);

        // 3. Logged-in Devices & Sessions Management (Parity with Android buildSessions)
        var nativeDevs = _controller.Account?.NativeDevices ?? [];
        var webSessions = _controller.Account?.Sessions ?? [];
        if (nativeDevs.Count > 0 || webSessions.Count > 0)
        {
            var devStack = new StackPanel();
            var devHead = new DockPanel { Margin = new Thickness(0, 0, 0, 10), LastChildFill = true };
            var refAcc = UiKit.IconButton("refresh", "刷新设备列表", async () => await _controller.RefreshAccountAsync());
            refAcc.Width = 28; refAcc.Height = 28;
            DockPanel.SetDock(refAcc, Dock.Right);
            refAcc.Margin = new Thickness(8, 0, 0, 0);
            refAcc.HorizontalAlignment = HorizontalAlignment.Right;
            devHead.Children.Add(refAcc);
            devHead.Children.Add(UiKit.Heading("登录设备管理", 17));
            devStack.Children.Add(devHead);

            foreach (var nd in nativeDevs)
            {
                var captured = nd;
                var row = new Grid { Margin = new Thickness(0, 9, 0, 9) };
                row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

                var left = new StackPanel { VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(0, 0, 16, 0) };
                left.Children.Add(UiKit.RawBody(nd.Name, 14));
                var desc = nd.Current == true ? "当前桌面端" : $"App · 最近在线 {UsageFormatting.RelativeTime(nd.LastSeen)}";
                left.Children.Add(UiKit.Body(desc, 12, nd.Current == true ? UiKit.AccentBrush : UiKit.MutedBrush));
                Grid.SetColumn(left, 0);
                row.Children.Add(left);

                if (nd.Current != true)
                {
                    var revokeBtn = UiKit.SecondaryButton("退出此设备", async () =>
                    {
                        if (!Dialogs.Confirm(this, $"退出「{captured.Name}」？", "退出后，该设备需要重新扫码或登录。", "退出", danger: true))
                            return;
                        await _controller.RevokeNativeConnectionAsync(captured.Id);
                    }, !_controller.Mutating, UiKit.DangerBrush);
                    revokeBtn.Width = 108;
                    revokeBtn.HorizontalAlignment = HorizontalAlignment.Right;
                    revokeBtn.VerticalAlignment = VerticalAlignment.Center;
                    Grid.SetColumn(revokeBtn, 1);
                    row.Children.Add(revokeBtn);
                }
                devStack.Children.Add(row);
            }

            foreach (var ws in webSessions)
            {
                var captured = ws;
                var row = new Grid { Margin = new Thickness(0, 9, 0, 9) };
                row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

                var left = new StackPanel { VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(0, 0, 16, 0) };
                left.Children.Add(UiKit.RawBody(ws.Name, 14));
                var desc = ws.AuthorizesCurrent == true
                    ? "浏览器 · 授权了当前桌面端连接"
                    : $"浏览器 · 最近活动 {UsageFormatting.RelativeTime(ws.LastSeen)}";
                left.Children.Add(UiKit.Body(desc, 12, UiKit.MutedBrush));
                Grid.SetColumn(left, 0);
                row.Children.Add(left);

                var revokeBtn = UiKit.SecondaryButton("退出会话", async () =>
                {
                    var warn = captured.AuthorizesCurrent == true
                        ? "此浏览器会话授权了当前桌面端登录，退出它也会让当前桌面端退出登录。"
                        : "退出后，该浏览器需要重新登录。";
                    if (!Dialogs.Confirm(this, $"退出「{captured.Name}」？", warn, "退出", danger: true))
                        return;
                    await _controller.RevokeBrowserSessionAsync(captured.Id, captured.AuthorizesCurrent == true);
                }, !_controller.Mutating, UiKit.DangerBrush);
                revokeBtn.Width = 108;
                revokeBtn.HorizontalAlignment = HorizontalAlignment.Right;
                revokeBtn.VerticalAlignment = VerticalAlignment.Center;
                Grid.SetColumn(revokeBtn, 1);
                row.Children.Add(revokeBtn);
                devStack.Children.Add(row);
            }

            var devCard = UiKit.Card(devStack, 22);
            devCard.Margin = new Thickness(0, 0, 0, 18);
            stack.Children.Add(devCard);
        }

        // 4. Help & Feedback, then Open-Source & MiSans Attribution Card
        stack.Children.Add(BuildHelpFeedbackCard());
        var licStack = new StackPanel();
        licStack.Children.Add(UiKit.Heading("开源与许可", 17));
        var licBody = UiKit.Body("本应用使用 MiSans 字体，由小米提供，按 MiSans 字体知识产权许可协议授权。Monitor 自有源码采用 MIT 许可证；二维码编码使用 QRCoder (MIT)；第三方组件与商标遵循各自条款。", 13, UiKit.MutedBrush);
        licBody.Margin = new Thickness(0, 8, 0, 12);
        licStack.Children.Add(licBody);

        var licLinks = new StackPanel { Orientation = Orientation.Horizontal };
        licLinks.Children.Add(UiKit.LinkButton("隐私政策", OpenPrivacyPolicy));
        var sepPriv = UiKit.Body(" · ", 13, UiKit.MutedBrush);
        sepPriv.Margin = new Thickness(10, 0, 10, 0);
        licLinks.Children.Add(sepPriv);
        licLinks.Children.Add(UiKit.LinkButton("查看随附 MiSans 字体许可协议", Dialogs.OpenBundledMiSansLicense));
        var sep = UiKit.Body(" · ", 13, UiKit.MutedBrush);
        sep.Margin = new Thickness(10, 0, 10, 0);
        licLinks.Children.Add(sep);
        licLinks.Children.Add(UiKit.LinkButton("查看第三方开源声明", () => MonitorController.OpenBrowserUrl("https://github.com/Makabaka-zxh/agent-monitor/blob/main/THIRD_PARTY_NOTICES.md")));
        licStack.Children.Add(licLinks);

        var licCard = UiKit.Card(licStack, 22);
        licCard.Margin = new Thickness(0, 0, 0, 20);
        stack.Children.Add(licCard);

        // 5. Logout & Permanent Account Deletion
        var accountActionRow = new WrapPanel { Orientation = Orientation.Horizontal };
        var logoutBtn = UiKit.SecondaryButton("退出这台电脑的登录", async () =>
        {
            if (!Dialogs.Confirm(this, "退出当前电脑登录？", "这台 Windows 电脑上的桌面端会断开账号连接，电脑上正在运行的任务不受影响。", "退出登录", danger: true))
                return;
            await _controller.LogoutAsync();
        }, !_controller.Mutating, UiKit.DangerBrush, "logout");
        logoutBtn.Margin = new Thickness(0, 0, 12, 8);
        accountActionRow.Children.Add(logoutBtn);

        var deleteAccBtn = UiKit.SecondaryButton("注销并删除账号", async () =>
        {
            if (!Dialogs.Confirm(
                    this,
                    "注销并删除账号",
                    "永久删除此服务器上的账号、所有已配对电脑连接、会话历史与本地凭证。此操作不可撤销。",
                    "确认永久删除账号",
                    danger: true))
                return;
            await _controller.DeleteAccountAsync();
        }, !_controller.Mutating, UiKit.DangerBrush, "close");
        deleteAccBtn.Margin = new Thickness(0, 0, 0, 8);
        accountActionRow.Children.Add(deleteAccBtn);
        stack.Children.Add(accountActionRow);

        scroll.Content = stack;
        return scroll;
    }

    private Border BuildWorkspaceActionsCard(MonitorTask liveTask, TaskDetailController detail)
    {
        var wa = detail.WorkspaceActions;
        var busy = detail.WorkspaceActionBusy || wa?.Latest?.State is "queued" or "dispatching" or "running";
        var canMutate = !busy && wa?.Available == true;
        var canStatus = !busy && (wa?.StatusAvailable == true || wa?.Available == true);

        var stack = new StackPanel();
        var head = new DockPanel { LastChildFill = true };
        var refBtn = UiKit.IconButton("refresh", "刷新工作区验证状态", async () => await detail.RefreshWorkspaceActionsAsync(), enabled: !busy);
        DockPanel.SetDock(refBtn, Dock.Right);
        refBtn.HorizontalAlignment = HorizontalAlignment.Right;
        refBtn.VerticalAlignment = VerticalAlignment.Center;
        head.Children.Add(refBtn);

        var headTitle = UiKit.Heading("工作区验证与 Git 检查点", 15.5);
        headTitle.VerticalAlignment = VerticalAlignment.Center;
        head.Children.Add(headTitle);
        stack.Children.Add(head);

        var subDesc = UiKit.Body("白名单安全跑测与仅本地 Git 检查点（自动跳过敏感凭证文件，绝不自动 push）", 12, UiKit.MutedBrush);
        subDesc.Margin = new Thickness(0, 3, 0, 10);
        stack.Children.Add(subDesc);

        var btnRow = new WrapPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 0, 0, 6) };
        var statusBtn = UiKit.SecondaryButton("状态", async () => await detail.RunWorkspaceActionAsync("git_status"), canStatus);
        statusBtn.Margin = new Thickness(0, 0, 8, 6);
        btnRow.Children.Add(statusBtn);

        var testBtn = UiKit.PrimaryButton(busy && wa?.Latest?.Action == "run_tests" ? "跑测中…" : "▶ 一键跑测", async () =>
            await detail.RunWorkspaceActionAsync("run_tests"), canMutate);
        testBtn.Margin = new Thickness(0, 0, 8, 6);
        btnRow.Children.Add(testBtn);

        var ckptBtn = UiKit.SecondaryButton("✓ 本地检查点", async () =>
        {
            if (!Dialogs.Confirm(
                    this,
                    "创建本地 Git 检查点",
                    "将在目标工作区把非敏感变更创建为一条本地 Git commit（自动跳过 .env / *.pem 等密钥文件，且绝不执行 git push）。确认继续？",
                    "创建检查点"))
                return;
            await detail.RunWorkspaceActionAsync("git_checkpoint", "桌面端安全检查点");
        }, canMutate);
        ckptBtn.Margin = new Thickness(0, 0, 8, 6);
        btnRow.Children.Add(ckptBtn);

        var stashBtn = UiKit.SecondaryButton("↺ 暂存回退", async () =>
        {
            if (!Dialogs.Confirm(
                    this,
                    "安全暂存回退 (git stash)",
                    "将未提交修改无损收起至本地 git stash（随时可用 git stash pop 恢复，不会丢弃代码）。确认暂存回退？",
                    "暂存回退",
                    danger: true))
                return;
            await detail.RunWorkspaceActionAsync("git_stash", "桌面端安全暂存回退");
        }, canMutate, textBrush: UiKit.WarningBrush);
        stashBtn.Margin = new Thickness(0, 0, 0, 6);
        btnRow.Children.Add(stashBtn);
        stack.Children.Add(btnRow);

        if (!string.IsNullOrEmpty(detail.WorkspaceActionFeedback))
        {
            var fb = UiKit.Body(detail.WorkspaceActionFeedback, 12.2, UiKit.WarningBrush);
            fb.Margin = new Thickness(0, 0, 0, 6);
            stack.Children.Add(fb);
        }
        else if (wa is null)
        {
            var syncHint = UiKit.Body("正在同步工作区验证与 Git 状态…", 11.8, UiKit.MutedBrush);
            syncHint.Margin = new Thickness(0, 0, 0, 4);
            stack.Children.Add(syncHint);
        }
        else if (wa.Available != true && !string.IsNullOrEmpty(wa.Reason))
        {
            var reasonTxt = UiKit.Body(wa.Reason!, 12.0, UiKit.MutedBrush);
            reasonTxt.Margin = new Thickness(0, 0, 0, 6);
            stack.Children.Add(reasonTxt);
        }

        if (wa?.Latest is { } latest)
        {
            var okTone = latest.State == "succeeded" && latest.Passed
                ? UiKit.GreenBrush
                : latest.State is "failed" or "blocked"
                ? UiKit.WarningBrush
                : UiKit.AccentBrush;
            var sumHeader = string.IsNullOrWhiteSpace(latest.RunnerLabel)
                ? latest.ActionLabel
                : $"{latest.ActionLabel} · {latest.RunnerLabel}";
            var sumLine = UiKit.Body($"{sumHeader}：{latest.Summary}", 12.5, okTone);
            sumLine.FontWeight = FontWeights.SemiBold;
            sumLine.Margin = new Thickness(0, 2, 0, 6);
            stack.Children.Add(sumLine);

            if (!string.IsNullOrWhiteSpace(latest.Output))
            {
                var outBox = new TextBox
                {
                    Text = latest.Output,
                    IsReadOnly = true,
                    FontFamily = UiKit.MonoFont,
                    FontSize = 11.5,
                    Foreground = UiKit.TextBrush,
                    Background = Brushes.Transparent,
                    BorderThickness = new Thickness(0),
                    TextWrapping = TextWrapping.Wrap,
                    MaxHeight = 190,
                    VerticalScrollBarVisibility = ScrollBarVisibility.Auto
                };
                stack.Children.Add(new Border
                {
                    Background = UiKit.SoftBrush,
                    BorderBrush = UiKit.GlassSubtleRimBrush,
                    BorderThickness = new Thickness(1),
                    CornerRadius = new CornerRadius(UiKit.PodRadius),
                    Padding = new Thickness(10, 8, 10, 8),
                    Margin = new Thickness(0, 0, 0, 8),
                    Child = outBox
                });
            }

            if (latest.Action == "run_tests" && (latest.State == "failed" || !latest.Passed))
            {
                var fixPrompt = !string.IsNullOrWhiteSpace(latest.Output)
                    ? $"刚才运行 `{latest.RunnerLabel}` 测试未通过（退出码 {latest.ExitCode ?? 1}），报错摘录如下：\n```\n{(latest.Output.Length > 1400 ? latest.Output[..1400] : latest.Output)}\n```\n请定位失败原因并修复，修复后重新运行测试确认全部通过。"
                    : $"刚才运行 `{latest.RunnerLabel}` 测试未通过（{latest.Summary}），请定位失败原因并修复后重新验证。";
                var fixBtn = UiKit.SecondaryButton("填入会话让代理修复 →", () => PrefillTaskReplyComposer(fixPrompt), textBrush: UiKit.AccentBrush);
                fixBtn.HorizontalAlignment = HorizontalAlignment.Left;
                stack.Children.Add(fixBtn);
            }
        }

        return UiKit.Card(stack, 16, UiKit.CardRadius);
    }

    private Border BuildProjectAttributionCard(IReadOnlyList<ProjectUsageItemDto> projects)
    {
        var stack = new StackPanel();
        var maxWeekTokens = Math.Max(1L, projects.Max(p => p.WeekTokens));
        for (var i = 0; i < projects.Count; i++)
        {
            var item = projects[i];
            var rowWrap = new StackPanel { Margin = new Thickness(0, 0, 0, i < projects.Count - 1 ? 12 : 0) };

            var topGrid = new Grid { Margin = new Thickness(0, 0, 0, 5) };
            topGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            topGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            var leftTitle = new DockPanel
            {
                HorizontalAlignment = HorizontalAlignment.Left,
                VerticalAlignment = VerticalAlignment.Center,
                LastChildFill = true
            };
            if (item.ByTool is { Count: > 0 } byTools)
            {
                var iconRow = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
                foreach (var bt in byTools.Take(3))
                {
                    var ico = UiKit.BrandImage(bt.Tool, 14);
                    ico.Margin = new Thickness(0, 0, 5, 0);
                    iconRow.Children.Add(ico);
                }
                DockPanel.SetDock(iconRow, Dock.Left);
                leftTitle.Children.Add(iconRow);
            }
            var sessCountTxt = new TextBlock
            {
                Text = AppI18n.Tr($" · {item.TaskCount} 会话"),
                FontFamily = UiKit.AppFont,
                FontSize = 11.5,
                Foreground = UiKit.MutedBrush,
                TextWrapping = TextWrapping.NoWrap,
                VerticalAlignment = VerticalAlignment.Center
            };
            DockPanel.SetDock(sessCountTxt, Dock.Right);
            leftTitle.Children.Add(sessCountTxt);

            var pName = UiKit.RawHeading(item.Project, 13.8);
            pName.TextWrapping = TextWrapping.NoWrap;
            pName.TextTrimming = TextTrimming.CharacterEllipsis;
            pName.VerticalAlignment = VerticalAlignment.Center;
            leftTitle.Children.Add(pName);
            Grid.SetColumn(leftTitle, 0);
            topGrid.Children.Add(leftTitle);

            var usdPart = item.WeekUsd is > 0 ? $" (≈ {UsageFormatting.Usd(item.WeekUsd)})" : "";
            var hitPart = item.CacheHitPercent.HasValue ? $" · 命中 {UsageFormatting.Percentage(item.CacheHitPercent)}" : "";
            var rightStats = new TextBlock
            {
                Text = AppI18n.Tr($"7 日 {UsageFormatting.CompactTokens(item.WeekTokens)}{usdPart}{hitPart} · 今日 {UsageFormatting.CompactTokens(item.TodayTokens)} ({UsageFormatting.Percentage(item.SharePercent)})"),
                FontFamily = UiKit.MonoFont,
                FontSize = 11.4,
                FontWeight = FontWeights.SemiBold,
                Foreground = UiKit.TextBrush,
                VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(12, 0, 0, 0)
            };
            Grid.SetColumn(rightStats, 1);
            topGrid.Children.Add(rightStats);
            rowWrap.Children.Add(topGrid);

            var relFillPct = Math.Clamp((double)item.WeekTokens / maxWeekTokens * 100.0, 4.0, 100.0);
            var barOuter = new Grid { Height = 6.5 };
            barOuter.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(relFillPct, GridUnitType.Star) });
            barOuter.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(Math.Max(0.0, 100.0 - relFillPct), GridUnitType.Star) });

            var segBar = new Grid();
            var toolsList = item.ByTool is { Count: > 0 } bts ? bts : [];
            if (toolsList.Count > 0)
            {
                for (var ti = 0; ti < toolsList.Count; ti++)
                {
                    var bt = toolsList[ti];
                    var w = Math.Max(1.0, bt.WeekTokens);
                    segBar.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(w, GridUnitType.Star) });
                    var segBrush = bt.Tool switch
                    {
                        "codex" => UiKit.CodexInkBrush,
                        "claude" => UiKit.ClaudeInkBrush,
                        "antigravity" => UiKit.AgyInkBrush,
                        _ => UiKit.AccentBrush
                    };
                    var segBd = new Border
                    {
                        Background = segBrush,
                        CornerRadius = new CornerRadius(
                            ti == 0 ? 3.2 : 0,
                            ti == toolsList.Count - 1 ? 3.2 : 0,
                            ti == toolsList.Count - 1 ? 3.2 : 0,
                            ti == 0 ? 3.2 : 0),
                        Margin = new Thickness(ti > 0 ? 1 : 0, 0, 0, 0),
                        ToolTip = $"{MonitorTask.BrandFor(bt.Tool)}：7 日 {UsageFormatting.CompactTokens(bt.WeekTokens)} Token"
                    };
                    Grid.SetColumn(segBd, ti);
                    segBar.Children.Add(segBd);
                }
            }
            else
            {
                segBar.Children.Add(new Border { Background = UiKit.AccentBrush, CornerRadius = new CornerRadius(3.2) });
            }

            var trackBg = new Border
            {
                Background = UiKit.SoftBrush,
                CornerRadius = new CornerRadius(3.2)
            };
            Grid.SetColumnSpan(trackBg, 2);
            barOuter.Children.Add(trackBg);
            Grid.SetColumn(segBar, 0);
            barOuter.Children.Add(segBar);
            rowWrap.Children.Add(barOuter);

            stack.Children.Add(rowWrap);
        }
        return UiKit.Card(stack, 18, UiKit.CardRadius);
    }
}
