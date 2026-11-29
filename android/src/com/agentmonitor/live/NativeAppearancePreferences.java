package com.agentmonitor.live;

import android.content.Context;

/** Separate on-device visual preference, independent of login and private server settings. */
public final class NativeAppearancePreferences {
    private NativeAppearancePreferences() {}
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
