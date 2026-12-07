using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Media.Effects;
using System.Windows.Media.Imaging;
using MonitorApp.Core;

namespace MonitorApp.UI;

/// <summary>
/// Monitor Family Liquid Glass Design System for Windows 11.
/// Shares exact typography (MiSans), specular Liquid Glass shaders (1:1 with Android NativeGlassNavigation),
/// precision geometry (20px card / 10px control), and Nordic Slate palette (#466987).
/// </summary>
public static class UiKit
{
    public const double CardRadius = 8.5;
    public const double PodRadius = 7.0;
    public const double ControlRadius = 6.5;

    public static readonly FontFamily AppFont = CreateMiSansFamily();
    public static readonly FontFamily MonoFont = new("Cascadia Mono, Consolas, Courier New");

    public static bool IsDark { get; private set; }
    public static string ActiveBackgroundMode { get; private set; } = "cloud";
    public static string ActiveWallpaperStyle { get; private set; } = "balanced";
    public static double ActiveWallpaperOpacity { get; private set; } = 0.48;
    public static double ActiveWallpaperBlur { get; private set; } = 10.0;
    public static BitmapSource? ActiveWallpaperImage { get; private set; }
    public static event Action? WallpaperVisualChanged;

    public static SolidColorBrush BgBrush { get; private set; } = null!;
    public static SolidColorBrush HeaderBrush { get; private set; } = null!;
    public static SolidColorBrush SidebarBrush { get; private set; } = null!;
    public static SolidColorBrush SurfaceBrush { get; private set; } = null!;
    public static SolidColorBrush SoftBrush { get; private set; } = null!;
    public static SolidColorBrush HoverBrush { get; private set; } = null!;
    public static SolidColorBrush LineBrush { get; private set; } = null!;
    public static SolidColorBrush TextBrush { get; private set; } = null!;
    public static SolidColorBrush MutedBrush { get; private set; } = null!;
    public static SolidColorBrush AccentBrush { get; private set; } = null!;
    public static SolidColorBrush AccentHoverBrush { get; private set; } = null!;
    public static SolidColorBrush OnAccentBrush { get; private set; } = null!;
    public static SolidColorBrush ClaudeInkBrush { get; private set; } = null!;
    public static SolidColorBrush CodexInkBrush { get; private set; } = null!;
    public static SolidColorBrush AgyInkBrush { get; private set; } = null!;
    public static SolidColorBrush LiveCyanBrush { get; private set; } = null!;
    public static SolidColorBrush GateAmberBrush { get; private set; } = null!;
    public static SolidColorBrush OkEmeraldBrush { get; private set; } = null!;
    public static SolidColorBrush ErrCoralBrush { get; private set; } = null!;
    public static SolidColorBrush GreenBrush { get; private set; } = null!;
    public static SolidColorBrush WarningBrush { get; private set; } = null!;
    public static SolidColorBrush DangerBrush { get; private set; } = null!;

    // Liquid Glass Optical Brushes (matching Android NativeGlassNavigation & compactHeaderMaterial)
    public static Brush CanvasBrush { get; private set; } = null!;
    public static Brush MicaCanvasBrush { get; private set; } = null!;
    public static Brush GlassHeaderBrush { get; private set; } = null!;
    public static Brush GlassRailBrush { get; private set; } = null!;
    public static Brush GlassCardBrush { get; private set; } = null!;
    public static Brush GlassCardHoverBrush { get; private set; } = null!;
    public static Brush GlassSelectedCardBrush { get; private set; } = null!;
    public static Brush GlassRimBrush { get; private set; } = null!;
    public static Brush GlassSubtleRimBrush { get; private set; } = null!;
    public static Brush GlassTrackBrush { get; private set; } = null!;
    public static Brush GlassChromeCapsuleBrush { get; private set; } = null!;
    public static Brush GlassChromeCapsuleRimBrush { get; private set; } = null!;
    public static Brush GlassTrayBrush { get; private set; } = null!;
    public static Brush GlassTrayRimBrush { get; private set; } = null!;
    public static Brush GlassButtonBrush { get; private set; } = null!;
    public static Brush GlassButtonHoverBrush { get; private set; } = null!;
    public static Brush GlassInputBrush { get; private set; } = null!;
    public static Brush TopSpecularSheenBrush { get; private set; } = null!;
    public static Brush SplitDividerBrush { get; private set; } = null!;
    public static Brush AmbientGlowPrimaryBrush { get; private set; } = null!;
    public static Brush AmbientGlowSecondaryBrush { get; private set; } = null!;
    public static Brush AmbientGlowCenterBrush { get; private set; } = null!;

    // Compatibility aliases
    public static SolidColorBrush MutedBgBrush => SoftBrush;
    public static SolidColorBrush OrangeBrush => WarningBrush;
    public static SolidColorBrush RedBrush => DangerBrush;

    static UiKit()
    {
        ApplyTheme(false);
    }

    private static FontFamily CreateMiSansFamily()
    {
        try
        {
            return new FontFamily(
                new Uri("pack://application:,,,/Monitor;component/Resources/"),
                "./#MiSans, Microsoft YaHei UI, Segoe UI");
        }
        catch
        {
            return new FontFamily("MiSans, Microsoft YaHei UI, Segoe UI");
        }
    }

    public static void SetWallpaperVisualLive(double opacity, double blur)
    {
        ActiveWallpaperOpacity = Math.Clamp(opacity, 0.05, 0.95);
        ActiveWallpaperBlur = Math.Clamp(blur, 0.0, 32.0);
        WallpaperVisualChanged?.Invoke();
    }

    public static byte ComputeWallpaperVeilAlpha(double opacity, bool dark)
    {
        var clamped = Math.Clamp(opacity, 0.05, 0.95);
        // Smooth optical curve: 5% -> ~93% veil, 50% -> ~50% veil, 95% -> ~7% veil
        var veilRatio = Math.Clamp(1.0 - clamped * (dark ? 0.96 : 0.97), 0.05, 0.95);
        return (byte)Math.Round(veilRatio * 255.0);
    }

