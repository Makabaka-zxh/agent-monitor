using System.Globalization;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Media.Effects;
using System.Windows.Shell;
using System.Windows.Threading;
using MonitorApp.Core;

namespace MonitorApp.UI;

/// <summary>
/// First-run guide for the Windows desktop: opaque high-contrast modal card with a dedicated
/// hero preview stage, product-UI illustrations, and balanced single/two-line typography.
/// </summary>
public static class Onboarding
{
    public enum Scene { Welcome, Features, Server, Pair, Phone, Ready }

    private static readonly (string Title, string Body, Scene Scene)[] Pages =
    {
        ("欢迎使用 Monitor", "在桌面上统一查看所有电脑的 AI 编程任务，离开座位后也能用手机继续跟进。", Scene.Welcome),
        ("离开电脑，也不错过进度", "实时查看对话流与代码变更，远程回复、回答提问、单次批准操作；实况通知会提醒等待处理的任务。", Scene.Features),
        ("第 1 步：部署你的服务", "在一台常开的电脑或服务器上运行 Monitor 服务，并通过 HTTPS 地址访问。所有数据只保存在你自己的服务器上。", Scene.Server),
        ("第 2 步：连接这台电脑", "填写服务器地址后，登录页会显示二维码。用手机 Monitor 扫一下即可登录并连接这台电脑；手机首次使用时也会自动填好服务器地址。", Scene.Pair),
        ("第 3 步：安装手机 App", "在 Android 手机上安装 Monitor，随时接收实况通知，远程回复与审批。", Scene.Phone),
        ("一切就绪", "填写服务器地址即可开始使用。之后可随时在「我的 → 帮助与反馈」重新打开本引导。", Scene.Ready),
    };

    public static int PageCount => Pages.Length;

    public static SolidColorBrush SolidSurfaceBg() => SolidModalBg();
    public static SolidColorBrush SolidSurfaceRim() => SolidModalRim();

    private static SolidColorBrush SolidModalBg()
    {
        var b = new SolidColorBrush(UiKit.IsDark
            ? Color.FromRgb(0x13, 0x18, 0x20)
            : Color.FromRgb(0xFF, 0xFF, 0xFF));
        b.Freeze();
        return b;
    }

    private static SolidColorBrush SolidModalRim()
    {
        var b = new SolidColorBrush(UiKit.IsDark
            ? Color.FromRgb(0x25, 0x30, 0x3E)
            : Color.FromRgb(0xE2, 0xE8, 0xF0));
        b.Freeze();
        return b;
    }

    private static Brush StageBackground()
    {
        var g = new LinearGradientBrush
        {
            StartPoint = new Point(0, 0),
            EndPoint = new Point(1, 1)
        };
        if (UiKit.IsDark)
        {
            g.GradientStops.Add(new GradientStop(Color.FromRgb(0x0C, 0x11, 0x17), 0.0));
            g.GradientStops.Add(new GradientStop(Color.FromRgb(0x13, 0x1B, 0x25), 0.55));
            g.GradientStops.Add(new GradientStop(Color.FromRgb(0x10, 0x17, 0x21), 1.0));
        }
        else
        {
            g.GradientStops.Add(new GradientStop(Color.FromRgb(0xF2, 0xF6, 0xFB), 0.0));
            g.GradientStops.Add(new GradientStop(Color.FromRgb(0xE9, 0xF0, 0xF8), 0.55));
            g.GradientStops.Add(new GradientStop(Color.FromRgb(0xEF, 0xF4, 0xFA), 1.0));
        }
        g.Freeze();
        return g;
    }

    private static SolidColorBrush StageBorderBrush()
    {
        var b = new SolidColorBrush(UiKit.IsDark
            ? Color.FromRgb(0x21, 0x2C, 0x3A)
            : Color.FromRgb(0xDC, 0xE5, 0xF0));
        b.Freeze();
        return b;
    }

    private static Border BuildStageContainer(OnboardingScene scene)
    {
        return new Border
        {
            Height = 222,
            CornerRadius = new CornerRadius(14),
            Background = StageBackground(),
            BorderBrush = StageBorderBrush(),
            BorderThickness = new Thickness(1),
            ClipToBounds = true,
            Child = scene
        };
    }

