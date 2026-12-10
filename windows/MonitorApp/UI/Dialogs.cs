using System.Diagnostics;
using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Shell;
using Microsoft.Win32;
using MonitorApp.Core;

namespace MonitorApp.UI;

public static class Dialogs
{
    private static Window CreateModal(Window owner, string title, double width = 450)
    {
        var maxModalH = Math.Max(480.0, SystemParameters.WorkArea.Height - 56.0);
        var win = new Window
        {
            Owner = owner,
            Topmost = owner.Topmost,
            Title = title,
            Width = width,
            MaxHeight = maxModalH,
            SizeToContent = SizeToContent.Height,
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
        win.Loaded += (_, _) =>
        {
            var wa = SystemParameters.WorkArea;
            if (win.Top < wa.Top + 12) win.Top = wa.Top + 12;
            if (win.Top + win.ActualHeight > wa.Bottom - 12)
                win.Top = Math.Max(wa.Top + 12, wa.Bottom - win.ActualHeight - 12);
            if (win.Left < wa.Left + 12) win.Left = wa.Left + 12;
            if (win.Left + win.ActualWidth > wa.Right - 12)
                win.Left = Math.Max(wa.Left + 12, wa.Right - win.ActualWidth - 12);
        };
        win.MouseLeftButtonDown += (_, e) =>
        {
            if (e.ButtonState == MouseButtonState.Pressed)
            {
                try { win.DragMove(); } catch { }
            }
        };
        win.PreviewKeyDown += (_, e) =>
        {
            if (e.Key == Key.Escape)
            {
                e.Handled = true;
                win.Close();
            }
        };
        return win;
    }

    private static void PresentModal(Window win, UIElement body)
    {
        var shell = new Grid();
        shell.Children.Add(body);
        var closeBtn = UiKit.WindowsCloseButton(win.Close, "关闭 (Esc)");
        closeBtn.HorizontalAlignment = HorizontalAlignment.Right;
        closeBtn.VerticalAlignment = VerticalAlignment.Top;
        closeBtn.Margin = new Thickness(0, 10, 10, 0);
        shell.Children.Add(closeBtn);

        win.Content = new Border
        {
            BorderBrush = UiKit.GlassRimBrush,
            BorderThickness = new Thickness(1),
            Child = UiKit.AmbientStage(shell, compact: true)
        };
        win.ShowDialog();
    }

    public static void ShowMessage(Window owner, string title, string message)
    {
        var win = CreateModal(owner, title, 436);
        var stack = new StackPanel { Margin = new Thickness(26, 24, 26, 24) };
        var head = UiKit.Heading(title, 19.5);
        head.Margin = new Thickness(0, 0, 28, 0);
        stack.Children.Add(head);
        var scroll = new ScrollViewer
        {
            MaxHeight = 360,
            VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
            Margin = new Thickness(0, 14, 0, 22),
            Content = UiKit.Body(message, 13.5, UiKit.MutedBrush)
        };
        stack.Children.Add(scroll);
        var btn = UiKit.PrimaryButton("知道了", () => win.Close());
        btn.HorizontalAlignment = HorizontalAlignment.Right;
        stack.Children.Add(btn);
        PresentModal(win, stack);
    }

    public static bool Confirm(Window owner, string title, string message, string confirmLabel, bool danger = false)
    {
        var accepted = false;
        var win = CreateModal(owner, title, 426);
        var stack = new StackPanel { Margin = new Thickness(26, 24, 26, 24) };
        var head = UiKit.Heading(title, 19.5);
        head.Margin = new Thickness(0, 0, 28, 0);
        stack.Children.Add(head);
        var body = UiKit.Body(message, 13.5, UiKit.MutedBrush);
        body.Margin = new Thickness(0, 12, 0, 22);
        stack.Children.Add(body);

        var actions = new DockPanel();
        actions.Children.Add(UiKit.SecondaryButton("取消", () => win.Close(), textBrush: UiKit.MutedBrush));
        var okBtn = danger
            ? UiKit.SecondaryButton(confirmLabel, () => { accepted = true; win.Close(); }, textBrush: UiKit.DangerBrush)
            : UiKit.PrimaryButton(confirmLabel, () => { accepted = true; win.Close(); });
        DockPanel.SetDock(okBtn, Dock.Right);
        okBtn.HorizontalAlignment = HorizontalAlignment.Right;
        actions.Children.Add(okBtn);
        stack.Children.Add(actions);

        PresentModal(win, stack);
        return accepted;
    }

    public static void ShowTaskTokenBreakdown(Window owner, TaskUsageSummary? usage)
    {
        string text;
        if (usage is null)
        {
            text = "这台电脑暂未提供此对话的用量记录。\n未提供不代表没有使用。";
        }
        else
        {
            var hitPct = UsageFormatting.TaskCacheHitPercent(usage.Tool, usage.InputTokens, usage.CachedInputTokens, usage.CacheWriteTokens);
            var hitLine = hitPct.HasValue ? $"缓存命中率：{UsageFormatting.Percentage(hitPct)}\n" : "";
            text = $"总量：{UsageFormatting.ExactOrMissing(usage.TotalTokens)} Token\n" +
                   $"输入：{UsageFormatting.ExactOrMissing(usage.InputTokens)}\n" +
                   $"输出：{UsageFormatting.ExactOrMissing(usage.OutputTokens)}\n" +
                   $"缓存读取：{UsageFormatting.ExactOrMissing(usage.CachedInputTokens)}\n" +
                   $"缓存写入：{UsageFormatting.ExactOrMissing(usage.CacheWriteTokens)}\n" +
                   hitLine + "\n" +
                   "这是已采集到的对话记录，可能不是完整历史。\n缓存相关分类依工具定义，总量由采集端去重计算，不把分类重复相加。";
        }
        ShowMessage(owner, "对话用量", text);
    }

    public static void ShowModelSettings(Window owner, MonitorTask task, TaskDetailController detail)
    {
        var win = CreateModal(owner, "模型设置", 460);
        var root = new StackPanel { Margin = new Thickness(26) };
        root.Children.Add(UiKit.Heading($"{task.Brand} · 模型设置", 21));
        var sub = UiKit.Body("设置发送下一条回复时使用的模型与思考强度。选择「继承电脑当前设置」不会改动电脑端原有配置。", 13, UiKit.MutedBrush);
        sub.Margin = new Thickness(0, 8, 0, 16);
        root.Children.Add(sub);

        var catalog = detail.Controls?.Catalog;
        var models = catalog?.Models ?? [];

        var modelCombo = UiKit.StyledComboBox();
        modelCombo.Margin = new Thickness(0, 6, 0, 14);
        UiKit.AddComboItem(modelCombo, "继承电脑当前设置", "");
        foreach (var opt in models)
        {
            var displayLabel = string.IsNullOrWhiteSpace(opt.Label) || string.Equals(opt.Label, opt.Id, StringComparison.Ordinal)
                ? UsageFormatting.FormatModelName(opt.Id)
                : opt.Label;
            UiKit.AddComboItem(modelCombo, displayLabel, opt.Id);
        }

        var currentSelectedModel = detail.ModelOverrides.Selection?.Model ?? "";
        modelCombo.SelectedIndex = 0;
        for (var i = 1; i < modelCombo.Items.Count; i++)
        {
            if (modelCombo.Items[i] is ComboBoxItem item && (string?)item.Tag == currentSelectedModel)
            {
                modelCombo.SelectedIndex = i;
                break;
            }
        }

        var effortCombo = UiKit.StyledComboBox();
        effortCombo.Margin = new Thickness(0, 6, 0, 14);
        var fastCheck = new CheckBox { Content = "下一轮启用 Codex Fast 快速层", Foreground = UiKit.TextBrush, IsChecked = detail.ModelOverrides.FastNext, Margin = new Thickness(0, 4, 0, 8), FontSize = 13 };
        var planCheck = new CheckBox { Content = "下一轮启用 Plan 规划模式", Foreground = UiKit.TextBrush, IsChecked = detail.ModelOverrides.PlanNext, Margin = new Thickness(0, 0, 0, 14), FontSize = 13 };

        void RebuildEfforts(string? preferredEffort)
        {
            effortCombo.Items.Clear();
            UiKit.AddComboItem(effortCombo, "默认推理强度", "");
            var chosenId = (modelCombo.SelectedItem as ComboBoxItem)?.Tag as string ?? "";
            var opt = models.FirstOrDefault(m => m.Id == chosenId);
            if (opt?.Efforts is { Count: > 0 })
            {
                foreach (var eff in opt.Efforts)
                    UiKit.AddComboItem(effortCombo, eff, eff);
            }
            effortCombo.SelectedIndex = 0;
            if (!string.IsNullOrEmpty(preferredEffort))
            {
                for (var i = 1; i < effortCombo.Items.Count; i++)
                {
                    if (effortCombo.Items[i] is ComboBoxItem item && (string?)item.Tag == preferredEffort)
                    {
                        effortCombo.SelectedIndex = i;
                        break;
                    }
                }
            }
            effortCombo.IsEnabled = !string.IsNullOrEmpty(chosenId) && effortCombo.Items.Count > 1;
            var supportsFast = opt?.ServiceTiers?.Any(t => t is "priority" or "fast") == true;
            var supportsPlan = catalog?.CollaborationModes?.Contains("plan") == true && !string.IsNullOrEmpty(chosenId);
            fastCheck.Visibility = supportsFast ? Visibility.Visible : Visibility.Collapsed;
            planCheck.Visibility = supportsPlan ? Visibility.Visible : Visibility.Collapsed;
        }

        RebuildEfforts(detail.ModelOverrides.Selection?.Effort);
        modelCombo.SelectionChanged += (_, _) => RebuildEfforts(null);

        if (detail.Controls?.CatalogStatus == "pending" && models.Count == 0)
        {
            var waitNote = UiKit.Body("正在向电脑端获取可用模型目录（每 2 秒自动更新）…", 13, UiKit.WarningBrush);
            waitNote.Margin = new Thickness(0, 0, 0, 12);
            root.Children.Add(waitNote);
        }
        else if (models.Count == 0)
        {
            var emptyNote = UiKit.Body(detail.Controls?.Reason ?? "当前会话暂未返回可选模型列表，仍可继承电脑当前设置直接发送。", 13, UiKit.MutedBrush);
            emptyNote.Margin = new Thickness(0, 0, 0, 12);
            root.Children.Add(emptyNote);
        }

        root.Children.Add(UiKit.Body("模型", 13, UiKit.MutedBrush));
        root.Children.Add(modelCombo);
        root.Children.Add(UiKit.Body("思考强度", 13, UiKit.MutedBrush));
        root.Children.Add(effortCombo);
        root.Children.Add(fastCheck);
        root.Children.Add(planCheck);

        var actions = new DockPanel { Margin = new Thickness(0, 10, 0, 0) };
        actions.Children.Add(UiKit.SecondaryButton("取消", () => win.Close(), textBrush: UiKit.MutedBrush));

        var saveBtn = UiKit.PrimaryButton("保存设置", () =>
        {
            var chosenModel = (modelCombo.SelectedItem as ComboBoxItem)?.Tag as string ?? "";
            if (string.IsNullOrEmpty(chosenModel) || catalog is null)
            {
                detail.SaveModelOverrides(null, false, false);
            }
            else
            {
                var chosenEffort = (effortCombo.SelectedItem as ComboBoxItem)?.Tag as string;
                if (string.IsNullOrWhiteSpace(chosenEffort)) chosenEffort = null;
                detail.SaveModelOverrides(
                    new SessionModelSelectionDto
                    {
                        Provider = catalog.Provider,
                        CatalogRevision = catalog.CatalogRevision,
                        Model = chosenModel,
                        Effort = chosenEffort,
                        ApplyAt = "next_message"
                    },
                    fastCheck.Visibility == Visibility.Visible && fastCheck.IsChecked == true,
                    planCheck.Visibility == Visibility.Visible && planCheck.IsChecked == true);
            }
            win.Close();
        });
        DockPanel.SetDock(saveBtn, Dock.Right);
        saveBtn.HorizontalAlignment = HorizontalAlignment.Right;
        actions.Children.Add(saveBtn);
        root.Children.Add(actions);

        PresentModal(win, root);
    }

    public static void ShowCollectorSettings(Window owner, MonitorController controller)
    {
        var win = CreateModal(owner, "这台电脑的同步", 450);
        var root = new StackPanel { Margin = new Thickness(26) };
        root.Children.Add(UiKit.Heading("这台 Windows 电脑的同步", 21));
        var desc = UiKit.Body("本机设置决定采集器允许同步的范围；查看最终结果与下载配套文件还需开启账号结果同步。", 13, UiKit.MutedBrush);
        desc.Margin = new Thickness(0, 8, 0, 16);
        root.Children.Add(desc);

        var currentMode = controller.Collector.Status?.Mode ?? "status-only";
        var rStatus = new RadioButton { Content = "仅任务状态", Foreground = UiKit.TextBrush, GroupName = "mode", IsChecked = currentMode == "status-only", Margin = new Thickness(0, 4, 0, 8), FontSize = 13.5 };
        var rResults = new RadioButton { Content = "结果与文件", Foreground = UiKit.TextBrush, GroupName = "mode", IsChecked = currentMode == "results", Margin = new Thickness(0, 4, 0, 8), FontSize = 13.5 };
        var rFull = new RadioButton { Content = "结果、文件与回复", Foreground = UiKit.TextBrush, GroupName = "mode", IsChecked = currentMode == "full", Margin = new Thickness(0, 4, 0, 14), FontSize = 13.5 };
        root.Children.Add(rStatus);
        root.Children.Add(rResults);
        root.Children.Add(rFull);

        var syncAccountCheck = new CheckBox
        {
            Content = "开启账号结果同步（所有已登录设备可查看最终结果与配套文件）",
            Foreground = UiKit.TextBrush,
            IsChecked = controller.SyncOutput,
            Margin = new Thickness(0, 4, 0, 20),
            FontSize = 13
        };
        root.Children.Add(syncAccountCheck);

        var actions = new DockPanel();
        actions.Children.Add(UiKit.SecondaryButton("取消", () => win.Close(), textBrush: UiKit.MutedBrush));

        var saveBtn = UiKit.PrimaryButton("保存", async () =>
        {
            var targetMode = rFull.IsChecked == true ? "full" : rResults.IsChecked == true ? "results" : "status-only";
            var wantSync = syncAccountCheck.IsChecked == true;
            if (wantSync != controller.SyncOutput)
                await controller.SetResultSyncAsync(wantSync);
            if (controller.Collector.Status is not null && targetMode != controller.Collector.Status.Mode)
                await controller.Collector.SetModeAsync(controller.Origin, targetMode);
            win.Close();
        });
        DockPanel.SetDock(saveBtn, Dock.Right);
        saveBtn.HorizontalAlignment = HorizontalAlignment.Right;
        actions.Children.Add(saveBtn);
        root.Children.Add(actions);

        PresentModal(win, root);
    }

    public static void ShowAlertSettings(Window owner, MonitorController controller, Action<string, string>? onTestAlert = null)
    {
        var current = controller.ReadAlertSettings();
        var win = CreateModal(owner, "额度提醒", 430);
        var root = new StackPanel { Margin = new Thickness(26) };
        root.Children.Add(UiKit.Heading("官方额度提醒", 21));
        var desc = UiKit.Body("当 Codex、Claude Code 或 Antigravity 官方窗口剩余额度低于设定比例，或窗口重置恢复时，在桌面右下角弹出液态玻璃提醒卡片。", 13, UiKit.MutedBrush);
        desc.Margin = new Thickness(0, 8, 0, 16);
        root.Children.Add(desc);

        var enabledCheck = new CheckBox { Content = "开启低额度桌面弹窗提醒", Foreground = UiKit.TextBrush, IsChecked = current.Enabled, FontSize = 13.5, Margin = new Thickness(0, 0, 0, 12) };
        var resetCheck = new CheckBox { Content = "额度窗口重置恢复时通知我", Foreground = UiKit.TextBrush, IsChecked = current.NotifyReset, FontSize = 13.5, Margin = new Thickness(0, 0, 0, 14) };

        var thresholdCombo = UiKit.StyledComboBox();
        thresholdCombo.Margin = new Thickness(0, 6, 0, 18);
        foreach (var pct in new[] { 10, 15, 20, 30, 50 })
        {
            var item = UiKit.AddComboItem(thresholdCombo, $"剩余低于 {pct}% 时提醒", pct);
            if (pct == current.ThresholdPercent) thresholdCombo.SelectedItem = item;
        }
        if (thresholdCombo.SelectedIndex < 0) thresholdCombo.SelectedIndex = 2;

        root.Children.Add(enabledCheck);
        root.Children.Add(UiKit.Body("提醒阈值", 13, UiKit.MutedBrush));
        root.Children.Add(thresholdCombo);
        root.Children.Add(resetCheck);

        if (onTestAlert is not null)
        {
            var testBtn = UiKit.SecondaryButton("发送一条测试弹窗提醒", () =>
                onTestAlert("Monitor 额度提醒测试", "桌面液态玻璃提醒弹窗工作正常，点击卡片可直达用量与额度页面。"), glyph: "bell");
            testBtn.HorizontalAlignment = HorizontalAlignment.Left;
            testBtn.Margin = new Thickness(0, 0, 0, 18);
            root.Children.Add(testBtn);
        }

        var actions = new DockPanel();
        actions.Children.Add(UiKit.SecondaryButton("取消", () => win.Close(), textBrush: UiKit.MutedBrush));
        var saveBtn = UiKit.PrimaryButton("保存", () =>
        {
            var pct = (thresholdCombo.SelectedItem as ComboBoxItem)?.Tag is int v ? v : 20;
            controller.SaveAlertSettings(new UsageAlertSettings
            {
                Enabled = enabledCheck.IsChecked == true,
                ThresholdPercent = pct,
                NotifyReset = resetCheck.IsChecked == true
            });
            win.Close();
        });
        DockPanel.SetDock(saveBtn, Dock.Right);
        saveBtn.HorizontalAlignment = HorizontalAlignment.Right;
        actions.Children.Add(saveBtn);
        root.Children.Add(actions);

        PresentModal(win, root);
    }

    public static void ShowProfileEditor(Window owner, MonitorController controller)
    {
        var user = controller.Account?.User;
        var currentAvatar = user?.Avatar ?? "";
        var win = CreateModal(owner, "个人资料", 400);
        var root = new StackPanel { Margin = new Thickness(26) };
        root.Children.Add(UiKit.Heading("个人资料", 21));

        var avatarHolder = new ContentControl
        {
            Content = UiKit.AvatarImage(currentAvatar, 80),
            HorizontalAlignment = HorizontalAlignment.Center,
            Margin = new Thickness(0, 18, 0, 12)
        };
        root.Children.Add(avatarHolder);

        var avatarButtons = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Center, Margin = new Thickness(0, 0, 0, 18) };
        avatarButtons.Children.Add(UiKit.SecondaryButton("更换头像", () =>
        {
            var dlg = new OpenFileDialog { Filter = "图片文件 (*.png;*.jpg;*.jpeg)|*.png;*.jpg;*.jpeg" };
            if (dlg.ShowDialog(win) == true)
            {
                try
                {
                    var info = new FileInfo(dlg.FileName);
                    if (info.Length > 10 * 1024 * 1024)
                    {
                        ShowMessage(win, "图片过大", "请选择小于 10 MB 的 JPG 或 PNG 图片。");
                        return;
                    }
                    var bmp = new BitmapImage();
                    bmp.BeginInit();
                    bmp.UriSource = new Uri(dlg.FileName);
                    bmp.CacheOption = BitmapCacheOption.OnLoad;
                    bmp.EndInit();

                    // Center-crop to square and scale to 256×256 JPEG (matching Android NativeAvatar 256KB limit)
                    var edge = Math.Min(bmp.PixelWidth, bmp.PixelHeight);
                    if (edge < 1) return;
                    var cropped = new CroppedBitmap(
                        bmp,
                        new Int32Rect((bmp.PixelWidth - edge) / 2, (bmp.PixelHeight - edge) / 2, edge, edge));
                    var scale = 256.0 / edge;
                    var scaled = new TransformedBitmap(cropped, new ScaleTransform(scale, scale));
                    var encoder = new JpegBitmapEncoder { QualityLevel = 88 };
                    encoder.Frames.Add(BitmapFrame.Create(scaled));
                    using var ms = new MemoryStream();
                    encoder.Save(ms);
                    var bytes = ms.ToArray();
                    if (bytes.Length > 256 * 1024)
                    {
                        ShowMessage(win, "头像过大", "处理后的头像超过 256 KB 上限，请换一张图片。");
                        return;
                    }
                    currentAvatar = "data:image/jpeg;base64," + Convert.ToBase64String(bytes);
                    avatarHolder.Content = UiKit.AvatarImage(currentAvatar, 80);
                }
                catch
                {
                    ShowMessage(win, "无法读取图片", "这张图片已损坏或格式暂不支持，请重新选择。");
                }
            }
        }));
        var clearBtn = UiKit.SecondaryButton("移除头像", () =>
        {
            currentAvatar = "";
            avatarHolder.Content = UiKit.AvatarImage("", 80);
        }, textBrush: UiKit.MutedBrush);
        clearBtn.Margin = new Thickness(8, 0, 0, 0);
        avatarButtons.Children.Add(clearBtn);
        root.Children.Add(avatarButtons);

        root.Children.Add(UiKit.Body("昵称", 13, UiKit.MutedBrush));
        var nameBox = UiKit.StyledTextBox(user?.DisplayOrUsername ?? "");
        nameBox.Margin = new Thickness(0, 6, 0, 20);
        root.Children.Add(nameBox);

        var actions = new DockPanel();
        actions.Children.Add(UiKit.SecondaryButton("取消", () => win.Close(), textBrush: UiKit.MutedBrush));
        var saveBtn = UiKit.PrimaryButton("保存资料", async () =>
        {
            if (await controller.SaveProfileAsync(nameBox.Text, currentAvatar))
                win.Close();
        });
        DockPanel.SetDock(saveBtn, Dock.Right);
        saveBtn.HorizontalAlignment = HorizontalAlignment.Right;
        actions.Children.Add(saveBtn);
        root.Children.Add(actions);

        PresentModal(win, root);
    }

