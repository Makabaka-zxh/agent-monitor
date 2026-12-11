package com.agentmonitor.live;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;

/**
 * Feedback, support and download destinations shared by the account page and first-run guide.
 * Pure string logic so the offline JVM suite can verify it without Android framework classes.
 * Diagnostics never include server addresses, tokens, account names, task titles or paths.
 */
public final class FeedbackChannel {
    public static final String REPOSITORY = "https://github.com/Makabaka-zxh/agent-monitor";
    public static final String RELEASES = REPOSITORY + "/releases/latest";
    public static final String ISSUES = REPOSITORY + "/issues";
    public static final String DOCS_DEPLOYMENT = REPOSITORY + "/blob/main/docs/DEPLOYMENT.md";
    /** Maintainer support inbox. Leave empty to hide the e-mail option until one is configured. */
    public static final String SUPPORT_EMAIL = "monitor_support@makabaka.dev";

    private FeedbackChannel() {}

    public static boolean emailAvailable() {
        return SUPPORT_EMAIL != null && SUPPORT_EMAIL.contains("@");
    }

    /** Anonymous environment summary pasted into bug reports. */
    public static String diagnostics(String appVersion, String channel, int sdkInt, String release,
                                     String manufacturer, String model, String language, boolean demo) {
        StringBuilder out = new StringBuilder();
        out.append("App: Monitor ").append(clean(appVersion)).append(" (").append(clean(channel)).append(")\n");
        out.append("Android: ").append(clean(release)).append(" (API ").append(sdkInt).append(")\n");
        out.append("Device: ").append(clean(manufacturer)).append(' ').append(clean(model)).append('\n');
        out.append("Language: ").append(clean(language)).append('\n');
        out.append("Mode: ").append(demo ? "demo" : "self-hosted");
        return out.toString();
    }

    /** kind is "bug" or "feature"; the body is prefilled with an editable template plus diagnostics. */
    public static String issueUrl(String kind, String diagnostics) {
        boolean feature = "feature".equals(kind);
        String title = feature ? "[Feature] " : "[Bug] ";
        String body = feature
                ? "### 想要的功能 / Feature\n\n\n### 使用场景 / Use case\n\n\n---\n" + diagnostics
                : "### 问题描述 / What happened\n\n\n### 复现步骤 / Steps to reproduce\n1. \n2. \n\n### 期望结果 / Expected\n\n\n---\n" + diagnostics;
        return ISSUES + "/new?labels=" + encode(feature ? "enhancement" : "bug")
                + "&title=" + encode(title) + "&body=" + encode(body);
    }

    public static String mailtoUrl(String diagnostics) {
        if (!emailAvailable()) return "";
        return "mailto:" + SUPPORT_EMAIL + "?subject=" + encode("Monitor Feedback")
                + "&body=" + encode("\n\n\n---\n" + diagnostics);
    }

    private static String clean(String value) {
        if (value == null) return "unknown";
        String trimmed = value.replaceAll("[\\r\\n\\t]", " ").trim();
        if (trimmed.isEmpty()) return "unknown";
        return trimmed.length() > 48 ? trimmed.substring(0, 48) : trimmed;
    }

    static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException impossible) {
            return "";
        }
    }
}
