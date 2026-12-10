package com.needsleep.robloxintel;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.RemoteViews;

import org.json.JSONObject;

/**
 * Second widget: what you follow. Each instance has its own mode (all / games / groups / one group's
 * games / movement / market trends / my groups), chosen when it is added and switchable by tapping
 * the mode line.
 */
public class FollowWidget extends AppWidgetProvider {
    static final String ACTION_REFRESH = "com.needsleep.robloxintel.FOLLOW_REFRESH";
    static final String ACTION_CYCLE = "com.needsleep.robloxintel.FOLLOW_CYCLE";
    static final String EXTRA_FOLLOW = "follow_rows";
    private static final int[] CYCLE = {Follow.M_ALL, Follow.M_GAMES, Follow.M_GROUPS, Follow.M_MINE, Follow.M_MOVES, Follow.M_TRENDS};

    /** The receiver is exported (launchers must reach it); our own buttons carry this token. */
    static String token(Context c) {
        String t = Prefs.str(c, "fw_token");
        if (t.isEmpty()) {
            t = java.util.UUID.randomUUID().toString();
            Prefs.str(c, "fw_token", t);
        }
        return t;
    }

    static int mode(Context c, int id) { return Prefs.sp(c).getInt("fw_mode_" + id, Follow.M_MINE); }   // new widgets open on the studio's own groups

    static long group(Context c, int id) { return Prefs.sp(c).getLong("fw_group_" + id, 0); }

    static void configure(Context c, int id, int mode, long gid) {
        Prefs.sp(c).edit().putInt("fw_mode_" + id, mode).putLong("fw_group_" + id, gid).apply();
    }

    @Override
    public void onUpdate(Context ctx, AppWidgetManager mgr, int[] ids) {
        render(ctx);
        refreshAsync(ctx, false);
        IntelWidget.schedule(ctx);
    }

    @Override
    public void onDeleted(Context ctx, int[] ids) {
        android.content.SharedPreferences.Editor e = Prefs.sp(ctx).edit();
        for (int id : ids) e.remove("fw_mode_" + id).remove("fw_group_" + id);
        e.apply();
    }

