using System.Text.Json;
using MonitorApp.Core;
using MonitorApp.UI;
using Xunit;

namespace MonitorApp.Tests;

public class CoreTests
{
    [Fact]
    public void OpenResult_TracksNewRoundsAndPendingFilesUntilReady()
    {
        var cache = new TaskResultCache();
        var task = new MonitorTask { FinalResultId = "first" };
        cache.Observe(task, true);
        var firstRequest = cache.Generation;
        cache.Apply(firstRequest, new TaskResultDto { Available = true, ResultId = "first" });
        Assert.False(cache.NeedsRefresh);

        task.FinalResultId = "second";
        cache.Observe(task, true);
        Assert.Null(cache.Result);
        cache.Apply(firstRequest, new TaskResultDto { Available = true, ResultId = "first" });
        Assert.Null(cache.Result);
        cache.Apply(cache.Generation, new TaskResultDto { Available = true, ResultId = "first" });
        Assert.False(cache.Result!.Available);
        Assert.True(cache.NeedsRefresh);

        var pending = new TaskResultDto { Available = true, ResultId = "second", Files = [new() { Ready = false }] };
        cache.Apply(cache.Generation, pending);
        Assert.True(cache.NeedsRefresh);
        cache.Apply(cache.Generation, new TaskResultDto { Available = true, ResultId = "second", Files = [new() { Ready = true }] });
        task.UpdatedAt = "later heartbeat";
        cache.Observe(task, true);
        Assert.False(cache.NeedsRefresh);
        Assert.Equal("second", cache.Result!.ResultId);
    }

    [Fact]
    public void OpenResult_HandlesUnversionedTasksAndRevokedSync()
    {
        var cache = new TaskResultCache();
        var task = new MonitorTask { Status = "running" };
        cache.Observe(task, true);
        var response = new TaskResultDto { Available = true, ResultId = "legacy" };
        cache.Apply(cache.Generation, response);
        Assert.Same(response, cache.Result);

        task.Status = "completed";
        cache.Observe(task, true);
        Assert.True(cache.NeedsRefresh);
        var beforeRevocation = cache.Generation;
        cache.Observe(task, false);
        Assert.False(cache.NeedsRefresh);
        cache.Observe(task, true);
        cache.Apply(beforeRevocation, response);
        Assert.Null(cache.Result);
        Assert.True(cache.NeedsRefresh);
    }

    [Fact]
    public void ServerOrigin_NormalizesValidHttpsAndRejectsUnsafeUrls()
    {
        Assert.Equal("https://monitor.example.com", ServerOrigin.Normalize("https://Monitor.Example.com/"));
        Assert.Equal("https://monitor.example.com", ServerOrigin.Normalize("https://monitor.example.com:443"));
        Assert.Equal("https://monitor.example.com:8443", ServerOrigin.Normalize("https://monitor.example.com:8443/"));
        Assert.Equal("https://[2001:db8::1]:8443", ServerOrigin.Normalize("https://[2001:DB8::1]:8443"));

        Assert.Null(ServerOrigin.Normalize("http://monitor.example.com"));
        Assert.Null(ServerOrigin.Normalize("https://user:pass@monitor.example.com"));
        Assert.Null(ServerOrigin.Normalize("https://monitor.example.com/subpath"));
        Assert.Null(ServerOrigin.Normalize("https://monitor.example.com?a=1"));
        Assert.Null(ServerOrigin.Normalize("https://monitor.example.com#frag"));
    }

