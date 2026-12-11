package com.agentmonitor.live;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

/**
 * Starts a fresh Monitor process after the server address changes.
 * Runs in its own short-lived ":restart" process so the old process, and every worker
 * still bound to the previous origin, is fully gone before MainActivity starts again.
 */
public final class RestartActivity extends Activity {
    static final String PROCESS_SUFFIX = ":restart";
    private static final String EXTRA_PID = "old_pid";

    static void restart(Activity activity) {
        Intent intent = new Intent(activity, RestartActivity.class)
                .putExtra(EXTRA_PID, android.os.Process.myPid())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { activity.startActivity(intent); }
        catch (RuntimeException unavailable) { activity.finishAffinity(); android.os.Process.killProcess(android.os.Process.myPid()); return; }
        activity.finishAffinity();
        Runtime.getRuntime().exit(0);
    }

    static boolean isRestartProcess(Context context) {
        String name = "";
        if (android.os.Build.VERSION.SDK_INT >= 28) name = android.app.Application.getProcessName();
        else {
            try (java.io.FileInputStream in = new java.io.FileInputStream("/proc/self/cmdline")) {
                byte[] buffer = new byte[256]; int length = in.read(buffer), end = 0;
                while (end < Math.max(0, length) && buffer[end] != 0) end++;
                name = new String(buffer, 0, end, java.nio.charset.StandardCharsets.UTF_8);
            } catch (Exception unavailable) { name = ""; }
        }
        return name != null && name.endsWith(PROCESS_SUFFIX);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        int old = getIntent().getIntExtra(EXTRA_PID, -1);
        if (old > 0 && old != android.os.Process.myPid()) android.os.Process.killProcess(old);
        Intent launch = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        try { startActivity(launch); } catch (RuntimeException ignored) { }
        finish();
        overridePendingTransition(0, 0);
        Runtime.getRuntime().exit(0);
    }
}
