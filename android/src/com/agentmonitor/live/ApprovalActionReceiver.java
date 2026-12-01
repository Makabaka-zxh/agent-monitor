package com.agentmonitor.live;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Only explicit refusals can be submitted directly from a notification. */
public final class ApprovalActionReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null || !"deny".equals(intent.getStringExtra("decision"))) return;
        TrackingService.requestNotificationDenial(
                intent.getLongExtra("generation", -1),
                intent.getStringExtra(TrackingService.EXTRA_SESSION),
                intent.getStringExtra("request_id"),
                intent.getStringExtra("revision"));
    }
}
