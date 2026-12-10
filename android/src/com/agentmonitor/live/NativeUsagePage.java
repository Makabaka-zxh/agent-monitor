package com.agentmonitor.live;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** Native calendar history, equivalent API pricing, cache hit analytics, and source-scoped quotas. */
public final class NativeUsagePage {
    public static final String HELP = "Token 按北京时间统计已连接电脑采集到的记录，可能有历史缺口，并非完整账单\n柱状图以周一至周日为一周，最多查看最近 90 天；— 表示未提供，0 表示已记录为零\n点选日期可查看准确数字\n\n模型构成是所选日期各模型占已采集 Token 总量的比例，其他模型也计入分母；不是官方额度消耗比例\n未提供模型记录时不显示该区块\n\n官方额度显示服务方实际返回的窗口及额度组，已用百分比只使用真实读数，不用 Token 推算\n未提供的窗口或模型不显示，也不按套餐名称猜测\n额度按来源电脑分别查看，各电脑可能登录不同账号，不能合并\n模型专属或共享额度组与全账号窗口分别计量\n\n未过期的旧读数会标为上次已用\n无有效读数或已到重置时间的窗口不显示，收到新的有效额度后再显示；不会自动当作已恢复\n缓存读取已包含在 Token 总量中，不重复相加";
    private static final String TOKEN_ANALYTICS_HELP = "等值 API 价格按各模型官方公开 API 刊例单价（未命中输入 / 缓存读取 / 缓存写入 / 输出）进行等值折算，方便评估订阅会员实际发挥的等值算力价值，并非实际扣费账单\n\n缓存命中率 = 缓存读取输入 Token ÷ 总输入 Token（未命中输入 + 缓存读取 + 缓存写入）\n缓存节省费用 = 对比全部输入按无缓存原价计费所省下的等值 API 费用\n\n未标注具体模型快照的记录按所属工具默认主力模型刊例价估算；缓存读取已包含在总 Token 中，绝不重复累加";
    public interface Help { void show(String title, String message); }
    public final LinearLayout view;
    private final NativeUi ui;
    private final Help help;
    private final Runnable retry, reminders;
    private final Map<String, Selection> selections = new LinkedHashMap<>();
    private final List<ProviderCard> cards = new ArrayList<>();
    private final List<QuotaRow> quotas = new ArrayList<>();
    private String signature = "";
    private String usageTab = "quota";
    private String analyticsWindow = "week";
    private TextView status, refresh;
    private LinearLayout quotaHalfCard, tokensHalfCard;
    private TextView quotaHalfTitle, quotaHalfMeta, tokensHalfTitle, tokensHalfMeta;
    private View quotaHalfDot, tokensHalfDot;
    private LinearLayout officialSection, officialEmptyCard, tokenOverviewSection, projectSection, localSection, tokensEmptyCard;
    private JSONObject summary;
    private boolean busy, failed;
    private static final class Selection {
        NativeUsageSelectionPolicy.Selection saved = new NativeUsageSelectionPolicy.Selection();
        boolean pickerOpen;
    }
    private static final class Source {
        final String key, name; final List<JSONObject> windows = new ArrayList<>();
        Source(String key, String name) { this.key = key; this.name = name; }
    }
    public NativeUsagePage(NativeUi ui, Help help, Runnable retry, Runnable reminders) {
        this.ui = ui; this.help = help; this.retry = retry; this.reminders = reminders;
        this.usageTab = preferredUsageTab();
        this.analyticsWindow = preferredAnalyticsWindow();
        view = ui.column();
        render();
    }
    /** The Activity owns the identity boundary and discards this on account changes. */
    public Bundle saveState() {
        Bundle saved = new Bundle();
        saved.putString("usage_tab", NativeUsageSelectionPolicy.usageTab(usageTab));
        saved.putString("analytics_window", NativeUsageSelectionPolicy.analyticsWindow(analyticsWindow));
        for (String tool : new String[]{"codex", "claude", "antigravity"}) {
            Selection state = selections.get(tool); if (state == null) continue;
            Bundle item = new Bundle();
            if (state.saved.week != null) item.putString("week", state.saved.week.toString());
            if (state.saved.day != null) item.putString("day", state.saved.day.toString());
            item.putString("source", NativeUsageSelectionPolicy.source(state.saved.source));
            item.putString("window_mode", NativeUsageSelectionPolicy.windowMode(state.saved.windowMode));
            saved.putBundle(tool, item);
        }
        return saved;
    }
    public void restoreState(Bundle saved) {
        selections.clear();
        if (saved != null) {
            usageTab = NativeUsageSelectionPolicy.usageTab(saved.getString("usage_tab", preferredUsageTab()));
            analyticsWindow = NativeUsageSelectionPolicy.analyticsWindow(saved.getString("analytics_window", preferredAnalyticsWindow()));
        }
        for (String tool : new String[]{"codex", "claude", "antigravity"}) {
            Bundle item = saved == null ? null : saved.getBundle(tool); if (item == null) continue;
            Selection state = new Selection();
            state.saved = NativeUsageSelectionPolicy.restore(
                    item.getString("week", ""),
                    item.getString("day", ""),
                    item.getString("source", ""),
                    item.getString("window_mode", preferredWindowMode(tool)));
            selections.put(tool, state);
        }
        render();
    }
    private String preferredUsageTab() {
        return NativeUsageSelectionPolicy.usageTab(
                ui.activity.getSharedPreferences("agent_monitor_usage_prefs", 0).getString("usage_tab", "quota"));
    }
    private void persistUsageTab(String tab) {
        ui.activity.getSharedPreferences("agent_monitor_usage_prefs", 0)
                .edit()
                .putString("usage_tab", NativeUsageSelectionPolicy.usageTab(tab))
                .apply();
    }
    private String preferredAnalyticsWindow() {
        return NativeUsageSelectionPolicy.analyticsWindow(
                ui.activity.getSharedPreferences("agent_monitor_usage_prefs", 0).getString("analytics_window", "week"));
    }
    private void persistAnalyticsWindow(String win) {
        ui.activity.getSharedPreferences("agent_monitor_usage_prefs", 0)
                .edit()
                .putString("analytics_window", NativeUsageSelectionPolicy.analyticsWindow(win))
                .apply();
    }
    private String preferredWindowMode(String tool) {
        return NativeUsageSelectionPolicy.windowMode(
                ui.activity.getSharedPreferences("agent_monitor_usage_prefs", 0).getString("horizon:" + tool, "5h"));
    }
    private void persistWindowMode(String tool, String mode) {
        ui.activity.getSharedPreferences("agent_monitor_usage_prefs", 0)
                .edit()
                .putString("horizon:" + tool, NativeUsageSelectionPolicy.windowMode(mode))
                .apply();
    }
    public void update(JSONObject value, boolean busy, boolean failed) {
        this.busy = busy; this.failed = failed;
        String next = value == null ? "" : value.toString(); summary = value;
        if (!next.equals(signature)) { signature = next; render(); }
        updateStatus(); tick();
    }
    public void tick() {
        long now = System.currentTimeMillis();
        for (ProviderCard card : cards) { card.updateAmount(now); card.updateQuotas(now); }
        for (QuotaRow quota : quotas) quota.update(now);
        updateTopSplitSummary(now);
        updateSectionVisibility();
        updateStatus();
    }
    private void render() {
        view.removeAllViews(); cards.clear(); quotas.clear();
        status = ui.text("", 13); status.setTextColor(ui.muted);
        LinearLayout.LayoutParams statusLayout = wrap(); statusLayout.bottomMargin = ui.dp(12); view.addView(status, statusLayout);

        LinearLayout splitHeader = buildTopSplitHeader();
        LinearLayout.LayoutParams splitLp = wrap();
        splitLp.bottomMargin = ui.dp(20);
        view.addView(splitHeader, splitLp);

        officialSection = ui.column();
        LinearLayout officialHeader = ui.row();
        officialHeader.setGravity(Gravity.CENTER_VERTICAL);
        TextView officialTitle = ui.heading("官方实时额度", 20);
        officialTitle.setContentDescription("官方额度 · 服务方实际读数，各窗口独立已用百分比");
        officialHeader.addView(officialTitle, new LinearLayout.LayoutParams(0, -2, 1));
        TextView officialHelpBtn = ui.quietButton("说明", () -> help.show("官方额度说明", HELP));
        officialHelpBtn.setTextSize(13f);
        officialHelpBtn.setTypeface(ui.regular);
        officialHelpBtn.setMinHeight(ui.dp(32));
        officialHelpBtn.setPaddingRelative(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4));
        officialHeader.addView(officialHelpBtn);
        officialSection.addView(officialHeader, wrap());

        officialEmptyCard = buildEmptySectionCard("暂未收到官方额度读数", "在已连接电脑登录 Codex、Claude Code 或打开 Antigravity 后将自动同步各窗口实时用量百分比。");
        LinearLayout.LayoutParams oeLp = wrap();
        oeLp.topMargin = ui.dp(16);
        officialSection.addView(officialEmptyCard, oeLp);
        view.addView(officialSection, wrap());

        tokenOverviewSection = ui.column();
        view.addView(tokenOverviewSection, wrap());

        projectSection = ui.column();
        renderProjectAttribution();
        view.addView(projectSection, wrap());

        localSection = ui.column();
        TextView localTitle = ui.heading("每日趋势与模型构成", 20);
        localTitle.setContentDescription("本地使用 · 已记录 Token，与官方额度分别统计，可能有历史缺口");
        localSection.addView(localTitle, wrap());
        view.addView(localSection, wrap());

        tokensEmptyCard = buildEmptySectionCard("暂无本地 Token 记录", "待已连接电脑采集到 Codex、Claude Code 或 Antigravity 对话消耗后，将在此展示等值 API 价格折算、缓存命中率与每日趋势。");
        view.addView(tokensEmptyCard, wrap());