    public static void ApplyTheme(
        bool dark,
        string backgroundMode = "cloud",
        string wallpaperStyle = "balanced",
        BitmapSource? wallpaper = null,
        double? wallpaperOpacity = null,
        double? wallpaperBlur = null)
    {
        IsDark = dark;
        ActiveBackgroundMode = backgroundMode ?? "cloud";
        ActiveWallpaperStyle = wallpaperStyle ?? "balanced";
        ActiveWallpaperImage = wallpaper;

        var defaults = LocalUiSettings.PresetValues(ActiveWallpaperStyle);
        ActiveWallpaperOpacity = Math.Clamp(wallpaperOpacity ?? defaults.Opacity, 0.05, 0.95);
        ActiveWallpaperBlur = Math.Clamp(wallpaperBlur ?? defaults.Blur, 0.0, 32.0);

        var hasWp = wallpaper is not null && ActiveBackgroundMode is "bing" or "custom";
        // When wallpaper shines through strongly, make cards genuinely translucent crystal while keeping high text contrast
        var crystalFactor = hasWp ? (1.0 - Math.Clamp((ActiveWallpaperOpacity - 0.20) * 0.30, 0.0, 0.24)) : 1.0;
        byte ScaleAlpha(byte baseAlpha) => (byte)Math.Clamp(Math.Round(baseAlpha * crystalFactor), 0x8A, 0xFC);

        var (cTop, cMid, cBot) = (dark, ActiveBackgroundMode) switch
        {
            (true, "sand") => (Color.FromRgb(0x19, 0x16, 0x14), Color.FromRgb(0x20, 0x1C, 0x19), Color.FromRgb(0x16, 0x13, 0x11)),
            (true, "mist") => (Color.FromRgb(0x11, 0x1A, 0x17), Color.FromRgb(0x16, 0x21, 0x1E), Color.FromRgb(0x0F, 0x17, 0x15)),
            (true, "blue") => (Color.FromRgb(0x0F, 0x18, 0x24), Color.FromRgb(0x14, 0x20, 0x2F), Color.FromRgb(0x0E, 0x16, 0x22)),
            (true, _) => (Color.FromRgb(0x10, 0x17, 0x1F), Color.FromRgb(0x15, 0x1E, 0x28), Color.FromRgb(0x11, 0x19, 0x23)),
            (false, "sand") => (Color.FromRgb(0xF5, 0xEF, 0xE5), Color.FromRgb(0xFA, 0xF7, 0xF1), Color.FromRgb(0xF0, 0xE8, 0xDC)),
            (false, "mist") => (Color.FromRgb(0xE6, 0xF1, 0xEB), Color.FromRgb(0xF2, 0xF8, 0xF4), Color.FromRgb(0xE1, 0xED, 0xE7)),
            (false, "blue") => (Color.FromRgb(0xE0, 0xEC, 0xF8), Color.FromRgb(0xEE, 0xF5, 0xFC), Color.FromRgb(0xDB, 0xE8, 0xF6)),
            (false, _) => (Color.FromRgb(0xE8, 0xEF, 0xF7), Color.FromRgb(0xF3, 0xF7, 0xFC), Color.FromRgb(0xE4, 0xED, 0xF6))
        };

        if (dark)
        {
            BgBrush = new SolidColorBrush(cMid);
            BgBrush.Freeze();
            HeaderBrush = Hex(0x17, 0x1F, 0x28);
            SidebarBrush = Hex(0x1A, 0x23, 0x2D);
            SurfaceBrush = Hex(0x20, 0x2A, 0x35);
            SoftBrush = Hex(0x2A, 0x37, 0x45);
            HoverBrush = HexA(0xB8, 0x2C, 0x3B, 0x4B);
            LineBrush = HexA(0x78, 0x3D, 0x50, 0x63);
            TextBrush = Hex(0xF3, 0xF6, 0xFA);
            MutedBrush = Hex(0x9E, 0xAD, 0xBC);
            AccentBrush = Hex(0xAF, 0xC8, 0xDF);
            AccentHoverBrush = Hex(0xC2, 0xD7, 0xEB);
            OnAccentBrush = Hex(0x13, 0x1A, 0x22);
            ClaudeInkBrush = Hex(0xE5, 0x98, 0x72);
            CodexInkBrush = Hex(0x34, 0xD3, 0x99);
            AgyInkBrush = Hex(0x81, 0x8C, 0xF8);
            LiveCyanBrush = Hex(0x4C, 0xC9, 0xF0);
            GateAmberBrush = Hex(0xF5, 0x9E, 0x0B);
            OkEmeraldBrush = Hex(0x34, 0xD3, 0x99);
            ErrCoralBrush = Hex(0xFB, 0x71, 0x85);
            GreenBrush = Hex(0x6C, 0xCB, 0x98);
            WarningBrush = Hex(0xF2, 0xBE, 0x68);
            DangerBrush = Hex(0xF2, 0x8B, 0x8B);

            CanvasBrush = DiagonalGradient((0.0, cTop), (0.5, cMid), (1.0, cBot));
            MicaCanvasBrush = DiagonalGradient(
                (0.0, Color.FromArgb(0xC6, cTop.R, cTop.G, cTop.B)),
                (0.5, Color.FromArgb(0xD6, cMid.R, cMid.G, cMid.B)),
                (1.0, Color.FromArgb(0xC6, cBot.R, cBot.G, cBot.B)));
            GlassHeaderBrush = VerticalGradient(
                Color.FromArgb(hasWp ? (byte)0x86 : (byte)0x90, 0x16, 0x1F, 0x29),
                Color.FromArgb(0x18, 0x16, 0x1F, 0x28));
            GlassRailBrush = VerticalGradient(
                Color.FromArgb(ScaleAlpha(0xCC), 0x26, 0x34, 0x43),
                Color.FromArgb(ScaleAlpha(0xDA), 0x1A, 0x24, 0x2F));
            GlassCardBrush = VerticalGradient(
                (0.0, Color.FromArgb(ScaleAlpha(0xDB), 0x2A, 0x38, 0x47)),
                (0.52, Color.FromArgb(ScaleAlpha(0xC6), 0x20, 0x2B, 0x37)),
                (1.0, Color.FromArgb(ScaleAlpha(0xD2), 0x1C, 0x26, 0x31)));
            GlassCardHoverBrush = VerticalGradient(
                Color.FromArgb(ScaleAlpha(0xEB), 0x31, 0x42, 0x54),
                Color.FromArgb(ScaleAlpha(0xDA), 0x24, 0x31, 0x3F));
            GlassSelectedCardBrush = VerticalGradient(
                Color.FromArgb(ScaleAlpha(0xEE), 0x34, 0x48, 0x5C),
                Color.FromArgb(ScaleAlpha(0xDC), 0x27, 0x37, 0x48));
            GlassRimBrush = DiagonalGradient(
                (0.0, Color.FromArgb(0x88, 0x9E, 0xB6, 0xCE)),
                (0.48, Color.FromArgb(0x28, 0x54, 0x68, 0x7B)),
                (1.0, Color.FromArgb(0x56, 0x70, 0x85, 0x99)));
            GlassSubtleRimBrush = DiagonalGradient(
                (0.0, Color.FromArgb(0x5A, 0x8A, 0xA2, 0xBA)),
                (1.0, Color.FromArgb(0x28, 0x4B, 0x5E, 0x70)));
            GlassTrackBrush = VerticalGradient(
                Color.FromArgb(ScaleAlpha(0xA6), 0x15, 0x1E, 0x27),
                Color.FromArgb(ScaleAlpha(0xBA), 0x1B, 0x25, 0x30));
            GlassChromeCapsuleBrush = VerticalGradient(
                (0.0, Color.FromArgb(0xCA, 0x2A, 0x3A, 0x4B)),
                (0.55, Color.FromArgb(0xBA, 0x1F, 0x2C, 0x39)),
                (1.0, Color.FromArgb(0xC2, 0x1A, 0x25, 0x31)));
            GlassChromeCapsuleRimBrush = DiagonalGradient(
                (0.0, Color.FromArgb(0x88, 0xAE, 0xC6, 0xDE)),
                (0.5, Color.FromArgb(0x3C, 0x66, 0x7D, 0x94)),
                (1.0, Color.FromArgb(0x5C, 0x80, 0x98, 0xB0)));
            GlassTrayBrush = VerticalGradient(
                Color.FromArgb(0xEA, 0x4E, 0x65, 0x7C),
                Color.FromArgb(0xD2, 0x38, 0x4A, 0x5D));
            GlassTrayRimBrush = HexA(0x84, 0x9A, 0xB3, 0xCC);
            GlassButtonBrush = VerticalGradient(
                Color.FromArgb(ScaleAlpha(0xD2), 0x2D, 0x3B, 0x4B),
                Color.FromArgb(ScaleAlpha(0xBC), 0x23, 0x2F, 0x3C));
            GlassButtonHoverBrush = VerticalGradient(
                Color.FromArgb(0xEA, 0x38, 0x4A, 0x5D),
                Color.FromArgb(0xD8, 0x2C, 0x3B, 0x4B));
            GlassInputBrush = HexA(ScaleAlpha(0xCA), 0x18, 0x21, 0x2A);
            TopSpecularSheenBrush = HorizontalGradient(
                (0.0, Color.FromArgb(0x00, 0xFF, 0xFF, 0xFF)),
                (0.25, Color.FromArgb(0x2A, 0xD8, 0xEA, 0xFC)),
                (0.5, Color.FromArgb(0x3C, 0xEE, 0xF6, 0xFF)),
                (0.75, Color.FromArgb(0x2A, 0xD8, 0xEA, 0xFC)),
                (1.0, Color.FromArgb(0x00, 0xFF, 0xFF, 0xFF)));
            SplitDividerBrush = VerticalGradient(
                (0.0, Color.FromArgb(0x00, 0x84, 0x9B, 0xB2)),
                (0.18, Color.FromArgb(0x46, 0x84, 0x9B, 0xB2)),
                (0.82, Color.FromArgb(0x46, 0x84, 0x9B, 0xB2)),
                (1.0, Color.FromArgb(0x00, 0x84, 0x9B, 0xB2)));
            AmbientGlowPrimaryBrush = RadialGlow(Color.FromArgb(0x40, 0x4B, 0x7B, 0xAA));
            AmbientGlowSecondaryBrush = RadialGlow(Color.FromArgb(0x2A, 0x94, 0x6F, 0x57));
            AmbientGlowCenterBrush = RadialGlow(Color.FromArgb(0x1E, 0x62, 0x8D, 0xB4));

            UpdateDynamicResources(
                scrollIdle: Color.FromArgb(0x40, 0xA9, 0xB8, 0xC6),
                scrollHover: Color.FromArgb(0x8C, 0xAF, 0xC8, 0xDF),
                accent: Color.FromRgb(0xAF, 0xC8, 0xDF),
                onAccent: Color.FromRgb(0x13, 0x1A, 0x22),
                ctrlBg: Color.FromArgb(0xC8, 0x1B, 0x25, 0x30),
                ctrlBorder: Color.FromArgb(0x98, 0x5B, 0x70, 0x85),
                ctrlHover: Color.FromArgb(0xE0, 0x27, 0x35, 0x44),
                tipBg: Color.FromArgb(0xF4, 0x1A, 0x24, 0x2E),
                tipBorder: Color.FromArgb(0x66, 0xAF, 0xC8, 0xDF),
                tipText: Color.FromRgb(0xF3, 0xF6, 0xFA));
        }
        else
        {
            BgBrush = new SolidColorBrush(cMid);
            BgBrush.Freeze();
            HeaderBrush = Hex(0xF6, 0xF9, 0xFC);
            SidebarBrush = Hex(0xEA, 0xF0, 0xF6);
            SurfaceBrush = Hex(0xFF, 0xFF, 0xFF);
            SoftBrush = Hex(0xE3, 0xEC, 0xF4);
            HoverBrush = HexA(0xC8, 0xE6, 0xEF, 0xF7);
            LineBrush = HexA(0x98, 0xCF, 0xDC, 0xE8);
            TextBrush = Hex(0x1C, 0x25, 0x2E);
            MutedBrush = Hex(0x5A, 0x68, 0x76);
            AccentBrush = Hex(0x46, 0x69, 0x87);
            AccentHoverBrush = Hex(0x37, 0x59, 0x74);
            OnAccentBrush = Hex(0xFF, 0xFF, 0xFF);
            ClaudeInkBrush = Hex(0x96, 0x66, 0x4F);
            CodexInkBrush = Hex(0x0D, 0x8A, 0x6A);
            AgyInkBrush = Hex(0x4F, 0x46, 0xE5);
            LiveCyanBrush = Hex(0x02, 0x84, 0xC7);
            GateAmberBrush = Hex(0xB4, 0x53, 0x09);
            OkEmeraldBrush = Hex(0x05, 0x96, 0x69);
            ErrCoralBrush = Hex(0xE1, 0x1D, 0x48);
            GreenBrush = Hex(0x2B, 0x7A, 0x57);
            WarningBrush = Hex(0x9A, 0x64, 0x16);
            DangerBrush = Hex(0xB4, 0x3C, 0x3C);

            CanvasBrush = DiagonalGradient((0.0, cTop), (0.48, cMid), (1.0, cBot));
            MicaCanvasBrush = DiagonalGradient(
                (0.0, Color.FromArgb(0xCA, cTop.R, cTop.G, cTop.B)),
                (0.5, Color.FromArgb(0xD8, cMid.R, cMid.G, cMid.B)),
                (1.0, Color.FromArgb(0xCA, cBot.R, cBot.G, cBot.B)));
            GlassHeaderBrush = VerticalGradient(
                Color.FromArgb(hasWp ? (byte)0x8A : (byte)0x94, 0xFF, 0xFF, 0xFF),
                Color.FromArgb(0x1C, 0xF1, 0xF6, 0xFB));
            GlassRailBrush = VerticalGradient(
                Color.FromArgb(ScaleAlpha(0xCE), 0xFF, 0xFF, 0xFF),
                Color.FromArgb(ScaleAlpha(0xB8), 0xEE, 0xF4, 0xFA));
            GlassCardBrush = VerticalGradient(
                (0.0, Color.FromArgb(ScaleAlpha(0xEC), 0xFF, 0xFF, 0xFF)),
                (0.55, Color.FromArgb(ScaleAlpha(0xD4), 0xF9, 0xFC, 0xFF)),
                (1.0, Color.FromArgb(ScaleAlpha(0xDF), 0xF1, 0xF6, 0xFC)));
            GlassCardHoverBrush = VerticalGradient(
                Color.FromArgb(ScaleAlpha(0xF8), 0xFF, 0xFF, 0xFF),
                Color.FromArgb(ScaleAlpha(0xEA), 0xF3, 0xF8, 0xFD));
            GlassSelectedCardBrush = VerticalGradient(
                Color.FromArgb(ScaleAlpha(0xF6), 0xE7, 0xF0, 0xF9),
                Color.FromArgb(ScaleAlpha(0xE8), 0xDB, 0xE8, 0xF4));
            GlassRimBrush = DiagonalGradient(
                (0.0, Color.FromArgb(0xFC, 0xFF, 0xFF, 0xFF)),
                (0.5, Color.FromArgb(0x80, 0xFF, 0xFF, 0xFF)),
                (1.0, Color.FromArgb(0xBC, 0xC4, 0xD4, 0xE4)));
            GlassSubtleRimBrush = DiagonalGradient(
                (0.0, Color.FromArgb(0xEE, 0xFF, 0xFF, 0xFF)),
                (1.0, Color.FromArgb(0x9E, 0xCA, 0xD8, 0xE6)));
            GlassTrackBrush = VerticalGradient(
                Color.FromArgb(ScaleAlpha(0x9C), 0xDB, 0xE5, 0xEF),
                Color.FromArgb(ScaleAlpha(0x86), 0xE6, 0xEE, 0xF7));
            GlassChromeCapsuleBrush = VerticalGradient(
                (0.0, Color.FromArgb(0xCE, 0xFF, 0xFF, 0xFF)),
                (0.55, Color.FromArgb(0xB8, 0xF4, 0xF9, 0xFE)),
                (1.0, Color.FromArgb(0xC2, 0xEA, 0xF2, 0xFA)));
            GlassChromeCapsuleRimBrush = DiagonalGradient(
                (0.0, Color.FromArgb(0xEE, 0xFF, 0xFF, 0xFF)),
                (0.5, Color.FromArgb(0x88, 0xFF, 0xFF, 0xFF)),
                (1.0, Color.FromArgb(0xAE, 0xBD, 0xCE, 0xDF)));
            GlassTrayBrush = VerticalGradient(
                Color.FromArgb(0xFC, 0xFF, 0xFF, 0xFF),
                Color.FromArgb(0xE6, 0xE5, 0xEE, 0xF7));
            GlassTrayRimBrush = HexA(0xF6, 0xFF, 0xFF, 0xFF);
            GlassButtonBrush = VerticalGradient(
                Color.FromArgb(ScaleAlpha(0xE2), 0xFF, 0xFF, 0xFF),
                Color.FromArgb(ScaleAlpha(0xC8), 0xE8, 0xF0, 0xF8));
            GlassButtonHoverBrush = VerticalGradient(
                Color.FromArgb(0xF8, 0xFF, 0xFF, 0xFF),
                Color.FromArgb(0xE2, 0xDC, 0xE8, 0xF4));
            GlassInputBrush = HexA(ScaleAlpha(0xDC), 0xFF, 0xFF, 0xFF);
            TopSpecularSheenBrush = HorizontalGradient(
                (0.0, Color.FromArgb(0x00, 0xFF, 0xFF, 0xFF)),
                (0.22, Color.FromArgb(0x96, 0xFF, 0xFF, 0xFF)),
                (0.5, Color.FromArgb(0xD8, 0xFF, 0xFF, 0xFF)),
                (0.78, Color.FromArgb(0x96, 0xFF, 0xFF, 0xFF)),
                (1.0, Color.FromArgb(0x00, 0xFF, 0xFF, 0xFF)));
            SplitDividerBrush = VerticalGradient(
                (0.0, Color.FromArgb(0x00, 0xBD, 0xCC, 0xDC)),
                (0.16, Color.FromArgb(0x88, 0xBD, 0xCC, 0xDC)),
                (0.84, Color.FromArgb(0x88, 0xBD, 0xCC, 0xDC)),
                (1.0, Color.FromArgb(0x00, 0xBD, 0xCC, 0xDC)));
            AmbientGlowPrimaryBrush = RadialGlow(Color.FromArgb(0x36, 0x67, 0x98, 0xC6));
            AmbientGlowSecondaryBrush = RadialGlow(Color.FromArgb(0x26, 0xCA, 0xAA, 0x8F));
            AmbientGlowCenterBrush = RadialGlow(Color.FromArgb(0x20, 0x88, 0xB2, 0xD8));

            UpdateDynamicResources(
                scrollIdle: Color.FromArgb(0x36, 0x5C, 0x69, 0x77),
                scrollHover: Color.FromArgb(0x7E, 0x46, 0x69, 0x87),
                accent: Color.FromRgb(0x46, 0x69, 0x87),
                onAccent: Color.FromRgb(0xFF, 0xFF, 0xFF),
                ctrlBg: Color.FromArgb(0xD8, 0xFF, 0xFF, 0xFF),
                ctrlBorder: Color.FromArgb(0xCC, 0xB6, 0xC5, 0xD4),
                ctrlHover: Color.FromArgb(0xF2, 0xEC, 0xF3, 0xF9),
                tipBg: Color.FromArgb(0xF2, 0x1E, 0x27, 0x30),
                tipBorder: Color.FromArgb(0x48, 0xAF, 0xC8, 0xDF),
                tipText: Color.FromRgb(0xF5, 0xF8, 0xFC));
        }
    }

    private static void UpdateDynamicResources(
        Color scrollIdle,
        Color scrollHover,
        Color accent,
        Color onAccent,
        Color ctrlBg,
        Color ctrlBorder,
        Color ctrlHover,
        Color tipBg,
        Color tipBorder,
        Color tipText)
    {
        try
        {
            if (Application.Current?.Resources is { } res)
            {
                void SetBrush(string key, Color c)
                {
                    var b = new SolidColorBrush(c);
                    b.Freeze();
                    res[key] = b;
                }
                SetBrush("MonitorScrollThumbIdleBrush", scrollIdle);
                SetBrush("MonitorScrollThumbHoverBrush", scrollHover);
                SetBrush("MonitorAccentBrush", accent);
                SetBrush("MonitorOnAccentBrush", onAccent);
                SetBrush("MonitorControlBgBrush", ctrlBg);
                SetBrush("MonitorControlBorderBrush", ctrlBorder);
                SetBrush("MonitorControlHoverBrush", ctrlHover);
                SetBrush("MonitorTooltipBgBrush", tipBg);
                SetBrush("MonitorTooltipBorderBrush", tipBorder);
                SetBrush("MonitorTooltipTextBrush", tipText);
            }
        }
        catch { }
    }

    private static SolidColorBrush Hex(byte r, byte g, byte b)
    {
        var brush = new SolidColorBrush(Color.FromRgb(r, g, b));
        brush.Freeze();
        return brush;
    }

    private static SolidColorBrush HexA(byte a, byte r, byte g, byte b)
    {
        var brush = new SolidColorBrush(Color.FromArgb(a, r, g, b));
        brush.Freeze();
        return brush;
    }

    private static LinearGradientBrush VerticalGradient(Color top, Color bottom)
    {
        var brush = new LinearGradientBrush(top, bottom, new Point(0, 0), new Point(0, 1));
        brush.Freeze();
        return brush;
    }

    private static LinearGradientBrush VerticalGradient(params (double Offset, Color Color)[] stops)
    {
        var brush = new LinearGradientBrush { StartPoint = new Point(0, 0), EndPoint = new Point(0, 1) };
        foreach (var (offset, color) in stops)
            brush.GradientStops.Add(new GradientStop(color, offset));
        brush.Freeze();
        return brush;
    }

    private static LinearGradientBrush HorizontalGradient(params (double Offset, Color Color)[] stops)
    {
        var brush = new LinearGradientBrush { StartPoint = new Point(0, 0), EndPoint = new Point(1, 0) };
        foreach (var (offset, color) in stops)
            brush.GradientStops.Add(new GradientStop(color, offset));
        brush.Freeze();
        return brush;
    }

    private static LinearGradientBrush DiagonalGradient(params (double Offset, Color Color)[] stops)
    {
        var brush = new LinearGradientBrush { StartPoint = new Point(0, 0), EndPoint = new Point(1, 1) };
        foreach (var (offset, color) in stops)
            brush.GradientStops.Add(new GradientStop(color, offset));
        brush.Freeze();
        return brush;
    }

    private static RadialGradientBrush RadialGlow(Color center)
    {
        var brush = new RadialGradientBrush
        {
            Center = new Point(0.5, 0.5),
            GradientOrigin = new Point(0.5, 0.5),
            RadiusX = 0.5,
            RadiusY = 0.5
        };
        brush.GradientStops.Add(new GradientStop(center, 0.0));
        brush.GradientStops.Add(new GradientStop(Color.FromArgb(0, center.R, center.G, center.B), 1.0));
        brush.Freeze();
        return brush;
    }

    private static WeakReference<BitmapSource>? _cachedBlurSourceRef;
    private static int _cachedBlurQuantizedRadius = -1;
    private static BitmapSource? _cachedBlurredWallpaper;
    private static readonly Dictionary<string, BitmapSource> BrandSourceCache = new(StringComparer.Ordinal);

