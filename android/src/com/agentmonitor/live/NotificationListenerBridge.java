package com.agentmonitor.live;

import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.service.notification.NotificationListenerService;

/**
 * GitHub channel bridge to {@link TrackingRemovalListener}.
 * Excluded from Google Play builds and replaced by a zero-listener generated stub.
 */
final class NotificationListenerBridge {
    private NotificationListenerBridge() { }

    static long connectionGeneration() {
        return TrackingRemovalListener.connectionGeneration;
    }

    static boolean isReady(Context context, NotificationManager manager) {
        return TrackingRemovalListener.connected
                && manager != null
                && manager.isNotificationListenerAccessGranted(new ComponentName(context, TrackingRemovalListener.class));
    }

    static boolean isCancelAllReason(int reason) {
        return reason == NotificationListenerService.REASON_CANCEL_ALL;
    }
}
