package com.needsleep.robloxintel;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Full app: overview, game explorer with detail pages, live lookup, genres, news/issues, settings. */
public class MainActivity extends Activity {
    private static final String[] TABS = {"ภาพรวม", "เกม", "ติดตาม", "แนวเกม", "ข่าว", "ตั้งค่า"};
    private static final String[] TAB_ICONS = {"📊", "🎮", "⭐", "🧩", "📰", "⚙️"};
    static final int TAB_FOLLOW = 2, TAB_SETTINGS = 5;
    private static final String[] FOLLOW_CHIPS = {"ทั้งหมด", "🏠 กลุ่มของฉัน", "👥 กลุ่ม", "🎮 แมพ", "⚡ ความเคลื่อนไหว", "🔥 กระแส"};
    private static final int[] FOLLOW_MODES = {Follow.M_ALL, Follow.M_MINE, Follow.M_GROUPS, Follow.M_GAMES, Follow.M_MOVES, Follow.M_TRENDS};
    static volatile boolean visible;
    private static final String[] SORTS = {"มาแรง", "คนเล่น", "% 24ชม.", "% 6ชม.", "คาดการณ์", "ใหม่สุด", "เรตติ้ง", "อัปเดตล่าสุด", "รายได้"};

    JSONObject app;
    final List<JSONObject> games = new ArrayList<>();
    private FrameLayout content;
    private LinearLayout nav;
    private TextView subtitle;
    private ImageView refreshBtn;
    private int tab = 0;
    private JSONObject detail;
    private View lookupView;           // live Roblox lookup screen (search or deep detail)
    private boolean refreshing;