    private static BitmapSource GetPreBlurredWallpaper(BitmapSource source, double blurRadius)
    {
        if (blurRadius <= 0.35)
            return source;

        var quantKey = Math.Clamp((int)Math.Round(blurRadius * 2.0), 1, 64);
        if (_cachedBlurSourceRef is not null
            && _cachedBlurSourceRef.TryGetTarget(out var prevSrc)
            && ReferenceEquals(prevSrc, source)
            && _cachedBlurQuantizedRadius == quantKey
            && _cachedBlurredWallpaper is not null)
        {
            return _cachedBlurredWallpaper;
        }

        try
        {
            var srcW = Math.Max(1, source.PixelWidth);
            var srcH = Math.Max(1, source.PixelHeight);
            const double targetMaxSide = 440.0;
            var scale = Math.Min(1.0, targetMaxSide / Math.Max(srcW, srcH));
            BitmapSource working = scale < 0.999
                ? new TransformedBitmap(source, new ScaleTransform(scale, scale))
                : source;
            if (working.Format != PixelFormats.Bgra32 && working.Format != PixelFormats.Pbgra32)
                working = new FormatConvertedBitmap(working, PixelFormats.Bgra32, null, 0);

            var w = Math.Max(2, working.PixelWidth);
            var h = Math.Max(2, working.PixelHeight);
            var pixels = new int[w * h];
            working.CopyPixels(pixels, w * 4, 0);

            var scaledRadius = Math.Clamp((int)Math.Round(blurRadius * scale * 0.85), 1, 28);
            var scratch = new int[w * h];
            for (var pass = 0; pass < 3; pass++)
            {
                BoxBlurPass(pixels, scratch, w, h, scaledRadius, horizontal: true);
                BoxBlurPass(scratch, pixels, w, h, scaledRadius, horizontal: false);
            }

            var wb = new WriteableBitmap(w, h, 96, 96, PixelFormats.Bgra32, null);
            wb.WritePixels(new Int32Rect(0, 0, w, h), pixels, w * 4, 0);
            wb.Freeze();

            _cachedBlurSourceRef = new WeakReference<BitmapSource>(source);
            _cachedBlurQuantizedRadius = quantKey;
            _cachedBlurredWallpaper = wb;
            return wb;
        }
        catch
        {
            return source;
        }
    }

    private static void BoxBlurPass(int[] input, int[] output, int w, int h, int radius, bool horizontal)
    {
        var div = radius * 2 + 1;
        if (horizontal)
        {
            for (var y = 0; y < h; y++)
            {
                var row = y * w;
                int sumR = 0, sumG = 0, sumB = 0;
                for (var k = -radius; k <= radius; k++)
                {
                    var sx = Math.Clamp(k, 0, w - 1);
                    var c = input[row + sx];
                    sumR += (c >> 16) & 0xFF;
                    sumG += (c >> 8) & 0xFF;
                    sumB += c & 0xFF;
                }
                for (var x = 0; x < w; x++)
                {
                    output[row + x] = unchecked((int)0xFF000000) | ((sumR / div) << 16) | ((sumG / div) << 8) | (sumB / div);
                    var outX = Math.Max(0, x - radius);
                    var inX = Math.Min(w - 1, x + radius + 1);
                    var cOut = input[row + outX];
                    var cIn = input[row + inX];
                    sumR += ((cIn >> 16) & 0xFF) - ((cOut >> 16) & 0xFF);
                    sumG += ((cIn >> 8) & 0xFF) - ((cOut >> 8) & 0xFF);
                    sumB += (cIn & 0xFF) - (cOut & 0xFF);
                }
            }
        }
        else
        {
            for (var x = 0; x < w; x++)
            {
                int sumR = 0, sumG = 0, sumB = 0;
                for (var k = -radius; k <= radius; k++)
                {
                    var sy = Math.Clamp(k, 0, h - 1);
                    var c = input[sy * w + x];
                    sumR += (c >> 16) & 0xFF;
                    sumG += (c >> 8) & 0xFF;
                    sumB += c & 0xFF;
                }
                for (var y = 0; y < h; y++)
                {
                    output[y * w + x] = unchecked((int)0xFF000000) | ((sumR / div) << 16) | ((sumG / div) << 8) | (sumB / div);
                    var outY = Math.Max(0, y - radius);
                    var inY = Math.Min(h - 1, y + radius + 1);
                    var cOut = input[outY * w + x];
                    var cIn = input[inY * w + x];
                    sumR += ((cIn >> 16) & 0xFF) - ((cOut >> 16) & 0xFF);
                    sumG += ((cIn >> 8) & 0xFF) - ((cOut >> 8) & 0xFF);
                    sumB += (cIn & 0xFF) - (cOut & 0xFF);
                }
            }
        }
    }

    public static void PopulateBackdrop(Grid backdropLayer, bool compact = false)
    {
        backdropLayer.Children.Clear();

        if (ActiveWallpaperImage is not null && ActiveBackgroundMode is "bing" or "custom")
        {
            var rawSource = ActiveWallpaperImage;
            var img = new Image
            {
                Source = GetPreBlurredWallpaper(rawSource, ActiveWallpaperBlur),
                Stretch = Stretch.UniformToFill,
                HorizontalAlignment = HorizontalAlignment.Center,
                VerticalAlignment = VerticalAlignment.Center
            };
            RenderOptions.SetBitmapScalingMode(img, BitmapScalingMode.Linear);
            backdropLayer.Children.Add(img);

            var baseCol = BgBrush.Color;
            var veilAlpha = ComputeWallpaperVeilAlpha(ActiveWallpaperOpacity, IsDark);
            var veilBorder = new Border
            {
                Background = HexA(veilAlpha, baseCol.R, baseCol.G, baseCol.B)
            };
            backdropLayer.Children.Add(veilBorder);

            void OnLiveWallpaperVisualChanged()
            {
                if (ActiveWallpaperImage is { } cur)
                    img.Source = GetPreBlurredWallpaper(cur, ActiveWallpaperBlur);
                var c = BgBrush.Color;
                var a = ComputeWallpaperVeilAlpha(ActiveWallpaperOpacity, IsDark);
                veilBorder.Background = HexA(a, c.R, c.G, c.B);
            }

            WallpaperVisualChanged += OnLiveWallpaperVisualChanged;
            img.Unloaded += (_, _) => WallpaperVisualChanged -= OnLiveWallpaperVisualChanged;
        }
        else
        {
            var orb1 = new Border
            {
                Width = compact ? 280 : 620,
                Height = compact ? 240 : 480,
                HorizontalAlignment = HorizontalAlignment.Left,
                VerticalAlignment = VerticalAlignment.Top,
                Margin = compact ? new Thickness(-80, -70, 0, 0) : new Thickness(-140, -120, 0, 0),
                Background = AmbientGlowPrimaryBrush
            };
            var orb2 = new Border
            {
                Width = compact ? 260 : 580,
                Height = compact ? 240 : 460,
                HorizontalAlignment = HorizontalAlignment.Right,
                VerticalAlignment = VerticalAlignment.Bottom,
                Margin = compact ? new Thickness(0, 0, -80, -70) : new Thickness(0, 0, -130, -110),
                Background = AmbientGlowSecondaryBrush
            };
            backdropLayer.Children.Add(orb1);
            backdropLayer.Children.Add(orb2);
            if (!compact)
            {
                var orb3 = new Border
                {
                    Width = 540,
                    Height = 380,
                    HorizontalAlignment = HorizontalAlignment.Center,
                    VerticalAlignment = VerticalAlignment.Top,
                    Margin = new Thickness(120, -80, 0, 0),
                    Background = AmbientGlowCenterBrush
                };
                backdropLayer.Children.Add(orb3);
            }
        }
    }

    /// <summary>
    /// Stage panel whose desired size is determined strictly by its foreground content,
    /// preventing high-resolution wallpaper images from inflating SizeToContent modal dialogs.
    /// </summary>
    private sealed class BackdropStagePanel : Panel
    {
        protected override Size MeasureOverride(Size availableSize)
        {
            if (InternalChildren.Count < 2)
                return new Size(0, 0);

            var backdrop = InternalChildren[0];
            var foreground = InternalChildren[1];

            foreground.Measure(availableSize);
            var w = double.IsInfinity(availableSize.Width)
                ? foreground.DesiredSize.Width
                : Math.Max(foreground.DesiredSize.Width, availableSize.Width);
            var h = double.IsInfinity(availableSize.Height)
                ? foreground.DesiredSize.Height
                : Math.Max(foreground.DesiredSize.Height, availableSize.Height);

            backdrop.Measure(new Size(Math.Max(1.0, w), Math.Max(1.0, h)));
            return new Size(w, h);
        }

        protected override Size ArrangeOverride(Size finalSize)
        {
            var rect = new Rect(0, 0, finalSize.Width, finalSize.Height);
            for (var i = 0; i < InternalChildren.Count; i++)
                InternalChildren[i].Arrange(rect);
            return finalSize;
        }
    }

    /// <summary>
    /// Wraps a layout root in an atmospheric Liquid Glass light field (or Custom / Bing Daily Wallpaper with stepless live opacity &amp; blur)
    /// while keeping foreground ClearType text 100% vector-sharp and never inflating SizeToContent dialogs.
    /// </summary>
    public static Panel AmbientStage(UIElement content, bool compact = false)
    {
        var stage = new BackdropStagePanel { ClipToBounds = true };
        var backdropLayer = new Grid { IsHitTestVisible = false, ClipToBounds = true };
        PopulateBackdrop(backdropLayer, compact);
        stage.Children.Add(backdropLayer);
        stage.Children.Add(content);
        return stage;
    }

    private static Grid WrapWithTopSpecular(UIElement child, double padding, double radius)
    {
        var innerGrid = new Grid();
        innerGrid.Children.Add(child);
        var sheenInset = Math.Max(6, radius * 0.55);
        innerGrid.Children.Add(new Border
        {
            Height = 1,
            VerticalAlignment = VerticalAlignment.Top,
            Margin = new Thickness(sheenInset - padding, -padding, sheenInset - padding, 0),
            Background = TopSpecularSheenBrush,
            IsHitTestVisible = false
        });
        return innerGrid;
    }

    /// <summary>
    /// Wraps a Liquid Glass card/rail with a sibling GPU-cached ambient shadow layer + top specular rim so text inside stays 100% ClearType crisp.
    /// </summary>
    public static Grid ElevatedGlass(UIElement child, double padding = 20, double radius = CardRadius, Brush? fill = null, Brush? rim = null)
    {
        var wrapper = new Grid();
        var shadowCaster = new Border
        {
            IsHitTestVisible = false,
            CacheMode = new BitmapCache(),
            CornerRadius = new CornerRadius(radius),
            Background = IsDark ? HexA(0x58, 0x08, 0x0E, 0x14) : HexA(0x38, 0xD4, 0xE0, 0xEC),
            Margin = new Thickness(1.5),
            Effect = new DropShadowEffect
            {
                Color = IsDark ? Colors.Black : Color.FromRgb(0x16, 0x32, 0x4E),
                BlurRadius = 26,
                ShadowDepth = 6,
                Direction = 270,
                Opacity = IsDark ? 0.30 : 0.085
            }
        };
        var surface = new Border
        {
            Background = fill ?? GlassCardBrush,
            BorderBrush = rim ?? GlassRimBrush,
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(radius),
            Padding = new Thickness(padding),
            SnapsToDevicePixels = true,
            Child = WrapWithTopSpecular(child, padding, radius)
        };
        wrapper.Children.Add(shadowCaster);
        wrapper.Children.Add(surface);
        return wrapper;
    }

    private static BitmapSource? GetCachedResourceBitmap(string file)
    {
        if (BrandSourceCache.TryGetValue(file, out var cached))
            return cached;
        try
        {
            var bmp = new BitmapImage();
            bmp.BeginInit();
            bmp.UriSource = new Uri($"pack://application:,,,/Resources/{file}", UriKind.Absolute);
            bmp.CacheOption = BitmapCacheOption.OnLoad;
            bmp.EndInit();
            bmp.Freeze();
            BrandSourceCache[file] = bmp;
            return bmp;
        }
        catch
        {
            return null;
        }
    }

    public static Image BrandImage(string? toolOrIcon, double size = 30)
    {
        var file = toolOrIcon switch
        {
            "claude" => "Claude.png",
            "codex" => "Codex.png",
            "antigravity" => "Antigravity.png",
            _ => "AppIcon.png"
        };
        var img = new Image
        {
            Width = size,
            Height = size,
            Stretch = Stretch.Uniform,
            Source = GetCachedResourceBitmap(file)
        };
        RenderOptions.SetBitmapScalingMode(img, BitmapScalingMode.HighQuality);
        return img;
    }

    /// <summary>
    /// Family tool identity badge matching NativeUi.taskIdentity (icon + bold brand + muted computer).
    /// </summary>
    public static StackPanel TaskIdentityBadge(string tool, string? computerName = null, double iconSize = 16)
    {
        var row = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        var icon = BrandImage(tool, iconSize);
        icon.Margin = new Thickness(0, 0, 6, 0);
        row.Children.Add(icon);

        var brandText = new TextBlock
        {
            Text = MonitorTask.BrandFor(tool),
            FontFamily = AppFont,
            FontSize = 12,
            FontWeight = FontWeights.SemiBold,
            Foreground = ToolAccentBrush(tool),
            VerticalAlignment = VerticalAlignment.Center
        };
        row.Children.Add(brandText);

        if (!string.IsNullOrWhiteSpace(computerName))
        {
            row.Children.Add(new TextBlock
            {
                Text = " · " + computerName!.Trim(),
                FontFamily = AppFont,
                FontSize = 12,
                Foreground = MutedBrush,
                VerticalAlignment = VerticalAlignment.Center
            });
        }
        return row;
    }

    public static Image AvatarImage(string? dataUrl, double size = 56)
    {
        var border = new Image
        {
            Width = size,
            Height = size,
            Stretch = Stretch.UniformToFill,
            Clip = new EllipseGeometry(new Point(size / 2, size / 2), size / 2, size / 2)
        };
        RenderOptions.SetBitmapScalingMode(border, BitmapScalingMode.HighQuality);
        if (!string.IsNullOrWhiteSpace(dataUrl) && dataUrl.StartsWith("data:image/", StringComparison.OrdinalIgnoreCase))
        {
            var comma = dataUrl.IndexOf(',');
            if (comma > 0)
            {
                try
                {
                    var bytes = Convert.FromBase64String(dataUrl[(comma + 1)..]);
                    if (bytes.Length <= 1024 * 1024)
                    {
                        using var ms = new MemoryStream(bytes);
                        var bmp = new BitmapImage();
                        bmp.BeginInit();
                        bmp.CacheOption = BitmapCacheOption.OnLoad;
                        bmp.StreamSource = ms;
                        bmp.EndInit();
                        bmp.Freeze();
                        border.Source = bmp;
                        return border;
                    }
                }
                catch { }
            }
        }
        try
        {
            border.Source = new BitmapImage(new Uri("pack://application:,,,/Resources/AppIcon.png", UriKind.Absolute));
        }
        catch { }
        return border;
    }

