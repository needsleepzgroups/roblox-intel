package com.needsleep.robloxintel;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/** Roblox groups (communities): search, the user's own groups, and a full group page. */
final class Groups {
    static final Pattern LINK = Pattern.compile("roblox\\.com/(?:groups|communities)/(\\d{1,18})");
    private static final ExecutorService POOL = Executors.newFixedThreadPool(4);

    private Groups() {}

    // ------------------------------------------------------------------ search

    static void search(MainActivity a, String query) {
        String q = query == null ? "" : query.trim();
        if (q.isEmpty()) { a.toast("พิมพ์ชื่อกลุ่ม หรือวางลิงก์กลุ่มก่อน"); return; }
        java.util.regex.Matcher m = LINK.matcher(q);
        if (m.find()) { deep(a, Long.parseLong(m.group(1))); return; }
        if (q.matches("\\d{3,18}")) { deep(a, Long.parseLong(q)); return; }
        LinearLayout p = shell(a, "ค้นหากลุ่ม \"" + q + "\"…");
        a.showLookup(a.scroll(p));
        POOL.submit(() -> {
            try {
                JSONArray d = Lookup.get("https://groups.roblox.com/v1/groups/search?keyword=" + URLEncoder.encode(q, "UTF-8")
                        + "&prioritizeExactMatch=true&limit=25").optJSONArray("data");
                a.runOnUiThread(() -> {
                    removeStatus(p);
                    if (d == null || d.length() == 0) { status(p, "ไม่พบกลุ่มชื่อ \"" + q + "\""); return; }
                    p.addView(Ui.text(a, "แตะเพื่อดูแมพทั้งหมดของกลุ่ม · ★ = ติดตาม", 12, Ui.DIM, false), Ui.matchWrap(a, 4));
                    for (int i = 0; i < d.length(); i++) p.addView(groupRow(a, d.optJSONObject(i), null));
                });
            } catch (Exception e) {
                a.runOnUiThread(() -> { removeStatus(p); status(p, "ค้นหากลุ่มไม่สำเร็จ: " + e.getMessage()); });
            }
        });
    }

    /** Lists every group a Roblox user is in (by username) so the user can follow / mark their own. */
    static void mine(MainActivity a, String username) {
        String u = username == null ? "" : username.trim().replace("@", "");
        if (u.isEmpty()) { a.toast("ใส่ชื่อผู้ใช้ Roblox ก่อน"); return; }
        Prefs.str(a, Follow.USER, u);
        LinearLayout p = shell(a, "กำลังหากลุ่มของ " + u + "…");
        a.showLookup(a.scroll(p));
        POOL.submit(() -> {
            try {
                JSONObject r = post("https://users.roblox.com/v1/usernames/users",
                        new JSONObject().put("usernames", new JSONArray().put(u)).put("excludeBannedUsers", true).toString());
                JSONArray users = r.optJSONArray("data");
                if (users == null || users.length() == 0) throw new Exception("ไม่พบผู้ใช้ชื่อ " + u);
                long uid = users.getJSONObject(0).optLong("id");
                String disp = users.getJSONObject(0).optString("displayName");
                JSONArray roles = Lookup.get("https://groups.roblox.com/v2/users/" + uid + "/groups/roles").optJSONArray("data");
                List<JSONObject> list = new ArrayList<>();
                for (int i = 0; roles != null && i < roles.length(); i++) list.add(roles.optJSONObject(i));
                Collections.sort(list, (x, y) -> y.optJSONObject("role").optInt("rank") != x.optJSONObject("role").optInt("rank")
                        ? y.optJSONObject("role").optInt("rank") - x.optJSONObject("role").optInt("rank")
                        : Long.compare(y.optJSONObject("group").optLong("memberCount"), x.optJSONObject("group").optLong("memberCount")));
                a.runOnUiThread(() -> {
                    removeStatus(p);
                    p.addView(Ui.text(a, disp + " (@" + u + ") อยู่ใน " + list.size() + " กลุ่ม", 17, Ui.TEXT, true), Ui.matchWrap(a, 4));
                    p.addView(Ui.text(a, "🏠 = กลุ่มของฉัน (ติดตาม + แยกหมวดในแท็บติดตามและวิดเจ็ต) · ★ = ติดตามอย่างเดียว"
                            + "\nกลุ่มที่พี่เป็นเจ้าของ/ยศสูงอยู่บนสุด", 12, Ui.DIM, false), Ui.matchWrap(a, 4));
                    if (list.isEmpty()) status(p, "ผู้ใช้นี้ไม่ได้อยู่ในกลุ่มสาธารณะ");
                    TextView all = a.button("🏠 ทำเครื่องหมายกลุ่มที่ยศ ≥ 250 (เจ้าของ/แอดมิน) เป็นกลุ่มของฉันทั้งหมด", null);
                    all.setOnClickListener(v -> {
                        int n = 0;
                        for (JSONObject x : list) {
                            long gid = x.optJSONObject("group").optLong("id");
                            if (x.optJSONObject("role").optInt("rank") >= 250 && !Follow.isMine(a, gid)) { Follow.toggleMine(a, gid); n++; }
                        }
                        a.toast(n == 0 ? "ไม่มีกลุ่มที่ยศ ≥ 250 เพิ่มเติม" : "เพิ่ม " + n + " กลุ่มเป็นกลุ่มของฉันแล้ว");
                        a.refreshFollow();
                        mine(a, u);
                    });
                    if (!list.isEmpty()) p.addView(all, Ui.matchWrap(a, 10));
                    for (JSONObject x : list) {
                        JSONObject role = x.optJSONObject("role");
                        p.addView(groupRow(a, x.optJSONObject("group"), role.optString("name") + " · ยศ " + role.optInt("rank")));
                    }
                });
            } catch (Exception e) {
                a.runOnUiThread(() -> { removeStatus(p); status(p, "หากลุ่มไม่สำเร็จ: " + e.getMessage()); });
            }
        });
    }

