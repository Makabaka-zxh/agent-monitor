package com.agentmonitor.live;

import android.app.Activity;
import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.StateListAnimator;
import android.animation.ValueAnimator;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

/** Shared native colors, typography, geometry, symbols and bounded motion. */
public final class NativeUi {
    public static final float CARD_RADIUS = 24f;
    public static final float CONTROL_RADIUS = 16f;
    public final Activity activity;
    public final boolean dark;
    public final String uiStyle;
    public final boolean isMaterial;
    public final boolean dynamicColor;
    public final boolean monetActive;
    public final boolean usesWallpaper;
    public final String backgroundMode;
    public boolean liquidGlass;
    public String glassStyle;
    private Bitmap blurredWallpaper;
    private BitmapShader blurredWallpaperShader;
    private Bitmap grainBitmap;
    private BitmapShader grainShader;
    public final int bg, surface, navSurface, text, muted, accent, onAccent, line, soft, onSoft, tertiaryContainer, warning, danger;
    public final int liveCyan, gateAmber, okEmerald, errCoral, claudeTint, codexTint, agyTint;
    public final Typeface regular, medium, strong, mono, monoStrong;

    public NativeUi(Activity activity) {
        this.activity = activity;
        dark = (activity.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        uiStyle = NativeAppearancePreferences.uiStyle(activity);
        isMaterial = "material".equals(uiStyle);
        dynamicColor = NativeAppearancePreferences.dynamicColor(activity);
        monetActive = isMaterial && dynamicColor && Build.VERSION.SDK_INT >= 31;
        backgroundMode = NativeAppearancePreferences.mode(activity);
        usesWallpaper = !monetActive && "bing".equals(backgroundMode);
        liquidGlass = !isMaterial && NativeAppearancePreferences.liquidGlass(activity);
        glassStyle = NativeAppearancePreferences.glassStyle(activity);
        if (isMaterial) {
            if (monetActive && Build.VERSION.SDK_INT >= 34) {
                bg = sysColor(dark ? android.R.color.system_surface_dark : android.R.color.system_surface_container_light,
                        NativeAppearancePolicy.materialBackground("cloud", dark));
                surface = sysColor(dark ? android.R.color.system_surface_container_dark : android.R.color.system_surface_container_lowest_light,
                        NativeAppearancePolicy.materialSurface("cloud", dark));
                int rawNav = sysColor(dark ? android.R.color.system_surface_container_high_dark : android.R.color.system_surface_container_high_light,
                        NativeAppearancePolicy.materialNavSurface("cloud", dark));
                int secCont = sysColor(dark ? android.R.color.system_secondary_container_dark : android.R.color.system_secondary_container_light,
                        NativeAppearancePolicy.materialSoft("cloud", dark));
                navSurface = dark ? rawNav : blendColor(rawNav, secCont, 0.36f);
                text = sysColor(dark ? android.R.color.system_on_surface_dark : android.R.color.system_on_surface_light,
                        NativeAppearancePolicy.materialText(dark));
                muted = sysColor(dark ? android.R.color.system_on_surface_variant_dark : android.R.color.system_on_surface_variant_light,
                        NativeAppearancePolicy.materialMuted(dark));
                accent = sysColor(dark ? android.R.color.system_primary_dark : android.R.color.system_primary_light,
                        NativeAppearancePolicy.materialAccent("cloud", dark));
                onAccent = sysColor(dark ? android.R.color.system_on_primary_dark : android.R.color.system_on_primary_light,
                        NativeAppearancePolicy.materialOnAccent("cloud", dark));
                soft = secCont;
                onSoft = sysColor(dark ? android.R.color.system_on_secondary_container_dark : android.R.color.system_on_secondary_container_light,
                        NativeAppearancePolicy.materialOnSoft("cloud", dark));
                tertiaryContainer = sysColor(dark ? android.R.color.system_tertiary_container_dark : android.R.color.system_tertiary_container_light, soft);
                line = sysColor(dark ? android.R.color.system_outline_variant_dark : android.R.color.system_outline_variant_light,
                        NativeAppearancePolicy.materialLine("cloud", dark));
            } else if (monetActive) {
                int n50 = sysColor(android.R.color.system_neutral1_50, 0xFFF2F4F8);
                int n800 = sysColor(android.R.color.system_neutral1_800, 0xFF1C2026);
                int n900 = sysColor(android.R.color.system_neutral1_900, 0xFF101318);
                int a50 = sysColor(android.R.color.system_accent1_50, 0xFFEFF3F9);
                bg = dark ? n900 : blendColor(n50, a50, 0.35f);
                surface = dark ? n800 : 0xFFFFFFFF;
                soft = sysColor(dark ? android.R.color.system_accent2_700 : android.R.color.system_accent2_100,
                        NativeAppearancePolicy.materialSoft("cloud", dark));
                onSoft = sysColor(dark ? android.R.color.system_accent2_100 : android.R.color.system_accent2_900,
                        NativeAppearancePolicy.materialOnSoft("cloud", dark));
                navSurface = dark ? blendColor(n800, soft, 0.30f) : blendColor(0xFFFFFFFF, soft, 0.48f);
                text = sysColor(dark ? android.R.color.system_neutral1_100 : android.R.color.system_neutral1_900,
                        NativeAppearancePolicy.materialText(dark));
                muted = sysColor(dark ? android.R.color.system_neutral2_200 : android.R.color.system_neutral2_700,
                        NativeAppearancePolicy.materialMuted(dark));
                accent = sysColor(dark ? android.R.color.system_accent1_200 : android.R.color.system_accent1_600,
                        NativeAppearancePolicy.materialAccent("cloud", dark));
                onAccent = sysColor(dark ? android.R.color.system_accent1_800 : android.R.color.system_accent1_0,
                        NativeAppearancePolicy.materialOnAccent("cloud", dark));
                tertiaryContainer = sysColor(dark ? android.R.color.system_accent3_700 : android.R.color.system_accent3_100, soft);
                line = sysColor(dark ? android.R.color.system_neutral2_700 : android.R.color.system_neutral2_200,
                        NativeAppearancePolicy.materialLine("cloud", dark));
            } else {
                bg = NativeAppearancePolicy.materialBackground(backgroundMode, dark);
                surface = NativeAppearancePolicy.materialSurface(backgroundMode, dark);
                navSurface = NativeAppearancePolicy.materialNavSurface(backgroundMode, dark);
                text = NativeAppearancePolicy.materialText(dark);
                muted = NativeAppearancePolicy.materialMuted(dark);
                accent = NativeAppearancePolicy.materialAccent(backgroundMode, dark);
                onAccent = NativeAppearancePolicy.materialOnAccent(backgroundMode, dark);
                soft = NativeAppearancePolicy.materialSoft(backgroundMode, dark);
                onSoft = NativeAppearancePolicy.materialOnSoft(backgroundMode, dark);
                tertiaryContainer = blendColor(soft, accent, 0.18f);
                line = NativeAppearancePolicy.materialLine(backgroundMode, dark);
            }
        } else {
            bg = NativeAppearancePolicy.background(backgroundMode, dark);
            surface = color(dark ? "#1E2128" : "#FFFFFF");
            navSurface = surface;
            text = color(dark ? "#F2F5F8" : "#171A20");
            muted = color(dark ? "#9AA4B2" : usesWallpaper ? "#3E4C5B" : "#68707D");
            accent = color(dark ? "#A6C4E2" : usesWallpaper ? "#2F4E68" : "#2D4B6B");
            onAccent = dark ? bg : Color.WHITE;
            boolean glassTokens = liquidGlass && !reducedTransparencyEnabled();
            line = glassTokens ? (dark ? 0x26FFFFFF : 0x1F0F2D46) : color(dark ? "#2A2F3A" : "#E7E9EF");
            soft = glassTokens ? (dark ? 0x24FFFFFF : 0x120F2D46) : color(dark ? "#262A34" : "#ECEDF2");
            onSoft = accent;
            tertiaryContainer = soft;
        }
        warning = color(dark ? "#F2BE68" : usesWallpaper ? "#8A5812" : "#9A6416");
        danger = color(dark ? "#F28B8B" : usesWallpaper ? "#A43636" : "#B43C3C");
        liveCyan = color(dark ? "#4CC9F0" : "#0284C7");
        gateAmber = color(dark ? "#F59E0B" : "#B45309");
        okEmerald = color(dark ? "#34D399" : "#059669");
        errCoral = color(dark ? "#FB7185" : "#E11D48");
        claudeTint = color(dark ? "#E59872" : "#B45835");
        codexTint = color(dark ? "#34D399" : "#0D8A6A");
        agyTint = color(dark ? "#818CF8" : "#4F46E5");
        Typeface loaded;
        try { loaded = Typeface.createFromAsset(activity.getAssets(), "fonts/MiSans-Regular.ttf"); }
        catch (RuntimeException unavailable) { loaded = Typeface.create("sans-serif", Typeface.NORMAL); }
        regular = loaded;
        medium = android.os.Build.VERSION.SDK_INT >= 28 ? Typeface.create(loaded, 500, false)
                : Typeface.create(loaded, Typeface.BOLD);
        strong = android.os.Build.VERSION.SDK_INT >= 28 ? Typeface.create(loaded, 600, false)
                : Typeface.create(loaded, Typeface.BOLD);
        mono = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL);
        monoStrong = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD);
    }

    public int dp(float value) { return Math.round(value * activity.getResources().getDisplayMetrics().density); }
    public float sp(float value) { return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, activity.getResources().getDisplayMetrics()); }
    private static int color(String value) { return Color.parseColor(value); }
    private int sysColor(int resId, int fallback) {
        try { return activity.getColor(resId) | 0xFF000000; }
        catch (RuntimeException unavailable) { return fallback; }
    }
    public LinearLayout column() { LinearLayout result = new LinearLayout(activity); result.setOrientation(LinearLayout.VERTICAL); return result; }
    public LinearLayout row() { LinearLayout result = new LinearLayout(activity); result.setOrientation(LinearLayout.HORIZONTAL); result.setGravity(Gravity.CENTER_VERTICAL); return result; }
    public TextView rawText(String value, float size, boolean bold) {
        TextView result = new TextView(activity);
        MonitorI18n.markRaw(result);
        result.setText(value == null ? "" : value); result.setTextColor(text);
        result.setTextSize(size); result.setTypeface(bold ? strong : regular);
        result.setIncludeFontPadding(false); applyBodySpacing(result);
        return result;
    }
    public TextView text(String value, float size, boolean bold) {
        TextView result = new TextView(activity);
        String display = value == null ? "" : (value.length() <= 220 ? MonitorI18n.tr(value) : value);
        result.setText(display); result.setTextColor(text);
        result.setTextSize(size); result.setTypeface(bold ? strong : regular);
        result.setIncludeFontPadding(false); applyBodySpacing(result);
        return result;
    }
    public TextView text(String value, float size) { return text(value, size, false); }
    public TextView text(String value) { return text(value, 15, false); }
    public TextView tabular(String value, float size, boolean bold) {
        TextView result = new TextView(activity);
        String display = value == null ? "" : (value.length() <= 160 ? MonitorI18n.tr(value) : value);
        result.setText(display);
        result.setTextColor(text);
        result.setTextSize(size);
        result.setTypeface(bold ? strong : medium);
        result.setFontFeatureSettings("tnum");
        result.setIncludeFontPadding(false);
        applyControlSpacing(result);
        return result;
    }
    public FrameLayout tintedBadge(String iconName, int accentColor, int boxDp, int glyphDp) {
        FrameLayout badge = new FrameLayout(activity);
        int fill = withAlpha(accentColor, isMaterial ? (dark ? 56 : 34) : (dark ? 42 : 24));
        float badgeRadius = isMaterial ? (boxDp * 0.5f) : Math.max(10f, boxDp * 0.31f);
        badge.setBackground(rounded(fill, badgeRadius));
        badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        Icon glyph = new Icon(iconName, accentColor);
        glyph.glyphSize = glyphDp;
        glyph.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        badge.addView(glyph, new FrameLayout.LayoutParams(dp(glyphDp), dp(glyphDp), Gravity.CENTER));
        badge.setLayoutParams(new LinearLayout.LayoutParams(dp(boxDp), dp(boxDp)));
        return badge;
    }
    public TextView mono(String value, float size, boolean bold) {
        TextView result = new TextView(activity);
        result.setText(value == null ? "" : value);
        result.setTextColor(text);
        result.setTextSize(size);
        result.setTypeface(bold ? monoStrong : mono);
        result.setFontFeatureSettings("tnum");
        result.setIncludeFontPadding(false);
        applyControlSpacing(result);
        return result;
    }
    public void applyTabular(TextView view) {
        if (view != null) view.setFontFeatureSettings("tnum");
    }
    public void tickHaptic(View view) {
        if (view == null) return;
        try {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        } catch (RuntimeException ignored) { }
    }
    public int toolAccent(String tool) {
        if ("claude".equals(tool)) return claudeTint;
        if ("codex".equals(tool)) return codexTint;
        if ("antigravity".equals(tool)) return agyTint;
        return accent;
    }
    public int statusAccent(String state) {
        if ("waiting".equals(state)) return gateAmber;
        if ("error".equals(state)) return errCoral;
        if ("running".equals(state)) return liveCyan;
        if ("online".equals(state)) return okEmerald;
        return muted;
    }
    public int railColor(String state, String tool) {
        if ("waiting".equals(state)) return gateAmber;
        if ("error".equals(state)) return errCoral;
        if ("running".equals(state)) return liveCyan;
        if ("online".equals(state)) return okEmerald;
        if ("completed".equals(state) || "idle".equals(state)) return toolAccent(tool);
        return line;
    }
    public static int withAlpha(int rgb, int alpha) {
        return (Math.max(0, Math.min(255, alpha)) << 24) | (rgb & 0x00FFFFFF);
    }
    public static int blendColor(int base, int tint, float ratio) {
        float t = Math.max(0f, Math.min(1f, ratio));
        int r = Math.round(Color.red(base) * (1f - t) + Color.red(tint) * t);
        int g = Math.round(Color.green(base) * (1f - t) + Color.green(tint) * t);
        int b = Math.round(Color.blue(base) * (1f - t) + Color.blue(tint) * t);
        return Color.argb(Color.alpha(base), r, g, b);
    }
    /** Reading copy shares a comfortable rhythm without imposing fixed text heights. */
    public void applyBodySpacing(TextView view) { view.setLineSpacing(dp(6), 1.12f); }
    /** Labels and controls keep their natural line height, including when they wrap. */
    public void applyControlSpacing(TextView view) { view.setLineSpacing(0, 1f); }
    public TextView body(String value, float size) {
        TextView result = text(value, size); result.setTextColor(muted); return result;
    }
    public TextView body(String value) { return body(value, 15); }
    public TextView heading(String value, float size) {
        TextView result = text(value, size, true);
        applyControlSpacing(result);
        if (usesWallpaper) {
            result.setShadowLayer(dp(5), 0, dp(1), dark ? 0x80000000 : 0x55FFFFFF);
        }
        if (android.os.Build.VERSION.SDK_INT >= 28) result.setAccessibilityHeading(true);
        return result;
    }

    /** Pre-compute a deep, Dock-matched optical frost buffer once so Liquid Glass cards refract seamlessly at 120fps. */
    public void setWallpaperBitmap(Bitmap source) {
        if (source == null || source.isRecycled() || source.getWidth() <= 0 || source.getHeight() <= 0) {
            blurredWallpaper = null;
            blurredWallpaperShader = null;
            return;
        }
        try {
            int maxDim = 76;
            float scale = Math.min(1f, (float) maxDim / Math.max(source.getWidth(), source.getHeight()));
            int w = Math.max(8, Math.min(96, Math.round(source.getWidth() * scale)));
            int h = Math.max(8, Math.min(96, Math.round(source.getHeight() * scale)));
            Bitmap scaled = Bitmap.createScaledBitmap(source, w, h, true);
            int[] px = new int[w * h];
            int[] scratch = new int[w * h];
            scaled.getPixels(px, 0, w, 0, 0, w, h);
            if (scaled != source) scaled.recycle();
            boxBlur(px, scratch, w, h, true, 5);
            boxBlur(scratch, px, w, h, false, 5);
            boxBlur(px, scratch, w, h, true, 5);
            boxBlur(scratch, px, w, h, false, 5);
            for (int i = 0; i < px.length; i++) {
                int c = px[i];
                int r = (c >>> 16) & 255;
                int g = (c >>> 8) & 255;
                int b = c & 255;
                float lum = 0.2126f * r + 0.7152f * g + 0.0722f * b;
                int nr = Math.max(0, Math.min(255, Math.round(lum + (r - lum) * 1.45f)));
                int ng = Math.max(0, Math.min(255, Math.round(lum + (g - lum) * 1.45f)));
                int nb = Math.max(0, Math.min(255, Math.round(lum + (b - lum) * 1.45f)));
                px[i] = 0xFF000000 | (nr << 16) | (ng << 8) | nb;
            }
            Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            out.setHasAlpha(false);
            out.setPixels(px, 0, w, 0, 0, w, h);
            blurredWallpaper = out;
            blurredWallpaperShader = new BitmapShader(out, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        } catch (Throwable ignored) {
            blurredWallpaper = null;
            blurredWallpaperShader = null;
        }
    }

    private static void boxBlur(int[] in, int[] out, int w, int h, boolean horiz, int radius) {
        int div = radius * 2 + 1;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int r = 0, g = 0, b = 0;
                for (int k = -radius; k <= radius; k++) {
                    int sx = horiz ? Math.max(0, Math.min(w - 1, x + k)) : x;
                    int sy = horiz ? y : Math.max(0, Math.min(h - 1, y + k));
                    int c = in[sy * w + sx];
                    r += (c >>> 16) & 255;
                    g += (c >>> 8) & 255;
                    b += c & 255;
                }
                out[y * w + x] = 0xFF000000 | ((r / div) << 16) | ((g / div) << 8) | (b / div);
            }
        }
    }
    public void applyFont(View view) {
        if (view instanceof TextView) {
            TextView label = (TextView) view;
            Typeface current = label.getTypeface();
            if (current != mono && current != monoStrong) {
                if (android.os.Build.VERSION.SDK_INT >= 28 && current != null)
                    label.setTypeface(Typeface.create(regular, current.getWeight(), current.isItalic()));
                else label.setTypeface(Typeface.create(regular, current == null ? Typeface.NORMAL : current.getStyle()));
            }
        }
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) applyFont(((ViewGroup) view).getChildAt(i));
    }
    public Drawable rounded(int fill, float radius) {
        GradientDrawable drawable = new GradientDrawable(); drawable.setColor(fill); drawable.setCornerRadius(dp(radius)); return drawable;
    }
    public Drawable bordered(int fill, float radius) {
        GradientDrawable drawable = (GradientDrawable) rounded(fill, radius); drawable.setStroke(dp(1), line); return drawable;
    }
    /** A quiet light field behind navigation, fading into the solid reading surface. */
    public Drawable headerLight() {
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{bg, usesWallpaper ? (0xe6000000 | (bg & 0x00ffffff)) : bg});
    }
    /** Seamless frosted-glass or feathered-canvas top/bottom bar material with zero boxy slab. */
    public Drawable compactHeaderMaterial() {
        return compactHeaderMaterial(reducedTransparencyEnabled());
    }
    Drawable compactHeaderMaterial(boolean opaque) {
        return new FrostedBarDrawable(opaque);
    }
    public int headerTopColor() { return bg; }
    /** Each header action owns its material; the group adds no second capsule or shadow. */
    public LinearLayout headerActions() {
        return row();
    }
    public Drawable ripple(int fill, float radius) {
        return new RippleDrawable(ColorStateList.valueOf(dark ? 0x25FFFFFF : 0x12466987), rounded(fill, radius), rounded(Color.WHITE, radius));
    }
    public Drawable borderedRipple(int fill, float radius) {
        return new RippleDrawable(ColorStateList.valueOf(dark ? 0x20FFFFFF : 0x12466987), bordered(fill, radius), rounded(Color.WHITE, radius));
    }
    /** Precision glass card material with 1dp top specular catchlight and optional left semantic/brand rail. */
    public Drawable specularCard(int fill, float radius, int railColor, boolean activeGlow) {
        return new SpecularCardDrawable(fill, dp(radius), railColor, activeGlow);
    }
    public Drawable specularCardRipple(int fill, float radius, int railColor, boolean activeGlow) {
        return new RippleDrawable(
                ColorStateList.valueOf(dark ? 0x22FFFFFF : 0x143E6382),
                specularCard(fill, radius, railColor, activeGlow),
                rounded(Color.WHITE, radius));
    }
    public LinearLayout card() {
        LinearLayout result = column(); result.setPadding(dp(18), dp(16), dp(18), dp(16));
        result.setBackground(specularCard(surface, CARD_RADIUS, 0, false)); return result;
    }
    public View space(float height) { View result = new View(activity); result.setLayoutParams(new LinearLayout.LayoutParams(1, dp(height))); return result; }
    public TextView button(String label, Runnable action) { return button(label, true, action); }
    public TextView button(String label, boolean primary, Runnable action) {
        TextView result = text(label, 15, true); result.setTypeface(medium); result.setGravity(Gravity.CENTER);
        applyControlSpacing(result);
        result.setPadding(dp(16), dp(12), dp(16), dp(12)); result.setMinHeight(dp(48));
        float btnRadius = isMaterial ? 28f : CONTROL_RADIUS;
        if (isMaterial) {
            result.setTextColor(primary ? onAccent : onSoft);
            int rippleTint = withAlpha(primary ? onAccent : onSoft, 30);
            result.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(rippleTint),
                    rounded(primary ? accent : soft, btnRadius),
                    rounded(Color.WHITE, btnRadius)));
        } else {
            result.setTextColor(primary ? (dark ? bg : Color.WHITE) : accent);
            result.setBackground(ripple(primary ? accent : soft, btnRadius));
        }
        result.setFocusable(true); result.setClickable(true); result.setOnClickListener(v -> { if (action != null) action.run(); });
        pressFeedback(result, .98f);
        result.setAccessibilityDelegate(buttonAccessibility());
        return result;
    }
    public void styleSwitch(Switch sw) {
        if (sw == null) return;
        int checkedThumb = accent;
        int uncheckedThumb = muted;
        int checkedTrack = withAlpha(accent, isMaterial ? (dark ? 105 : 75) : (dark ? 90 : 65));
        int uncheckedTrack = isMaterial ? withAlpha(line, dark ? 165 : 145) : line;
        sw.setThumbTintList(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{checkedThumb, uncheckedThumb}));
        sw.setTrackTintList(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{checkedTrack, uncheckedTrack}));
    }
    /** A secondary action keeps its touch target without competing with page content. */
    public TextView quietButton(String label, Runnable action) {
        TextView result = button(label, false, action);
        result.setTextSize(14); result.setTextColor(muted);
        result.setBackground(ripple(Color.TRANSPARENT, 10));
        result.setPadding(dp(12), dp(10), dp(12), dp(10));
        return result;
    }
    public View iconButton(String name, String description, Runnable action) {
        String locDesc = description == null ? "" : MonitorI18n.tr(description);
        Icon result = new Icon(name, accent);
        result.setMinimumWidth(dp(48)); result.setMinimumHeight(dp(48));
        result.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48))); result.setBackground(ripple(Color.TRANSPARENT, 16));
        result.setContentDescription(locDesc); result.setFocusable(true); result.setClickable(true);
        result.setTooltipText(locDesc);
        result.setOnClickListener(v -> { if (action != null) action.run(); }); result.setAccessibilityDelegate(buttonAccessibility());
        pressFeedback(result, .96f);
        return result;
    }
    /** A 36 dp quiet surface and a 20 dp glyph inside a 48 dp accessible touch target. */
    public View headerIconButton(String name, String description, Runnable action) {
        Icon result = (Icon) iconButton(name, description, action);
        result.glyphSize = 20;
        setHeaderIconSelected(result, false);
        return result;
    }
    /** Selection changes the same inset circular pill rather than a full-bleed bar. */
    public void setHeaderIconSelected(View action, boolean selected) {
        action.setSelected(selected);
        if (isMaterial) {
            if (action instanceof Icon) ((Icon) action).setInk(selected ? onAccent : onSoft);
            int material = selected ? accent : (usesWallpaper ? (dark ? 0x38FFFFFF : 0x86FFFFFF) : soft);
            action.setBackground(new InsetDrawable(ripple(material, 20), dp(4), dp(6), dp(4), dp(6)));
            return;
        }
        if (action instanceof Icon) ((Icon) action).setInk(selected ? accent : text);
        int idlePill = (usesWallpaper || liquidGlass)
                ? (dark ? 0x28FFFFFF : 0x76FFFFFF)
                : withAlpha(soft, dark ? 155 : 195);
        int material = selected ? withAlpha(accent, dark ? 68 : 42) : idlePill;
        action.setBackground(new InsetDrawable(ripple(material, 18), dp(4), dp(6), dp(4), dp(6)));
    }
    public View icon(String name, int size) {
        Icon result = new Icon(name, muted); result.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
        result.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO); return result;
    }
    public ImageView brand(String tool, int size) {
        ImageView result = new ImageView(activity); result.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
        result.setScaleType(ImageView.ScaleType.FIT_CENTER); bindBrand(result, tool);
        result.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO); return result;
    }
    public ImageView monitorBrand(int size) {
        ImageView result = new ImageView(activity); result.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
        result.setScaleType(ImageView.ScaleType.FIT_CENTER); result.setImageResource(R.drawable.monitor_brand);
        result.setBackground(rounded(Color.WHITE, isMaterial ? size * 0.30f : size * 0.24f));
        result.setClipToOutline(true);
        result.setContentDescription("Monitor"); return result;
    }
    public void bindBrand(ImageView view, String tool) {
        int resource = "claude".equals(tool) ? R.drawable.claude : "codex".equals(tool) ? R.drawable.codex
                : "antigravity".equals(tool) ? R.drawable.antigravity : R.drawable.app_icon;
        Object last = view.getTag(); if (!(last instanceof Integer) || ((Integer)last) != resource) { view.setImageResource(resource); view.setTag(resource); }
    }
    /** Text is always present: source identity never relies on icon recognition or color. */
    public LinearLayout toolBadge(String tool) {
        LinearLayout result = row(); result.setPadding(0, dp(4), 0, dp(4));
        result.addView(brand(tool, 16));
        TextView label = text("", 12); label.setMaxLines(1); label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams words = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        words.setMarginStart(dp(6)); result.addView(label, words); bindToolBadge(result, tool);
        result.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO); return result;
    }
    public void bindToolBadge(LinearLayout badge, String tool) {
        String source = NativeScreenPolicy.toolIndex(tool) > 0 ? tool : "other";
        if (source.equals(badge.getTag())) return;
        bindBrand((ImageView) badge.getChildAt(0), source);
        TextView label = (TextView) badge.getChildAt(1); label.setText(NativeListPresentation.toolLabel(source));
        label.setTextColor(muted); badge.setBackground(null); badge.setTag(source);
    }
    public LinearLayout taskIdentity(String tool, String computer) {
        LinearLayout result = toolBadge(tool);
        TextView label = (TextView) result.getChildAt(1);
        LinearLayout.LayoutParams words = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        words.setMarginStart(dp(6)); label.setLayoutParams(words);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        result.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        bindTaskIdentity(result, tool, computer); return result;
    }
    public void bindTaskIdentity(LinearLayout badge, String tool, String computer) {
        bindTaskIdentity(badge, tool, computer, "");
    }
    public void bindTaskIdentity(LinearLayout badge, String tool, String computer, String project) {
        bindToolBadge(badge, tool);
        String brand = "claude".equals(tool) ? "Claude" : NativeListPresentation.toolLabel(tool);
        String identity = LivePresentation.identity(brand, computer, true);
        if (project != null && !project.trim().isEmpty()) {
            identity = identity + " · " + project.trim();
        }
        TextView label = (TextView) badge.getChildAt(1);
        label.setTextSize(12.5f);
        label.setTypeface(regular);
        label.setTextColor(muted);
        if (!android.text.TextUtils.equals(label.getText(), identity)) {
            label.setText(identity);
        }
        badge.setContentDescription(identity);
    }
    public boolean motionEnabled() { return ValueAnimator.areAnimatorsEnabled(); }
    public boolean highContrastEnabled() { return secureFlag("high_text_contrast_enabled"); }
    /** Android has no universal reduce-transparency switch; honor readable vendor settings too. */
    public boolean reducedTransparencyEnabled() {
        return highContrastEnabled() || secureFlag("accessibility_reduce_transparency")
                || secureFlag("reduce_transparency") || systemFlag("accessibility_reduce_transparency")
                || systemFlag("reduce_transparency");
    }
    private boolean secureFlag(String key) {
        try { return Settings.Secure.getInt(activity.getContentResolver(), key, 0) != 0; }
        catch (RuntimeException unavailable) { return false; }
    }
    private boolean systemFlag(String key) {
        try { return Settings.System.getInt(activity.getContentResolver(), key, 0) != 0; }
        catch (RuntimeException unavailable) { return false; }
    }
    /** Uses drawable-state animations, leaving scrolling and accessibility gestures untouched. */
    public void pressFeedback(View view, float pressedScale) {
        if (!motionEnabled()) { view.setStateListAnimator(null); return; }
        StateListAnimator states = new StateListAnimator();
        ObjectAnimator press = ObjectAnimator.ofPropertyValuesHolder(view,
                PropertyValuesHolder.ofFloat(View.SCALE_X, pressedScale), PropertyValuesHolder.ofFloat(View.SCALE_Y, pressedScale));
        press.setDuration(100); press.setInterpolator(new PathInterpolator(.2f, .8f, .2f, 1f));
        ObjectAnimator release = ObjectAnimator.ofPropertyValuesHolder(view,
                PropertyValuesHolder.ofFloat(View.SCALE_X, 1f), PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f));
        release.setDuration(220); release.setInterpolator(new PathInterpolator(.16f, 1f, .3f, 1f));
        states.addState(new int[]{android.R.attr.state_pressed, android.R.attr.state_enabled}, press);
        states.addState(new int[]{}, release); view.setStateListAnimator(states);
    }
    /** A short, local transition for newly opened content; refreshing rows never calls this. */
    public void reveal(View view) {
        view.animate().cancel(); view.setAlpha(1f); view.setTranslationY(0f);
        if (!motionEnabled()) return;
        view.setAlpha(.9f); view.setTranslationY(dp(6));
        view.animate().alpha(1f).translationY(0f).setDuration(240).setInterpolator(new PathInterpolator(.2f, .8f, .2f, 1f)).start();
    }
    /** New page content only: no data reload, outgoing capture or animation of live row refreshes. */
    public void transitionPage(View incoming, String previous, String next) {
        transitionPage(incoming, previous, next, "");
    }
    public void transitionPage(View incoming, String previous, String next, String taskReturnDevice) {
        incoming.animate().cancel(); incoming.setAlpha(1f); incoming.setTranslationX(0f); incoming.setTranslationY(0f);
        if (!motionEnabled()) return;
        int direction = NativeNavigationPolicy.transitionDirection(previous, next, taskReturnDevice);
        if (direction == 0) return;
        incoming.setTranslationX(dp(direction > 0 ? 12 : -12));
        incoming.setAlpha(.92f);
        incoming.animate().withLayer().alpha(1f).translationX(0f).translationY(0f).setDuration(200)
                .setInterpolator(new PathInterpolator(.2f, .9f, .2f, 1f)).start();
    }
    public static View.AccessibilityDelegate buttonAccessibility() {
        return new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info); info.setClassName("android.widget.Button");
            }
        };
    }
    public Drawable background() {
        return new ColorDrawable(bg);
    }

    public DotMatrixView dotMatrix(int columns) {
        return new DotMatrixView(columns);
    }

    /** Hardware-inspired 2xN micro-LED dot-matrix pulse indicator (Nothing OS / Status Board style). */
    public final class DotMatrixView extends View {
        private final int cols;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private String mode = "standby";
        private int tintColor = muted;
        private float phase = 0f;
        private ValueAnimator animator;

        public DotMatrixView(int columns) {
            super(activity);
            this.cols = Math.max(3, columns);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            int dot = Math.max(2, dp(2.6f));
            int gap = Math.max(2, dp(2.2f));
            int w = cols * dot + (cols - 1) * gap;
            int h = 2 * dot + gap;
            setLayoutParams(new LinearLayout.LayoutParams(w, h));
        }

        public void setState(String nextMode, int color) {
            String normalized = nextMode == null ? "standby" : nextMode;
            if (!normalized.equals(mode) || tintColor != color) {
                mode = normalized;
                tintColor = color;
                syncAnimation();
                invalidate();
            }
        }

        private boolean shouldAnimate() {
            return isAttachedToWindow() && getVisibility() == VISIBLE && motionEnabled()
                    && ("running".equals(mode) || "waiting".equals(mode));
        }

        private void syncAnimation() {
            if (shouldAnimate()) {
                if (animator == null) {
                    animator = ValueAnimator.ofFloat(0f, 1f);
                    animator.setDuration("waiting".equals(mode) ? 1400 : 1050);
                    animator.setRepeatCount(ValueAnimator.INFINITE);
                    animator.setInterpolator(new LinearInterpolator());
                    animator.addUpdateListener(a -> {
                        phase = (Float) a.getAnimatedValue();
                        invalidate();
                    });
                } else {
                    animator.setDuration("waiting".equals(mode) ? 1400 : 1050);
                }
                if (!animator.isStarted()) animator.start();
            } else if (animator != null) {
                animator.cancel();
                phase = 0f;
            }
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            syncAnimation();
        }

        @Override protected void onDetachedFromWindow() {
            if (animator != null) animator.cancel();
            super.onDetachedFromWindow();
        }

        @Override protected void onVisibilityChanged(View changedView, int visibility) {
            super.onVisibilityChanged(changedView, visibility);
            syncAnimation();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float dot = Math.max(2f, dp(2.6f));
            float gap = Math.max(2f, dp(2.2f));
            float r = dot / 2f;
            float startY = Math.max(0f, (getHeight() - (2f * dot + gap)) / 2f);
            paint.setStyle(Paint.Style.FILL);

            for (int row = 0; row < 2; row++) {
                float cy = startY + row * (dot + gap) + r;
                for (int col = 0; col < cols; col++) {
                    float cx = col * (dot + gap) + r;
                    float intensity;
                    switch (mode) {
                        case "running": {
                            if (motionEnabled()) {
                                float wavePos = phase * cols;
                                float dist = Math.abs(((col - wavePos + cols * 1.5f) % cols) - cols * 0.5f);
                                float rowShift = row == 1 ? 0.14f : 0f;
                                intensity = Math.max(0.18f, Math.min(1f, 1.08f - (dist + rowShift) * 0.42f));
                            } else {
                                intensity = (col + row) % 3 != 0 ? 0.95f : 0.25f;
                            }
                            break;
                        }
                        case "waiting": {
                            boolean primaryCell = (row + col) % 2 == 0;
                            if (motionEnabled()) {
                                float pulse = 0.5f + 0.5f * (float) Math.sin(phase * Math.PI * 2.0);
                                intensity = primaryCell ? (0.48f + 0.52f * pulse) : (0.95f - 0.55f * pulse);
                            } else {
                                intensity = primaryCell ? 0.95f : 0.30f;
                            }
                            break;
                        }
                        case "error":
                            intensity = (col == 0 || col == cols - 1 || (col + row) % 2 == 0) ? 0.96f : 0.26f;
                            break;
                        case "online":
                            intensity = col >= cols - 3 ? 0.92f : (row == 1 ? 0.48f : 0.24f);
                            break;
                        default:
                            intensity = (col == cols - 1 && row == 0) || (col == cols - 2 && row == 1) ? 0.55f : 0.20f;
                            break;
                    }
                    paint.setColor(withAlpha(tintColor, Math.round(255f * intensity)));
                    canvas.drawCircle(cx, cy, r, paint);
                }
            }
        }
    }

    private BitmapShader ensureGrainShader() {
        if (grainShader != null && grainBitmap != null && !grainBitmap.isRecycled()) return grainShader;
        try {
            int size = 64;
            int[] pixels = new int[size * size];
            java.util.Random rng = new java.util.Random(7);
            for (int i = 0; i < pixels.length; i++) {
                int alpha = rng.nextInt(19);
                int rgb = rng.nextBoolean() ? 0x00FFFFFF : 0x00000000;
                pixels[i] = (alpha << 24) | rgb;
            }
            Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            bmp.setPixels(pixels, 0, size, 0, 0, size, size);
            grainBitmap = bmp;
            grainShader = new BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        } catch (Throwable ignored) {
            grainBitmap = null;
            grainShader = null;
        }
        return grainShader;
    }

    private final class SpecularCardDrawable extends Drawable {
        private final int fillColor, railColor;
        private final float radius;
        private final boolean activeGlow;
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint grainPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint innerGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF fillRect = new RectF();
        private final RectF innerRect = new RectF();
        private final RectF strokeRect = new RectF();
        private final RectF haloRect = new RectF();
        private final Matrix wpMatrix = new Matrix();
        private final Path clipPath = new Path();
        private final int[] viewLoc = new int[2];
        private String cachedGlassKey = "";
        private int drawableAlpha = 255;

        SpecularCardDrawable(int fill, float radiusPx, int rail, boolean glow) {
            this.fillColor = fill;
            this.radius = radiusPx;
            this.railColor = rail;
            this.activeGlow = glow;
            fillPaint.setStyle(Paint.Style.FILL);
            glowPaint.setStyle(Paint.Style.FILL);
            grainPaint.setStyle(Paint.Style.FILL);
            grainPaint.setAlpha(dark ? 60 : 45);
            innerGlowPaint.setStyle(Paint.Style.STROKE);
            innerGlowPaint.setStrokeWidth(dp(6));
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(Math.max(1f, dp(1f)));
        }

        @Override protected void onBoundsChange(Rect b) {
            super.onBoundsChange(b);
            fillRect.set(b.left, b.top, b.right, b.bottom);
            float innerInset = dp(3);
            innerRect.set(b.left + innerInset, b.top + innerInset, b.right - innerInset, b.bottom - innerInset);
            float sw = strokePaint.getStrokeWidth();
            strokeRect.set(b.left + sw * 0.5f, b.top + sw * 0.5f, b.right - sw * 0.5f, b.bottom - sw * 0.5f);
            clipPath.reset();
            clipPath.addRoundRect(fillRect, radius, radius, Path.Direction.CW);
            cachedGlassKey = "";
        }

        private void updateGlassShaders() {
            boolean hasWp = usesWallpaper && blurredWallpaper != null && !blurredWallpaper.isRecycled();
            String key = glassStyle + "|" + (dark ? "1" : "0") + "|" + (hasWp ? "1" : "0") + "|" + Math.round(fillRect.width()) + "x" + Math.round(fillRect.height());
            if (key.equals(cachedGlassKey)) return;
            cachedGlassKey = key;

            int topGlass, botGlass;
            if ("subtle".equals(glassStyle)) {
                topGlass = dark ? (hasWp ? 0xCE283442 : 0xDC26313E) : (hasWp ? 0xDCFFFFFF : 0xEAFFFFFF);
                botGlass = dark ? (hasWp ? 0xD81A222C : 0xE61B222B) : (hasWp ? 0xCFEEF3F8 : 0xE0F1F5FA);
            } else if ("clear".equals(glassStyle)) {
                topGlass = dark ? (hasWp ? 0x5C2C3A48 : 0x8A2B3946) : (hasWp ? 0x6EFFFFFF : 0x9EFFFFFF);
                botGlass = dark ? (hasWp ? 0x6E1A2430 : 0xA01A232D) : (hasWp ? 0x5AF5F8FB : 0x8AF2F5F9);
            } else {
                // "balanced": matches NativeGlassNavigation bottom Dock material
                topGlass = dark ? (hasWp ? 0x8A2C3846 : 0xB02A3542) : (hasWp ? 0x9AFFFFFF : 0xC0FFFFFF);
                botGlass = dark ? (hasWp ? 0x9C1B232D : 0xC01C242E) : (hasWp ? 0x86F3F6FA : 0xAEF0F4F9);
            }
            glowPaint.setShader(new LinearGradient(
                    0, fillRect.top, 0, fillRect.bottom,
                    topGlass, botGlass, Shader.TileMode.CLAMP));

            grainPaint.setShader(ensureGrainShader());
            grainPaint.setAlpha((drawableAlpha * (dark ? 60 : 45)) / 255);

            innerGlowPaint.setShader(new LinearGradient(
                    0, fillRect.top, 0, fillRect.bottom,
                    new int[]{
                            dark ? 0x14FFFFFF : 0x3DFFFFFF,
                            0x00FFFFFF,
                            0x00FFFFFF,
                            dark ? 0x0AFFFFFF : 0x26FFFFFF
                    },
                    new float[]{0f, 0.35f, 0.7f, 1f}, Shader.TileMode.CLAMP));

            strokePaint.setShader(new LinearGradient(
                    fillRect.left, fillRect.top, fillRect.right, fillRect.bottom,
                    new int[]{
                            dark ? 0x8CFFFFFF : 0xFFFFFFFF,
                            dark ? 0x1AFFFFFF : 0x66FFFFFF,
                            dark ? 0x0DFFFFFF : 0x40FFFFFF,
                            dark ? 0x59FFFFFF : 0xCCFFFFFF
                    },
                    new float[]{0f, 0.35f, 0.65f, 1f}, Shader.TileMode.CLAMP));
        }

        private View findHostView() {
            Callback cb = getCallback();
            int guard = 0;
            while (cb instanceof Drawable && guard++ < 6) {
                cb = ((Drawable) cb).getCallback();
            }
            return cb instanceof View ? (View) cb : null;
        }

        @Override public void draw(Canvas canvas) {
            if (fillRect.isEmpty()) return;
            if (isMaterial) {
                strokePaint.setShader(null);
                if (usesWallpaper && fillColor == surface) {
                    fillPaint.setColor(withAlpha(surface, dark ? 236 : 242));
                    canvas.drawRoundRect(fillRect, radius, radius, fillPaint);
                    strokePaint.setColor(withAlpha(line, dark ? 140 : 130));
                    float r = Math.max(0f, radius - strokePaint.getStrokeWidth() * 0.5f);
                    canvas.drawRoundRect(strokeRect, r, r, strokePaint);
                    return;
                }
                int baseFill = (activeGlow && railColor != 0)
                        ? blendColor(fillColor, railColor, dark ? 0.14f : 0.08f)
                        : fillColor;
                fillPaint.setColor(baseFill);
                canvas.drawRoundRect(fillRect, radius, radius, fillPaint);
                int borderColor = railColor != 0
                        ? withAlpha(railColor, activeGlow ? (dark ? 125 : 95) : (dark ? 90 : 65))
                        : (fillColor == surface ? withAlpha(line, dark ? 105 : 75) : 0);
                if (borderColor != 0) {
                    strokePaint.setColor(borderColor);
                    float r = Math.max(0f, radius - strokePaint.getStrokeWidth() * 0.5f);
                    canvas.drawRoundRect(strokeRect, r, r, strokePaint);
                }
                return;
            }
            boolean glass = liquidGlass && !reducedTransparencyEnabled();
            if (!glass) {
                strokePaint.setShader(null);
                if (usesWallpaper && fillColor == surface) {
                    fillPaint.setColor(dark ? 0xE61B1F27 : 0xEBFFFFFF);
                } else {
                    fillPaint.setColor(fillColor);
                }
                canvas.drawRoundRect(fillRect, radius, radius, fillPaint);
                if (usesWallpaper) {
                    strokePaint.setColor(dark ? 0x38FFFFFF : 0x66FFFFFF);
                    canvas.drawRoundRect(strokeRect, Math.max(0f, radius - strokePaint.getStrokeWidth() * 0.5f),
                            Math.max(0f, radius - strokePaint.getStrokeWidth() * 0.5f), strokePaint);
                }
                return;
            }

            updateGlassShaders();

            // 1. Soft 3-layer ambient + elevation drop shadow
            float[] shadowSpread = {dp(5), dp(3), dp(1)};
            float[] shadowOffsetY = {dp(7), dp(4), dp(1.5f)};
            int[] shadowColors = dark
                    ? new int[]{0x06000000, 0x0C000000, 0x16000000}
                    : new int[]{0x030F2D46, 0x060F2D46, 0x0A0F2D46};
            for (int i = 0; i < 3; i++) {
                float spread = shadowSpread[i];
                haloRect.set(fillRect);
                haloRect.inset(-spread, -spread);
                haloRect.offset(0, shadowOffsetY[i]);
                fillPaint.setColor(shadowColors[i]);
                canvas.drawRoundRect(haloRect, radius + spread, radius + spread, fillPaint);
            }

            // 2. Real spatially-aligned frosted wallpaper refraction (CLAMP-protected against offscreen RenderNode recording)
            Bitmap blurred = blurredWallpaper;
            BitmapShader wpShader = blurredWallpaperShader;
            if (usesWallpaper && blurred != null && wpShader != null && !blurred.isRecycled()) {
                View host = findHostView();
                View decor = activity.getWindow() != null ? activity.getWindow().getDecorView() : null;
                int dw = decor != null && decor.getWidth() > 0 ? decor.getWidth() : activity.getResources().getDisplayMetrics().widthPixels;
                int dh = decor != null && decor.getHeight() > 0 ? decor.getHeight() : activity.getResources().getDisplayMetrics().heightPixels;
                float vx = 0f, vy = 0f;
                if (host != null) {
                    host.getLocationInWindow(viewLoc);
                    vx = Math.max(0f, Math.min(dw - fillRect.width(), viewLoc[0]));
                    vy = Math.max(0f, Math.min(Math.max(0f, dh - fillRect.height()), viewLoc[1]));
                }
                float scale = Math.max((float) dw / blurred.getWidth(), (float) dh / blurred.getHeight());
                float bw = blurred.getWidth() * scale, bh = blurred.getHeight() * scale;
                wpMatrix.reset();
                wpMatrix.postScale(scale, scale);
                wpMatrix.postTranslate((dw - bw) * 0.5f - vx, (dh - bh) * 0.5f - vy);
                wpShader.setLocalMatrix(wpMatrix);
                fillPaint.setColor(Color.WHITE);
                fillPaint.setShader(wpShader);
                canvas.drawRoundRect(fillRect, radius, radius, fillPaint);
                fillPaint.setShader(null);
            }
            canvas.drawRoundRect(fillRect, radius, radius, glowPaint);
            if (grainPaint.getShader() != null) {
                canvas.drawRoundRect(fillRect, radius, radius, grainPaint);
            }

            // 3. Thick-glass edge lensing inner glow + dual-corner diagonal specular rim
            if (innerGlowPaint.getShader() != null && !innerRect.isEmpty()) {
                float glowR = Math.max(0f, radius - dp(3));
                canvas.save();
                canvas.clipPath(clipPath);
                canvas.drawRoundRect(innerRect, glowR, glowR, innerGlowPaint);
                canvas.restore();
            }
            float innerR = Math.max(0f, radius - strokePaint.getStrokeWidth() * 0.5f);
            canvas.drawRoundRect(strokeRect, innerR, innerR, strokePaint);
        }

        @Override public void setAlpha(int alpha) {
            drawableAlpha = Math.max(0, Math.min(255, alpha));
            fillPaint.setAlpha(drawableAlpha);
            glowPaint.setAlpha(drawableAlpha);
            grainPaint.setAlpha((drawableAlpha * (dark ? 60 : 45)) / 255);
            innerGlowPaint.setAlpha(drawableAlpha);
            strokePaint.setAlpha(drawableAlpha);
        }

        @Override public void setColorFilter(ColorFilter colorFilter) {
            fillPaint.setColorFilter(colorFilter);
            glowPaint.setColorFilter(colorFilter);
            grainPaint.setColorFilter(colorFilter);
            innerGlowPaint.setColorFilter(colorFilter);
            strokePaint.setColorFilter(colorFilter);
        }

        @Override public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /** Seamless zero-edge atmospheric top scrim (dissolves to 0% alpha with no horizontal cut line). */
    private final class FrostedBarDrawable extends Drawable {
        private final boolean forceOpaque;
        private final Paint washPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Rect boundsRect = new Rect();
        private int barAlpha = 255;
        private String cachedKey = "";

        FrostedBarDrawable(boolean forceOpaque) {
            this.forceOpaque = forceOpaque;
            edgePaint.setStyle(Paint.Style.STROKE);
            edgePaint.setStrokeWidth(Math.max(1f, dp(0.65f)));
        }

        @Override protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            boundsRect.set(bounds);
            cachedKey = "";
        }

        private void ensureWashShader(boolean overWallpaper) {
            int w = boundsRect.width(), h = boundsRect.height();
            String key = w + "x" + h + ":" + dark + ":" + overWallpaper + ":" + bg;
            if (key.equals(cachedKey) || h <= 0) return;
            cachedKey = key;
            int rgb = bg & 0x00FFFFFF;
            if (overWallpaper) {
                int tintRgb = dark ? 0x000D1117 : 0x00F2F6FA;
                int s0 = (dark ? 0x42000000 : 0x58000000) | tintRgb;
                int s1 = (dark ? 0x24000000 : 0x32000000) | tintRgb;
                int s2 = 0x00000000 | tintRgb;
                washPaint.setShader(new LinearGradient(
                        0, boundsRect.top, 0, boundsRect.bottom,
                        new int[]{s0, s1, s2},
                        new float[]{0f, 0.55f, 1f},
                        Shader.TileMode.CLAMP));
            } else {
                int s0 = 0x18000000 | rgb;
                int s1 = 0x00000000 | rgb;
                washPaint.setShader(new LinearGradient(
                        0, boundsRect.top, 0, boundsRect.bottom,
                        new int[]{s0, s1},
                        new float[]{0f, 1f},
                        Shader.TileMode.CLAMP));
            }
        }

        @Override public void draw(Canvas canvas) {
            if (boundsRect.isEmpty() || barAlpha <= 0) return;
            if (forceOpaque) {
                washPaint.setShader(null);
                washPaint.setColor(withAlpha(bg, barAlpha));
                canvas.drawRect(boundsRect, washPaint);
                edgePaint.setColor(withAlpha(line, (barAlpha * 110) / 255));
                float y = boundsRect.bottom - edgePaint.getStrokeWidth() * 0.5f;
                canvas.drawLine(boundsRect.left, y, boundsRect.right, y, edgePaint);
                return;
            }

            boolean overWp = usesWallpaper;
            ensureWashShader(overWp);
            washPaint.setAlpha(barAlpha);
            canvas.drawRect(boundsRect, washPaint);
        }

        @Override public void setAlpha(int alpha) {
            int clamped = Math.max(0, Math.min(255, alpha));
            if (barAlpha != clamped) {
                barAlpha = clamped;
                invalidateSelf();
            }
        }

        @Override public void setColorFilter(ColorFilter colorFilter) {
            washPaint.setColorFilter(colorFilter);
            edgePaint.setColorFilter(colorFilter);
        }

        @Override public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /** Code-owned line icons have consistent optical weight and no font-dependent glyphs. */
    public final class Icon extends View {
        private String name; private int ink; private int glyphSize = 24;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        Icon(String name, int ink) { super(activity); this.name = name == null ? "" : name; this.ink = ink; }
        public void setName(String name) { String next = name == null ? "" : name; if (!this.name.equals(next)) { this.name = next; invalidate(); } }
        public void setInk(int ink) { if (this.ink != ink) { this.ink = ink; invalidate(); } }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas); canvas.save(); float size = Math.min(Math.min(getWidth(), getHeight()), dp(glyphSize));
            canvas.translate((getWidth() - size) / 2f, (getHeight() - size) / 2f); canvas.scale(size / 24f, size / 24f);
            paint.setColor(ink); paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(1.8f); paint.setStrokeCap(Paint.Cap.ROUND); paint.setStrokeJoin(Paint.Join.ROUND);
            path.reset();
            switch (name) {
                case "back": path.moveTo(14.5f, 5.5f); path.lineTo(8, 12); path.lineTo(14.5f, 18.5f); break;
                case "chevron": path.moveTo(9.5f, 6.5f); path.lineTo(15, 12); path.lineTo(9.5f, 17.5f); break;
                case "chevron-down": path.moveTo(6.5f, 9.5f); path.lineTo(12, 15); path.lineTo(17.5f, 9.5f); break;
                case "chevron-up": path.moveTo(6.5f, 14.5f); path.lineTo(12, 9); path.lineTo(17.5f, 14.5f); break;
                case "more": paint.setStyle(Paint.Style.FILL); canvas.drawCircle(6, 12, 1.65f, paint); canvas.drawCircle(12, 12, 1.65f, paint); canvas.drawCircle(18, 12, 1.65f, paint); paint.setStyle(Paint.Style.STROKE); break;
                case "plus": path.moveTo(12, 5.5f); path.lineTo(12, 18.5f); path.moveTo(5.5f, 12); path.lineTo(18.5f, 12); break;
                case "close": path.moveTo(6.5f, 6.5f); path.lineTo(17.5f, 17.5f); path.moveTo(17.5f, 6.5f); path.lineTo(6.5f, 17.5f); break;
                case "check": path.moveTo(5, 12.5f); path.lineTo(9.5f, 17); path.lineTo(19, 7.5f); break;
                case "search": canvas.drawCircle(10.5f, 10.5f, 6.5f, paint); path.moveTo(15.5f, 15.5f); path.lineTo(20, 20); break;
                case "usage": canvas.drawRoundRect(new RectF(4, 13, 7.5f, 20), 1.6f, 1.6f, paint); canvas.drawRoundRect(new RectF(10.25f, 8.5f, 13.75f, 20), 1.6f, 1.6f, paint); canvas.drawRoundRect(new RectF(16.5f, 4, 20, 20), 1.6f, 1.6f, paint); break;
                case "error": canvas.drawCircle(12, 12, 8.5f, paint); path.moveTo(12, 7.5f); path.lineTo(12, 12.5f); path.moveTo(12, 16.5f); path.lineTo(12, 16.6f); break;
                case "account": case "user": canvas.drawCircle(12, 7.5f, 3.5f, paint); path.moveTo(4.5f, 20); path.cubicTo(4.5f, 12.5f, 19.5f, 12.5f, 19.5f, 20); path.close(); break;
                case "monitor": case "devices": canvas.drawRoundRect(new RectF(3.5f, 4, 20.5f, 16), 2.5f, 2.5f, paint); path.moveTo(12, 16); path.lineTo(12, 20); path.moveTo(8.5f, 20); path.lineTo(15.5f, 20); break;
                case "tasks": canvas.drawRoundRect(new RectF(4.5f, 3.5f, 19.5f, 20.5f), 3, 3, paint); path.moveTo(8, 8); path.lineTo(8.1f, 8); path.moveTo(11.5f, 8); path.lineTo(16, 8); path.moveTo(8, 12); path.lineTo(8.1f, 12); path.moveTo(11.5f, 12); path.lineTo(16, 12); path.moveTo(8, 16); path.lineTo(8.1f, 16); path.moveTo(11.5f, 16); path.lineTo(14.5f, 16); break;
                case "archive": canvas.drawRoundRect(new RectF(3.5f, 4, 20.5f, 8.5f), 1.5f, 1.5f, paint); path.moveTo(5, 8.5f); path.lineTo(5, 18); path.quadTo(5, 20, 7, 20); path.lineTo(17, 20); path.quadTo(19, 20, 19, 18); path.lineTo(19, 8.5f); path.moveTo(9.5f, 12.5f); path.lineTo(14.5f, 12.5f); break;
                case "restore": canvas.drawArc(new RectF(4.5f, 4.5f, 20, 20), -80, 295, false, paint); path.moveTo(4, 3.5f); path.lineTo(4, 9); path.lineTo(9.5f, 9); path.moveTo(12.25f, 8.5f); path.lineTo(12.25f, 12.5f); path.lineTo(15, 14); break;
                case "refresh": canvas.drawArc(new RectF(4, 4, 20, 20), 45, 280, false, paint); path.moveTo(20, 4); path.lineTo(20, 9); path.lineTo(15, 9); break;
                case "settings": path.moveTo(4, 7); path.lineTo(7, 7); path.moveTo(12, 7); path.lineTo(20, 7); canvas.drawCircle(9.5f, 7, 2.5f, paint); path.moveTo(4, 17); path.lineTo(12, 17); path.moveTo(17, 17); path.lineTo(20, 17); canvas.drawCircle(14.5f, 17, 2.5f, paint); break;
                case "help": canvas.drawCircle(12, 12, 8.5f, paint); path.moveTo(9.5f, 9); path.cubicTo(9.5f, 5.8f, 15.7f, 6.3f, 14.8f, 9.5f); path.cubicTo(14.4f, 11, 12, 11, 12, 13); path.moveTo(12, 16.5f); path.lineTo(12, 16.6f); break;
                case "bell": path.moveTo(6, 10); path.cubicTo(6, 3, 18, 3, 18, 10); path.lineTo(18, 14); path.quadTo(18, 15.5f, 19.5f, 17); path.lineTo(4.5f, 17); path.quadTo(6, 15.5f, 6, 14); path.close(); canvas.drawArc(new RectF(9, 16, 15, 22), 35, 110, false, paint); break;
                case "image": canvas.drawRoundRect(new RectF(3.5f, 4, 20.5f, 20), 3, 3, paint); canvas.drawCircle(8.5f, 9, 1.5f, paint); path.moveTo(4, 17); path.lineTo(10.5f, 11.5f); path.lineTo(14.5f, 15.5f); path.lineTo(17, 13.5f); path.lineTo(20, 16); break;
                case "cloud": path.moveTo(7.5f, 18.5f); path.cubicTo(1.5f, 18.5f, 1.5f, 10, 7.1f, 10); path.cubicTo(7.1f, 2.7f, 18, 2.7f, 18, 10); path.cubicTo(23, 10.5f, 22.5f, 18.5f, 17, 18.5f); path.close(); break;
                case "shield": path.moveTo(12, 3.5f); path.quadTo(16, 5.5f, 20, 6.5f); path.lineTo(19.5f, 12.5f); path.cubicTo(19, 16.5f, 16, 19, 12, 21); path.cubicTo(8, 19, 5, 16.5f, 4.5f, 12.5f); path.lineTo(4, 6.5f); path.quadTo(8, 5.5f, 12, 3.5f); path.close(); break;
                case "link": path.moveTo(9, 14.5f); path.cubicTo(6.5f, 15.5f, 4, 13.5f, 4, 11); path.cubicTo(4, 8.5f, 6, 7, 8.5f, 7); path.lineTo(10.5f, 7); path.moveTo(15, 9.5f); path.cubicTo(17.5f, 8.5f, 20, 10.5f, 20, 13); path.cubicTo(20, 15.5f, 18, 17, 15.5f, 17); path.lineTo(13.5f, 17); path.moveTo(8.5f, 12); path.lineTo(15.5f, 12); break;
                case "globe": canvas.drawCircle(12, 12, 8.5f, paint); path.moveTo(3.8f, 12); path.lineTo(20.2f, 12); canvas.drawOval(new RectF(8.2f, 3.5f, 15.8f, 20.5f), paint); break;
                case "scan": path.moveTo(8, 4); path.lineTo(6, 4); path.quadTo(4, 4, 4, 6); path.lineTo(4, 8); path.moveTo(16, 4); path.lineTo(18, 4); path.quadTo(20, 4, 20, 6); path.lineTo(20, 8); path.moveTo(20, 16); path.lineTo(20, 18); path.quadTo(20, 20, 18, 20); path.lineTo(16, 20); path.moveTo(8, 20); path.lineTo(6, 20); path.quadTo(4, 20, 4, 18); path.lineTo(4, 16); path.moveTo(7, 12); path.lineTo(17, 12); break;
                case "mic": canvas.drawRoundRect(new RectF(9, 3.5f, 15, 13.5f), 3, 3, paint); canvas.drawArc(new RectF(6, 7.5f, 18, 17), 0, 180, false, paint); path.moveTo(12, 17); path.lineTo(12, 20.5f); path.moveTo(8.5f, 20.5f); path.lineTo(15.5f, 20.5f); break;
                case "code": path.moveTo(8.5f, 8); path.lineTo(4.5f, 12); path.lineTo(8.5f, 16); path.moveTo(15.5f, 8); path.lineTo(19.5f, 12); path.lineTo(15.5f, 16); path.moveTo(13.5f, 6.5f); path.lineTo(10.5f, 17.5f); break;
                case "terminal": canvas.drawRoundRect(new RectF(3.5f, 4.5f, 20.5f, 19.5f), 2.8f, 2.8f, paint); path.moveTo(7.5f, 9.5f); path.lineTo(10.5f, 12); path.lineTo(7.5f, 14.5f); path.moveTo(12.5f, 15); path.lineTo(16.5f, 15); break;
                case "spark": path.moveTo(12, 3.5f); path.quadTo(12.5f, 11.5f, 20.5f, 12); path.quadTo(12.5f, 12.5f, 12, 20.5f); path.quadTo(11.5f, 12.5f, 3.5f, 12); path.quadTo(11.5f, 11.5f, 12, 3.5f); path.close(); break;
                case "file": path.moveTo(6, 3.5f); path.lineTo(14, 3.5f); path.lineTo(18.5f, 8); path.lineTo(18.5f, 20.5f); path.lineTo(6, 20.5f); path.close(); path.moveTo(13.5f, 3.5f); path.lineTo(13.5f, 8.5f); path.lineTo(18.5f, 8.5f); break;
                case "edit": path.moveTo(15.5f, 4.5f); path.lineTo(19.5f, 8.5f); path.lineTo(9, 19); path.lineTo(4.5f, 19.5f); path.lineTo(5, 15); path.close(); break;
                case "copy": canvas.drawRoundRect(new RectF(8.5f, 8.5f, 19.5f, 19.5f), 2.2f, 2.2f, paint); path.moveTo(15.5f, 8.5f); path.lineTo(15.5f, 6.2f); path.quadTo(15.5f, 4.5f, 13.8f, 4.5f); path.lineTo(6.2f, 4.5f); path.quadTo(4.5f, 4.5f, 4.5f, 6.2f); path.lineTo(4.5f, 13.8f); path.quadTo(4.5f, 15.5f, 6.2f, 15.5f); path.lineTo(8.5f, 15.5f); break;
                case "arrow-down": path.moveTo(12, 5); path.lineTo(12, 18.5f); path.moveTo(6.5f, 13.5f); path.lineTo(12, 19); path.lineTo(17.5f, 13.5f); break;
                case "arrow-up": path.moveTo(12, 19); path.lineTo(12, 5.5f); path.moveTo(6.5f, 10.5f); path.lineTo(12, 5); path.lineTo(17.5f, 10.5f); break;
                case "fold": path.moveTo(7.5f, 5.5f); path.lineTo(12, 10); path.lineTo(16.5f, 5.5f); path.moveTo(7.5f, 18.5f); path.lineTo(12, 14); path.lineTo(16.5f, 18.5f); break;
                case "unfold": path.moveTo(7.5f, 9.5f); path.lineTo(12, 5); path.lineTo(16.5f, 9.5f); path.moveTo(7.5f, 14.5f); path.lineTo(12, 19); path.lineTo(16.5f, 14.5f); break;
                case "bolt": path.moveTo(13, 3.5f); path.lineTo(5.5f, 13); path.lineTo(11.5f, 13); path.lineTo(11, 20.5f); path.lineTo(18.5f, 11); path.lineTo(12.5f, 11); path.close(); break;
                case "palette": canvas.drawCircle(12, 12, 8.5f, paint); paint.setStyle(Paint.Style.FILL); canvas.drawCircle(9, 9.5f, 1.2f, paint); canvas.drawCircle(13.5f, 8.2f, 1.2f, paint); canvas.drawCircle(15.8f, 11.8f, 1.2f, paint); canvas.drawCircle(9.8f, 14.5f, 1.3f, paint); paint.setStyle(Paint.Style.STROKE); break;
                case "logout": path.moveTo(10, 4); path.lineTo(6, 4); path.quadTo(4, 4, 4, 6); path.lineTo(4, 18); path.quadTo(4, 20, 6, 20); path.lineTo(10, 20); path.moveTo(10, 12); path.lineTo(20, 12); path.moveTo(16.5f, 8.5f); path.lineTo(20, 12); path.lineTo(16.5f, 15.5f); break;
                case "": break;
                default: canvas.drawRoundRect(new RectF(4, 4, 20, 20), 5, 5, paint); path.moveTo(8, 12); path.lineTo(16, 12); break;
            }
            canvas.drawPath(path, paint); canvas.restore();
        }
    }
}