    /// <summary>Static, non-modal rendering of one guide page for the UI self-test screenshots.</summary>
    public static FrameworkElement BuildSelfTestVisual(int index)
    {
        var idx = Math.Clamp(index, 0, Pages.Length - 1);
        var p = Pages[idx];

        var root = new Grid { Background = SolidModalBg() };
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        root.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });

        var header = new DockPanel { Margin = new Thickness(24, 16, 20, 12) };
        var brand = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        brand.Children.Add(UiKit.BrandImage("app", 22));
        var brandName = UiKit.RawHeading("Monitor", 14.5);
        brandName.Margin = new Thickness(8, 0, 10, 0);
        brandName.VerticalAlignment = VerticalAlignment.Center;
        brand.Children.Add(brandName);
        brand.Children.Add(BuildStepBadge(idx));
        header.Children.Add(brand);
        Grid.SetRow(header, 0);
        root.Children.Add(header);

        var stageBox = BuildStageContainer(new OnboardingScene { Scene = p.Scene });
        stageBox.Margin = new Thickness(24, 0, 24, 0);
        Grid.SetRow(stageBox, 1);
        root.Children.Add(stageBox);

        var textStack = new StackPanel
        {
            Margin = new Thickness(32, 16, 32, 0),
            HorizontalAlignment = HorizontalAlignment.Center
        };
        var title = UiKit.RawHeading(AppI18n.Tr(p.Title), 20);
        title.TextAlignment = TextAlignment.Center;
        title.HorizontalAlignment = HorizontalAlignment.Center;
        textStack.Children.Add(title);

        var body = UiKit.RawBody(AppI18n.Tr(p.Body), 13.5, UiKit.MutedBrush);
        body.TextAlignment = TextAlignment.Center;
        body.LineHeight = 20.5;
        body.MaxWidth = 548;
        body.Margin = new Thickness(0, 8, 0, 0);
        body.HorizontalAlignment = HorizontalAlignment.Center;
        textStack.Children.Add(body);

        if (p.Scene == Scene.Server || p.Scene == Scene.Phone)
        {
            var extraLink = UiKit.LinkButton(p.Scene == Scene.Server ? "查看部署指南" : "打开下载页", () => { });
            extraLink.HorizontalAlignment = HorizontalAlignment.Center;
            extraLink.Margin = new Thickness(0, 8, 0, 0);
            textStack.Children.Add(extraLink);
        }

        Grid.SetRow(textStack, 2);
        root.Children.Add(textStack);

        var footer = new Grid { Margin = new Thickness(26, 8, 26, 20) };
        footer.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        footer.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        footer.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

        var leftBtn = idx == 0
            ? UiKit.LinkButton("跳过", () => { })
            : UiKit.SecondaryButton("上一步", () => { }, textBrush: UiKit.MutedBrush);
        leftBtn.HorizontalAlignment = HorizontalAlignment.Left;
        leftBtn.VerticalAlignment = VerticalAlignment.Center;
        Grid.SetColumn(leftBtn, 0);
        footer.Children.Add(leftBtn);

        var dots = BuildDotsPanel(idx);
        Grid.SetColumn(dots, 1);
        footer.Children.Add(dots);

        var last = idx == Pages.Length - 1;
        var nextBtn = UiKit.PrimaryButton(last ? "开始使用" : idx == 0 ? "开始了解" : "下一步", () => { });
        nextBtn.MinWidth = 104;
        nextBtn.HorizontalAlignment = HorizontalAlignment.Right;
        Grid.SetColumn(nextBtn, 2);
        footer.Children.Add(nextBtn);

        Grid.SetRow(footer, 3);
        root.Children.Add(footer);

        return new Border
        {
            BorderBrush = SolidModalRim(),
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(12),
            Background = SolidModalBg(),
            Child = root
        };
    }

    private static Border BuildStepBadge(int page)
    {
        var txt = UiKit.RawBody($"{page + 1} / {Pages.Length}", 11.5, UiKit.MutedBrush);
        txt.FontWeight = FontWeights.Medium;
        return new Border
        {
            Background = UiKit.SoftBrush,
            CornerRadius = new CornerRadius(9),
            Padding = new Thickness(8, 2, 8, 2),
            VerticalAlignment = VerticalAlignment.Center,
            Child = txt
        };
    }

    private static StackPanel BuildDotsPanel(int activePage)
    {
        var dots = new StackPanel
        {
            Orientation = Orientation.Horizontal,
            HorizontalAlignment = HorizontalAlignment.Center,
            VerticalAlignment = VerticalAlignment.Center
        };
        for (var i = 0; i < Pages.Length; i++)
        {
            var active = i == activePage;
            dots.Children.Add(new Border
            {
                Width = active ? 20 : 6,
                Height = 6,
                CornerRadius = new CornerRadius(3),
                Margin = new Thickness(3, 0, 3, 0),
                Background = active ? UiKit.AccentBrush : UiKit.MutedBrush,
                Opacity = active ? 1.0 : 0.30
            });
        }
        return dots;
    }

    public static void Show(Window owner, Action? onGetStarted = null)
    {
        var modalBg = SolidModalBg();
        var win = new Window
        {
            Owner = owner,
            Topmost = owner.Topmost,
            Title = AppI18n.Tr("新手引导"),
            Width = 660,
            Height = 488,
            WindowStartupLocation = WindowStartupLocation.CenterOwner,
            ResizeMode = ResizeMode.NoResize,
            ShowInTaskbar = false,
            UseLayoutRounding = true,
            SnapsToDevicePixels = true,
            Background = modalBg,
            Foreground = UiKit.TextBrush,
            FontFamily = UiKit.AppFont
        };
        WindowChrome.SetWindowChrome(win, new WindowChrome
        {
            CaptionHeight = 0,
            ResizeBorderThickness = new Thickness(0),
            GlassFrameThickness = new Thickness(1),
            CornerRadius = new CornerRadius(12),
            UseAeroCaptionButtons = false
        });
        win.SourceInitialized += (_, _) =>
        {
            // Apply rounded corners & dark/light window frame while keeping an opaque surface so background wallpaper never bleeds through.
            DwmInterop.ApplyWindowStyling(win, UiKit.IsDark, transientAcrylic: false);
            win.Background = SolidModalBg();
        };
        win.MouseLeftButtonDown += (_, e) =>
        {
            if (e.ButtonState == MouseButtonState.Pressed && e.OriginalSource is not Button)
            {
                try { win.DragMove(); } catch { }
            }
        };

        var page = 0;
        var startRequested = false;

        var stepText = UiKit.RawBody("1 / 6", 11.5, UiKit.MutedBrush);
        stepText.FontWeight = FontWeights.Medium;
        var stepPill = new Border
        {
            Background = UiKit.SoftBrush,
            CornerRadius = new CornerRadius(9),
            Padding = new Thickness(8, 2, 8, 2),
            VerticalAlignment = VerticalAlignment.Center,
            Child = stepText
        };

        var scene = new OnboardingScene();
        var stageBox = BuildStageContainer(scene);
        stageBox.Margin = new Thickness(24, 0, 24, 0);

        var title = UiKit.RawHeading("", 20);
        title.TextAlignment = TextAlignment.Center;
        title.HorizontalAlignment = HorizontalAlignment.Center;

        var body = UiKit.RawBody("", 13.5, UiKit.MutedBrush);
        body.TextAlignment = TextAlignment.Center;
        body.LineHeight = 20.5;
        body.MaxWidth = 548;
        body.Margin = new Thickness(0, 8, 0, 0);
        body.HorizontalAlignment = HorizontalAlignment.Center;

        var extra = new StackPanel
        {
            Orientation = Orientation.Horizontal,
            HorizontalAlignment = HorizontalAlignment.Center,
            Margin = new Thickness(0, 8, 0, 0),
            MinHeight = 22
        };

        var textPanel = new StackPanel
        {
            Margin = new Thickness(32, 16, 32, 0),
            HorizontalAlignment = HorizontalAlignment.Center
        };
        textPanel.Children.Add(title);
        textPanel.Children.Add(body);
        textPanel.Children.Add(extra);

        var animatedCenter = new StackPanel();
        animatedCenter.Children.Add(stageBox);
        animatedCenter.Children.Add(textPanel);

        var dotsHost = new ContentControl { HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center };
        var backHost = new ContentControl { HorizontalAlignment = HorizontalAlignment.Left, VerticalAlignment = VerticalAlignment.Center };
        var nextHost = new ContentControl { HorizontalAlignment = HorizontalAlignment.Right, VerticalAlignment = VerticalAlignment.Center };

        void Bind(bool forward, bool animate)
        {
            var p = Pages[page];
            stepText.Text = $"{page + 1} / {Pages.Length}";
            title.Text = AppI18n.Tr(p.Title);
            body.Text = AppI18n.Tr(p.Body);
            scene.Scene = p.Scene;

            extra.Children.Clear();
            if (p.Scene == Scene.Server)
                extra.Children.Add(UiKit.LinkButton("查看部署指南", () => MonitorController.OpenBrowserUrl(FeedbackChannel.DeploymentGuide)));
            else if (p.Scene == Scene.Phone)
                extra.Children.Add(UiKit.LinkButton("打开下载页", () => MonitorController.OpenBrowserUrl(FeedbackChannel.Releases)));

            dotsHost.Content = BuildDotsPanel(page);

            var last = page == Pages.Length - 1;
            var primary = UiKit.PrimaryButton(last ? "开始使用" : page == 0 ? "开始了解" : "下一步", () =>
            {
                if (page < Pages.Length - 1) { page++; Bind(true, true); }
                else { startRequested = true; win.Close(); }
            });
            primary.MinWidth = 104;
            nextHost.Content = primary;

            if (page == 0)
            {
                backHost.Content = UiKit.LinkButton("跳过", () => win.Close());
            }
            else
            {
                var leftRow = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
                leftRow.Children.Add(UiKit.SecondaryButton("上一步", () => { page--; Bind(false, true); }, textBrush: UiKit.MutedBrush));
                if (!last)
                {
                    var skipLink = UiKit.LinkButton("跳过", () => win.Close());
                    skipLink.Margin = new Thickness(12, 0, 0, 0);
                    skipLink.VerticalAlignment = VerticalAlignment.Center;
                    leftRow.Children.Add(skipLink);
                }
                backHost.Content = leftRow;
            }

            if (animate && SystemParameters.ClientAreaAnimation)
            {
                var tt = new TranslateTransform(forward ? 20 : -20, 0);
                animatedCenter.RenderTransform = tt;
                animatedCenter.Opacity = 0;
                var ease = new CubicEase { EasingMode = EasingMode.EaseOut };
                tt.BeginAnimation(TranslateTransform.XProperty, new DoubleAnimation(0, TimeSpan.FromMilliseconds(220)) { EasingFunction = ease });
                animatedCenter.BeginAnimation(UIElement.OpacityProperty, new DoubleAnimation(1, TimeSpan.FromMilliseconds(220)) { EasingFunction = ease });
            }
        }

        var layout = new Grid { Background = modalBg };
        layout.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        layout.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        layout.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });

        var header = new Grid { Margin = new Thickness(24, 14, 14, 10) };
        var brandRow = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        brandRow.Children.Add(UiKit.BrandImage("app", 22));
        var name = UiKit.RawHeading("Monitor", 14.5);
        name.Margin = new Thickness(8, 0, 10, 0);
        name.VerticalAlignment = VerticalAlignment.Center;
        brandRow.Children.Add(name);
        brandRow.Children.Add(stepPill);
        header.Children.Add(brandRow);

        var closeBtn = UiKit.WindowsCloseButton(win.Close, "关闭 (Esc)");
        closeBtn.HorizontalAlignment = HorizontalAlignment.Right;
        closeBtn.VerticalAlignment = VerticalAlignment.Center;
        header.Children.Add(closeBtn);
        Grid.SetRow(header, 0);
        layout.Children.Add(header);

        Grid.SetRow(animatedCenter, 1);
        layout.Children.Add(animatedCenter);

        var footer = new Grid { Margin = new Thickness(26, 6, 26, 20) };
        footer.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        footer.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        footer.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        Grid.SetColumn(backHost, 0);
        footer.Children.Add(backHost);
        Grid.SetColumn(dotsHost, 1);
        footer.Children.Add(dotsHost);
        Grid.SetColumn(nextHost, 2);
        footer.Children.Add(nextHost);
        Grid.SetRow(footer, 2);
        layout.Children.Add(footer);

        win.PreviewKeyDown += (_, e) =>
        {
            if (e.Key == Key.Escape) { e.Handled = true; win.Close(); }
            else if (e.Key == Key.Right && page < Pages.Length - 1) { e.Handled = true; page++; Bind(true, true); }
            else if (e.Key == Key.Left && page > 0) { e.Handled = true; page--; Bind(false, true); }
        };
        win.Closed += (_, _) => scene.Stop();

        Bind(true, false);

        win.Content = new Border
        {
            Background = modalBg,
            BorderBrush = SolidModalRim(),
            BorderThickness = new Thickness(1),
            Child = layout
        };
        win.ShowDialog();

        if (startRequested) onGetStarted?.Invoke();
    }

    /// <summary>
    /// Creates an inline step-by-step onboarding view hosted directly inside MainWindow's compact setup window
    /// (no secondary popup window), sliding seamlessly into the Sign-In step on completion.
    /// </summary>
    public static InlineOnboardingView CreateInline(int initialPage, Action<int>? onPageChanged, Action onCompleted)
    {
        return new InlineOnboardingView(Pages, BuildStageContainer, BuildDotsPanel, initialPage, onPageChanged, onCompleted);
    }
}