    private static View groupRow(MainActivity a, JSONObject g, String role) {
        long gid = g.optLong("id");
        LinearLayout r = Ui.row(a);
        r.setPadding(0, a.dp(10), 0, a.dp(10));
        LinearLayout mid = Ui.col(a);
        TextView n = Ui.text(a, (Follow.isMine(a, gid) ? "🏠 " : "") + g.optString("name") + (g.optBoolean("hasVerifiedBadge") ? " ✔" : ""), 14.5f, Ui.TEXT, true);
        n.setSingleLine(true);
        n.setEllipsize(android.text.TextUtils.TruncateAt.END);
        mid.addView(n);
        mid.addView(Ui.text(a, "สมาชิก " + Ui.num(g.optLong("memberCount")) + (role != null ? " · " + role : ""), 11.5f, Ui.MUTED, false));
        r.addView(mid, Ui.weight(1));
        TextView home = Ui.text(a, Follow.isMine(a, gid) ? "🏠" : "⌂", 20, Follow.isMine(a, gid) ? Ui.ACCENT : Ui.DIM, false);
        home.setPadding(a.dp(10), a.dp(4), a.dp(6), a.dp(4));
        home.setContentDescription("กลุ่มของฉัน");
        TextView star = Ui.text(a, Follow.followsGroup(a, gid) ? "★" : "☆", 22, Follow.followsGroup(a, gid) ? Ui.WARN : Ui.DIM, false);
        star.setPadding(a.dp(10), a.dp(4), a.dp(4), a.dp(4));
        star.setContentDescription("ติดตาม");
        home.setOnClickListener(v -> {
            boolean on = Follow.toggleMine(a, gid);
            home.setText(on ? "🏠" : "⌂");
            home.setTextColor(on ? Ui.ACCENT : Ui.DIM);
            star.setText(Follow.followsGroup(a, gid) ? "★" : "☆");
            star.setTextColor(Follow.followsGroup(a, gid) ? Ui.WARN : Ui.DIM);
            a.toast(on ? "🏠 " + g.optString("name") + " เป็นกลุ่มของฉันแล้ว" : "เอาออกจากกลุ่มของฉัน (ยังติดตามอยู่)");
            a.refreshFollow();
        });
        star.setOnClickListener(v -> {
            boolean on = Follow.toggleGroup(a, gid);
            star.setText(on ? "★" : "☆");
            star.setTextColor(on ? Ui.WARN : Ui.DIM);
            home.setText(Follow.isMine(a, gid) ? "🏠" : "⌂");
            home.setTextColor(Follow.isMine(a, gid) ? Ui.ACCENT : Ui.DIM);
            a.toast(on ? "★ ติดตามกลุ่ม " + g.optString("name") : "เลิกติดตาม " + g.optString("name"));
            if (on) a.askNotificationPermission();
            a.refreshFollow();
        });
        r.addView(home);
        r.addView(star);
        r.setOnClickListener(v -> deep(a, gid));
        return r;
    }

