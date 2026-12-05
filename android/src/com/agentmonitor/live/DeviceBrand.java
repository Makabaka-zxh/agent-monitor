package com.agentmonitor.live;

import java.util.Locale;

/** Device routing only: a brand never proves that an OEM notification surface is supported. */
enum DeviceBrand {
    XIAOMI("小米"), OPPO("OPPO"), ONEPLUS("一加"), REALME("realme"), SAMSUNG("三星"), GOOGLE("Pixel"), GENERIC("");

    final String label;

    DeviceBrand(String label) { this.label = label; }

    static DeviceBrand detect(String manufacturer, String brand) {
        // Some sub-brands use a parent manufacturer's name. Prefer the advertised brand.
        DeviceBrand advertised = fromName(brand);
        return advertised != GENERIC ? advertised : fromName(manufacturer);
    }

    private static DeviceBrand fromName(String value) {
        String name = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        switch (name) {
            case "xiaomi": case "redmi": case "poco": return XIAOMI;
            case "oppo": return OPPO;
            case "oneplus": return ONEPLUS;
            case "realme": return REALME;
            case "samsung": return SAMSUNG;
            case "google": return GOOGLE;
            default: return GENERIC;
        }
    }

    boolean isOppoFamily() { return this == OPPO || this == ONEPLUS || this == REALME; }

    String settingsTitle() { return this == GENERIC ? "实况通知" : label + "实况设置"; }

    String helpMenuLabel() {
        if (this == XIAOMI) return "澎湃焦点通知与适配指南";
        if (isOppoFamily()) return "流体云与适配指南";
        if (this == SAMSUNG) return "三星实况与适配指南";
        if (this == GOOGLE) return "Pixel 实时更新与适配指南";
        return "系统实况与适配指南";
    }
}