    @Override
    public void onReceive(Context ctx, Intent intent) {
        super.onReceive(ctx, intent);
        boolean ours = token(ctx).equals(intent.getStringExtra("token"));
        if (ACTION_REFRESH.equals(intent.getAction()) && ours) {
            renderStatus(ctx, "กำลังอัปเดต…");
            refreshAsync(ctx, true);
        } else if (ACTION_CYCLE.equals(intent.getAction()) && ours) {
            int id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0);
            int cur = mode(ctx, id), next = CYCLE[0];
            for (int i = 0; i < CYCLE.length; i++) if (CYCLE[i] == cur) next = CYCLE[(i + 1) % CYCLE.length];
            if (cur == Follow.M_GROUP) next = Follow.M_ALL;
            configure(ctx, id, next, group(ctx, id));
            render(ctx);
        }
    }

    private void refreshAsync(Context ctx, boolean market) {
        final PendingResult pr = goAsync();
        final Context app = ctx.getApplicationContext();
        new Thread(() -> {
            try {
                if (market) {
                    try {
                        AppStore.download(app);
                    } catch (Exception ignored) {
                        // trends mode keeps the cached market
                    }
                }
                Alerts.follow(app, Follow.refresh(app));
            } catch (Exception ignored) {
                // keep the last snapshot on screen
            } finally {
                render(app);
                pr.finish();
            }
        }).start();
    }

    static void render(Context ctx) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
        int[] ids = mgr.getAppWidgetIds(new ComponentName(ctx, FollowWidget.class));
        if (ids.length == 0) return;
        JSONObject d = Follow.load(ctx);
        for (int id : ids) {
            int mode = mode(ctx, id);
            RemoteViews v = new RemoteViews(ctx.getPackageName(), R.layout.widget_follow);
            String title = Follow.MODE_NAMES[mode];
            if (mode == Follow.M_GROUP) {
                JSONObject groups = d.optJSONObject("groups");
                JSONObject G = groups != null ? groups.optJSONObject(String.valueOf(group(ctx, id))) : null;
                title = G != null ? "👥 " + G.optString("name") : "แมพทั้งหมดของกลุ่ม";
            }
            v.setTextViewText(R.id.title, title);
            long t = d.optLong("t");
            String when = mode == Follow.M_TRENDS ? marketTime(ctx) : (t > 0 ? "อัปเดต " + Follow.fmtTime(t) : "ยังไม่มีข้อมูล · แตะ ⟳");
            v.setTextViewText(R.id.updated, when + " · แตะเพื่อสลับมุมมอง ▸");

            Intent svc = new Intent(ctx, IntelRowsService.class);
            svc.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
            svc.putExtra(EXTRA_FOLLOW, true);
            svc.putExtra("mode", mode);   // part of the data uri, so a mode switch gets a fresh factory
            svc.setData(Uri.parse(svc.toUri(Intent.URI_INTENT_SCHEME)));
            v.setRemoteAdapter(R.id.list, svc);
            v.setEmptyView(R.id.list, R.id.empty);
            v.setTextViewText(R.id.empty, emptyText(ctx, mode, t));

            Intent refresh = new Intent(ctx, FollowWidget.class).setAction(ACTION_REFRESH).putExtra("token", token(ctx));
            v.setOnClickPendingIntent(R.id.refresh, PendingIntent.getBroadcast(ctx, 10, refresh,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
            Intent cycle = new Intent(ctx, FollowWidget.class).setAction(ACTION_CYCLE).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    .putExtra("token", token(ctx));
            v.setOnClickPendingIntent(R.id.header_text, PendingIntent.getBroadcast(ctx, 1000 + id, cycle,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
            Intent app = new Intent(ctx, MainActivity.class).setData(Uri.parse("intel://follow"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            v.setOnClickPendingIntent(R.id.logo, PendingIntent.getActivity(ctx, 11, app,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
            Intent open = new Intent(ctx, LinkActivity.class);
            v.setPendingIntentTemplate(R.id.list, PendingIntent.getActivity(ctx, 12, open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE));
            mgr.updateAppWidget(id, v);
        }
        mgr.notifyAppWidgetViewDataChanged(ids, R.id.list);
    }

    private static String emptyText(Context ctx, int mode, long t) {
        if (mode == Follow.M_TRENDS) return "แตะ ⟳ เพื่อโหลดข้อมูลตลาด";
        if (Follow.count(ctx) == 0) return "ยังไม่ได้ติดตามอะไร\nเปิดแอป › แท็บติดตาม แล้วกด ★ ที่แมพหรือกลุ่ม";
        if (mode == Follow.M_GAMES && Prefs.watch(ctx).isEmpty()) return "ยังไม่ได้ติดตามแมพ\nกด ☆ ติดตาม ในหน้าแมพ หรือกดค้างที่เกมในแอป";
        if (mode == Follow.M_GROUPS && Follow.set(ctx, Follow.GROUPS).isEmpty()) return "ยังไม่ได้ติดตามกลุ่ม\nแอป › แท็บติดตาม › 👥 หากลุ่ม แล้วกด ★";
        if (mode == Follow.M_MINE && Follow.set(ctx, Follow.MINE).isEmpty()) return "ยังไม่ได้ทำเครื่องหมายกลุ่มของฉัน\nแอป › แท็บติดตาม › ใส่ชื่อผู้ใช้ Roblox แล้วกด 🏠";
        if (mode == Follow.M_MOVES && t > 0) return "ยังไม่มีความเคลื่อนไหว\nแมพใหม่ อัปเดต และคนเล่นขึ้น/ลงแรงจะขึ้นที่นี่";
        return t > 0 ? "ไม่มีข้อมูลในมุมมองนี้" : "แตะ ⟳ เพื่อโหลดข้อมูล";
    }

    private static String marketTime(Context ctx) {
        JSONObject app = AppStore.load(ctx);
        return app != null ? "ตลาด " + app.optString("updated_th") : "ยังไม่มีข้อมูลตลาด";
    }

    private static void renderStatus(Context ctx, String s) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
        for (int id : mgr.getAppWidgetIds(new ComponentName(ctx, FollowWidget.class))) {
            RemoteViews v = new RemoteViews(ctx.getPackageName(), R.layout.widget_follow);
            v.setTextViewText(R.id.updated, s);
            mgr.partiallyUpdateAppWidget(id, v);
        }
    }
}
