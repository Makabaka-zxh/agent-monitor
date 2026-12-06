package com.agentmonitor.live;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

/** Separate on-device visual preference, independent of login and private server settings. */
public final class NativeAppearancePreferences {
    private NativeAppearancePreferences() {}
    public static String uiStyle(Context context) {
        SharedPreferences prefs = context.getSharedPreferences("native_appearance", Context.MODE_PRIVATE);
        if (!prefs.contains("ui_style")) {
            return DeviceBrand.detect(Build.MANUFACTURER, Build.BRAND) == DeviceBrand.GOOGLE ? "material" : "ios";
        }
        return NativeAppearancePolicy.uiStyle(prefs.getString("ui_style", "ios"));
    }
    public static void setUiStyle(Context context, String style) {
        context.getSharedPreferences("native_appearance", Context.MODE_PRIVATE).edit()
                .putString("ui_style", NativeAppearancePolicy.uiStyle(style)).apply();
    }
    public static boolean dynamicColor(Context context) {
        return context.getSharedPreferences("native_appearance", Context.MODE_PRIVATE)
                .getBoolean("dynamic_color", Build.VERSION.SDK_INT >= 31);
    }
    public static void setDynamicColor(Context context, boolean enabled) {
        context.getSharedPreferences("native_appearance", Context.MODE_PRIVATE).edit()
                .putBoolean("dynamic_color", enabled).apply();
    }
    public static String mode(Context context) {
        return NativeAppearancePolicy.mode(context.getSharedPreferences("native_appearance", Context.MODE_PRIVATE)
                .getString("background", "cloud"));
    }
    public static void setMode(Context context, String mode) {
        context.getSharedPreferences("native_appearance", Context.MODE_PRIVATE).edit()
                .putString("background", NativeAppearancePolicy.mode(mode)).apply();
    }
    public static boolean liquidGlass(Context context) {
        return context.getSharedPreferences("native_appearance", Context.MODE_PRIVATE)
                .getBoolean("liquid_glass", false);
    }
    public static void setLiquidGlass(Context context, boolean enabled) {
        context.getSharedPreferences("native_appearance", Context.MODE_PRIVATE).edit()
                .putBoolean("liquid_glass", enabled).apply();
    }
    public static String glassStyle(Context context) {
        return NativeAppearancePolicy.glassStyle(context.getSharedPreferences("native_appearance", Context.MODE_PRIVATE)
                .getString("glass_style", "balanced"));
    }
    public static void setGlassStyle(Context context, String style) {
        context.getSharedPreferences("native_appearance", Context.MODE_PRIVATE).edit()
                .putString("glass_style", NativeAppearancePolicy.glassStyle(style)).apply();
    }
}
