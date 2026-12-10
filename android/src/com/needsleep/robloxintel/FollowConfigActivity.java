package com.needsleep.robloxintel;

import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.Iterator;

/** Picks what a follow widget shows. Opens when the widget is added and on "reconfigure". */
public class FollowConfigActivity extends Activity {
    private int widgetId;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setResult(RESULT_CANCELED);
        widgetId = getIntent().getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
        android.appwidget.AppWidgetProviderInfo info = widgetId == AppWidgetManager.INVALID_APPWIDGET_ID ? null
                : AppWidgetManager.getInstance(this).getAppWidgetInfo(widgetId);
        if (info == null || !FollowWidget.class.getName().equals(info.provider.getClassName())
                || !getPackageName().equals(info.provider.getPackageName())) { finish(); return; }
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);

        LinearLayout p = Ui.col(this);
        p.setBackgroundColor(Ui.BG);
        int pad = Ui.dp(this, 18);
        p.setPadding(pad, pad, pad, pad);
        p.addView(Ui.text(this, "วิดเจ็ตติดตาม · เลือกสิ่งที่จะแสดง", 19, Ui.TEXT, true));
        p.addView(Ui.text(this, "เปลี่ยนทีหลังได้: แตะชื่อบนวิดเจ็ตเพื่อสลับมุมมอง หรือกดค้างที่วิดเจ็ตแล้วเลือกตั้งค่าใหม่", 12.5f, Ui.MUTED, false),
                Ui.matchWrap(this, 6));
        int cur = FollowWidget.mode(this, widgetId);
        int[] modes = {Follow.M_ALL, Follow.M_GAMES, Follow.M_GROUPS, Follow.M_MINE, Follow.M_MOVES, Follow.M_TRENDS};
        String[] desc = {"กลุ่มของฉัน + กลุ่มและแมพที่ติดตาม + ความเคลื่อนไหวล่าสุด", "เฉพาะแมพที่กด ★ ไว้ เรียงตามคนเล่น",
                "เฉพาะกลุ่มที่ติดตาม พร้อมคนเล่นรวมและรายได้รวม", "กลุ่มของฉัน และแมพทั้งหมดของแต่ละกลุ่ม",
                "แมพใหม่ อัปเดต คนเล่นขึ้น/ลงแรง สมาชิกกลุ่มเปลี่ยน", "แมพมาแรงที่สุดในตลาดตอนนี้ (ไม่ต้องติดตามก่อน)"};
        for (int i = 0; i < modes.length; i++) {
            int m = modes[i];
            p.addView(option(Follow.MODE_NAMES[m], desc[i], m == cur, () -> done(m, 0)), Ui.matchWrap(this, 10));
        }
        JSONObject groups = Follow.load(this).optJSONObject("groups");
        p.addView(Ui.sectionTitle(this, "👥 แมพทั้งหมดของกลุ่มเดียว", null));
        if (groups == null || groups.length() == 0) {
            p.addView(Ui.text(this, Follow.set(this, Follow.GROUPS).isEmpty()
                    ? "ยังไม่ได้ติดตามกลุ่ม · เปิดแอป › แท็บติดตาม › หากลุ่ม แล้วกด ★"
                    : "ยังไม่มีข้อมูลกลุ่ม · เปิดแอป › แท็บติดตาม แล้วกด ⟳ ก่อน", 13, Ui.MUTED, false));
        } else {
            for (Iterator<String> it = groups.keys(); it.hasNext(); ) {
                JSONObject G = groups.optJSONObject(it.next());
                long gid = G.optLong("id");
                boolean sel = cur == Follow.M_GROUP && FollowWidget.group(this, widgetId) == gid;
                p.addView(option((Follow.isMine(this, gid) ? "🏠 " : "👥 ") + G.optString("name"),
                        G.optJSONArray("games") != null ? G.optJSONArray("games").length() + " แมพ · " + Ui.num(G.optLong("playing")) + " คนเล่น" : "",
                        sel, () -> done(Follow.M_GROUP, gid)), Ui.matchWrap(this, 10));
            }
        }
        ScrollView s = new ScrollView(this);
        s.setBackgroundColor(Ui.BG);
        s.addView(p);
        setContentView(s);
    }

    private LinearLayout option(String title, String sub, boolean selected, Runnable pick) {
        LinearLayout c = Ui.card(this);
        if (selected) c.setBackground(Ui.round(0xFF111A26, 18, Ui.ACCENT, this));
        TextView t = Ui.text(this, (selected ? "✓ " : "") + title, 15, selected ? Ui.ACCENT : Ui.TEXT, true);
        c.addView(t);
        if (!sub.isEmpty()) c.addView(Ui.text(this, sub, 12, Ui.MUTED, false), Ui.matchWrap(this, 3));
        c.setOnClickListener(v -> pick.run());
        return c;
    }

    private void done(int mode, long gid) {
        FollowWidget.configure(this, widgetId, mode, gid);
        FollowWidget.render(getApplicationContext());
        sendBroadcast(new Intent(this, FollowWidget.class).setAction(FollowWidget.ACTION_REFRESH).putExtra("token", FollowWidget.token(this)));
        setResult(RESULT_OK, new Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId));
        finish();
    }
}
