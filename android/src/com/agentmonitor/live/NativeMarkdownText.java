package com.agentmonitor.live;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.ReplacementSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;

/** Lightweight, zero-dependency Markdown formatter for native task final results. */
final class NativeMarkdownText {
    private NativeMarkdownText() {}

    private static final class RoundedCodeSpan extends ReplacementSpan {
        private final int bgColor, fgColor;
        private final float hPad, radius;
        private final RectF rect = new RectF();

        RoundedCodeSpan(int bgColor, int fgColor, float hPad, float radius) {
            this.bgColor = bgColor;
            this.fgColor = fgColor;
            this.hPad = hPad;
            this.radius = radius;
        }

        @Override
        public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            Typeface prevTf = paint.getTypeface();
            float prevSz = paint.getTextSize();
            paint.setTypeface(Typeface.MONOSPACE);
            paint.setTextSize(prevSz * 0.90f);
            int width = Math.round(paint.measureText(text, start, end) + hPad * 2f);
            paint.setTypeface(prevTf);
            paint.setTextSize(prevSz);
            return width;
        }

        @Override
        public void draw(Canvas canvas, CharSequence text, int start, int end,
                         float x, int top, int y, int bottom, Paint paint) {
            Typeface prevTf = paint.getTypeface();
            float prevSz = paint.getTextSize();
            int prevColor = paint.getColor();

            paint.setTypeface(Typeface.MONOSPACE);
            paint.setTextSize(prevSz * 0.90f);
            Paint.FontMetrics fm = paint.getFontMetrics();
            float textW = paint.measureText(text, start, end);
            float boxTop = y + fm.ascent - radius * 0.25f;
            float boxBot = y + fm.descent + radius * 0.25f;
            rect.set(x, boxTop, x + textW + hPad * 2f, boxBot);

            paint.setColor(bgColor);
            canvas.drawRoundRect(rect, radius, radius, paint);

            paint.setColor(fgColor);
            canvas.drawText(text, start, end, x + hPad, y, paint);

            paint.setTypeface(prevTf);
            paint.setTextSize(prevSz);
            paint.setColor(prevColor);
        }
    }

    private static boolean canUseRoundedPill(String token) {
        if (token.isEmpty() || token.length() > 28) return false;
        for (int i = 0; i < token.length(); i++) {
            char ch = token.charAt(i);
            if (ch == ' ' || ch == '\n' || ch == '\t' || ch >= 0x2E80) return false;
        }
        return true;
    }

    static CharSequence format(String raw, NativeUi ui) {
        if (raw == null || raw.isEmpty()) return "";
        SpannableStringBuilder out = new SpannableStringBuilder();
        String[] lines = raw.split("\n", -1);
        boolean inFence = false;
        int codeBg = NativeUi.withAlpha(ui.accent, ui.dark ? 38 : 18);
        int fenceBg = NativeUi.withAlpha(ui.muted, ui.dark ? 34 : 16);

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();
            if (trimmed.startsWith("```")) {
                inFence = !inFence;
                continue;
            }
            if (out.length() > 0) out.append('\n');

            if (inFence) {
                int start = out.length();
                out.append(line);
                int end = out.length();
                if (end > start) {
                    out.setSpan(new TypefaceSpan("monospace"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    out.setSpan(new RelativeSizeSpan(0.92f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    out.setSpan(new BackgroundColorSpan(fenceBg), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                continue;
            }

            int headingHashes = countHeadingHashes(line);
            if (headingHashes > 0) {
                int start = out.length();
                appendInline(out, line.substring(headingHashes).trim(), ui, codeBg);
                int end = out.length();
                if (end > start) {
                    out.setSpan(new StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    float scale = headingHashes <= 2 ? 1.10f : 1.04f;
                    out.setSpan(new RelativeSizeSpan(scale), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                continue;
            }

            int bulletPrefix = bulletPrefixLength(line);
            if (bulletPrefix > 0) {
                int indent = 0;
                while (indent < line.length() && line.charAt(indent) == ' ') indent++;
                for (int s = 0; s < Math.min(indent, 6); s++) out.append(' ');
                int bStart = out.length();
                out.append("• ");
                out.setSpan(new ForegroundColorSpan(ui.muted), bStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                appendInline(out, line.substring(bulletPrefix), ui, codeBg);
                continue;
            }

            appendInline(out, line, ui, codeBg);
        }
        return out;
    }

    private static int countHeadingHashes(String line) {
        int n = line.length();
        int i = 0;
        while (i < n && i < 6 && line.charAt(i) == '#') i++;
        if (i > 0 && i < n && line.charAt(i) == ' ') return i + 1;
        return 0;
    }

    private static int bulletPrefixLength(String line) {
        int n = line.length();
        int i = 0;
        while (i < n && line.charAt(i) == ' ') i++;
        if (i + 1 < n && (line.charAt(i) == '-' || line.charAt(i) == '*') && line.charAt(i + 1) == ' ') {
            return i + 2;
        }
        return 0;
    }

    private static void appendInline(SpannableStringBuilder out, String text, NativeUi ui, int codeBg) {
        int n = text.length();
        int i = 0;
        while (i < n) {
            char c = text.charAt(i);
            if (c == '`') {
                int close = text.indexOf('`', i + 1);
                if (close > i + 1) {
                    String inner = text.substring(i + 1, close);
                    if (canUseRoundedPill(inner)) {
                        int start = out.length();
                        out.append(inner);
                        int end = out.length();
                        out.setSpan(new RoundedCodeSpan(codeBg, ui.accent, ui.dp(5f), ui.dp(5.5f)),
                                start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    } else {
                        int start = out.length();
                        out.append('\u00a0');
                        out.append(inner);
                        out.append('\u00a0');
                        int end = out.length();
                        out.setSpan(new TypefaceSpan("monospace"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        out.setSpan(new RelativeSizeSpan(0.91f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        out.setSpan(new BackgroundColorSpan(NativeUi.withAlpha(ui.accent, ui.dark ? 24 : 13)),
                                start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        out.setSpan(new ForegroundColorSpan(ui.accent), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    }
                    i = close + 1;
                    continue;
                }
            } else if (c == '*' && i + 1 < n && text.charAt(i + 1) == '*') {
                int close = text.indexOf("**", i + 2);
                if (close > i + 2) {
                    int start = out.length();
                    appendInline(out, text.substring(i + 2, close), ui, codeBg);
                    int end = out.length();
                    if (end > start) {
                        out.setSpan(new StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    }
                    i = close + 2;
                    continue;
                }
            } else if (c == '[') {
                int labelClose = text.indexOf(']', i + 1);
                if (labelClose > i + 1 && labelClose + 1 < n && text.charAt(labelClose + 1) == '(') {
                    int urlClose = text.indexOf(')', labelClose + 2);
                    if (urlClose > labelClose + 1 && text.indexOf('\n', i) == -1) {
                        String label = text.substring(i + 1, labelClose).trim();
                        if (!label.isEmpty()) {
                            boolean codeLike = label.contains("/") || label.contains(".") || label.contains("_");
                            int start = out.length();
                            if (codeLike) out.append('\u00a0');
                            out.append(label);
                            if (codeLike) out.append('\u00a0');
                            int end = out.length();
                            if (codeLike) {
                                out.setSpan(new TypefaceSpan("monospace"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                                out.setSpan(new RelativeSizeSpan(0.92f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                                out.setSpan(new BackgroundColorSpan(codeBg), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                            } else {
                                out.setSpan(new StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                            }
                            out.setSpan(new ForegroundColorSpan(ui.accent), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                            i = urlClose + 1;
                            continue;
                        }
                    }
                }
            }
            out.append(c);
            i++;
        }
    }
}