public sealed class InlineOnboardingView : ContentControl
{
    private readonly (string Title, string Body, Onboarding.Scene Scene)[] _pages;
    private readonly Func<OnboardingScene, Border> _stageFactory;
    private readonly Func<int, StackPanel> _dotsFactory;
    private readonly Action<int>? _onPageChanged;
    private readonly Action _onCompleted;
    private readonly OnboardingScene _scene = new();
    private readonly StackPanel _animatedCenter = new();
    private readonly TextBlock _title;
    private readonly TextBlock _body;
    private readonly StackPanel _extra;
    private readonly ContentControl _backHost = new() { HorizontalAlignment = HorizontalAlignment.Left, VerticalAlignment = VerticalAlignment.Center };
    private readonly ContentControl _dotsHost = new() { HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center };
    private readonly ContentControl _nextHost = new() { HorizontalAlignment = HorizontalAlignment.Right, VerticalAlignment = VerticalAlignment.Center };
    private int _page;

    public int CurrentPage => _page;

    internal InlineOnboardingView(
        (string Title, string Body, Onboarding.Scene Scene)[] pages,
        Func<OnboardingScene, Border> stageFactory,
        Func<int, StackPanel> dotsFactory,
        int initialPage,
        Action<int>? onPageChanged,
        Action onCompleted)
    {
        _pages = pages;
        _stageFactory = stageFactory;
        _dotsFactory = dotsFactory;
        _page = Math.Clamp(initialPage, 0, pages.Length - 1);
        _onPageChanged = onPageChanged;
        _onCompleted = onCompleted;

        HorizontalContentAlignment = HorizontalAlignment.Stretch;
        VerticalContentAlignment = VerticalAlignment.Stretch;
        Focusable = false;

        var stageBox = _stageFactory(_scene);
        stageBox.Height = 216;
        stageBox.Margin = new Thickness(24, 6, 24, 0);

        _title = UiKit.RawHeading("", 20);
        _title.TextAlignment = TextAlignment.Center;
        _title.HorizontalAlignment = HorizontalAlignment.Center;

        _body = UiKit.RawBody("", 13.5, UiKit.MutedBrush);
        _body.TextAlignment = TextAlignment.Center;
        _body.LineHeight = 20.5;
        _body.MaxWidth = 548;
        _body.Margin = new Thickness(0, 8, 0, 0);
        _body.HorizontalAlignment = HorizontalAlignment.Center;

        _extra = new StackPanel
        {
            Orientation = Orientation.Horizontal,
            HorizontalAlignment = HorizontalAlignment.Center,
            Margin = new Thickness(0, 8, 0, 0),
            MinHeight = 22
        };

        var textPanel = new StackPanel
        {
            Margin = new Thickness(32, 16, 32, 0),
            HorizontalAlignment = HorizontalAlignment.Center
        };
        textPanel.Children.Add(_title);
        textPanel.Children.Add(_body);
        textPanel.Children.Add(_extra);

        _animatedCenter.Children.Add(stageBox);
        _animatedCenter.Children.Add(textPanel);

        var footer = new Grid { Margin = new Thickness(26, 6, 26, 20) };
        footer.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        footer.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        footer.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        Grid.SetColumn(_backHost, 0);
        footer.Children.Add(_backHost);
        Grid.SetColumn(_dotsHost, 1);
        footer.Children.Add(_dotsHost);
        Grid.SetColumn(_nextHost, 2);
        footer.Children.Add(_nextHost);

        var root = new Grid { Background = Brushes.Transparent };
        root.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        Grid.SetRow(_animatedCenter, 0);
        root.Children.Add(_animatedCenter);
        Grid.SetRow(footer, 1);
        root.Children.Add(footer);

        Content = root;
        Unloaded += (_, _) => _scene.Stop();

        Bind(forward: true, animate: false);
    }

