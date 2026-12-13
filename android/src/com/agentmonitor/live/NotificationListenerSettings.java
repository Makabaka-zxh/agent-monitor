package com.agentmonitor.live;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;

/**
 * GitHub channel helper opening system Notification Listener authorization settings.
 * Excluded from Google Play builds so zero listener action strings enter Play DEX.
 */
final class NotificationListenerSettings {
    private NotificationListenerSettings() { }

    static void open(Activity activity, Runnable onUnavailable) {
        if (activity == null || DistributionChannelPolicy.isGooglePlay(activity)) return;
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                ComponentName component = new ComponentName(activity.getPackageName(), TrackingRemovalListener.class.getName());
                activity.startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                        .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component.flattenToString()));
                return;
            } catch (Exception ignored) { }
        }
        try {
            activity.startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
        } catch (Exception ignored) {
            if (onUnavailable != null) onUnavailable.run();
        }
    }
}