    public static SolidColorBrush ToolAccentBrush(string? tool) => tool switch
    {
        "claude" => ClaudeInkBrush,
        "codex" => CodexInkBrush,
        "antigravity" => AgyInkBrush,
        _ => AccentBrush
    };

    public static SolidColorBrush StatusAccentBrush(string? status) => status switch
    {
        "waiting" => GateAmberBrush,
        "error" => ErrCoralBrush,
        "running" => LiveCyanBrush,
        "online" => OkEmeraldBrush,
        _ => MutedBrush
    };

    public static SolidColorBrush RailBrush(string? status, string? tool) => status switch
    {
        "waiting" => GateAmberBrush,
        "error" => ErrCoralBrush,
        "running" => LiveCyanBrush,
        "online" => OkEmeraldBrush,
        "completed" or "idle" => ToolAccentBrush(tool),
        _ => LineBrush
    };

    public static SolidColorBrush TintPillFill(SolidColorBrush tint, byte darkAlpha = 0x26, byte lightAlpha = 0x18)
    {
        var c = tint.Color;
        return HexA(IsDark ? darkAlpha : lightAlpha, c.R, c.G, c.B);
    }

    public static string StatusCallsignPrefix(string? status, string? pendingKind = null) => status switch
    {
        "running" => "LIVE",
        "waiting" => pendingKind == "question" ? "ASK" : pendingKind == "approval" ? "GATE" : "HOLD",
        "completed" => "DONE",
        "error" => "ERR",
        "idle" => "IDLE",
        "online" => "LINK",
        "offline" => "OFF",
        _ => "SYNC"
    };

    public static Border StatusCallsignBadge(string? status, string? pendingKind, string chineseLabel, bool compact = false)
    {
        var prefix = StatusCallsignPrefix(status, pendingKind);
        var active = status is "running" or "waiting" or "error" or "online";
        var accent = StatusAccentBrush(status);
        var fill = active ? TintPillFill(accent) : SoftBrush;
        var txt = new TextBlock
        {
            FontFamily = AppFont,
            FontSize = compact ? 10.5 : 11.5,
            VerticalAlignment = VerticalAlignment.Center,
            TextWrapping = TextWrapping.NoWrap
        };
        txt.Inlines.Add(new System.Windows.Documents.Run(prefix)
        {
            FontFamily = MonoFont,
            FontWeight = FontWeights.Bold,
            Foreground = active ? accent : MutedBrush
        });
        txt.Inlines.Add(new System.Windows.Documents.Run(" · " + chineseLabel)
        {
            FontWeight = active ? FontWeights.SemiBold : FontWeights.Normal,
            Foreground = active ? accent : MutedBrush
        });
        return new Border
        {
            Background = fill,
            BorderBrush = active ? TintPillFill(accent, 0x54, 0x38) : Brushes.Transparent,
            BorderThickness = new Thickness(active ? 0.8 : 0),
            CornerRadius = new CornerRadius(compact ? 4.5 : 5.5),
            Padding = compact ? new Thickness(5.5, 1.5, 6.0, 1.5) : new Thickness(7.5, 2.5, 8.0, 2.5),
            SnapsToDevicePixels = true,
            VerticalAlignment = VerticalAlignment.Center,
            Child = txt
        };
    }

    public static TextBlock Mono(string text, double size = 12.0, bool bold = false, Brush? color = null) => new()
    {
        Text = text,
        FontFamily = MonoFont,
        FontSize = size,
        FontWeight = bold ? FontWeights.SemiBold : FontWeights.Normal,
        Foreground = color ?? TextBrush,
        TextWrapping = TextWrapping.NoWrap
    };

    public static Border Card(UIElement child, double padding = 20, double radius = CardRadius)
    {
        return new Border
        {
            Background = GlassCardBrush,
            BorderBrush = GlassRimBrush,
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(radius),
            Padding = new Thickness(padding),
            SnapsToDevicePixels = true,
            Child = WrapWithTopSpecular(child, padding, radius)
        };
    }

    /// <summary>
    /// Precision Specular Telemetry Card with 1px top specular catchlight, 3px left semantic/brand rail, and optional active ambient glow.
    /// </summary>
    public static Border SpecularCard(
        UIElement child,
        Thickness padding,
        double radius = CardRadius,
        SolidColorBrush? rail = null,
        bool activeGlow = false,
        bool selected = false)
    {
        var innerGrid = new Grid();
        if (activeGlow && rail is not null)
        {
            var rc = rail.Color;
            var wash = HorizontalGradient(
                (0.0, Color.FromArgb(IsDark ? (byte)0x22 : (byte)0x14, rc.R, rc.G, rc.B)),
                (0.45, Color.FromArgb(0x00, rc.R, rc.G, rc.B)));
            innerGrid.Children.Add(new Border
            {
                Margin = new Thickness(-padding.Left, -padding.Top, -padding.Right, -padding.Bottom),
                CornerRadius = new CornerRadius(Math.Max(0, radius - 1)),
                Background = wash,
                IsHitTestVisible = false
            });
        }
        if (rail is not null)
        {
            innerGrid.Children.Add(new Border
            {
                Width = 3.2,
                HorizontalAlignment = HorizontalAlignment.Left,
                Margin = new Thickness(-padding.Left, -padding.Top + 5, 0, -padding.Bottom + 5),
                CornerRadius = new CornerRadius(0, 1.8, 1.8, 0),
                Background = rail,
                IsHitTestVisible = false
            });
        }
        innerGrid.Children.Add(child);
        var sheenInset = Math.Max(6, radius * 0.55);
        innerGrid.Children.Add(new Border
        {
            Height = 1,
            VerticalAlignment = VerticalAlignment.Top,
            Margin = new Thickness(sheenInset - padding.Left, -padding.Top, sheenInset - padding.Right, 0),
            Background = TopSpecularSheenBrush,
            IsHitTestVisible = false
        });

        Brush rim = selected
            ? AccentBrush
            : (activeGlow && rail is not null ? TintPillFill(rail, 0x82, 0x62) : GlassRimBrush);

        return new Border
        {
            Background = selected ? GlassSelectedCardBrush : GlassCardBrush,
            BorderBrush = rim,
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(radius),
            Padding = padding,
            ClipToBounds = true,
            SnapsToDevicePixels = true,
            Child = innerGrid
        };
    }

    public static FrameworkElement DotMatrixPulse(int columns, string mode, SolidColorBrush tint)
        => new DotMatrixElement(columns, mode, tint);

    public static FrameworkElement SegmentedQuotaBar(
        double fillPercent,
        SolidColorBrush activeBrush,
        double height = 7.5,
        double? idealTickPercent = null,
        bool tickWarning = false,
        bool stale = false,
        int segments = 24)
        => new SegmentedQuotaElement(fillPercent, activeBrush, height, idealTickPercent, tickWarning, stale, segments);

    public static FrameworkElement SmoothQuotaBar(
        double fillPercent,
        SolidColorBrush activeBrush,
        double height = 7.0,
        double? idealTickPercent = null,
        bool tickWarning = false,
        bool stale = false)
        => new SmoothQuotaElement(fillPercent, activeBrush, height, idealTickPercent, tickWarning, stale);

    private sealed class SmoothQuotaElement : FrameworkElement
    {
        private readonly double _fillPct;
        private readonly SolidColorBrush _activeBrush;
        private readonly double _trackHeight;
        private readonly double? _tickPct;
        private readonly bool _tickWarn;
        private readonly bool _stale;

        public SmoothQuotaElement(
            double fillPercent,
            SolidColorBrush activeBrush,
            double trackHeight,
            double? idealTickPercent,
            bool tickWarning,
            bool stale)
        {
            _fillPct = Math.Clamp(fillPercent, 0.0, 100.0);
            _activeBrush = activeBrush;
            _trackHeight = Math.Max(4.0, trackHeight);
            _tickPct = idealTickPercent;
            _tickWarn = tickWarning;
            _stale = stale;
            Height = _tickPct.HasValue ? _trackHeight + 4.0 : _trackHeight;
            HorizontalAlignment = HorizontalAlignment.Stretch;
            SnapsToDevicePixels = true;
        }

        protected override void OnRender(DrawingContext dc)
        {
            base.OnRender(dc);
            var w = ActualWidth;
            var h = ActualHeight > 0 ? ActualHeight : Height;
            if (w <= 0 || h <= 0) return;

            var top = (h - _trackHeight) / 2.0;
            var r = _trackHeight / 2.0;
            var isExhausted = !_stale && _fillPct <= 0.5;
            var trackCol = isExhausted ? ErrCoralBrush.Color : SoftBrush.Color;
            var trackFill = HexA(
                isExhausted ? (IsDark ? (byte)0x42 : (byte)0x2E) : (IsDark ? (byte)0xC4 : (byte)0xD8),
                trackCol.R, trackCol.G, trackCol.B);
            dc.DrawRoundedRectangle(trackFill, null, new Rect(0, top, w, _trackHeight), r, r);

            if (_fillPct > 0.05)
            {
                var fillW = Math.Max(_trackHeight, w * (_fillPct / 100.0));
                fillW = Math.Min(w, fillW);
                var ac = _stale ? MutedBrush.Color : _activeBrush.Color;
                var activeFill = HexA(_stale ? (byte)0x78 : (byte)0xF4, ac.R, ac.G, ac.B);
                dc.DrawRoundedRectangle(activeFill, null, new Rect(0, top, fillW, _trackHeight), r, r);
            }

            if (!_stale && _tickPct is { } tp && !double.IsNaN(tp) && tp >= 0.0 && tp <= 100.0)
            {
                var tickRatio = Math.Clamp(tp / 100.0, 0.015, 0.985);
                const double tickW = 2.0;
                var left = Math.Clamp(w * tickRatio - tickW / 2.0, 0.0, Math.Max(0.0, w - tickW));
                dc.DrawRoundedRectangle(SurfaceBrush, null, new Rect(left - 1.0, 0, tickW + 2.0, h), tickW, tickW);
                var needleBrush = _tickWarn ? GateAmberBrush : MutedBrush;
                dc.DrawRoundedRectangle(needleBrush, null, new Rect(left, 0.5, tickW, Math.Max(2.0, h - 1.0)), tickW / 2.0, tickW / 2.0);
            }
        }
    }

    private sealed class DotMatrixElement : FrameworkElement
    {
        private readonly int _cols;
        private readonly string _mode;
        private readonly SolidColorBrush[] _palette;
        private double _phase;
        private System.Windows.Threading.DispatcherTimer? _timer;

        public DotMatrixElement(int columns, string mode, SolidColorBrush tint)
        {
            _cols = Math.Max(3, columns);
            _mode = mode ?? "standby";
            var tc = tint.Color;
            _palette = new SolidColorBrush[16];
            for (var i = 0; i < 16; i++)
            {
                var a = (byte)Math.Clamp((int)Math.Round((i / 15.0) * 255.0), 0, 255);
                var b = new SolidColorBrush(Color.FromArgb(a, tc.R, tc.G, tc.B));
                b.Freeze();
                _palette[i] = b;
            }
            const double dot = 2.6;
            const double gap = 2.2;
            Width = _cols * dot + (_cols - 1) * gap;
            Height = 2 * dot + gap;
            IsHitTestVisible = false;
            SnapsToDevicePixels = true;
            Loaded += OnLoaded;
            Unloaded += OnUnloaded;
            IsVisibleChanged += (_, _) => SyncTimer();
        }

        private void OnLoaded(object sender, RoutedEventArgs e) => SyncTimer();
        private void OnUnloaded(object sender, RoutedEventArgs e) => StopTimer();

        private void SyncTimer()
        {
            if (IsLoaded && IsVisible && _mode is "running" or "waiting")
            {
                if (_timer is null)
                {
                    _timer = new System.Windows.Threading.DispatcherTimer
                    {
                        Interval = TimeSpan.FromMilliseconds(220)
                    };
                    _timer.Tick += (_, _) =>
                    {
                        _phase = (_phase + 0.10) % 1.0;
                        InvalidateVisual();
                    };
                }
                if (!_timer.IsEnabled) _timer.Start();
            }
            else
            {
                StopTimer();
            }
        }

        private void StopTimer()
        {
            if (_timer is { IsEnabled: true }) _timer.Stop();
        }

        protected override void OnRender(DrawingContext dc)
        {
            base.OnRender(dc);
            const double dot = 2.6;
            const double gap = 2.2;
            const double r = dot / 2.0;
            for (var row = 0; row < 2; row++)
            {
                var cy = row * (dot + gap) + r;
                for (var col = 0; col < _cols; col++)
                {
                    var cx = col * (dot + gap) + r;
                    double intensity = _mode switch
                    {
                        "running" => ComputeWave(row, col),
                        "waiting" => ComputeBeacon(row, col),
                        "error" => (col == 0 || col == _cols - 1 || (col + row) % 2 == 0) ? 0.96 : 0.25,
                        "online" => col >= _cols - 3 ? 0.92 : (row == 1 ? 0.48 : 0.24),
                        _ => (col == _cols - 1 && row == 0) || (col == _cols - 2 && row == 1) ? 0.55 : 0.20
                    };
                    var bucket = Math.Clamp((int)Math.Round(intensity * 15.0), 0, 15);
                    dc.DrawEllipse(_palette[bucket], null, new Point(cx, cy), r, r);
                }
            }
        }

        private double ComputeWave(int row, int col)
        {
            var wavePos = _phase * _cols;
            var dist = Math.Abs(((col - wavePos + _cols * 1.5) % _cols) - _cols * 0.5);
            var rowShift = row == 1 ? 0.14 : 0.0;
            return Math.Clamp(1.08 - (dist + rowShift) * 0.42, 0.20, 1.0);
        }

        private double ComputeBeacon(int row, int col)
        {
            var primary = (row + col) % 2 == 0;
            var pulse = 0.5 + 0.5 * Math.Sin(_phase * Math.PI * 2.0);
            return primary ? (0.48 + 0.52 * pulse) : (0.95 - 0.55 * pulse);
        }
    }

    private sealed class SegmentedQuotaElement : FrameworkElement
    {
        private readonly double _fillPct;
        private readonly SolidColorBrush _activeBrush;
        private readonly double _trackHeight;
        private readonly double? _tickPct;
        private readonly bool _tickWarn;
        private readonly bool _stale;
        private readonly int _segments;

        public SegmentedQuotaElement(
            double fillPercent,
            SolidColorBrush activeBrush,
            double trackHeight,
            double? idealTickPercent,
            bool tickWarning,
            bool stale,
            int segments)
        {
            _fillPct = Math.Clamp(fillPercent, 0.0, 100.0);
            _activeBrush = activeBrush;
            _trackHeight = Math.Max(3.5, trackHeight);
            _tickPct = idealTickPercent;
            _tickWarn = tickWarning;
            _stale = stale;
            _segments = Math.Max(8, segments);
            Height = _tickPct.HasValue ? _trackHeight + 3.6 : _trackHeight;
            HorizontalAlignment = HorizontalAlignment.Stretch;
            SnapsToDevicePixels = true;
        }

