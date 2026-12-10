package com.needsleep.robloxintel;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.List;

/** Full-screen view of the same analysis, plus a manual refresh. */
public class MainActivity extends Activity {
    private LinearLayout box;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#1B1E24"));
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = dp(16);
        box.setPadding(p, p * 2, p, p * 2);
        scroll.addView(box);
        setContentView(scroll);
        show(Store.load(this), "กำลังโหลดข้อมูลล่าสุด…");
        new Thread(() -> {
            String status;
            try {
                Store.download(getApplicationContext());
                status = null;
            } catch (Exception e) {
                status = "โหลดไม่สำเร็จ: " + e.getMessage();
            }
            final String s = status;
            runOnUiThread(() -> show(Store.load(this), s));
            IntelWidget.render(getApplicationContext(), false);
            IntelWidget.schedule(getApplicationContext());
        }).start();
    }

    private void show(JSONObject d, String status) {
        box.removeAllViews();
        add("ROBLOX INTEL", 13, "#00F0FF", true);
        if (status != null) add(status, 13, "#99F4F5F8", false);
        if (d == null) {
            add("ยังไม่มีข้อมูล ต่ออินเทอร์เน็ตแล้วเปิดแอพใหม่", 15, "#F4F5F8", false);
            return;
        }
        add("อัปเดต " + d.optString("updated_th"), 12, "#99F4F5F8", false);
        add(d.optString("headline"), 19, "#F4F5F8", true);
        List<Store.Row> rows = Store.rows(d);
        for (Store.Row r : rows) {
            if (r.section()) {
                TextView t = add(r.title, 14, "#00F0FF", true);
                t.setPadding(0, dp(14), 0, dp(2));
            } else {
                String head = (r.icon.isEmpty() ? "" : r.icon + " ") + r.title;
                if (!r.right.isEmpty()) head += "   " + r.right;
                if (!r.pill.isEmpty()) head += "   " + r.pill;
                add(head, 15, "#F4F5F8", false);
                if (!r.sub.isEmpty()) add(r.sub, 13, "#B3F4F5F8", false);
                if (!r.sub2.isEmpty()) add(r.sub2, 13, "#B3F4F5F8", false);
            }
        }
        add("\nเพิ่มวิดเจ็ต: แตะค้างหน้าจอหลัก → วิดเจ็ต → Roblox Intel", 12, "#99F4F5F8", false)
                .setGravity(Gravity.CENTER);
    }

    private TextView add(String text, int sp, String color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(Color.parseColor(color));
        if (bold) t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        t.setPadding(0, dp(3), 0, dp(3));
        box.addView(t);
        return t;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