    public void StepForward()
    {
        if (_page < _pages.Length - 1)
        {
            _page++;
            Bind(forward: true, animate: true);
        }
        else
        {
            Finish();
        }
    }

    public void StepBackward()
    {
        if (_page > 0)
        {
            _page--;
            Bind(forward: false, animate: true);
        }
    }

    public void Skip() => Finish();

    private void Finish()
    {
        _scene.Stop();
        _onCompleted();
    }

    private void Bind(bool forward, bool animate)
    {
        var p = _pages[_page];
        _title.Text = AppI18n.Tr(p.Title);
        _body.Text = AppI18n.Tr(p.Body);
        _scene.Scene = p.Scene;

        _extra.Children.Clear();
        if (p.Scene == Onboarding.Scene.Server)
            _extra.Children.Add(UiKit.LinkButton("查看部署指南", () => MonitorController.OpenBrowserUrl(FeedbackChannel.DeploymentGuide)));
        else if (p.Scene == Onboarding.Scene.Phone)
            _extra.Children.Add(UiKit.LinkButton("打开下载页", () => MonitorController.OpenBrowserUrl(FeedbackChannel.Releases)));

        _dotsHost.Content = _dotsFactory(_page);

        var last = _page == _pages.Length - 1;
        var primary = UiKit.PrimaryButton(last ? "开始使用" : _page == 0 ? "开始了解" : "下一步", StepForward);
        primary.MinWidth = 108;
        _nextHost.Content = primary;

        if (_page == 0)
        {
            _backHost.Content = UiKit.LinkButton("跳过", Skip);
        }
        else
        {
            var leftRow = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            leftRow.Children.Add(UiKit.SecondaryButton("上一步", StepBackward, textBrush: UiKit.MutedBrush));
            if (!last)
            {
                var skipLink = UiKit.LinkButton("跳过", Skip);
                skipLink.Margin = new Thickness(12, 0, 0, 0);
                skipLink.VerticalAlignment = VerticalAlignment.Center;
                leftRow.Children.Add(skipLink);
            }
            _backHost.Content = leftRow;
        }

        _onPageChanged?.Invoke(_page);

        if (animate && SystemParameters.ClientAreaAnimation)
        {
            var tt = new TranslateTransform(forward ? 24 : -24, 0);
            _animatedCenter.RenderTransform = tt;
            _animatedCenter.Opacity = 0;
            var ease = new CubicEase { EasingMode = EasingMode.EaseOut };
            tt.BeginAnimation(TranslateTransform.XProperty, new DoubleAnimation(0, TimeSpan.FromMilliseconds(220)) { EasingFunction = ease });
            _animatedCenter.BeginAnimation(UIElement.OpacityProperty, new DoubleAnimation(1, TimeSpan.FromMilliseconds(220)) { EasingFunction = ease });
        }
    }
}

/// <summary>
/// Product-UI preview illustrations inside the rounded hero stage.
/// Draws clean miniature workbench cards, live diff/approval banners, and QR pairing flows.
/// </summary>
public sealed class OnboardingScene : FrameworkElement
{
    private readonly DispatcherTimer _timer;
    private readonly DateTime _start = DateTime.UtcNow;
    private Onboarding.Scene _scene;
    private double _t = 0.58;

    public OnboardingScene()
    {
        _timer = new DispatcherTimer(DispatcherPriority.Render) { Interval = TimeSpan.FromMilliseconds(33) };
        _timer.Tick += (_, _) =>
        {
            _t = ((DateTime.UtcNow - _start).TotalMilliseconds % 3800.0) / 3800.0;
            InvalidateVisual();
        };
        Loaded += (_, _) => { if (SystemParameters.ClientAreaAnimation) _timer.Start(); };
        Unloaded += (_, _) => _timer.Stop();
        IsHitTestVisible = false;
    }

    public Onboarding.Scene Scene
    {
        get => _scene;
        set { _scene = value; InvalidateVisual(); }
    }

    public void Stop() => _timer.Stop();

    private static double Clamp(double v) => Math.Max(0, Math.Min(1, v));
    private static double Phase(double t, double a, double b) => Clamp((t - a) / (b - a));
    private static double Ease(double x) => 1 - Math.Pow(1 - x, 3);

    private static SolidColorBrush Rgb(byte r, byte g, byte b)
    {
        var br = new SolidColorBrush(Color.FromRgb(r, g, b));
        br.Freeze();
        return br;
    }

    private static SolidColorBrush Rgba(byte a, byte r, byte g, byte b)
    {
        var br = new SolidColorBrush(Color.FromArgb(a, r, g, b));
        br.Freeze();
        return br;
    }

    private static SolidColorBrush Alpha(SolidColorBrush b, byte a)
    {
        var c = b.Color;
        return Rgba(a, c.R, c.G, c.B);
    }

    private static SolidColorBrush CardFill() => UiKit.IsDark ? Rgb(0x18, 0x20, 0x2B) : Rgb(0xFF, 0xFF, 0xFF);
    private static SolidColorBrush CardSubFill() => UiKit.IsDark ? Rgb(0x13, 0x1A, 0x23) : Rgb(0xF6, 0xF8, 0xFC);
    private static SolidColorBrush CardRim() => UiKit.IsDark ? Rgb(0x2A, 0x37, 0x47) : Rgb(0xD8, 0xE1, 0xEC);
    private static SolidColorBrush BarInk() => UiKit.IsDark ? Rgba(0xD8, 0xE2, 0xE8, 0xF0) : Rgba(0xD8, 0x1E, 0x29, 0x3B);
    private static SolidColorBrush MutedBar() => UiKit.IsDark ? Rgba(0x70, 0x94, 0xA3, 0xB8) : Rgba(0x78, 0x64, 0x74, 0x8B);

    private static void DrawElevatedCard(DrawingContext dc, Rect r, double radius, Brush fill, Brush border, double borderWidth = 1.0)
    {
        var shadowAlpha = (byte)(UiKit.IsDark ? 80 : 22);
        dc.DrawRoundedRectangle(Rgba(shadowAlpha, 0x08, 0x10, 0x1D), null, new Rect(r.Left, r.Top + 4, r.Width, r.Height), radius + 1, radius + 1);
        dc.DrawRoundedRectangle(Rgba((byte)(shadowAlpha / 2), 0x08, 0x10, 0x1D), null, new Rect(r.Left - 1, r.Top + 2, r.Width + 2, r.Height + 2), radius + 2, radius + 2);
        dc.DrawRoundedRectangle(fill, new Pen(border, borderWidth), r, radius, radius);
    }