        protected override void OnRender(DrawingContext dc)
        {
            base.OnRender(dc);
            var w = ActualWidth;
            var h = ActualHeight > 0 ? ActualHeight : Height;
            if (w <= 0 || h <= 0) return;

            var top = (h - _trackHeight) / 2.0;
            var gap = w < 150 ? 1.4 : 1.9;
            var cellW = Math.Max(1.6, (w - gap * (_segments - 1)) / _segments);
            var radius = Math.Min(1.6, _trackHeight * 0.26);

            var isExhausted = !_stale && _fillPct <= 0.5;
            var trackCol = isExhausted ? ErrCoralBrush.Color : SoftBrush.Color;
            var trackFill = HexA(
                isExhausted ? (IsDark ? (byte)0x42 : (byte)0x34) : (IsDark ? (byte)0xB8 : (byte)0xCC),
                trackCol.R, trackCol.G, trackCol.B);
            for (var i = 0; i < _segments; i++)
            {
                var left = i * (cellW + gap);
                dc.DrawRoundedRectangle(trackFill, null, new Rect(left, top, cellW, _trackHeight), radius, radius);
            }

            if (_fillPct > 0.05)
            {
                var fillRight = w * (_fillPct / 100.0);
                var ac = _stale ? MutedBrush.Color : _activeBrush.Color;
                var activeFill = HexA(_stale ? (byte)0x78 : (byte)0xF4, ac.R, ac.G, ac.B);
                dc.PushClip(new RectangleGeometry(new Rect(0, 0, fillRight, h)));
                for (var i = 0; i < _segments; i++)
                {
                    var left = i * (cellW + gap);
                    dc.DrawRoundedRectangle(activeFill, null, new Rect(left, top, cellW, _trackHeight), radius, radius);
                }
                dc.Pop();
            }

            if (!_stale && _tickPct is { } tp && !double.IsNaN(tp) && tp >= 0.0 && tp <= 100.0)
            {
                var tickRatio = Math.Clamp(tp / 100.0, 0.015, 0.985);
                var tickW = 2.2;
                var left = Math.Clamp(w * tickRatio - tickW / 2.0, 0.0, Math.Max(0.0, w - tickW));
                dc.DrawRoundedRectangle(SurfaceBrush, null, new Rect(left - 0.8, 0, tickW + 1.6, h), tickW, tickW);
                var needleBrush = _tickWarn ? GateAmberBrush : TextBrush;
                dc.DrawRoundedRectangle(needleBrush, null, new Rect(left, 0.4, tickW, Math.Max(2.0, h - 0.8)), tickW / 2.0, tickW / 2.0);
            }
        }
    }

    public static TextBlock Heading(string text, double size = 18) => new()
    {
        Text = text,
        FontFamily = AppFont,
        FontSize = size,
        FontWeight = FontWeights.SemiBold,
        Foreground = TextBrush,
        TextWrapping = TextWrapping.Wrap
    };

    public static TextBlock Body(string text, double size = 13.5, Brush? color = null) => new()
    {
        Text = text,
        FontFamily = AppFont,
        FontSize = size,
        Foreground = color ?? TextBrush,
        TextWrapping = TextWrapping.Wrap,
        LineHeight = size * 1.42
    };

    public static Button PrimaryButton(string label, Action onClick, bool enabled = true, string? glyph = null)
    {
        var fg = enabled ? OnAccentBrush : MutedBrush;
        var content = ButtonLabelRow(label, fg, FontWeights.Medium, glyph);
        var bg = AccentBrush;
        var hover = AccentHoverBrush;
        var border = new Border
        {
            Background = enabled ? bg : GlassTrackBrush,
            BorderBrush = GlassSubtleRimBrush,
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(ControlRadius),
            Padding = new Thickness(15, 8.5, 15, 8.5),
            SnapsToDevicePixels = true,
            Child = content,
            Opacity = enabled ? 1.0 : 0.78
        };
        var btn = BareButton(border, onClick, enabled);
        if (enabled)
        {
            btn.MouseEnter += (_, _) => border.Background = hover;
            btn.MouseLeave += (_, _) => border.Background = bg;
        }
        return btn;
    }

    /// <summary>
    /// Precision-milled Liquid Glass secondary button (10px radius, specular edge, zero puffy oval shape).
    /// </summary>
    public static Button SecondaryButton(string label, Action onClick, bool enabled = true, Brush? textBrush = null, string? glyph = null)
    {
        var fg = textBrush ?? AccentBrush;
        var content = ButtonLabelRow(label, fg, FontWeights.Medium, glyph);
        var bg = GlassButtonBrush;
        var hover = GlassButtonHoverBrush;
        var border = new Border
        {
            Background = bg,
            BorderBrush = GlassSubtleRimBrush,
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(ControlRadius),
            Padding = new Thickness(13, 7.5, 13, 7.5),
            SnapsToDevicePixels = true,
            Child = content,
            Opacity = enabled ? 1.0 : 0.5
        };
        var btn = BareButton(border, onClick, enabled);
        if (enabled)
        {
            btn.MouseEnter += (_, _) => border.Background = hover;
            btn.MouseLeave += (_, _) => border.Background = bg;
        }
        return btn;
    }

    /// <summary>
    /// Centers child vertically when it fits within available height, and anchors safely at Y=0 if taller so top headers never clip.
    /// </summary>
    private sealed class SafeVerticalCenterDecorator : Decorator
    {
        protected override Size MeasureOverride(Size constraint)
        {
            if (Child is null) return new Size(0, 0);
            Child.Measure(new Size(constraint.Width, double.PositiveInfinity));
            var desiredH = double.IsInfinity(constraint.Height)
                ? Child.DesiredSize.Height
                : Math.Min(constraint.Height, Child.DesiredSize.Height);
            return new Size(
                double.IsInfinity(constraint.Width) ? Child.DesiredSize.Width : constraint.Width,
                desiredH);
        }

        protected override Size ArrangeOverride(Size arrangeSize)
        {
            if (Child is null) return arrangeSize;
            var childH = Child.DesiredSize.Height;
            var y = childH <= arrangeSize.Height ? Math.Round((arrangeSize.Height - childH) / 2.0) : 0.0;
            Child.Arrange(new Rect(0, y, arrangeSize.Width, Math.Max(childH, 0.0)));
            return arrangeSize;
        }
    }

    public static UIElement SafeVerticalCenterHost(UIElement child) => new SafeVerticalCenterDecorator
    {
        ClipToBounds = true,
        Child = child
    };

    public static Button IconButton(
        string glyph,
        string tooltip,
        Action onClick,
        bool selected = false,
        bool enabled = true,
        double boxSize = 32,
        double iconSize = 16.5,
        bool highContrast = false,
        bool inCapsule = false)
    {
        var ink = selected ? AccentBrush : (highContrast ? TextBrush : MutedBrush);
        var icon = new MonitorIcon(glyph, ink, iconSize)
        {
            Opacity = !selected && highContrast ? 0.84 : 1.0
        };
        var selectedCapsuleFill = IsDark ? HexA(0x38, 0xAF, 0xC8, 0xDF) : HexA(0x22, 0x46, 0x69, 0x87);
        var bg = selected ? (inCapsule ? selectedCapsuleFill : GlassTrayBrush) : Brushes.Transparent;
        var rim = selected && !inCapsule ? GlassTrayRimBrush : Brushes.Transparent;
        var hover = inCapsule
            ? (IsDark ? HexA(0x2E, 0xFF, 0xFF, 0xFF) : HexA(0x46, 0xFF, 0xFF, 0xFF))
            : GlassButtonHoverBrush;
        var border = new Border
        {
            Width = boxSize,
            Height = boxSize,
            CornerRadius = new CornerRadius(5.5),
            Background = bg,
            BorderBrush = rim,
            BorderThickness = new Thickness(inCapsule ? 0 : 1),
            SnapsToDevicePixels = true,
            Child = icon,
            Opacity = enabled ? 1.0 : 0.4
        };
        var btn = BareButton(border, onClick, enabled);
        btn.ToolTip = tooltip;
        if (enabled)
        {
            btn.MouseEnter += (_, _) =>
            {
                border.Background = selected ? (inCapsule ? selectedCapsuleFill : GlassTrayBrush) : hover;
                if (!inCapsule) border.BorderBrush = GlassSubtleRimBrush;
                if (!selected)
                {
                    icon.Ink = TextBrush;
                    icon.Opacity = 1.0;
                    icon.InvalidateVisual();
                }
            };
            btn.MouseLeave += (_, _) =>
            {
                border.Background = bg;
                if (!inCapsule) border.BorderBrush = rim;
                if (!selected)
                {
                    icon.Ink = ink;
                    icon.Opacity = highContrast ? 0.84 : 1.0;
                    icon.InvalidateVisual();
                }
            };
        }
        return btn;
    }

    private enum MacGlyphKind { Minimize, Zoom, Restore, Close }

    /// <summary>
    /// Direct 1:1 DIP vector renderer for authentic macOS traffic-light symbols (zero ScaleTransform sub-pixel blur).
    /// </summary>
    private sealed class MacTrafficGlyph : FrameworkElement
    {
        public MacGlyphKind Kind { get; set; }
        public Brush Ink { get; set; }

        public MacTrafficGlyph(MacGlyphKind kind, Brush ink, double size)
        {
            Kind = kind;
            Ink = ink;
            Width = size;
            Height = size;
            IsHitTestVisible = false;
            SnapsToDevicePixels = true;
        }

        protected override void OnRender(DrawingContext dc)
        {
            base.OnRender(dc);
            var w = ActualWidth > 0 ? ActualWidth : Width;
            var h = ActualHeight > 0 ? ActualHeight : Height;
            if (w <= 0 || h <= 0) return;

            var cx = w / 2.0;
            var cy = h / 2.0;

            switch (Kind)
            {
                case MacGlyphKind.Minimize:
                    dc.DrawRoundedRectangle(Ink, null, new Rect(cx - 2.9, cy - 0.68, 5.8, 1.36), 0.68, 0.68);
                    break;

                case MacGlyphKind.Zoom:
                {
                    // Authentic macOS Green Zoom symbol: two crisp solid opposing right-triangles forming a diagonal-split square
                    var g = new StreamGeometry();
                    using (var ctx = g.Open())
                    {
                        ctx.BeginFigure(new Point(cx - 2.55, cy - 2.55), isFilled: true, isClosed: true);
                        ctx.LineTo(new Point(cx + 1.25, cy - 2.55), isStroked: false, isSmoothJoin: false);
                        ctx.LineTo(new Point(cx - 2.55, cy + 1.25), isStroked: false, isSmoothJoin: false);

                        ctx.BeginFigure(new Point(cx + 2.55, cy + 2.55), isFilled: true, isClosed: true);
                        ctx.LineTo(new Point(cx - 1.25, cy + 2.55), isStroked: false, isSmoothJoin: false);
                        ctx.LineTo(new Point(cx + 2.55, cy - 1.25), isStroked: false, isSmoothJoin: false);
                    }
                    g.Freeze();
                    dc.DrawGeometry(Ink, null, g);
                    break;
                }

                case MacGlyphKind.Restore:
                {
                    // Opposing solid triangles pointing inward toward center
                    var g = new StreamGeometry();
                    using (var ctx = g.Open())
                    {
                        ctx.BeginFigure(new Point(cx - 0.4, cy - 0.4), isFilled: true, isClosed: true);
                        ctx.LineTo(new Point(cx - 3.0, cy - 0.4), isStroked: false, isSmoothJoin: false);
                        ctx.LineTo(new Point(cx - 0.4, cy - 3.0), isStroked: false, isSmoothJoin: false);

                        ctx.BeginFigure(new Point(cx + 0.4, cy + 0.4), isFilled: true, isClosed: true);
                        ctx.LineTo(new Point(cx + 3.0, cy + 0.4), isStroked: false, isSmoothJoin: false);
                        ctx.LineTo(new Point(cx + 0.4, cy + 3.0), isStroked: false, isSmoothJoin: false);
                    }
                    g.Freeze();
                    dc.DrawGeometry(Ink, null, g);
                    break;
                }

                case MacGlyphKind.Close:
                {
                    var pen = new Pen(Ink, 1.42)
                    {
                        StartLineCap = PenLineCap.Round,
                        EndLineCap = PenLineCap.Round
                    };
                    dc.DrawLine(pen, new Point(cx - 2.2, cy - 2.2), new Point(cx + 2.2, cy + 2.2));
                    dc.DrawLine(pen, new Point(cx + 2.2, cy - 2.2), new Point(cx - 2.2, cy + 2.2));
                    break;
                }
            }
        }
    }

    private static (Button Button, Action<bool> SetClusterHover) BuildMacGlassJewel(
        MacGlyphKind glyphKind,
        string tooltip,
        Action onClick,
        Brush idleFill,
        Brush hoverFill,
        Brush rimBrush,
        Brush idleInk,
        Brush hoverInk,
        bool compact)
    {
        var hitW = compact ? 19.0 : 22.0;
        var hitH = compact ? 20.0 : 22.0;
        var diameter = compact ? 12.5 : 13.5;

        var icon = new MacTrafficGlyph(glyphKind, idleInk, diameter)
        {
            HorizontalAlignment = HorizontalAlignment.Center,
            VerticalAlignment = VerticalAlignment.Center,
            Opacity = 0.56
        };

        var jewel = new Border
        {
            Width = diameter,
            Height = diameter,
            CornerRadius = new CornerRadius(diameter / 2.0),
            Background = idleFill,
            BorderBrush = rimBrush,
            BorderThickness = new Thickness(0.8),
            HorizontalAlignment = HorizontalAlignment.Center,
            VerticalAlignment = VerticalAlignment.Center,
            SnapsToDevicePixels = true,
            Child = icon
        };

        var hitHost = new Grid
        {
            Width = hitW,
            Height = hitH,
            Background = Brushes.Transparent
        };
        hitHost.Children.Add(jewel);

        var btn = BareButton(hitHost, onClick, true);
        btn.ToolTip = tooltip;

        var selfHover = false;
        var clusterHover = false;

        void SyncGlyph()
        {
            icon.Ink = selfHover ? hoverInk : idleInk;
            icon.Opacity = selfHover ? 1.0 : (clusterHover ? 0.92 : 0.56);
            icon.InvalidateVisual();
        }

        btn.MouseEnter += (_, _) =>
        {
            selfHover = true;
            jewel.Background = hoverFill;
            SyncGlyph();
        };
        btn.MouseLeave += (_, _) =>
        {
            selfHover = false;
            jewel.Background = idleFill;
            SyncGlyph();
        };

        void OnClusterHover(bool hovered)
        {
            clusterHover = hovered;
            SyncGlyph();
        }

        return (btn, OnClusterHover);
    }