    public static void ShowAddComputerDialog(Window owner, MonitorController controller)
    {
        var win = CreateModal(owner, "添加其他电脑", 450);
        var root = new StackPanel { Margin = new Thickness(26) };
        root.Children.Add(UiKit.Heading("添加其他电脑", 21));
        var tip = UiKit.Body("推荐方式：在要连接的 Windows 或 Mac 电脑上打开 Monitor 桌面端，直接用手机 Monitor 右上角「扫一扫」即可一键登录并绑定采集器。", 13.5, UiKit.MutedBrush);
        tip.Margin = new Thickness(0, 10, 0, 16);
        root.Children.Add(tip);

        var activeCode = controller.ActivePairingCode;
        var codeDisplay = new TextBlock
        {
            Text = activeCode?.Code ?? "尚未生成",
            FontFamily = UiKit.MonoFont,
            FontSize = 26,
            FontWeight = FontWeights.SemiBold,
            Foreground = UiKit.TextBrush,
            HorizontalAlignment = HorizontalAlignment.Center,
            Margin = new Thickness(0, 8, 0, 8)
        };
        root.Children.Add(UiKit.Card(codeDisplay, 14, UiKit.PodRadius));

        string FormatCodeExpiry(ComputerPairingCodeDto? dto) =>
            dto is not null && MonitorDate.Parse(dto.ExpiresAt) is { } exp
                ? $"一次性配对码有效至 {exp.ToLocalTime():HH:mm}（已复制到剪贴板）"
                : "备用方式：在命令行连接器输入 12 位一次性配对码（10 分钟内有效）";

        var sub = UiKit.Body(FormatCodeExpiry(activeCode), 12.5, UiKit.MutedBrush);
        sub.HorizontalAlignment = HorizontalAlignment.Center;
        sub.Margin = new Thickness(0, 8, 0, 20);
        root.Children.Add(sub);

        var actions = new DockPanel();
        var genBtn = UiKit.SecondaryButton("生成并复制配对码", async () =>
        {
            var res = await controller.CreatePairingCodeAsync();
            if (res is not null)
            {
                codeDisplay.Text = res.Code;
                sub.Text = FormatCodeExpiry(res);
                Clipboard.SetText(res.Code);
            }
        });
        actions.Children.Add(genBtn);

        var doneBtn = UiKit.PrimaryButton("完成", () => win.Close());
        DockPanel.SetDock(doneBtn, Dock.Right);
        doneBtn.HorizontalAlignment = HorizontalAlignment.Right;
        actions.Children.Add(doneBtn);
        root.Children.Add(actions);

        PresentModal(win, root);
    }

