package com.agentmonitor.live;

/** Local appearance choices only; never changes system wallpaper or account settings. */
public final class NativeAppearancePolicy {
    private NativeAppearancePolicy() {}
    public static String mode(String value) {
        if ("sand".equals(value) || "mist".equals(value) || "blue".equals(value) || "bing".equals(value)) return value;
        return "cloud";
    }
    public static String[] modes() { return new String[]{"cloud", "sand", "mist", "blue", "bing"}; }
    public static String label(String mode) {
        switch (mode(mode)) {
            case "sand": return "暖砂";
            case "mist": return "雾青";
            case "blue": return "浅海";
            case "bing": return "Bing 每日壁纸";
            default: return "云白";
        }
    }
    public static String shortLabel(String mode) {
        switch (mode(mode)) {
            case "sand": return "暖砂";
            case "mist": return "雾青";
            case "blue": return "浅海";
            case "bing": return "每日壁纸";
            default: return "云白";
        }
    }
    public static String glassStyle(String value) {
        if ("subtle".equals(value) || "clear".equals(value)) return value;
        return "balanced";
    }
    public static String[] glassStyles() { return new String[]{"subtle", "balanced", "clear"}; }
    public static String glassStyleLabel(String style) {
        switch (glassStyle(style)) {
            case "subtle": return "柔和";
            case "clear": return "通透";
            default: return "标准";
        }
    }
    public static String uiStyle(String value) {
        return "material".equals(value) ? "material" : "ios";
    }
    public static String[] uiStyles() { return new String[]{"ios", "material"}; }
    public static String uiStyleLabel(String style) {
        return "material".equals(uiStyle(style)) ? "Pixel Material" : "iOS 灵动";
    }
    public static String uiStyleSubtitle(String style) {
        return "material".equals(uiStyle(style)) ? "Material You 动态色调" : "灵动玻璃与悬浮船坞";
    }
    public static String summaryLabel(String style, boolean dynamicColor, String mode) {
        if ("material".equals(uiStyle(style))) return dynamicColor ? "Material 动态" : "Material";
        return shortLabel(mode);
    }
    public static int materialBackground(String mode, boolean dark) {
        switch (mode(mode)) {
            case "sand": return dark ? 0xff161210 : 0xfff8f1ed;
            case "mist": return dark ? 0xff0f1513 : 0xffedf4f1;
            case "blue": return dark ? 0xff10141b : 0xffedf2fa;
            default: return dark ? 0xff101318 : 0xffeff3f9;
        }
    }
    public static int materialSurface(String mode, boolean dark) {
        switch (mode(mode)) {
            case "sand": return dark ? 0xff231d1a : 0xffffffff;
            case "mist": return dark ? 0xff1b2220 : 0xffffffff;
            case "blue": return dark ? 0xff1c212b : 0xffffffff;
            default: return dark ? 0xff1c2026 : 0xffffffff;
        }
    }
    public static int materialNavSurface(String mode, boolean dark) {
        switch (mode(mode)) {
            case "sand": return dark ? 0xff2d2522 : 0xfff3e5de;
            case "mist": return dark ? 0xff242d2a : 0xffdfece7;
            case "blue": return dark ? 0xff262c38 : 0xffe0e9f7;
            default: return dark ? 0xff262b33 : 0xffe2eaf6;
        }
    }
    public static int materialAccent(String mode, boolean dark) {
        switch (mode(mode)) {
            case "sand": return dark ? 0xffffb59c : 0xff8f4c35;
            case "mist": return dark ? 0xff82d5c4 : 0xff006a5c;
            case "blue": return dark ? 0xffaac7ff : 0xff245fa6;
            default: return dark ? 0xffa8c7fa : 0xff0b57d0;
        }
    }
    public static int materialOnAccent(String mode, boolean dark) {
        switch (mode(mode)) {
            case "sand": return dark ? 0xff55200c : 0xffffffff;
            case "mist": return dark ? 0xff003730 : 0xffffffff;
            case "blue": return dark ? 0xff003062 : 0xffffffff;
            default: return dark ? 0xff062e6f : 0xffffffff;
        }
    }
    public static int materialSoft(String mode, boolean dark) {
        switch (mode(mode)) {
            case "sand": return dark ? 0xff4c362e : 0xffffdbd0;
            case "mist": return dark ? 0xff24423c : 0xffcde8e1;
            case "blue": return dark ? 0xff2c3f59 : 0xffd6e3ff;
            default: return dark ? 0xff283b56 : 0xffd3e3fd;
        }
    }
    public static int materialOnSoft(String mode, boolean dark) {
        switch (mode(mode)) {
            case "sand": return dark ? 0xffffdbd0 : 0xff321208;
            case "mist": return dark ? 0xffcde8e1 : 0xff05201c;
            case "blue": return dark ? 0xffd6e3ff : 0xff001b3e;
            default: return dark ? 0xffd3e3fd : 0xff041e49;
        }
    }
    public static int materialText(boolean dark) { return dark ? 0xffe3e6ec : 0xff191c20; }
    public static int materialMuted(boolean dark) { return dark ? 0xffc3c7cf : 0xff43474e; }
    public static int materialLine(String mode, boolean dark) {
        switch (mode(mode)) {
            case "sand": return dark ? 0xff52443e : 0xffd7c2b9;
            case "mist": return dark ? 0xff3f4946 : 0xffbec9c5;
            default: return dark ? 0xff43474e : 0xffc4c6d0;
        }
    }
    public static int background(String mode, boolean dark) {
        switch (mode(mode)) {
            case "sand": return dark ? 0xff171513 : 0xfff3efe7;
            case "mist": return dark ? 0xff121816 : 0xffebf1ed;
            case "blue": return dark ? 0xff111720 : 0xffebf0f7;
            default: return dark ? 0xff111318 : 0xfff2f3f7;
        }
    }
    public static int header(String mode, boolean dark) {
        int base = background(mode, dark), target = dark ? 0xff28323d : 0xffffffff;
        return blend(base, target, dark ? 18 : 45);
    }
    private static int blend(int a, int b, int percent) {
        int r = (((a >>> 16) & 255) * (100 - percent) + ((b >>> 16) & 255) * percent) / 100;
        int g = (((a >>> 8) & 255) * (100 - percent) + ((b >>> 8) & 255) * percent) / 100;
        int blue = ((a & 255) * (100 - percent) + (b & 255) * percent) / 100;
        return 0xff000000 | r << 16 | g << 8 | blue;
    }
}
