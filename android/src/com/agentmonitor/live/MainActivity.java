package com.agentmonitor.live;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.os.SystemClock;
import android.text.InputType;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.net.URLDecoder;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

/** Native views and HTTPS requests; the external browser is only an account authorization surface. */
public final class MainActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newFixedThreadPool(2);
    // Visible task reads do not queue behind account requests or local image work.
    private final ExecutorService workbenchReader = Executors.newSingleThreadExecutor();
    private final Set<String> mutations = new HashSet<>();
    private final NativeWorkbenchPolicy.RevisionGate dataRevision = new NativeWorkbenchPolicy.RevisionGate();
    private final Map<String, Parcelable> listPositions = new HashMap<>();
    private final Map<String, Integer> scrollPositions = new HashMap<>();
    private int workbenchHeaderScroll;
    private NativeUi ui;
    private NativeSystemBars systemBars;
    private NativeBingWallpaper bingWallpaper;
    private static NativeBingWallpaper.Result cachedBingResult;
    private NativeBingWallpaper.Result wallpaperResult;
    private NativeAppearancePage appearancePage;
    private final LiveActivitySettings liveSettings = new LiveActivitySettings(this, view -> { if (ui != null) ui.applyFont(view); });
    private LinearLayout root, pageHeader, titleBar, titleHeading, titleActions, headerMeta, pageColumn;
    private FrameLayout stage, body;
    private NativeGlassNavigation bottomBar;
    private View scrollToTopFab;
    private TextView demoChip;
    private long lastTopTapElapsed;
    private float lastTopTapX, lastTopTapY;
    private View fixedBottomAction;
    private int listBaseBottomPadding;
    private int statusInsetTop, navInsetBottom;
    private boolean imeVisible;
    private boolean overlayHeader;
    private boolean integratedHeader;
    private Drawable compactHeaderSurface;
    private boolean opaqueCompactHeader;
    private float compactTitleAlpha;
    private float expandedTitleAlpha;
    private float bodyTopMaskStrength;
    private int bodyTopMaskClearance;
    private int cachedMaskClearance = -1;
    private final Paint bodyTopMaskPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int expandedRootOpening;
    private long workspaceEnteredElapsed;
    private String renderedPage = "", currentSettingsSheet = "", pendingSettingsSheet = "";
    private Dialog settingsSheetDialog;
    private View pageRule;
    private TextView title, connection, trackingButton, trackingNote, archiveButton, emptyLabel, deviceStatus, profileSaveButton, avatarPickButton;
    private LinearLayout trackingChip;
    private TextView trackingChipText;
    private NativeUi.Icon trackingChipIcon;
    private TextView loginStatus, loginNote, loginButton, loginCheckButton;
    private LinearLayout emptyStateContainer, syncDiagnosticsBody;
    private TextView emptyShowAllButton, taskPendingEntry;
    private LivePresentationSheet taskPendingSheet;
    private LivePresentationSheet devPreviewSheet;
    private LivePresentationSheet taskMoreSheet;
    private NativeNewTaskSheet newTaskSheet;
    private LinearLayout taskPreviewSection, devicePreviewSection, taskInfoBody;
    private TextView deviceNewTaskButton, taskInfoSummary;
    private NativeUi.Icon taskInfoChevron;
    private boolean taskInfoExpanded;
    private String taskPreviewSignature = "", devicePreviewSignature = "";
    private boolean focusPendingOnOpen;
    private TrackingService.ApprovalReview notificationReview;
    private NativeSyncDiagnostics.Sample syncDiagnosticsSample = NativeSyncDiagnostics.empty();
    private long firstWorkbenchStartedElapsed;
    private TextView taskSearchSummary;
    private TextView expandedRootTitle, taskSearchAffordanceLabel;
    private View taskSearchAffordance, heroSearchButton;
    private LinearLayout taskHeroCard, expandedRootActions;
    private String taskHeroStyleKey = "";
    private TextView[] taskSourcePills;
    private TextView taskHeadingTitle;
    private LinearLayout taskHeadingTool;
    private EditText taskSearchInput;
    private View taskSearchClear, taskSearchToggle;
    private LinearLayout taskSearchPanel;
    private android.animation.ValueAnimator taskSearchAnimation;
    private boolean taskSearchExpanded;
    private NativeSearchPresentationPolicy.FocusRestore pendingTaskSearchFocus;
    private LinearLayout accountCard;
    private TextView accountName, accountSubtitle, accountRetry;
    private TextView accountDevicesValue, accountSyncValue, accountSessionsValue;
    private ImageView accountAvatar;
    private View accountChevron;
    private boolean accountFailed;
    private ListView list;
    private ScrollView scroll;
    private NativePages.TaskAdapter taskAdapter;
    private NativePages.ProjectGroupAdapter projectAdapter;
    private NativePages.DeviceAdapter deviceAdapter;
    private static final String[] TASK_SOURCES = NativeScreenPolicy.toolFilters();
    private static final String[] TASK_SCOPES = {"active", "all", "archived"};
    private static final String[] TASK_SCOPE_LABELS = {"进行中", "全部任务", "已归档"};
    private TextView taskScopeFilter, taskSourceFilter, taskViewModePill;
    private String viewMode = "sessions";
    private NativeEventStream eventStream;
    private boolean sseRefreshQueued;
    private int[] taskSourceCounts;
    private LivePresentationSheet taskFilterSheet;
    private NativePages.TaskDetail taskDetail;
    private NativeTaskResults taskResults;
    private NativeSessionStreamView taskStreamView;
    private NativeWorkspaceActionsCard workspaceActionsCard;
    private FrameLayout claudeTaskViewport;
    private ScrollView claudeChangesScroll, claudeFilesScroll;
    private NativeDiffCard claudeSessionDiffCard;
    private View claudeChangesEmpty;
    private TextView[] claudeTopTabPills;
    private String claudeTaskTab = "stream";
    private int claudeSessionDiffFiles = 0;
    private LivePresentationSheet streamDepthSheet;
    private NativeUsagePage nativeUsage;
    private Bundle usagePageState;
    private NativeUsagePage.TaskCard taskUsage;
    private JSONObject usageSummary;
    private boolean usageBusy, usageFailed;
    private long nextUsage;
    private long usageRequestRevision, usageAcceptedRevision, usageAlertRevision;
    private Bundle taskResultsState;
    private Intent pendingDocumentResult;
    private int pendingDocumentCode;
    private boolean hasPendingDocumentResult;
    private JSONObject snapshot, account;
    private boolean visible, snapshotBusy, accountBusy, failed, logoutBusy, filterInitialized, profileDraft, lastStale = true, filterBusy, filterDirty, avatarBusy;
    private long sessionEpoch, pageEpoch, lastSuccess, nextSnapshot, actionRevision, apiCooldownUntil, filterRetryAt, avatarGeneration;
    private String loadedToken = "", invalidToken = "", page = "tasks", selectedId = "", tool = "all", scope = "active";
    private String taskQuery = "";
    private String draftName = "", draftAvatar = "", pickerToken = "", pickerPage = "", pairingCode = "", pairingExpires = "", taskReturnDevice = "", pendingAvatarUri = "";
    private long pickerEpoch;
    private EditText nameInput;
    private ImageView avatarView;
    private Switch outputSwitch;
    private boolean updatingSwitch;
    private Dialog durationDialog;
    private Dialog onboardingDialog;
    private boolean onboardingChecked;
    private LivePresentationSheet serverSettingsDialog;
    private NativeHelpDialog helpDialog;
    private String helpPage = "";
    private String notificationTask, notificationToken, notificationPage;
    private long notificationRevision;
    private int notificationDuration = TrackingPolicy.DEFAULT_DURATION_MINUTES;
    private android.window.OnBackInvokedCallback backCallback;
    private interface Reply { void done(JSONObject value, long requestedPage); }

    private final Runnable refreshWorkspace = this::fetchSnapshot;
    private LinearLayout pairingCodeArea;

    private final Runnable heartbeat = new Runnable() { @Override public void run() {
        if (!visible || isDestroyed()) return;
        NativeConnection.tick(MainActivity.this);
        String error = NativeConnection.consumeError(); if (!error.isEmpty()) notice(error);
        reconcileConnection(); updateLogin();
        if (!loadedToken.isEmpty() && page.equals("usage") && SystemClock.elapsedRealtime() >= nextUsage) fetchUsage();
        if (nativeUsage != null) nativeUsage.tick();
        updatePairingCodeExpiry();
        if (filterDirty && !filterBusy && SystemClock.elapsedRealtime() >= filterRetryAt) flushFilter();
        boolean nowStale = stale(); if (lastStale != nowStale) { lastStale = nowStale; updateWorkspace(); }
        updateConnection(); updateTracking();
        if (taskResults != null) taskResults.tick();
        if (taskStreamView != null) taskStreamView.tick();
        handler.postDelayed(this, 1000);
    }};
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved); ui = new NativeUi(this);
        taskResultsState = saved == null ? null : saved.getBundle("task_results");
        tool = NativeScreenPolicy.tool(getSharedPreferences("native_ui", MODE_PRIVATE).getString("tool", "all"));
        scope = NativeScreenPolicy.scope(getSharedPreferences("native_ui", MODE_PRIVATE).getString("scope", "active"));
        viewMode = "projects".equals(getSharedPreferences("native_ui", MODE_PRIVATE).getString("view_mode", "sessions")) ? "projects" : "sessions";
        filterInitialized = getSharedPreferences("native_ui", MODE_PRIVATE).contains("tool");
        if (saved != null) {
            page = safePage(saved.getString("page", "tasks")); selectedId = saved.getString("id", "");
            tool = NativeScreenPolicy.tool(saved.getString("tool", tool)); scope = NativeScreenPolicy.scope(saved.getString("scope", scope));
            profileDraft = saved.getBoolean("profile_draft"); draftName = saved.getString("draft_name", ""); draftAvatar = saved.getString("draft_avatar", "");
            pageEpoch = saved.getLong("page_epoch", 0); taskReturnDevice = saved.getString("task_return_device", ""); pendingAvatarUri = saved.getString("avatar_uri", "");
            Parcelable position = saved.getParcelable("list_position"); if (position != null) listPositions.put(pageKey(), position);
            scrollPositions.put(pageKey(), saved.getInt("scroll_y", 0));
            workbenchHeaderScroll = saved.getInt("workbench_header_scroll", 0);
            taskInfoExpanded = saved.getBoolean("task_info_expanded", false);
            claudeTaskTab = saved.getString("claude_task_tab", "stream");
        }
        root = ui.column();
        if (ui.usesWallpaper && cachedBingResult != null && cachedBingResult.bitmap != null && !cachedBingResult.bitmap.isRecycled()) {
            wallpaperResult = cachedBingResult;
            ui.setWallpaperBitmap(cachedBingResult.bitmap);
            root.setBackground(new NativeAppBackground(ui.bg, ui.dark, cachedBingResult.bitmap));
        } else {
            root.setBackground(ui.background());
        }
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(ui.bg));
        systemBars = NativeSystemBars.attach(getWindow(), root, ui.bg, ui.bg).setImmersive(true);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            systemBars.onInsets(insets);
            int leftInset, rightInset, imeBottom;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                imeVisible = insets.isVisible(WindowInsets.Type.ime());
                imeBottom = insets.getInsets(WindowInsets.Type.ime()).bottom;
                statusInsetTop = bars.top;
                navInsetBottom = Math.max(bars.bottom, insets.getInsets(WindowInsets.Type.mandatorySystemGestures()).bottom);
                leftInset = bars.left;
                rightInset = bars.right;
            } else {
                statusInsetTop = insets.getSystemWindowInsetTop();
                imeBottom = insets.getSystemWindowInsetBottom();
                imeVisible = imeBottom > ui.dp(160);
                navInsetBottom = imeVisible ? insets.getStableInsetBottom() : imeBottom;
                leftInset = insets.getSystemWindowInsetLeft();
                rightInset = insets.getSystemWindowInsetRight();
            }
            view.setPadding(leftInset, 0, rightInset, imeVisible ? imeBottom : 0);
            if (pageHeader != null) {
                pageHeader.setPadding(0, statusInsetTop, 0, ui.dp(10));
            }
            syncDemoChip();
            expandedRootOpening = -1;
            updateNavigationInsets();
            if (stage != null) stage.requestLayout();
            return insets;
        });
        pageHeader = ui.column();
        pageHeader.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        titleBar = ui.row(); pageHeader.addView(titleBar, wrap());
        headerMeta = ui.column(); pageHeader.addView(headerMeta, wrap());
        pageRule = new View(this);
        pageRule.setBackgroundColor(Color.TRANSPARENT);
        pageRule.setVisibility(View.GONE);
        pageRule.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams ruleParams = new LinearLayout.LayoutParams(-1, 0);
        pageHeader.addView(pageRule, ruleParams);
        stage = new FrameLayout(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                // Give the scroll viewport its starting clearance in the same measure pass.
                measureChildWithMargins(pageHeader, widthSpec, 0, heightSpec, 0);
                int height = Math.max(0, pageHeader.getMeasuredHeight() - ui.dp(8));
                bodyTopMaskClearance = height;
                // Every scrolling page starts below its measured header and can move behind its tint.
                // A collapsing root owns its opening in the content and only reserves a pinned panel.
                boolean scrollsBehindHeader = scroll != null || list != null;
                ((FrameLayout.LayoutParams) body.getLayoutParams()).topMargin = scrollsBehindHeader ? 0 : height;
                boolean pinned = integratedHeader && headerNeedsClearance();
                updateContentPadding(scrollsBehindHeader && (!integratedHeader || pinned) ? height : 0);
                updateExpandedRootSpacing(pinned);
                syncBodyTopMask(!loadedToken.isEmpty() && scrollsBehindHeader ? (integratedHeader && !pinned ? bodyTopMaskStrength : 1f) : 0f);
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        root.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));
        bodyTopMaskPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
        body = new FrameLayout(this) {
            @Override protected void dispatchDraw(Canvas canvas) {
                super.dispatchDraw(canvas);
                if (bodyTopMaskStrength > 0.005f && bodyTopMaskClearance > 0 && getWidth() > 0) {
                    int maskEnd = bodyTopMaskClearance + ui.dp(14);
                    if (cachedMaskClearance != bodyTopMaskClearance) {
                        cachedMaskClearance = bodyTopMaskClearance;
                        float plateau = Math.max(0.1f, (bodyTopMaskClearance - ui.dp(6)) / (float) maskEnd);
                        float mid = Math.min(0.92f, plateau + (1f - plateau) * 0.5f);
                        bodyTopMaskPaint.setShader(new LinearGradient(
                                0, 0, 0, maskEnd,
                                new int[]{0xFF000000, 0xFF000000, 0x80000000, 0x00000000},
                                new float[]{0f, plateau, mid, 1f},
                                Shader.TileMode.CLAMP));
                    }
                    bodyTopMaskPaint.setAlpha(Math.round(bodyTopMaskStrength * 255f));
                    canvas.drawRect(0, 0, getWidth(), maskEnd, bodyTopMaskPaint);
                }
            }
        };
        stage.addView(body, new FrameLayout.LayoutParams(-1, -1));
        stage.addView(pageHeader, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        attachDoubleTapToTop(pageHeader);
        attachDoubleTapToTop(titleBar);
        bottomBar = new NativeGlassNavigation(ui, body, root, NativeNavigationPolicy.tabForPage(page, taskReturnDevice), key -> { if (!page.equals(key)) navigate(key, ""); });
        FrameLayout.LayoutParams navigation = new FrameLayout.LayoutParams(ui.dp(320), ui.dp(72), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        navigation.bottomMargin = ui.dp(10); stage.addView(bottomBar, navigation);
        scrollToTopFab = buildScrollToTopFab();
        FrameLayout.LayoutParams fabLp = new FrameLayout.LayoutParams(ui.dp(40), ui.dp(40), Gravity.BOTTOM | Gravity.END);
        fabLp.setMarginEnd(ui.dp(18));
        fabLp.bottomMargin = ui.dp(96);
        stage.addView(scrollToTopFab, fabLp);
        demoChip = buildDemoChip();
        FrameLayout.LayoutParams demoLp = new FrameLayout.LayoutParams(-2, ui.dp(28), Gravity.TOP | Gravity.END);
        demoLp.setMarginEnd(ui.dp(18));
        demoLp.topMargin = ui.dp(34);
        stage.addView(demoChip, demoLp);
        stage.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> { if (right - left != oldRight - oldLeft) updateNavigationInsets(); });
        setContentView(root); root.requestApplyInsets();
        if (Build.VERSION.SDK_INT >= 33) { backCallback = this::back; getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback); }
        JSONObject store = SessionStore.read(this); loadedToken = resolveLoadedToken(store);
        loadSavedSyncDiagnostics();
        if (saved != null) {
            taskQuery = NativeTaskSearchPolicy.restoreQuery(saved.getString("task_query", ""),
                    saved.getString("state_fingerprint", ""), tokenFingerprint(loadedToken));
            taskSearchExpanded = NativeSearchPresentationPolicy.restoreExpanded(saved.getBoolean("task_search_expanded"),
                    taskQuery, saved.getString("state_fingerprint", ""), tokenFingerprint(loadedToken));
            pendingTaskSearchFocus = NativeSearchPresentationPolicy.restoreFocus(saved.getString("page", "tasks"),
                    saved.getBoolean("task_search_expanded"), saved.getBoolean("task_search_focused"),
                    saved.getString("state_fingerprint", ""), tokenFingerprint(loadedToken), pageEpoch,
                    saved.getInt("task_search_selection_start", -1), saved.getInt("task_search_selection_end", -1));
            if (!loadedToken.isEmpty() && tokenFingerprint(loadedToken).equals(saved.getString("state_fingerprint", ""))) usagePageState = saved.getBundle("usage_page_state");
            pendingSettingsSheet = NativeNavigationPolicy.restorableSettingsSheet(page, saved.getString("settings_sheet", ""),
                    saved.getString("state_fingerprint", ""), tokenFingerprint(loadedToken));
        }
        UsageAlerts.sync(this);
        if (saved != null && !tokenFingerprint(loadedToken).equals(saved.getString("state_fingerprint", ""))) { profileDraft = false; draftName = ""; draftAvatar = ""; pendingAvatarUri = ""; pairingCode = ""; pairingExpires = ""; taskReturnDevice = ""; selectedId = ""; page = "tasks"; listPositions.clear(); scrollPositions.clear(); workbenchHeaderScroll = 0; }
        if (saved != null && !loadedToken.isEmpty() && tokenFingerprint(loadedToken).equals(saved.getString("picker_fingerprint", ""))) { pickerToken = loadedToken; pickerPage = saved.getString("picker_page", ""); pickerEpoch = saved.getLong("picker_epoch", -1); }
        openNotification(getIntent()); handleReturn(getIntent()); showPage(false); resumePendingPairing();
    }
    private static String safePage(String value) { return NativeNavigationPolicy.safePage(value); }
    private String pageKey() { return page + ":" + selectedId; }
    private boolean workspacePage() { return NativeWorkbenchPolicy.pageRead(page) == NativeWorkbenchPolicy.PageRead.WORKBENCH; }
    private boolean accountPage() { return NativeWorkbenchPolicy.pageRead(page) == NativeWorkbenchPolicy.PageRead.ACCOUNT; }
    private void loadCurrentPage() {
        if (!workspacePage()) handler.removeCallbacks(refreshWorkspace);
        else workspaceEnteredElapsed = SystemClock.elapsedRealtime();
        NativeWorkbenchPolicy.loadPage(page, visible, !loadedToken.isEmpty(), this::scheduleSnapshot, () -> {
            if (!usageBusy) { nextUsage = 0; fetchUsage(); }
        }, this::fetchAccount);
    }
    private boolean rootPage() { return NativeNavigationPolicy.rootPage(page); }
    private boolean isDemoMode() { return NativeApi.isDemoToken(loadedToken); }
    private String resolveLoadedToken(JSONObject store) {
        if (fullConnection(store)) return store.optString("reader_token");
        return NativeDemoMode.active() ? NativeApi.DEMO_TOKEN : "";
    }
    private void enterDemoMode() {
        NativeDemoMode.enter();
        reconcileConnection();
    }
    private void exitDemoMode() {
        NativeDemoMode.exit();
        reconcileConnection();
    }
    private boolean fullConnection(JSONObject store) { return ServerSettings.configured(this) && !store.optString("reader_token").equals(invalidToken) && NativeScreenPolicy.connected(store.optString("mode"), store.optBoolean("logout_pending"), store.optBoolean("native_ready") || store.optBoolean("cookie_ready"), store.optString("reader_token"), NativeApi.time(store.optString("expires_at")), System.currentTimeMillis()); }
    private boolean valid(String token, long epoch) {
        if (isDestroyed() || isFinishing() || epoch != sessionEpoch || !token.equals(loadedToken)) return false;
        if (NativeApi.isDemoToken(token)) return NativeDemoMode.active();
        JSONObject store = SessionStore.read(this);
        return token.equals(store.optString("reader_token")) && fullConnection(store);
    }
    private boolean samePage(long revision) { return !isDestroyed() && revision == pageEpoch; }
    private void reconcileConnection() {
        JSONObject store = SessionStore.read(this); String token = resolveLoadedToken(store);
        if (token.equals(loadedToken)) return;
        sessionEpoch++; actionRevision++; pageEpoch++; pendingTaskSearchFocus = null; loadedToken = token; taskQuery = ""; taskSearchExpanded = false; taskReturnDevice = ""; selectedId = ""; page = "tasks"; snapshot = null; account = null; lastSuccess = 0; nextSnapshot = 0; failed = false;
        notificationReview = null; focusPendingOnOpen = false; firstWorkbenchStartedElapsed = 0; loadSavedSyncDiagnostics();
        usageSummary = null; usagePageState = null; nativeUsage = null; usageBusy = false; usageFailed = false; nextUsage = 0;
        usageRequestRevision = 0; usageAcceptedRevision = 0; usageAlertRevision = 0;
        UsageAlerts.sync(this);
        MonitorWidgetUpdater.refreshAll(this);
        snapshotBusy = false; accountBusy = false; filterBusy = false; filterDirty = false; apiCooldownUntil = 0; avatarBusy = false; avatarGeneration++; mutations.clear(); listPositions.clear(); scrollPositions.clear(); workbenchHeaderScroll = 0; cancelDuration(); clearNotificationRequest();
        // A direct account switch has the same private-state boundary as logout.
        profileDraft = false; draftName = ""; draftAvatar = ""; pendingAvatarUri = ""; pairingCode = ""; pairingExpires = "";
        pickerToken = ""; pickerPage = ""; pickerEpoch = -1; taskResultsState = null;
        pendingDocumentResult = null; hasPendingDocumentResult = false;
        syncEventStream();
        showPage(false); loadCurrentPage();
        resumePendingPairing();
    }
    private boolean isProjectView() { return "projects".equals(viewMode) && page.equals("tasks"); }
    private void syncEventStream() {
        if (eventStream == null) {
            eventStream = new NativeEventStream(new NativeEventStream.Listener() {
                @Override public void onEvent(final String kind, final String taskId) {
                    handler.post(() -> {
                        if (!visible || isDestroyed() || isFinishing() || loadedToken.isEmpty()) return;
                        if (!sseRefreshQueued) {
                            sseRefreshQueued = true;
                            handler.postDelayed(() -> {
                                sseRefreshQueued = false;
                                if (visible && !loadedToken.isEmpty() && !isDestroyed()) {
                                    refreshWorkspaceNow();
                                }
                            }, 120);
                        }
                        if (page.equals("task") && (taskId == null || taskId.isEmpty() || taskId.equals(selectedId))) {
                            if ("action".equals(kind)) {
                                if (workspaceActionsCard != null) workspaceActionsCard.refreshNow();
                            } else {
                                if (taskStreamView != null) taskStreamView.refreshNow();
                                if (taskResults != null) taskResults.refreshNow();
                            }
                        }
                    });
                }
                @Override public void onRevoked() {
                    handler.post(() -> {
                        if (!loadedToken.isEmpty() && !isDestroyed()) invalidate(loadedToken);
                    });
                }
            });
        }
        if (visible && !isDestroyed() && !isFinishing() && !loadedToken.isEmpty() && !isDemoMode()) {
            eventStream.start(loadedToken);
        } else {
            eventStream.stop();
        }
    }
    private boolean request(String method, String path, JSONObject payload, Reply done) {
        final String token = loadedToken; final long epoch = sessionEpoch, revision = pageEpoch;
        final boolean readsWorkspace = method.equals("GET") && path.equals("/api/native/workbench");
        if (token.isEmpty() || !valid(token, epoch)) {
            if (readsWorkspace) workbenchReadSkipped(epoch);
            return false;
        }
        if (SystemClock.elapsedRealtime() < apiCooldownUntil) { done.done(null, revision); return true; }
        ExecutorService executor = readsWorkspace ? workbenchReader : worker;
        executor.execute(() -> {
            JSONObject value = null; NativeApi.Failure failure = null;
            try { value = NativeApi.call(method, path, payload, token); } catch (NativeApi.Failure error) { failure = error; }
            final JSONObject result = value; final NativeApi.Failure error = failure;
            handler.post(() -> {
                if (!valid(token, epoch)) {
                    if (readsWorkspace) workbenchReadSkipped(epoch);
                    return;
                }
                if (error != null && (error.status == 401 || error.status == 403)) { invalidate(token); return; }
                if (error != null && error.status == 429) apiCooldownUntil = Math.max(apiCooldownUntil, SystemClock.elapsedRealtime() + error.retryAfterMs);
                if (error != null && !method.equals("GET") && samePage(revision) && visible) notice(error.getMessage());
                done.done(error == null ? result : null, revision);
            });
        });
        return true;
    }
    private void mutate(String key, String method, String path, JSONObject payload, Reply done) {
        if (mutations.contains(key) || loadedToken.isEmpty()) return;
        mutations.add(key); dataRevision.started(NativeWorkbenchPolicy.Change.WORKSPACE);
        request(method, path, payload, (result, revision) -> {
            mutations.remove(key); dataRevision.finished(NativeWorkbenchPolicy.Change.WORKSPACE); nextSnapshot = 0;
            if (result != null) done.done(result, revision);
            scheduleSnapshot();
        });
    }
    private void invalidate(String token) { disconnectLocally(token); if (visible) notice("登录已失效，请重新登录"); }
    private boolean canReadWorkspace() {
        return visible && !isDestroyed() && !isFinishing() && workspacePage() && !loadedToken.isEmpty() && !snapshotBusy;
    }
    private void scheduleSnapshot() {
        handler.removeCallbacks(refreshWorkspace);
        if (!canReadWorkspace()) return;
        long now = SystemClock.elapsedRealtime();
        long delay = NativeWorkbenchPolicy.snapshotDelay(now, nextSnapshot, apiCooldownUntil);
        if (delay == 0) fetchSnapshot();
        else handler.postDelayed(refreshWorkspace, delay);
    }
    private void workbenchReadSkipped(long epoch) {
        // Ignore an old session's callback without disturbing a newer read.
        if (epoch != sessionEpoch) return;
        snapshotBusy = false;
        nextSnapshot = SystemClock.elapsedRealtime() + 1000;
        scheduleSnapshot();
    }
    private void refreshWorkspaceNow() {
        nextSnapshot = 0;
        scheduleSnapshot();
    }
    private void fetchSnapshot() {
        if (!canReadWorkspace()) return;
        long started = SystemClock.elapsedRealtime();
        if (NativeWorkbenchPolicy.snapshotDelay(started, nextSnapshot, apiCooldownUntil) > 0) { scheduleSnapshot(); return; }
        final boolean wasFirstScreen = snapshot == null;
        if (wasFirstScreen && firstWorkbenchStartedElapsed == 0) firstWorkbenchStartedElapsed = started;
        snapshotBusy = true; final long requestedData = dataRevision.capture();
        final long requestedUsage = ++usageRequestRevision;
        updateConnection();
        if (snapshot == null && emptyLabel != null) emptyLabel.setText("正在读取");
        request("GET", "/api/native/workbench", null, (value, revision) -> {
            snapshotBusy = false;
            if (!dataRevision.accepts(requestedData)) {
                logWorkbench("discard_epoch", value); updateConnection(); refreshWorkspaceNow(); return;
            }
            boolean sseLive = eventStream != null && eventStream.isConnected() && value != null;
            nextSnapshot = sseLive
                    ? Math.max(started + 12000L, SystemClock.elapsedRealtime() + 6000L)
                    : NativeWorkbenchPolicy.nextSnapshot(started, SystemClock.elapsedRealtime(), value != null);
            if (value == null) { logWorkbench("failure", null); failed = true; }
            else {
                snapshot = value; failed = false; lastSuccess = SystemClock.elapsedRealtime(); JSONObject preferences = value.optJSONObject("preferences");
                MonitorWidgetUpdater.cacheWorkbench(this, value, loadedToken);
                acceptUsage(value.optJSONObject("usage"), requestedUsage);
                logWorkbench("accepted", value);
                if (preferences != null) applyOutputPreference(preferences.optBoolean("sync_output"));
                if (!filterInitialized && preferences != null) { tool = NativeScreenPolicy.tool(preferences.optString("tool_filter")); filterInitialized = true; saveFilters(); updateTaskFilterLabels(); }
            }
            updateConnection(); updateWorkspace();
            if (page.equals("account")) updateAccountHeader();
            if (value != null) {
                long anchor = wasFirstScreen && firstWorkbenchStartedElapsed > 0 ? firstWorkbenchStartedElapsed : started;
                firstWorkbenchStartedElapsed = 0;
                recordSyncDiagnostics(value, Math.max(0, SystemClock.elapsedRealtime() - anchor), wasFirstScreen);
            }
            scheduleSnapshot();
        });
    }
    private void logWorkbench(String outcome, JSONObject value) {
        // Fixed labels and aggregate numbers only: no identities or payload text.
        if (!outcome.equals("accepted") && !outcome.equals("discard_epoch") && !outcome.equals("failure")) return;
        JSONArray computers = value == null ? null : value.optJSONArray("devices");
        JSONArray items = value == null ? null : value.optJSONArray("tasks");
        int online = 0, offline = 0; int[] states = new int[8];
        // Counts may be partial for an oversized response; the total counts make that visible.
        for (int i = 0; computers != null && i < Math.min(computers.length(), 2000); i++) {
            JSONObject item = computers.optJSONObject(i);
            if (item != null && item.optBoolean("online")) online++; else offline++;
        }
        for (int i = 0; items != null && i < Math.min(items.length(), 2000); i++) {
            JSONObject item = items.optJSONObject(i); String status = item == null ? "" : item.optString("status");
            if (item == null || item.isNull("status") || status.isEmpty()) { states[6]++; continue; }
            switch (status) {
                case "running": states[0]++; break; case "waiting": states[1]++; break;
                case "completed": states[2]++; break; case "error": states[3]++; break;
                case "idle": states[4]++; break; case "unknown": states[5]++; break;
                default: states[7]++; break;
            }
        }
        long generated = value == null ? 0 : NativeApi.time(value.optString("generated_at", value.optString("server_time")));
        // Age can include server/phone clock skew; report it without negative durations or timestamps.
        long now = System.currentTimeMillis(); boolean clockAhead = generated > now;
        String age = generated <= 0 ? "unavailable" : String.valueOf(Math.max(0, now - generated));
        try {
            android.util.Log.i("MonitorWorkbench", "outcome=" + outcome
                    + " devices=" + (computers == null ? -1 : computers.length()) + " online=" + online + " offline=" + offline
                    + " tasks=" + (items == null ? -1 : items.length()) + " running=" + states[0] + " waiting=" + states[1]
                    + " completed=" + states[2] + " error=" + states[3] + " idle=" + states[4] + " unknown=" + states[5]
                    + " missing=" + states[6] + " other=" + states[7] + " server_age_ms=" + age + " server_clock_ahead=" + clockAhead);
        } catch (RuntimeException unavailable) { /* Diagnostics must not affect the workbench. */ }
    }
    private void fetchAccount() {
        if (!visible || !accountPage() || loadedToken.isEmpty() || accountBusy) return;
        accountBusy = true; accountFailed = false; updateAccountHeader(); final long requestedData = dataRevision.capture();
        request("GET", "/api/native/account", null, (value, revision) -> {
            accountBusy = false;
            if (!dataRevision.accepts(requestedData)) { if (visible && accountPage()) handler.postDelayed(this::fetchAccount, 300); return; }
            if (value != null) {
                account = value;
                JSONObject preferences = value.optJSONObject("preferences");
                if (preferences != null) {
                    applyOutputPreference(preferences.optBoolean("sync_output"));
                    if (preferences.has("stream_depth")) applyStreamDepthPreference(preferences.optString("stream_depth", "light"));
                }
                if (page.equals("account")) updateAccountHeader();
                else if (page.equals("sessions") || page.equals("sync") || (page.equals("profile") && !profileDraft)) { savePosition(); showPage(false); }
            }
            else if (account == null && (page.equals("account") || page.equals("profile") || page.equals("sync") || page.equals("sessions"))) showAccountFailure();
        });
    }
    private void acceptUsage(JSONObject value, long revision) {
        if (value == null) return;
        if (revision >= usageAlertRevision) {
            usageAlertRevision = revision;
            UsageAlerts.observe(this, value, loadedToken);
        }
        // Compact workbench values feed reminders, never the history cache or
        // its revision gate, even when navigation overlaps an in-flight read.
        if (!value.optBoolean("history_included", true)) return;
        if (revision < usageAcceptedRevision) return;
        usageAcceptedRevision = revision;
        usageSummary = value; usageFailed = false;
        MonitorWidgetUpdater.cacheUsage(this, value, loadedToken);
        if (nativeUsage != null) nativeUsage.update(usageSummary, usageBusy, false);
    }
    private void fetchUsage() {
        if (!visible || !page.equals("usage") || loadedToken.isEmpty() || usageBusy || SystemClock.elapsedRealtime() < apiCooldownUntil) return;
        usageBusy = true; nextUsage = SystemClock.elapsedRealtime() + 30000;
        final long requestedUsage = ++usageRequestRevision;
        if (nativeUsage != null) nativeUsage.update(usageSummary, true, usageFailed);
        request("GET", "/api/native/usage", null, (value, revision) -> {
            usageBusy = false; nextUsage = Math.max(apiCooldownUntil, SystemClock.elapsedRealtime() + 30000);
            if (value == null) { if (requestedUsage >= usageAcceptedRevision) usageFailed = true; } else acceptUsage(value, requestedUsage);
            if (nativeUsage != null) nativeUsage.update(usageSummary, false, usageFailed);
        });
    }
    private void navigate(String destination, String id) {
        notificationReview = null;
        pendingTaskSearchFocus = null; pendingSettingsSheet = "";
        savePosition(); captureDraft();
        if (destination.equals("task")) {
            taskReturnDevice = page.equals("device") ? selectedId : "";
            claudeTaskTab = "stream";
        }
        else if (destination.equals("pairing")) taskReturnDevice = page.equals("devices") ? "devices" : "";
        page = safePage(destination); selectedId = id == null ? "" : id; pageEpoch++; actionRevision++; cancelDuration(); clearNotificationRequest();
        if (workspacePage()) workspaceEnteredElapsed = SystemClock.elapsedRealtime();
        showPage(true); loadCurrentPage();
    }
    private void savePosition() {
        if (list != null) listPositions.put(pageKey(), list.onSaveInstanceState());
        if (page.equals("tasks")) workbenchHeaderScroll = currentWorkbenchHeaderScroll();
        if (scroll != null) scrollPositions.put(pageKey(), scroll.getScrollY());
    }
    private int currentWorkbenchHeaderScroll() {
        return list == null || !list.isInTouchMode() || list.getFirstVisiblePosition() != 0
                ? 0 : firstListRowOffset(list);
    }
    private void restorePosition() {
        if (list != null && listPositions.containsKey(pageKey())) {
            list.onRestoreInstanceState(listPositions.get(pageKey()));
            // Native list state does not preserve a partial offset in the first fixed row.
            final ListView target = list;
            final int offset = page.equals("tasks") ? workbenchHeaderScroll : 0;
            if (offset > 0) target.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                @Override public void onLayoutChange(View view, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                    target.removeOnLayoutChangeListener(this);
                    if (list == target && target.getFirstVisiblePosition() == 0 && target.isInTouchMode()) {
                        int delta = offset - currentWorkbenchHeaderScroll();
                        if (delta > 0) target.scrollListBy(delta);
                    }
                }
            });
        }
        if (scroll != null) {
            final ScrollView target = scroll;
            int y = scrollPositions.containsKey(pageKey()) ? scrollPositions.get(pageKey()) : 0;
            target.post(() -> { if (scroll == target) target.scrollTo(0, y); });
        }
    }

    private void showPage(boolean animate) {
        if (body == null) return;
        String previousPage = renderedPage; renderedPage = page;
        pairingCodeArea = null;
        if (!page.equals(NativeNavigationPolicy.settingsSheetParent(pendingSettingsSheet))) pendingSettingsSheet = "";
        if (!page.equals("tasks") || loadedToken.isEmpty()) pendingTaskSearchFocus = null;
        if (taskSearchInput != null && taskSearchInput.hasFocus()) hideTaskSearchKeyboard();
        cancelSearchAnimation();
        if (taskSearchPanel != null) pageHeader.removeView(taskSearchPanel);
        taskSearchInput = null; taskSearchClear = null; taskSearchSummary = null; taskSearchPanel = null; taskSearchToggle = null;
        expandedRootTitle = null; expandedRootOpening = -1; taskSearchAffordance = null; taskSearchAffordanceLabel = null; heroSearchButton = null;
        taskSourcePills = null;
        taskHeroCard = null; taskHeroStyleKey = ""; expandedRootActions = null;
        UsageAlerts.dismissSettings(this); liveSettings.dismiss(); currentSettingsSheet = ""; settingsSheetDialog = null;
        if (helpDialog != null && (loadedToken.isEmpty() || !pageKey().equals(helpPage))) dismissHelp();
        dismissTaskFilterSheet(); dismissTaskPendingSheet(); dismissDevPreviewSheet(); dismissTaskMoreSheet(); dismissStreamDepthSheet(); dismissNewTaskSheet();
        if (taskResults != null) { taskResults.dispose(); taskResults = null; }
        if (taskStreamView != null) { taskStreamView.dispose(); taskStreamView = null; }
        if (workspaceActionsCard != null) { workspaceActionsCard.dispose(); workspaceActionsCard = null; }
        claudeTaskViewport = null; claudeChangesScroll = null; claudeFilesScroll = null; claudeSessionDiffCard = null; claudeChangesEmpty = null; claudeTopTabPills = null; claudeSessionDiffFiles = 0;
        syncScrollToTopFab(false);
        taskHeadingTitle = null; taskHeadingTool = null;
        taskPreviewSection = null; devicePreviewSection = null; deviceNewTaskButton = null;
        taskInfoBody = null; taskInfoSummary = null; taskInfoChevron = null;
        if (!previousPage.equals("task") && page.equals("task")) { taskInfoExpanded = false; claudeTaskTab = "stream"; }
        taskPreviewSignature = ""; devicePreviewSignature = "";
        if (nativeUsage != null) usagePageState = nativeUsage.saveState(); nativeUsage = null; taskUsage = null;
        list = null; scroll = null; fixedBottomAction = null; taskAdapter = null; projectAdapter = null; deviceAdapter = null; taskScopeFilter = null; taskSourceFilter = null; taskViewModePill = null; taskPendingEntry = null; taskSourceCounts = null; taskDetail = null; trackingButton = null; trackingNote = null; trackingChip = null; trackingChipText = null; trackingChipIcon = null; archiveButton = null; emptyStateContainer = null; emptyLabel = null; emptyShowAllButton = null; syncDiagnosticsBody = null; deviceStatus = null; nameInput = null; avatarView = null; outputSwitch = null; profileSaveButton = null; avatarPickButton = null;
        loginStatus = null; loginNote = null; loginButton = null; loginCheckButton = null;
        accountCard = null; accountName = null; accountSubtitle = null; accountRetry = null; accountAvatar = null; accountChevron = null;
        accountDevicesValue = null; accountSyncValue = null; accountSessionsValue = null;
        body.animate().cancel(); body.setAlpha(1); body.setTranslationY(0); body.setTranslationX(0); body.removeAllViews(); titleBar.removeAllViews();
        titleBar.animate().cancel(); titleBar.setAlpha(1); titleBar.setTranslationX(0); titleBar.setTranslationY(0);
        titleHeading = null; titleActions = null; connection = null; appearancePage = null;
        headerMeta.removeAllViews(); headerMeta.setVisibility(View.GONE);
        overlayHeader = !loadedToken.isEmpty() && rootPage();
        integratedHeader = overlayHeader && usesCollapsingTitle();
        compactTitleAlpha = 0f; expandedTitleAlpha = 1f;
        pageRule.setVisibility(View.GONE);
        // Do not pass taps on fixed toolbar gaps into a row passing beneath them.
        pageHeader.setClickable(!integratedHeader);
        pageHeader.setFocusable(false);
        updateHeaderSurface();
        headerMeta.setPadding(ui.dp(20), 0, ui.dp(20), ui.dp(overlayHeader ? 6 : 10));
        // Compact 52dp bar height (2dp + 48dp touch target + 2dp) keeps fixed and collapsed toolbars sleek.
        int titlePadding = ui.dp(2);
        titleBar.setPadding(ui.dp(!loadedToken.isEmpty() && !rootPage() ? 10 : 20), titlePadding,
                ui.dp(overlayHeader ? 12 : rootPage() ? 20 : 12), titlePadding);
        if (loadedToken.isEmpty()) { syncDemoChip(); buildLogin(); MonitorI18n.localizeHierarchy(titleBar); MonitorI18n.localizeHierarchy(body); updateNavigationInsets(); return; }
        if (!rootPage()) addTitleAction(ui.headerIconButton("back", "返回", this::back));
        titleHeading = ui.column(); titleHeading.setGravity(Gravity.CENTER_VERTICAL); titleHeading.setMinimumHeight(ui.dp(48));
        attachDoubleTapToTop(titleHeading);
        title = ui.heading(pageTitle(), page.equals("task") ? 18.5f : 19.5f);
        title.setMaxLines(1);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setMinHeight(ui.dp(48)); title.setGravity(Gravity.CENTER_VERTICAL); titleHeading.addView(title, wrap());
        if (page.equals("task") && isClaudeSelectedTask()) {
            title.setVisibility(View.GONE);
            titleHeading.setGravity(Gravity.CENTER);
            titleHeading.addView(buildClaudeTaskTopTabs(), new LinearLayout.LayoutParams(-2, -2));
        }
        if (integratedHeader) { title.setAlpha(0f); title.setTranslationY(ui.dp(6)); }
        connection = ui.text("", 13f, false); connection.setTextColor(ui.warning);
        connection.setSingleLine(true);
        connection.setEllipsize(android.text.TextUtils.TruncateAt.END);
        connection.setGravity(Gravity.CENTER_VERTICAL);
        ui.applyControlSpacing(connection);
        int warningInset = ui.dp(12);
        // A healthy connection has no placeholder; warnings occupy their own readable pill.
        connection.setVisibility(View.GONE);
        LinearLayout.LayoutParams connLp = new LinearLayout.LayoutParams(-2, -2);
        if (!overlayHeader) { connLp.topMargin = ui.dp(4); connLp.setMarginStart(ui.dp(14)); connLp.setMarginEnd(ui.dp(14)); }
        headerMeta.addView(connection, overlayHeader ? wrap() : connLp);
        connection.setBackground(ui.ripple(ui.surface, 12));
        connection.setPadding(warningInset, ui.dp(5.5f), warningInset, ui.dp(5.5f));
        connection.setOnClickListener(v -> {
            if (connection == null || v != connection) return;
            if (isDemoMode()) { exitDemoMode(); return; }
            if (connection.getVisibility() == View.VISIBLE && !snapshotBusy) refreshWorkspaceNow();
        });
        connection.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                if (host.isClickable()) info.setClassName("android.widget.Button");
            }
        });
        title.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        titleHeading.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        titleHeading.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                if (android.os.Build.VERSION.SDK_INT >= 28) info.setHeading(true);
                if (host.isClickable()) info.setClassName("android.widget.Button");
            }
        });
        LinearLayout.LayoutParams headingParams = new LinearLayout.LayoutParams(0, -2, 1);
        headingParams.gravity = Gravity.CENTER_VERTICAL;
        if (!rootPage()) headingParams.setMarginStart(ui.dp(2));
        titleBar.addView(titleHeading, headingParams);
        if (page.equals("tasks") || page.equals("devices") || page.equals("usage")) {
            titleActions = ui.headerActions();
            LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(-2, -2);
            actionParams.gravity = Gravity.CENTER_VERTICAL; actionParams.leftMargin = ui.dp(8); titleBar.addView(titleActions, actionParams);
            if (page.equals("usage")) {
                addTitleAction(ui.headerIconButton("bell", "用量提醒设置", () -> UsageAlerts.showSettings(this)));
                addTitleAction(ui.headerIconButton("refresh", "刷新用量", () -> { nextUsage = 0; fetchUsage(); }));
            } else if (page.equals("devices")) {
                addTitleAction(ui.headerIconButton("scan", "扫码连接电脑", this::scanComputerPairing));
            } else {
                taskSearchToggle = ui.headerIconButton("search", "展开搜索", () -> setTaskSearchExpanded(!taskSearchExpanded, true));
                addTitleAction(taskSearchToggle); updateSearchToggle();
                addTitleAction(ui.headerIconButton("plus", "新建远程任务", () -> showNewTaskSheet("")));
            }
        } else if (page.equals("task")) {
            titleActions = ui.headerActions();
            LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(-2, -2);
            actionParams.gravity = Gravity.CENTER_VERTICAL; actionParams.leftMargin = ui.dp(8); titleBar.addView(titleActions, actionParams);
            addTitleAction(ui.headerIconButton("more", "更多任务操作", this::showTaskMoreSheet));
        }
        buildNavigation();
        switch (page) {
            case "tasks": buildTasks(); break; case "devices": buildDevices(); break; case "task": buildTask(); break; case "device": buildDevice(); break;
            case "account": buildAccount(); break;
            case "settings": case "settings-appearance": case "settings-background": case "settings-live":
            case "settings-notifications": case "settings-support": case "settings-security": buildSettings(); break;
            case "profile": buildProfile(); break; case "sync": buildSync(); break; case "sync-diagnostics": buildSyncDiagnostics(); break; case "sessions": buildSessions(); break; case "usage": buildUsage(); break;
            case "pairing": buildPairing(); break; case "pairing-confirm": buildPairingConfirm(); break; default: break;
        }
        updateConnection();
        if ("task".equals(page)) updateTracking();
        else updateWorkspace();
        updateNavigationInsets(); restorePosition();
        MonitorI18n.localizeHierarchy(titleBar);
        MonitorI18n.localizeHierarchy(body);
        settleCollapsingTitleBeforeDraw();
        if (animate) { ui.transitionPage(body, previousPage, page, taskReturnDevice); ui.transitionPage(titleBar, previousPage, page, taskReturnDevice); }
        bottomBar.refreshBackdrop();
    }
    private View buildScrollToTopFab() {
        FrameLayout btn = new FrameLayout(this);
        btn.setBackground(ui.specularCardRipple(ui.surface, 20, 0, false));
        btn.setElevation(ui.dp(5));
        btn.setClickable(true);
        btn.setFocusable(true);
        btn.setContentDescription("一键回到顶部");
        btn.setAccessibilityDelegate(NativeUi.buttonAccessibility());
        NativeUi.Icon up = (NativeUi.Icon) ui.icon("arrow-up", 18);
        up.setInk(ui.accent);
        btn.addView(up, new FrameLayout.LayoutParams(ui.dp(18), ui.dp(18), Gravity.CENTER));
        btn.setOnClickListener(v -> {
            ui.tickHaptic(v);
            scrollCurrentPageToTop();
        });
        btn.setVisibility(View.GONE);
        return btn;
    }
    private void syncScrollToTopFab(boolean show) {
        if (scrollToTopFab == null) return;
        boolean allowed = show && !"task".equals(page) && !loadedToken.isEmpty() && !imeVisible;
        int nextVis = allowed ? View.VISIBLE : View.GONE;
        if (scrollToTopFab.getVisibility() != nextVis) {
            scrollToTopFab.setVisibility(nextVis);
        }
    }
    private TextView buildDemoChip() {
        TextView chip = ui.rawText("", 11.5f, false);
        ui.applyControlSpacing(chip);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(ui.dp(11), 0, ui.dp(11), 0);
        chip.setTextColor(ui.muted);
        chip.setBackground(ui.borderedRipple(NativeUi.withAlpha(ui.surface, ui.dark ? 200 : 225), 14));
        chip.setClickable(true);
        chip.setFocusable(true);
        chip.setAccessibilityDelegate(NativeUi.buttonAccessibility());
        chip.setOnClickListener(v -> exitDemoMode());
        chip.setVisibility(View.GONE);
        return chip;
    }
    private void syncDemoChip() {
        if (demoChip == null) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) demoChip.getLayoutParams();
        int desiredTop = Math.max(statusInsetTop, ui.dp(24)) + ui.dp(10);
        if (lp != null && lp.topMargin != desiredTop) {
            lp.topMargin = desiredTop;
            demoChip.setLayoutParams(lp);
        }
        boolean activeDemo = !loadedToken.isEmpty() && isDemoMode() && integratedHeader;
        if (!activeDemo) {
            if (demoChip.getVisibility() != View.GONE) demoChip.setVisibility(View.GONE);
            return;
        }
        String label = MonitorI18n.tr("演示模式") + " · " + MonitorI18n.tr("退出");
        if (!android.text.TextUtils.equals(demoChip.getText(), label)) {
            demoChip.setText(label);
            demoChip.setContentDescription(label);
        }
        demoChip.setTextColor(ui.muted);
        demoChip.setBackground(ui.borderedRipple(NativeUi.withAlpha(ui.surface, ui.dark ? 200 : 225), 14));
        boolean pinned = headerNeedsClearance();
        float alpha = pinned ? 0f : expandedTitleAlpha;
        demoChip.setAlpha(alpha);
        demoChip.setClickable(alpha > 0.35f);
        demoChip.setFocusable(alpha > 0.35f);
        int vis = alpha > 0.08f ? View.VISIBLE : View.GONE;
        if (demoChip.getVisibility() != vis) demoChip.setVisibility(vis);
    }
    private void attachDoubleTapToTop(View target) {
        if (target == null) return;
        target.setOnTouchListener((v, ev) -> {
            if (ev.getActionMasked() == MotionEvent.ACTION_UP) {
                long now = SystemClock.uptimeMillis();
                float rx = ev.getRawX(), ry = ev.getRawY();
                float maxDist = ui.dp(54);
                if (now - lastTopTapElapsed <= 360L
                        && Math.abs(rx - lastTopTapX) <= maxDist
                        && Math.abs(ry - lastTopTapY) <= maxDist) {
                    lastTopTapElapsed = 0L;
                    ui.tickHaptic(stage);
                    scrollCurrentPageToTop();
                    return true;
                }
                lastTopTapElapsed = now;
                lastTopTapX = rx;
                lastTopTapY = ry;
            }
            return false;
        });
    }
    private void scrollCurrentPageToTop() {
        if ("task".equals(page)) {
            if ("changes".equals(claudeTaskTab) && claudeChangesScroll != null) {
                claudeChangesScroll.smoothScrollTo(0, 0);
            } else if ("files".equals(claudeTaskTab) && claudeFilesScroll != null) {
                claudeFilesScroll.smoothScrollTo(0, 0);
            } else if (taskStreamView != null) {
                taskStreamView.scrollToTop(true);
            } else if (scroll != null) {
                scroll.smoothScrollTo(0, 0);
            }
            return;
        }
        if (list != null) {
            if (list.getFirstVisiblePosition() > 14) list.setSelection(14);
            list.smoothScrollToPositionFromTop(0, 0, 220);
            list.postDelayed(() -> {
                if (list != null) {
                    list.setSelection(0);
                    updateListTitle(list);
                    syncScrollToTopFab(false);
                }
            }, 235);
            return;
        }
        if (scroll != null) {
            scroll.smoothScrollTo(0, 0);
            syncScrollToTopFab(false);
        }
    }
    private boolean usesCollapsingTitle() { return page.equals("tasks") || page.equals("usage") || page.equals("account"); }
    private void addExpandedRootTitle(LinearLayout column) {
        setVerticalPadding(column, 0, column.getPaddingBottom());
        TextView heading = ui.heading(pageTitle(), 34);
        heading.setGravity(Gravity.CENTER);
        heading.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        heading.setPadding(ui.dp(16), 0, ui.dp(16), 0);
        heading.setClickable(true);
        attachDoubleTapToTop(heading);
        expandedRootActions = null;
        expandedRootTitle = heading;
        column.addView(heading, wrap());
        updateExpandedRootSpacing(false);
        updateCollapsingTitle(0);
    }
    private View buildThumbIconAction(String iconName, String contentDesc, Runnable action) {
        boolean wideToolbar = getResources().getConfiguration().screenWidthDp >= 430;
        int box = ui.dp(wideToolbar ? 38 : 34);
        View btn = ui.iconButton(iconName, contentDesc, () -> {
            ui.tickHaptic(stage);
            if (action != null) action.run();
        });
        if (btn instanceof NativeUi.Icon) {
            ((NativeUi.Icon) btn).setInk(ui.text);
        }
        btn.setMinimumWidth(box);
        btn.setMinimumHeight(box);
        btn.setLayoutParams(new LinearLayout.LayoutParams(box, box));
        btn.setBackground(ui.ripple(Color.TRANSPARENT, wideToolbar ? 19 : 17));
        return btn;
    }
    private void updateExpandedRootSpacing(boolean pinned) {
        if (!integratedHeader || expandedRootTitle == null) return;
        int nextVis = pinned ? View.GONE : View.VISIBLE;
        if (expandedRootTitle.getVisibility() != nextVis) expandedRootTitle.setVisibility(nextVis);
        if (pinned) return;
        int topSafe = Math.max(statusInsetTop, ui.dp(24));
        int viewingHeight = ui.dp(196);
        int totalHeight = topSafe + viewingHeight;
        if (expandedRootOpening == totalHeight) return;
        expandedRootOpening = totalHeight;
        expandedRootTitle.setMinHeight(totalHeight);
        // Center the 34sp title precisely in the upper viewing window below the status bar (with 6dp optical lift).
        setVerticalPadding(expandedRootTitle, topSafe, ui.dp(12));
    }
    private void updateListTitle(ListView target) {
        if (list != target || expandedRootTitle == null || target.getChildCount() == 0) return;
        updateCollapsingTitle(target.getFirstVisiblePosition() == 0
                ? firstListRowOffset(target) : Integer.MAX_VALUE);
    }
    private void settleCollapsingTitleBeforeDraw() {
        final View heading = expandedRootTitle;
        if (heading == null) return;
        final ViewTreeObserver tree = stage.getViewTreeObserver();
        tree.addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                if (tree.isAlive()) tree.removeOnPreDrawListener(this);
                else stage.getViewTreeObserver().removeOnPreDrawListener(this);
                if (expandedRootTitle == heading) {
                    if (list != null) updateListTitle(list);
                    else if (scroll != null) updateCollapsingTitle(scroll.getScrollY());
                }
                return true;
            }
        });
    }
    private static int firstListRowOffset(ListView target) {
        View header = target.getChildAt(0);
        return header == null ? 0 : Math.max(0, target.getPaddingTop() - header.getTop());
    }
    private void updateCollapsingTitle(int offset) {
        if (expandedRootTitle == null || title == null) return;
        int collapseSpan = ui.dp(132);
        float progress = Math.max(0f, Math.min(1f, offset / (float) Math.max(1, collapseSpan)));
        boolean motion = ui.motionEnabled();
        compactTitleAlpha = motion ? ramp(progress, .36f, .78f) : progress < .45f ? 0f : 1f;
        expandedTitleAlpha = motion ? 1f - ramp(progress, .04f, .48f) : 1f - compactTitleAlpha;
        if (motion) {
            float heroScale = 1f - 0.07f * ramp(progress, 0f, .55f);
            expandedRootTitle.setScaleX(heroScale);
            expandedRootTitle.setScaleY(heroScale);
            expandedRootTitle.setTranslationY(-progress * ui.dp(16));
        } else {
            expandedRootTitle.setScaleX(1f);
            expandedRootTitle.setScaleY(1f);
            expandedRootTitle.setTranslationY(0f);
        }
        updateIntegratedHeader();
    }
    private boolean headerNeedsClearance() {
        return taskSearchPanel != null && taskSearchPanel.getVisibility() == View.VISIBLE;
    }
    private void updateHeaderSurface() {
        opaqueCompactHeader = ui.reducedTransparencyEnabled();
        compactHeaderSurface = ui.compactHeaderMaterial(opaqueCompactHeader);
        pageHeader.setBackground(compactHeaderSurface);
        pageHeader.setPadding(0, statusInsetTop, 0, ui.dp(10));
        if (integratedHeader) updateIntegratedHeader();
        systemBars.setColors(ui.bg, ui.bg);
    }
    private void syncBodyTopMask(float nextStrength) {
        float clamped = Math.max(0f, Math.min(1f, nextStrength));
        boolean needLayer = clamped > 0.005f;
        int targetLayer = needLayer ? View.LAYER_TYPE_HARDWARE : View.LAYER_TYPE_NONE;
        if (body != null && body.getLayerType() != targetLayer) {
            body.setLayerType(targetLayer, null);
        }
        if (Math.abs(bodyTopMaskStrength - clamped) > 0.004f) {
            bodyTopMaskStrength = clamped;
            if (body != null) body.invalidate();
        }
    }
    private void updateIntegratedHeader() {
        if (!integratedHeader) return;
        boolean pinned = headerNeedsClearance();
        float chrome = pinned ? 1f : compactTitleAlpha;
        boolean compactOwnsHeading = compactTitleAlpha >= .45f;
        boolean compactOwnsControls = pinned || compactOwnsHeading;
        if (opaqueCompactHeader) chrome = compactOwnsControls ? 1f : 0f;
        if (compactHeaderSurface != null) compactHeaderSurface.setAlpha(Math.round(chrome * 255f));
        syncBodyTopMask(pinned ? 1f : chrome);
        float compactShift = (ui.motionEnabled() && !pinned) ? (1f - compactTitleAlpha) * ui.dp(6) : 0f;
        if (title != null) {
            title.setAlpha(pinned ? 1f : compactTitleAlpha);
            title.setTranslationY(compactShift);
        }
        // Make the active chrome a tap shield; at the expanded top the transparent overlay passes touches through.
        pageHeader.setClickable(compactOwnsControls);
        if (titleActions != null) {
            float actionsAlpha = pinned ? 1f : compactTitleAlpha;
            titleActions.setAlpha(actionsAlpha);
            titleActions.setTranslationY(compactShift);
            titleActions.setVisibility(actionsAlpha > 0.02f ? View.VISIBLE : View.INVISIBLE);
        }
        if (titleHeading != null) titleHeading.setImportantForAccessibility(compactOwnsHeading ? View.IMPORTANT_FOR_ACCESSIBILITY_YES : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        if (expandedRootTitle != null) {
            expandedRootTitle.setImportantForAccessibility(compactOwnsHeading ? View.IMPORTANT_FOR_ACCESSIBILITY_NO : View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            expandedRootTitle.setAlpha(expandedTitleAlpha);
        }
        if (expandedRootActions != null) {
            expandedRootActions.setAlpha(expandedTitleAlpha);
            expandedRootActions.setVisibility(compactOwnsControls ? View.INVISIBLE : View.VISIBLE);
        }
        syncDemoChip();
    }
    private static float ramp(float value, float start, float end) {
        float t = Math.max(0f, Math.min(1f, (value - start) / (end - start)));
        return t * t * (3f - 2f * t);
    }
    /** Keep controls centered on the title, independently of connection messages. */
    private void addTitleAction(View action) {
        int actionWidth = ui.dp(titleActions == null ? 46 : 42);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(actionWidth, ui.dp(48));
        params.gravity = Gravity.CENTER_VERTICAL; (titleActions == null ? titleBar : titleActions).addView(action, params);
    }
    private String pageTitle() { String settings = NativeNavigationPolicy.settingsTitle(page); if (!settings.isEmpty()) return settings; switch (page) { case "tasks": return "工作台"; case "devices": return "我的电脑"; case "account": return "我的"; case "profile": return "个人资料"; case "sync": return "结果同步"; case "sync-diagnostics": return "同步链路诊断"; case "sessions": return "登录设备"; case "usage": return "用量"; case "pairing": return "添加电脑"; case "pairing-confirm": return "确认电脑"; case "device": return "电脑详情"; default: return "任务详情"; } }
    private void buildNavigation() {
        bottomBar.setSelected(NativeNavigationPolicy.tabForPage(page, taskReturnDevice), true);
        updateNavigationInsets();
    }
    private boolean hidesBottomNavigation() {
        return "task".equals(page) && (fixedBottomAction != null || taskStreamView != null);
    }
    private int navigationClearance() {
        if (loadedToken.isEmpty() || imeVisible) return 0;
        int bottomSafe = navInsetBottom;
        return hidesBottomNavigation() ? bottomSafe : (bottomSafe + ui.dp(82));
    }
    private void updateNavigationInsets() {
        if (bottomBar == null) return;
        boolean show = !loadedToken.isEmpty() && !imeVisible && !hidesBottomNavigation();
        bottomBar.setVisibility(show ? View.VISIBLE : View.GONE);
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) bottomBar.getLayoutParams();
        int available = stage.getWidth() > 0 ? stage.getWidth() : getResources().getDisplayMetrics().widthPixels;
        int width = Math.min(ui.dp(272), Math.max(ui.dp(168), available - ui.dp(64)));
        int bottomMargin = (imeVisible ? 0 : navInsetBottom) + ui.dp(8);
        if (params.width != width || params.bottomMargin != bottomMargin) {
            params.width = width;
            params.bottomMargin = bottomMargin;
            bottomBar.setLayoutParams(params);
        }
        if (scrollToTopFab != null) {
            FrameLayout.LayoutParams fabLp = (FrameLayout.LayoutParams) scrollToTopFab.getLayoutParams();
            int targetFabBottom = show ? (bottomMargin + ui.dp(80)) : (navInsetBottom + ui.dp(18));
            if (fabLp.bottomMargin != targetFabBottom) {
                fabLp.bottomMargin = targetFabBottom;
                scrollToTopFab.setLayoutParams(fabLp);
            }
        }
    }
    private void updateContentPadding(int top) {
        int clearance = navigationClearance();
        int bottomSafe = imeVisible ? 0 : navInsetBottom;
        boolean composerVisible = fixedBottomAction != null && fixedBottomAction.getVisibility() == View.VISIBLE;
        if (fixedBottomAction != null) {
            int actionBottom = "task".equals(page) ? Math.max(ui.dp(12), bottomSafe + ui.dp(8)) : (ui.dp(8) + clearance);
            setVerticalPadding(fixedBottomAction, fixedBottomAction.getPaddingTop(), actionBottom);
        }
        int floatingComposerH = ("task".equals(page) && composerVisible)
                ? (Math.max(ui.dp(116), fixedBottomAction.getHeight()) + ui.dp(10))
                : 0;
        if (scroll != null) setVerticalPadding(scroll, top, composerVisible ? (floatingComposerH > 0 ? floatingComposerH : ui.dp(14)) : (clearance + ui.dp(12)));
        if (taskStreamView != null) taskStreamView.setTopAndBottomPadding(top, composerVisible ? floatingComposerH : (bottomSafe + ui.dp(18)));
        if (claudeChangesScroll != null) setVerticalPadding(claudeChangesScroll, top, bottomSafe + ui.dp(18));
        if (claudeFilesScroll != null) setVerticalPadding(claudeFilesScroll, top, bottomSafe + ui.dp(18));
        if (list != null) setVerticalPadding(list, top, listBaseBottomPadding + (fixedBottomAction == null ? clearance : 0));
    }
    private static void setVerticalPadding(View view, int top, int bottom) {
        if (view.getPaddingTop() != top || view.getPaddingBottom() != bottom) {
            view.setPadding(view.getPaddingLeft(), top, view.getPaddingRight(), bottom);
        }
    }
    private LinearLayout content() {
        ScrollView view = new ScrollView(this); view.setFillViewport(false); view.setClipToPadding(false); view.setVerticalScrollBarEnabled(false);
        LinearLayout column = ui.column(); column.setPadding(ui.dp(16), ui.dp(overlayHeader && usesCollapsingTitle() ? 0 : overlayHeader ? 10 : 16), ui.dp(16), ui.dp(24)); view.addView(column, new FrameLayout.LayoutParams(-1, -2)); body.addView(view, new FrameLayout.LayoutParams(-1, -1)); scroll = view; pageColumn = column;
        if (overlayHeader && usesCollapsingTitle()) {
            addExpandedRootTitle(column);
            view.setOnScrollChangeListener((v, x, y, oldX, oldY) -> {
                if (scroll == view) {
                    updateCollapsingTitle(y);
                    syncScrollToTopFab(y > ui.dp(280));
                }
            });
            view.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> { if (scroll == view) updateCollapsingTitle(view.getScrollY()); });
        } else {
            view.setOnScrollChangeListener((v, x, y, oldX, oldY) -> {
                if (scroll == view) syncScrollToTopFab(y > ui.dp(280));
            });
        }
        return column;
    }
    private void buildLogin() {
        bottomBar.setVisibility(View.GONE);
        title = ui.text("Monitor", 22, true);
        ui.applyControlSpacing(title);
        titleBar.addView(title);
        LinearLayout column = content();
        column.addView(ui.space(10));
        column.addView(ui.monitorBrand(64));
        column.addView(ui.space(14));
        TextView hero = ui.text("你的工作，\n随时在眼前", 26, true);
        hero.setLineSpacing(ui.dp(1), 1.02f);
        column.addView(hero);
        column.addView(ui.space(18));
        loginStatus = ui.text("", 16, true);
        ui.applyControlSpacing(loginStatus);
        column.addView(loginStatus, wrap());
        column.addView(ui.space(3));
        loginNote = ui.text("", 13.5f, false);
        loginNote.setTextColor(ui.muted);
        loginNote.setLineSpacing(ui.dp(1.5f), 1.04f);
        column.addView(loginNote, wrap());
        column.addView(ui.space(16));
        loginButton = ui.button("登录 Monitor", () -> {
            if (ServerSettings.legacyConnection(this)) { showServerSettings(); return; }
            if (SessionStore.read(this).optBoolean("logout_pending")) { logout(); return; }
            if (!ServerSettings.configured(this)) { scanFirstRunComputer(); return; }
            startLogin();
        });
        loginButton.setMinHeight(ui.dp(46));
        loginButton.setPadding(ui.dp(16), ui.dp(11), ui.dp(16), ui.dp(11));
        column.addView(loginButton, wrap());
        loginCheckButton = ui.button("我已确认，检查连接", false, () -> { NativeConnection.check(this); updateLogin(); });
        loginCheckButton.setMinHeight(ui.dp(44));
        loginCheckButton.setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(10));
        LinearLayout.LayoutParams checkParams = wrap();
        checkParams.topMargin = ui.dp(8);
        column.addView(loginCheckButton, checkParams);
        column.addView(ui.space(10));
        TextView serverBtn = ui.button(ServerSettings.configured(this) ? "服务器地址" : "手动输入服务器地址", false, this::showServerSettings);
        serverBtn.setMinHeight(ui.dp(44));
        serverBtn.setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(10));
        column.addView(serverBtn, wrap());
        column.addView(ui.space(8));
        TextView demoBtn = ui.button("体验演示模式", false, this::enterDemoMode);
        demoBtn.setMinHeight(ui.dp(44));
        demoBtn.setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(10));
        column.addView(demoBtn, wrap());
        column.addView(ui.space(16));
        LinearLayout footer = ui.row();
        footer.setGravity(Gravity.CENTER);
        footer.addView(loginFooterLink(MonitorI18n.tr("界面语言") + " · " + MonitorI18n.preferenceLabel(MonitorI18n.currentPreference()), true, this::showLanguagePickerSheet));
        footer.addView(loginFooterSep());
        footer.addView(loginFooterLink("隐私政策", false, this::showPrivacyPolicySheet));
        column.addView(footer, wrap());
        LinearLayout footer2 = ui.row();
        footer2.setGravity(Gravity.CENTER);
        footer2.addView(loginFooterLink("新手引导", false, this::showOnboarding));
        footer2.addView(loginFooterSep());
        footer2.addView(loginFooterLink("反馈与建议", false, this::showFeedbackSheet));
        if (!DistributionChannelPolicy.isGooglePlay(this)) {
            footer2.addView(loginFooterSep());
            footer2.addView(loginFooterLink("应用更新", false, () -> DistributionChannelPolicy.openUpdatePage(this)));
        }
        column.addView(footer2, wrap());
        updateLogin();
        maybeShowOnboarding();
        maybeAutoLogin();
    }
    private TextView loginFooterLink(String label, boolean prelocalized, Runnable action) {
        TextView link = prelocalized ? ui.rawText(label, 13f, false) : ui.text(label, 13f, false);
        ui.applyControlSpacing(link);
        link.setTextColor(ui.muted);
        link.setGravity(Gravity.CENTER);
        link.setMinHeight(ui.dp(32));
        link.setMinimumHeight(ui.dp(32));
        link.setPadding(ui.dp(8), ui.dp(5), ui.dp(8), ui.dp(5));
        link.setBackground(ui.ripple(Color.TRANSPARENT, 8));
        link.setClickable(true);
        link.setFocusable(true);
        link.setAccessibilityDelegate(NativeUi.buttonAccessibility());
        link.setOnClickListener(v -> { if (action != null) action.run(); });
        return link;
    }
    private TextView loginFooterSep() {
        TextView sep = ui.rawText("·", 13f, false);
        ui.applyControlSpacing(sep);
        sep.setTextColor(NativeUi.withAlpha(ui.muted, 130));
        sep.setPadding(ui.dp(2), 0, ui.dp(2), 0);
        sep.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return sep;
    }
    /** Unique across every startActivityForResult in this activity (22 avatar, 23 pairing scan, 24-29 task sheets). */
    private static final int FIRST_RUN_SCAN = 31;
    private void startLogin() {
        if (!NativeConnection.loginState(this).primaryEnabled) return;
        NativeConnection.start(this, url -> { if (visible && !isDestroyed()) external(url); updateLogin(); });
        updateLogin();
    }
    /** Right after a first-run address save the app restarts itself; continue straight into sign-in once. */
    private void maybeAutoLogin() {
        if (!visible || !loadedToken.isEmpty() || !ServerSettings.configured(this) || ServerSettings.requiresRestart(this)
                || SessionStore.read(this).optBoolean("logout_pending") || !ServerSettings.consumeAutoLogin(this)) return;
        handler.postDelayed(() -> { if (visible && loadedToken.isEmpty() && !isFinishing() && !isDestroyed()) startLogin(); }, 250);
    }
    /** First run: scanning the computer's pairing QR fills in the server, signs in and resumes pairing. */
    private void scanFirstRunComputer() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            LivePresentationSheet.confirm(this, "相机权限说明",
                    "Monitor 仅在您主动使用「扫一扫」配对电脑或扫码登录时使用相机识别二维码，不会采集、存储或上传任何照片与视频。",
                    "继续打开相机", false, this::launchFirstRunScanner);
            return;
        }
        launchFirstRunScanner();
    }
    private void launchFirstRunScanner() {
        try { startActivityForResult(new Intent(this, NativeQrScanner.class), FIRST_RUN_SCAN); }
        catch (Exception failure) { notice("暂时无法打开相机"); }
    }
    private void handleFirstRunScan(String text) {
        handler.post(() -> {
            if (!loadedToken.isEmpty() || isFinishing() || isDestroyed()) return;
            dismissServerSettings();
            serverSettingsDialog = ServerSettings.confirmScanned(this, text);
            if (serverSettingsDialog == null) notice("没有识别到 Monitor 服务地址，请扫描电脑端的配对二维码");
        });
    }
    /** After the first sign-in, open the computer that was scanned before login so pairing needs no second scan. */
    private void resumePendingPairing() {
        if (loadedToken.isEmpty() || isDemoMode()) return;
        String request = ServerSettings.consumePendingPairing(this);
        if (request.isEmpty()) return;
        handler.post(() -> {
            if (isFinishing() || isDestroyed() || loadedToken.isEmpty()) return;
            notice("登录成功，请确认要连接的电脑");
            navigate("pairing-confirm", request);
        });
    }
    private void maybeShowOnboarding() {
        if (onboardingChecked) return;
        onboardingChecked = true;
        if (!loadedToken.isEmpty() || ServerSettings.configured(this) || !NativeOnboarding.shouldShow(this)) return;
        handler.post(() -> { if (visible && loadedToken.isEmpty() && !isFinishing() && !isDestroyed()) showOnboarding(); });
    }
    private void showOnboarding() {
        if (isFinishing() || isDestroyed()) return;
        if (onboardingDialog != null && onboardingDialog.isShowing()) return;
        onboardingDialog = NativeOnboarding.show(ui, new NativeOnboarding.Actions() {
            @Override public void setupServer() { if (loadedToken.isEmpty()) showServerSettings(); }
            @Override public void scanComputer() { if (loadedToken.isEmpty()) { if (ServerSettings.configured(MainActivity.this)) startLogin(); else scanFirstRunComputer(); } }
            @Override public void tryDemo() { if (loadedToken.isEmpty()) enterDemoMode(); }
            @Override public void openUrl(String url) { openPublicUrl(url); }
            @Override public void share(String text) { shareText(text); }
        });
    }
    private void openPublicUrl(String url) {
        if (url == null || !(url.startsWith(FeedbackChannel.REPOSITORY) || url.startsWith("mailto:"))) return;
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        if (!url.startsWith("mailto:")) intent.addCategory(Intent.CATEGORY_BROWSABLE);
        try { startActivity(intent); } catch (Exception unavailable) { notice(url.startsWith("mailto:") ? "请先安装或启用邮件应用" : "请先安装或启用浏览器"); }
    }
    private void shareText(String text) {
        Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text);
        try { startActivity(Intent.createChooser(send, MonitorI18n.tr("分享到电脑"))); } catch (Exception unavailable) { copyText(text); }
    }
    private void copyText(String text) {
        android.content.ClipboardManager clipboard = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clipboard == null) return;
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Monitor", text));
        notice("已复制");
    }
    private String feedbackDiagnostics() {
        return FeedbackChannel.diagnostics(installedVersionLabel(),
                DistributionChannelPolicy.isGooglePlay(this) ? "google-play" : "github",
                Build.VERSION.SDK_INT, Build.VERSION.RELEASE, Build.MANUFACTURER, Build.MODEL,
                MonitorI18n.currentLanguage(), isDemoMode());
    }
    private void showFeedbackSheet() {
        if (isFinishing() || isDestroyed()) return;
        LivePresentationSheet sheet = new LivePresentationSheet(this, "反馈与建议");
        sheet.note(MonitorI18n.tr("遇到问题或有新想法？提交时会自动附带应用版本、系统版本与设备型号，不包含服务器地址、账号或任务内容。"));
        String diag = feedbackDiagnostics();
        sheet.action("报告问题", () -> openPublicUrl(FeedbackChannel.issueUrl("bug", diag)));
        sheet.action("功能建议", () -> openPublicUrl(FeedbackChannel.issueUrl("feature", diag)));
        if (FeedbackChannel.emailAvailable()) sheet.action("邮件反馈", () -> openPublicUrl(FeedbackChannel.mailtoUrl(diag)));
        sheet.action("复制诊断信息", () -> copyText(diag));
        sheet.action("关闭", () -> { });
        sheet.show();
    }
    private void updateLogin() {
        if (!loadedToken.isEmpty() || loginButton == null) return;
        if (ServerSettings.legacyConnection(this)) {
            loginStatus.setText(MonitorI18n.tr("旧连接需要重新设置")); loginNote.setText(MonitorI18n.tr("先清除本机旧连接，再填写服务器地址"));
            loginButton.setText(MonitorI18n.tr("处理旧连接")); loginButton.setEnabled(true); loginButton.setAlpha(1f);
            loginCheckButton.setVisibility(View.GONE); return;
        }
        if (ServerSettings.requiresRestart(this)) {
            loginStatus.setText(MonitorI18n.tr("地址已保存")); loginNote.setText(MonitorI18n.tr("关闭后重新打开 Monitor，即可使用新地址"));
            loginButton.setText(MonitorI18n.tr("完成服务器设置")); loginButton.setEnabled(true); loginButton.setAlpha(1f);
            loginCheckButton.setVisibility(View.GONE); return;
        }
        if (SessionStore.read(this).optBoolean("logout_pending")) {
            loginStatus.setText(MonitorI18n.tr("完成退出")); loginNote.setText(MonitorI18n.tr("本机已退出，联网后完成撤销"));
            loginButton.setText(MonitorI18n.tr(logoutBusy ? "正在完成退出…" : "完成退出")); loginButton.setEnabled(!logoutBusy); loginButton.setAlpha(logoutBusy ? .5f : 1f);
            loginCheckButton.setVisibility(View.GONE); return;
        }
        if (!ServerSettings.configured(this)) {
            loginStatus.setText(MonitorI18n.tr("连接你的电脑")); loginNote.setText(MonitorI18n.tr("扫一下电脑端的配对二维码，即可完成设置"));
            loginButton.setText(MonitorI18n.tr("扫码连接电脑")); loginButton.setEnabled(true); loginButton.setAlpha(1f);
            loginCheckButton.setVisibility(View.GONE); return;
        }
        NativeConnection.LoginState state = NativeConnection.loginState(this);
        String headingText = MonitorI18n.tr(state.heading);
        String noteText = MonitorI18n.tr(state.note);
        String primaryText = MonitorI18n.tr(state.primary);
        String secondaryText = MonitorI18n.tr(state.secondary);
        if (!android.text.TextUtils.equals(loginStatus.getText(), headingText)) loginStatus.setText(headingText);
        if (!android.text.TextUtils.equals(loginNote.getText(), noteText)) loginNote.setText(noteText);
        if (!android.text.TextUtils.equals(loginButton.getText(), primaryText)) loginButton.setText(primaryText);
        loginButton.setEnabled(state.primaryEnabled); loginButton.setAlpha(state.primaryEnabled ? 1f : .5f);
        loginCheckButton.setVisibility(state.secondary.isEmpty() ? View.GONE : View.VISIBLE);
        if (!android.text.TextUtils.equals(loginCheckButton.getText(), secondaryText)) loginCheckButton.setText(secondaryText);
        loginCheckButton.setEnabled(state.secondaryEnabled); loginCheckButton.setAlpha(state.secondaryEnabled ? 1f : .5f);
    }
    private void buildTasks() {
        LinearLayout column = ui.column(); body.addView(column, new FrameLayout.LayoutParams(-1, -1));
        column.setFocusableInTouchMode(true);
        LinearLayout filters = ui.column(); filters.setPadding(0, ui.dp(2), 0, ui.dp(10));
        addExpandedRootTitle(filters);
        addTaskSearchAffordance(filters);

        // Row 1: Dedicated, full-width spacious Source Filter Pill Bar ([全部] [Claude] [Codex] [Antigravity])
        LinearLayout sourceBar = ui.row();
        sourceBar.setGravity(Gravity.CENTER_VERTICAL);
        sourceBar.setBackground(ui.rounded(NativeUi.withAlpha(ui.soft, ui.dark ? 115 : 145), 18));
        sourceBar.setPadding(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3));
        float[] sourceWeights = {0.82f, 1.0f, 0.96f, 1.30f};
        taskSourcePills = new TextView[TASK_SOURCES.length];
        for (int i = 0; i < TASK_SOURCES.length; i++) {
            final String key = TASK_SOURCES[i];
            TextView pill = buildFilterPill(() -> {
                if (key.equals(tool)) return;
                ui.tickHaptic(sourceBar);
                tool = key;
                filterInitialized = true;
                saveFilters();
                updateTaskFilterLabels();
                updateWorkspace();
                if (list != null) list.setSelection(0);
                persistFilter();
            });
            float w = i < sourceWeights.length ? sourceWeights[i] : 1f;
            LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(0, -2, w);
            if (i > 0) pillLp.setMarginStart(ui.dp(2));
            sourceBar.addView(pill, pillLp);
            taskSourcePills[i] = pill;
        }
        LinearLayout.LayoutParams sourceBarLp = wrap();
        sourceBarLp.bottomMargin = ui.dp(8);
        filters.addView(sourceBar, sourceBarLp);

        // Row 2: Scope & Project View Pills on Left + Search & New Remote Task on Right
        LinearLayout toolbarRow = ui.row();
        toolbarRow.setGravity(Gravity.CENTER_VERTICAL);

        HorizontalScrollView stripScroll = new HorizontalScrollView(this);
        stripScroll.setHorizontalScrollBarEnabled(false);
        stripScroll.setHorizontalFadingEdgeEnabled(false);
        stripScroll.setClipToPadding(false);
        stripScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout strip = ui.row();
        strip.setGravity(Gravity.CENTER_VERTICAL);

        taskPendingEntry = ui.button("", false, () -> { ui.tickHaptic(taskPendingEntry); showPendingTasksSheet(); });
        taskPendingEntry.setSingleLine(true);
        taskPendingEntry.setTextSize(12.5f);
        taskPendingEntry.setPaddingRelative(ui.dp(11), ui.dp(6), ui.dp(11), ui.dp(6));
        taskPendingEntry.setMinHeight(ui.dp(34));
        taskPendingEntry.setTextColor(ui.gateAmber);
        taskPendingEntry.setBackground(ui.ripple(NativeUi.withAlpha(ui.gateAmber, ui.dark ? 38 : 22), 17));
        taskPendingEntry.setVisibility(View.GONE);
        LinearLayout.LayoutParams pendingParams = new LinearLayout.LayoutParams(-2, -2);
        pendingParams.setMarginEnd(ui.dp(6));
        strip.addView(taskPendingEntry, pendingParams);

        taskScopeFilter = taskFilterButton(false);
        strip.addView(taskScopeFilter, new LinearLayout.LayoutParams(-2, -2));

        taskViewModePill = buildFilterPill(() -> {
            ui.tickHaptic(strip);
            viewMode = "projects".equals(viewMode) ? "sessions" : "projects";
            saveFilters();
            updateTaskFilterLabels();
            if (list != null && taskAdapter != null && projectAdapter != null) {
                list.setAdapter(isProjectView() ? projectAdapter : taskAdapter);
                list.setSelection(0);
            }
            updateWorkspace();
        });
        taskViewModePill.setPaddingRelative(ui.dp(12), ui.dp(6), ui.dp(12), ui.dp(6));
        LinearLayout.LayoutParams vmLp = new LinearLayout.LayoutParams(-2, -2);
        vmLp.setMarginStart(ui.dp(6));
        strip.addView(taskViewModePill, vmLp);

        stripScroll.addView(strip, new FrameLayout.LayoutParams(-2, -2));
        toolbarRow.addView(stripScroll, new LinearLayout.LayoutParams(0, -2, 1));

        LinearLayout thumbActions = ui.row();
        thumbActions.setGravity(Gravity.CENTER_VERTICAL);
        heroSearchButton = buildThumbIconAction("search", "展开搜索", () -> setTaskSearchExpanded(!taskSearchExpanded, true));
        thumbActions.addView(heroSearchButton);
        View newTaskBtn = buildThumbIconAction("plus", "新建远程任务", () -> showNewTaskSheet(""));
        int actionBox = heroSearchButton.getLayoutParams() != null && heroSearchButton.getLayoutParams().width > 0
                ? heroSearchButton.getLayoutParams().width : ui.dp(36);
        LinearLayout.LayoutParams plusLp = new LinearLayout.LayoutParams(actionBox, actionBox);
        plusLp.setMarginStart(ui.dp(2));
        thumbActions.addView(newTaskBtn, plusLp);
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(-2, -2);
        actionsLp.setMarginStart(ui.dp(6));
        toolbarRow.addView(thumbActions, actionsLp);
        expandedRootActions = thumbActions;

        filters.addView(toolbarRow, wrap());

        updateTaskFilterLabels();
        buildTaskSearch(filters);
        updateSearchToggle();
        taskAdapter = new NativePages.TaskAdapter(ui, taskCallbacks());
        projectAdapter = new NativePages.ProjectGroupAdapter(ui, new NativePages.ProjectCallbacks() {
            @Override public void openTask(JSONObject task) { navigate("task", task.optString("id")); }
            @Override public void startInProject(String deviceId, String projectId) { showNewTaskSheet(deviceId, projectId); }
            @Override public void openDevPreview(NativeDevPreviewPolicy.PreviewItem item) {
                if (item.networkReachable()) openDevPreviewUrl(item.primaryUrl);
                else showDevPreviewOptions(item, false);
            }
        });
        list = NativePages.list(ui, null);
        list.setItemsCanFocus(true);
        list.addHeaderView(filters, null, false);
        attachList(column);
        list.setAdapter(isProjectView() ? projectAdapter : taskAdapter);
        final ListView workbench = list;
        workbench.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView view, int state) { }
            @Override public void onScroll(AbsListView view, int first, int visible, int total) {
                updateListTitle(workbench);
                syncScrollToTopFab(first > 0 || firstListRowOffset(workbench) > ui.dp(240));
            }
        });
        workbench.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> updateListTitle(workbench));
        column.requestFocus();
    }
    private TextView buildFilterPill(Runnable onTap) {
        TextView pill = ui.text("", 13f, false);
        ui.applyControlSpacing(pill);
        ui.applyTabular(pill);
        pill.setSingleLine(true);
        pill.setMinHeight(ui.dp(34));
        pill.setGravity(Gravity.CENTER);
        pill.setPaddingRelative(ui.dp(8f), ui.dp(6), ui.dp(8f), ui.dp(6));
        pill.setFocusable(true);
        pill.setClickable(true);
        pill.setAccessibilityDelegate(NativeUi.buttonAccessibility());
        ui.pressFeedback(pill, .97f);
        pill.setOnClickListener(v -> { if (onTap != null) onTap.run(); });
        return pill;
    }
    private static String shortToolFilterName(String key) {
        if ("claude".equals(key)) return "Claude";
        if ("codex".equals(key)) return "Codex";
        if ("antigravity".equals(key)) return "Antigravity";
        return "全部";
    }
    private void addTaskSearchAffordance(LinearLayout filters) {
        LinearLayout action = ui.row();
        action.setBackground(ui.ripple(ui.surface, 16));
        action.setPaddingRelative(ui.dp(13), ui.dp(8), ui.dp(8), ui.dp(8));
        action.setMinimumHeight(ui.dp(38));
        NativeUi.Icon icon = (NativeUi.Icon) ui.icon("search", 16);
        icon.setInk(ui.muted);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        action.addView(icon);
        taskSearchAffordanceLabel = ui.text("", 13f, false);
        taskSearchAffordanceLabel.setTypeface(ui.medium);
        taskSearchAffordanceLabel.setSingleLine(true);
        taskSearchAffordanceLabel.setEllipsize(android.text.TextUtils.TruncateAt.END);
        taskSearchAffordanceLabel.setGravity(Gravity.CENTER_VERTICAL);
        taskSearchAffordanceLabel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams label = new LinearLayout.LayoutParams(0, -2, 1);
        label.setMarginStart(ui.dp(8)); action.addView(taskSearchAffordanceLabel, label);
        View clearChip = ui.iconButton("close", "清除搜索词", () -> {
            if (taskSearchInput != null) taskSearchInput.setText("");
            else { taskQuery = ""; updateSearchToggle(); updateWorkspace(); }
        });
        clearChip.setMinimumWidth(ui.dp(28));
        clearChip.setMinimumHeight(ui.dp(28));
        clearChip.setLayoutParams(new LinearLayout.LayoutParams(ui.dp(28), ui.dp(28)));
        action.addView(clearChip);
        action.setOnClickListener(v -> { ui.tickHaptic(v); focusOrExpandTaskSearch(); });
        action.setFocusable(true);
        action.setAccessibilityDelegate(NativeUi.buttonAccessibility());
        action.setVisibility(View.GONE);
        LinearLayout.LayoutParams row = wrap(); row.bottomMargin = ui.dp(8); filters.addView(action, row);
        taskSearchAffordance = action;
        updateSearchToggle();
    }
    private TextView taskFilterButton(boolean source) {
        TextView button = ui.text("", 13f, false);
        button.setTypeface(ui.medium);
        ui.applyControlSpacing(button);
        button.setSingleLine(true);
        button.setEllipsize(android.text.TextUtils.TruncateAt.END);
        button.setTextColor(ui.text);
        button.setMinHeight(ui.dp(34));
        button.setGravity(Gravity.CENTER);
        button.setPaddingRelative(ui.dp(12), ui.dp(6.5f), ui.dp(12), ui.dp(6.5f));
        button.setBackground(ui.ripple(ui.soft, 17));
        button.setFocusable(true);
        button.setClickable(true);
        button.setAccessibilityDelegate(NativeUi.buttonAccessibility());
        ui.pressFeedback(button, .97f);
        button.setOnClickListener(v -> { ui.tickHaptic(v); showTaskFilterSheet(button, source); });
        return button;
    }
    private void updateTaskFilterLabels() {
        boolean byProject = isProjectView();
        if (taskScopeFilter != null) {
            int scopeIdx = filterIndex(TASK_SCOPES, scope);
            String fullScopeLabel = MonitorI18n.tr(TASK_SCOPE_LABELS[scopeIdx]);
            taskScopeFilter.setText(fullScopeLabel + "\u00a0▾");
            taskScopeFilter.setContentDescription(fullScopeLabel);
            boolean highlighted = !"active".equals(scope);
            taskScopeFilter.setTextColor(highlighted ? ui.text : ui.muted);
            taskScopeFilter.setTypeface(highlighted ? ui.medium : ui.regular);
            taskScopeFilter.setBackground(ui.ripple(ui.soft, 17));
        }
        if (taskViewModePill != null) {
            taskViewModePill.setVisibility(View.VISIBLE);
            taskViewModePill.setText(MonitorI18n.tr("按项目"));
            taskViewModePill.setSelected(byProject);
            taskViewModePill.setContentDescription(MonitorI18n.tr(byProject ? "按项目" : "列表"));
            if (byProject) {
                taskViewModePill.setTextColor(ui.isMaterial ? ui.onAccent : (ui.dark ? ui.bg : Color.WHITE));
                taskViewModePill.setTypeface(ui.medium);
                taskViewModePill.setBackground(ui.ripple(ui.isMaterial ? ui.accent : ui.text, 17));
            } else {
                taskViewModePill.setTextColor(ui.muted);
                taskViewModePill.setTypeface(ui.regular);
                taskViewModePill.setBackground(ui.ripple(ui.soft, 17));
            }
        }
        if (taskSourcePills != null) {
            String activeTool = NativeScreenPolicy.tool(tool);
            for (int i = 0; i < TASK_SOURCES.length && i < taskSourcePills.length; i++) {
                String key = TASK_SOURCES[i];
                TextView pill = taskSourcePills[i];
                if (pill == null) continue;
                boolean selected = key.equals(activeTool);
                String text = MonitorI18n.tr(shortToolFilterName(key));
                if (!android.text.TextUtils.equals(pill.getText(), text)) pill.setText(text);
                pill.setSelected(selected);
                String countDesc = (taskSourceCounts != null && i < taskSourceCounts.length && snapshot != null)
                        ? (" (" + taskSourceCounts[i] + ")") : "";
                pill.setContentDescription(MonitorI18n.tr(NativeScreenPolicy.toolLabel(key)) + countDesc);
                if (selected) {
                    pill.setTextColor(ui.isMaterial ? ui.onAccent : (ui.dark ? ui.bg : Color.WHITE));
                    pill.setTypeface(ui.medium);
                    pill.setBackground(ui.ripple(ui.isMaterial ? ui.accent : ui.text, 15));
                } else {
                    pill.setTextColor(ui.muted);
                    pill.setTypeface(ui.regular);
                    pill.setBackground(ui.ripple(Color.TRANSPARENT, 15));
                }
            }
        }
    }
    private static int filterIndex(String[] keys, String selected) {
        for (int i = 0; i < keys.length; i++) if (keys[i].equals(selected)) return i;
        return 0;
    }
    private static void bindTaskFilterLabel(TextView button, String label) {
        if (!android.text.TextUtils.equals(button.getContentDescription(), label)) {
            button.setText(label + "\u00a0▾");
            button.setContentDescription(label);
        }
    }
    private void showTaskFilterSheet(TextView anchor, boolean source) {
        if (!visible || isFinishing() || isDestroyed() || !page.equals("tasks") || loadedToken.isEmpty()
                || anchor != (source ? taskSourceFilter : taskScopeFilter)) return;
        dismissTaskFilterSheet();
        final long requestedPage = pageEpoch;
        String[] keys = source ? TASK_SOURCES : TASK_SCOPES;
        int selected = filterIndex(keys, source ? tool : scope);
        LivePresentationSheet dialog = new LivePresentationSheet(this, source ? "任务来源" : "任务状态与视图", "关闭筛选");
        taskFilterSheet = dialog;
        for (int i = 0; i < keys.length; i++) {
            final String key = keys[i];
            String count = source && taskSourceCounts != null && i < taskSourceCounts.length
                    ? Integer.toString(taskSourceCounts[i]) : "";
            dialog.choice(source ? NativeScreenPolicy.toolLabel(key) : TASK_SCOPE_LABELS[i], count, i == selected, () -> {
                if (!visible || !samePage(requestedPage) || taskFilterSheet != dialog
                        || anchor != (source ? taskSourceFilter : taskScopeFilter)
                        || key.equals(source ? tool : scope)) return;
                if (source) { tool = key; filterInitialized = true; }
                else scope = key;
                saveFilters();
                updateTaskFilterLabels();
                updateWorkspace();
                if (list != null) list.setSelection(0);
                if (source) persistFilter();
            });
        }
        if (!source) {
            dialog.note("排列方式");
            final boolean byProj = "projects".equals(viewMode);
            dialog.choice("平铺会话列表", "", !byProj, () -> {
                if (!visible || !samePage(requestedPage) || taskFilterSheet != dialog || !byProj) return;
                viewMode = "sessions";
                saveFilters();
                updateTaskFilterLabels();
                if (list != null && taskAdapter != null) {
                    list.setAdapter(taskAdapter);
                    list.setSelection(0);
                }
                updateWorkspace();
            });
            dialog.choice("按项目聚合母卡", "", byProj, () -> {
                if (!visible || !samePage(requestedPage) || taskFilterSheet != dialog || byProj) return;
                viewMode = "projects";
                saveFilters();
                updateTaskFilterLabels();
                if (list != null && projectAdapter != null) {
                    list.setAdapter(projectAdapter);
                    list.setSelection(0);
                }
                updateWorkspace();
            });
        }
        dialog.setOnDismissListener(ignored -> { if (taskFilterSheet == dialog) taskFilterSheet = null; });
        try { dialog.show(); }
        catch (RuntimeException failure) { dismissTaskFilterSheet(); notice("暂时无法打开筛选，请重试"); }
    }
    private void dismissTaskFilterSheet() {
        if (taskFilterSheet == null) return;
        LivePresentationSheet dialog = taskFilterSheet;
        taskFilterSheet = null;
        dialog.dismiss();
    }
    private void showPendingTasksSheet() {
        if (!visible || isFinishing() || isDestroyed() || !page.equals("tasks") || loadedToken.isEmpty()) return;
        java.util.List<JSONObject> pending = NativeWorkbenchOverview.pendingTasks(snapshot, stale());
        if (pending.isEmpty()) { notice("当前没有待处理的任务"); return; }
        dismissTaskPendingSheet();
        final long requestedPage = pageEpoch;
        LivePresentationSheet dialog = new LivePresentationSheet(this, "待处理 · " + pending.size(), "关闭待处理列表");
        taskPendingSheet = dialog;
        if (!"all".equals(tool) || !"all".equals(scope) || NativeTaskSearchPolicy.isSearching(taskQuery)) {
            dialog.note("列出所有在线电脑上等你批准或回复选项的任务；直接进入处理不会改动当前工作台筛选");
        }
        LinearLayout listColumn = ui.column();
        for (int i = 0; i < pending.size(); i++) {
            final JSONObject item = pending.get(i);
            final String id = item.optString("id");
            JSONObject computer = findDevice(item.optString("device_id"));
            View row = NativePages.pendingTaskRow(ui, item, computer, () -> {
                if (!visible || !samePage(requestedPage)) return;
                dismissTaskPendingSheet();
                openPendingTask(id);
            });
            LinearLayout.LayoutParams rowParams = wrap();
            if (i + 1 < pending.size()) rowParams.bottomMargin = ui.dp(10);
            listColumn.addView(row, rowParams);
        }
        dialog.body(listColumn);
        dialog.setOnDismissListener(ignored -> { if (taskPendingSheet == dialog) taskPendingSheet = null; });
        try { dialog.show(); }
        catch (RuntimeException failure) { dismissTaskPendingSheet(); notice("暂时无法打开待处理列表，请重试"); }
    }
    private void dismissTaskPendingSheet() {
        if (taskPendingSheet == null) return;
        LivePresentationSheet dialog = taskPendingSheet;
        taskPendingSheet = null;
        dialog.dismiss();
    }
    private void dismissDevPreviewSheet() {
        if (devPreviewSheet == null) return;
        LivePresentationSheet dialog = devPreviewSheet;
        devPreviewSheet = null;
        dialog.dismiss();
    }
    private void dismissTaskMoreSheet() {
        if (taskMoreSheet == null) return;
        LivePresentationSheet dialog = taskMoreSheet;
        taskMoreSheet = null;
        dialog.dismiss();
    }
    private void dismissStreamDepthSheet() {
        if (streamDepthSheet == null) return;
        LivePresentationSheet dialog = streamDepthSheet;
        streamDepthSheet = null;
        dialog.dismiss();
    }
    private void showStreamDepthSheet() {
        if (!visible || isFinishing() || isDestroyed() || loadedToken.isEmpty()) return;
        dismissStreamDepthSheet();
        final long requestedPage = pageEpoch;
        String current = streamDepth();
        LivePresentationSheet dialog = new LivePresentationSheet(this, "会话流展示深度", "关闭深度选择");
        streamDepthSheet = dialog;
        dialog.note("控制手机端会话流默认加载的输出详略；在轻量精选下，任意单条长输出依然可以点按展开全文");
        dialog.choice("轻量精选", "推荐 · 秒开折叠", "light".equals(current), () -> {
            if (!visible || !samePage(requestedPage) || "light".equals(streamDepth())) return;
            saveStreamDepthPreference("light");
        });
        dialog.choice("完整原始", "长输出与代码片段", "full".equals(current), () -> {
            if (!visible || !samePage(requestedPage) || "full".equals(streamDepth())) return;
            saveStreamDepthPreference("full");
        });
        dialog.setOnDismissListener(ignored -> { if (streamDepthSheet == dialog) streamDepthSheet = null; });
        try { dialog.show(); }
        catch (RuntimeException ignored) { dismissStreamDepthSheet(); }
    }
    private void showTaskMoreSheet() {
        if (!visible || isFinishing() || isDestroyed() || !page.equals("task") || loadedToken.isEmpty()) return;
        JSONObject task = findTask(selectedId);
        if (task == null) return;
        JSONObject device = findDevice(task.optString("device_id"));
        dismissTaskMoreSheet();
        LivePresentationSheet dialog = new LivePresentationSheet(this, "任务操作", "关闭任务操作");
        taskMoreSheet = dialog;
        boolean activeTrack = selectedId.equals(TrackingService.trackedId);
        boolean runnable = !stale() && device != null
                && TrackingPolicy.confirmedRunning(true, task.optBoolean("archived"), device.optBoolean("online"), task.optString("status"));
        if (activeTrack || runnable) {
            dialog.action(activeTrack ? "停止系统实况跟踪" : "开启系统实况跟踪", () -> {
                if (selectedId.equals(TrackingService.trackedId)) {
                    TrackingService.requestStop(this, TrackingService.generation);
                    updateTracking();
                } else {
                    chooseTrackingDuration(selectedId, loadedToken, ++actionRevision);
                }
            });
        }
        if (isStreamSupportedTool(task.optString("tool")) && syncOutput()) {
            String depthLabel = "full".equals(streamDepth()) ? "完整原始" : "轻量精选";
            dialog.action("会话流深度（当前：" + depthLabel + "）", this::showStreamDepthSheet);
        }
        if (canHandoffTask(task, device)) {
            final String handoffTaskId = selectedId;
            dialog.action("跨工具接力转交…", () -> openHandoffSheet(handoffTaskId));
        }
        if (workspaceActionsCard != null && claudeChangesScroll != null) {
            dialog.action("一键跑测与 Git 检查点…", () -> {
                claudeTaskTab = "changes";
                syncClaudeTaskTabVisibility();
            });
        }
        if (taskResults != null || taskStreamView != null) {
            dialog.action(taskStreamView != null ? "刷新会话流与状态" : "刷新最终结果与状态", () -> {
                if (taskStreamView != null) taskStreamView.refreshNow();
                if (taskResults != null) taskResults.refreshNow();
            });
        }
        if (device != null) {
            final String devId = task.optString("device_id");
            dialog.action("查看所属电脑（" + device.optString("name", "电脑") + "）", () -> navigate("device", devId));
        }
        final String tid = selectedId;
        dialog.action(task.optBoolean("archived") ? "恢复此任务" : "归档此任务", () -> {
            JSONObject current = findTask(tid);
            if (current != null) archive(current);
        });
        dialog.setOnDismissListener(ignored -> { if (taskMoreSheet == dialog) taskMoreSheet = null; });
        try { dialog.show(); }
        catch (RuntimeException ignored) { dismissTaskMoreSheet(); }
    }
    private void dismissNewTaskSheet() {
        if (newTaskSheet == null) return;
        NativeNewTaskSheet dialog = newTaskSheet;
        newTaskSheet = null;
        dialog.dismiss();
    }
    private boolean canHandoffTask(JSONObject task, JSONObject computer) {
        if (stale() || task == null || computer == null || !computer.optBoolean("online")) return false;
        java.util.List<String> tools = NativeNewTaskSheet.parseTools(computer.optJSONArray("supported_tools"));
        java.util.List<NativeNewTaskSheet.ProjectOption> projects = NativeNewTaskSheet.parseProjects(computer.optJSONArray("projects"));
        if (tools.isEmpty() || projects.isEmpty()) return false;
        String currentTool = task.optString("tool", "");
        for (String candidate : tools) {
            if (!candidate.equals(currentTool)) return true;
        }
        return false;
    }
    private void bindTaskHandoffAction(JSONObject task, JSONObject computer) {
        if (taskResults == null) return;
        if (canHandoffTask(task, computer)) {
            final String tid = task.optString("id", selectedId);
            taskResults.setOnHandoffRequested(() -> openHandoffSheet(tid));
        } else {
            taskResults.setOnHandoffRequested(null);
        }
    }
    private boolean handoffLoading;
    private void openHandoffSheet(String taskId) {
        if (!visible || isFinishing() || isDestroyed() || loadedToken.isEmpty() || handoffLoading || taskId == null || taskId.isEmpty()) return;
        java.util.List<NativeNewTaskSheet.DeviceOption> eligible = NativeNewTaskSheet.eligibleDevices(snapshot, stale());
        if (eligible.isEmpty()) {
            notice(NativeNewTaskSheet.emptyEligibilityHint(snapshot, stale()));
            return;
        }
        final String path = NativeApi.taskPath("handoff", taskId);
        if (path.isEmpty()) {
            notice("任务标识无效，无法发起转交");
            return;
        }
        handoffLoading = true;
        notice("正在提取会话上下文与实时额度建议…");
        final String token = loadedToken;
        final long epoch = sessionEpoch;
        worker.execute(() -> {
            JSONObject handoff = null;
            NativeApi.Failure err = null;
            try {
                handoff = NativeApi.call("GET", path, null, token);
            } catch (NativeApi.Failure failure) {
                err = failure;
            }
            final JSONObject payload = handoff;
            final NativeApi.Failure failure = err;
            handler.post(() -> {
                handoffLoading = false;
                if (!valid(token, epoch) || !visible || isFinishing() || isDestroyed()) return;
                if (failure != null || payload == null) {
                    if (failure != null && (failure.status == 401 || failure.status == 403)) {
                        invalidate(token);
                        return;
                    }
                    notice(failure != null ? failure.getMessage() : "暂时无法生成跨工具转交上下文");
                    return;
                }
                java.util.List<NativeNewTaskSheet.DeviceOption> currentEligible = NativeNewTaskSheet.eligibleDevices(snapshot, stale());
                if (currentEligible.isEmpty()) {
                    notice(NativeNewTaskSheet.emptyEligibilityHint(snapshot, stale()));
                    return;
                }
                dismissNewTaskSheet();
                JSONObject usageObj = snapshot == null ? null : snapshot.optJSONObject("usage");
                NativeNewTaskSheet dialog = NativeNewTaskSheet.forHandoff(
                        this, ui, currentEligible, usageObj, payload, token, new NativeNewTaskSheet.Host() {
                            @Override public boolean connected() { return valid(token, epoch) && visible; }
                            @Override public void refreshNow() { nextSnapshot = 0; fetchSnapshot(); }
                            @Override public void openCreatedTask(String createdId) {
                                newTaskSheet = null;
                                if (createdId != null && !createdId.isEmpty() && valid(token, epoch)) {
                                    focusPendingOnOpen = true;
                                    navigate("task", createdId);
                                }
                            }
                            @Override public void notice(String message) { if (visible) MainActivity.this.notice(message); }
                        });
                newTaskSheet = dialog;
                try { dialog.show(); }
                catch (RuntimeException e) { dismissNewTaskSheet(); notice("暂时无法打开跨工具转交面板，请重试"); }
            });
        });
    }
    private void showNewTaskSheet(String preferredDeviceId) {
        showNewTaskSheet(preferredDeviceId, "");
    }
    private void showNewTaskSheet(String preferredDeviceId, String preferredProjectId) {
        if (!visible || isFinishing() || isDestroyed() || loadedToken.isEmpty()) return;
        java.util.List<NativeNewTaskSheet.DeviceOption> eligible = NativeNewTaskSheet.eligibleDevices(snapshot, stale());
        if (eligible.isEmpty()) {
            notice(NativeNewTaskSheet.emptyEligibilityHint(snapshot, stale()));
            return;
        }
        dismissNewTaskSheet();
        final String token = loadedToken;
        final long epoch = sessionEpoch;
        JSONObject usageObj = snapshot == null ? null : snapshot.optJSONObject("usage");
        NativeNewTaskSheet dialog = new NativeNewTaskSheet(this, ui, eligible, preferredDeviceId, preferredProjectId, usageObj, token, new NativeNewTaskSheet.Host() {
            @Override public boolean connected() { return valid(token, epoch) && visible; }
            @Override public void refreshNow() { nextSnapshot = 0; fetchSnapshot(); }
            @Override public void openCreatedTask(String taskId) {
                newTaskSheet = null;
                if (taskId != null && !taskId.isEmpty() && valid(token, epoch)) {
                    focusPendingOnOpen = true;
                    navigate("task", taskId);
                }
            }
            @Override public void notice(String message) { if (visible) MainActivity.this.notice(message); }
        });
        newTaskSheet = dialog;
        try { dialog.show(); }
        catch (RuntimeException failure) { dismissNewTaskSheet(); notice("暂时无法打开新建任务，请重试"); }
    }
    private void openDevPreviewUrl(String url) {
        if (url == null || !url.startsWith("http://")) { notice("预览地址格式无效"); return; }
        try {
            Uri uri = Uri.parse(url);
            String host = uri.getHost();
            int port = uri.getPort();
            if (NativeDevPreviewPolicy.validHost(host).isEmpty() || port < 1024 || port > 65535) {
                notice("预览地址未通过局域网/Tailscale 安全校验");
                return;
            }
            Intent intent = new Intent(Intent.ACTION_VIEW, uri);
            intent.addCategory(Intent.CATEGORY_BROWSABLE);
            startActivity(intent);
        } catch (Exception unavailable) {
            notice("无法打开系统浏览器预览此地址");
        }
    }
    private void copyPlainText(String label, String text) {
        try {
            ClipboardManager cm = getSystemService(ClipboardManager.class);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText(label, text));
                notice("已复制：" + text);
            }
        } catch (RuntimeException ignored) { }
    }
    private void showDevPreviewOptions(NativeDevPreviewPolicy.PreviewItem item, boolean canFillReply) {
        if (!visible || isFinishing() || isDestroyed() || item == null) return;
        dismissDevPreviewSheet();
        LivePresentationSheet dialog = new LivePresentationSheet(this, "开发服务预览 " + item.badge, "关闭预览选项");
        devPreviewSheet = dialog;
        dialog.note(item.subtitle);
        if (item.networkReachable()) {
            for (String url : item.urls) {
                dialog.action("在浏览器打开 " + url, () -> openDevPreviewUrl(url));
            }
            dialog.action("复制预览链接", () -> copyPlainText("预览链接", item.primaryUrl));
        } else if (item.loopbackOnly()) {
            if (canFillReply && taskResults != null) {
                dialog.action("填入「改为监听 0.0.0.0」指令", () -> {
                    if (taskResults == null || !taskResults.prefillReply(item.bindFixPrompt)) {
                        copyPlainText("监听修改指令", item.bindFixPrompt);
                    }
                });
            }
            dialog.action("复制修改监听参数提示", () -> copyPlainText("监听修改指令", item.bindFixPrompt));
        }
        dialog.setOnDismissListener(ignored -> { if (devPreviewSheet == dialog) devPreviewSheet = null; });
        try { dialog.show(); }
        catch (RuntimeException ignored) { dismissDevPreviewSheet(); }
    }
    private void bindDevPreviewSection(LinearLayout container, boolean isTaskPage, JSONObject task, JSONObject computer) {
        if (container == null) return;
        java.util.List<NativeDevPreviewPolicy.PreviewItem> items = NativeDevPreviewPolicy.itemsFor(task, computer, stale());
        StringBuilder sigBuilder = new StringBuilder();
        for (NativeDevPreviewPolicy.PreviewItem item : items) {
            sigBuilder.append(item.port).append('|').append(item.bindScope).append('|')
                    .append(item.process).append('|').append(item.primaryUrl).append('|').append(item.urls.size()).append(';');
        }
        String nextSig = sigBuilder.toString();
        if (isTaskPage && taskResults != null) {
            java.util.List<NativeTaskResults.QuickChip> chips = new java.util.ArrayList<>();
            for (NativeDevPreviewPolicy.PreviewItem item : items) {
                if (item.loopbackOnly() && !item.bindFixPrompt.isEmpty()) {
                    chips.add(new NativeTaskResults.QuickChip("开放 :" + item.port + " 供手机预览", item.bindFixPrompt));
                }
            }
            taskResults.setQuickChips(chips);
        }

        String prevSig = isTaskPage ? taskPreviewSignature : devicePreviewSignature;
        if (nextSig.equals(prevSig)) return;
        if (isTaskPage) taskPreviewSignature = nextSig; else devicePreviewSignature = nextSig;

        container.removeAllViews();
        if (items.isEmpty()) {
            container.setVisibility(View.GONE);
            return;
        }
        container.setVisibility(View.VISIBLE);

        if (isTaskPage) {
            View topRule = new View(this);
            topRule.setBackgroundColor(ui.line);
            LinearLayout.LayoutParams ruleLp = new LinearLayout.LayoutParams(-1, Math.max(1, ui.dp(0.6f)));
            ruleLp.topMargin = ui.dp(12);
            ruleLp.bottomMargin = ui.dp(10);
            container.addView(topRule, ruleLp);

            for (int i = 0; i < items.size(); i++) {
                final NativeDevPreviewPolicy.PreviewItem item = items.get(i);
                LinearLayout bar = ui.row();
                bar.setGravity(Gravity.CENTER_VERTICAL);
                bar.setBackground(ui.rounded(ui.soft, 14));
                bar.setPaddingRelative(ui.dp(12), ui.dp(9), ui.dp(10), ui.dp(9));
                NativeUi.Icon globe = (NativeUi.Icon) ui.icon("globe", 17);
                globe.setInk(item.loopbackOnly() ? ui.warning : ui.accent);
                bar.addView(globe);

                LinearLayout infoCol = ui.column();
                LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(0, -2, 1);
                infoLp.setMarginStart(ui.dp(8));
                infoLp.setMarginEnd(ui.dp(8));
                TextView line1 = ui.text("本地预览 " + item.badge + (item.process.isEmpty() ? "" : " (" + item.process + ")"), 13, true);
                line1.setSingleLine(true);
                line1.setEllipsize(android.text.TextUtils.TruncateAt.END);
                infoCol.addView(line1, wrap());
                TextView line2 = ui.text(item.subtitle, 11, false);
                line2.setSingleLine(true);
                line2.setEllipsize(android.text.TextUtils.TruncateAt.END);
                line2.setTextColor(item.loopbackOnly() ? ui.warning : ui.muted);
                infoCol.addView(line2, wrap());
                bar.addView(infoCol, infoLp);

                TextView actionPill = ui.button(item.networkReachable() ? "打开预览" : "选项", item.networkReachable(), () -> {
                    if (item.networkReachable()) openDevPreviewUrl(item.primaryUrl);
                    else showDevPreviewOptions(item, true);
                });
                actionPill.setMinHeight(ui.dp(34));
                actionPill.setPadding(ui.dp(12), ui.dp(6), ui.dp(12), ui.dp(6));
                actionPill.setTextSize(12);
                bar.addView(actionPill, new LinearLayout.LayoutParams(-2, -2));

                if (item.networkReachable()) {
                    bar.setOnLongClickListener(v -> { showDevPreviewOptions(item, true); return true; });
                }
                LinearLayout.LayoutParams barLp = wrap();
                if (i > 0) barLp.topMargin = ui.dp(8);
                container.addView(bar, barLp);
            }
            return;
        }

        LinearLayout card = ui.card();
        LinearLayout headerRow = ui.row();
        NativeUi.Icon globe = (NativeUi.Icon) ui.icon("globe", 18);
        globe.setInk(ui.accent);
        headerRow.addView(globe);
        TextView heading = ui.heading("本地开发预览", 15);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(0, -2, 1);
        hp.setMarginStart(ui.dp(8));
        headerRow.addView(heading, hp);
        card.addView(headerRow, wrap());

        for (int i = 0; i < items.size(); i++) {
            final NativeDevPreviewPolicy.PreviewItem item = items.get(i);
            card.addView(ui.space(i == 0 ? 10 : 12));
            TextView sub = ui.text(item.subtitle, 13);
            sub.setTextColor(item.loopbackOnly() ? ui.warning : ui.muted);
            card.addView(sub, wrap());
            card.addView(ui.space(8));
            LinearLayout actions = ui.row();
            TextView mainBtn = ui.button(item.buttonLabel, item.networkReachable(), () -> {
                if (item.networkReachable()) openDevPreviewUrl(item.primaryUrl);
                else showDevPreviewOptions(item, isTaskPage);
            });
            mainBtn.setMinHeight(ui.dp(42));
            mainBtn.setTextSize(14);
            actions.addView(mainBtn, new LinearLayout.LayoutParams(0, -2, 1));
            if (item.urls.size() > 1 || item.loopbackOnly() || item.networkReachable()) {
                TextView more = ui.quietButton(item.urls.size() > 1 ? "切换地址" : "更多", () -> showDevPreviewOptions(item, isTaskPage));
                LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-2, -2);
                mp.setMarginStart(ui.dp(6));
                actions.addView(more, mp);
            }
            card.addView(actions, wrap());
        }
        LinearLayout.LayoutParams cardParams = wrap();
        cardParams.topMargin = ui.dp(12);
        container.addView(card, cardParams);
    }
    private void openPendingTask(String taskId) {
        if (taskId == null || taskId.isEmpty()) return;
        focusPendingOnOpen = true;
        navigate("task", taskId);
    }
    private void resetAllTaskFilters() {
        if (!visible || loadedToken.isEmpty()) return;
        tool = "all";
        scope = "all";
        taskQuery = "";
        filterInitialized = true;
        if (taskSearchInput != null && taskSearchInput.length() > 0) taskSearchInput.setText("");
        if (taskSearchExpanded) setTaskSearchExpanded(false, false);
        saveFilters();
        updateTaskFilterLabels();
        persistFilter();
        listPositions.remove(pageKey());
        workbenchHeaderScroll = 0;
        updateWorkspace();
        if (list != null) list.setSelection(0);
    }
    private void buildTaskSearch(LinearLayout filters) {
        taskSearchPanel = ui.column();
        taskSearchPanel.setPadding(ui.dp(20), ui.dp(4), ui.dp(20), ui.dp(6));
        LinearLayout row = ui.row(); row.setBackground(ui.bordered(ui.surface, 16)); row.setPadding(ui.dp(4), 0, ui.dp(2), 0);
        View searchIcon = ui.icon("search", 20); LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)); iconParams.leftMargin = ui.dp(10); row.addView(searchIcon, iconParams);
        final EditText field = input("搜索任务、项目或电脑", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        taskSearchInput = field; field.setSingleLine(true); field.setSaveEnabled(false); field.setBackgroundColor(Color.TRANSPARENT);
        field.setMinHeight(ui.dp(50)); field.setPadding(ui.dp(10), ui.dp(10), ui.dp(4), ui.dp(10)); field.setTextSize(15);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        field.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(NativeTaskSearchPolicy.MAX_QUERY_LENGTH)});
        field.setContentDescription("搜索任务、项目或电脑"); field.setText(taskQuery);
        row.addView(field, new LinearLayout.LayoutParams(0, -2, 1));
        taskSearchClear = ui.iconButton("close", "清空搜索", () -> { if (taskSearchInput == field) field.setText(""); });
        taskSearchClear.setVisibility(taskQuery.isEmpty() ? View.INVISIBLE : View.VISIBLE); row.addView(taskSearchClear);
        taskSearchPanel.addView(row, wrap()); taskSearchPanel.setVisibility(taskSearchExpanded ? View.VISIBLE : View.GONE); pageHeader.addView(taskSearchPanel, pageHeader.indexOfChild(pageRule), wrap());
        taskSearchSummary = ui.text("", 12); taskSearchSummary.setTextColor(ui.muted);
        taskSearchSummary.setPadding(ui.dp(4), ui.dp(10), ui.dp(4), ui.dp(6)); taskSearchSummary.setSingleLine(true); taskSearchSummary.setEllipsize(android.text.TextUtils.TruncateAt.END);
        taskSearchSummary.setVisibility(View.GONE); taskSearchSummary.setMinHeight(ui.dp(48)); taskSearchSummary.setBackground(ui.ripple(Color.TRANSPARENT, 10));
        taskSearchSummary.setOnClickListener(v -> focusOrExpandTaskSearch()); taskSearchSummary.setAccessibilityDelegate(NativeUi.buttonAccessibility()); filters.addView(taskSearchSummary, wrap());
        final long searchSession = sessionEpoch, searchPage = pageEpoch;
        field.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            public void onTextChanged(CharSequence text, int start, int before, int count) { }
            public void afterTextChanged(Editable text) {
                if (taskSearchInput != field || !page.equals("tasks") || loadedToken.isEmpty()
                        || sessionEpoch != searchSession || pageEpoch != searchPage) return;
                taskQuery = NativeTaskSearchPolicy.boundedQuery(text.toString());
                updateSearchToggle();
                taskSearchClear.setVisibility(taskQuery.isEmpty() ? View.INVISIBLE : View.VISIBLE);
                // Search owns only the displayed rows, never a network read or saved server preference.
                listPositions.remove(pageKey()); workbenchHeaderScroll = 0; updateWorkspace(); if (list != null) list.setSelection(0);
            }
        });
        field.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH || taskSearchInput != field) return false;
            hideTaskSearchKeyboard(); return true;
        });
    }
    private void updateSearchToggle() {
        if (taskSearchToggle == null) return;
        boolean filtered = NativeTaskSearchPolicy.isSearching(taskQuery);
        ui.setHeaderIconSelected(taskSearchToggle, taskSearchExpanded || filtered);
        taskSearchToggle.setContentDescription(taskSearchExpanded ? "收起搜索，保留当前关键词"
                : filtered ? "展开搜索，当前关键词：" + taskQuery : "展开搜索");
        if (Build.VERSION.SDK_INT >= 30) taskSearchToggle.setStateDescription(taskSearchExpanded ? "已展开" : "已收起");
        if (heroSearchButton != null) {
            boolean activeHero = taskSearchExpanded || filtered;
            heroSearchButton.setBackground(ui.ripple(activeHero ? ui.soft : Color.TRANSPARENT, 19));
            if (heroSearchButton instanceof NativeUi.Icon) {
                ((NativeUi.Icon) heroSearchButton).setInk(activeHero ? ui.accent : ui.text);
            }
        }
        if (taskSearchAffordance != null) {
            boolean showChip = filtered && !taskSearchExpanded;
            taskSearchAffordance.setVisibility(showChip ? View.VISIBLE : View.GONE);
            if (showChip) {
                String label = "筛选词：" + taskQuery;
                if (!android.text.TextUtils.equals(taskSearchAffordanceLabel.getText(), label)) taskSearchAffordanceLabel.setText(label);
                taskSearchAffordanceLabel.setTextColor(ui.text);
                taskSearchAffordance.setContentDescription("编辑搜索，当前关键词：" + taskQuery);
            }
        }
    }
    private void focusOrExpandTaskSearch() {
        if (taskSearchExpanded) focusTaskSearch(taskSearchInput);
        else setTaskSearchExpanded(true, true);
    }
    private void focusTaskSearch(EditText field) {
        if (field == null || taskSearchInput != field || !taskSearchExpanded || !visible || !field.requestFocus()) return;
        field.post(() -> {
            if (taskSearchInput != field || !taskSearchExpanded || !visible || !field.hasFocus()) return;
            InputMethodManager keyboard = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (keyboard != null) keyboard.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT);
        });
    }
    private void cancelSearchAnimation() {
        if (taskSearchAnimation != null) { taskSearchAnimation.removeAllListeners(); taskSearchAnimation.removeAllUpdateListeners(); taskSearchAnimation.cancel(); taskSearchAnimation = null; }
    }
    private void setTaskSearchExpanded(boolean expanded, boolean userAction) {
        if (taskSearchPanel == null || taskSearchInput == null || !page.equals("tasks")) return;
        final LinearLayout panel = taskSearchPanel; final EditText field = taskSearchInput;
        int fromHeight = panel.getVisibility() == View.VISIBLE ? panel.getHeight() : 0;
        cancelSearchAnimation(); taskSearchExpanded = expanded; updateSearchToggle();
        if (!expanded) hideTaskSearchKeyboard();
        panel.setVisibility(View.VISIBLE);
        int width = ((View) panel.getParent()).getWidth() - ((View) panel.getParent()).getPaddingLeft() - ((View) panel.getParent()).getPaddingRight();
        if (width > 0) panel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int targetHeight = expanded ? panel.getMeasuredHeight() : 0;
        Runnable complete = () -> {
            if (taskSearchPanel != panel || taskSearchExpanded != expanded) return;
            panel.getLayoutParams().height = ViewGroup.LayoutParams.WRAP_CONTENT; panel.setAlpha(1f); panel.setVisibility(expanded ? View.VISIBLE : View.GONE); panel.requestLayout();
            updateIntegratedHeader();
            if (expanded && userAction) focusTaskSearch(field);
        };
        if (!ui.motionEnabled() || width <= 0 || fromHeight == targetHeight) complete.run();
        else {
            taskSearchAnimation = android.animation.ValueAnimator.ofInt(fromHeight, targetHeight); taskSearchAnimation.setDuration(190);
            taskSearchAnimation.setInterpolator(new android.view.animation.DecelerateInterpolator());
            taskSearchAnimation.addUpdateListener(value -> { panel.getLayoutParams().height = (Integer) value.getAnimatedValue(); panel.requestLayout(); });
            taskSearchAnimation.addListener(new android.animation.AnimatorListenerAdapter() { @Override public void onAnimationEnd(android.animation.Animator animation) { taskSearchAnimation = null; complete.run(); } });
            taskSearchAnimation.start();
        }
        updateIntegratedHeader();
        updateWorkspace();
    }
    private void hideTaskSearchKeyboard() {
        pendingTaskSearchFocus = null;
        if (taskSearchInput == null) return;
        InputMethodManager keyboard = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(taskSearchInput.getWindowToken(), 0);
        taskSearchInput.clearFocus();
    }
    private void restoreTaskSearchFocus() {
        final EditText field = taskSearchInput;
        if (pendingTaskSearchFocus == null || field == null) return;
        int[] selection = pendingTaskSearchFocus.take(page, taskSearchExpanded, tokenFingerprint(loadedToken),
                pageEpoch, visible && !isFinishing() && !isDestroyed(), hasWindowFocus(), field.length());
        if (!pendingTaskSearchFocus.pending()) pendingTaskSearchFocus = null;
        // Restore editing focus/selection, not an unconditional request to open the IME.
        if (selection != null && field.requestFocus()) field.setSelection(selection[0], selection[1]);
    }
    private NativePages.TaskCallbacks taskCallbacks() { return new NativePages.TaskCallbacks() { public void open(JSONObject task) { navigate("task", task.optString("id")); } public void archive(JSONObject task) { MainActivity.this.archive(task); } }; }
    private void attachList(LinearLayout column) {
        listBaseBottomPadding = list.getPaddingBottom();
        FrameLayout area = new FrameLayout(this); column.addView(area, new LinearLayout.LayoutParams(-1, 0, 1)); area.addView(list, new FrameLayout.LayoutParams(-1, -1));
        emptyStateContainer = ui.column();
        emptyStateContainer.setGravity(Gravity.CENTER);
        emptyStateContainer.setPadding(ui.dp(16), ui.dp(30), ui.dp(16), ui.dp(30));
        emptyLabel = ui.text("正在读取", 16, false); emptyLabel.setTextColor(ui.muted); emptyLabel.setGravity(Gravity.CENTER);
        emptyStateContainer.addView(emptyLabel, wrap());
        emptyShowAllButton = ui.button("查看全部", false, this::resetAllTaskFilters);
        emptyShowAllButton.setVisibility(View.GONE);
        LinearLayout.LayoutParams showAllParams = new LinearLayout.LayoutParams(-2, -2);
        showAllParams.topMargin = ui.dp(14);
        emptyStateContainer.addView(emptyShowAllButton, showAllParams);
        if (page.equals("tasks") || page.equals("device")) {
            // A list footer keeps the filters or device identity visible when there are no tasks.
            FrameLayout emptyRow = new FrameLayout(this);
            emptyRow.addView(emptyStateContainer, new FrameLayout.LayoutParams(-1, -2));
            list.addFooterView(emptyRow, null, false);
        } else {
            area.addView(emptyStateContainer, new FrameLayout.LayoutParams(-1, -1)); list.setEmptyView(emptyStateContainer);
        }
        emptyLabel.setOnClickListener(v -> {
            if (emptyShowAllButton != null && emptyShowAllButton.getVisibility() == View.VISIBLE) return;
            if (page.equals("tasks") && NativeTaskSearchPolicy.isSearching(taskQuery) && snapshot != null) return;
            if (!snapshotBusy) refreshWorkspaceNow();
        });
    }
    private void buildDevices() {
        LinearLayout column = ui.column(); body.addView(column, new FrameLayout.LayoutParams(-1, -1)); deviceAdapter = new NativePages.DeviceAdapter(ui, device -> navigate("device", device.optString("id"))); list = NativePages.list(ui, deviceAdapter); attachList(column);
        LinearLayout action = ui.column(); action.setPadding(ui.dp(20), 0, ui.dp(20), ui.dp(8));
        action.addView(ui.button("扫码连接电脑", this::scanComputerPairing), wrap());
        action.addView(ui.space(4));
        action.addView(ui.quietButton("其他配对方式", () -> navigate("pairing", "")), wrap());
        column.addView(action, wrap()); fixedBottomAction = action;
    }
    private void updateTaskInfoAccordionSummary(JSONObject task) {
        if (taskInfoSummary == null || task == null) return;
        java.util.List<String> parts = new java.util.ArrayList<>();
        JSONObject usage = task.optJSONObject("usage");
        long totalTokens = usage != null && !usage.isNull("total_tokens") ? usage.optLong("total_tokens", -1) : -1;
        if (totalTokens >= 0) {
            parts.add(NativeUsageFormat.compact(Long.valueOf(totalTokens)) + " Token");
        }
        String proj = task.optString("project", "").trim();
        if (!proj.isEmpty()) {
            String clean = proj.replace('\\', '/');
            if (clean.endsWith("/") && clean.length() > 1) clean = clean.substring(0, clean.length() - 1);
            int slash = clean.lastIndexOf('/');
            String shortProj = slash >= 0 && slash + 1 < clean.length() ? clean.substring(slash + 1) : clean;
            parts.add("目录 " + shortProj);
        }
        if (selectedId.equals(TrackingService.trackedId)) {
            parts.add("实况跟踪中");
        }
        String summary = parts.isEmpty() ? "用量、项目目录、实况跟踪与管理" : android.text.TextUtils.join(" · ", parts);
        if (!android.text.TextUtils.equals(taskInfoSummary.getText(), summary)) {
            taskInfoSummary.setText(summary);
        }
    }
    private void toggleTaskInfoAccordion() {
        if (taskInfoBody == null || taskInfoChevron == null) return;
        ui.tickHaptic(taskInfoBody);
        taskInfoExpanded = !taskInfoExpanded;
        taskInfoBody.setVisibility(taskInfoExpanded ? View.VISIBLE : View.GONE);
        taskInfoChevron.setName(taskInfoExpanded ? "chevron-up" : "chevron-down");
        if (taskInfoExpanded) ui.reveal(taskInfoBody);
    }
    private void updateTaskHeroStyle(JSONObject task, JSONObject computer) {
        if (taskHeroCard == null || task == null) return;
        String nextKey = ui.dark ? "dark" : "light";
        if (!nextKey.equals(taskHeroStyleKey)) {
            taskHeroStyleKey = nextKey;
            taskHeroCard.setBackground(ui.specularCard(ui.surface, 24, 0, false));
        }
    }
    private static boolean isStreamSupportedTool(String tool) {
        return "claude".equals(tool) || "codex".equals(tool) || "antigravity".equals(tool);
    }
    private boolean isClaudeSelectedTask() {
        JSONObject task = findTask(selectedId);
        return task != null && isStreamSupportedTool(task.optString("tool"));
    }
    private View buildClaudeTaskTopTabs() {
        LinearLayout capsule = ui.row();
        capsule.setGravity(Gravity.CENTER_VERTICAL);
        capsule.setBackground(ui.specularCard(ui.soft, 18, 0, false));
        capsule.setPadding(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3));

        final String[] keys = {"stream", "changes", "files"};
        claudeTopTabPills = new TextView[keys.length];
        for (int i = 0; i < keys.length; i++) {
            final String key = keys[i];
            TextView pill = ui.text("", 12.8f, false);
            ui.applyControlSpacing(pill);
            ui.applyTabular(pill);
            pill.setSingleLine(true);
            pill.setMinHeight(ui.dp(31));
            pill.setGravity(Gravity.CENTER);
            pill.setPaddingRelative(ui.dp(12), ui.dp(5), ui.dp(12), ui.dp(5));
            pill.setClickable(true);
            pill.setFocusable(true);
            pill.setAccessibilityDelegate(NativeUi.buttonAccessibility());
            pill.setOnClickListener(v -> {
                if (key.equals(claudeTaskTab)) return;
                ui.tickHaptic(v);
                claudeTaskTab = key;
                syncClaudeTaskTabVisibility();
            });
            claudeTopTabPills[i] = pill;
            capsule.addView(pill, new LinearLayout.LayoutParams(-2, -2));
        }
        updateClaudeTaskTopTabs();
        return capsule;
    }
    private void updateClaudeTaskTopTabs() {
        if (claudeTopTabPills == null || claudeTopTabPills.length < 3) return;
        int filesCount = taskResults == null ? 0 : taskResults.deliverableFileCount();
        String[] labels = {
                "会话",
                claudeSessionDiffFiles > 0 ? ("变更 " + claudeSessionDiffFiles) : "变更",
                filesCount > 0 ? ("文件 " + filesCount) : "文件"
        };
        String[] keys = {"stream", "changes", "files"};
        String activeKey = ("changes".equals(claudeTaskTab) || "files".equals(claudeTaskTab)) ? claudeTaskTab : "stream";
        for (int i = 0; i < 3; i++) {
            TextView pill = claudeTopTabPills[i];
            if (pill == null) continue;
            boolean active = keys[i].equals(activeKey);
            if (!android.text.TextUtils.equals(pill.getText(), labels[i])) pill.setText(labels[i]);
            pill.setSelected(active);
            pill.setTypeface(active ? ui.medium : ui.regular);
            pill.setTextColor(active ? (ui.isMaterial ? ui.onAccent : (ui.dark ? ui.bg : Color.WHITE)) : ui.muted);
            pill.setBackground(ui.ripple(active ? (ui.isMaterial ? ui.accent : ui.text) : Color.TRANSPARENT, ui.isMaterial ? 20 : 15));
        }
    }
    private void syncClaudeTaskTabVisibility() {
        updateClaudeTaskTopTabs();
        String activeKey = ("changes".equals(claudeTaskTab) || "files".equals(claudeTaskTab)) ? claudeTaskTab : "stream";
        if ("changes".equals(activeKey)) ensureClaudeChangesTabMounted();
        else if ("files".equals(activeKey)) ensureClaudeFilesTabMounted();
        if (taskStreamView != null) {
            taskStreamView.view.setVisibility("stream".equals(activeKey) ? View.VISIBLE : View.GONE);
        }
        if (claudeChangesScroll != null) {
            claudeChangesScroll.setVisibility("changes".equals(activeKey) ? View.VISIBLE : View.GONE);
        }
        if (claudeFilesScroll != null) {
            claudeFilesScroll.setVisibility("files".equals(activeKey) ? View.VISIBLE : View.GONE);
        }
        if (fixedBottomAction != null && taskStreamView != null) {
            fixedBottomAction.setVisibility("stream".equals(activeKey) ? View.VISIBLE : View.GONE);
            updateContentPadding(taskStreamView.scroll.getPaddingTop());
        }
    }
    private void ensureClaudeChangesTabMounted() {
        if (claudeChangesScroll != null || claudeTaskViewport == null) return;
        JSONObject task = findTask(selectedId);
        if (task == null) return;
        JSONObject device = findDevice(task.optString("device_id"));
        final String resultTaskId = selectedId, resultToken = loadedToken;
        final long resultSession = sessionEpoch, resultPage = pageEpoch;
        final boolean interactive = NativeSessionControlPolicy.provider(task.optString("tool"));

        claudeChangesScroll = new ScrollView(this);
        claudeChangesScroll.setFillViewport(false);
        claudeChangesScroll.setClipToPadding(false);
        claudeChangesScroll.setVerticalScrollBarEnabled(false);
        claudeChangesScroll.setVerticalFadingEdgeEnabled(false);
        claudeChangesScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout changesCol = ui.column();
        changesCol.setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(20));
        if (interactive) {
            workspaceActionsCard = new NativeWorkspaceActionsCard(ui, resultTaskId, resultToken, new NativeWorkspaceActionsCard.Host() {
                @Override public boolean connected() { return valid(resultToken, resultSession) && samePage(resultPage) && page.equals("task") && resultTaskId.equals(selectedId); }
                @Override public boolean visible() { return MainActivity.this.visible; }
                @Override public void failure(NativeApi.Failure failure) { if (failure.status == 401 || failure.status == 403) invalidate(resultToken); }
                @Override public void notice(String message) { if (MainActivity.this.visible) MainActivity.this.notice(message); }
                @Override public void prefillFixInChat(String prompt) {
                    claudeTaskTab = "stream";
                    syncClaudeTaskTabVisibility();
                    if (taskResults != null) taskResults.prefillReply(prompt);
                }
            });
            LinearLayout.LayoutParams waLp = wrap();
            waLp.bottomMargin = ui.dp(12);
            changesCol.addView(workspaceActionsCard.view, waLp);
            workspaceActionsCard.updateTaskContext(task, device, stale());
        }
        LinearLayout diffContainer = ui.column();
        claudeSessionDiffCard = new NativeDiffCard(ui, diffContainer);
        if (taskStreamView != null && taskStreamView.latestDiff() != null) {
            claudeSessionDiffCard.bind(taskStreamView.latestDiff());
        }
        changesCol.addView(diffContainer, wrap());

        LinearLayout emptyChanges = ui.card();
        emptyChanges.setGravity(Gravity.CENTER_HORIZONTAL);
        emptyChanges.setPadding(ui.dp(22), ui.dp(32), ui.dp(22), ui.dp(30));
        NativeUi.Icon codeIcon = (NativeUi.Icon) ui.icon("code", 26);
        codeIcon.setInk(ui.muted);
        emptyChanges.addView(codeIcon, new LinearLayout.LayoutParams(ui.dp(26), ui.dp(26)));
        emptyChanges.addView(ui.space(12));
        TextView ecTitle = ui.text("本会话暂未记录到文件变更", 15f, true);
        ecTitle.setGravity(Gravity.CENTER);
        emptyChanges.addView(ecTitle, wrap());
        emptyChanges.addView(ui.space(6));
        String providerLabel = NativeScreenPolicy.toolLabel(task.optString("tool", "claude"));
        TextView ecSub = ui.text("当 " + providerLabel + " 编辑或创建源码文件后，这里会按文件汇总全部代码修改块", 13f, false);
        ecSub.setTextColor(ui.muted);
        ecSub.setGravity(Gravity.CENTER);
        emptyChanges.addView(ecSub, wrap());
        emptyChanges.setVisibility(claudeSessionDiffFiles > 0 ? View.GONE : View.VISIBLE);
        claudeChangesEmpty = emptyChanges;
        changesCol.addView(emptyChanges, wrap());
        claudeChangesScroll.addView(changesCol, new FrameLayout.LayoutParams(-1, -2));
        claudeTaskViewport.addView(claudeChangesScroll, new FrameLayout.LayoutParams(-1, -1));
        if (taskStreamView != null) updateContentPadding(taskStreamView.scroll.getPaddingTop());
    }
    private void ensureClaudeFilesTabMounted() {
        if (claudeFilesScroll != null || claudeTaskViewport == null || taskResults == null || taskDetail == null) return;
        JSONObject task = findTask(selectedId);
        if (task == null) return;
        JSONObject device = findDevice(task.optString("device_id"));
        final boolean interactive = NativeSessionControlPolicy.provider(task.optString("tool"));

        claudeFilesScroll = new ScrollView(this);
        claudeFilesScroll.setFillViewport(false);
        claudeFilesScroll.setClipToPadding(false);
        claudeFilesScroll.setVerticalScrollBarEnabled(false);
        claudeFilesScroll.setVerticalFadingEdgeEnabled(false);
        claudeFilesScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout filesCol = ui.column();
        filesCol.setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(20));

        taskPreviewSection = ui.column();
        taskPreviewSection.setVisibility(View.GONE);
        LinearLayout.LayoutParams prevLp = wrap();
        prevLp.bottomMargin = ui.dp(12);
        filesCol.addView(taskPreviewSection, prevLp);
        bindDevPreviewSection(taskPreviewSection, true, task, device);

        filesCol.addView(taskResults.view, wrap());
        filesCol.addView(ui.space(14));

        LinearLayout metaCard = ui.card();
        metaCard.setPadding(ui.dp(18), ui.dp(16), ui.dp(18), ui.dp(16));
        metaCard.addView(ui.heading("会话信息", 16), wrap());
        metaCard.addView(ui.space(12));

        LinearLayout.LayoutParams noteSpace = wrap(); noteSpace.bottomMargin = ui.dp(12);
        metaCard.addView(taskDetail.noteSection, noteSpace);
        metaCard.addView(taskDetail.projectRow, wrap());

        if (interactive) {
            taskUsage = new NativeUsagePage.TaskCard(ui, this::showHelp);
            taskUsage.update(task);
            LinearLayout.LayoutParams usageLp = wrap(); usageLp.bottomMargin = ui.dp(6);
            metaCard.addView(taskUsage.view, usageLp);
        }

        LinearLayout bottomActions = ui.row();
        LinearLayout.LayoutParams baLp = wrap(); baLp.topMargin = ui.dp(12);
        if (device != null) {
            TextView devBtn = ui.button("查看所属电脑", false, () -> navigate("device", task.optString("device_id")));
            devBtn.setMinHeight(ui.dp(40));
            devBtn.setTextSize(13);
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(0, -2, 1);
            dLp.setMarginEnd(ui.dp(8));
            bottomActions.addView(devBtn, dLp);
        }
        archiveButton = ui.button(task.optBoolean("archived") ? "恢复任务" : "归档任务", false, () -> {
            JSONObject current = findTask(selectedId);
            if (current != null) archive(current);
        });
        archiveButton.setMinHeight(ui.dp(40));
        archiveButton.setTextSize(13);
        archiveButton.setTextColor(ui.muted);
        bottomActions.addView(archiveButton, new LinearLayout.LayoutParams(0, -2, 1));
        metaCard.addView(bottomActions, baLp);
        filesCol.addView(metaCard, wrap());
        claudeFilesScroll.addView(filesCol, new FrameLayout.LayoutParams(-1, -2));
        claudeTaskViewport.addView(claudeFilesScroll, new FrameLayout.LayoutParams(-1, -1));
        if (taskStreamView != null) updateContentPadding(taskStreamView.scroll.getPaddingTop());
    }
    private void buildClaudeStreamTask(final JSONObject task, final JSONObject device) {
        FrameLayout frame = new FrameLayout(this);
        body.addView(frame, new FrameLayout.LayoutParams(-1, -1));

        FrameLayout viewport = new FrameLayout(this);
        claudeTaskViewport = viewport;
        frame.addView(viewport, new FrameLayout.LayoutParams(-1, -1));

        taskDetail = new NativePages.TaskDetail(ui);
        final String resultTaskId = selectedId, resultToken = loadedToken;
        final long resultSession = sessionEpoch, resultPage = pageEpoch;
        final boolean interactive = NativeSessionControlPolicy.provider(task.optString("tool"));

        taskResults = new NativeTaskResults(ui, resultTaskId, resultToken, interactive, new NativeTaskResults.Host() {
            public TrackingService.ApprovalReview takeNotificationReview() {
                TrackingService.ApprovalReview review = notificationReview;
                notificationReview = null;
                return review;
            }
            public boolean connected() { return valid(resultToken, resultSession) && samePage(resultPage) && page.equals("task") && resultTaskId.equals(selectedId); }
            public boolean visible() { return MainActivity.this.visible; }
            public void failure(NativeApi.Failure failure) { if (failure.status == 401 || failure.status == 403) invalidate(resultToken); }
            public void notice(String message) { if (MainActivity.this.visible) MainActivity.this.notice(message); }
        }, taskResultsState);
        taskResultsState = null;
        taskResults.setStreamMode(true);
        taskResults.setOnFilesChanged(this::updateClaudeTaskTopTabs);
        final NativeTaskResults results = taskResults;

        // Tab 1 (Default): Full-Screen Immersive Session Stream ("会话") — Tabs 2 & 3 mount lazily on demand
        taskStreamView = new NativeSessionStreamView(ui, resultTaskId, resultToken, new NativeSessionStreamView.Host() {
            @Override public boolean connected() { return valid(resultToken, resultSession) && samePage(resultPage) && page.equals("task") && resultTaskId.equals(selectedId); }
            @Override public boolean visible() { return MainActivity.this.visible; }
            @Override public void failure(NativeApi.Failure failure) { if (failure.status == 401 || failure.status == 403) invalidate(resultToken); }
            @Override public void notice(String message) { if (MainActivity.this.visible) MainActivity.this.notice(message); }
            @Override public void onSessionDiffUpdated(JSONObject sessionDiff, int fileCount) {
                claudeSessionDiffFiles = Math.max(0, fileCount);
                if (claudeSessionDiffCard != null) claudeSessionDiffCard.bind(sessionDiff);
                if (claudeChangesEmpty != null) claudeChangesEmpty.setVisibility(claudeSessionDiffFiles > 0 ? View.GONE : View.VISIBLE);
                if (taskResults != null) taskResults.setExternalDiffCount(claudeSessionDiffFiles);
                updateClaudeTaskTopTabs();
            }
            @Override public void onChooseDepth() { showStreamDepthSheet(); }
            @Override public void onOpenDevice(String deviceId) { navigate("device", deviceId); }
            @Override public void onEnableSync() { navigate("sync", ""); }
        });
        taskStreamView.fallbackErrorSlot.addView(taskDetail.errorSection, wrap());

        LinearLayout chip = ui.row();
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPaddingRelative(ui.dp(8), ui.dp(4.5f), ui.dp(10), ui.dp(4.5f));
        chip.setBackground(ui.borderedRipple(ui.soft, 10));
        NativeUi.Icon chipIcon = (NativeUi.Icon) ui.icon("bell", 13);
        chipIcon.setInk(ui.accent);
        chip.addView(chipIcon, new LinearLayout.LayoutParams(ui.dp(13), ui.dp(13)));
        TextView chipText = ui.text("开启追踪", 11.5f, false);
        chipText.setTypeface(ui.medium);
        ui.applyControlSpacing(chipText);
        chipText.setSingleLine(true);
        chipText.setTextColor(ui.accent);
        LinearLayout.LayoutParams chipTextLp = new LinearLayout.LayoutParams(-2, -2);
        chipTextLp.setMarginStart(ui.dp(4));
        chip.addView(chipText, chipTextLp);
        chip.setClickable(true);
        chip.setFocusable(true);
        chip.setAccessibilityDelegate(NativeUi.buttonAccessibility());
        chip.setOnClickListener(v -> {
            ui.tickHaptic(v);
            if (selectedId.equals(TrackingService.trackedId)) {
                TrackingService.requestStop(this, TrackingService.generation);
                updateTracking();
            } else chooseTrackingDuration(selectedId, loadedToken, ++actionRevision);
        });
        chip.setVisibility(View.GONE);
        taskStreamView.headerActionSlot.addView(chip, new LinearLayout.LayoutParams(-2, -2));
        trackingChip = chip;
        trackingChipText = chipText;
        trackingChipIcon = chipIcon;
        if (interactive) {
            LinearLayout.LayoutParams attLp = wrap();
            attLp.topMargin = ui.dp(10);
            taskStreamView.extraBottomSlot.addView(results.attentionView, attLp);
            final NativeSessionStreamView targetStream = taskStreamView;
            final View targetAttention = results.attentionView;
            targetAttention.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                if (taskStreamView != targetStream || !"task".equals(page)) return;
                if (targetAttention.getVisibility() == View.VISIBLE && (b - t) > (ob - ot)) {
                    targetStream.scrollToBottom(true);
                }
            });
        }

        viewport.addView(taskStreamView.view, new FrameLayout.LayoutParams(-1, -1));

        // Floating Reply Composer overlaid at bottom of FrameLayout (zero horizontal cut-off seam line!)
        if (interactive) {
            FrameLayout.LayoutParams compLp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
            frame.addView(results.composerView, compLp);
            fixedBottomAction = results.composerView;
            final NativeSessionStreamView boundStream = taskStreamView;
            results.composerView.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                if ((b - t) != (ob - ot) && taskStreamView == boundStream && "task".equals(page)) {
                    updateContentPadding(boundStream.scroll.getPaddingTop());
                }
            });
        }
        focusPendingOnOpen = false;
        syncClaudeTaskTabVisibility();

        boolean sync = syncOutput();
        taskDetail.update(task, device, stale(), sync);
        taskStreamView.updateTaskContext(task, device, stale(), sync, streamDepth());
        bindTaskHandoffAction(task, device);
        results.update(task, sync);
        if (hasPendingDocumentResult) {
            hasPendingDocumentResult = false;
            results.documentResult(pendingDocumentCode, pendingDocumentResult);
            pendingDocumentResult = null;
        }
    }
    private void buildTask() {
        JSONObject task = findTask(selectedId), device = task == null ? null : findDevice(task.optString("device_id"));
        if (task == null) { placeholder(content(), snapshot == null ? "正在读取任务" : "未找到这条任务"); return; }
        if (isStreamSupportedTool(task.optString("tool"))) {
            buildClaudeStreamTask(task, device);
            return;
        }

        FrameLayout frame = new FrameLayout(this);
        body.addView(frame, new FrameLayout.LayoutParams(-1, -1));
        ScrollView view = new ScrollView(this);
        view.setFillViewport(false);
        view.setClipToPadding(false);
        view.setVerticalScrollBarEnabled(false);
        view.setVerticalFadingEdgeEnabled(false);
        view.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout column = ui.column();
        column.setPadding(ui.dp(18), ui.dp(12), ui.dp(18), ui.dp(24));
        view.addView(column, new FrameLayout.LayoutParams(-1, -2));
        frame.addView(view, new FrameLayout.LayoutParams(-1, -1));
        scroll = view;
        pageColumn = column;

        // Zone 1: Cohesive Task Overview Card (Identity + Timestamp, Title, Status Pills, Live Tracking, Dev Previews)
        LinearLayout heroCard = ui.column();
        heroCard.setPadding(ui.dp(18), ui.dp(16), ui.dp(18), ui.dp(16));
        taskHeroCard = heroCard;
        taskHeroStyleKey = "";
        updateTaskHeroStyle(task, device);

        taskDetail = new NativePages.TaskDetail(ui);

        LinearLayout topMetaRow = ui.row();
        topMetaRow.setGravity(Gravity.CENTER_VERTICAL);
        taskHeadingTool = ui.taskIdentity(task.optString("tool"), device == null ? "未知电脑" : device.optString("name", "未知电脑"));
        if (device != null) {
            final String devId = task.optString("device_id");
            taskHeadingTool.setClickable(true);
            taskHeadingTool.setFocusable(true);
            taskHeadingTool.setOnClickListener(v -> navigate("device", devId));
        }
        topMetaRow.addView(taskHeadingTool, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams timeLp = new LinearLayout.LayoutParams(-2, -2);
        timeLp.setMarginStart(ui.dp(8));
        topMetaRow.addView(taskDetail.time, timeLp);
        heroCard.addView(topMetaRow, wrap());

        heroCard.addView(ui.space(10));
        taskHeadingTitle = ui.heading(task.optString("title", "未命名任务"), 20);
        taskHeadingTitle.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        taskHeadingTitle.setLineSpacing(ui.dp(5), 1.08f);
        heroCard.addView(taskHeadingTitle, wrap());

        heroCard.addView(ui.space(12));
        heroCard.addView(taskDetail.view(), wrap());

        View trackDivider = new View(this);
        trackDivider.setBackgroundColor(ui.line);
        LinearLayout.LayoutParams tdLp = new LinearLayout.LayoutParams(-1, Math.max(1, ui.dp(0.6f)));
        tdLp.topMargin = ui.dp(14);
        tdLp.bottomMargin = ui.dp(12);
        heroCard.addView(trackDivider, tdLp);

        LinearLayout trackingRow = ui.row();
        trackingRow.setGravity(Gravity.CENTER_VERTICAL);

        NativeUi.Icon bellIcon = (NativeUi.Icon) ui.icon("bell", 18);
        bellIcon.setInk(ui.muted);
        LinearLayout.LayoutParams bellLp = new LinearLayout.LayoutParams(ui.dp(18), ui.dp(18));
        bellLp.setMarginEnd(ui.dp(11));
        trackingRow.addView(bellIcon, bellLp);

        LinearLayout trackWords = ui.column();
        TextView trackTitle = ui.text("实况通知", 14.5f, false);
        trackTitle.setTypeface(ui.medium);
        ui.applyControlSpacing(trackTitle);
        trackTitle.setSingleLine(true);
        trackTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        trackWords.addView(trackTitle, wrap());

        trackingNote = ui.text("", 12, false);
        trackingNote.setTextColor(ui.muted);
        ui.applyControlSpacing(trackingNote);
        trackingNote.setSingleLine(true);
        trackingNote.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tnLp = wrap(); tnLp.topMargin = ui.dp(2);
        trackWords.addView(trackingNote, tnLp);
        trackingRow.addView(trackWords, new LinearLayout.LayoutParams(0, -2, 1));

        trackingButton = ui.button("开启追踪", false, () -> {
            if (selectedId.equals(TrackingService.trackedId)) {
                TrackingService.requestStop(this, TrackingService.generation);
                updateTracking();
            } else chooseTrackingDuration(selectedId, loadedToken, ++actionRevision);
        });
        trackingButton.setSingleLine(true);
        trackingButton.setMinHeight(ui.dp(34));
        trackingButton.setPadding(ui.dp(13), ui.dp(6), ui.dp(13), ui.dp(6));
        trackingButton.setTextSize(13);
        LinearLayout.LayoutParams tbLp = new LinearLayout.LayoutParams(-2, -2);
        tbLp.setMarginStart(ui.dp(10));
        trackingRow.addView(trackingButton, tbLp);

        heroCard.addView(trackingRow, wrap());

        taskPreviewSection = ui.column();
        taskPreviewSection.setVisibility(View.GONE);
        heroCard.addView(taskPreviewSection, wrap());

        column.addView(heroCard, wrap());

        final String resultTaskId = selectedId, resultToken = loadedToken; final long resultSession = sessionEpoch, resultPage = pageEpoch;
        final boolean interactive = NativeSessionControlPolicy.provider(task.optString("tool"));
        taskResults = new NativeTaskResults(ui, resultTaskId, resultToken, interactive, new NativeTaskResults.Host() {
            public TrackingService.ApprovalReview takeNotificationReview() {
                TrackingService.ApprovalReview review = notificationReview;
                notificationReview = null;
                return review;
            }
            public boolean connected() { return valid(resultToken, resultSession) && samePage(resultPage) && page.equals("task") && resultTaskId.equals(selectedId); }
            public boolean visible() { return MainActivity.this.visible; }
            public void failure(NativeApi.Failure failure) { if (failure.status == 401 || failure.status == 403) invalidate(resultToken); }
            public void notice(String message) { if (MainActivity.this.visible) MainActivity.this.notice(message); }
        }, taskResultsState); taskResultsState = null;
        final NativeTaskResults results = taskResults;

        // Zone 2: Dynamic Priority Slot (0dp height when idle)
        LinearLayout.LayoutParams attentionSpace = wrap(); attentionSpace.topMargin = ui.dp(14);
        if (interactive) {
            column.addView(results.attentionView, attentionSpace);
            if (focusPendingOnOpen) {
                final ScrollView targetScroll = scroll;
                final View targetAttention = results.attentionView;
                results.attentionView.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                    @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                        if (!focusPendingOnOpen || scroll != targetScroll || !page.equals("task")) {
                            targetAttention.removeOnLayoutChangeListener(this);
                            return;
                        }
                        if (targetAttention.getVisibility() == View.VISIBLE && b - t > 0) {
                            focusPendingOnOpen = false;
                            targetAttention.removeOnLayoutChangeListener(this);
                            targetScroll.post(() -> {
                                if (scroll == targetScroll) targetScroll.smoothScrollTo(0, Math.max(0, targetAttention.getTop() - ui.dp(12)));
                            });
                        }
                    }
                });
            }
        } else {
            focusPendingOnOpen = false;
        }
        column.addView(taskDetail.errorSection, wrap());

        // Zone 3: Primary Reading Card (Final Result + Deliverables + Reserved Diff Slot)
        column.addView(ui.space(14));
        column.addView(taskResults.view, wrap());
        taskResults.update(task, syncOutput());
        if (hasPendingDocumentResult) { hasPendingDocumentResult = false; taskResults.documentResult(pendingDocumentCode, pendingDocumentResult); pendingDocumentResult = null; }

        // Zone 4 (in-scroll): Default-Collapsed「会话详情」Accordion Card (Token, Directory, Management)
        column.addView(ui.space(14));
        LinearLayout accordionCard = ui.column();
        accordionCard.setBackground(ui.specularCard(ui.surface, 24, 0, false));
        accordionCard.setClipToOutline(true);

        LinearLayout accordionHeader = ui.row();
        accordionHeader.setGravity(Gravity.CENTER_VERTICAL);
        accordionHeader.setMinimumHeight(ui.dp(56));
        accordionHeader.setPaddingRelative(ui.dp(18), ui.dp(13), ui.dp(16), ui.dp(13));
        accordionHeader.setBackground(ui.ripple(Color.TRANSPARENT, 0));
        accordionHeader.setFocusable(true);
        accordionHeader.setClickable(true);
        accordionHeader.setAccessibilityDelegate(NativeUi.buttonAccessibility());

        LinearLayout headerTextCol = ui.column();
        headerTextCol.addView(ui.text("会话详情", 15, true), wrap());
        taskInfoSummary = ui.text("", 12, false);
        taskInfoSummary.setTextColor(ui.muted);
        taskInfoSummary.setSingleLine(true);
        taskInfoSummary.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams sumLp = wrap(); sumLp.topMargin = ui.dp(2);
        headerTextCol.addView(taskInfoSummary, sumLp);
        accordionHeader.addView(headerTextCol, new LinearLayout.LayoutParams(0, -2, 1));

        taskInfoChevron = (NativeUi.Icon) ui.icon(taskInfoExpanded ? "chevron-up" : "chevron-down", 18);
        LinearLayout.LayoutParams chevLp = new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20));
        chevLp.setMarginStart(ui.dp(8));
        accordionHeader.addView(taskInfoChevron, chevLp);
        accordionHeader.setOnClickListener(v -> toggleTaskInfoAccordion());
        accordionCard.addView(accordionHeader, wrap());

        taskInfoBody = ui.column();
        taskInfoBody.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(16));
        taskInfoBody.setVisibility(taskInfoExpanded ? View.VISIBLE : View.GONE);

        View bodyDivider = new View(this);
        bodyDivider.setBackgroundColor(ui.line);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(-1, Math.max(1, ui.dp(0.6f)));
        divLp.bottomMargin = ui.dp(14);
        taskInfoBody.addView(bodyDivider, divLp);

        LinearLayout.LayoutParams noteSpace = wrap(); noteSpace.bottomMargin = ui.dp(12);
        taskInfoBody.addView(taskDetail.noteSection, noteSpace);
        taskInfoBody.addView(taskDetail.projectRow, wrap());

        if (interactive) {
            taskUsage = new NativeUsagePage.TaskCard(ui, this::showHelp);
            taskUsage.update(task);
            LinearLayout.LayoutParams usageLp = wrap(); usageLp.bottomMargin = ui.dp(4);
            taskInfoBody.addView(taskUsage.view, usageLp);
        }

        LinearLayout bottomActions = ui.row();
        LinearLayout.LayoutParams baLp = wrap(); baLp.topMargin = ui.dp(12);
        if (device != null) {
            TextView devBtn = ui.button("查看所属电脑", false, () -> navigate("device", task.optString("device_id")));
            devBtn.setMinHeight(ui.dp(40));
            devBtn.setTextSize(13);
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(0, -2, 1);
            dLp.setMarginEnd(ui.dp(8));
            bottomActions.addView(devBtn, dLp);
        }
        archiveButton = ui.button(task.optBoolean("archived") ? "恢复任务" : "归档任务", false, () -> {
            JSONObject current = findTask(selectedId);
            if (current != null) archive(current);
        });
        archiveButton.setMinHeight(ui.dp(40));
        archiveButton.setTextSize(13);
        archiveButton.setTextColor(ui.muted);
        bottomActions.addView(archiveButton, new LinearLayout.LayoutParams(0, -2, 1));
        taskInfoBody.addView(bottomActions, baLp);

        accordionCard.addView(taskInfoBody, wrap());
        column.addView(accordionCard, wrap());
        updateTaskInfoAccordionSummary(task);
        bindTaskHandoffAction(task, device);

        // Sticky Bottom Liquid Glass Composer Dock (Zone 4)
        if (interactive) {
            FrameLayout.LayoutParams compLp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
            frame.addView(results.composerView, compLp);
            fixedBottomAction = results.composerView;
            final ScrollView boundScroll = view;
            results.composerView.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                if ((b - t) != (ob - ot) && scroll == boundScroll && "task".equals(page)) {
                    updateContentPadding(boundScroll.getPaddingTop());
                }
            });
        }
    }
    private void buildDevice() {
        JSONObject computer = findDevice(selectedId); if (computer == null) { placeholder(content(), snapshot == null ? "正在读取电脑" : "未找到这台电脑"); return; }
        LinearLayout column = ui.column(); body.addView(column, new FrameLayout.LayoutParams(-1, -1)); LinearLayout heading = ui.column(); heading.setPadding(ui.dp(18), ui.dp(10), ui.dp(18), ui.dp(12));
        heading.addView(ui.text(computer.optString("name", "电脑"), 21, true), wrap()); heading.addView(ui.space(8)); deviceStatus = ui.text("", 14, false); deviceStatus.setTextColor(ui.muted); heading.addView(deviceStatus, wrap());
        final String computerId = computer.optString("id");
        deviceNewTaskButton = ui.button("新建远程任务", false, () -> showNewTaskSheet(computerId));
        deviceNewTaskButton.setVisibility(View.GONE);
        LinearLayout.LayoutParams newTaskParams = wrap();
        newTaskParams.topMargin = ui.dp(12);
        heading.addView(deviceNewTaskButton, newTaskParams);
        devicePreviewSection = ui.column();
        devicePreviewSection.setVisibility(View.GONE);
        heading.addView(devicePreviewSection, wrap());
        // Keep the device identity in the same scroll surface as its tasks, including the empty state.
        taskAdapter = new NativePages.TaskAdapter(ui, taskCallbacks()); list = NativePages.list(ui, null);
        heading.setPadding(0, ui.dp(10), 0, ui.dp(12));
        list.addHeaderView(heading, null, false);
        attachList(column);
        list.setAdapter(taskAdapter);
        if (!computer.optBoolean("local")) {
            LinearLayout action = ui.column(); action.setPadding(ui.dp(18), 0, ui.dp(18), ui.dp(8));
            TextView remove = ui.button("移除电脑", false, () -> confirm("移除这台电脑？", "移除后，这台电脑需重新配对\n电脑上的任务不受影响", "移除", () -> mutate("remove:" + computer.optString("id"), "DELETE", "/api/native/computers/" + computer.optString("id"), null, (value, revision) -> { if (samePage(revision)) navigate("devices", ""); })));
            remove.setTextColor(ui.danger); action.addView(remove, wrap()); column.addView(action, wrap()); fixedBottomAction = action;
        }
    }
    private boolean stale() { return NativeScreenPolicy.stale(lastSuccess, SystemClock.elapsedRealtime(), failed); }
    private JSONArray tasks() { return snapshot == null ? new JSONArray() : array(snapshot, "tasks"); }
    private JSONArray devices() { return snapshot == null ? new JSONArray() : array(snapshot, "devices"); }
    private JSONObject findTask(String id) { return find(tasks(), id); }
    private JSONObject findDevice(String id) { return find(devices(), id); }
    private static JSONObject find(JSONArray values, String id) { for (int i = 0; i < values.length(); i++) { JSONObject item = values.optJSONObject(i); if (item != null && id.equals(item.optString("id"))) return item; } return null; }
    private static JSONArray array(JSONObject object, String key) { JSONArray result = object == null ? null : object.optJSONArray(key); return result == null ? new JSONArray() : result; }
    private boolean syncOutput() { JSONObject pref = snapshot == null ? null : snapshot.optJSONObject("preferences"); if (pref == null && account != null) pref = account.optJSONObject("preferences"); return pref != null && pref.optBoolean("sync_output"); }
    private String streamDepth() {
        JSONObject pref = snapshot == null ? null : snapshot.optJSONObject("preferences");
        if (pref == null && account != null) pref = account.optJSONObject("preferences");
        String d = pref == null ? "light" : pref.optString("stream_depth", "light");
        return "full".equals(d) ? "full" : "light";
    }
    private void saveStreamDepthPreference(final String nextDepth) {
        final String normalized = "full".equals(nextDepth) ? "full" : "light";
        applyStreamDepthPreference(normalized);
        mutate("stream_depth", "PATCH", "/api/native/preferences", json("stream_depth", normalized), (result, revision) -> {
            applyStreamDepthPreference(normalized);
        });
    }
    private void applyStreamDepthPreference(String depth) {
        String normalized = "full".equals(depth) ? "full" : "light";
        try {
            if (account != null) {
                JSONObject pref = account.optJSONObject("preferences");
                if (pref == null) { pref = new JSONObject(); account.put("preferences", pref); }
                pref.put("stream_depth", normalized);
            }
            if (snapshot != null) {
                JSONObject pref = snapshot.optJSONObject("preferences");
                if (pref == null) { pref = new JSONObject(); snapshot.put("preferences", pref); }
                pref.put("stream_depth", normalized);
            }
        } catch (Exception ignored) { }
        if (page.equals("task") && taskStreamView != null) {
            JSONObject task = findTask(selectedId);
            if (task != null) {
                taskStreamView.updateTaskContext(task, findDevice(task.optString("device_id")), stale(), syncOutput(), normalized);
            }
        }
        if (page.equals("account")) updateAccountHeader();
    }
    private void updateWorkspace() {
        if (!workspacePage() || loadedToken.isEmpty()) return;
        if (page.equals("task")) {
            JSONObject task = findTask(selectedId); if (taskDetail == null && task != null) { showPage(false); return; }
            if (taskDetail != null) {
                if (task == null) { showPage(false); return; }
                boolean claudeMode = "claude".equals(task.optString("tool"));
                if (claudeMode && taskStreamView == null) { showPage(false); return; }
                JSONObject computer = findDevice(task.optString("device_id"));
                if (taskHeadingTitle != null) {
                    MonitorI18n.markRaw(taskHeadingTitle);
                    String rawTitle = task.optString("title", MonitorI18n.tr("未命名任务"));
                    if (!android.text.TextUtils.equals(taskHeadingTitle.getText(), rawTitle)) taskHeadingTitle.setText(rawTitle);
                }
                String computerName = computer == null ? MonitorI18n.tr("未知电脑") : computer.optString("name");
                if (taskHeadingTool != null) ui.bindTaskIdentity(taskHeadingTool, task.optString("tool"), computerName);
                updateTaskHeroStyle(task, computer);
                boolean sync = syncOutput();
                taskDetail.update(task, computer, stale(), sync);
                bindDevPreviewSection(taskPreviewSection, true, task, computer);
                if (taskUsage != null) taskUsage.update(task);
                if (taskStreamView != null) taskStreamView.updateTaskContext(task, computer, stale(), sync, streamDepth());
                if (workspaceActionsCard != null) workspaceActionsCard.updateTaskContext(task, computer, stale());
                bindTaskHandoffAction(task, computer);
                if (taskResults != null) taskResults.update(task, sync);
                if (archiveButton != null) archiveButton.setText(MonitorI18n.tr(task.optBoolean("archived") ? "恢复任务" : "归档任务"));
                updateTaskInfoAccordionSummary(task);
                updateClaudeTaskTopTabs();
            }
            updateTracking(); return;
        }
        if (page.equals("device")) {
            JSONObject device = findDevice(selectedId);
            if (deviceStatus == null && device != null) { showPage(false); return; }
            if (deviceStatus != null && device != null) {
                String sources = NativeListPresentation.availableSources(device.optJSONArray("sources"));
                String status = device.optString("platform", "电脑") + " · " + (stale() ? "状态未知" : device.optBoolean("online") ? "在线" : "离线");
                String label = sources.isEmpty() ? status : status + "\n任务来源：" + sources;
                if (!android.text.TextUtils.equals(deviceStatus.getText(), label)) deviceStatus.setText(label);
                if (deviceNewTaskButton != null) {
                    boolean canStartHere = !stale() && device.optBoolean("online")
                            && !NativeNewTaskSheet.parseTools(device.optJSONArray("supported_tools")).isEmpty()
                            && !NativeNewTaskSheet.parseProjects(device.optJSONArray("projects")).isEmpty();
                    deviceNewTaskButton.setVisibility(canStartHere ? View.VISIBLE : View.GONE);
                }
                bindDevPreviewSection(devicePreviewSection, false, null, device);
            }
        }
        if (taskPendingEntry != null) {
            int waitingCount = NativeWorkbenchOverview.waitingCount(snapshot, stale());
            if (waitingCount > 0) {
                String pendingLabel = "待处理 " + waitingCount;
                if (!android.text.TextUtils.equals(taskPendingEntry.getText(), pendingLabel)) taskPendingEntry.setText(pendingLabel);
                taskPendingEntry.setContentDescription(pendingLabel + "，查看所有电脑待批准或待回答的任务");
                taskPendingEntry.setVisibility(View.VISIBLE);
            } else {
                taskPendingEntry.setVisibility(View.GONE);
            }
        }
        int uncertainSelectedTasks = 0;
        if (taskAdapter != null) {
            NativeTaskListModel.Result selected = NativeTaskListModel.select(tasks(), devices(), tool, scope,
                    page.equals("device") ? selectedId : null, taskQuery, stale());
            uncertainSelectedTasks = selected.uncertainSelectedTasks;
            taskAdapter.update(selected.tasks, devices(), stale());
            if (projectAdapter != null) projectAdapter.update(selected.tasks, devices(), stale());
            taskSourceCounts = selected.toolCounts;
            updateTaskFilterLabels();
            if (taskSearchSummary != null) {
                boolean searching = NativeTaskSearchPolicy.isSearching(taskQuery);
                taskSearchSummary.setVisibility(searching ? View.VISIBLE : View.GONE);
                if (searching) {
                    String matchCount = snapshot == null ? "等待读取" : "匹配 " + selected.tasks.length() + " 项";
                    taskSearchSummary.setText(matchCount);
                    taskSearchSummary.setContentDescription("搜索条件：" + taskQuery + "，" + matchCount + "，点按展开搜索");
                }
            }
        }
        if (deviceAdapter != null) deviceAdapter.update(devices(), stale());
        if (emptyLabel != null) {
            int activeRowCount = isProjectView() && projectAdapter != null ? projectAdapter.getCount()
                    : (taskAdapter == null ? 0 : taskAdapter.getCount());
            JSONArray computers = devices(); int online = 0;
            for (int i = 0; i < computers.length(); i++) { JSONObject computer = computers.optJSONObject(i); if (computer != null && computer.optBoolean("online")) online++; }
            NativeTaskListModel.HiddenSummary hidden = (page.equals("tasks") || page.equals("device")) && snapshot != null && taskAdapter != null
                    ? NativeTaskListModel.hiddenSummary(tasks(), computers,
                        page.equals("device") ? "all" : tool,
                        page.equals("device") ? "all" : scope,
                        page.equals("device") ? selectedId : null,
                        page.equals("device") ? "" : taskQuery,
                        stale(), activeRowCount)
                    : null;
            boolean showHiddenSummary = hidden != null && hidden.hiddenTasks > 0
                    && page.equals("tasks")
                    && !(scope.equals("active") && stale());
            if (showHiddenSummary) {
                emptyLabel.setText(hidden.message);
                if (emptyShowAllButton != null) emptyShowAllButton.setVisibility(View.VISIBLE);
                emptyLabel.setClickable(false);
            } else {
                if (emptyShowAllButton != null) emptyShowAllButton.setVisibility(View.GONE);
                emptyLabel.setText(snapshot == null ? failed ? "暂时无法读取，点此重试" : "正在读取" : page.equals("devices") ? "还没有连接电脑" : page.equals("tasks") && scope.equals("active") ? NativeWorkbenchPolicy.emptyActive(stale(), computers.length(), online, uncertainSelectedTasks) : page.equals("tasks") && scope.equals("archived") ? "暂无归档任务" : "暂无任务");
                boolean searching = page.equals("tasks") && NativeTaskSearchPolicy.isSearching(taskQuery) && snapshot != null;
                if (searching && !(scope.equals("active") && (stale() || uncertainSelectedTasks > 0)))
                    emptyLabel.setText("没有匹配的任务\n试试其他关键词，或调整来源和状态筛选");
                emptyLabel.setClickable(!searching);
            }
            if ((page.equals("tasks") || page.equals("device")) && emptyStateContainer != null) {
                emptyStateContainer.setVisibility(activeRowCount == 0 ? View.VISIBLE : View.GONE);
            }
        }
    }
    private void updateConnection() {
        syncDemoChip();
        if (connection == null) return;
        if (isDemoMode()) {
            connection.setVisibility(View.GONE);
            if (headerMeta.getVisibility() != View.GONE) {
                headerMeta.setVisibility(View.GONE);
                updateIntegratedHeader();
            }
            titleHeading.setClickable(false);
            titleHeading.setFocusable(false);
            titleHeading.setContentDescription(title.getText());
            return;
        }
        long now = SystemClock.elapsedRealtime();
        boolean coolingDown = now < apiCooldownUntil;
        boolean recentlyEntered = workspaceEnteredElapsed > 0 && (now - workspaceEnteredElapsed) < 5000L && !failed;
        String message = recentlyEntered ? "" : MonitorI18n.tr(NativeScreenPolicy.connectionMessage(stale(), failed, snapshotBusy, coolingDown));
        boolean show = !loadedToken.isEmpty() && workspacePage() && snapshot != null && !message.isEmpty();
        connection.setVisibility(show ? View.VISIBLE : View.GONE);
        int warningVisibility = show ? View.VISIBLE : View.GONE;
        if (headerMeta.getVisibility() != warningVisibility) {
            headerMeta.setVisibility(warningVisibility);
            updateIntegratedHeader();
        }
        boolean retry = show && !snapshotBusy && !coolingDown;
        titleHeading.setClickable(false); titleHeading.setFocusable(false);
        connection.setClickable(retry); connection.setFocusable(retry); connection.setMinimumHeight(retry ? ui.dp(48) : 0);
        connection.setContentDescription(show ? message : null);
        titleHeading.setContentDescription(title.getText());
        if (show) {
            connection.setText(message);
            connection.setTextColor(coolingDown || failed && !snapshotBusy ? ui.warning : ui.muted);
        }
    }
    private void saveFilters() { getSharedPreferences("native_ui", MODE_PRIVATE).edit().putString("tool", tool).putString("scope", scope).putString("view_mode", viewMode).apply(); }
    private void persistFilter() { filterDirty = true; filterRetryAt = SystemClock.elapsedRealtime() + 350; }
    private void flushFilter() {
        if (!visible || loadedToken.isEmpty() || filterBusy || !filterDirty || SystemClock.elapsedRealtime() < apiCooldownUntil) return;
        final String desired = tool; filterBusy = true; dataRevision.started(NativeWorkbenchPolicy.Change.TOOL_FILTER);
        request("PATCH", "/api/native/preferences", json("tool_filter", desired), (result, revision) -> {
            filterBusy = false; dataRevision.finished(NativeWorkbenchPolicy.Change.TOOL_FILTER); filterDirty = result == null || !tool.equals(desired);
            filterRetryAt = result == null ? Math.max(apiCooldownUntil, SystemClock.elapsedRealtime() + 15000) : SystemClock.elapsedRealtime();
        });
    }
    private void archive(JSONObject task) {
        String id = task.optString("id"); boolean archived = !task.optBoolean("archived");
        mutate("archive:" + id, "PATCH", "/api/native/tasks/archive", json("task_id", id, "archived", archived), (value, revision) -> { JSONObject current = findTask(id); if (current != null) try { current.put("archived", archived); } catch (Exception ignored) { } if (archived && id.equals(TrackingService.trackedId)) TrackingService.requestStop(this, TrackingService.generation); if (samePage(revision)) updateWorkspace(); });
    }

    private JSONObject user() { JSONObject value = account == null ? null : account.optJSONObject("user"); return value == null ? new JSONObject() : value; }
    private String installedVersionLabel() {
        try {
            android.content.pm.PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return info != null && info.versionName != null && !info.versionName.isEmpty() ? "v" + info.versionName : "";
        } catch (Exception ignored) {
            return "";
        }
    }
    private String accountSessionsSummary() {
        if (account == null) return "";
        int count = array(account, "native_devices").length() + array(account, "sessions").length();
        return count > 0 ? count + " 台" : "";
    }
    private void buildAccount() {
        if (snapshot == null && !snapshotBusy && !loadedToken.isEmpty()) {
            handler.post(this::fetchAccountSnapshot);
        }
        LinearLayout column = content();

        accountCard = ui.row();
        accountCard.setPaddingRelative(ui.dp(18), ui.dp(16), ui.dp(14), ui.dp(16));
        accountCard.setMinimumHeight(ui.dp(84));
        accountCard.setBackground(ui.specularCardRipple(ui.surface, 24, 0, false));
        accountAvatar = avatar("", 56);
        accountAvatar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        accountCard.addView(accountAvatar, new LinearLayout.LayoutParams(ui.dp(56), ui.dp(56)));

        LinearLayout identity = ui.column();
        identity.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        accountName = ui.text("", 19.5f, true);
        accountName.setMaxLines(1);
        ui.applyControlSpacing(accountName);
        accountName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        identity.addView(accountName, wrap());
        accountSubtitle = ui.text("", 13.5f, false);
        accountSubtitle.setTextColor(ui.muted);
        accountSubtitle.setSingleLine(true);
        accountSubtitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        ui.applyControlSpacing(accountSubtitle);
        LinearLayout.LayoutParams profileParams = wrap();
        profileParams.topMargin = ui.dp(4);
        identity.addView(accountSubtitle, profileParams);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        params.setMarginStart(ui.dp(15)); params.setMarginEnd(ui.dp(6));
        accountCard.addView(identity, params);

        FrameLayout action = new FrameLayout(this); action.setMinimumWidth(ui.dp(40)); action.setMinimumHeight(ui.dp(40));
        accountChevron = ui.icon("chevron", 17);
        accountChevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        action.addView(accountChevron, new FrameLayout.LayoutParams(ui.dp(17), ui.dp(17), Gravity.CENTER));
        accountRetry = ui.text("重试", 14, true); accountRetry.setGravity(Gravity.CENTER); accountRetry.setMinWidth(ui.dp(44)); accountRetry.setMinHeight(ui.dp(44));
        accountRetry.setPadding(ui.dp(4), 0, ui.dp(4), 0); accountRetry.setBackground(ui.ripple(Color.TRANSPARENT, 12)); accountRetry.setTextColor(ui.accent);
        accountRetry.setContentDescription("重试读取账号"); accountRetry.setAccessibilityDelegate(NativeUi.buttonAccessibility()); accountRetry.setOnClickListener(v -> fetchAccount());
        action.addView(accountRetry, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER)); accountCard.addView(action, new LinearLayout.LayoutParams(-2, -2));
        accountCard.setOnClickListener(v -> { ui.tickHaptic(v); navigate("profile", ""); });
        accountCard.setFocusable(true);
        accountCard.setAccessibilityDelegate(NativeUi.buttonAccessibility());
        column.addView(accountCard, wrap());

        if (!TrackingService.trackedId.isEmpty()) {
            View stop = modernMenuRow("close", ui.errCoral, "停止实况通知跟踪", "", "", () -> {
                TrackingService.requestStop(this, TrackingService.generation);
                savePosition(); showPage(false);
            });
            addAccountSection(column, "正在运行", menuGroup(stop));
        }

        accountDevicesValue = ui.tabular("", 14f, false);
        accountSyncValue = ui.tabular("", 14f, false);
        accountSessionsValue = ui.tabular(accountSessionsSummary(), 14f, false);
        addAccountSection(column, "设备与同步", menuGroup(
                modernMenuRowWithValueView("monitor", ui.text, "我的电脑", "", accountDevicesValue, () -> navigate("devices", "")),
                modernMenuRow("scan", ui.text, "添加电脑", "", "", () -> navigate("pairing", "")),
                modernMenuRowWithValueView("cloud", ui.text, "结果同步", "", accountSyncValue, () -> navigate("sync", "")),
                modernMenuRowWithValueView("shield", ui.text, "登录设备", "", accountSessionsValue, () -> navigate("sessions", ""))));

        String appearanceSummary = NativeAppearancePolicy.summaryLabel(ui.uiStyle, ui.monetActive, ui.backgroundMode);
        String liveSummary = !TrackingService.trackedId.isEmpty() ? "追踪中" : "";
        String langSummary = MonitorI18n.preferenceLabel(MonitorI18n.currentPreference());
        addAccountSection(column, "应用设置", menuGroup(
                modernMenuRow("globe", ui.text, "界面语言", "", langSummary, this::showLanguagePickerSheet),
                modernMenuRow("palette", ui.text, "外观与显示", "", appearanceSummary, () -> navigate("settings-appearance", "")),
                modernMenuRow("bell", ui.text, "实况通知", "", liveSummary, () -> navigate("settings-live", "")),
                modernMenuRow("bolt", ui.text, "提醒与后台", "", "", () -> navigate("settings-notifications", "")),
                modernMenuRow("link", ui.text, "服务与关于", "", installedVersionLabel(), () -> navigate("settings-support", ""))));

        addAccountSection(column, "帮助与反馈", menuGroup(
                modernMenuRow("help", ui.text, "新手引导", "", "", this::showOnboarding),
                modernMenuRow("edit", ui.text, "反馈与建议", "", "", this::showFeedbackSheet),
                modernMenuRow("monitor", ui.text, "下载电脑端", "", "", () -> openPublicUrl(FeedbackChannel.RELEASES))));

        LinearLayout.LayoutParams secLp = wrap();
        secLp.topMargin = ui.dp(16);
        if (isDemoMode()) {
            column.addView(menuGroup(
                    modernMenuRow("shield", ui.text, "隐私政策", "", "", this::showPrivacyPolicySheet),
                    modernMenuRow("logout", ui.accent, "退出演示模式", "", "", this::exitDemoMode)), secLp);
        } else {
            column.addView(menuGroup(
                    modernMenuRow("shield", ui.text, "隐私政策", "", "", this::showPrivacyPolicySheet),
                    modernMenuRow("logout", ui.errCoral, "退出当前手机", "", "", () -> confirm("退出 Monitor？", "这台手机会断开账号连接，并结束当前实况\n电脑上的任务不受影响", "退出", this::logout)),
                    modernMenuRow("close", ui.errCoral, "注销并删除账号", "", "", this::confirmDeleteAccount)), secLp);
        }

        updateAccountHeader();
    }
    private void fetchAccountSnapshot() {
        if (!visible || !page.equals("account") || loadedToken.isEmpty() || snapshotBusy) return;
        final long requestedData = dataRevision.capture();
        request("GET", "/api/native/workbench", null, (value, revision) -> {
            if (value != null && dataRevision.accepts(requestedData)) {
                snapshot = value; failed = false; lastSuccess = SystemClock.elapsedRealtime();
                MonitorWidgetUpdater.cacheWorkbench(this, value, loadedToken);
                if (page.equals("account")) updateAccountHeader();
            }
        });
    }
    private void addAccountSection(LinearLayout column, String label, View group) {
        TextView heading = ui.text(label, 13, false);
        heading.setTypeface(ui.medium);
        styleWallpaperCaption(heading);
        heading.setPaddingRelative(ui.dp(16), 0, ui.dp(16), 0);
        LinearLayout.LayoutParams section = wrap();
        section.topMargin = ui.dp(18); section.bottomMargin = ui.dp(8);
        column.addView(heading, section);
        column.addView(group, wrap());
    }
    private void styleWallpaperCaption(TextView view) {
        if (ui.usesWallpaper) {
            view.setTextColor(ui.dark ? 0xFFE6ECF4 : 0xFF1F2833);
            view.setShadowLayer(ui.dp(5), 0, ui.dp(1), ui.dark ? 0xCC000000 : 0xB0FFFFFF);
        } else {
            view.setTextColor(ui.muted);
        }
    }
    private View modernMenuRow(String icon, int tint, String label, String subtitle, String rightValue, Runnable action) {
        TextView valueView = rightValue == null || rightValue.isEmpty() ? null : ui.tabular(rightValue, 14f, false);
        return modernMenuRowWithValueView(icon, tint, label, subtitle, valueView, action);
    }
    private View modernMenuRowWithValueView(String icon, int tint, String label, String subtitle, TextView rightValueView, Runnable action) {
        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPaddingRelative(ui.dp(18), ui.dp(14), ui.dp(16), ui.dp(14));
        row.setMinimumHeight(ui.dp(56));

        boolean destructive = tint == ui.errCoral || tint == ui.danger;
        NativeUi.Icon glyph = (NativeUi.Icon) ui.icon(icon, 20);
        glyph.setInk(destructive ? ui.danger : ui.text);
        glyph.setAlpha(destructive ? 0.9f : 0.78f);
        glyph.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(glyph, new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)));

        LinearLayout words = ui.column();
        words.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        TextView name = ui.text(label, 16f, false);
        if (destructive) name.setTextColor(ui.danger);
        ui.applyControlSpacing(name);
        words.addView(name, wrap());
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sub = ui.text(subtitle, 12.5f, false);
            sub.setTextColor(ui.muted);
            sub.setSingleLine(true);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            ui.applyControlSpacing(sub);
            LinearLayout.LayoutParams subLp = wrap();
            subLp.topMargin = ui.dp(2.5f);
            words.addView(sub, subLp);
        }
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(0, -2, 1);
        textParams.setMarginStart(ui.dp(14)); textParams.setMarginEnd(ui.dp(8));
        row.addView(words, textParams);

        if (rightValueView != null) {
            rightValueView.setTypeface(ui.regular);
            rightValueView.setTextColor(ui.muted);
            rightValueView.setSingleLine(true);
            rightValueView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams rvLp = new LinearLayout.LayoutParams(-2, -2);
            rvLp.setMarginEnd(ui.dp(6));
            row.addView(rightValueView, rvLp);
        }
        View chevron = ui.icon("chevron", 16);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(chevron);
        row.setFocusable(true);
        row.setContentDescription(subtitle != null && !subtitle.isEmpty() ? label + "，" + subtitle : label);
        row.setAccessibilityDelegate(NativeUi.buttonAccessibility());
        row.setOnClickListener(v -> { ui.tickHaptic(v); if (action != null) action.run(); });
        return row;
    }
    private void updateAccountHeader() {
        if (!page.equals("account") || accountCard == null) return;
        boolean unavailable = account == null, retry = unavailable && accountFailed && !accountBusy;
        String name = unavailable ? (retry ? "暂时无法读取账号" : "正在读取账号…") : user().optString("display_name", user().optString("username", "我的账号"));
        accountName.setText(name); accountName.setTextColor(unavailable ? ui.muted : ui.text);
        if (accountSubtitle != null) {
            String uname = unavailable ? "" : user().optString("username", "").trim();
            String sub = unavailable
                    ? (retry ? "点按右侧重试" : "正在读取个人资料")
                    : (uname.isEmpty() ? "个人资料与头像" : (uname.contains("@") ? uname : "@" + uname));
            accountSubtitle.setText(sub);
            accountSubtitle.setTextColor(ui.muted);
        }
        accountCard.setContentDescription("个人资料，" + name);
        String picture = unavailable ? "" : user().optString("avatar");
        if (!picture.equals(accountAvatar.getTag())) bindAvatar(accountAvatar, picture);
        accountRetry.setEnabled(retry); accountRetry.setFocusable(retry); accountRetry.setVisibility(retry ? View.VISIBLE : View.INVISIBLE);
        accountChevron.setVisibility(retry ? View.INVISIBLE : View.VISIBLE);

        int onlineDevs = 0, totalDevs = 0;
        if (snapshot != null) {
            JSONArray comps = devices();
            totalDevs = comps.length();
            for (int i = 0; i < totalDevs; i++) {
                JSONObject c = comps.optJSONObject(i);
                if (c != null && c.optBoolean("online")) onlineDevs++;
            }
        }
        if (accountDevicesValue != null) {
            String devSummary = snapshot == null ? ""
                    : totalDevs == 0 ? "未配对"
                    : onlineDevs > 0 ? (onlineDevs + " 台在线")
                    : (totalDevs + " 台离线");
            accountDevicesValue.setText(devSummary);
        }
        if (accountSyncValue != null) {
            String syncSummary = (account == null && snapshot == null) ? ""
                    : !syncOutput() ? "已关闭"
                    : ("full".equals(streamDepth()) ? "完整" : "轻量");
            accountSyncValue.setText(syncSummary);
        }
        if (accountSessionsValue != null) {
            accountSessionsValue.setText(accountSessionsSummary());
        }
    }
    private View menu(String icon, String label, Runnable action) {
        return modernMenuRow(icon, ui.text, label, "", "", action);
    }
    private LinearLayout menuGroup(View... rows) {
        LinearLayout group = ui.column(); group.setBackground(ui.specularCard(ui.surface, 24, 0, false)); group.setClipToOutline(true);
        for (int i = 0; i < rows.length; i++) {
            if (i > 0) {
                View separator = new View(this); separator.setBackgroundColor(ui.line); separator.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                LinearLayout.LayoutParams line = new LinearLayout.LayoutParams(-1, Math.max(1, ui.dp(.5f))); line.leftMargin = ui.dp(52); line.rightMargin = ui.dp(18); group.addView(separator, line);
            }
            rows[i].setBackground(ui.ripple(Color.TRANSPARENT, 0)); group.addView(rows[i], wrap());
        }
        return group;
    }
    private void buildUsage() {
        LinearLayout column = content(); nativeUsage = new NativeUsagePage(ui, this::showHelp, () -> { nextUsage = 0; fetchUsage(); }, () -> UsageAlerts.showSettings(this));
        nativeUsage.restoreState(usagePageState); nativeUsage.update(usageSummary, usageBusy, usageFailed); column.addView(nativeUsage.view, wrap());
    }
    private void buildAppearanceSettings(LinearLayout column) {
        settingsSection(column, "界面风格");
        column.addView(buildUiStyleCard(), wrap());
        column.addView(ui.space(20));
        if (ui.isMaterial) {
            settingsSection(column, "主题色彩");
            if (Build.VERSION.SDK_INT >= 31) {
                column.addView(buildMaterialColorCard(), wrap());
                if (!ui.monetActive) column.addView(ui.space(14));
            }
            if (!ui.monetActive) {
                appearancePage = new NativeAppearancePage(ui, mode -> {
                    if (!visible || !(page.equals("settings-appearance") || page.equals("settings-background")) || isFinishing() || isDestroyed()) return;
                    NativeAppearancePreferences.setMode(this, mode);
                    savePosition(); recreate();
                });
                column.addView(appearancePage.view, wrap());
                if (wallpaperResult != null) appearancePage.show(wallpaperResult);
            }
        } else {
            appearancePage = new NativeAppearancePage(ui, mode -> {
                if (!visible || !(page.equals("settings-appearance") || page.equals("settings-background")) || isFinishing() || isDestroyed()) return;
                NativeAppearancePreferences.setMode(this, mode);
                savePosition(); recreate();
            });
            settingsSection(column, "背景");
            column.addView(appearancePage.view, wrap());
            if (wallpaperResult != null) appearancePage.show(wallpaperResult);
            column.addView(ui.space(20));
            settingsSection(column, "卡片材质");
            column.addView(buildLiquidGlassControlCard(), wrap());
        }
    }
    private View buildUiStyleCard() {
        LinearLayout card = ui.column();
        card.setBackground(ui.specularCard(ui.surface, NativeUi.CARD_RADIUS, 0, false));
        card.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12));
        LinearLayout row = ui.row();
        row.setGravity(Gravity.TOP);
        String[] styles = NativeAppearancePolicy.uiStyles();
        for (int i = 0; i < styles.length; i++) {
            final String styleKey = styles[i];
            final boolean selected = styleKey.equals(ui.uiStyle);
            LinearLayout tile = ui.column();
            tile.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));
            android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
            shape.setCornerRadius(ui.dp(18));
            if (selected) {
                int activeFill = ui.isMaterial ? ui.soft : NativeUi.withAlpha(ui.accent, ui.dark ? 42 : 20);
                shape.setColor(activeFill);
                shape.setStroke(Math.max(2, ui.dp(1.5f)), ui.accent);
            } else {
                shape.setColor(NativeUi.withAlpha(ui.soft, ui.dark ? 90 : 120));
            }
            tile.setBackground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(NativeUi.withAlpha(ui.accent, 32)),
                    shape,
                    ui.rounded(Color.WHITE, 18)));
            LinearLayout top = ui.row();
            TextView title = ui.text(NativeAppearancePolicy.uiStyleLabel(styleKey), 14.5f, selected);
            title.setTypeface(selected ? ui.strong : ui.medium);
            title.setTextColor(selected && ui.isMaterial ? ui.onSoft : ui.text);
            title.setSingleLine(true);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            ui.applyControlSpacing(title);
            top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
            if (selected) {
                NativeUi.Icon check = (NativeUi.Icon) ui.icon("check", 16);
                check.setInk(ui.accent);
                LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ui.dp(16), ui.dp(16));
                cLp.setMarginStart(ui.dp(6));
                top.addView(check, cLp);
            }
            tile.addView(top, wrap());
            TextView sub = ui.text(NativeAppearancePolicy.uiStyleSubtitle(styleKey), 12f, false);
            sub.setTextColor(selected && ui.isMaterial ? NativeUi.withAlpha(ui.onSoft, 200) : ui.muted);
            sub.setSingleLine(true);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            ui.applyControlSpacing(sub);
            LinearLayout.LayoutParams subLp = wrap();
            subLp.topMargin = ui.dp(4);
            tile.addView(sub, subLp);
            for (View child : new View[]{title, sub}) child.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            tile.setSelected(selected);
            tile.setFocusable(true);
            tile.setClickable(true);
            tile.setContentDescription(NativeAppearancePolicy.uiStyleLabel(styleKey) + "，"
                    + NativeAppearancePolicy.uiStyleSubtitle(styleKey) + (selected ? "，已选择" : ""));
            tile.setAccessibilityDelegate(NativeUi.buttonAccessibility());
            tile.setOnClickListener(v -> {
                ui.tickHaptic(v);
                if (selected || !visible || isFinishing() || isDestroyed()) return;
                NativeAppearancePreferences.setUiStyle(this, styleKey);
                savePosition(); recreate();
            });
            ui.pressFeedback(tile, .98f);
            LinearLayout.LayoutParams tileLp = new LinearLayout.LayoutParams(0, -2, 1);
            if (i > 0) tileLp.setMarginStart(ui.dp(10));
            row.addView(tile, tileLp);
        }
        card.addView(row, wrap());
        return card;
    }
    private View buildMaterialColorCard() {
        LinearLayout card = ui.column();
        card.setBackground(ui.specularCard(ui.surface, NativeUi.CARD_RADIUS, 0, false));
        card.setPadding(ui.dp(18), ui.dp(14), ui.dp(18), ui.dp(14));

        LinearLayout toggleRow = ui.row();
        toggleRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout words = ui.column();
        TextView heading = ui.text("动态壁纸取色", 16f, true);
        ui.applyControlSpacing(heading);
        words.addView(heading, wrap());
        TextView sub = ui.text("跟随系统壁纸自动生成 Material You 配色", 12.5f, false);
        sub.setTextColor(ui.muted);
        ui.applyControlSpacing(sub);
        LinearLayout.LayoutParams subLp = wrap();
        subLp.topMargin = ui.dp(3);
        words.addView(sub, subLp);
        LinearLayout.LayoutParams wLp = new LinearLayout.LayoutParams(0, -2, 1);
        wLp.setMarginEnd(ui.dp(12));
        toggleRow.addView(words, wLp);

        Switch monetSwitch = new Switch(this);
        monetSwitch.setShowText(false);
        monetSwitch.setMinHeight(ui.dp(48));
        monetSwitch.setContentDescription("动态壁纸取色");
        monetSwitch.setChecked(ui.dynamicColor);
        ui.styleSwitch(monetSwitch);
        monetSwitch.setOnCheckedChangeListener((button, checked) -> {
            ui.tickHaptic(button);
            NativeAppearancePreferences.setDynamicColor(this, checked);
            savePosition();
            recreate();
        });
        toggleRow.addView(monetSwitch, new LinearLayout.LayoutParams(-2, -2));
        card.addView(toggleRow, wrap());

        if (ui.monetActive) {
            LinearLayout paletteRow = ui.row();
            LinearLayout.LayoutParams prLp = wrap();
            prLp.topMargin = ui.dp(12);
            int[] tones = {ui.accent, ui.soft, ui.tertiaryContainer, ui.navSurface};
            String[] names = {"主色", "容器", "点缀", "导航"};
            for (int i = 0; i < tones.length; i++) {
                LinearLayout chip = ui.row();
                chip.setGravity(Gravity.CENTER);
                chip.setPadding(ui.dp(8), ui.dp(6), ui.dp(8), ui.dp(6));
                android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
                bg.setCornerRadius(ui.dp(12));
                bg.setColor(NativeUi.withAlpha(ui.soft, ui.dark ? 110 : 140));
                chip.setBackground(bg);
                View dot = new View(this);
                android.graphics.drawable.GradientDrawable dotShape = new android.graphics.drawable.GradientDrawable();
                dotShape.setCornerRadius(ui.dp(6));
                dotShape.setColor(tones[i]);
                dotShape.setStroke(Math.max(1, ui.dp(0.8f)), ui.line);
                dot.setBackground(dotShape);
                chip.addView(dot, new LinearLayout.LayoutParams(ui.dp(12), ui.dp(12)));
                TextView tag = ui.text(names[i], 11.5f, false);
                tag.setTextColor(ui.muted);
                ui.applyControlSpacing(tag);
                LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(-2, -2);
                tLp.setMarginStart(ui.dp(6));
                chip.addView(tag, tLp);
                chip.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
                LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, -2, 1);
                if (i > 0) cLp.setMarginStart(ui.dp(8));
                paletteRow.addView(chip, cLp);
            }
            card.addView(paletteRow, prLp);
        }
        return card;
    }
    private void buildSettings() {
        LinearLayout column = content();
        switch (page) {
            case "settings-background":
            case "settings-appearance":
                buildAppearanceSettings(column);
                break;
            case "settings-live":
                if (!TrackingService.trackedId.isEmpty()) {
                    settingsSection(column, "当前追踪");
                    column.addView(menuGroup(modernMenuRow("close", ui.errCoral, "停止实况通知跟踪", "", "", () -> {
                        TrackingService.requestStop(this, TrackingService.generation);
                        savePosition(); showPage(false);
                    })), wrap());
                    column.addView(ui.space(20));
                }
                settingsSection(column, "实况展示与隐私");
                column.addView(menuGroup(
                        modernMenuRow("bell", ui.text, "实况内容与样式", "自定义通知栏、状态栏与锁屏实况信息", "", () -> showSettingsSheet("display")),
                        modernMenuRow("shield", ui.text, "锁屏隐私保护", "控制锁屏界面是否隐藏任务具体内容", "", () -> showSettingsSheet("privacy"))), wrap());
                column.addView(ui.space(20));
                settingsSection(column, "通知通道与系统适配");
                String liveHelpLabel = DeviceBrand.detect(Build.MANUFACTURER, Build.BRAND).helpMenuLabel();
                if (Build.VERSION.SDK_INT >= 36) {
                    column.addView(menuGroup(
                            modernMenuRow("settings", ui.text, "通知渠道与开关", "", "", () -> showSettingsSheet("notifications")),
                            modernMenuRow("bolt", ui.text, "系统级实况权限", "", "", () -> liveSettings.openPromotionSettings()),
                            modernMenuRow("devices", ui.text, liveHelpLabel, "", "", () -> showSettingsSheet("system-help"))), wrap());
                } else {
                    column.addView(menuGroup(
                            modernMenuRow("settings", ui.text, "通知渠道与开关", "", "", () -> showSettingsSheet("notifications")),
                            modernMenuRow("devices", ui.text, liveHelpLabel, "", "", () -> showSettingsSheet("system-help"))), wrap());
                }
                break;
            case "settings-notifications":
                settingsSection(column, "额度与后台");
                column.addView(menuGroup(
                        modernMenuRow("usage", ui.text, "官方额度提醒", "当官方额度接近耗尽时发送本地提醒", "", () -> showSettingsSheet("alerts")),
                        modernMenuRow("bolt", ui.text, "后台运行与保活", "省电策略白名单与后台连接建议", "", () -> showSettingsSheet("background"))), wrap());
                break;
            case "settings-support": {
                String diagLatency = syncDiagnosticsSample != null && syncDiagnosticsSample.lastRefreshMs >= 0
                        ? NativeSyncDiagnostics.formatDuration(syncDiagnosticsSample.lastRefreshMs).replaceAll("\\s*\\([^)]*\\)$", "") : "";
                settingsSection(column, "连接与诊断");
                column.addView(menuGroup(
                        modernMenuRow("link", ui.text, "服务器地址", "", "", this::showServerSettings),
                        modernMenuRow("bolt", ui.text, "同步链路诊断", "", diagLatency, () -> navigate("sync-diagnostics", ""))), wrap());
                column.addView(ui.space(20));
                settingsSection(column, "版本");
                String updateRowTitle = DistributionChannelPolicy.isGooglePlay(this) ? "前往 Google Play 更新" : "检查应用更新";
                column.addView(menuGroup(
                        modernMenuRow("shield", ui.text, "隐私政策", "", "", this::showPrivacyPolicySheet),
                        modernMenuRow("refresh", ui.text, updateRowTitle, "", installedVersionLabel(), () -> DistributionChannelPolicy.openUpdatePage(this))), wrap());
                if (!isDemoMode()) {
                    column.addView(ui.space(20));
                    settingsSection(column, "账号与数据删除");
                    column.addView(menuGroup(
                            modernMenuRow("close", ui.errCoral, "注销并删除账号", "", "", this::confirmDeleteAccount)), wrap());
                }
                break;
            }
            case "settings-security":
                settingsSection(column, "当前手机");
                column.addView(menuGroup(modernMenuRow("logout", ui.errCoral, "退出登录", "", "", () -> confirm("退出 Monitor？", "这台手机会断开账号连接，并结束当前实况\n电脑上的任务不受影响", "退出", this::logout))), wrap());
                settingsNote(column, "退出仅断开当前手机连接，电脑上正在运行的任务与本地记录不受影响");
                break;
            default:
                settingsSection(column, "应用设置");
                column.addView(menuGroup(
                        modernMenuRow("globe", ui.text, "界面语言", "", MonitorI18n.preferenceLabel(MonitorI18n.currentPreference()), this::showLanguagePickerSheet),
                        modernMenuRow("palette", ui.text, "外观与显示", "", NativeAppearancePolicy.summaryLabel(ui.uiStyle, ui.monetActive, ui.backgroundMode), () -> navigate("settings-appearance", "")),
                        modernMenuRow("bell", ui.text, "实况通知", "", "", () -> navigate("settings-live", "")),
                        modernMenuRow("bolt", ui.text, "提醒与后台", "", "", () -> navigate("settings-notifications", "")),
                        modernMenuRow("link", ui.text, "服务与关于", "", installedVersionLabel(), () -> navigate("settings-support", ""))), wrap());
                break;
        }
    }
    private View buildLiquidGlassControlCard() {
        LinearLayout card = ui.column();
        card.setBackground(ui.specularCard(ui.surface, NativeUi.CARD_RADIUS, 0, false));
        card.setPadding(ui.dp(18), ui.dp(14), ui.dp(18), ui.dp(14));

        LinearLayout toggleRow = ui.row();
        toggleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView heading = ui.text("液态玻璃", 16f, true);
        ui.applyControlSpacing(heading);
        LinearLayout.LayoutParams wLp = new LinearLayout.LayoutParams(0, -2, 1);
        wLp.setMarginEnd(ui.dp(12));
        toggleRow.addView(heading, wLp);

        Switch glassSwitch = new Switch(this);
        glassSwitch.setShowText(false);
        glassSwitch.setMinHeight(ui.dp(48));
        glassSwitch.setContentDescription("液态玻璃");
        glassSwitch.setChecked(ui.liquidGlass);
        glassSwitch.setThumbTintList(new android.content.res.ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{ui.accent, ui.muted}));
        glassSwitch.setTrackTintList(new android.content.res.ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{NativeUi.withAlpha(ui.accent, ui.dark ? 90 : 65), ui.line}));

        final LinearLayout styleContainer = ui.column();
        styleContainer.setVisibility(ui.liquidGlass ? View.VISIBLE : View.GONE);

        LinearLayout opacityRow = ui.row();
        opacityRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams opLp = wrap();
        opLp.topMargin = ui.dp(10);

        TextView styleLabel = ui.text("通透度", 13.5f, false);
        styleLabel.setTextColor(ui.muted);
        opacityRow.addView(styleLabel, new LinearLayout.LayoutParams(-2, -2));

        LinearLayout styleRow = ui.row();
        styleRow.setBackground(ui.rounded(ui.soft, 14));
        styleRow.setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4));
        final String[] styles = NativeAppearancePolicy.glassStyles();
        final TextView[] styleButtons = new TextView[styles.length];
        Runnable syncStyleButtons = () -> {
            for (int i = 0; i < styles.length; i++) {
                boolean active = styles[i].equals(ui.glassStyle);
                TextView btn = styleButtons[i];
                btn.setSelected(active);
                btn.setTypeface(active ? ui.medium : ui.regular);
                btn.setTextColor(active ? (ui.isMaterial ? ui.onAccent : (ui.dark ? ui.bg : Color.WHITE)) : ui.muted);
                btn.setBackground(ui.ripple(active ? (ui.isMaterial ? ui.accent : ui.text) : Color.TRANSPARENT, ui.isMaterial ? 20 : 10));
            }
        };
        for (int i = 0; i < styles.length; i++) {
            final String sKey = styles[i];
            TextView btn = ui.text(NativeAppearancePolicy.glassStyleLabel(sKey), 13.5f, false);
            btn.setGravity(Gravity.CENTER);
            btn.setMinHeight(ui.dp(36));
            btn.setClickable(true);
            btn.setFocusable(true);
            btn.setAccessibilityDelegate(NativeUi.buttonAccessibility());
            btn.setOnClickListener(v -> {
                if (sKey.equals(ui.glassStyle)) return;
                ui.tickHaptic(v);
                ui.glassStyle = sKey;
                NativeAppearancePreferences.setGlassStyle(this, sKey);
                syncStyleButtons.run();
                invalidateAllCards(root);
            });
            styleButtons[i] = btn;
            styleRow.addView(btn, new LinearLayout.LayoutParams(0, -2, 1));
        }
        syncStyleButtons.run();
        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(0, -2, 1);
        srLp.setMarginStart(ui.dp(12));
        opacityRow.addView(styleRow, srLp);
        styleContainer.addView(opacityRow, opLp);

        glassSwitch.setOnCheckedChangeListener((button, checked) -> {
            ui.tickHaptic(button);
            ui.liquidGlass = checked;
            NativeAppearancePreferences.setLiquidGlass(this, checked);
            savePosition();
            recreate();
        });
        toggleRow.addView(glassSwitch, new LinearLayout.LayoutParams(-2, -2));

        card.addView(toggleRow, wrap());
        card.addView(styleContainer, wrap());
        return card;
    }
    private static void invalidateAllCards(View view) {
        if (view == null) return;
        if (view.getBackground() != null) view.getBackground().invalidateSelf();
        view.invalidate();
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) invalidateAllCards(group.getChildAt(i));
        }
    }
    private void settingsNote(LinearLayout column, String value) {
        TextView note = ui.body(value.trim(), 13);
        styleWallpaperCaption(note);
        LinearLayout.LayoutParams params = wrap(); params.topMargin = ui.dp(14); params.leftMargin = ui.dp(4); params.rightMargin = ui.dp(4); column.addView(note, params);
    }
    private void refreshWallpaper() {
        if (!ui.usesWallpaper || !visible || isFinishing() || isDestroyed()) return;
        if (bingWallpaper == null) bingWallpaper = new NativeBingWallpaper(getApplicationContext());
        bingWallpaper.load(result -> {
            if (!visible || isFinishing() || isDestroyed() || !ui.usesWallpaper) return;
            cachedBingResult = result;
            wallpaperResult = result;
            ui.setWallpaperBitmap(result.bitmap);
            root.setBackground(new NativeAppBackground(ui.bg, ui.dark, result.bitmap));
            invalidateAllCards(root);
            if (bottomBar != null) bottomBar.refreshBackdrop();
            if (appearancePage != null) appearancePage.show(result);
        });
    }
    private void showSettingsSheet(String key) {
        if (!visible || loadedToken.isEmpty() || !page.equals(NativeNavigationPolicy.settingsSheetParent(key))) return;
        currentSettingsSheet = key; settingsSheetDialog = null;
        switch (key) {
            case "display": liveSettings.showPresentation(); break;
            case "privacy": liveSettings.showPrivacySettings(); break;
            case "notifications": liveSettings.showNotificationSettings(); break;
            case "background": liveSettings.showBackgroundHelp(); break;
            case "alerts": settingsSheetDialog = UsageAlerts.showSettings(this); break;
            case "system-help": liveSettings.showSystemHelp(); break;
            default: currentSettingsSheet = ""; break;
        }
    }
    private String showingSettingsSheet() {
        boolean showing = settingsSheetDialog != null && settingsSheetDialog.isShowing() || liveSettings.isShowing();
        return showing && page.equals(NativeNavigationPolicy.settingsSheetParent(currentSettingsSheet)) ? currentSettingsSheet : "";
    }
    private void restoreSettingsSheet() {
        if (pendingSettingsSheet.isEmpty()) return;
        final String key = pendingSettingsSheet; pendingSettingsSheet = "";
        final long revision = pageEpoch;
        handler.post(() -> { if (visible && samePage(revision)) showSettingsSheet(key); });
    }
    private void settingsSection(LinearLayout column, String label) {
        TextView heading = ui.text(label, 13, false);
        heading.setTypeface(ui.medium);
        styleWallpaperCaption(heading);
        heading.setPadding(ui.dp(14), 0, 0, 0); column.addView(heading, wrap()); column.addView(ui.space(8));
    }
    private ImageView avatar(String value, int size) {
        ImageView image = new ImageView(this); image.setLayoutParams(new LinearLayout.LayoutParams(ui.dp(size), ui.dp(size))); image.setScaleType(ImageView.ScaleType.CENTER_CROP); image.setBackground(ui.rounded(ui.soft, size / 2f)); image.setClipToOutline(true); image.setContentDescription("头像"); bindAvatar(image, value); return image;
    }
    private void bindAvatar(ImageView target, String value) {
        target.setTag(value); target.setImageResource(R.drawable.app_icon); final long epoch = sessionEpoch;
        if (value == null || value.isEmpty()) return;
        worker.execute(() -> { Bitmap decoded = NativeAvatar.decode(value); handler.post(() -> { if (!isDestroyed() && epoch == sessionEpoch && value.equals(target.getTag()) && decoded != null) target.setImageBitmap(decoded); else if (decoded != null) decoded.recycle(); }); });
    }
    private void buildProfile() {
        LinearLayout column = content(); if (account == null && !profileDraft) { placeholder(column, "正在读取资料"); return; }
        if (!profileDraft) { draftName = user().optString("display_name", user().optString("username")); draftAvatar = user().optString("avatar"); profileDraft = true; }
        LinearLayout avatarCard = ui.card();
        avatarCard.setGravity(Gravity.CENTER_HORIZONTAL);
        avatarCard.setPadding(ui.dp(20), ui.dp(22), ui.dp(20), ui.dp(18));
        FrameLayout ring = new FrameLayout(this);
        ring.setPadding(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3));
        ring.setBackground(ui.rounded(ui.soft, 45));
        avatarView = avatar(draftAvatar, 84);
        ring.addView(avatarView, new FrameLayout.LayoutParams(ui.dp(84), ui.dp(84), Gravity.CENTER));
        avatarCard.addView(ring, new LinearLayout.LayoutParams(ui.dp(90), ui.dp(90)));
        avatarCard.addView(ui.space(16));
        LinearLayout picBtns = ui.row();
        avatarPickButton = ui.button(avatarBusy ? "处理中…" : "更换头像", false, this::pickAvatar);
        avatarPickButton.setEnabled(!avatarBusy);
        avatarPickButton.setMinHeight(ui.dp(42));
        LinearLayout.LayoutParams pickLp = new LinearLayout.LayoutParams(0, -2, 1);
        pickLp.setMarginEnd(ui.dp(8));
        picBtns.addView(avatarPickButton, pickLp);
        TextView clearBtn = ui.button("恢复默认", false, () -> { if (avatarBusy) { notice("头像正在处理，请稍候"); return; } draftAvatar = ""; bindAvatar(avatarView, ""); });
        clearBtn.setMinHeight(ui.dp(42));
        clearBtn.setTextColor(ui.muted);
        picBtns.addView(clearBtn, new LinearLayout.LayoutParams(0, -2, 1));
        avatarCard.addView(picBtns, wrap());
        column.addView(avatarCard, wrap());
        column.addView(ui.space(16));

        LinearLayout nameCard = ui.card();
        TextView label = ui.text("显示昵称", 14, true);
        label.setTextColor(ui.muted);
        nameCard.addView(label, wrap()); nameCard.addView(ui.space(10));
        nameInput = input("你的名字", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        nameInput.setText(draftName);
        nameInput.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(40)});
        nameInput.setSingleLine(true);
        nameCard.addView(nameInput, wrap());
        column.addView(nameCard, wrap());
        column.addView(ui.space(18));

        profileSaveButton = ui.button("保存资料", this::saveProfile);
        profileSaveButton.setEnabled(!avatarBusy);
        profileSaveButton.setAlpha(avatarBusy ? .5f : 1f);
        column.addView(profileSaveButton, wrap());
        if (account != null && account.optBoolean("google_login")) {
            column.addView(ui.space(18));
            column.addView(menuGroup(modernMenuRow("globe", ui.text, account.optBoolean("google_linked") ? "管理 Google 账号绑定" : "连接 Google 账号", "", "", () -> external(NativeApi.ORIGIN + "/#/profile"))), wrap());
        }
    }
    private void captureDraft() { if (page.equals("profile") && nameInput != null) draftName = nameInput.getText().toString(); }
    private void saveProfile() {
        if (avatarBusy) { notice("头像正在处理，请稍候"); return; }
        captureDraft(); String name = draftName.trim(); if (name.isEmpty() || name.length() > 40) { notice("昵称需为 1–40 个字符"); return; }
        final String submittedAvatar = draftAvatar, submittedName = draftName;
        mutate("profile", "PATCH", "/api/native/profile", json("display_name", name, "avatar", submittedAvatar), (result, revision) -> {
            JSONObject updated = result.optJSONObject("user"); if (updated != null && account != null) try { account.put("user", updated); } catch (Exception ignored) { }
            // Edits made while saving remain a draft. A late save never redirects another page.
            captureDraft(); if (draftName.equals(submittedName) && draftAvatar.equals(submittedAvatar)) profileDraft = false;
            if (samePage(revision)) { notice("资料已保存"); if (!profileDraft) navigate("account", ""); }
        });
    }
    private void pickAvatar() {
        if (avatarBusy) return;
        pickerToken = loadedToken; pickerPage = pageKey(); pickerEpoch = pageEpoch;
        try { startActivityForResult(NativeAvatar.pickerIntent(), 22); } catch (Exception failure) { notice("暂时无法打开相册"); }
    }
    private void buildSync() {
        LinearLayout column = content(); if (account == null) { placeholder(column, "正在读取同步设置"); return; }
        LinearLayout card = ui.card();
        LinearLayout top = ui.row();
        top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout words = ui.column();
        TextView heading = ui.text("同步会话流与任务输出", 16, true);
        ui.applyControlSpacing(heading);
        words.addView(heading, wrap());
        TextView sub = ui.text("在手机实时查看会话流、思考过程、代码修改与配套文件", 13f, false);
        sub.setTextColor(ui.muted);
        LinearLayout.LayoutParams subLp = wrap(); subLp.topMargin = ui.dp(4);
        words.addView(sub, subLp);
        LinearLayout.LayoutParams wLp = new LinearLayout.LayoutParams(0, -2, 1);
        wLp.setMarginEnd(ui.dp(12));
        top.addView(words, wLp);

        final LinearLayout depthContainer = ui.column();
        depthContainer.setVisibility(syncOutput() ? View.VISIBLE : View.GONE);

        View sep = new View(this);
        sep.setBackgroundColor(ui.line);
        LinearLayout.LayoutParams sepLp = new LinearLayout.LayoutParams(-1, Math.max(1, ui.dp(0.6f)));
        sepLp.topMargin = ui.dp(14);
        sepLp.bottomMargin = ui.dp(12);
        depthContainer.addView(sep, sepLp);

        TextView depthTitle = ui.text("会话流默认展示深度", 13.5f, false);
        depthTitle.setTextColor(ui.muted);
        depthContainer.addView(depthTitle, wrap());
        depthContainer.addView(ui.space(8));

        LinearLayout depthRow = ui.row();
        depthRow.setBackground(ui.rounded(ui.soft, 14));
        depthRow.setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4));
        final String[] depthKeys = {"light", "full"};
        final String[] depthLabels = {"轻量精选", "完整原始"};
        final TextView[] depthBtns = new TextView[2];
        final TextView depthHint = ui.text("", 12.2f, false);
        depthHint.setTextColor(ui.muted);

        final Runnable syncDepthUi = () -> {
            String cur = streamDepth();
            for (int i = 0; i < 2; i++) {
                boolean active = depthKeys[i].equals(cur);
                TextView btn = depthBtns[i];
                btn.setSelected(active);
                btn.setTypeface(active ? ui.medium : ui.regular);
                btn.setTextColor(active ? (ui.isMaterial ? ui.onAccent : (ui.dark ? ui.bg : Color.WHITE)) : ui.muted);
                btn.setBackground(ui.ripple(active ? (ui.isMaterial ? ui.accent : ui.text) : Color.TRANSPARENT, ui.isMaterial ? 20 : 10));
            }
            depthHint.setText("full".equals(cur)
                    ? "默认同步更长命令输出（320 行）与代码查阅预览片段，适合在手机深度排查日志与源码"
                    : "自动聚合连续查阅、内联代码修改 Diff 与命令末尾 40 行摘要；单条长输出仍可随时点按展开全文");
        };

        for (int i = 0; i < 2; i++) {
            final String dKey = depthKeys[i];
            TextView btn = ui.text(depthLabels[i], 13.5f, false);
            btn.setGravity(Gravity.CENTER);
            btn.setMinHeight(ui.dp(36));
            btn.setClickable(true);
            btn.setFocusable(true);
            btn.setAccessibilityDelegate(NativeUi.buttonAccessibility());
            btn.setOnClickListener(v -> {
                if (dKey.equals(streamDepth())) return;
                ui.tickHaptic(v);
                saveStreamDepthPreference(dKey);
                syncDepthUi.run();
            });
            depthBtns[i] = btn;
            depthRow.addView(btn, new LinearLayout.LayoutParams(0, -2, 1));
        }
        syncDepthUi.run();
        depthContainer.addView(depthRow, wrap());
        LinearLayout.LayoutParams dhLp = wrap();
        dhLp.topMargin = ui.dp(9);
        depthContainer.addView(depthHint, dhLp);

        outputSwitch = new Switch(this);
        outputSwitch.setShowText(false);
        outputSwitch.setMinHeight(ui.dp(48));
        outputSwitch.setContentDescription("同步会话流与任务输出");
        outputSwitch.setChecked(syncOutput());
        outputSwitch.setThumbTintList(new android.content.res.ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{ui.accent, ui.muted}));
        outputSwitch.setTrackTintList(new android.content.res.ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{NativeUi.withAlpha(ui.accent, ui.dark ? 90 : 65), ui.line}));
        outputSwitch.setOnCheckedChangeListener((button, checked) -> {
            if (updatingSwitch) return; updatingSwitch = true; outputSwitch.setChecked(syncOutput()); updatingSwitch = false;
            Runnable save = () -> mutate("sync", "PATCH", "/api/native/preferences", json("sync_output", checked), (result, revision) -> {
                applyOutputPreference(checked);
                if (samePage(revision) && outputSwitch != null) {
                    updatingSwitch = true; outputSwitch.setChecked(checked); updatingSwitch = false;
                    depthContainer.setVisibility(checked ? View.VISIBLE : View.GONE);
                    syncDepthUi.run();
                }
            });
            if (checked) confirm("开启会话与结果同步？", "开启后，可在已登录设备查看实时会话流、代码变更和配套交付文件", "开启", save); else save.run();
        });
        top.addView(outputSwitch, new LinearLayout.LayoutParams(-2, -2));
        card.addView(top, wrap());
        card.addView(depthContainer, wrap());
        column.addView(card, wrap());
        settingsNote(column, "所有会话内容在离开电脑前均自动执行本地脱敏，过滤 .env、API Key、Bearer 凭据与私钥文件；关闭上方开关时立即清空服务端缓存");
    }
    private void loadSavedSyncDiagnostics() {
        String fp = tokenFingerprint(loadedToken);
        if (fp.isEmpty()) { syncDiagnosticsSample = NativeSyncDiagnostics.empty(); return; }
        android.content.SharedPreferences prefs = getSharedPreferences("native_sync_diag", MODE_PRIVATE);
        if (!fp.equals(prefs.getString("fingerprint", ""))) { syncDiagnosticsSample = NativeSyncDiagnostics.empty(); return; }
        syncDiagnosticsSample = new NativeSyncDiagnostics.Sample(
                prefs.getLong("first_screen_ms", -1),
                prefs.getLong("last_refresh_ms", -1),
                prefs.getLong("computer_completed_ms", 0),
                prefs.getLong("server_received_ms", 0),
                prefs.getLong("phone_displayed_ms", 0));
    }
    private void recordSyncDiagnostics(JSONObject workbenchSnapshot, long durationMs, boolean wasFirstScreen) {
        syncDiagnosticsSample = NativeSyncDiagnostics.recordWorkbench(
                syncDiagnosticsSample, workbenchSnapshot, durationMs, System.currentTimeMillis(), wasFirstScreen);
        String fp = tokenFingerprint(loadedToken);
        if (!fp.isEmpty()) {
            getSharedPreferences("native_sync_diag", MODE_PRIVATE).edit()
                    .putString("fingerprint", fp)
                    .putLong("first_screen_ms", syncDiagnosticsSample.firstScreenMs)
                    .putLong("last_refresh_ms", syncDiagnosticsSample.lastRefreshMs)
                    .putLong("computer_completed_ms", syncDiagnosticsSample.computerCompletedMs)
                    .putLong("server_received_ms", syncDiagnosticsSample.serverReceivedMs)
                    .putLong("phone_displayed_ms", syncDiagnosticsSample.phoneDisplayedMs)
                    .apply();
        }
        if (page.equals("sync-diagnostics")) renderSyncDiagnostics();
    }
    private void buildSyncDiagnostics() {
        LinearLayout column = content();
        syncDiagnosticsBody = ui.column();
        column.addView(syncDiagnosticsBody, wrap());
        renderSyncDiagnostics();
    }
    private void renderSyncDiagnostics() {
        if (syncDiagnosticsBody == null || !page.equals("sync-diagnostics")) return;
        syncDiagnosticsBody.removeAllViews();
        NativeSyncDiagnostics.Sample sample = syncDiagnosticsSample;
        LinearLayout summaryCard = ui.card();
        summaryCard.addView(ui.heading("首屏与刷新耗时", 16), wrap());
        summaryCard.addView(ui.space(12));
        addDiagnosticRow(summaryCard, "最近一次首屏耗时", NativeSyncDiagnostics.formatDuration(sample.firstScreenMs), true);
        summaryCard.addView(ui.space(10));
        addDiagnosticRow(summaryCard, "最近一次刷新耗时", NativeSyncDiagnostics.formatDuration(sample.lastRefreshMs), false);
        syncDiagnosticsBody.addView(summaryCard, wrap());
        syncDiagnosticsBody.addView(ui.space(14));

        LinearLayout timelineCard = ui.card();
        timelineCard.addView(ui.heading("三段时间点（本机时区）", 16), wrap());
        timelineCard.addView(ui.space(12));
        addDiagnosticRow(timelineCard, "电脑完成", NativeSyncDiagnostics.formatTimestamp(sample.computerCompletedMs, null), false);
        timelineCard.addView(ui.space(10));
        addDiagnosticRow(timelineCard, "服务收到", NativeSyncDiagnostics.formatTimestamp(sample.serverReceivedMs, null), false);
        timelineCard.addView(ui.space(10));
        addDiagnosticRow(timelineCard, "手机显示", NativeSyncDiagnostics.formatTimestamp(sample.phoneDisplayedMs, null), true);
        timelineCard.addView(ui.space(14));
        View divider = new View(this); divider.setBackgroundColor(ui.line);
        timelineCard.addView(divider, new LinearLayout.LayoutParams(-1, Math.max(1, ui.dp(1))));
        timelineCard.addView(ui.space(12));
        addDiagnosticRow(timelineCard, "电脑 → 服务", NativeSyncDiagnostics.formatLeg(sample.computerCompletedMs, sample.serverReceivedMs), false);
        timelineCard.addView(ui.space(8));
        addDiagnosticRow(timelineCard, "服务 → 手机", NativeSyncDiagnostics.formatLeg(sample.serverReceivedMs, sample.phoneDisplayedMs), false);
        syncDiagnosticsBody.addView(timelineCard, wrap());
        syncDiagnosticsBody.addView(ui.space(14));

        LinearLayout diagnosisCard = ui.card();
        diagnosisCard.addView(ui.heading("分段定位说明", 16), wrap());
        diagnosisCard.addView(ui.space(8));
        TextView explain = ui.text(NativeSyncDiagnostics.diagnosis(sample), 14, false);
        explain.setTextColor(ui.muted);
        diagnosisCard.addView(explain, wrap());
        syncDiagnosticsBody.addView(diagnosisCard, wrap());
        syncDiagnosticsBody.addView(ui.space(18));

        final TextView probeButton = ui.button(snapshotBusy ? "正在测速同步…" : "立即测速同步一次", false, null);
        probeButton.setEnabled(!snapshotBusy);
        probeButton.setOnClickListener(v -> {
            if (snapshotBusy || loadedToken.isEmpty()) return;
            probeButton.setEnabled(false);
            probeButton.setText("正在测速同步…");
            final long probeStarted = SystemClock.elapsedRealtime();
            final boolean wasFirst = snapshot == null;
            final long requestedData = dataRevision.capture();
            final long requestedUsage = ++usageRequestRevision;
            request("GET", "/api/native/workbench", null, (value, revision) -> {
                if (value != null && dataRevision.accepts(requestedData)) {
                    snapshot = value; failed = false; lastSuccess = SystemClock.elapsedRealtime();
                    MonitorWidgetUpdater.cacheWorkbench(this, value, loadedToken);
                    acceptUsage(value.optJSONObject("usage"), requestedUsage);
                    recordSyncDiagnostics(value, Math.max(0, SystemClock.elapsedRealtime() - probeStarted), wasFirst);
                } else if (samePage(revision)) {
                    notice("同步测速未成功，请稍后重试");
                    renderSyncDiagnostics();
                }
            });
        });
        syncDiagnosticsBody.addView(probeButton, wrap());
    }
    private void addDiagnosticRow(LinearLayout parent, String label, String value, boolean emphasize) {
        LinearLayout row = ui.row();
        TextView keyView = ui.text(label, 14, false);
        keyView.setTextColor(ui.muted);
        row.addView(keyView, new LinearLayout.LayoutParams(0, -2, 1));
        TextView valView = ui.text(value, 14, emphasize);
        valView.setTextColor(emphasize ? ui.accent : ui.text);
        valView.setGravity(Gravity.END);
        LinearLayout.LayoutParams valParams = new LinearLayout.LayoutParams(-2, -2);
        valParams.setMarginStart(ui.dp(12));
        row.addView(valView, valParams);
        parent.addView(row, wrap());
    }
    private void applyOutputPreference(boolean enabled) {
        try {
            if (account != null) { JSONObject pref = account.optJSONObject("preferences"); if (pref == null) { pref = new JSONObject(); account.put("preferences", pref); } pref.put("sync_output", enabled); }
            if (snapshot != null) { JSONObject pref = snapshot.optJSONObject("preferences"); if (pref == null) { pref = new JSONObject(); snapshot.put("preferences", pref); } pref.put("sync_output", enabled); }
            if (!enabled) { JSONArray all = tasks(); for (int i = 0; i < all.length(); i++) { JSONObject task = all.optJSONObject(i); if (task != null) { task.put("output", ""); task.put("preview", ""); task.remove("error_analysis"); } } }
        } catch (Exception ignored) { }
        if (taskDetail != null && page.equals("task")) {
            JSONObject task = findTask(selectedId);
            if (task != null) {
                JSONObject comp = findDevice(task.optString("device_id"));
                taskDetail.update(task, comp, stale(), enabled);
                if (taskStreamView != null) taskStreamView.updateTaskContext(task, comp, stale(), enabled, streamDepth());
                if (taskResults != null) taskResults.update(task, enabled);
            }
        }
    }
    private void buildSessions() {
        LinearLayout column = content(); if (account == null) { placeholder(column, "正在读取登录设备"); return; }
        JSONArray readers = array(account, "native_devices"), browsers = array(account, "sessions");
        if (readers.length() > 0) { settingsSection(column, "移动端 App"); }
        for (int i = 0; i < readers.length(); i++) { JSONObject device = readers.optJSONObject(i); if (device != null) sessionCard(column, device, true); }
        if (browsers.length() > 0) { column.addView(ui.space(10)); settingsSection(column, "桌面与浏览器会话"); }
        for (int i = 0; i < browsers.length(); i++) { JSONObject device = browsers.optJSONObject(i); if (device != null) sessionCard(column, device, false); }
        column.addView(ui.space(4));
        column.addView(ui.button("刷新登录列表", false, this::fetchAccount), wrap());
    }
    private void sessionCard(LinearLayout column, JSONObject device, boolean nativeDevice) {
        String id = device.optString("id"), name = device.optString("name", device.optString("device_name", "未命名设备"));
        boolean current = device.optBoolean("current"), parent = !nativeDevice && device.optBoolean("authorizes_current");
        LinearLayout card = ui.card();
        LinearLayout top = ui.row();
        top.setGravity(Gravity.CENTER_VERTICAL);
        NativeUi.Icon glyph = (NativeUi.Icon) ui.icon(nativeDevice ? "shield" : "globe", 22);
        glyph.setInk(ui.text);
        glyph.setAlpha(0.78f);
        top.addView(glyph, new LinearLayout.LayoutParams(ui.dp(22), ui.dp(22)));
        LinearLayout words = ui.column();
        words.addView(ui.text(name, 16, true), wrap());
        TextView detail = ui.text(current ? "当前手机" : parent ? "授权了这台手机" : ("最近活跃 · " + NativePages.relative(device.optString("last_seen"))), 13f, false);
        detail.setTextColor(current ? ui.accent : ui.muted);
        LinearLayout.LayoutParams dLp = wrap(); dLp.topMargin = ui.dp(3);
        words.addView(detail, dLp);
        LinearLayout.LayoutParams wLp = new LinearLayout.LayoutParams(0, -2, 1);
        wLp.setMarginStart(ui.dp(13));
        top.addView(words, wLp);
        card.addView(top, wrap());
        card.addView(ui.space(14));
        TextView revokeBtn = ui.button(current && nativeDevice ? "退出这台手机" : "移除此设备授权", false, () -> {
            String message = parent || current ? "这项操作也会让当前手机退出登录，并结束实况" : "退出后，该设备需要重新登录";
            confirm("退出「" + name + "」？", message, "退出", () -> {
                if (nativeDevice && current) { logout(); return; }
                final String token = loadedToken;
                mutate("session:" + id, "DELETE", "/api/native/" + (nativeDevice ? "connections/" : "sessions/") + id, null, (value, revision) -> {
                    if (parent || current) { disconnectLocally(token); return; }
                    if (samePage(revision)) fetchAccount();
                });
            });
        });
        revokeBtn.setMinHeight(ui.dp(42));
        revokeBtn.setTextSize(13.5f);
        if (current && nativeDevice) revokeBtn.setTextColor(ui.danger);
        card.addView(revokeBtn, wrap());
        column.addView(card, wrap()); column.addView(ui.space(12));
    }
    private void showAccountFailure() {
        if (page.equals("account")) { accountFailed = true; updateAccountHeader(); return; }
        body.removeAllViews(); LinearLayout column = content(); placeholder(column, "暂时无法读取账号"); column.addView(ui.button("重试", false, this::fetchAccount), wrap());
    }

    private void buildPairing() {
        LinearLayout column = content();
        TextView hint = ui.body("在电脑端打开配对二维码", 15);
        column.addView(hint, wrap()); column.addView(ui.space(12));
        column.addView(ui.button("扫码连接", this::scanComputerPairing), wrap());
        column.addView(ui.space(8));

        LinearLayout alternatives = ui.column();
        alternatives.setVisibility(activePairingCode() ? View.VISIBLE : View.GONE);
        TextView otherWays = ui.quietButton("其他方式", null);
        otherWays.setOnClickListener(view -> {
            boolean opening = alternatives.getVisibility() != View.VISIBLE;
            boolean hideEditor = !opening && alternatives.findFocus() instanceof EditText;
            alternatives.setVisibility(opening ? View.VISIBLE : View.GONE);
            if (hideEditor) {
                InputMethodManager keyboard = getSystemService(InputMethodManager.class);
                if (keyboard != null) keyboard.hideSoftInputFromWindow(alternatives.getWindowToken(), 0);
                otherWays.requestFocus();
            }
            setPairingDisclosure(otherWays, opening);
        });
        setPairingDisclosure(otherWays, alternatives.getVisibility() == View.VISIBLE);
        column.addView(otherWays, wrap()); column.addView(alternatives, wrap());

        EditText link = input("电脑端生成的配对链接", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        link.setSingleLine(true); link.setSaveEnabled(false);
        link.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        link.setImeOptions(EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        link.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(1024)});
        link.setContentDescription("电脑端生成的配对链接");
        LinearLayout manualLink = ui.column(); manualLink.setVisibility(View.GONE);
        Runnable enterLink = () -> {
            manualLink.setVisibility(View.VISIBLE);
            if (link.requestFocus()) link.post(() -> {
                if (!visible || !link.isShown() || !link.hasFocus()) return;
                InputMethodManager keyboard = getSystemService(InputMethodManager.class);
                if (keyboard != null) keyboard.showSoftInput(link, InputMethodManager.SHOW_IMPLICIT);
            });
        };
        Runnable checkLink = () -> {
            if (!openComputerPairing(link.getText().toString(), false)) link.setError("请使用当前个人服务生成的电脑配对链接");
        };
        link.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_GO) return false;
            checkLink.run(); return true;
        });
        alternatives.addView(ui.button("粘贴配对链接并核对", false, () -> {
            if (!openComputerPairing(pasteComputerPairingLink(), false)) {
                enterLink.run(); link.setError("剪贴板中没有当前个人服务的配对链接");
            }
        }), wrap());
        alternatives.addView(ui.quietButton("手动输入链接", enterLink), wrap());
        manualLink.addView(link, wrap()); manualLink.addView(ui.quietButton("核对电脑", checkLink), wrap());
        alternatives.addView(manualLink, wrap());
        alternatives.addView(ui.space(14));
        alternatives.addView(ui.heading("在电脑上输入配对码", 16), wrap());
        alternatives.addView(ui.body("配对码 10 分钟内有效，仅限使用一次", 13), wrap());
        alternatives.addView(ui.space(8));
        pairingCodeArea = ui.column(); alternatives.addView(pairingCodeArea, wrap());
        renderPairingCode();
    }
    private void setPairingDisclosure(TextView toggle, boolean expanded) {
        toggle.setText(expanded ? "其他方式  ▴" : "其他方式  ▾");
        toggle.setContentDescription(Build.VERSION.SDK_INT >= 30 ? "其他方式" : expanded ? "其他方式，已展开" : "其他方式，已收起");
        if (Build.VERSION.SDK_INT >= 30) toggle.setStateDescription(expanded ? "已展开" : "已收起");
    }
    private void scanComputerPairing() {
        if (isDemoMode()) { notice("演示模式无需扫码配对，点击顶部即可退出并连接真实服务器"); return; }
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            LivePresentationSheet.confirm(
                    this,
                    "相机权限说明",
                    "Monitor 仅在您主动使用「扫一扫」配对电脑或扫码登录时使用相机识别二维码，不会采集、存储或上传任何照片与视频。",
                    "继续打开相机",
                    false,
                    this::launchQrScannerNow
            );
            return;
        }
        launchQrScannerNow();
    }
    private void launchQrScannerNow() {
        pickerToken = loadedToken; pickerPage = pageKey(); pickerEpoch = pageEpoch;
        try { startActivityForResult(new Intent(this, NativeQrScanner.class), 23); }
        catch (Exception failure) { notice("暂时无法打开相机"); }
    }
    /** Inspect only an explicitly requested, plain-text clipboard item. */
    private String pasteComputerPairingLink() {
        if (!visible || !page.equals("pairing")) return null;
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        if (clipboard == null) return null;
        try {
            ClipData clip = clipboard.getPrimaryClip();
            if (clip == null || clip.getItemCount() != 1 || !clip.getDescription().hasMimeType("text/plain")) return null;
            ClipData.Item item = clip.getItemAt(0);
            CharSequence text = item.getText();
            return item.getIntent() == null && item.getUri() == null && text != null && text.length() <= 1024 ? text.toString() : null;
        } catch (RuntimeException unavailable) { return null; }
    }
    private boolean openComputerPairing(String text, boolean scannerResult) {
        // Activity results may arrive before onResume; the scanner callback already checks token, page and epoch.
        if ((!visible && !scannerResult) || isFinishing() || isDestroyed() || (!scannerResult && !page.equals("pairing"))
                || loadedToken.isEmpty() || text == null || text.length() > 1024) return false;
        String requestId = NativeScreenPolicy.pairingId(text);
        if (requestId == null) return false;
        View focused = getCurrentFocus();
        if (focused instanceof EditText) {
            InputMethodManager keyboard = getSystemService(InputMethodManager.class);
            if (keyboard != null) keyboard.hideSoftInputFromWindow(focused.getWindowToken(), 0);
        }
        navigate("pairing-confirm", requestId);
        return true;
    }
    private boolean activePairingCode() {
        return !pairingCode.isEmpty() && NativeApi.time(pairingExpires) > System.currentTimeMillis();
    }
    private void updatePairingCodeExpiry() {
        if (pairingCode.isEmpty() || activePairingCode()) return;
        pairingCode = ""; pairingExpires = "";
        if (pairingCodeArea != null) renderPairingCode();
    }
    private void renderPairingCode() {
        if (pairingCodeArea == null || !page.equals("pairing")) return;
        pairingCodeArea.removeAllViews();
        boolean active = activePairingCode();
        if (active) {
            LinearLayout card = ui.card(); TextView code = ui.heading(pairingCode, 22);
            code.setLetterSpacing(.07f); code.setGravity(Gravity.CENTER); card.addView(code, wrap());
            card.addView(ui.quietButton("复制配对码", this::copyComputerPairingCode), wrap());
            pairingCodeArea.addView(card, wrap()); pairingCodeArea.addView(ui.space(6));
        }
        pairingCodeArea.addView(ui.button(active ? "重新生成配对码" : "生成配对码", false, () ->
                mutate("pairing-code", "POST", "/api/native/computers/pairing", null, (value, revision) -> {
                    String code = value.optString("code"), expires = value.optString("expires_at");
                    if (!code.matches("[A-F0-9]{12}") || NativeApi.time(expires) <= System.currentTimeMillis()) {
                        if (visible && samePage(revision)) notice("返回的配对码无效，请重试");
                        return;
                    }
                    pairingCode = code; pairingExpires = expires;
                    if (pairingCodeArea != null) renderPairingCode();
                })), wrap());
    }
    private void copyComputerPairingCode() {
        if (!visible || !page.equals("pairing")) return;
        if (!activePairingCode()) { updatePairingCodeExpiry(); notice("配对码已过期，请重新生成"); return; }
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        if (clipboard == null) return;
        ClipData clip = ClipData.newPlainText("Monitor 配对码", pairingCode);
        android.os.PersistableBundle extras = new android.os.PersistableBundle();
        extras.putBoolean("android.content.extra.IS_SENSITIVE", true); clip.getDescription().setExtras(extras);
        try { clipboard.setPrimaryClip(clip); notice("配对码已复制"); }
        catch (RuntimeException unavailable) { notice("暂时无法复制配对码"); }
    }
    private void buildPairingConfirm() {
        LinearLayout column = content(); if (!NativeApi.validId(selectedId)) { placeholder(column, "配对链接无效"); return; }
        placeholder(column, "正在读取电脑信息"); String requestId = selectedId;
        request("GET", "/api/native/computers/pairing/" + requestId, null, (result, revision) -> {
            if (!samePage(revision)) return; column.removeAllViews();
            if (result == null || !requestId.equals(result.optString("request_id"))) {
                placeholder(column, "暂时无法读取配对请求。若二维码已过期，请在电脑端重新生成。");
                column.addView(ui.button("重试", false, () -> showPage(false)), wrap()); return;
            }
            String status = result.optString("status"), name = result.optString("name", "新电脑"), platform = result.optString("platform", "电脑"), expires = result.optString("expires_at");
            boolean includeReader = result.optBoolean("include_reader");
            boolean includeCollector = !result.has("include_collector") || result.optBoolean("include_collector");
            boolean legacyCollector = !result.has("include_reader") && !result.has("include_collector") && !result.has("consent_version");
            boolean knownScope = result.opt("include_reader") instanceof Boolean && result.opt("include_collector") instanceof Boolean
                    && (includeReader || includeCollector);
            boolean versioned = "desktop_v1".equals(result.opt("consent_version"));
            boolean canApprove = legacyCollector || (knownScope && (versioned || (!includeReader && !result.has("consent_version"))));
            JSONObject consent = versioned && knownScope ? json("consent_version", "desktop_v1", "include_reader", includeReader,
                    "include_collector", includeCollector) : null;
            if (title != null) {
                title.setText(includeReader && includeCollector ? "确认登录并连接" : includeReader ? "确认桌面端登录" : "确认电脑");
            }
            LinearLayout card = ui.card(); card.addView(ui.icon("monitor", 28)); card.addView(ui.space(10));
            card.addView(ui.heading(name, 20), wrap()); card.addView(ui.body(platform, 15), wrap());
            column.addView(card, wrap()); column.addView(ui.space(14));
            if (!status.equals("pending") || NativeApi.time(expires) <= System.currentTimeMillis()) {
                if (status.equals("approved") || status.equals("consumed")) {
                    placeholder(column, status.equals("approved") ? "已确认，电脑端将自动完成登录或连接" : "这台电脑已完成连接");
                    column.addView(ui.button("查看电脑", false, () -> navigate("devices", "")), wrap());
                } else {
                    placeholder(column, status.equals("denied") ? "已拒绝此配对请求" : "配对已过期，请在电脑端重新发起");
                    column.addView(ui.button("返回添加电脑", false, () -> navigate("pairing", "")), wrap());
                }
                return;
            }
            String explain = includeReader && includeCollector
                    ? "允许这台电脑登录完整工作台，查看已同步的任务和结果、管理设备，并在支持的会话中回复或批准本次操作。同时连接这台电脑的任务采集器。"
                    : includeReader
                    ? "允许这台电脑登录完整工作台，查看已同步的任务、结果和用量，管理设备，并在支持的会话中回复或批准本次操作。"
                    : "仅连接你认得的电脑。确认后，这台电脑可以向个人服务同步任务。";
            String approveLabel = includeReader && includeCollector ? "确认登录并连接" : includeReader ? "确认登录桌面端" : "连接这台电脑";
            column.addView(ui.body(canApprove ? explain : "无法核对本次权限，请更新客户端和服务后重新扫码。", 14), wrap());
            column.addView(ui.space(12));
            TextView approve = ui.button(approveLabel, null), reject = ui.quietButton("拒绝", null);
            approve.setOnClickListener(v -> decideComputerPairing(requestId, expires, true, consent, approveLabel, approve, reject));
            reject.setOnClickListener(v -> decideComputerPairing(requestId, expires, false, null, approveLabel, approve, reject));
            boolean ready = !mutations.contains("pairing-decision:" + requestId);
            approve.setEnabled(ready && canApprove); reject.setEnabled(ready);
            column.addView(approve, wrap()); column.addView(reject, wrap());
        });
    }
    private void decideComputerPairing(String requestId, String expires, boolean approved, JSONObject consent, String approveLabel, TextView approve, TextView reject) {
        if (!visible || !page.equals("pairing-confirm") || !requestId.equals(selectedId) || loadedToken.isEmpty()) return;
        if (NativeApi.time(expires) <= System.currentTimeMillis()) { notice("配对已过期，请在电脑端重新发起"); return; }
        String key = "pairing-decision:" + requestId;
        if (!mutations.add(key)) return;
        boolean approvalWasEnabled = approve.isEnabled();
        approve.setEnabled(false); reject.setEnabled(false);
        (approved ? approve : reject).setText(approved ? "正在确认…" : "正在拒绝…");
        boolean handled = request("POST", "/api/native/computers/pairing/" + requestId + (approved ? "/approve" : "/reject"), consent, (result, revision) -> {
            mutations.remove(key);
            if (!samePage(revision)) {
                if (visible && page.equals("pairing-confirm") && requestId.equals(selectedId)) showPage(false);
                return;
            }
            if (result != null && result.optBoolean("ok") && result.optString("status").equals(approved ? "approved" : "denied")) {
                if (approved) { nextSnapshot = 0; if (visible) notice("已确认，电脑端将自动完成登录或连接"); }
                navigate(approved ? "devices" : "pairing", "");
                return;
            }
            resetPairingDecision(approve, reject, approveLabel, approvalWasEnabled);
        });
        if (!handled) {
            mutations.remove(key);
            resetPairingDecision(approve, reject, approveLabel, approvalWasEnabled);
        }
    }
    private void resetPairingDecision(TextView approve, TextView reject, String approveLabel, boolean canApprove) {
        approve.setText(approveLabel); reject.setText("拒绝");
        approve.setEnabled(canApprove); reject.setEnabled(true);
    }
    private void external(String url) {
        if (!(url.equals(NativeApi.ORIGIN + "/#/profile") || url.matches(java.util.regex.Pattern.quote(NativeApi.ORIGIN) + "/#/native-connect/[A-Za-z0-9_-]{32}"))) return;
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE);
        try { startActivity(new Intent(intent).setPackage("com.android.chrome")); }
        catch (Exception unavailable) { try { startActivity(intent); } catch (Exception failure) { notice("请先安装或启用浏览器"); } }
    }
    private EditText input(String hint, int type) {
        EditText result = new EditText(this); result.setHint(hint); result.setInputType(type); result.setTextColor(ui.text); result.setHintTextColor(ui.muted); result.setTextSize(15); result.setTypeface(ui.regular);
        result.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12)); result.setMinHeight(ui.dp(48)); result.setBackground(ui.bordered(ui.surface, 18)); return result;
    }
    private void placeholder(LinearLayout column, String text) { LinearLayout placeholder = NativePages.empty(ui, text, "tasks"); column.addView(placeholder, wrap()); }
    private void notice(String message) { if (!isDestroyed()) Toast.makeText(this, MonitorI18n.tr(message), Toast.LENGTH_LONG).show(); }
    private void showLanguagePickerSheet() {
        if (!visible || isFinishing() || isDestroyed()) return;
        LivePresentationSheet sheet = new LivePresentationSheet(this, "界面语言");
        String current = MonitorI18n.currentPreference();
        for (String code : MonitorI18n.supportedPreferences()) {
            final String choice = code;
            String label = MonitorI18n.preferenceLabel(code);
            if (code.equals(current)) label = "✓ " + label;
            sheet.action(label, () -> {
                MonitorI18n.setPreference(this, choice);
                MonitorWidgetUpdater.refreshAll(this);
                recreate();
            });
        }
        sheet.show();
    }
    private void showPrivacyPolicySheet() {
        if (isFinishing() || isDestroyed()) return;
        LivePresentationSheet sheet = new LivePresentationSheet(this, "隐私政策");
        String lang = MonitorI18n.currentLanguage();
        String summary;
        if ("en".equals(lang)) {
            summary = "Monitor is an open-source, self-hosted AI coding agent companion (Codex, Claude Code, Antigravity).\n\n"
                    + "• Self-Hosted Only: All data stays strictly between your devices and the HTTPS server you deploy. Zero centralized developer cloud, zero ads, and zero analytics SDKs.\n"
                    + "• Zero AI Provider Keys: Monitor never reads or uploads your OpenAI, Anthropic, or Google AI API keys.\n"
                    + "• Camera Permission: Used strictly on-device when you tap Scan QR for pairing. No photos or videos are saved or uploaded.\n"
                    + "• Live Notifications: Foreground sync runs only while you actively track a running task.\n"
                    + "• Account Deletion: Delete your account and all server records anytime under Account → Delete Account & Data, or at /account-deletion.html on your server.";
        } else if ("zh-TW".equals(lang)) {
            summary = "Monitor 為開源的自託管 AI 程式設計代理（Codex、Claude Code、Antigravity）協作工具。\n\n"
                    + "• 自託管零追蹤：所有資料僅在您的裝置與您自建的 HTTPS 伺服器間加密傳輸，無任何廣告 SDK 或第三方分析追蹤。\n"
                    + "• 不擷取 AI 金鑰：絕不讀取或上傳您的 OpenAI、Anthropic 或 Google AI 原始金鑰。\n"
                    + "• 相機權限：僅在您主動開啟「掃一掃」配對電腦時於本機辨識 QR Code，不儲存或上傳任何影像。\n"
                    + "• 實況通知：前景同步僅在您主動追蹤執行中任務時運作。\n"
                    + "• 帳號永久刪除：隨時可在「我的 → 註銷並刪除帳號」或伺服器 /account-deletion.html 一鍵永久清除全部資料。";
        } else if ("ja".equals(lang)) {
            summary = "Monitor はオープンソース・セルフホスト型の AI コーディングエージェント連携ツールです。\n\n"
                    + "• セルフホスト設計：すべてのデータはお客様の端末とご自身の HTTPS サーバー間のみで暗号化通信され、広告 SDK や外部解析ツールは一切含まれません。\n"
                    + "• AI 秘密鍵の非取得：OpenAI・Anthropic・Google 等の API キーを読み取り・送信しません。\n"
                    + "• カメラ権限：「QRスキャン」でのペアリング読み取りにのみ使用し、画像や動画は一切保存・送信しません。\n"
                    + "• アカウント削除：「アカウント → アカウントとデータを完全削除」または /account-deletion.html からいつでも即時削除できます。";
        } else if ("ko".equals(lang)) {
            summary = "Monitor는 오픈소스 셀프 호스팅 AI 코딩 에이전트 모니터링 및 원격 협업 도구입니다.\n\n"
                    + "• 셀프 호스팅 및 무추적: 모든 데이터는 사용자 기기와 직접 운영하는 HTTPS 서버 간에만 암호화 전송되며 광고 SDK나 외부 분석기가 없습니다.\n"
                    + "• AI API 키 미수집: OpenAI, Anthropic, Google 등의 API 키를 절대 읽거나 업로드하지 않습니다.\n"
                    + "• 카메라 권한: 'QR 스캔' 시 기기 내에서 QR 코드를 인식할 때만 사용하며 사진이나 영상을 저장·전송하지 않습니다.\n"
                    + "• 계정 영구 삭제: '계정 → 계정 및 데이터 영구 삭제' 또는 서버의 /account-deletion.html에서 언제든 즉시 삭제할 수 있습니다.";
        } else {
            summary = "Monitor 是开源的自托管 AI 编程代理（Codex、Claude Code、Antigravity）进度同步与远程协作工具。\n\n"
                    + "• 自托管零追踪：所有数据仅在您的设备与您自行部署的 HTTPS 服务器之间加密传输，无中心化云端收集，不含任何广告 SDK 或第三方统计追踪。\n"
                    + "• 绝不读取 AI 密钥：绝不读取或上传您的 OpenAI、Anthropic 或 Google AI 原始 API Key。\n"
                    + "• 相机权限（CAMERA）：仅在您主动点击「扫一扫」配对电脑时在本地识别二维码，不存储或上传任何照片与视频。\n"
                    + "• 实况通知与前台服务：仅在您主动对任务开启实况跟踪时运行，停止或完成后立即退出。\n"
                    + "• 账号与数据永久删除：您可随时在「我的 → 注销并删除账号」或服务器 /account-deletion.html 页面一键永久清除账号与全部关联记录。";
        }
        sheet.note(summary);
        if (ServerSettings.configured(this)) {
            sheet.action("查看网页版完整隐私政策", () -> openLegalWebPage("/privacy.html"));
            sheet.action("打开网页版账号删除页", () -> openLegalWebPage("/account-deletion.html"));
        }
        sheet.action("关闭", () -> { });
        sheet.show();
    }
    private void openLegalWebPage(String relativePath) {
        if (!ServerSettings.configured(this)) return;
        String url = NativeApi.ORIGIN + relativePath + "?lang=" + MonitorI18n.currentLanguage();
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE);
        try { startActivity(intent); } catch (Exception unavailable) { notice("请先安装或启用浏览器"); }
    }
    private void confirmDeleteAccount() {
        if (isDemoMode() || loadedToken.isEmpty()) return;
        confirm(
                "注销并删除账号",
                "永久删除此服务器上的账号、所有已配对电脑连接、会话历史与本地凭证。此操作不可撤销。",
                "确认永久删除账号",
                this::performDeleteAccount
        );
    }
    private void performDeleteAccount() {
        if (isDemoMode() || logoutBusy) return;
        final String token = loadedToken;
        if (token.isEmpty()) return;
        logoutBusy = true;
        worker.execute(() -> {
            NativeApi.Failure failure = null;
            try {
                NativeApi.call("POST", "/api/native/account/delete", new JSONObject(), token);
            } catch (NativeApi.Failure err) {
                failure = err;
            }
            final NativeApi.Failure err = failure;
            handler.post(() -> {
                logoutBusy = false;
                if (isDestroyed()) return;
                if (err != null && err.status != 401) {
                    notice(err.getMessage() == null ? "暂时无法完成账号删除，请稍后重试" : err.getMessage());
                    return;
                }
                TrackingService.requestStop(this, TrackingService.generation);
                SessionStore.clear(this);
                LocalSessionPurge.clearSessionCaches(this);
                NativeDemoMode.exit();
                reconcileConnection();
                notice("账号及关联数据已永久删除");
            });
        });
    }
    private void confirm(String title, String message, String positive, Runnable action) {
        if (!visible || isFinishing() || isDestroyed()) return;
        final long revision = pageEpoch, epoch = sessionEpoch; final String token = loadedToken;
        boolean danger = positive != null && (positive.contains("移除") || positive.contains("退出") || positive.contains("删除") || positive.contains("清除"));
        LivePresentationSheet.confirm(this, title, message, positive, danger, () -> {
            if (samePage(revision) && valid(token, epoch)) action.run();
        });
    }
    private void showHelp(String heading, String message) {
        if (!visible || isFinishing() || isDestroyed() || helpDialog != null || loadedToken.isEmpty()) return;
        NativeHelpDialog dialog = new NativeHelpDialog(this, ui, heading, message);
        helpDialog = dialog; helpPage = pageKey();
        dialog.setOnDismissListener(ignored -> { if (helpDialog == dialog) { helpDialog = null; helpPage = ""; } });
        try { dialog.show(); }
        catch (RuntimeException failure) { dismissHelp(); notice("暂时无法打开说明，请重试"); }
    }
    private void dismissHelp() { if (helpDialog != null) { NativeHelpDialog dialog = helpDialog; helpDialog = null; helpPage = ""; dialog.dismiss(); } }
    private static LinearLayout.LayoutParams wrap() { return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); }
    private static JSONObject json(Object... values) { JSONObject object = new JSONObject(); try { for (int i = 0; i + 1 < values.length; i += 2) object.put(String.valueOf(values[i]), values[i + 1]); } catch (Exception ignored) { } return object; }

    private void updateTracking() {
        if (!page.equals("task") || (trackingButton == null && trackingChip == null)) return;
        boolean active = selectedId.equals(TrackingService.trackedId); JSONObject task = findTask(selectedId), device = task == null ? null : findDevice(task.optString("device_id"));
        boolean runnable = task != null && !stale() && device != null && TrackingPolicy.confirmedRunning(true, task.optBoolean("archived"), device.optBoolean("online"), task.optString("status"));
        if (trackingButton != null) {
            trackingButton.setText(active ? "停止追踪" : "开启追踪");
            trackingButton.setEnabled(active || runnable);
            trackingButton.setAlpha(active || runnable ? 1f : .5f);
            trackingButton.setTextColor(active ? ui.danger : runnable ? (ui.dark ? ui.bg : Color.WHITE) : ui.muted);
            trackingButton.setBackground(ui.ripple(active ? ui.soft : runnable ? ui.accent : ui.soft, 11));
        }
        if (trackingNote != null) {
            String detail = active ? TrackingService.trackingMessage : runnable ? "锁屏与通知栏实时更新进展" : "任务执行中可开启";
            if (active && TrackingService.untilTaskEnd) detail = "正在通知栏跟踪 · 直至结束";
            else if (active && TrackingService.endsAt > 0) {
                long minutes = Math.max(1, (TrackingService.endsAt - SystemClock.elapsedRealtime() + 59999) / 60000);
                detail = "跟踪中 · 剩 " + (minutes >= 60 ? (minutes / 60) + " 小时" + (minutes % 60 > 0 ? " " + (minutes % 60) + " 分" : "") : minutes + " 分钟");
            }
            if (!android.text.TextUtils.equals(trackingNote.getText(), detail)) trackingNote.setText(detail);
            trackingNote.setVisibility(detail.isEmpty() ? View.GONE : View.VISIBLE);
        }
        if (trackingChip != null) {
            boolean showChip = active || runnable;
            trackingChip.setVisibility(showChip ? View.VISIBLE : View.GONE);
            if (taskStreamView != null) {
                taskStreamView.headerActionSlot.setVisibility(showChip ? View.VISIBLE : View.GONE);
            }
            if (showChip) {
                String label;
                if (!active) {
                    label = "开启追踪";
                } else if (TrackingService.untilTaskEnd) {
                    label = "追踪中";
                } else if (TrackingService.endsAt > 0) {
                    long minutes = Math.max(1, (TrackingService.endsAt - SystemClock.elapsedRealtime() + 59999) / 60000);
                    String rem = minutes >= 60
                            ? (minutes / 60) + " 时" + (minutes % 60 > 0 ? " " + (minutes % 60) + " 分" : "")
                            : minutes + " 分";
                    label = "追踪中 · 剩 " + rem;
                } else {
                    label = "追踪中";
                }
                int tint = active ? ui.okEmerald : ui.accent;
                if (trackingChipText != null) {
                    if (!android.text.TextUtils.equals(trackingChipText.getText(), label)) trackingChipText.setText(label);
                    trackingChipText.setTextColor(tint);
                }
                if (trackingChipIcon != null) trackingChipIcon.setInk(tint);
                trackingChip.setContentDescription(active ? "停止实况追踪" : "开启实况追踪");
            }
        }
        if (task != null) updateTaskInfoAccordionSummary(task);
    }
    private boolean canTrack(String token, long revision, String expectedPage) { return visible && revision == actionRevision && pageKey().equals(expectedPage) && page.equals("task") && valid(token, sessionEpoch); }
    private void chooseTrackingDuration(String id, String token, long revision) {
        if (NativeApi.isDemoToken(token)) { notice("演示模式无需后台跟踪，连接真实服务器后可开启实况通知"); return; }
        final String expectedPage = pageKey(); if (!canTrack(token, revision, expectedPage) || stale()) return;
        int preferred = TrackingPolicy.DEFAULT_DURATION_MINUTES, preferredTimed;
        try { preferred = getSharedPreferences("tracking_preferences", MODE_PRIVATE).getInt("duration_minutes", preferred); } catch (ClassCastException ignored) { }
        preferred = TrackingPolicy.sanitizeDurationMinutes(preferred);
        preferredTimed = preferred > 0 ? preferred : TrackingPolicy.DEFAULT_DURATION_MINUTES;
        try { preferredTimed = getSharedPreferences("tracking_preferences", MODE_PRIVATE).getInt("timer_minutes", preferredTimed); } catch (ClassCastException ignored) { }
        if (preferredTimed < 1 || preferredTimed > TrackingPolicy.MAX_DURATION_MINUTES) preferredTimed = TrackingPolicy.DEFAULT_DURATION_MINUTES;
        final TrackingPolicy.DurationChoice choice = new TrackingPolicy.DurationChoice(preferred);
        final Dialog[] shown = new Dialog[1];
        try {
            shown[0] = TrackingDurationDialog.show(this, ui, preferred, preferredTimed, (selection, timedMinutes) -> {
                choice.select(selection); int duration = choice.confirm();
                if (duration == 0 || !canTrack(token, revision, expectedPage)) return;
                getSharedPreferences("tracking_preferences", MODE_PRIVATE).edit().putInt("duration_minutes", duration).putInt("timer_minutes", timedMinutes).apply();
                verifyTrack(id, token, revision, expectedPage, duration);
            }, () -> { choice.cancel(); if (durationDialog == shown[0]) durationDialog = null; });
            durationDialog = shown[0];
        } catch (RuntimeException failure) { choice.cancel(); notice("暂时无法打开时长选择，请重试"); }
    }
    private void verifyTrack(String id, String token, long revision, String expectedPage, int requestedDuration) {
        if (!canTrack(token, revision, expectedPage)) return; final int duration = TrackingPolicy.sanitizeDurationMinutes(requestedDuration);
        request("GET", "/api/native/snapshot", null, (result, requestedPage) -> {
            if (!canTrack(token, revision, expectedPage)) return;
            if (result == null) { notice("无法确认任务状态，请稍后重试"); return; }
            JSONObject task = NativeApi.task(result, id);
            if (task == null || !TrackingPolicy.confirmedRunning(true, task.optBoolean("archived"), NativeApi.online(result, task), task.optString("status"))) { notice("任务当前未确认在执行，请更新后重试"); return; }
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                notificationTask = id; notificationToken = token; notificationRevision = revision; notificationPage = expectedPage; notificationDuration = duration; requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 24); return;
            }
            NotificationManager manager = getSystemService(NotificationManager.class); if (manager == null || !manager.areNotificationsEnabled()) { notice("请先在系统设置中允许通知"); return; }
            try {
                NotificationChannel channel = manager.getNotificationChannel(TrackingService.CHANNEL);
                if (channel != null && channel.getImportance() == NotificationManager.IMPORTANCE_NONE) {
                    notice("任务跟踪通知已关闭，请开启后重新开始跟踪");
                    liveSettings.openTrackingChannelSettings(); return;
                }
                TrackingService.markStartDispatched();
                startForegroundService(new Intent(this, TrackingService.class).setAction("track").putExtra("task_id", id).putExtra("title", task.optString("title")).putExtra("tool", task.optString("tool")).putExtra("duration_minutes", duration));
            }
            catch (Exception failure) {
                boolean fgsBlocked = Build.VERSION.SDK_INT >= 31
                        && failure.getClass().getName().endsWith("ForegroundServiceStartNotAllowedException");
                notice(fgsBlocked
                        ? "今日后台实况追踪时长已达系统上限，请直接在应用内查看实时进展"
                        : "暂时无法开始跟踪，请稍后重试");
            }
        });
    }
    private void cancelDuration() { if (durationDialog != null) durationDialog.dismiss(); }
    private void clearNotificationRequest() { notificationTask = null; notificationToken = null; notificationPage = null; }
    private void resumeNotificationRequest() {
        if (!visible || notificationTask == null || (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)) return;
        String id = notificationTask, token = notificationToken, expectedPage = notificationPage; long revision = notificationRevision; int duration = notificationDuration;
        clearNotificationRequest(); verifyTrack(id, token, revision, expectedPage, duration);
    }
    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == 24) { if (results.length != 1 || results[0] != PackageManager.PERMISSION_GRANTED) { clearNotificationRequest(); notice("未开启通知，此次没有开始跟踪"); } else resumeNotificationRequest(); }
        if (code == 25) UsageAlerts.sync(this);
    }
    private void dismissServerSettings() { if (serverSettingsDialog != null) { serverSettingsDialog.dismiss(); serverSettingsDialog = null; } }
    private void showServerSettings() {
        dismissServerSettings();
        serverSettingsDialog = ServerSettings.show(this, this::confirmLegacyDisconnect);
    }
    private void confirmLegacyDisconnect() {
        dismissServerSettings();
        if (!ServerSettings.legacyConnection(this)) { updateLogin(); return; }
        LivePresentationSheet confirmation = new LivePresentationSheet(this, "清除本机旧连接？");
        serverSettingsDialog = confirmation;
        confirmation.note("这会退出本机旧登录、停止跟踪和用量提醒，并关闭应用\n重新打开后可设置服务器地址\n\n原服务器上的连接不会被远程撤销，请到原服务的设备管理中移除旧设备");
        confirmation.action("清除并关闭应用", this::clearLegacyConnection);
        confirmation.action("取消", () -> { });
        confirmation.show();
    }
    private void clearLegacyConnection() {
        // This path is exclusively for credentials whose original server is unknown.
        // Never enqueue revocation or associate those credentials with the next server.
        if (!ServerSettings.legacyConnection(this)) { updateLogin(); return; }
        try { SessionStore.write(this, new JSONObject()); }
        catch (Exception failure) { notice("未能清除旧连接，请重试"); return; }
        visible = false; handler.removeCallbacks(heartbeat); handler.removeCallbacks(refreshWorkspace);
        TrackingService.requestStop(this, TrackingService.generation); UsageAlerts.sync(this); MonitorWidgetUpdater.refreshAll(this);
        sessionEpoch++; pageEpoch++; actionRevision++; loadedToken = ""; invalidToken = "";
        snapshot = null; account = null; usageSummary = null; profileDraft = false; taskQuery = "";
        syncDiagnosticsSample = NativeSyncDiagnostics.empty(); firstWorkbenchStartedElapsed = 0; focusPendingOnOpen = false;
        draftName = ""; draftAvatar = ""; pendingAvatarUri = ""; pairingCode = ""; pairingExpires = "";
        mutations.clear(); listPositions.clear(); scrollPositions.clear(); workbenchHeaderScroll = 0; clearNotificationRequest();
        if (taskResults != null) { taskResults.dispose(); taskResults = null; }
        if (taskStreamView != null) { taskStreamView.dispose(); taskStreamView = null; }
        if (workspaceActionsCard != null) { workspaceActionsCard.dispose(); workspaceActionsCard = null; }
        LocalSessionPurge.clearSessionCaches(this);
        // Wait for the cookie store's durable clear before ending this process and its old workers.
        WebSessionCookies.clear(() -> ServerSettings.closeForRestart(this));
    }
    private void disconnectLocally(String token) { invalidToken = token; try { NativeConnection.invalidate(this, token); } catch (Exception failure) { notice("连接已失效，暂时无法清理本机登录信息"); } LocalSessionPurge.clearSessionCaches(this); TrackingService.requestStop(this, TrackingService.generation); reconcileConnection(); }
    private void logout() {
        if (logoutBusy) return; final String token;
        synchronized (SessionStore.class) {
            JSONObject store = SessionStore.read(this); token = store.optString("reader_token"); if (token.isEmpty()) { reconcileConnection(); return; }
            try { store.put("logout_pending", true).put("native_ready", false).put("cookie_ready", false); SessionStore.write(this, store); }
            catch (Exception failure) { notice("无法安全保存退出状态，请稍后重试"); return; }
        }
        NativeConnection.cancel(this); logoutBusy = true; LocalSessionPurge.clearSessionCaches(this); TrackingService.requestStop(this, TrackingService.generation); reconcileConnection();
        worker.execute(() -> {
            NativeApi.Failure failure = null;
            try { NativeApi.call("DELETE", "/api/native/session", null, token); } catch (NativeApi.Failure error) { if (error.status != 401) failure = error; }
            final NativeApi.Failure error = failure;
            handler.post(() -> {
                logoutBusy = false; if (isDestroyed()) return; JSONObject current = SessionStore.read(this); if (!token.equals(current.optString("reader_token")) || !current.optBoolean("logout_pending")) return;
                if (error == null) { try { NativeConnection.finishLogout(this, token); LocalSessionPurge.clearSessionCaches(this); showPage(false); } catch (Exception failureSaving) { notice("已撤销连接，请再点一次完成退出"); } }
                else if (visible) notice("本机已退出，连接尚未在服务端撤销\n联网后请点「完成退出」");
            });
        });
    }
    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == NativeTaskResults.SAVE_DOCUMENT) {
            if (taskResults != null) taskResults.documentResult(resultCode, data);
            else if (taskResultsState != null && page.equals("task")) { pendingDocumentResult = data; pendingDocumentCode = resultCode; hasPendingDocumentResult = true; }
            return;
        }
        if (requestCode == NativeTaskResults.PICK_IMAGE) {
            if (!loadedToken.isEmpty() && page.equals("task") && taskResults != null) taskResults.pickImageResult(resultCode, data);
            return;
        }
        if (requestCode == NativeTaskResults.VOICE_INPUT) {
            if (!loadedToken.isEmpty() && page.equals("task") && taskResults != null) taskResults.voiceInputResult(resultCode, data);
            return;
        }
        if (requestCode == NativeNewTaskSheet.PICK_IMAGE) {
            if (!loadedToken.isEmpty() && newTaskSheet != null) newTaskSheet.pickImageResult(resultCode, data);
            return;
        }
        if (requestCode == NativeNewTaskSheet.VOICE_INPUT) {
            if (!loadedToken.isEmpty() && newTaskSheet != null) newTaskSheet.voiceInputResult(resultCode, data);
            return;
        }
        if (requestCode == FIRST_RUN_SCAN) { if (resultCode == RESULT_OK && data != null) handleFirstRunScan(data.getStringExtra(NativeQrScanner.EXTRA_TEXT)); return; }
        if (resultCode != RESULT_OK || data == null || !pickerToken.equals(loadedToken) || !pageKey().equals(pickerPage) || pageEpoch != pickerEpoch) return;
        if (requestCode == 23) { if (!openComputerPairing(data.getStringExtra(NativeQrScanner.EXTRA_TEXT), true)) notice("这个二维码不是当前个人服务的电脑配对链接"); return; }
        if (requestCode != 22 || !page.equals("profile")) return;
        Uri uri = data.getData(); if (uri == null || !"content".equals(uri.getScheme()) || (data.getClipData() != null && data.getClipData().getItemCount() != 1)) { notice("请选择一张图片"); return; }
        readAvatar(uri);
    }
    private void readAvatar(Uri uri) {
        if (avatarBusy || !page.equals("profile")) return;
        avatarBusy = true; pendingAvatarUri = uri.toString(); final long selectedGeneration = ++avatarGeneration;
        updateAvatarBusy();
        final String token = loadedToken; final long epoch = sessionEpoch, revision = pageEpoch;
        worker.execute(() -> {
            NativeAvatar.Result avatar = null; String failure = "";
            try { avatar = NativeAvatar.fromUri(getApplicationContext(), uri); } catch (Exception error) { failure = error.getMessage() == null ? "无法读取这张图片" : error.getMessage(); }
            final NativeAvatar.Result selected = avatar; final String error = failure;
            handler.post(() -> {
                if (!valid(token, epoch) || selectedGeneration != avatarGeneration) { if (selected != null) selected.bitmap.recycle(); return; }
                avatarBusy = false; pendingAvatarUri = ""; updateAvatarBusy();
                if (selected == null) { notice(error); return; }
                draftAvatar = selected.dataUrl; profileDraft = true; if (samePage(revision) && page.equals("profile") && avatarView != null) { avatarView.setTag(draftAvatar); avatarView.setImageBitmap(selected.bitmap); } else selected.bitmap.recycle();
            });
        });
    }
    private void updateAvatarBusy() {
        if (profileSaveButton != null) { profileSaveButton.setEnabled(!avatarBusy); profileSaveButton.setAlpha(avatarBusy ? .5f : 1f); }
        if (avatarPickButton != null) { avatarPickButton.setEnabled(!avatarBusy); avatarPickButton.setText(avatarBusy ? "正在处理头像…" : "更换头像"); }
    }
    private boolean openNotification(Intent intent) {
        notificationReview = null;
        if (intent != null && TrackingService.ApprovalReview.ACTION.equals(intent.getAction())) {
            setIntent(new Intent(this, MainActivity.class));
            TrackingService.ApprovalReview review = TrackingService.ApprovalReview.from(intent);
            if (review == null || !valid(loadedToken, sessionEpoch)) {
                notice("这条待批通知已失效，请在工作台查看当前请求");
                return true;
            }
            notificationReview = review;
            page = "task"; selectedId = review.taskId; taskReturnDevice = ""; pageEpoch++; actionRevision++;
            return true;
        }
        if (intent != null && MonitorWidgetUpdater.ACTION_OPEN_USAGE.equals(intent.getAction())) {
            setIntent(new Intent(this, MainActivity.class)); page = "usage"; selectedId = ""; taskReturnDevice = ""; pageEpoch++; nextUsage = 0; return true;
        }
        if (intent != null && MonitorWidgetUpdater.ACTION_OPEN_TASKS.equals(intent.getAction())) {
            setIntent(new Intent(this, MainActivity.class)); page = "tasks"; selectedId = ""; taskReturnDevice = ""; pageEpoch++; nextSnapshot = 0; return true;
        }
        if (intent == null || !NativeNavigationPolicy.NOTIFICATION_ACTION.equals(intent.getAction())) return false;
        String target = NativeNavigationPolicy.notificationUrl(intent.getAction(), intent.getDataString()); setIntent(new Intent(this, MainActivity.class));
        if (target == null || SessionStore.read(this).optBoolean("logout_pending")) return false;
        try { String encoded = target.substring((NativeApi.ORIGIN + "/#/task/").length()); page = "task"; taskReturnDevice = ""; selectedId = URLDecoder.decode(encoded, "UTF-8"); pageEpoch++; actionRevision++; return true; } catch (Exception failure) { return false; }
    }
    private void handleReturn(Intent intent) {
        Uri uri = intent == null ? null : intent.getData(); if (uri == null || !"agentmonitor".equals(uri.getScheme()) || !"paired".equals(uri.getHost())) return;
        JSONObject pending = SessionStore.read(this).optJSONObject("pairing");
        try {
            boolean valid = uri.getUserInfo() == null && uri.getPort() == -1 && (uri.getPath() == null || uri.getPath().isEmpty()) && uri.getFragment() == null && uri.getQueryParameterNames().size() == 1 && uri.getQueryParameters("request_id").size() == 1 && pending != null && NativeApi.validId(pending.optString("request_id")) && pending.optString("request_id").equals(uri.getQueryParameter("request_id"));
            setIntent(new Intent(this, MainActivity.class)); if (valid) NativeConnection.tick(this); else notice("这个返回链接不属于当前连接");
        } catch (Exception failure) { notice("返回链接无效"); }
    }
    private void back() {
        if (helpDialog != null && helpDialog.isShowing()) { helpDialog.cancel(); return; }
        if (durationDialog != null && durationDialog.isShowing()) { cancelDuration(); return; }
        if (page.equals("tasks") && taskSearchExpanded) { setTaskSearchExpanded(false, false); return; }
        NativeNavigationPolicy.BackTarget target = NativeNavigationPolicy.backTarget(page, taskReturnDevice);
        if (target == null) finish(); else navigate(target.page, target.id);
    }
    @Override public void onBackPressed() { back(); }
    @Override protected void onNewIntent(Intent intent) { super.onNewIntent(intent); savePosition(); captureDraft(); dismissTaskFilterSheet(); dismissTaskPendingSheet(); dismissDevPreviewSheet(); dismissTaskMoreSheet(); dismissNewTaskSheet(); dismissHelp(); setIntent(intent); if (openNotification(intent)) { cancelDuration(); clearNotificationRequest(); showPage(false); loadCurrentPage(); } else handleReturn(intent); }
    @Override protected void onSaveInstanceState(Bundle saved) {
        if (taskResults != null) saved.putBundle("task_results", taskResults.saveState());
        if (nativeUsage != null) usagePageState = nativeUsage.saveState();
        if (!loadedToken.isEmpty() && usagePageState != null) saved.putBundle("usage_page_state", usagePageState);
        String settingsSheet = showingSettingsSheet();
        saved.putString("settings_sheet", settingsSheet.isEmpty() ? pendingSettingsSheet : settingsSheet);
        captureDraft(); saved.putString("page", page); saved.putString("id", selectedId); saved.putString("tool", tool); saved.putString("scope", scope);
        saved.putString("task_query", loadedToken.isEmpty() ? "" : NativeTaskSearchPolicy.boundedQuery(taskQuery));
        saved.putBoolean("task_search_expanded", !loadedToken.isEmpty() && taskSearchExpanded);
        boolean editingSearch = !loadedToken.isEmpty() && page.equals("tasks") && taskSearchExpanded
                && taskSearchInput != null && taskSearchInput.hasFocus();
        saved.putBoolean("task_search_focused", editingSearch);
        if (editingSearch) {
            saved.putInt("task_search_selection_start", taskSearchInput.getSelectionStart());
            saved.putInt("task_search_selection_end", taskSearchInput.getSelectionEnd());
        }
        if (profileDraft) { saved.putBoolean("profile_draft", true); saved.putString("draft_name", draftName); saved.putString("draft_avatar", draftAvatar); }
        if (list != null) saved.putParcelable("list_position", list.onSaveInstanceState());
        if (page.equals("tasks")) saved.putInt("workbench_header_scroll", currentWorkbenchHeaderScroll());
        if (scroll != null) saved.putInt("scroll_y", scroll.getScrollY());
        saved.putBoolean("task_info_expanded", taskInfoExpanded);
        saved.putString("claude_task_tab", claudeTaskTab);
        saved.putLong("page_epoch", pageEpoch); saved.putString("picker_fingerprint", tokenFingerprint(pickerToken)); saved.putString("picker_page", pickerPage); saved.putLong("picker_epoch", pickerEpoch);
        saved.putString("task_return_device", taskReturnDevice); saved.putString("avatar_uri", pendingAvatarUri); saved.putString("state_fingerprint", tokenFingerprint(loadedToken)); super.onSaveInstanceState(saved);
    }
    @Override protected void onResume() {
        super.onResume(); visible = true; reconcileConnection(); syncEventStream(); updateLogin(); resumeNotificationRequest(); handler.removeCallbacks(heartbeat); loadCurrentPage(); handler.post(heartbeat);
        refreshWallpaper();
        UsageAlerts.sync(this);
        if (!pendingAvatarUri.isEmpty() && !avatarBusy && !loadedToken.isEmpty() && page.equals("profile")) readAvatar(Uri.parse(pendingAvatarUri));
        restoreTaskSearchFocus(); restoreSettingsSheet();
        maybeAutoLogin();
    }
    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && systemBars != null) updateHeaderSurface();
        if (hasFocus) restoreTaskSearchFocus();
    }
    @Override protected void onPause() { pendingSettingsSheet = showingSettingsSheet(); visible = false; if (eventStream != null) eventStream.stop(); dismissTaskFilterSheet(); dismissTaskPendingSheet(); dismissDevPreviewSheet(); dismissTaskMoreSheet(); dismissStreamDepthSheet(); if (newTaskSheet != null && !newTaskSheet.isAwaitingExternalPicker()) dismissNewTaskSheet(); if (bingWallpaper != null) bingWallpaper.cancel(); if (taskResults != null) taskResults.pause(); if (taskStreamView != null) taskStreamView.pause(); captureDraft(); savePosition(); dismissHelp(); dismissServerSettings(); UsageAlerts.dismissSettings(this); cancelDuration(); liveSettings.dismiss(); handler.removeCallbacks(heartbeat); handler.removeCallbacks(refreshWorkspace); super.onPause(); }
    @Override protected void onDestroy() {
        if (onboardingDialog != null && onboardingDialog.isShowing()) onboardingDialog.dismiss();
        if (eventStream != null) eventStream.stop();
        if (bingWallpaper != null) bingWallpaper.close();
        visible = false; dismissTaskFilterSheet(); dismissTaskPendingSheet(); dismissDevPreviewSheet(); dismissTaskMoreSheet(); dismissStreamDepthSheet(); dismissNewTaskSheet(); cancelSearchAnimation(); if (taskResults != null) { taskResults.dispose(); taskResults = null; } if (taskStreamView != null) { taskStreamView.dispose(); taskStreamView = null; } if (workspaceActionsCard != null) { workspaceActionsCard.dispose(); workspaceActionsCard = null; } sessionEpoch++; pageEpoch++; actionRevision++; dismissHelp(); dismissServerSettings(); UsageAlerts.dismissSettings(this); cancelDuration(); liveSettings.dismiss(); clearNotificationRequest(); handler.removeCallbacksAndMessages(null); workbenchReader.shutdown(); worker.shutdown();
        if (Build.VERSION.SDK_INT >= 33 && backCallback != null) getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backCallback); super.onDestroy();
    }
    private static String tokenFingerprint(String token) {
        if (token == null || token.isEmpty()) return "";
        try { byte[] hash = java.security.MessageDigest.getInstance("SHA-256").digest(token.getBytes(java.nio.charset.StandardCharsets.UTF_8)); return android.util.Base64.encodeToString(hash, android.util.Base64.NO_WRAP); } catch (Exception failure) { return ""; }
    }
}
