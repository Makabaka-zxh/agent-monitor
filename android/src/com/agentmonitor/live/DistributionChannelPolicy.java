package com.agentmonitor.live;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;

/** Determines whether this binary was packaged for GitHub self-update or Google Play Store. */
public final class DistributionChannelPolicy {
    public static final String META_KEY = "com.agentmonitor.live.DISTRIBUTION_CHANNEL";
    public static final String CHANNEL_GITHUB = "github";
    public static final String CHANNEL_GOOGLE_PLAY = "google-play";
    private static volatile String cachedChannel;

    private DistributionChannelPolicy() { }

    public static String channelFromMetaData(Bundle metaData) {
        if (metaData == null) return CHANNEL_GITHUB;
        Object raw = metaData.get(META_KEY);
        if (raw instanceof String && CHANNEL_GOOGLE_PLAY.equals(((String) raw).trim())) {
            return CHANNEL_GOOGLE_PLAY;
        }
        return CHANNEL_GITHUB;
    }

    public static String channel(Context context) {
        String hit = cachedChannel;
        if (hit != null) return hit;
        if (context == null) return CHANNEL_GITHUB;
        String resolved = CHANNEL_GITHUB;
        try {
            ApplicationInfo info = context.getPackageManager()
                    .getApplicationInfo(context.getPackageName(), PackageManager.GET_META_DATA);
            if (info != null) {
                resolved = channelFromMetaData(info.metaData);
            }
        } catch (Throwable ignored) { }
        cachedChannel = resolved;
        return resolved;
    }

    public static boolean isGooglePlay(Context context) {
        return CHANNEL_GOOGLE_PLAY.equals(channel(context));
    }

    public static void openUpdatePage(Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        if (isGooglePlay(activity)) {
            String pkg = activity.getPackageName();
            try {
                activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + pkg))
                        .setPackage("com.android.vending"));
                return;
            } catch (Throwable ignored) { }
            try {
                activity.startActivity(new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://play.google.com/store/apps/details?id=" + pkg)));
            } catch (Throwable ignored) { }
            return;
        }
        try {
            Class<?> target = Class.forName("com.agentmonitor.live.NativeUpdateActivity");
            activity.startActivity(new Intent(activity, target));
        } catch (Throwable ignored) { }
    }
}
