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
            } catch (Exception e) {
                renderError(app, e.getMessage());
            } finally {
                pr.finish();
            }
        }).start();
    }

    static void schedule(Context ctx) {
        JobScheduler js = ctx.getSystemService(JobScheduler.class);
        if (js == null || js.getPendingJob(JOB_ID) != null) return;
        JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(ctx, RefreshJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(60 * 60 * 1000L)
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
                v.setTextViewText(R.id.updated, (loading ? "⟳ " : "อัปเดต ") + d.optString("updated_th", ""));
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

            Intent open = new Intent(Intent.ACTION_VIEW);
            v.setPendingIntentTemplate(R.id.list, PendingIntent.getActivity(ctx, 1, open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE));

            Intent app = new Intent(ctx, MainActivity.class);
            v.setOnClickPendingIntent(R.id.headline, PendingIntent.getActivity(ctx, 2, app,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));

            mgr.updateAppWidget(id, v);
        }
        mgr.notifyAppWidgetViewDataChanged(ids, R.id.list);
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