    private static void DrawAmbientGlow(DrawingContext dc, double cx, double cy)
    {
        var glow = new RadialGradientBrush
        {
            Center = new Point(0.5, 0.5),
            GradientOrigin = new Point(0.5, 0.5),
            RadiusX = 0.5,
            RadiusY = 0.5
        };
        var c = UiKit.AccentBrush.Color;
        glow.GradientStops.Add(new GradientStop(Color.FromArgb((byte)(UiKit.IsDark ? 42 : 30), c.R, c.G, c.B), 0.0));
        glow.GradientStops.Add(new GradientStop(Color.FromArgb(0, c.R, c.G, c.B), 1.0));
        glow.Freeze();
        dc.DrawEllipse(glow, null, new Point(cx, cy), 220, 115);
    }

    private static void DrawText(DrawingContext dc, string text, double size, Brush brush, Point center, bool bold = true)
    {
        var ft = new FormattedText(
            text,
            CultureInfo.InvariantCulture,
            FlowDirection.LeftToRight,
            new Typeface(UiKit.AppFont, FontStyles.Normal, bold ? FontWeights.SemiBold : FontWeights.Medium, FontStretches.Normal),
            size,
            brush,
            1.0);
        dc.DrawText(ft, new Point(center.X - ft.Width / 2, center.Y - ft.Height / 2));
    }

    private static void DrawCheck(DrawingContext dc, double cx, double cy, double r, double progress, SolidColorBrush color)
    {
        var scale = Ease(Clamp(progress * 1.6));
        dc.DrawEllipse(color, null, new Point(cx, cy), r * scale, r * scale);
        if (progress <= 0.22) return;
        var p = Clamp((progress - 0.22) / 0.62);
        var pen = new Pen(Brushes.White, Math.Max(1.8, r * 0.20))
        {
            StartLineCap = PenLineCap.Round,
            EndLineCap = PenLineCap.Round,
            LineJoin = PenLineJoin.Round
        };
        var a = new Point(cx - r * 0.40, cy + r * 0.02);
        var b = new Point(cx - r * 0.08, cy + r * 0.34);
        var e = new Point(cx + r * 0.44, cy - r * 0.28);
        if (p < 0.4)
        {
            var q = p / 0.4;
            dc.DrawLine(pen, a, new Point(a.X + (b.X - a.X) * q, a.Y + (b.Y - a.Y) * q));
        }
        else
        {
            var q = (p - 0.4) / 0.6;
            dc.DrawLine(pen, a, b);
            dc.DrawLine(pen, b, new Point(b.X + (e.X - b.X) * q, b.Y + (e.Y - b.Y) * q));
        }
    }

    protected override void OnRender(DrawingContext dc)
    {
        base.OnRender(dc);
        if (ActualWidth <= 0 || ActualHeight <= 0) return;
        var cx = ActualWidth / 2;
        var cy = ActualHeight / 2;
        DrawAmbientGlow(dc, cx, cy);
        switch (_scene)
        {
            case Onboarding.Scene.Welcome: DrawWelcome(dc, cx, cy); break;
            case Onboarding.Scene.Features: DrawFeatures(dc, cx, cy); break;
            case Onboarding.Scene.Server: DrawServer(dc, cx, cy); break;
            case Onboarding.Scene.Pair: DrawPair(dc, cx, cy); break;
            case Onboarding.Scene.Phone: DrawPhoneInstall(dc, cx, cy); break;
            default: DrawReady(dc, cx, cy); break;
        }
    }

    /// <summary>Page 1: Miniature Desktop Workbench window + synchronized Mobile Companion card.</summary>
    private void DrawWelcome(DrawingContext dc, double cx, double cy)
    {
        var tints = new[] { UiKit.CodexInkBrush, UiKit.ClaudeInkBrush, UiKit.AgyInkBrush };
        var labels = new[] { "C", "A", "G" };
        var activeIdx = (int)(_t * 3.0) % 3;

        // 1) Miniature Desktop Workbench Window (left)
        var desk = new Rect(cx - 216, cy - 81, 286, 162);
        DrawElevatedCard(dc, desk, 12, CardFill(), CardRim(), 1.2);

        // Window titlebar chrome
        var headerRect = new Rect(desk.Left + 1, desk.Top + 1, desk.Width - 2, 24);
        dc.DrawRoundedRectangle(CardSubFill(), null, headerRect, 11, 11);
        dc.DrawRectangle(CardSubFill(), null, new Rect(desk.Left + 1, desk.Top + 14, desk.Width - 2, 11));
        dc.DrawLine(new Pen(CardRim(), 1), new Point(desk.Left, desk.Top + 25), new Point(desk.Right, desk.Top + 25));

        for (var d = 0; d < 3; d++)
            dc.DrawEllipse(MutedBar(), null, new Point(desk.Left + 13 + d * 9, desk.Top + 13), 2.6, 2.6);

        var livePill = new Rect(desk.Right - 56, desk.Top + 6, 46, 13);
        dc.DrawRoundedRectangle(Alpha(UiKit.OkEmeraldBrush, 34), null, livePill, 6.5, 6.5);
        dc.DrawEllipse(UiKit.OkEmeraldBrush, null, new Point(livePill.Left + 8, livePill.Top + 6.5), 2.5, 2.5);
        dc.DrawRoundedRectangle(Alpha(UiKit.OkEmeraldBrush, 190), null, new Rect(livePill.Left + 15, livePill.Top + 5, 23, 3), 1.5, 1.5);

        // Left navigation rail inside desktop window
        var railWidth = 52.0;
        dc.DrawLine(new Pen(CardRim(), 1), new Point(desk.Left + railWidth, desk.Top + 25), new Point(desk.Left + railWidth, desk.Bottom - 1));
        for (var n = 0; n < 4; n++)
        {
            var navRect = new Rect(desk.Left + 8, desk.Top + 34 + n * 22, railWidth - 16, 14);
            if (n == 0)
            {
                dc.DrawRoundedRectangle(Alpha(UiKit.AccentBrush, 36), null, navRect, 5, 5);
                dc.DrawRoundedRectangle(UiKit.AccentBrush, null, new Rect(navRect.Left + 5, navRect.Top + 5, navRect.Width - 10, 4), 2, 2);
            }
            else
            {
                dc.DrawRoundedRectangle(MutedBar(), null, new Rect(navRect.Left + 5, navRect.Top + 5.5, navRect.Width - 12, 3), 1.5, 1.5);
            }
        }

        // 3 AI Task Cards inside desktop workbench
        var listLeft = desk.Left + railWidth + 12;
        var listWidth = desk.Width - railWidth - 24;
        for (var i = 0; i < 3; i++)
        {
            var row = new Rect(listLeft, desk.Top + 34 + i * 40, listWidth, 34);
            var isHot = i == activeIdx;
            var rowFill = isHot ? Alpha(tints[i], (byte)(UiKit.IsDark ? 34 : 22)) : CardSubFill();
            var rowBorder = isHot ? Alpha(tints[i], 140) : CardRim();
            dc.DrawRoundedRectangle(rowFill, new Pen(rowBorder, 1), row, 8, 8);

            // Tool icon badge
            var badge = new Rect(row.Left + 8, row.Top + 8, 18, 18);
            dc.DrawRoundedRectangle(Alpha(tints[i], 42), null, badge, 5, 5);
            DrawText(dc, labels[i], 9.5, tints[i], new Point(badge.Left + 9, badge.Top + 9));

            // Task title & metadata lines
            dc.DrawRoundedRectangle(BarInk(), null, new Rect(row.Left + 33, row.Top + 10, 102 - i * 11, 4.5), 2.2, 2.2);
            dc.DrawRoundedRectangle(MutedBar(), null, new Rect(row.Left + 33, row.Top + 19.5, 66 + (i % 2) * 14, 3.5), 1.7, 1.7);

            // Status pill on right
            var st = new Rect(row.Right - 42, row.Top + 10, 34, 14);
            var stColor = i == 1 ? UiKit.GateAmberBrush : tints[i];
            dc.DrawRoundedRectangle(Alpha(stColor, 36), null, st, 7, 7);
            dc.DrawEllipse(stColor, null, new Point(st.Left + 8, st.Top + 7), 2.4, 2.4);
            dc.DrawRoundedRectangle(Alpha(stColor, 190), null, new Rect(st.Left + 14, st.Top + 5.5, 14, 3), 1.5, 1.5);
        }

        // 2) Synchronized Mobile Companion Card (spaced cleanly on the right)
        var phone = new Rect(cx + 96, cy - 77, 116, 158);
        DrawElevatedCard(dc, phone, 18, CardFill(), UiKit.IsDark ? Rgb(0x3B, 0x4C, 0x61) : Rgb(0x33, 0x41, 0x55), 2.0);
        dc.DrawRoundedRectangle(MutedBar(), null, new Rect(phone.Left + phone.Width / 2 - 14, phone.Top + 7, 28, 3.5), 1.7, 1.7);

        for (var i = 0; i < 3; i++)
        {
            var mCard = new Rect(phone.Left + 8, phone.Top + 20 + i * 38, phone.Width - 16, 32);
            var isHot = i == activeIdx;
            dc.DrawRoundedRectangle(
                isHot ? Alpha(tints[i], (byte)(UiKit.IsDark ? 42 : 26)) : CardSubFill(),
                new Pen(isHot ? Alpha(tints[i], 150) : CardRim(), 1),
                mCard, 8, 8);
            dc.DrawEllipse(tints[i], null, new Point(mCard.Left + 10, mCard.Top + 11), 3.5, 3.5);
            dc.DrawRoundedRectangle(BarInk(), null, new Rect(mCard.Left + 18, mCard.Top + 9, mCard.Width - 26, 4), 2, 2);
            dc.DrawRoundedRectangle(MutedBar(), null, new Rect(mCard.Left + 18, mCard.Top + 18, mCard.Width - 40, 3.2), 1.6, 1.6);
        }

        // Bottom mini dock inside phone
        var dock = new Rect(phone.Left + 20, phone.Bottom - 17, phone.Width - 40, 9);
        dc.DrawRoundedRectangle(CardSubFill(), new Pen(CardRim(), 0.8), dock, 4.5, 4.5);

        // Clean sync bridge between desktop & phone without overlapping card contents
        var bridgeY = cy;
        var bridgePen = new Pen(Alpha(UiKit.AccentBrush, 110), 1.5) { DashStyle = new DashStyle(new double[] { 2.5, 2.5 }, 0) };
        dc.DrawLine(bridgePen, new Point(desk.Right + 2, bridgeY), new Point(phone.Left - 2, bridgeY));
        var syncPill = new Rect(cx + 65, bridgeY - 11, 36, 22);
        DrawElevatedCard(dc, syncPill, 11, UiKit.AccentBrush, UiKit.AccentBrush, 0);
        DrawText(dc, "⇄", 12, UiKit.OnAccentBrush, new Point(syncPill.Left + 18, syncPill.Top + 10.5));
    }

