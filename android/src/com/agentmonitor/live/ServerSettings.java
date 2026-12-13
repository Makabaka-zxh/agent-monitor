package com.agentmonitor.live;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONObject;

/** Explicit server selection; origins are never inferred from an untrusted incoming link. */
public final class ServerSettings {
    private static boolean initialized;
    private static String startupOrigin = "";
    interface OriginCleanup {
        boolean clearSession();
        boolean acknowledge();
    }
    private ServerSettings() { }
    static String origin(Context context) {
        try { return NativeWebPolicy.canonicalOrigin(context.getSharedPreferences("monitor_server_v1", Context.MODE_PRIVATE).getString("origin", "")); }
        catch (RuntimeException invalid) { return ""; }
    }
    static synchronized void initialize(Context context) {
        // One process uses one origin, including requests already queued by background workers.
        if (initialized) return;
        SharedPreferences preferences = context.getSharedPreferences("monitor_server_v1", Context.MODE_PRIVATE);
        startupOrigin = prepareOrigin(origin(context), preferences.getBoolean("pending_origin_change", false), new OriginCleanup() {
            public boolean clearSession() {
                try { SessionStore.write(context, new JSONObject()); LocalSessionPurge.clearSessionCaches(context); return true; }
                catch (Exception unavailable) { return false; }
            }
            public boolean acknowledge() { return preferences.edit().remove("pending_origin_change").commit(); }
        });
        NativeWebPolicy.ORIGIN = startupOrigin;
        NativeApi.ORIGIN = startupOrigin;
        initialized = true;
    }
    static String prepareOrigin(String saved, boolean pending, OriginCleanup cleanup) {
        // The previous process may have persisted a late retired token after the address was saved.
        // Do not publish the new origin until both cleanup and its durable acknowledgement succeed.
        try { if (pending && (!cleanup.clearSession() || !cleanup.acknowledge())) return ""; }
        catch (RuntimeException failure) { return ""; }
        return NativeWebPolicy.canonicalOrigin(saved);
    }
    static boolean ready(String initial, String saved) { return !initial.isEmpty() && initial.equals(saved); }
    static boolean storedConnection(JSONObject session) {
        return !session.optString("reader_token").isEmpty() || session.optBoolean("logout_pending")
                || session.optJSONObject("pairing") != null || !session.optString("retired_reader").isEmpty()
                || session.optJSONArray("retired_readers") != null && session.optJSONArray("retired_readers").length() > 0;
    }
    static boolean legacyConnection(String initial, String saved, JSONObject session) {
        return initial.isEmpty() && saved.isEmpty() && storedConnection(session);
    }
    public static boolean configured(Context context) { return ready(startupOrigin, origin(context)); }
    static boolean requiresRestart(Context context) { return !startupOrigin.equals(origin(context)); }
    static boolean legacyConnection(Context context) { return legacyConnection(startupOrigin, origin(context), SessionStore.read(context)); }
    private static boolean hasConnection(Context context) {
        return storedConnection(SessionStore.read(context)) || NativeConnection.isBusy();
    }
    static void closeForRestart(Activity activity) {
        RestartActivity.restart(activity);
    }
    /** Accepts what people actually type: a bare host, a trailing slash or upper-case letters. */
    static String normalizeAddress(String input) {
        if (input == null) return "";
        String value = input.trim();
        if (value.isEmpty()) return "";
        if (!value.contains("://")) value = "https://" + value;
        return NativeWebPolicy.canonicalOrigin(value);
    }
    /** The computer pairing QR carries its service origin; it is only proposed, never saved without confirmation. */
    static String originFromPairingLink(String scanned) {
        if (pairingIdFromLink(scanned).isEmpty()) {
            String plain = scanned == null ? "" : scanned.trim();
            return plain.length() <= 256 && plain.startsWith("https://") ? normalizeAddress(plain) : "";
        }
        try {
            java.net.URI uri = new java.net.URI(scanned.trim());
            return NativeWebPolicy.canonicalOrigin("https://" + uri.getHost());
        } catch (Exception invalid) { return ""; }
    }
    static String pairingIdFromLink(String scanned) {
        try {
            if (scanned == null || scanned.length() > 1024) return "";
            java.net.URI uri = new java.net.URI(scanned.trim());
            if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getRawUserInfo() != null
                    || (uri.getPort() != -1 && uri.getPort() != 443) || !"/".equals(uri.getRawPath()) || uri.getRawQuery() != null) return "";
            String fragment = uri.getRawFragment();
            if (fragment == null || !fragment.matches("/pairing-confirm/[A-Za-z0-9_-]{32}")) return "";
            return fragment.substring("/pairing-confirm/".length());
        } catch (Exception invalid) { return ""; }
    }
    static final long PENDING_PAIRING_TTL_MS = 15 * 60 * 1000L;
    static boolean pendingPairingFresh(long savedAt, long now) { return savedAt > 0 && now >= savedAt && now - savedAt <= PENDING_PAIRING_TTL_MS; }
    private static SharedPreferences firstRun(Context context) { return context.getSharedPreferences("monitor_first_run_v1", Context.MODE_PRIVATE); }
    /** One automatic login attempt right after a first-run address save, so the user does not need another tap. */
    static boolean consumeAutoLogin(Context context) {
        SharedPreferences preferences = firstRun(context);
        if (!preferences.getBoolean("auto_login", false)) return false;
        preferences.edit().remove("auto_login").apply();
        return true;
    }
    /** Returns the pairing request scanned before login when it still belongs to the active origin. */
    static String consumePendingPairing(Context context) {
        SharedPreferences preferences = firstRun(context);
        String id = preferences.getString("pairing_id", ""), origin = preferences.getString("pairing_origin", "");
        long at = preferences.getLong("pairing_at", 0);
        if (id.isEmpty()) return "";
        preferences.edit().remove("pairing_id").remove("pairing_origin").remove("pairing_at").apply();
        return pendingPairingFresh(at, System.currentTimeMillis()) && origin.equals(origin(context)) ? id : "";
    }
    private static boolean saveOrigin(Activity activity, String candidate, String pairingId) {
        if (!activity.getSharedPreferences("monitor_server_v1",Context.MODE_PRIVATE).edit()
                .putString("origin",candidate).putBoolean("pending_origin_change",true).commit()) return false;
        SharedPreferences.Editor next = firstRun(activity).edit().putBoolean("auto_login", true);
        if (pairingId != null && !pairingId.isEmpty()) next.putString("pairing_id", pairingId).putString("pairing_origin", candidate).putLong("pairing_at", System.currentTimeMillis());
        else next.remove("pairing_id").remove("pairing_origin").remove("pairing_at");
        next.commit();
        return true;
    }
    private static void restartBody(Activity activity, NativeUi ui, LinearLayout content) {
        content.removeAllViews();
        content.addView(ui.text("地址已保存，正在重新启动 Monitor…", 15));
        content.addView(ui.space(16));
        content.addView(ui.button("立即重新启动", () -> closeForRestart(activity)), new LinearLayout.LayoutParams(-1,-2));
        // Starting a fresh process is required so no worker keeps the previous origin; do it for the user.
        content.postDelayed(() -> { if (!activity.isFinishing() && !activity.isDestroyed()) closeForRestart(activity); }, 900);
    }
    /** Confirms the service found in a scanned computer QR, then switches to it in one step. */
    public static LivePresentationSheet confirmScanned(Activity activity, String scanned) {
        String candidate = originFromPairingLink(scanned);
        if (candidate.isEmpty()) return null;
        NativeUi ui = new NativeUi(activity);
        LivePresentationSheet sheet = new LivePresentationSheet(activity, "连接到这台电脑的服务？");
        LinearLayout content = ui.column();
        TextView host = ui.rawText(candidate.substring("https://".length()), 17, true);
        content.addView(host); content.addView(ui.space(8));
        TextView message = ui.text("确认后会自动重启并打开登录，登录完成后继续配对这台电脑", 14); message.setTextColor(ui.muted);
        content.addView(message); content.addView(ui.space(16));
        content.addView(ui.button("连接并登录", () -> {
            if (candidate.equals(origin(activity)) && !requiresRestart(activity)) { sheet.dismiss(); return; }
            if (hasConnection(activity)) { message.setText("更换服务器前，请先完成退出登录并取消待确认的连接"); return; }
            if (!saveOrigin(activity, candidate, pairingIdFromLink(scanned))) { message.setText("保存失败，请重试"); return; }
            restartBody(activity, ui, content);
        }), new LinearLayout.LayoutParams(-1,-2));
        sheet.body(content); sheet.show(); return sheet;
    }
    public static LivePresentationSheet show(Activity activity, Runnable resetLegacy) {
        NativeUi ui = new NativeUi(activity);
        LivePresentationSheet sheet = new LivePresentationSheet(activity, "服务器地址");
        LinearLayout content = ui.column();
        if (requiresRestart(activity)) {
            restartBody(activity, ui, content); sheet.body(content); sheet.show(); return sheet;
        }
        if (legacyConnection(activity)) {
            content.addView(ui.text("检测到旧版连接，但没有保存服务器地址\n请先清除本机旧连接，再设置地址并重新登录", 15));
            content.addView(ui.space(16));
            content.addView(ui.button("清除旧连接…", () -> { sheet.dismiss(); resetLegacy.run(); }), new LinearLayout.LayoutParams(-1,-2));
            sheet.body(content); sheet.show(); return sheet;
        }
        EditText address = new EditText(activity);
        address.setSingleLine(true); address.setTextColor(ui.text); address.setHintTextColor(ui.muted);
        address.setTextSize(15); address.setTypeface(ui.regular); address.setHint("https://monitor.example.com");
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        address.setText(origin(activity)); address.setPadding(ui.dp(14),ui.dp(14),ui.dp(14),ui.dp(14));
        address.setBackground(ui.bordered(ui.bg,16)); address.setContentDescription("HTTPS 服务器地址");
        content.addView(address,new LinearLayout.LayoutParams(-1,-2)); content.addView(ui.space(16));
        TextView message=ui.text("填写你部署的 Monitor 地址，例如 monitor.example.com",14); message.setTextColor(ui.muted);
        content.addView(message); content.addView(ui.space(16));
        TextView save=ui.button("保存并登录", () -> {
            String candidate = normalizeAddress(address.getText().toString());
            if (candidate.isEmpty()) { message.setText("请使用 HTTPS 地址，不含路径、参数或非标准端口"); return; }
            if (candidate.equals(origin(activity)) && !requiresRestart(activity)) { sheet.dismiss(); return; }
            if (hasConnection(activity)) { message.setText("更换服务器前，请先完成退出登录并取消待确认的连接"); return; }
            if (!saveOrigin(activity, candidate, null)) {
                message.setText("保存失败，请重试"); return;
            }
            // Do not retarget any worker in this process, even after a successful local logout.
            restartBody(activity, ui, content);
        });
        if(hasConnection(activity)) { address.setEnabled(false); save.setVisibility(View.GONE); message.setText("更换服务器前，请先完成退出登录"); }
        content.addView(save,new LinearLayout.LayoutParams(-1,-2)); sheet.body(content); sheet.show(); return sheet;
    }
}
