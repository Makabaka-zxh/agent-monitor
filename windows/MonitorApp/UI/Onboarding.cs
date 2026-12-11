using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Shell;
using System.Windows.Threading;
using MonitorApp.Core;

namespace MonitorApp.UI;

/// <summary>
/// First-run guide for the Windows desktop: value proposition, feature tour and the three setup steps
/// (deploy the service, connect this computer by phone QR, install the Android app) with looping
/// vector animations. Skippable on every page and replayable from the Account page.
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

    /// <summary>Static, non-modal rendering of one guide page for the UI self-test screenshots.</summary>
    public static FrameworkElement BuildSelfTestVisual(int index)
    {
        var p = Pages[Math.Clamp(index, 0, Pages.Length - 1)];
        var stack = new StackPanel { Margin = new Thickness(30, 24, 30, 24) };
        stack.Children.Add(new OnboardingScene { Scene = p.Scene, Height = 250, Margin = new Thickness(0, 0, 0, 10) });
        var title = UiKit.RawHeading(AppI18n.Tr(p.Title), 24);
        title.TextAlignment = TextAlignment.Center;
        stack.Children.Add(title);
        var body = UiKit.RawBody(AppI18n.Tr(p.Body), 14, UiKit.MutedBrush);
        body.TextAlignment = TextAlignment.Center;
        body.Margin = new Thickness(0, 10, 0, 0);
        stack.Children.Add(body);
        return new Border { Background = UiKit.CanvasBrush, Child = stack };
    }

    public static void Show(Window owner, Action? onGetStarted = null)
    {
        var win = new Window
        {
            Owner = owner,
            Topmost = owner.Topmost,
            Title = AppI18n.Tr("新手引导"),
            Width = 600,
            Height = 640,
            WindowStartupLocation = WindowStartupLocation.CenterOwner,
            ResizeMode = ResizeMode.NoResize,
            ShowInTaskbar = false,
            UseLayoutRounding = true,
            Background = UiKit.CanvasBrush,
            Foreground = UiKit.TextBrush,
            FontFamily = UiKit.AppFont
        };
        WindowChrome.SetWindowChrome(win, new WindowChrome
        {
            CaptionHeight = 0,
            ResizeBorderThickness = new Thickness(0),
            GlassFrameThickness = new Thickness(1),
            CornerRadius = new CornerRadius(8),
            UseAeroCaptionButtons = false
        });
        win.SourceInitialized += (_, _) =>
        {
            if (DwmInterop.ApplyWindowStyling(win, UiKit.IsDark, transientAcrylic: true))
                win.Background = UiKit.MicaCanvasBrush;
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
        var scene = new OnboardingScene { Height = 250, Margin = new Thickness(0, 6, 0, 10) };
        var title = UiKit.RawHeading("", 24);
        title.TextAlignment = TextAlignment.Center;
        title.HorizontalAlignment = HorizontalAlignment.Center;
        var body = UiKit.RawBody("", 14, UiKit.MutedBrush);
        body.TextAlignment = TextAlignment.Center;
        body.MaxWidth = 470;
        body.Margin = new Thickness(0, 10, 0, 0);
        body.HorizontalAlignment = HorizontalAlignment.Center;
        var extra = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Center, Margin = new Thickness(0, 14, 0, 0) };
        var dots = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center };
        var contentPanel = new StackPanel();
        contentPanel.Children.Add(scene);
        contentPanel.Children.Add(title);
        contentPanel.Children.Add(body);
        contentPanel.Children.Add(extra);

        var backBtn = UiKit.SecondaryButton("上一步", () => { }, textBrush: UiKit.MutedBrush);
        var nextBtn = UiKit.PrimaryButton("下一步", () => { });
        var nextHost = new ContentControl { Content = nextBtn };
        var backHost = new ContentControl { Content = backBtn };

        void Bind(bool forward)
        {
            var p = Pages[page];
            title.Text = AppI18n.Tr(p.Title);
            body.Text = AppI18n.Tr(p.Body);
            scene.Scene = p.Scene;
            extra.Children.Clear();
            if (p.Scene == Scene.Server)
                extra.Children.Add(UiKit.LinkButton("查看部署指南", () => MonitorController.OpenBrowserUrl(FeedbackChannel.DeploymentGuide)));
            else if (p.Scene == Scene.Phone)
                extra.Children.Add(UiKit.LinkButton("打开下载页", () => MonitorController.OpenBrowserUrl(FeedbackChannel.Releases)));

            dots.Children.Clear();
            for (var i = 0; i < Pages.Length; i++)
            {
                dots.Children.Add(new Border
                {
                    Width = i == page ? 20 : 7,
                    Height = 7,
                    CornerRadius = new CornerRadius(3.5),
                    Margin = new Thickness(3.5, 0, 3.5, 0),
                    Background = i == page ? UiKit.AccentBrush : UiKit.MutedBrush,
                    Opacity = i == page ? 1.0 : 0.35
                });
            }

            var last = page == Pages.Length - 1;
            nextHost.Content = UiKit.PrimaryButton(last ? "开始使用" : page == 0 ? "开始了解" : "下一步", () =>
            {
                if (page < Pages.Length - 1) { page++; Bind(true); }
                else { startRequested = true; win.Close(); }
            });
            backHost.Content = page == 0
                ? UiKit.SecondaryButton("跳过", () => win.Close(), textBrush: UiKit.MutedBrush)
                : UiKit.SecondaryButton("上一步", () => { page--; Bind(false); }, textBrush: UiKit.MutedBrush);

            if (SystemParameters.ClientAreaAnimation)
            {
                var tt = new TranslateTransform(forward ? 28 : -28, 0);
                contentPanel.RenderTransform = tt;
                contentPanel.Opacity = 0;
                var ease = new CubicEase { EasingMode = EasingMode.EaseOut };
                tt.BeginAnimation(TranslateTransform.XProperty, new DoubleAnimation(0, TimeSpan.FromMilliseconds(260)) { EasingFunction = ease });
                contentPanel.BeginAnimation(UIElement.OpacityProperty, new DoubleAnimation(1, TimeSpan.FromMilliseconds(260)) { EasingFunction = ease });
            }
        }

        var root = new DockPanel { Margin = new Thickness(30, 22, 30, 24), LastChildFill = true };
        var top = new DockPanel { Margin = new Thickness(0, 0, 36, 4) };
        var brandRow = new StackPanel { Orientation = Orientation.Horizontal };
        brandRow.Children.Add(UiKit.BrandImage("app", 24));
        var name = UiKit.RawHeading("Monitor", 15);
        name.Margin = new Thickness(8, 0, 0, 0);
        name.VerticalAlignment = VerticalAlignment.Center;
        brandRow.Children.Add(name);
        top.Children.Add(brandRow);
        DockPanel.SetDock(top, Dock.Top);
        root.Children.Add(top);

        var bottom = new Grid { Margin = new Thickness(0, 14, 0, 0) };
        bottom.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        bottom.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        bottom.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        backHost.HorizontalAlignment = HorizontalAlignment.Left;
        Grid.SetColumn(backHost, 0);
        bottom.Children.Add(backHost);
        Grid.SetColumn(dots, 1);
        bottom.Children.Add(dots);
        nextHost.HorizontalAlignment = HorizontalAlignment.Right;
        Grid.SetColumn(nextHost, 2);
        bottom.Children.Add(nextHost);
        DockPanel.SetDock(bottom, Dock.Bottom);
        root.Children.Add(bottom);
        root.Children.Add(contentPanel);

        var shell = new Grid();
        shell.Children.Add(root);
        var closeBtn = UiKit.WindowsCloseButton(win.Close, "关闭 (Esc)");
        closeBtn.HorizontalAlignment = HorizontalAlignment.Right;
        closeBtn.VerticalAlignment = VerticalAlignment.Top;
        closeBtn.Margin = new Thickness(0, 10, 10, 0);
        shell.Children.Add(closeBtn);

        win.PreviewKeyDown += (_, e) =>
        {
            if (e.Key == Key.Escape) { e.Handled = true; win.Close(); }
            else if (e.Key == Key.Right && page < Pages.Length - 1) { e.Handled = true; page++; Bind(true); }
            else if (e.Key == Key.Left && page > 0) { e.Handled = true; page--; Bind(false); }
        };
        win.Closed += (_, _) => scene.Stop();

        Bind(true);
        win.Content = new Border
        {
            BorderBrush = UiKit.GlassRimBrush,
            BorderThickness = new Thickness(1),
            Child = UiKit.AmbientStage(shell, compact: true)
        };
        win.ShowDialog();
        if (startRequested) onGetStarted?.Invoke();
    }
}