    public static void ShowCompactWindowSettings(Window owner, MonitorController controller, Action onSettingsChanged)
    {
        var win = CreateModal(owner, "精简小窗设置", 448);
        var host = new ContentControl();

        void RebuildDialog()
        {
            var current = controller.ReadUiSettings();
            var root = new StackPanel { Margin = new Thickness(24, 22, 24, 24) };
            var head = UiKit.Heading("精简小窗定制", 20);
            head.Margin = new Thickness(0, 0, 28, 0);
            root.Children.Add(head);
            var desc = UiKit.Body("根据窗口宽高智能切换双栏看板、横向状态条或胶囊微窗（无滚动条），支持滚轮或 ↑/↓ 切换卡片。", 12.5, UiKit.MutedBrush);
            desc.Margin = new Thickness(0, 6, 0, 14);
            root.Children.Add(desc);

            root.Children.Add(UiKit.Body("窗口尺寸", 12.5, UiKit.MutedBrush));
            var sizeSeg = UiKit.SegmentedControl(
                new[]
                {
                    ("nano", "灵动胶囊"),
                    ("small", "紧凑方卡"),
                    ("medium", "标准小窗"),
                    ("large", "双栏看板")
                }.Select(opt =>
                {
                    var key = opt.Item1;
                    return (opt.Item2, current.CompactSizePreset == key, (Action)(() =>
                    {
                        var next = controller.ReadUiSettings();
                        next.CompactSizePreset = key;
                        controller.SaveUiSettings(next);
                        onSettingsChanged();
                        RebuildDialog();
                    }));
                }).ToList());
            sizeSeg.Margin = new Thickness(0, 6, 0, 14);
            root.Children.Add(sizeSeg);

            root.Children.Add(UiKit.Body("显示模式", 12.5, UiKit.MutedBrush));
            var modeSeg = UiKit.SegmentedControl(
                new[]
                {
                    ("overview", "智能总览"),
                    ("tasks", "仅活跃任务"),
                    ("quotas", "仅官方额度")
                }.Select(opt =>
                {
                    var key = opt.Item1;
                    return (opt.Item2, current.CompactContentMode == key, (Action)(() =>
                    {
                        var next = controller.ReadUiSettings();
                        next.CompactContentMode = key;
                        controller.SaveUiSettings(next);
                        onSettingsChanged();
                        RebuildDialog();
                    }));
                }).ToList());
            modeSeg.Margin = new Thickness(0, 6, 0, 14);
            root.Children.Add(modeSeg);

            var modLbl = UiKit.Body("小窗显示内容", 12.5, UiKit.MutedBrush);
            modLbl.Margin = new Thickness(0, 0, 0, 7);
            root.Children.Add(modLbl);

            void SaveToggle(Action<LocalUiSettings, bool> setter, bool v)
            {
                var next = controller.ReadUiSettings();
                setter(next, v);
                controller.SaveUiSettings(next);
                onSettingsChanged();
            }

            root.Children.Add(UiKit.SettingToggleRow("最低官方额度与重置倒计时", "顶部优先展示当前最紧迫的额度窗口", current.CompactShowLowestQuota, v => SaveToggle((s, val) => s.CompactShowLowestQuota = val, v)));
            root.Children.Add(UiKit.SettingToggleRow("多工具微缩速览条", "同排对比 Codex / Claude / AGY 读数", current.CompactShowToolStrip, v => SaveToggle((s, val) => s.CompactShowToolStrip = val, v)));
            root.Children.Add(UiKit.SettingToggleRow("今日本地 Token 总量", "显示今日各电脑累计本地记录", current.CompactShowTodayTokens, v => SaveToggle((s, val) => s.CompactShowTodayTokens = val, v)));
            root.Children.Add(UiKit.SettingToggleRow("任务行来源电脑与目录", "展开显示会话所在电脑、文件夹与耗时", current.CompactShowTaskMeta, v => SaveToggle((s, val) => s.CompactShowTaskMeta = val, v)));

            var doneBtn = UiKit.PrimaryButton("完成", () => win.Close());
            doneBtn.HorizontalAlignment = HorizontalAlignment.Right;
            doneBtn.Margin = new Thickness(0, 14, 0, 0);
            root.Children.Add(doneBtn);

            host.Content = root;
        }

        RebuildDialog();
        PresentModal(win, host);
    }

