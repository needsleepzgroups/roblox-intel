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
        return new Factory(getApplicationContext());
    }

    static final class Factory implements RemoteViewsFactory {
        private final Context ctx;
        private List<Store.Row> rows = new ArrayList<>();

        Factory(Context ctx) {
            this.ctx = ctx;
        }

        @Override public void onCreate() {}

        @Override
        public void onDataSetChanged() {
            rows = Store.rows(Store.load(ctx));
        }

        @Override public void onDestroy() { rows.clear(); }

        @Override public int getCount() { return rows.size(); }

        @Override
        public RemoteViews getViewAt(int position) {
            if (position >= rows.size()) return null;
            Store.Row r = rows.get(position);
            if (r.section) {
                RemoteViews v = new RemoteViews(ctx.getPackageName(), R.layout.row_section);
                v.setTextViewText(R.id.text, r.title);
                return v;
            }
            RemoteViews v = new RemoteViews(ctx.getPackageName(), R.layout.row_item);
            v.setTextViewText(R.id.title, r.title);
            v.setTextViewText(R.id.right, r.right);
            v.setViewVisibility(R.id.right, r.right.isEmpty() ? View.GONE : View.VISIBLE);
            v.setTextViewText(R.id.sub, r.sub);
            v.setViewVisibility(R.id.sub, r.sub.isEmpty() ? View.GONE : View.VISIBLE);
            if (r.url != null && !r.url.isEmpty()) {
                v.setOnClickFillInIntent(R.id.row, new Intent().setData(Uri.parse(r.url)));
            }
            return v;
        }

        @Override public RemoteViews getLoadingView() { return null; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public long getItemId(int position) { return position; }
        @Override public boolean hasStableIds() { return false; }
    }
}
