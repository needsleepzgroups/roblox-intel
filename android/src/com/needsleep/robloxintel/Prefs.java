package com.needsleep.robloxintel;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Set;

/** User settings and the watchlist. */
final class Prefs {
    private static final String NAME = "intel";

    static final String ALERTS = "alerts";            // watchlist move alerts
    static final String ALERT_ISSUES = "alert_issues"; // new severe dev issues
    static final String ALERT_AI = "alert_ai";         // new AI outlook
    static final String THRESHOLD = "threshold";       // % move that triggers an alert
    static final String REFRESH_H = "refresh_h";
    static final String W_AI = "w_ai", W_INSIGHTS = "w_insights", W_GENRES = "w_genres",
            W_NEWS = "w_news", W_ISSUES = "w_issues", W_FALLING = "w_falling";

    private Prefs() {}

    static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    static boolean on(Context c, String key) {
        return sp(c).getBoolean(key, !ALERT_AI.equals(key) && !"alert_follow_upd".equals(key));
    }

    static void set(Context c, String key, boolean v) {
        sp(c).edit().putBoolean(key, v).apply();
    }

    static int threshold(Context c) { return sp(c).getInt(THRESHOLD, 20); }

    static void threshold(Context c, int v) { sp(c).edit().putInt(THRESHOLD, v).apply(); }

    static int refreshHours(Context c) { return sp(c).getInt(REFRESH_H, 1); }

    static void refreshHours(Context c, int v) { sp(c).edit().putInt(REFRESH_H, v).apply(); }

    static Set<String> watch(Context c) {
        return new HashSet<>(sp(c).getStringSet("watch", new HashSet<>()));
    }

    static boolean watching(Context c, long id) {
        return watch(c).contains(String.valueOf(id));
    }

    /** Toggles and returns the new state. */
    static boolean toggleWatch(Context c, long id) {
        Set<String> w = watch(c);
        boolean now;
        if (w.contains(String.valueOf(id))) { w.remove(String.valueOf(id)); now = false; }
        else { w.add(String.valueOf(id)); now = true; }
        sp(c).edit().putStringSet("watch", w).apply();
        return now;
    }

    static long lastAlert(Context c, String key) { return sp(c).getLong("al_" + key, 0); }

    static void lastAlert(Context c, String key, long t) { sp(c).edit().putLong("al_" + key, t).apply(); }

    static String str(Context c, String key) { return sp(c).getString(key, ""); }

    static void str(Context c, String key, String v) { sp(c).edit().putString(key, v).apply(); }
}
