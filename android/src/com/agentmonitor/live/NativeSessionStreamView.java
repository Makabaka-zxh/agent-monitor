package com.agentmonitor.live;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Claude-Mobile-style full-screen conversation and tool execution timeline.
 * Supports incremental delta reconciliation, smart exploration grouping, inline diffs,
 * dual-depth modes (light / full), and on-demand full item expansion.
 */
public final class NativeSessionStreamView {
    public interface Host {
        boolean connected();
        boolean visible();
        void failure(NativeApi.Failure failure);
        void notice(String message);
        void onSessionDiffUpdated(JSONObject sessionDiff, int fileCount);
        void onChooseDepth();
        void onOpenDevice(String deviceId);
        void onEnableSync();
    }

    private static final ExecutorService SHARED_IO = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "am-stream-io");
        t.setDaemon(true);
        return t;
    });

    public final FrameLayout view;
    public final ScrollView scroll;
    private final NativeUi ui;
    private final String taskId, token;
    private final Host host;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = SHARED_IO;

    private final LinearLayout streamColumn;
    private final LinearLayout contextHeaderCard;
    private final LinearLayout headerIdentity;
    private final TextView headerStatus, headerTime, headerTitle, headerModelBadge, headerDepthPill, headerCollapsePill;
    private final LinearLayout collapsedStreamBanner;
    private final TextView collapsedStreamText;
    private final TextView truncatedBanner;
    private final LinearLayout emptyBox;
    private final NativeUi.Icon emptyIcon;
    private final TextView emptyTitle, emptySubtitle, emptyActionBtn;
    private final LinearLayout timelineContainer;
    private final LinearLayout liveFooter;
    private final View liveDot;
    private final TextView liveText;
    public final LinearLayout headerActionSlot;
    public final LinearLayout extraBottomSlot;
    public final LinearLayout fallbackErrorSlot;
    private final LinearLayout floatingNavRow;
    private final LinearLayout jumpTopPill;
    private final LinearLayout floatingCollapsePill;
    private final LinearLayout jumpBottomPill;
    private final TextView jumpBottomText;

    private final Map<String, ItemHolder> holdersById = new HashMap<>();
    private final List<String> orderedIds = new ArrayList<>();
    private final List<JSONObject> latestItems = new ArrayList<>();
    private final Set<String> expandedIds = new HashSet<>();
    private final Set<String> loadingDetailIds = new HashSet<>();
    private final Map<String, JSONObject> loadedDetails = new HashMap<>();

    private ObjectAnimator livePulse;
    private volatile boolean disposed;
    private boolean syncEnabled;
    private String preferredDepth = "light";
    private String streamId = "";
    private int maxSeq = 0;
    private boolean inFlight;
    private long nextFetchAt;
    private boolean initialScrollDone;
    private boolean titleExpanded;
    private boolean streamCollapsed;
    private boolean historyTruncated;
    private String currentTool = "claude";
    private String lastTaskStatus = "unknown";
    private String lastLiveActivity = "";
    private String currentDeviceId = "";
    private JSONObject latestSessionDiff;

    private static final class ItemHolder {
        final String id;
        final String kind;
        final View root;
        String signature = "";

        ItemHolder(String id, String kind, View root) {
            this.id = id;
            this.kind = kind;
            this.root = root;
        }
    }

    public NativeSessionStreamView(NativeUi ui, String taskId, String token, Host host) {
        this.ui = ui;
        this.taskId = taskId;
        this.token = token;
        this.host = host;

        view = new FrameLayout(ui.activity);
        scroll = new ScrollView(ui.activity);
        scroll.setFillViewport(false);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setVerticalFadingEdgeEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);

        streamColumn = ui.column();
        streamColumn.setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(20));
        scroll.addView(streamColumn, new FrameLayout.LayoutParams(-1, -2));
        view.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        // 1. Compact Session Context Header (scrolls naturally at top of conversation)
        contextHeaderCard = ui.column();
        contextHeaderCard.setBackground(ui.specularCard(ui.surface, 20, 0, false));
        contextHeaderCard.setPadding(ui.dp(15), ui.dp(12), ui.dp(15), ui.dp(12));

        LinearLayout topRow = ui.row();
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        headerIdentity = ui.taskIdentity("claude", "电脑");
        headerIdentity.setClickable(true);
        headerIdentity.setFocusable(true);
        headerIdentity.setOnClickListener(v -> {
            if (!currentDeviceId.isEmpty()) host.onOpenDevice(currentDeviceId);
        });
        topRow.addView(headerIdentity, new LinearLayout.LayoutParams(0, -2, 1));

        headerStatus = ui.text("", 11.5f, false);
        ui.applyControlSpacing(headerStatus);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(-2, -2);
        stLp.setMarginStart(ui.dp(8));
        topRow.addView(headerStatus, stLp);

        headerTime = ui.tabular("", 11.5f, false);
        headerTime.setTextColor(ui.muted);
        LinearLayout.LayoutParams tmLp = new LinearLayout.LayoutParams(-2, -2);
        tmLp.setMarginStart(ui.dp(6));
        topRow.addView(headerTime, tmLp);
        contextHeaderCard.addView(topRow, wrap());

        headerTitle = ui.heading("", 16.5f);
        headerTitle.setMaxLines(2);
        headerTitle.setEllipsize(TextUtils.TruncateAt.END);
        headerTitle.setLineSpacing(ui.dp(3.5f), 1.06f);
        headerTitle.setOnClickListener(v -> {
            titleExpanded = !titleExpanded;
            headerTitle.setMaxLines(titleExpanded ? 12 : 2);
        });
        LinearLayout.LayoutParams titleLp = wrap();
        titleLp.topMargin = ui.dp(7);
        contextHeaderCard.addView(headerTitle, titleLp);

        LinearLayout subMetaRow = ui.row();
        subMetaRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams smLp = wrap();
        smLp.topMargin = ui.dp(9);

        headerModelBadge = ui.mono("", 11f, false);
        headerModelBadge.setTextColor(ui.muted);
        headerModelBadge.setSingleLine(true);
        headerModelBadge.setEllipsize(TextUtils.TruncateAt.END);
        headerModelBadge.setVisibility(View.GONE);
        subMetaRow.addView(headerModelBadge, new LinearLayout.LayoutParams(0, -2, 1));

        View flexSpacer = new View(ui.activity);
        subMetaRow.addView(flexSpacer, new LinearLayout.LayoutParams(0, 1, 1));

        headerActionSlot = ui.row();
        headerActionSlot.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(-2, -2);
        actLp.setMarginEnd(ui.dp(6));
        subMetaRow.addView(headerActionSlot, actLp);

        headerCollapsePill = ui.text("收起对话", 11.5f, false);
        headerCollapsePill.setTypeface(ui.medium);
        ui.applyControlSpacing(headerCollapsePill);
        headerCollapsePill.setTextColor(ui.accent);
        headerCollapsePill.setPaddingRelative(ui.dp(9), ui.dp(4.5f), ui.dp(9), ui.dp(4.5f));
        headerCollapsePill.setBackground(ui.borderedRipple(ui.soft, 10));
        headerCollapsePill.setClickable(true);
        headerCollapsePill.setFocusable(true);
        headerCollapsePill.setAccessibilityDelegate(NativeUi.buttonAccessibility());
        headerCollapsePill.setContentDescription("一键收起或展开对话流");
        headerCollapsePill.setVisibility(View.GONE);
        headerCollapsePill.setOnClickListener(v -> {
            ui.tickHaptic(v);
            toggleStreamCollapsed();
        });
        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(-2, -2);
        colLp.setMarginEnd(ui.dp(6));
        subMetaRow.addView(headerCollapsePill, colLp);

        headerDepthPill = ui.text("轻量精选 ▾", 11.5f, false);
        headerDepthPill.setTypeface(ui.medium);
        ui.applyControlSpacing(headerDepthPill);
        headerDepthPill.setTextColor(ui.accent);
        headerDepthPill.setPaddingRelative(ui.dp(9), ui.dp(4.5f), ui.dp(9), ui.dp(4.5f));
        headerDepthPill.setBackground(ui.borderedRipple(ui.soft, 10));
        headerDepthPill.setClickable(true);
        headerDepthPill.setFocusable(true);
        headerDepthPill.setAccessibilityDelegate(NativeUi.buttonAccessibility());
        headerDepthPill.setContentDescription("切换会话流展示深度");
        headerDepthPill.setOnClickListener(v -> {
            ui.tickHaptic(v);
            host.onChooseDepth();
        });
        subMetaRow.addView(headerDepthPill, new LinearLayout.LayoutParams(-2, -2));
        contextHeaderCard.addView(subMetaRow, smLp);

        streamColumn.addView(contextHeaderCard, wrap());

        // 1.5 Collapsed Conversation Stream Summary Card
        collapsedStreamBanner = ui.row();
        collapsedStreamBanner.setGravity(Gravity.CENTER_VERTICAL);
        collapsedStreamBanner.setBackground(ui.specularCardRipple(ui.surface, 16, 0, false));
        collapsedStreamBanner.setPaddingRelative(ui.dp(14), ui.dp(11), ui.dp(14), ui.dp(11));
        collapsedStreamBanner.setClickable(true);
        collapsedStreamBanner.setFocusable(true);
        collapsedStreamBanner.setAccessibilityDelegate(NativeUi.buttonAccessibility());
        collapsedStreamBanner.setVisibility(View.GONE);
        NativeUi.Icon unfoldIcon = (NativeUi.Icon) ui.icon("unfold", 15);
        unfoldIcon.setInk(ui.accent);
        LinearLayout.LayoutParams ufLp = new LinearLayout.LayoutParams(ui.dp(15), ui.dp(15));
        ufLp.setMarginEnd(ui.dp(8));
        collapsedStreamBanner.addView(unfoldIcon, ufLp);
        collapsedStreamText = ui.text("已收起对话流 · 点按展开", 12.8f, true);
        collapsedStreamText.setTextColor(ui.accent);
        collapsedStreamBanner.addView(collapsedStreamText, new LinearLayout.LayoutParams(0, -2, 1));
        collapsedStreamBanner.setOnClickListener(v -> {
            ui.tickHaptic(v);
            toggleStreamCollapsed();
        });
        LinearLayout.LayoutParams csbLp = wrap();
        csbLp.topMargin = ui.dp(10);
        streamColumn.addView(collapsedStreamBanner, csbLp);

        // 2. Truncated earlier history notice
        truncatedBanner = ui.text("已自动折叠更早的历史记录，展示最近 240 步会话动态", 11.5f, false);
        truncatedBanner.setTextColor(ui.muted);
        truncatedBanner.setGravity(Gravity.CENTER);
        truncatedBanner.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(4));
        truncatedBanner.setVisibility(View.GONE);
        streamColumn.addView(truncatedBanner, wrap());

        // 3. Empty / Sync-Disabled State Card
        emptyBox = ui.column();
        emptyBox.setGravity(Gravity.CENTER_HORIZONTAL);
        emptyBox.setBackground(ui.specularCard(ui.surface, 20, 0, false));
        emptyBox.setPadding(ui.dp(22), ui.dp(28), ui.dp(22), ui.dp(26));
        LinearLayout.LayoutParams emptyLp = wrap();
        emptyLp.topMargin = ui.dp(12);

        emptyIcon = (NativeUi.Icon) ui.icon("spark", 26);
        emptyIcon.setInk(ui.claudeTint);
        emptyBox.addView(emptyIcon, new LinearLayout.LayoutParams(ui.dp(26), ui.dp(26)));

        emptyTitle = ui.text("正在加载会话流…", 15.5f, true);
        emptyTitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams etLp = wrap();
        etLp.topMargin = ui.dp(12);
        emptyBox.addView(emptyTitle, etLp);

        emptySubtitle = ui.text("", 13f, false);
        emptySubtitle.setTextColor(ui.muted);
        emptySubtitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams esLp = wrap();
        esLp.topMargin = ui.dp(6);
        emptyBox.addView(emptySubtitle, esLp);

        emptyActionBtn = ui.button("前往开启同步", false, host::onEnableSync);
        emptyActionBtn.setMinHeight(ui.dp(38));
        emptyActionBtn.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(8));
        emptyActionBtn.setTextSize(13.5f);
        emptyActionBtn.setVisibility(View.GONE);
        LinearLayout.LayoutParams eaLp = new LinearLayout.LayoutParams(-2, -2);
        eaLp.topMargin = ui.dp(14);
        emptyBox.addView(emptyActionBtn, eaLp);
        streamColumn.addView(emptyBox, emptyLp);

        // 4. Timeline Container
        timelineContainer = ui.column();
        timelineContainer.setVisibility(View.GONE);
        LinearLayout.LayoutParams tlLp = wrap();
        tlLp.topMargin = ui.dp(6);
        streamColumn.addView(timelineContainer, tlLp);

        // 5. Live Activity Pulsing Footer
        liveFooter = ui.row();
        liveFooter.setGravity(Gravity.CENTER_VERTICAL);
        liveFooter.setBackground(ui.specularCard(ui.surface, 16, 0, false));
        liveFooter.setPaddingRelative(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10));
        liveFooter.setVisibility(View.GONE);
        LinearLayout.LayoutParams lfLp = wrap();
        lfLp.topMargin = ui.dp(10);

        liveDot = new View(ui.activity);
        liveDot.setBackground(ui.rounded(ui.liveCyan, 5));
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(ui.dp(8), ui.dp(8));
        dotLp.setMarginEnd(ui.dp(10));
        liveFooter.addView(liveDot, dotLp);

        liveText = ui.text("正在执行…", 13f, false);
        liveText.setTypeface(ui.medium);
        liveText.setTextColor(ui.text);
        liveText.setSingleLine(true);
        liveText.setEllipsize(TextUtils.TruncateAt.END);
        liveFooter.addView(liveText, new LinearLayout.LayoutParams(0, -2, 1));
        streamColumn.addView(liveFooter, lfLp);

        // 6. Extra bottom slot (in-scroll interactive prompt & fallback error slot)
        extraBottomSlot = ui.column();
        fallbackErrorSlot = ui.column();
        extraBottomSlot.addView(fallbackErrorSlot, wrap());
        streamColumn.addView(extraBottomSlot, wrap());

        // 7. Floating Quick Navigation Capsules ("↑ 到顶" | "收起对话" | "↓ 最新进度")
        floatingNavRow = ui.row();
        floatingNavRow.setGravity(Gravity.CENTER_VERTICAL);
        floatingNavRow.setVisibility(View.GONE);

        jumpTopPill = ui.row();
        jumpTopPill.setGravity(Gravity.CENTER_VERTICAL);
        jumpTopPill.setBackground(ui.specularCardRipple(ui.surface, 20, 0, false));
        jumpTopPill.setPaddingRelative(ui.dp(11), ui.dp(7.5f), ui.dp(12), ui.dp(7.5f));
        jumpTopPill.setElevation(ui.dp(4));
        jumpTopPill.setVisibility(View.GONE);
        jumpTopPill.setClickable(true);
        jumpTopPill.setFocusable(true);
        jumpTopPill.setContentDescription("一键回到顶部");
        jumpTopPill.setAccessibilityDelegate(NativeUi.buttonAccessibility());
        NativeUi.Icon upIcon = (NativeUi.Icon) ui.icon("arrow-up", 14);
        upIcon.setInk(ui.accent);
        LinearLayout.LayoutParams uiLp = new LinearLayout.LayoutParams(ui.dp(14), ui.dp(14));
        uiLp.setMarginEnd(ui.dp(5));
        jumpTopPill.addView(upIcon, uiLp);
        TextView jumpTopText = ui.text("到顶", 12.2f, true);
        jumpTopText.setTextColor(ui.accent);
        ui.applyControlSpacing(jumpTopText);
        jumpTopPill.addView(jumpTopText, new LinearLayout.LayoutParams(-2, -2));
        jumpTopPill.setOnClickListener(v -> {
            ui.tickHaptic(v);
            scrollToTop(true);
        });
        floatingNavRow.addView(jumpTopPill, new LinearLayout.LayoutParams(-2, -2));

        floatingCollapsePill = ui.row();
        floatingCollapsePill.setGravity(Gravity.CENTER_VERTICAL);
        floatingCollapsePill.setBackground(ui.specularCardRipple(ui.surface, 20, 0, false));
        floatingCollapsePill.setPaddingRelative(ui.dp(11), ui.dp(7.5f), ui.dp(12), ui.dp(7.5f));
        floatingCollapsePill.setElevation(ui.dp(4));
        floatingCollapsePill.setVisibility(View.GONE);
        floatingCollapsePill.setClickable(true);
        floatingCollapsePill.setFocusable(true);
        floatingCollapsePill.setContentDescription("一键收起对话流");
        floatingCollapsePill.setAccessibilityDelegate(NativeUi.buttonAccessibility());
        NativeUi.Icon foldIcon = (NativeUi.Icon) ui.icon("fold", 14);
        foldIcon.setInk(ui.accent);
        LinearLayout.LayoutParams fiLp = new LinearLayout.LayoutParams(ui.dp(14), ui.dp(14));
        fiLp.setMarginEnd(ui.dp(5));
        floatingCollapsePill.addView(foldIcon, fiLp);
        TextView foldText = ui.text("收起对话", 12.2f, true);
        foldText.setTextColor(ui.accent);
        ui.applyControlSpacing(foldText);
        floatingCollapsePill.addView(foldText, new LinearLayout.LayoutParams(-2, -2));
        floatingCollapsePill.setOnClickListener(v -> {
            ui.tickHaptic(v);
            toggleStreamCollapsed();
        });
        LinearLayout.LayoutParams fcLp = new LinearLayout.LayoutParams(-2, -2);
        fcLp.setMarginStart(ui.dp(8));
        floatingNavRow.addView(floatingCollapsePill, fcLp);

        jumpBottomPill = ui.row();
        jumpBottomPill.setGravity(Gravity.CENTER_VERTICAL);
        jumpBottomPill.setBackground(ui.specularCardRipple(ui.surface, 20, 0, false));
        jumpBottomPill.setPaddingRelative(ui.dp(11), ui.dp(7.5f), ui.dp(12), ui.dp(7.5f));
        jumpBottomPill.setElevation(ui.dp(4));
        jumpBottomPill.setVisibility(View.GONE);
        jumpBottomPill.setClickable(true);
        jumpBottomPill.setFocusable(true);
        jumpBottomPill.setAccessibilityDelegate(NativeUi.buttonAccessibility());

        NativeUi.Icon downIcon = (NativeUi.Icon) ui.icon("arrow-down", 14);
        downIcon.setInk(ui.accent);
        LinearLayout.LayoutParams diLp = new LinearLayout.LayoutParams(ui.dp(14), ui.dp(14));
        diLp.setMarginEnd(ui.dp(5));
        jumpBottomPill.addView(downIcon, diLp);

        jumpBottomText = ui.text("最新进度", 12.2f, true);
        jumpBottomText.setTextColor(ui.accent);
        ui.applyControlSpacing(jumpBottomText);
        jumpBottomPill.addView(jumpBottomText, new LinearLayout.LayoutParams(-2, -2));
        jumpBottomPill.setOnClickListener(v -> {
            ui.tickHaptic(v);
            jumpBottomPill.setVisibility(View.GONE);
            updateFloatingNavVisibility();
            scrollToBottom(true);
        });
        LinearLayout.LayoutParams jbLp = new LinearLayout.LayoutParams(-2, -2);
        jbLp.setMarginStart(ui.dp(8));
        floatingNavRow.addView(jumpBottomPill, jbLp);

        FrameLayout.LayoutParams jumpLp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        jumpLp.bottomMargin = ui.dp(12);
        view.addView(floatingNavRow, jumpLp);

        scroll.setOnScrollChangeListener((v, sx, sy, osx, osy) -> {
            boolean showTop = !streamCollapsed && sy > ui.dp(220);
            jumpTopPill.setVisibility(showTop ? View.VISIBLE : View.GONE);
            floatingCollapsePill.setVisibility(showTop && !orderedIds.isEmpty() ? View.VISIBLE : View.GONE);
            if (streamCollapsed || isNearBottom()) {
                if (jumpBottomPill.getVisibility() == View.VISIBLE) {
                    jumpBottomPill.setVisibility(View.GONE);
                    setText(jumpBottomText, "回到底部");
                }
            } else if (orderedIds.size() >= 3 && distanceFromBottom() > ui.dp(240)) {
                if (jumpBottomPill.getVisibility() != View.VISIBLE) {
                    setText(jumpBottomText, "回到底部");
                    jumpBottomPill.setVisibility(View.VISIBLE);
                }
            }
            updateFloatingNavVisibility();
        });
    }

    private void updateFloatingNavVisibility() {
        boolean any = jumpTopPill.getVisibility() == View.VISIBLE
                || floatingCollapsePill.getVisibility() == View.VISIBLE
                || jumpBottomPill.getVisibility() == View.VISIBLE;
        floatingNavRow.setVisibility(any ? View.VISIBLE : View.GONE);
    }

    private static LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(-1, -2);
    }

    public JSONObject latestDiff() {
        return latestSessionDiff;
    }

    public void setTopAndBottomPadding(int topPx, int bottomPx) {
        if (scroll.getPaddingTop() != topPx || scroll.getPaddingBottom() != bottomPx) {
            scroll.setPadding(scroll.getPaddingLeft(), topPx, scroll.getPaddingRight(), bottomPx);
        }
        FrameLayout.LayoutParams jumpLp = (FrameLayout.LayoutParams) floatingNavRow.getLayoutParams();
        int targetJumpBottom = Math.max(ui.dp(12), bottomPx + ui.dp(4));
        if (jumpLp.bottomMargin != targetJumpBottom) {
            jumpLp.bottomMargin = targetJumpBottom;
            floatingNavRow.setLayoutParams(jumpLp);
        }
    }

    private int providerTint() {
        if ("codex".equals(currentTool)) return ui.codexTint;
        if ("antigravity".equals(currentTool)) return ui.agyTint;
        return ui.claudeTint;
    }

    private String providerDisplayName() {
        if ("codex".equals(currentTool)) return "Codex";
        if ("antigravity".equals(currentTool)) return "Antigravity";
        return "Claude Code";
    }

    private void syncFallbackErrorVisibility() {
        boolean hasInlineBanner = false;
        for (ItemHolder h : holdersById.values()) {
            if ("error_banner".equals(h.kind)) {
                hasInlineBanner = true;
                break;
            }
        }
        fallbackErrorSlot.setVisibility(hasInlineBanner ? View.GONE : View.VISIBLE);
    }

    public void updateTaskContext(JSONObject task, JSONObject computer, boolean stale, boolean syncOutput, String depth) {
        if (disposed || task == null) return;
        currentDeviceId = task.optString("device_id", "");
        currentTool = task.optString("tool", "claude");
        emptyIcon.setInk(providerTint());
        String compName = computer == null ? "未知电脑" : computer.optString("name", "未知电脑");
        String proj = shortProject(task.optString("project", ""));
        ui.bindTaskIdentity(headerIdentity, currentTool, compName, proj);

        String state = NativePages.status(task, computer, stale);
        lastTaskStatus = state;
        bindHeaderStatus(state, task);

        String rel = NativePages.relative(task.optString("updated_at", ""));
        setText(headerTime, "尚未更新".equals(rel) ? "" : rel);
        setText(headerTitle, task.optString("title", "未命名会话"));

        String normDepth = "full".equals(depth) ? "full" : "light";
        boolean depthChanged = !normDepth.equals(preferredDepth);
        preferredDepth = normDepth;
        setText(headerDepthPill, ("full".equals(preferredDepth) ? "完整原始" : "轻量精选") + " ▾");
        headerDepthPill.setVisibility(syncOutput ? View.VISIBLE : View.GONE);

        boolean syncChanged = syncEnabled != syncOutput;
        syncEnabled = syncOutput;
        if (!syncEnabled) {
            clearTimeline();
            emptyBox.setVisibility(View.VISIBLE);
            setText(emptyTitle, "会话输出同步未开启");
            setText(emptySubtitle, "开启「结果同步」后，即可实时查看 " + providerDisplayName() + " 的多轮对话、思考过程、文件修改与命令输出");
            emptyActionBtn.setVisibility(View.VISIBLE);
            syncFallbackErrorVisibility();
        updateLiveFooter();
            host.onSessionDiffUpdated(null, 0);
            return;
        }
        emptyActionBtn.setVisibility(View.GONE);
        if (syncChanged || depthChanged) {
            streamId = "";
            maxSeq = 0;
            nextFetchAt = 0;
            if (orderedIds.isEmpty()) {
                emptyBox.setVisibility(View.VISIBLE);
                setText(emptyTitle, "正在同步会话流…");
                setText(emptySubtitle, "连接本机加密通道并解析结构化工具时间线");
            }
            view.postOnAnimation(() -> fetchStream(true));
        } else if ("running".equals(state) || "waiting".equals(state)) {
            if (SystemClock.elapsedRealtime() >= nextFetchAt) {
                view.postOnAnimation(() -> fetchStream(false));
            }
        } else if (streamId.isEmpty()) {
            view.postOnAnimation(() -> fetchStream(false));
        }
        syncStreamCollapsedUi();
        syncFallbackErrorVisibility();
        updateLiveFooter();
    }

    public void refreshNow() {
        if (disposed || !syncEnabled) return;
        nextFetchAt = 0;
        fetchStream(true);
    }

    public void tick() {
        if (disposed || !host.connected() || !host.visible() || !syncEnabled) return;
        if (SystemClock.elapsedRealtime() >= nextFetchAt) {
            fetchStream(false);
        }
    }

    public void pause() {
        stopPulse();
    }

    public void dispose() {
        disposed = true;
        stopPulse();
        main.removeCallbacksAndMessages(null);
    }

    private void clearTimeline() {
        streamId = "";
        maxSeq = 0;
        lastLiveActivity = "";
        latestSessionDiff = null;
        historyTruncated = false;
        holdersById.clear();
        orderedIds.clear();
        latestItems.clear();
        timelineContainer.removeAllViews();
        timelineContainer.setVisibility(View.GONE);
        truncatedBanner.setVisibility(View.GONE);
        collapsedStreamBanner.setVisibility(View.GONE);
        headerCollapsePill.setVisibility(View.GONE);
        jumpTopPill.setVisibility(View.GONE);
        floatingCollapsePill.setVisibility(View.GONE);
        jumpBottomPill.setVisibility(View.GONE);
        updateFloatingNavVisibility();
        syncFallbackErrorVisibility();
    }

    public void toggleStreamCollapsed() {
        if (orderedIds.isEmpty()) return;
        streamCollapsed = !streamCollapsed;
        if (streamCollapsed) {
            // Also collapse any expanded inline command outputs / diffs / thinking blocks for a clean reset.
            expandedIds.clear();
            for (JSONObject item : latestItems) {
                String id = item.optString("id", "");
                String kind = item.optString("kind", "");
                if ("command_run".equals(kind) && !id.isEmpty()) {
                    expandedIds.add("hidecmd:" + id);
                } else if ("file_edit".equals(kind) && !id.isEmpty()) {
                    expandedIds.add("closed:" + id);
                }
            }
            if (!latestItems.isEmpty()) {
                JSONArray arr = new JSONArray();
                for (JSONObject it : latestItems) arr.put(it);
                rebuildOrReconcileAll(arr);
            }
            syncStreamCollapsedUi();
            scrollToTop(true);
        } else {
            syncStreamCollapsedUi();
        }
    }

    private void syncStreamCollapsedUi() {
        boolean hasItems = syncEnabled && !orderedIds.isEmpty();
        headerCollapsePill.setVisibility(hasItems ? View.VISIBLE : View.GONE);
        setText(headerCollapsePill, streamCollapsed ? "展开对话" : "收起对话");
        if (!hasItems) {
            collapsedStreamBanner.setVisibility(View.GONE);
            return;
        }
        if (streamCollapsed) {
            setText(collapsedStreamText, "已收起 " + orderedIds.size() + " 步对话与工具动态 · 点按展开");
            collapsedStreamBanner.setVisibility(View.VISIBLE);
            timelineContainer.setVisibility(View.GONE);
            truncatedBanner.setVisibility(View.GONE);
            jumpTopPill.setVisibility(View.GONE);
            floatingCollapsePill.setVisibility(View.GONE);
            jumpBottomPill.setVisibility(View.GONE);
            updateFloatingNavVisibility();
        } else {
            collapsedStreamBanner.setVisibility(View.GONE);
            timelineContainer.setVisibility(View.VISIBLE);
            truncatedBanner.setVisibility(historyTruncated ? View.VISIBLE : View.GONE);
        }
    }

    private void bindHeaderStatus(String state, JSONObject task) {
        String pendingKind = NativeListPresentation.pendingKind(task);
        String label = "waiting".equals(state) ? NativeListPresentation.waitingLabel(pendingKind) : NativePages.statusLabel(state);
        setText(headerStatus, label);
        boolean active = "running".equals(state) || "waiting".equals(state) || "error".equals(state);
        int ink = active ? ui.statusAccent(state) : ui.muted;
        headerStatus.setTextColor(ink);
        headerStatus.setTypeface(active ? ui.medium : ui.regular);
        if (active) {
            int fill = NativeUi.withAlpha(ink, ui.dark ? 40 : 20);
            headerStatus.setBackground(ui.rounded(fill, 7));
            headerStatus.setPadding(ui.dp(7.5f), ui.dp(2.5f), ui.dp(7.5f), ui.dp(2.5f));
        } else {
            headerStatus.setBackground(null);
            headerStatus.setPadding(0, ui.dp(2), 0, ui.dp(2));
        }
    }

    private void updateLiveFooter() {
        boolean active = syncEnabled && ("running".equals(lastTaskStatus) || "waiting".equals(lastTaskStatus));
        if (!active) {
            liveFooter.setVisibility(View.GONE);
            stopPulse();
            return;
        }
        String msg;
        if ("waiting".equals(lastTaskStatus)) {
            msg = "等待你在下方确认权限或回答问题…";
            liveDot.setBackground(ui.rounded(ui.gateAmber, 5));
        } else {
            msg = !lastLiveActivity.isEmpty() ? lastLiveActivity : (providerDisplayName() + " 正在执行当前轮次…");
            liveDot.setBackground(ui.rounded(ui.liveCyan, 5));
        }
        setText(liveText, msg);
        liveFooter.setVisibility(View.VISIBLE);
        startPulse();
    }

    private void startPulse() {
        if (livePulse != null || !ui.motionEnabled()) return;
        livePulse = ObjectAnimator.ofFloat(liveDot, View.ALPHA, 1f, 0.28f);
        livePulse.setDuration(850);
        livePulse.setRepeatCount(ValueAnimator.INFINITE);
        livePulse.setRepeatMode(ValueAnimator.REVERSE);
        livePulse.start();
    }

    private void stopPulse() {
        if (livePulse != null) {
            livePulse.cancel();
            livePulse = null;
        }
        liveDot.setAlpha(1f);
    }

    private void fetchStream(boolean forceFull) {
        if (disposed || inFlight || !host.connected() || !host.visible() || !syncEnabled) return;
        inFlight = true;
        final String reqDepth = preferredDepth;
        final int reqAfter = forceFull ? 0 : maxSeq;
        final String reqStreamId = (forceFull || streamId.isEmpty()) ? "none" : streamId;
        final String path = NativeApi.taskPath(
                "stream",
                taskId,
                "after_seq", Integer.toString(Math.max(0, reqAfter)),
                "stream_id", reqStreamId,
                "depth", reqDepth);
        if (path.isEmpty()) {
            inFlight = false;
            return;
        }
        io.execute(() -> {
            JSONObject body = null;
            NativeApi.Failure err = null;
            try {
                body = NativeApi.call("GET", path, null, token);
            } catch (NativeApi.Failure failure) {
                err = failure;
            }
            final JSONObject res = body;
            final NativeApi.Failure failure = err;
            main.post(() -> {
                inFlight = false;
                if (disposed || !host.connected()) return;
                boolean activeRun = "running".equals(lastTaskStatus) || "waiting".equals(lastTaskStatus);
                nextFetchAt = SystemClock.elapsedRealtime() + (activeRun ? 2200L : 8500L);
                if (failure != null) {
                    if (failure.status == 401 || failure.status == 403) {
                        host.failure(failure);
                        return;
                    }
                    nextFetchAt = SystemClock.elapsedRealtime() + Math.max(4500L, Math.min(20000L, failure.retryAfterMs));
                    if (orderedIds.isEmpty()) {
                        emptyBox.setVisibility(View.VISIBLE);
                        setText(emptyTitle, "暂时无法读取会话流");
                        setText(emptySubtitle, failure.getMessage() == null ? "请稍后刷新重试" : failure.getMessage());
                    }
                    return;
                }
                if (res != null && reqDepth.equals(preferredDepth)) {
                    applyStreamResponse(res);
                }
            });
        });
    }

    private void applyStreamResponse(JSONObject res) {
        if (!res.optBoolean("available", false)) {
            if (orderedIds.isEmpty()) {
                emptyBox.setVisibility(View.VISIBLE);
                setText(emptyTitle, "等待会话流内容");
                setText(emptySubtitle, res.optString("reason", "会话产生记录后将自动实时展示"));
            }
            return;
        }

        String model = res.optString("model", "").trim();
        if (!model.isEmpty()) {
            setText(headerModelBadge, formatModelLabel(model));
            headerModelBadge.setVisibility(View.VISIBLE);
        }

        lastLiveActivity = res.optString("live_activity", "");
        historyTruncated = res.optBoolean("history_truncated", false);
        truncatedBanner.setVisibility(!streamCollapsed && historyTruncated ? View.VISIBLE : View.GONE);

        if (res.optBoolean("unchanged", false)) {
            syncFallbackErrorVisibility();
        updateLiveFooter();
            return;
        }

        boolean wasNearBottom = !initialScrollDone || isNearBottom();
        int prevCount = orderedIds.size();

        streamId = res.optString("stream_id", "");
        if (!res.isNull("session_diff")) {
            latestSessionDiff = res.optJSONObject("session_diff");
        } else if (res.optBoolean("reset", false)) {
            latestSessionDiff = null;
        }
        int diffFiles = latestSessionDiff == null ? 0 : Math.max(0, latestSessionDiff.optInt("total_files", 0));
        host.onSessionDiffUpdated(latestSessionDiff, diffFiles);

        boolean reset = res.optBoolean("reset", false);
        JSONArray items = res.optJSONArray("items");
        if (reset) {
            rebuildOrReconcileAll(items);
        } else if (items != null) {
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item != null) upsertItem(item);
            }
        }

        if (orderedIds.isEmpty()) {
            timelineContainer.setVisibility(View.GONE);
            collapsedStreamBanner.setVisibility(View.GONE);
            headerCollapsePill.setVisibility(View.GONE);
            emptyBox.setVisibility(View.VISIBLE);
            setText(emptyTitle, "会话已连接");
            setText(emptySubtitle, "发送指令或在电脑端操作后，这里将实时滚动显示每一步过程");
        } else {
            emptyBox.setVisibility(View.GONE);
            syncStreamCollapsedUi();
        }

        syncFallbackErrorVisibility();
        updateLiveFooter();

        if (streamCollapsed) {
            return;
        }
        if (!initialScrollDone && !orderedIds.isEmpty()) {
            initialScrollDone = true;
            scrollToBottom(false);
        } else if (orderedIds.size() > prevCount || ("running".equals(lastTaskStatus) && wasNearBottom)) {
            if (wasNearBottom) {
                scrollToBottom(true);
            } else if (orderedIds.size() > prevCount) {
                setText(jumpBottomText, "最新进度");
                jumpBottomPill.setVisibility(View.VISIBLE);
                updateFloatingNavVisibility();
            }
        }
    }

    private void rebuildOrReconcileAll(JSONArray items) {
        holdersById.clear();
        orderedIds.clear();
        latestItems.clear();
        timelineContainer.removeAllViews();
        maxSeq = 0;
        if (items == null) return;
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item != null) upsertItem(item);
        }
    }

    private void upsertItem(JSONObject item) {
        String id = item.optString("id", "");
        String kind = item.optString("kind", "");
        if (id.isEmpty() || kind.isEmpty()) return;
        int seq = item.optInt("seq", 0);
        if (seq > maxSeq) maxSeq = seq;
        String sig = item.toString();

        boolean replacedInLatest = false;
        for (int li = 0; li < latestItems.size(); li++) {
            if (id.equals(latestItems.get(li).optString("id", ""))) {
                latestItems.set(li, item);
                replacedInLatest = true;
                break;
            }
        }
        if (!replacedInLatest) latestItems.add(item);

        ItemHolder existing = holdersById.get(id);
        if (existing != null && existing.kind.equals(kind)) {
            if (sig.equals(existing.signature)) return;
            View fresh = buildItemView(item);
            int index = timelineContainer.indexOfChild(existing.root);
            if (index >= 0) {
                ViewGroup.LayoutParams lp = existing.root.getLayoutParams();
                timelineContainer.removeViewAt(index);
                timelineContainer.addView(fresh, index, lp);
                ItemHolder replaced = new ItemHolder(id, kind, fresh);
                replaced.signature = sig;
                holdersById.put(id, replaced);
                return;
            }
        }

        View built = buildItemView(item);
        LinearLayout.LayoutParams lp = itemLayoutParams(kind, orderedIds.isEmpty());
        timelineContainer.addView(built, lp);
        ItemHolder holder = new ItemHolder(id, kind, built);
        holder.signature = sig;
        holdersById.put(id, holder);
        if (!orderedIds.contains(id)) orderedIds.add(id);
    }

    private LinearLayout.LayoutParams itemLayoutParams(String kind, boolean first) {
        LinearLayout.LayoutParams lp = wrap();
        if (first) {
            lp.topMargin = ui.dp(4);
        } else if ("user_turn".equals(kind)) {
            lp.topMargin = ui.dp(16);
        } else if ("assistant_text".equals(kind)) {
            lp.topMargin = ui.dp(10);
        } else {
            lp.topMargin = ui.dp(7);
        }
        return lp;
    }

    private View buildItemView(JSONObject item) {
        String kind = item.optString("kind", "");
        switch (kind) {
            case "user_turn":
                return buildUserBubble(item);
            case "thinking":
                return buildThinkingPill(item);
            case "explore_group":
                return buildExploreGroupCard(item);
            case "file_edit":
                return buildFileEditCard(item);
            case "command_run":
                return buildCommandCard(item);
            case "plan_update":
                return buildPlanCard(item);
            case "assistant_text":
                return buildAssistantCard(item);
            case "error_banner":
                return buildErrorBanner(item);
            default:
                return buildGenericToolCard(item);
        }
    }

    // --- 1. User Prompt Bubble (Right-aligned Claude Mobile style) ---
    private View buildUserBubble(JSONObject item) {
        FrameLayout row = new FrameLayout(ui.activity);
        LinearLayout bubble = ui.column();
        int bubbleFill = ui.dark ? Color.parseColor("#2A3544") : Color.parseColor("#E8EEF6");
        bubble.setBackground(ui.specularCard(bubbleFill, 20, 0, false));
        bubble.setPadding(ui.dp(15), ui.dp(11), ui.dp(15), ui.dp(11));

        int images = item.optInt("image_count", 0);
        if (images > 0) {
            LinearLayout imgBadge = ui.row();
            imgBadge.setGravity(Gravity.CENTER_VERTICAL);
            NativeUi.Icon imgIcon = (NativeUi.Icon) ui.icon("image", 13);
            imgIcon.setInk(ui.accent);
            LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(ui.dp(13), ui.dp(13));
            icLp.setMarginEnd(ui.dp(5));
            imgBadge.addView(imgIcon, icLp);
            TextView imgLabel = ui.text("附带 " + images + " 张图片", 11.5f, true);
            imgLabel.setTextColor(ui.accent);
            imgBadge.addView(imgLabel, new LinearLayout.LayoutParams(-2, -2));
            LinearLayout.LayoutParams bLp = wrap();
            bLp.bottomMargin = ui.dp(5);
            bubble.addView(imgBadge, bLp);
        }

        String text = item.optString("text", "");
        TextView body = ui.text(text, 15f, false);
        body.setTextIsSelectable(true);
        body.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        body.setLineSpacing(ui.dp(4f), 1.08f);
        body.setTextColor(ui.text);
        bubble.addView(body, new LinearLayout.LayoutParams(-2, -2));

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.END);
        lp.setMarginStart(ui.dp(44));
        row.addView(bubble, lp);
        return row;
    }

    // --- 2. Collapsible Thinking Pill ---
    private View buildThinkingPill(JSONObject item) {
        final String id = item.optString("id");
        final String rawText = item.optString("text", "");
        final String summary = item.optString("summary", "思考过程");
        boolean isOpen = expandedIds.contains(id);

        LinearLayout box = ui.column();
        LinearLayout header = ui.row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setMinimumHeight(ui.dp(34));
        header.setPaddingRelative(ui.dp(10), ui.dp(6), ui.dp(10), ui.dp(6));
        int thinkingBg = ui.liquidGlass ? ui.soft : NativeUi.withAlpha(ui.soft, ui.dark ? 150 : 185);
        header.setBackground(ui.ripple(thinkingBg, 12));
        header.setClickable(true);
        header.setFocusable(true);
        header.setAccessibilityDelegate(NativeUi.buttonAccessibility());

        NativeUi.Icon spark = (NativeUi.Icon) ui.icon("spark", 14);
        spark.setInk(ui.muted);
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(ui.dp(14), ui.dp(14));
        spLp.setMarginEnd(ui.dp(7));
        header.addView(spark, spLp);

        TextView titleView = ui.text("思考过程 · " + summary, 12.5f, false);
        titleView.setTextColor(ui.muted);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        ui.applyControlSpacing(titleView);
        header.addView(titleView, new LinearLayout.LayoutParams(0, -2, 1));

        final NativeUi.Icon chevron = (NativeUi.Icon) ui.icon(isOpen ? "chevron-up" : "chevron-down", 15);
        chevron.setInk(ui.muted);
        LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(ui.dp(15), ui.dp(15));
        chLp.setMarginStart(ui.dp(6));
        header.addView(chevron, chLp);
        box.addView(header, wrap());

        final LinearLayout bodyWrap = ui.row();
        bodyWrap.setPaddingRelative(ui.dp(12), ui.dp(6), ui.dp(8), ui.dp(4));
        bodyWrap.setVisibility(isOpen ? View.VISIBLE : View.GONE);

        View rail = new View(ui.activity);
        rail.setBackground(ui.rounded(ui.line, 1.5f));
        LinearLayout.LayoutParams railLp = new LinearLayout.LayoutParams(Math.max(2, ui.dp(2)), -1);
        railLp.setMarginEnd(ui.dp(10));
        bodyWrap.addView(rail, railLp);

        JSONObject detail = loadedDetails.get(id);
        String shownText = detail != null && !detail.optString("content").isEmpty() ? detail.optString("content") : rawText;
        final TextView thinkBody = ui.text(shownText, 13f, false);
        thinkBody.setTextColor(ui.muted);
        thinkBody.setTextIsSelectable(true);
        thinkBody.setLineSpacing(ui.dp(4f), 1.1f);
        bodyWrap.addView(thinkBody, new LinearLayout.LayoutParams(0, -2, 1));
        box.addView(bodyWrap, wrap());

        header.setOnClickListener(v -> {
            ui.tickHaptic(v);
            boolean next = bodyWrap.getVisibility() != View.VISIBLE;
            if (next) expandedIds.add(id); else expandedIds.remove(id);
            bodyWrap.setVisibility(next ? View.VISIBLE : View.GONE);
            chevron.setName(next ? "chevron-up" : "chevron-down");
            if (next && item.optBoolean("has_full") && !loadedDetails.containsKey(id)) {
                fetchItemDetail(id, loaded -> {
                    String full = loaded.optString("content", "");
                    if (!full.isEmpty()) thinkBody.setText(full);
                });
            }
        });
        return box;
    }

    // --- 3. Smart Exploration Group (Grouped Read / Grep / Glob / Search) ---
    private View buildExploreGroupCard(JSONObject item) {
        final String id = item.optString("id");
        String status = item.optString("status", "done");
        String title = item.optString("title", "已查阅上下文");
        JSONArray steps = item.optJSONArray("steps");
        boolean isOpen = expandedIds.contains(id) || ("full".equals(preferredDepth) && steps != null && steps.length() == 1 && expandedIds.contains(id));

        LinearLayout card = ui.column();
        card.setBackground(ui.specularCard(ui.surface, 16, 0, false));
        card.setClipToOutline(true);

        LinearLayout header = ui.row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setMinimumHeight(ui.dp(42));
        header.setPaddingRelative(ui.dp(13), ui.dp(9), ui.dp(12), ui.dp(9));
        header.setBackground(ui.ripple(Color.TRANSPARENT, 16));
        header.setClickable(true);
        header.setFocusable(true);
        header.setAccessibilityDelegate(NativeUi.buttonAccessibility());

        String iconName = item.optInt("search_count", 0) > 0 && item.optInt("read_count", 0) == 0 ? "search" : "file";
        NativeUi.Icon icon = (NativeUi.Icon) ui.icon(iconName, 16);
        icon.setInk("running".equals(status) ? ui.liveCyan : ui.claudeTint);
        LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(ui.dp(16), ui.dp(16));
        icLp.setMarginEnd(ui.dp(9));
        header.addView(icon, icLp);

        TextView titleView = ui.text(title, 13.5f, false);
        titleView.setTypeface(ui.medium);
        ui.applyControlSpacing(titleView);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(titleView, new LinearLayout.LayoutParams(0, -2, 1));

        if (steps != null && steps.length() == 1) {
            String singleDetail = steps.optJSONObject(0) == null ? "" : steps.optJSONObject(0).optString("detail", "");
            if (!singleDetail.isEmpty()) {
                TextView det = ui.tabular(singleDetail, 11.5f, false);
                det.setTextColor(ui.muted);
                LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(-2, -2);
                dLp.setMarginStart(ui.dp(6));
                header.addView(det, dLp);
            }
        }

        final NativeUi.Icon chevron = (NativeUi.Icon) ui.icon(isOpen ? "chevron-up" : "chevron-down", 16);
        chevron.setInk(ui.muted);
        LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(ui.dp(16), ui.dp(16));
        chLp.setMarginStart(ui.dp(6));
        header.addView(chevron, chLp);
        card.addView(header, wrap());

        final LinearLayout body = ui.column();
        body.setPadding(ui.dp(12), ui.dp(2), ui.dp(12), ui.dp(10));
        body.setVisibility(isOpen ? View.VISIBLE : View.GONE);

        View divider = new View(ui.activity);
        divider.setBackgroundColor(ui.line);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(-1, Math.max(1, ui.dp(0.6f)));
        divLp.bottomMargin = ui.dp(8);
        body.addView(divider, divLp);

        if (steps != null) {
            for (int i = 0; i < steps.length(); i++) {
                JSONObject st = steps.optJSONObject(i);
                if (st == null) continue;
                body.addView(buildExploreStepRow(st, i > 0), wrap());
            }
        }
        card.addView(body, wrap());

        header.setOnClickListener(v -> {
            ui.tickHaptic(v);
            boolean next = body.getVisibility() != View.VISIBLE;
            if (next) expandedIds.add(id); else expandedIds.remove(id);
            body.setVisibility(next ? View.VISIBLE : View.GONE);
            chevron.setName(next ? "chevron-up" : "chevron-down");
        });
        return card;
    }

    private View buildExploreStepRow(JSONObject step, boolean topSpace) {
        final String stepId = step.optString("id", "");
        boolean isRead = step.optBoolean("is_read", true);
        String label = step.optString("label", "");
        String detail = step.optString("detail", "");
        String preview = step.optString("preview", "");
        boolean hasFull = step.optBoolean("has_full", false);
        boolean sensitive = step.optBoolean("sensitive", false);

        LinearLayout wrapCol = ui.column();
        if (topSpace) wrapCol.setPadding(0, ui.dp(6), 0, 0);

        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);

        NativeUi.Icon stepIcon = (NativeUi.Icon) ui.icon(isRead ? "file" : "search", 13);
        stepIcon.setInk(ui.muted);
        LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(ui.dp(13), ui.dp(13));
        icLp.setMarginEnd(ui.dp(7));
        row.addView(stepIcon, icLp);

        TextView lbl = ui.mono(label, 12f, false);
        lbl.setSingleLine(true);
        lbl.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        lbl.setTextColor(ui.text);
        row.addView(lbl, new LinearLayout.LayoutParams(0, -2, 1));

        if (!detail.isEmpty()) {
            TextView det = ui.tabular(detail, 11f, false);
            det.setTextColor(ui.muted);
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(-2, -2);
            dLp.setMarginStart(ui.dp(6));
            row.addView(det, dLp);
        }

        JSONObject cachedDetail = loadedDetails.get(stepId);
        final boolean snippetOpen = expandedIds.contains("snip:" + stepId);
        String initialSnippet = cachedDetail != null ? cachedDetail.optString("content", preview) : preview;

        final LinearLayout snippetBox = ui.column();
        snippetBox.setVisibility((snippetOpen || (!initialSnippet.isEmpty() && "full".equals(preferredDepth))) ? View.VISIBLE : View.GONE);

        final TextView snippetView = buildMonospaceWell(initialSnippet, 180);
        LinearLayout.LayoutParams sbLp = wrap();
        sbLp.topMargin = ui.dp(5);
        snippetBox.addView(snippetView, sbLp);

        if (sensitive) {
            TextView sensTag = ui.text("隐私保护已隐藏", 10.5f, false);
            sensTag.setTextColor(ui.muted);
            LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(-2, -2);
            sLp.setMarginStart(ui.dp(6));
            row.addView(sensTag, sLp);
        } else if (hasFull) {
            final TextView viewBtn = ui.text(snippetBox.getVisibility() == View.VISIBLE ? "收起" : "查看", 11.5f, true);
            viewBtn.setTextColor(ui.accent);
            viewBtn.setPadding(ui.dp(7), ui.dp(3), ui.dp(7), ui.dp(3));
            viewBtn.setBackground(ui.ripple(ui.soft, 8));
            LinearLayout.LayoutParams vLp = new LinearLayout.LayoutParams(-2, -2);
            vLp.setMarginStart(ui.dp(6));
            viewBtn.setOnClickListener(v -> {
                ui.tickHaptic(v);
                String key = "snip:" + stepId;
                if (snippetBox.getVisibility() == View.VISIBLE) {
                    expandedIds.remove(key);
                    snippetBox.setVisibility(View.GONE);
                    viewBtn.setText("查看");
                    return;
                }
                expandedIds.add(key);
                snippetBox.setVisibility(View.VISIBLE);
                if (loadedDetails.containsKey(stepId)) {
                    snippetView.setText(loadedDetails.get(stepId).optString("content", ""));
                    viewBtn.setText("收起");
                } else {
                    viewBtn.setText("加载中…");
                    fetchItemDetail(stepId, loaded -> {
                        snippetView.setText(loaded.optString("content", "（内容为空）"));
                        viewBtn.setText("收起");
                    });
                }
            });
            row.addView(viewBtn, vLp);
        }

        wrapCol.addView(row, wrap());
        wrapCol.addView(snippetBox, wrap());
        return wrapCol;
    }

    // --- 4. Inline File Edit / Write Diff Card ---
    private View buildFileEditCard(JSONObject item) {
        final String id = item.optString("id");
        String path = item.optString("path", "文件");
        String action = item.optString("action", "edit");
        String status = item.optString("status", "done");
        boolean sensitive = item.optBoolean("sensitive", false);
        int add = Math.max(0, item.optInt("additions", 0));
        int del = Math.max(0, item.optInt("deletions", 0));
        JSONObject fullDetail = loadedDetails.get(id);
        JSONArray hunks = (fullDetail != null && fullDetail.optJSONArray("hunks") != null)
                ? fullDetail.optJSONArray("hunks")
                : item.optJSONArray("hunks");
        boolean hasHunks = !sensitive && hunks != null && hunks.length() > 0;

        int totalHunkLines = countHunkLines(hunks);
        boolean defaultOpen = hasHunks && (totalHunkLines <= ("full".equals(preferredDepth) ? 48 : 18) || expandedIds.contains(id));
        boolean explicitlyClosed = expandedIds.contains("closed:" + id);
        boolean isOpen = hasHunks && (expandedIds.contains(id) || (defaultOpen && !explicitlyClosed));

        int greenInk = ui.dark ? Color.parseColor("#5AD48A") : Color.parseColor("#1D7A46");
        int redInk = ui.dark ? Color.parseColor("#F47B7B") : Color.parseColor("#C23B3B");

        LinearLayout card = ui.column();
        card.setBackground(ui.specularCard(ui.surface, 16, 0, false));
        card.setClipToOutline(true);

        LinearLayout header = ui.row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setMinimumHeight(ui.dp(44));
        header.setPaddingRelative(ui.dp(13), ui.dp(10), ui.dp(12), ui.dp(10));
        if (hasHunks) {
            header.setBackground(ui.ripple(Color.TRANSPARENT, 16));
            header.setClickable(true);
            header.setFocusable(true);
            header.setAccessibilityDelegate(NativeUi.buttonAccessibility());
        }

        NativeUi.Icon editIcon = (NativeUi.Icon) ui.icon("edit", 15);
        editIcon.setInk("error".equals(status) ? ui.errCoral : "running".equals(status) ? ui.liveCyan : ui.claudeTint);
        LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(ui.dp(15), ui.dp(15));
        icLp.setMarginEnd(ui.dp(8));
        header.addView(editIcon, icLp);

        TextView actionTag = ui.text("create".equals(action) ? "新建" : "编辑", 11f, true);
        actionTag.setTextColor("create".equals(action) ? greenInk : ui.accent);
        actionTag.setBackground(ui.rounded(ui.soft, 6));
        actionTag.setPadding(ui.dp(5.5f), ui.dp(2), ui.dp(5.5f), ui.dp(2));
        LinearLayout.LayoutParams atLp = new LinearLayout.LayoutParams(-2, -2);
        atLp.setMarginEnd(ui.dp(7));
        header.addView(actionTag, atLp);

        TextView pathView = ui.mono(path, 12.5f, true);
        pathView.setSingleLine(true);
        pathView.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        pathView.setTextColor(ui.text);
        header.addView(pathView, new LinearLayout.LayoutParams(0, -2, 1));

        if ("error".equals(status)) {
            TextView errBadge = ui.text("失败", 11f, true);
            errBadge.setTextColor(ui.errCoral);
            LinearLayout.LayoutParams eLp = new LinearLayout.LayoutParams(-2, -2);
            eLp.setMarginStart(ui.dp(6));
            header.addView(errBadge, eLp);
        } else if (!sensitive) {
            if (add > 0) {
                TextView aView = ui.mono("+" + add, 11.5f, true);
                aView.setTextColor(greenInk);
                LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(-2, -2);
                aLp.setMarginStart(ui.dp(6));
                header.addView(aView, aLp);
            }
            if (del > 0) {
                TextView dView = ui.mono("-" + del, 11.5f, true);
                dView.setTextColor(redInk);
                LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(-2, -2);
                dLp.setMarginStart(ui.dp(4));
                header.addView(dView, dLp);
            }
        }

        final NativeUi.Icon chevron = hasHunks ? (NativeUi.Icon) ui.icon(isOpen ? "chevron-up" : "chevron-down", 16) : null;
        if (chevron != null) {
            chevron.setInk(ui.muted);
            LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(ui.dp(16), ui.dp(16));
            chLp.setMarginStart(ui.dp(6));
            header.addView(chevron, chLp);
        }
        card.addView(header, wrap());

        if (sensitive) {
            TextView sensNote = ui.text("[已按本地隐私规则隐藏敏感文件内容]", 12f, false);
            sensNote.setTextColor(ui.muted);
            sensNote.setPadding(ui.dp(13), 0, ui.dp(13), ui.dp(10));
            card.addView(sensNote, wrap());
            return card;
        }

        String errText = item.optString("error_text", "");
        if (!errText.isEmpty()) {
            TextView errBody = ui.text(errText, 12f, false);
            errBody.setTextColor(ui.errCoral);
            errBody.setPadding(ui.dp(13), 0, ui.dp(13), ui.dp(10));
            card.addView(errBody, wrap());
        }

        if (hasHunks) {
            final LinearLayout diffBody = ui.column();
            diffBody.setVisibility(isOpen ? View.VISIBLE : View.GONE);
            diffBody.addView(renderInlineDiffTable(hunks, greenInk, redInk), wrap());

            if (item.optBoolean("has_full") && fullDetail == null) {
                final TextView loadMore = ui.text("展开完整修改代码 ›", 12f, true);
                loadMore.setTextColor(ui.accent);
                loadMore.setGravity(Gravity.CENTER);
                loadMore.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(10));
                loadMore.setBackground(ui.ripple(Color.TRANSPARENT, 0));
                loadMore.setOnClickListener(v -> {
                    ui.tickHaptic(v);
                    loadMore.setText("正在加载完整修改…");
                    fetchItemDetail(id, loaded -> {
                        expandedIds.add(id);
                        expandedIds.remove("closed:" + id);
                        JSONArray fullHunks = loaded.optJSONArray("hunks");
                        if (fullHunks != null) {
                            diffBody.removeAllViews();
                            diffBody.addView(renderInlineDiffTable(fullHunks, greenInk, redInk), wrap());
                        }
                    });
                });
                diffBody.addView(loadMore, wrap());
            }
            card.addView(diffBody, wrap());

            header.setOnClickListener(v -> {
                ui.tickHaptic(v);
                boolean next = diffBody.getVisibility() != View.VISIBLE;
                if (next) {
                    expandedIds.add(id);
                    expandedIds.remove("closed:" + id);
                } else {
                    expandedIds.remove(id);
                    expandedIds.add("closed:" + id);
                }
                diffBody.setVisibility(next ? View.VISIBLE : View.GONE);
                if (chevron != null) chevron.setName(next ? "chevron-up" : "chevron-down");
            });
        }
        return card;
    }

    private View renderInlineDiffTable(JSONArray hunks, int greenInk, int redInk) {
        int addBg = ui.dark ? Color.parseColor("#242E8B57") : Color.parseColor("#182E8B57");
        int delBg = ui.dark ? Color.parseColor("#26C94A4A") : Color.parseColor("#16C94A4A");
        int hunkBg = ui.dark ? Color.parseColor("#20506B8D") : Color.parseColor("#12506B8D");

        LinearLayout wrapper = ui.column();
        View rule = new View(ui.activity);
        rule.setBackgroundColor(ui.line);
        wrapper.addView(rule, new LinearLayout.LayoutParams(-1, Math.max(1, ui.dp(0.6f))));

        HorizontalScrollView hScroll = new HorizontalScrollView(ui.activity);
        hScroll.setHorizontalScrollBarEnabled(false);
        hScroll.setFillViewport(true);

        LinearLayout table = ui.column();
        table.setPadding(0, ui.dp(3), 0, ui.dp(6));

        for (int h = 0; h < hunks.length(); h++) {
            JSONObject hunk = hunks.optJSONObject(h);
            if (hunk == null) continue;
            String hdr = hunk.optString("header", "").trim();
            if (!hdr.isEmpty()) {
                TextView hdrView = ui.mono(hdr, 10.5f, false);
                hdrView.setTextColor(ui.accent);
                hdrView.setBackgroundColor(hunkBg);
                hdrView.setPadding(ui.dp(11), ui.dp(2.5f), ui.dp(12), ui.dp(2.5f));
                hdrView.setSingleLine(true);
                table.addView(hdrView, wrap());
            }
            JSONArray lines = hunk.optJSONArray("lines");
            if (lines == null) continue;
            for (int l = 0; l < lines.length(); l++) {
                JSONObject ln = lines.optJSONObject(l);
                if (ln == null) continue;
                String kind = ln.optString("kind", "ctx");
                String txt = ln.optString("text", "");
                int lineNo = "del".equals(kind) ? ln.optInt("old_line", 0) : ln.optInt("new_line", ln.optInt("old_line", 0));
                String prefix = "add".equals(kind) ? "+" : "del".equals(kind) ? "-" : " ";
                String numStr = lineNo > 0 ? String.format(java.util.Locale.ROOT, "%4d ", lineNo) : "     ";

                TextView row = new TextView(ui.activity);
                row.setTypeface(Typeface.MONOSPACE);
                row.setTextSize(11.2f);
                row.setSingleLine(true);
                row.setText(numStr + prefix + " " + txt);
                row.setPadding(ui.dp(8), ui.dp(1.5f), ui.dp(14), ui.dp(1.5f));
                if ("add".equals(kind)) {
                    row.setTextColor(greenInk);
                    row.setBackgroundColor(addBg);
                } else if ("del".equals(kind)) {
                    row.setTextColor(redInk);
                    row.setBackgroundColor(delBg);
                } else {
                    row.setTextColor(ui.muted);
                }
                table.addView(row, wrap());
            }
        }
        hScroll.addView(table, new FrameLayout.LayoutParams(-2, -2));
        wrapper.addView(hScroll, wrap());
        return wrapper;
    }

    // --- 5. Command Execution Card (Bash / PowerShell) ---
    private View buildCommandCard(JSONObject item) {
        final String id = item.optString("id");
        String tool = item.optString("tool", "Bash");
        String cmd = item.optString("command", "");
        String desc = item.optString("description", "");
        String status = item.optString("status", "done");
        String previewOut = item.optString("preview_output", "");
        int totalLines = item.optInt("total_lines", 0);
        boolean hasFull = item.optBoolean("has_full", false);

        JSONObject detail = loadedDetails.get(id);
        boolean fullLoaded = detail != null && !detail.optString("content").isEmpty();
        boolean fullExpanded = fullLoaded && expandedIds.contains("fullcmd:" + id);
        String displayedOut = fullExpanded ? detail.optString("content", previewOut) : previewOut;
        boolean outOpen = !displayedOut.isEmpty() && (!expandedIds.contains("hidecmd:" + id));

        LinearLayout card = ui.column();
        card.setBackground(ui.specularCard(ui.surface, 16, 0, false));
        card.setClipToOutline(true);

        LinearLayout header = ui.row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPaddingRelative(ui.dp(13), ui.dp(10), ui.dp(12), ui.dp(8));

        NativeUi.Icon termIcon = (NativeUi.Icon) ui.icon("terminal", 16);
        termIcon.setInk("error".equals(status) ? ui.errCoral : "running".equals(status) ? ui.liveCyan : ui.accent);
        LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(ui.dp(16), ui.dp(16));
        icLp.setMarginEnd(ui.dp(8));
        header.addView(termIcon, icLp);

        TextView heading = ui.text(desc.isEmpty() ? tool : desc, 13f, false);
        heading.setTypeface(ui.medium);
        ui.applyControlSpacing(heading);
        heading.setSingleLine(true);
        heading.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));

        TextView statusBadge = ui.text(commandStatusLabel(status), 11f, true);
        int stColor = "error".equals(status) ? ui.errCoral
                : "running".equals(status) ? ui.liveCyan
                : "background".equals(status) ? ui.gateAmber
                : "interrupted".equals(status) ? ui.muted : ui.okEmerald;
        statusBadge.setTextColor(stColor);
        statusBadge.setBackground(ui.rounded(NativeUi.withAlpha(stColor, ui.dark ? 36 : 18), 6));
        statusBadge.setPadding(ui.dp(6), ui.dp(2), ui.dp(6), ui.dp(2));
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(-2, -2);
        sbLp.setMarginStart(ui.dp(8));
        header.addView(statusBadge, sbLp);
        card.addView(header, wrap());

        if (!cmd.isEmpty()) {
            LinearLayout cmdBar = ui.row();
            cmdBar.setGravity(Gravity.CENTER_VERTICAL);
            int cmdFill = ui.dark ? Color.parseColor("#141820") : Color.parseColor("#F1F4F8");
            cmdBar.setBackground(ui.rounded(cmdFill, 10));
            cmdBar.setPaddingRelative(ui.dp(10), ui.dp(7), ui.dp(8), ui.dp(7));
            LinearLayout.LayoutParams cbLp = wrap();
            cbLp.setMarginStart(ui.dp(12));
            cbLp.setMarginEnd(ui.dp(12));
            cbLp.bottomMargin = displayedOut.isEmpty() ? ui.dp(11) : ui.dp(8);

            final TextView cmdText = ui.mono("$ " + cmd, 11.5f, false);
            cmdText.setTextColor(ui.text);
            cmdText.setMaxLines(expandedIds.contains("cmdline:" + id) ? 20 : 2);
            cmdText.setEllipsize(TextUtils.TruncateAt.END);
            cmdText.setOnClickListener(v -> {
                String k = "cmdline:" + id;
                if (expandedIds.contains(k)) expandedIds.remove(k); else expandedIds.add(k);
                cmdText.setMaxLines(expandedIds.contains(k) ? 20 : 2);
            });
            cmdBar.addView(cmdText, new LinearLayout.LayoutParams(0, -2, 1));

            FrameLayout copyTap = new FrameLayout(ui.activity);
            copyTap.setPadding(ui.dp(6), ui.dp(4), ui.dp(4), ui.dp(4));
            copyTap.setClickable(true);
            copyTap.setFocusable(true);
            copyTap.setContentDescription("复制命令");
            NativeUi.Icon copyIcon = (NativeUi.Icon) ui.icon("copy", 13);
            copyIcon.setInk(ui.muted);
            copyTap.addView(copyIcon, new FrameLayout.LayoutParams(ui.dp(13), ui.dp(13), Gravity.CENTER));
            copyTap.setOnClickListener(v -> {
                ui.tickHaptic(v);
                copyText("命令", cmd);
            });
            cmdBar.addView(copyTap, new LinearLayout.LayoutParams(-2, -2));
            card.addView(cmdBar, cbLp);
        }

        if (!displayedOut.isEmpty()) {
            final LinearLayout outSection = ui.column();
            outSection.setPadding(ui.dp(12), 0, ui.dp(12), ui.dp(11));

            final TextView outWell = buildMonospaceWell(displayedOut, fullExpanded ? 600 : 220);
            outWell.setVisibility(outOpen ? View.VISIBLE : View.GONE);
            outSection.addView(outWell, wrap());

            LinearLayout actionRow = ui.row();
            actionRow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams arLp = wrap();
            arLp.topMargin = ui.dp(6);

            final TextView toggleOut = ui.text(outOpen ? "收起输出" : ("展开输出（" + Math.max(1, totalLines) + " 行）"), 11.5f, false);
            toggleOut.setTextColor(ui.muted);
            toggleOut.setPadding(ui.dp(6), ui.dp(3), ui.dp(8), ui.dp(3));
            toggleOut.setBackground(ui.ripple(Color.TRANSPARENT, 8));
            toggleOut.setOnClickListener(v -> {
                ui.tickHaptic(v);
                String hideKey = "hidecmd:" + id;
                boolean currentlyShown = outWell.getVisibility() == View.VISIBLE;
                if (currentlyShown) expandedIds.add(hideKey); else expandedIds.remove(hideKey);
                outWell.setVisibility(currentlyShown ? View.GONE : View.VISIBLE);
                toggleOut.setText(!currentlyShown ? "收起输出" : ("展开输出（" + Math.max(1, totalLines) + " 行）"));
            });
            actionRow.addView(toggleOut, new LinearLayout.LayoutParams(-2, -2));

            if (hasFull) {
                final TextView fullBtn = ui.text(
                        fullExpanded ? "恢复末尾精简摘要" : ("查看完整输出（共 " + totalLines + " 行）"),
                        11.5f, true);
                fullBtn.setTextColor(ui.accent);
                fullBtn.setPadding(ui.dp(8), ui.dp(3), ui.dp(8), ui.dp(3));
                fullBtn.setBackground(ui.ripple(ui.soft, 8));
                LinearLayout.LayoutParams fbLp = new LinearLayout.LayoutParams(-2, -2);
                fbLp.setMarginStart(ui.dp(6));
                fullBtn.setOnClickListener(v -> {
                    ui.tickHaptic(v);
                    String fk = "fullcmd:" + id;
                    expandedIds.remove("hidecmd:" + id);
                    outWell.setVisibility(View.VISIBLE);
                    toggleOut.setText("收起输出");
                    if (expandedIds.contains(fk)) {
                        expandedIds.remove(fk);
                        outWell.setText(previewOut);
                        fullBtn.setText("查看完整输出（共 " + totalLines + " 行）");
                        return;
                    }
                    if (loadedDetails.containsKey(id)) {
                        expandedIds.add(fk);
                        outWell.setText(loadedDetails.get(id).optString("content", previewOut));
                        fullBtn.setText("恢复末尾精简摘要");
                    } else {
                        fullBtn.setText("加载完整输出…");
                        fetchItemDetail(id, loaded -> {
                            expandedIds.add(fk);
                            outWell.setText(loaded.optString("content", previewOut));
                            fullBtn.setText("恢复末尾精简摘要");
                        });
                    }
                });
                actionRow.addView(fullBtn, fbLp);
            }

            actionRow.addView(new View(ui.activity), new LinearLayout.LayoutParams(0, 1, 1));

            TextView copyOut = ui.text("复制输出", 11.5f, false);
            copyOut.setTextColor(ui.muted);
            copyOut.setPadding(ui.dp(6), ui.dp(3), ui.dp(6), ui.dp(3));
            copyOut.setBackground(ui.ripple(Color.TRANSPARENT, 8));
            copyOut.setOnClickListener(v -> {
                ui.tickHaptic(v);
                copyText("命令输出", outWell.getText().toString());
            });
            actionRow.addView(copyOut, new LinearLayout.LayoutParams(-2, -2));

            outSection.addView(actionRow, arLp);
            card.addView(outSection, wrap());
        }
        return card;
    }

    // --- 6. Checklist / Plan Progress Card ---
    private View buildPlanCard(JSONObject item) {
        int done = item.optInt("completed_count", 0);
        int total = item.optInt("total_count", 0);
        JSONArray list = item.optJSONArray("items");

        LinearLayout card = ui.column();
        card.setBackground(ui.specularCard(ui.surface, 16, 0, false));
        card.setPadding(ui.dp(14), ui.dp(11), ui.dp(14), ui.dp(11));

        LinearLayout top = ui.row();
        top.setGravity(Gravity.CENTER_VERTICAL);
        NativeUi.Icon icon = (NativeUi.Icon) ui.icon("tasks", 15);
        icon.setInk(ui.claudeTint);
        LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(ui.dp(15), ui.dp(15));
        icLp.setMarginEnd(ui.dp(8));
        top.addView(icon, icLp);

        TextView heading = ui.text("任务清单", 13f, true);
        ui.applyControlSpacing(heading);
        top.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));

        TextView counter = ui.tabular(done + " / " + total, 12f, true);
        counter.setTextColor(done == total && total > 0 ? ui.okEmerald : ui.accent);
        top.addView(counter, new LinearLayout.LayoutParams(-2, -2));
        card.addView(top, wrap());

        if (list != null && list.length() > 0) {
            LinearLayout rows = ui.column();
            LinearLayout.LayoutParams rLp = wrap();
            rLp.topMargin = ui.dp(8);
            for (int i = 0; i < list.length(); i++) {
                JSONObject entry = list.optJSONObject(i);
                if (entry == null) continue;
                String st = entry.optString("status", "pending");
                String title = entry.optString("title", "");
                LinearLayout row = ui.row();
                row.setGravity(Gravity.TOP);
                if (i > 0) row.setPadding(0, ui.dp(4.5f), 0, 0);

                String mark = "done".equals(st) ? "✓" : "in_progress".equals(st) ? "●" : "○";
                int mColor = "done".equals(st) ? ui.okEmerald : "in_progress".equals(st) ? ui.liveCyan : ui.muted;
                TextView mView = ui.mono(mark, 12f, true);
                mView.setTextColor(mColor);
                LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(ui.dp(16), -2);
                row.addView(mView, mLp);

                TextView tView = ui.text(title, 12.5f, false);
                tView.setTextColor("done".equals(st) ? ui.muted : ui.text);
                tView.setLineSpacing(ui.dp(2.5f), 1.05f);
                row.addView(tView, new LinearLayout.LayoutParams(0, -2, 1));
                rows.addView(row, wrap());
            }
            card.addView(rows, rLp);
        }
        return card;
    }

    // --- 7. Assistant Commentary & Final Answer ---
    private View buildAssistantCard(JSONObject item) {
        String phase = item.optString("phase", "commentary");
        final String raw = item.optString("text", "");
        boolean isFinal = "final".equals(phase);

        LinearLayout card = ui.column();
        card.setBackground(ui.specularCard(ui.surface, 20, isFinal ? providerTint() : 0, false));
        card.setPadding(ui.dp(16), ui.dp(13), ui.dp(16), ui.dp(isFinal || raw.length() > 260 ? 11 : 13));

        TextView prose = ui.text("", 14.8f, false);
        prose.setText(NativeMarkdownText.format(raw, ui));
        prose.setTextIsSelectable(true);
        prose.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        prose.setLineSpacing(ui.dp(5f), 1.12f);
        prose.setTextColor(ui.text);
        card.addView(prose, wrap());

        if (isFinal || raw.length() > 260) {
            LinearLayout foot = ui.row();
            foot.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams fLp = wrap();
            fLp.topMargin = ui.dp(8);

            if (isFinal) {
                TextView badge = ui.text("本轮总结", 11f, false);
                badge.setTextColor(ui.muted);
                foot.addView(badge, new LinearLayout.LayoutParams(-2, -2));
            }
            foot.addView(new View(ui.activity), new LinearLayout.LayoutParams(0, 1, 1));

            LinearLayout copyChip = ui.row();
            copyChip.setGravity(Gravity.CENTER_VERTICAL);
            copyChip.setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4));
            copyChip.setBackground(ui.ripple(ui.soft, 8));
            copyChip.setClickable(true);
            copyChip.setFocusable(true);
            NativeUi.Icon cpIcon = (NativeUi.Icon) ui.icon("copy", 12);
            cpIcon.setInk(ui.accent);
            LinearLayout.LayoutParams cpLp = new LinearLayout.LayoutParams(ui.dp(12), ui.dp(12));
            cpLp.setMarginEnd(ui.dp(4));
            copyChip.addView(cpIcon, cpLp);
            TextView cpLabel = ui.text("复制", 11.5f, true);
            cpLabel.setTextColor(ui.accent);
            copyChip.addView(cpLabel, new LinearLayout.LayoutParams(-2, -2));
            copyChip.setOnClickListener(v -> {
                ui.tickHaptic(v);
                copyText(providerDisplayName() + " 回复", raw);
            });
            foot.addView(copyChip, new LinearLayout.LayoutParams(-2, -2));
            card.addView(foot, fLp);
        }
        return card;
    }

    // --- 8. Error Banner (Safety Refusal / Quota / API Failure) ---
    private View buildErrorBanner(JSONObject item) {
        String code = item.optString("failure_code", "");
        String text = item.optString("text", "");

        LinearLayout card = ui.column();
        card.setBackground(ui.specularCard(ui.surface, 18, ui.errCoral, true));
        card.setPadding(ui.dp(15), ui.dp(12), ui.dp(15), ui.dp(12));

        LinearLayout top = ui.row();
        top.setGravity(Gravity.CENTER_VERTICAL);
        NativeUi.Icon errIcon = (NativeUi.Icon) ui.icon("error", 17);
        errIcon.setInk(ui.errCoral);
        LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(ui.dp(17), ui.dp(17));
        icLp.setMarginEnd(ui.dp(8));
        top.addView(errIcon, icLp);

        TextView heading = ui.text(errorHeadingForCode(code), 14f, true);
        heading.setTextColor(ui.errCoral);
        top.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        card.addView(top, wrap());

        if (!text.isEmpty()) {
            TextView body = ui.text(text, 12.8f, false);
            body.setTextColor(ui.text);
            body.setTextIsSelectable(true);
            LinearLayout.LayoutParams bLp = wrap();
            bLp.topMargin = ui.dp(6);
            card.addView(body, bLp);
        }

        String hint = errorHintForCode(code);
        if (!hint.isEmpty()) {
            TextView hintView = ui.text(hint, 11.5f, false);
            hintView.setTextColor(ui.muted);
            LinearLayout.LayoutParams hLp = wrap();
            hLp.topMargin = ui.dp(6);
            card.addView(hintView, hLp);
        }
        return card;
    }

    // --- 9. Generic / MCP / Subagent / Question Tool Card ---
    private View buildGenericToolCard(JSONObject item) {
        final String id = item.optString("id");
        String category = item.optString("category", "tool");
        String title = item.optString("title", "工具调用");
        String subtitle = item.optString("subtitle", "");
        String status = item.optString("status", "done");
        String preview = item.optString("preview_output", "");
        boolean hasFull = item.optBoolean("has_full", false);

        JSONObject detail = loadedDetails.get(id);
        String shownOut = detail != null ? detail.optString("content", preview) : preview;
        boolean hasExpandable = !shownOut.isEmpty() || hasFull;
        boolean isOpen = expandedIds.contains(id);

        LinearLayout card = ui.column();
        card.setBackground(ui.specularCard(ui.surface, 16, 0, false));
        card.setClipToOutline(true);

        LinearLayout header = ui.row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setMinimumHeight(ui.dp(42));
        header.setPaddingRelative(ui.dp(13), ui.dp(9), ui.dp(12), ui.dp(9));
        if (hasExpandable) {
            header.setBackground(ui.ripple(Color.TRANSPARENT, 16));
            header.setClickable(true);
            header.setFocusable(true);
        }

        String iconName = "mcp".equals(category) ? "globe"
                : "question".equals(category) ? "help"
                : "subagent".equals(category) ? "spark" : "bolt";
        NativeUi.Icon icon = (NativeUi.Icon) ui.icon(iconName, 15);
        icon.setInk("error".equals(status) ? ui.errCoral : "running".equals(status) ? ui.liveCyan : ui.accent);
        LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(ui.dp(15), ui.dp(15));
        icLp.setMarginEnd(ui.dp(9));
        header.addView(icon, icLp);

        LinearLayout words = ui.column();
        TextView tView = ui.text(title, 13f, false);
        tView.setTypeface(ui.medium);
        ui.applyControlSpacing(tView);
        tView.setSingleLine(true);
        tView.setEllipsize(TextUtils.TruncateAt.END);
        words.addView(tView, wrap());

        if (!subtitle.isEmpty()) {
            TextView sView = ui.mono(subtitle, 11f, false);
            sView.setTextColor(ui.muted);
            sView.setSingleLine(true);
            sView.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams sLp = wrap();
            sLp.topMargin = ui.dp(2);
            words.addView(sView, sLp);
        }
        header.addView(words, new LinearLayout.LayoutParams(0, -2, 1));

        final NativeUi.Icon chevron = hasExpandable ? (NativeUi.Icon) ui.icon(isOpen ? "chevron-up" : "chevron-down", 15) : null;
        if (chevron != null) {
            chevron.setInk(ui.muted);
            LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(ui.dp(15), ui.dp(15));
            chLp.setMarginStart(ui.dp(6));
            header.addView(chevron, chLp);
        }
        card.addView(header, wrap());

        if (hasExpandable) {
            final LinearLayout outBox = ui.column();
            outBox.setPadding(ui.dp(12), 0, ui.dp(12), ui.dp(10));
            outBox.setVisibility(isOpen ? View.VISIBLE : View.GONE);
            final TextView well = buildMonospaceWell(shownOut.isEmpty() ? "正在读取详细输出…" : shownOut, 240);
            outBox.addView(well, wrap());
            card.addView(outBox, wrap());

            header.setOnClickListener(v -> {
                ui.tickHaptic(v);
                boolean next = outBox.getVisibility() != View.VISIBLE;
                if (next) expandedIds.add(id); else expandedIds.remove(id);
                outBox.setVisibility(next ? View.VISIBLE : View.GONE);
                if (chevron != null) chevron.setName(next ? "chevron-up" : "chevron-down");
                if (next && hasFull && !loadedDetails.containsKey(id)) {
                    fetchItemDetail(id, loaded -> well.setText(loaded.optString("content", preview)));
                }
            });
        }
        return card;
    }

    private TextView buildMonospaceWell(String content, int maxLines) {
        int wellFill = ui.dark ? Color.parseColor("#12161D") : Color.parseColor("#F2F4F8");
        TextView well = ui.mono(content, 11.2f, false);
        well.setTextColor(ui.dark ? Color.parseColor("#D6DEE8") : Color.parseColor("#252D38"));
        well.setBackground(ui.bordered(wellFill, 10));
        well.setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(8));
        well.setLineSpacing(ui.dp(2.5f), 1.06f);
        well.setTextIsSelectable(true);
        if (maxLines > 0) {
            well.setMaxLines(maxLines);
            well.setEllipsize(TextUtils.TruncateAt.END);
        }
        return well;
    }

    private interface DetailCallback {
        void onLoaded(JSONObject detail);
    }

    private void fetchItemDetail(String itemId, DetailCallback callback) {
        if (disposed || itemId == null || itemId.isEmpty() || loadingDetailIds.contains(itemId)) return;
        final String path = NativeApi.taskPath("stream/item", taskId, "item_id", itemId);
        if (path.isEmpty()) return;
        loadingDetailIds.add(itemId);
        io.execute(() -> {
            JSONObject body = null;
            NativeApi.Failure err = null;
            try {
                body = NativeApi.call("GET", path, null, token);
            } catch (NativeApi.Failure failure) {
                err = failure;
            }
            final JSONObject res = body;
            final NativeApi.Failure failure = err;
            main.post(() -> {
                loadingDetailIds.remove(itemId);
                if (disposed || !host.connected()) return;
                if (failure != null) {
                    if (failure.status == 401 || failure.status == 403) host.failure(failure);
                    else host.notice("无法加载完整内容：" + failure.getMessage());
                    return;
                }
                if (res != null) {
                    loadedDetails.put(itemId, res);
                    callback.onLoaded(res);
                }
            });
        });
    }

    private int distanceFromBottom() {
        int contentH = streamColumn.getHeight();
        int viewH = scroll.getHeight() - scroll.getPaddingTop() - scroll.getPaddingBottom();
        if (contentH <= 0 || viewH <= 0 || contentH <= viewH) return 0;
        return Math.max(0, contentH - (scroll.getScrollY() + viewH));
    }

    private boolean isNearBottom() {
        return distanceFromBottom() <= ui.dp(110);
    }

    public void scrollToTop(boolean smooth) {
        scroll.post(() -> {
            if (disposed) return;
            jumpTopPill.setVisibility(View.GONE);
            floatingCollapsePill.setVisibility(View.GONE);
            updateFloatingNavVisibility();
            if (smooth && ui.motionEnabled()) scroll.smoothScrollTo(0, 0);
            else scroll.scrollTo(0, 0);
        });
    }

    public void scrollToBottom(boolean smooth) {
        scroll.post(() -> {
            if (disposed) return;
            int target = Math.max(0, streamColumn.getHeight() - (scroll.getHeight() - scroll.getPaddingTop() - scroll.getPaddingBottom()));
            if (smooth && ui.motionEnabled()) scroll.smoothScrollTo(0, target);
            else scroll.scrollTo(0, target);
        });
    }

    private void copyText(String label, String value) {
        if (value == null || value.isEmpty()) return;
        ClipboardManager clipboard = ui.activity.getSystemService(ClipboardManager.class);
        if (clipboard == null) return;
        try {
            clipboard.setPrimaryClip(ClipData.newPlainText(label, value));
            if (android.os.Build.VERSION.SDK_INT < 33) host.notice("已复制" + label);
        } catch (RuntimeException ignored) {
            host.notice("暂时无法复制");
        }
    }

    private static int countHunkLines(JSONArray hunks) {
        if (hunks == null) return 0;
        int count = 0;
        for (int i = 0; i < hunks.length(); i++) {
            JSONObject h = hunks.optJSONObject(i);
            JSONArray lines = h == null ? null : h.optJSONArray("lines");
            if (lines != null) count += lines.length();
        }
        return count;
    }

    private static String commandStatusLabel(String status) {
        switch (status == null ? "" : status) {
            case "running": return "执行中";
            case "error": return "出错";
            case "interrupted": return "已中断";
            case "background": return "后台运行";
            default: return "完成";
        }
    }

    private static String errorHeadingForCode(String code) {
        switch (code == null ? "" : code) {
            case "safety_refusal": return "触发模型安全策略拦截";
            case "quota_exhausted": return "套餐周期额度已用尽";
            case "rate_limited": return "请求触发速率限制";
            case "context_limit": return "会话上下文超出窗口上限";
            case "auth_expired": return "登录态已过期";
            case "account_restricted": return "账号需完成额外验证";
            case "network_error": return "网络连接或访问受阻";
            default: return "本轮请求执行中断";
        }
    }

    private static String errorHintForCode(String code) {
        switch (code == null ? "" : code) {
            case "quota_exhausted": return "建议等待额度恢复后再继续，可在「用量」页查看精确重置时间";
            case "rate_limited": return "请求触发限频，建议稍候片刻再继续发送";
            case "context_limit": return "上下文已接近上限，建议在电脑端压缩或新开会话";
            case "auth_expired": return "请在对应电脑端重新完成账号登录验证";
            case "account_restricted": return "请在对应电脑端查看账号验证提示";
            case "network_error": return "请检查对应电脑的网络或代理连接状态";
            case "safety_refusal": return "当前输入触发策略限制，请调整表述后再试";
            default: return "";
        }
    }

    private static String formatModelLabel(String raw) {
        String formatted = NativeUsageFormat.modelName(raw);
        if (formatted != null && !formatted.trim().isEmpty()) return formatted;
        String lower = raw.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("opus")) return raw.replace("claude-", "Claude ").replace("-202", " · 202");
        if (lower.contains("sonnet")) return raw.replace("claude-", "Claude ");
        if (lower.contains("haiku")) return raw.replace("claude-", "Claude ");
        return raw;
    }

    private static String shortProject(String path) {
        if (path == null || path.trim().isEmpty()) return "";
        String clean = path.trim().replace('\\', '/');
        while (clean.endsWith("/") && clean.length() > 1) clean = clean.substring(0, clean.length() - 1);
        int idx = clean.lastIndexOf('/');
        return idx >= 0 && idx + 1 < clean.length() ? clean.substring(idx + 1) : clean;
    }

    private static void setText(TextView target, String value) {
        if (!TextUtils.equals(target.getText(), value)) target.setText(value);
    }
}
