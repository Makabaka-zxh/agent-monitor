package com.agentmonitor.live;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Non-exported receiver for explicit user-tapped widget refresh PendingIntents. */
public final class MonitorWidgetRefreshReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        if (MonitorWidgetUpdater.ACTION_WIDGET_REFRESH.equals(intent.getAction())) {
            MonitorWidgetUpdater.refreshFromNetworkAsync(context, true, goAsync());
        }
    }
}