    [Fact]
    public void PkceChallenge_MatchesRfc7636Vector()
    {
        Assert.Equal(
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            MonitorSecurity.Challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"));

        var verifier = MonitorSecurity.CreateVerifier();
        Assert.True(MonitorSecurity.Matches(verifier, "[A-Za-z0-9_-]{43}"));
    }

    [Fact]
    public void ModelShares_UsesOtherModelLabelNeverUnrecognized()
    {
        var day = new UsageDayDto
        {
            Day = "2026-11-20",
            Tokens = 1000,
            UnknownModelTokens = 250,
            Models =
            [
                new UsageDayModelDto { Model = "gemini-3.1-pro-high", Tokens = 500 },
                new UsageDayModelDto { Model = "claude-opus-4-6-thinking", Tokens = 250 }
            ]
        };

        var shares = UsageFormatting.ComputeModelShares(day);
        Assert.Equal(3, shares.Count);
        Assert.Equal("Gemini 3.1 Pro (High)", shares[0].DisplayName);
        Assert.Equal("Claude Opus 4.6 (Thinking)", shares[1].DisplayName);
        Assert.Equal("其他模型", shares[2].DisplayName);
        Assert.DoesNotContain(shares, s => s.DisplayName.Contains("未识别"));
    }

    [Theory]
    [InlineData("gpt-6.2-astra", "GPT-6.2 Astra")]
    [InlineData("gpt-6.1-sol", "GPT-6.1 Sol")]
    [InlineData("gpt-6-astra", "GPT-6 Astra")]
    [InlineData("gpt-6.2-sol", "GPT-6.2 Sol")]
    [InlineData("gpt-5.3-codex", "GPT-5.3-Codex")]
    [InlineData("gpt-5.3-codex-spark", "GPT-5.3-Codex-Spark")]
    [InlineData("gpt-oss-120b-high", "GPT-OSS 120B (High)")]
    [InlineData("claude-opus-4-7-high", "Claude Opus 4.7 (High)")]
    [InlineData("Fable", "Claude Fable")]
    [InlineData("Sonnet 4.6", "Claude Sonnet 4.6")]
    [InlineData("gemini-3.1-pro-high-agy", "Gemini 3.1 Pro (High)")]
    [InlineData("gpt-6.4-nova", "GPT-6.4 Nova")]
    public void FormatModelName_FormatsFamilyAndFutureSlugsWithoutRawLowercase(string raw, string expected)
    {
        Assert.Equal(expected, UsageFormatting.FormatModelName(raw));
    }

    [Fact]
    public void UnifiedQrPairingDtos_DeserializeSnakeCasePayloads()
    {
        var pollJson = """
        {
          "status": "approved",
          "reader_token": "nrd_ddddddddddddddddddddddddddddddddddddddddddd",
          "reader_expires_at": "2026-12-20T00:00:00Z",
          "reader_mode": "full_app",
          "collector_code": "AABBCCDDEEFF"
        }
        """;
        var poll = JsonSerializer.Deserialize<QrPairingPollDto>(pollJson);
        Assert.NotNull(poll);
        Assert.Equal("approved", poll!.Status);
        Assert.Equal("full_app", poll.ReaderMode);
        Assert.Equal("AABBCCDDEEFF", poll.CollectorCode);
    }

    [Fact]
    public void UsageAlertEvaluator_FiresOncePerWindowAndNotifiesOnReset()
    {
        var now = DateTimeOffset.FromUnixTimeSeconds(1_800_000_000);
        var state = new UsageAlertRecord();
        var settings = new UsageAlertSettings { Enabled = true, ThresholdPercent = 20, NotifyReset = true };
        var summary = new UsageSummaryDto
        {
            Providers =
            [
                new UsageProviderDto
                {
                    Tool = "antigravity",
                    Quotas =
                    [
                        new UsageQuotaDto
                        {
                            Key = "five_hour",
                            BucketId = "gemini",
                            BucketLabel = "Gemini · 5 小时额度",
                            RemainingPercent = 15,
                            WindowMinutes = 300,
                            ResetsAt = 1_800_003_600,
                            Stale = false
                        }
                    ]
                }
            ]
        };

        var first = UsageAlertEvaluator.Evaluate(summary, settings, state, now);
        Assert.Single(first);
        Assert.Contains("15%", first[0].Title);

        // Duplicate poll on same reset window does not re-notify
        Assert.Empty(UsageAlertEvaluator.Evaluate(summary, settings, state, now));

        // Window resets with fresh quota -> fires reset recovery notification
        summary.Providers[0].Quotas![0].RemainingPercent = 100;
        summary.Providers[0].Quotas![0].ResetsAt = 1_800_021_600;
        var afterReset = UsageAlertEvaluator.Evaluate(summary, settings, state, now);
        Assert.Single(afterReset);
        Assert.Contains("已重置", afterReset[0].Title);
    }

    [Fact]
    public void QrDrawing_ProducesValidVectorImage()
    {
        var img = QrDrawing.CreateImage("https://monitor.example.com/#/pairing-confirm/bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb");
        Assert.NotNull(img);
        Assert.Null(QrDrawing.CreateImage(""));
    }

    [Fact]
    public void FamilyFormatting_UsesChineseCompactUnitsAndBeijingCalendar()
    {
        Assert.Equal("9,876", UsageFormatting.CompactTokens(9876));
        Assert.Equal("12.8 万", UsageFormatting.CompactTokens(128_400));
        Assert.Equal("2 亿", UsageFormatting.CompactTokens(200_000_000));

        var friday = new DateOnly(2026, 11, 20);
        var monday = UsageCalendar.MondayOf(friday);
        Assert.Equal(new DateOnly(2026, 11, 16), monday);
        Assert.StartsWith("本周 · 11.16 – 11.22", UsageCalendar.WeekRangeLabel(monday, friday));
    }

    [Fact]
    public void FamilyTheme_MatchesMonitorNordicSlatePalette()
    {
        UiKit.ApplyTheme(false);
        Assert.Equal("#FF466987", UiKit.AccentBrush.Color.ToString());
        Assert.Equal("#FF96664F", UiKit.ClaudeInkBrush.Color.ToString());
        Assert.NotNull(UiKit.GlassChromeCapsuleBrush);
        Assert.NotNull(UiKit.GlassChromeCapsuleRimBrush);

        UiKit.ApplyTheme(true);
        Assert.Equal("#FFAFC8DF", UiKit.AccentBrush.Color.ToString());
        Assert.NotNull(UiKit.LiveCyanBrush);
        Assert.NotNull(UiKit.GateAmberBrush);
        Assert.NotNull(UiKit.CodexInkBrush);
        Assert.NotNull(UiKit.AgyInkBrush);
        Assert.Equal("LIVE", UiKit.StatusCallsignPrefix("running"));
        Assert.Equal("GATE", UiKit.StatusCallsignPrefix("waiting", "approval"));
        Assert.Equal("ASK", UiKit.StatusCallsignPrefix("waiting", "question"));
        Assert.Equal("DONE", UiKit.StatusCallsignPrefix("completed"));
        Assert.NotNull(UiKit.GlassChromeCapsuleBrush);
        Assert.NotNull(UiKit.GlassChromeCapsuleRimBrush);
        UiKit.ApplyTheme(false);
    }

    [Fact]
    public void TaskMatches_SupportsMultiKeywordSearchAcrossTitleProjectDeviceAndBrand()
    {
        var task = new MonitorTask
        {
            Id = "codex:1",
            Title = "重构双端扫码配对协议",
            Tool = "codex",
            Status = "running",
            DeviceName = "主力工作站",
            Project = @"C:\Projects\agent-monitor"
        };

        Assert.True(task.Matches(ToolFilter.All, TaskScope.Active, fresh: true, query: "扫码 工作站"));
        Assert.True(task.Matches(ToolFilter.All, TaskScope.Active, fresh: true, query: "codex agent-monitor"));
        Assert.False(task.Matches(ToolFilter.All, TaskScope.Active, fresh: true, query: "扫码 不存在的词"));
    }

    [Fact]
    public void SafeFileName_NeutralizesWindowsReservedDeviceNamesAndPathSeparators()
    {
        Assert.Equal("_CON.txt", MonitorSecurity.SafeFileName("CON.txt"));
        Assert.Equal("_NUL", MonitorSecurity.SafeFileName("NUL"));
        Assert.Equal("_LPT1.log", MonitorSecurity.SafeFileName("LPT1.log"));
        Assert.Equal("report_2026_final_.md", MonitorSecurity.SafeFileName("report/2026:final?.md"));
        Assert.Equal("附件", MonitorSecurity.SafeFileName("...   "));
    }

    [Fact]
    public void WallpaperService_ValidatesBingImageUrlsAndRejectsUntrustedHosts()
    {
        Assert.Equal(
            "https://www.bing.com/th?id=OHR.NordicFjord_ZH-CN1234567890_1920x1080.jpg",
            WallpaperService.NormalizeBingImageUrl("/th?id=OHR.NordicFjord_ZH-CN1234567890_1920x1080.jpg&rf=LaDigue_1920x1080.jpg&pid=hp"));

        Assert.Throws<InvalidOperationException>(() =>
            WallpaperService.NormalizeBingImageUrl("https://evil.example.com/th?id=OHR.Test_1920x1080.jpg"));
        Assert.Throws<InvalidOperationException>(() =>
            WallpaperService.NormalizeBingImageUrl("http://www.bing.com/th?id=OHR.Test_1920x1080.jpg"));

        Assert.Equal("https://www.bing.com/", WallpaperService.SafeBingLink("https://evil.example.com/phish"));
    }

    [Fact]
    public void CompactSizePresets_ReturnDistinctDimensions()
    {
        Assert.Equal((368, 240), new LocalUiSettings { CompactSizePreset = "nano" }.GetCompactDimensions());
        Assert.Equal((384, 356), new LocalUiSettings { CompactSizePreset = "small" }.GetCompactDimensions());
        Assert.Equal((420, 484), new LocalUiSettings { CompactSizePreset = "medium" }.GetCompactDimensions());
        Assert.Equal((648, 436), new LocalUiSettings { CompactSizePreset = "large" }.GetCompactDimensions());
    }

    [Fact]
    public void ResponsiveLayoutPolicy_AdaptsCompactAndMainLayoutsAcrossWindowSizes()
    {
        var microTiny = ResponsiveLayoutPolicy.PlanCompact(308, 185);
        Assert.Equal(CompactLayoutKind.MicroCapsule, microTiny.Kind);
        Assert.Equal(1, microTiny.Columns);
        Assert.Equal(1, microTiny.TasksPerPage);
        Assert.Equal(1, microTiny.QuotasPerPage);

        var micro = ResponsiveLayoutPolicy.PlanCompact(368, 240);
        Assert.Equal(CompactLayoutKind.MicroCapsule, micro.Kind);
        Assert.Equal(1, micro.Columns);
        Assert.Equal(2, micro.TasksPerPage);
        Assert.Equal(2, micro.QuotasPerPage);

        var ribbon = ResponsiveLayoutPolicy.PlanCompact(520, 224);
        Assert.Equal(CompactLayoutKind.WideRibbon, ribbon.Kind);
        Assert.Equal(2, ribbon.Columns);
        Assert.True(ribbon.TasksPerPage >= 2);

        var tile = ResponsiveLayoutPolicy.PlanCompact(384, 356);
        Assert.Equal(CompactLayoutKind.CompactTile, tile.Kind);
        Assert.Equal(1, tile.Columns);
        Assert.False(tile.ShowVisualToolTiles);

        var standard = ResponsiveLayoutPolicy.PlanCompact(420, 484);
        Assert.Equal(CompactLayoutKind.StandardStack, standard.Kind);
        Assert.Equal(1, standard.Columns);
        Assert.True(standard.ShowVisualToolTiles);
        Assert.True(standard.ShowTaskPreview);

        var bento = ResponsiveLayoutPolicy.PlanCompact(648, 436);
        Assert.Equal(CompactLayoutKind.WideBento, bento.Kind);
        Assert.Equal(2, bento.Columns);
        Assert.True(bento.TasksPerPage >= 4);
        Assert.True(bento.QuotasPerPage >= 4);

        var narrowMain = ResponsiveLayoutPolicy.PlanMainShell(800);
        Assert.True(narrowMain.CollapseSidebar);
        Assert.Equal(72.0, narrowMain.SidebarWidth);
        Assert.Equal(284.0, narrowMain.TaskListWidth);
        Assert.False(narrowMain.AccountTwoColumnBento);
        Assert.False(narrowMain.TaskDetailInspector);

        var ultraNarrowMain = ResponsiveLayoutPolicy.PlanMainShell(680);
        Assert.True(ultraNarrowMain.CollapseSidebar);
        Assert.Equal(1, ultraNarrowMain.UsageColumns);
        Assert.False(ultraNarrowMain.TaskDetailInspector);

        var midMain = ResponsiveLayoutPolicy.PlanMainShell(1020);
        Assert.Equal(2, midMain.UsageColumns);

        var defaultMain = ResponsiveLayoutPolicy.PlanMainShell(1180);
        Assert.False(defaultMain.CollapseSidebar);
        Assert.Equal(208.0, defaultMain.SidebarWidth);
        Assert.Equal(3, defaultMain.UsageColumns);
        Assert.Equal(2, defaultMain.DevicesColumns);
        Assert.False(defaultMain.TaskDetailInspector);
        Assert.True(ResponsiveLayoutPolicy.PlanMainShell(1240).TaskDetailInspector);

        var wideMain = ResponsiveLayoutPolicy.PlanMainShell(1440);
        Assert.False(wideMain.CollapseSidebar);
        Assert.Equal(3, wideMain.UsageColumns);
        Assert.Equal(2, wideMain.DevicesColumns);
        Assert.True(wideMain.AccountTwoColumnBento);
        Assert.True(wideMain.TaskDetailInspector);
    }

    [Fact]
    public void PendingInteractionKind_SurfacesQuestionAndApprovalAcrossRunningOrIdleTasks()
    {
        var json = """
        {
          "id": "dev:claude:q1",
          "title": "确认数据库迁移方案",
          "tool": "claude",
          "status": "running",
          "pending_interaction_kind": "question",
          "archived": false,
          "stale": false
        }
        """;
        var questionTask = JsonSerializer.Deserialize<MonitorTask>(json)!;
        Assert.Equal("question", questionTask.EffectivePendingKind);
        Assert.Equal("waiting", questionTask.EffectiveStatus);
        Assert.Equal("等待回答", questionTask.StatusTitle);
        Assert.True(questionTask.Matches(ToolFilter.All, TaskScope.Active, fresh: true));

        var approvalTask = new MonitorTask { Status = "idle", PendingInteractionKind = "approval", Tool = "codex" };
        Assert.Equal("approval", approvalTask.EffectivePendingKind);
        Assert.Equal("waiting", approvalTask.EffectiveStatus);
        Assert.Equal("等待批准", approvalTask.StatusTitle);
        Assert.True(approvalTask.Matches(ToolFilter.All, TaskScope.Active, fresh: true));

        var legacyWaiting = new MonitorTask { Status = "waiting", Tool = "codex" };
        Assert.Equal("", legacyWaiting.EffectivePendingKind);
        Assert.Equal("waiting", legacyWaiting.EffectiveStatus);
        Assert.Equal("待处理", legacyWaiting.StatusTitle);
    }

    [Fact]
    public void SessionControlPolicy_ValidatesOptionChoicesAndCustomTextExclusivity()
    {
        var req = new SessionPendingRequestDto
        {
            Id = "req-1",
            Kind = "question",
            Questions =
            [
                new SessionQuestionDto
                {
                    Id = "q1",
                    Text = "选择部署环境",
                    Multiple = false,
                    AllowsText = true,
                    Options =
                    [
                        new SessionChoiceDto { Id = "staging", Label = "预发布环境" },
                        new SessionChoiceDto { Id = "prod", Label = "生产环境" }
                    ]
                },
                new SessionQuestionDto
                {
                    Id = "q2",
                    Text = "选择通知渠道",
                    Multiple = true,
                    AllowsText = false,
                    Options =
                    [
                        new SessionChoiceDto { Id = "slack", Label = "Slack" },
                        new SessionChoiceDto { Id = "email", Label = "Email" }
                    ]
                }
            ]
        };

        // Valid: single option for q1 + multi options for q2
        Assert.True(SessionControlPolicy.ValidAnswers(req,
        [
            new SessionAnswerPayloadDto { QuestionId = "q1", Choices = ["staging"], Text = null },
            new SessionAnswerPayloadDto { QuestionId = "q2", Choices = ["slack", "email"], Text = null }
        ]));

        // Valid: custom text for q1 (allows_text=true, choices empty) + single option for q2
        Assert.True(SessionControlPolicy.ValidAnswers(req,
        [
            new SessionAnswerPayloadDto { QuestionId = "q1", Choices = [], Text = "canary-eu" },
            new SessionAnswerPayloadDto { QuestionId = "q2", Choices = ["slack"], Text = null }
        ]));

        // Invalid: both choice and custom text on q1
        Assert.False(SessionControlPolicy.ValidAnswers(req,
        [
            new SessionAnswerPayloadDto { QuestionId = "q1", Choices = ["staging"], Text = "canary-eu" },
            new SessionAnswerPayloadDto { QuestionId = "q2", Choices = ["slack"], Text = null }
        ]));

        // Invalid: multiple choices on single-select q1
        Assert.False(SessionControlPolicy.ValidAnswers(req,
        [
            new SessionAnswerPayloadDto { QuestionId = "q1", Choices = ["staging", "prod"], Text = null },
            new SessionAnswerPayloadDto { QuestionId = "q2", Choices = ["slack"], Text = null }
        ]));

        // Invalid: custom text on q2 where allows_text=false
        Assert.False(SessionControlPolicy.ValidAnswers(req,
        [
            new SessionAnswerPayloadDto { QuestionId = "q1", Choices = ["staging"], Text = null },
            new SessionAnswerPayloadDto { QuestionId = "q2", Choices = [], Text = "webhook" }
        ]));
    }

    [Fact]
    public void WallpaperSteplessSettings_SupportPresetsClampingAndCustomSliderValues()
    {
        var ui = new LocalUiSettings();
        Assert.Equal("balanced", ui.MatchingWallpaperPreset());
        Assert.Equal(0.48, ui.GetEffectiveWallpaperOpacity(), 3);
        Assert.Equal(10.0, ui.GetEffectiveWallpaperBlur(), 3);

        ui.ApplyWallpaperPreset("vivid");
        Assert.Equal("vivid", ui.MatchingWallpaperPreset());
        Assert.Equal(0.88, ui.GetEffectiveWallpaperOpacity(), 3);
        Assert.Equal(0.0, ui.GetEffectiveWallpaperBlur(), 3);

        ui.WallpaperOpacity = 0.61;
        ui.WallpaperBlur = 14.5;
        Assert.Equal("custom", ui.MatchingWallpaperPreset());

        ui.WallpaperOpacity = 5.0;
        ui.WallpaperBlur = -8.0;
        Assert.Equal(0.95, ui.GetEffectiveWallpaperOpacity(), 3);
        Assert.Equal(0.0, ui.GetEffectiveWallpaperBlur(), 3);

        var lowOpacityVeil = UiKit.ComputeWallpaperVeilAlpha(0.10, dark: false);
        var midOpacityVeil = UiKit.ComputeWallpaperVeilAlpha(0.50, dark: false);
        var highOpacityVeil = UiKit.ComputeWallpaperVeilAlpha(0.90, dark: false);
        Assert.True(lowOpacityVeil > midOpacityVeil);
        Assert.True(midOpacityVeil > highOpacityVeil);
    }

    [Fact]
    public void WorkbenchVisibilityPolicy_FindsCrossFilterPendingTasksAndExplainsHiddenFilters()
    {
        var devices = new List<Computer>
        {
            new() { Id = "pc-1", Name = "Main PC", Online = true },
            new() { Id = "pc-2", Name = "Mac Studio", Online = true },
            new() { Id = "pc-offline", Name = "Offline Laptop", Online = false }
        };
        var tasks = new List<MonitorTask>
        {
            new() { Id = "codex-done", Title = "Codex Done", Tool = "codex", Status = "completed", DeviceId = "pc-1" },
            new() { Id = "claude-q", Title = "Claude Question", Tool = "claude", Status = "completed", PendingInteractionKind = "question", DeviceId = "pc-2" },
            new() { Id = "ag-a", Title = "AGY Approval", Tool = "antigravity", Status = "waiting", PendingInteractionKind = "approval", DeviceId = "pc-2" },
            new() { Id = "offline-q", Title = "Offline Question", Tool = "claude", Status = "waiting", PendingInteractionKind = "question", DeviceId = "pc-offline" }
        };

        var pending = WorkbenchVisibilityPolicy.PendingTasks(tasks, devices, fresh: true);
        Assert.Equal(2, pending.Count);
        Assert.Equal("claude-q", pending[0].Id);
        Assert.Equal("ag-a", pending[1].Id);

        // Single-computer hidden filter message
        var onePc = new List<Computer> { new() { Id = "pc-1", Name = "Main PC", Online = true } };
        var sixClaude = Enumerable.Range(1, 6)
            .Select(i => new MonitorTask { Id = $"c{i}", Title = $"Task {i}", Tool = "claude", Status = "completed", DeviceId = "pc-1" })
            .ToList();
        var hiddenSingle = WorkbenchVisibilityPolicy.HiddenFilterSummary(
            sixClaude, onePc, ToolFilter.Codex, TaskScope.Active, "", fresh: true, visibleCount: 0);
        Assert.True(hiddenSingle.ShowResetAction);
        Assert.Equal(6, hiddenSingle.HiddenCount);
        Assert.Equal("这台电脑有 6 条任务，当前筛选隐藏了 6 条", hiddenSingle.Message);

        // Multi-computer hidden filter message
        sixClaude[5].DeviceId = "pc-2";
        var hiddenMulti = WorkbenchVisibilityPolicy.HiddenFilterSummary(
            sixClaude, devices, ToolFilter.Codex, TaskScope.All, "", fresh: true, visibleCount: 0);
        Assert.Equal("已连接电脑共有 6 条任务，当前筛选隐藏了 6 条", hiddenMulti.Message);
    }

    [Fact]
    public void ReceiptsAndContinuationLabels_ReflectDeliveryAdoptionDesktopHandlingAndAppliedSettings()
    {
        var req = new SessionPendingRequestDto { Id = "r1", State = "submitted", Delivered = false };
        Assert.Equal("已发送 → 等待电脑接收", SessionControlPolicy.ReceiptTrail(req, sendingNow: false, hasLocalRecord: false));

        req = JsonSerializer.Deserialize<SessionPendingRequestDto>(
            """{"id":"r1","state":"submitted","delivered":true,"decision_kind":"deny","submitted_at":1000.1}""")!;
        Assert.Equal(1000.1, req.SubmittedAt);
        Assert.Equal("已发送 → 等待电脑接收", SessionControlPolicy.ReceiptTrail(req, sendingNow: false, hasLocalRecord: false));

        req = JsonSerializer.Deserialize<SessionPendingRequestDto>(
            """{"id":"r1","state":"forwarded","outcome":"rejected","decision_kind":"deny","delivered_at":1000.2,"resolved_at":1000.3}""")!;
        Assert.Equal(1000.2, req.DeliveredAt);
        Assert.Equal(1000.3, req.ResolvedAt);
        Assert.Equal("已交给电脑，等待任务结果", SessionControlPolicy.StateLabel(req.State, req.Outcome));
        Assert.Equal("已发送 → 电脑已收到", SessionControlPolicy.ReceiptTrail(req, sendingNow: false, hasLocalRecord: false));

        req.State = "acknowledged";
        req.Outcome = "adopted";
        Assert.Equal("已发送 → 电脑已收到 → 已采用", SessionControlPolicy.ReceiptTrail(req, sendingNow: false, hasLocalRecord: false));

        req.Outcome = "rejected";
        Assert.Equal("已发送 → 电脑已收到 → 已拒绝", SessionControlPolicy.ReceiptTrail(req, sendingNow: false, hasLocalRecord: false));

        req.State = "cancelled";
        Assert.Equal("已发送 → 电脑已收到 → 已拒绝", SessionControlPolicy.ReceiptTrail(req, sendingNow: false, hasLocalRecord: false));
        req.Outcome = "handled_on_desktop";
        Assert.Equal("已在电脑端处理", SessionControlPolicy.ReceiptTrail(req, sendingNow: false, hasLocalRecord: false));

        var applied = new AppliedSettingsDto
        {
            Model = "gpt-5.4",
            Effort = "high",
            ServiceTier = "priority",
            CollaborationMode = "plan"
        };
        Assert.Equal(
            "本轮实际使用：GPT-5.4 · 思考强度 高 · 快速模式 · 计划模式",
            SessionControlPolicy.FormatSettingsReceipt(applied, null));

        var task = new MonitorTask { Id = "t1", Tool = "codex", Status = "running", ContinuationState = "computer_in_use" };
        Assert.Equal("电脑正在使用", MonitorTask.ContinuationTitleFor(task.EffectiveContinuation(fresh: true, deviceOnline: true)));
        task.ContinuationState = "continuable";
        Assert.Equal("可在手机继续", MonitorTask.ContinuationTitleFor(task.EffectiveContinuation(fresh: true, deviceOnline: true)));
        task.ContinuationState = "view_only";
        Assert.Equal("仅可查看", MonitorTask.ContinuationTitleFor(task.EffectiveContinuation(fresh: true, deviceOnline: true)));
    }

    [Fact]
    public void SyncDiagnostics_FormatsLegsAndDetectsSlowLeg()
    {
        var t0 = DateTimeOffset.Parse("2026-11-22T15:00:01.100Z");
        var t1 = DateTimeOffset.Parse("2026-11-22T15:00:01.350Z");
        var t2 = DateTimeOffset.Parse("2026-11-22T15:00:05.600Z");
        var sample = new SyncDiagnosticsSample
        {
            FirstScreenMs = 4250,
            LastRefreshMs = 4250,
            ComputerCompletedAt = t0,
            ServerReceivedAt = t1,
            ClientDisplayedAt = t2
        };
        Assert.Equal("250 ms", WorkbenchVisibilityPolicy.FormatLeg(sample.ComputerCompletedAt, sample.ServerReceivedAt));
        Assert.Equal("4.25 秒 (4250 ms)", WorkbenchVisibilityPolicy.FormatLeg(sample.ServerReceivedAt, sample.ClientDisplayedAt));
        Assert.Contains("服务收到 → 本机显示", WorkbenchVisibilityPolicy.Diagnosis(sample));
    }

    [Fact]
    public void AmbientStage_DoesNotInflateHeightWhenWallpaperIsTallUnderSizeToContent()
    {
        Exception? failure = null;
        var thread = new Thread(() =>
        {
            try
            {
                var tallWallpaper = new System.Windows.Media.Imaging.WriteableBitmap(
                    1080, 2400, 96, 96, System.Windows.Media.PixelFormats.Bgra32, null);
                tallWallpaper.Freeze();

                UiKit.ApplyTheme(false, backgroundMode: "custom", wallpaperStyle: "balanced", wallpaper: tallWallpaper);
                var foreground = new System.Windows.Controls.Border { Width = 448, Height = 360 };
                var stage = UiKit.AmbientStage(foreground, compact: true);
                stage.Measure(new System.Windows.Size(448, double.PositiveInfinity));

                Assert.Equal(360.0, stage.DesiredSize.Height, 1);
                UiKit.ApplyTheme(false);
            }
            catch (Exception ex)
            {
                failure = ex;
            }
        });
        thread.SetApartmentState(ApartmentState.STA);
        thread.Start();
        thread.Join();

        if (failure is not null)
            throw new AggregateException(failure);
    }

    [Fact]
    public void PartitionBalanced_EliminatesSparseOrphansAndNeverExceedsMaxPageHeight()
    {
        // Standard compact quota pods [Codex 102, Claude 62, Antigravity 154, 7-Day Trend 95] in 354px body:
        // Greedy would pack [102, 62, 154] = 331px and leave [95] alone on page 2; PartitionBalanced splits 2 + 2!
        var quotaPods = new List<(string Name, double H)>
        {
            ("codex", 102.0),
            ("claude", 62.0),
            ("antigravity", 154.0),
            ("trend", 95.0)
        };
        var quotaPages = ResponsiveLayoutPolicy.PartitionBalanced(quotaPods, x => x.H, maxPageHeight: 354.0, itemGap: 6.5);
        Assert.Equal(2, quotaPages.Count);
        Assert.Equal(2, quotaPages[0].Count);
        Assert.Equal(2, quotaPages[1].Count);
        Assert.True(quotaPages.All(p => p.Sum(x => x.H) + (p.Count - 1) * 6.5 <= 354.0));

        // Small compact 7 active tasks (50px each, gap 5.5px) in 202px body:
        // 4 tasks = 216.5px > 202px (would clip!), and greedy 3-page split would be 3 + 3 + 1;
        // PartitionBalanced splits cleanly into 3 + 2 + 2 with zero clipping!
        var sevenTasks = Enumerable.Range(1, 7).Select(i => (Id: i, H: 50.0)).ToList();
        var smallTaskPages = ResponsiveLayoutPolicy.PartitionBalanced(sevenTasks, x => x.H, maxPageHeight: 202.0, itemGap: 5.5);
        Assert.Equal([3, 2, 2], smallTaskPages.Select(p => p.Count).ToArray());
        Assert.True(smallTaskPages.All(p => p.Sum(x => x.H) + (p.Count - 1) * 5.5 <= 202.0));

        // When 230px is available, 7 tasks split front-loaded into 4 + 3 (never 3 + 4 or 5 + 2 overflow)
        var medTaskPages = ResponsiveLayoutPolicy.PartitionBalanced(sevenTasks, x => x.H, maxPageHeight: 230.0, itemGap: 5.5);
        Assert.Equal([4, 3], medTaskPages.Select(p => p.Count).ToArray());
        Assert.True(medTaskPages.All(p => p.Sum(x => x.H) + (p.Count - 1) * 5.5 <= 230.0));
    }

    [Fact]
    public void UnifiedCurvatureTokens_MatchWindowsWindowCornerFamily()
    {
        Assert.Equal(8.5, UiKit.CardRadius, 2);
        Assert.Equal(7.0, UiKit.PodRadius, 2);
        Assert.Equal(6.5, UiKit.ControlRadius, 2);
    }

    [Fact]
    public void ComputeQuotaPace_ComputesIdealTickReserveAndExhaustionWarning()
    {
        var now = DateTimeOffset.FromUnixTimeSeconds(1_770_000_000);

        // 5-hour window (300 min), 3 hours left (60% time remaining), 80% quota remaining -> +20% ahead
        var ahead = UsageFormatting.ComputeQuotaPace(new UsageQuotaDto
        {
            Key = "five_hour",
            RemainingPercent = 80.0,
            WindowMinutes = 300,
            ResetsAt = now.AddMinutes(180).ToUnixTimeSeconds()
        }, now);
        Assert.NotNull(ahead);
        Assert.Equal(60.0, ahead!.IdealRemainingPercent, 1);
        Assert.Equal("ahead", ahead.State);
        Assert.False(ahead.IsWarning);
        Assert.Equal("富余 +20%", ahead.Label);

        // 5-hour window (300 min), 4 hours left (80% time remaining, 1h elapsed), 40% quota remaining (60% burned in 1h -> ~40 min left!)
        var behind = UsageFormatting.ComputeQuotaPace(new UsageQuotaDto
        {
            Key = "five_hour",
            RemainingPercent = 40.0,
            WindowMinutes = 300,
            ResetsAt = now.AddMinutes(240).ToUnixTimeSeconds()
        }, now);
        Assert.NotNull(behind);
        Assert.Equal(80.0, behind!.IdealRemainingPercent, 1);
        Assert.Equal("behind", behind.State);
        Assert.True(behind.IsWarning);
        Assert.Equal("超速 · 约 40 分钟耗尽", behind.Label);

        // Stale or missing window returns null
        Assert.Null(UsageFormatting.ComputeQuotaPace(new UsageQuotaDto
        {
            Key = "five_hour",
            RemainingPercent = 50.0,
            WindowMinutes = 300,
            ResetsAt = now.AddMinutes(150).ToUnixTimeSeconds(),
            Stale = true
        }, now));
    }

    [Fact]
    public void DevPreviewPolicy_ValidatesHostsUrlsProjectsAndLocalOrRemotePorts()
    {
        Assert.Equal("devbox.example-tailnet.ts.net", DevPreviewPolicy.ValidNetworkHost("DevBox.Example-Tailnet.ts.net"));
        Assert.Equal("100.88.12.34", DevPreviewPolicy.ValidNetworkHost("100.88.12.34"));
        Assert.Equal("192.168.1.25", DevPreviewPolicy.ValidNetworkHost("192.168.1.25"));
        Assert.Null(DevPreviewPolicy.ValidNetworkHost("8.8.8.8"));
        Assert.Null(DevPreviewPolicy.ValidNetworkHost("127.0.0.1"));
        Assert.Null(DevPreviewPolicy.ValidNetworkHost("evil.com"));

        Assert.True(DevPreviewPolicy.ValidPreviewUrl("http://127.0.0.1:5173/", allowLoopback: true));
        Assert.False(DevPreviewPolicy.ValidPreviewUrl("http://127.0.0.1:5173/", allowLoopback: false));
        Assert.True(DevPreviewPolicy.ValidPreviewUrl("http://100.90.1.2:3000/", allowLoopback: false));
        Assert.False(DevPreviewPolicy.ValidPreviewUrl("https://evil.com:3000/", allowLoopback: true));
        Assert.False(DevPreviewPolicy.ValidPreviewUrl("http://100.90.1.2:80/", allowLoopback: true));

        var projA = "0123456789abcdef01234567";
        var remoteMac = new Computer
        {
            Id = "11111111-2222-3333-4444-555555555555",
            Name = "Studio Mac",
            Online = true,
            Local = false,
            SupportedTools = ["claude", "codex"],
            Projects =
            [
                new ProjectSummaryDto { Id = projA, Name = "web-app", Tools = ["codex"] },
                new ProjectSummaryDto { Id = "not-valid-hex", Name = "bad" }
            ],
            PreviewHosts = ["100.101.2.3", "8.8.8.8"],
            DevPorts =
            [
                new DevPortDto { Port = 5173, BindScope = "network", Process = "node", ProjectId = projA },
                new DevPortDto { Port = 3000, BindScope = "loopback", Process = "bun", ProjectId = "" }
            ]
        };

        Assert.Equal(["codex", "claude"], DevPreviewPolicy.SupportedToolsFor(remoteMac));
        Assert.Single(DevPreviewPolicy.VerifiedProjectsFor(remoteMac));

        var taskA = new MonitorTask { Id = "t1", DeviceId = remoteMac.Id, ProjectId = projA };
        var matchedItems = DevPreviewPolicy.ItemsFor(taskA, remoteMac, fresh: true);
        Assert.Single(matchedItems);
        Assert.True(matchedItems[0].MatchedProject);
        Assert.Equal("http://100.101.2.3:5173/", matchedItems[0].OpenUrl);

        var allDeviceItems = DevPreviewPolicy.ItemsFor(null, remoteMac, fresh: true);
        Assert.Equal(2, allDeviceItems.Count);
        Assert.Null(allDeviceItems[1].OpenUrl);
        Assert.Contains("0.0.0.0:3000", allDeviceItems[1].LoopbackFixPrompt);
    }

    [Fact]
    public void NotificationBanner_InfersCorrectBrandIconForQuotaAndSystemAlerts()
    {
        Assert.Equal("codex", NotificationBanner.InferToolBrandKey("Codex 额度剩余 15%"));
        Assert.Equal("claude", NotificationBanner.InferToolBrandKey("Claude Code 额度已重置"));
        Assert.Equal("antigravity", NotificationBanner.InferToolBrandKey("Antigravity 额度剩余 10%"));
        Assert.Equal("app", NotificationBanner.InferToolBrandKey("Monitor 额度提醒测试"));
        Assert.Equal("app", NotificationBanner.InferToolBrandKey(null));
    }

    [Fact]
    public void QuickReplySuggestions_And_DiffAndImageModels_RoundTripCleanly()
    {
        var errChips = QuickReplySuggestionPolicy.SuggestionsFor("error", hasError: true, diffFiles: 0, planMode: false, loopbackPort: 5173, loopbackPrompt: "bind 0.0.0.0");
        Assert.Equal(3, errChips.Count);
        Assert.Contains(":5173", errChips[0].Label);
        Assert.Contains("定位报错", errChips[1].Label);

        var diffChips = QuickReplySuggestionPolicy.SuggestionsFor("completed", hasError: false, diffFiles: 3, planMode: false);
        Assert.Equal(3, diffChips.Count);
        Assert.Contains("运行测试验证改动", diffChips[0].Label);

        var planChips = QuickReplySuggestionPolicy.SuggestionsFor("completed", hasError: false, diffFiles: 0, planMode: true);
        Assert.Equal(2, planChips.Count);
        Assert.Contains("按此方案执行", planChips[0].Label);

        const string sampleResultJson = """
            {
              "available": true,
              "text": "Done.",
              "diff": {
                "source": "working_tree",
                "total_files": 1,
                "additions": 4,
                "deletions": 1,
                "truncated": false,
                "files": [
                  {
                    "path": "src/app.py",
                    "status": "M",
                    "additions": 4,
                    "deletions": 1,
                    "binary": false,
                    "truncated": false,
                    "hunks": [
                      {
                        "header": "@@ -10,3 +10,6 @@",
                        "lines": [
                          { "kind": "add", "new_line": 11, "text": "return True" }
                        ]
                      }
                    ]
                  }
                ]
              }
            }
            """;
        var parsed = System.Text.Json.JsonSerializer.Deserialize<TaskResultDto>(sampleResultJson);
        Assert.NotNull(parsed?.Diff);
        Assert.Equal("working_tree", parsed!.Diff!.Source);
        Assert.Equal(4, parsed.Diff.Additions);
        Assert.Single(parsed.Diff.Files!);
        Assert.Equal("src/app.py", parsed.Diff.Files![0].Path);
        Assert.Equal("return True", parsed.Diff.Files[0].Hunks![0].Lines![0].Text);

        var startPayload = new TaskStartPayloadDto
        {
            DeviceId = "11111111-2222-3333-4444-555555555555",
            ProjectId = "0123456789abcdef01234567",
            Tool = "codex",
            RequestId = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee",
            Text = "",
            Images = [new ImageAttachmentDto { Mime = "image/jpeg", Data = "ABCD", Label = "ui-only" }]
        };
        var wire = System.Text.Json.JsonSerializer.Serialize(startPayload);
        Assert.Contains("\"images\"", wire);
        Assert.DoesNotContain("ui-only", wire);
    }

    [Fact]
    public void AntigravityQuotaHorizon_Filters5hVsWeeklyAndDetectsWeeklyCapped5h()
    {
        var now = DateTimeOffset.FromUnixTimeSeconds(1_795_800_000);
        var quotas = new List<UsageQuotaDto>
        {
            new() { BucketLabel = "Claude / GPT-OSS", WindowMinutes = 10080, UsedPercent = 100, RemainingPercent = 0, ResetsAt = now.AddDays(4).ToUnixTimeSeconds() },
            new() { BucketLabel = "Gemini", WindowMinutes = 300, UsedPercent = 4, RemainingPercent = 96, ResetsAt = now.AddHours(4).ToUnixTimeSeconds() },
            new() { BucketLabel = "Gemini", WindowMinutes = 10080, UsedPercent = 12, RemainingPercent = 88, ResetsAt = now.AddDays(5).ToUnixTimeSeconds() },
            new() { BucketLabel = "Claude / GPT-OSS", WindowMinutes = 300, UsedPercent = 100, RemainingPercent = 0, ResetsAt = now.AddDays(4).ToUnixTimeSeconds() }
        };

        var ordered = UsageFormatting.OrderAntigravityQuotas(quotas);
        Assert.True(UsageFormatting.HasDualQuotaHorizons(ordered));

        var fiveHour = UsageFormatting.FilterQuotasByHorizon(ordered, "5h");
        Assert.Equal(2, fiveHour.Count);
        Assert.Equal("Gemini", fiveHour[0].BucketLabel);
        Assert.Equal("Claude / GPT-OSS", fiveHour[1].BucketLabel);

        var weekly = UsageFormatting.FilterQuotasByHorizon(ordered, "weekly");
        Assert.Equal(2, weekly.Count);
        Assert.All(weekly, q => Assert.Equal(10080, q.WindowMinutes));

        var cappedPace = UsageFormatting.ComputeQuotaPace(fiveHour[1], now);
        Assert.NotNull(cappedPace);
        Assert.Equal("受周额度限制", cappedPace!.Label);
        Assert.True(cappedPace.IdealRemainingPercent < 0);
    }

    [Fact]
    public void CompactQuickActionPolicy_EnablesInlineApprovalAndSingleSelectQuestionChips()
    {
        var task = new MonitorTask
        {
            Id = "pc-1:codex:s1",
            Tool = "codex",
            Status = "waiting",
            PendingInteractionKind = "approval",
            Archived = false,
            Stale = false
        };
        var approvalReq = new SessionPendingRequestDto
        {
            Id = "req-approve-1",
            Revision = "rev-1",
            Kind = "approval",
            State = "pending",
            Title = "执行测试套件",
            Operation = "dotnet test\n  --configuration Release   --nologo"
        };

        Assert.True(CompactQuickActionPolicy.CanInlineApprove(task, approvalReq, fresh: true));
        Assert.False(CompactQuickActionPolicy.CanInlineApprove(task, approvalReq, fresh: false));
        Assert.Equal("dotnet test --configuration Release --nologo", CompactQuickActionPolicy.SummarizeOperation(approvalReq.Operation));

        var singleQ = new SessionPendingRequestDto
        {
            Id = "req-q-1",
            Revision = "rev-2",
            Kind = "question",
            State = "pending",
            Questions =
            [
                new SessionQuestionDto
                {
                    Id = "q1",
                    Text = "选择构建目标",
                    Multiple = false,
                    Options =
                    [
                        new SessionChoiceDto { Id = "win", Label = "Windows" },
                        new SessionChoiceDto { Id = "mac", Label = "macOS" }
                    ]
                }
            ]
        };
        var chips = CompactQuickActionPolicy.BuildInlineQuestionChips(singleQ, maxChips: 3);
        Assert.Equal(2, chips.Count);
        Assert.Equal("Windows", chips[0].Label);
        Assert.Equal("mac", chips[1].OptionId);

        // Multi-select questions fall back to the compact quick popover rather than single-tap inline submission
        singleQ.Questions[0].Multiple = true;
        Assert.Empty(CompactQuickActionPolicy.BuildInlineQuestionChips(singleQ, maxChips: 3));
    }

    [Fact]
    public void UsageAdvisorPolicy_RecommendsHealthiestToolAndHonorsHandoffExclusion()
    {
        var now = DateTimeOffset.FromUnixTimeSeconds(1_796_000_000);
        var usage = new UsageSummaryDto
        {
            Providers =
            [
                new UsageProviderDto
                {
                    Tool = "claude",
                    Quotas =
                    [
                        new UsageQuotaDto
                        {
                            Key = "five_hour",
                            Label = "5 小时",
                            SourceDeviceId = "dev-1",
                            RemainingPercent = 8,
                            UsedPercent = 92,
                            WindowMinutes = 300,
                            ResetsAt = now.AddHours(2).ToUnixTimeSeconds()
                        }
                    ]
                },
                new UsageProviderDto
                {
                    Tool = "codex",
                    Quotas =
                    [
                        new UsageQuotaDto
                        {
                            Key = "five_hour",
                            Label = "5 小时",
                            SourceDeviceId = "dev-1",
                            RemainingPercent = 86,
                            UsedPercent = 14,
                            WindowMinutes = 300,
                            ResetsAt = now.AddHours(3).ToUnixTimeSeconds()
                        }
                    ]
                },
                new UsageProviderDto
                {
                    Tool = "antigravity",
                    Quotas =
                    [
                        new UsageQuotaDto
                        {
                            Key = "five_hour",
                            Label = "5 小时",
                            SourceDeviceId = "dev-1",
                            RemainingPercent = 72,
                            UsedPercent = 28,
                            WindowMinutes = 300,
                            ResetsAt = now.AddHours(3).ToUnixTimeSeconds()
                        }
                    ]
                }
            ]
        };

        var advice = UsageAdvisorPolicy.Evaluate(usage, "dev-1", ["claude", "codex", "antigravity"], now: now);
        Assert.Equal("codex", advice.RecommendedTool);
        Assert.Contains("Codex", advice.AdvisorSummary);

        var handoffFromCodex = UsageAdvisorPolicy.Evaluate(usage, "dev-1", ["claude", "codex", "antigravity"], excludeTool: "codex", now: now);
        Assert.Equal("antigravity", handoffFromCodex.RecommendedTool);
    }

    [Fact]
    public void ProjectGroupPolicy_GroupsTasksByProjectPrioritizesWaitingAndMatchesDevPorts()
    {
        var projWeb = "0123456789abcdef01234567";
        var projApi = "abcdef0123456789abcdef01";
        var dev = new Computer
        {
            Id = "11111111-2222-3333-4444-555555555555",
            Name = "Workstation",
            Online = true,
            Local = true,
            Projects =
            [
                new ProjectSummaryDto { Id = projWeb, Name = "frontend-web", Tools = ["codex", "claude"] },
                new ProjectSummaryDto { Id = projApi, Name = "core-api", Tools = ["codex"] }
            ],
            DevPorts =
            [
                new DevPortDto { Port = 5173, BindScope = "network", Process = "vite", ProjectId = projWeb }
            ]
        };
        var tasks = new List<MonitorTask>
        {
            new() { Id = "t-api", Title = "API Refactor", Tool = "codex", Status = "running", DeviceId = dev.Id, ProjectId = projApi, Project = "/srv/core-api", UpdatedAt = "2026-11-30T10:00:00Z" },
            new() { Id = "t-web-1", Title = "UI Polish", Tool = "claude", Status = "running", PendingInteractionKind = "approval", DeviceId = dev.Id, ProjectId = projWeb, Project = "/srv/frontend-web", UpdatedAt = "2026-11-30T09:50:00Z" },
            new() { Id = "t-web-2", Title = "Unit Tests", Tool = "codex", Status = "completed", DeviceId = dev.Id, ProjectId = projWeb, Project = "/srv/frontend-web", UpdatedAt = "2026-11-30T09:40:00Z" }
        };

        var groups = ProjectGroupPolicy.BuildGroups(tasks, [dev], fresh: true);
        Assert.Equal(2, groups.Count);
        Assert.Equal("frontend-web", groups[0].ProjectName);
        Assert.Equal(1, groups[0].WaitingCount);
        Assert.Equal(2, groups[0].Tasks.Count);
        Assert.Single(groups[0].PreviewItems);
        Assert.Equal(5173, groups[0].PreviewItems[0].Port);
        Assert.Equal("core-api", groups[1].ProjectName);
    }

    [Fact]
    public void RelayQueueHandoffWorkspaceActionsAndProjectAttribution_DeserializeCleanly()
    {
        var staged = new PersistedPendingReply { Id = "r1", TaskId = "t1", State = "staged" };
        Assert.False(staged.Unresolved);
        Assert.Equal("已排入接力队列 → 等待当前轮完成", SessionControlPolicy.ReplyReceiptTrail(false, "staged", false));

        var replyJson = """
        {
          "available": false,
          "can_stage": true,
          "reason": "会话正在运行",
          "staged_queue": [{"id":"11111111-2222-3333-4444-555555555555","preview":"补跑回归测试","has_images":false}]
        }
        """;
        var replyDto = JsonSerializer.Deserialize<ReplyStateDto>(replyJson)!;
        Assert.True(replyDto.CanStage);
        Assert.Single(replyDto.StagedQueue!);
        Assert.Equal("补跑回归测试", replyDto.StagedQueue![0].Preview);

        var usageJson = """
        {
          "day": "2026-12-01",
          "loading": false,
          "history_included": true,
          "providers": [],
          "project_attribution": {
            "window_days": 7,
            "attributed_week_tokens": 180000,
            "projects": [
              {
                "project": "agent-monitor",
                "week_tokens": 180000,
                "today_tokens": 45000,
                "share_percent": 100.0,
                "task_count": 4,
                "by_tool": [{"tool":"codex","week_tokens":120000,"today_tokens":30000},{"tool":"claude","week_tokens":60000,"today_tokens":15000}]
              }
            ]
          }
        }
        """;
        var usageDto = JsonSerializer.Deserialize<UsageSummaryDto>(usageJson)!;
        Assert.NotNull(usageDto.ProjectAttribution);
        Assert.Single(usageDto.ProjectAttribution!.Projects!);
        Assert.Equal("agent-monitor", usageDto.ProjectAttribution.Projects![0].Project);
        Assert.Equal(2, usageDto.ProjectAttribution.Projects[0].ByTool!.Count);
    }

    [Fact]
    public void TokenAnalytics_And_LiveSessionStreamModels_FormatAndDeserializeCleanly()
    {
        Assert.Equal("—", UsageFormatting.Usd(null));
        Assert.Equal("$0.00", UsageFormatting.Usd(0.001));
        Assert.Equal("$4.25", UsageFormatting.Usd(4.253));
        Assert.Equal("$128.50", UsageFormatting.Usd(128.5));
        Assert.Equal("$2,450", UsageFormatting.Usd(2450.2));

        // Claude reports uncached input separately from cached_input and cache_write
        Assert.Equal(80.0, UsageFormatting.TaskCacheHitPercent("claude", 100, 800, 100));
        // Codex / Antigravity report input inclusive of cached_input
        Assert.Equal(75.0, UsageFormatting.TaskCacheHitPercent("codex", 1000, 750, 0));
        Assert.Null(UsageFormatting.TaskCacheHitPercent("codex", 0, 0, 0));

        const string analyticsUsageJson = """
        {
          "day": "2026-12-10",
          "loading": false,
          "history_included": true,
          "providers": [],
          "token_analytics": {
            "window_days": 7,
            "today": {
              "total_tokens": 1500000,
              "total_input_tokens": 1350000,
              "cached_input_tokens": 1200000,
              "output_tokens": 150000,
              "cache_hit_percent": 88.9,
              "estimated_usd": 4.80,
              "uncached_usd": 19.20,
              "cache_saved_usd": 14.40
            },
            "week": {
              "total_tokens": 12500000,
              "total_input_tokens": 11000000,
              "cached_input_tokens": 9900000,
              "output_tokens": 1500000,
              "cache_hit_percent": 90.0,
              "estimated_usd": 42.60,
              "uncached_usd": 168.00,
              "cache_saved_usd": 125.40
            },
            "by_tool": [
              {
                "tool": "claude",
                "week": { "total_tokens": 8000000, "estimated_usd": 31.20, "cache_hit_percent": 91.5 }
              }
            ]
          }
        }
        """;
        var parsedUsage = JsonSerializer.Deserialize<UsageSummaryDto>(analyticsUsageJson)!;
        Assert.NotNull(parsedUsage.TokenAnalytics);
        Assert.Equal(42.60, parsedUsage.TokenAnalytics!.Week!.EstimatedUsd, 2);
        Assert.Equal(168.00, parsedUsage.TokenAnalytics.Week.UncachedUsd, 2);
        Assert.Equal(90.0, parsedUsage.TokenAnalytics.Week.CacheHitPercent);
        Assert.Single(parsedUsage.TokenAnalytics.ByTool!);

        const string streamJson = """
        {
          "available": true,
          "supported": true,
          "stream_id": "0123456789abcdef0123456789abcdef",
          "model": "claude-opus-4-6",
          "live_activity": "正在运行单元测试",
          "items": [
            { "id": "u1", "seq": 1, "kind": "user_turn", "text": "重构电脑端 UI", "image_count": 1 },
            { "id": "c1", "seq": 2, "kind": "command_run", "command": "dotnet test", "status": "completed", "preview_output": "Passed!", "total_lines": 12, "has_full": true },
            { "id": "a1", "seq": 3, "kind": "assistant_text", "phase": "final", "text": "已完成重构并通过测试。" }
          ]
        }
        """;
        var parsedStream = JsonSerializer.Deserialize<TaskStreamResponseDto>(streamJson)!;
        Assert.True(parsedStream.Available);
        Assert.Equal("claude-opus-4-6", parsedStream.Model);
        Assert.Equal(3, parsedStream.Items!.Count);
        Assert.Equal("command_run", parsedStream.Items[1].Kind);
        Assert.True(parsedStream.Items[1].HasFull);
    }

    [Fact]
    public void AppI18n_TranslatesAllFiveLanguagesAndNumericUnitsCleanly()
    {
        try
        {
            AppI18n.SetPreference("en");
            Assert.Equal("en", AppI18n.CurrentLanguage);
            Assert.Equal("Workbench", AppI18n.Tr("工作台"));
            Assert.Equal("Delete Account & Data", AppI18n.Tr("注销并删除账号"));
            Assert.Equal("Privacy Policy", AppI18n.Tr("隐私政策"));
            Assert.Equal("125K", AppI18n.Tr("12.5 万"));
            Assert.Equal("1.5B", AppI18n.Tr("15 亿"));

            AppI18n.SetPreference("zh-TW");
            Assert.Equal("zh-TW", AppI18n.CurrentLanguage);
            Assert.Equal("註銷並刪除帳號", AppI18n.Tr("注销并删除账号"));
            Assert.Equal("隱私權政策", AppI18n.Tr("隐私政策"));
            Assert.Contains("12.5 萬", AppI18n.Tr("12.5 万"));

            AppI18n.SetPreference("ja");
            Assert.Equal("ja", AppI18n.CurrentLanguage);
            Assert.Equal("ワークベンチ", AppI18n.Tr("工作台"));
            Assert.Equal("プライバシーポリシー", AppI18n.Tr("隐私政策"));
            Assert.Equal("12.5万", AppI18n.Tr("12.5 万"));

            AppI18n.SetPreference("ko");
            Assert.Equal("ko", AppI18n.CurrentLanguage);
            Assert.Equal("워크벤치", AppI18n.Tr("工作台"));
            Assert.Equal("개인정보처리방침", AppI18n.Tr("隐私政策"));
            Assert.Equal("12.5만", AppI18n.Tr("12.5 万"));

            var ui = new LocalUiSettings { Language = "ko" };
            var roundTripped = JsonSerializer.Deserialize<LocalUiSettings>(JsonSerializer.Serialize(ui))!;
            Assert.Equal("ko", roundTripped.Language);
        }
        finally
        {
            AppI18n.SetPreference("zh-CN");
        }
    }

    [Fact]
    public void FeedbackChannel_BuildsAnonymousIssueLinksAndLocalizedGuideCopy()
    {
        var diag = FeedbackChannel.Diagnostics("v1.9.0", "Microsoft Windows 10.0.26100\n", "X64", "en", connected: false);
        Assert.Contains("Monitor v1.9.0 (windows)", diag);
        Assert.Contains("Connected: no", diag);
        Assert.DoesNotContain("http", diag);
        var bug = FeedbackChannel.IssueUrl("bug", diag);
        Assert.StartsWith(FeedbackChannel.Repository + "/issues/new?labels=bug&title=", bug);
        Assert.DoesNotContain(" ", bug);
        Assert.Contains("labels=enhancement", FeedbackChannel.IssueUrl("feature", diag));
        Assert.True(FeedbackChannel.EmailAvailable || FeedbackChannel.MailtoUrl(diag).Length == 0);
        Assert.EndsWith("/releases/latest", FeedbackChannel.Releases);
        Assert.Equal(6, Onboarding.PageCount);
        Assert.False(new LocalUiSettings().OnboardingDone);

        AppI18n.SetPreference("en");
        try
        {
            Assert.Equal("Trends", AppI18n.Tr("每日趋势"));
            Assert.Equal("Tokens", AppI18n.Tr("Token 统计"));
            Assert.Equal("Welcome to Monitor", AppI18n.Tr("欢迎使用 Monitor"));
            Assert.Equal("Help & Feedback", AppI18n.Tr("帮助与反馈"));
        }
        finally
        {
            AppI18n.SetPreference("zh-CN");
        }
    }

    [Fact]
    public void SetupWindowMorphAndInlineOnboarding_CenterSymmetricallyAndStepThroughAllPages()
    {
        Assert.Equal(0.0, DwmInterop.EvaluateMorphEase(0.0), 5);
        Assert.Equal(1.0, DwmInterop.EvaluateMorphEase(1.0), 5);
        Assert.True(DwmInterop.EvaluateMorphEase(0.35) > 0.80); // responsive ease-out launch
        Assert.True(DwmInterop.EvaluateMorphEase(0.75) > DwmInterop.EvaluateMorphEase(0.50));

        // Centered small window (660x536 centered on 1920x1040 work area -> start left=630, top=252)
        // Expanding to 1180x768 must preserve exact center (960, 520) -> left=370, top=136
        var start = new DwmInterop.RECT { Left = 630, Top = 252, Right = 630 + 660, Bottom = 252 + 536 };
        var expanded = DwmInterop.ComputeCenteredTargetRectPx(start, 1180, 768, 0, 0, 1920, 1040);
        Assert.Equal(1180, expanded.Width);
        Assert.Equal(768, expanded.Height);
        Assert.Equal(370, expanded.Left);
        Assert.Equal(136, expanded.Top);

        // Edge clamping on secondary negative-coordinate monitor (-1920..0) when small window is near top-left corner
        var cornerStart = new DwmInterop.RECT { Left = -1900, Top = 10, Right = -1900 + 660, Bottom = 10 + 536 };
        var clamped = DwmInterop.ComputeCenteredTargetRectPx(cornerStart, 1180, 768, -1920, 0, 1920, 1040);
        Assert.True(clamped.Left >= -1908);
        Assert.True(clamped.Top >= 12);
        Assert.Equal(1180, clamped.Width);
        Assert.Equal(768, clamped.Height);

        Exception? failure = null;
        var thread = new Thread(() =>
        {
            try
            {
                UiKit.ApplyTheme(false);
                var visited = new List<int>();
                var completed = false;
                var inline = Onboarding.CreateInline(
                    initialPage: 0,
                    onPageChanged: idx => visited.Add(idx),
                    onCompleted: () => completed = true);

                Assert.Equal(0, inline.CurrentPage);
                for (var i = 1; i < Onboarding.PageCount; i++)
                {
                    inline.StepForward();
                    Assert.Equal(i, inline.CurrentPage);
                    Assert.False(completed);
                }
                inline.StepBackward();
                Assert.Equal(Onboarding.PageCount - 2, inline.CurrentPage);
                inline.StepForward();
                inline.StepForward(); // finishing last page triggers onCompleted
                Assert.True(completed);
                Assert.Contains(0, visited);
                Assert.Contains(Onboarding.PageCount - 1, visited);
            }
            catch (Exception ex)
            {
                failure = ex;
            }
        });
        thread.SetApartmentState(ApartmentState.STA);
        thread.Start();
        thread.Join();

        if (failure is not null)
            throw new AggregateException(failure);
    }

    [Fact]
    public async Task SecurityHardening_ValidatesFileNamesEnvFailClosedApprovalIntegrityAndBoundedSse()
    {
        // 1. SafeFileName strips RLO / Unicode format controls and blocks trailing-space reserved device stems
        var rloName = MonitorSecurity.SafeFileName("report\u202Etxt.exe");
        Assert.Equal("report_txt.exe", rloName);
        Assert.DoesNotContain("\u202E", rloName, StringComparison.Ordinal);
        Assert.Equal("_CON .txt", MonitorSecurity.SafeFileName("CON .txt"));
        Assert.Equal("_NUL..log", MonitorSecurity.SafeFileName("NUL..log"));
        Assert.Equal("_LPT1", MonitorSecurity.SafeFileName("LPT1"));

        // 2. ServerOrigin.Current fails closed when MONITOR_SERVER_URL is explicitly defined as empty/whitespace
        var prevEnv = Environment.GetEnvironmentVariable("MONITOR_SERVER_URL");
        try
        {
            Environment.SetEnvironmentVariable("MONITOR_SERVER_URL", "   ");
            Assert.True(ServerOrigin.IsEnvironmentControlled);
            Assert.Null(ServerOrigin.Current);
        }
        finally
        {
            Environment.SetEnvironmentVariable("MONITOR_SERVER_URL", prevEnv);
        }

        // 3. Approval integrity: Bidi spoofing & expiry rejected; decision switching updates DecisionId; truncated allow requires popover
        var now = DateTimeOffset.FromUnixTimeSeconds(1_800_000_000);
        var cleanReq = new SessionPendingRequestDto
        {
            Id = "req-sec-1",
            Revision = "rev-1",
            Kind = "approval",
            State = "pending",
            Title = "运行构建检查",
            Operation = "dotnet test --nologo",
            ExpiresAt = now.AddMinutes(5).ToUnixTimeSeconds()
        };
        Assert.True(SessionControlPolicy.IsRequestActionable(cleanReq, new SessionCapabilitiesDto { Approvals = true }, now));
        Assert.False(SessionControlPolicy.IsRequestActionable(cleanReq, new SessionCapabilitiesDto { Approvals = false }, now));
        Assert.False(SessionControlPolicy.IsRequestActionable(cleanReq, new SessionCapabilitiesDto { Approvals = true }, now.AddMinutes(6)));

        var bidiReq = new SessionPendingRequestDto
        {
            Id = "req-bidi",
            Revision = "rev-1",
            Kind = "approval",
            State = "pending",
            Title = "检视文件",
            Operation = "cat safe\u202Etxt.sh"
        };
        Assert.False(SessionControlPolicy.IsRequestActionable(bidiReq, null, now));

        Assert.False(CompactQuickActionPolicy.RequiresPopoverForAllow(cleanReq, isNano: false));
        Assert.True(CompactQuickActionPolicy.RequiresPopoverForAllow(cleanReq, isNano: true));
        var longReq = new SessionPendingRequestDto
        {
            Id = "req-long",
            Revision = "rev-1",
            Kind = "approval",
            State = "pending",
            Operation = new string('a', 90)
        };
        Assert.True(CompactQuickActionPolicy.RequiresPopoverForAllow(longReq, isNano: false));

        var decisions = new Dictionary<string, StoredDecisionEntry>(StringComparer.Ordinal);
        var firstAllow = SessionControlPolicy.ResolveDecisionPayload(decisions, "task-1", cleanReq, "allow_once", null);
        Assert.NotNull(firstAllow.Payload);
        Assert.True(firstAllow.UpdatedVault);

        var retrySameAllow = SessionControlPolicy.ResolveDecisionPayload(decisions, "task-1", cleanReq, "allow_once", null);
        Assert.Equal(firstAllow.Payload!.DecisionId, retrySameAllow.Payload!.DecisionId);
        Assert.False(retrySameAllow.UpdatedVault);

        var switchedToDeny = SessionControlPolicy.ResolveDecisionPayload(decisions, "task-1", cleanReq, "deny", null);
        Assert.Equal("deny", switchedToDeny.Payload!.Decision);
        Assert.NotEqual(firstAllow.Payload.DecisionId, switchedToDeny.Payload.DecisionId);
        Assert.True(switchedToDeny.UpdatedVault);

        // 4. Bounded UTF-8 SSE line reader handles multibyte UTF-8 and rejects oversized single lines
        var validSseBytes = System.Text.Encoding.UTF8.GetBytes("event: sync\r\ndata: {\"状态\":\"正常\"}\n\n");
        using var sseStream = new MemoryStream(validSseBytes);
        using var lineBuf = new MemoryStream();
        Assert.Equal("event: sync", await MonitorApi.ReadBoundedSseLineAsync(sseStream, lineBuf, 128, CancellationToken.None));
        Assert.Equal("data: {\"状态\":\"正常\"}", await MonitorApi.ReadBoundedSseLineAsync(sseStream, lineBuf, 128, CancellationToken.None));
        Assert.Equal("", await MonitorApi.ReadBoundedSseLineAsync(sseStream, lineBuf, 128, CancellationToken.None));
        Assert.Null(await MonitorApi.ReadBoundedSseLineAsync(sseStream, lineBuf, 128, CancellationToken.None));

        using var oversizedStream = new MemoryStream(System.Text.Encoding.ASCII.GetBytes(new string('x', 96)));
        await Assert.ThrowsAsync<MonitorApiException>(() =>
            MonitorApi.ReadBoundedSseLineAsync(oversizedStream, lineBuf, maxBytes: 64, CancellationToken.None));
    }
}