    /// <summary>Page 2: Live Stream, Git Diff card & Floating One-Tap Approval card.</summary>
    private void DrawFeatures(DrawingContext dc, double cx, double cy)
    {
        var streamCard = new Rect(cx - 196, cy - 78, 256, 156);
        DrawElevatedCard(dc, streamCard, 12, CardFill(), CardRim(), 1.2);

        // User prompt bubble
        var prompt = new Rect(streamCard.Right - 122, streamCard.Top + 12, 108, 22);
        dc.DrawRoundedRectangle(Alpha(UiKit.AccentBrush, 36), null, prompt, 8, 8);
        dc.DrawRoundedRectangle(UiKit.AccentBrush, null, new Rect(prompt.Left + 10, prompt.Top + 9, prompt.Width - 20, 4), 2, 2);

        // Assistant response lines
        dc.DrawRoundedRectangle(BarInk(), null, new Rect(streamCard.Left + 14, streamCard.Top + 44, 180, 4.5), 2.2, 2.2);
        dc.DrawRoundedRectangle(MutedBar(), null, new Rect(streamCard.Left + 14, streamCard.Top + 54, 142, 4), 2, 2);

        // Git Diff hunk preview box
        var diff = new Rect(streamCard.Left + 12, streamCard.Top + 70, streamCard.Width - 24, 74);
        dc.DrawRoundedRectangle(CardSubFill(), new Pen(CardRim(), 1), diff, 8, 8);
        DrawText(dc, "git diff · src/app.ts", 9.5, UiKit.MutedBrush, new Point(diff.Left + 56, diff.Top + 12), bold: false);

        var delRow = new Rect(diff.Left + 8, diff.Top + 24, diff.Width - 16, 18);
        dc.DrawRoundedRectangle(Alpha(UiKit.DangerBrush, 28), null, delRow, 4, 4);
        DrawText(dc, "−", 11, UiKit.DangerBrush, new Point(delRow.Left + 9, delRow.Top + 9));
        dc.DrawRoundedRectangle(Alpha(UiKit.DangerBrush, 170), null, new Rect(delRow.Left + 20, delRow.Top + 7, 118, 4), 2, 2);

        var addRow = new Rect(diff.Left + 8, diff.Top + 46, diff.Width - 16, 18);
        dc.DrawRoundedRectangle(Alpha(UiKit.OkEmeraldBrush, 32), null, addRow, 4, 4);
        DrawText(dc, "+", 11, UiKit.OkEmeraldBrush, new Point(addRow.Left + 9, addRow.Top + 9));
        var grow = 0.45 + 0.55 * Ease(Phase(_t, 0.08, 0.52));
        dc.DrawRoundedRectangle(Alpha(UiKit.OkEmeraldBrush, 190), null, new Rect(addRow.Left + 20, addRow.Top + 7, 152 * grow, 4), 2, 2);

        // Floating Remote Approval Card on right
        var lift = Ease(Phase(_t, 0.12, 0.40));
        var gateCard = new Rect(cx + 22, cy - 34 + (1 - lift) * 10, 178, 92);
        var approved = _t >= 0.64;
        DrawElevatedCard(dc, gateCard, 12, CardFill(), approved ? UiKit.OkEmeraldBrush : UiKit.GateAmberBrush, 1.5);

        dc.DrawEllipse(approved ? UiKit.OkEmeraldBrush : UiKit.GateAmberBrush, null, new Point(gateCard.Left + 16, gateCard.Top + 18), 4.5, 4.5);
        dc.DrawRoundedRectangle(BarInk(), null, new Rect(gateCard.Left + 27, gateCard.Top + 15.5, 92, 4.5), 2.2, 2.2);
        dc.DrawRoundedRectangle(MutedBar(), null, new Rect(gateCard.Left + 14, gateCard.Top + 32, 136, 4), 2, 2);

        var approveBtn = new Rect(gateCard.Left + 14, gateCard.Bottom - 34, gateCard.Width - 28, 22);
        dc.DrawRoundedRectangle(approved ? UiKit.OkEmeraldBrush : UiKit.AccentBrush, null, approveBtn, 7, 7);
        if (approved)
            DrawCheck(dc, approveBtn.Left + approveBtn.Width / 2, approveBtn.Top + 11, 7.5, Phase(_t, 0.64, 0.86), UiKit.OkEmeraldBrush);
        else
            dc.DrawRoundedRectangle(UiKit.OnAccentBrush, null, new Rect(approveBtn.Left + approveBtn.Width / 2 - 22, approveBtn.Top + 9, 44, 4), 2, 2);
    }