    private static Grid WrapChromeCapsule(UIElement inner, double height, double radius, double padX)
    {
        var wrapper = new Grid
        {
            VerticalAlignment = VerticalAlignment.Center
        };
        wrapper.Children.Add(new Border
        {
            IsHitTestVisible = false,
            CacheMode = new BitmapCache(),
            CornerRadius = new CornerRadius(radius),
            Background = IsDark ? HexA(0x40, 0x06, 0x0C, 0x12) : HexA(0x24, 0xCC, 0xDA, 0xE8),
            Margin = new Thickness(1),
            Effect = new DropShadowEffect
            {
                Color = IsDark ? Colors.Black : Color.FromRgb(0x16, 0x32, 0x4E),
                BlurRadius = 8,
                ShadowDepth = 1.5,
                Direction = 270,
                Opacity = IsDark ? 0.28 : 0.075
            }
        });

        var innerGrid = new Grid();
        innerGrid.Children.Add(inner);
        innerGrid.Children.Add(new Border
        {
            Height = 1,
            VerticalAlignment = VerticalAlignment.Top,
            Margin = new Thickness(Math.Max(3, radius * 0.5) - padX, 0, Math.Max(3, radius * 0.5) - padX, 0),
            Background = TopSpecularSheenBrush,
            IsHitTestVisible = false
        });

        wrapper.Children.Add(new Border
        {
            Height = height,
            CornerRadius = new CornerRadius(radius),
            Background = GlassChromeCapsuleBrush,
            BorderBrush = GlassChromeCapsuleRimBrush,
            BorderThickness = new Thickness(1),
            Padding = new Thickness(padX, 0, padX, 0),
            SnapsToDevicePixels = true,
            Child = innerGrid
        });
        return wrapper;
    }

    /// <summary>
    /// Mac-inspired 3-button Liquid Glass window controls:
    /// Satin Amber (#FEBC2E) · Satin Green (#28C840) · Satin Coral Red (#FF5F57)
    /// with 1:1 vector-drawn macOS symbols inside an architectural Liquid Glass capsule.
    /// </summary>
    public static FrameworkElement MacWindowControlsCapsule(
        Action onMinimize,
        Action onZoomOrRestore,
        Action onClose,
        bool isMaximized = false,
        bool compact = false,
        string? zoomTooltip = null)
    {
        var subtleRim = HexA(0x28, 0x00, 0x00, 0x00);

        var amberIdle = VerticalGradient(Color.FromRgb(0xFE, 0xC1, 0x38), Color.FromRgb(0xF3, 0xB0, 0x1E));
        var amberHover = VerticalGradient(Color.FromRgb(0xFF, 0xCD, 0x56), Color.FromRgb(0xFB, 0xBC, 0x2C));

        var greenIdle = VerticalGradient(Color.FromRgb(0x30, 0xCE, 0x48), Color.FromRgb(0x23, 0xBA, 0x3A));
        var greenHover = VerticalGradient(Color.FromRgb(0x42, 0xDC, 0x59), Color.FromRgb(0x2B, 0xC8, 0x43));

        var redIdle = VerticalGradient(Color.FromRgb(0xFF, 0x64, 0x5C), Color.FromRgb(0xF0, 0x4E, 0x46));
        var redHover = VerticalGradient(Color.FromRgb(0xFF, 0x78, 0x70), Color.FromRgb(0xFF, 0x5C, 0x54));

        var gap = compact ? 2.5 : 3.5;

        var (minBtn, minCluster) = BuildMacGlassJewel(
            MacGlyphKind.Minimize,
            "最小化",
            onMinimize,
            amberIdle,
            amberHover,
            subtleRim,
            Hex(0x6B, 0x43, 0x00),
            Hex(0x42, 0x28, 0x00),
            compact);
        minBtn.Margin = new Thickness(0, 0, gap, 0);

        var resolvedZoomTip = zoomTooltip ?? (isMaximized ? "向下还原" : "最大化");
        var (zoomBtn, zoomCluster) = BuildMacGlassJewel(
            isMaximized ? MacGlyphKind.Restore : MacGlyphKind.Zoom,
            resolvedZoomTip,
            onZoomOrRestore,
            greenIdle,
            greenHover,
            subtleRim,
            Hex(0x0A, 0x4F, 0x17),
            Hex(0x05, 0x33, 0x0D),
            compact);
        zoomBtn.Margin = new Thickness(0, 0, gap, 0);

        var (closeBtn, closeCluster) = BuildMacGlassJewel(
            MacGlyphKind.Close,
            "关闭",
            onClose,
            redIdle,
            redHover,
            subtleRim,
            Hex(0x6E, 0x0E, 0x0A),
            Hex(0x45, 0x06, 0x04),
            compact);

        var row = new StackPanel
        {
            Orientation = Orientation.Horizontal,
            VerticalAlignment = VerticalAlignment.Center
        };
        row.Children.Add(minBtn);
        row.Children.Add(zoomBtn);
        row.Children.Add(closeBtn);

        var capsule = WrapChromeCapsule(
            row,
            height: compact ? 24.0 : 28.0,
            radius: compact ? 6.5 : 7.0,
            padX: compact ? 4.0 : 5.0);
        capsule.MouseEnter += (_, _) =>
        {
            minCluster(true);
            zoomCluster(true);
            closeCluster(true);
        };
        capsule.MouseLeave += (_, _) =>
        {
            minCluster(false);
            zoomCluster(false);
            closeCluster(false);
        };
        return capsule;
    }

    /// <summary>
    /// Matching single-jewel Satin Coral Red Liquid Glass close capsule for modal dialogs.
    /// </summary>
    public static FrameworkElement MacCloseCapsule(Action onClose, string tooltip = "关闭 (Esc)")
    {
        var subtleRim = HexA(0x28, 0x00, 0x00, 0x00);
        var redIdle = VerticalGradient(Color.FromRgb(0xFF, 0x64, 0x5C), Color.FromRgb(0xF0, 0x4E, 0x46));
        var redHover = VerticalGradient(Color.FromRgb(0xFF, 0x78, 0x70), Color.FromRgb(0xFF, 0x5C, 0x54));

        var (closeBtn, closeCluster) = BuildMacGlassJewel(
            MacGlyphKind.Close,
            tooltip,
            onClose,
            redIdle,
            redHover,
            subtleRim,
            Hex(0x6E, 0x0E, 0x0A),
            Hex(0x45, 0x06, 0x04),
            compact: false);

        var capsule = WrapChromeCapsule(closeBtn, height: 26.0, radius: 6.5, padX: 2.0);
        capsule.MouseEnter += (_, _) => closeCluster(true);
        capsule.MouseLeave += (_, _) => closeCluster(false);
        return capsule;
    }

    private static UIElement ButtonLabelRow(string label, Brush fg, FontWeight weight, string? glyph)
    {
        var txt = new TextBlock
        {
            Text = label,
            FontFamily = AppFont,
            FontSize = 13,
            FontWeight = weight,
            Foreground = fg,
            VerticalAlignment = VerticalAlignment.Center
        };
        if (string.IsNullOrEmpty(glyph))
        {
            txt.HorizontalAlignment = HorizontalAlignment.Center;
            return txt;
        }
        var row = new StackPanel
        {
            Orientation = Orientation.Horizontal,
            HorizontalAlignment = HorizontalAlignment.Center,
            VerticalAlignment = VerticalAlignment.Center
        };
        var icon = new MonitorIcon(glyph, fg, 15) { Margin = new Thickness(0, 0, 6, 0) };
        row.Children.Add(icon);
        row.Children.Add(txt);
        return row;
    }

    public static Button LinkButton(string label, Action onClick, bool enabled = true, Brush? color = null)
    {
        var text = new TextBlock
        {
            Text = label,
            FontFamily = AppFont,
            FontSize = 12.5,
            Foreground = color ?? AccentBrush,
            Opacity = enabled ? 1.0 : 0.5
        };
        return BareButton(text, onClick, enabled);
    }

    /// <summary>
    /// Horizontal row panel that measures each child's exact pixel text width and distributes
    /// leftover width EQUALLY to every child, guaranteeing identical left/right whitespace around every label.
    /// </summary>
    private sealed class EqualPaddingRowPanel : Panel
    {
        public double Gap { get; set; } = 3.0;

        protected override Size MeasureOverride(Size availableSize)
        {
            var count = InternalChildren.Count;
            if (count == 0) return new Size(0, 0);

            double sumWidth = 0;
            double maxHeight = 0;
            var unbounded = new Size(double.PositiveInfinity, availableSize.Height);
            for (var i = 0; i < count; i++)
            {
                var child = InternalChildren[i];
                child.Measure(unbounded);
                sumWidth += child.DesiredSize.Width;
                if (child.DesiredSize.Height > maxHeight)
                    maxHeight = child.DesiredSize.Height;
            }
            sumWidth += Math.Max(0, count - 1) * Gap;
            var desiredWidth = double.IsInfinity(availableSize.Width) ? sumWidth : Math.Max(sumWidth, availableSize.Width);
            return new Size(desiredWidth, maxHeight);
        }

        protected override Size ArrangeOverride(Size finalSize)
        {
            var count = InternalChildren.Count;
            if (count == 0) return finalSize;

            double naturalSum = 0;
            for (var i = 0; i < count; i++)
                naturalSum += InternalChildren[i].DesiredSize.Width;

            var totalGap = Math.Max(0, count - 1) * Gap;
            var availWidth = Math.Max(0, finalSize.Width - totalGap);

            double x = 0;
            if (availWidth >= naturalSum || naturalSum <= 0)
            {
                var extraPerItem = (availWidth - naturalSum) / count;
                for (var i = 0; i < count; i++)
                {
                    var child = InternalChildren[i];
                    var w = Math.Max(0, child.DesiredSize.Width + extraPerItem);
                    child.Arrange(new Rect(x, 0, w, finalSize.Height));
                    x += w + Gap;
                }
            }
            else
            {
                var scale = availWidth / naturalSum;
                for (var i = 0; i < count; i++)
                {
                    var child = InternalChildren[i];
                    var w = Math.Max(0, child.DesiredSize.Width * scale);
                    child.Arrange(new Rect(x, 0, w, finalSize.Height));
                    x += w + Gap;
                }
            }
            return finalSize;
        }
    }

    /// <summary>
    /// Liquid Glass Segmented Control (1:1 family aesthetic with Android NativeGlassNavigation tray &amp; macOS segmented Picker).
    /// Uses EqualPaddingRowPanel so every option gets identical left &amp; right whitespace and never squeezes CJK labels.
    /// </summary>
    public static Border SegmentedControl(
        IReadOnlyList<(string Label, bool Selected, Action OnClick)> items,
        bool equalColumns = false,
        bool compact = false)
    {
        var outerRadius = compact ? 6.5 : 7.0;
        var innerRadius = compact ? 5.0 : 5.5;

        Panel hostPanel;
        Grid? eqGrid = null;
        if (equalColumns)
        {
            eqGrid = new Grid();
            for (var i = 0; i < items.Count; i++)
                eqGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            hostPanel = eqGrid;
        }
        else
        {
            hostPanel = new EqualPaddingRowPanel { Gap = 3.0 };
        }

        for (var i = 0; i < items.Count; i++)
        {
            var (label, selected, onClick) = items[i];
            var segmentInner = new Grid();

            var txt = new TextBlock
            {
                Text = label,
                FontFamily = AppFont,
                FontSize = compact ? 11.5 : 12.5,
                FontWeight = selected ? FontWeights.SemiBold : FontWeights.Normal,
                Foreground = selected ? TextBrush : MutedBrush,
                HorizontalAlignment = HorizontalAlignment.Center,
                VerticalAlignment = VerticalAlignment.Center,
                TextWrapping = TextWrapping.NoWrap,
                TextTrimming = TextTrimming.CharacterEllipsis,
                Margin = new Thickness(0, 0, 0, selected ? 1.5 : 0)
            };
            segmentInner.Children.Add(txt);

            if (selected)
            {
                // Persistent 10x2px Nordic Slate indicator mark matching NativeGlassNavigation line 265
                segmentInner.Children.Add(new Border
                {
                    Width = 10,
                    Height = 2,
                    CornerRadius = new CornerRadius(1),
                    Background = AccentBrush,
                    HorizontalAlignment = HorizontalAlignment.Center,
                    VerticalAlignment = VerticalAlignment.Bottom,
                    Margin = new Thickness(0, 0, 0, -3)
                });
            }

            var segBorder = new Border
            {
                Background = selected ? GlassTrayBrush : Brushes.Transparent,
                BorderBrush = selected ? GlassTrayRimBrush : Brushes.Transparent,
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(innerRadius),
                Padding = compact ? new Thickness(6, 5, 6, 5) : new Thickness(8, 6, 8, 6),
                Margin = equalColumns
                    ? new Thickness(i == 0 ? 0 : 1.5, 0, i == items.Count - 1 ? 0 : 1.5, 0)
                    : new Thickness(0),
                SnapsToDevicePixels = true,
                Child = segmentInner
            };

            var btn = BareButton(segBorder, onClick, true);
            if (!selected)
            {
                btn.MouseEnter += (_, _) =>
                {
                    segBorder.Background = HoverBrush;
                    txt.Foreground = TextBrush;
                };
                btn.MouseLeave += (_, _) =>
                {
                    segBorder.Background = Brushes.Transparent;
                    txt.Foreground = MutedBrush;
                };
            }
            if (eqGrid is not null)
                Grid.SetColumn(btn, i);
            hostPanel.Children.Add(btn);
        }

        return new Border
        {
            Background = GlassTrackBrush,
            BorderBrush = GlassSubtleRimBrush,
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(outerRadius),
            Padding = new Thickness(3),
            SnapsToDevicePixels = true,
            Child = hostPanel
        };
    }

    public static FrameworkElement FilterTabsRow(
        IReadOnlyList<(string Label, bool Selected, Action OnClick)> items,
        bool compact = false)
    {
        var row = new StackPanel { Orientation = Orientation.Horizontal };
        var fontSize = compact ? 12.0 : 12.5;
        var padX = compact ? 8.5 : 10.5;
        var padY = compact ? 3.5 : 4.0;
        for (var i = 0; i < items.Count; i++)
        {
            var (label, selected, onClick) = items[i];
            var txt = new TextBlock
            {
                Text = label,
                FontFamily = AppFont,
                FontSize = fontSize,
                FontWeight = selected ? FontWeights.SemiBold : FontWeights.Medium,
                Foreground = selected ? TextBrush : MutedBrush,
                TextWrapping = TextWrapping.NoWrap,
                VerticalAlignment = VerticalAlignment.Center
            };
            var pill = new Border
            {
                Background = selected ? GlassTrayBrush : Brushes.Transparent,
                BorderBrush = selected ? GlassTrayRimBrush : Brushes.Transparent,
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(ControlRadius - 1),
                Padding = new Thickness(padX, padY, padX, padY),
                Margin = new Thickness(0, 0, i == items.Count - 1 ? 0 : 2.5, 0),
                SnapsToDevicePixels = true,
                Child = txt
            };
            var btn = BareButton(pill, onClick, true);
            if (!selected)
            {
                btn.MouseEnter += (_, _) =>
                {
                    pill.Background = HoverBrush;
                    txt.Foreground = TextBrush;
                };
                btn.MouseLeave += (_, _) =>
                {
                    pill.Background = Brushes.Transparent;
                    txt.Foreground = MutedBrush;
                };
            }
            row.Children.Add(btn);
        }
        return new Border
        {
            HorizontalAlignment = HorizontalAlignment.Left,
            Background = GlassTrackBrush,
            BorderBrush = GlassSubtleRimBrush,
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(ControlRadius),
            Padding = new Thickness(compact ? 2.5 : 3.0, compact ? 2.0 : 2.5, compact ? 2.5 : 3.0, compact ? 2.0 : 2.5),
            SnapsToDevicePixels = true,
            Child = row
        };
    }

