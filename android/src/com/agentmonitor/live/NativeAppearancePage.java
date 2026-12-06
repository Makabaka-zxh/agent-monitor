package com.agentmonitor.live;

import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Background choices and public image attribution; no task or account data. */
public final class NativeAppearancePage {
    public interface Select { void choose(String mode); }
    public final LinearLayout view;
    private final NativeUi ui;
    private final TextView status, attribution, imageLink;
    private String link = "";

    public NativeAppearancePage(NativeUi ui, Select select) {
        this.ui = ui;
        view = ui.column();
        view.setBackground(ui.specularCard(ui.surface, NativeUi.CARD_RADIUS, 0, false));
        view.setPadding(ui.dp(12), ui.dp(16), ui.dp(12), ui.dp(14));

        LinearLayout swatches = ui.row();
        swatches.setGravity(Gravity.TOP);
        for (String mode : NativeAppearancePolicy.modes()) {
            swatches.addView(swatchCell(mode, select), new LinearLayout.LayoutParams(0, -2, 1));
        }
        view.addView(swatches, wrap());

        boolean isBing = ui.usesWallpaper;
        status = ui.text(isBing ? "正在读取每日壁纸" : "", 12.5f);
        status.setTextColor(ui.muted);
        status.setSingleLine(true);
        status.setEllipsize(TextUtils.TruncateAt.END);
        status.setVisibility(isBing ? View.VISIBLE : View.GONE);
        LinearLayout.LayoutParams statusLp = wrap();
        statusLp.topMargin = ui.dp(12);
        statusLp.leftMargin = ui.dp(6);
        statusLp.rightMargin = ui.dp(6);
        view.addView(status, statusLp);

        attribution = ui.text("", 11.5f);
        attribution.setTextColor(ui.muted);
        attribution.setSingleLine(true);
        attribution.setEllipsize(TextUtils.TruncateAt.END);
        attribution.setVisibility(View.GONE);
        LinearLayout.LayoutParams creditLp = wrap();
        creditLp.topMargin = ui.dp(4);
        creditLp.leftMargin = ui.dp(6);
        creditLp.rightMargin = ui.dp(6);
        view.addView(attribution, creditLp);

        imageLink = ui.quietButton("图片详情 · Bing", () -> {
            if (link.isEmpty()) return;
            try { ui.activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(link))); }
            catch (RuntimeException unavailable) { status.setText("暂时无法打开图片详情"); }
        });
        imageLink.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        imageLink.setVisibility(View.GONE);
        LinearLayout.LayoutParams linkLp = wrap();
        linkLp.leftMargin = ui.dp(2);
        view.addView(imageLink, linkLp);
    }

    private View swatchCell(String mode, Select select) {
        boolean selected = mode.equals(ui.backgroundMode), bing = mode.equals("bing");
        LinearLayout cell = ui.column();
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        cell.setPadding(ui.dp(2), ui.dp(4), ui.dp(2), ui.dp(4));
        cell.setBackground(ui.ripple(0, 14));

        FrameLayout ring = new FrameLayout(ui.activity);
        int ringPad = ui.dp(3);
        ring.setPadding(ringPad, ringPad, ringPad, ringPad);
        if (selected) {
            GradientDrawable outline = new GradientDrawable();
            outline.setColor(0);
            outline.setCornerRadius(ui.dp(17));
            outline.setStroke(ui.dp(2), ui.accent);
            ring.setBackground(outline);
        }
        ring.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);

        View swatch = new View(ui.activity);
        if (bing) {
            GradientDrawable gradient = new GradientDrawable(
                    GradientDrawable.Orientation.TL_BR, new int[]{0xff94c3c2, 0xff7193ba, 0xffcfbda3});
            gradient.setCornerRadius(ui.dp(14));
            swatch.setBackground(gradient);
        } else if (ui.isMaterial) {
            swatch.setBackground(new SplitSwatchDrawable(
                    NativeAppearancePolicy.materialSoft(mode, false),
                    NativeAppearancePolicy.materialAccent(mode, false),
                    ui.line,
                    ui.dp(14),
                    Math.max(1f, ui.dp(1))));
        } else {
            swatch.setBackground(new SplitSwatchDrawable(
                    NativeAppearancePolicy.background(mode, false),
                    NativeAppearancePolicy.background(mode, true),
                    ui.line,
                    ui.dp(14),
                    Math.max(1f, ui.dp(1))));
        }
        swatch.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        ring.addView(swatch, new FrameLayout.LayoutParams(ui.dp(44), ui.dp(44), Gravity.CENTER));
        cell.addView(ring, new LinearLayout.LayoutParams(-2, -2));

        TextView label = ui.text(NativeAppearancePolicy.shortLabel(mode), 12, false);
        label.setGravity(Gravity.CENTER);
        label.setSingleLine(true);
        label.setTypeface(selected ? ui.medium : ui.regular);
        label.setTextColor(selected ? ui.text : ui.muted);
        label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams labelLp = wrap();
        labelLp.topMargin = ui.dp(6);
        cell.addView(label, labelLp);

        cell.setSelected(selected);
        cell.setFocusable(true);
        cell.setContentDescription(NativeAppearancePolicy.label(mode) + (selected ? "，已选择" : ""));
        cell.setAccessibilityDelegate(NativeUi.buttonAccessibility());
        cell.setOnClickListener(v -> { ui.tickHaptic(v); if (!selected) select.choose(mode); });
        return cell;
    }

    public void show(NativeBingWallpaper.Result result) {
        if (!ui.usesWallpaper || result == null) return;
        boolean picture = result.bitmap != null;
        switch (result.state) {
            case "updated": case "cached": status.setText("每日壁纸已启用 · 自动柔化，保持文字清晰"); break;
            case "restricted": status.setText("今日图片暂不可用于壁纸" + (picture ? "，继续使用上次图片" : "，暂用纯色背景")); break;
            default: status.setText(picture ? "暂时无法更新，继续使用上次图片" : "暂时无法读取壁纸，先使用纯色背景"); break;
        }
        status.setVisibility(View.VISIBLE);
        String credit = result.copyright == null ? "" : result.copyright;
        attribution.setText(credit);
        attribution.setVisibility(credit.isEmpty() ? View.GONE : View.VISIBLE);
        link = !picture || result.link == null ? "" : result.link;
        imageLink.setVisibility(link.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private static LinearLayout.LayoutParams wrap() { return new LinearLayout.LayoutParams(-1, -2); }

    private static final class SplitSwatchDrawable extends Drawable {
        private final int lightColor, darkColor;
        private final float radius, strokeWidth;
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final RectF strokeRect = new RectF();
        private final Path clipPath = new Path();
        private final Path darkTriangle = new Path();

        SplitSwatchDrawable(int lightColor, int darkColor, int strokeColor, float radius, float strokeWidth) {
            this.lightColor = lightColor;
            this.darkColor = darkColor;
            this.radius = radius;
            this.strokeWidth = strokeWidth;
            fillPaint.setStyle(Paint.Style.FILL);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(strokeWidth);
            strokePaint.setColor(strokeColor);
        }

        @Override protected void onBoundsChange(Rect b) {
            super.onBoundsChange(b);
            rect.set(b.left, b.top, b.right, b.bottom);
            float half = strokeWidth * 0.5f;
            strokeRect.set(b.left + half, b.top + half, b.right - half, b.bottom - half);
            clipPath.reset();
            clipPath.addRoundRect(rect, radius, radius, Path.Direction.CW);
            darkTriangle.reset();
            darkTriangle.moveTo(rect.right, rect.top);
            darkTriangle.lineTo(rect.right, rect.bottom);
            darkTriangle.lineTo(rect.left, rect.bottom);
            darkTriangle.close();
        }

        @Override public void draw(Canvas canvas) {
            if (rect.isEmpty()) return;
            int save = canvas.save();
            canvas.clipPath(clipPath);
            fillPaint.setColor(lightColor);
            canvas.drawRect(rect, fillPaint);
            fillPaint.setColor(darkColor);
            canvas.drawPath(darkTriangle, fillPaint);
            canvas.restoreToCount(save);
            float innerR = Math.max(0f, radius - strokeWidth * 0.5f);
            canvas.drawRoundRect(strokeRect, innerR, innerR, strokePaint);
        }

        @Override public void setAlpha(int alpha) {
            fillPaint.setAlpha(alpha);
            strokePaint.setAlpha(alpha);
        }

        @Override public void setColorFilter(ColorFilter colorFilter) {
            fillPaint.setColorFilter(colorFilter);
            strokePaint.setColorFilter(colorFilter);
        }

        @Override public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
