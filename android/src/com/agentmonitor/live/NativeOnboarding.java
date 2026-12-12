package com.agentmonitor.live;

import android.animation.ValueAnimator;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * First-run guide: value proposition, feature tour, and the three setup steps
 * (deploy the self-hosted service, install the desktop app, scan the desktop QR code),
 * each with a lightweight canvas animation. Skippable on every page and replayable from Account.
 */
public final class NativeOnboarding {
    private static final String PREFS = "agent_monitor_onboarding";
    private static final String DONE_KEY = "done_v1";

    public interface Actions {
        void setupServer();
        void scanComputer();
        void tryDemo();
        void openUrl(String url);
        void share(String text);
    }

    static final int SCENE_WELCOME = 0, SCENE_FEATURES = 1, SCENE_SERVER = 2, SCENE_DOWNLOAD = 3, SCENE_PAIR = 4, SCENE_READY = 5;
    private static final String[][] PAGES = {
            {"欢迎使用 Monitor", "一部手机，随时掌握每台电脑上 Codex、Claude Code 与 Antigravity 的 AI 编程任务。"},
            {"离开电脑，也不错过进度", "实时查看对话流与代码变更，远程回复、回答提问、单次批准操作；实况通知会提醒等待处理的任务。"},
            {"第 1 步：部署你的服务", "在一台常开的电脑或服务器上运行 Monitor 服务，并通过 HTTPS 地址访问。所有数据只保存在你自己的服务器上。"},
            {"第 2 步：安装电脑端", "在每台写代码的 Windows 或 Mac 上下载 Monitor 桌面端，并填写同一个服务器地址。"},
            {"第 3 步：扫码连接电脑", "在电脑端打开配对二维码，用手机扫一下，就会自动填好服务器地址、登录并完成配对。"},
            {"一切就绪", "扫一下电脑端显示的二维码即可开始；也可以先体验演示模式，无需服务器即可浏览全部功能。"},
    };

    private NativeOnboarding() {}

    public static boolean shouldShow(Context context) {
        return !context.getSharedPreferences(PREFS, 0).getBoolean(DONE_KEY, false);
    }

    public static void markDone(Context context) {
        SharedPreferences.Editor editor = context.getSharedPreferences(PREFS, 0).edit();
        editor.putBoolean(DONE_KEY, true).commit();
    }

    public static int pageCount() { return PAGES.length; }

    public static Dialog show(NativeUi ui, Actions actions) {
        Guide guide = new Guide(ui, actions);
        guide.dialog.show();
        return guide.dialog;
    }

    private static final class Guide {
        final NativeUi ui;
        final Actions actions;
        final Dialog dialog;
        final SceneView scene;
        final TextView title, body, next, skip;
        final LinearLayout dots, extra, content;
        int page = 0;

        Guide(NativeUi ui, Actions actions) {
            this.ui = ui;
            this.actions = actions;
            dialog = new Dialog(ui.activity, ui.dark
                    ? android.R.style.Theme_DeviceDefault_NoActionBar
                    : android.R.style.Theme_DeviceDefault_Light_NoActionBar);
            dialog.setCancelable(true);
            dialog.setOnCancelListener(d -> finish());

            FrameLayout root = new FrameLayout(ui.activity);
            root.setBackgroundColor(ui.bg);

            LinearLayout column = ui.column();
            column.setPadding(ui.dp(24), ui.dp(12), ui.dp(24), ui.dp(24));
            root.addView(column, new FrameLayout.LayoutParams(-1, -1));
            // The guide window draws behind the system bars; keep its header and button clear of them.
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                int top = insets.getSystemWindowInsetTop(), bottom = insets.getSystemWindowInsetBottom();
                int left = insets.getSystemWindowInsetLeft(), right = insets.getSystemWindowInsetRight();
                column.setPadding(ui.dp(24) + left, ui.dp(12) + top, ui.dp(24) + right, ui.dp(24) + bottom);
                return insets;
            });

            LinearLayout top = ui.row();
            top.setGravity(Gravity.CENTER_VERTICAL);
            View brand = ui.monitorBrand(28);
            top.addView(brand, new LinearLayout.LayoutParams(ui.dp(28), ui.dp(28)));
            TextView name = ui.rawText("Monitor", 16, true);
            LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(0, -2, 1);
            nameLp.setMarginStart(ui.dp(8));
            top.addView(name, nameLp);
            skip = ui.quietButton("跳过", this::finish);
            skip.setContentDescription(MonitorI18n.tr("跳过引导"));
            top.addView(skip);
            column.addView(top, new LinearLayout.LayoutParams(-1, ui.dp(48)));