    public static Border SectionCaptionPill(string text)
    {
        var txt = new TextBlock
        {
            Text = text,
            FontFamily = AppFont,
            FontSize = 11.4,
            FontWeight = FontWeights.Medium,
            Foreground = TextBrush,
            Opacity = 0.86,
            TextWrapping = TextWrapping.NoWrap,
            TextTrimming = TextTrimming.CharacterEllipsis,
            VerticalAlignment = VerticalAlignment.Center
        };
        return new Border
        {
            Background = GlassTrackBrush,
            BorderBrush = GlassSubtleRimBrush,
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(11),
            Padding = new Thickness(9.5, 2.5, 9.5, 2.5),
            SnapsToDevicePixels = true,
            Child = txt
        };
    }

    public static Button BareButton(UIElement content, Action onClick, bool enabled = true)
    {
        var template = new ControlTemplate(typeof(Button));
        var presenter = new FrameworkElementFactory(typeof(ContentPresenter));
        template.VisualTree = presenter;

        var btn = new Button
        {
            Content = content,
            Template = template,
            Cursor = enabled ? Cursors.Hand : Cursors.Arrow,
            IsEnabled = enabled,
            Background = Brushes.Transparent,
            BorderThickness = new Thickness(0),
            Focusable = true
        };
        btn.Click += (_, _) => { if (btn.IsEnabled) onClick(); };
        return btn;
    }

    public static void SetButtonState(Button btn, string label, bool enabled, bool primary = true)
    {
        btn.IsEnabled = enabled;
        btn.Cursor = enabled ? Cursors.Hand : Cursors.Arrow;
        if (btn.Content is Border border)
        {
            border.Opacity = enabled ? 1.0 : (primary ? 0.78 : 0.5);
            if (primary)
            {
                border.Background = enabled ? AccentBrush : GlassTrackBrush;
                border.BorderBrush = GlassSubtleRimBrush;
            }
            var targetFg = primary ? (enabled ? OnAccentBrush : MutedBrush) : null;
            if (border.Child is TextBlock tb)
            {
                tb.Text = label;
                if (targetFg is not null) tb.Foreground = targetFg;
            }
            else if (border.Child is StackPanel sp)
            {
                if (sp.Children.OfType<TextBlock>().FirstOrDefault() is { } rowTb)
                {
                    rowTb.Text = label;
                    if (targetFg is not null) rowTb.Foreground = targetFg;
                }
                if (targetFg is not null && sp.Children.OfType<MonitorIcon>().FirstOrDefault() is { } rowIcon)
                {
                    rowIcon.Ink = targetFg;
                    rowIcon.InvalidateVisual();
                }
            }
        }
    }

    public static TextBox StyledTextBox(string initial = "", string placeholder = "", bool multiline = false)
    {
        var template = new ControlTemplate(typeof(TextBox));
        var bd = new FrameworkElementFactory(typeof(Border), "Bd");
        bd.SetValue(Border.BackgroundProperty, new TemplateBindingExtension(Control.BackgroundProperty));
        bd.SetValue(Border.BorderBrushProperty, new TemplateBindingExtension(Control.BorderBrushProperty));
        bd.SetValue(Border.BorderThicknessProperty, new TemplateBindingExtension(Control.BorderThicknessProperty));
        bd.SetValue(Border.CornerRadiusProperty, new CornerRadius(ControlRadius));

        var grid = new FrameworkElementFactory(typeof(Grid));
        var contentHost = new FrameworkElementFactory(typeof(ScrollViewer), "PART_ContentHost");
        contentHost.SetValue(FrameworkElement.MarginProperty, new Thickness(0));
        grid.AppendChild(contentHost);

        var watermark = new FrameworkElementFactory(typeof(TextBlock), "Watermark");
        watermark.SetValue(TextBlock.TextProperty, new TemplateBindingExtension(FrameworkElement.TagProperty));
        watermark.SetValue(TextBlock.FontFamilyProperty, AppFont);
        watermark.SetValue(TextBlock.FontSizeProperty, 13.5);
        watermark.SetValue(TextBlock.ForegroundProperty, MutedBrush);
        watermark.SetValue(TextBlock.PaddingProperty, new Thickness(12, 8.5, 12, 8.5));
        watermark.SetValue(UIElement.IsHitTestVisibleProperty, false);
        watermark.SetValue(UIElement.VisibilityProperty, Visibility.Collapsed);
        watermark.SetValue(TextBlock.TextTrimmingProperty, TextTrimming.CharacterEllipsis);
        grid.AppendChild(watermark);

        bd.AppendChild(grid);
        template.VisualTree = bd;

        var emptyTrigger = new Trigger { Property = TextBox.TextProperty, Value = "" };
        emptyTrigger.Setters.Add(new Setter(UIElement.VisibilityProperty, Visibility.Visible, "Watermark"));
        template.Triggers.Add(emptyTrigger);

        var nullTrigger = new Trigger { Property = TextBox.TextProperty, Value = null };
        nullTrigger.Setters.Add(new Setter(UIElement.VisibilityProperty, Visibility.Visible, "Watermark"));
        template.Triggers.Add(nullTrigger);

        var focusTrigger = new Trigger { Property = UIElement.IsKeyboardFocusWithinProperty, Value = true };
        focusTrigger.Setters.Add(new Setter(Border.BorderBrushProperty, AccentBrush, "Bd"));
        template.Triggers.Add(focusTrigger);

        return new TextBox
        {
            Text = initial,
            Tag = placeholder,
            Template = template,
            FontFamily = AppFont,
            FontSize = 13.5,
            Foreground = TextBrush,
            CaretBrush = AccentBrush,
            Background = GlassInputBrush,
            BorderBrush = GlassSubtleRimBrush,
            BorderThickness = new Thickness(1),
            Padding = new Thickness(10, 8, 10, 8),
            AcceptsReturn = multiline,
            TextWrapping = multiline ? TextWrapping.Wrap : TextWrapping.NoWrap,
            VerticalScrollBarVisibility = multiline ? ScrollBarVisibility.Auto : ScrollBarVisibility.Hidden
        };
    }

    public static ComboBox StyledComboBox()
    {
        var itemTemplate = new ControlTemplate(typeof(ComboBoxItem));
        var itemBd = new FrameworkElementFactory(typeof(Border), "ItemBd");
        itemBd.SetValue(Border.BackgroundProperty, Brushes.Transparent);
        itemBd.SetValue(Border.CornerRadiusProperty, new CornerRadius(5));
        itemBd.SetValue(Border.PaddingProperty, new Thickness(10, 7, 10, 7));
        itemBd.SetValue(FrameworkElement.MarginProperty, new Thickness(4, 2, 4, 2));
        var itemPresenter = new FrameworkElementFactory(typeof(ContentPresenter));
        itemBd.AppendChild(itemPresenter);
        itemTemplate.VisualTree = itemBd;

        var hoverTrigger = new Trigger { Property = UIElement.IsMouseOverProperty, Value = true };
        hoverTrigger.Setters.Add(new Setter(Border.BackgroundProperty, HoverBrush, "ItemBd"));
        itemTemplate.Triggers.Add(hoverTrigger);

        var selTrigger = new Trigger { Property = ListBoxItem.IsSelectedProperty, Value = true };
        selTrigger.Setters.Add(new Setter(Border.BackgroundProperty, SoftBrush, "ItemBd"));
        itemTemplate.Triggers.Add(selTrigger);

        var itemStyle = new Style(typeof(ComboBoxItem));
        itemStyle.Setters.Add(new Setter(Control.ForegroundProperty, TextBrush));
        itemStyle.Setters.Add(new Setter(Control.FontFamilyProperty, AppFont));
        itemStyle.Setters.Add(new Setter(Control.FontSizeProperty, 13.0));
        itemStyle.Setters.Add(new Setter(Control.TemplateProperty, itemTemplate));

        var toggleTemplate = new ControlTemplate(typeof(ToggleButton));
        var toggleBd = new FrameworkElementFactory(typeof(Border), "ToggleBd");
        toggleBd.SetValue(Border.BackgroundProperty, GlassInputBrush);
        toggleBd.SetValue(Border.BorderBrushProperty, GlassSubtleRimBrush);
        toggleBd.SetValue(Border.BorderThicknessProperty, new Thickness(1));
        toggleBd.SetValue(Border.CornerRadiusProperty, new CornerRadius(ControlRadius));
        var arrow = new FrameworkElementFactory(typeof(TextBlock));
        arrow.SetValue(TextBlock.TextProperty, "▾");
        arrow.SetValue(TextBlock.FontSizeProperty, 12.0);
        arrow.SetValue(TextBlock.ForegroundProperty, MutedBrush);
        arrow.SetValue(FrameworkElement.HorizontalAlignmentProperty, HorizontalAlignment.Right);
        arrow.SetValue(FrameworkElement.VerticalAlignmentProperty, VerticalAlignment.Center);
        arrow.SetValue(FrameworkElement.MarginProperty, new Thickness(0, 0, 12, 0));
        toggleBd.AppendChild(arrow);
        toggleTemplate.VisualTree = toggleBd;

        var toggleHover = new Trigger { Property = UIElement.IsMouseOverProperty, Value = true };
        toggleHover.Setters.Add(new Setter(Border.BorderBrushProperty, AccentBrush, "ToggleBd"));
        toggleTemplate.Triggers.Add(toggleHover);

        var comboTemplate = new ControlTemplate(typeof(ComboBox));
        var rootGrid = new FrameworkElementFactory(typeof(Grid));

        var toggleBtn = new FrameworkElementFactory(typeof(ToggleButton), "ToggleButton");
        toggleBtn.SetValue(Control.TemplateProperty, toggleTemplate);
        toggleBtn.SetValue(UIElement.FocusableProperty, false);
        toggleBtn.SetValue(ToggleButton.ClickModeProperty, ClickMode.Press);
        toggleBtn.SetBinding(ToggleButton.IsCheckedProperty, new System.Windows.Data.Binding("IsDropDownOpen")
        {
            Mode = System.Windows.Data.BindingMode.TwoWay,
            RelativeSource = new System.Windows.Data.RelativeSource(System.Windows.Data.RelativeSourceMode.TemplatedParent)
        });
        rootGrid.AppendChild(toggleBtn);

        var contentSite = new FrameworkElementFactory(typeof(ContentPresenter), "ContentSite");
        contentSite.SetValue(UIElement.IsHitTestVisibleProperty, false);
        contentSite.SetValue(ContentPresenter.ContentProperty, new TemplateBindingExtension(ComboBox.SelectionBoxItemProperty));
        contentSite.SetValue(ContentPresenter.ContentTemplateProperty, new TemplateBindingExtension(ComboBox.SelectionBoxItemTemplateProperty));
        contentSite.SetValue(FrameworkElement.MarginProperty, new Thickness(12, 8, 28, 8));
        contentSite.SetValue(FrameworkElement.VerticalAlignmentProperty, VerticalAlignment.Center);
        contentSite.SetValue(FrameworkElement.HorizontalAlignmentProperty, HorizontalAlignment.Left);
        rootGrid.AppendChild(contentSite);

        var popup = new FrameworkElementFactory(typeof(Popup), "Popup");
        popup.SetValue(Popup.PlacementProperty, PlacementMode.Bottom);
        popup.SetValue(Popup.AllowsTransparencyProperty, true);
        popup.SetValue(UIElement.FocusableProperty, false);
        popup.SetValue(Popup.PopupAnimationProperty, PopupAnimation.Fade);
        popup.SetBinding(Popup.IsOpenProperty, new System.Windows.Data.Binding("IsDropDownOpen")
        {
            RelativeSource = new System.Windows.Data.RelativeSource(System.Windows.Data.RelativeSourceMode.TemplatedParent)
        });

        var dropBorder = new FrameworkElementFactory(typeof(Border));
        dropBorder.SetValue(Border.BackgroundProperty, SurfaceBrush);
        dropBorder.SetValue(Border.BorderBrushProperty, GlassRimBrush);
        dropBorder.SetValue(Border.BorderThicknessProperty, new Thickness(1));
        dropBorder.SetValue(Border.CornerRadiusProperty, new CornerRadius(PodRadius));
        dropBorder.SetValue(Border.PaddingProperty, new Thickness(0, 4, 0, 4));
        dropBorder.SetValue(FrameworkElement.MarginProperty, new Thickness(0, 4, 0, 0));
        dropBorder.SetBinding(FrameworkElement.MinWidthProperty, new System.Windows.Data.Binding("ActualWidth")
        {
            RelativeSource = new System.Windows.Data.RelativeSource(System.Windows.Data.RelativeSourceMode.TemplatedParent)
        });
        dropBorder.SetValue(FrameworkElement.MaxHeightProperty, 280.0);

        var dropScroll = new FrameworkElementFactory(typeof(ScrollViewer));
        dropScroll.SetValue(ScrollViewer.VerticalScrollBarVisibilityProperty, ScrollBarVisibility.Auto);
        var itemsHost = new FrameworkElementFactory(typeof(StackPanel));
        itemsHost.SetValue(Panel.IsItemsHostProperty, true);
        dropScroll.AppendChild(itemsHost);
        dropBorder.AppendChild(dropScroll);
        popup.AppendChild(dropBorder);
        rootGrid.AppendChild(popup);

        comboTemplate.VisualTree = rootGrid;

        var disabledTrigger = new Trigger { Property = UIElement.IsEnabledProperty, Value = false };
        disabledTrigger.Setters.Add(new Setter(UIElement.OpacityProperty, 0.5));
        comboTemplate.Triggers.Add(disabledTrigger);

        return new ComboBox
        {
            Template = comboTemplate,
            ItemContainerStyle = itemStyle,
            FontFamily = AppFont,
            FontSize = 13.5,
            Foreground = TextBrush,
            Cursor = Cursors.Hand
        };
    }

