package com.agentmonitor.live;

import android.content.Context;

/**
 * Purges all account-scoped local SharedPreferences caches and WebView cookies
 * whenever the active session ends, is invalidated, is deleted, or changes server origin.
 */
final class LocalSessionPurge {
    private static final String[] ACCOUNT_CACHE_PREFS = {
            "native_replies",
            "monitor_widget_cache",
            "usage_alerts",
            "native_sync_diag"
    };

    private LocalSessionPurge() { }

    static void clearSessionCaches(Context context) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        if (app == null) app = context;
        for (String name : ACCOUNT_CACHE_PREFS) {
            try {
                app.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().apply();
            } catch (RuntimeException ignored) { }
        }
        try { WebSessionCookies.clear(); } catch (RuntimeException ignored) { }
        try { UsageAlerts.sync(app); } catch (RuntimeException ignored) { }
        try { MonitorWidgetUpdater.refreshAll(app); } catch (RuntimeException ignored) { }
    }
}