            content = ui.column();
            content.setGravity(Gravity.CENTER_HORIZONTAL);
            scene = new SceneView(ui);
            content.addView(scene, new LinearLayout.LayoutParams(-1, ui.dp(260)));
            content.addView(ui.space(20));
            title = ui.text("", 25, true);
            title.setGravity(Gravity.CENTER);
            content.addView(title, new LinearLayout.LayoutParams(-1, -2));
            content.addView(ui.space(10));
            body = ui.text("", 15, false);
            body.setGravity(Gravity.CENTER);
            body.setTextColor(ui.muted);
            body.setLineSpacing(ui.dp(4), 1.08f);
            content.addView(body, new LinearLayout.LayoutParams(-1, -2));
            content.addView(ui.space(16));
            extra = ui.column();
            extra.setGravity(Gravity.CENTER_HORIZONTAL);
            content.addView(extra, new LinearLayout.LayoutParams(-1, -2));
            column.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));

            dots = ui.row();
            dots.setGravity(Gravity.CENTER);
            column.addView(dots, new LinearLayout.LayoutParams(-1, ui.dp(28)));
            column.addView(ui.space(8));
            next = ui.button("下一步", this::advance);
            column.addView(next, new LinearLayout.LayoutParams(-1, -2));

            GestureDetector swipe = new GestureDetector(ui.activity, new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent e) { return true; }
                @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                    if (a == null || b == null) return false;
                    float dx = b.getX() - a.getX();
                    if (Math.abs(dx) < ui.dp(48) || Math.abs(dx) < Math.abs(b.getY() - a.getY())) return false;
                    boolean rtl = content.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
                    boolean forward = rtl ? dx > 0 : dx < 0;
                    if (forward) advance(); else retreat();
                    return true;
                }
            });
            content.setClickable(true);
            content.setOnTouchListener((v, event) -> swipe.onTouchEvent(event));

            dialog.setContentView(root);
            root.requestApplyInsets();
            Window window = dialog.getWindow();
            if (window != null) {
                window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
                window.setBackgroundDrawable(new ColorDrawable(ui.bg));
                window.setStatusBarColor(ui.bg);
                window.setNavigationBarColor(ui.bg);
                if (Build.VERSION.SDK_INT >= 23 && !ui.dark) {
                    window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
                }
                window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            }
            dialog.setOnDismissListener(d -> scene.stop());
            bind(false, true);
        }

        void advance() {
            if (page >= PAGES.length - 1) { primaryFinal(); return; }
            page++;
            bind(true, true);
        }

        void retreat() {
            if (page == 0) return;
            page--;
            bind(true, false);
        }

        void primaryFinal() {
            markDone(ui.activity);
            dialog.dismiss();
            actions.scanComputer();
        }

        void finish() {
            markDone(ui.activity);
            if (dialog.isShowing()) dialog.dismiss();
        }

        void bind(boolean animate, boolean forward) {
            title.setText(MonitorI18n.tr(PAGES[page][0]));
            body.setText(MonitorI18n.tr(PAGES[page][1]));
            scene.setScene(page);
            boolean last = page == PAGES.length - 1;
            next.setText(MonitorI18n.tr(last ? "扫码连接电脑" : page == 0 ? "开始了解" : "下一步"));
            skip.setVisibility(last ? View.INVISIBLE : View.VISIBLE);
            extra.removeAllViews();
            if (page == SCENE_SERVER) {
                extra.addView(ui.quietButton("查看部署指南", () -> actions.openUrl(FeedbackChannel.DOCS_DEPLOYMENT)));
            } else if (page == SCENE_DOWNLOAD) {
                LinearLayout row = ui.row();
                row.setGravity(Gravity.CENTER);
                row.addView(ui.quietButton("打开下载页", () -> actions.openUrl(FeedbackChannel.RELEASES)));
                row.addView(ui.quietButton("分享到电脑", () -> actions.share(MonitorI18n.tr("在电脑上下载 Monitor 桌面端：") + " " + FeedbackChannel.RELEASES)));
                extra.addView(row);
            } else if (last) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                extra.addView(ui.button("体验演示模式", false, () -> {
                    markDone(ui.activity);
                    dialog.dismiss();
                    actions.tryDemo();
                }), lp);
                extra.addView(ui.quietButton("手动输入服务器地址", () -> {
                    markDone(ui.activity);
                    dialog.dismiss();
                    actions.setupServer();
                }));
            }
            dots.removeAllViews();
            for (int i = 0; i < PAGES.length; i++) {
                View dot = new View(ui.activity);
                boolean active = i == page;
                dot.setBackground(ui.rounded(active ? ui.accent : NativeUi.withAlpha(ui.muted, 90), 99));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ui.dp(active ? 20 : 7), ui.dp(7));
                lp.setMarginStart(ui.dp(4));
                lp.setMarginEnd(ui.dp(4));
                dots.addView(dot, lp);
            }
            content.setContentDescription(MonitorI18n.tr(PAGES[page][0]) + "，" + (page + 1) + " / " + PAGES.length);
            if (animate && ui.motionEnabled()) {
                content.setAlpha(0f);
                content.setTranslationX((forward ? 1 : -1) * ui.dp(36));
                content.animate().alpha(1f).translationX(0f).setDuration(260)
                        .setInterpolator(new DecelerateInterpolator()).start();
            }
        }
    }

    /** Looping vector illustrations; renders a calm static frame when system animations are off. */
    static final class SceneView extends View {
        private final NativeUi ui;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final Path path = new Path();
        private ValueAnimator animator;
        private int scene;
        private float t = 0.62f;

        SceneView(NativeUi ui) {
            super(ui.activity);
            this.ui = ui;
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
            textPaint.setTypeface(ui.medium);
            textPaint.setTextAlign(Paint.Align.CENTER);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void setScene(int value) {
            scene = value;
            if (ui.motionEnabled()) start(); else { t = 0.62f; invalidate(); }
        }

        private void start() {
            if (animator == null) {
                animator = ValueAnimator.ofFloat(0f, 1f);
                animator.setDuration(3600);
                animator.setRepeatCount(ValueAnimator.INFINITE);
                animator.setInterpolator(new LinearInterpolator());
                animator.addUpdateListener(a -> { t = (float) a.getAnimatedValue(); invalidate(); });
            }
            animator.cancel();
            animator.start();
        }

        void stop() { if (animator != null) animator.cancel(); }

        @Override protected void onDetachedFromWindow() { stop(); super.onDetachedFromWindow(); }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            switch (scene) {
                case SCENE_WELCOME: drawWelcome(canvas, cx, cy); break;
                case SCENE_FEATURES: drawFeatures(canvas, cx, cy); break;
                case SCENE_SERVER: drawServer(canvas, cx, cy); break;
                case SCENE_DOWNLOAD: drawDownload(canvas, cx, cy); break;
                case SCENE_PAIR: drawPair(canvas, cx, cy); break;
                default: drawReady(canvas, cx, cy); break;
            }
        }

        private float d(float v) { return ui.dp(v); }

        private static float clamp(float v) { return Math.max(0f, Math.min(1f, v)); }

        private static float phase(float t, float start, float end) { return clamp((t - start) / (end - start)); }

        private static float ease(float x) { return 1f - (1f - x) * (1f - x) * (1f - x); }

        private void drawLaptop(Canvas c, float cx, float cy, float w, int accent) {
            float h = w * 0.62f;
            rect.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f);
            fill.setColor(ui.surface);
            c.drawRoundRect(rect, d(7), d(7), fill);
            stroke.setColor(NativeUi.withAlpha(ui.text, 150));
            stroke.setStrokeWidth(d(2));
            c.drawRoundRect(rect, d(7), d(7), stroke);
            fill.setColor(NativeUi.withAlpha(accent, 40));
            rect.inset(d(5), d(5));
            c.drawRoundRect(rect, d(4), d(4), fill);
            path.reset();
            path.moveTo(cx - w * 0.6f, cy + h / 2f + d(8));
            path.lineTo(cx + w * 0.6f, cy + h / 2f + d(8));
            path.lineTo(cx + w * 0.5f, cy + h / 2f + d(2));
            path.lineTo(cx - w * 0.5f, cy + h / 2f + d(2));
            path.close();
            fill.setColor(NativeUi.withAlpha(ui.text, 150));
            c.drawPath(path, fill);
        }

        private RectF drawPhone(Canvas c, float cx, float cy, float h) {
            float w = h * 0.52f;
            RectF frame = new RectF(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f);
            fill.setColor(ui.surface);
            c.drawRoundRect(frame, d(16), d(16), fill);
            stroke.setColor(ui.text);
            stroke.setStrokeWidth(d(2.4f));
            c.drawRoundRect(frame, d(16), d(16), stroke);
            fill.setColor(NativeUi.withAlpha(ui.text, 170));
            rect.set(cx - d(14), frame.top + d(7), cx + d(14), frame.top + d(11));
            c.drawRoundRect(rect, d(2), d(2), fill);
            return new RectF(frame.left + d(7), frame.top + d(16), frame.right - d(7), frame.bottom - d(10));
        }

        private void drawCheck(Canvas c, float cx, float cy, float r, float progress, int color) {
            fill.setColor(color);
            c.drawCircle(cx, cy, r * ease(clamp(progress * 1.6f)), fill);
            if (progress <= 0.25f) return;
            float p = clamp((progress - 0.25f) / 0.6f);
            stroke.setColor(Color.WHITE);
            stroke.setStrokeWidth(r * 0.22f);
            path.reset();
            float ax = cx - r * 0.42f, ay = cy + r * 0.02f, bx = cx - r * 0.1f, by = cy + r * 0.34f, ex = cx + r * 0.46f, ey = cy - r * 0.3f;
            path.moveTo(ax, ay);
            if (p < 0.4f) {
                float q = p / 0.4f;
                path.lineTo(ax + (bx - ax) * q, ay + (by - ay) * q);
            } else {
                float q = (p - 0.4f) / 0.6f;
                path.lineTo(bx, by);
                path.lineTo(bx + (ex - bx) * q, by + (ey - by) * q);
            }
            c.drawPath(path, stroke);
        }

        private void drawWelcome(Canvas c, float cx, float cy) {
            int[] tints = {ui.codexTint, ui.claudeTint, ui.agyTint};
            float[][] laptops = {{cx - d(118), cy - d(34)}, {cx + d(118), cy - d(34)}, {cx, cy - d(96)}};
            stroke.setStrokeWidth(d(1.6f));
            stroke.setPathEffect(new DashPathEffect(new float[]{d(4), d(5)}, 0));
            for (float[] p : laptops) {
                stroke.setColor(NativeUi.withAlpha(ui.muted, 110));
                c.drawLine(p[0], p[1], cx, cy + d(10), stroke);
            }
            stroke.setPathEffect(null);
            for (int i = 0; i < 3; i++) drawLaptop(c, laptops[i][0], laptops[i][1], i == 2 ? d(64) : d(74), tints[i]);
            RectF screen = drawPhone(c, cx, cy + d(30), d(150));
            for (int i = 0; i < 3; i++) {
                float local = (t + i / 3f) % 1f;
                float px = laptops[i][0] + (cx - laptops[i][0]) * ease(local);
                float py = laptops[i][1] + (cy + d(10) - laptops[i][1]) * ease(local);
                fill.setColor(tints[i]);
                c.drawCircle(px, py, d(4.5f) * (1f - local * 0.4f), fill);
            }
            for (int i = 0; i < 3; i++) {
                float top = screen.top + d(8) + i * d(28);
                rect.set(screen.left + d(4), top, screen.right - d(4), top + d(22));
                float arrive = (t + i / 3f) % 1f;
                float glow = arrive > 0.85f ? (arrive - 0.85f) / 0.15f : 0f;
                fill.setColor(NativeUi.blendColor(NativeUi.withAlpha(ui.soft, 255), tints[i], 0.18f + glow * 0.4f));
                c.drawRoundRect(rect, d(6), d(6), fill);
                fill.setColor(tints[i]);
                c.drawCircle(rect.left + d(10), rect.centerY(), d(4), fill);
                fill.setColor(NativeUi.withAlpha(ui.text, 120));
                RectF bar = new RectF(rect.left + d(20), rect.centerY() - d(2), rect.right - d(10), rect.centerY() + d(2));
                c.drawRoundRect(bar, d(2), d(2), fill);
            }
        }

        private void drawFeatures(Canvas c, float cx, float cy) {
            RectF screen = drawPhone(c, cx, cy, d(236));
            float user = ease(phase(t, 0.02f, 0.14f));
            if (user > 0) {
                fill.setColor(NativeUi.withAlpha(ui.accent, Math.round(230 * user)));
                rect.set(screen.right - d(78), screen.top + d(12), screen.right - d(6), screen.top + d(36));
                rect.offset(0, (1 - user) * d(10));
                c.drawRoundRect(rect, d(10), d(10), fill);
            }
            float assistant = ease(phase(t, 0.18f, 0.32f));
            if (assistant > 0) {
                fill.setColor(NativeUi.withAlpha(ui.soft, Math.round(255 * assistant)));
                rect.set(screen.left + d(6), screen.top + d(44), screen.right - d(30), screen.top + d(82));
                c.drawRoundRect(rect, d(10), d(10), fill);
                fill.setColor(NativeUi.withAlpha(ui.text, Math.round(110 * assistant)));
                for (int i = 0; i < 2; i++) {
                    RectF line = new RectF(rect.left + d(10), rect.top + d(10) + i * d(12), rect.right - d(14) - i * d(20), rect.top + d(14) + i * d(12));
                    c.drawRoundRect(line, d(2), d(2), fill);
                }
            }
            float tool = ease(phase(t, 0.34f, 0.46f));
            if (tool > 0) {
                rect.set(screen.left + d(6), screen.top + d(90), screen.right - d(6), screen.top + d(120));
                fill.setColor(NativeUi.withAlpha(ui.liveCyan, Math.round(40 * tool)));
                c.drawRoundRect(rect, d(8), d(8), fill);
                float progress = phase(t, 0.4f, 0.7f);
                fill.setColor(ui.liveCyan);
                RectF bar = new RectF(rect.left + d(8), rect.bottom - d(9), rect.left + d(8) + (rect.width() - d(16)) * progress, rect.bottom - d(5));
                c.drawRoundRect(bar, d(2), d(2), fill);
                textPaint.setColor(ui.liveCyan);
                textPaint.setTextSize(d(9));
                textPaint.setTextAlign(Paint.Align.LEFT);
                c.drawText(">_ npm test", rect.left + d(8), rect.top + d(13), textPaint);
                textPaint.setTextAlign(Paint.Align.CENTER);
            }
            float drop = ease(phase(t, 0.55f, 0.68f));
            if (drop > 0) {
                float top = screen.top - d(26) + drop * d(40);
                rect.set(screen.left - d(6), top, screen.right + d(6), top + d(40));
                fill.setColor(ui.surface);
                c.drawRoundRect(rect, d(14), d(14), fill);
                stroke.setColor(ui.gateAmber);
                stroke.setStrokeWidth(d(1.6f));
                c.drawRoundRect(rect, d(14), d(14), stroke);
                fill.setColor(ui.gateAmber);
                c.drawCircle(rect.left + d(16), rect.centerY(), d(5), fill);
                boolean approved = t > 0.8f;
                fill.setColor(approved ? ui.okEmerald : NativeUi.withAlpha(ui.okEmerald, 70));
                RectF pill = new RectF(rect.right - d(46), rect.centerY() - d(9), rect.right - d(10), rect.centerY() + d(9));
                c.drawRoundRect(pill, d(9), d(9), fill);
                if (approved) drawCheck(c, pill.centerX(), pill.centerY(), d(7), phase(t, 0.8f, 0.92f), ui.okEmerald);
                fill.setColor(NativeUi.withAlpha(ui.text, 120));
                RectF line = new RectF(rect.left + d(28), rect.centerY() - d(2), rect.right - d(56), rect.centerY() + d(2));
                c.drawRoundRect(line, d(2), d(2), fill);
            }
        }

        private void drawServer(Canvas c, float cx, float cy) {
            float left = cx - d(124), right = cx + d(124);
            stroke.setStrokeWidth(d(1.8f));
            stroke.setPathEffect(new DashPathEffect(new float[]{d(5), d(5)}, -t * d(40)));
            stroke.setColor(NativeUi.withAlpha(ui.accent, 150));
            c.drawLine(left + d(36), cy, cx - d(40), cy, stroke);
            c.drawLine(cx + d(40), cy, right - d(22), cy, stroke);
            stroke.setPathEffect(null);
            drawLaptop(c, left, cy - d(6), d(72), ui.codexTint);
            drawPhone(c, right, cy, d(96));
            rect.set(cx - d(38), cy - d(56), cx + d(38), cy + d(56));
            fill.setColor(ui.surface);
            c.drawRoundRect(rect, d(10), d(10), fill);
            stroke.setColor(ui.text);
            stroke.setStrokeWidth(d(2.2f));
            c.drawRoundRect(rect, d(10), d(10), stroke);
            for (int i = 0; i < 3; i++) {
                float top = rect.top + d(12) + i * d(32);
                RectF slot = new RectF(rect.left + d(8), top, rect.right - d(8), top + d(22));
                fill.setColor(ui.soft);
                c.drawRoundRect(slot, d(5), d(5), fill);
                boolean on = ((int) (t * 12) + i) % 3 != 0;
                fill.setColor(on ? ui.okEmerald : NativeUi.withAlpha(ui.okEmerald, 60));
                c.drawCircle(slot.right - d(9), slot.centerY(), d(3.5f), fill);
            }
            float pulse = (t * 2f) % 1f;
            fill.setColor(ui.accent);
            c.drawCircle(left + d(36) + (cx - d(40) - left - d(36)) * pulse, cy, d(4), fill);
            c.drawCircle(right - d(22) - (right - d(22) - cx - d(40)) * pulse, cy, d(4), fill);
            RectF badge = new RectF(cx - d(30), rect.top - d(30), cx + d(30), rect.top - d(8));
            fill.setColor(ui.okEmerald);
            c.drawRoundRect(badge, d(11), d(11), fill);
            textPaint.setColor(Color.WHITE);
            textPaint.setTextSize(d(11));
            c.drawText("HTTPS", badge.centerX(), badge.centerY() + d(4), textPaint);
        }

        private void drawDownload(Canvas c, float cx, float cy) {
            drawLaptop(c, cx, cy - d(18), d(176), ui.accent);
            float progress = ease(phase(t, 0.05f, 0.7f));
            float bob = (float) Math.sin(t * Math.PI * 4) * d(4);
            boolean done = t > 0.72f;
            if (!done) {
                stroke.setColor(ui.accent);
                stroke.setStrokeWidth(d(4));
                float top = cy - d(62) + bob, bottom = cy - d(28) + bob;
                c.drawLine(cx, top, cx, bottom, stroke);
                c.drawLine(cx - d(12), bottom - d(12), cx, bottom, stroke);
                c.drawLine(cx + d(12), bottom - d(12), cx, bottom, stroke);
            } else {
                drawCheck(c, cx, cy - d(42), d(20), phase(t, 0.72f, 0.88f), ui.okEmerald);
            }
            RectF track = new RectF(cx - d(60), cy - d(4), cx + d(60), cy + d(2));
            fill.setColor(NativeUi.withAlpha(ui.muted, 70));
            c.drawRoundRect(track, d(3), d(3), fill);
            fill.setColor(done ? ui.okEmerald : ui.accent);
            RectF bar = new RectF(track.left, track.top, track.left + track.width() * progress, track.bottom);
            c.drawRoundRect(bar, d(3), d(3), fill);
            String[] chips = {"Windows", "macOS"};
            boolean firstActive = ((int) (t * 2)) % 2 == 0;
            textPaint.setTextSize(d(12));
            for (int i = 0; i < 2; i++) {
                float x = cx + (i == 0 ? -d(52) : d(52));
                RectF chip = new RectF(x - d(42), cy + d(74), x + d(42), cy + d(100));
                boolean active = (i == 0) == firstActive;
                fill.setColor(active ? NativeUi.withAlpha(ui.accent, 46) : ui.soft);
                c.drawRoundRect(chip, d(13), d(13), fill);
                textPaint.setColor(active ? ui.accent : ui.muted);
                c.drawText(chips[i], x, chip.centerY() + d(4), textPaint);
            }
        }

        private void drawQr(Canvas c, RectF area, int color) {
            int cells = 9;
            float cell = Math.min(area.width(), area.height()) / cells;
            float ox = area.centerX() - cell * cells / 2f, oy = area.centerY() - cell * cells / 2f;
            fill.setColor(color);
            int[] bits = {0x1F3, 0x105, 0x175, 0x0B5, 0x14A, 0x1A9, 0x076, 0x0C3, 0x1D5};
            for (int y = 0; y < cells; y++) {
                for (int x = 0; x < cells; x++) {
                    boolean finder = (x < 3 && y < 3) || (x > 5 && y < 3) || (x < 3 && y > 5);
                    boolean on = finder ? !(x % 6 == 1 && y % 6 == 1) : ((bits[y] >> x) & 1) == 1;
                    if (on) c.drawRect(ox + x * cell, oy + y * cell, ox + (x + 1) * cell - cell * 0.12f, oy + (y + 1) * cell - cell * 0.12f, fill);
                }
            }
        }

        private void drawPair(Canvas c, float cx, float cy) {
            float laptopX = cx - d(70);
            drawLaptop(c, laptopX, cy - d(10), d(150), ui.accent);
            RectF qrArea = new RectF(laptopX - d(30), cy - d(48), laptopX + d(30), cy + d(28));
            fill.setColor(Color.WHITE);
            c.drawRoundRect(new RectF(qrArea.left - d(4), qrArea.top + d(4), qrArea.right + d(4), qrArea.bottom - d(4)), d(4), d(4), fill);
            drawQr(c, qrArea, 0xFF1C2430);
            float slide = ease(phase(t, 0.02f, 0.32f));
            float phoneX = cx + d(150) - slide * d(60);
            RectF screen = drawPhone(c, phoneX, cy + d(8), d(170));
            boolean paired = t > 0.72f;
            if (!paired) {
                stroke.setColor(ui.accent);
                stroke.setStrokeWidth(d(2.4f));
                float s = d(14);
                RectF f = new RectF(screen.left + d(8), screen.top + d(26), screen.right - d(8), screen.top + d(26) + screen.width() - d(16));
                c.drawLine(f.left, f.top, f.left + s, f.top, stroke); c.drawLine(f.left, f.top, f.left, f.top + s, stroke);
                c.drawLine(f.right, f.top, f.right - s, f.top, stroke); c.drawLine(f.right, f.top, f.right, f.top + s, stroke);
                c.drawLine(f.left, f.bottom, f.left + s, f.bottom, stroke); c.drawLine(f.left, f.bottom, f.left, f.bottom - s, stroke);
                c.drawLine(f.right, f.bottom, f.right - s, f.bottom, stroke); c.drawLine(f.right, f.bottom, f.right, f.bottom - s, stroke);
                float scan = phase(t, 0.34f, 0.7f);
                if (scan > 0) {
                    float sweep = scan < 0.5f ? scan * 2f : (1f - scan) * 2f;
                    float y = f.top + d(4) + (f.height() - d(8)) * sweep;
                    stroke.setColor(ui.okEmerald);
                    stroke.setStrokeWidth(d(2));
                    c.drawLine(f.left + d(4), y, f.right - d(4), y, stroke);
                    stroke.setStrokeWidth(d(1.2f));
                    stroke.setColor(NativeUi.withAlpha(ui.okEmerald, 90));
                    c.drawLine(screen.left, screen.centerY(), qrArea.right + d(8), cy - d(10), stroke);
                }
            } else {
                float p = phase(t, 0.72f, 0.9f);
                stroke.setColor(ui.okEmerald);
                stroke.setStrokeWidth(d(2.4f));
                c.drawLine(laptopX + d(76), cy - d(10), laptopX + d(76) + (phoneX - d(44) - laptopX - d(76)) * ease(p), cy - d(10), stroke);
                drawCheck(c, phoneX, screen.top + d(56), d(20), p, ui.okEmerald);
                fill.setColor(NativeUi.withAlpha(ui.okEmerald, Math.round(70 * (1 - p))));
                c.drawCircle(phoneX, screen.top + d(56), d(20) + p * d(26), fill);
            }
        }

        private void drawReady(Canvas c, float cx, float cy) {
            int[] tints = {ui.codexTint, ui.claudeTint, ui.agyTint};
            for (int i = 0; i < 3; i++) {
                double angle = (t + i / 3.0) * Math.PI * 2;
                float r = d(92);
                fill.setColor(tints[i]);
                c.drawCircle(cx + (float) Math.cos(angle) * r, cy + (float) Math.sin(angle) * r * 0.55f, d(8), fill);
            }
            stroke.setColor(NativeUi.withAlpha(ui.muted, 70));
            stroke.setStrokeWidth(d(1.4f));
            rect.set(cx - d(92), cy - d(92) * 0.55f, cx + d(92), cy + d(92) * 0.55f);
            c.drawOval(rect, stroke);
            float p = ui.motionEnabled() ? phase(t, 0f, 0.35f) : 1f;
            drawCheck(c, cx, cy, d(46), p < 1f ? p : 1f, ui.accent);
        }
    }
}
