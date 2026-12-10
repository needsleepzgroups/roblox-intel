package com.needsleep.robloxintel;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Live lookup of ANY Roblox experience straight from public Roblox web APIs. */
final class Lookup {
    private static final ExecutorService POOL = Executors.newFixedThreadPool(6);
    private static final String UA = "roblox-intel/1.0";

    private Lookup() {}

    // ------------------------------------------------------------------ http

    static byte[] raw(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(12000);
        c.setReadTimeout(15000);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept", "application/json");
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new Exception("HTTP " + code);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
                return b.toByteArray();
            }
        } finally {
            c.disconnect();
        }
    }

    static JSONObject get(String url) throws Exception {
        return new JSONObject(new String(raw(url), StandardCharsets.UTF_8));
    }

    private static JSONObject quiet(Future<JSONObject> f) {
        try {
            return f.get();
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ search

    private static final Pattern PLACE = Pattern.compile("(?:games/|placeId=|^)(\\d{5,18})");

    /** Search every public experience, or open one directly from a link / place id. */
    static void search(MainActivity a, String query) {
        String q = query == null ? "" : query.trim();
        if (q.isEmpty()) {
            a.toast("พิมพ์ชื่อเกม หรือวางลิงก์เกม Roblox ก่อน");
            return;
        }
        Matcher gm = Groups.LINK.matcher(q);
        if (gm.find()) {
            Groups.deep(a, Long.parseLong(gm.group(1)));
            return;
        }
        Matcher m = PLACE.matcher(q);
        if (m.find() && (q.contains("roblox.com") || q.matches("\\d+"))) {
            long place = Long.parseLong(m.group(1));
            LinearLayout p = shell(a, "กำลังเปิดเกมจากลิงก์…");
            a.showLookup(a.scroll(p));
            POOL.submit(() -> {
                try {
                    long uni = get("https://apis.roblox.com/universes/v1/places/" + place + "/universe").getLong("universeId");
                    a.runOnUiThread(() -> deep(a, uni));
                } catch (Exception e) {
                    a.runOnUiThread(() -> status(p, "หาเกมจากลิงก์นี้ไม่เจอ (" + e.getMessage() + ")"));
                }
            });
            return;
        }
        LinearLayout p = shell(a, "ค้นหา \"" + q + "\" ในทุกแมพของ Roblox…");
        a.showLookup(a.scroll(p));
        loadPage(a, p, q, UUID.randomUUID().toString(), null, new int[]{0});
    }

    private static void loadPage(MainActivity a, LinearLayout p, String q, String session, String token, int[] count) {
        POOL.submit(() -> {
            try {
                String url = "https://apis.roblox.com/search-api/omni-search?searchQuery=" + URLEncoder.encode(q, "UTF-8")
                        + "&sessionId=" + session + "&pageType=all" + (token != null ? "&pageToken=" + URLEncoder.encode(token, "UTF-8") : "");
                JSONObject r = get(url);
                List<JSONObject> items = new ArrayList<>();
                JSONArray groups = r.optJSONArray("searchResults");
                for (int i = 0; groups != null && i < groups.length(); i++) {
                    JSONObject gr = groups.optJSONObject(i);
                    if (!"Game".equals(gr.optString("contentGroupType"))) continue;
                    JSONArray cs = gr.optJSONArray("contents");
                    for (int k = 0; cs != null && k < cs.length(); k++) {
                        JSONObject c = cs.optJSONObject(k);
                        if (!c.optBoolean("isSponsored")) items.add(c);
                    }
                }
                String next = r.optString("nextPageToken", null);
                a.runOnUiThread(() -> {
                    removeStatus(p);
                    if (count[0] == 0 && items.isEmpty()) { status(p, "ไม่พบเกมที่ตรงกับ \"" + q + "\""); return; }
                    for (JSONObject c : items) p.addView(resultRow(a, c, ++count[0]));
                    loadIcons(a, items, p);
                    if (next != null && !next.isEmpty() && !"null".equals(next) && count[0] < 200) {
                        TextView more = a.button("โหลดเพิ่ม (" + count[0] + " เกมแล้ว)", null);
                        more.setOnClickListener(v -> {
                            p.removeView(more);
                            status(p, "กำลังโหลด…");
                            loadPage(a, p, q, session, next, count);
                        });
                        p.addView(more, Ui.matchWrap(a, 10));
                    }
                });
            } catch (Exception e) {
                a.runOnUiThread(() -> { removeStatus(p); status(p, "ค้นหาไม่สำเร็จ: " + e.getMessage()); });
            }
        });
    }

    private static View resultRow(MainActivity a, JSONObject c, int rank) {
        LinearLayout r = Ui.row(a);
        r.setPadding(0, a.dp(8), 0, a.dp(8));
        ImageView icon = new ImageView(a);
        icon.setBackground(Ui.round(Ui.CARD2, 10, 0, a));
        icon.setTag("icon:" + c.optLong("universeId"));
        r.addView(icon, new LinearLayout.LayoutParams(a.dp(46), a.dp(46)));
        LinearLayout mid = Ui.col(a);
        mid.setPadding(a.dp(10), 0, 0, 0);
        TextView n = Ui.text(a, rank + ". " + c.optString("name"), 14.5f, Ui.TEXT, true);
        n.setSingleLine(true);
        n.setEllipsize(android.text.TextUtils.TruncateAt.END);
        mid.addView(n);
        long up = c.optLong("totalUpVotes"), dn = c.optLong("totalDownVotes");
        String rating = up + dn > 0 ? Math.round(up * 100.0 / (up + dn)) + "%" : "-";
        boolean tracked = false;
        for (JSONObject g : a.games) if (g.optLong("id") == c.optLong("universeId")) tracked = true;
        mid.addView(Ui.text(a, "👍 " + rating + " · " + c.optString("ageRecommendationDisplayName", "").replace("Maturity: ", "")
                + (tracked ? " · 📈 ติดชาร์ต" : ""), 11.5f, Ui.MUTED, false));
        r.addView(mid, Ui.weight(1));
        r.addView(Ui.text(a, Ui.num(c.optDouble("playerCount")) + " คน", 14, 0xFFFFFFFF, true));
        long uni = c.optLong("universeId");
        r.setOnClickListener(v -> deep(a, uni));
        return r;
    }

    private static void loadIcons(MainActivity a, List<JSONObject> items, ViewGroup root) {
        if (items.isEmpty()) return;
        StringBuilder ids = new StringBuilder();
        for (JSONObject c : items) ids.append(ids.length() == 0 ? "" : ",").append(c.optLong("universeId"));
        POOL.submit(() -> {
            try {
                JSONArray d = get("https://thumbnails.roblox.com/v1/games/icons?universeIds=" + ids + "&size=150x150&format=Png").optJSONArray("data");
                for (int i = 0; d != null && i < d.length(); i++) {
                    JSONObject t = d.optJSONObject(i);
                    String url = t.optString("imageUrl");
                    if (url.isEmpty()) continue;
                    byte[] b = raw(url);
                    Bitmap bmp = BitmapFactory.decodeByteArray(b, 0, b.length);
                    String tag = "icon:" + t.optLong("targetId");
                    a.runOnUiThread(() -> {
                        View v = root.findViewWithTag(tag);
                        if (v instanceof ImageView && bmp != null) ((ImageView) v).setImageBitmap(bmp);
                    });
                }
            } catch (Exception ignored) {
                // icons are cosmetic
            }
        });
    }

    // ------------------------------------------------------------------ deep detail

    /** Everything public Roblox exposes about one experience, plus a potential score. */
    static void deep(MainActivity a, long uni) {
        LinearLayout p = shell(a, "กำลังดึงข้อมูลสดจาก Roblox…");
        a.showLookup(a.scroll(p));
        POOL.submit(() -> {
            try {
                Future<JSONObject> fGame = POOL.submit(() -> get("https://games.roblox.com/v1/games?universeIds=" + uni));
                Future<JSONObject> fVotes = POOL.submit(() -> get("https://games.roblox.com/v1/games/votes?universeIds=" + uni));
                Future<JSONObject> fFav = POOL.submit(() -> get("https://games.roblox.com/v1/games/" + uni + "/favorites/count"));
                Future<JSONObject> fPass = POOL.submit(() -> get("https://apis.roblox.com/game-passes/v1/universes/" + uni + "/game-passes?passView=Full&pageSize=100"));
                Future<JSONObject> fBadge = POOL.submit(() -> get("https://badges.roblox.com/v1/universes/" + uni + "/badges?limit=100&sortOrder=Asc"));
                JSONObject game = fGame.get().getJSONArray("data").getJSONObject(0);
                long place = game.optLong("rootPlaceId");
                Future<JSONObject> fServers = POOL.submit(() -> get("https://games.roblox.com/v1/games/" + place + "/servers/Public?limit=100&sortOrder=Desc"));
                JSONObject creator = game.optJSONObject("creator");
                String ctype = creator != null ? creator.optString("type") : "";
                long cid = creator != null ? creator.optLong("id") : 0;
                Future<JSONObject> fCreator = null, fOther = null;
                if ("Group".equals(ctype)) {
                    fCreator = POOL.submit(() -> get("https://groups.roblox.com/v1/groups/" + cid));
                    fOther = POOL.submit(() -> get("https://games.roblox.com/v2/groups/" + cid + "/gamesV2?accessFilter=2&limit=50&sortOrder=Desc"));
                } else if (cid > 0) {
                    fCreator = POOL.submit(() -> get("https://friends.roblox.com/v1/users/" + cid + "/followers/count"));
                    fOther = POOL.submit(() -> get("https://games.roblox.com/v2/users/" + cid + "/games?accessFilter=2&limit=50&sortOrder=Desc"));
                }
                Bitmap icon = null;
                try {
                    JSONArray t = get("https://thumbnails.roblox.com/v1/games/icons?universeIds=" + uni + "&size=256x256&format=Png").optJSONArray("data");
                    if (t != null && t.length() > 0) {
                        byte[] b = raw(t.getJSONObject(0).optString("imageUrl"));
                        icon = BitmapFactory.decodeByteArray(b, 0, b.length);
                    }
                } catch (Exception ignored) {
                    // cosmetic
                }
                JSONObject votes = quiet(fVotes), fav = quiet(fFav), passes = quiet(fPass), badges = quiet(fBadge),
                        servers = quiet(fServers), cre = fCreator != null ? quiet(fCreator) : null, other = fOther != null ? quiet(fOther) : null;
                final Bitmap ic = icon;
                a.runOnUiThread(() -> render(a, p, uni, game, votes, fav, passes, badges, servers, cre, ctype, other, ic));
            } catch (Exception e) {
                a.runOnUiThread(() -> { removeStatus(p); status(p, "โหลดข้อมูลเกมไม่สำเร็จ: " + e.getMessage()); });
            }
        });
    }

    private static void render(MainActivity a, LinearLayout p, long uni, JSONObject g, JSONObject votes, JSONObject fav,
                               JSONObject passes, JSONObject badges, JSONObject servers, JSONObject cre, String ctype,
                               JSONObject other, Bitmap icon) {
        removeStatus(p);
        long place = g.optLong("rootPlaceId");
        String url = "https://www.roblox.com/games/" + place;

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
        ht.addView(Ui.text(a, g.optString("name"), 20, 0xFFFFFFFF, true));
        JSONObject c = g.optJSONObject("creator");
        String by = c != null ? "โดย " + c.optString("name") + (c.optBoolean("hasVerifiedBadge") ? " ✔" : "") + (("Group".equals(ctype)) ? " (กลุ่ม)" : "") : "";
        ht.addView(Ui.text(a, by, 13, Ui.MUTED, false));
        ht.addView(Ui.text(a, g.optString("genre_l1", g.optString("genre")) + (g.optString("genre_l2").isEmpty() ? "" : " · " + g.optString("genre_l2")), 12.5f, Ui.MUTED, false));
        head.addView(ht, Ui.weight(1));
        p.addView(head, Ui.matchWrap(a, 4));

        long playing = g.optLong("playing");
        p.addView(Ui.text(a, Ui.num(playing) + " คนกำลังเล่น", 28, 0xFFFFFFFF, true), Ui.matchWrap(a, 12));

        LinearLayout btns = Ui.row(a);
        btns.addView(a.button("▶ เปิดเกม", v -> a.open(url)), Ui.weight(1));
        btns.addView(new View(a), new LinearLayout.LayoutParams(a.dp(6), 1));
        boolean w = Prefs.watching(a, uni);
        TextView star = a.button(w ? "★ ติดตามอยู่" : "☆ ติดตาม", null);
        star.setOnClickListener(v -> {
            boolean on = Prefs.toggleWatch(a, uni);
            star.setText(on ? "★ ติดตามอยู่" : "☆ ติดตาม");
            a.toast(on ? "★ ติดตามแล้ว · ดูได้ที่แท็บติดตาม และแจ้งเตือนเมื่อขยับแรง" : "เลิกติดตามแล้ว");
            if (on) { a.askNotificationPermission(); a.refreshFollow(); }
        });
        btns.addView(star, Ui.weight(1));
        btns.addView(new View(a), new LinearLayout.LayoutParams(a.dp(6), 1));
        btns.addView(a.button("📤 แชร์", v -> a.share(g.optString("name") + "\n" + url)), Ui.weight(1));
        p.addView(btns, Ui.matchWrap(a, 10));
        for (JSONObject t : a.games) {
            if (t.optLong("id") == uni) {
                p.addView(a.button("📈 ดูกราฟย้อนหลังและพยากรณ์ (เกมนี้ติดชาร์ต)", v -> a.openDetail(t)), Ui.matchWrap(a, 8));
                break;
            }
        }
        JSONObject cg = g.optJSONObject("creator");
        if (cg != null && "Group".equals(cg.optString("type"))) {
            long gid = cg.optLong("id");
            p.addView(a.button("👥 ดูกลุ่ม " + cg.optString("name") + " · แมพทั้งหมดและรายได้รวม", v -> Groups.deep(a, gid)), Ui.matchWrap(a, 8));
        }

        // --- core stats
        long up = 0, dn = 0;
        JSONArray vd = votes != null ? votes.optJSONArray("data") : null;
        if (vd != null && vd.length() > 0) { up = vd.optJSONObject(0).optLong("upVotes"); dn = vd.optJSONObject(0).optLong("downVotes"); }
        long favs = fav != null ? fav.optLong("favoritesCount") : g.optLong("favoritedCount");
        long visits = g.optLong("visits");
        double ageD = days(g.optString("created"));
        double updH = days(g.optString("updated")) * 24;
        LinearLayout core = Ui.card(a);
        core.addView(Ui.text(a, "ข้อมูลหลัก", 15, Ui.TEXT, true));
        List<String[]> st = new ArrayList<>();
        st.add(new String[]{"เข้าชมทั้งหมด", Ui.num(visits)});
        st.add(new String[]{"Favorites", Ui.num(favs)});
        st.add(new String[]{"เรตติ้ง", up + dn > 0 ? Math.round(up * 100.0 / (up + dn)) + "% (" + Ui.num(up + dn) + " โหวต)" : "-"});
        st.add(new String[]{"ราคาเข้าเกม", g.isNull("price") || g.optInt("price") <= 0 ? "ฟรี" : g.optInt("price") + " Robux"});
        st.add(new String[]{"สร้างเมื่อ", Ui.hours(ageD * 24) + "ก่อน"});
        st.add(new String[]{"อัปเดตล่าสุด", Ui.hours(updH) + "ก่อน"});
        st.add(new String[]{"ผู้เล่นต่อเซิร์ฟ", String.valueOf(g.optInt("maxPlayers"))});
        st.add(new String[]{"VIP Server", g.optBoolean("createVipServersAllowed") ? "เปิด" : "ปิด"});
        st.add(new String[]{"Avatar", g.optString("universeAvatarType").replace("MorphTo", "")});
        st.add(new String[]{"Universe / Place", uni + "\n" + place});
        grid(a, core, st);
        p.addView(core, Ui.matchWrap(a, 12));

        // --- monetization
        LinearLayout mon = Ui.card(a);
        mon.addView(Ui.text(a, "💰 การหารายได้ (Game Pass)", 15, Ui.TEXT, true));
        JSONArray gp = passes != null ? passes.optJSONArray("gamePasses") : null;
        List<Integer> prices = new ArrayList<>();
        String cheapest = "", priciest = "";
        int lo = Integer.MAX_VALUE, hi = 0;
        for (int i = 0; gp != null && i < gp.length(); i++) {
            JSONObject x = gp.optJSONObject(i);
            if (!x.optBoolean("isForSale")) continue;
            int pr = x.optInt("price");
            if (pr <= 0) continue;
            prices.add(pr);
            if (pr < lo) { lo = pr; cheapest = x.optString("name"); }
            if (pr > hi) { hi = pr; priciest = x.optString("name"); }
        }
        if (prices.isEmpty()) {
            mon.addView(Ui.text(a, gp == null ? "ดึงข้อมูล Game Pass ไม่ได้" : "ไม่มี Game Pass ที่ขายอยู่ (อาจหารายได้ผ่าน Developer Products/โฆษณา)", 13, Ui.MUTED, false), Ui.matchWrap(a, 6));
        } else {
            Collections.sort(prices);
            long sum = 0;
            for (int x : prices) sum += x;
            List<String[]> ms = new ArrayList<>();
            ms.add(new String[]{"จำนวน Pass ที่ขาย", String.valueOf(prices.size())});
            ms.add(new String[]{"ราคากลาง", prices.get(prices.size() / 2) + " R$"});
            ms.add(new String[]{"ถูกสุด", lo + " R$\n" + cheapest});
            ms.add(new String[]{"แพงสุด", hi + " R$\n" + priciest});
            ms.add(new String[]{"ซื้อครบทุก Pass", Ui.num(sum) + " R$"});
            ms.add(new String[]{"ระดับการหารายได้", prices.size() >= 10 || hi >= 2000 ? "เข้มข้น" : (prices.size() >= 4 ? "ปานกลาง" : "เบา")});
            grid(a, mon, ms);
        }
        p.addView(mon, Ui.matchWrap(a, 12));

        // --- servers sample
        LinearLayout sv = Ui.card(a);
        sv.addView(Ui.text(a, "🖥️ เซิร์ฟเวอร์สาธารณะ (สุ่มตัวอย่าง 100 เซิร์ฟ)", 15, Ui.TEXT, true));
        JSONArray sd = servers != null ? servers.optJSONArray("data") : null;
        if (sd == null || sd.length() == 0) {
            sv.addView(Ui.text(a, "ไม่มีเซิร์ฟสาธารณะ หรือดึงข้อมูลไม่ได้", 13, Ui.MUTED, false), Ui.matchWrap(a, 6));
        } else {
            int n = sd.length(), full = 0;
            double fill = 0, ping = 0, fps = 0, ppl = 0;
            for (int i = 0; i < n; i++) {
                JSONObject s = sd.optJSONObject(i);
                int mx = Math.max(1, s.optInt("maxPlayers"));
                fill += s.optInt("playing") / (double) mx;
                if (s.optInt("playing") >= mx) full++;
                ping += s.optDouble("ping", 0);
                fps += s.optDouble("fps", 0);
                ppl += s.optInt("playing");
            }
            List<String[]> ss = new ArrayList<>();
            ss.add(new String[]{"เซิร์ฟที่สุ่มได้", n + (servers.isNull("nextPageCursor") ? "" : "+")});
            ss.add(new String[]{"เต็มเฉลี่ย", Math.round(fill / n * 100) + "%"});
            ss.add(new String[]{"เซิร์ฟที่เต็ม", Math.round(full * 100.0 / n) + "%"});
            ss.add(new String[]{"ผู้เล่นในตัวอย่าง", Ui.num(ppl)});
            ss.add(new String[]{"Ping เฉลี่ย", Math.round(ping / n) + " ms"});
            ss.add(new String[]{"FPS เซิร์ฟเฉลี่ย", Math.round(fps / n) + ""});
            grid(a, sv, ss);
        }
        p.addView(sv, Ui.matchWrap(a, 12));

        // --- badges = engagement funnel
        LinearLayout bd = Ui.card(a);
        bd.addView(Ui.text(a, "🏅 Badge (วัดการมีส่วนร่วม)", 15, Ui.TEXT, true));
        JSONArray bl = badges != null ? badges.optJSONArray("data") : null;
        if (bl == null || bl.length() == 0) {
            bd.addView(Ui.text(a, "เกมนี้ไม่มี Badge สาธารณะ", 13, Ui.MUTED, false), Ui.matchWrap(a, 6));
        } else {
            long maxAward = 0;
            double rate = 0;
            String hardest = "";
            double hardestRate = 101;
            for (int i = 0; i < bl.length(); i++) {
                JSONObject b = bl.optJSONObject(i);
                JSONObject s = b.optJSONObject("statistics");
                if (s == null) continue;
                maxAward = Math.max(maxAward, s.optLong("awardedCount"));
                double wr = s.optDouble("winRatePercentage", 0);
                rate += wr;
                if (wr < hardestRate) { hardestRate = wr; hardest = b.optString("name"); }
            }
            List<String[]> bs = new ArrayList<>();
            bs.add(new String[]{"จำนวน Badge", bl.length() + (badges.isNull("nextPageCursor") ? "" : "+")});
            bs.add(new String[]{"ได้ Badge สูงสุด", Ui.num(maxAward) + " คน"});
            bs.add(new String[]{"Win rate เฉลี่ย", String.format(Locale.US, "%.1f%%", rate / bl.length())});
            bs.add(new String[]{"ยากสุด", String.format(Locale.US, "%.2f%%", Math.max(0, hardestRate)) + "\n" + hardest});
            if (visits > 0) bs.add(new String[]{"คนเข้าเล่นจริง/เข้าชม", String.format(Locale.US, "~%.1f%%", Math.min(100, maxAward * 100.0 / visits))});
            grid(a, bd, bs);
        }
        p.addView(bd, Ui.matchWrap(a, 12));

        // --- creator / community
        LinearLayout cr = Ui.card(a);
        cr.addView(Ui.text(a, "👥 ผู้สร้างและฐานแฟน", 15, Ui.TEXT, true));
        long community = 0;
        List<String[]> cs = new ArrayList<>();
        if ("Group".equals(ctype) && cre != null) {
            community = cre.optLong("memberCount");
            cs.add(new String[]{"สมาชิกกลุ่ม", Ui.num(community)});
            JSONObject owner = cre.optJSONObject("owner");
            if (owner != null) cs.add(new String[]{"เจ้าของกลุ่ม", owner.optString("displayName") + (owner.optBoolean("hasVerifiedBadge") ? " ✔" : "")});
        } else if (cre != null) {
            community = cre.optLong("count");
            cs.add(new String[]{"ผู้ติดตามผู้สร้าง", Ui.num(community)});
        }
        JSONArray og = other != null ? other.optJSONArray("data") : null;
        long otherVisits = 0;
        List<JSONObject> others = new ArrayList<>();
        for (int i = 0; og != null && i < og.length(); i++) {
            JSONObject o = og.optJSONObject(i);
            if (o.optLong("id") == uni) continue;
            otherVisits += o.optLong("placeVisits");
            others.add(o);
        }
        Collections.sort(others, (x, y) -> Long.compare(y.optLong("placeVisits"), x.optLong("placeVisits")));
        cs.add(new String[]{"เกมอื่นของผู้สร้าง", others.size() + (other != null && !other.isNull("nextPageCursor") ? "+" : "") + " เกม"});
        cs.add(new String[]{"ยอดเข้าชมเกมอื่นรวม", Ui.num(otherVisits)});
        grid(a, cr, cs);
        if (!others.isEmpty()) {
            StringBuilder sb = new StringBuilder("ผลงานเด่น: ");
            for (int i = 0; i < Math.min(3, others.size()); i++) {
                sb.append(i == 0 ? "" : " · ").append(others.get(i).optString("name")).append(" (").append(Ui.num(others.get(i).optLong("placeVisits"))).append(")");
            }
            cr.addView(Ui.text(a, sb.toString(), 12.5f, Ui.MUTED, false), Ui.matchWrap(a, 8));
        }
        p.addView(cr, Ui.matchWrap(a, 12));

        // --- money (same model as the cloud analyzer)
        JSONObject tracked = null;
        for (JSONObject t : a.games) if (t.optLong("id") == uni) tracked = t;
        p.addView(moneyCard(a, g, playing, prices, up, dn, ageD, tracked), Ui.matchWrap(a, 12));

        // --- potential score
        LinearLayout ps = Ui.card(a);
        ps.setBackground(Ui.round(0xFF111A26, 18, 0x5500E5FF, a));
        List<String> why = new ArrayList<>();
        int score = potential(playing, visits, favs, up, dn, ageD, updH, community, otherVisits, prices.size(), why);
        LinearLayout sh = Ui.row(a);
        sh.addView(Ui.text(a, "🔮 คะแนนศักยภาพ", 15, Ui.ACCENT, true), Ui.weight(1));
        sh.addView(Ui.text(a, score + "/100", 22, score >= 65 ? Ui.UP : (score >= 40 ? Ui.WARN : Ui.DOWN), true));
        ps.addView(sh);
        for (String s : why) ps.addView(a.bullet("• " + s, Ui.TEXT), Ui.matchWrap(a, 6));
        ps.addView(Ui.text(a, "คิดจากฐานแฟนของผู้สร้าง, ผลงานก่อนหน้า, เรตติ้ง, Favorite/การเข้าชม, ความสดของอัปเดต, ความใหม่ และการหารายได้ "
                + "· Roblox ไม่เปิดข้อมูลอินฟลูเอนเซอร์/คลิปโปรโมต จึงใช้ขนาดฐานแฟนแทน", 11, Ui.DIM, false), Ui.matchWrap(a, 10));
        p.addView(ps, Ui.matchWrap(a, 12));

        String desc = g.optString("description");
        if (!desc.isEmpty()) {
            LinearLayout dc = Ui.card(a);
            dc.addView(Ui.text(a, "📝 คำอธิบายเกม", 15, Ui.TEXT, true));
            TextView dt = Ui.text(a, desc.length() > 700 ? desc.substring(0, 700) + "… (แตะเพื่ออ่านทั้งหมด)" : desc, 13, Ui.MUTED, false);
            dt.setOnClickListener(v -> dt.setText(desc));
            dc.addView(dt, Ui.matchWrap(a, 6));
            p.addView(dc, Ui.matchWrap(a, 12));
        }
        TextView cp = Ui.text(a, "คัดลอกลิงก์เกม", 13, Ui.ACCENT, false);
        cp.setPadding(0, a.dp(12), 0, 0);
        cp.setOnClickListener(v -> a.copy("ลิงก์เกม", url));
        p.addView(cp);
    }

    private static final String[][] GENRE = {{"RPG", "1.25"}, {"Simulation", "1.2"}, {"Strategy", "1.1"}, {"Survival", "1.1"},
            {"Roleplay & Avatar Sim", "0.9"}, {"Sports & Racing", "0.9"}, {"Party & Casual", "0.75"}, {"Obby & Platformer", "0.7"},
            {"Puzzle", "0.7"}, {"Entertainment", "0.6"}, {"Utility & Other", "0.5"}, {"Education", "0.4"}};

    /** Monetization weight of a genre relative to the market average (shared with Follow). */
    static double genreWeight(String genre) {
        double m = 0.9;
        for (String[] x : GENRE) if (x[0].equals(genre)) m = Double.parseDouble(x[1]);
        if ("Action".equals(genre) || "Adventure".equals(genre) || "Shooter".equals(genre)) m = 1.0;
        return m;
    }

    private static View moneyCard(MainActivity a, JSONObject g, long playing, List<Integer> prices, long up, long dn,
                                  double ageD, JSONObject tracked) {
        JSONObject fx = a.app != null ? a.app.optJSONObject("fx") : null;
        double thb = fx != null ? fx.optDouble("thb", 34) : 34;
        double rate = fx != null ? fx.optDouble("ccu_usd", 0.30) : 0.30;
        double norm = fx != null ? fx.optDouble("norm", 1) : 1;
        double mid;
        double m = 1;
        List<String> why = new ArrayList<>();
        if (tracked != null && tracked.optJSONArray("rev") != null) {
            mid = tracked.optJSONArray("rev").optDouble(1);
            why.add("ใช้ค่าเฉลี่ยผู้เล่นจากกราฟที่เก็บไว้ + อันดับ Top Earning");
        } else {
            m = genreWeight(g.optString("genre_l1", g.optString("genre")));
            if (prices.isEmpty()) { m *= 0.6; why.add("ไม่มี Game Pass ขาย"); }
            else if (prices.size() >= 10 || prices.get(prices.size() - 1) >= 2000) { m *= 1.3; why.add(prices.size() + " Game Pass"); }
            if (!g.isNull("price") && g.optInt("price") > 0) { m *= 1.5; why.add("เสียเงินเข้า " + g.optInt("price") + " R$"); }
            m = Math.max(0.25, Math.min(4.5, m)) / Math.max(norm, 0.1);
            mid = playing * rate * m;
            why.add("ใช้ผู้เล่นตอนนี้แทนค่าเฉลี่ยทั้งวัน (ตัวเลขแกว่งตามช่วงเวลา)");
        }
        double rating = up + dn > 0 ? up / (double) (up + dn) : 0.8;
        double mult = 2.0 - (ageD < 90 ? 0.9 : (ageD > 3 * 365 ? 0.3 : 0)) + (rating >= 0.88 ? 0.3 : 0);
        double val = mid * 365 * Math.max(mult, 0.8);
        LinearLayout c = Ui.card(a);
        c.addView(Ui.text(a, "💰 รายได้และมูลค่าโดยประมาณ", 15, Ui.TEXT, true));
        c.addView(Ui.text(a, "฿" + Ui.num(mid * thb) + " / วัน", 24, Ui.UP, true), Ui.matchWrap(a, 6));
        c.addView(Ui.text(a, "ช่วง ฿" + Ui.num(mid * 0.5 * thb) + " – ฿" + Ui.num(mid * 2 * thb) + " · $" + Ui.num(mid) + "/วัน", 12.5f, Ui.MUTED, false));
        List<String[]> st = new ArrayList<>();
        st.add(new String[]{"ต่อเดือน", "฿" + Ui.num(mid * thb * 30)});
        st.add(new String[]{"ต่อปี", "฿" + Ui.num(mid * thb * 365)});
        st.add(new String[]{"Robux ที่ผู้สร้างได้/วัน", Ui.num(mid / 0.0038) + " R$"});
        st.add(new String[]{"มูลค่าแมพ", "฿" + Ui.num(val * thb) + "\n(฿" + Ui.num(val * 0.4 * thb) + "–" + Ui.num(val * 1.8 * thb) + ")"});
        grid(a, c, st);
        StringBuilder sb = new StringBuilder();
        for (String w : why) sb.append(sb.length() == 0 ? "" : " · ").append(w);
        c.addView(Ui.text(a, sb.toString(), 11.5f, Ui.DIM, false), Ui.matchWrap(a, 8));
        c.addView(Ui.text(a, "ประมาณการจากข้อมูลสาธารณะ ไม่ใช่รายได้จริงของผู้สร้าง", 10.5f, Ui.DIM, false), Ui.matchWrap(a, 2));
        return c;
    }

    /** 0-100 heuristic for "how likely this game keeps growing". Explains each factor. */
    static int potential(long playing, long visits, long favs, long up, long dn, double ageD, double updH,
                         long community, long otherVisits, int passes, List<String> why) {
        double s = 0;
        double rating = up + dn > 0 ? up / (double) (up + dn) : 0.8;
        double rs = clamp((rating - 0.7) / 0.25);
        s += 18 * rs;
        why.add(String.format(Locale.US, "เรตติ้ง %.0f%% → %s", rating * 100, rs > 0.7 ? "ผู้เล่นชอบมาก" : (rs > 0.4 ? "พอใช้" : "เสี่ยงคนเลิกเล่น")));
        double favRate = visits > 0 ? favs / (double) visits : 0;
        double fs = clamp(favRate / 0.012);
        s += 14 * fs;
        why.add(String.format(Locale.US, "Favorite/เข้าชม %.2f%% → %s", favRate * 100, fs > 0.6 ? "คนอยากกลับมาเล่น" : "การกลับมาเล่นยังน้อย"));
        double cs = clamp(Math.log10(Math.max(community, 1)) / 7.0);
        s += 18 * cs;
        why.add("ฐานแฟนผู้สร้าง " + Ui.num(community) + (cs > 0.8 ? " → สตูดิโอใหญ่ ดันเกมได้เร็ว" : (cs > 0.55 ? " → ฐานแฟนปานกลาง" : " → ฐานแฟนเล็ก")));
        double ts = clamp(Math.log10(Math.max(otherVisits, 1)) / 10.0);
        s += 10 * ts;
        why.add("ผลงานเดิมของผู้สร้าง " + Ui.num(otherVisits) + " ครั้ง" + (ts > 0.8 ? " → มีประวัติทำเกมฮิต" : ""));
        double ls = updH < 48 ? 1 : (updH < 24 * 7 ? 0.7 : (updH < 24 * 30 ? 0.35 : 0));
        s += 14 * ls;
        why.add("อัปเดตล่าสุด " + Ui.hours(updH) + "ก่อน" + (ls >= 0.7 ? " → live-ops สม่ำเสมอ" : " → อัปเดตห่าง"));
        double ns = ageD < 30 ? 1 : (ageD < 90 ? 0.6 : (ageD < 365 ? 0.3 : 0.1));
        s += 10 * ns;
        if (ageD < 90) why.add("เกมอายุ " + Math.round(ageD) + " วัน → อยู่ในช่วงเติบโต");
        double ps = clamp(Math.log10(Math.max(playing, 1)) / 5.0);
        s += 10 * ps;
        double mo = passes == 0 ? 0.3 : clamp(passes / 8.0);
        s += 6 * mo;
        if (passes > 0) why.add(passes + " Game Pass → มีรายได้ไว้ลงโฆษณา/อัปเดต");
        return (int) Math.round(Math.max(0, Math.min(100, s)));
    }

    private static double clamp(double v) {
        return Math.max(0, Math.min(1, v));
    }

    // ------------------------------------------------------------------ helpers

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

    static double days(String iso) {
        if (iso == null || iso.isEmpty()) return 0;
        try {
            String s = iso.replaceAll("\\.\\d+", "").replace("Z", "+0000");
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            Date d = f.parse(s);
            return (System.currentTimeMillis() - d.getTime()) / 86400000.0;
        } catch (Exception e) {
            return 0;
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