/// <summary>Looping vector illustration; draws a single calm frame when client-area animations are disabled.</summary>
public sealed class OnboardingScene : FrameworkElement
{
    private readonly DispatcherTimer _timer;
    private readonly DateTime _start = DateTime.UtcNow;
    private Onboarding.Scene _scene;
    private double _t = 0.62;

    public OnboardingScene()
    {
        _timer = new DispatcherTimer(DispatcherPriority.Render) { Interval = TimeSpan.FromMilliseconds(33) };
        _timer.Tick += (_, _) =>
        {
            _t = ((DateTime.UtcNow - _start).TotalMilliseconds % 3600.0) / 3600.0;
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
    private static SolidColorBrush Alpha(SolidColorBrush b, byte a) { var c = b.Color; var r = new SolidColorBrush(Color.FromArgb(a, c.R, c.G, c.B)); r.Freeze(); return r; }

    protected override void OnRender(DrawingContext dc)
    {
        base.OnRender(dc);
        var cx = ActualWidth / 2;
        var cy = ActualHeight / 2;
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

    private static void DrawLaptop(DrawingContext dc, double cx, double cy, double w, SolidColorBrush accent)
    {
        var h = w * 0.62;
        var screen = new Rect(cx - w / 2, cy - h / 2, w, h);
        dc.DrawRoundedRectangle(UiKit.SurfaceBrush, new Pen(Alpha(UiKit.TextBrush, 150), 2), screen, 7, 7);
        var inner = screen; inner.Inflate(-5, -5);
        dc.DrawRoundedRectangle(Alpha(accent, 40), null, inner, 4, 4);
        var baseGeo = new StreamGeometry();
        using (var g = baseGeo.Open())
        {
            g.BeginFigure(new Point(cx - w * 0.6, cy + h / 2 + 8), true, true);
            g.LineTo(new Point(cx + w * 0.6, cy + h / 2 + 8), true, false);
            g.LineTo(new Point(cx + w * 0.5, cy + h / 2 + 2), true, false);
            g.LineTo(new Point(cx - w * 0.5, cy + h / 2 + 2), true, false);
        }
        baseGeo.Freeze();
        dc.DrawGeometry(Alpha(UiKit.TextBrush, 150), null, baseGeo);
    }

    private static Rect DrawPhone(DrawingContext dc, double cx, double cy, double h)
    {
        var w = h * 0.52;
        var frame = new Rect(cx - w / 2, cy - h / 2, w, h);
        dc.DrawRoundedRectangle(UiKit.SurfaceBrush, new Pen(UiKit.TextBrush, 2.4), frame, 16, 16);
        dc.DrawRoundedRectangle(Alpha(UiKit.TextBrush, 170), null, new Rect(cx - 14, frame.Top + 7, 28, 4), 2, 2);
        return new Rect(frame.Left + 7, frame.Top + 16, w - 14, h - 26);
    }

    private static void DrawCheck(DrawingContext dc, double cx, double cy, double r, double progress, SolidColorBrush color)
    {
        dc.DrawEllipse(color, null, new Point(cx, cy), r * Ease(Clamp(progress * 1.6)), r * Ease(Clamp(progress * 1.6)));
        if (progress <= 0.25) return;
        var p = Clamp((progress - 0.25) / 0.6);
        var pen = new Pen(Brushes.White, r * 0.22) { StartLineCap = PenLineCap.Round, EndLineCap = PenLineCap.Round, LineJoin = PenLineJoin.Round };
        var a = new Point(cx - r * 0.42, cy + r * 0.02);
        var b = new Point(cx - r * 0.1, cy + r * 0.34);
        var e = new Point(cx + r * 0.46, cy - r * 0.3);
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

    private static void DrawText(DrawingContext dc, string text, double size, Brush brush, Point center)
    {
        var ft = new FormattedText(text, System.Globalization.CultureInfo.InvariantCulture, FlowDirection.LeftToRight,
            new Typeface(UiKit.AppFont, FontStyles.Normal, FontWeights.SemiBold, FontStretches.Normal), size, brush, 1.0);
        dc.DrawText(ft, new Point(center.X - ft.Width / 2, center.Y - ft.Height / 2));
    }

    private void DrawWelcome(DrawingContext dc, double cx, double cy)
    {
        var tints = new[] { UiKit.CodexInkBrush, UiKit.ClaudeInkBrush, UiKit.AgyInkBrush };
        var laptops = new[] { new Point(cx - 150, cy - 30), new Point(cx + 150, cy - 30), new Point(cx, cy - 92) };
        var dash = new Pen(Alpha(UiKit.MutedBrush, 110), 1.6) { DashStyle = new DashStyle(new double[] { 3, 3 }, 0) };
        var target = new Point(cx, cy + 10);
        foreach (var p in laptops) dc.DrawLine(dash, p, target);
        for (var i = 0; i < 3; i++) DrawLaptop(dc, laptops[i].X, laptops[i].Y, i == 2 ? 64 : 80, tints[i]);
        var screen = DrawPhone(dc, cx, cy + 34, 150);
        for (var i = 0; i < 3; i++)
        {
            var local = (_t + i / 3.0) % 1.0;
            var e = Ease(local);
            dc.DrawEllipse(tints[i], null, new Point(laptops[i].X + (target.X - laptops[i].X) * e, laptops[i].Y + (target.Y - laptops[i].Y) * e), 4.5, 4.5);
            var top = screen.Top + 8 + i * 28;
            var card = new Rect(screen.Left + 4, top, screen.Width - 8, 22);
            var glow = local > 0.85 ? (local - 0.85) / 0.15 : 0;
            dc.DrawRoundedRectangle(Alpha(tints[i], (byte)(36 + glow * 90)), null, card, 6, 6);
            dc.DrawEllipse(tints[i], null, new Point(card.Left + 10, card.Top + 11), 4, 4);
            dc.DrawRoundedRectangle(Alpha(UiKit.TextBrush, 110), null, new Rect(card.Left + 20, card.Top + 9, card.Width - 30, 4), 2, 2);
        }
    }

    private void DrawFeatures(DrawingContext dc, double cx, double cy)
    {
        var screen = DrawPhone(dc, cx, cy, 236);
        var user = Ease(Phase(_t, 0.02, 0.14));
        if (user > 0)
            dc.DrawRoundedRectangle(Alpha(UiKit.AccentBrush, (byte)(230 * user)), null, new Rect(screen.Right - 78, screen.Top + 12 + (1 - user) * 10, 72, 24), 10, 10);
        var assistant = Ease(Phase(_t, 0.18, 0.32));
        if (assistant > 0)
        {
            var r = new Rect(screen.Left + 6, screen.Top + 44, screen.Width - 36, 38);
            dc.DrawRoundedRectangle(Alpha(UiKit.SoftBrush, (byte)(255 * assistant)), null, r, 10, 10);
            for (var i = 0; i < 2; i++)
                dc.DrawRoundedRectangle(Alpha(UiKit.TextBrush, (byte)(110 * assistant)), null, new Rect(r.Left + 10, r.Top + 10 + i * 12, r.Width - 24 - i * 20, 4), 2, 2);
        }
        var tool = Ease(Phase(_t, 0.34, 0.46));
        if (tool > 0)
        {
            var r = new Rect(screen.Left + 6, screen.Top + 90, screen.Width - 12, 30);
            dc.DrawRoundedRectangle(Alpha(UiKit.LiveCyanBrush, (byte)(40 * tool)), null, r, 8, 8);
            var progress = Phase(_t, 0.4, 0.7);
            dc.DrawRoundedRectangle(UiKit.LiveCyanBrush, null, new Rect(r.Left + 8, r.Bottom - 9, Math.Max(0.1, (r.Width - 16) * progress), 4), 2, 2);
            DrawText(dc, ">_ npm test", 9, UiKit.LiveCyanBrush, new Point(r.Left + 36, r.Top + 9));
        }
        var drop = Ease(Phase(_t, 0.55, 0.68));
        if (drop > 0)
        {
            var top = screen.Top - 26 + drop * 40;
            var r = new Rect(screen.Left - 6, top, screen.Width + 12, 40);
            dc.DrawRoundedRectangle(UiKit.SurfaceBrush, new Pen(UiKit.GateAmberBrush, 1.6), r, 14, 14);
            dc.DrawEllipse(UiKit.GateAmberBrush, null, new Point(r.Left + 16, r.Top + 20), 5, 5);
            var approved = _t > 0.8;
            var pill = new Rect(r.Right - 46, r.Top + 11, 36, 18);
            dc.DrawRoundedRectangle(approved ? UiKit.OkEmeraldBrush : Alpha(UiKit.OkEmeraldBrush, 70), null, pill, 9, 9);
            if (approved) DrawCheck(dc, pill.Left + 18, pill.Top + 9, 7, Phase(_t, 0.8, 0.92), UiKit.OkEmeraldBrush);
            dc.DrawRoundedRectangle(Alpha(UiKit.TextBrush, 120), null, new Rect(r.Left + 28, r.Top + 18, r.Width - 84, 4), 2, 2);
        }
    }

    private void DrawServer(DrawingContext dc, double cx, double cy)
    {
        var left = cx - 150; var right = cx + 150;
        var dash = new Pen(Alpha(UiKit.AccentBrush, 150), 1.8) { DashStyle = new DashStyle(new double[] { 3, 3 }, -_t * 20) };
        dc.DrawLine(dash, new Point(left + 42, cy), new Point(cx - 40, cy));
        dc.DrawLine(dash, new Point(cx + 40, cy), new Point(right - 26, cy));
        DrawLaptop(dc, left, cy - 6, 80, UiKit.CodexInkBrush);
        DrawPhone(dc, right, cy, 100);
        var box = new Rect(cx - 38, cy - 56, 76, 112);
        dc.DrawRoundedRectangle(UiKit.SurfaceBrush, new Pen(UiKit.TextBrush, 2.2), box, 10, 10);
        for (var i = 0; i < 3; i++)
        {
            var slot = new Rect(box.Left + 8, box.Top + 12 + i * 32, box.Width - 16, 22);
            dc.DrawRoundedRectangle(UiKit.SoftBrush, null, slot, 5, 5);
            var on = ((int)(_t * 12) + i) % 3 != 0;
            dc.DrawEllipse(on ? UiKit.OkEmeraldBrush : Alpha(UiKit.OkEmeraldBrush, 60), null, new Point(slot.Right - 9, slot.Top + 11), 3.5, 3.5);
        }
        var pulse = (_t * 2) % 1.0;
        dc.DrawEllipse(UiKit.AccentBrush, null, new Point(left + 42 + (cx - 40 - left - 42) * pulse, cy), 4, 4);
        dc.DrawEllipse(UiKit.AccentBrush, null, new Point(right - 26 - (right - 26 - cx - 40) * pulse, cy), 4, 4);
        var badge = new Rect(cx - 30, box.Top - 30, 60, 22);
        dc.DrawRoundedRectangle(UiKit.OkEmeraldBrush, null, badge, 11, 11);
        DrawText(dc, "HTTPS", 11, Brushes.White, new Point(cx, badge.Top + 11));
    }

    private static void DrawQr(DrawingContext dc, Rect area)
    {
        const int cells = 9;
        var cell = Math.Min(area.Width, area.Height) / cells;
        var ox = area.Left + (area.Width - cell * cells) / 2;
        var oy = area.Top + (area.Height - cell * cells) / 2;
        var ink = new SolidColorBrush(Color.FromRgb(0x1C, 0x24, 0x30));
        int[] bits = { 0x1F3, 0x105, 0x175, 0x0B5, 0x14A, 0x1A9, 0x076, 0x0C3, 0x1D5 };
        for (var y = 0; y < cells; y++)
        for (var x = 0; x < cells; x++)
        {
            var finder = (x < 3 && y < 3) || (x > 5 && y < 3) || (x < 3 && y > 5);
            var on = finder ? !(x % 6 == 1 && y % 6 == 1) : ((bits[y] >> x) & 1) == 1;
            if (on) dc.DrawRectangle(ink, null, new Rect(ox + x * cell, oy + y * cell, cell * 0.88, cell * 0.88));
        }
    }

    private void DrawPair(DrawingContext dc, double cx, double cy)
    {
        var laptopX = cx - 80;
        DrawLaptop(dc, laptopX, cy - 10, 170, UiKit.AccentBrush);
        var qrArea = new Rect(laptopX - 32, cy - 50, 64, 64);
        dc.DrawRoundedRectangle(Brushes.White, null, new Rect(qrArea.Left - 4, qrArea.Top - 4, qrArea.Width + 8, qrArea.Height + 8), 4, 4);
        DrawQr(dc, qrArea);
        var slide = Ease(Phase(_t, 0.02, 0.32));
        var phoneX = cx + 170 - slide * 64;
        var screen = DrawPhone(dc, phoneX, cy + 8, 170);
        if (_t <= 0.72)
        {
            var pen = new Pen(UiKit.AccentBrush, 2.4) { StartLineCap = PenLineCap.Round, EndLineCap = PenLineCap.Round };
            var f = new Rect(screen.Left + 8, screen.Top + 26, screen.Width - 16, screen.Width - 16);
            const double s = 14;
            dc.DrawLine(pen, f.TopLeft, new Point(f.Left + s, f.Top)); dc.DrawLine(pen, f.TopLeft, new Point(f.Left, f.Top + s));
            dc.DrawLine(pen, f.TopRight, new Point(f.Right - s, f.Top)); dc.DrawLine(pen, f.TopRight, new Point(f.Right, f.Top + s));
            dc.DrawLine(pen, f.BottomLeft, new Point(f.Left + s, f.Bottom)); dc.DrawLine(pen, f.BottomLeft, new Point(f.Left, f.Bottom - s));
            dc.DrawLine(pen, f.BottomRight, new Point(f.Right - s, f.Bottom)); dc.DrawLine(pen, f.BottomRight, new Point(f.Right, f.Bottom - s));
            var scan = Phase(_t, 0.34, 0.7);
            if (scan > 0)
            {
                var sweep = scan < 0.5 ? scan * 2 : (1 - scan) * 2;
                var y = f.Top + 4 + (f.Height - 8) * sweep;
                dc.DrawLine(new Pen(UiKit.OkEmeraldBrush, 2), new Point(f.Left + 4, y), new Point(f.Right - 4, y));
                dc.DrawLine(new Pen(Alpha(UiKit.OkEmeraldBrush, 90), 1.2), new Point(screen.Left, screen.Top + screen.Height / 2), new Point(qrArea.Right + 8, cy - 18));
            }
        }
        else
        {
            var p = Phase(_t, 0.72, 0.9);
            var start = laptopX + 86;
            dc.DrawLine(new Pen(UiKit.OkEmeraldBrush, 2.4), new Point(start, cy - 10), new Point(start + (phoneX - 46 - start) * Ease(p), cy - 10));
            dc.DrawEllipse(Alpha(UiKit.OkEmeraldBrush, (byte)(70 * (1 - p))), null, new Point(phoneX, screen.Top + 56), 20 + p * 26, 20 + p * 26);
            DrawCheck(dc, phoneX, screen.Top + 56, 20, p, UiKit.OkEmeraldBrush);
        }
    }

    private void DrawPhoneInstall(DrawingContext dc, double cx, double cy)
    {
        var screen = DrawPhone(dc, cx, cy - 10, 190);
        var progress = Ease(Phase(_t, 0.05, 0.7));
        var done = _t > 0.72;
        var mid = new Point(screen.Left + screen.Width / 2, screen.Top + 60);
        if (!done)
        {
            var bob = Math.Sin(_t * Math.PI * 4) * 4;
            var pen = new Pen(UiKit.AccentBrush, 4) { StartLineCap = PenLineCap.Round, EndLineCap = PenLineCap.Round };
            dc.DrawLine(pen, new Point(mid.X, mid.Y - 22 + bob), new Point(mid.X, mid.Y + 10 + bob));
            dc.DrawLine(pen, new Point(mid.X - 12, mid.Y - 2 + bob), new Point(mid.X, mid.Y + 10 + bob));
            dc.DrawLine(pen, new Point(mid.X + 12, mid.Y - 2 + bob), new Point(mid.X, mid.Y + 10 + bob));
        }
        else DrawCheck(dc, mid.X, mid.Y, 20, Phase(_t, 0.72, 0.88), UiKit.OkEmeraldBrush);
        var track = new Rect(screen.Left + 12, screen.Top + 104, screen.Width - 24, 6);
        dc.DrawRoundedRectangle(Alpha(UiKit.MutedBrush, 70), null, track, 3, 3);
        dc.DrawRoundedRectangle(done ? UiKit.OkEmeraldBrush : UiKit.AccentBrush, null, new Rect(track.Left, track.Top, Math.Max(0.1, track.Width * progress), track.Height), 3, 3);
        var labels = new[] { "Android", "Google Play" };
        var firstActive = ((int)(_t * 2)) % 2 == 0;
        for (var i = 0; i < 2; i++)
        {
            var x = cx + (i == 0 ? -64 : 64);
            var chip = new Rect(x - 52, cy + 96, 104, 26);
            var active = (i == 0) == firstActive;
            dc.DrawRoundedRectangle(active ? Alpha(UiKit.AccentBrush, 46) : UiKit.SoftBrush, null, chip, 13, 13);
            DrawText(dc, labels[i], 12, active ? UiKit.AccentBrush : UiKit.MutedBrush, new Point(x, chip.Top + 13));
        }
    }

    private void DrawReady(DrawingContext dc, double cx, double cy)
    {
        var tints = new[] { UiKit.CodexInkBrush, UiKit.ClaudeInkBrush, UiKit.AgyInkBrush };
        dc.DrawEllipse(null, new Pen(Alpha(UiKit.MutedBrush, 70), 1.4), new Point(cx, cy), 100, 55);
        for (var i = 0; i < 3; i++)
        {
            var angle = (_t + i / 3.0) * Math.PI * 2;
            dc.DrawEllipse(tints[i], null, new Point(cx + Math.Cos(angle) * 100, cy + Math.Sin(angle) * 55), 8, 8);
        }
        var p = SystemParameters.ClientAreaAnimation ? Phase(_t, 0, 0.35) : 1;
        DrawCheck(dc, cx, cy, 46, p, UiKit.AccentBrush);
    }
}
