package com.agentmonitor.live;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/**
 * Mobile verification (allowlisted test runner) and safe local Git checkpoint / stash card
 * mounted on the task Changes tab. Never submits raw shell commands or local paths.
 */
public final class NativeWorkspaceActionsCard {
    public interface Host {
        boolean connected();
        boolean visible();
        void failure(NativeApi.Failure failure);
        void notice(String message);
        void prefillFixInChat(String prompt);
    }

    private static final ExecutorService SHARED_IO = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "am-workspace-actions");
        t.setDaemon(true);
        return t;
    });

    public final LinearLayout view;
    private final NativeUi ui;
    private final Activity activity;
    private final String taskId;
    private final String token;
    private final Host host;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = SHARED_IO;

    private final TextView badgeView;
    private final TextView statusBtn;
    private final TextView runTestsBtn;
    private final TextView checkpointBtn;
    private final TextView stashBtn;
    private final TextView summaryLine;
    private final LinearLayout outputContainer;
    private final TextView outputConsole;
    private final LinearLayout followUpRow;

    private LivePresentationSheet confirmSheet;
    private volatile boolean disposed;
    private boolean available;
    private boolean statusAvailable;
    private boolean known;
    private boolean requestBusy;
    private String unavailableReason = "";
    private String activeRequestId = "";
    private String latestAction = "";
    private String latestState = "";
    private boolean latestPassed;
    private String latestSummary = "";
    private String latestOutput = "";
    private long nextRefreshElapsed;

    public NativeWorkspaceActionsCard(NativeUi ui, String taskId, String token, Host host) {
        this.ui = ui;
        this.activity = ui.activity;
        this.taskId = taskId;
        this.token = token;
        this.host = host;

        view = ui.card();
        view.setBackground(ui.specularCard(ui.surface, 20, 0, false));
        view.setPadding(ui.dp(18), ui.dp(15), ui.dp(18), ui.dp(16));

        LinearLayout header = ui.row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = ui.heading("验证与 Git 检查点", 16);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));

        badgeView = ui.text("检查中…", 11.5f, true);
        badgeView.setSingleLine(true);
        badgeView.setTextColor(ui.muted);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(-2, -2);
        bLp.setMarginEnd(ui.dp(8));
        header.addView(badgeView, bLp);

        statusBtn = ui.text("状态", 12f, true);
        statusBtn.setSingleLine(true);
        statusBtn.setTextColor(ui.accent);
        statusBtn.setPadding(ui.dp(10), ui.dp(5), ui.dp(10), ui.dp(5));
        statusBtn.setBackground(ui.borderedRipple(ui.soft, 10));
        statusBtn.setClickable(true);
        statusBtn.setFocusable(true);
        statusBtn.setContentDescription("检查 Git 工作区状态与可用测试套件");
        statusBtn.setAccessibilityDelegate(NativeUi.buttonAccessibility());
        statusBtn.setOnClickListener(v -> {
            ui.tickHaptic(v);
            triggerAction("git_status", "");
        });
        header.addView(statusBtn, new LinearLayout.LayoutParams(-2, -2));
        view.addView(header, wrap());

        TextView subtitle = ui.text("受控白名单自动识别测试套件，支持防敏感文件误交的本地 Commit 快照与安全暂存回退", 12f, false);
        subtitle.setTextColor(ui.muted);
        subtitle.setLineSpacing(ui.dp(2f), 1.05f);
        LinearLayout.LayoutParams subLp = wrap();
        subLp.topMargin = ui.dp(5);
        view.addView(subtitle, subLp);

        LinearLayout actionRow = ui.row();
        actionRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams arLp = wrap();
        arLp.topMargin = ui.dp(12);

        runTestsBtn = buildActionPill("▶ 一键跑测", true, () -> triggerAction("run_tests", ""));
        checkpointBtn = buildActionPill("✓ 检查点", false, this::confirmCheckpoint);
        stashBtn = buildActionPill("↺ 暂存回退", false, this::confirmStash);

        LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(0, -2, 1.15f);
        LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(0, -2, 1f);
        p2.setMarginStart(ui.dp(7));
        LinearLayout.LayoutParams p3 = new LinearLayout.LayoutParams(0, -2, 1f);
        p3.setMarginStart(ui.dp(7));
        actionRow.addView(runTestsBtn, p1);
        actionRow.addView(checkpointBtn, p2);
        actionRow.addView(stashBtn, p3);
        view.addView(actionRow, arLp);

        summaryLine = ui.text("", 12.5f, false);
        summaryLine.setLineSpacing(ui.dp(2.5f), 1.05f);
        summaryLine.setVisibility(View.GONE);
        LinearLayout.LayoutParams sumLp = wrap();
        sumLp.topMargin = ui.dp(10);
        view.addView(summaryLine, sumLp);

        outputContainer = ui.column();
        outputContainer.setVisibility(View.GONE);
        LinearLayout.LayoutParams outWrapLp = wrap();
        outWrapLp.topMargin = ui.dp(8);

        HorizontalScrollView hScroll = new HorizontalScrollView(activity);
        hScroll.setHorizontalScrollBarEnabled(false);
        int consoleBg = ui.dark ? Color.parseColor("#141922") : Color.parseColor("#F3F6FA");
        hScroll.setBackground(ui.bordered(consoleBg, 12));
        hScroll.setPadding(ui.dp(11), ui.dp(9), ui.dp(11), ui.dp(9));

        outputConsole = ui.text("", 11.2f, false);
        outputConsole.setTypeface(Typeface.MONOSPACE, Typeface.NORMAL);
        outputConsole.setTextColor(ui.text);
        outputConsole.setTextIsSelectable(true);
        outputConsole.setLineSpacing(ui.dp(2f), 1.08f);
        outputConsole.setMaxLines(26);
        outputConsole.setEllipsize(TextUtils.TruncateAt.END);
        hScroll.addView(outputConsole, new LinearLayout.LayoutParams(-2, -2));
        outputContainer.addView(hScroll, wrap());

        followUpRow = ui.row();
        followUpRow.setGravity(Gravity.CENTER_VERTICAL);
        followUpRow.setVisibility(View.GONE);
        LinearLayout.LayoutParams fuLp = wrap();
        fuLp.topMargin = ui.dp(8);
        outputContainer.addView(followUpRow, fuLp);

        view.addView(outputContainer, outWrapLp);
        refreshUi();
        fetchState(true);
    }

    private TextView buildActionPill(String text, boolean primary, Runnable onTap) {
        TextView btn = ui.button(text, primary, onTap);
        btn.setMinHeight(ui.dp(38));
        btn.setTextSize(12.5f);
        btn.setSingleLine(true);
        btn.setEllipsize(TextUtils.TruncateAt.END);
        btn.setPadding(ui.dp(8), ui.dp(7), ui.dp(8), ui.dp(7));
        return btn;
    }

    public void updateTaskContext(JSONObject task, JSONObject device, boolean stale) {
        if (disposed) return;
        if (stale || device == null || !device.optBoolean("online")) {
            available = false;
            statusAvailable = false;
            unavailableReason = "所属电脑当前离线";
            refreshUi();
            return;
        }
        String status = task == null ? "" : task.optString("status", "");
        if ("running".equals(status) || "waiting".equals(status)) {
            available = false;
            unavailableReason = "代理正在执行中，待本轮停稳后可一键跑测或保存检查点";
            refreshUi();
        }
        tick();
    }

    public void tick() {
        if (disposed || !host.connected() || !host.visible()) return;
        if (SystemClock.elapsedRealtime() >= nextRefreshElapsed) {
            fetchState(false);
        }
    }

    public void refreshNow() {
        if (disposed || !host.connected()) return;
        nextRefreshElapsed = 0;
        fetchState(true);
    }

    private boolean isRunningAction() {
        return !activeRequestId.isEmpty()
                && ("queued".equals(latestState) || "dispatching".equals(latestState) || "running".equals(latestState));
    }

    private void fetchState(boolean force) {
        if (disposed || !host.connected() || requestBusy) return;
        if (!force && SystemClock.elapsedRealtime() < nextRefreshElapsed) return;
        requestBusy = true;
        boolean pollingActive = isRunningAction();
        nextRefreshElapsed = SystemClock.elapsedRealtime() + (pollingActive ? 1200 : 12000);
        final String req = pollingActive ? activeRequestId : "";
        final String path = req.isEmpty()
                ? NativeApi.taskPath("actions", taskId)
                : NativeApi.taskPath("actions", taskId, "request_id", req);
        if (path.isEmpty()) {
            requestBusy = false;
            return;
        }
        io.execute(() -> {
            JSONObject resp = null;
            NativeApi.Failure err = null;
            try {
                resp = NativeApi.call("GET", path, null, token);
            } catch (NativeApi.Failure failure) {
                err = failure;
            }
            final JSONObject body = resp;
            final NativeApi.Failure failure = err;
            main.post(() -> {
                requestBusy = false;
                if (disposed || !host.connected()) return;
                if (failure != null) {
                    if (failure.status == 401 || failure.status == 403) {
                        host.failure(failure);
                        return;
                    }
                    nextRefreshElapsed = SystemClock.elapsedRealtime() + 6000;
                    refreshUi();
                    return;
                }
                if (body == null) return;
                known = true;
                if (body.has("available")) {
                    available = body.optBoolean("available", false);
                    statusAvailable = body.optBoolean("status_available", available);
                    unavailableReason = body.optString("reason", "");
                    JSONObject latest = body.optJSONObject("latest");
                    if (latest != null) applyActionPayload(latest);
                } else if (body.optBoolean("found", false)) {
                    applyActionPayload(body);
                    if (!isRunningAction()) {
                        nextRefreshElapsed = 0;
                        fetchState(true);
                        return;
                    }
                }
                refreshUi();
                if (isRunningAction()) {
                    main.postDelayed(() -> fetchState(true), 950);
                }
            });
        });
    }

    private void applyActionPayload(JSONObject item) {
        activeRequestId = item.optString("id", activeRequestId);
        latestAction = item.optString("action", "");
        latestState = item.optString("state", "");
        latestPassed = item.optBoolean("passed", false);
        latestSummary = item.optString("summary", "");
        latestOutput = item.optString("output", "");
    }

    private void triggerAction(String action, String label) {
        if (disposed || !host.connected() || requestBusy || isRunningAction()) return;
        boolean mutating = !"git_status".equals(action);
        if (known && (mutating ? !available : !statusAvailable)) {
            if (!unavailableReason.isEmpty()) host.notice(unavailableReason);
            return;
        }
        final String reqId = UUID.randomUUID().toString();
        activeRequestId = reqId;
        latestAction = action;
        latestState = "running";
        latestPassed = false;
        latestSummary = "git_status".equals(action) ? "正在读取工作区 Git 状态…"
                : "run_tests".equals(action) ? "正在电脑端运行项目测试套件…"
                : "git_checkpoint".equals(action) ? "正在生成本地安全 Git 检查点…"
                : "正在安全暂存未提交修改…";
        latestOutput = "";
        requestBusy = true;
        refreshUi();

        io.execute(() -> {
            JSONObject resp = null;
            NativeApi.Failure err = null;
            try {
                JSONObject payload = new JSONObject();
                payload.put("task_id", taskId);
                payload.put("request_id", reqId);
                payload.put("action", action);
                if (label != null && !label.trim().isEmpty()) payload.put("label", label.trim());
                resp = NativeApi.call("POST", "/api/native/tasks/actions", payload, token);
            } catch (NativeApi.Failure failure) {
                err = failure;
            } catch (Exception invalid) {
                err = new NativeApi.Failure(0, "请求参数无效");
            }
            final JSONObject body = resp;
            final NativeApi.Failure failure = err;
            main.post(() -> {
                requestBusy = false;
                if (disposed || !host.connected()) return;
                if (failure != null || body == null) {
                    if (failure != null && (failure.status == 401 || failure.status == 403)) {
                        host.failure(failure);
                        return;
                    }
                    latestState = "blocked";
                    latestSummary = failure != null ? failure.getMessage() : "操作未能启动，请稍后重试";
                    refreshUi();
                    return;
                }
                applyActionPayload(body);
                refreshUi();
                if (isRunningAction()) {
                    nextRefreshElapsed = 0;
                    main.postDelayed(() -> fetchState(true), 800);
                }
            });
        });
    }

    private void confirmCheckpoint() {
        if (disposed || !host.connected() || isRunningAction()) return;
        if (known && !available) {
            host.notice(unavailableReason.isEmpty() ? "当前暂不可生成 Git 检查点" : unavailableReason);
            return;
        }
        dismissConfirmSheet();
        LivePresentationSheet sheet = new LivePresentationSheet(activity, "保存本地 Git 检查点", "关闭检查点确认");
        confirmSheet = sheet;
        LinearLayout body = ui.column();
        TextView note = ui.text("将在电脑本地仓库创建一次 Git Commit 快照（不会自动 git push 推送远端，且自动跳过 .env / 密钥等敏感文件）。", 13f, false);
        note.setTextColor(ui.muted);
        note.setLineSpacing(ui.dp(2f), 1.06f);
        body.addView(note, wrap());
        body.addView(ui.space(12));

        final EditText input = new EditText(activity);
        input.setHint("可选备注（默认：手机端安全检查点）");
        input.setHintTextColor(ui.muted);
        input.setTextColor(ui.text);
        input.setTextSize(14.5f);
        input.setTypeface(ui.regular);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(60)});
        input.setPadding(ui.dp(13), ui.dp(10), ui.dp(13), ui.dp(10));
        input.setBackground(ui.bordered(ui.surface, 14));
        body.addView(input, wrap());
        body.addView(ui.space(14));

        TextView confirmBtn = ui.button("立即创建本地检查点", true, () -> {
            String lbl = input.getText() == null ? "" : input.getText().toString().trim();
            dismissConfirmSheet();
            triggerAction("git_checkpoint", lbl);
        });
        body.addView(confirmBtn, wrap());
        sheet.body(body);
        sheet.setOnDismissListener(ignored -> { if (confirmSheet == sheet) confirmSheet = null; });
        sheet.show();
    }

    private void confirmStash() {
        if (disposed || !host.connected() || isRunningAction()) return;
        if (known && !available) {
            host.notice(unavailableReason.isEmpty() ? "当前暂不可执行暂存回退" : unavailableReason);
            return;
        }
        dismissConfirmSheet();
        LivePresentationSheet sheet = new LivePresentationSheet(activity, "安全暂存回退 (git stash)", "关闭回退确认");
        confirmSheet = sheet;
        sheet.note("将当前未提交变更完整收起至本地 Git Stash 栈，工作区恢复至最近一次提交状态；代码不会丢失，随时可在电脑端通过 git stash pop 取回。");
        sheet.action("确认收起未提交变更", () -> triggerAction("git_stash", "手机端安全暂存回退"));
        sheet.setOnDismissListener(ignored -> { if (confirmSheet == sheet) confirmSheet = null; });
        sheet.show();
    }

    private void refreshUi() {
        boolean running = requestBusy || isRunningAction();
        boolean canMutate = !running && (!known || available);
        boolean canStatus = !running && (!known || statusAvailable);

        runTestsBtn.setEnabled(canMutate);
        runTestsBtn.setAlpha(canMutate ? 1f : 0.5f);
        checkpointBtn.setEnabled(canMutate);
        checkpointBtn.setAlpha(canMutate ? 1f : 0.5f);
        stashBtn.setEnabled(canMutate);
        stashBtn.setAlpha(canMutate ? 1f : 0.5f);
        statusBtn.setEnabled(canStatus);
        statusBtn.setAlpha(canStatus ? 1f : 0.5f);

        String badge;
        int badgeColor;
        if (running) {
            badge = "执行中…";
            badgeColor = ui.liveCyan;
        } else if ("succeeded".equals(latestState)) {
            badge = "run_tests".equals(latestAction) ? "测试通过 ✓"
                    : "git_checkpoint".equals(latestAction) ? "已存检查点 ✓"
                    : "git_stash".equals(latestAction) ? "已安全暂存" : "状态已就绪";
            badgeColor = ui.okEmerald;
        } else if ("failed".equals(latestState)) {
            badge = "run_tests".equals(latestAction) ? "测试未通过" : "操作未通过";
            badgeColor = ui.errCoral;
        } else if ("blocked".equals(latestState) || "uncertain".equals(latestState)) {
            badge = "需留意";
            badgeColor = ui.gateAmber;
        } else if (known && !available) {
            badge = "等待空闲";
            badgeColor = ui.muted;
        } else {
            badge = "就绪";
            badgeColor = ui.muted;
        }
        badgeView.setText(badge);
        badgeView.setTextColor(badgeColor);

        String displaySummary = !latestSummary.isEmpty()
                ? latestSummary
                : (known && !available ? unavailableReason : "");
        if (!displaySummary.isEmpty()) {
            summaryLine.setText(displaySummary);
            int sumColor = "failed".equals(latestState) ? ui.errCoral
                    : ("blocked".equals(latestState) || "uncertain".equals(latestState)) ? ui.gateAmber
                    : "succeeded".equals(latestState) ? ui.text : ui.muted;
            summaryLine.setTextColor(sumColor);
            summaryLine.setVisibility(View.VISIBLE);
        } else {
            summaryLine.setVisibility(View.GONE);
        }

        if (!latestOutput.isEmpty()) {
            outputConsole.setText(latestOutput);
            outputContainer.setVisibility(View.VISIBLE);
        } else {
            outputContainer.setVisibility(View.GONE);
        }

        followUpRow.removeAllViews();
        if (!running && "run_tests".equals(latestAction) && "failed".equals(latestState)) {
            TextView fixBtn = ui.text("填入会话让代理修复 →", 12f, true);
            fixBtn.setTextColor(ui.accent);
            fixBtn.setPadding(ui.dp(11), ui.dp(6), ui.dp(11), ui.dp(6));
            fixBtn.setBackground(ui.borderedRipple(ui.soft, 11));
            fixBtn.setClickable(true);
            fixBtn.setFocusable(true);
            fixBtn.setAccessibilityDelegate(NativeUi.buttonAccessibility());
            fixBtn.setOnClickListener(v -> {
                ui.tickHaptic(v);
                String excerpt = latestOutput.length() > 1600
                        ? latestOutput.substring(latestOutput.length() - 1600)
                        : latestOutput;
                String fixPrompt = "刚才在手机端触发项目测试未通过（" + latestSummary + "），请排查原因并修复：\n\n"
                        + (excerpt.isEmpty() ? "" : "```\n" + excerpt + "\n```");
                host.prefillFixInChat(fixPrompt.trim());
            });
            followUpRow.addView(fixBtn, new LinearLayout.LayoutParams(-2, -2));
            followUpRow.setVisibility(View.VISIBLE);
        } else if (!running && "run_tests".equals(latestAction) && "succeeded".equals(latestState) && latestPassed && canMutate) {
            TextView saveBtn = ui.text("测试已过 · 保存为本地检查点 ✓", 12f, true);
            saveBtn.setTextColor(ui.okEmerald);
            saveBtn.setPadding(ui.dp(11), ui.dp(6), ui.dp(11), ui.dp(6));
            saveBtn.setBackground(ui.borderedRipple(ui.soft, 11));
            saveBtn.setClickable(true);
            saveBtn.setFocusable(true);
            saveBtn.setAccessibilityDelegate(NativeUi.buttonAccessibility());
            saveBtn.setOnClickListener(v -> {
                ui.tickHaptic(v);
                confirmCheckpoint();
            });
            followUpRow.addView(saveBtn, new LinearLayout.LayoutParams(-2, -2));
            followUpRow.setVisibility(View.VISIBLE);
        } else {
            followUpRow.setVisibility(View.GONE);
        }
    }

    private void dismissConfirmSheet() {
        if (confirmSheet != null) {
            LivePresentationSheet s = confirmSheet;
            confirmSheet = null;
            s.dismiss();
        }
    }

    public void dispose() {
        if (disposed) return;
        disposed = true;
        dismissConfirmSheet();
        main.removeCallbacksAndMessages(null);
    }

    private static LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(-1, -2);
    }
}
