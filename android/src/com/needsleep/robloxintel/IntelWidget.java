package com.needsleep.robloxintel;

import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.RemoteViews;

import org.json.JSONObject;

public class IntelWidget extends AppWidgetProvider {
    static final String ACTION_REFRESH = "com.needsleep.robloxintel.REFRESH";
    static final int JOB_ID = 4201;

    @Override
    public void onUpdate(Context ctx, AppWidgetManager mgr, int[] ids) {
        render(ctx, false);
        refreshAsync(ctx);
        schedule(ctx);
    }

    @Override
    public void onReceive(Context ctx, Intent intent) {
        super.onReceive(ctx, intent);
        if (ACTION_REFRESH.equals(intent.getAction())) {
            render(ctx, true);
            refreshAsync(ctx);
        }
    }

    @Override
    public void onDisabled(Context ctx) {
        JobScheduler js = ctx.getSystemService(JobScheduler.class);
        if (js != null) js.cancel(JOB_ID);
    }

    void refreshAsync(Context ctx) {
        final PendingResult pr = goAsync();
        final Context app = ctx.getApplicationContext();
        new Thread(() -> {
            try {
                Store.download(app);
                render(app, false);
                try {
                    AppStore.download(app);
                    Alerts.check(app, AppStore.load(app));
                } catch (Exception ignored) {
                    // widget data is enough; app data refreshes next time
                }
            } catch (Exception e) {
                renderError(app, e.getMessage());
            } finally {
                pr.finish();
            }
        }).start();
    }

    static void schedule(Context ctx) {
        JobScheduler js = ctx.getSystemService(JobScheduler.class);
        long period = Prefs.refreshHours(ctx) * 60 * 60 * 1000L;
        if (js == null) return;
        JobInfo pending = js.getPendingJob(JOB_ID);
        if (pending != null && pending.getIntervalMillis() == period) return;
        JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(ctx, RefreshJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(period)
                .setPersisted(false)
                .build();
        js.schedule(job);
    }

    static void render(Context ctx, boolean loading) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
        int[] ids = mgr.getAppWidgetIds(new ComponentName(ctx, IntelWidget.class));
        JSONObject d = Store.load(ctx);
        for (int id : ids) {
            RemoteViews v = new RemoteViews(ctx.getPackageName(), R.layout.widget);
            if (d != null) {
                v.setTextViewText(R.id.headline, d.optString("headline", "Roblox Intel"));
                v.setTextViewText(R.id.updated, (loading ? "กำลังอัปเดต…" : "ตลาดเกม Roblox · " + d.optString("updated_th", "")));
                fillMarket(ctx, v, d.optJSONObject("market"), mgr.getAppWidgetOptions(id));
            } else {
                v.setTextViewText(R.id.headline, ctx.getString(loading ? R.string.loading : R.string.empty));
                v.setTextViewText(R.id.updated, "");
            }
            Intent svc = new Intent(ctx, IntelRowsService.class);
            svc.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
            svc.setData(Uri.parse(svc.toUri(Intent.URI_INTENT_SCHEME)));
            v.setRemoteAdapter(R.id.list, svc);
            v.setEmptyView(R.id.list, R.id.empty);

            Intent refresh = new Intent(ctx, IntelWidget.class).setAction(ACTION_REFRESH);
            v.setOnClickPendingIntent(R.id.refresh, PendingIntent.getBroadcast(ctx, 0, refresh,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));

            Intent open = new Intent(ctx, LinkActivity.class);
            v.setPendingIntentTemplate(R.id.list, PendingIntent.getActivity(ctx, 1, open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE));

            Intent app = new Intent(ctx, MainActivity.class);
            v.setOnClickPendingIntent(R.id.headline, PendingIntent.getActivity(ctx, 2, app,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));

            mgr.updateAppWidget(id, v);
        }
        mgr.notifyAppWidgetViewDataChanged(ids, R.id.list);
    }

    static void fillMarket(Context ctx, RemoteViews v, JSONObject m, android.os.Bundle opts) {
        if (m == null) {
            v.setViewVisibility(R.id.market, android.view.View.GONE);
            return;
        }
        v.setViewVisibility(R.id.market, android.view.View.VISIBLE);
        v.setTextViewText(R.id.total, m.optString("total", "—"));
        if (!m.isNull("pct") && m.has("pct")) {
            double p = m.optDouble("pct");
            v.setTextViewText(R.id.total_pill, Store.pct(p) + " 24ชม.");
            v.setInt(R.id.total_pill, "setBackgroundResource", p >= 0 ? R.drawable.pill_up : R.drawable.pill_down);
            v.setTextColor(R.id.total_pill, p >= 0 ? Charts.UP : Charts.DOWN);
        } else {
            v.setTextViewText(R.id.total_pill, m.optInt("count") + " เกม");
            v.setInt(R.id.total_pill, "setBackgroundResource", R.drawable.pill_flat);
            v.setTextColor(R.id.total_pill, 0xFFAEB6C8);
        }
        JSONObject f = m.optJSONObject("fc");
        String fcText;
        if (f != null) {
            fcText = "คาดอีก 24ชม. " + f.optString("p") + " (" + Store.pct(f.optDouble("pct")) + ")\nโอกาสขึ้น "
                    + f.optInt("up") + "% · ความแม่น" + f.optString("conf");
        } else {
            fcText = "พยากรณ์ 24ชม. เริ่มเมื่อเก็บข้อมูลครบ 4 ชม.";
        }
        if (m.optDouble("thb_d", 0) > 0) fcText += "\n💰 เม็ดเงินผู้สร้าง ~฿" + Ui.num(m.optDouble("thb_d")) + "/วัน";
        v.setTextViewText(R.id.forecast, fcText);

        int heat = m.optInt("heat", 50);
        v.setTextViewText(R.id.heat, String.valueOf(heat));
        v.setTextViewText(R.id.heat_label, "ดัชนีตลาด · " + m.optString("heat_label"));
        float dens = Math.min(ctx.getResources().getDisplayMetrics().density, 2.5f);
        v.setImageViewBitmap(R.id.gauge, Charts.gauge(heat, Math.round(92 * dens), Math.round(56 * dens), dens));

        int[] s = Store.ints(m.optJSONArray("s"));
        long[] fc = Store.fc(f);
        int wDp = opts != null ? opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 300) : 300;
        int chartW = Math.max(200, wDp - 58);
        float cd = Math.min(dens, 2f);
        v.setImageViewBitmap(R.id.chart, Charts.spark(s, fc, Math.round(chartW * cd), Math.round(70 * cd), cd, 0.25f, true));
        boolean thin = s == null || s.length < 2;
        v.setViewVisibility(R.id.chart_note, thin ? android.view.View.VISIBLE : android.view.View.GONE);
        v.setTextViewText(R.id.chart_note, "กำลังสะสมข้อมูลกราฟ… (อัปเดตทุกชั่วโมง)");
        double span = m.optDouble("span_h", 0);
        v.setTextViewText(R.id.axis_l, span >= 1 ? "−" + Math.round(span) + "ชม." : "");
    }

    static void renderError(Context ctx, String msg) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
        int[] ids = mgr.getAppWidgetIds(new ComponentName(ctx, IntelWidget.class));
        JSONObject d = Store.load(ctx);
        for (int id : ids) {
            RemoteViews v = new RemoteViews(ctx.getPackageName(), R.layout.widget);
            String when = d != null ? d.optString("updated_th", "") : "";
            v.setTextViewText(R.id.updated, "ออฟไลน์ · ข้อมูล " + when);
            mgr.partiallyUpdateAppWidget(id, v);
        }
    }
}
