package com.agentmonitor.live;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.speech.RecognizerIntent;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

/** Final answers and explicit user actions, separate from the frequent status snapshot. */
public final class NativeTaskResults {
    public static final int SAVE_DOCUMENT = 24;
    public static final int PICK_IMAGE = 26;
    public static final int VOICE_INPUT = 27;
    private static final int PREVIEW_CHARACTERS = 3600;
    private static final int PREVIEW_LINES = 64;
    private static final long DRAFT_SAVE_DELAY_MS = 350;
    public interface Host {
        boolean connected();
        boolean visible();
        void failure(NativeApi.Failure failure);
        void notice(String message);
        TrackingService.ApprovalReview takeNotificationReview();
    }
    private interface Received { void done(JSONObject value, NativeApi.Failure failure); }
    private static final ExecutorService SHARED_IO = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "am-results-io");
        t.setDaemon(true);
        return t;
    });
    private static final long STALE_TERMINAL_REPLY_MS = 15L * 60_000L;
    private final NativeUi ui;
    private final Activity activity;
    private final Host host;
    private final String taskId, token, preferencesKey;
    private final SharedPreferences preferences;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable saveDraft = this::persistDraft;
    private final ExecutorService io = SHARED_IO;
    public static final class QuickChip {
        public final String label, prompt;
        public QuickChip(String label, String prompt) {
            this.label = label == null ? "" : label;
            this.prompt = prompt == null ? "" : prompt;
        }
    }
    private static final class StagedItem {
        final String id, preview;
        final boolean hasImages;
        StagedItem(String id, String preview, boolean hasImages) {
            this.id = id;
            this.preview = preview;
            this.hasImages = hasImages;
        }
    }
    public final LinearLayout view;
    /** Mount once near the task heading; this is not a child of the result/reply body. */
    public final LinearLayout attentionView;
    /** Reserved slot directly under Final Result for upcoming Code Diff summary card (#2). */
    public final LinearLayout diffSlot;
    /** Sticky bottom Liquid Glass composer dock with Quick-Action Chips (#5) & Model Capsule. */
    public final LinearLayout composerView;
    private final boolean interactive;
    private final LinearLayout resultCard, outputActions, fileRows, replyCard, stagedQueueBox, readonlyReplyBar, suggestionRow, attachmentRow, resultPod, modelCapsuleBox, imageButton, micButton;
    private final HorizontalScrollView suggestionScroll, attachmentScroll;
    private final TextView resultTitleText, resultText, resultNote, expand, collapseAtEnd, txtButton, copyButton, replyShortBadge, replyNoticeLine, readonlyReplyText, readonlyHandoffButton, sendButton, replyToggle, modelCapsule, imageCountBadge;
    private final NativeUi.Icon modelCapsuleIcon, imageButtonIcon, micButtonIcon;
    private final EditText replyInput;
    private final View resultHeading, refreshButton;
    private final ResultRefresh resultRefresh = new ResultRefresh();
    private final NativeSessionControls controls;
    private final NativeDiffCard diffCard;
    private final List<NativeImageAttachment.Item> attachments = new ArrayList<>();
    private final List<StagedItem> stagedItems = new ArrayList<>();
    private List<QuickChip> devPreviewChips = new ArrayList<>();
    private JSONObject result;
    private String resultSignature = "", snapshotMarker = "", fullText = "", requestId = "", submittedText = "", commandState = "", commandReason = "", capabilityReason = "", chipsSignature = "", lastTaskStatus = "", stagedSignature = "", cancellingStageId = "";
    private boolean syncEnabled, replyBusy, sendBusy, downloadBusy, imageBusy, expanded, replyAvailable, canStage, knownReply, loadingDraft, filesPending, commandDelivered, lastHasError;
    private Runnable onHandoffRequested;
    private boolean replyExpanded;
    private boolean streamMode;
    private ViewTreeObserver replyRevealTree, resultRevealTree;
    private ViewTreeObserver.OnPreDrawListener replyReveal, resultReveal;
    private volatile boolean disposed;
    private long replyRefreshAt, submittedAt;
    private Download pendingDownload;
    private String downloadFeedback = "";
    private String submittedSelection = "";
    private String settingsReceiptText = "";
    private String lastContinuationState = "";
    private boolean submittedSelectionInvalid;
    private int externalDiffCount = 0;
    private int currentFileCount = 0;
    private Runnable onFilesChanged;

    public NativeTaskResults(NativeUi ui, String taskId, String token, boolean interactive, Host host, Bundle saved) {
        this.ui = ui; this.activity = ui.activity; this.taskId = taskId; this.token = token; this.host = host; this.interactive = interactive;
        preferences = activity.getSharedPreferences("native_replies", Activity.MODE_PRIVATE);
        preferencesKey = hash(token) + ":" + hash(taskId);
        requestId = preferences.getString(preferencesKey + ":id", ""); submittedText = preferences.getString(preferencesKey + ":text", "");
        commandState = preferences.getString(preferencesKey + ":state", "");
        commandDelivered = preferences.getBoolean(preferencesKey + ":delivered", false);
        settingsReceiptText = preferences.getString(preferencesKey + ":settings_receipt", "");
        submittedSelection = preferences.getString(preferencesKey + ":submitted_selection", "");
        if (!submittedSelection.isEmpty()) try { submittedSelectionInvalid = !NativeSessionControlPolicy.selectionSnapshot(new JSONObject(submittedSelection)); } catch (Exception invalid) { submittedSelectionInvalid = true; }
        submittedAt = preferences.getLong(preferencesKey + ":created_at", 0);
        if (!requestId.matches("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")) { requestId = ""; submittedText = ""; commandState = ""; commandDelivered = false; settingsReceiptText = ""; }
        if (("failed".equals(commandState) || "uncertain".equals(commandState) || "not_found".equals(commandState))
                && (submittedAt <= 0 || System.currentTimeMillis() - submittedAt > STALE_TERMINAL_REPLY_MS)) {
            requestId = "";
            submittedText = "";
            commandState = "";
            commandDelivered = false;
            preferences.edit()
                    .remove(preferencesKey + ":id")
                    .remove(preferencesKey + ":text")
                    .remove(preferencesKey + ":state")
                    .remove(preferencesKey + ":delivered")
                    .remove(preferencesKey + ":created_at")
                    .apply();
        }
        view = ui.column();
        controls = interactive ? new NativeSessionControls(ui, taskId, host, (method, path, value, done) -> request(method, path, value, done::done), preferences, preferencesKey, this::updateSend) : null;
        attentionView = interactive ? controls.view : ui.column();

        resultCard = ui.card();
        resultCard.setBackground(ui.specularCard(ui.surface, NativeUi.CARD_RADIUS, 0, false));
        resultCard.setPadding(ui.dp(18), ui.dp(16), ui.dp(18), ui.dp(18));

        LinearLayout title = ui.row();
        title.setGravity(Gravity.CENTER_VERTICAL);
        resultHeading = title;
        resultTitleText = ui.heading("最终结果", 17);
        title.addView(resultTitleText, new LinearLayout.LayoutParams(0, -2, 1));

        outputActions = ui.row();
        outputActions.setGravity(Gravity.CENTER_VERTICAL);
        copyButton = quietAction("复制", this::copy);
        txtButton = quietAction("TXT", this::chooseTxt);
        for (TextView action : new TextView[]{copyButton, txtButton}) {
            action.setTextSize(12.5f);
            action.setMinHeight(ui.dp(32));
            action.setMinWidth(0);
            action.setPadding(ui.dp(10), ui.dp(5), ui.dp(10), ui.dp(5));
            action.setBackground(ui.ripple(ui.soft, 10));
            action.setTextColor(ui.accent);
            LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(-2, -2);
            aLp.setMarginEnd(ui.dp(6));
            outputActions.addView(action, aLp);
        }
        outputActions.setVisibility(View.GONE);
        title.addView(outputActions, new LinearLayout.LayoutParams(-2, -2));

        refreshButton = ui.iconButton("refresh", "刷新最终结果", this::refreshNow);
        refreshButton.setLayoutParams(new LinearLayout.LayoutParams(ui.dp(36), ui.dp(36)));
        refreshButton.setMinimumWidth(ui.dp(36));
        refreshButton.setMinimumHeight(ui.dp(36));
        title.addView(refreshButton);
        resultCard.addView(title, wrap());

        expand = resultToggle("展开全文");
        LinearLayout.LayoutParams expandSpace = new LinearLayout.LayoutParams(-2, -2);
        expandSpace.topMargin = ui.dp(10);
        resultCard.addView(expand, expandSpace);

        resultPod = ui.column();
        LinearLayout.LayoutParams podSpace = wrap();
        podSpace.topMargin = ui.dp(12);
        resultText = ui.text("输出同步已关闭", 14.5f);
        resultText.setTextIsSelectable(true);
        resultText.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        resultText.setLineSpacing(ui.dp(5.5f), 1.12f);
        resultText.setTextColor(ui.muted);
        resultPod.addView(resultText, wrap());
        resultCard.addView(resultPod, podSpace);

        collapseAtEnd = resultToggle("展开剩余全文");
        LinearLayout.LayoutParams collapseSpace = new LinearLayout.LayoutParams(-2, -2);
        collapseSpace.topMargin = ui.dp(10);
        resultCard.addView(collapseAtEnd, collapseSpace);
        resultNote = ui.text("", 12.5f);
        resultNote.setTextColor(ui.warning);
        resultNote.setPadding(0, ui.dp(10), 0, 0);
        resultNote.setVisibility(View.GONE);
        resultCard.addView(resultNote, wrap());
        fileRows = ui.column();
        resultCard.addView(fileRows, wrap());
        view.addView(resultCard, wrap());

        diffSlot = ui.column();
        diffSlot.setVisibility(View.GONE);
        LinearLayout.LayoutParams diffSpace = wrap(); diffSpace.topMargin = ui.dp(14);
        view.addView(diffSlot, diffSpace);
        diffCard = new NativeDiffCard(ui, diffSlot);

        composerView = ui.column();
        composerView.setPadding(ui.dp(12), ui.dp(4), ui.dp(12), 0);
        composerView.setClickable(true);

        // Compact 1-line bar when session is currently read-only with no active draft/error
        readonlyReplyBar = ui.row();
        readonlyReplyBar.setGravity(Gravity.CENTER_VERTICAL);
        readonlyReplyBar.setBackground(ui.specularCard(ui.surface, 18, 0, false));
        readonlyReplyBar.setPaddingRelative(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10));
        readonlyReplyBar.setVisibility(View.GONE);
        NativeUi.Icon roIcon = (NativeUi.Icon) ui.icon("info", 15);
        roIcon.setInk(ui.muted);
        LinearLayout.LayoutParams roIcLp = new LinearLayout.LayoutParams(ui.dp(15), ui.dp(15));
        roIcLp.setMarginEnd(ui.dp(8));
        readonlyReplyBar.addView(roIcon, roIcLp);
        readonlyReplyText = ui.text("当前暂不可继续对话", 12.5f, false);
        readonlyReplyText.setTextColor(ui.muted);
        readonlyReplyText.setMaxLines(2);
        readonlyReplyText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        readonlyReplyBar.addView(readonlyReplyText, new LinearLayout.LayoutParams(0, -2, 1));
        readonlyHandoffButton = ui.text("⇄ 跨工具转交", 12f, true);
        readonlyHandoffButton.setSingleLine(true);
        readonlyHandoffButton.setTextColor(ui.accent);
        readonlyHandoffButton.setPadding(ui.dp(10), ui.dp(5), ui.dp(10), ui.dp(5));
        readonlyHandoffButton.setBackground(ui.borderedRipple(ui.soft, 11));
        readonlyHandoffButton.setClickable(true);
        readonlyHandoffButton.setFocusable(true);
        readonlyHandoffButton.setAccessibilityDelegate(NativeUi.buttonAccessibility());
        readonlyHandoffButton.setVisibility(View.GONE);
        readonlyHandoffButton.setOnClickListener(v -> {
            ui.tickHaptic(v);
            if (onHandoffRequested != null) onHandoffRequested.run();
        });
        LinearLayout.LayoutParams roHandLp = new LinearLayout.LayoutParams(-2, -2);
        roHandLp.setMarginStart(ui.dp(8));
        readonlyReplyBar.addView(readonlyHandoffButton, roHandLp);
        composerView.addView(readonlyReplyBar, wrap());

        replyCard = ui.column();
        replyCard.setBackground(ui.specularCard(ui.surface, 22, 0, false));
        replyCard.setClipToOutline(true);
        replyCard.setPadding(0, ui.dp(9), 0, ui.dp(9));

        stagedQueueBox = ui.column();
        stagedQueueBox.setPaddingRelative(ui.dp(12), 0, ui.dp(12), ui.dp(7));
        stagedQueueBox.setVisibility(View.GONE);
        replyCard.addView(stagedQueueBox, wrap());

        suggestionScroll = new HorizontalScrollView(activity);
        suggestionScroll.setHorizontalScrollBarEnabled(false);
        suggestionScroll.setHorizontalFadingEdgeEnabled(false);
        suggestionScroll.setClipToPadding(false);
        suggestionScroll.setPaddingRelative(ui.dp(12), 0, ui.dp(12), 0);
        suggestionScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        suggestionScroll.setVisibility(View.GONE);
        suggestionRow = ui.row();
        suggestionScroll.addView(suggestionRow, new FrameLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams chipsSpace = wrap(); chipsSpace.bottomMargin = ui.dp(7);
        replyCard.addView(suggestionScroll, chipsSpace);

        attachmentScroll = new HorizontalScrollView(activity);
        attachmentScroll.setHorizontalScrollBarEnabled(false);
        attachmentScroll.setClipToPadding(false);
        attachmentScroll.setPaddingRelative(ui.dp(12), 0, ui.dp(12), 0);
        attachmentScroll.setVisibility(View.GONE);
        attachmentRow = ui.row();
        attachmentRow.setGravity(Gravity.CENTER_VERTICAL);
        attachmentScroll.addView(attachmentRow, new FrameLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams attachSpace = wrap(); attachSpace.bottomMargin = ui.dp(7);
        replyCard.addView(attachmentScroll, attachSpace);

        LinearLayout inputRow = ui.row();
        inputRow.setBaselineAligned(false);
        inputRow.setGravity(Gravity.BOTTOM);
        inputRow.setPaddingRelative(ui.dp(12), 0, ui.dp(12), 0);
        replyInput = new EditText(activity); replyInput.setTypeface(ui.regular); replyInput.setTextColor(ui.text); replyInput.setHintTextColor(ui.muted);
        replyInput.setTextSize(14.5f); replyInput.setLineSpacing(ui.dp(3.5f), 1.05f); replyInput.setHint("发消息继续此会话…"); replyInput.setMinLines(1); replyInput.setMaxLines(4); replyInput.setGravity(Gravity.TOP | Gravity.START);
        replyInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        int inputFill = ui.dark ? android.graphics.Color.parseColor("#181E27") : android.graphics.Color.parseColor("#FFFFFF");
        replyInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(8000)}); replyInput.setBackground(ui.bordered(inputFill, 14)); replyInput.setPadding(ui.dp(12), ui.dp(8.5f), ui.dp(12), ui.dp(8.5f));
        replyInput.setText(preferences.getString(preferencesKey + ":draft", draftFallback()));
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(0, -2, 1);
        inputLp.gravity = Gravity.BOTTOM;
        inputRow.addView(replyInput, inputLp);

        sendButton = ui.button("发送", null);
        sendButton.setOnClickListener(v -> { ui.tickHaptic(v); send(); });
        sendButton.setMinHeight(ui.dp(39));
        sendButton.setTextSize(14f);
        sendButton.setPadding(ui.dp(15), ui.dp(8.5f), ui.dp(15), ui.dp(8.5f));
        LinearLayout.LayoutParams sendSpace = new LinearLayout.LayoutParams(-2, -2);
        sendSpace.gravity = Gravity.BOTTOM;
        sendSpace.setMarginStart(ui.dp(8));
        inputRow.addView(sendButton, sendSpace);
        replyCard.addView(inputRow, wrap());

        LinearLayout metaRow = ui.row();
        metaRow.setGravity(Gravity.CENTER_VERTICAL);
        metaRow.setPaddingRelative(ui.dp(12), 0, ui.dp(12), 0);
        LinearLayout.LayoutParams metaSpace = wrap(); metaSpace.topMargin = ui.dp(7);

        modelCapsuleBox = ui.row();
        modelCapsuleBox.setGravity(Gravity.CENTER_VERTICAL);
        modelCapsuleBox.setPaddingRelative(ui.dp(10), ui.dp(5.5f), ui.dp(10), ui.dp(5.5f));
        modelCapsuleBox.setBackground(ui.borderedRipple(ui.surface, 11));
        modelCapsuleBox.setFocusable(true);
        modelCapsuleBox.setClickable(true);
        modelCapsuleBox.setContentDescription("模型与思考强度设置");
        modelCapsuleBox.setAccessibilityDelegate(NativeUi.buttonAccessibility());
        modelCapsuleBox.setOnClickListener(v -> showModelSettings());

        modelCapsuleIcon = (NativeUi.Icon) ui.icon("settings", 13);
        modelCapsuleIcon.setInk(ui.accent);
        LinearLayout.LayoutParams mIconLp = new LinearLayout.LayoutParams(ui.dp(13), ui.dp(13));
        mIconLp.setMarginEnd(ui.dp(5));
        modelCapsuleBox.addView(modelCapsuleIcon, mIconLp);

        modelCapsule = ui.text("继承电脑 ▾", 11.8f, true);
        ui.applyControlSpacing(modelCapsule);
        modelCapsule.setSingleLine(true);
        modelCapsule.setEllipsize(android.text.TextUtils.TruncateAt.END);
        modelCapsule.setMaxWidth(ui.dp(134));
        modelCapsule.setTextColor(ui.text);
        modelCapsule.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        modelCapsuleBox.addView(modelCapsule, new LinearLayout.LayoutParams(-2, -2));
        metaRow.addView(modelCapsuleBox, new LinearLayout.LayoutParams(-2, -2));

        imageButton = ui.row();
        imageButton.setGravity(Gravity.CENTER);
        imageButton.setMinimumHeight(ui.dp(30));
        imageButton.setMinimumWidth(ui.dp(32));
        imageButton.setPaddingRelative(ui.dp(7.5f), ui.dp(5.5f), ui.dp(7.5f), ui.dp(5.5f));
        imageButton.setBackground(ui.borderedRipple(ui.surface, 11));
        imageButton.setFocusable(true);
        imageButton.setClickable(true);
        imageButton.setContentDescription("附带截图或图片");
        imageButton.setAccessibilityDelegate(NativeUi.buttonAccessibility());
        imageButton.setOnClickListener(v -> pickImages());
        imageButtonIcon = (NativeUi.Icon) ui.icon("image", 14);
        imageButtonIcon.setInk(ui.accent);
        imageButton.addView(imageButtonIcon, new LinearLayout.LayoutParams(ui.dp(14), ui.dp(14)));
        imageCountBadge = ui.text("", 11, true);
        imageCountBadge.setTextColor(ui.accent);
        imageCountBadge.setVisibility(View.GONE);
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(-2, -2);
        badgeLp.setMarginStart(ui.dp(4));
        imageButton.addView(imageCountBadge, badgeLp);
        LinearLayout.LayoutParams imgBtnLp = new LinearLayout.LayoutParams(-2, -2);
        imgBtnLp.setMarginStart(ui.dp(6));
        metaRow.addView(imageButton, imgBtnLp);

        micButton = ui.row();
        micButton.setGravity(Gravity.CENTER);
        micButton.setMinimumHeight(ui.dp(30));
        micButton.setMinimumWidth(ui.dp(32));
        micButton.setPaddingRelative(ui.dp(7.5f), ui.dp(5.5f), ui.dp(7.5f), ui.dp(5.5f));
        micButton.setBackground(ui.borderedRipple(ui.surface, 11));
        micButton.setFocusable(true);
        micButton.setClickable(true);
        micButton.setContentDescription("语音口述输入");
        micButton.setAccessibilityDelegate(NativeUi.buttonAccessibility());
        micButton.setOnClickListener(v -> startVoiceInput());
        micButtonIcon = (NativeUi.Icon) ui.icon("mic", 14);
        micButtonIcon.setInk(ui.accent);
        micButton.addView(micButtonIcon, new LinearLayout.LayoutParams(ui.dp(14), ui.dp(14)));
        LinearLayout.LayoutParams micBtnLp = new LinearLayout.LayoutParams(-2, -2);
        micBtnLp.setMarginStart(ui.dp(6));
        metaRow.addView(micButton, micBtnLp);

        replyShortBadge = ui.text("", 11.5f, false);
        ui.applyControlSpacing(replyShortBadge);
        replyShortBadge.setSingleLine(true);
        replyShortBadge.setEllipsize(android.text.TextUtils.TruncateAt.END);
        replyShortBadge.setGravity(Gravity.END);
        LinearLayout.LayoutParams shortBadgeLp = new LinearLayout.LayoutParams(0, -2, 1);
        shortBadgeLp.setMarginStart(ui.dp(8));
        metaRow.addView(replyShortBadge, shortBadgeLp);
        replyCard.addView(metaRow, metaSpace);

        replyNoticeLine = ui.text("", 11.5f, false);
        ui.applyControlSpacing(replyNoticeLine);
        replyNoticeLine.setMaxLines(2);
        replyNoticeLine.setEllipsize(android.text.TextUtils.TruncateAt.END);
        replyNoticeLine.setLineSpacing(ui.dp(2f), 1.05f);
        replyNoticeLine.setPaddingRelative(ui.dp(12), ui.dp(5), ui.dp(12), 0);
        replyNoticeLine.setVisibility(View.GONE);
        replyNoticeLine.setOnClickListener(v -> {
            if ("failed".equals(commandState)) {
                ui.tickHaptic(v);
                requestId = "";
                submittedText = "";
                commandState = "";
                commandReason = "";
                preferences.edit()
                        .remove(preferencesKey + ":id")
                        .remove(preferencesKey + ":text")
                        .remove(preferencesKey + ":state")
                        .apply();
                updateSend();
            }
        });
        replyCard.addView(replyNoticeLine, wrap());

        replyToggle = ui.button("继续此会话", this::toggleReply);
        replyToggle.setVisibility(View.GONE);

        composerView.addView(replyCard, wrap());
        if (!interactive) composerView.setVisibility(View.GONE);
        replyInput.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            public void onTextChanged(CharSequence s, int start, int before, int count) { if (!loadingDraft) updateSend(); }
            public void afterTextChanged(Editable text) {
                if (loadingDraft) return;
                main.removeCallbacks(saveDraft);
                main.postDelayed(saveDraft, DRAFT_SAVE_DELAY_MS);
            }
        });
        if (saved != null && taskId.equals(saved.getString("task")) && hash(token).equals(saved.getString("connection"))) {
            expanded = saved.getBoolean("expanded"); replyExpanded = saved.getBoolean("reply_expanded");
            pendingDownload = Download.restore(saved.getBundle("download"));
        }
        updateSend();
    }
    private static LinearLayout.LayoutParams wrap() { return new LinearLayout.LayoutParams(-1, -2); }
    private TextView quietAction(String label, Runnable action) {
        TextView button = ui.button(label, false, action);
        button.setTypeface(ui.regular); button.setTextSize(14); button.setTextColor(ui.muted);
        button.setBackground(ui.ripple(android.graphics.Color.TRANSPARENT, 10));
        return button;
    }
    private TextView resultToggle(String label) {
        TextView action = quietAction(label, null);
        action.setOnClickListener(this::toggleResult);
        action.setTypeface(ui.medium);
        action.setTextSize(13f);
        action.setTextColor(ui.accent);
        action.setGravity(Gravity.CENTER_VERTICAL);
        action.setMinHeight(ui.dp(34));
        action.setPadding(ui.dp(12), ui.dp(6), ui.dp(12), ui.dp(6));
        action.setBackground(ui.borderedRipple(ui.soft, 12));
        action.setVisibility(View.GONE);
        return action;
    }
    private ScrollView resultScroll() {
        for (ViewParent parent = resultText.getParent(); parent != null; parent = parent.getParent()) {
            if (parent instanceof ScrollView) return (ScrollView) parent;
        }
        return null;
    }
    private void toggleResult(View action) {
        if (!current() || !host.visible() || expand.getVisibility() != View.VISIBLE) return;
        ui.tickHaptic(action);
        cancelResultReveal();
        boolean fromEnd = action == collapseAtEnd;
        ScrollView scroll = expanded ? resultScroll() : null;
        int anchorY = 0;
        if (scroll != null && !fromEnd) {
            int[] location = new int[2];
            action.getLocationInWindow(location);
            anchorY = location[1];
        }
        expanded = !expanded;
        renderText();
        if (scroll != null && scroll.isAttachedToWindow()) revealResultPreview(scroll, fromEnd, anchorY);
    }
    private void revealResultPreview(ScrollView scroll, boolean fromEnd, int anchorY) {
        resultRevealTree = scroll.getViewTreeObserver();
        resultReveal = new ViewTreeObserver.OnPreDrawListener() {
            public boolean onPreDraw() {
                if (resultReveal != this) return true;
                cancelResultReveal();
                if (expanded || !current() || !host.visible() || !expand.isShown()
                        || !scroll.isAttachedToWindow() || resultScroll() != scroll) return true;
                int[] location = new int[2];
                scroll.getLocationInWindow(location);
                int top = location[1] + scroll.getPaddingTop();
                int bottom = location[1] + scroll.getHeight() - scroll.getPaddingBottom() - expand.getHeight();
                int preferred = fromEnd ? top : Math.max(top, Math.min(bottom, anchorY));
                // From the footer, bring the heading and the start of the preview below the top bar.
                View target = fromEnd ? resultHeading : expand;
                target.getLocationInWindow(location);
                int before = scroll.getScrollY();
                scroll.scrollBy(0, location[1] - preferred);
                return scroll.getScrollY() == before;
            }
        };
        resultRevealTree.addOnPreDrawListener(resultReveal);
        scroll.postInvalidateOnAnimation();
    }
    private void cancelResultReveal() {
        if (resultReveal == null) return;
        ViewTreeObserver observer = resultRevealTree.isAlive() ? resultRevealTree : view.getViewTreeObserver();
        if (observer.isAlive()) observer.removeOnPreDrawListener(resultReveal);
        resultReveal = null; resultRevealTree = null;
    }
    private boolean replyNeedsAttention() {
        return NativeReplyPresentationPolicy.needsAttention(sendBusy, unresolved(), commandState);
    }
    private void toggleReply() {
        if (!interactive || replyNeedsAttention()) return;
        if (!replyExpanded) { openReplyFromUser(); return; }
        replyExpanded = false;
        cancelReplyReveal();
        InputMethodManager keyboard = activity.getSystemService(InputMethodManager.class);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(replyInput.getWindowToken(), 0);
        replyInput.clearFocus();
        persistDraft();
        updateSend();
    }
    public void refreshNow() {
        resultRefresh.restart(SystemClock.elapsedRealtime());
        fetchResult();
        fetchReply(true);
        if (interactive) controls.refresh();
    }
    public void setQuickChips(java.util.List<QuickChip> chips) {
        if (!interactive) return;
        devPreviewChips = chips == null ? new ArrayList<>() : new ArrayList<>(chips);
        refreshSuggestions();
    }

    public void setStreamMode(boolean enabled) {
        if (this.streamMode == enabled) return;
        this.streamMode = enabled;
        resultTitleText.setText(enabled ? "本轮结果与附件" : "最终结果");
        resultTitleText.setTextSize(enabled ? 16f : 17f);
        applyStreamResultMode();
    }

    private void applyStreamResultMode() {
        if (!streamMode) {
            resultCard.setVisibility(View.VISIBLE);
            resultPod.setVisibility(View.VISIBLE);
            return;
        }
        expand.setVisibility(View.GONE);
        resultPod.setVisibility(View.GONE);
        collapseAtEnd.setVisibility(View.GONE);
        diffSlot.setVisibility(View.GONE);
        boolean hasExportOrFiles = syncEnabled && (!fullText.isEmpty() || currentFileCount > 0 || resultNote.getVisibility() == View.VISIBLE);
        resultCard.setVisibility(hasExportOrFiles ? View.VISIBLE : View.GONE);
    }

    public int deliverableFileCount() {
        return currentFileCount;
    }

    public void setOnFilesChanged(Runnable callback) {
        this.onFilesChanged = callback;
    }

    public void setOnHandoffRequested(Runnable callback) {
        boolean changed = (this.onHandoffRequested == null) != (callback == null);
        this.onHandoffRequested = callback;
        readonlyHandoffButton.setVisibility(callback != null ? View.VISIBLE : View.GONE);
        if (changed) {
            chipsSignature = "";
            refreshSuggestions();
            updateSend();
        }
    }

    public void setExternalDiffCount(int count) {
        int clamped = Math.max(0, count);
        if (this.externalDiffCount != clamped) {
            this.externalDiffCount = clamped;
            refreshSuggestions();
        }
    }

    private void updateSuggestionVisibility() {
        if (!interactive) return;
        boolean hasDraft = !replyInput.getText().toString().trim().isEmpty() || !attachments.isEmpty();
        boolean canOffer = suggestionRow.getChildCount() > 0 && !hasDraft && !sendBusy && !unresolved()
                && (!knownReply || replyAvailable || canStage);
        suggestionScroll.setVisibility(canOffer ? View.VISIBLE : View.GONE);
    }

    private void refreshSuggestions() {
        if (!interactive) return;
        int loopbackPort = 0;
        String loopbackPrompt = "";
        if (devPreviewChips != null && !devPreviewChips.isEmpty()) {
            QuickChip first = devPreviewChips.get(0);
            if (first != null && !first.prompt.isEmpty()) {
                loopbackPrompt = first.prompt;
                java.util.regex.Matcher m = java.util.regex.Pattern.compile(":(\\d{2,5})").matcher(first.label);
                if (m.find()) {
                    try { loopbackPort = Integer.parseInt(m.group(1)); } catch (NumberFormatException ignored) { }
                }
            }
        }
        boolean wasPlanTurn = settingsReceiptText.contains("计划模式");
        int effectiveDiffFiles = Math.max(diffCard.fileCount(), externalDiffCount);
        List<NativeReplyPresentationPolicy.Suggestion> contextual =
                NativeReplyPresentationPolicy.quickSuggestions(
                        lastTaskStatus, lastHasError, effectiveDiffFiles, wasPlanTurn, loopbackPort, loopbackPrompt);

        StringBuilder sig = new StringBuilder();
        if (onHandoffRequested != null) sig.append("__handoff__\0");
        for (NativeReplyPresentationPolicy.Suggestion c : contextual) {
            if (c != null && !c.label.isEmpty() && !c.prompt.isEmpty()) {
                sig.append(c.label).append('\n').append(c.prompt).append('\0');
            }
        }
        String nextSig = sig.toString();
        if (nextSig.equals(chipsSignature)) {
            updateSuggestionVisibility();
            return;
        }
        chipsSignature = nextSig;
        suggestionRow.removeAllViews();
        if (nextSig.isEmpty()) {
            suggestionScroll.setVisibility(View.GONE);
            return;
        }
        if (onHandoffRequested != null) {
            TextView handoffPill = ui.text("⇄ 转交其他工具", 12, true);
            handoffPill.setSingleLine(true);
            handoffPill.setTextColor(lastHasError ? ui.warning : ui.accent);
            handoffPill.setPadding(ui.dp(10), ui.dp(5), ui.dp(10), ui.dp(5));
            handoffPill.setBackground(ui.borderedRipple(ui.soft, 12));
            handoffPill.setContentDescription("跨工具接力转交此任务");
            handoffPill.setAccessibilityDelegate(NativeUi.buttonAccessibility());
            handoffPill.setOnClickListener(v -> {
                ui.tickHaptic(v);
                if (onHandoffRequested != null) onHandoffRequested.run();
            });
            suggestionRow.addView(handoffPill, new LinearLayout.LayoutParams(-2, -2));
        }
        for (int i = 0; i < contextual.size(); i++) {
            final NativeReplyPresentationPolicy.Suggestion item = contextual.get(i);
            if (item == null || item.label.isEmpty() || item.prompt.isEmpty()) continue;
            TextView pill = ui.text(item.label, 12, false);
            pill.setSingleLine(true);
            pill.setTextColor(ui.accent);
            pill.setPadding(ui.dp(10), ui.dp(5), ui.dp(10), ui.dp(5));
            pill.setBackground(ui.borderedRipple(ui.surface, 12));
            pill.setContentDescription("填入建议指令：" + item.label);
            pill.setAccessibilityDelegate(NativeUi.buttonAccessibility());
            pill.setOnClickListener(v -> prefillReply(item.prompt));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            if (suggestionRow.getChildCount() > 0) lp.setMarginStart(ui.dp(8));
            suggestionRow.addView(pill, lp);
        }
        updateSuggestionVisibility();
    }

    private void pickImages() {
        if (!interactive || !current() || !host.visible() || sendBusy || unresolved() || imageBusy) return;
        if (attachments.size() >= NativeImageAttachment.MAX_ATTACHMENTS) {
            host.notice("单次最多附带 " + NativeImageAttachment.MAX_ATTACHMENTS + " 张图片");
            return;
        }
        try {
            activity.startActivityForResult(
                    NativeImageAttachment.pickerIntent(attachments.size() < NativeImageAttachment.MAX_ATTACHMENTS - 1),
                    PICK_IMAGE);
        } catch (RuntimeException unavailable) {
            host.notice("暂时无法打开系统图片选择器");
        }
    }

    public void pickImageResult(int resultCode, Intent data) {
        if (!interactive || !current() || resultCode != Activity.RESULT_OK || data == null || sendBusy || unresolved() || imageBusy) return;
        int remaining = NativeImageAttachment.MAX_ATTACHMENTS - attachments.size();
        List<Uri> uris = NativeImageAttachment.extractUris(data, remaining);
        if (uris.isEmpty()) {
            host.notice("请选择有效的图片文件");
            return;
        }
        imageBusy = true;
        updateSend();
        final int startIndex = attachments.size() + 1;
        io.execute(() -> {
            List<NativeImageAttachment.Item> loaded = new ArrayList<>();
            String firstErr = "";
            for (int i = 0; i < uris.size(); i++) {
                try {
                    loaded.add(NativeImageAttachment.fromUri(activity.getApplicationContext(), uris.get(i), startIndex + i));
                } catch (Exception err) {
                    if (firstErr.isEmpty()) firstErr = err.getMessage() == null ? "图片读取失败" : err.getMessage();
                }
            }
            final String errText = firstErr;
            main.post(() -> {
                imageBusy = false;
                if (!current()) {
                    for (NativeImageAttachment.Item it : loaded) it.recycle();
                    return;
                }
                for (NativeImageAttachment.Item it : loaded) {
                    if (attachments.size() < NativeImageAttachment.MAX_ATTACHMENTS) {
                        attachments.add(it);
                    } else {
                        it.recycle();
                    }
                }
                renderAttachments();
                updateSend();
                if (!errText.isEmpty() && loaded.isEmpty()) host.notice(errText);
                else if (!loaded.isEmpty()) openReplyFromUser();
            });
        });
    }

    private void startVoiceInput() {
        if (!interactive || !current() || !host.visible() || sendBusy || unresolved()) return;
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_PROMPT, "请口述下一步指令…");
        try {
            activity.startActivityForResult(intent, VOICE_INPUT);
        } catch (RuntimeException unavailable) {
            host.notice("当前系统未安装语音识别服务，请使用输入法麦克风");
        }
    }

    public void voiceInputResult(int resultCode, Intent data) {
        if (!interactive || !current() || resultCode != Activity.RESULT_OK || data == null || sendBusy || unresolved()) return;
        ArrayList<String> matches = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
        if (matches == null || matches.isEmpty()) return;
        String spoken = matches.get(0) == null ? "" : matches.get(0).trim();
        if (spoken.isEmpty()) return;
        String existing = replyInput.getText() == null ? "" : replyInput.getText().toString();
        String combined = existing.trim().isEmpty() ? spoken : existing + (existing.endsWith(" ") || existing.endsWith("\n") ? "" : " ") + spoken;
        prefillReply(combined);
    }

    private void renderAttachments() {
        attachmentRow.removeAllViews();
        if (attachments.isEmpty()) {
            attachmentScroll.setVisibility(View.GONE);
            imageCountBadge.setVisibility(View.GONE);
            return;
        }
        imageCountBadge.setText(Integer.toString(attachments.size()));
        imageCountBadge.setVisibility(View.VISIBLE);
        boolean locked = sendBusy || unresolved();
        for (int i = 0; i < attachments.size(); i++) {
            final int idx = i;
            final NativeImageAttachment.Item item = attachments.get(i);
            LinearLayout chip = ui.row();
            chip.setGravity(Gravity.CENTER_VERTICAL);
            chip.setBackground(ui.bordered(ui.surface, 12));
            chip.setPaddingRelative(ui.dp(6), ui.dp(5), ui.dp(8), ui.dp(5));

            ImageView thumb = new ImageView(activity);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumb.setBackground(ui.rounded(ui.soft, 8));
            thumb.setClipToOutline(true);
            thumb.setImageBitmap(item.thumbnail);
            chip.addView(thumb, new LinearLayout.LayoutParams(ui.dp(28), ui.dp(28)));

            TextView label = ui.text(item.label, 12, false);
            label.setTextColor(ui.text);
            label.setSingleLine(true);
            LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(-2, -2);
            lLp.setMarginStart(ui.dp(7));
            chip.addView(label, lLp);

            if (!locked) {
                NativeUi.Icon close = (NativeUi.Icon) ui.icon("close", 14);
                close.setInk(ui.muted);
                FrameLayout removeTap = new FrameLayout(activity);
                removeTap.setPadding(ui.dp(6), ui.dp(4), ui.dp(2), ui.dp(4));
                removeTap.setContentDescription("移除图片 " + (idx + 1));
                removeTap.setClickable(true);
                removeTap.setFocusable(true);
                removeTap.setAccessibilityDelegate(NativeUi.buttonAccessibility());
                removeTap.addView(close, new FrameLayout.LayoutParams(ui.dp(14), ui.dp(14), Gravity.CENTER));
                removeTap.setOnClickListener(v -> {
                    if (sendBusy || unresolved() || idx >= attachments.size()) return;
                    NativeImageAttachment.Item removed = attachments.remove(idx);
                    removed.recycle();
                    renderAttachments();
                    updateSend();
                });
                chip.addView(removeTap, new LinearLayout.LayoutParams(-2, -2));
            }

            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(-2, -2);
            if (i > 0) cLp.setMarginStart(ui.dp(8));
            attachmentRow.addView(chip, cLp);
        }
        attachmentScroll.setVisibility(View.VISIBLE);
    }

    private void clearAttachments() {
        for (NativeImageAttachment.Item item : attachments) {
            item.recycle();
        }
        attachments.clear();
        renderAttachments();
    }
    public boolean prefillReply(String text) {
        if (!interactive || text == null || text.trim().isEmpty()) return false;
        replyInput.setText(text);
        replyInput.setSelection(replyInput.length());
        persistDraft();
        openReplyFromUser();
        return true;
    }
    private void openReplyFromUser() {
        if (!interactive || !current() || !host.visible() || !replyCard.isAttachedToWindow()) return;
        boolean opening = replyCard.getVisibility() != View.VISIBLE;
        if (!replyNeedsAttention()) replyExpanded = true;
        updateSend();
        if (opening) ui.reveal(replyCard);
        // Only an intentional tap schedules focus. Refresh and state restoration
        // may show the editor without opening the keyboard.
        cancelReplyReveal();
        replyRevealTree = replyCard.getViewTreeObserver();
        replyReveal = new ViewTreeObserver.OnPreDrawListener() {
            public boolean onPreDraw() {
                if (replyReveal != this) return true;
                cancelReplyReveal();
                if (!current() || !host.visible() || !replyCard.isShown()) return true;
                View target = replyInput.isEnabled() ? replyInput : replyShortBadge;
                if (!target.isShown() || target.getWidth() == 0 || target.getHeight() == 0) return true;
                target.requestRectangleOnScreen(new Rect(0, 0, target.getWidth(), target.getHeight()), false);
                if (target == replyInput && replyInput.hasWindowFocus() && replyInput.requestFocus()) {
                    InputMethodManager keyboard = activity.getSystemService(InputMethodManager.class);
                    if (keyboard != null) keyboard.showSoftInput(replyInput, InputMethodManager.SHOW_IMPLICIT);
                }
                return true;
            }
        };
        replyRevealTree.addOnPreDrawListener(replyReveal);
        replyCard.postInvalidateOnAnimation();
    }
    private void cancelReplyReveal() {
        if (replyReveal == null) return;
        ViewTreeObserver observer = replyRevealTree.isAlive() ? replyRevealTree : replyCard.getViewTreeObserver();
        if (observer.isAlive()) observer.removeOnPreDrawListener(replyReveal);
        replyReveal = null; replyRevealTree = null;
    }
    private boolean current() { return !disposed && host.connected(); }
    public void showModelSettings() { if (interactive) controls.openSettings(); }
    private void setText(TextView target, String text) { if (!android.text.TextUtils.equals(target.getText(), text)) target.setText(text); }
    public void update(JSONObject task, boolean syncOutput) {
        if (disposed) return;
        lastTaskStatus = task.optString("status", "");
        lastHasError = task.optJSONObject("error_analysis") != null || !task.optString("failure_code", "").isEmpty();
        if (interactive) controls.update(task);
        boolean syncChanged = syncEnabled != syncOutput;
        if (syncChanged) {
            syncEnabled = syncOutput; resultRefresh.reset();
            if (!syncEnabled) {
                result = null; fullText = ""; resultSignature = "";
                diffCard.clear();
                currentFileCount = 0;
                if (onFilesChanged != null) onFilesChanged.run();
                fileRows.removeAllViews(); outputActions.setVisibility(View.GONE);
                expand.setVisibility(View.GONE); collapseAtEnd.setVisibility(View.GONE);
                styleResultWell(false);
                setText(resultText, "输出同步已关闭"); resultText.setTextColor(ui.muted); setResultNote("");
            } else if (result == null) {
                styleResultWell(false);
                setText(resultText, "正在读取最终结果…");
            }
            applyStreamResultMode();
        }
        refreshSuggestions();
        String marker = task.optString("final_result_id") + "|" + task.optString("final_result_at") + "|" + task.optString("status");
        boolean changed = !marker.equals(snapshotMarker); snapshotMarker = marker;
        String cont = task.optString("continuation_state");
        boolean continuationChanged = !cont.equals(lastContinuationState);
        lastContinuationState = cont;
        if (syncEnabled && (syncChanged || changed)) resultRefresh.expect(marker, task.optString("final_result_id"), SystemClock.elapsedRealtime());
        if (interactive && unresolved()) resultRefresh.rememberReply(requestId, result == null ? "" : result.optString("result_id"));
        if (syncEnabled) {
            if (streamMode && result == null) main.postDelayed(this::fetchResult, 900);
            else fetchResult();
        }
        if (!knownReply || changed || continuationChanged) {
            if (continuationChanged && "continuable".equals(cont)) replyRefreshAt = 0;
            final boolean forceFetch = changed || continuationChanged;
            if (streamMode && !knownReply) composerView.postOnAnimation(() -> fetchReply(forceFetch));
            else fetchReply(forceFetch);
        }
    }
    public void tick() {
        if (!current() || !host.visible()) return;
        if (interactive) controls.tick();
        long now = SystemClock.elapsedRealtime();
        if (syncEnabled) {
            if (resultRefresh.expired(now)) setResultNote("结果尚未同步完成，点右上角重试");
            fetchResult();
        }
        if (now >= replyRefreshAt) fetchReply(false);
    }
    private String draftFallback() { return commandState.equals("succeeded") ? "" : submittedText; }
    private void persistDraft() {
        if (!interactive) return;
        main.removeCallbacks(saveDraft);
        if (disposed) return;
        String key = preferencesKey + ":draft";
        String current = replyInput.getText().toString();
        if (NativeReplyPresentationPolicy.draftNeedsWrite(preferences.getString(key, null), current, draftFallback())) {
            preferences.edit().putString(key, current).apply();
        }
    }
    public void pause() {
        cancelReplyReveal();
        cancelResultReveal();
        if (interactive) controls.pause();
        persistDraft();
    }
    public Bundle saveState() {
        persistDraft();
        Bundle saved = new Bundle(); saved.putString("task", taskId); saved.putString("connection", hash(token)); saved.putBoolean("expanded", expanded);
        saved.putBoolean("reply_expanded", replyExpanded);
        if (pendingDownload != null) saved.putBundle("download", pendingDownload.save()); return saved;
    }
    public void dispose() { pause(); if (interactive) controls.dispose(); clearAttachments(); disposed = true; resultRefresh.reset(); main.removeCallbacksAndMessages(null); }
    private void request(String method, String path, JSONObject payload, Received done) {
        if (!current()) return;
        io.execute(() -> {
            JSONObject value = null; NativeApi.Failure failure = null;
            try { value = NativeApi.call(method, path, payload, token); } catch (NativeApi.Failure error) { failure = error; }
            final JSONObject body = value; final NativeApi.Failure error = failure;
            main.post(() -> { if (!current()) return; if (error != null && (error.status == 401 || error.status == 403)) { host.failure(error); return; } done.done(body, error); });
        });
    }
    private void fetchResult() {
        if (!current() || !host.visible() || !syncEnabled) return;
        final long generation = resultRefresh.startRequest(SystemClock.elapsedRealtime());
        if (generation < 0) return;
        refreshButton.setEnabled(false);
        request("GET", NativeApi.taskPath("result", taskId), null, (value, failure) -> {
            boolean fresh = resultRefresh.finishRequest(generation); refreshButton.setEnabled(true);
            if (!fresh || !syncEnabled) return;
            if (failure != null) {
                resultRefresh.failed(SystemClock.elapsedRealtime(), failure.retryAfterMs);
                if (result == null) { setText(resultText, "暂时无法读取最终结果"); resultText.setTextColor(ui.muted); }
                setResultNote("读取失败，点右上角重试"); return;
            }
            result = value; renderResult();
            resultRefresh.received(value.optString("result_id"), value.optBoolean("available"), filesPending);
            if (resultRefresh.awaitingText) setResultNote("正在确认最新结果，稍后自动更新");
        });
    }
    private void styleResultWell(boolean hasBody) {
        resultPod.setBackground(null);
        resultPod.setPadding(0, ui.dp(hasBody ? 4 : 2), 0, ui.dp(2));
    }

    private void renderResult() {
        if (result == null) return;
        String signature = result.toString();
        if (signature.equals(resultSignature)) { setResultNote(downloadFeedback.isEmpty() ? result.optBoolean("truncated") ? "结果超出同步上限，完整内容请在电脑查看" : "" : downloadFeedback); return; }
        resultSignature = signature;
        fullText = result.optBoolean("available") ? result.optString("text") : "";
        if (fullText.isEmpty()) {
            styleResultWell(false);
            setText(resultText, result.optString("reason", "本轮还没有最终结果")); resultText.setTextColor(ui.muted); expand.setVisibility(View.GONE); collapseAtEnd.setVisibility(View.GONE);
        } else {
            styleResultWell(true);
            renderText();
        }
        outputActions.setVisibility(fullText.isEmpty() ? View.GONE : View.VISIBLE);
        setResultNote(result.optBoolean("truncated") ? "结果超出同步上限，完整内容请在电脑查看" : "");
        if (!streamMode) {
            diffCard.bind(result.optJSONObject("diff"));
        } else {
            diffCard.clear();
        }
        refreshSuggestions();
        fileRows.removeAllViews(); filesPending = false; JSONArray files = result.optJSONArray("files");
        int nextFiles = files == null ? 0 : files.length();
        if (nextFiles != currentFileCount) {
            currentFileCount = nextFiles;
            if (onFilesChanged != null) onFilesChanged.run();
        }
        if (files != null && files.length() > 0) {
            fileRows.addView(ui.space(streamMode ? 12 : 18)); fileRows.addView(ui.heading("配套文件", 16), wrap()); fileRows.addView(ui.space(6));
            for (int i = 0; i < files.length(); i++) {
                JSONObject file = files.optJSONObject(i); if (file == null) continue;
                final Download download = fileDownload(file); if (download == null) continue;
                TextView button = quietAction(download.name, () -> choose(download)); button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL); button.setMaxLines(2); button.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
                button.setPadding(0, ui.dp(12), 0, ui.dp(12));
                boolean ready = file.optBoolean("ready", true); if (!ready) filesPending = true; button.setEnabled(ready); button.setAlpha(ready ? 1f : .5f); button.setContentDescription((ready ? "保存文件：" : "文件同步中：") + download.name);
                if (!ready) button.setText(download.name + " · 同步中"); fileRows.addView(button, wrap());
            }
        }
        updateDownloadButtons();
        applyStreamResultMode();
    }
    private void renderText() {
        if (fullText.isEmpty()) return;
        int end = NativeResultPreview.end(fullText, PREVIEW_CHARACTERS, PREVIEW_LINES);
        boolean longText = end < fullText.length();
        String rawPreview = longText && !expanded ? fullText.substring(0, end) + "\n…" : fullText;
        CharSequence formatted = NativeMarkdownText.format(rawPreview, ui);
        if (!android.text.TextUtils.equals(resultText.getText(), formatted)) {
            resultText.setText(formatted);
        }
        resultText.setTextColor(ui.text);
        String totalLabel = "（共 " + fullText.length() + " 字）";
        expand.setVisibility(longText ? View.VISIBLE : View.GONE);
        setText(expand, expanded ? "收起全文" : "展开全文" + totalLabel);
        // Show an explicit expand/collapse pill directly below the result box so truncated content is never missed.
        collapseAtEnd.setVisibility(longText ? View.VISIBLE : View.GONE);
        setText(collapseAtEnd, expanded ? "收起全文" : "展开剩余全文" + totalLabel);
    }
    private void setResultNote(String message) { setText(resultNote, message); resultNote.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE); }
    private void copy() {
        if (!current() || fullText.isEmpty()) return;
        ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class); if (clipboard == null) return;
        try { clipboard.setPrimaryClip(ClipData.newPlainText("最终结果", fullText)); }
        catch (RuntimeException unavailable) { host.notice("暂时无法复制，请保存 TXT"); return; }
        if (android.os.Build.VERSION.SDK_INT < 33) host.notice("已复制最终结果");
    }
    private Download fileDownload(JSONObject file) {
        String path = NativeApi.taskPath("result/file", taskId, "result_id", result.optString("result_id"), "file_id", file.optString("id"));
        long size = file.optLong("size", -1); String digest = file.optString("sha256");
        if (!NativeApi.allowedDownload(path) || size < 0 || size > NativeApi.MAX_DOWNLOAD_BYTES || !digest.matches("[0-9a-f]{64}")) return null;
        return new Download(path, safeName(file.optString("name"), "附件"), safeMime(file.optString("mime")), size, digest);
    }
    private void chooseTxt() {
        if (result == null || fullText.isEmpty()) return;
        String path = NativeApi.taskPath("result.txt", taskId, "result_id", result.optString("result_id"));
        long size = result.optLong("txt_size", -1); String digest = result.optString("txt_sha256");
        if (!NativeApi.allowedDownload(path) || size < 0 || size > 800000 || !digest.matches("[0-9a-f]{64}")) { host.notice("请刷新结果后再保存"); return; }
        choose(new Download(path, "最终结果.txt", "text/plain", size, digest));
    }
    private void choose(Download item) {
        if (!current() || !host.visible() || pendingDownload != null || downloadBusy || !syncEnabled) return;
        pendingDownload = item; downloadFeedback = ""; updateDownloadButtons();
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(item.mime).putExtra(Intent.EXTRA_TITLE, item.name);
        try { activity.startActivityForResult(intent, SAVE_DOCUMENT); }
        catch (RuntimeException unavailable) { pendingDownload = null; updateDownloadButtons(); host.notice("暂时无法打开保存位置"); }
    }
    public void documentResult(int resultCode, Intent data) {
        final Download selected = pendingDownload; pendingDownload = null; updateDownloadButtons();
        if (selected == null || resultCode != Activity.RESULT_OK || data == null || !current() || !syncEnabled) return;
        final Uri uri = data.getData();
        if (uri == null || !"content".equals(uri.getScheme()) || data.getClipData() != null && data.getClipData().getItemCount() != 1) { host.notice("保存位置无效"); return; }
        downloadBusy = true; downloadFeedback = "正在保存文件…"; setResultNote(downloadFeedback); updateDownloadButtons();
        io.execute(() -> {
            NativeApi.Failure failure = null; boolean opened = false;
            try {
                if (!current()) throw new NativeApi.Failure(0, "下载已取消");
                try (OutputStream output = activity.getContentResolver().openOutputStream(uri, "wt")) {
                    if (output == null) throw new NativeApi.Failure(0, "无法写入这个位置"); opened = true;
                    NativeApi.download(selected.path, token, output, selected.size, selected.sha256, () -> !current());
                }
            } catch (NativeApi.Failure error) { failure = error; }
            catch (Exception error) { failure = new NativeApi.Failure(0, "保存失败，请检查可用空间和位置"); }
            if (failure != null && opened) {
                // ACTION_CREATE_DOCUMENT creates a new document. Remove only that incomplete file.
                try { DocumentsContract.deleteDocument(activity.getContentResolver(), uri); } catch (Exception ignored) { }
            }
            final NativeApi.Failure error = failure;
            main.post(() -> {
                if (!current()) return; downloadBusy = false; downloadFeedback = error == null ? "已保存 " + selected.name : error.getMessage();
                updateDownloadButtons(); setResultNote(downloadFeedback); if (host.visible()) host.notice(downloadFeedback);
                if (error != null && (error.status == 401 || error.status == 403)) host.failure(error);
            });
        });
    }
    private void updateDownloadButtons() {
        boolean ready = !downloadBusy && pendingDownload == null; txtButton.setEnabled(ready); txtButton.setAlpha(ready ? 1 : .5f);
        for (int i = 0; i < fileRows.getChildCount(); i++) { View child = fileRows.getChildAt(i); if (child instanceof TextView && child.getContentDescription() != null && child.getContentDescription().toString().startsWith("保存文件：")) { child.setEnabled(ready); child.setAlpha(ready ? 1 : .5f); } }
    }
    private void fetchReply(boolean force) {
        if (!interactive) return;
        if (!current() || !host.visible() || replyBusy || sendBusy || !force && SystemClock.elapsedRealtime() < replyRefreshAt) return;
        replyBusy = true;
        long pollInterval = unresolved() ? 3000 : (!stagedItems.isEmpty() || canStage ? 4000 : 10000);
        replyRefreshAt = SystemClock.elapsedRealtime() + pollInterval;
        String requested = unresolved() ? requestId : "";
        String path = requested.isEmpty() ? NativeApi.taskPath("reply", taskId) : NativeApi.taskPath("reply", taskId, "request_id", requested);
        request("GET", path, null, (value, failure) -> {
            replyBusy = false; if (!requested.isEmpty() && !requested.equals(requestId)) return;
            if (failure != null) { replyAvailable = false; canStage = false; knownReply = false; capabilityReason = "暂时无法确认，请稍后重试"; replyRefreshAt = SystemClock.elapsedRealtime() + Math.max(5000, failure.retryAfterMs); updateSend(); return; }
            knownReply = true;
            if (value.has("available")) {
                replyAvailable = value.optBoolean("available");
                canStage = value.optBoolean("can_stage", false);
                capabilityReason = value.optString("reason");
                parseStagedQueue(value.optJSONArray("staged_queue"));
            }
            JSONObject latest = value.optJSONObject("latest");
            if (latest == null && value.has("state")) latest = value;
            if (latest != null && (requestId.isEmpty() || requestId.equals(latest.optString("request_id", latest.optString("id", requested))))) consumeCommand(latest);
            updateSend();
        });
    }

    private void parseStagedQueue(JSONArray arr) {
        stagedItems.clear();
        StringBuilder sig = new StringBuilder();
        for (int i = 0; arr != null && i < Math.min(arr.length(), 4); i++) {
            JSONObject item = arr.optJSONObject(i);
            if (item == null) continue;
            String id = item.optString("id", "").trim();
            if (id.isEmpty()) continue;
            String preview = LivePresentation.clean(item.optString("preview", ""), 80);
            boolean hasImg = item.optBoolean("has_images", false);
            stagedItems.add(new StagedItem(id, preview.isEmpty() ? "（接力指令）" : preview, hasImg));
            sig.append(id).append('|').append(preview).append('|').append(hasImg).append(';');
        }
        sig.append("cancel=").append(cancellingStageId);
        String nextSig = sig.toString();
        if (!nextSig.equals(stagedSignature)) {
            stagedSignature = nextSig;
            renderStagedQueue();
        }
    }

    private void renderStagedQueue() {
        stagedQueueBox.removeAllViews();
        if (stagedItems.isEmpty()) {
            stagedQueueBox.setVisibility(View.GONE);
            return;
        }
        LinearLayout container = ui.column();
        container.setBackground(ui.rounded(ui.soft, 14));
        container.setPaddingRelative(ui.dp(11), ui.dp(8), ui.dp(11), ui.dp(8));

        LinearLayout header = ui.row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = ui.text("接力队列 (" + stagedItems.size() + "/2)", 11.5f, true);
        title.setTextColor(ui.accent);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        TextView hint = ui.text("当前完成后自动接续 · 出错自动熔断", 10.5f, false);
        hint.setTextColor(ui.muted);
        header.addView(hint, new LinearLayout.LayoutParams(-2, -2));
        container.addView(header, wrap());

        for (int i = 0; i < stagedItems.size(); i++) {
            final StagedItem item = stagedItems.get(i);
            LinearLayout row = ui.row();
            row.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams rLp = wrap();
            rLp.topMargin = ui.dp(6);

            String prefix = "#" + (i + 1) + "  ";
            String labelText = prefix + item.preview + (item.hasImages ? " [含图]" : "");
            TextView previewText = ui.text(labelText, 12.5f, false);
            previewText.setTextColor(ui.text);
            previewText.setSingleLine(true);
            previewText.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(0, -2, 1);
            pLp.setMarginEnd(ui.dp(8));
            row.addView(previewText, pLp);

            boolean busyCancel = item.id.equals(cancellingStageId);
            TextView cancelBtn = ui.text(busyCancel ? "撤回中…" : "撤回", 11.5f, true);
            cancelBtn.setSingleLine(true);
            cancelBtn.setTextColor(busyCancel ? ui.muted : ui.warning);
            cancelBtn.setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4));
            cancelBtn.setBackground(ui.borderedRipple(ui.surface, 9));
            cancelBtn.setEnabled(!busyCancel);
            cancelBtn.setClickable(!busyCancel);
            cancelBtn.setFocusable(!busyCancel);
            cancelBtn.setAccessibilityDelegate(NativeUi.buttonAccessibility());
            cancelBtn.setOnClickListener(v -> {
                ui.tickHaptic(v);
                cancelStagedItem(item.id);
            });
            row.addView(cancelBtn, new LinearLayout.LayoutParams(-2, -2));
            container.addView(row, rLp);
        }
        stagedQueueBox.addView(container, wrap());
        stagedQueueBox.setVisibility(View.VISIBLE);
    }

    private void cancelStagedItem(String stageId) {
        if (!interactive || !current() || stageId == null || stageId.isEmpty() || !cancellingStageId.isEmpty()) return;
        cancellingStageId = stageId;
        stagedSignature = "";
        renderStagedQueue();
        JSONObject payload = new JSONObject();
        try {
            payload.put("task_id", taskId).put("request_id", stageId);
        } catch (Exception invalid) {
            cancellingStageId = "";
            renderStagedQueue();
            return;
        }
        request("POST", "/api/native/tasks/reply/cancel", payload, (value, failure) -> {
            cancellingStageId = "";
            if (failure != null) {
                host.notice(failure.getMessage());
                stagedSignature = "";
                renderStagedQueue();
                return;
            }
            host.notice("已撤回该条接力指令");
            replyRefreshAt = 0;
            fetchReply(true);
        });
    }
    private boolean unresolved() { return !requestId.isEmpty() && !commandState.equals("succeeded") && !commandState.equals("failed") && !commandState.equals("blocked"); }
    private boolean canRetryOriginal() { long age = System.currentTimeMillis() - submittedAt; return !submittedSelectionInvalid && commandState.equals("not_found") && !submittedText.isEmpty() && submittedAt > 0 && age >= 0 && age <= 24L * 60 * 60 * 1000; }
    private void consumeCommand(JSONObject value) {
        String state = value.optString("state"); if (state.isEmpty()) return;
        boolean changed = !commandState.equals(state); commandState = state;
        String id = value.optString("request_id", value.optString("id"));
        if (requestId.isEmpty() && id.matches("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")) requestId = id;
        boolean delivered = !NativeSessionControlPolicy.nullableText(value, "claimed_at").isEmpty()
                || "running".equals(state) || "succeeded".equals(state);
        String nextSettingsReceipt = buildSettingsReceipt(value.optJSONObject("applied"), value.optJSONObject("requested_selection"));
        if (!nextSettingsReceipt.isEmpty()) settingsReceiptText = nextSettingsReceipt;
        boolean receiptChanged = delivered != commandDelivered || !nextSettingsReceipt.isEmpty();
        commandDelivered = delivered;
        if ((changed || receiptChanged) && !requestId.isEmpty()) {
            preferences.edit().putString(preferencesKey + ":id", requestId)
                    .putString(preferencesKey + ":state", state)
                    .putBoolean(preferencesKey + ":delivered", commandDelivered)
                    .putString(preferencesKey + ":settings_receipt", settingsReceiptText).apply();
        }
        commandReason = NativeReplyPresentationPolicy.commandReason(commandReason, changed, value.optString("reason"));
        resultRefresh.reply(id.isEmpty() ? requestId : id, state,
                result == null ? "" : result.optString("result_id"), changed, SystemClock.elapsedRealtime());
        if ("succeeded".equals(state) && changed) {
            clearAttachments();
            if (replyInput.getText().toString().trim().equals(submittedText)) {
                main.removeCallbacks(saveDraft);
                loadingDraft = true;
                replyInput.setText("");
                loadingDraft = false;
                preferences.edit().remove(preferencesKey + ":draft").apply();
            }
            refreshSuggestions();
        }
    }
    private String buildSettingsReceipt(JSONObject applied, JSONObject requested) {
        JSONObject source = applied != null && !NativeSessionControlPolicy.nullableText(applied, "model").isEmpty()
                || applied != null && !NativeSessionControlPolicy.nullableText(applied, "effort").isEmpty()
                || applied != null && (!NativeSessionControlPolicy.nullableText(applied, "service_tier").isEmpty()
                    || !NativeSessionControlPolicy.nullableText(applied, "collaboration_mode").isEmpty())
                ? applied : null;
        boolean verified = source != null;
        if (source == null) {
            source = requested;
            if (source == null && !submittedSelectionInvalid && !submittedSelection.isEmpty()) {
                try { source = new JSONObject(submittedSelection); } catch (Exception ignored) { source = null; }
            }
        }
        if (source == null) return "";
        String modelId = NativeSessionControlPolicy.nullableText(source, "model");
        String effortId = NativeSessionControlPolicy.nullableText(source, "effort");
        boolean fast = "priority".equals(NativeSessionControlPolicy.nullableText(source, "service_tier"));
        boolean plan = "plan".equals(NativeSessionControlPolicy.nullableText(source, "collaboration_mode"));
        return NativeReplyPresentationPolicy.settingsReceipt(
                modelId.isEmpty() ? "" : NativeUsageFormat.modelName(modelId),
                effortId.isEmpty() ? "" : NativeSessionControlPolicy.effortLabel(effortId),
                fast, plan, verified);
    }
    private void updateSend() {
        if (!interactive) return;
        boolean pending = unresolved();
        boolean stagingMode = knownReply && !replyAvailable && canStage && !pending;
        controls.setReplyLocked(sendBusy || pending);
        controls.setLastAppliedSummary(settingsReceiptText.startsWith("本轮实际使用：") ? settingsReceiptText : "");
        boolean inputInteractive = !sendBusy && !pending && !imageBusy && (!knownReply || replyAvailable || canStage);
        replyInput.setEnabled(inputInteractive); replyInput.setAlpha(inputInteractive ? 1f : .72f);
        replyInput.setHint(stagingMode ? "运行中 · 提前排入下一条接力指令…" : "发消息继续此会话…");
        imageButton.setEnabled(inputInteractive); imageButton.setAlpha(inputInteractive ? 1f : .5f);
        micButton.setEnabled(inputInteractive); micButton.setAlpha(inputInteractive ? 1f : .5f);
        boolean retry = pending && canRetryOriginal();
        boolean selectionReady = controls.canSendReply();
        setText(modelCapsule, controls.compactCapsuleLabel());
        modelCapsule.setTextColor(selectionReady ? ui.text : ui.warning);
        modelCapsuleIcon.setInk(selectionReady ? ui.accent : ui.warning);

        String receiptTrail = requestId.isEmpty() && !sendBusy
                ? "" : NativeReplyPresentationPolicy.replyReceipt(sendBusy, commandState, commandDelivered);
        String baseStatus = NativeReplyPresentationPolicy.commandStatus(sendBusy, pending, commandState, retry, commandReason);
        String availability = NativeReplyPresentationPolicy.capabilityStatus(sendBusy, pending, knownReply, replyAvailable, selectionReady, capabilityReason);
        boolean hasContent = !replyInput.getText().toString().trim().isEmpty() || !attachments.isEmpty();
        boolean needsComposerAttention = sendBusy || pending || canStage || !stagedItems.isEmpty()
                || "failed".equals(commandState) || "blocked".equals(commandState) || hasContent;

        if (knownReply && !replyAvailable && !needsComposerAttention) {
            replyCard.setVisibility(View.GONE);
            setText(readonlyReplyText, availability.isEmpty() ? "当前会话暂不可在手机端继续对话" : availability);
            readonlyReplyBar.setVisibility(View.VISIBLE);
            return;
        }
        readonlyReplyBar.setVisibility(View.GONE);
        replyCard.setVisibility(View.VISIBLE);
        updateSuggestionVisibility();

        String badgeText;
        int badgeColor;
        boolean badgeBold = false;
        if (sendBusy) {
            badgeText = stagingMode ? "排入中…" : "发送中…"; badgeColor = ui.accent; badgeBold = true;
        } else if ("queued".equals(commandState) || "dispatching".equals(commandState)) {
            badgeText = commandDelivered ? "电脑已收" : "待接收"; badgeColor = ui.accent; badgeBold = true;
        } else if ("running".equals(commandState)) {
            badgeText = "执行中"; badgeColor = ui.liveCyan; badgeBold = true;
        } else if (stagingMode) {
            badgeText = !stagedItems.isEmpty() ? "可再接力 (" + stagedItems.size() + "/2)" : "运行中 · 可接力";
            badgeColor = ui.liveCyan;
            badgeBold = true;
        } else if (!stagedItems.isEmpty() && !replyAvailable) {
            badgeText = "接力队列已满 (2/2)";
            badgeColor = ui.accent;
            badgeBold = true;
        } else if ("succeeded".equals(commandState)) {
            badgeText = "已送达"; badgeColor = ui.okEmerald; badgeBold = true;
        } else if ("failed".equals(commandState)) {
            badgeText = "未完成"; badgeColor = ui.danger; badgeBold = true;
        } else if ("blocked".equals(commandState)) {
            badgeText = "待处理"; badgeColor = ui.warning; badgeBold = true;
        } else if (pending || "uncertain".equals(commandState) || "not_found".equals(commandState)) {
            badgeText = "待确认"; badgeColor = ui.warning; badgeBold = true;
        } else if (!knownReply) {
            badgeText = "连接中…"; badgeColor = ui.muted;
        } else if (!replyAvailable) {
            badgeText = "仅查看"; badgeColor = ui.muted;
        } else if (!selectionReady) {
            badgeText = "待设置"; badgeColor = ui.warning;
        } else {
            badgeText = "电脑在线"; badgeColor = ui.muted;
        }
        setText(replyShortBadge, badgeText);
        replyShortBadge.setTextColor(badgeColor);
        replyShortBadge.setTypeface(badgeBold ? ui.medium : ui.regular);
        replyShortBadge.setVisibility(badgeText.isEmpty() ? View.GONE : View.VISIBLE);

        String noticeText = "";
        int noticeColor = ui.muted;
        if ("failed".equals(commandState)) {
            noticeText = baseStatus;
            noticeColor = ui.danger;
        } else if ("blocked".equals(commandState) || "uncertain".equals(commandState) || "not_found".equals(commandState) || pending) {
            noticeText = !baseStatus.isEmpty() ? baseStatus : receiptTrail;
            noticeColor = ("queued".equals(commandState) || "dispatching".equals(commandState) || "running".equals(commandState)) ? ui.accent : ui.warning;
        } else if (sendBusy) {
            noticeText = stagingMode ? "正在排入接力队列…" : receiptTrail;
            noticeColor = ui.accent;
        } else if (!settingsReceiptText.isEmpty() && replyAvailable) {
            noticeText = settingsReceiptText;
            noticeColor = ui.accent;
        } else if (stagingMode && stagedItems.isEmpty()) {
            noticeText = "当前步骤正常完成后将自动接续执行；若中途出错会自动熔断暂停";
            noticeColor = ui.muted;
        } else if (knownReply && (!replyAvailable || !selectionReady) && !availability.isEmpty() && stagedItems.isEmpty()) {
            noticeText = availability;
            noticeColor = !selectionReady ? ui.warning : ui.muted;
        }
        setText(replyNoticeLine, noticeText);
        replyNoticeLine.setTextColor(noticeColor);
        replyNoticeLine.setVisibility(noticeText.isEmpty() ? View.GONE : View.VISIBLE);

        setText(sendButton, imageBusy ? "处理中" : pending ? (retry ? "重试" : "查询") : stagingMode ? "排入接力" : "发送");
        boolean enabled = !sendBusy && !imageBusy && (pending ? !replyBusy : selectionReady && knownReply && (replyAvailable || canStage) && hasContent);
        sendButton.setEnabled(enabled); sendButton.setAlpha(enabled ? 1f : .5f);
    }
    private void send() {
        if (!interactive) return;
        if (!current() || !host.visible() || sendBusy || imageBusy) return;
        boolean retry = unresolved() && canRetryOriginal();
        if (unresolved() && !retry) { fetchReply(true); updateSend(); return; }
        if (!retry && knownReply && !replyAvailable && canStage) {
            stageReply();
            return;
        }
        String draft = replyInput.getText().toString();
        String text = retry ? submittedText : draft.trim();
        if ((text.isEmpty() && (retry || attachments.isEmpty())) || !retry && (!knownReply || !replyAvailable)) return;
        JSONObject selected = null;
        if (!retry) {
            try { selected = controls.selectionForSend(); submittedSelection = selected == null ? "" : selected.toString(); submittedSelectionInvalid = false; }
            catch (IllegalStateException stale) { host.notice("模型选项已变化，请重新选择或继承电脑设置"); return; }
            requestId = UUID.randomUUID().toString(); submittedAt = System.currentTimeMillis();
            commandDelivered = false;
            settingsReceiptText = buildSettingsReceipt(null, selected);
        } submittedText = text; commandState = "";
        // Commit the id before transport. A lost response can be queried after recreation, never resent blindly.
        SharedPreferences.Editor record = preferences.edit().putString(preferencesKey + ":id", requestId)
            .putString(preferencesKey + ":text", text).putString(preferencesKey + ":draft", draft)
            .putString(preferencesKey + ":submitted_selection", submittedSelection)
            .putBoolean(preferencesKey + ":delivered", commandDelivered)
            .putString(preferencesKey + ":settings_receipt", settingsReceiptText)
            .putString(preferencesKey + ":state", "").putLong(preferencesKey + ":created_at", submittedAt);
        boolean consumeTurnOptions = !retry && controls.attachTurnOptionConsumption(record, selected);
        if (!record.commit()) { if (!retry) requestId = ""; else commandState = "not_found"; host.notice("无法保存发送记录，请稍后重试"); updateSend(); return; }
        if (consumeTurnOptions) controls.turnOptionsConsumed(selected);
        main.removeCallbacks(saveDraft);
        commandReason = "";
        resultRefresh.rememberReply(requestId, result == null ? "" : result.optString("result_id"));
        sendBusy = true; renderAttachments(); updateSend(); final String sendingId = requestId;
        JSONObject payload = new JSONObject();
        try {
            payload.put("task_id", taskId).put("text", text).put("request_id", sendingId);
            if (!submittedSelection.isEmpty()) payload.put("selection", new JSONObject(submittedSelection));
            if (!retry && !attachments.isEmpty()) payload.put("images", NativeImageAttachment.toJsonArray(attachments));
        } catch (Exception invalid) { sendBusy = false; submittedSelectionInvalid = true; commandState = "uncertain"; renderAttachments(); updateSend(); return; }
        request("POST", "/api/native/tasks/reply", payload, (value, failure) -> {
            sendBusy = false; if (!sendingId.equals(requestId)) return;
            if (failure == null) {
                clearAttachments();
                JSONObject command = value.optJSONObject("command"); consumeCommand(command == null ? value : command);
                if (commandState.isEmpty()) commandState = "uncertain";
            } else {
                commandState = "uncertain";
                renderAttachments();
            }
            replyRefreshAt = 0; updateSend(); fetchReply(true);
        });
    }
    private void stageReply() {
        String text = replyInput.getText().toString().trim();
        if (text.isEmpty() && attachments.isEmpty()) return;
        JSONObject selected;
        try {
            selected = controls.selectionForSend();
        } catch (IllegalStateException stale) {
            host.notice("模型选项已变化，请重新选择或继承电脑设置");
            return;
        }
        final String stageReqId = UUID.randomUUID().toString();
        JSONObject payload = new JSONObject();
        try {
            payload.put("task_id", taskId)
                    .put("text", text)
                    .put("request_id", stageReqId)
                    .put("queue_when_busy", true);
            if (selected != null) payload.put("selection", selected);
            if (!attachments.isEmpty()) payload.put("images", NativeImageAttachment.toJsonArray(attachments));
        } catch (Exception invalid) {
            host.notice("接力指令格式无效");
            return;
        }
        sendBusy = true;
        renderAttachments();
        updateSend();
        request("POST", "/api/native/tasks/reply", payload, (value, failure) -> {
            sendBusy = false;
            if (failure != null || value == null) {
                host.notice(failure != null ? failure.getMessage() : "排入接力队列失败，请稍后重试");
                renderAttachments();
                replyRefreshAt = 0;
                updateSend();
                fetchReply(true);
                return;
            }
            JSONObject command = value.optJSONObject("command");
            JSONObject effective = command == null ? value : command;
            String state = effective.optString("state", "");
            clearAttachments();
            main.removeCallbacks(saveDraft);
            loadingDraft = true;
            replyInput.setText("");
            loadingDraft = false;
            preferences.edit().remove(preferencesKey + ":draft").apply();
            if ("staged".equals(state)) {
                host.notice("已排入接力队列，当前步骤正常完成后自动执行");
            } else {
                requestId = stageReqId;
                submittedText = text;
                submittedAt = System.currentTimeMillis();
                consumeCommand(effective);
            }
            replyRefreshAt = 0;
            updateSend();
            fetchReply(true);
        });
    }
    private static String safeName(String value, String fallback) {
        String name = value == null ? "" : value.replaceAll("[\\\\/\\p{Cntrl}\\p{Cf}]", "_").replaceAll("^[. ]+|[. ]+$", "");
        return name.isEmpty() ? fallback : name.length() > 180 ? name.substring(0, 180) : name;
    }
    private static String safeMime(String value) { return value != null && value.matches("[a-zA-Z0-9.+-]+/[a-zA-Z0-9.+-]+") ? value : "application/octet-stream"; }
    private static String hash(String value) {
        try { StringBuilder out = new StringBuilder(); for (byte b : MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))) out.append(String.format(java.util.Locale.ROOT, "%02x", b & 255)); return out.toString(); }
        catch (Exception impossible) { throw new IllegalStateException(impossible); }
    }
    /** One bounded wait per snapshot change, explicit refresh, or completed reply. */
    static final class ResultRefresh {
        static final long INTERVAL_MS = 5000, WINDOW_MS = 120000;
        private long generation, deadline, retryAt;
        private boolean busy, pending, waitingForReply;
        boolean awaitingText;
        private String expectedMarker = "", expectedId = "", replyId = "", replyBaseline = "", replySnapshotBaseline = "", completedReplyId = "";
        void expect(String marker, String id, long now) {
            if (marker.equals(expectedMarker)) return;
            expectedMarker = marker; expectedId = id; restart(now);
        }
        void restart(long now) {
            generation++; pending = true; awaitingText = true;
            deadline = now + WINDOW_MS; // Keep request spacing and Retry-After across new observations.
        }
        void reset() {
            generation++; pending = false; awaitingText = false; waitingForReply = false;
            expectedMarker = ""; expectedId = ""; replyId = ""; replyBaseline = ""; replySnapshotBaseline = ""; completedReplyId = "";
            // Keep an outstanding request occupied until its callback releases it.
        }
        long startRequest(long now) {
            if (busy || !pending || now >= deadline || now < retryAt) return -1;
            busy = true; retryAt = now + INTERVAL_MS; return generation;
        }
        boolean finishRequest(long requestGeneration) { busy = false; return requestGeneration == generation; }
        void failed(long now, long retryAfterMs) { pending = true; retryAt = now + Math.max(INTERVAL_MS, retryAfterMs); }
        boolean expired(long now) { return pending && now >= deadline; }
        void received(String id, boolean available, boolean filesPending) {
            if (available && !id.isEmpty() && waitingForReply && !id.equals(replyBaseline) && !id.equals(replySnapshotBaseline)) waitingForReply = false;
            // The API can precede the snapshot. Display its response, but keep
            // checking until the snapshot's exact identity also agrees.
            awaitingText = !available || id.isEmpty() || !expectedId.isEmpty() && !expectedId.equals(id) || waitingForReply;
            pending = awaitingText || filesPending;
        }
        void rememberReply(String id, String displayedId) {
            if (id.isEmpty() || id.equals(replyId)) return;
            replyId = id; replyBaseline = displayedId; replySnapshotBaseline = expectedId;
        }
        void reply(String id, String state, String displayedId, boolean changed, long now) {
            if (id.isEmpty()) return;
            if (state.equals("queued") || state.equals("dispatching") || state.equals("running")) rememberReply(id, displayedId);
            if (!state.equals("succeeded") || !changed || id.equals(completedReplyId)) return;
            // A historical success without an observed pending reply only needs
            // the ordinary snapshot refresh, not a result newer than itself.
            completedReplyId = id; waitingForReply = id.equals(replyId); restart(now);
        }
    }
    private static final class Download {
        final String path, name, mime, sha256; final long size;
        Download(String path, String name, String mime, long size, String sha256) { this.path = path; this.name = name; this.mime = mime; this.size = size; this.sha256 = sha256; }
        Bundle save() { Bundle saved = new Bundle(); saved.putString("path", path); saved.putString("name", name); saved.putString("mime", mime); saved.putLong("size", size); saved.putString("sha256", sha256); return saved; }
        static Download restore(Bundle saved) {
            if (saved == null) return null; String path = saved.getString("path", ""), digest = saved.getString("sha256", ""); long size = saved.getLong("size", -1);
            if (!NativeApi.allowedDownload(path) || !digest.matches("[0-9a-f]{64}") || size < 0 || size > NativeApi.MAX_DOWNLOAD_BYTES) return null;
            return new Download(path, safeName(saved.getString("name"), "附件"), safeMime(saved.getString("mime")), size, digest);
        }
    }
}
