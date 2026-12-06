package com.agentmonitor.live;

/** Palette safety and third-level navigation, without user preferences or a device. */
public final class NativeAppearancePolicyTest {
    private static int checks;
    private static void check(boolean condition, String message) {
        checks++; if (!condition) throw new AssertionError(message);
    }
    private static double contrast(int a, int b) {
        double x = NativeSystemBarPolicy.luminance(a), y = NativeSystemBarPolicy.luminance(b);
        return (Math.max(x, y) + .05) / (Math.min(x, y) + .05);
    }
    private static int composite(int background, int image, int alpha) {
        int result = 0xff000000;
        for (int shift : new int[]{0, 8, 16}) result |= ((((background >>> shift) & 255) * alpha
                + ((image >>> shift) & 255) * (255 - alpha)) / 255) << shift;
        return result;
    }
    public static void main(String[] args) {
        for (String invalid : new String[]{null, "", "BING", "../bing", "unknown", "bing "})
            check("cloud".equals(NativeAppearancePolicy.mode(invalid)), "invalid saved choice falls back locally");
        for (String mode : NativeAppearancePolicy.modes()) {
            check(mode.equals(NativeAppearancePolicy.mode(mode)), "known choice restores");
            check(!NativeAppearancePolicy.label(mode).isEmpty(), "choice has a display label");
            String shortLabel = NativeAppearancePolicy.shortLabel(mode);
            check(!shortLabel.isEmpty() && shortLabel.length() <= 4, "choice has compact short label");
            for (boolean dark : new boolean[]{false, true}) {
                int base = NativeAppearancePolicy.background(mode, dark), header = NativeAppearancePolicy.header(mode, dark);
                check((base >>> 24) == 255 && (header >>> 24) == 255, "system protection is opaque");
                check(NativeSystemBarPolicy.darkIcons(header) != dark, "header icon treatment follows actual surface");
                check(contrast(base, dark ? 0xfff2f5f8 : 0xff202831) >= 7, "main text readable on all presets");
                check(contrast(base, dark ? 0xffa9b5c2 : 0xff5f6b78) >= 4.5, "secondary text readable on all presets");
            }
        }
        for (boolean dark : new boolean[]{false, true}) for (int extreme : new int[]{0xff000000, 0xffffffff}) {
            int surface = composite(NativeAppearancePolicy.background("bing", dark), extreme, dark ? 0xda : 0xde);
            check(contrast(surface, dark ? 0xfff2f5f8 : 0xff202831) >= 7, "wallpaper main text contrast at both extremes");
            check(contrast(surface, dark ? 0xffa9b5c2 : 0xff4d5c6b) >= 4.5, "wallpaper secondary text contrast at both extremes");
        }
        check("settings-background".equals(NativeNavigationPolicy.safePage("settings-background")), "background page restores after appearance recreation");
        check("account".equals(NativeNavigationPolicy.tabForPage("settings-background", "")), "background stays in My branch");
        check("settings-appearance".equals(NativeNavigationPolicy.backTarget("settings-background", "").page), "third level returns to appearance");
        check("account".equals(NativeNavigationPolicy.backTarget("settings-appearance", "").page), "appearance returns directly to account");
        check("account".equals(NativeNavigationPolicy.backTarget("settings-live", "").page), "live settings returns directly to account");
        check("应用背景".equals(NativeNavigationPolicy.settingsTitle("settings-background")), "background page has distinct title");
        check("外观与显示".equals(NativeNavigationPolicy.settingsTitle("settings-appearance")), "appearance page has distinct title");
        check("实况通知".equals(NativeNavigationPolicy.settingsTitle("settings-live")), "live page has distinct title");
        check(NativeNavigationPolicy.settingsSheetParent("background").equals("settings-notifications"), "existing background execution help unchanged");
        check(NativeNavigationPolicy.settingsSheetParent("display").equals("settings-live"), "live presentation sheet belongs to settings-live");
        check(NativeNavigationPolicy.settingsSheetParent("privacy").equals("settings-live"), "lockscreen privacy sheet belongs to settings-live");
        check(NativeNavigationPolicy.settingsSheetParent("bing").isEmpty(), "background selection does not authorize settings sheets");
        check("balanced".equals(NativeAppearancePolicy.glassStyle(null)), "null glass style defaults to balanced");
        check("balanced".equals(NativeAppearancePolicy.glassStyle("invalid")), "invalid glass style defaults to balanced");
        for (String style : NativeAppearancePolicy.glassStyles()) {
            check(style.equals(NativeAppearancePolicy.glassStyle(style)), "known glass style round-trips");
            check(!NativeAppearancePolicy.glassStyleLabel(style).isEmpty(), "glass style has label");
        }
        check("ios".equals(NativeAppearancePolicy.uiStyle(null)), "null ui style defaults to ios");
        check("ios".equals(NativeAppearancePolicy.uiStyle("unknown")), "invalid ui style defaults to ios");
        for (String style : NativeAppearancePolicy.uiStyles()) {
            check(style.equals(NativeAppearancePolicy.uiStyle(style)), "known ui style round-trips");
            check(!NativeAppearancePolicy.uiStyleLabel(style).isEmpty(), "ui style has label");
            check(!NativeAppearancePolicy.uiStyleSubtitle(style).isEmpty(), "ui style has subtitle");
        }
        check("Material 动态".equals(NativeAppearancePolicy.summaryLabel("material", true, "cloud")), "material dynamic summary label");
        check("Material".equals(NativeAppearancePolicy.summaryLabel("material", false, "sand")), "material static summary label");
        check("暖砂".equals(NativeAppearancePolicy.summaryLabel("ios", true, "sand")), "ios summary uses background short label");
        for (String mode : NativeAppearancePolicy.modes()) {
            for (boolean dark : new boolean[]{false, true}) {
                int mBg = NativeAppearancePolicy.materialBackground(mode, dark);
                int mSurf = NativeAppearancePolicy.materialSurface(mode, dark);
                int mNav = NativeAppearancePolicy.materialNavSurface(mode, dark);
                int mText = NativeAppearancePolicy.materialText(dark);
                int mMuted = NativeAppearancePolicy.materialMuted(dark);
                int mAcc = NativeAppearancePolicy.materialAccent(mode, dark);
                int mOnAcc = NativeAppearancePolicy.materialOnAccent(mode, dark);
                int mSoft = NativeAppearancePolicy.materialSoft(mode, dark);
                int mOnSoft = NativeAppearancePolicy.materialOnSoft(mode, dark);
                check((mBg >>> 24) == 255 && (mSurf >>> 24) == 255 && (mNav >>> 24) == 255, "material surfaces are opaque");
                check(NativeSystemBarPolicy.darkIcons(mBg) != dark, "material system bar icon parity");
                check(contrast(mBg, mText) >= 7.0 && contrast(mSurf, mText) >= 7.0, "material primary text AAA contrast");
                check(contrast(mBg, mMuted) >= 4.5 && contrast(mSurf, mMuted) >= 4.5, "material secondary text AA contrast");
                check(contrast(mAcc, mOnAcc) >= 4.5, "material primary button contrast");
                check(contrast(mSoft, mOnSoft) >= 4.5, "material tonal container contrast");
            }
        }
        System.out.println("NativeAppearancePolicyTest: " + checks + " checks passed");
    }
}
