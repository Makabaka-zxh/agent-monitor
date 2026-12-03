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