    public static ComboBoxItem AddComboItem(ComboBox combo, string label, object? tag = null)
    {
        var item = new ComboBoxItem
        {
            Content = new TextBlock
            {
                Text = label,
                FontFamily = AppFont,
                FontSize = 13.0,
                Foreground = TextBrush,
                TextTrimming = TextTrimming.CharacterEllipsis
            },
            Tag = tag
        };
        combo.Items.Add(item);
        return item;
    }

    /// <summary>
    /// Animated 40x22 Liquid Glass pill toggle switch (140ms CubicEase thumb slide).
    /// </summary>
    public static Button ToggleSwitch(bool initial, Action<bool> onToggled, bool enabled = true)
    {
        var isOn = initial;
        var translate = new TranslateTransform(isOn ? 18.0 : 0.0, 0.0);
        var knob = new Border
        {
            Width = 17,
            Height = 17,
            CornerRadius = new CornerRadius(8.5),
            HorizontalAlignment = HorizontalAlignment.Left,
            VerticalAlignment = VerticalAlignment.Center,
            Margin = new Thickness(2.5, 0, 0, 0),
            Background = isOn ? OnAccentBrush : SurfaceBrush,
            RenderTransform = translate,
            Effect = new DropShadowEffect
            {
                Color = Colors.Black,
                BlurRadius = 5,
                ShadowDepth = 1,
                Direction = 270,
                Opacity = 0.22
            }
        };

        var pill = new Border
        {
            Width = 40,
            Height = 22,
            CornerRadius = new CornerRadius(11),
            Background = isOn ? AccentBrush : GlassTrackBrush,
            BorderBrush = isOn ? AccentBrush : GlassSubtleRimBrush,
            BorderThickness = new Thickness(1),
            SnapsToDevicePixels = true,
            Opacity = enabled ? 1.0 : 0.45,
            Child = knob
        };

        var btn = BareButton(pill, () =>
        {
            isOn = !isOn;
            pill.Background = isOn ? AccentBrush : GlassTrackBrush;
            pill.BorderBrush = isOn ? AccentBrush : GlassSubtleRimBrush;
            knob.Background = isOn ? OnAccentBrush : SurfaceBrush;
            var anim = new DoubleAnimation(isOn ? 18.0 : 0.0, TimeSpan.FromMilliseconds(140))
            {
                EasingFunction = new CubicEase { EasingMode = EasingMode.EaseOut }
            };
            translate.BeginAnimation(TranslateTransform.XProperty, anim);
            onToggled(isOn);
        }, enabled);
        return btn;
    }

    /// <summary>
    /// Executive settings row with crisp title, optional muted subtitle, and right-docked animated ToggleSwitch.
    /// </summary>
    public static Border SettingToggleRow(string title, string? subtitle, bool isChecked, Action<bool> onToggled, bool enabled = true)
    {
        var dock = new DockPanel { LastChildFill = true };
        var toggle = ToggleSwitch(isChecked, onToggled, enabled);
        toggle.VerticalAlignment = VerticalAlignment.Center;
        toggle.Margin = new Thickness(14, 0, 0, 0);
        DockPanel.SetDock(toggle, Dock.Right);
        dock.Children.Add(toggle);

        var left = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
        left.Children.Add(new TextBlock
        {
            Text = title,
            FontFamily = AppFont,
            FontSize = 13.5,
            FontWeight = FontWeights.Medium,
            Foreground = TextBrush,
            TextWrapping = TextWrapping.Wrap
        });
        if (!string.IsNullOrWhiteSpace(subtitle))
        {
            left.Children.Add(new TextBlock
            {
                Text = subtitle,
                FontFamily = AppFont,
                FontSize = 11.5,
                Foreground = MutedBrush,
                TextWrapping = TextWrapping.Wrap,
                Margin = new Thickness(0, 2, 0, 0)
            });
        }
        dock.Children.Add(left);

        return new Border
        {
            Background = GlassTrackBrush,
            BorderBrush = GlassSubtleRimBrush,
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(PodRadius),
            Padding = new Thickness(13, 9.5, 13, 9.5),
            Margin = new Thickness(0, 0, 0, 7),
            SnapsToDevicePixels = true,
            Child = dock
        };
    }

    /// <summary>
    /// Stepless interactive Liquid Glass slider with sub-pixel smooth drag, click-to-seek, scroll-wheel fine-tuning,
    /// and programmatic SetValueSilently callback for syncing with preset buttons.
    /// </summary>
    public static (FrameworkElement Control, Action<double> SetValueSilently) SteplessSlider(
        double min,
        double max,
        double initial,
        Action<double> onLiveChange,
        Action<double>? onCommit = null)
    {
        var currentVal = Math.Clamp(initial, min, max);
        const double thumbSize = 18.0;
        const double halfThumb = thumbSize / 2.0;

        var host = new Grid
        {
            Height = 28,
            Background = Brushes.Transparent,
            Cursor = Cursors.Hand,
            SnapsToDevicePixels = true
        };

        var trackBg = new Border
        {
            Height = 6,
            CornerRadius = new CornerRadius(3),
            Margin = new Thickness(halfThumb, 0, halfThumb, 0),
            VerticalAlignment = VerticalAlignment.Center,
            Background = GlassTrackBrush,
            BorderBrush = GlassSubtleRimBrush,
            BorderThickness = new Thickness(1)
        };
        host.Children.Add(trackBg);

        var fillBar = new Border
        {
            Height = 6,
            CornerRadius = new CornerRadius(3),
            HorizontalAlignment = HorizontalAlignment.Left,
            VerticalAlignment = VerticalAlignment.Center,
            Margin = new Thickness(halfThumb, 0, 0, 0),
            Background = AccentBrush,
            IsHitTestVisible = false
        };
        host.Children.Add(fillBar);

        var thumbTranslate = new TranslateTransform(0, 0);
        var thumb = new Border
        {
            Width = thumbSize,
            Height = thumbSize,
            CornerRadius = new CornerRadius(halfThumb),
            HorizontalAlignment = HorizontalAlignment.Left,
            VerticalAlignment = VerticalAlignment.Center,
            Background = SurfaceBrush,
            BorderBrush = AccentBrush,
            BorderThickness = new Thickness(2),
            RenderTransform = thumbTranslate,
            IsHitTestVisible = false,
            Effect = new DropShadowEffect
            {
                Color = Colors.Black,
                BlurRadius = 8,
                ShadowDepth = 1.5,
                Direction = 270,
                Opacity = IsDark ? 0.38 : 0.18
            }
        };
        host.Children.Add(thumb);

        void LayoutVisual()
        {
            var travel = Math.Max(0.0, host.ActualWidth - thumbSize);
            var ratio = max > min ? Math.Clamp((currentVal - min) / (max - min), 0.0, 1.0) : 0.0;
            var x = ratio * travel;
            thumbTranslate.X = x;
            fillBar.Width = Math.Max(0.0, x);
        }

        host.SizeChanged += (_, _) => LayoutVisual();
        host.Loaded += (_, _) => LayoutVisual();

        void UpdateFromMouseX(double mouseX, bool fireLive)
        {
            var travel = Math.Max(1.0, host.ActualWidth - thumbSize);
            var ratio = Math.Clamp((mouseX - halfThumb) / travel, 0.0, 1.0);
            currentVal = min + ratio * (max - min);
            LayoutVisual();
            if (fireLive)
                onLiveChange(currentVal);
        }

        var dragging = false;
        host.MouseLeftButtonDown += (_, e) =>
        {
            dragging = true;
            host.CaptureMouse();
            UpdateFromMouseX(e.GetPosition(host).X, fireLive: true);
            e.Handled = true;
        };
        host.MouseMove += (_, e) =>
        {
            if (!dragging) return;
            UpdateFromMouseX(e.GetPosition(host).X, fireLive: true);
        };
        host.MouseLeftButtonUp += (_, e) =>
        {
            if (!dragging) return;
            dragging = false;
            host.ReleaseMouseCapture();
            onCommit?.Invoke(currentVal);
            e.Handled = true;
        };
        host.LostMouseCapture += (_, _) =>
        {
            if (!dragging) return;
            dragging = false;
            onCommit?.Invoke(currentVal);
        };
        host.MouseWheel += (_, e) =>
        {
            var step = (max - min) * 0.03 * (e.Delta > 0 ? 1.0 : -1.0);
            currentVal = Math.Clamp(currentVal + step, min, max);
            LayoutVisual();
            onLiveChange(currentVal);
            onCommit?.Invoke(currentVal);
            e.Handled = true;
        };
        host.MouseEnter += (_, _) => thumb.BorderBrush = AccentHoverBrush;
        host.MouseLeave += (_, _) => thumb.BorderBrush = AccentBrush;

        void SetSilently(double val)
        {
            currentVal = Math.Clamp(val, min, max);
            LayoutVisual();
        }

        return (host, SetSilently);
    }

    public static ImageAttachmentDto EncodeImageAttachment(BitmapSource source, int displayIndex)
    {
        const int maxLongEdge = 1440;
        const int maxEncodedBytes = 850 * 1024;
        var w = Math.Max(1, source.PixelWidth);
        var h = Math.Max(1, source.PixelHeight);
        var longest = Math.Max(w, h);
        if (longest > maxLongEdge)
        {
            var ratio = (double)maxLongEdge / longest;
            w = Math.Max(1, (int)Math.Round(w * ratio));
            h = Math.Max(1, (int)Math.Round(h * ratio));
        }

        var dv = new DrawingVisual();
        using (var dc = dv.RenderOpen())
        {
            dc.DrawRectangle(Brushes.White, null, new Rect(0, 0, w, h));
            dc.DrawImage(source, new Rect(0, 0, w, h));
        }
        var rtb = new RenderTargetBitmap(w, h, 96, 96, PixelFormats.Pbgra32);
        rtb.Render(dv);
        rtb.Freeze();

        byte[]? encoded = null;
        foreach (var quality in new[] { 84, 72, 58 })
        {
            var encoder = new JpegBitmapEncoder { QualityLevel = quality };
            encoder.Frames.Add(BitmapFrame.Create(rtb));
            using var ms = new MemoryStream();
            encoder.Save(ms);
            if (ms.Length <= maxEncodedBytes)
            {
                encoded = ms.ToArray();
                break;
            }
        }
        if (encoded is null)
            throw new InvalidOperationException("图片压缩后仍超过大小上限，请裁剪后重试。");

        // Build tiny 56x56 center-cropped preview bytes for UI chip
        var thumbDv = new DrawingVisual();
        using (var dc = thumbDv.RenderOpen())
        {
            var scale = Math.Max(56.0 / w, 56.0 / h);
            var dw = w * scale;
            var dh = h * scale;
            dc.DrawImage(rtb, new Rect((56.0 - dw) / 2.0, (56.0 - dh) / 2.0, dw, dh));
        }
        var thumbRtb = new RenderTargetBitmap(56, 56, 96, 96, PixelFormats.Pbgra32);
        thumbRtb.Render(thumbDv);
        var thumbEncoder = new JpegBitmapEncoder { QualityLevel = 82 };
        thumbEncoder.Frames.Add(BitmapFrame.Create(thumbRtb));
        using var thumbMs = new MemoryStream();
        thumbEncoder.Save(thumbMs);

        var kb = Math.Max(1, (int)Math.Round(encoded.Length / 1024.0));
        return new ImageAttachmentDto
        {
            Mime = "image/jpeg",
            Data = Convert.ToBase64String(encoded),
            Label = $"图 {displayIndex} · {kb} KB",
            PreviewBytes = thumbMs.ToArray()
        };
    }

    public static ImageAttachmentDto LoadImageAttachmentFromFile(string path, int displayIndex)
    {
        var info = new FileInfo(path);
        if (!info.Exists || info.Length is <= 0 or > 12 * 1024 * 1024)
            throw new InvalidOperationException("请选择 12 MB 以内的有效图片文件。");
        var bmp = new BitmapImage();
        bmp.BeginInit();
        bmp.UriSource = new Uri(info.FullName, UriKind.Absolute);
        bmp.CacheOption = BitmapCacheOption.OnLoad;
        bmp.EndInit();
        bmp.Freeze();
        return EncodeImageAttachment(bmp, displayIndex);
    }

    public static List<ImageAttachmentDto> TryReadClipboardImageAttachments(int startIndex, int maxRemaining)
    {
        var results = new List<ImageAttachmentDto>();
        if (maxRemaining <= 0) return results;
        try
        {
            if (Clipboard.ContainsImage() && Clipboard.GetImage() is { } clipImg)
            {
                results.Add(EncodeImageAttachment(clipImg, startIndex));
                return results;
            }
            if (Clipboard.ContainsFileDropList())
            {
                var files = Clipboard.GetFileDropList();
                foreach (string? file in files)
                {
                    if (results.Count >= maxRemaining || string.IsNullOrWhiteSpace(file)) continue;
                    var ext = Path.GetExtension(file).ToLowerInvariant();
                    if (ext is ".png" or ".jpg" or ".jpeg" or ".webp")
                    {
                        try { results.Add(LoadImageAttachmentFromFile(file, startIndex + results.Count)); } catch { }
                    }
                }
            }
        }
        catch { }
        return results;
    }

    public static Border BuildImageAttachmentPill(ImageAttachmentDto item, Action? onRemove)
    {
        var row = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        if (item.PreviewBytes is { Length: > 0 } preview)
        {
            try
            {
                var bmp = new BitmapImage();
                bmp.BeginInit();
                bmp.StreamSource = new MemoryStream(preview);
                bmp.CacheOption = BitmapCacheOption.OnLoad;
                bmp.EndInit();
                bmp.Freeze();

                var thumbBox = new Border
                {
                    Width = 24,
                    Height = 24,
                    CornerRadius = new CornerRadius(5),
                    ClipToBounds = true,
                    Margin = new Thickness(0, 0, 7, 0),
                    Background = new ImageBrush(bmp) { Stretch = Stretch.UniformToFill }
                };
                row.Children.Add(thumbBox);
            }
            catch { }
        }

        row.Children.Add(new TextBlock
        {
            Text = string.IsNullOrWhiteSpace(item.Label) ? "图片附件" : item.Label,
            FontFamily = AppFont,
            FontSize = 11.8,
            Foreground = TextBrush,
            VerticalAlignment = VerticalAlignment.Center
        });

        if (onRemove is not null)
        {
            var closeIcon = new MonitorIcon("close", MutedBrush, 12);
            var closePad = new Border
            {
                Padding = new Thickness(6, 3, 2, 3),
                Background = Brushes.Transparent,
                Child = closeIcon
            };
            var closeBtn = BareButton(closePad, onRemove);
            closeBtn.ToolTip = "移除图片";
            closeBtn.VerticalAlignment = VerticalAlignment.Center;
            row.Children.Add(closeBtn);
        }

        return new Border
        {
            Background = GlassTrackBrush,
            BorderBrush = GlassSubtleRimBrush,
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(ControlRadius),
            Padding = new Thickness(6, 4, 8, 4),
            Margin = new Thickness(0, 0, 7, 5),
            SnapsToDevicePixels = true,
            Child = row
        };
    }
}