        JSONArray providers = summary == null ? null : summary.optJSONArray("providers");
        for (String tool : new String[]{"codex", "claude", "antigravity"}) {
            JSONObject data = null;
            for (int i = 0; providers != null && i < providers.length(); i++) {
                JSONObject candidate = providers.optJSONObject(i);
                if (candidate != null && tool.equals(candidate.optString("tool"))) { data = candidate; break; }
            }
            ProviderCard card = new ProviderCard(tool, data); cards.add(card);
            LinearLayout.LayoutParams quotaLayout = wrap(); quotaLayout.topMargin = ui.dp(16); officialSection.addView(card.quotaView, quotaLayout);
            LinearLayout.LayoutParams localLayout = wrap(); localLayout.topMargin = ui.dp(16); localSection.addView(card.view, localLayout);
        }

        renderTokenOverview();
        applyTopSplitVisuals();

        LinearLayout actions = ui.row();
        refresh = ui.quietButton("刷新用量", retry); actions.addView(refresh, new LinearLayout.LayoutParams(0, -2, 1));
        actions.addView(ui.quietButton("提醒设置", reminders), new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams actionsLayout = wrap(); actionsLayout.topMargin = ui.dp(24); view.addView(actions, actionsLayout);
        tick();
    }

    private LinearLayout buildEmptySectionCard(String headingText, String bodyText) {
        LinearLayout card = ui.card();
        card.setPadding(ui.dp(20), ui.dp(18), ui.dp(20), ui.dp(18));
        card.setBackground(ui.specularCard(ui.surface, NativeUi.CARD_RADIUS, 0, false));
        TextView h = ui.text(headingText, 15f, true);
        card.addView(h, wrap());
        card.addView(ui.space(6));
        TextView b = ui.text(bodyText, 13f, false);
        b.setTextColor(ui.muted);
        b.setLineSpacing(ui.dp(2.5f), 1.06f);
        card.addView(b, wrap());
        card.setVisibility(View.GONE);
        return card;
    }

    private LinearLayout buildTopSplitHeader() {
        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);

