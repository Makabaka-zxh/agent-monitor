using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Interop;
using System.Windows.Media;
using System.Windows.Shell;
using Microsoft.Win32;

namespace MonitorApp.UI;

public static class DwmInterop
{
    private const int DWMWA_USE_IMMERSIVE_DARK_MODE = 20;
    private const int DWMWA_WINDOW_CORNER_PREFERENCE = 33;
    private const int DWMWA_SYSTEMBACKDROP_TYPE = 38;
    private const int DWMWCP_ROUND = 2;
    private const int DWMSBT_MAINWINDOW = 2;      // Windows 11 Mica
    private const int DWMSBT_TRANSIENTWINDOW = 3; // Windows 11 Acrylic for floating HUD/dialogs
    private const int GWL_EXSTYLE = -20;
    private const int WS_EX_TOOLWINDOW = 0x000080;
    private const int WS_EX_NOACTIVATE = 0x08000000;
    private const uint SWP_NOZORDER = 0x0004;
    private const uint SWP_NOACTIVATE = 0x0010;

    [StructLayout(LayoutKind.Sequential)]
    public struct RECT
    {
        public int Left;
        public int Top;
        public int Right;
        public int Bottom;
        public int Width => Right - Left;
        public int Height => Bottom - Top;
    }

    private static EventHandler? _activeMorphHandler;

    [DllImport("dwmapi.dll", PreserveSig = true)]
    private static extern int DwmSetWindowAttribute(IntPtr hwnd, int attr, ref int attrValue, int attrSize);

    [DllImport("user32.dll", EntryPoint = "GetWindowLongPtr", SetLastError = true)]
    private static extern IntPtr GetWindowLongPtr(IntPtr hWnd, int nIndex);

    [DllImport("user32.dll", EntryPoint = "SetWindowLongPtr", SetLastError = true)]
    private static extern IntPtr SetWindowLongPtr(IntPtr hWnd, int nIndex, IntPtr dwNewLong);

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool GetWindowRect(IntPtr hWnd, out RECT lpRect);

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool SetWindowPos(IntPtr hWnd, IntPtr hWndInsertAfter, int X, int Y, int cx, int cy, uint uFlags);

    public static bool ApplyNonActivatingPopup(Window window, bool dark)
    {
        try
        {
            var hwnd = new WindowInteropHelper(window).Handle;
            if (hwnd != IntPtr.Zero)
            {
                var exStyle = GetWindowLongPtr(hwnd, GWL_EXSTYLE).ToInt64();
                exStyle |= WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE;
                _ = SetWindowLongPtr(hwnd, GWL_EXSTYLE, new IntPtr(exStyle));
            }
        }
        catch { }
        return ApplyWindowStyling(window, dark, transientAcrylic: true);
    }

    public static bool IsSystemDarkTheme()
    {
        try
        {
            using var key = Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\CurrentVersion\Themes\Personalize");
            if (key?.GetValue("AppsUseLightTheme") is int v)
                return v == 0;
        }
        catch { }
        return false;
    }

    public static bool ApplyWindowStyling(Window window, bool dark, bool transientAcrylic = false)
    {
        try
        {
            var hwnd = new WindowInteropHelper(window).Handle;
            if (hwnd == IntPtr.Zero) return false;

            var darkVal = dark ? 1 : 0;
            _ = DwmSetWindowAttribute(hwnd, DWMWA_USE_IMMERSIVE_DARK_MODE, ref darkVal, sizeof(int));

            var corner = DWMWCP_ROUND;
            _ = DwmSetWindowAttribute(hwnd, DWMWA_WINDOW_CORNER_PREFERENCE, ref corner, sizeof(int));

            // Enable native Windows 11 22H2+ DWM Mica / Transient Acrylic beneath our Liquid Glass layers
            if (Environment.OSVersion.Version.Build >= 22621)
            {
                var backdrop = transientAcrylic ? DWMSBT_TRANSIENTWINDOW : DWMSBT_MAINWINDOW;
                if (DwmSetWindowAttribute(hwnd, DWMWA_SYSTEMBACKDROP_TYPE, ref backdrop, sizeof(int)) == 0
                    && HwndSource.FromHwnd(hwnd)?.CompositionTarget is { } target)
                {
                    target.BackgroundColor = Colors.Transparent;
                    if (WindowChrome.GetWindowChrome(window) is { } chrome)
                    {
                        chrome.GlassFrameThickness = new Thickness(-1);
                    }
                    return true;
                }
            }
        }
        catch { }
        return false;
    }

    /// <summary>Smooth quintic-like deceleration curve (fast launch, silky zero-overshoot settle).</summary>
    public static double EvaluateMorphEase(double progress)
    {
        var t = Math.Clamp(progress, 0.0, 1.0);
        return 1.0 - Math.Pow(1.0 - t, 4.4);
    }