    public static void ShowPendingTasksDialog(Window owner, MonitorController controller, Action<MonitorTask> onSelectTask)
    {
        var pending = controller.PendingTasks;
        var win = CreateModal(owner, $"待处理 · {pending.Count}", 470);
        var root = new StackPanel { Margin = new Thickness(24, 22, 24, 24) };
        var head = UiKit.Heading($"待处理 · {pending.Count}", 20);
        head.Margin = new Thickness(0, 0, 28, 0);
        root.Children.Add(head);

        var hasActiveFilter = controller.Tool != ToolFilter.All
                              || controller.Scope != TaskScope.All
                              || !string.IsNullOrWhiteSpace(controller.SearchQuery);
        var descText = hasActiveFilter
            ? "汇总所有在线电脑上等你批准或回复选项的任务；直接打开并作答，不会修改你当前的筛选条件。"
            : "点击任意待处理任务，直接跳到对应的问题或单次批准。";
        var desc = UiKit.Body(descText, 12.5, UiKit.MutedBrush);
        desc.Margin = new Thickness(0, 6, 0, 14);
        root.Children.Add(desc);

        var listStack = new StackPanel();
        foreach (var task in pending)
        {
            var captured = task;
            var cardCol = new StackPanel();
            cardCol.Children.Add(UiKit.TaskIdentityBadge(task.Tool, task.DeviceName ?? "电脑", 15));
            var titleBlock = UiKit.Heading(task.Title, 14.5);
            titleBlock.Margin = new Thickness(0, 6, 0, 6);
            cardCol.Children.Add(titleBlock);

            var metaRow = new DockPanel();
            var kindText = task.StatusTitle;
            var badge = new Border
            {
                Background = UiKit.GlassTrackBrush,
                BorderBrush = UiKit.WarningBrush,
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(5),
                Padding = new Thickness(8, 2, 8, 2),
                HorizontalAlignment = HorizontalAlignment.Left,
                Child = new TextBlock
                {
                    Text = kindText,
                    FontFamily = UiKit.AppFont,
                    FontSize = 11.5,
                    FontWeight = FontWeights.SemiBold,
                    Foreground = UiKit.WarningBrush
                }
            };
            metaRow.Children.Add(badge);

            if (!string.IsNullOrEmpty(task.UpdatedAt))
            {
                var rel = UiKit.Body(UsageFormatting.RelativeTime(task.UpdatedAt), 11.5, UiKit.MutedBrush);
                DockPanel.SetDock(rel, Dock.Right);
                rel.HorizontalAlignment = HorizontalAlignment.Right;
                rel.VerticalAlignment = VerticalAlignment.Center;
                metaRow.Children.Add(rel);
            }
            cardCol.Children.Add(metaRow);

            var itemBorder = UiKit.Card(cardCol, 14, UiKit.PodRadius);
            itemBorder.BorderBrush = UiKit.WarningBrush;
            var btn = UiKit.BareButton(itemBorder, () =>
            {
                win.Close();
                onSelectTask(captured);
            });
            btn.HorizontalContentAlignment = HorizontalAlignment.Stretch;
            btn.Margin = new Thickness(0, 0, 0, 8);
            btn.MouseEnter += (_, _) => itemBorder.Background = UiKit.GlassCardHoverBrush;
            btn.MouseLeave += (_, _) => itemBorder.Background = UiKit.GlassCardBrush;
            listStack.Children.Add(btn);
        }

        var scroll = new ScrollViewer
        {
            MaxHeight = 380,
            VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
            Content = listStack
        };
        root.Children.Add(scroll);

        PresentModal(win, root);
    }

    public static void ShowCompactQuickActionDialog(
        Window owner,
        MonitorController controller,
        MonitorTask task,
        Action? onExpandFull = null)
    {
        var win = CreateModal(owner, "小窗快捷审批与回复", 412);
        var host = new ContentControl();
        var busy = false;
        var feedback = "";
        var feedbackWarn = false;
        var draftReply = "";
        var choiceDrafts = new Dictionary<string, (HashSet<string> Choices, string Text)>(StringComparer.Ordinal);

        void Rebuild()
        {
            var liveTask = controller.Tasks.FirstOrDefault(t => t.Id == task.Id) ?? task;
            var pending = controller.GetActivePendingRequest(liveTask.Id);
            var root = new StackPanel { Margin = new Thickness(22, 20, 22, 20) };

            var headRow = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 0, 28, 4) };
            headRow.Children.Add(UiKit.TaskIdentityBadge(liveTask.Tool, liveTask.DeviceName ?? "电脑", 15));
            root.Children.Add(headRow);

            var titleBlock = UiKit.Heading(liveTask.Title, 16.5);
            titleBlock.MaxHeight = 44;
            titleBlock.TextTrimming = TextTrimming.CharacterEllipsis;
            titleBlock.Margin = new Thickness(0, 2, 24, 10);
            root.Children.Add(titleBlock);