        quotaHalfCard = ui.column();
        quotaHalfCard.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));
        quotaHalfCard.setMinimumHeight(ui.dp(68));
        quotaHalfCard.setClickable(true);
        quotaHalfCard.setFocusable(true);
        quotaHalfCard.setAccessibilityDelegate(NativeUi.buttonAccessibility());
        ui.pressFeedback(quotaHalfCard, .98f);
        LinearLayout qTop = ui.row();
        qTop.setGravity(Gravity.CENTER_VERTICAL);
        quotaHalfTitle = ui.text("官方额度", 15.5f, true);
        quotaHalfTitle.setSingleLine(true);
        qTop.addView(quotaHalfTitle, new LinearLayout.LayoutParams(0, -2, 1));
        quotaHalfDot = new View(ui.activity);
        quotaHalfDot.setBackground(ui.rounded(ui.accent, 99));
        qTop.addView(quotaHalfDot, new LinearLayout.LayoutParams(ui.dp(7), ui.dp(7)));
        quotaHalfCard.addView(qTop, wrap());
        quotaHalfCard.addView(ui.space(5));
        quotaHalfMeta = ui.text("实时窗口读数", 12f, false);
        quotaHalfMeta.setSingleLine(true);
        quotaHalfMeta.setEllipsize(TextUtils.TruncateAt.END);
        ui.applyTabular(quotaHalfMeta);
        quotaHalfCard.addView(quotaHalfMeta, wrap());
        quotaHalfCard.setOnClickListener(v -> {
            if (!"quota".equals(usageTab)) {
                ui.tickHaptic(v);
                usageTab = "quota";
                persistUsageTab(usageTab);
                applyTopSplitVisuals();
                updateSectionVisibility();
                updateStatus();
            }
        });

        tokensHalfCard = ui.column();
        tokensHalfCard.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));
        tokensHalfCard.setMinimumHeight(ui.dp(68));
        tokensHalfCard.setClickable(true);
        tokensHalfCard.setFocusable(true);
        tokensHalfCard.setAccessibilityDelegate(NativeUi.buttonAccessibility());
        ui.pressFeedback(tokensHalfCard, .98f);
        LinearLayout tTop = ui.row();
        tTop.setGravity(Gravity.CENTER_VERTICAL);
        tokensHalfTitle = ui.text("Token 统计", 15.5f, true);
        tokensHalfTitle.setSingleLine(true);
        tTop.addView(tokensHalfTitle, new LinearLayout.LayoutParams(0, -2, 1));
        tokensHalfDot = new View(ui.activity);
        tokensHalfDot.setBackground(ui.rounded(ui.accent, 99));
        tTop.addView(tokensHalfDot, new LinearLayout.LayoutParams(ui.dp(7), ui.dp(7)));
        tokensHalfCard.addView(tTop, wrap());
        tokensHalfCard.addView(ui.space(5));
        tokensHalfMeta = ui.text("价格折算 · 缓存率", 12f, false);
        tokensHalfMeta.setSingleLine(true);
        tokensHalfMeta.setEllipsize(TextUtils.TruncateAt.END);
        ui.applyTabular(tokensHalfMeta);
        tokensHalfCard.addView(tokensHalfMeta, wrap());
        tokensHalfCard.setOnClickListener(v -> {
            if (!"tokens".equals(usageTab)) {
                ui.tickHaptic(v);
                usageTab = "tokens";
                persistUsageTab(usageTab);
                applyTopSplitVisuals();
                updateSectionVisibility();
                updateStatus();
            }
        });

        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(0, -2, 1f);
        LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0, -2, 1f);
        rightLp.setMarginStart(ui.dp(9));
        row.addView(quotaHalfCard, leftLp);
        row.addView(tokensHalfCard, rightLp);
        return row;
    }

    private void applyTopSplitVisuals() {
        if (quotaHalfCard == null || tokensHalfCard == null) return;
        boolean quotaActive = !"tokens".equals(usageTab);
        int quietFill = NativeUi.withAlpha(ui.soft, ui.dark ? 100 : 135);

        quotaHalfCard.setBackground(quotaActive
                ? ui.specularCardRipple(ui.surface, 18, ui.accent, true)
                : ui.borderedRipple(quietFill, 18));
        quotaHalfTitle.setTextColor(quotaActive ? ui.text : ui.muted);
        quotaHalfTitle.setTypeface(quotaActive ? ui.strong : ui.medium);
        quotaHalfMeta.setTextColor(quotaActive ? ui.accent : ui.muted);
        quotaHalfDot.setVisibility(quotaActive ? View.VISIBLE : View.INVISIBLE);
        quotaHalfCard.setSelected(quotaActive);

        tokensHalfCard.setBackground(!quotaActive
                ? ui.specularCardRipple(ui.surface, 18, ui.accent, true)
                : ui.borderedRipple(quietFill, 18));
        tokensHalfTitle.setTextColor(!quotaActive ? ui.text : ui.muted);
        tokensHalfTitle.setTypeface(!quotaActive ? ui.strong : ui.medium);
        tokensHalfMeta.setTextColor(!quotaActive ? ui.accent : ui.muted);
        tokensHalfDot.setVisibility(!quotaActive ? View.VISIBLE : View.INVISIBLE);
        tokensHalfCard.setSelected(!quotaActive);
    }

    private void updateTopSplitSummary(long now) {
        if (quotaHalfMeta == null || tokensHalfMeta == null) return;
        int activeTools = 0;
        Double peakUsed = null;
        for (ProviderCard card : cards) {
            if (!card.sources.isEmpty()) {
                activeTools++;
                Source src = card.findSource(card.state.saved.source);
                if (src != null) {
                    for (JSONObject w : visibleWindows(src, now)) {
                        long reset = NativeUsageFormat.epochMillis(w.opt("resets_at"));
                        if (stale(w, now)) continue;
                        Double u = NativeUsagePresentation.used(
                                NativeUsageFormat.percent(w.opt("used_percent")),
                                NativeUsageFormat.percent(w.opt("remaining_percent")));
                        if (u != null && (peakUsed == null || u > peakUsed)) peakUsed = u;
                    }
                }
            }
        }
        String qMeta = activeTools > 0 && peakUsed != null
                ? activeTools + " 项在线 · 最高已用 " + NativeUsageFormat.percentage(peakUsed)
                : activeTools > 0 ? activeTools + " 项工具实时窗口"
                : "各工具登录窗口读数";
        setText(quotaHalfMeta, qMeta);
        quotaHalfCard.setContentDescription("官方额度，" + qMeta);

        boolean isToday = "today".equals(analyticsWindow);
        JSONObject analytics = summary == null ? null : summary.optJSONObject("token_analytics");
        JSONObject bucket = analytics == null ? null : analytics.optJSONObject(isToday ? "today" : "week");
        Long tok = bucket != null ? number(bucket, "total_tokens") : fallbackWindowTokens(isToday);
        Double usd = bucket != null ? NativeUsageFormat.money(bucket.opt("estimated_usd")) : null;
        String tMeta;
        if (tok != null && tok > 0) {
            tMeta = (isToday ? "今日 " : "7天 ") + nbspCompact(tok)
                    + (usd != null && usd > 0 ? " · ≈" + NativeUsageFormat.usd(usd) : "\u00a0Token");
        } else {
            tMeta = "Token · API 折算 · 缓存率";
        }
        setText(tokensHalfMeta, tMeta);
        tokensHalfCard.setContentDescription("Token 统计，" + tMeta);
    }

    private Long fallbackWindowTokens(boolean todayOnly) {
        if (summary == null) return null;
        if (!todayOnly) {
            JSONObject attr = summary.optJSONObject("project_attribution");
            Long w = number(attr, "total_week_tokens");
            if (w != null && w > 0) return w;
        }
        long sum = 0L;
        boolean any = false;
        LocalDate current = NativeUsagePresentation.today(System.currentTimeMillis());
        LocalDate cutoff = todayOnly ? current : current.minusDays(6);
        for (ProviderCard card : cards) {
            for (Map.Entry<String, Long> e : card.history.entrySet()) {
                Long v = e.getValue();
                if (v == null) continue;
                LocalDate d = NativeUsagePresentation.date(e.getKey());
                if (d != null && !d.isBefore(cutoff) && !d.isAfter(current)) {
                    sum += v.longValue();
                    any = true;
                }
            }
        }
        return any ? Long.valueOf(sum) : null;
    }

    private Long fallbackToolTokens(ProviderCard card, boolean todayOnly) {
        if (card == null) return null;
        long sum = 0L;
        boolean any = false;
        LocalDate current = NativeUsagePresentation.today(System.currentTimeMillis());
        LocalDate cutoff = todayOnly ? current : current.minusDays(6);
        for (Map.Entry<String, Long> e : card.history.entrySet()) {
            Long v = e.getValue();
            if (v == null) continue;
            LocalDate d = NativeUsagePresentation.date(e.getKey());
            if (d != null && !d.isBefore(cutoff) && !d.isAfter(current)) {
                sum += v.longValue();
                any = true;
            }
        }
        return any ? Long.valueOf(sum) : null;
    }

    private void renderTokenOverview() {
        if (tokenOverviewSection == null) return;
        tokenOverviewSection.removeAllViews();
        boolean isToday = "today".equals(analyticsWindow);
        JSONObject analytics = summary == null ? null : summary.optJSONObject("token_analytics");
        JSONObject activeBucket = analytics == null ? null : analytics.optJSONObject(isToday ? "today" : "week");
        JSONObject altBucket = analytics == null ? null : analytics.optJSONObject(isToday ? "week" : "today");

        Long totalTok = activeBucket != null ? number(activeBucket, "total_tokens") : fallbackWindowTokens(isToday);
        Long altTok = altBucket != null ? number(altBucket, "total_tokens") : fallbackWindowTokens(!isToday);
        boolean anyHistory = false;
        for (ProviderCard c : cards) anyHistory |= c.hasRecordedHistory;
        if (!anyHistory && (totalTok == null || totalTok == 0) && (altTok == null || altTok == 0)) {
            tokenOverviewSection.setVisibility(View.GONE);
            return;
        }

        LinearLayout headerRow = ui.row();
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView heading = ui.heading("总览与 API 折算", 20);
        headerRow.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));

        LinearLayout windowSwitch = buildAnalyticsWindowSwitcher();
        LinearLayout.LayoutParams wsLp = new LinearLayout.LayoutParams(-2, -2);
        wsLp.setMarginStart(ui.dp(8));
        headerRow.addView(windowSwitch, wsLp);

        TextView helpBtn = ui.quietButton("说明", () -> help.show("API 折算与缓存命中率", TOKEN_ANALYTICS_HELP));
        helpBtn.setTextSize(13f);
        helpBtn.setTypeface(ui.regular);
        helpBtn.setMinHeight(ui.dp(32));
        helpBtn.setPaddingRelative(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4));
        headerRow.addView(helpBtn);
        tokenOverviewSection.addView(headerRow, wrap());

        LinearLayout card = ui.card();
        card.setPadding(ui.dp(18), ui.dp(16), ui.dp(18), ui.dp(16));
        card.setBackground(ui.specularCard(ui.surface, NativeUi.CARD_RADIUS, 0, false));
        LinearLayout.LayoutParams cardLp = wrap();
        cardLp.topMargin = ui.dp(16);

        Long totalIn = number(activeBucket, "total_input_tokens");
        Long cachedIn = number(activeBucket, "cached_input_tokens");
        Long cacheWrite = number(activeBucket, "cache_write_tokens");
        Long outputTok = number(activeBucket, "output_tokens");
        Double estUsd = activeBucket == null ? null : NativeUsageFormat.money(activeBucket.opt("estimated_usd"));
        Double uncachedUsd = activeBucket == null ? null : NativeUsageFormat.money(activeBucket.opt("uncached_usd"));
        Double savedUsd = activeBucket == null ? null : NativeUsageFormat.money(activeBucket.opt("cache_saved_usd"));
        Double hitPct = activeBucket == null ? null : NativeUsageFormat.percent(activeBucket.opt("cache_hit_percent"));

        String tokSub = totalIn != null && outputTok != null && (totalIn > 0 || outputTok > 0)
                ? "输入 " + nbspCompact(totalIn) + " · 输出 " + nbspCompact(outputTok)
                : altTok != null && altTok > 0
                ? (isToday ? "近 7 天 " : "今日 ") + nbspCompact(altTok)
                : "已采集本地记录";
        LinearLayout tileTokens = buildMetricTile(
                isToday ? "今日总 Token" : "近 7 天总 Token",
                nbspCompact(totalTok != null ? totalTok : Long.valueOf(0L)),
                ui.text,
                tokSub,
                null);

        String usdMain = estUsd != null ? "≈ " + NativeUsageFormat.usd(estUsd) : "—";
        String usdSub = uncachedUsd != null && estUsd != null && uncachedUsd > estUsd + 0.01
                ? "无缓存原价 ≈ " + NativeUsageFormat.usd(uncachedUsd)
                : estUsd != null ? "按模型官方刊例价折算" : "同步最新电脑端后显示";
        LinearLayout tileUsd = buildMetricTile(
                "等值 API 价格",
                usdMain,
                estUsd != null ? ui.accent : ui.muted,
                usdSub,
                null);

        LinearLayout gridRow1 = ui.row();
        LinearLayout.LayoutParams c1Lp = new LinearLayout.LayoutParams(0, -1, 1f);
        LinearLayout.LayoutParams c2Lp = new LinearLayout.LayoutParams(0, -1, 1f);
        c2Lp.setMarginStart(ui.dp(8));
        gridRow1.addView(tileTokens, c1Lp);
        gridRow1.addView(tileUsd, c2Lp);
        card.addView(gridRow1, wrap());

        int hitColor = hitPct == null ? ui.muted
                : hitPct >= 70.0 ? ui.okEmerald
                : hitPct >= 35.0 ? ui.text : ui.gateAmber;
        String hitMain = hitPct != null ? NativeUsageFormat.percentage(hitPct) : "—";
        String hitSub = cachedIn != null && cachedIn > 0
                ? "命中 " + nbspCompact(cachedIn) + "\u00a0Token"
                : hitPct != null ? "暂无缓存读取命中" : "缓存读取 ÷ 总输入";
        View hitBar = hitPct != null ? new CacheHitBar(hitPct.doubleValue(), hitColor) : null;
        LinearLayout tileHit = buildMetricTile("缓存命中率", hitMain, hitColor, hitSub, hitBar);

        String savedMain = savedUsd != null
                ? (savedUsd >= 0.01 ? "省 " + NativeUsageFormat.usd(savedUsd) : NativeUsageFormat.usd(savedUsd))
                : "—";
        String savedSub = cacheWrite != null && cacheWrite > 0
                ? "写入缓存 " + nbspCompact(cacheWrite)
                : "命中免除重复计费";
        int savedColor = savedUsd != null && savedUsd >= 0.01 ? ui.okEmerald : (savedUsd != null ? ui.text : ui.muted);
        LinearLayout tileSaved = buildMetricTile("缓存节省 API 费", savedMain, savedColor, savedSub, null);

        LinearLayout gridRow2 = ui.row();
        LinearLayout.LayoutParams grid2Wrap = wrap();
        grid2Wrap.topMargin = ui.dp(8);
        LinearLayout.LayoutParams c3Lp = new LinearLayout.LayoutParams(0, -1, 1f);
        LinearLayout.LayoutParams c4Lp = new LinearLayout.LayoutParams(0, -1, 1f);
        c4Lp.setMarginStart(ui.dp(8));
        gridRow2.addView(tileHit, c3Lp);
        gridRow2.addView(tileSaved, c4Lp);
        card.addView(gridRow2, grid2Wrap);

        JSONArray byTool = analytics == null ? null : analytics.optJSONArray("by_tool");
        LinearLayout toolRows = ui.column();
        int addedTools = 0;
        for (String tool : new String[]{"codex", "claude", "antigravity"}) {
            JSONObject toolEntry = null;
            for (int i = 0; byTool != null && i < byTool.length(); i++) {
                JSONObject item = byTool.optJSONObject(i);
                if (item != null && tool.equals(item.optString("tool"))) {
                    toolEntry = item.optJSONObject(isToday ? "today" : "week");
                    break;
                }
            }
            Long tTok = toolEntry != null ? number(toolEntry, "total_tokens") : null;
            if (tTok == null) {
                for (ProviderCard pc : cards) {
                    if (tool.equals(pc.tool)) { tTok = fallbackToolTokens(pc, isToday); break; }
                }
            }
            if (tTok == null || tTok <= 0) continue;

            Double tUsd = toolEntry == null ? null : NativeUsageFormat.money(toolEntry.opt("estimated_usd"));
            Double tSaved = toolEntry == null ? null : NativeUsageFormat.money(toolEntry.opt("cache_saved_usd"));
            Double tHit = toolEntry == null ? null : NativeUsageFormat.percent(toolEntry.opt("cache_hit_percent"));
            Long tOut = number(toolEntry, "output_tokens");

            if (addedTools > 0) toolRows.addView(ui.space(12));
            LinearLayout top = ui.row();
            top.setGravity(Gravity.CENTER_VERTICAL);
            top.addView(ui.brand(tool, 18), new LinearLayout.LayoutParams(ui.dp(18), ui.dp(18)));
            String tLabel = "codex".equals(tool) ? "Codex" : "antigravity".equals(tool) ? "Antigravity" : "Claude Code";
            TextView nameView = ui.text(tLabel, 14f, true);
            LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(0, -2, 1f);
            nLp.setMarginStart(ui.dp(8));
            top.addView(nameView, nLp);

            String rightText = tUsd != null ? "≈ " + NativeUsageFormat.usd(tUsd) : nbspCompact(tTok) + "\u00a0Token";
            TextView rightVal = ui.tabular(rightText, 14.5f, true);
            rightVal.setGravity(Gravity.END);
            top.addView(rightVal);
            toolRows.addView(top, wrap());

            StringBuilder detail = new StringBuilder();
            detail.append(nbspCompact(tTok)).append("\u00a0Token");
            if (tHit != null) detail.append(" · 缓存命中 ").append(NativeUsageFormat.percentage(tHit));
            if (tSaved != null && tSaved >= 0.01) detail.append(" · 省 ").append(NativeUsageFormat.usd(tSaved));
            else if (tOut != null && tOut > 0) detail.append(" · 输出 ").append(nbspCompact(tOut));

            TextView subLine = ui.text(detail.toString(), 12f, false);
            ui.applyTabular(subLine);
            subLine.setTextColor(ui.muted);
            LinearLayout.LayoutParams subLp = wrap();
            subLp.topMargin = ui.dp(3);
            subLp.setMarginStart(ui.dp(26));
            toolRows.addView(subLine, subLp);
            addedTools++;
        }

        if (addedTools > 0) {
            View divider = new View(ui.activity);
            divider.setBackgroundColor(ui.line);
            LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(-1, Math.max(1, ui.dp(0.7f)));
            divLp.topMargin = ui.dp(15);
            divLp.bottomMargin = ui.dp(13);
            card.addView(divider, divLp);
            card.addView(toolRows, wrap());
        }

        tokenOverviewSection.addView(card, cardLp);
    }

    private LinearLayout buildMetricTile(String label, String mainValue, int valueColor, String subText, View progressBar) {
        LinearLayout tile = ui.column();
        int fill = NativeUi.withAlpha(ui.soft, ui.dark ? 115 : 145);
        tile.setBackground(ui.rounded(fill, 14));
        tile.setPadding(ui.dp(12), ui.dp(11), ui.dp(12), ui.dp(11));

        TextView lbl = ui.text(label, 12f, false);
        lbl.setTextColor(ui.muted);
        lbl.setSingleLine(true);
        lbl.setEllipsize(TextUtils.TruncateAt.END);
        tile.addView(lbl, wrap());

        tile.addView(ui.space(5));
        TextView val = ui.tabular(mainValue, 20f, true);
        val.setTextColor(valueColor);
        val.setSingleLine(true);
        val.setEllipsize(TextUtils.TruncateAt.END);
        tile.addView(val, wrap());

        if (progressBar != null) {
            LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(-1, ui.dp(5));
            barLp.topMargin = ui.dp(6);
            barLp.bottomMargin = ui.dp(2);
            tile.addView(progressBar, barLp);
        }

        tile.addView(ui.space(4));
        TextView sub = ui.text(subText, 11.2f, false);
        ui.applyTabular(sub);
        sub.setTextColor(ui.muted);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        tile.addView(sub, wrap());
        return tile;
    }

    private LinearLayout buildAnalyticsWindowSwitcher() {
        LinearLayout pill = ui.row();
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setBackground(ui.bordered(ui.bg, 12));
        pill.setPadding(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3));
        String current = NativeUsageSelectionPolicy.analyticsWindow(analyticsWindow);
        String[][] opts = {{"week", "近 7 天"}, {"today", "今日"}};
        for (int i = 0; i < opts.length; i++) {
            final String key = opts[i][0];
            final String label = opts[i][1];
            boolean active = key.equals(current);
            TextView tab = ui.text(label, 12f, active);
            tab.setSingleLine(true);
            tab.setGravity(Gravity.CENTER);
            tab.setTextColor(active ? ui.text : ui.muted);
            tab.setPadding(ui.dp(10), ui.dp(4), ui.dp(10), ui.dp(4));
            tab.setBackground(active ? ui.rounded(ui.soft, 9) : ui.ripple(Color.TRANSPARENT, 9));
            tab.setClickable(true);
            tab.setFocusable(true);
            tab.setContentDescription("切换查看 " + label);
            tab.setAccessibilityDelegate(NativeUi.buttonAccessibility());
            tab.setOnClickListener(v -> {
                if (!key.equals(analyticsWindow)) {
                    ui.tickHaptic(v);
                    analyticsWindow = key;
                    persistAnalyticsWindow(key);
                    renderTokenOverview();
                    updateTopSplitSummary(System.currentTimeMillis());
                    updateSectionVisibility();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            if (i > 0) lp.setMarginStart(ui.dp(2));
            pill.addView(tab, lp);
        }
        return pill;
    }

    private final class CacheHitBar extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final float fraction;
        private final int barColor;

        CacheHitBar(double percent, int barColor) {
            super(ui.activity);
            this.fraction = (float) Math.max(0.0, Math.min(1.0, percent / 100.0));
            this.barColor = barColor;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;
            float r = h / 2f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(ui.line);
            rect.set(0f, 0f, w, h);
            canvas.drawRoundRect(rect, r, r, paint);
            if (fraction > 0f) {
                paint.setColor(barColor);
                float fillW = Math.max(h, w * fraction);
                rect.set(0f, 0f, Math.min(w, fillW), h);
                canvas.drawRoundRect(rect, r, r, paint);
            }
        }
    }

    private void updateSectionVisibility() {
        boolean official = false, local = false;
        for (ProviderCard card : cards) {
            official |= card.quotaView.getVisibility() == View.VISIBLE;
            local |= card.view.getVisibility() == View.VISIBLE;
        }
        boolean quotaMode = !"tokens".equals(usageTab);
        boolean hasTokenOverview = tokenOverviewSection != null && tokenOverviewSection.getChildCount() > 0;
        boolean hasProjects = projectSection != null && projectSection.getChildCount() > 0;
        boolean hasAnyTokenContent = hasTokenOverview || hasProjects || local;

        if (officialEmptyCard != null) {
            officialEmptyCard.setVisibility(quotaMode && !official && summary != null ? View.VISIBLE : View.GONE);
        }
        officialSection.setVisibility(quotaMode && (official || summary != null) ? View.VISIBLE : View.GONE);

        if (tokenOverviewSection != null) {
            tokenOverviewSection.setVisibility(!quotaMode && hasTokenOverview ? View.VISIBLE : View.GONE);
        }
        if (projectSection != null) {
            projectSection.setVisibility(!quotaMode && hasProjects ? View.VISIBLE : View.GONE);
            LinearLayout.LayoutParams pLp = (LinearLayout.LayoutParams) projectSection.getLayoutParams();
            int pGap = !quotaMode && hasProjects && hasTokenOverview ? ui.dp(28) : 0;
            if (pLp.topMargin != pGap) { pLp.topMargin = pGap; projectSection.setLayoutParams(pLp); }
        }
        localSection.setVisibility(!quotaMode && local ? View.VISIBLE : View.GONE);
        LinearLayout.LayoutParams spacing = (LinearLayout.LayoutParams) localSection.getLayoutParams();
        int gap = !quotaMode && local && (hasTokenOverview || hasProjects) ? ui.dp(28) : 0;
        if (spacing.topMargin != gap) { spacing.topMargin = gap; localSection.setLayoutParams(spacing); }

        if (tokensEmptyCard != null) {
            tokensEmptyCard.setVisibility(!quotaMode && !hasAnyTokenContent && summary != null ? View.VISIBLE : View.GONE);
        }
    }
    private void updateStatus() {
        boolean anyVisible = officialSection.getVisibility() == View.VISIBLE
                || (tokenOverviewSection != null && tokenOverviewSection.getVisibility() == View.VISIBLE)
                || (projectSection != null && projectSection.getVisibility() == View.VISIBLE)
                || localSection.getVisibility() == View.VISIBLE
                || (tokensEmptyCard != null && tokensEmptyCard.getVisibility() == View.VISIBLE);
        String text = failed ? summary == null ? "暂时无法读取用量" : "连接暂不可用，显示上次记录"
                : busy ? "正在读取用量" : summary == null ? "等待用量记录"
                : !anyVisible ? "暂无可用用量记录" : "";
        setText(status, text); status.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE); status.setTextColor(failed ? ui.warning : ui.muted);
        refresh.setEnabled(!busy); refresh.setAlpha(busy ? .55f : 1f); setText(refresh, busy ? "正在更新" : "刷新用量");
    }

    private void renderProjectAttribution() {
        projectSection.removeAllViews();
        JSONObject attr = summary == null ? null : summary.optJSONObject("project_attribution");
        JSONArray projects = attr == null ? null : attr.optJSONArray("projects");
        if (projects == null || projects.length() == 0) {
            projectSection.setVisibility(View.GONE);
            return;
        }
        LinearLayout headerRow = ui.row();
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = ui.heading("项目消耗归因", 20);
        headerRow.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        TextView helpBtn = ui.quietButton("说明", () -> help.show(
                "项目消耗归因",
                "按北京时间统计最近 7 天及今日各项目已采集对话的 Token 消耗排行与工具构成\n\n"
                        + "占比分母为最近 7 天全部已采集 Token 总量（含已不在活跃任务列表中的历史对话），因此各项目占比之和可能小于 100%\n\n"
                        + "隐私边界：用量账本仅存储去标识化的单向会话哈希与数值，不落盘任何目录路径；项目名称仅在展示时与当前工作台任务摘要做内存关联"));
        helpBtn.setTextSize(13f);
        helpBtn.setTypeface(ui.regular);
        helpBtn.setMinHeight(ui.dp(32));
        helpBtn.setPaddingRelative(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4));
        headerRow.addView(helpBtn);
        projectSection.addView(headerRow, wrap());

        LinearLayout card = ui.card();
        card.setPadding(ui.dp(20), ui.dp(18), ui.dp(20), ui.dp(18));
        card.setBackground(ui.specularCard(ui.surface, NativeUi.CARD_RADIUS, 0, false));
        LinearLayout.LayoutParams cardLp = wrap();
        cardLp.topMargin = ui.dp(16);

        Long totalWeek = number(attr, "total_week_tokens");
        Long totalToday = number(attr, "total_today_tokens");
        TextView subHeader = ui.text(
                "近 7 天总计 " + nbspCompact(totalWeek) + "\u00a0Token"
                        + (totalToday != null && totalToday > 0 ? " · 今日 " + nbspCompact(totalToday) : ""),
                12.5f);
        ui.applyTabular(subHeader);
        subHeader.setTextColor(ui.muted);
        card.addView(subHeader, wrap());

        int limit = Math.min(projects.length(), 8);
        long maxWeekTok = 1L;
        for (int i = 0; i < limit; i++) {
            JSONObject candidate = projects.optJSONObject(i);
            if (candidate != null) maxWeekTok = Math.max(maxWeekTok, candidate.optLong("week_tokens", 0L));
        }
        for (int i = 0; i < limit; i++) {
            JSONObject item = projects.optJSONObject(i);
            if (item == null) continue;
            String projName = LivePresentation.clean(item.optString("project", ""), 64);
            if (projName.isEmpty()) continue;
            long weekTok = item.optLong("week_tokens", 0L);
            long todayTok = item.optLong("today_tokens", 0L);
            double sharePct = item.optDouble("share_percent", 0.0);
            int taskCount = item.optInt("task_count", 0);
            Double weekUsd = NativeUsageFormat.money(item.opt("week_usd"));
            Double projHit = NativeUsageFormat.percent(item.opt("cache_hit_percent"));

            card.addView(ui.space(i == 0 ? 16 : 18));

            LinearLayout topLine = ui.row();
            topLine.setGravity(Gravity.CENTER_VERTICAL);
            TextView nameView = ui.text(projName, 14.5f, true);
            nameView.setSingleLine(true);
            nameView.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(0, -2, 1);
            nameLp.setMarginEnd(ui.dp(10));
            topLine.addView(nameView, nameLp);

            if (weekUsd != null && weekUsd > 0) {
                TextView usdTag = ui.tabular("≈ " + NativeUsageFormat.usd(weekUsd), 13.5f, true);
                usdTag.setTextColor(ui.accent);
                LinearLayout.LayoutParams uLp = new LinearLayout.LayoutParams(-2, -2);
                uLp.setMarginEnd(ui.dp(8));
                topLine.addView(usdTag, uLp);
            }
            TextView shareView = ui.tabular(NativeUsageFormat.percentage(Double.valueOf(sharePct)), 15, true);
            shareView.setGravity(Gravity.END);
            topLine.addView(shareView);
            card.addView(topLine, wrap());

            JSONArray byTool = item.optJSONArray("by_tool");
            card.addView(ui.space(7));
            double relativeBarPct = Math.max(4.0, Math.min(100.0, ((double) weekTok / (double) maxWeekTok) * 100.0));
            ProjectToolBar bar = new ProjectToolBar(byTool, relativeBarPct);
            card.addView(bar, new LinearLayout.LayoutParams(-1, ui.dp(7)));

            card.addView(ui.space(6));
            StringBuilder meta = new StringBuilder();
            meta.append("近 7 天 ").append(nbspCompact(Long.valueOf(weekTok)));
            if (projHit != null) meta.append(" · 命中 ").append(NativeUsageFormat.percentage(projHit));
            if (todayTok > 0) meta.append(" · 今日 ").append(nbspCompact(Long.valueOf(todayTok)));
            if (taskCount > 0) meta.append(" · ").append(taskCount).append("\u00a0个对话");
            if (byTool != null && byTool.length() > 0) {
                meta.append("  (");
                int shownTools = 0;
                for (int tIdx = 0; tIdx < Math.min(byTool.length(), 3); tIdx++) {
                    JSONObject tb = byTool.optJSONObject(tIdx);
                    if (tb == null) continue;
                    String tName = tb.optString("tool", "");
                    long tWeek = tb.optLong("week_tokens", 0L);
                    if (tWeek <= 0) continue;
                    if (shownTools > 0) meta.append(" / ");
                    String shortLabel = "codex".equals(tName) ? "Codex" : "antigravity".equals(tName) ? "AGY" : "Claude";
                    meta.append(shortLabel).append('\u00a0').append(nbspCompact(Long.valueOf(tWeek)));
                    shownTools++;
                }
                meta.append(')');
            }
            TextView metaView = ui.text(meta.toString(), 12f);
            ui.applyTabular(metaView);
            metaView.setTextColor(ui.muted);
            card.addView(metaView, wrap());
        }
        projectSection.addView(card, cardLp);
    }

    private static String nbspCompact(Long value) {
        return NativeUsageFormat.compact(value).replace(' ', '\u00a0');
    }

    private final class ProjectToolBar extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final int[] colors;
        private final float[] weights;
        private final float fillFraction;

        ProjectToolBar(JSONArray byTool, double sharePercent) {
            super(ui.activity);
            this.fillFraction = (float) Math.max(0.04, Math.min(1.0, sharePercent / 100.0));
            int n = byTool == null ? 0 : Math.min(byTool.length(), 4);
            List<Integer> cList = new ArrayList<>();
            List<Float> wList = new ArrayList<>();
            float sum = 0f;
            for (int i = 0; i < n; i++) {
                JSONObject tb = byTool.optJSONObject(i);
                if (tb == null) continue;
                long tok = tb.optLong("week_tokens", 0L);
                if (tok <= 0) continue;
                cList.add(Integer.valueOf(ui.toolAccent(tb.optString("tool", "claude"))));
                wList.add(Float.valueOf((float) tok));
                sum += (float) tok;
            }
            if (cList.isEmpty() || sum <= 0f) {
                colors = new int[]{ui.accent};
                weights = new float[]{1f};
            } else {
                colors = new int[cList.size()];
                weights = new float[wList.size()];
                for (int i = 0; i < cList.size(); i++) {
                    colors[i] = cList.get(i).intValue();
                    weights[i] = wList.get(i).floatValue() / sum;
                }
            }
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;
            float r = h / 2f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(ui.soft);
            rect.set(0f, 0f, w, h);
            canvas.drawRoundRect(rect, r, r, paint);

            float activeW = Math.max(h, w * fillFraction);
            float gap = colors.length > 1 ? Math.max(1.5f, ui.dp(1.5f)) : 0f;
            float avail = Math.max(2f, activeW - gap * (colors.length - 1));
            float x = 0f;
            for (int i = 0; i < colors.length; i++) {
                float segW = avail * weights[i];
                paint.setColor(colors[i]);
                rect.set(x, 0f, Math.min(activeW, x + segW), h);
                canvas.drawRoundRect(rect, r, r, paint);
                x += segW + gap;
            }
        }
    }
    private final class ProviderCard {
        final String tool;
        final LinearLayout view = ui.column(), quotaView = ui.card(), chartArea = ui.column(), modelArea = ui.column(), quotaArea = ui.column();
        final JSONObject data; final Selection state;
        final TextView caption = ui.text("", 13), amount = ui.tabular("—", 26, true), unit = ui.text("Token", 13);
        final Map<String, Long> history = new LinkedHashMap<>();
        final Map<String, JSONObject> modelHistory = new LinkedHashMap<>();
        final List<Source> sources = new ArrayList<>();
        String modelsDay = "";
        long nextQuotaExpiry = Long.MAX_VALUE;
        LocalDate start, today, displayedWeek, displayedDay; boolean hasHistory, hasRecordedHistory; TextView weekName;
        ProviderCard(String tool, JSONObject data) {
            this.tool = tool; this.data = data; Selection found = selections.get(tool);
            int brandTint = ui.toolAccent(tool);
            quotaView.setPadding(ui.dp(20), ui.dp(18), ui.dp(20), ui.dp(18));
            quotaView.setBackground(ui.specularCard(ui.surface, NativeUi.CARD_RADIUS, 0, false));
            view.setPadding(ui.dp(20), ui.dp(18), ui.dp(20), ui.dp(18));
            view.setBackground(ui.specularCard(ui.surface, NativeUi.CARD_RADIUS, 0, false));
            if (found == null) {
                found = new Selection();
                found.saved.windowMode = preferredWindowMode(tool);
                selections.put(tool, found);
            }
            state = found; today = NativeUsagePresentation.today(System.currentTimeMillis()); start = today;
            JSONObject series = data == null ? null : data.optJSONObject("history");
            if (series != null) {
                LocalDate lower = NativeUsagePresentation.date(series.optString("start_day"));
                LocalDate upper = NativeUsagePresentation.date(series.optString("end_day"));
                hasHistory = lower != null && upper != null && !lower.isAfter(upper) && !lower.isAfter(today);
                if (hasHistory) {
                    start = lower.isBefore(today.minusDays(89)) ? today.minusDays(89) : lower;
                    JSONArray days = series.optJSONArray("days");
                    for (int i = 0; days != null && i < Math.min(days.length(), 90); i++) {
                        JSONObject day = days.optJSONObject(i); if (day == null) continue;
                        LocalDate date = NativeUsagePresentation.date(day.optString("day"));
                        if (date != null && !date.isBefore(start) && !date.isAfter(today) && !date.isAfter(upper)) {
                            history.put(date.toString(), "unavailable".equals(day.optString("coverage")) ? null : number(day, "tokens"));
                            modelHistory.put(date.toString(), day);
                        }
                    }
                }
            }
            for (Long recorded : history.values()) if (recorded != null) { hasRecordedHistory = true; break; }
            quotaView.addView(providerHeading(tool, "官方额度说明"), wrap()); quotaView.addView(quotaArea, wrap());
            view.addView(providerHeading(tool, "本地使用说明"), wrap()); view.addView(ui.space(16));
            caption.setTextColor(ui.muted); unit.setTextColor(ui.muted);
            // Let long totals wrap at the user's font scale instead of shrinking the main number.
            view.addView(caption, wrap()); view.addView(ui.space(12)); view.addView(amount, wrap()); view.addView(ui.space(8)); view.addView(unit, wrap());
            view.addView(ui.space(20)); view.addView(chartArea, wrap()); renderWeek();
            view.addView(modelArea, wrap()); view.setVisibility(hasRecordedHistory ? View.VISIBLE : View.GONE);
            renderQuotas();
        }
        private LinearLayout providerHeading(String tool, String description) {
            LinearLayout heading = ui.row();
            heading.addView(ui.brand(tool, 22), new LinearLayout.LayoutParams(ui.dp(22), ui.dp(22)));
            TextView name = ui.heading("codex".equals(tool) ? "Codex" : "antigravity".equals(tool) ? "Antigravity" : "Claude Code", 17);
            LinearLayout.LayoutParams words = new LinearLayout.LayoutParams(0, -2, 1); words.setMarginStart(ui.dp(10)); heading.addView(name, words);
            TextView details = ui.quietButton("说明",
                    () -> help.show(name.getText().toString(), providerHelp(tool, data, findSource(state.saved.source))));
            details.setTextSize(13f);
            details.setTypeface(ui.regular);
            details.setMinHeight(ui.dp(32));
            details.setPaddingRelative(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4));
            details.setContentDescription("查看" + name.getText() + description);
            heading.addView(details);
            return heading;
        }
        private void renderWeek() {
            chartArea.removeAllViews(); today = NativeUsagePresentation.today(System.currentTimeMillis());
            NativeUsageSelectionPolicy.Calendar calendar = NativeUsageSelectionPolicy.calendar(state.saved, start, today, hasHistory);
            displayedWeek = calendar.week; displayedDay = calendar.day;
            LinearLayout nav = ui.row();
            View previous = ui.iconButton("back", "查看上一周", () -> moveWeek(-1));
            previous.setEnabled(displayedWeek.isAfter(NativeUsagePresentation.monday(start))); previous.setAlpha(previous.isEnabled() ? 1f : .3f); nav.addView(previous);
            weekName = ui.text("", 14); weekName.setTypeface(ui.medium); weekName.setTextColor(ui.muted); weekName.setGravity(Gravity.CENTER); weekName.setMinHeight(ui.dp(48));
            weekName.setBackground(ui.ripple(android.graphics.Color.TRANSPARENT, 12)); weekName.setFocusable(true); weekName.setClickable(true);
            weekName.setAccessibilityDelegate(NativeUi.buttonAccessibility()); weekName.setContentDescription("返回本周");
            weekName.setOnClickListener(v -> { LocalDate current = NativeUsagePresentation.today(System.currentTimeMillis()); state.saved.week = NativeUsagePresentation.monday(current); state.saved.day = current; renderWeek(); });
            nav.addView(weekName, new LinearLayout.LayoutParams(0, -2, 1));
            View next = ui.iconButton("chevron", "查看下一周", () -> moveWeek(1));
            next.setEnabled(displayedWeek.isBefore(NativeUsagePresentation.monday(today))); next.setAlpha(next.isEnabled() ? 1f : .3f); nav.addView(next);
            chartArea.addView(nav, wrap());
            Long[] amounts = new Long[7]; for (int i = 0; i < 7; i++) amounts[i] = history.get(displayedWeek.plusDays(i).toString());
            chartArea.addView(new NativeUsageChart(ui, displayedWeek, amounts, start, today, displayedDay, day -> { state.saved.week = displayedWeek; state.saved.day = day; displayedDay = day; updateAmount(System.currentTimeMillis()); }), wrap());
            updateAmount(System.currentTimeMillis());
        }
        private void moveWeek(int delta) { state.saved.week = displayedWeek.plusWeeks(delta); state.saved.day = null; renderWeek(); }
        void updateAmount(long now) {
            LocalDate current = NativeUsagePresentation.today(now);
            setText(caption, displayedDay.equals(current) ? "今日已记录" : NativeUsagePresentation.shortDay(displayedDay) + " 已记录");
            Long tokens = history.get(displayedDay.toString()); setText(amount, NativeUsagePresentation.exact(tokens));
            setText(unit, tokens != null ? "Token" : !hasHistory && busy ? "正在读取历史" : "暂无可用记录");
            if (weekName != null) setText(weekName, (displayedWeek.equals(NativeUsagePresentation.monday(current)) ? "本周 · " : "") + NativeUsagePresentation.range(displayedWeek));
            renderModels();
        }
        private void renderModels() {
            String dayKey = displayedDay.toString(); if (dayKey.equals(modelsDay)) return;
            modelsDay = dayKey; modelArea.removeAllViews();
            JSONObject day = modelHistory.get(dayKey); JSONArray models = day == null ? null : day.optJSONArray("models");
            int count = models == null ? 0 : models.length();
            if (count == 0 || count > 100) { modelArea.setVisibility(View.GONE); return; }
            String[] names = new String[count]; Long[] values = new Long[count];
            for (int i = 0; i < count; i++) {
                JSONObject model = models.optJSONObject(i); if (model == null) continue;
                names[i] = model.optString("model", ""); values[i] = number(model, "tokens");
            }
            NativeUsagePresentation.ModelShare[] shares = NativeUsagePresentation.modelShares(names, values,
                    number(day, "unknown_model_tokens"), history.get(dayKey));
            modelArea.setVisibility(shares.length == 0 ? View.GONE : View.VISIBLE); if (shares.length == 0) return;
            modelArea.addView(ui.space(24)); TextView modelTitle = ui.heading("模型 Token 占比", 16);
            modelTitle.setContentDescription("模型构成 · 所选日期各模型占已采集 Token 总量的比例，其他模型也计入分母，不是官方额度消耗比例");
            modelArea.addView(modelTitle, wrap());
            Map<String, String> variantNotes = NativeUsagePresentation.modelVariantNotes(shares);
            for (NativeUsagePresentation.ModelShare share : shares) {
                modelArea.addView(ui.space(18)); LinearLayout row = ui.row(); row.setGravity(Gravity.TOP);
                TextView name = ui.text(share.displayName, 14);
                LinearLayout.LayoutParams modelName = new LinearLayout.LayoutParams(0, -2, 1); modelName.setMarginEnd(ui.dp(12)); row.addView(name, modelName);
                TextView proportion = ui.tabular(NativeUsageFormat.percentage(share.percent), 15, true); proportion.setGravity(Gravity.END); row.addView(proportion);
                modelArea.addView(row, wrap()); modelArea.addView(ui.space(6));
                String detail = NativeUsageFormat.exact(share.tokens) + " Token";
                if (variantNotes.containsKey(share.model)) detail += " · " + variantNotes.get(share.model);
                TextView total = ui.text(detail, 12.5f); ui.applyTabular(total); total.setTextColor(ui.muted); modelArea.addView(total, wrap());
            }
        }
        private void collectSources(long now) {
            sources.clear(); nextQuotaExpiry = Long.MAX_VALUE;
            Map<String, Source> found = new LinkedHashMap<>(); JSONArray windows = data == null ? null : data.optJSONArray("quotas");
            for (int i = 0; windows != null && i < Math.min(windows.length(), 200); i++) {
                JSONObject quota = windows.optJSONObject(i); if (quota == null) continue;
                long reset = NativeUsageFormat.epochMillis(quota.opt("resets_at"));
                if (!NativeUsagePresentation.quotaVisible(NativeUsageFormat.percent(quota.opt("remaining_percent")),
                        NativeUsageFormat.percent(quota.opt("used_percent")), reset, now)) continue;
                nextQuotaExpiry = NativeUsagePresentation.nextQuotaExpiry(nextQuotaExpiry, reset, now);
                String id = quota.optString("source_device_id").trim();
                // Missing source identity cannot authorize merging by a display name.
                String key = id.isEmpty() ? "unknown:" + quota.optString("key") + ":" + i : "device:" + id;
                Source source = found.get(key);
                if (source == null) { String name = quota.optString("source_name").trim(); source = new Source(key, name.isEmpty() ? "来源未命名" : name); found.put(key, source); }
                source.windows.add(quota);
            }
            sources.addAll(found.values());
            String[] available = new String[sources.size()]; Source best = null;
            for (int index = 0; index < sources.size(); index++) {
                Source item = sources.get(index); available[index] = item.key;
                if (best == null || sourceScore(item, now) > sourceScore(best, now)) best = item;
            }
            String next = NativeUsageSelectionPolicy.sourceAfterSnapshot(state.saved.source, available, best == null ? "" : best.key, summary != null);
            if (!next.equals(state.saved.source) || sources.size() <= 1) state.pickerOpen = false;
            state.saved.source = next;
        }
        private long sourceScore(Source source, long now) {
            long best = 0;
            for (JSONObject quota : source.windows) best = Math.max(best, quotaRank(quota, now) * 100000000000000L + NativeApi.time(quota.optString("observed_at")));
            return best;
        }
        private Source findSource(String key) { for (Source source : sources) if (source.key.equals(key)) return source; return null; }
        void updateQuotas(long now) { if (now >= nextQuotaExpiry) renderQuotas(now); }
        private void renderQuotas() { renderQuotas(System.currentTimeMillis()); }
        private void renderQuotas(long now) {
            collectSources(now);
            for (int i = quotas.size() - 1; i >= 0; i--) if (quotas.get(i).owner == this) quotas.remove(i);
            quotaArea.removeAllViews(); Source source = findSource(state.saved.source);
            if (source == null) {
                String fallback = emptyQuotaNote(tool, hasRecordedHistory);
                quotaView.setVisibility(fallback.isEmpty() ? View.GONE : View.VISIBLE);
                if (!fallback.isEmpty()) {
                    quotaArea.addView(ui.space(12));
                    TextView note = ui.text(fallback, 13);
                    note.setTextColor(ui.muted);
                    quotaArea.addView(note, wrap());
                }
                return;
            }
            quotaView.setVisibility(View.VISIBLE);
            List<JSONObject> allWindows = visibleWindows(source, now);
            if ("antigravity".equals(tool)) {
                allWindows.sort((a, b) -> Integer.compare(antigravityBucketOrder(a), antigravityBucketOrder(b)));
            }
            long[] windowMins = new long[allWindows.size()];
            for (int i = 0; i < allWindows.size(); i++) windowMins[i] = allWindows.get(i).optLong("window_minutes");
            boolean dualHorizons = "antigravity".equals(tool) && NativeUsageSelectionPolicy.hasDualHorizons(windowMins);

            if (source != null) {
                LinearLayout choices = ui.column(); choices.setVisibility(state.pickerOpen ? View.VISIBLE : View.GONE);
                TextView choose = ui.quietButton("来源 · " + source.name + (sources.size() > 1 ? "  ▾" : ""),
                        () -> { if (sources.size() > 1) { state.pickerOpen = !state.pickerOpen; choices.setVisibility(state.pickerOpen ? View.VISIBLE : View.GONE); } else help.show("额度来源", source.name + "\n\n额度来自这台电脑登录的账号\n不同电脑的百分比不合并\n\n" + windowsHelp(source)); });
                choose.setTextSize(13); choose.setGravity(Gravity.START | Gravity.CENTER_VERTICAL); choose.setPadding(0, ui.dp(8), 0, ui.dp(8));
                if (dualHorizons && sources.size() <= 1) {
                    LinearLayout topRow = ui.row();
                    topRow.setGravity(Gravity.CENTER_VERTICAL);
                    topRow.addView(choose, new LinearLayout.LayoutParams(0, -2, 1));
                    LinearLayout switcher = buildHorizonSwitcher();
                    LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(-2, -2);
                    swLp.setMarginStart(ui.dp(8));
                    topRow.addView(switcher, swLp);
                    quotaArea.addView(topRow, wrap());
                } else {
                    quotaArea.addView(choose, wrap());
                }
                if (sources.size() > 1) for (Source item : sources) {
                    TextView choice = ui.quietButton((item.key.equals(state.saved.source) ? "✓  " : "") + item.name,
                            () -> { state.saved.source = item.key; state.pickerOpen = false; renderQuotas(); });
                    choice.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                    if (item.key.equals(state.saved.source)) { choice.setTextColor(ui.accent); choice.setBackground(ui.ripple(ui.soft, 10)); }
                    choices.addView(choice, wrap());
                }
                quotaArea.addView(choices, wrap());
                if (dualHorizons && sources.size() > 1) {
                    quotaArea.addView(ui.space(8));
                    quotaArea.addView(buildHorizonSwitcher(), new LinearLayout.LayoutParams(-2, -2));
                }
                quotaArea.addView(ui.space(12));
            }
            List<JSONObject> windows = new ArrayList<>();
            if (dualHorizons) {
                for (JSONObject w : allWindows) {
                    if (NativeUsageSelectionPolicy.matchesHorizon(w.optLong("window_minutes"), state.saved.windowMode)) {
                        windows.add(w);
                    }
                }
            }
            if (windows.isEmpty()) windows = allWindows;
            for (int i = 0; i < windows.size(); i++) {
                if (i > 0) quotaArea.addView(ui.space(24));
                QuotaRow row = new QuotaRow(this, quotaLabel(windows.get(i)), windows.get(i));
                quotaArea.addView(row.view, wrap()); quotas.add(row); row.update(now);
            }
        }
        private LinearLayout buildHorizonSwitcher() {
            LinearLayout pill = ui.row();
            pill.setGravity(Gravity.CENTER_VERTICAL);
            pill.setBackground(ui.bordered(ui.bg, 12));
            pill.setPadding(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3));
            String current = NativeUsageSelectionPolicy.windowMode(state.saved.windowMode);
            String[][] tabs = {{"5h", "5 小时"}, {"weekly", "周额度"}};
            for (int i = 0; i < tabs.length; i++) {
                final String key = tabs[i][0];
                final String text = tabs[i][1];
                boolean active = key.equals(current);
                TextView tab = ui.text(text, 12, active);
                tab.setSingleLine(true);
                tab.setGravity(Gravity.CENTER);
                tab.setTextColor(active ? ui.text : ui.muted);
                tab.setPadding(ui.dp(11), ui.dp(5), ui.dp(11), ui.dp(5));
                tab.setBackground(active ? ui.rounded(ui.soft, 9) : ui.ripple(android.graphics.Color.TRANSPARENT, 9));
                tab.setClickable(true);
                tab.setFocusable(true);
                tab.setContentDescription("切换查看 " + text);
                tab.setAccessibilityDelegate(NativeUi.buttonAccessibility());
                tab.setOnClickListener(v -> {
                    if (!key.equals(state.saved.windowMode)) {
                        ui.tickHaptic(v);
                        state.saved.windowMode = key;
                        persistWindowMode(tool, key);
                        renderQuotas();
                    }
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                if (i > 0) lp.setMarginStart(ui.dp(2));
                pill.addView(tab, lp);
            }
            return pill;
        }
    }
    private static int antigravityBucketOrder(JSONObject quota) {
        String label = quota == null ? "" : quota.optString("bucket_label", "");
        if (label.startsWith("Gemini")) return 0;
        if (label.startsWith("Claude")) return 1;
        return 2;
    }
    private List<JSONObject> visibleWindows(Source source, long now) {
        Map<String, JSONObject> best = new LinkedHashMap<>(); int ordinal = 0;
        if (source != null) for (JSONObject candidate : source.windows) {
            if (!NativeUsagePresentation.quotaVisible(NativeUsageFormat.percent(candidate.opt("remaining_percent")),
                    NativeUsageFormat.percent(candidate.opt("used_percent")), NativeUsageFormat.epochMillis(candidate.opt("resets_at")), now)) continue;
            // Same-duration windows from different model/usage buckets are independent.
            String bucket = candidate.optString("bucket_id").trim(), key = candidate.optString("key").trim();
            String identity = NativeUsagePresentation.quotaIdentity(bucket, key, candidate.optLong("window_minutes"), ordinal);
            ordinal++; JSONObject previous = best.get(identity);
            if (previous == null || quotaRank(candidate, now) > quotaRank(previous, now)
                    || quotaRank(candidate, now) == quotaRank(previous, now) && NativeApi.time(candidate.optString("observed_at")) > NativeApi.time(previous.optString("observed_at"))) best.put(identity, candidate);
        }
        return new ArrayList<>(best.values());
    }
    private String quotaLabel(JSONObject data) {
        String model = data.opt("model") instanceof String ? LivePresentation.clean(data.optString("model"), 120) : "";
        String bucket = data.opt("bucket_label") instanceof String ? LivePresentation.clean(data.optString("bucket_label"), 120) : "";
        String label = NativeUsageFormat.window(data.optLong("window_minutes"), "额度窗口");
        // The provider's meter label is presentation only; it never infers a model identity.
        String name = NativeUsageFormat.modelName(bucket.isEmpty() ? model : bucket);
        return name.isEmpty() ? label : name + " · " + label;
    }
    private int quotaRank(JSONObject data, long now) {
        Double left = NativeUsageFormat.percent(data.opt("remaining_percent")), used = NativeUsageFormat.percent(data.opt("used_percent"));
        return NativeUsagePresentation.quotaRank(left != null || used != null, stale(data, now), NativeUsageFormat.epochMillis(data.opt("resets_at")), now);
    }
    private boolean stale(JSONObject data, long now) {
        return failed || data.optBoolean("stale", true) || !UsageAlertPolicy.observationFresh(NativeApi.time(data.optString("observed_at")), now);
    }
    private String windowsHelp(Source source) {
        StringBuilder message = new StringBuilder("各窗口分别计量，不能合并为一个余额\n"); long now = System.currentTimeMillis();
        for (JSONObject window : visibleWindows(source, now)) {
            long reset = NativeUsageFormat.epochMillis(window.opt("resets_at")); boolean old = stale(window, now);
            Double wLeft = NativeUsageFormat.percent(window.opt("remaining_percent"));
            Double wUsed = NativeUsageFormat.percent(window.opt("used_percent"));
            NativeUsageFormat.QuotaPace wPace = NativeUsageFormat.computePace(wLeft, wUsed, window.optLong("window_minutes"), reset, now, old);
            message.append("\n").append(quotaLabel(window)).append("\n")
                    .append(NativeUsageFormat.remaining(wLeft, wUsed, old, reset, now)).append("\n")
                    .append(NativeUsageFormat.reset(reset, now, old));
            if (!wPace.label.isEmpty()) message.append("\n").append(wPace.label);
            String at = readableTime(window.optString("observed_at")); if (!at.isEmpty()) message.append("\n记录于 ").append(at);
            message.append("\n");
        }
        return message.toString();
    }
    private final class QuotaRow {
        final ProviderCard owner; final LinearLayout view = ui.column(); final TextView title, remaining, reset, paceLabel; final Meter meter;
        final JSONObject data; final String label;
        QuotaRow(ProviderCard owner, String label, JSONObject data) {
            this.owner = owner; this.label = label; this.data = data;
            title = ui.text(label, 14); title.setTypeface(ui.medium);
            remaining = ui.text("", 25, true); ui.applyTabular(remaining);
            view.addView(title, wrap()); view.addView(ui.space(10)); view.addView(remaining, wrap());
            view.addView(ui.space(9)); meter = new Meter(ui.toolAccent(owner.tool)); view.addView(meter, new LinearLayout.LayoutParams(-1, ui.dp(12)));
            view.addView(ui.space(9));
            LinearLayout metaRow = ui.row();
            reset = ui.text("", 12.5f); ui.applyTabular(reset); reset.setTextColor(ui.muted);
            metaRow.addView(reset, new LinearLayout.LayoutParams(0, -2, 1));
            paceLabel = ui.text("", 12); paceLabel.setTypeface(ui.medium); paceLabel.setGravity(Gravity.END);
            LinearLayout.LayoutParams paceParams = new LinearLayout.LayoutParams(-2, -2);
            paceParams.setMarginStart(ui.dp(10));
            metaRow.addView(paceLabel, paceParams);
            view.addView(metaRow, wrap());
        }
        void update(long now) {
            if (data == null) { view.setVisibility(View.GONE); return; }
            long resetTime = NativeUsageFormat.epochMillis(data.opt("resets_at")); boolean old = stale(data, now);
            Double left = NativeUsageFormat.percent(data.opt("remaining_percent")), used = NativeUsageFormat.percent(data.opt("used_percent"));
            boolean visible = NativeUsagePresentation.quotaVisible(left, used, resetTime, now);
            view.setVisibility(visible ? View.VISIBLE : View.GONE); if (!visible) return;
            Double value = NativeUsagePresentation.used(used, left);
            NativeUsageFormat.QuotaPace pace = NativeUsageFormat.computePace(left, used, data.optLong("window_minutes"), resetTime, now, old);
            setText(title, label);
            String prefix = old ? "上次已用 " : "已用 ";
            String pctText = NativeUsageFormat.percentage(value);
            String reading = prefix + pctText;
            if (!reading.contentEquals(remaining.getText())) {
                android.text.SpannableString styled = new android.text.SpannableString(reading);
                styled.setSpan(new android.text.style.RelativeSizeSpan(13.5f / 25f), 0, prefix.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                styled.setSpan(new android.text.style.ForegroundColorSpan(ui.muted), 0, prefix.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                remaining.setText(styled);
            }
            remaining.setTextColor(old ? ui.muted : value != null && value >= 95 ? ui.errCoral : value != null && value >= 85 ? ui.gateAmber : ui.text);
            setText(reset, NativeUsageFormat.reset(resetTime, now, old));
            setText(paceLabel, pace.compactLabel);
            paceLabel.setVisibility(pace.compactLabel.isEmpty() ? View.GONE : View.VISIBLE);
            boolean paceWarn = "deficit".equals(pace.state) || "exhausted".equals(pace.state);
            paceLabel.setTextColor(paceWarn ? ui.gateAmber : "reserve".equals(pace.state) ? ui.okEmerald : ui.muted);
            meter.set(value, old, pace.hasTick() ? pace.idealUsedPercent : null, paceWarn);
        }
    }
    /** 24-cell precision segmented instrument bar with linear-time benchmark needle. */
    private final class Meter extends View {
        private static final int SEGMENTS = 24;
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF cellRect = new RectF();
        final int brandColor;
        Double value, tickPercent;
        boolean old = true, tickWarn;
        Meter(int brandColor) {
            super(ui.activity);
            this.brandColor = brandColor;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        void set(Double next, boolean stale, Double nextTick, boolean warn) {
            boolean changedVal = value == null ? next != null : !value.equals(next);
            boolean changedTick = tickPercent == null ? nextTick != null : !tickPercent.equals(nextTick);
            if (changedVal || changedTick || old != stale || tickWarn != warn) {
                value = next; old = stale; tickPercent = nextTick; tickWarn = warn; invalidate();
            }
        }
        private void drawSegments(Canvas canvas, float top, float bottom, float gap, float cellW, float radius) {
            for (int i = 0; i < SEGMENTS; i++) {
                float left = i * (cellW + gap);
                cellRect.set(left, top, left + cellW, bottom);
                canvas.drawRoundRect(cellRect, radius, radius, paint);
            }
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;
            float trackH = ui.dp(7f);
            float top = (h - trackH) / 2f;
            float bottom = top + trackH;
            float gap = Math.max(1.5f, ui.dp(1.8f));
            float cellW = Math.max(2f, (w - gap * (SEGMENTS - 1)) / SEGMENTS);
            float radius = Math.max(1f, ui.dp(1.5f));

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(ui.soft);
            paint.setAlpha(255);
            drawSegments(canvas, top, bottom, gap, cellW, radius);

            if (value != null && value > 0) {
                float clamped = (float) Math.max(0.0, Math.min(100.0, value));
                float fillRight = w * (clamped / 100f);
                int activeInk = old ? ui.muted : clamped >= 95f ? ui.errCoral : clamped >= 85f ? ui.gateAmber : brandColor;
                canvas.save();
                canvas.clipRect(0f, 0f, fillRight, h);
                paint.setColor(activeInk);
                paint.setAlpha(old ? 115 : 245);
                drawSegments(canvas, top, bottom, gap, cellW, radius);
                canvas.restore();
                paint.setAlpha(255);
            }

            if (!old && tickPercent != null && tickPercent >= 0 && tickPercent <= 100) {
                float tickW = Math.max(2f, ui.dp(2.2f));
                float cx = (float) (w * tickPercent / 100.0);
                float left = Math.max(0f, Math.min(w - tickW, cx - tickW / 2f));
                paint.setColor(ui.surface);
                cellRect.set(left - ui.dp(0.8f), 0f, left + tickW + ui.dp(0.8f), h);
                canvas.drawRoundRect(cellRect, tickW, tickW, paint);
                paint.setColor(tickWarn ? ui.gateAmber : ui.text);
                paint.setAlpha(tickWarn ? 245 : 210);
                cellRect.set(left, ui.dp(0.5f), left + tickW, h - ui.dp(0.5f));
                canvas.drawRoundRect(cellRect, tickW / 2f, tickW / 2f, paint);
                paint.setAlpha(255);
            }
        }
    }
    private String emptyQuotaNote(String tool, boolean hasRecordedHistory) {
        JSONArray checks = summary == null ? null : summary.optJSONArray("quota_checks");
        for (int i = 0; checks != null && i < Math.min(checks.length(), 20); i++) {
            JSONObject check = checks.optJSONObject(i);
            if (check == null || !tool.equals(check.optString("tool"))) continue;
            String name = LivePresentation.clean(check.optString("source_name"), 60);
            String prefix = name.isEmpty() ? "" : "来源 · " + name + "\n";
            return prefix + NativeUsageFormat.quotaCheck(check.optString("state"));
        }
        if (!hasRecordedHistory) return "";
        if ("claude".equals(tool)) return "暂未收到官方额度读数 · 在电脑端登录 Claude Code 或开启状态栏同步后显示";
        if ("antigravity".equals(tool)) return "暂未收到官方额度读数 · 打开电脑端 Antigravity 后自动同步";
        return "";
    }
    private String providerHelp(String tool, JSONObject data, Source source) {
        String day = summary == null ? "" : summary.optString("day");
        String message = (NativeUsageFormat.day(System.currentTimeMillis()).equals(day) ? "今日已记录：" : "上次已记录：") + NativeUsageFormat.exact(number(data, "today_tokens")) + " Token";
        Long sessions = number(data, "session_count"); if (sessions != null) message += "\n来自 " + sessions + " 个对话";
        String time = readableTime(data == null ? "" : data.optString("observed_at")); if (!time.isEmpty()) message += "\n最近记录：" + time;
        if (source != null) message += "\n\n额度来源：" + source.name + "\n" + windowsHelp(source);
        JSONArray checks = summary == null ? null : summary.optJSONArray("quota_checks");
        for (int i = 0; checks != null && i < Math.min(checks.length(), 20); i++) {
            JSONObject check = checks.optJSONObject(i);
            if (check == null || !tool.equals(check.optString("tool"))
                    || !NativeUsageFormat.quotaCheckSource(source == null ? null : source.key, check.optString("source_device_id"))) continue;
            String name = LivePresentation.clean(check.optString("source_name"), 60);
            message += "\n\n额度读取" + (name.isEmpty() ? "" : " · " + name) + "\n" + NativeUsageFormat.quotaCheck(check.optString("state"));
            String attempt = readableTime(check.optString("last_attempt_at"));
            if (!attempt.isEmpty()) message += "\n尝试于 " + attempt;
            long interval = check.optLong("retry_after_seconds");
            String state = check.optString("state");
            if (interval >= 300 && interval <= 3600 && (state.equals("no_live_data") || state.equals("unavailable")))
                message += "\n后续按 " + (interval + 59) / 60 + " 分钟间隔重试";
        }
        return message + "\n\n额度记录时间与读取尝试时间分别显示；尝试读取不会让旧额度变成新数据\n\n" + HELP;
    }
    private static void setText(TextView view, String value) { if (!value.contentEquals(view.getText())) view.setText(value); }
    public static final class TaskCard {
        public final LinearLayout view;
        private final TextView value;
        private JSONObject usage;
        public TaskCard(NativeUi ui, Help help) {
            view = ui.row(); view.setPadding(0, ui.dp(10), 0, ui.dp(10)); view.setVisibility(View.GONE);
            LinearLayout words = ui.column(); TextView heading = ui.text("本次对话已记录", 13); heading.setTextColor(ui.muted); words.addView(heading, wrap()); words.addView(ui.space(6));
            value = ui.tabular("", 17, true); words.addView(value, wrap()); view.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
            TextView details = ui.quietButton("查看明细", () -> help.show("对话用量", taskHelp(usage)));
            details.setContentDescription("查看对话 Token 明细");
            view.addView(details);
        }
        public void update(JSONObject task) {
            usage = task == null ? null : task.optJSONObject("usage"); Long total = number(usage, "total_tokens");
            view.setVisibility(total == null ? View.GONE : View.VISIBLE);
            Double hit = usage == null ? null : NativeUsageFormat.taskCacheHitPercent(
                    usage.optString("tool"),
                    number(usage, "input_tokens"),
                    number(usage, "cached_input_tokens"),
                    number(usage, "cache_write_tokens"));
            String text = total == null ? "" : NativeUsageFormat.compact(total) + " Token"
                    + (hit != null ? " · 缓存命中 " + NativeUsageFormat.percentage(hit) : "")
                    + ("complete".equals(usage.optString("coverage")) ? "" : " · 部分记录");
            if (!text.contentEquals(value.getText())) value.setText(text);
        }
    }
    private static String taskHelp(JSONObject usage) {
        if (usage == null) return "这台电脑暂未提供此对话的用量记录\n未提供不代表没有使用";
        Double hit = NativeUsageFormat.taskCacheHitPercent(
                usage.optString("tool"),
                number(usage, "input_tokens"),
                number(usage, "cached_input_tokens"),
                number(usage, "cache_write_tokens"));
        String message = "总量：" + NativeUsageFormat.exact(number(usage, "total_tokens")) + " Token"
                + "\n输入：" + NativeUsageFormat.exact(number(usage, "input_tokens"))
                + "\n输出：" + NativeUsageFormat.exact(number(usage, "output_tokens"))
                + "\n缓存读取：" + NativeUsageFormat.exact(number(usage, "cached_input_tokens"))
                + "\n缓存写入：" + NativeUsageFormat.exact(number(usage, "cache_write_tokens"))
                + (hit != null ? "\n缓存命中率：" + NativeUsageFormat.percentage(hit) : "");
        String time = readableTime(usage.optString("observed_at")); if (!time.isEmpty()) message += "\n最近记录：" + time;
        return message + "\n\n这是已采集到的对话记录，可能不是完整历史\n缓存相关分类依工具定义，总量由采集端去重计算，不把分类重复相加";
    }
    private static String readableTime(String value) {
        long time = NativeApi.time(value); if (time <= 0) return "";
        java.text.SimpleDateFormat format = new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA);
        format.setTimeZone(java.util.TimeZone.getTimeZone("Asia/Shanghai")); return format.format(new java.util.Date(time)) + "（北京时间）";
    }
    private static Long number(JSONObject object, String key) { return object == null ? null : NativeUsageFormat.count(object.opt(key)); }
    private static LinearLayout.LayoutParams wrap() { return new LinearLayout.LayoutParams(-1, -2); }
}