    /// <summary>
    /// Computes the centered target rectangle in physical pixels around the starting window's center,
    /// clamped cleanly within the active monitor's working area.
    /// </summary>
    public static RECT ComputeCenteredTargetRectPx(
        RECT startPx,
        int targetWidthPx,
        int targetHeightPx,
        int workLeftPx,
        int workTopPx,
        int workWidthPx,
        int workHeightPx)
    {
        var endW = Math.Max(200, Math.Min(targetWidthPx, Math.Max(200, workWidthPx)));
        var endH = Math.Max(160, Math.Min(targetHeightPx, Math.Max(160, workHeightPx)));
        var cx = startPx.Left + startPx.Width / 2.0;
        var cy = startPx.Top + startPx.Height / 2.0;

        var padX = workWidthPx > endW + 24 ? 12 : 0;
        var padY = workHeightPx > endH + 24 ? 12 : 0;
        var minX = workLeftPx + padX;
        var maxX = Math.Max(minX, workLeftPx + workWidthPx - endW - padX);
        var minY = workTopPx + padY;
        var maxY = Math.Max(minY, workTopPx + workHeightPx - endH - padY);

        var left = (int)Math.Round(Math.Clamp(cx - endW / 2.0, minX, maxX));
        var top = (int)Math.Round(Math.Clamp(cy - endH / 2.0, minY, maxY));
        return new RECT
        {
            Left = left,
            Top = top,
            Right = left + endW,
            Bottom = top + endH
        };
    }

    public static void CancelActiveMorph()
    {
        if (_activeMorphHandler is not null)
        {
            CompositionTarget.Rendering -= _activeMorphHandler;
            _activeMorphHandler = null;
        }
    }

    /// <summary>
    /// VSync-locked single-call Win32 SetWindowPos morph animation from the window's current bounds
    /// to (targetDipWidth x targetDipHeight) centered symmetrically on the current monitor.
    /// </summary>
    public static void AnimateWindowBounds(
        Window window,
        double targetDipWidth,
        double targetDipHeight,
        TimeSpan duration,
        Action? onCompleted = null)
    {
        CancelActiveMorph();

        var hwnd = new WindowInteropHelper(window).Handle;
        var dpi = VisualTreeHelper.GetDpi(window);
        var sx = dpi.DpiScaleX > 0 ? dpi.DpiScaleX : 1.0;
        var sy = dpi.DpiScaleY > 0 ? dpi.DpiScaleY : 1.0;

        if (hwnd == IntPtr.Zero
            || !SystemParameters.ClientAreaAnimation
            || duration <= TimeSpan.Zero
            || !GetWindowRect(hwnd, out var startPx))
        {
            var wa = SystemParameters.WorkArea;
            var w = Math.Min(targetDipWidth, wa.Width);
            var h = Math.Min(targetDipHeight, wa.Height);
            window.Width = w;
            window.Height = h;
            window.Left = Math.Round(wa.Left + (wa.Width - w) / 2.0);
            window.Top = Math.Round(wa.Top + (wa.Height - h) / 2.0);
            onCompleted?.Invoke();
            return;
        }

        var screen = System.Windows.Forms.Screen.FromHandle(hwnd);
        var workPx = screen.WorkingArea;
        var endPx = ComputeCenteredTargetRectPx(
            startPx,
            (int)Math.Round(targetDipWidth * sx),
            (int)Math.Round(targetDipHeight * sy),
            workPx.Left,
            workPx.Top,
            workPx.Width,
            workPx.Height);

        var startTick = Stopwatch.GetTimestamp();
        var totalSeconds = Math.Max(0.05, duration.TotalSeconds);

        EventHandler? handler = null;
        handler = (_, _) =>
        {
            var elapsed = (Stopwatch.GetTimestamp() - startTick) / (double)Stopwatch.Frequency;
            var rawT = Math.Clamp(elapsed / totalSeconds, 0.0, 1.0);
            var e = EvaluateMorphEase(rawT);

            var curL = (int)Math.Round(startPx.Left + (endPx.Left - startPx.Left) * e);
            var curT = (int)Math.Round(startPx.Top + (endPx.Top - startPx.Top) * e);
            var curW = (int)Math.Round(startPx.Width + (endPx.Width - startPx.Width) * e);
            var curH = (int)Math.Round(startPx.Height + (endPx.Height - startPx.Height) * e);

            _ = SetWindowPos(hwnd, IntPtr.Zero, curL, curT, curW, curH, SWP_NOZORDER | SWP_NOACTIVATE);

            if (rawT >= 1.0)
            {
                if (_activeMorphHandler == handler)
                {
                    CompositionTarget.Rendering -= handler;
                    _activeMorphHandler = null;
                }
                else
                {
                    CompositionTarget.Rendering -= handler;
                }

                window.Left = Math.Round(endPx.Left / sx);
                window.Top = Math.Round(endPx.Top / sy);
                window.Width = Math.Round(endPx.Width / sx);
                window.Height = Math.Round(endPx.Height / sy);
                onCompleted?.Invoke();
            }
        };

        _activeMorphHandler = handler;
        CompositionTarget.Rendering += handler;
    }
}