            if (pending is { State: "pending" })
            {
                var cardCol = new StackPanel();
                var pTitle = !string.IsNullOrWhiteSpace(pending.Title)
                    ? pending.Title
                    : (pending.Kind == "question" ? "等待你选择选项或回答" : "等待批准本次操作");
                cardCol.Children.Add(UiKit.Heading(pTitle, 14.5));

                if (!string.IsNullOrWhiteSpace(pending.Detail))
                {
                    var d = UiKit.Body(pending.Detail!, 12.5, UiKit.MutedBrush);
                    d.Margin = new Thickness(0, 5, 0, 0);
                    cardCol.Children.Add(d);
                }

                if (pending.Kind == "approval")
                {
                    if (!string.IsNullOrWhiteSpace(pending.Operation))
                    {
                        var opScroll = new ScrollViewer
                        {
                            MaxHeight = 128,
                            VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
                            Content = new TextBlock
                            {
                                Text = pending.Operation,
                                FontFamily = UiKit.MonoFont,
                                FontSize = 12,
                                Foreground = UiKit.TextBrush,
                                TextWrapping = TextWrapping.Wrap
                            }
                        };
                        cardCol.Children.Add(new Border
                        {
                            Background = UiKit.SoftBrush,
                            BorderBrush = UiKit.GlassSubtleRimBrush,
                            BorderThickness = new Thickness(1),
                            CornerRadius = new CornerRadius(UiKit.PodRadius),
                            Padding = new Thickness(10, 8, 10, 8),
                            Margin = new Thickness(0, 8, 0, 10),
                            Child = opScroll
                        });
                    }

                    var btnRow = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 4, 0, 0) };
                    var allowBtn = UiKit.PrimaryButton(busy ? "处理中…" : "仅允许这一次", async () =>
                    {
                        if (busy) return;
                        busy = true;
                        feedback = "";
                        Rebuild();
                        var (ok, err) = await controller.SubmitQuickDecisionAsync(liveTask, pending, "allow_once");
                        busy = false;
                        if (ok) { win.Close(); return; }
                        feedback = err ?? "发送未确认，可再次点击重试";
                        feedbackWarn = true;
                        Rebuild();
                    }, !busy);
                    var denyBtn = UiKit.SecondaryButton("拒绝", async () =>
                    {
                        if (busy) return;
                        busy = true;
                        feedback = "";
                        Rebuild();
                        var (ok, err) = await controller.SubmitQuickDecisionAsync(liveTask, pending, "deny");
                        busy = false;
                        if (ok) { win.Close(); return; }
                        feedback = err ?? "发送未确认，可再次点击重试";
                        feedbackWarn = true;
                        Rebuild();
                    }, !busy, textBrush: UiKit.WarningBrush);
                    denyBtn.Margin = new Thickness(8, 0, 0, 0);
                    btnRow.Children.Add(allowBtn);
                    btnRow.Children.Add(denyBtn);
                    cardCol.Children.Add(btnRow);
                }
                else if (pending.Kind == "question" && pending.Questions is { Count: > 0 } questions)
                {
                    var qScrollStack = new StackPanel();
                    foreach (var q in questions)
                    {
                        if (!choiceDrafts.TryGetValue(q.Id, out var qState))
                        {
                            qState = (new HashSet<string>(StringComparer.Ordinal), "");
                            choiceDrafts[q.Id] = qState;
                        }
                        var capturedQ = q;
                        var qLbl = UiKit.Body(q.Text, 12.8);
                        qLbl.FontWeight = FontWeights.SemiBold;
                        qLbl.Margin = new Thickness(0, 8, 0, 5);
                        qScrollStack.Children.Add(qLbl);

                        if (q.Options is { Count: > 0 } opts)
                        {
                            foreach (var opt in opts)
                            {
                                var capturedOpt = opt;
                                var isSel = qState.Choices.Contains(opt.Id);
                                var prefix = q.Multiple == true ? (isSel ? "☑ " : "☐ ") : (isSel ? "◉ " : "○ ");
                                var optBtn = isSel
                                    ? UiKit.PrimaryButton(prefix + opt.Label, () =>
                                    {
                                        if (busy) return;
                                        var cur = choiceDrafts[capturedQ.Id];
                                        if (capturedQ.Multiple == true) cur.Choices.Remove(capturedOpt.Id);
                                        choiceDrafts[capturedQ.Id] = (cur.Choices, "");
                                        Rebuild();
                                    }, !busy)
                                    : UiKit.SecondaryButton(prefix + opt.Label, () =>
                                    {
                                        if (busy) return;
                                        var cur = choiceDrafts[capturedQ.Id];
                                        if (capturedQ.Multiple != true) cur.Choices.Clear();
                                        cur.Choices.Add(capturedOpt.Id);
                                        choiceDrafts[capturedQ.Id] = (cur.Choices, "");
                                        Rebuild();
                                    }, !busy);
                                optBtn.HorizontalAlignment = HorizontalAlignment.Stretch;
                                optBtn.HorizontalContentAlignment = HorizontalAlignment.Left;
                                optBtn.Margin = new Thickness(0, 0, 0, 5);
                                qScrollStack.Children.Add(optBtn);
                            }
                        }

                        if (q.AllowsText == true || q.Options is null or { Count: 0 })
                        {
                            var freeBox = UiKit.StyledTextBox(qState.Text, "或输入自定义回答…");
                            freeBox.Margin = new Thickness(0, 2, 0, 4);
                            freeBox.TextChanged += (_, _) =>
                            {
                                var cur = choiceDrafts[capturedQ.Id];
                                if (!string.IsNullOrWhiteSpace(freeBox.Text)) cur.Choices.Clear();
                                choiceDrafts[capturedQ.Id] = (cur.Choices, freeBox.Text);
                            };
                            qScrollStack.Children.Add(freeBox);
                        }
                    }

                    cardCol.Children.Add(new ScrollViewer
                    {
                        MaxHeight = 220,
                        VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
                        Content = qScrollStack
                    });

                    var sendAnsBtn = UiKit.PrimaryButton(busy ? "发送中…" : "发送回答", async () =>
                    {
                        if (busy) return;
                        var answers = questions.Select(q =>
                        {
                            choiceDrafts.TryGetValue(q.Id, out var st);
                            var trimmed = st.Text?.Trim() ?? "";
                            return new SessionAnswerPayloadDto
                            {
                                QuestionId = q.Id,
                                Choices = st.Choices?.ToList() ?? [],
                                Text = string.IsNullOrEmpty(trimmed) ? null : trimmed
                            };
                        }).ToList();

                        if (!SessionControlPolicy.ValidAnswers(pending, answers))
                        {
                            feedback = "请为每个问题选择选项或填写回答";
                            feedbackWarn = true;
                            Rebuild();
                            return;
                        }

                        busy = true;
                        feedback = "";
                        Rebuild();
                        var (ok, err) = await controller.SubmitQuickDecisionAsync(liveTask, pending, "answer", answers);
                        busy = false;
                        if (ok) { win.Close(); return; }
                        feedback = err ?? "发送未确认，请重试";
                        feedbackWarn = true;
                        Rebuild();
                    }, !busy);
                    sendAnsBtn.HorizontalAlignment = HorizontalAlignment.Right;
                    sendAnsBtn.Margin = new Thickness(0, 8, 0, 0);
                    cardCol.Children.Add(sendAnsBtn);
                }

                var pendingCard = UiKit.Card(cardCol, 13, UiKit.PodRadius);
                pendingCard.BorderBrush = UiKit.WarningBrush;
                pendingCard.Margin = new Thickness(0, 0, 0, 12);
                root.Children.Add(pendingCard);
            }
            else if (liveTask.EffectiveStatus == "waiting")
            {
                var syncRow = new DockPanel { Margin = new Thickness(0, 0, 0, 10) };
                var refBtn = UiKit.SecondaryButton("读取请求详情", async () =>
                {
                    if (busy) return;
                    busy = true;
                    Rebuild();
                    await controller.RefreshPendingControlsForWaitingTasksAsync(force: true, specificTaskId: liveTask.Id);
                    busy = false;
                    Rebuild();
                }, !busy, glyph: "refresh");
                DockPanel.SetDock(refBtn, Dock.Right);
                syncRow.Children.Add(refBtn);
                var waitNote = UiKit.Body("会话正在等待确认，可点右侧读取选项或直接在下方发送指令。", 12.2, UiKit.WarningBrush);
                waitNote.VerticalAlignment = VerticalAlignment.Center;
                waitNote.Margin = new Thickness(0, 0, 8, 0);
                syncRow.Children.Add(waitNote);
                root.Children.Add(syncRow);
            }

            if (liveTask.SupportsReply)
            {
                var replyHint = liveTask.Status == "running"
                    ? "快捷接力指令（当前运行中，将自动排入接力队列）"
                    : "小窗快捷回复（Ctrl + Enter 发送，无需展开大窗）";
                root.Children.Add(UiKit.Body(replyHint, 12.0, UiKit.MutedBrush));

                var replyBox = UiKit.StyledTextBox(draftReply, "输入下一步指令…", multiline: true);
                replyBox.MinHeight = 62;
                replyBox.MaxHeight = 110;
                replyBox.Margin = new Thickness(0, 5, 0, 10);
                replyBox.TextChanged += (_, _) => draftReply = replyBox.Text;

                async Task SendQuickAsync()
                {
                    if (busy || string.IsNullOrWhiteSpace(draftReply)) return;
                    busy = true;
                    feedback = "";
                    Rebuild();
                    var (ok, msg) = await controller.SendQuickReplyOrRelayAsync(liveTask, draftReply);
                    busy = false;
                    if (ok)
                    {
                        win.Close();
                        return;
                    }
                    feedback = msg;
                    feedbackWarn = true;
                    Rebuild();
                }

                replyBox.KeyDown += async (_, e) =>
                {
                    if (e.Key == Key.Enter && (Keyboard.Modifiers & ModifierKeys.Control) == ModifierKeys.Control)
                    {
                        e.Handled = true;
                        await SendQuickAsync();
                    }
                };
                root.Children.Add(replyBox);

                if (!string.IsNullOrEmpty(feedback))
                {
                    var fb = UiKit.Body(feedback, 12.0, feedbackWarn ? UiKit.WarningBrush : UiKit.AccentBrush);
                    fb.Margin = new Thickness(0, 0, 0, 8);
                    root.Children.Add(fb);
                }

                var footer = new DockPanel();
                if (onExpandFull is not null)
                {
                    var expLink = UiKit.LinkButton("展开完整工作台 ↗", () =>
                    {
                        win.Close();
                        onExpandFull();
                    }, color: UiKit.MutedBrush);
                    expLink.VerticalAlignment = VerticalAlignment.Center;
                    footer.Children.Add(expLink);
                }

                var sendLabel = busy ? "发送中…" : (liveTask.Status == "running" ? "排入接力" : "发送回复");
                var sendBtn = UiKit.PrimaryButton(sendLabel, async () => await SendQuickAsync(), !busy);
                DockPanel.SetDock(sendBtn, Dock.Right);
                sendBtn.HorizontalAlignment = HorizontalAlignment.Right;
                footer.Children.Add(sendBtn);
                root.Children.Add(footer);
            }

            host.Content = root;
        }

        _ = controller.RefreshPendingControlsForWaitingTasksAsync(force: false, specificTaskId: task.Id)
            .ContinueWith(_ => win.Dispatcher.InvokeAsync(() =>
            {
                if (win.IsLoaded && !busy) Rebuild();
            }));

        Rebuild();
        PresentModal(win, host);
    }

    public static void ShowNewTaskDialog(
        Window owner,
        MonitorController controller,
        string? preferredDeviceId,
        Action<string> onTaskCreated,
        string? preferredProjectId = null,
        TaskHandoffDto? handoff = null)
    {
        var isHandoff = handoff is not null;
        var effDeviceId = handoff?.DeviceId ?? preferredDeviceId;
        var effProjectId = handoff?.ProjectId ?? preferredProjectId;

        var onlineComputers = controller.IsFresh
            ? controller.Devices.Where(d => d.Online).ToList()
            : [];

        if (onlineComputers.Count == 0)
        {
            ShowMessage(owner, "暂无在线电脑", "当前没有在线的已连接电脑。请确认目标电脑已开启同步，或点击刷新后再试。");
            return;
        }

        var modalTitle = isHandoff ? "跨工具接力转交" : "新建远程任务";
        var win = CreateModal(owner, modalTitle, 486);
        var cts = new CancellationTokenSource();
        win.Closed += (_, _) =>
        {
            try { cts.Cancel(); cts.Dispose(); } catch { }
        };

        var root = new StackPanel { Margin = new Thickness(26, 24, 26, 24) };
        var head = UiKit.Heading(modalTitle, 20.5);
        head.Margin = new Thickness(0, 0, 28, 0);
        root.Children.Add(head);

        var descText = isHandoff
            ? $"从 {MonitorTask.BrandFor(handoff!.SourceTool)} 提取脱敏进展与变更上下文，无缝切换至额度更充裕的工具继续推进。"
            : "无需提前在电脑打开终端窗口：选择在线电脑与历史活跃项目目录，发送首条指令即可启动全新会话。";
        var desc = UiKit.Body(descText, 12.8, UiKit.MutedBrush);
        desc.Margin = new Thickness(0, 7, 0, 16);
        root.Children.Add(desc);

        root.Children.Add(UiKit.Body("目标电脑", 12.8, UiKit.MutedBrush));
        var devCombo = UiKit.StyledComboBox();
        devCombo.Margin = new Thickness(0, 6, 0, 13);
        var defaultDevIdx = 0;
        for (var i = 0; i < onlineComputers.Count; i++)
        {
            var dev = onlineComputers[i];
            var tag = dev.Local ? $"{dev.Name}（这台电脑）" : $"{dev.Name} · {dev.Platform}";
            UiKit.AddComboItem(devCombo, tag, dev.Id);
            if (!string.IsNullOrEmpty(effDeviceId) && dev.Id == effDeviceId)
                defaultDevIdx = i;
        }
        devCombo.SelectedIndex = defaultDevIdx;
        devCombo.IsEnabled = !isHandoff;
        root.Children.Add(devCombo);

        root.Children.Add(UiKit.Body("项目目录（来自电脑端已验证的活跃工作区）", 12.8, UiKit.MutedBrush));
        var projCombo = UiKit.StyledComboBox();
        projCombo.Margin = new Thickness(0, 6, 0, 13);
        root.Children.Add(projCombo);

        root.Children.Add(UiKit.Body("编程工具与额度调度参谋", 12.8, UiKit.MutedBrush));
        var toolHost = new ContentControl { Margin = new Thickness(0, 6, 0, 8) };
        root.Children.Add(toolHost);

        var advisorPillsHost = new WrapPanel
        {
            Orientation = Orientation.Horizontal,
            Margin = new Thickness(0, 0, 0, 5),
            Visibility = Visibility.Collapsed
        };
        var advisorBannerText = UiKit.Body("", 12.0, UiKit.AccentBrush);
        var advisorBannerStack = new StackPanel();
        advisorBannerStack.Children.Add(advisorPillsHost);
        advisorBannerStack.Children.Add(advisorBannerText);
        var advisorBannerBox = new Border
        {
            Background = UiKit.GlassTrackBrush,
            BorderBrush = UiKit.GlassSubtleRimBrush,
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(UiKit.PodRadius),
            Padding = new Thickness(10, 7.5, 10, 7.5),
            Margin = new Thickness(0, 0, 0, 12),
            Visibility = Visibility.Collapsed,
            Child = advisorBannerStack
        };
        root.Children.Add(advisorBannerBox);

        var capabilityHint = UiKit.Body("", 12.2, UiKit.WarningBrush);
        capabilityHint.Margin = new Thickness(0, 0, 0, 12);
        capabilityHint.Visibility = Visibility.Collapsed;
        root.Children.Add(capabilityHint);

        var draftImages = new List<ImageAttachmentDto>();
        Action? syncBtnForward = null;

        var promptHeader = new DockPanel { Margin = new Thickness(0, 0, 0, 6) };
        var attachHost = new WrapPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 0, 0, 8), Visibility = Visibility.Collapsed };
        Button? addImgBtn = null;

        void RenderNewTaskAttachments()
        {
            attachHost.Children.Clear();
            for (var idx = 0; idx < draftImages.Count; idx++)
            {
                var capturedIdx = idx;
                attachHost.Children.Add(UiKit.BuildImageAttachmentPill(draftImages[idx], () =>
                {
                    if (capturedIdx < draftImages.Count)
                    {
                        draftImages.RemoveAt(capturedIdx);
                        RenderNewTaskAttachments();
                        syncBtnForward?.Invoke();
                    }
                }));
            }
            attachHost.Visibility = draftImages.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
            if (addImgBtn is not null)
                UiKit.SetButtonState(addImgBtn, draftImages.Count > 0 ? $"附带图片 ({draftImages.Count})" : "附带图片", draftImages.Count < QuickReplySuggestionPolicy.MaxAttachments, primary: false);
        }

        addImgBtn = UiKit.SecondaryButton("附带图片", () =>
        {
            if (draftImages.Count >= QuickReplySuggestionPolicy.MaxAttachments)
            {
                ShowMessage(win, "图片数量已达上限", $"单次最多可附带 {QuickReplySuggestionPolicy.MaxAttachments} 张图片。");
                return;
            }
            var dlg = new OpenFileDialog
            {
                Filter = "图片文件 (*.png;*.jpg;*.jpeg;*.webp)|*.png;*.jpg;*.jpeg;*.webp",
                Multiselect = draftImages.Count < QuickReplySuggestionPolicy.MaxAttachments - 1
            };
            if (dlg.ShowDialog(win) == true)
            {
                foreach (var path in dlg.FileNames)
                {
                    if (draftImages.Count >= QuickReplySuggestionPolicy.MaxAttachments) break;
                    try
                    {
                        draftImages.Add(UiKit.LoadImageAttachmentFromFile(path, draftImages.Count + 1));
                    }
                    catch (Exception ex)
                    {
                        ShowMessage(win, "无法添加图片", ex.Message);
                        break;
                    }
                }
                RenderNewTaskAttachments();
                syncBtnForward?.Invoke();
            }
        }, glyph: "image");
        addImgBtn.ToolTip = "选择截图或图片（也可在输入框按 Ctrl + V 直接粘贴剪贴板截图）";
        DockPanel.SetDock(addImgBtn, Dock.Right);
        addImgBtn.HorizontalAlignment = HorizontalAlignment.Right;
        promptHeader.Children.Add(addImgBtn);
        var promptLbl = UiKit.Body("首条任务指令（支持 Ctrl + V 粘贴截图）", 12.8, UiKit.MutedBrush);
        promptLbl.VerticalAlignment = VerticalAlignment.Center;
        promptHeader.Children.Add(promptLbl);
        root.Children.Add(promptHeader);
        root.Children.Add(attachHost);

        var promptBox = UiKit.StyledTextBox(handoff?.HandoffPrompt ?? "", "描述你想让它完成的任务（Ctrl + Enter 快捷发起，Ctrl + V 粘贴截图）…", multiline: true);
        promptBox.MinHeight = 96;
        promptBox.MaxHeight = 180;
        promptBox.Margin = new Thickness(0, 0, 0, 12);
        CommandManager.AddPreviewExecutedHandler(promptBox, (_, e) =>
        {
            if (e.Command == ApplicationCommands.Paste && !Clipboard.ContainsText())
            {
                var pasted = UiKit.TryReadClipboardImageAttachments(draftImages.Count + 1, QuickReplySuggestionPolicy.MaxAttachments - draftImages.Count);
                if (pasted.Count > 0)
                {
                    draftImages.AddRange(pasted);
                    RenderNewTaskAttachments();
                    syncBtnForward?.Invoke();
                    e.Handled = true;
                }
            }
        });
        root.Children.Add(promptBox);

        var statusText = UiKit.Body("", 12.5, UiKit.AccentBrush);
        statusText.Margin = new Thickness(0, 0, 0, 12);
        statusText.Visibility = Visibility.Collapsed;
        root.Children.Add(statusText);

        var selectedTool = handoff?.RecommendedTool is { Length: > 0 } hRec ? hRec : "codex";
        var userTouchedTool = false;
        var submitting = false;
        Button? startBtn = null;

        Computer SelectedComputer()
        {
            var id = (devCombo.SelectedItem as ComboBoxItem)?.Tag as string;
            return onlineComputers.FirstOrDefault(d => d.Id == id) ?? onlineComputers[0];
        }

        string SelectedProjectId() =>
            (projCombo.SelectedItem as ComboBoxItem)?.Tag as string ?? "";

        void SyncStartButton()
        {
            if (startBtn is null) return;
            var comp = SelectedComputer();
            var tools = DevPreviewPolicy.SupportedToolsFor(comp);
            var hasProj = MonitorSecurity.Matches(SelectedProjectId(), "[0-9a-f]{24}");
            var hasPrompt = !string.IsNullOrWhiteSpace(promptBox.Text) || draftImages.Count > 0;
            var canSend = !submitting && tools.Contains(selectedTool) && hasProj && hasPrompt;
            var idleLabel = isHandoff ? "接力启动新会话" : "启动新任务";
            UiKit.SetButtonState(startBtn, submitting ? "正在启动…" : idleLabel, canSend, primary: true);
            if (addImgBtn is not null)
                addImgBtn.IsEnabled = !submitting && draftImages.Count < QuickReplySuggestionPolicy.MaxAttachments;
        }
        syncBtnForward = SyncStartButton;

        void RebuildToolChips(List<string> tools, ToolAdvisorRecommendation? advice = null)
        {
            if (tools.Count == 0)
            {
                toolHost.Content = UiKit.Body("当前电脑暂未报告支持远程启动的工具", 12.5, UiKit.MutedBrush);
                advisorBannerBox.Visibility = Visibility.Collapsed;
                return;
            }
            if (!tools.Contains(selectedTool))
                selectedTool = !string.IsNullOrEmpty(advice?.RecommendedTool) && tools.Contains(advice!.RecommendedTool)
                    ? advice.RecommendedTool
                    : tools[0];

            var seg = UiKit.SegmentedControl(
                tools.Select(t =>
                {
                    var key = t;
                    var label = MonitorTask.BrandFor(key);
                    return (label, selectedTool == key, (Action)(() =>
                    {
                        if (submitting) return;
                        userTouchedTool = true;
                        selectedTool = key;
                        RebuildToolChips(tools, advice);
                        SyncStartButton();
                    }));
                }).ToList(),
                equalColumns: false);
            toolHost.Content = seg;

            PopulateAdvisorBanner(advisorPillsHost, advisorBannerText, advisorBannerBox, advice,
                !string.IsNullOrWhiteSpace(handoff?.AdvisorSummary) && SelectedComputer().Id == handoff!.DeviceId
                    ? handoff.AdvisorSummary
                    : (advice?.AdvisorSummary ?? ""));
        }

        void RebuildComputerContext()
        {
            var comp = SelectedComputer();
            var projects = DevPreviewPolicy.VerifiedProjectsFor(comp);
            var tools = isHandoff && handoff!.TargetTools is { Count: > 0 } hTargets
                ? DevPreviewPolicy.SupportedToolsFor(comp).Where(hTargets.Contains).ToList()
                : DevPreviewPolicy.SupportedToolsFor(comp);
            if (tools.Count == 0) tools = DevPreviewPolicy.SupportedToolsFor(comp);

            projCombo.Items.Clear();
            var chosenProjIdx = 0;
            if (projects.Count == 0)
            {
                UiKit.AddComboItem(projCombo, "暂无同步到的活跃项目目录", "");
                projCombo.SelectedIndex = 0;
                projCombo.IsEnabled = false;
            }
            else
            {
                for (var pi = 0; pi < projects.Count; pi++)
                {
                    var p = projects[pi];
                    var toolsBadge = p.Tools is { Count: > 0 } pt
                        ? " · " + string.Join("/", pt.Select(MonitorTask.BrandFor))
                        : "";
                    UiKit.AddComboItem(projCombo, p.Name + toolsBadge, p.Id);
                    if (!string.IsNullOrEmpty(effProjectId) && p.Id == effProjectId)
                        chosenProjIdx = pi;
                }
                projCombo.SelectedIndex = chosenProjIdx;
                projCombo.IsEnabled = !submitting && !isHandoff;
            }

            var activeProj = projects.Count > chosenProjIdx ? projects[chosenProjIdx] : null;
            var advice = UsageAdvisorPolicy.Evaluate(
                controller.Usage,
                comp.Id,
                tools,
                activeProj?.Tools,
                excludeTool: isHandoff && tools.Count > 1 ? handoff!.SourceTool : null);

            if (!userTouchedTool)
            {
                if (isHandoff && !string.IsNullOrEmpty(handoff!.RecommendedTool) && tools.Contains(handoff.RecommendedTool))
                    selectedTool = handoff.RecommendedTool;
                else if (!string.IsNullOrEmpty(advice.RecommendedTool) && tools.Contains(advice.RecommendedTool))
                    selectedTool = advice.RecommendedTool;
            }

            RebuildToolChips(tools, advice);

            if (tools.Count == 0)
            {
                capabilityHint.Text = "这台电脑尚未开启「结果、文件与回复」同步模式，或未检测到可用的 Codex / Claude Code / Antigravity 命令程序。";
                capabilityHint.Visibility = Visibility.Visible;
            }
            else if (projects.Count == 0)
            {
                capabilityHint.Text = "这台电脑暂未同步到历史活跃项目目录；先在电脑端对应文件夹打开一次工具会话后即可在此选用。";
                capabilityHint.Visibility = Visibility.Visible;
            }
            else
            {
                capabilityHint.Visibility = Visibility.Collapsed;
            }

            SyncStartButton();
        }

        async Task SubmitAsync()
        {
            if (submitting) return;
            var comp = SelectedComputer();
            var tools = DevPreviewPolicy.SupportedToolsFor(comp);
            var projId = SelectedProjectId();
            var prompt = promptBox.Text;
            if (!tools.Contains(selectedTool) || !MonitorSecurity.Matches(projId, "[0-9a-f]{24}")
                || (string.IsNullOrWhiteSpace(prompt) && draftImages.Count == 0))
                return;

            submitting = true;
            devCombo.IsEnabled = false;
            projCombo.IsEnabled = false;
            promptBox.IsReadOnly = true;
            statusText.Foreground = UiKit.AccentBrush;
            statusText.Text = "正在向电脑发送新建任务请求…";
            statusText.Visibility = Visibility.Visible;
            SyncStartButton();

            var (createdId, error) = await controller.StartNewTaskAsync(
                comp.Id,
                projId,
                selectedTool,
                prompt,
                msg =>
                {
                    statusText.Foreground = UiKit.AccentBrush;
                    statusText.Text = msg;
                    statusText.Visibility = Visibility.Visible;
                },
                cts.Token,
                draftImages.Count > 0 ? draftImages : null);

            if (cts.IsCancellationRequested) return;

            if (!string.IsNullOrWhiteSpace(createdId))
            {
                win.Close();
                onTaskCreated(createdId!);
                return;
            }

            submitting = false;
            devCombo.IsEnabled = true;
            projCombo.IsEnabled = projCombo.Items.Count > 0 && !string.IsNullOrEmpty(SelectedProjectId());
            promptBox.IsReadOnly = false;
            if (!string.IsNullOrWhiteSpace(error))
            {
                statusText.Foreground = UiKit.WarningBrush;
                statusText.Text = error!;
                statusText.Visibility = Visibility.Visible;
            }
            SyncStartButton();
        }

        devCombo.SelectionChanged += (_, _) => RebuildComputerContext();
        projCombo.SelectionChanged += (_, _) => SyncStartButton();
        promptBox.TextChanged += (_, _) => SyncStartButton();
        promptBox.KeyDown += async (_, e) =>
        {
            if (e.Key == Key.Enter && (Keyboard.Modifiers & ModifierKeys.Control) == ModifierKeys.Control)
            {
                e.Handled = true;
                await SubmitAsync();
            }
        };

        var actions = new DockPanel { Margin = new Thickness(0, 4, 0, 0) };
        actions.Children.Add(UiKit.SecondaryButton("取消", () => win.Close(), textBrush: UiKit.MutedBrush));
        startBtn = UiKit.PrimaryButton("启动新任务", async () => await SubmitAsync());
        DockPanel.SetDock(startBtn, Dock.Right);
        startBtn.HorizontalAlignment = HorizontalAlignment.Right;
        actions.Children.Add(startBtn);
        root.Children.Add(actions);

        RebuildComputerContext();
        PresentModal(win, root);
    }

    private static void PopulateAdvisorBanner(
        WrapPanel pillsHost,
        TextBlock bannerText,
        Border bannerBox,
        ToolAdvisorRecommendation? advice,
        string summaryLine)
    {
        pillsHost.Children.Clear();
        if (advice?.Tools is { Count: > 0 } toolItems)
        {
            foreach (var item in toolItems)
            {
                if (string.IsNullOrWhiteSpace(item.Badge) || (item.State == "unobserved" && item.Badge == "就绪"))
                    continue;
                var fg = item.State switch
                {
                    "exhausted" => UiKit.DangerBrush,
                    "overpace" => UiKit.WarningBrush,
                    "healthy" => UiKit.AccentBrush,
                    _ => UiKit.MutedBrush
                };
                var pillRow = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
                var ico = UiKit.BrandImage(item.Tool, 12.5);
                ico.Margin = new Thickness(0, 0, 4.5, 0);
                pillRow.Children.Add(ico);
                pillRow.Children.Add(new TextBlock
                {
                    Text = $"{MonitorTask.BrandFor(item.Tool)} · {item.Badge}",
                    FontFamily = UiKit.AppFont,
                    FontSize = 11.2,
                    FontWeight = FontWeights.SemiBold,
                    Foreground = fg,
                    TextWrapping = TextWrapping.NoWrap,
                    VerticalAlignment = VerticalAlignment.Center
                });
                pillsHost.Children.Add(new Border
                {
                    Background = UiKit.SoftBrush,
                    BorderBrush = item.State is "exhausted" or "overpace" ? fg : UiKit.GlassSubtleRimBrush,
                    BorderThickness = new Thickness(1),
                    CornerRadius = new CornerRadius(11),
                    Padding = new Thickness(8, 2.5, 8.5, 2.5),
                    Margin = new Thickness(0, 0, 6, 4),
                    SnapsToDevicePixels = true,
                    Child = pillRow
                });
            }
        }

        var hasPills = pillsHost.Children.Count > 0;
        pillsHost.Visibility = hasPills ? Visibility.Visible : Visibility.Collapsed;
        pillsHost.Margin = new Thickness(0, 0, 0, !string.IsNullOrWhiteSpace(summaryLine) ? 4 : 0);

        if (!string.IsNullOrWhiteSpace(summaryLine))
        {
            bannerText.Text = "调度参谋 · " + summaryLine;
            var hasWarn = advice?.Tools.Any(x => x.State is "exhausted" or "overpace") == true;
            bannerText.Foreground = hasWarn ? UiKit.WarningBrush : UiKit.AccentBrush;
            bannerText.Visibility = Visibility.Visible;
            bannerBox.BorderBrush = hasWarn ? UiKit.WarningBrush : UiKit.GlassSubtleRimBrush;
            bannerBox.Visibility = Visibility.Visible;
        }
        else if (hasPills)
        {
            bannerText.Visibility = Visibility.Collapsed;
            bannerBox.BorderBrush = UiKit.GlassSubtleRimBrush;
            bannerBox.Visibility = Visibility.Visible;
        }
        else
        {
            bannerBox.Visibility = Visibility.Collapsed;
        }
    }

    internal static FrameworkElement BuildNewTaskSelfTestVisual()
    {
        var root = new StackPanel { Margin = new Thickness(26, 24, 26, 24) };
        root.Children.Add(UiKit.Heading("跨工具接力转交", 20.5));
        var desc = UiKit.Body("从 Antigravity 提取脱敏进展与变更上下文，无缝切换至额度更充裕的工具继续推进。", 12.8, UiKit.MutedBrush);
        desc.Margin = new Thickness(0, 7, 0, 14);
        root.Children.Add(desc);

        root.Children.Add(UiKit.Body("编程工具与额度调度参谋", 12.8, UiKit.MutedBrush));
        var tools = new[] { "codex", "claude", "antigravity" };
        var seg = UiKit.SegmentedControl(
            tools.Select(t => (MonitorTask.BrandFor(t), t == "codex", (Action)(() => { }))).ToList(),
            equalColumns: false);
        seg.Margin = new Thickness(0, 6, 0, 8);
        root.Children.Add(seg);

        var pills = new WrapPanel { Orientation = Orientation.Horizontal };
        var txt = UiKit.Body("", 12.0, UiKit.AccentBrush);
        var stack = new StackPanel();
        stack.Children.Add(pills);
        stack.Children.Add(txt);
        var box = new Border
        {
            Background = UiKit.GlassTrackBrush,
            BorderBrush = UiKit.GlassSubtleRimBrush,
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(UiKit.PodRadius),
            Padding = new Thickness(10, 7.5, 10, 7.5),
            Margin = new Thickness(0, 0, 0, 12),
            Child = stack
        };
        var sampleAdvice = new ToolAdvisorRecommendation(
            "codex",
            "Antigravity 额度已耗尽，推荐优先调度 Codex（5 小时额度余 84%）",
            new List<ToolAdvisorItem>
            {
                new("codex", "healthy", 84, "5 小时额度", "余 84%"),
                new("claude", "overpace", 25, "5 小时额度", "超速 · 余 25%"),
                new("antigravity", "exhausted", 0, "周额度", "额度耗尽")
            });
        PopulateAdvisorBanner(pills, txt, box, sampleAdvice, sampleAdvice.AdvisorSummary);
        root.Children.Add(box);

        var prompt = UiKit.StyledTextBox("【跨工具接力】接手刚才的跨端界面实测与布局修复，继续执行自动化测试并验证全部通过。", "", multiline: true);
        prompt.MinHeight = 84;
        prompt.Margin = new Thickness(0, 0, 0, 14);
        root.Children.Add(prompt);

        var actions = new DockPanel();
        actions.Children.Add(UiKit.SecondaryButton("取消", () => { }, textBrush: UiKit.MutedBrush));
        var okBtn = UiKit.PrimaryButton("接力启动新会话", () => { });
        DockPanel.SetDock(okBtn, Dock.Right);
        okBtn.HorizontalAlignment = HorizontalAlignment.Right;
        actions.Children.Add(okBtn);
        root.Children.Add(actions);

        return UiKit.ElevatedGlass(root, padding: 0, radius: UiKit.CardRadius);
    }

    public static void OpenBundledMiSansLicense()
    {
        try
        {
            var path = Path.Combine(AppContext.BaseDirectory, "Resources", "MiSans-License.pdf");
            if (File.Exists(path))
            {
                Process.Start(new ProcessStartInfo { FileName = path, UseShellExecute = true });
                return;
            }
        }
        catch { }
        MonitorController.OpenBrowserUrl("https://github.com/Makabaka-zxh/agent-monitor/blob/main/licenses/MiSans-License.pdf");
    }
}