    /// <summary>Page 3: Self-Hosted Private HTTPS Hub connecting Computers and Phone.</summary>
    private void DrawServer(DrawingContext dc, double cx, double cy)
    {
        var leftNode = new Rect(cx - 214, cy - 42, 108, 84);
        var hubNode = new Rect(cx - 56, cy - 58, 112, 116);
        var rightNode = new Rect(cx + 106, cy - 42, 108, 84);

        var dash = new Pen(Alpha(UiKit.AccentBrush, 130), 1.8) { DashStyle = new DashStyle(new double[] { 3, 3 }, -_t * 18) };
        dc.DrawLine(dash, new Point(leftNode.Right + 4, cy), new Point(hubNode.Left - 4, cy));
        dc.DrawLine(dash, new Point(hubNode.Right + 4, cy), new Point(rightNode.Left - 4, cy));

        var pulse = (_t * 1.8) % 1.0;
        dc.DrawEllipse(UiKit.OkEmeraldBrush, null, new Point(leftNode.Right + 6 + (hubNode.Left - leftNode.Right - 12) * pulse, cy), 4, 4);
        dc.DrawEllipse(UiKit.OkEmeraldBrush, null, new Point(hubNode.Right + 6 + (rightNode.Left - hubNode.Right - 12) * pulse, cy), 4, 4);

        // Left: Desktop node card
        DrawElevatedCard(dc, leftNode, 12, CardFill(), CardRim(), 1.2);
        dc.DrawRoundedRectangle(Alpha(UiKit.CodexInkBrush, 34), null, new Rect(leftNode.Left + 14, leftNode.Top + 14, 80, 38), 6, 6);
        dc.DrawRoundedRectangle(BarInk(), null, new Rect(leftNode.Left + 24, leftNode.Bottom - 18, 60, 4.5), 2.2, 2.2);

        // Center: Private HTTPS Server card
        DrawElevatedCard(dc, hubNode, 14, CardFill(), UiKit.AccentBrush, 1.5);
        var httpsPill = new Rect(cx - 32, hubNode.Top - 11, 64, 22);
        DrawElevatedCard(dc, httpsPill, 11, UiKit.OkEmeraldBrush, UiKit.OkEmeraldBrush, 0);
        DrawText(dc, "HTTPS", 10.5, Brushes.White, new Point(cx, httpsPill.Top + 11));

        for (var i = 0; i < 3; i++)
        {
            var slot = new Rect(hubNode.Left + 14, hubNode.Top + 20 + i * 28, hubNode.Width - 28, 20);
            dc.DrawRoundedRectangle(CardSubFill(), new Pen(CardRim(), 0.8), slot, 5, 5);
            dc.DrawRoundedRectangle(MutedBar(), null, new Rect(slot.Left + 8, slot.Top + 8, 42, 4), 2, 2);
            var on = ((int)(_t * 9) + i) % 3 != 0;
            dc.DrawEllipse(on ? UiKit.OkEmeraldBrush : Alpha(UiKit.OkEmeraldBrush, 70), null, new Point(slot.Right - 10, slot.Top + 10), 3.2, 3.2);
        }

        // Right: Phone node card
        DrawElevatedCard(dc, rightNode, 12, CardFill(), CardRim(), 1.2);
        dc.DrawRoundedRectangle(Alpha(UiKit.AgyInkBrush, 34), null, new Rect(rightNode.Left + 32, rightNode.Top + 12, 44, 44), 8, 8);
        dc.DrawRoundedRectangle(BarInk(), null, new Rect(rightNode.Left + 26, rightNode.Bottom - 18, 56, 4.5), 2.2, 2.2);
    }

    private static void DrawQr(DrawingContext dc, Rect area)
    {
        const int cells = 9;
        var cell = Math.Min(area.Width, area.Height) / cells;
        var ox = area.Left + (area.Width - cell * cells) / 2;
        var oy = area.Top + (area.Height - cell * cells) / 2;
        var ink = Rgb(0x16, 0x1E, 0x29);
        int[] bits = { 0x1F3, 0x105, 0x175, 0x0B5, 0x14A, 0x1A9, 0x076, 0x0C3, 0x1D5 };
        for (var y = 0; y < cells; y++)
        for (var x = 0; x < cells; x++)
        {
            var finder = (x < 3 && y < 3) || (x > 5 && y < 3) || (x < 3 && y > 5);
            var on = finder ? !(x % 6 == 1 && y % 6 == 1) : ((bits[y] >> x) & 1) == 1;
            if (on) dc.DrawRectangle(ink, null, new Rect(ox + x * cell, oy + y * cell, cell * 0.86, cell * 0.86));
        }
    }

