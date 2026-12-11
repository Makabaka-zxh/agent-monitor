package com.agentmonitor.live;

import android.app.Application;
import android.content.res.Configuration;

/** Applies the saved server before any Activity, JobService or tracking service starts. */
public final class MonitorApplication extends Application {
    @Override public void onCreate() {
        super.onCreate();
        MonitorI18n.initialize(this);
        NativeApi.demoHandler = NativeDemoMode::handle;
        ServerSettings.initialize(this);
        MonitorWidgetBridge.setListener(MonitorWidgetUpdater::refreshAll);
        MonitorWidgetBridge.setSnapshotListener(MonitorWidgetUpdater::cacheWorkbench);
    }

    @Override public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        MonitorI18n.initialize(this);
        MonitorWidgetUpdater.refreshAll(this);
    }
}
