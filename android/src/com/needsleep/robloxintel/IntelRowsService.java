package com.needsleep.robloxintel;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.widget.RemoteViews;
import android.widget.RemoteViewsService;

import java.util.ArrayList;
import java.util.List;

public class IntelRowsService extends RemoteViewsService {
    @Override
    public RemoteViewsFactory onGetViewFactory(Intent intent) {
        return new Factory(getApplicationContext(), intent.getBooleanExtra(FollowWidget.EXTRA_FOLLOW, false),
                intent.getIntExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, 0));
    }

    static final class Factory implements RemoteViewsFactory {
        private final Context ctx;
        private final boolean follow;
        private final int widgetId;
        private List<Store.Row> rows = new ArrayList<>();

        Factory(Context ctx, boolean follow, int widgetId) {
            this.ctx = ctx;
            this.follow = follow;
            this.widgetId = widgetId;
        }

        @Override public void onCreate() {}

        @Override
        public void onDataSetChanged() {
            rows = follow ? Follow.rows(ctx, FollowWidget.mode(ctx, widgetId), FollowWidget.group(ctx, widgetId))
                    : Store.rows(Store.load(ctx), ctx);
        }

        @Override public void onDestroy() { rows.clear(); }

        @Override public int getCount() { return rows.size(); }

        static int pillBg(int style) {
            switch (style) {
                case Store.P_UP: return R.drawable.pill_up;
                case Store.P_DOWN: return R.drawable.pill_down;
                case Store.P_WARN: return R.drawable.pill_warn;
                default: return R.drawable.pill_flat;
            }
        }

        static int pillFg(int style) {
            switch (style) {
                case Store.P_UP: return 0xFF16C784;
                case Store.P_DOWN: return 0xFFEA3943;
                case Store.P_WARN: return 0xFFF5A524;
                default: return 0xFFAEB6C8;
            }
        }

        static void text(RemoteViews v, int id, String s) {
            v.setTextViewText(id, s);
            v.setViewVisibility(id, s == null || s.isEmpty() ? View.GONE : View.VISIBLE);
        }

        static void pill(RemoteViews v, Store.Row r) {
            text(v, R.id.pill, r.pill);
            v.setInt(R.id.pill, "setBackgroundResource", pillBg(r.pillStyle));
            v.setTextColor(R.id.pill, pillFg(r.pillStyle));
        }

        @Override
        public RemoteViews getViewAt(int position) {
            if (position >= rows.size()) return null;
            Store.Row r = rows.get(position);
            String pkg = ctx.getPackageName();
            RemoteViews v;
            switch (r.type) {
                case Store.SECTION:
                    v = new RemoteViews(pkg, R.layout.row_section);
                    v.setTextViewText(R.id.title, r.title);
                    v.setTextViewText(R.id.right, r.right);
                    return v;
                case Store.INSIGHT:
                    v = new RemoteViews(pkg, R.layout.row_insight);
                    v.setTextViewText(R.id.icon, r.icon);
                    v.setTextViewText(R.id.title, r.title);
                    break;
                case Store.GAME: {
                    v = new RemoteViews(pkg, R.layout.row_game);
                    v.setTextViewText(R.id.rank, r.rank);
                    v.setTextViewText(R.id.title, r.title);
                    text(v, R.id.sub, r.sub);
                    text(v, R.id.sub2, r.sub2);
                    v.setTextViewText(R.id.right, r.right);
                    pill(v, r);
                    float dens = Math.min(ctx.getResources().getDisplayMetrics().density, 2.5f);
                    v.setImageViewBitmap(R.id.spark, Charts.spark(r.series, r.forecast,
                            Math.round(64 * dens), Math.round(30 * dens), dens, 0.28f, false));
                    break;
                }
                case Store.GENRE:
                    v = new RemoteViews(pkg, R.layout.row_genre);
                    v.setTextViewText(R.id.title, r.title);
                    v.setTextViewText(R.id.right, r.right);
                    text(v, R.id.sub, r.sub);
                    pill(v, r);
                    v.setProgressBar(R.id.bar, 100, Math.max(2, r.progress), false);
                    break;
                default:
                    v = new RemoteViews(pkg, R.layout.row_item);
                    v.setTextViewText(R.id.title, r.title);
                    text(v, R.id.sub, r.sub);
                    pill(v, r);
                    v.setImageViewResource(R.id.dot, r.dot == 1 ? R.drawable.dot_hot : R.drawable.dot_cool);
                    break;
            }
            if (r.url != null && !r.url.isEmpty()) {
                v.setOnClickFillInIntent(R.id.row, new Intent().setData(Uri.parse(r.url)));
            }
            return v;
        }
        @Override public RemoteViews getLoadingView() { return null; }
        @Override public int getViewTypeCount() { return 5; }
        @Override public long getItemId(int position) { return position; }
        @Override public boolean hasStableIds() { return false; }
    }
}