    /// <summary>Page 4: Desktop Sign-In QR Card + Mobile Viewfinder Scan.</summary>
    private void DrawPair(DrawingContext dc, double cx, double cy)
    {
        var deskCard = new Rect(cx - 176, cy - 72, 184, 144);
        DrawElevatedCard(dc, deskCard, 12, CardFill(), CardRim(), 1.2);
        dc.DrawRoundedRectangle(BarInk(), null, new Rect(deskCard.Left + 52, deskCard.Top + 14, 80, 5), 2.5, 2.5);

        var qrBox = new Rect(deskCard.Left + 54, deskCard.Top + 30, 76, 76);
        dc.DrawRoundedRectangle(Brushes.White, new Pen(Rgb(0xE2, 0xE8, 0xF0), 1), qrBox, 8, 8);
        var qrInner = qrBox;
        qrInner.Inflate(-8, -8);
        DrawQr(dc, qrInner);
        dc.DrawRoundedRectangle(MutedBar(), null, new Rect(deskCard.Left + 44, deskCard.Bottom - 22, 96, 4), 2, 2);

        var slide = Ease(Phase(_t, 0.04, 0.34));
        var phoneX = cx + 118 - slide * 26;
        var phone = new Rect(phoneX - 50, cy - 76, 100, 152);
        DrawElevatedCard(dc, phone, 16, CardFill(), UiKit.IsDark ? Rgb(0x3B, 0x4C, 0x61) : Rgb(0x33, 0x41, 0x55), 2.0);
        dc.DrawRoundedRectangle(MutedBar(), null, new Rect(phoneX - 12, phone.Top + 7, 24, 3.2), 1.6, 1.6);

        var vf = new Rect(phone.Left + 15, phone.Top + 28, 70, 70);
        if (_t <= 0.70)
        {
            dc.DrawRoundedRectangle(CardSubFill(), null, vf, 10, 10);
            var pen = new Pen(UiKit.AccentBrush, 2.2) { StartLineCap = PenLineCap.Round, EndLineCap = PenLineCap.Round };
            const double s = 12;
            dc.DrawLine(pen, new Point(vf.Left, vf.Top + s), vf.TopLeft);
            dc.DrawLine(pen, vf.TopLeft, new Point(vf.Left + s, vf.Top));
            dc.DrawLine(pen, new Point(vf.Right - s, vf.Top), vf.TopRight);
            dc.DrawLine(pen, vf.TopRight, new Point(vf.Right, vf.Top + s));
            dc.DrawLine(pen, new Point(vf.Left, vf.Bottom - s), vf.BottomLeft);
            dc.DrawLine(pen, vf.BottomLeft, new Point(vf.Left + s, vf.Bottom));
            dc.DrawLine(pen, new Point(vf.Right - s, vf.Bottom), vf.BottomRight);
            dc.DrawLine(pen, vf.BottomRight, new Point(vf.Right, vf.Bottom - s));

            var scan = Phase(_t, 0.30, 0.68);
            var sweep = scan < 0.5 ? scan * 2 : (1 - scan) * 2;
            var y = vf.Top + 8 + (vf.Height - 16) * sweep;
            dc.DrawLine(new Pen(UiKit.OkEmeraldBrush, 2.2), new Point(vf.Left + 6, y), new Point(vf.Right - 6, y));
        }
        else
        {
            var p = Phase(_t, 0.70, 0.92);
            dc.DrawRoundedRectangle(Alpha(UiKit.OkEmeraldBrush, 26), null, vf, 10, 10);
            DrawCheck(dc, vf.Left + vf.Width / 2, vf.Top + vf.Height / 2, 18, p, UiKit.OkEmeraldBrush);
            var linkPen = new Pen(UiKit.OkEmeraldBrush, 2.2) { StartLineCap = PenLineCap.Round, EndLineCap = PenLineCap.Round };
            var startX = deskCard.Right + 6;
            var endX = startX + (phone.Left - 6 - startX) * Ease(p);
            dc.DrawLine(linkPen, new Point(startX, cy), new Point(endX, cy));
        }
        dc.DrawRoundedRectangle(MutedBar(), null, new Rect(phone.Left + 22, phone.Bottom - 26, 56, 4), 2, 2);
    }

    /// <summary>Page 5: Mobile App with Live Progress Notification Card.</summary>
    private void DrawPhoneInstall(DrawingContext dc, double cx, double cy)
    {
        var phone = new Rect(cx - 58, cy - 80, 116, 160);
        DrawElevatedCard(dc, phone, 18, CardFill(), UiKit.IsDark ? Rgb(0x3B, 0x4C, 0x61) : Rgb(0x33, 0x41, 0x55), 2.0);
        dc.DrawRoundedRectangle(MutedBar(), null, new Rect(cx - 14, phone.Top + 7, 28, 3.5), 1.7, 1.7);

        for (var i = 0; i < 2; i++)
        {
            var row = new Rect(phone.Left + 10, phone.Top + 84 + i * 32, phone.Width - 20, 26);
            dc.DrawRoundedRectangle(CardSubFill(), new Pen(CardRim(), 0.8), row, 7, 7);
            dc.DrawRoundedRectangle(MutedBar(), null, new Rect(row.Left + 8, row.Top + 11, row.Width - 20, 4), 2, 2);
        }

        // Elevated Live Update notification banner popping over the phone
        var drop = Ease(Phase(_t, 0.06, 0.34));
        var notif = new Rect(cx - 108, phone.Top + 18 + (1 - drop) * -10, 216, 56);
        DrawElevatedCard(dc, notif, 12, CardFill(), UiKit.AccentBrush, 1.4);

        var badge = new Rect(notif.Left + 12, notif.Top + 12, 22, 22);
        dc.DrawRoundedRectangle(Alpha(UiKit.CodexInkBrush, 38), null, badge, 6, 6);
        dc.DrawEllipse(UiKit.CodexInkBrush, null, new Point(badge.Left + 11, badge.Top + 11), 4.5, 4.5);

        dc.DrawRoundedRectangle(BarInk(), null, new Rect(notif.Left + 42, notif.Top + 14, 116, 4.5), 2.2, 2.2);
        dc.DrawRoundedRectangle(MutedBar(), null, new Rect(notif.Left + 42, notif.Top + 24, 82, 3.5), 1.7, 1.7);

        var track = new Rect(notif.Left + 12, notif.Bottom - 13, notif.Width - 24, 4.5);
        dc.DrawRoundedRectangle(CardSubFill(), null, track, 2.2, 2.2);
        var prog = 0.25 + 0.75 * Ease(Phase(_t, 0.20, 0.86));
        dc.DrawRoundedRectangle(UiKit.OkEmeraldBrush, null, new Rect(track.Left, track.Top, track.Width * prog, track.Height), 2.2, 2.2);
    }

    /// <summary>Page 6: Ready state with balanced halo & tool chips.</summary>
    private void DrawReady(DrawingContext dc, double cx, double cy)
    {
        dc.DrawEllipse(Alpha(UiKit.AccentBrush, (byte)(UiKit.IsDark ? 22 : 18)), new Pen(Alpha(UiKit.AccentBrush, 50), 1), new Point(cx, cy), 82, 82);
        dc.DrawEllipse(Alpha(UiKit.AccentBrush, (byte)(UiKit.IsDark ? 34 : 26)), null, new Point(cx, cy), 54, 54);
        DrawCheck(dc, cx, cy, 32, Phase(_t, 0.04, 0.45), UiKit.AccentBrush);

        var chips = new (string Label, SolidColorBrush Tint, Point Pos)[]
        {
            ("Codex", UiKit.CodexInkBrush, new Point(cx - 132, cy - 34)),
            ("Claude", UiKit.ClaudeInkBrush, new Point(cx + 132, cy - 34)),
            ("Antigravity", UiKit.AgyInkBrush, new Point(cx, cy + 72)),
        };
        foreach (var (label, tint, pos) in chips)
        {
            var w = label.Length > 7 ? 88.0 : 68.0;
            var pill = new Rect(pos.X - w / 2, pos.Y - 13, w, 26);
            DrawElevatedCard(dc, pill, 13, CardFill(), Alpha(tint, 130), 1.1);
            dc.DrawEllipse(tint, null, new Point(pill.Left + 12, pos.Y), 3.5, 3.5);
            DrawText(dc, label, 10.5, UiKit.TextBrush, new Point(pos.X + 5, pos.Y));
        }
    }
}