    String query = "";
    private int sort = 0;
    private String genre = null;
    private int filter = 0; // 0 all, 1 watchlist, 2 new
    private int newsMode = 0;
    private String newsTheme = null;
    private int followMode = 0;
    private boolean followBusy;
    private static long followTried;   // last attempt, so a failing refresh is not retried on every redraw
    private String followQuery = "";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.CARD);
        if (state != null) {
            tab = state.getInt("tab", 0);
            sort = state.getInt("sort", 0);
        }
        LinearLayout root = Ui.col(this);
        root.setBackgroundColor(Ui.BG);
        root.addView(topBar());
        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        nav = Ui.row(this);
        nav.setBackgroundColor(Ui.CARD);
        nav.setPadding(0, dp(4), 0, dp(4));
        root.addView(nav);
        setContentView(root);
        Alerts.channel(this);
        setData(AppStore.load(this));
        refresh(false);
        if (state == null) handleLink(getIntent());   // a restored activity already shows where the link led
        if (Updater.due(this, 1)) {
            new Thread(() -> {
                try {
                    Updater.check(getApplicationContext());
                    runOnUiThread(() -> { if (!isFinishing() && lookupView == null && (tab == 0 || tab == TAB_SETTINGS)) show(); });
                } catch (Exception ignored) {
                    // offline: try again next launch
                }
            }).start();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleLink(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
    }

    @Override
    protected void onPause() {
        visible = false;
        super.onPause();
    }

    /** intel://game/<universe>, intel://group/<id>, intel://follow, intel://update */
    private void handleLink(Intent i) {
        Uri u = i != null ? i.getData() : null;
        if (u == null || !"intel".equals(u.getScheme())) return;
        openLink(u.toString());
        i.setData(null);
    }

    void openLink(String url) {
        if (url == null) return;
        try {
            if (url.startsWith("intel://game/")) Lookup.deep(this, Long.parseLong(url.substring(13)));
            else if (url.startsWith("intel://group/")) Groups.deep(this, Long.parseLong(url.substring(14)));
            else if (url.startsWith("intel://follow")) { lookupView = null; detail = null; tab = TAB_FOLLOW; show(); }
            else if (url.startsWith("intel://update")) { lookupView = null; detail = null; tab = TAB_SETTINGS; show(); }
            else open(url);
        } catch (NumberFormatException e) {
            toast("ลิงก์ไม่ถูกต้อง");
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", tab);
        out.putInt("sort", sort);
    }

    @Override
    public void onBackPressed() {
        if (lookupView != null) {
            lookupView = null;
            show();
        } else if (detail != null) {
            detail = null;
            show();
        } else if (tab != 0) {
            tab = 0;
            show();
        } else {
            super.onBackPressed();
        }
    }

    /** Shows a screen built by {@link Lookup}; back returns to the previous screen. */
    void showLookup(View v) {
        lookupView = v;
        show();
    }

    // ------------------------------------------------------------------ data

    private void setData(JSONObject d) {
        app = d;
        games.clear();
        JSONArray g = d != null ? d.optJSONArray("games") : null;
        for (int i = 0; g != null && i < g.length(); i++) games.add(g.optJSONObject(i));
        if (detail != null) {
            long id = detail.optLong("id");
            detail = null;
            for (JSONObject x : games) if (x.optLong("id") == id) detail = x;
        }
        updateSubtitle(null);
        show();
    }

    private void refresh(boolean user) {
        if (refreshing) return;
        refreshing = true;
        refreshBtn.animate().rotationBy(360).setDuration(700).start();
        updateSubtitle("กำลังอัปเดต…");
        new Thread(() -> {
            String err = null;
            try {
                AppStore.download(getApplicationContext());
                Store.download(getApplicationContext());
                Alerts.check(getApplicationContext(), AppStore.load(getApplicationContext()));
            } catch (Exception e) {
                err = e.getMessage();
            }
            try {
                Alerts.follow(getApplicationContext(), Follow.refresh(getApplicationContext()));
            } catch (Exception ignored) {
                // follow snapshot stays as it was
            }
            FollowWidget.render(getApplicationContext());
            IntelWidget.render(getApplicationContext(), false);
            IntelWidget.schedule(getApplicationContext());
            final String fe = err;
            runOnUiThread(() -> {
                refreshing = false;
                if (isFinishing()) return;
                if (fe == null) {
                    if (lookupView == null) setData(AppStore.load(this));
                    else { app = AppStore.load(this); updateSubtitle(null); }
                    if (user) toast("อัปเดตข้อมูลแล้ว");
                } else {
                    updateSubtitle(null);
                    if (user || app == null) toast("โหลดไม่สำเร็จ: " + fe + (app != null ? " · ใช้ข้อมูลเดิม" : ""));
                    if (app == null) show();
                }
            });
        }).start();
    }

    private void updateSubtitle(String override) {
        if (subtitle == null) return;
        if (override != null) { subtitle.setText(override); return; }
        if (app == null) { subtitle.setText("ยังไม่มีข้อมูล"); return; }
        long age = AppStore.cacheAgeMinutes(this);
        String s = "ข้อมูล " + app.optString("updated_th") + " · " + games.size() + " เกม";
        if (age > 180) s += " · ออฟไลน์?";
        subtitle.setText(s);
    }

    // ------------------------------------------------------------------ chrome

    private View topBar() {
        LinearLayout bar = Ui.row(this);
        bar.setPadding(dp(16), dp(12), dp(8), dp(10));
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_launcher_fg);
        logo.setBackgroundResource(R.drawable.logo_badge);
        bar.addView(logo, new LinearLayout.LayoutParams(dp(34), dp(34)));
        LinearLayout t = Ui.col(this);
        t.setPadding(dp(10), 0, 0, 0);
        t.addView(Ui.text(this, "Roblox Intel", 17, Ui.TEXT, true));
        subtitle = Ui.text(this, "", 11.5f, Ui.MUTED, false);
        t.addView(subtitle);
        bar.addView(t, Ui.weight(1));
        refreshBtn = new ImageView(this);
        refreshBtn.setImageResource(R.drawable.ic_refresh);
        refreshBtn.setPadding(dp(10), dp(10), dp(10), dp(10));
        refreshBtn.setContentDescription("รีเฟรช");
        refreshBtn.setOnClickListener(v -> refresh(true));
        bar.addView(refreshBtn, new LinearLayout.LayoutParams(dp(44), dp(44)));
        return bar;
    }

    private void buildNav() {
        nav.removeAllViews();
        for (int i = 0; i < TABS.length; i++) {
            final int idx = i;
            boolean sel = i == tab;
            LinearLayout b = Ui.col(this);
            b.setGravity(Gravity.CENTER);
            b.setPadding(0, dp(4), 0, dp(4));
            TextView ic = Ui.text(this, TAB_ICONS[i], 18, Ui.TEXT, false);
            ic.setGravity(Gravity.CENTER);
            ic.setAlpha(sel ? 1f : 0.45f);
            TextView lb = Ui.text(this, TABS[i], 11, sel ? Ui.ACCENT : Ui.MUTED, sel);
            lb.setGravity(Gravity.CENTER);
            b.addView(ic);
            b.addView(lb);
            b.setOnClickListener(v -> {
                detail = null;
                lookupView = null;
                tab = idx;
                show();
            });
            nav.addView(b, Ui.weight(1));
        }
    }

    void show() {
        buildNav();
        content.removeAllViews();
        hideKeyboard();
        if (lookupView != null) {
            if (lookupView.getParent() != null) ((ViewGroup) lookupView.getParent()).removeView(lookupView);
            content.addView(lookupView);
            return;
        }
        if (app == null) {
            LinearLayout box = Ui.col(this);
            box.setGravity(Gravity.CENTER);
            box.setPadding(dp(32), dp(32), dp(32), dp(32));
            box.addView(center(Ui.text(this, refreshing ? "กำลังโหลดข้อมูลครั้งแรก…" : "ยังไม่มีข้อมูล", 17, Ui.TEXT, true)));
            box.addView(center(Ui.text(this, "ต้องต่ออินเทอร์เน็ต แล้วแตะ ⟳ ด้านบน", 13, Ui.MUTED, false)));
            content.addView(box);
            return;
        }
        if (detail != null) { content.addView(detailView(detail)); return; }
        switch (tab) {
            case 1: content.addView(gamesView()); break;
            case TAB_FOLLOW: content.addView(scroll(followView())); break;
            case 3: content.addView(scroll(genresView())); break;
            case 4: content.addView(scroll(newsView())); break;
            case TAB_SETTINGS: content.addView(scroll(settingsView())); break;
            default: content.addView(scroll(overviewView()));
        }
    }

    ScrollView scroll(View inner) {
        ScrollView s = new ScrollView(this);
        s.setFillViewport(true);
        s.addView(inner);
        return s;
    }

    LinearLayout page() {
        LinearLayout p = Ui.col(this);
        p.setPadding(dp(14), dp(4), dp(14), dp(24));
        return p;
    }

    TextView center(TextView t) {
        t.setGravity(Gravity.CENTER);
        return t;
    }

    // ------------------------------------------------------------------ overview

    private View overviewView() {
        LinearLayout p = page();
        JSONObject upd = Updater.available(this);
        if (upd != null) {
            LinearLayout b = Ui.card(this);
            b.setBackground(Ui.round(0xFF0E2A2E, 18, Ui.ACCENT, this));
            b.addView(Ui.text(this, "🆕 มีเวอร์ชันใหม่ " + upd.optString("name") + " · แตะเพื่ออัปเดต", 14.5f, Ui.ACCENT, true));
            String notes = Updater.notes(upd);
            if (!notes.isEmpty()) b.addView(Ui.text(this, notes, 12, Ui.MUTED, false), Ui.matchWrap(this, 4));
            b.setOnClickListener(v -> updateNow());
            p.addView(b, Ui.matchWrap(this, 6));
        }
        if (app.optBoolean("outage")) {
            TextView o = Ui.text(this, "⚠️ ช่วงนี้มีรายงานระบบ Roblox ล่ม/ผิดปกติใน DevForum — ตัวเลขผู้เล่นอาจแกว่ง", 13, Ui.WARN, false);
            o.setBackground(Ui.round(0x24F5A524, 14, 0, this));
            o.setPadding(dp(12), dp(10), dp(12), dp(10));
            p.addView(o, Ui.matchWrap(this, 4));
        }
        p.addView(marketCard(), Ui.matchWrap(this, 6));
        View money = moneyCard();
        if (money != null) p.addView(money, Ui.matchWrap(this, 10));

        TextView head = Ui.text(this, app.optString("headline"), 16, Ui.TEXT, true);
        head.setPadding(dp(4), dp(14), dp(4), 0);
        p.addView(head);

        JSONObject ai = app.optJSONObject("ai");
        if (ai != null) p.addView(aiCard(ai), Ui.matchWrap(this, 12));

        JSONArray ins = app.optJSONArray("insights");
        if (ins != null && ins.length() > 0) {
            p.addView(Ui.sectionTitle(this, "บทวิเคราะห์", "สถิติ"));
            LinearLayout c = Ui.card(this);
            for (int i = 0; i < ins.length(); i++) c.addView(bullet(ins.optString(i), Ui.TEXT), Ui.matchWrap(this, i == 0 ? 0 : 8));
            p.addView(c);
        }

        List<JSONObject> watch = new ArrayList<>();
        for (JSONObject g : games) if (Prefs.watching(this, g.optLong("id"))) watch.add(g);
        if (!watch.isEmpty()) {
            p.addView(Ui.sectionTitle(this, "★ Watchlist", watch.size() + " เกม"));
            LinearLayout c = Ui.card(this);
            for (JSONObject g : watch) c.addView(gameRow(g, 0));
            p.addView(c);
        }

        List<JSONObject> up = new ArrayList<>(games);
        Collections.sort(up, (a, b) -> Double.compare(b.optDouble("mom"), a.optDouble("mom")));
        p.addView(Ui.sectionTitle(this, "แมพกำลังขึ้น", "TOP 5"));
        LinearLayout cu = Ui.card(this);
        int n = 0;
        for (JSONObject g : up) {
            if (g.optDouble("n") < 1500) continue;
            cu.addView(gameRow(g, ++n));
            if (n == 5) break;
        }
        p.addView(cu);

        List<JSONObject> down = new ArrayList<>();
        for (JSONObject g : games) if (has(g, "pct24") && g.optDouble("n") >= 1500 && g.optDouble("mom") < -0.7) down.add(g);
        Collections.sort(down, (a, b) -> Double.compare(a.optDouble("mom"), b.optDouble("mom")));
        p.addView(Ui.sectionTitle(this, "แมพกำลังลง", "TOP 5"));
        LinearLayout cd = Ui.card(this);
        if (down.isEmpty()) {
            String note = app.optString("note");
            cd.addView(Ui.text(this, "⏳ " + (note.isEmpty() ? "ยังไม่มีเกมขาลงชัดเจน" : note.replace("⏳ ", "")), 13, Ui.MUTED, false));
        } else {
            for (int i = 0; i < Math.min(5, down.size()); i++) cd.addView(gameRow(down.get(i), i + 1));
        }
        p.addView(cd);

        LinearLayout actions = Ui.row(this);
        actions.addView(button("📋 คัดลอกสรุป", v -> copy("สรุปตลาด Roblox", brief())), Ui.weight(1));
        actions.addView(new View(this), new LinearLayout.LayoutParams(dp(8), 1));
        actions.addView(button("📤 แชร์สรุป", v -> share(brief())), Ui.weight(1));
        p.addView(actions, Ui.matchWrap(this, 16));
        return p;
    }

    private View marketCard() {
        JSONObject m = app.optJSONObject("market");
        LinearLayout c = Ui.card(this);
        if (m == null) return c;
        LinearLayout top = Ui.row(this);
        top.setGravity(Gravity.TOP);
        LinearLayout left = Ui.col(this);
        left.addView(Ui.text(this, "ผู้เล่นพร้อมกันในชาร์ต (" + m.optInt("count") + " เกม)", 12, Ui.MUTED, false));
        LinearLayout tv = Ui.row(this);
        tv.addView(Ui.text(this, m.optString("total"), 32, 0xFFFFFFFF, true));
        if (has(m, "pct")) {
            double pc = m.optDouble("pct");
            LinearLayout.LayoutParams lp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = dp(8);
            tv.addView(Ui.pill(this, Ui.pct(pc) + " 24ชม.", Ui.signColor(pc)), lp);
        }
        left.addView(tv);
        JSONObject fc = m.optJSONObject("fc");
        left.addView(Ui.text(this, fc != null
                ? "คาดอีก 24ชม. " + fc.optString("p") + " (" + Ui.pct(fc.optDouble("pct")) + ")\nโอกาสขึ้น " + fc.optInt("up")
                + "% · ช่วง 80%: " + Ui.num(fc.optDouble("lo")) + "–" + Ui.num(fc.optDouble("hi")) + " · แม่น" + fc.optString("conf")
                : "พยากรณ์ 24ชม. จะเริ่มเมื่อเก็บข้อมูลครบ 4 ชม.", 12, Ui.MUTED, false));
        top.addView(left, Ui.weight(1));

        FrameLayout gauge = new FrameLayout(this);
        float dens = Math.min(getResources().getDisplayMetrics().density, 2.5f);
        ImageView gi = new ImageView(this);
        gi.setImageBitmap(Charts.gauge(m.optInt("heat"), Math.round(96 * dens), Math.round(58 * dens), dens));
        gi.setScaleType(ImageView.ScaleType.FIT_XY);
        FrameLayout.LayoutParams gp = new FrameLayout.LayoutParams(dp(96), dp(58));
        gp.leftMargin = dp(7);
        gauge.addView(gi, gp);
        TextView hv = center(Ui.text(this, String.valueOf(m.optInt("heat")), 20, 0xFFFFFFFF, true));
        FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(dp(110), ViewGroup.LayoutParams.WRAP_CONTENT);
        hp.topMargin = dp(22);
        gauge.addView(hv, hp);
        TextView hl = center(Ui.text(this, "ดัชนีตลาด · " + m.optString("heat_label"), 10.5f, Ui.MUTED, false));
        FrameLayout.LayoutParams lp2 = new FrameLayout.LayoutParams(dp(110), ViewGroup.LayoutParams.WRAP_CONTENT);
        lp2.topMargin = dp(60);
        gauge.addView(hl, lp2);
        top.addView(gauge, new LinearLayout.LayoutParams(dp(110), dp(80)));
        c.addView(top);

        c.addView(chart(Store.ints(m.optJSONArray("s")), Store.fc(fc), 120), Ui.matchWrap(this, 10));
        c.addView(axis(m.optDouble("span_h", 0)));
        String extra = "";
        if (has(m, "breadth")) extra += "เกมในชาร์ตที่ขาขึ้น " + m.optInt("breadth") + "% · ";
        extra += "เกมอายุ < 30 วัน " + m.optInt("novelty") + "% ของ 60 เกมแรก · แตะเพื่อดูวิธีคำนวณ";
        c.addView(Ui.text(this, extra, 11.5f, Ui.DIM, false), Ui.matchWrap(this, 6));
        c.setOnClickListener(v -> explain());
        return c;
    }

    double thb() {
        JSONObject fx = app != null ? app.optJSONObject("fx") : null;
        return fx != null ? fx.optDouble("thb", 34) : 34;
    }

    private View moneyCard() {
        JSONObject m = app.optJSONObject("money");
        if (m == null) return null;
        double fx = thb();
        LinearLayout c = Ui.card(this);
        LinearLayout h = Ui.row(this);
        h.addView(Ui.text(this, "💰 เม็ดเงินผู้สร้างโดยประมาณ", 15, Ui.TEXT, true), Ui.weight(1));
        JSONObject fxo = app.optJSONObject("fx");
        h.addView(Ui.text(this, String.format(Locale.US, "1$ = ฿%.2f", fx) + (fxo != null && fxo.optBoolean("live") ? "" : " (ค่าประมาณ)"), 11, Ui.DIM, false));
        c.addView(h);
        double d = m.optDouble("usd_d");
        c.addView(Ui.text(this, "฿" + Ui.num(d * fx) + " / วัน", 26, 0xFFFFFFFF, true), Ui.matchWrap(this, 6));
        c.addView(Ui.text(this, "≈ $" + Ui.num(d) + "/วัน · ฿" + Ui.num(d * fx * 30) + "/เดือน · ฿" + Ui.num(d * fx * 365) + "/ปี\nรายได้รวมที่ผู้สร้างเกมในชาร์ตได้รับ (หลังหักส่วนแบ่ง Roblox)", 12, Ui.MUTED, false), Ui.matchWrap(this, 2));
        double d24 = m.optDouble("d24", 0);
        if (Math.abs(d24) >= 1) {
            c.addView(Ui.text(this, (d24 >= 0 ? "▲ " : "▼ ") + "เทียบเมื่อวาน " + (d24 >= 0 ? "+" : "−") + Ui.money(Math.abs(d24), fx) + "/วัน",
                    13, Ui.signColor(d24), true), Ui.matchWrap(this, 6));
        }
        JSONArray top = m.optJSONArray("top");
        if (top != null && top.length() > 0) {
            c.addView(Ui.text(this, "ทำเงินสูงสุด (ประมาณ)", 12, Ui.MUTED, false), Ui.matchWrap(this, 10));
            for (int i = 0; i < top.length(); i++) {
                JSONObject t = top.optJSONObject(i);
                LinearLayout r = Ui.row(this);
                r.setPadding(0, dp(5), 0, dp(5));
                r.addView(Ui.text(this, (i + 1) + ". " + t.optString("name"), 13.5f, Ui.TEXT, false), Ui.weight(1));
                r.addView(Ui.text(this, "฿" + Ui.num(t.optDouble("usd_d") * fx) + "/วัน", 13.5f, Ui.UP, true));
                final long id = t.optLong("id");
                r.setOnClickListener(v -> openTracked(id));
                c.addView(r);
            }
        }
        c.addView(Ui.text(this, "ประมาณจากผู้เล่นพร้อมกันเฉลี่ย × อัตรารายได้เฉลี่ยของแพลตฟอร์ม × สัญญาณการหารายได้ (Top Earning, Game Pass, ราคาเข้า, แนวเกม) · แตะเพื่อดูวิธีคิด",
                10.5f, Ui.DIM, false), Ui.matchWrap(this, 8));
        c.setOnClickListener(v -> explain());
        return c;
    }

    private void explain() {
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("ตัวเลขเหล่านี้คำนวณยังไง")
                .setMessage("• ผู้เล่นรวม: ผลรวมผู้เล่นพร้อมกันของเกมที่ติดชาร์ต Roblox (≥300 คน) ปรับตามเกมที่หายไป/เพิ่มเข้ามา\n\n"
                        + "• พยากรณ์: Damped Holt smoothing บน log(ผู้เล่น) จากข้อมูลรายชั่วโมงที่เราเก็บเอง แถบสีคือช่วง 80%\n\n"
                        + "• โอกาสขึ้น: ความน่าจะเป็นที่ค่าใน 24 ชม. จะสูงกว่าตอนนี้ตามโมเดล\n\n"
                        + "• โมเมนตัม: การเติบโต 6/24 ชม. เทียบทั้งชาร์ต + อันดับในหมวด Roblox + ความใหม่ + เรตติ้ง + ฐานผู้ติดตามของผู้สร้าง\n\n"
                        + "• ดัชนีตลาด 0–100: สัดส่วนเกมขาขึ้น + เกมใหม่ + เรตติ้งเฉลี่ย + ความถี่การอัปเดต\n\n"
                        + "• เม็ดเงิน: Roblox ไม่เปิดรายได้รายเกม จึงประมาณจากสถิติแพลตฟอร์ม (ผู้สร้างได้รวม ~1 พันล้าน$/ปี ≈ $0.30 ต่อผู้เล่นพร้อมกันเฉลี่ยต่อวัน) "
                        + "แล้วปรับตามอันดับ Top Earning, จำนวน/ราคา Game Pass, ราคาเข้าเกม และแนวเกม · แสดงเป็นช่วง ต่ำ–สูง (×0.5–×2)\n\n"
                        + "• มูลค่าแมพ: รายได้ต่อปี × ตัวคูณ 1–2.6 เท่า (ตามอายุเกม เรตติ้ง โมเมนตัม) แบบที่ใช้ซื้อขายสตูดิโอ/เกม · 1 Robux = $0.0038 (DevEx)\n\n"
                        + "เป็นการประมาณทางสถิติ ไม่ใช่คำแนะนำทางการเงิน")
                .setPositiveButton("เข้าใจแล้ว", null).show();
    }

    private View aiCard(JSONObject ai) {
        LinearLayout c = Ui.card(this);
        c.setBackground(Ui.round(0xFF111A26, 18, 0x5500E5FF, this));
        String model = ai.optString("model");
        int sl = model.indexOf('/');
        model = (sl >= 0 ? model.substring(sl + 1) : model).replace(":free", "");
        LinearLayout h = Ui.row(this);
        h.addView(Ui.text(this, "🤖 มุมมอง AI", 15, Ui.ACCENT, true), Ui.weight(1));
        h.addView(Ui.text(this, model, 11, Ui.DIM, false));
        c.addView(h);
        if (!ai.optString("summary").isEmpty()) c.addView(Ui.text(this, ai.optString("summary"), 14, Ui.TEXT, false), Ui.matchWrap(this, 8));
        if (!ai.optString("outlook").isEmpty()) c.addView(bullet("🔭 " + ai.optString("outlook"), Ui.TEXT), Ui.matchWrap(this, 8));
        JSONArray mv = ai.optJSONArray("movers");
        for (int i = 0; mv != null && i < mv.length(); i++) {
            JSONObject m = mv.optJSONObject(i);
            TextView t = bullet("🎯 " + m.optString("name") + ": " + m.optString("why"), Ui.TEXT);
            final String name = m.optString("name");
            t.setOnClickListener(v -> openByName(name));
            c.addView(t, Ui.matchWrap(this, 6));
        }
        JSONArray tr = ai.optJSONArray("trends");
        for (int i = 0; tr != null && i < tr.length(); i++) c.addView(bullet("💡 " + tr.optString(i), Ui.TEXT), Ui.matchWrap(this, 6));
        JSONArray w = ai.optJSONArray("watch");
        for (int i = 0; w != null && i < w.length(); i++) c.addView(bullet("👀 " + w.optString(i), Ui.TEXT), Ui.matchWrap(this, 6));
        double age = ai.optDouble("age_h", 0);
        c.addView(Ui.text(this, "AI สรุปจากข้อมูลในแอพ" + (age >= 1 ? " เมื่อ " + Math.round(age) + " ชม.ก่อน" : "")
                + " · อาจคลาดเคลื่อน ควรตรวจสอบก่อนตัดสินใจ", 11, Ui.DIM, false), Ui.matchWrap(this, 10));
        return c;
    }

    TextView bullet(String s, int color) {
        return Ui.text(this, s, 13.5f, color, false);
    }

    private String brief() {
        StringBuilder sb = new StringBuilder("📊 Roblox Intel · " + app.optString("updated_th") + "\n");
        JSONObject m = app.optJSONObject("market");
        if (m != null) {
            sb.append("ผู้เล่นในชาร์ต ").append(m.optString("total"));
            if (has(m, "pct")) sb.append(" (").append(Ui.pct(m.optDouble("pct"))).append(" 24ชม.)");
            sb.append(" · ดัชนีตลาด ").append(m.optInt("heat")).append(" ").append(m.optString("heat_label")).append("\n");
        }
        sb.append(app.optString("headline")).append("\n\n");
        JSONObject ai = app.optJSONObject("ai");
        if (ai != null) sb.append("🤖 ").append(ai.optString("summary")).append("\n🔭 ").append(ai.optString("outlook")).append("\n\n");
        JSONArray ins = app.optJSONArray("insights");
        for (int i = 0; ins != null && i < ins.length(); i++) sb.append("• ").append(ins.optString(i)).append("\n");
        sb.append("\nแมพมาแรง:\n");
        List<JSONObject> up = new ArrayList<>(games);
        Collections.sort(up, (a, b) -> Double.compare(b.optDouble("mom"), a.optDouble("mom")));
        int n = 0;
        for (JSONObject g : up) {
            if (g.optDouble("n") < 1500) continue;
            sb.append(++n).append(". ").append(g.optString("name")).append(" · ").append(Ui.num(g.optDouble("n"))).append(" คน · ")
                    .append(g.optString("genre")).append("\n");
            if (n == 5) break;
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ charts

    View chart(int[] s, long[] fc, int heightDp) {
        int w = getResources().getDisplayMetrics().widthPixels - dp(14 * 2 + 14 * 2);
        float dens = Math.min(getResources().getDisplayMetrics().density, 2.5f);
        float scale = dens / getResources().getDisplayMetrics().density;
        FrameLayout f = new FrameLayout(this);
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.FIT_XY);
        Bitmap b = Charts.spark(s, fc, Math.round(w * scale), Math.round(heightDp * dens), dens, 0.25f, true);
        iv.setImageBitmap(b);
        f.addView(iv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(heightDp)));
        if (s == null || s.length < 2) {
            TextView t = center(Ui.text(this, "กำลังสะสมข้อมูลกราฟ (เก็บทุกชั่วโมง)", 12, Ui.MUTED, false));
            f.addView(t, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(heightDp)));
        }
        return f;
    }

    View axis(double spanH) {
        LinearLayout a = Ui.row(this);
        a.addView(Ui.text(this, spanH >= 1 ? "−" + Math.round(spanH) + "ชม." : "", 10, Ui.DIM, false), Ui.weight(1.9f));
        a.addView(Ui.text(this, "ตอนนี้", 10, Ui.DIM, false), Ui.weight(1));
        TextView r = Ui.text(this, "+24ชม. (คาด)", 10, Ui.DIM, false);
        r.setGravity(Gravity.END);
        a.addView(r, Ui.weight(1));
        return a;
    }

    // ------------------------------------------------------------------ game rows

    View gameRow(JSONObject g, int rank) {
        LinearLayout r = Ui.row(this);
        r.setPadding(0, dp(8), 0, dp(8));
        if (rank > 0) {
            TextView rk = Ui.text(this, String.valueOf(rank), 12, Ui.DIM, true);
            r.addView(rk, new LinearLayout.LayoutParams(dp(24), ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        LinearLayout mid = Ui.col(this);
        boolean w = Prefs.watching(this, g.optLong("id"));
        TextView name = Ui.text(this, (w ? "★ " : "") + g.optString("name"), 14.5f, Ui.TEXT, true);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        mid.addView(name);
        String paid = g.optInt("price") > 0 ? " · 💰" + g.optInt("price") + " R$" : "";
        TextView sub = Ui.text(this, g.optString("genre") + " · 👍 " + g.optInt("rating") + "% · " + ageText(g) + paid, 11.5f, Ui.MUTED, false);
        sub.setSingleLine(true);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        mid.addView(sub);
        JSONObject fc = g.optJSONObject("fc");
        String third = fc != null ? "คาด " + Ui.num(fc.optDouble("pv")) + " (" + Ui.pct(fc.optDouble("pct")) + ") · " : "";
        if (rev(g) > 0) third += "💰 ~฿" + Ui.num(rev(g) * thb()) + "/วัน";
        if (!third.isEmpty()) {
            TextView f = Ui.text(this, third, 11.5f, 0xFFAEB6C8, false);
            f.setSingleLine(true);
            f.setEllipsize(android.text.TextUtils.TruncateAt.END);
            mid.addView(f);
        }
        r.addView(mid, Ui.weight(1));
        float dens = Math.min(getResources().getDisplayMetrics().density, 2.5f);
        ImageView sp = new ImageView(this);
        sp.setScaleType(ImageView.ScaleType.FIT_XY);
        sp.setImageBitmap(Charts.spark(Store.ints(g.optJSONArray("s")), Store.fc(fc), Math.round(60 * dens), Math.round(28 * dens), dens, 0.28f, false));
        LinearLayout.LayoutParams spl = new LinearLayout.LayoutParams(dp(60), dp(28));
        spl.leftMargin = dp(6);
        r.addView(sp, spl);
        LinearLayout right = Ui.col(this);
        right.setGravity(Gravity.END);
        right.addView(Ui.text(this, Ui.num(g.optDouble("n")), 14.5f, 0xFFFFFFFF, true));
        right.addView(changePill(g));
        r.addView(right, new LinearLayout.LayoutParams(dp(76), ViewGroup.LayoutParams.WRAP_CONTENT));
        r.setOnClickListener(v -> openDetail(g));
        r.setOnLongClickListener(v -> {
            toggleWatch(g);
            return true;
        });
        return r;
    }

    private TextView changePill(JSONObject g) {
        if (has(g, "pct24")) return Ui.pill(this, Ui.pct(g.optDouble("pct24")), Ui.signColor(g.optDouble("pct24")));
        if (has(g, "pct6")) return Ui.pill(this, Ui.pct(g.optDouble("pct6")) + " 6ช", Ui.signColor(g.optDouble("pct6")));
        int[] s = Store.ints(g.optJSONArray("s"));
        if (s != null && s.length >= 4 && s[0] > 0) {   // recorded series: show its change so pill and sparkline agree
            double c = (s[s.length - 1] - s[0]) * 100.0 / s[0];
            return Ui.pill(this, Ui.pct(c) + " กราฟ", Ui.signColor(c));
        }
        double m = g.optDouble("mom");
        return m >= 0.6 ? Ui.pill(this, "▲ มาแรง", Ui.UP) : (m <= -0.7 ? Ui.pill(this, "▼ อ่อนตัว", Ui.DOWN) : Ui.pill(this, "ทรงตัว", Ui.MUTED));
    }

    private String ageText(JSONObject g) {
        double d = g.optDouble("age_d");
        return d < 30 ? "ใหม่ " + Math.round(d) + " วัน" : "อายุ " + Ui.hours(d * 24);
    }

    private void toggleWatch(JSONObject g) {
        boolean on = Prefs.toggleWatch(this, g.optLong("id"));
        toast(on ? "★ เพิ่ม " + g.optString("name") + " ใน Watchlist (แจ้งเตือนเมื่อขยับแรง)" : "เอา " + g.optString("name") + " ออกจาก Watchlist");
        if (on) askNotificationPermission();
        show();
    }

    void openDetail(JSONObject g) {
        lookupView = null;
        detail = g;
        tab = 1;
        show();
    }

    /** Opens the chart entry if we track the game, else returns false. */
    boolean openTracked(long universeId) {
        for (JSONObject g : games) if (g.optLong("id") == universeId) { openDetail(g); return true; }
        return false;
    }

    private void openByName(String name) {
        for (JSONObject g : games) if (g.optString("name").equalsIgnoreCase(name)) { openDetail(g); return; }
    }

    // ------------------------------------------------------------------ games tab

    private View gamesView() {
        LinearLayout p = Ui.col(this);
        p.setPadding(dp(14), dp(2), dp(14), 0);
        LinearLayout sr = Ui.row(this);
        EditText search = new EditText(this);
        search.setHint("🔍 ค้นหาเกม / แนว / วางลิงก์เกม");
        search.setHintTextColor(Ui.DIM);
        search.setTextColor(Ui.TEXT);
        search.setTextSize(14);
        search.setSingleLine(true);
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        search.setBackground(Ui.round(Ui.CARD2, 14, Ui.STROKE, this));
        search.setPadding(dp(14), dp(10), dp(14), dp(10));
        search.setText(query);
        search.setSelection(query.length());
        sr.addView(search, Ui.weight(1));
        TextView all = button("🌐 ทุกแมพ", v -> Lookup.search(this, query));
        LinearLayout.LayoutParams al = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        al.leftMargin = dp(6);
        sr.addView(all, al);
        p.addView(sr, Ui.matchWrap(this, 4));
        search.setOnEditorActionListener((v, id, ev) -> {
            if (!query.isEmpty() && filtered().isEmpty()) Lookup.search(this, query);
            hideKeyboard();
            return true;
        });

        LinearLayout sorts = Ui.row(this);
        for (int i = 0; i < SORTS.length; i++) {
            final int idx = i;
            sorts.addView(Ui.chip(this, "↕ " + SORTS[i], sort == i, v -> { sort = idx; show(); }));
        }
        p.addView(Ui.chips(this, sorts), Ui.matchWrap(this, 10));

        LinearLayout fl = Ui.row(this);
        fl.addView(Ui.chip(this, "ทั้งหมด", filter == 0 && genre == null, v -> { filter = 0; genre = null; show(); }));
        fl.addView(Ui.chip(this, "★ Watchlist", filter == 1, v -> { filter = filter == 1 ? 0 : 1; show(); }));
        fl.addView(Ui.chip(this, "🆕 ใหม่ < 30 วัน", filter == 2, v -> { filter = filter == 2 ? 0 : 2; show(); }));
        fl.addView(Ui.chip(this, "🇹🇭 มาแรงในไทย", filter == 4, v -> { filter = filter == 4 ? 0 : 4; show(); }));
        fl.addView(Ui.chip(this, "💵 ทำเงินสูง", filter == 5, v -> { filter = filter == 5 ? 0 : 5; show(); }));
        fl.addView(Ui.chip(this, "💰 เสียเงินเข้า", filter == 3, v -> { filter = filter == 3 ? 0 : 3; show(); }));
        Map<String, Integer> counts = new HashMap<>();
        for (JSONObject g : games) counts.merge(g.optString("genre"), 1, Integer::sum);
        List<String> gs = new ArrayList<>(counts.keySet());
        Collections.sort(gs, (a, b) -> counts.get(b) - counts.get(a));
        for (String gname : gs) {
            fl.addView(Ui.chip(this, gname + " " + counts.get(gname), gname.equals(genre), v -> { genre = gname.equals(genre) ? null : gname; show(); }));
        }
        p.addView(Ui.chips(this, fl), Ui.matchWrap(this, 6));

        TextView count = Ui.text(this, "", 11.5f, Ui.DIM, false);
        p.addView(count, Ui.matchWrap(this, 8));

        ListView list = new ListView(this);
        list.setDivider(null);
        list.setVerticalScrollBarEnabled(false);
        List<JSONObject> shown = new ArrayList<>();
        GameAdapter ad = new GameAdapter(this, shown);
        list.setAdapter(ad);
        p.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        Runnable apply = () -> {
            shown.clear();
            shown.addAll(filtered());
            count.setText(shown.size() + " เกมในชาร์ต · แตะดูละเอียด · กดค้าง = ★ · ไม่เจอ? กด 🌐 ค้นทุกแมพ");
            ad.notifyDataSetChanged();
        };
        apply.run();
        search.addTextChangedListener(new QueryWatcher(this, apply));
        return p;
    }

    /** TextWatcher that hands the trimmed text to a callback (named class: d8 here rejects anonymous ones). */
    static final class TextSink implements TextWatcher {
        private final java.util.function.Consumer<String> sink;

        TextSink(java.util.function.Consumer<String> sink) { this.sink = sink; }

        @Override public void beforeTextChanged(CharSequence s, int x, int y, int z) {}
        @Override public void onTextChanged(CharSequence s, int x, int y, int z) {}
        @Override public void afterTextChanged(Editable e) { sink.accept(e.toString().trim()); }
    }

    static final class QueryWatcher implements TextWatcher {
        private final MainActivity a;
        private final Runnable apply;

        QueryWatcher(MainActivity a, Runnable apply) { this.a = a; this.apply = apply; }

        @Override public void beforeTextChanged(CharSequence s, int x, int y, int z) {}
        @Override public void onTextChanged(CharSequence s, int x, int y, int z) {}
        @Override public void afterTextChanged(Editable e) {
            a.query = e.toString().trim();
            apply.run();
        }
    }

    private List<JSONObject> filtered() {
        String q = query.toLowerCase(Locale.ROOT);
        List<JSONObject> out = new ArrayList<>();
        for (JSONObject g : games) {
            if (genre != null && !genre.equals(g.optString("genre"))) continue;
            if (filter == 1 && !Prefs.watching(this, g.optLong("id"))) continue;
            if (filter == 2 && g.optDouble("age_d") >= 30) continue;
            if (filter == 3 && g.optInt("price") <= 0) continue;
            if (filter == 4 && !inThai(g)) continue;
            if (filter == 5 && !has(g.optJSONObject("sorts"), "top-earning")) continue;
            if (!q.isEmpty()) {
                String hay = (g.optString("full") + " " + g.optString("name") + " " + g.optString("genre") + " " + g.optString("sub")
                        + " " + g.optString("creator") + " " + g.optLong("place")).toLowerCase(Locale.ROOT);
                if (!hay.contains(q)) continue;
            }
            out.add(g);
        }
        Comparator<JSONObject> cmp;
        switch (sort) {
            case 1: cmp = (a, b) -> Double.compare(b.optDouble("n"), a.optDouble("n")); break;
            case 2: cmp = (a, b) -> Double.compare(val(b, "pct24"), val(a, "pct24")); break;
            case 3: cmp = (a, b) -> Double.compare(val(b, "pct6"), val(a, "pct6")); break;
            case 4: cmp = (a, b) -> Double.compare(fcPct(b), fcPct(a)); break;
            case 5: cmp = (a, b) -> Double.compare(a.optDouble("age_d"), b.optDouble("age_d")); break;
            case 6: cmp = (a, b) -> b.optInt("rating") != a.optInt("rating") ? b.optInt("rating") - a.optInt("rating")
                    : Integer.compare(b.optInt("votes"), a.optInt("votes")); break;
            case 7: cmp = (a, b) -> Double.compare(a.optDouble("upd_h"), b.optDouble("upd_h")); break;
            case 8: cmp = (a, b) -> Double.compare(rev(b), rev(a)); break;
            default: cmp = (a, b) -> Double.compare(b.optDouble("mom"), a.optDouble("mom"));
        }
        Collections.sort(out, cmp);
        return out;
    }

    static double rev(JSONObject g) {
        JSONArray r = g.optJSONArray("rev");
        return r != null && r.length() > 1 ? r.optDouble(1) : 0;
    }

    private static boolean inThai(JSONObject g) {
        JSONObject s = g.optJSONObject("sorts");
        if (s == null) return false;
        for (java.util.Iterator<String> it = s.keys(); it.hasNext(); ) if (it.next().startsWith("th:")) return true;
        return false;
    }

    private static double val(JSONObject g, String k) {
        return has(g, k) ? g.optDouble(k) : -1e9;
    }

    private static double fcPct(JSONObject g) {
        JSONObject f = g.optJSONObject("fc");
        return f != null ? f.optDouble("pct") : -1e9;
    }

    static final class GameAdapter extends BaseAdapter {
        private final MainActivity a;
        private final List<JSONObject> items;

        GameAdapter(MainActivity a, List<JSONObject> items) { this.a = a; this.items = items; }

        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int i, View convert, ViewGroup parent) {
            return a.gameRow(items.get(i), i + 1);
        }
    }

    // ------------------------------------------------------------------ detail

    private View detailView(JSONObject g) {
        LinearLayout p = page();
        TextView back = Ui.text(this, "‹  กลับ", 14, Ui.ACCENT, true);
        back.setPadding(0, dp(6), dp(20), dp(6));
        back.setOnClickListener(v -> onBackPressed());
        p.addView(back);

        p.addView(Ui.text(this, g.optString("full", g.optString("name")), 22, 0xFFFFFFFF, true), Ui.matchWrap(this, 4));
        String sub = g.optString("genre") + (g.optString("sub").isEmpty() ? "" : " · " + g.optString("sub"));
        if (!g.optString("creator").isEmpty()) sub += "\nโดย " + g.optString("creator") + (g.optBoolean("verified") ? " ✔" : "")
                + (g.optLong("members") > 0 ? " · กลุ่ม " + Ui.num(g.optLong("members")) + " สมาชิก" : "");
        p.addView(Ui.text(this, sub, 13, Ui.MUTED, false));

        LinearLayout big = Ui.row(this);
        big.addView(Ui.text(this, Ui.num(g.optDouble("n")) + " คน", 30, 0xFFFFFFFF, true));
        LinearLayout.LayoutParams pl = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pl.leftMargin = dp(10);
        big.addView(changePill(g), pl);
        p.addView(big, Ui.matchWrap(this, 10));

        LinearLayout btns = Ui.row(this);
        long place = g.optLong("place");
        String url = "https://www.roblox.com/games/" + place;
        boolean w = Prefs.watching(this, g.optLong("id"));
        btns.addView(button(w ? "★ ติดตามอยู่" : "☆ ติดตาม", v -> toggleWatch(g)), Ui.weight(1));
        btns.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
        btns.addView(button("▶ เปิดเกม", v -> open(url)), Ui.weight(1));
        btns.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
        btns.addView(button("📤 แชร์", v -> share(g.optString("full") + "\n" + url)), Ui.weight(1));
        p.addView(btns, Ui.matchWrap(this, 12));
        p.addView(button("🔬 ข้อมูลเชิงลึกสดจาก Roblox (ผู้สร้าง, Game Pass, เซิร์ฟเวอร์, รายละเอียด)",
                v -> Lookup.deep(this, g.optLong("id"))), Ui.matchWrap(this, 8));

        LinearLayout cc = Ui.card(this);
        cc.addView(Ui.text(this, "ผู้เล่นพร้อมกัน · ย้อนหลัง + คาดการณ์", 12, Ui.MUTED, false));
        JSONObject fc = g.optJSONObject("fc");
        int[] s = Store.ints(g.optJSONArray("s"));
        cc.addView(chart(s, Store.fc(fc), 150), Ui.matchWrap(this, 8));
        cc.addView(axis(s != null && s.length > 1 ? 48 : 0));
        if (s != null && s.length > 1) {
            int lo = Integer.MAX_VALUE, hi = 0;
            for (int x : s) { lo = Math.min(lo, x); hi = Math.max(hi, x); }
            cc.addView(Ui.text(this, "ช่วงที่บันทึก: ต่ำสุด " + Ui.num(lo) + " · สูงสุด " + Ui.num(hi) + " · " + s.length + " จุด", 11.5f, Ui.DIM, false), Ui.matchWrap(this, 6));
        }
        p.addView(cc, Ui.matchWrap(this, 12));

        if (fc != null) {
            LinearLayout f = Ui.card(this);
            f.addView(Ui.text(this, "🔮 พยากรณ์ 24 ชม.", 15, Ui.TEXT, true));
            f.addView(Ui.text(this, "คาด ~" + Ui.num(fc.optDouble("pv")) + " คน (" + Ui.pct(fc.optDouble("pct")) + ")", 20, Ui.signColor(fc.optDouble("pct")), true), Ui.matchWrap(this, 6));
            f.addView(Ui.text(this, "ช่วง 80%: " + Ui.num(fc.optDouble("lo")) + " – " + Ui.num(fc.optDouble("hi")) + "\nโอกาสสูงกว่าตอนนี้ " + fc.optInt("up") + "% · ความแม่น" + fc.optString("conf"), 13, Ui.MUTED, false), Ui.matchWrap(this, 4));
            p.addView(f, Ui.matchWrap(this, 12));
        }

        View mc = gameMoney(g);
        if (mc != null) p.addView(mc, Ui.matchWrap(this, 12));

        LinearLayout grid = Ui.card(this);
        grid.addView(Ui.text(this, "ข้อมูลเกม", 15, Ui.TEXT, true));
        List<String[]> st = new ArrayList<>();
        st.add(new String[]{"เปลี่ยนแปลง 6 ชม.", has(g, "pct6") ? Ui.pct(g.optDouble("pct6")) : "รอข้อมูล"});
        st.add(new String[]{"เปลี่ยนแปลง 24 ชม.", has(g, "pct24") ? Ui.pct(g.optDouble("pct24")) : "รอข้อมูล"});
        st.add(new String[]{"เข้าชมทั้งหมด", Ui.num(g.optDouble("visits"))});
        st.add(new String[]{"Favorites", Ui.num(g.optDouble("fav"))});
        st.add(new String[]{"เรตติ้ง", g.optInt("rating") + "% (" + Ui.num(g.optDouble("votes")) + " โหวต)"});
        st.add(new String[]{"ราคาเข้าเกม", g.optInt("price") > 0 ? g.optInt("price") + " Robux" : "ฟรี"});
        st.add(new String[]{"อายุเกม", Ui.hours(g.optDouble("age_d") * 24)});
        st.add(new String[]{"อัปเดตล่าสุด", Ui.hours(g.optDouble("upd_h")) + "ก่อน"});
        if (g.optInt("max") > 0) st.add(new String[]{"ผู้เล่นต่อเซิร์ฟ", String.valueOf(g.optInt("max"))});
        st.add(new String[]{"คะแนนโมเมนตัม", String.format(Locale.US, "%+.2f", g.optDouble("mom"))});
        JSONObject sorts = g.optJSONObject("sorts");
        if (sorts != null && sorts.length() > 0) {
            StringBuilder sb = new StringBuilder();
            for (java.util.Iterator<String> it = sorts.keys(); it.hasNext(); ) {
                String k = it.next();
                sb.append(sb.length() == 0 ? "" : "\n").append(sortName(k)).append(" #").append(sorts.optInt(k));
            }
            st.add(new String[]{"อันดับในหมวดของ Roblox", sb.toString()});
        }
        for (int i = 0; i < st.size(); i += 2) {
            LinearLayout r = Ui.row(this);
            r.setGravity(Gravity.TOP);
            r.addView(stat(st.get(i)), Ui.weight(1));
            if (i + 1 < st.size()) r.addView(stat(st.get(i + 1)), Ui.weight(1));
            else r.addView(new View(this), Ui.weight(1));
            grid.addView(r, Ui.matchWrap(this, 10));
        }
        p.addView(grid, Ui.matchWrap(this, 12));

        LinearLayout an = Ui.card(this);
        an.addView(Ui.text(this, "🧠 วิเคราะห์เทียบกับเกมแนวเดียวกัน", 15, Ui.TEXT, true));
        for (String line : analysis(g)) an.addView(bullet("• " + line, Ui.TEXT), Ui.matchWrap(this, 8));
        JSONObject ai = app.optJSONObject("ai");
        JSONArray mv = ai != null ? ai.optJSONArray("movers") : null;
        for (int i = 0; mv != null && i < mv.length(); i++) {
            JSONObject m = mv.optJSONObject(i);
            if (m.optString("name").equalsIgnoreCase(g.optString("name"))) {
                an.addView(bullet("🤖 AI: " + m.optString("why"), Ui.ACCENT), Ui.matchWrap(this, 8));
            }
        }
        p.addView(an, Ui.matchWrap(this, 12));

        TextView copy = Ui.text(this, "คัดลอกลิงก์เกม", 13, Ui.ACCENT, false);
        copy.setPadding(0, dp(14), 0, 0);
        copy.setOnClickListener(v -> copy("ลิงก์เกม", url));
        p.addView(copy);
        return scroll(p);
    }

    private View gameMoney(JSONObject g) {
        JSONArray r = g.optJSONArray("rev");
        if (r == null) return null;
        double fx = thb();
        LinearLayout c = Ui.card(this);
        c.addView(Ui.text(this, "💰 รายได้และมูลค่าโดยประมาณ", 15, Ui.TEXT, true));
        c.addView(Ui.text(this, "฿" + Ui.num(r.optDouble(1) * fx) + " / วัน", 24, Ui.UP, true), Ui.matchWrap(this, 6));
        c.addView(Ui.text(this, "ช่วง ฿" + Ui.num(r.optDouble(0) * fx) + " – ฿" + Ui.num(r.optDouble(2) * fx) + " · $" + Ui.num(r.optDouble(1)) + "/วัน", 12.5f, Ui.MUTED, false));
        List<String[]> st = new ArrayList<>();
        st.add(new String[]{"ต่อเดือน", "฿" + Ui.num(r.optDouble(1) * fx * 30)});
        st.add(new String[]{"ต่อปี", "฿" + Ui.num(r.optDouble(1) * fx * 365)});
        st.add(new String[]{"Robux ที่ผู้สร้างได้/วัน", Ui.num(g.optDouble("rbx")) + " R$"});
        JSONArray v = g.optJSONArray("val");
        if (v != null) st.add(new String[]{"มูลค่าแมพ", "฿" + Ui.num(v.optDouble(1) * fx) + "\n(฿" + Ui.num(v.optDouble(0) * fx) + "–" + Ui.num(v.optDouble(2) * fx) + ")"});
        if (has(g, "dr")) {
            double dr = g.optDouble("dr");
            st.add(new String[]{"ผลกระทบ 24 ชม.", (dr >= 0 ? "+" : "−") + "฿" + Ui.num(Math.abs(dr) * fx) + "/วัน"});
        }
        JSONArray gp = g.optJSONArray("gp");
        if (gp != null) st.add(new String[]{"Game Pass", gp.optInt(0) == 0 ? "ไม่มี" : gp.optInt(0) + " ชิ้น · กลาง " + gp.optInt(1) + " R$\nแพงสุด " + gp.optInt(2) + " R$"});
        for (int i = 0; i < st.size(); i += 2) {
            LinearLayout row = Ui.row(this);
            row.setGravity(Gravity.TOP);
            row.addView(stat(st.get(i)), Ui.weight(1));
            if (i + 1 < st.size()) row.addView(stat(st.get(i + 1)), Ui.weight(1));
            else row.addView(new View(this), Ui.weight(1));
            c.addView(row, Ui.matchWrap(this, 10));
        }
        JSONArray why = g.optJSONArray("mwhy");
        StringBuilder sb = new StringBuilder(String.format(Locale.US, "ตัวคูณการหารายได้ ×%.2f เทียบค่าเฉลี่ย", g.optDouble("mon", 1)));
        for (int i = 0; why != null && i < why.length(); i++) sb.append(" · ").append(why.optString(i));
        c.addView(Ui.text(this, sb.toString(), 11.5f, Ui.DIM, false), Ui.matchWrap(this, 8));
        c.addView(Ui.text(this, "ประมาณการจากข้อมูลสาธารณะ ไม่ใช่รายได้จริงของผู้สร้าง", 10.5f, Ui.DIM, false), Ui.matchWrap(this, 2));
        c.setOnClickListener(x -> explain());
        return c;
    }

    View stat(String[] kv) {
        LinearLayout c = Ui.col(this);
        c.addView(Ui.text(this, kv[0], 11.5f, Ui.MUTED, false));
        c.addView(Ui.text(this, kv[1], 14.5f, Ui.TEXT, true));
        return c;
    }

    String sortName(String k) {
        JSONObject names = app != null ? app.optJSONObject("sort_names") : null;
        String th = k.startsWith("th:") ? " 🇹🇭" : "";
        String base = k.startsWith("th:") ? k.substring(3) : k;
        String local = sortNameTh(base);
        if (local != null) return local + th;
        return names != null && names.has(k) ? names.optString(k) : k;
    }

    static String sortNameTh(String k) {
        if (k.startsWith("trending-in-")) return "มาแรงในหมวด " + k.substring(12).replace("-and-", " & ").replace('-', ' ');
        switch (k) {
            case "top-trending": return "กำลังมาแรง";
            case "up-and-coming": return "ดาวรุ่ง";
            case "top-playing-now": return "เล่นมากสุดตอนนี้";
            case "fun-with-friends": return "เล่นกับเพื่อน";
            case "top-revisited": return "กลับมาเล่นซ้ำ";
            case "top-earning": return "ทำเงินสูงสุด";
            case "top-paid-access": return "เสียเงินเข้ายอดนิยม";
            case "top-rated": return "เรตติ้งสูงสุด";
            case "most-popular": return "ยอดนิยม";
            case "trending-music-experiences": return "เกมดนตรีมาแรง";
            case "learning-and-explore": return "เรียนรู้และสำรวจ";
            default: return null;
        }
    }

    /** Rule-based comparison against the same genre in today's chart. */
    private List<String> analysis(JSONObject g) {
        List<String> out = new ArrayList<>();
        String gen = g.optString("genre");
        List<JSONObject> peers = new ArrayList<>();
        for (JSONObject x : games) if (gen.equals(x.optString("genre"))) peers.add(x);
        Collections.sort(peers, (a, b) -> Double.compare(b.optDouble("n"), a.optDouble("n")));
        int rank = peers.indexOf(g) + 1;
        double total = 0, rating = 0, upd = 0;
        for (JSONObject x : peers) { total += x.optDouble("n"); rating += x.optDouble("rating"); upd += Math.min(x.optDouble("upd_h"), 24 * 60); }
        int n = Math.max(peers.size(), 1);
        out.add(String.format(Locale.US, "อันดับ %d จาก %d เกมแนว %s ในชาร์ต · ถือส่วนแบ่ง %.1f%% ของผู้เล่นแนวนี้",
                rank, peers.size(), gen, g.optDouble("n") / Math.max(total, 1) * 100));
        double dr = g.optDouble("rating") - rating / n;
        out.add(String.format(Locale.US, "เรตติ้ง%sค่าเฉลี่ยแนวเดียวกัน %.0f จุด%s", dr >= 0 ? "สูงกว่า" : "ต่ำกว่า", Math.abs(dr),
                dr >= 3 ? " — ผู้เล่นชอบ มีโอกาสรักษาฐานได้ดี" : (dr <= -5 ? " — เสี่ยงคนเลิกเล่นเร็ว" : "")));
        double u = g.optDouble("upd_h");
        double avgU = upd / n;
        out.add(u < 48 ? "อัปเดตภายใน 2 วันที่ผ่านมา (เฉลี่ยแนวนี้ " + Ui.hours(avgU) + ") — live-ops ดี ช่วยดึงคนกลับ"
                : "ไม่ได้อัปเดตมา " + Ui.hours(u) + " (เฉลี่ยแนวนี้ " + Ui.hours(avgU) + ")" + (u > 24 * 30 ? " — เสี่ยงคนเล่นลดลง" : ""));
        double age = g.optDouble("age_d");
        if (age < 30) out.add("เกมใหม่อายุ " + Math.round(age) + " วัน — ช่วงที่อัลกอริทึม Roblox มักดันการมองเห็น ถ้ารักษา retention ได้มีลุ้นติดชาร์ตยาว");
        double visits = g.optDouble("visits"), fav = g.optDouble("fav");
        if (visits > 0) {
            double favRate = fav / visits * 100;
            out.add(String.format(Locale.US, "Favorite ต่อการเข้าชม %.2f%%%s", favRate,
                    favRate >= 1 ? " — สูง แปลว่าคนอยากกลับมา" : (favRate < 0.2 ? " — ต่ำ ควรเพิ่มเหตุผลให้กลับมา (daily reward/อัปเดต)" : "")));
        }
        long members = g.optLong("members");
        if (members > 0) {
            out.add("ผู้สร้างมีฐานกลุ่ม " + Ui.num(members) + " สมาชิก" + (members >= 1_000_000 ? " — สตูดิโอใหญ่ มีฐานคนพร้อมดันเกมใหม่"
                    : (members < 10_000 ? " — ทีมเล็ก การติดชาร์ตมาจากตัวเกมเองล้วนๆ" : "")));
        }
        if (g.optInt("price") > 0) out.add("เป็นเกมเสียเงินเข้า " + g.optInt("price") + " Robux — ฐานผู้เล่นเล็กกว่าแต่รายได้ต่อหัวสูง");
        if (has(g, "pct24") && has(g, "pct6")) {
            double a = g.optDouble("pct6"), b = g.optDouble("pct24");
            if (a > 0 && b > 0) out.add("ขึ้นทั้งระยะ 6 และ 24 ชม. — โมเมนตัมต่อเนื่อง");
            else if (a < 0 && b > 0) out.add("ขึ้นในรอบวันแต่เริ่มอ่อนใน 6 ชม.ล่าสุด — อาจเลยช่วงพีคแล้ว");
            else if (a > 0 && b < 0) out.add("24 ชม.ยังลง แต่ 6 ชม.ล่าสุดเริ่มฟื้น — จับตาการกลับตัว");
            else out.add("ลงทั้งระยะสั้นและ 24 ชม. — ความสนใจยังไม่หยุดลด");
        }
        return out;
    }

    // ------------------------------------------------------------------ genres

    private View genresView() {
        LinearLayout p = page();
        p.addView(Ui.sectionTitle(this, "ส่วนแบ่งตามแนวเกม", "แตะเพื่อดูเกม"));
        JSONArray gs = app.optJSONArray("genres");
        double top = 1;
        for (int i = 0; gs != null && i < gs.length(); i++) top = Math.max(top, gs.optJSONObject(i).optDouble("share"));
        for (int i = 0; gs != null && i < gs.length(); i++) {
            JSONObject g = gs.optJSONObject(i);
            LinearLayout c = Ui.card(this);
            LinearLayout h = Ui.row(this);
            h.addView(Ui.text(this, g.optString("g"), 16, Ui.TEXT, true), Ui.weight(1));
            if (has(g, "d")) {
                double d = g.optDouble("d");
                h.addView(Ui.pill(this, (d >= 0 ? "▲ " : "▼ ") + String.format(Locale.US, "%.1f จุด", Math.abs(d)), Ui.signColor(d)));
            }
            h.addView(Ui.text(this, String.format(Locale.US, "  %.1f%%", g.optDouble("share")), 17, 0xFFFFFFFF, true));
            c.addView(h);
            LinearLayout bar = Ui.row(this);
            View fill = new View(this);
            fill.setBackground(Ui.round(Ui.ACCENT, 3, 0, this));
            View rest = new View(this);
            rest.setBackground(Ui.round(0x14FFFFFF, 3, 0, this));
            float f = (float) Math.max(0.02, g.optDouble("share") / top);
            bar.addView(fill, new LinearLayout.LayoutParams(0, dp(6), f));
            bar.addView(rest, new LinearLayout.LayoutParams(0, dp(6), Math.max(0.0001f, 1 - f)));
            c.addView(bar, Ui.matchWrap(this, 8));
            int n = g.optInt("n"), nw = g.optInt("new");
            c.addView(Ui.text(this, n + " เกมในชาร์ต · เกมใหม่ " + nw + " (" + Math.round(nw * 100.0 / Math.max(n, 1)) + "%) · เจ้าตลาดถือ "
                    + g.optInt("conc") + "%", 12, Ui.MUTED, false), Ui.matchWrap(this, 6));
            c.addView(Ui.text(this, String.format(Locale.US, "ความร้อนแรง %.2f · โอกาสสำหรับเกมใหม่ %.2f", g.optDouble("heat"), g.optDouble("opp")),
                    12, Ui.MUTED, false), Ui.matchWrap(this, 2));
            if (g.optDouble("rev", 0) > 0) {
                c.addView(Ui.text(this, "💰 ~฿" + Ui.num(g.optDouble("rev") * thb()) + "/วัน · " + String.format(Locale.US, "%.1f%%", g.optDouble("rsh"))
                        + " ของเม็ดเงินในชาร์ต", 12.5f, Ui.UP, false), Ui.matchWrap(this, 4));
            }
            JSONArray tops = g.optJSONArray("top");
            if (tops != null && tops.length() > 0) {
                StringBuilder sb = new StringBuilder("เกมนำ: ");
                for (int k = 0; k < tops.length(); k++) sb.append(k == 0 ? "" : " · ").append(tops.optString(k));
                c.addView(Ui.text(this, sb.toString(), 12.5f, Ui.TEXT, false), Ui.matchWrap(this, 6));
            }
            final String name = g.optString("g");
            c.setOnClickListener(v -> { genre = name; filter = 0; query = ""; tab = 1; show(); });
            p.addView(c, Ui.matchWrap(this, 10));
        }
        JSONArray words = app.optJSONArray("words");
        if (words != null && words.length() > 0) {
            p.addView(Ui.sectionTitle(this, "คำในชื่อเกมที่มาแรง", "แตะเพื่อค้นหา"));
            LinearLayout wr = Ui.row(this);
            for (int i = 0; i < words.length(); i++) {
                final String w = words.optJSONObject(i).optString("w");
                wr.addView(Ui.chip(this, w, false, v -> { query = w; genre = null; filter = 0; tab = 1; show(); }));
            }
            p.addView(Ui.chips(this, wr));
        }
        return p;
    }

    // ------------------------------------------------------------------ news

    private View newsView() {
        LinearLayout p = page();
        LinearLayout seg = Ui.row(this);
        JSONArray issues = app.optJSONArray("issues");
        JSONArray news = app.optJSONArray("news");
        seg.addView(Ui.chip(this, "📢 ข่าว dev " + (news != null ? news.length() : 0), newsMode == 0, v -> { newsMode = 0; show(); }));
        seg.addView(Ui.chip(this, "🐞 ปัญหา dev " + (issues != null ? issues.length() : 0), newsMode == 1, v -> { newsMode = 1; show(); }));
        p.addView(Ui.chips(this, seg), Ui.matchWrap(this, 6));

        if (newsMode == 1) {
            p.addView(Ui.text(this, "จัดกลุ่มกระทู้ Bug Reports / Help ล่าสุดตามหัวข้อ · แตะเปิดกระทู้ · กดค้างคัดลอกลิงก์", 12, Ui.DIM, false), Ui.matchWrap(this, 10));
            for (int i = 0; issues != null && i < issues.length(); i++) {
                JSONObject s = issues.optJSONObject(i);
                LinearLayout c = Ui.card(this);
                LinearLayout h = Ui.row(this);
                h.addView(Ui.text(this, s.optString("t"), 15, Ui.TEXT, true), Ui.weight(1));
                String sev = s.optString("sev");
                int col = sev.contains("🔴") ? Ui.DOWN : (sev.contains("🟠") ? Ui.WARN : Ui.MUTED);
                h.addView(Ui.pill(this, sev.replaceAll("^[^\\p{L}]+", "").trim(), col));
                c.addView(h);
                c.addView(Ui.text(this, s.optInt("n") + " กระทู้ · " + s.optInt("replies") + " ตอบกลับ · " + s.optInt("share") + "% ของปัญหาทั้งหมด", 12, Ui.MUTED, false), Ui.matchWrap(this, 4));
                c.addView(Ui.text(this, "ตัวอย่าง: " + s.optString("ex"), 13, Ui.TEXT, false), Ui.matchWrap(this, 6));
                linkify(c, s.optString("url"));
                p.addView(c, Ui.matchWrap(this, 10));
            }
            return p;
        }

        JSONObject themes = app.optJSONObject("themes");
        if (themes != null && themes.length() > 0) {
            LinearLayout tr = Ui.row(this);
            tr.addView(Ui.chip(this, "ทุกหัวข้อ", newsTheme == null, v -> { newsTheme = null; show(); }));
            for (java.util.Iterator<String> it = themes.keys(); it.hasNext(); ) {
                String t = it.next();
                tr.addView(Ui.chip(this, t + " " + themes.optInt(t), t.equals(newsTheme), v -> { newsTheme = t.equals(newsTheme) ? null : t; show(); }));
            }
            p.addView(Ui.chips(this, tr), Ui.matchWrap(this, 8));
        }
        JSONObject ai = app.optJSONObject("ai");
        JSONObject tldr = ai != null ? ai.optJSONObject("news") : null;
        int shown = 0;
        for (int i = 0; news != null && i < news.length(); i++) {
            JSONObject n = news.optJSONObject(i);
            if (newsTheme != null && !newsTheme.equals(n.optString("theme"))) continue;
            shown++;
            LinearLayout c = Ui.card(this);
            LinearLayout h = Ui.row(this);
            h.setGravity(Gravity.TOP);
            h.addView(Ui.text(this, (n.optString("heat").isEmpty() ? "" : "🔥 ") + n.optString("t"), 14.5f, Ui.TEXT, true), Ui.weight(1));
            h.addView(Ui.text(this, "  " + Ui.hours(n.optDouble("age_h")), 11.5f, Ui.DIM, false));
            c.addView(h);
            LinearLayout meta = Ui.row(this);
            meta.addView(Ui.pill(this, n.optString("theme"), Ui.ACCENT));
            if (n.optBoolean("action")) {
                LinearLayout.LayoutParams lp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.leftMargin = dp(6);
                meta.addView(Ui.pill(this, "⚠️ ต้องดำเนินการ", Ui.WARN), lp);
            }
            meta.addView(Ui.text(this, "   ❤ " + n.optInt("likes") + "  💬 " + n.optInt("posts"), 11.5f, Ui.MUTED, false));
            c.addView(meta, Ui.matchWrap(this, 6));
            c.addView(Ui.text(this, n.optString("why"), 12.5f, Ui.MUTED, false), Ui.matchWrap(this, 6));
            String sum = tldr != null ? tldr.optString(String.valueOf(i), "") : "";
            if (!sum.isEmpty()) c.addView(Ui.text(this, "🤖 " + sum, 13, Ui.ACCENT, false), Ui.matchWrap(this, 6));
            linkify(c, n.optString("url"));
            p.addView(c, Ui.matchWrap(this, 10));
        }
        if (shown == 0) p.addView(Ui.text(this, "ไม่มีข่าวในหัวข้อนี้", 13, Ui.MUTED, false), Ui.matchWrap(this, 12));
        return p;
    }

    private void linkify(View v, String url) {
        if (url == null || url.isEmpty()) return;
        v.setOnClickListener(x -> open(url));
        v.setOnLongClickListener(x -> {
            copy("ลิงก์", url);
            return true;
        });
    }

    // ------------------------------------------------------------------ follow tab

    /** Refreshes followed games / groups in the background, then redraws the follow tab and widget. */
    void refreshFollow() {
        if (followBusy) return;
        followBusy = true;
        followTried = System.currentTimeMillis();
        if (tab == TAB_FOLLOW && lookupView == null) updateSubtitle("กำลังอัปเดตรายการติดตาม…");
        new Thread(() -> {
            String err = null;
            try {
                Alerts.follow(getApplicationContext(), Follow.refresh(getApplicationContext()));
            } catch (Exception e) {
                err = e.getMessage();
            }
            FollowWidget.render(getApplicationContext());
            final String fe = err;
            runOnUiThread(() -> {
                followBusy = false;
                if (isFinishing()) return;
                updateSubtitle(null);
                if (fe != null && tab == TAB_FOLLOW) toast("อัปเดตรายการติดตามไม่ครบ: " + fe);
                if (tab == TAB_FOLLOW && lookupView == null && detail == null) show();
            });
        }).start();
    }

    private View followView() {
        LinearLayout p = page();
        int total = Follow.count(this);
        long age0 = Follow.ageMinutes(this);
        if (total > 0 && !followBusy && (age0 < 0 || age0 > 15) && System.currentTimeMillis() - followTried > 5 * 60_000L) refreshFollow();

        EditText q = new EditText(this);
        q.setHint("🔍 ชื่อกลุ่ม / ชื่อแมพ / ลิงก์กลุ่มหรือเกม");
        q.setHintTextColor(Ui.DIM);
        q.setTextColor(Ui.TEXT);
        q.setTextSize(14);
        q.setSingleLine(true);
        q.setBackground(Ui.round(Ui.CARD2, 14, Ui.STROKE, this));
        q.setPadding(dp(14), dp(10), dp(14), dp(10));
        q.setText(followQuery);
        q.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        q.addTextChangedListener(new TextSink(s -> followQuery = s));
        q.setOnEditorActionListener((v, id, ev) -> { Groups.search(this, followQuery); return true; });
        p.addView(q, Ui.matchWrap(this, 4));
        LinearLayout sb = Ui.row(this);
        sb.addView(button("👥 หากลุ่ม", v -> Groups.search(this, followQuery)), Ui.weight(1));
        sb.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
        sb.addView(button("🎮 หาแมพ", v -> Lookup.search(this, followQuery)), Ui.weight(1));
        p.addView(sb, Ui.matchWrap(this, 8));

        LinearLayout chips = Ui.row(this);
        for (int i = 0; i < FOLLOW_CHIPS.length; i++) {
            final int idx = i;
            chips.addView(Ui.chip(this, FOLLOW_CHIPS[i], followMode == i, v -> { followMode = idx; show(); }));
        }
        p.addView(Ui.chips(this, chips), Ui.matchWrap(this, 12));

        long age = Follow.ageMinutes(this);
        LinearLayout st = Ui.row(this);
        st.addView(Ui.text(this, total + " รายการที่ติดตาม · " + (followBusy ? "กำลังอัปเดต…" : (age < 0 ? "ยังไม่เคยอัปเดต" : "อัปเดต " + Ui.hours(age / 60.0) + "ก่อน"))
                + "\nแตะ = ดูละเอียด · กดค้าง = ปักหมุด/เลิกติดตาม", 11.5f, Ui.DIM, false), Ui.weight(1));
        TextView rf = Ui.text(this, "⟳ อัปเดต", 13, Ui.ACCENT, true);
        rf.setPadding(dp(10), dp(6), 0, dp(6));
        rf.setOnClickListener(v -> refreshFollow());
        st.addView(rf);
        p.addView(st, Ui.matchWrap(this, 8));

        int mode = FOLLOW_MODES[followMode];
        List<Store.Row> rows = Follow.rows(this, mode, 0);
        if (rows.isEmpty() || (total == 0 && mode != Follow.M_TRENDS)) {
            LinearLayout e = Ui.card(this);
            e.addView(Ui.text(this, total == 0 ? "ยังไม่ได้ติดตามอะไร" : (followBusy ? "กำลังดึงข้อมูลครั้งแรก…" : "ยังไม่มีข้อมูลในมุมมองนี้"), 16, Ui.TEXT, true));
            e.addView(Ui.text(this, "• หากลุ่ม: พิมพ์ชื่อกลุ่มหรือวางลิงก์ roblox.com/communities/… แล้วกด 👥 หากลุ่ม → ★\n"
                    + "• หาแมพ: พิมพ์ชื่อแมพแล้วกด 🎮 หาแมพ → เปิดแมพ → ☆ ติดตาม (หรือกดค้างที่เกมในแท็บเกม)\n"
                    + "• กลุ่มของพี่: ใส่ชื่อผู้ใช้ Roblox ด้านล่าง แล้วกด 🏠 ที่กลุ่มของตัวเอง\n"
                    + "• วิดเจ็ต: กดค้างหน้าโฮม › วิดเจ็ต › Roblox Intel › ติดตาม แล้วเลือกมุมมอง", 12.5f, Ui.MUTED, false), Ui.matchWrap(this, 8));
            p.addView(e, Ui.matchWrap(this, 4));
        } else {
            LinearLayout list = Ui.card(this);
            boolean firstRow = true;
            for (Store.Row r : rows) {
                if (r.section()) {
                    TextView s = Ui.text(this, r.title + (r.right.isEmpty() ? "" : "   ·   " + r.right), 14, Ui.TEXT, true);
                    s.setPadding(0, firstRow ? 0 : dp(16), 0, dp(4));
                    list.addView(s);
                } else {
                    list.addView(rowView(r));
                }
                firstRow = false;
            }
            p.addView(list, Ui.matchWrap(this, 4));
        }

        p.addView(Ui.sectionTitle(this, "🏠 กลุ่มของฉัน (จากชื่อผู้ใช้ Roblox)", null));
        LinearLayout me = Ui.card(this);
        me.addView(Ui.text(this, "ใส่ชื่อผู้ใช้ Roblox ของพี่ เพื่อดึงกลุ่มทั้งหมดที่อยู่ แล้วกด 🏠 ที่กลุ่มที่เป็นของเรา · ใช้แค่ข้อมูลสาธารณะ ไม่ต้องล็อกอิน",
                12, Ui.MUTED, false));
        LinearLayout ur = Ui.row(this);
        EditText user = new EditText(this);
        user.setHint("ชื่อผู้ใช้ Roblox");
        user.setHintTextColor(Ui.DIM);
        user.setTextColor(Ui.TEXT);
        user.setTextSize(14);
        user.setSingleLine(true);
        user.setText(Prefs.str(this, Follow.USER));
        user.setBackground(Ui.round(Ui.CARD2, 14, Ui.STROKE, this));
        user.setPadding(dp(12), dp(9), dp(12), dp(9));
        ur.addView(user, Ui.weight(1));
        LinearLayout.LayoutParams bl = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bl.leftMargin = dp(6);
        ur.addView(button("ดึงกลุ่ม", v -> Groups.mine(this, user.getText().toString())), bl);
        me.addView(ur, Ui.matchWrap(this, 8));
        p.addView(me);
        return p;
    }

    /** Native version of a widget row (same data as the follow widget). */
    private View rowView(Store.Row r) {
        LinearLayout row = Ui.row(this);
        row.setPadding(0, dp(8), 0, dp(8));
        if (r.type == Store.ITEM) {
            row.setGravity(Gravity.TOP);
            LinearLayout mid = Ui.col(this);
            mid.addView(Ui.text(this, r.title, 13.5f, Ui.TEXT, false));
            if (!r.sub.isEmpty()) mid.addView(Ui.text(this, r.sub, 11.5f, Ui.MUTED, false));
            row.addView(mid, Ui.weight(1));
            if (!r.pill.isEmpty()) row.addView(Ui.pill(this, r.pill, Ui.MUTED));
        } else {
            if (!r.rank.isEmpty()) row.addView(Ui.text(this, r.rank, 12, Ui.DIM, true), new LinearLayout.LayoutParams(dp(24), ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout mid = Ui.col(this);
            TextView n = Ui.text(this, r.title, 14.5f, Ui.TEXT, true);
            n.setSingleLine(true);
            n.setEllipsize(android.text.TextUtils.TruncateAt.END);
            mid.addView(n);
            for (String s : new String[]{r.sub, r.sub2}) {
                if (s.isEmpty()) continue;
                TextView x = Ui.text(this, s, 11.5f, s == r.sub ? Ui.MUTED : 0xFFAEB6C8, false);
                x.setSingleLine(true);
                x.setEllipsize(android.text.TextUtils.TruncateAt.END);
                mid.addView(x);
            }
            row.addView(mid, Ui.weight(1));
            if (r.series != null && r.series.length >= 2) {
                float dens = Math.min(getResources().getDisplayMetrics().density, 2.5f);
                ImageView sp = new ImageView(this);
                sp.setScaleType(ImageView.ScaleType.FIT_XY);
                sp.setImageBitmap(Charts.spark(r.series, r.forecast, Math.round(56 * dens), Math.round(26 * dens), dens, r.forecast != null ? 0.28f : 0f, false));
                LinearLayout.LayoutParams spl = new LinearLayout.LayoutParams(dp(56), dp(26));
                spl.leftMargin = dp(6);
                row.addView(sp, spl);
            }
            LinearLayout right = Ui.col(this);
            right.setGravity(Gravity.END);
            right.addView(Ui.text(this, r.right, 14.5f, 0xFFFFFFFF, true));
            int col = r.pillStyle == Store.P_UP ? Ui.UP : (r.pillStyle == Store.P_DOWN ? Ui.DOWN : (r.pillStyle == Store.P_WARN ? Ui.WARN : Ui.MUTED));
            if (!r.pill.isEmpty()) right.addView(Ui.pill(this, r.pill, col));
            row.addView(right, new LinearLayout.LayoutParams(dp(72), ViewGroup.LayoutParams.WRAP_CONTENT));
            if (r.url != null) row.setOnLongClickListener(v -> { followMenu(r); return true; });
        }
        if (r.url != null) row.setOnClickListener(v -> openLink(r.url));
        return row;
    }

    private void followMenu(Store.Row r) {
        boolean group = r.url.startsWith("intel://group/");
        long id;
        try {
            id = Long.parseLong(r.url.substring(r.url.lastIndexOf('/') + 1));
        } catch (NumberFormatException e) {
            return;
        }
        String pinKey = (group ? "G" : "g") + id;
        boolean followed = group ? Follow.followsGroup(this, id) : Prefs.watching(this, id);
        List<String> items = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        items.add(Follow.pinned(this, pinKey) ? "📌 เลิกปักหมุด" : "📌 ปักหมุดไว้บนสุด");
        acts.add(() -> {
            boolean on = Follow.togglePin(this, pinKey);
            if (on && !followed) { if (group) Follow.toggleGroup(this, id); else Prefs.toggleWatch(this, id); }
        });
        if (group) {
            items.add(Follow.isMine(this, id) ? "⌂ ไม่ใช่กลุ่มของฉัน" : "🏠 ทำเป็นกลุ่มของฉัน");
            acts.add(() -> Follow.toggleMine(this, id));
        }
        items.add(followed ? "✕ เลิกติดตาม" : "★ ติดตาม");
        acts.add(() -> { if (group) Follow.toggleGroup(this, id); else Prefs.toggleWatch(this, id); });
        items.add(group ? "👥 เปิดหน้ากลุ่ม" : "🎮 เปิดหน้าแมพ");
        acts.add(() -> openLink(r.url));
        new android.app.AlertDialog.Builder(this)
                .setTitle(r.title)
                .setItems(items.toArray(new String[0]), (d, which) -> {
                    acts.get(which).run();
                    if (which < items.size() - 1) { FollowWidget.render(getApplicationContext()); refreshFollow(); show(); }
                })
                .show();
    }

    // ------------------------------------------------------------------ app update

    void updateNow() {
        if (!Updater.canInstall(this)) {
            toast("อนุญาตให้ Roblox Intel ติดตั้งอัปเดตก่อน แล้วกดอัปเดตอีกครั้ง");
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                toast("เปิดหน้าตั้งค่าไม่ได้");
            }
            return;
        }
        toast("กำลังดาวน์โหลดอัปเดต…");
        new Thread(() -> {
            String msg;
            try {
                msg = Updater.updateNow(getApplicationContext(), true);
            } catch (Exception e) {
                msg = "อัปเดตไม่สำเร็จ: " + e.getMessage();
            }
            final String m = msg;
            runOnUiThread(() -> { toast(m); if (!isFinishing() && tab == TAB_SETTINGS && lookupView == null) show(); });
        }).start();
    }

    private View updateCard() {
        LinearLayout u = Ui.card(this);
        JSONObject latest = Updater.cached(this);
        JSONObject avail = Updater.available(this);
        u.addView(Ui.text(this, "เวอร์ชันนี้ " + version() + (latest != null ? " · ล่าสุด " + latest.optString("name") + " (" + latest.optString("date") + ")" : ""),
                14, Ui.TEXT, true));
        long checked = Updater.checkedAt(this);
        u.addView(Ui.text(this, avail != null ? "🆕 มีเวอร์ชันใหม่พร้อมติดตั้ง" : (checked > 0 ? "✓ ใช้เวอร์ชันล่าสุดอยู่ · ตรวจล่าสุด " + Follow.fmtTime(checked) : "ยังไม่เคยตรวจสอบ"),
                12.5f, avail != null ? Ui.ACCENT : Ui.MUTED, avail != null), Ui.matchWrap(this, 4));
        if (avail != null) {
            String notes = Updater.notes(avail);
            if (!notes.isEmpty()) u.addView(Ui.text(this, notes, 12, Ui.MUTED, false), Ui.matchWrap(this, 6));
        }
        String err = Prefs.str(this, Updater.ERR);
        if (!err.isEmpty()) u.addView(Ui.text(this, Updater.BLOCKED.equals(err) ? "⚠ " + err : "⚠ ครั้งล่าสุด: " + err, 12, Ui.WARN, false), Ui.matchWrap(this, 6));
        LinearLayout b = Ui.row(this);
        b.addView(button(avail != null ? "⬇ อัปเดตเป็น " + avail.optString("name") : "ตรวจสอบอัปเดต", v -> {
            if (Updater.available(this) != null) { updateNow(); return; }
            toast("กำลังตรวจสอบ…");
            new Thread(() -> {
                String m;
                try {
                    JSONObject x = Updater.check(getApplicationContext());
                    m = x.optLong("code") > Updater.installed(this) ? "มีเวอร์ชันใหม่ " + x.optString("name") : "ใช้เวอร์ชันล่าสุดอยู่แล้ว";
                } catch (Exception e) {
                    m = "ตรวจสอบไม่สำเร็จ: " + e.getMessage();
                }
                final String fm = m;
                runOnUiThread(() -> { toast(fm); if (!isFinishing() && tab == TAB_SETTINGS && lookupView == null) show(); });
            }).start();
        }), Ui.weight(1));
        u.addView(b, Ui.matchWrap(this, 10));
        u.addView(toggle("ติดตั้งเวอร์ชันใหม่อัตโนมัติ", Updater.AUTO, false), Ui.matchWrap(this, 10));
        boolean can = Updater.canInstall(this);
        u.addView(Ui.text(this, can
                ? "แอปเช็กทุก 6 ชม. ตอนดึงข้อมูลเบื้องหลัง · ไฟล์ตรวจ SHA-256 และลายเซ็นเดียวกับแอปนี้เท่านั้น · Android จะถามยืนยันครั้งแรก ครั้งต่อไปติดตั้งเองได้"
                : "⚠ ยังไม่ได้อนุญาตให้แอปนี้ติดตั้งอัปเดต · กดปุ่มอัปเดตแล้วเปิดสวิตช์ \"อนุญาตจากแหล่งที่มานี้\"", 11.5f, can ? Ui.DIM : Ui.WARN, false), Ui.matchWrap(this, 8));
        return u;
    }

    // ------------------------------------------------------------------ settings
    private View settingsView() {
        LinearLayout p = page();
        p.addView(Ui.sectionTitle(this, "🆕 อัปเดตแอป", null));
        p.addView(updateCard());
        p.addView(Ui.sectionTitle(this, "🔔 การแจ้งเตือน", null));
        LinearLayout n = Ui.card(this);
        n.addView(toggle("เกมใน Watchlist ขึ้น/ลงแรง", Prefs.ALERTS, true));
        LinearLayout th = Ui.row(this);
        th.addView(Ui.text(this, "แจ้งเมื่อขยับ ≥ ", 13, Ui.MUTED, false));
        for (int v : new int[]{10, 20, 30, 50}) {
            th.addView(Ui.chip(this, v + "%", Prefs.threshold(this) == v, x -> { Prefs.threshold(this, v); show(); }));
        }
        n.addView(Ui.chips(this, th), Ui.matchWrap(this, 8));
        n.addView(toggle("ปัญหา dev ระดับรุนแรง 🔴", Prefs.ALERT_ISSUES, true), Ui.matchWrap(this, 10));
        n.addView(toggle("มุมมอง AI ใหม่", Prefs.ALERT_AI, true), Ui.matchWrap(this, 6));
        n.addView(toggle("ความเคลื่อนไหวของสิ่งที่ติดตาม (แมพใหม่ คนเล่นขึ้น/ลง สมาชิก)", Alerts.ALERTS_FOLLOW, true), Ui.matchWrap(this, 6));
        n.addView(toggle("แจ้งทุกครั้งที่แมพที่ติดตามอัปเดตเกม", Alerts.ALERTS_FOLLOW_UPD, true), Ui.matchWrap(this, 6));
        n.addView(button("ทดสอบแจ้งเตือน", v -> {
            askNotificationPermission();
            Alerts.post(this, 999, "✅ Roblox Intel", "การแจ้งเตือนใช้งานได้", null);
        }), Ui.matchWrap(this, 10));
        p.addView(n);

        p.addView(Ui.sectionTitle(this, "🔄 อัปเดตข้อมูล", null));
        LinearLayout u = Ui.card(this);
        LinearLayout ih = Ui.row(this);
        ih.addView(Ui.text(this, "ดึงข้อมูลเบื้องหลังทุก ", 13, Ui.MUTED, false));
        for (int h : new int[]{1, 2, 3, 6}) {
            ih.addView(Ui.chip(this, h + " ชม.", Prefs.refreshHours(this) == h, x -> {
                Prefs.refreshHours(this, h);
                IntelWidget.schedule(this);
                show();
            }));
        }
        u.addView(Ui.chips(this, ih));
        long age = AppStore.cacheAgeMinutes(this);
        u.addView(Ui.text(this, "ข้อมูลวิเคราะห์ " + (app != null ? app.optString("updated_th") : "-") + " · ดาวน์โหลดล่าสุด "
                + (age < 0 ? "-" : Ui.hours(age / 60.0) + "ก่อน") + "\nฝั่งคลาวด์วิเคราะห์ใหม่ทุกชั่วโมง (GitHub Actions)", 12, Ui.DIM, false), Ui.matchWrap(this, 8));
        LinearLayout ub = Ui.row(this);
        ub.addView(button("รีเฟรชตอนนี้", v -> refresh(true)), Ui.weight(1));
        ub.addView(new View(this), new LinearLayout.LayoutParams(dp(8), 1));
        ub.addView(button("ล้างแคช", v -> {
            AppStore.clear(this);
            app = null;
            games.clear();
            refresh(true);
            show();
        }), Ui.weight(1));
        u.addView(ub, Ui.matchWrap(this, 10));
        p.addView(u);

        p.addView(Ui.sectionTitle(this, "🧩 หมวดที่แสดงในวิดเจ็ต", null));
        LinearLayout wd = Ui.card(this);
        String[][] ws = {{Prefs.W_AI, "มุมมอง AI"}, {Prefs.W_FALLING, "แมพกำลังลง"}, {Prefs.W_INSIGHTS, "บทวิเคราะห์"},
                {Prefs.W_GENRES, "ส่วนแบ่งแนวเกม"}, {Prefs.W_NEWS, "ข่าวนักพัฒนา"}, {Prefs.W_ISSUES, "ปัญหาที่ dev เจอ"}};
        for (int i = 0; i < ws.length; i++) wd.addView(toggle(ws[i][1], ws[i][0], false), Ui.matchWrap(this, i == 0 ? 0 : 6));
        p.addView(wd);

        List<JSONObject> watch = new ArrayList<>();
        for (JSONObject g : games) if (Prefs.watching(this, g.optLong("id"))) watch.add(g);
        p.addView(Ui.sectionTitle(this, "★ Watchlist", watch.size() + " เกม"));
        LinearLayout wl = Ui.card(this);
        if (watch.isEmpty()) wl.addView(Ui.text(this, "ยังว่าง · ไปที่แท็บเกมแล้วกดค้างที่เกมเพื่อเพิ่ม", 13, Ui.MUTED, false));
        for (JSONObject g : watch) {
            LinearLayout r = Ui.row(this);
            r.setPadding(0, dp(6), 0, dp(6));
            TextView t = Ui.text(this, g.optString("name") + " · " + Ui.num(g.optDouble("n")), 14, Ui.TEXT, false);
            t.setOnClickListener(v -> openDetail(g));
            r.addView(t, Ui.weight(1));
            TextView x = Ui.text(this, "เอาออก", 13, Ui.DOWN, false);
            x.setPadding(dp(10), dp(4), 0, dp(4));
            x.setOnClickListener(v -> { Prefs.toggleWatch(this, g.optLong("id")); show(); });
            r.addView(x);
            wl.addView(r);
        }
        p.addView(wl);

        JSONArray lb = app != null ? app.optJSONArray("ai_models") : null;
        p.addView(Ui.sectionTitle(this, "🤖 โมเดล AI ฟรี (ทดสอบอัตโนมัติ)", lb != null ? lb.length() + " โมเดล" : null));
        LinearLayout ml = Ui.card(this);
        if (lb == null || lb.length() == 0) {
            ml.addView(Ui.text(this, "ยังไม่มีผลทดสอบ · ระบบบนคลาวด์จะดึงรายชื่อโมเดลฟรีล่าสุดจาก OpenRouter ทดสอบ และเลือกตัวที่ดีที่สุดให้เอง", 12.5f, Ui.MUTED, false));
        } else {
            ml.addView(Ui.text(this, "อัปเดตรายชื่อจาก OpenRouter ทุกรอบ · ทดสอบซ้ำทุกวัน · ใช้ตัวคะแนนสูงสุดก่อน ถ้าล้มจะสลับตัวถัดไปอัตโนมัติ", 11.5f, Ui.DIM, false));
        }
        for (int i = 0; lb != null && i < lb.length(); i++) {
            JSONObject m = lb.optJSONObject(i);
            LinearLayout r = Ui.row(this);
            r.setGravity(Gravity.TOP);
            r.setPadding(0, dp(6), 0, dp(6));
            String id = m.optString("id").replace(":free", "");
            String status = m.optString("status");
            int col = "ใช้งานอยู่".equals(status) ? Ui.ACCENT : ("ใช้ได้".equals(status) ? Ui.UP : ("รอทดสอบ".equals(status) ? Ui.MUTED : Ui.DOWN));
            LinearLayout cc = Ui.col(this);
            cc.addView(Ui.text(this, (i + 1) + ". " + id, 13, Ui.TEXT, true));
            String detailText = m.optInt("tries") > 0
                    ? String.format(Locale.US, "คะแนน %.0f · สำเร็จ %d/%d · คุณภาพ %.0f%% · %.1f วิ", m.optDouble("score"),
                    m.optInt("ok"), m.optInt("tries"), m.optDouble("quality") * 100, m.optDouble("latency"))
                    : "รอคิวทดสอบ";
            if (!m.optString("err").isEmpty()) detailText += "\n" + m.optString("err");
            cc.addView(Ui.text(this, detailText, 11.5f, Ui.MUTED, false));
            r.addView(cc, Ui.weight(1));
            r.addView(Ui.pill(this, status, col));
            ml.addView(r);
        }
        p.addView(ml);

        p.addView(Ui.sectionTitle(this, "ℹ️ เกี่ยวกับ", null));
        LinearLayout ab = Ui.card(this);
        ab.addView(Ui.text(this, "Roblox Intel " + version() + "\nข้อมูล: Roblox Explore/Games/Groups API และ Roblox DevForum (สาธารณะ)\n"
                + "วิเคราะห์ด้วยสถิติ + กฎ (ฟรี) และ AI ฟรีผ่าน OpenRouter เป็นตัวเสริม\nตัวเลขพยากรณ์เป็นการประมาณ ไม่ใช่คำแนะนำทางการเงิน", 12.5f, Ui.MUTED, false));
        LinearLayout lk = Ui.row(this);
        lk.addView(button("GitHub", v -> open("https://github.com/needsleepzgroups/roblox-intel")), Ui.weight(1));
        lk.addView(new View(this), new LinearLayout.LayoutParams(dp(8), 1));
        lk.addView(button("DevForum", v -> open("https://devforum.roblox.com/c/updates/announcements/36")), Ui.weight(1));
        ab.addView(lk, Ui.matchWrap(this, 10));
        ab.addView(button("วิธีคำนวณตัวเลข", v -> explain()), Ui.matchWrap(this, 8));
        p.addView(ab);
        return p;
    }

    private View toggle(String label, String key, boolean alert) {
        LinearLayout r = Ui.row(this);
        r.addView(Ui.text(this, label, 14, Ui.TEXT, false), Ui.weight(1));
        Switch s = new Switch(this);
        s.setChecked(Prefs.on(this, key));
        s.setOnCheckedChangeListener((b, on) -> {
            Prefs.set(this, key, on);
            if (on && alert) askNotificationPermission();
            if (!alert) IntelWidget.render(getApplicationContext(), false);
        });
        r.addView(s);
        return r;
    }

    // ------------------------------------------------------------------ helpers

    TextView button(String label, View.OnClickListener click) {
        TextView b = Ui.text(this, label, 13.5f, Ui.TEXT, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(Ui.round(Ui.CARD2, 14, Ui.STROKE, this));
        b.setPadding(dp(10), dp(11), dp(10), dp(11));
        b.setOnClickListener(click);
        return b;
    }

    static boolean has(JSONObject o, String k) {
        return o != null && o.has(k) && !o.isNull(k);
    }

    void open(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            toast("เปิดลิงก์ไม่ได้");
        }
    }

    void share(String text) {
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_TEXT, text);
        startActivity(Intent.createChooser(i, "แชร์"));
    }

    void copy(String label, String text) {
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(label, text));
        toast("คัดลอกแล้ว");
    }

    void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    void askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7);
        }
    }

    private void hideKeyboard() {
        InputMethodManager im = getSystemService(InputMethodManager.class);
        if (im != null && getCurrentFocus() != null) im.hideSoftInputFromWindow(getCurrentFocus().getWindowToken(), 0);
    }

    private String version() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "";
        }
    }

    int dp(float v) {
        return Ui.dp(this, v);
    }
}
