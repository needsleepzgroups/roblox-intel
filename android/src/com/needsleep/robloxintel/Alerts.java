package com.needsleep.robloxintel;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

/** Local notifications computed from the downloaded app.json (no server push). */
final class Alerts {
    static final String CH = "intel_alerts";
    private static final long COOLDOWN = 6 * 3600_000L;

    private Alerts() {}

    static void channel(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null || nm.getNotificationChannel(CH) != null) return;
        NotificationChannel ch = new NotificationChannel(CH, "แจ้งเตือนตลาด Roblox", NotificationManager.IMPORTANCE_DEFAULT);
        ch.setDescription("เกมใน Watchlist ขึ้น/ลงแรง ปัญหา dev ร้ายแรง และมุมมอง AI ใหม่");
        nm.createNotificationChannel(ch);
    }

    static void post(Context c, int id, String title, String body, String url) {
        Intent open;
        if (url != null && url.startsWith("intel://")) {
            open = new Intent(c, MainActivity.class).setData(Uri.parse(url))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        } else {
            open = url != null ? new Intent(Intent.ACTION_VIEW, Uri.parse(url)) : new Intent(c, MainActivity.class);
        }
        postIntent(c, id, title, body, PendingIntent.getActivity(c, id, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
    }

    static void postIntent(Context c, int id, String title, String body, PendingIntent pi) {
        channel(c);
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        Notification n = new Notification.Builder(c, CH)
                .setSmallIcon(R.drawable.ic_launcher_fg)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build();
        try {
            nm.notify(id, n);
        } catch (SecurityException ignored) {
            // notifications not permitted on this device
        }
    }

    /** Returns how many notifications were posted. */
    static int check(Context c, JSONObject app) {
        if (app == null) return 0;
        int posted = 0;
        long now = System.currentTimeMillis();
        if (Prefs.on(c, Prefs.ALERTS)) {
            int th = Prefs.threshold(c);
            JSONArray games = app.optJSONArray("games");
            for (int i = 0; games != null && i < games.length(); i++) {
                JSONObject g = games.optJSONObject(i);
                long id = g.optLong("id");
                if (!Prefs.watching(c, id)) continue;
                double p = !g.isNull("pct6") && g.has("pct6") ? g.optDouble("pct6") : Double.NaN;
                String window = "6 ชม.";
                if (Double.isNaN(p) || Math.abs(p) < th) {
                    if (!g.isNull("pct24") && g.has("pct24")) { p = g.optDouble("pct24"); window = "24 ชม."; }
                }
                if (Double.isNaN(p) || Math.abs(p) < th) continue;
                String key = "g" + id + (p > 0 ? "u" : "d");
                if (now - Prefs.lastAlert(c, key) < COOLDOWN) continue;
                Prefs.lastAlert(c, key, now);
                String name = g.optString("name");
                post(c, (int) (id % 100000), (p > 0 ? "📈 " : "📉 ") + name + " " + Ui.pct(p) + " ใน " + window,
                        "ตอนนี้ " + Ui.num(g.optDouble("n")) + " คนเล่น · " + g.optString("genre")
                                + forecastLine(g.optJSONObject("fc")),
                        "https://www.roblox.com/games/" + g.optLong("place"));
                posted++;
            }
        }
        if (Prefs.on(c, Prefs.ALERT_ISSUES)) {
            JSONArray issues = app.optJSONArray("issues");
            for (int i = 0; issues != null && i < issues.length(); i++) {
                JSONObject s = issues.optJSONObject(i);
                if (!s.optString("sev").contains("🔴")) continue;
                String key = "i" + s.optString("t").hashCode();
                if (now - Prefs.lastAlert(c, key) < 24 * 3600_000L) continue;
                Prefs.lastAlert(c, key, now);
                post(c, 200000 + i, "🔴 ปัญหา dev ร้ายแรง: " + s.optString("t"),
                        s.optInt("n") + " กระทู้ · " + s.optString("ex"), s.optString("url", null));
                posted++;
            }
        }
        JSONObject ai = app.optJSONObject("ai");
        if (ai != null && Prefs.on(c, Prefs.ALERT_AI)) {
            String outlook = ai.optString("outlook");
            if (!outlook.isEmpty() && !outlook.equals(Prefs.str(c, "last_ai"))) {
                Prefs.str(c, "last_ai", outlook);
                post(c, 300000, "🔭 มุมมอง AI ใหม่", ai.optString("summary") + "\n" + outlook, null);
                posted++;
            }
        }
        return posted;
    }

    /** Notifications for movement in followed games / groups (new games, updates, swings, members). */
    static int follow(Context c, java.util.List<JSONObject> events) {
        if (events == null || events.isEmpty() || !Prefs.on(c, ALERTS_FOLLOW)) return 0;
        int posted = 0;
        for (JSONObject e : events) {
            String kind = e.optString("kind");
            if ("update".equals(kind) && !Prefs.on(c, ALERTS_FOLLOW_UPD)) continue;
            if (posted >= 4) break;   // avoid a burst after a long gap
            post(c, 500000 + (e.optString("title").hashCode() & 0xFFFF), e.optString("title"), e.optString("body"),
                    Follow.link(e.optString("link")));
            posted++;
        }
        return posted;
    }

    static final String ALERTS_FOLLOW = "alert_follow", ALERTS_FOLLOW_UPD = "alert_follow_upd";

    private static String forecastLine(JSONObject fc) {
        if (fc == null) return "";
        return "\nคาด 24 ชม. " + Ui.num(fc.optDouble("pv")) + " (" + Ui.pct(fc.optDouble("pct")) + ") · โอกาสขึ้น " + fc.optInt("up") + "%";
    }
}
