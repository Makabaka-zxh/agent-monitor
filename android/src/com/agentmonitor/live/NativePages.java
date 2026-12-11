package com.agentmonitor.live;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** Native presentation only. Account state, networking, filtering and navigation belong to the Activity. */
public final class NativePages {
    private NativePages() { }
    public interface OnChoice { void choose(String key); }
    public interface TaskCallbacks { void open(JSONObject task); void archive(JSONObject task); }
    public interface ProjectCallbacks {
        void openTask(JSONObject task);
        void startInProject(String deviceId, String projectId);
        void openDevPreview(NativeDevPreviewPolicy.PreviewItem item);
    }
    public interface OnDevice { void open(JSONObject device); }

    /** Changing rows or counts never changes the selected filter. */
    public static final class Segments {
        private final NativeUi ui;
        private final LinearLayout root;
        private final String[] keys, labels;
        private final TextView[] buttons;
        private final boolean primary;
        private String selected = "";
        private int[] counts;
        public Segments(NativeUi ui, String[] keys, String[] labels, OnChoice onChoice) {
            this(ui, keys, labels, true, onChoice);
        }
        public Segments(NativeUi ui, String[] keys, String[] labels, boolean primary, OnChoice onChoice) {
            if (keys.length == 0 || keys.length != labels.length) throw new IllegalArgumentException("Segment keys and labels must match");
            this.ui = ui; this.keys = keys.clone();
            this.labels = new String[labels.length];
            for (int li = 0; li < labels.length; li++) this.labels[li] = MonitorI18n.tr(labels[li]);
            this.primary = primary;
            root = new SegmentRow();
            buttons = new TextView[keys.length];
            for (int i = 0; i < keys.length; i++) {
                final String key = keys[i];
                TextView button = new SegmentButton(); button.setText(labels[i]); button.setGravity(Gravity.CENTER);
                button.setTextSize(primary ? 15 : 14); button.setTypeface(ui.regular);
                button.setIncludeFontPadding(false); button.setLineSpacing(ui.dp(3), 1f);
                button.setMinHeight(ui.dp(48)); button.setPadding(ui.dp(4), ui.dp(10), ui.dp(4), ui.dp(10));
                button.setMaxLines(1); button.setHorizontallyScrolling(false); button.setEllipsize(TextUtils.TruncateAt.END);
                button.setAutoSizeTextTypeUniformWithConfiguration(12, primary ? 15 : 14, 1, TypedValue.COMPLEX_UNIT_SP);
                button.setContentDescription(labels[i]); button.setFocusable(true); button.setClickable(true);
                button.setBackground(ui.ripple(Color.TRANSPARENT, 10));
                ui.pressFeedback(button, .985f);
                button.setOnClickListener(v -> { if (!key.equals(selected)) { select(key); if (onChoice != null) onChoice.choose(key); } });
                button.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                    @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                        super.onInitializeAccessibilityNodeInfo(host, info); info.setClassName("android.widget.RadioButton");
                        info.setCheckable(true); info.setChecked(host.isSelected());
                    }
                });
                buttons[i] = button; root.addView(button, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            }
            select(keys[0]);
        }
        public LinearLayout view() { return root; }
        public String selected() { return selected; }
        public void select(String key) {
            boolean found = false; for (String candidate : keys) if (candidate.equals(key)) found = true;
            if (!found || selected.equals(key)) return;
            selected = key;
            for (int i = 0; i < keys.length; i++) {
                boolean active = keys[i].equals(key); TextView button = buttons[i];
                button.setSelected(active); button.setTextColor(active ? ui.text : ui.muted);
                button.setTypeface(active ? ui.medium : ui.regular);
                button.invalidate();
            }
        }
        public void counts(int[] values) {
            if (java.util.Arrays.equals(counts, values)) return;
            counts = values == null ? null : values.clone();
            for (int i = 0; i < buttons.length; i++) {
                String label = labels[i] + (counts != null && counts.length > i ? " " + counts[i] : "");
                setText(buttons[i], label); buttons[i].setContentDescription(label);
            }
        }

        /** The visual mark stays compact; the entire segment remains a 48 dp target. */
        private final class SegmentButton extends TextView {
            private final Paint mark = new Paint(Paint.ANTI_ALIAS_FLAG);
            SegmentButton() { super(ui.activity); }
            @Override protected void onDraw(Canvas canvas) {
                if (isSelected()) {
                    if (primary) {
                        mark.setColor(ui.text);
                        float half = ui.dp(12), bottom = getHeight() - ui.dp(1);
                        canvas.drawRoundRect(getWidth() / 2f - half, bottom - ui.dp(2), getWidth() / 2f + half, bottom, ui.dp(1), ui.dp(1), mark);
                    } else {
                        mark.setColor(ui.soft);
                        float width = Math.min(getWidth() - ui.dp(8), getPaint().measureText(getText().toString()) + ui.dp(20));
                        float height = Math.min(getHeight() - ui.dp(12), getLineHeight() * getLineCount() + ui.dp(12));
                        canvas.drawRoundRect((getWidth() - width) / 2f, (getHeight() - height) / 2f,
                                (getWidth() + width) / 2f, (getHeight() + height) / 2f, ui.dp(8), ui.dp(8), mark);
                    }
                }
                super.onDraw(canvas);
            }
        }

        /** Size the whole group together so a bold selection cannot change one segment's height. */
        private final class SegmentRow extends LinearLayout {
            private final Paint sizing = new Paint(Paint.ANTI_ALIAS_FLAG);
            SegmentRow() { super(ui.activity); setOrientation(HORIZONTAL); setGravity(Gravity.CENTER_VERTICAL); }
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int width = View.MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
                if (buttons != null && width > 0 && View.MeasureSpec.getMode(widthSpec) != View.MeasureSpec.UNSPECIFIED) {
                    sizing.setTypeface(ui.medium);
                    sizing.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12, getResources().getDisplayMetrics()));
                    int slot = width / buttons.length;
                    int lines = 1;
                    for (TextView button : buttons) {
                        if (sizing.measureText(button.getText().toString()) > slot - button.getPaddingLeft() - button.getPaddingRight()) { lines = 2; break; }
                    }
                    // SP honors the user's font scale. At large sizes, let every segment grow together.
                    sizing.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, primary ? 15 : 14, getResources().getDisplayMetrics()));
                    int height = Math.max(ui.dp(48), (int) Math.ceil(sizing.getFontSpacing() * lines)
                            + ui.dp(20) + (lines - 1) * ui.dp(3));
                    for (TextView button : buttons) {
                        if (button.getMaxLines() != lines) button.setMaxLines(lines);
                        button.getLayoutParams().height = height;
                    }
                }
                super.onMeasure(widthSpec, heightSpec);
            }
        }
    }

    public static ListView list(NativeUi ui, BaseAdapter adapter) {
        ListView result = new ListView(ui.activity); result.setDivider(null); result.setDividerHeight(0);
        result.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)); result.setVerticalScrollBarEnabled(false);
        result.setClipToPadding(false); result.setPadding(ui.dp(16), 0, ui.dp(16), ui.dp(18));
        result.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS); result.setAdapter(adapter);
        return result;
    }

    public static final class TaskAdapter extends BaseAdapter {
        private final NativeUi ui;
        private final TaskCallbacks callbacks;
        private final List<JSONObject> rows = new ArrayList<>();
        private final Map<String, JSONObject> devices = new HashMap<>();
        private final Map<String, JSONObject> latestTasks = new HashMap<>();
        private boolean stale;
        private String signature = "";
        public TaskAdapter(NativeUi ui, TaskCallbacks callbacks) { this.ui = ui; this.callbacks = callbacks; }
        public void update(JSONArray tasks, JSONArray computers, boolean stale) {
            String next = NativeListPresentation.tasksKey(tasks, computers, stale, System.currentTimeMillis() / 60000);
            boolean changed = !next.equals(signature); signature = next; this.stale = stale;
            rows.clear(); devices.clear(); latestTasks.clear();
            if (tasks != null) for (int i = 0; i < tasks.length(); i++) { JSONObject item = tasks.optJSONObject(i); if (item != null) { rows.add(item); latestTasks.put(item.optString("id"), item); } }
            if (computers != null) for (int i = 0; i < computers.length(); i++) { JSONObject item = computers.optJSONObject(i); if (item != null && !devices.containsKey(item.optString("id"))) devices.put(item.optString("id"), item); }
            if (changed) notifyDataSetChanged();
        }
        @Override public int getCount() { return rows.size(); }
        @Override public JSONObject getItem(int position) { return rows.get(position); }
        @Override public long getItemId(int position) { return stableId(getItem(position).optString("id")); }
        @Override public boolean hasStableIds() { return true; }
        @Override public View getView(int position, View recycled, ViewGroup parent) {
            TaskHolder holder;
            if (recycled == null || !(recycled.getTag() instanceof TaskHolder)) { holder = new TaskHolder(); recycled = holder.outer; recycled.setTag(holder); }
            else holder = (TaskHolder) recycled.getTag();
            holder.bind(getItem(position)); return recycled;
        }
        private final class TaskHolder {
            final LinearLayout outer = ui.column(), card = ui.column();
            final LinearLayout toolBadge = ui.taskIdentity("", "");
            final TextView title = ui.text("", 16f, false), status = ui.text("", 12f, false), continuation = ui.text("", 12f, false);
            final TextView updated = ui.tabular("", 12f, false);
            String styleKey = "";
            JSONObject current;
            TaskHolder() {
                outer.setPadding(0, 0, 0, ui.dp(10));
                outer.addView(card, matchWrap());
                card.setPaddingRelative(ui.dp(20), ui.dp(16), ui.dp(18), ui.dp(16));
                card.setMinimumHeight(ui.dp(56));
                card.setFocusable(true); card.setClickable(true);
                ui.pressFeedback(card, .988f);
                card.setOnClickListener(v -> {
                    ui.tickHaptic(v);
                    JSONObject latest = latest();
                    if (latest != null && callbacks != null) callbacks.open(latest);
                });
                card.setAccessibilityDelegate(NativeUi.buttonAccessibility());

                LinearLayout topRow = ui.row();
                topRow.setGravity(Gravity.CENTER_VERTICAL);
                topRow.addView(toolBadge, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                updated.setTypeface(ui.regular);
                updated.setTextColor(ui.muted);
                updated.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
                updated.setMaxLines(1);
                updated.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams updatedParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                updatedParams.setMarginStart(ui.dp(10));
                topRow.addView(updated, updatedParams);
                card.addView(topRow, matchWrap());

                card.addView(ui.space(7));
                title.setTypeface(ui.medium);
                title.setMaxLines(2); title.setEllipsize(TextUtils.TruncateAt.END); title.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
                title.setLineSpacing(ui.dp(4f), 1.06f);
                card.addView(title, matchWrap());
                card.addView(ui.space(10));

                LinearLayout bottom = ui.row();
                bottom.setGravity(Gravity.CENTER_VERTICAL);
                status.setMaxLines(1);
                ui.applyControlSpacing(status);
                bottom.addView(status, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

                View spacer = new View(ui.activity);
                bottom.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1));

                continuation.setMaxLines(1);
                continuation.setEllipsize(TextUtils.TruncateAt.END);
                ui.applyControlSpacing(continuation);
                LinearLayout.LayoutParams contParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                contParams.setMarginStart(ui.dp(8));
                bottom.addView(continuation, contParams);

                card.addView(bottom, matchWrap());
                for (View info : new View[]{toolBadge, title, status, continuation, updated}) {
                    info.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                }
            }
            JSONObject latest() { return current == null ? null : latestTasks.get(current.optString("id")); }
            void bind(JSONObject task) {
                current = task; JSONObject computer = devices.get(task.optString("device_id"));
                String tool = task.optString("tool");
                String titleValue = value(task, "title", MonitorI18n.tr("未命名任务")), deviceName = value(computer, "name", MonitorI18n.tr("未知电脑"));
                String shortProj = shortProjectName(value(task, "project", ""));
                String state = status(task, computer, stale); setRawText(title, titleValue);
                ui.bindTaskIdentity(toolBadge, tool, deviceName, shortProj);
                bindStatus(ui, status, state, task);
                String contMode = NativeListPresentation.continuationState(task, computer, stale);
                bindInlineContinuation(ui, continuation, contMode);

                String nextStyle = ui.dark ? "1" : "0";
                if (!nextStyle.equals(styleKey)) {
                    styleKey = nextStyle;
                    card.setBackground(ui.specularCardRipple(ui.surface, NativeUi.CARD_RADIUS, 0, false));
                }

                String rel = relative(task.optString("updated_at"));
                setText(updated, "尚未更新".equals(rel) ? "" : rel);
                String contDesc = continuation.getVisibility() == View.VISIBLE ? "，" + continuation.getText() : "";
                card.setContentDescription(titleValue + "，" + toolName(tool) + "，" + deviceName + "，" + status.getText() + contDesc);
            }
        }
    }

    public static final class ProjectGroupAdapter extends BaseAdapter {
        private final NativeUi ui;
        private final ProjectCallbacks callbacks;
        private final List<NativeProjectGroupModel.ProjectGroup> groups = new ArrayList<>();
        private final Map<String, JSONObject> devices = new HashMap<>();
        private final java.util.Set<String> collapsedKeys = new java.util.HashSet<>();
        private boolean stale;
        private String signature = "";

        public ProjectGroupAdapter(NativeUi ui, ProjectCallbacks callbacks) {
            this.ui = ui;
            this.callbacks = callbacks;
        }

        public void update(JSONArray selectedTasks, JSONArray computers, boolean stale) {
            String next = "proj|" + NativeListPresentation.tasksKey(selectedTasks, computers, stale, System.currentTimeMillis() / 60000);
            boolean changed = !next.equals(signature);
            signature = next;
            this.stale = stale;
            groups.clear();
            devices.clear();
            if (computers != null) {
                for (int i = 0; i < computers.length(); i++) {
                    JSONObject item = computers.optJSONObject(i);
                    if (item != null && !devices.containsKey(item.optString("id"))) {
                        devices.put(item.optString("id"), item);
                    }
                }
            }
            groups.addAll(NativeProjectGroupModel.group(selectedTasks, computers, stale));
            if (changed) notifyDataSetChanged();
        }

        @Override public int getCount() { return groups.size(); }
        @Override public NativeProjectGroupModel.ProjectGroup getItem(int position) { return groups.get(position); }
        @Override public long getItemId(int position) { return stableId(getItem(position).key); }
        @Override public boolean hasStableIds() { return true; }

        @Override
        public View getView(int position, View recycled, ViewGroup parent) {
            NativeProjectGroupModel.ProjectGroup group = getItem(position);
            LinearLayout outer = ui.column();
            outer.setPadding(0, 0, 0, ui.dp(12));

            LinearLayout card = ui.column();
            card.setBackground(ui.specularCard(ui.surface, NativeUi.CARD_RADIUS, 0, false));
            card.setClipToOutline(true);
            outer.addView(card, matchWrap());

            boolean collapsed = collapsedKeys.contains(group.key);

            LinearLayout headerBox = ui.column();
            headerBox.setPaddingRelative(ui.dp(18), ui.dp(15), ui.dp(16), ui.dp(13));
            headerBox.setBackground(ui.ripple(Color.TRANSPARENT, NativeUi.CARD_RADIUS));
            headerBox.setClickable(true);
            headerBox.setFocusable(true);
            headerBox.setAccessibilityDelegate(NativeUi.buttonAccessibility());
            headerBox.setOnClickListener(v -> {
                ui.tickHaptic(v);
                if (collapsedKeys.contains(group.key)) collapsedKeys.remove(group.key);
                else collapsedKeys.add(group.key);
                notifyDataSetChanged();
            });

            LinearLayout topRow = ui.row();
            topRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView projTitle = ui.heading(group.projectName, 17);
            projTitle.setSingleLine(true);
            projTitle.setEllipsize(TextUtils.TruncateAt.END);
            topRow.addView(projTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

            for (int i = 0; i < group.tools.size(); i++) {
                View brandView = ui.brand(group.tools.get(i), 16);
                LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(ui.dp(16), ui.dp(16));
                bLp.setMarginStart(ui.dp(6));
                topRow.addView(brandView, bLp);
            }

            if (group.deviceOnline && !group.projectId.isEmpty() && callbacks != null) {
                TextView newBtn = ui.text("+ 新建", 11.5f, true);
                newBtn.setSingleLine(true);
                newBtn.setTextColor(ui.accent);
                newBtn.setPadding(ui.dp(9), ui.dp(4), ui.dp(9), ui.dp(4));
                newBtn.setBackground(ui.borderedRipple(ui.soft, 10));
                newBtn.setClickable(true);
                newBtn.setFocusable(true);
                newBtn.setAccessibilityDelegate(NativeUi.buttonAccessibility());
                newBtn.setOnClickListener(v -> {
                    ui.tickHaptic(v);
                    callbacks.startInProject(group.deviceId, group.projectId);
                });
                LinearLayout.LayoutParams nbLp = new LinearLayout.LayoutParams(-2, -2);
                nbLp.setMarginStart(ui.dp(8));
                topRow.addView(newBtn, nbLp);
            }

            NativeUi.Icon chevron = (NativeUi.Icon) ui.icon(collapsed ? "chevron-down" : "chevron-up", 17);
            chevron.setInk(ui.muted);
            LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(ui.dp(18), ui.dp(18));
            chLp.setMarginStart(ui.dp(8));
            topRow.addView(chevron, chLp);
            headerBox.addView(topRow, matchWrap());

            LinearLayout metaRow = ui.row();
            metaRow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams mrLp = matchWrap();
            mrLp.topMargin = ui.dp(8);

            TextView devText = ui.text(group.deviceName + (group.deviceOnline ? " · 在线" : " · 离线"), 12f, false);
            devText.setTextColor(ui.muted);
            devText.setSingleLine(true);
            devText.setEllipsize(TextUtils.TruncateAt.END);
            metaRow.addView(devText, new LinearLayout.LayoutParams(0, -2, 1));

            if (group.waitingCount > 0) {
                addSummaryBadge(metaRow, "待批准 " + group.waitingCount, ui.gateAmber, true);
            }
            if (group.runningCount > 0) {
                addSummaryBadge(metaRow, "运行中 " + group.runningCount, ui.liveCyan, true);
            }
            if (group.errorCount > 0) {
                addSummaryBadge(metaRow, "异常 " + group.errorCount, ui.errCoral, true);
            }
            addSummaryBadge(metaRow, group.totalCount + " 会话", ui.muted, false);
            headerBox.addView(metaRow, mrLp);

            if (!group.devPreviews.isEmpty() && callbacks != null) {
                LinearLayout portRow = ui.row();
                portRow.setGravity(Gravity.CENTER_VERTICAL);
                LinearLayout.LayoutParams prLp = matchWrap();
                prLp.topMargin = ui.dp(8);
                int maxPorts = Math.min(group.devPreviews.size(), 2);
                for (int i = 0; i < maxPorts; i++) {
                    final NativeDevPreviewPolicy.PreviewItem pItem = group.devPreviews.get(i);
                    LinearLayout portPill = ui.row();
                    portPill.setGravity(Gravity.CENTER_VERTICAL);
                    portPill.setBackground(ui.borderedRipple(ui.soft, 10));
                    portPill.setPaddingRelative(ui.dp(8), ui.dp(4), ui.dp(9), ui.dp(4));
                    NativeUi.Icon globe = (NativeUi.Icon) ui.icon("globe", 13);
                    globe.setInk(pItem.loopbackOnly() ? ui.warning : ui.accent);
                    portPill.addView(globe, new LinearLayout.LayoutParams(ui.dp(13), ui.dp(13)));
                    String pLabel = "预览 " + pItem.badge + (pItem.loopbackOnly() ? " (仅本机)" : "");
                    TextView pTxt = ui.text(pLabel, 11.2f, true);
                    pTxt.setSingleLine(true);
                    pTxt.setTextColor(pItem.loopbackOnly() ? ui.warning : ui.accent);
                    LinearLayout.LayoutParams ptLp = new LinearLayout.LayoutParams(-2, -2);
                    ptLp.setMarginStart(ui.dp(4));
                    portPill.addView(pTxt, ptLp);
                    portPill.setClickable(true);
                    portPill.setFocusable(true);
                    portPill.setAccessibilityDelegate(NativeUi.buttonAccessibility());
                    portPill.setOnClickListener(v -> {
                        ui.tickHaptic(v);
                        callbacks.openDevPreview(pItem);
                    });
                    LinearLayout.LayoutParams ppLp = new LinearLayout.LayoutParams(-2, -2);
                    if (i > 0) ppLp.setMarginStart(ui.dp(6));
                    portRow.addView(portPill, ppLp);
                }
                headerBox.addView(portRow, prLp);
            }
            card.addView(headerBox, matchWrap());

            if (!collapsed) {
                JSONObject computer = devices.get(group.deviceId);
                for (int i = 0; i < group.tasks.size(); i++) {
                    final JSONObject task = group.tasks.get(i);
                    View rule = new View(ui.activity);
                    rule.setBackgroundColor(ui.line);
                    card.addView(rule, new LinearLayout.LayoutParams(-1, Math.max(1, ui.dp(0.6f))));

                    LinearLayout childRow = ui.column();
                    childRow.setPaddingRelative(ui.dp(18), ui.dp(11), ui.dp(16), ui.dp(11));
                    childRow.setBackground(ui.ripple(Color.TRANSPARENT, 0));
                    childRow.setClickable(true);
                    childRow.setFocusable(true);
                    childRow.setAccessibilityDelegate(NativeUi.buttonAccessibility());
                    childRow.setOnClickListener(v -> {
                        ui.tickHaptic(v);
                        if (callbacks != null) callbacks.openTask(task);
                    });

                    LinearLayout line1 = ui.row();
                    line1.setGravity(Gravity.CENTER_VERTICAL);
                    String tool = task.optString("tool", "");
                    line1.addView(ui.brand(tool, 15), new LinearLayout.LayoutParams(ui.dp(15), ui.dp(15)));

                    TextView childTitle = ui.text(value(task, "title", "未命名任务"), 14.2f, true);
                    childTitle.setSingleLine(true);
                    childTitle.setEllipsize(TextUtils.TruncateAt.END);
                    LinearLayout.LayoutParams ctLp = new LinearLayout.LayoutParams(0, -2, 1);
                    ctLp.setMarginStart(ui.dp(8));
                    ctLp.setMarginEnd(ui.dp(8));
                    line1.addView(childTitle, ctLp);

                    String rel = relative(task.optString("updated_at"));
                    if (!"尚未更新".equals(rel)) {
                        TextView timeView = ui.tabular(rel, 11.5f, false);
                        timeView.setTextColor(ui.muted);
                        line1.addView(timeView, new LinearLayout.LayoutParams(-2, -2));
                    }
                    childRow.addView(line1, matchWrap());

                    LinearLayout line2 = ui.row();
                    line2.setGravity(Gravity.CENTER_VERTICAL);
                    LinearLayout.LayoutParams l2Lp = matchWrap();
                    l2Lp.topMargin = ui.dp(6);
                    TextView stView = ui.text("", 11.5f, false);
                    bindStatus(ui, stView, status(task, computer, stale), task);
                    line2.addView(stView, new LinearLayout.LayoutParams(-2, -2));

                    line2.addView(new View(ui.activity), new LinearLayout.LayoutParams(0, 1, 1));
                    TextView contView = ui.text("", 11.5f, false);
                    bindInlineContinuation(ui, contView, NativeListPresentation.continuationState(task, computer, stale));
                    line2.addView(contView, new LinearLayout.LayoutParams(-2, -2));
                    childRow.addView(line2, l2Lp);

                    card.addView(childRow, matchWrap());
                }
            }
            return outer;
        }

        private void addSummaryBadge(LinearLayout row, String label, int color, boolean tintedBg) {
            TextView tag = ui.text(label, 11.2f, tintedBg);
            tag.setSingleLine(true);
            tag.setTextColor(color);
            if (tintedBg) {
                tag.setBackground(ui.rounded(NativeUi.withAlpha(color, ui.dark ? 36 : 22), 8));
                tag.setPadding(ui.dp(7), ui.dp(2.5f), ui.dp(7), ui.dp(2.5f));
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMarginStart(ui.dp(6));
            row.addView(tag, lp);
        }
    }

    public static final class DeviceAdapter extends BaseAdapter {
        private final NativeUi ui; private final OnDevice callback;
        private final List<JSONObject> rows = new ArrayList<>(); private boolean stale; private String signature = "";
        public DeviceAdapter(NativeUi ui, OnDevice callback) { this.ui = ui; this.callback = callback; }
        public void update(JSONArray computers, boolean stale) {
            String next = NativeListPresentation.devicesKey(computers, stale, System.currentTimeMillis() / 60000);
            boolean changed = !next.equals(signature); signature = next; this.stale = stale; rows.clear();
            if (computers != null) for (int i = 0; i < computers.length(); i++) { JSONObject item = computers.optJSONObject(i); if (item != null) rows.add(item); }
            if (changed) notifyDataSetChanged();
        }
        @Override public int getCount() { return rows.size(); }
        @Override public JSONObject getItem(int position) { return rows.get(position); }
        @Override public long getItemId(int position) { return stableId(getItem(position).optString("id")); }
        @Override public boolean hasStableIds() { return true; }
        @Override public View getView(int position, View recycled, ViewGroup parent) {
            DeviceHolder holder;
            if (recycled == null || !(recycled.getTag() instanceof DeviceHolder)) { holder = new DeviceHolder(); recycled = holder.outer; recycled.setTag(holder); }
            else holder = (DeviceHolder) recycled.getTag();
            holder.bind(getItem(position)); return recycled;
        }
        private final class DeviceHolder {
            final LinearLayout outer = ui.column(), card = ui.card();
            final NativeUi.Icon iconGlyph;
            final TextView title = ui.text("", 16f, false), platform = ui.text("", 13, false), status = ui.text("", 12f, false);
            final TextView lastSeen = ui.tabular("", 12f, false);
            String styleKey = "";
            JSONObject current;
            DeviceHolder() {
                outer.setPadding(0, 0, 0, ui.dp(10)); outer.addView(card, matchWrap());
                card.setPaddingRelative(ui.dp(20), ui.dp(16), ui.dp(18), ui.dp(16));
                card.setFocusable(true); card.setClickable(true); ui.pressFeedback(card, .99f);
                card.setOnClickListener(v -> {
                    ui.tickHaptic(v);
                    if (current != null && callback != null) {
                        for (JSONObject item : rows) if (item.optString("id").equals(current.optString("id"))) { callback.open(item); break; }
                    }
                });
                card.setAccessibilityDelegate(NativeUi.buttonAccessibility());
                LinearLayout top = ui.row();
                iconGlyph = (NativeUi.Icon) ui.icon("monitor", 22);
                top.addView(iconGlyph, new LinearLayout.LayoutParams(ui.dp(22), ui.dp(22)));
                LinearLayout words = ui.column(); LinearLayout.LayoutParams wordsParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1); wordsParams.setMargins(ui.dp(13), 0, ui.dp(8), 0); top.addView(words, wordsParams);
                title.setTypeface(ui.medium);
                title.setMaxLines(2); title.setEllipsize(TextUtils.TruncateAt.END);
                ui.applyControlSpacing(title);
                platform.setTextColor(ui.muted); platform.setMaxLines(1); platform.setEllipsize(TextUtils.TruncateAt.END);
                ui.applyControlSpacing(platform);
                words.addView(title, matchWrap()); words.addView(ui.space(4)); words.addView(platform, matchWrap());
                top.addView(ui.icon("chevron", 17));
                card.addView(top, matchWrap()); card.addView(ui.space(12)); LinearLayout bottom = ui.row();
                bottom.addView(status);
                lastSeen.setTypeface(ui.regular);
                lastSeen.setTextColor(ui.muted); lastSeen.setGravity(Gravity.END); lastSeen.setMaxLines(1); lastSeen.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams timeParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1); timeParams.setMargins(ui.dp(8), 0, 0, 0); bottom.addView(lastSeen, timeParams);
                card.addView(bottom, matchWrap());
                for (View info : new View[]{title, platform, status, lastSeen, iconGlyph}) info.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            }
            void bind(JSONObject device) {
                current = device; String name = value(device, "name", "未命名电脑");
                String state = stale ? "unknown" : device.optBoolean("online") ? "online" : "offline";
                boolean online = "online".equals(state);
                String osLabel = value(device, "platform", "电脑");
                String avail = NativeListPresentation.availableSources(device.optJSONArray("sources"));
                String subtitle = avail.isEmpty() ? osLabel : osLabel + " · " + avail;
                setText(title, name); setText(platform, subtitle); bindStatus(ui, status, state);
                String seenRel = relative(device.optString("last_seen"));
                setText(lastSeen, online ? "" : ("尚未更新".equals(seenRel) ? "" : "上次在线 " + seenRel));
                iconGlyph.setInk(online ? ui.text : ui.muted);
                String nextStyle = ui.dark ? "1" : "0";
                if (!nextStyle.equals(styleKey)) {
                    styleKey = nextStyle;
                    card.setBackground(ui.specularCardRipple(ui.surface, NativeUi.CARD_RADIUS, 0, false));
                }
                card.setContentDescription(name + "，" + osLabel + "，" + statusLabel(state));
            }
        }
    }

    /** Persistent detail views; updates do not recreate a ScrollView or move its selection. */
    public static final class TaskDetail {
        public final LinearLayout view;
        private final NativeUi ui;
        private final TextView note, state, continuation, project;
        final TextView time;
        final LinearLayout projectRow, errorSection, noteSection;
        private final LinearLayout errorCard;
        private final TextView errorUnavailable, errorSummary, errorLocation, errorSuggestion, errorEvidence;
        public TaskDetail(NativeUi ui) {
            this.ui = ui; view = ui.column();
            LinearLayout statusLine = ui.row();
            statusLine.setGravity(Gravity.CENTER_VERTICAL);
            state = ui.text("", 12f, false);
            ui.applyControlSpacing(state);
            statusLine.addView(state, new LinearLayout.LayoutParams(-2, -2));
            continuation = ui.text("", 12f, false);
            ui.applyControlSpacing(continuation);
            LinearLayout.LayoutParams contParams = new LinearLayout.LayoutParams(-2, -2);
            contParams.setMarginStart(ui.dp(10));
            statusLine.addView(continuation, contParams);

            time = ui.tabular("", 12f, false); time.setTypeface(ui.regular); time.setTextColor(ui.muted); time.setSingleLine(true); time.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            view.addView(statusLine, matchWrap());
            noteSection = ui.column(); noteSection.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(16));
            noteSection.setBackground(ui.rounded(ui.soft, 16));
            TextView noteHeading = ui.heading("状态备注", 14); noteHeading.setTextColor(ui.muted);
            noteSection.addView(noteHeading, matchWrap()); noteSection.addView(ui.space(8));
            note = ui.text("", 14); note.setTextColor(ui.warning);
            noteSection.addView(note, matchWrap()); noteSection.setVisibility(View.GONE);
            project = ui.mono("", 13.5f, false);
            projectRow = fact("所属项目", project); projectRow.setPadding(0, 0, 0, ui.dp(14));
            errorSection = ui.column(); errorSection.addView(ui.space(16));
            errorUnavailable = ui.text("", 13, false); errorUnavailable.setTextColor(ui.muted);
            errorUnavailable.setPadding(ui.dp(4), 0, ui.dp(4), 0); errorSection.addView(errorUnavailable, matchWrap());
            errorCard = ui.card();
            errorCard.setBackground(ui.specularCard(ui.surface, 20, ui.errCoral, true));
            LinearLayout errorHeading = ui.row();
            NativeUi.Icon errorIcon = (NativeUi.Icon) ui.icon("error", 20); errorIcon.setInk(ui.errCoral); errorHeading.addView(errorIcon);
            TextView errorTitle = ui.heading("错误分析", 18); LinearLayout.LayoutParams headingParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1); headingParams.setMarginStart(ui.dp(8)); errorHeading.addView(errorTitle, headingParams);
            errorCard.addView(errorHeading, matchWrap()); errorCard.addView(ui.space(12));
            errorSummary = ui.text("", 16, true); errorCard.addView(errorSummary, matchWrap());
            errorCard.addView(ui.space(16)); errorLocation = ui.mono("", 13f, false); errorCard.addView(fact("出错位置", errorLocation), matchWrap());
            errorCard.addView(ui.space(14)); errorSuggestion = ui.text("", 14); errorCard.addView(fact("处理建议", errorSuggestion), matchWrap());
            errorCard.addView(ui.space(14)); errorEvidence = ui.text("", 12, false); errorEvidence.setTextColor(ui.muted); errorCard.addView(errorEvidence, matchWrap());
            errorSection.addView(errorCard, matchWrap()); errorSection.setVisibility(View.GONE);
        }
        public LinearLayout view() { return view; }
        private LinearLayout fact(String label, TextView value) {
            LinearLayout result = ui.column();
            TextView key = ui.text(label, 13); key.setTextColor(ui.muted);
            result.addView(key, matchWrap()); result.addView(ui.space(8));
            result.addView(value, matchWrap()); return result;
        }
        public void update(JSONObject task, JSONObject device, boolean stale) { update(task, device, stale, true); }
        public void update(JSONObject task, JSONObject device, boolean stale, boolean syncOutput) {
            String code = status(task, device, stale); bindStatus(ui, state, code, task);
            String contMode = NativeListPresentation.continuationState(task, device, stale);
            bindContinuation(ui, continuation, contMode);
            String kind = NativeListPresentation.pendingKind(task);
            String noteText = "unknown".equals(code)
                    ? "当前状态未知，显示最后收到的记录"
                    : "waiting".equals(code)
                        ? (!kind.isEmpty()
                            ? "任务正在等待你的" + ("question".equals(kind) ? "选项回答" : "批准")
                            : "computer_in_use".equals(contMode)
                                ? "电脑正在使用此会话；原工具未开放转交接口的本地审批需在电脑端处理，桌面释放会话后可在手机继续"
                                : "任务正在等待回答或批准")
                        : "";
            setText(note, noteText); noteSection.setVisibility(noteText.isEmpty() ? View.GONE : View.VISIBLE);
            String updated = relative(value(task, "updated_at", ""));
            setText(time, "尚未更新".equals(updated) ? "" : updated);
            time.setVisibility("尚未更新".equals(updated) ? View.GONE : View.VISIBLE);
            String projectValue = value(task, "project", ""); setText(project, projectValue); projectRow.setVisibility(projectValue.isEmpty() ? View.GONE : View.VISIBLE);
            NativeErrorPresentation.Detail error = NativeErrorPresentation.from(task, syncOutput, code);
            errorSection.setVisibility(error.visible ? View.VISIBLE : View.GONE);
            errorUnavailable.setVisibility(error.hasAnalysis ? View.GONE : View.VISIBLE);
            errorCard.setVisibility(error.hasAnalysis ? View.VISIBLE : View.GONE);
            setText(errorUnavailable, error.hasAnalysis ? "" : error.summary);
            setText(errorSummary, error.summary); setText(errorLocation, error.location); setText(errorSuggestion, error.suggestion); setText(errorEvidence, error.sourceLabel);
        }
    }

    public static LinearLayout empty(NativeUi ui, String title, String icon) {
        LinearLayout root = ui.column(); root.setGravity(Gravity.CENTER); root.setPadding(ui.dp(20), ui.dp(36), ui.dp(20), ui.dp(36));
        root.addView(ui.icon(icon, 32)); root.addView(ui.space(14)); TextView label = ui.text(title, 15, false); label.setGravity(Gravity.CENTER); label.setTextColor(ui.muted); root.addView(label, matchWrap()); return root;
    }
    public static String status(JSONObject task, JSONObject device, boolean stale) {
        if (task == null || device == null || stale || !device.optBoolean("online", false)) return "unknown";
        if (!NativeListPresentation.pendingKind(task).isEmpty()) return "waiting";
        String raw = task.optString("status");
        switch (raw) { case "running": case "waiting": case "completed": case "error": case "idle": return raw; default: return "unknown"; }
    }
    public static String statusLabel(String status) {
        switch (status) { case "running": return "执行中"; case "waiting": return "待处理"; case "completed": return "本轮结束"; case "error": return "执行出错"; case "idle": return "空闲"; case "online": return "在线"; case "offline": return "离线"; default: return "状态待确认"; }
    }
    public static String statusCallsignPrefix(String status, String pendingKind) {
        switch (status == null ? "" : status) {
            case "running": return "LIVE";
            case "waiting":
                if ("question".equals(pendingKind)) return "ASK";
                if ("approval".equals(pendingKind)) return "GATE";
                return "HOLD";
            case "completed": return "DONE";
            case "error": return "ERR";
            case "idle": return "IDLE";
            case "online": return "LINK";
            case "offline": return "OFF";
            default: return "SYNC";
        }
    }
    public static String toolName(String tool) { return NativeListPresentation.toolLabel(tool); }
    private static String shortProjectName(String path) {
        if (path == null || path.trim().isEmpty()) return "";
        String clean = path.trim().replace('\\', '/');
        while (clean.endsWith("/") && clean.length() > 1) clean = clean.substring(0, clean.length() - 1);
        int idx = clean.lastIndexOf('/');
        return idx >= 0 && idx + 1 < clean.length() ? clean.substring(idx + 1) : clean;
    }
    private static int statusColor(NativeUi ui, String state) {
        return ui.statusAccent(state);
    }
    private static void bindStatus(NativeUi ui, TextView label, String state) {
        bindStatus(ui, label, state, null);
    }
    private static void bindStatus(NativeUi ui, TextView label, String state, JSONObject task) {
        boolean attention = "waiting".equals(state) || "error".equals(state);
        boolean running = "running".equals(state) || "online".equals(state);
        boolean highlighted = attention || running;
        String pendingKind = NativeListPresentation.pendingKind(task);
        String cn = "waiting".equals(state) ? NativeListPresentation.waitingLabel(pendingKind) : statusLabel(state);
        setText(label, cn);
        int ink = highlighted ? statusColor(ui, state) : ui.muted;
        label.setTextColor(ink);
        label.setTypeface(highlighted ? ui.medium : ui.regular);
        String tagKey = state + "|" + pendingKind + "|" + (ui.dark ? "1" : "0");
        if (!tagKey.equals(label.getTag())) {
            if (highlighted) {
                int fill = "waiting".equals(state)
                        ? NativeUi.withAlpha(ui.gateAmber, ui.dark ? 42 : 20)
                        : "error".equals(state)
                            ? NativeUi.withAlpha(ui.errCoral, ui.dark ? 42 : 20)
                            : "running".equals(state)
                                ? NativeUi.withAlpha(ui.liveCyan, ui.dark ? 38 : 18)
                                : NativeUi.withAlpha(ui.okEmerald, ui.dark ? 38 : 18);
                label.setPadding(ui.dp(9), ui.dp(3.5f), ui.dp(9), ui.dp(3.5f));
                label.setBackground(ui.rounded(fill, 8));
            } else {
                // Idle / completed / offline items stay quiet plain text without pill-soup clutter.
                label.setPadding(0, ui.dp(2), 0, ui.dp(2));
                label.setBackground(null);
            }
            label.setTag(tagKey);
        }
    }
    private static void bindInlineContinuation(NativeUi ui, TextView label, String mode) {
        // Avoid repeating "可在手机继续 ›" on every normal idle card; surface only actionable exceptions.
        if ("continuable".equals(mode) || mode == null || mode.isEmpty()) {
            label.setVisibility(View.GONE);
            return;
        }
        String text = NativeListPresentation.continuationLabel(mode);
        if (text.isEmpty()) {
            label.setVisibility(View.GONE);
            return;
        }
        label.setVisibility(View.VISIBLE);
        setText(label, text);
        label.setTextColor(ui.muted);
        label.setTypeface(ui.regular);
    }
    private static void bindContinuation(NativeUi ui, TextView label, String mode) {
        String text = NativeListPresentation.continuationLabel(mode);
        if (text.isEmpty()) {
            label.setVisibility(View.GONE);
            label.setTag("");
            return;
        }
        label.setVisibility(View.VISIBLE);
        setText(label, text);
        boolean continuable = "continuable".equals(mode);
        label.setTextColor(continuable ? ui.accent : ui.muted);
        label.setTypeface(continuable ? ui.medium : ui.regular);
        if (!mode.equals(label.getTag())) {
            label.setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4));
            label.setBackground(ui.rounded(continuable ? ui.soft : (ui.dark ? 0xFF25313E : 0xFFF0F4F8), 8));
            label.setTag(mode);
        }
    }
    public static View pendingTaskRow(NativeUi ui, JSONObject task, JSONObject computer, Runnable onOpen) {
        LinearLayout row = ui.column();
        row.setPaddingRelative(ui.dp(16), ui.dp(14), ui.dp(15), ui.dp(14));
        row.setMinimumHeight(ui.dp(56));
        row.setBackground(ui.specularCardRipple(ui.surface, 18, ui.gateAmber, true));
        row.setFocusable(true);
        row.setClickable(true);
        ui.pressFeedback(row, .99f);
        String deviceName = value(computer, "name", "未知电脑");
        String titleValue = value(task, "title", "未命名任务");
        String kind = NativeListPresentation.pendingKind(task);
        String waitText = NativeListPresentation.waitingLabel(kind);
        LinearLayout identity = ui.taskIdentity(task.optString("tool"), deviceName);
        identity.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(identity, matchWrap());
        row.addView(ui.space(8));
        TextView title = ui.text(titleValue, 16, true);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(title, matchWrap());
        row.addView(ui.space(10));
        LinearLayout bottom = ui.row();
        TextView badge = ui.text("", 11.5f, true);
        bindStatus(ui, badge, "waiting", task);
        badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        bottom.addView(badge, new LinearLayout.LayoutParams(-2, -2));
        TextView updated = ui.tabular(relative(task.optString("updated_at")), 11.5f, false);
        updated.setTypeface(ui.regular);
        updated.setTextColor(ui.muted);
        updated.setGravity(Gravity.END);
        updated.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams timeParams = new LinearLayout.LayoutParams(0, -2, 1);
        timeParams.setMarginStart(ui.dp(8));
        bottom.addView(updated, timeParams);
        row.addView(bottom, matchWrap());
        row.setContentDescription(titleValue + "，" + toolName(task.optString("tool")) + "，" + deviceName + "，" + waitText);
        row.setAccessibilityDelegate(NativeUi.buttonAccessibility());
        row.setOnClickListener(v -> { ui.tickHaptic(v); if (onOpen != null) onOpen.run(); });
        return row;
    }
    private static void setRawText(TextView view, String value) {
        MonitorI18n.markRaw(view);
        if (!TextUtils.equals(view.getText(), value)) view.setText(value);
    }
    private static void setText(TextView view, String value) {
        String loc = (value == null || MonitorI18n.RAW_TAG.equals(view.getTag())) ? value : MonitorI18n.tr(value);
        if (!TextUtils.equals(view.getText(), loc)) view.setText(loc);
    }
    private static String rawValue(JSONObject object, String name) { return object == null || object.isNull(name) ? "" : object.optString(name, ""); }
    private static String value(JSONObject object, String name, String fallback) { if (object == null || object.isNull(name)) return fallback; String result = object.optString(name, "").trim(); return result.isEmpty() ? fallback : result; }
    private static LinearLayout.LayoutParams matchWrap() { return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); }
    private static long stableId(String id) { long result = 0xcbf29ce484222325L; for (int i = 0; i < id.length(); i++) { result ^= id.charAt(i); result *= 0x100000001b3L; } return result; }
    public static String relative(String iso) {
        String lang = MonitorI18n.currentLanguage();
        try {
            long age = Math.max(0, System.currentTimeMillis() - Instant.parse(iso).toEpochMilli());
            if (age < 60000) return MonitorI18n.tr("刚刚");
            if (age < 3600000) {
                long m = age / 60000;
                return "en".equals(lang) ? m + "m ago" : "ja".equals(lang) ? m + "分前" : "ko".equals(lang) ? m + "분 전" : "zh-TW".equals(lang) ? m + " 分鐘前" : m + " 分钟前";
            }
            if (age < 86400000) {
                long h = age / 3600000;
                return "en".equals(lang) ? h + "h ago" : "ja".equals(lang) ? h + "時間前" : "ko".equals(lang) ? h + "시간 전" : "zh-TW".equals(lang) ? h + " 小時前" : h + " 小时前";
            }
            if (age < 604800000) {
                long d = age / 86400000;
                return "en".equals(lang) ? d + "d ago" : "ja".equals(lang) ? d + "日前" : "ko".equals(lang) ? d + "일 전" : d + " 天前";
            }
            String pat = "en".equals(lang) ? "MMM d" : "ko".equals(lang) ? "M월 d일" : "M月d日";
            return DateTimeFormatter.ofPattern(pat, "en".equals(lang) ? java.util.Locale.ENGLISH : java.util.Locale.getDefault())
                    .withZone(ZoneId.systemDefault()).format(Instant.parse(iso));
        } catch (Exception invalid) { return MonitorI18n.tr("尚未更新"); }
    }
    private static String absolute(String iso) {
        String lang = MonitorI18n.currentLanguage();
        String pat = "en".equals(lang) ? "MMM d, HH:mm" : "ko".equals(lang) ? "M월 d일 HH:mm" : "M月d日 HH:mm";
        try {
            return DateTimeFormatter.ofPattern(pat, "en".equals(lang) ? java.util.Locale.ENGLISH : java.util.Locale.getDefault())
                    .withZone(ZoneId.systemDefault()).format(Instant.parse(iso));
        } catch (Exception invalid) { return MonitorI18n.tr("尚未更新"); }
    }
}