    // ------------------------------------------------------------------ group page

    static void deep(MainActivity a, long gid) {
        LinearLayout p = shell(a, "กำลังดึงข้อมูลกลุ่มและแมพทั้งหมดจาก Roblox…");
        a.showLookup(a.scroll(p));
        POOL.submit(() -> {
            try {
                JSONObject info = Lookup.get("https://groups.roblox.com/v1/groups/" + gid);
                List<JSONObject> list = Follow.groupGameList(gid);
                List<Long> ids = new ArrayList<>();
                for (JSONObject g : list) ids.add(g.optLong("id"));
                Map<Long, JSONObject> live = Follow.details(ids);
                Bitmap icon = null;
                try {
                    JSONArray t = Lookup.get("https://thumbnails.roblox.com/v1/groups/icons?groupIds=" + gid + "&size=150x150&format=Png").optJSONArray("data");
                    if (t != null && t.length() > 0) {
                        byte[] b = Lookup.raw(t.getJSONObject(0).optString("imageUrl"));
                        icon = BitmapFactory.decodeByteArray(b, 0, b.length);
                    }
                } catch (Exception ignored) {
                    // cosmetic
                }
                JSONObject snap = Follow.load(a);
                JSONObject fx = Follow.fx(a);
                List<JSONObject> games = new ArrayList<>();
                for (long id : ids) {
                    JSONObject d = live.get(id);
                    if (d == null) continue;
                    JSONObject hist = snap.optJSONObject("hist");
                    double avg = Follow.avg(hist != null ? hist.optJSONArray("g" + id) : null, System.currentTimeMillis() - 86400_000L, d.optLong("playing"));
                    d.put("usd_d", Follow.usdPerDay(a, d, avg, fx));
                    games.add(d);
                }
                Collections.sort(games, (x, y) -> Long.compare(y.optLong("playing"), x.optLong("playing")));
                final Bitmap ic = icon;
                a.runOnUiThread(() -> render(a, p, gid, info, games, list.size(), snap, ic));
            } catch (Exception e) {
                a.runOnUiThread(() -> { removeStatus(p); status(p, "โหลดข้อมูลกลุ่มไม่สำเร็จ: " + e.getMessage()); });
            }
        });
    }

    private static void render(MainActivity a, LinearLayout p, long gid, JSONObject info, List<JSONObject> games, int listed,
                               JSONObject snap, Bitmap icon) {
        removeStatus(p);
        double thb = Follow.thb(a);
        String url = "https://www.roblox.com/communities/" + gid;
        String name = info.optString("name");

        LinearLayout head = Ui.row(a);
        head.setGravity(Gravity.TOP);
        if (icon != null) {
            ImageView iv = new ImageView(a);
            iv.setImageBitmap(icon);
            iv.setClipToOutline(true);
            iv.setBackground(Ui.round(Ui.CARD2, 16, 0, a));
            head.addView(iv, new LinearLayout.LayoutParams(a.dp(72), a.dp(72)));
        }
        LinearLayout ht = Ui.col(a);
        ht.setPadding(icon != null ? a.dp(12) : 0, 0, 0, 0);
        ht.addView(Ui.text(a, name + (info.optBoolean("hasVerifiedBadge") ? " ✔" : ""), 20, 0xFFFFFFFF, true));
        JSONObject owner = info.optJSONObject("owner");
        ht.addView(Ui.text(a, "กลุ่ม · เจ้าของ " + (owner != null ? owner.optString("displayName") : "ไม่มี (ถูกปล่อย)"), 13, Ui.MUTED, false));
        ht.addView(Ui.text(a, "สมาชิก " + Ui.num(info.optLong("memberCount")) + " คน", 12.5f, Ui.MUTED, false));
        head.addView(ht, Ui.weight(1));
        p.addView(head, Ui.matchWrap(a, 4));

        long playing = 0, visits = 0, up = 0, dn = 0;
        double usd = 0, value = 0;
        int new30 = 0, upd7 = 0, hits = 0, dead = 0;
        Map<String, long[]> genres = new HashMap<>();
        for (JSONObject g : games) {
            playing += g.optLong("playing");
            visits += g.optLong("visits");
            up += g.optLong("up");
            dn += g.optLong("down");
            usd += g.optDouble("usd_d", 0);
            value += Follow.valueUsd(g);
            if (g.optDouble("age_d") < 30) new30++;
            if (g.optDouble("upd_h") < 24 * 7) upd7++;
            if (g.optLong("playing") >= 1000) hits++;
            if (g.optLong("playing") == 0) dead++;
            long[] gv = genres.computeIfAbsent(g.optString("genre", "-"), k -> new long[2]);
            gv[0]++;
            gv[1] += g.optLong("playing");
        }
        p.addView(Ui.text(a, Ui.num(playing) + " คนกำลังเล่นทุกแมพรวม", 26, 0xFFFFFFFF, true), Ui.matchWrap(a, 12));

        LinearLayout btns = Ui.row(a);
        boolean f = Follow.followsGroup(a, gid);
        TextView star = a.button(f ? "★ ติดตามอยู่" : "☆ ติดตาม", null);
        boolean mine = Follow.isMine(a, gid);
        TextView home = a.button(mine ? "🏠 กลุ่มของฉัน" : "⌂ กลุ่มของฉัน?", null);
        star.setOnClickListener(v -> {
            boolean on = Follow.toggleGroup(a, gid);
            star.setText(on ? "★ ติดตามอยู่" : "☆ ติดตาม");
            home.setText(Follow.isMine(a, gid) ? "🏠 กลุ่มของฉัน" : "⌂ กลุ่มของฉัน?");
            a.toast(on ? "★ ติดตาม " + name + " · ความเคลื่อนไหวจะเริ่มนับจากรอบอัปเดตถัดไป" : "เลิกติดตาม " + name);
            if (on) a.askNotificationPermission();
            a.refreshFollow();
        });
        home.setOnClickListener(v -> {
            boolean on = Follow.toggleMine(a, gid);
            home.setText(on ? "🏠 กลุ่มของฉัน" : "⌂ กลุ่มของฉัน?");
            star.setText(Follow.followsGroup(a, gid) ? "★ ติดตามอยู่" : "☆ ติดตาม");
            a.toast(on ? "🏠 ทำเครื่องหมายเป็นกลุ่มของฉันแล้ว" : "เอาเครื่องหมายกลุ่มของฉันออก");
            a.refreshFollow();
        });
        btns.addView(star, Ui.weight(1));
        btns.addView(new View(a), new LinearLayout.LayoutParams(a.dp(6), 1));
        btns.addView(home, Ui.weight(1));
        p.addView(btns, Ui.matchWrap(a, 10));
        LinearLayout btn2 = Ui.row(a);
        btn2.addView(a.button("🌐 Roblox", v -> a.open(url)), Ui.weight(1));
        btn2.addView(new View(a), new LinearLayout.LayoutParams(a.dp(6), 1));
        String pinKey = "G" + gid;
        TextView pin = a.button(Follow.pinned(a, pinKey) ? "📌 ปักหมุดแล้ว" : "📌 ปักหมุด", null);
        pin.setOnClickListener(v -> {
            boolean on = Follow.togglePin(a, pinKey);
            if (on && !Follow.followsGroup(a, gid)) { Follow.toggleGroup(a, gid); star.setText("★ ติดตามอยู่"); }
            pin.setText(on ? "📌 ปักหมุดแล้ว" : "📌 ปักหมุด");
            a.toast(on ? "ปักหมุดไว้บนสุดของรายการและวิดเจ็ต" : "เลิกปักหมุด");
            a.refreshFollow();
        });
        btn2.addView(pin, Ui.weight(1));
        btn2.addView(new View(a), new LinearLayout.LayoutParams(a.dp(6), 1));
        btn2.addView(a.button("📤 แชร์", v -> a.share(name + "\n" + url)), Ui.weight(1));
        p.addView(btn2, Ui.matchWrap(a, 8));

        // --- portfolio
        LinearLayout core = Ui.card(a);
        core.addView(Ui.text(a, "📦 พอร์ตแมพของกลุ่ม", 15, Ui.TEXT, true));
        List<String[]> st = new ArrayList<>();
        st.add(new String[]{"แมพสาธารณะ", listed + (listed >= 100 ? "+" : "") + " แมพ"});
        st.add(new String[]{"เข้าชมรวม", Ui.num(visits)});
        st.add(new String[]{"เรตติ้งรวม", up + dn > 0 ? Math.round(up * 100.0 / (up + dn)) + "%" : "-"});
        st.add(new String[]{"แมพที่มีคน ≥1K", hits + " แมพ"});
        st.add(new String[]{"แมพใหม่ < 30 วัน", String.valueOf(new30)});
        st.add(new String[]{"อัปเดตใน 7 วัน", upd7 + " แมพ"});
        if (!games.isEmpty()) {
            JSONObject top = games.get(0);
            st.add(new String[]{"แมพหลัก", top.optString("name") + "\n" + (playing > 0 ? Math.round(top.optLong("playing") * 100.0 / playing) : 0) + "% ของคนเล่นทั้งกลุ่ม"});
        }
        st.add(new String[]{"แมพไม่มีคนเล่นตอนนี้", dead + " แมพ"});
        grid(a, core, st);
        p.addView(core, Ui.matchWrap(a, 12));

        // --- money
        LinearLayout mon = Ui.card(a);
        mon.addView(Ui.text(a, "💰 รายได้และมูลค่ารวมโดยประมาณ", 15, Ui.TEXT, true));
        mon.addView(Ui.text(a, "฿" + Ui.num(usd * thb) + " / วัน", 24, Ui.UP, true), Ui.matchWrap(a, 6));
        mon.addView(Ui.text(a, "ช่วง ฿" + Ui.num(usd * 0.5 * thb) + " – ฿" + Ui.num(usd * 2 * thb) + " · $" + Ui.num(usd) + "/วัน", 12.5f, Ui.MUTED, false));
        List<String[]> ms = new ArrayList<>();
        ms.add(new String[]{"ต่อเดือน", "฿" + Ui.num(usd * thb * 30)});
        ms.add(new String[]{"ต่อปี", "฿" + Ui.num(usd * thb * 365)});
        ms.add(new String[]{"มูลค่าพอร์ต", "฿" + Ui.num(value * thb) + "\n(฿" + Ui.num(value * 0.4 * thb) + "–" + Ui.num(value * 1.8 * thb) + ")"});
        double share = marketShare(a, playing);
        ms.add(new String[]{"ส่วนแบ่งตลาด", share >= 0 ? String.format(Locale.US, "%.2f%%", share) + "\nของผู้เล่นในชาร์ต" : "-"});
        grid(a, mon, ms);
        mon.addView(Ui.text(a, "คิดจากคนเล่นเฉลี่ย 24 ชม. (ถ้าติดตามไว้) หรือคนเล่นตอนนี้ × อัตราตลาดต่อคน × น้ำหนักแนวเกม · ประมาณการจากข้อมูลสาธารณะ ไม่ใช่รายได้จริง",
                11, Ui.DIM, false), Ui.matchWrap(a, 8));
        p.addView(mon, Ui.matchWrap(a, 12));

        // --- assessment
        LinearLayout as = Ui.card(a);
        as.setBackground(Ui.round(0xFF111A26, 18, 0x5500E5FF, a));
        List<String> why = new ArrayList<>();
        int score = score(info.optLong("memberCount"), games, playing, hits, new30, upd7, why);
        LinearLayout sh = Ui.row(a);
        sh.addView(Ui.text(a, "🔮 ผลการประเมินกลุ่ม", 15, Ui.ACCENT, true), Ui.weight(1));
        sh.addView(Ui.text(a, score + "/100", 22, score >= 65 ? Ui.UP : (score >= 40 ? Ui.WARN : Ui.DOWN), true));
        as.addView(sh);
        for (String s : why) as.addView(a.bullet("• " + s, Ui.TEXT), Ui.matchWrap(a, 6));
        p.addView(as, Ui.matchWrap(a, 12));

        // --- genre mix
        if (!genres.isEmpty()) {
            LinearLayout gm = Ui.card(a);
            gm.addView(Ui.text(a, "🧩 แนวเกมที่กลุ่มทำ", 15, Ui.TEXT, true));
            List<Map.Entry<String, long[]>> ge = new ArrayList<>(genres.entrySet());
            Collections.sort(ge, (x, y) -> Long.compare(y.getValue()[1], x.getValue()[1]));
            for (Map.Entry<String, long[]> e : ge) {
                double pct = playing > 0 ? e.getValue()[1] * 100.0 / playing : 0;
                gm.addView(Ui.text(a, e.getKey() + " · " + e.getValue()[0] + " แมพ · " + Ui.num(e.getValue()[1]) + " คน ("
                        + Math.round(pct) + "%)", 13, Ui.MUTED, false), Ui.matchWrap(a, 6));
            }
            p.addView(gm, Ui.matchWrap(a, 12));
        }

        // --- movement (from local history)
        JSONObject hist = snap.optJSONObject("hist");
        JSONArray gh = hist != null ? hist.optJSONArray("G" + gid) : null;
        LinearLayout mv = Ui.card(a);
        mv.addView(Ui.text(a, "⚡ ความเคลื่อนไหว", 15, Ui.TEXT, true));
        if (gh == null || gh.length() < 2) {
            mv.addView(Ui.text(a, Follow.followsGroup(a, gid)
                    ? "กำลังเก็บข้อมูล · จะเห็นกราฟและการเปลี่ยนแปลงหลังอัปเดตครบ 2 รอบขึ้นไป"
                    : "กด ★ ติดตาม เพื่อเริ่มเก็บประวัติคนเล่น สมาชิก แมพใหม่ และการอัปเดตของกลุ่มนี้", 13, Ui.MUTED, false), Ui.matchWrap(a, 6));
        } else {
            int[] s = new int[gh.length()];
            for (int i = 0; i < gh.length(); i++) s[i] = (int) gh.optJSONArray(i).optLong(1);
            mv.addView(a.chart(s, null, 90), Ui.matchWrap(a, 8));
            double spanH = (gh.optJSONArray(gh.length() - 1).optLong(0) - gh.optJSONArray(0).optLong(0)) / 3600_000.0;
            mv.addView(a.axis(spanH));
            long m0 = gh.optJSONArray(0).optLong(2);
            if (m0 > 0) {
                long m1 = info.optLong("memberCount");
                mv.addView(Ui.text(a, "สมาชิก " + Ui.num(m0) + " → " + Ui.num(m1) + " (" + Ui.pct((m1 - m0) * 100.0 / m0) + ") ใน " + Ui.hours(spanH),
                        13, Ui.signColor(m1 - m0), false), Ui.matchWrap(a, 6));
            }
        }
        JSONArray ev = snap.optJSONArray("events");
        int shown = 0;
        for (int i = ev != null ? ev.length() - 1 : -1; i >= 0 && shown < 12; i--) {
            JSONObject e = ev.optJSONObject(i);
            if (!("G" + gid).equals(e.optString("tag"))) continue;
            shown++;
            TextView t = Ui.text(a, e.optString("title") + "\n" + e.optString("body") + " · " + Follow.fmtTime(e.optLong("t")), 12.5f, Ui.TEXT, false);
            t.setPadding(0, a.dp(6), 0, a.dp(6));
            String link = e.optString("link");
            if (link.startsWith("game:")) t.setOnClickListener(v -> Lookup.deep(a, Long.parseLong(link.substring(5))));
            mv.addView(t);
        }
        p.addView(mv, Ui.matchWrap(a, 12));

        // --- all games
        p.addView(Ui.sectionTitle(a, "🎮 แมพทั้งหมดของกลุ่ม", games.size() + " แมพ"));
        LinearLayout gl = Ui.card(a);
        if (games.isEmpty()) gl.addView(Ui.text(a, "กลุ่มนี้ไม่มีแมพสาธารณะ", 13, Ui.MUTED, false));
        int rank = 0;
        for (JSONObject g : games) {
            if (rank > 0) gl.addView(Ui.divider(a));
            gl.addView(gameRow(a, g, ++rank, thb, hist));
        }
        p.addView(gl);

        String desc = info.optString("description");
        if (!desc.isEmpty()) {
            LinearLayout dc = Ui.card(a);
            dc.addView(Ui.text(a, "📝 คำอธิบายกลุ่ม", 15, Ui.TEXT, true));
            TextView dt = Ui.text(a, desc.length() > 500 ? desc.substring(0, 500) + "… (แตะเพื่ออ่านทั้งหมด)" : desc, 13, Ui.MUTED, false);
            dt.setOnClickListener(v -> dt.setText(desc));
            dc.addView(dt, Ui.matchWrap(a, 6));
            p.addView(dc, Ui.matchWrap(a, 12));
        }
    }

    private static View gameRow(MainActivity a, JSONObject g, int rank, double thb, JSONObject hist) {
        long uni = g.optLong("id");
        LinearLayout r = Ui.row(a);
        r.setPadding(0, a.dp(2), 0, a.dp(2));
        r.addView(Ui.text(a, String.valueOf(rank), 12, Ui.DIM, true), new LinearLayout.LayoutParams(a.dp(24), LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout mid = Ui.col(a);
        TextView n = Ui.text(a, (Prefs.watching(a, uni) ? "★ " : "") + g.optString("name"), 14, Ui.TEXT, true);
        n.setSingleLine(true);
        n.setEllipsize(android.text.TextUtils.TruncateAt.END);
        mid.addView(n);
        double ageD = g.optDouble("age_d");
        String age = ageD < 30 ? "ใหม่ " + Math.round(ageD) + " วัน" : (ageD >= 365 ? String.format(Locale.US, "อายุ %.1f ปี", ageD / 365) : "อายุ " + Math.round(ageD / 30) + " เดือน");
        TextView sub = Ui.text(a, g.optString("genre") + (g.optInt("rating", -1) >= 0 ? " · 👍 " + g.optInt("rating") + "%" : "") + " · " + age,
                11.5f, Ui.MUTED, false);
        sub.setSingleLine(true);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        mid.addView(sub);
        TextView s2 = Ui.text(a, "~฿" + Ui.num(g.optDouble("usd_d") * thb) + "/วัน · อัปเดต " + Ui.hours(g.optDouble("upd_h")) + "ก่อน · เข้าชม " + Ui.num(g.optLong("visits")),
                11.5f, 0xFFAEB6C8, false);
        s2.setSingleLine(true);
        s2.setEllipsize(android.text.TextUtils.TruncateAt.END);
        mid.addView(s2);
        r.addView(mid, Ui.weight(1));
        JSONArray s = hist != null ? hist.optJSONArray("g" + uni) : null;
        if (s != null && s.length() >= 2) {
            int[] v = new int[s.length()];
            for (int i = 0; i < s.length(); i++) v[i] = (int) s.optJSONArray(i).optLong(1);
            float dens = Math.min(a.getResources().getDisplayMetrics().density, 2.5f);
            ImageView sp = new ImageView(a);
            sp.setScaleType(ImageView.ScaleType.FIT_XY);
            sp.setImageBitmap(Charts.spark(v, null, Math.round(56 * dens), Math.round(26 * dens), dens, 0f, false));
            LinearLayout.LayoutParams spl = new LinearLayout.LayoutParams(a.dp(56), a.dp(26));
            spl.leftMargin = a.dp(6);
            r.addView(sp, spl);
        }
        TextView right = Ui.text(a, Ui.num(g.optLong("playing")), 14.5f, 0xFFFFFFFF, true);
        right.setGravity(Gravity.END);
        r.addView(right, new LinearLayout.LayoutParams(a.dp(58), LinearLayout.LayoutParams.WRAP_CONTENT));
        r.setOnClickListener(v -> Lookup.deep(a, uni));
        r.setOnLongClickListener(v -> {
            boolean on = Prefs.toggleWatch(a, uni);
            n.setText((on ? "★ " : "") + g.optString("name"));
            a.toast(on ? "★ ติดตามแมพ " + g.optString("name") : "เลิกติดตาม " + g.optString("name"));
            a.refreshFollow();
            return true;
        });
        return r;
    }

    /** 0-100: how strong this group looks as a game studio right now. Explains each factor. */
    static int score(long members, List<JSONObject> games, long playing, int hits, int new30, int upd7, List<String> why) {
        double s = 0;
        double ms = clamp(Math.log10(Math.max(members, 1)) / 7.0);
        s += 18 * ms;
        why.add("สมาชิก " + Ui.num(members) + (ms > 0.8 ? " → ฐานแฟนใหญ่ ปล่อยเกมใหม่แล้วมีคนเข้าทันที" : (ms > 0.55 ? " → ฐานแฟนปานกลาง" : " → ฐานแฟนเล็ก ต้องพึ่ง algorithm")));
        double ps = clamp(Math.log10(Math.max(playing, 1)) / 5.5);
        s += 22 * ps;
        why.add("คนเล่นรวม " + Ui.num(playing) + (ps > 0.8 ? " → อยู่ระดับสตูดิโอท็อป" : (ps > 0.5 ? " → มีฐานผู้เล่นจริง" : " → ยังเล็ก")));
        if (!games.isEmpty() && playing > 0) {
            double topShare = games.get(0).optLong("playing") / (double) playing;
            s += 12 * (1 - Math.max(0, topShare - 0.5) * 2);
            why.add(String.format(Locale.US, "แมพหลักกินคน %.0f%%", topShare * 100) + (topShare > 0.85 ? " → พึ่งแมพเดียว ความเสี่ยงสูงถ้าแมพนี้ตก" : " → กระจายความเสี่ยงได้ดี"));
        }
        double hs = clamp(hits / 3.0);
        s += 16 * hs;
        why.add(hits + " แมพที่มีคนเล่น ≥ 1K" + (hits >= 3 ? " → ทำเกมฮิตซ้ำได้" : (hits == 0 ? " → ยังไม่มีแมพฮิต" : "")));
        double us = clamp(upd7 / Math.max(1.0, Math.min(games.size(), 5)));
        s += 16 * us;
        why.add(upd7 + " แมพอัปเดตใน 7 วัน" + (us >= 0.5 ? " → live-ops แข็งแรง" : " → อัปเดตน้อย อาจกำลังลดการลงทุน"));
        s += 8 * clamp(new30 / 2.0);
        if (new30 > 0) why.add("ปล่อยแมพใหม่ " + new30 + " แมพใน 30 วัน → กำลังขยายพอร์ต");
        double rate = 0;
        long w = 0;
        for (JSONObject g : games) if (g.optInt("rating", -1) >= 0) { rate += g.optInt("rating") * (double) (g.optLong("playing") + 1); w += g.optLong("playing") + 1; }
        if (w > 0) {
            double r = rate / w / 100.0;
            s += 8 * clamp((r - 0.7) / 0.25);
            why.add(String.format(Locale.US, "เรตติ้งถ่วงตามคนเล่น %.0f%%", r * 100) + (r >= 0.88 ? " → ผู้เล่นชอบมาก" : (r < 0.75 ? " → เสี่ยงคนเลิกเล่น" : "")));
        }
        return (int) Math.round(Math.max(0, Math.min(100, s)));
    }

    static double marketShare(MainActivity a, long playing) {
        JSONObject m = a.app != null ? a.app.optJSONObject("market") : null;
        JSONArray s = m != null ? m.optJSONArray("s") : null;
        if (s == null || s.length() == 0) return -1;
        double total = s.optDouble(s.length() - 1);
        return total > 0 ? playing * 100.0 / total : -1;
    }

    private static double clamp(double v) { return Math.max(0, Math.min(1, v)); }

    // ------------------------------------------------------------------ helpers

    static JSONObject post(String url, String body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(12000);
        c.setReadTimeout(15000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        c.setRequestProperty("Accept", "application/json");
        try {
            c.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));
            if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            try (java.io.InputStream in = c.getInputStream()) { while ((n = in.read(buf)) > 0) b.write(buf, 0, n); }
            return new JSONObject(new String(b.toByteArray(), StandardCharsets.UTF_8));
        } finally {
            c.disconnect();
        }
    }

    private static void grid(MainActivity a, LinearLayout card, List<String[]> st) {
        for (int i = 0; i < st.size(); i += 2) {
            LinearLayout r = Ui.row(a);
            r.setGravity(Gravity.TOP);
            r.addView(a.stat(st.get(i)), Ui.weight(1));
            if (i + 1 < st.size()) r.addView(a.stat(st.get(i + 1)), Ui.weight(1));
            else r.addView(new View(a), Ui.weight(1));
            card.addView(r, Ui.matchWrap(a, 10));
        }
    }

    private static LinearLayout shell(MainActivity a, String msg) {
        LinearLayout p = a.page();
        TextView back = Ui.text(a, "‹  กลับ", 14, Ui.ACCENT, true);
        back.setPadding(0, a.dp(6), a.dp(20), a.dp(6));
        back.setOnClickListener(v -> a.onBackPressed());
        p.addView(back);
        status(p, msg);
        return p;
    }

    private static void status(LinearLayout p, String msg) {
        TextView t = Ui.text(p.getContext(), msg, 13.5f, Ui.MUTED, false);
        t.setTag("status");
        t.setPadding(0, Ui.dp(p.getContext(), 10), 0, Ui.dp(p.getContext(), 10));
        p.addView(t);
    }

    private static void removeStatus(LinearLayout p) {
        View v = p.findViewWithTag("status");
        if (v != null) p.removeView(v);
    }
}
