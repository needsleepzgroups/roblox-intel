package com.needsleep.robloxintel;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Followed games and groups (any public experience or community, not only the charted ones).
 * Each refresh pulls live numbers from the public Roblox APIs, keeps a local history, and turns
 * the differences between snapshots into "movement" events (new games, updates, player swings,
 * member growth).
 */
final class Follow {
    static final String FILE = "follow.json";
    static final String GROUPS = "groups", MINE = "mine_groups", PINS = "pins", USER = "rbx_user";
    private static final int MAX_POINTS = 96;            // per series
    private static final long KEEP_MS = 8L * 86400_000L;  // history window
    private static final int MAX_EVENTS = 120;
    private static final int MAX_GROUP_GAMES = 100;

    // widget / screen modes
    static final int M_ALL = 0, M_GAMES = 1, M_GROUPS = 2, M_GROUP = 3, M_MOVES = 4, M_TRENDS = 5, M_MINE = 6;
    static final String[] MODE_NAMES = {"ทั้งหมดที่ติดตาม", "เฉพาะแมพ", "เฉพาะกลุ่ม", "แมพทั้งหมดของกลุ่ม", "ความเคลื่อนไหว",
            "กระแสตลาด (แมพมาแรง)", "กลุ่มของฉัน"};

    private static volatile JSONObject mem;   // never mutated once published: refresh works on a copy
    private static long memStamp;
    private static final Object IO = new Object(), REFRESH = new Object();

    private Follow() {}

    // ------------------------------------------------------------------ follow lists

    static Set<String> set(Context c, String key) {
        seed(c);
        return new HashSet<>(Prefs.sp(c).getStringSet(key, new HashSet<>()));
    }

    /** Once per install: follow the studio's own groups (R.string.default_groups) and mark them as "mine". */
    private static void seed(Context c) {
        android.content.SharedPreferences p = Prefs.sp(c);
        if (p.getBoolean("seeded_default", false)) return;
        Set<String> g = new HashSet<>(p.getStringSet(GROUPS, new HashSet<>()));
        Set<String> m = new HashSet<>(p.getStringSet(MINE, new HashSet<>()));
        for (String id : c.getString(R.string.default_groups).split(",")) {
            if (id.trim().isEmpty()) continue;
            g.add(id.trim());
            m.add(id.trim());
        }
        p.edit().putStringSet(GROUPS, g).putStringSet(MINE, m).putBoolean("seeded_default", true).commit();
    }

    private static boolean toggle(Context c, String key, long id) {
        Set<String> s = set(c, key);
        String k = String.valueOf(id);
        boolean now = !s.remove(k);
        if (now) s.add(k);
        Prefs.sp(c).edit().putStringSet(key, s).apply();
        return now;
    }

    static boolean followsGroup(Context c, long gid) { return set(c, GROUPS).contains(String.valueOf(gid)); }

    static boolean toggleGroup(Context c, long gid) {
        boolean on = toggle(c, GROUPS, gid);
        if (!on && isMine(c, gid)) toggle(c, MINE, gid);
        return on;
    }

    static boolean isMine(Context c, long gid) { return set(c, MINE).contains(String.valueOf(gid)); }

    /** Marks a group as one of the user's own; marking also follows it. */
    static boolean toggleMine(Context c, long gid) {
        boolean on = toggle(c, MINE, gid);
        if (on && !followsGroup(c, gid)) toggle(c, GROUPS, gid);
        return on;
    }

    static boolean pinned(Context c, String key) { return set(c, PINS).contains(key); }

    static boolean togglePin(Context c, String key) {
        Set<String> s = set(c, PINS);
        boolean now = !s.remove(key);
        if (now) s.add(key);
        Prefs.sp(c).edit().putStringSet(PINS, s).apply();
        return now;
    }

    static int count(Context c) { return Prefs.watch(c).size() + set(c, GROUPS).size(); }

    // ------------------------------------------------------------------ storage

    /** Last snapshot. Cheap and never blocked by a running refresh. Callers must not modify it. */
    static JSONObject load(Context c) {
        synchronized (IO) {
            File f = new File(c.getFilesDir(), FILE);
            if (!f.exists()) return new JSONObject();
            JSONObject m = mem;
            if (m != null && memStamp == f.lastModified()) return m;
            try (FileInputStream in = new FileInputStream(f)) {
                m = new JSONObject(read(in));
                mem = m;
                memStamp = f.lastModified();
                return m;
            } catch (Exception e) {
                return new JSONObject();
            }
        }
    }

    private static void save(Context c, JSONObject d) throws Exception {
        synchronized (IO) {
            saveLocked(c, d);
        }
    }

    private static void saveLocked(Context c, JSONObject d) throws Exception {
        File tmp = new File(c.getFilesDir(), FILE + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(d.toString().getBytes(StandardCharsets.UTF_8));
        }
        if (!tmp.renameTo(new File(c.getFilesDir(), FILE))) throw new Exception("follow cache write failed");
        mem = null;
    }

    static long ageMinutes(Context c) {
        long t = load(c).optLong("t");
        return t == 0 ? -1 : (System.currentTimeMillis() - t) / 60000;
    }

    // ------------------------------------------------------------------ refresh

    /** Pulls fresh numbers for everything followed. Returns the movement events that are new. */
    static List<JSONObject> refresh(Context c) throws Exception {
        synchronized (REFRESH) {   // only background threads wait here; load() stays free
            return refreshLocked(c);
        }
    }

    private static List<JSONObject> refreshLocked(Context c) throws Exception {
        Set<String> gameIds = Prefs.watch(c);
        Set<String> groupIds = set(c, GROUPS);
        long now = System.currentTimeMillis();
        String sig = new java.util.TreeSet<>(gameIds) + "|" + new java.util.TreeSet<>(groupIds);
        JSONObject cur = load(c);
        // job, widget and app often ask at the same moment: one pass per minute is plenty
        if (sig.equals(cur.optString("sig")) && now - cur.optLong("t") < 60_000L) return new ArrayList<>();
        JSONObject prev = new JSONObject(cur.toString());   // private copy: readers keep the published one
        JSONObject next = new JSONObject();
        next.put("t", now).put("sig", sig);
        List<JSONObject> fresh = new ArrayList<>();
        if (gameIds.isEmpty() && groupIds.isEmpty()) {
            next.put("games", new JSONObject()).put("groups", new JSONObject()).put("hist", new JSONObject())
                    .put("events", prev.optJSONArray("events") != null ? prev.optJSONArray("events") : new JSONArray());
            save(c, next);
            return fresh;
        }

        // 1. groups: info + their public games
        JSONObject prevGroups = prev.optJSONObject("groups");
        JSONObject groups = new JSONObject();
        Set<Long> universes = new LinkedHashSet<>();
        for (String s : gameIds) universes.add(Long.parseLong(s));
        Map<Long, List<JSONObject>> groupGames = new HashMap<>();
        for (String s : groupIds) {
            long gid = Long.parseLong(s);
            JSONObject info;
            try {
                info = Lookup.get("https://groups.roblox.com/v1/groups/" + gid);
            } catch (Exception e) {
                JSONObject old = prevGroups != null ? prevGroups.optJSONObject(s) : null;   // keep last known
                if (old != null) {
                    groups.put(s, old.put("stale", true));
                    JSONArray ids = old.optJSONArray("games");
                    for (int i = 0; ids != null && i < ids.length(); i++) universes.add(ids.optLong(i));
                }
                continue;
            }
            List<JSONObject> list;
            try {
                list = groupGameList(gid);
            } catch (Exception e) {
                JSONObject old = prevGroups != null ? prevGroups.optJSONObject(s) : null;
                if (old != null) {
                    groups.put(s, old.put("stale", true));
                    JSONArray ids = old.optJSONArray("games");   // keep its games in the snapshot
                    for (int i = 0; ids != null && i < ids.length(); i++) universes.add(ids.optLong(i));
                }
                continue;
            }
            groupGames.put(gid, list);
            for (JSONObject g : list) universes.add(g.optLong("id"));
            JSONObject owner = info.optJSONObject("owner");
            groups.put(s, new JSONObject()
                    .put("id", gid)
                    .put("name", info.optString("name"))
                    .put("members", info.optLong("memberCount"))
                    .put("verified", info.optBoolean("hasVerifiedBadge"))
                    .put("owner", owner != null ? owner.optString("displayName", owner.optString("username")) : ""));
        }

        // 2. live details for every universe involved
        Map<Long, JSONObject> live = details(new ArrayList<>(universes));

        // 3. games snapshot
        JSONObject prevGames = prev.optJSONObject("games");
        JSONObject games = new JSONObject();
        JSONObject fx = fx(c);
        JSONObject hist = prev.optJSONObject("hist") != null ? prev.optJSONObject("hist") : new JSONObject();
        for (long uni : universes) {
            JSONObject d = live.get(uni);
            if (d == null) {
                JSONObject old = prevGames != null ? prevGames.optJSONObject(String.valueOf(uni)) : null;
                if (old != null) games.put(String.valueOf(uni), old.put("stale", true));
                continue;
            }
            games.put(String.valueOf(uni), d);
            push(hist, "g" + uni, now, d.optLong("playing"), 0);
        }
        // money uses the 24h average from history when we have it
        for (Iterator<String> it = games.keys(); it.hasNext(); ) {
            String k = it.next();
            JSONObject d = games.getJSONObject(k);
            double avg = avg(hist.optJSONArray("g" + k), now - 86400_000L, d.optLong("playing"));
            d.put("avg", Math.round(avg));
            d.put("usd_d", usdPerDay(c, d, avg, fx));
        }

        // 4. group roll-ups
        for (Iterator<String> it = groups.keys(); it.hasNext(); ) {
            String s = it.next();
            JSONObject G = groups.getJSONObject(s);
            if (G.optBoolean("stale")) continue;
            List<JSONObject> list = groupGames.get(G.optLong("id"));
            JSONArray ids = new JSONArray();
            long playing = 0, visits = 0, up = 0, dn = 0;
            double usd = 0;
            int fresh30 = 0, upd7 = 0, hits = 0;
            String top = "";
            long topN = -1;
            for (JSONObject g : list != null ? list : new ArrayList<JSONObject>()) {
                JSONObject d = games.optJSONObject(String.valueOf(g.optLong("id")));
                if (d == null) continue;
                ids.put(d.optLong("id"));
                playing += d.optLong("playing");
                visits += d.optLong("visits");
                up += d.optLong("up");
                dn += d.optLong("down");
                usd += d.optDouble("usd_d", 0);
                if (d.optDouble("age_d") < 30) fresh30++;
                if (d.optDouble("upd_h") < 24 * 7) upd7++;
                if (d.optLong("playing") >= 1000) hits++;
                if (d.optLong("playing") > topN) { topN = d.optLong("playing"); top = d.optString("name"); }
            }
            G.put("games", ids).put("playing", playing).put("visits", visits).put("usd_d", usd)
                    .put("rating", up + dn > 0 ? Math.round(up * 100.0 / (up + dn)) : -1)
                    .put("new30", fresh30).put("upd7", upd7).put("hits", hits).put("top", top).put("top_n", Math.max(0, topN));
            push(hist, "G" + s, now, playing, G.optLong("members"));
        }
        prune(hist, now);

        // 5. movement events from snapshot differences
        JSONArray events = prev.optJSONArray("events") != null ? prev.optJSONArray("events") : new JSONArray();
        boolean first = prev.optLong("t") == 0;
        if (!first) diff(c, prevGames, prevGroups, games, groups, hist, now, fresh);
        for (JSONObject e : fresh) events.put(e);
        JSONArray trimmed = new JSONArray();
        for (int i = Math.max(0, events.length() - MAX_EVENTS); i < events.length(); i++) trimmed.put(events.get(i));

        next.put("games", games).put("groups", groups).put("hist", hist).put("events", trimmed);
        save(c, next);
        return fresh;
    }

    /** Public games of a group, newest first (one or two pages). */
    static List<JSONObject> groupGameList(long gid) throws Exception {
        List<JSONObject> out = new ArrayList<>();
        String cursor = null;
        do {
            JSONObject r = Lookup.get("https://games.roblox.com/v2/groups/" + gid + "/gamesV2?accessFilter=2&limit=50&sortOrder=Desc"
                    + (cursor != null ? "&cursor=" + java.net.URLEncoder.encode(cursor, "UTF-8") : ""));
            JSONArray d = r.optJSONArray("data");
            for (int i = 0; d != null && i < d.length(); i++) if (d.optJSONObject(i) != null) out.add(d.optJSONObject(i));
            cursor = r.isNull("nextPageCursor") ? null : r.optString("nextPageCursor", null);
        } while (cursor != null && !cursor.isEmpty() && out.size() < MAX_GROUP_GAMES);
        return out;
    }

    /** games + votes for many universes, 50 per request. Missing games are simply absent. */
    static Map<Long, JSONObject> details(List<Long> ids) {
        Map<Long, JSONObject> out = new HashMap<>();
        for (int i = 0; i < ids.size(); i += 50) {
            StringBuilder q = new StringBuilder();
            for (int k = i; k < Math.min(ids.size(), i + 50); k++) q.append(k == i ? "" : ",").append(ids.get(k));
            try {
                JSONArray d = Lookup.get("https://games.roblox.com/v1/games?universeIds=" + q).optJSONArray("data");
                for (int k = 0; d != null && k < d.length(); k++) {
                    JSONObject g = d.optJSONObject(k);
                    JSONObject cr = g.optJSONObject("creator");
                    out.put(g.optLong("id"), new JSONObject()
                            .put("id", g.optLong("id"))
                            .put("place", g.optLong("rootPlaceId"))
                            .put("name", g.optString("name"))
                            .put("genre", g.optString("genre_l1", g.optString("genre")))
                            .put("playing", g.optLong("playing"))
                            .put("visits", g.optLong("visits"))
                            .put("favs", g.optLong("favoritedCount"))
                            .put("price", g.isNull("price") ? 0 : g.optInt("price"))
                            .put("created", g.optString("created"))
                            .put("updated", g.optString("updated"))
                            .put("age_d", Lookup.days(g.optString("created")))
                            .put("upd_h", Lookup.days(g.optString("updated")) * 24)
                            .put("ctype", cr != null ? cr.optString("type") : "")
                            .put("cid", cr != null ? cr.optLong("id") : 0)
                            .put("creator", cr != null ? cr.optString("name") : ""));
                }
            } catch (Exception ignored) {
                // that batch stays stale; the rest still refreshes
            }
            try {
                JSONArray v = Lookup.get("https://games.roblox.com/v1/games/votes?universeIds=" + q).optJSONArray("data");
                for (int k = 0; v != null && k < v.length(); k++) {
                    JSONObject x = v.optJSONObject(k);
                    JSONObject g = out.get(x.optLong("id"));
                    if (g != null) g.put("up", x.optLong("upVotes")).put("down", x.optLong("downVotes"));
                }
            } catch (Exception ignored) {
                // ratings are optional
            }
        }
        for (JSONObject g : out.values()) {
            long up = g.optLong("up"), dn = g.optLong("down");
            try {
                g.put("rating", up + dn > 0 ? Math.round(up * 100.0 / (up + dn)) : -1);
            } catch (Exception ignored) {
                // cannot happen for a plain number
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ money

    static JSONObject fx(Context c) {
        JSONObject app = AppStore.load(c);
        return app != null ? app.optJSONObject("fx") : null;
    }

    static double thb(Context c) {
        JSONObject fx = fx(c);
        return fx != null ? fx.optDouble("thb", 34) : 34;
    }

    /** Same model as the cloud analyzer and the live lookup: CCU x $/CCU/day x genre weight. */
    static double usdPerDay(Context c, JSONObject g, double avgPlaying, JSONObject fx) {
        JSONObject charted = charted(c, g.optLong("id"));
        if (charted != null && MainActivity.rev(charted) > 0) return MainActivity.rev(charted);
        double rate = fx != null ? fx.optDouble("ccu_usd", 0.30) : 0.30;
        double norm = fx != null ? fx.optDouble("norm", 1) : 1;
        double m = Lookup.genreWeight(g.optString("genre"));
        if (g.optInt("price") > 0) m *= 1.5;
        m = Math.max(0.25, Math.min(4.5, m)) / Math.max(norm, 0.1);
        return avgPlaying * rate * m;
    }

    /** Value of a game as a multiple of yearly revenue (same rule as the lookup page). */
    static double valueUsd(JSONObject g) {
        double rating = g.optInt("rating", -1) >= 0 ? g.optInt("rating") / 100.0 : 0.8;
        double ageD = g.optDouble("age_d", 365);
        double mult = 2.0 - (ageD < 90 ? 0.9 : (ageD > 3 * 365 ? 0.3 : 0)) + (rating >= 0.88 ? 0.3 : 0);
        return g.optDouble("usd_d", 0) * 365 * Math.max(mult, 0.8);
    }

    static JSONObject charted(Context c, long uni) {
        JSONObject app = AppStore.load(c);
        JSONArray g = app != null ? app.optJSONArray("games") : null;
        for (int i = 0; g != null && i < g.length(); i++) if (g.optJSONObject(i).optLong("id") == uni) return g.optJSONObject(i);
        return null;
    }

    // ------------------------------------------------------------------ history

    private static void push(JSONObject hist, String key, long t, long a, long b) throws Exception {
        JSONArray s = hist.optJSONArray(key);
        if (s == null) { s = new JSONArray(); hist.put(key, s); }
        JSONArray last = s.length() > 0 ? s.optJSONArray(s.length() - 1) : null;
        if (last != null && t - last.optLong(0) < 10 * 60_000L) {    // refreshes within 10 min replace the point
            last.put(1, a).put(2, b).put(0, t);
            return;
        }
        s.put(new JSONArray().put(t).put(a).put(b));
    }

    private static void prune(JSONObject hist, long now) throws Exception {
        List<String> drop = new ArrayList<>();
        for (Iterator<String> it = hist.keys(); it.hasNext(); ) {
            String k = it.next();
            JSONArray s = hist.getJSONArray(k);
            JSONArray kept = new JSONArray();
            int from = Math.max(0, s.length() - MAX_POINTS);
            for (int i = from; i < s.length(); i++) if (now - s.getJSONArray(i).optLong(0) < KEEP_MS) kept.put(s.get(i));
            if (kept.length() == 0) drop.add(k); else hist.put(k, kept);
        }
        for (String k : drop) hist.remove(k);
    }

    static double avg(JSONArray s, long since, long fallback) {
        if (s == null) return fallback;
        double sum = 0;
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            JSONArray p = s.optJSONArray(i);
            if (p.optLong(0) >= since) { sum += p.optLong(1); n++; }
        }
        return n >= 3 ? sum / n : fallback;
    }

    /** Value of the series about `hoursAgo` back (closest older point), or -1. */
    static long valueAgo(JSONArray s, long now, double hoursAgo, int idx) {
        if (s == null || s.length() < 2) return -1;
        long target = now - Math.round(hoursAgo * 3600_000L);
        long best = -1;
        for (int i = 0; i < s.length(); i++) {
            JSONArray p = s.optJSONArray(i);
            if (p.optLong(0) <= target) best = p.optLong(idx);
        }
        if (best < 0) {
            JSONArray first = s.optJSONArray(0);
            if (now - first.optLong(0) >= hoursAgo * 3600_000L * 0.5) best = first.optLong(idx);   // at least half the window
        }
        return best;
    }

    static int[] series(JSONObject d, String key) {
        JSONArray s = d.optJSONObject("hist") != null ? d.optJSONObject("hist").optJSONArray(key) : null;
        if (s == null || s.length() < 2) return null;
        int[] out = new int[s.length()];
        for (int i = 0; i < s.length(); i++) out[i] = (int) Math.min(Integer.MAX_VALUE, s.optJSONArray(i).optLong(1));
        return out;
    }

    /** % change of a series over ~24h (falls back to the oldest point), NaN when unknown. */
    static double change(JSONObject d, String key, long current) {
        JSONArray s = d.optJSONObject("hist") != null ? d.optJSONObject("hist").optJSONArray(key) : null;
        long old = valueAgo(s, d.optLong("t"), 24, 1);
        if (old < 0 && s != null && s.length() >= 2) old = s.optJSONArray(0).optLong(1);
        if (old <= 0) return Double.NaN;
        return (current - old) * 100.0 / old;
    }

    // ------------------------------------------------------------------ movement

    private static void diff(Context c, JSONObject pg, JSONObject pG, JSONObject games, JSONObject groups, JSONObject hist,
                             long now, List<JSONObject> out) throws Exception {
        Set<String> followedGames = Prefs.watch(c);
        int th = Prefs.threshold(c);
        // groups: new / removed games, member swings
        for (Iterator<String> it = groups.keys(); it.hasNext(); ) {
            String s = it.next();
            JSONObject G = groups.getJSONObject(s);
            JSONObject old = pG != null ? pG.optJSONObject(s) : null;
            if (G.optBoolean("stale") || old == null || old.optJSONArray("games") == null) continue;
            Set<Long> before = new HashSet<>(), after = new HashSet<>();
            JSONArray a = old.optJSONArray("games"), b = G.optJSONArray("games");
            for (int i = 0; i < a.length(); i++) before.add(a.optLong(i));
            for (int i = 0; b != null && i < b.length(); i++) after.add(b.optLong(i));
            String gname = G.optString("name");
            for (long u : after) {
                if (before.contains(u)) continue;
                JSONObject g = games.optJSONObject(String.valueOf(u));
                if (g == null) continue;
                out.add(event(now, "new", "🆕 " + gname + " เปิดแมพใหม่: " + g.optString("name"),
                        g.optString("genre") + " · ตอนนี้ " + Ui.num(g.optLong("playing")) + " คนเล่น", "game:" + u, "G" + s));
            }
            int gone = 0;
            for (long u : before) if (!after.contains(u)) gone++;
            if (gone > 0 && cool(c, "Gg" + s, now, 24)) {
                out.add(event(now, "gone", "🔒 " + gname + " ซ่อน/ปิด " + gone + " แมพ",
                        "แมพไม่อยู่ในรายการสาธารณะของกลุ่มแล้ว", "group:" + s, "G" + s));
            }
            long m0 = old.optLong("members"), m1 = G.optLong("members");
            long prevDayMembers = valueAgo(hist.optJSONArray("G" + s), now, 24, 2);
            if (prevDayMembers > 0 && m0 > 0) {
                double pct = (m1 - prevDayMembers) * 100.0 / prevDayMembers;
                String key = "Gm" + s + (pct > 0 ? "u" : "d");
                if (Math.abs(pct) >= 5 && Math.abs(m1 - prevDayMembers) >= 200 && cool(c, key, now, 24)) {
                    out.add(event(now, "members", (pct > 0 ? "👥 " : "👋 ") + gname + " สมาชิก " + Ui.pct(pct) + " ใน 24 ชม.",
                            Ui.num(prevDayMembers) + " → " + Ui.num(m1) + " คน", "group:" + s, "G" + s));
                }
            }
            long p1 = G.optLong("playing");
            long p0 = valueAgo(hist.optJSONArray("G" + s), now, 24, 1);
            if (p0 >= 200) {
                double pct = (p1 - p0) * 100.0 / p0;
                String key = "Gp" + s + (pct > 0 ? "u" : "d");
                if (Math.abs(pct) >= th && cool(c, key, now, 6)) {
                    out.add(event(now, "swing", (pct > 0 ? "📈 " : "📉 ") + gname + " คนเล่นรวม " + Ui.pct(pct),
                            Ui.num(p0) + " → " + Ui.num(p1) + " คน · แมพหลัก " + G.optString("top"), "group:" + s, "G" + s));
                }
            }
        }
        // games: updates and player swings (followed games, plus every game of a followed group for updates)
        for (Iterator<String> it = games.keys(); it.hasNext(); ) {
            String k = it.next();
            JSONObject g = games.getJSONObject(k);
            JSONObject old = pg != null ? pg.optJSONObject(k) : null;
            if (g.optBoolean("stale") || old == null) continue;
            String owner = groupOf(groups, g.optLong("id"));
            String tag = owner != null ? "G" + owner : "g" + k;
            if (!g.optString("updated").equals(old.optString("updated")) && !old.optString("updated").isEmpty()) {
                if (cool(c, "u" + k, now, 6)) {
                    out.add(event(now, "update", "🛠 " + g.optString("name") + " อัปเดตเกม",
                            (owner != null ? groups.optJSONObject(owner).optString("name") + " · " : "") + Ui.num(g.optLong("playing")) + " คนเล่นตอนนี้",
                            "game:" + k, tag));
                }
            }
            if (!followedGames.contains(k) && owner == null) continue;
            long p1 = g.optLong("playing");
            long p0 = valueAgo(hist.optJSONArray("g" + k), now, 24, 1);
            if (p0 < 100) continue;
            double pct = (p1 - p0) * 100.0 / p0;
            boolean mine = owner == null || followedGames.contains(k) || p0 >= 1000;
            if (mine && Math.abs(pct) >= th && cool(c, "s" + k + (pct > 0 ? "u" : "d"), now, 6)) {
                out.add(event(now, "swing", (pct > 0 ? "📈 " : "📉 ") + g.optString("name") + " " + Ui.pct(pct) + " ใน 24 ชม.",
                        Ui.num(p0) + " → " + Ui.num(p1) + " คนเล่น", "game:" + k, tag));
            }
        }
    }

    private static boolean cool(Context c, String key, long now, int hours) {
        if (now - Prefs.lastAlert(c, "f" + key) < hours * 3600_000L) return false;
        Prefs.lastAlert(c, "f" + key, now);
        return true;
    }

    static String groupOf(JSONObject groups, long uni) {
        for (Iterator<String> it = groups.keys(); it.hasNext(); ) {
            String s = it.next();
            JSONArray ids = groups.optJSONObject(s).optJSONArray("games");
            for (int i = 0; ids != null && i < ids.length(); i++) if (ids.optLong(i) == uni) return s;
        }
        return null;
    }

    private static JSONObject event(long t, String kind, String title, String body, String link, String tag) throws Exception {
        return new JSONObject().put("t", t).put("kind", kind).put("title", title).put("body", body).put("link", link).put("tag", tag);
    }

    /** In-app link for an event / row: intel://game/<uni> or intel://group/<gid>. */
    static String link(String l) {
        if (l == null) return null;
        if (l.startsWith("game:")) return "intel://game/" + l.substring(5);
        if (l.startsWith("group:")) return "intel://group/" + l.substring(6);
        return null;
    }

    // ------------------------------------------------------------------ widget rows

    static List<Store.Row> rows(Context c, int mode, long gid) {
        JSONObject d = load(c);
        List<Store.Row> rows = new ArrayList<>();
        JSONObject games = d.optJSONObject("games"), groups = d.optJSONObject("groups");
        if (mode == M_TRENDS) {
            trends(c, rows, 25);
            return rows;
        }
        if (games == null) return rows;
        double thb = thb(c);
        List<JSONObject> gs = new ArrayList<>(), my = new ArrayList<>(), other = new ArrayList<>();
        for (String s : Prefs.watch(c)) if (games.optJSONObject(s) != null) gs.add(games.optJSONObject(s));
        for (Iterator<String> it = groups.keys(); it.hasNext(); ) {
            JSONObject G = groups.optJSONObject(it.next());
            (isMine(c, G.optLong("id")) ? my : other).add(G);
        }
        Collections.sort(gs, BY_PLAYING);
        Collections.sort(my, BY_PLAYING);
        Collections.sort(other, BY_PLAYING);
        pinFirst(c, gs, "g");
        pinFirst(c, other, "G");
        switch (mode) {
            case M_GAMES:
                addGames(c, d, rows, gs, thb, true);
                break;
            case M_GROUPS:
                for (JSONObject G : my) rows.add(groupRow(c, d, G, thb));
                for (JSONObject G : other) rows.add(groupRow(c, d, G, thb));
                break;
            case M_MINE:
                for (JSONObject G : my) {
                    rows.add(groupRow(c, d, G, thb));
                    addGames(c, d, rows, gamesOf(games, G), thb, false);
                }
                if (my.isEmpty()) rows.add(Store.section("ยังไม่ได้ทำเครื่องหมายกลุ่มของฉัน", "เปิดแอป › ติดตาม"));
                for (JSONObject G : my) addEvents(rows, d, "G" + G.optLong("id"), 6);
                if (rows.size() < 16) trends(c, rows, 16 - rows.size());   // fill the widget with what is hot right now
                break;
            case M_GROUP: {
                JSONObject G = groups.optJSONObject(String.valueOf(gid));
                if (G == null) { rows.add(Store.section("ยังไม่มีข้อมูลกลุ่มนี้", "แตะ ⟳")); break; }
                rows.add(groupRow(c, d, G, thb));
                List<JSONObject> list = gamesOf(games, G);
                rows.add(Store.section("แมพทั้งหมด", list.size() + " แมพ"));
                addGames(c, d, rows, list, thb, true);
                addEvents(rows, d, "G" + gid, 10);
                break;
            }
            case M_MOVES:
                addEvents(rows, d, null, 40);
                break;
            default:
                if (!my.isEmpty()) {
                    rows.add(Store.section("🏠 กลุ่มของฉัน", my.size() + " กลุ่ม"));
                    for (JSONObject G : my) rows.add(groupRow(c, d, G, thb));
                }
                if (!other.isEmpty()) {
                    rows.add(Store.section("👥 กลุ่มที่ติดตาม", other.size() + " กลุ่ม"));
                    for (JSONObject G : other) rows.add(groupRow(c, d, G, thb));
                }
                if (!gs.isEmpty()) {
                    rows.add(Store.section("★ แมพที่ติดตาม", gs.size() + " แมพ"));
                    addGames(c, d, rows, gs, thb, false);
                }
                addEvents(rows, d, null, 8);
                if (rows.size() < 16) trends(c, rows, 16 - rows.size());
        }
        return rows;
    }

    private static final java.util.Comparator<JSONObject> BY_PLAYING = (a, b) -> Long.compare(b.optLong("playing"), a.optLong("playing"));

    private static void pinFirst(Context c, List<JSONObject> list, String prefix) {
        List<JSONObject> pins = new ArrayList<>();
        for (JSONObject x : list) if (pinned(c, prefix + x.optLong("id"))) pins.add(x);
        list.removeAll(pins);
        list.addAll(0, pins);
    }

    static List<JSONObject> gamesOf(JSONObject games, JSONObject G) {
        List<JSONObject> out = new ArrayList<>();
        JSONArray ids = G.optJSONArray("games");
        for (int i = 0; ids != null && i < ids.length(); i++) {
            JSONObject g = games.optJSONObject(String.valueOf(ids.optLong(i)));
            if (g != null) out.add(g);
        }
        Collections.sort(out, BY_PLAYING);
        return out;
    }

    private static void addGames(Context c, JSONObject d, List<Store.Row> rows, List<JSONObject> list, double thb, boolean ranked) {
        int i = 0;
        for (JSONObject g : list) rows.add(gameRow(c, d, g, thb, ranked ? String.valueOf(++i) : ""));
    }

    static Store.Row gameRow(Context c, JSONObject d, JSONObject g, double thb, String rank) {
        long uni = g.optLong("id");
        Store.Row r = new Store.Row(Store.GAME, (pinned(c, "g" + uni) ? "📌 " : "") + g.optString("name"));
        r.rank = rank;
        r.sub = g.optString("genre") + (g.optInt("rating", -1) >= 0 ? " · 👍 " + g.optInt("rating") + "%" : "")
                + " · อัปเดต " + Ui.hours(g.optDouble("upd_h")) + "ก่อน";
        r.sub2 = "~฿" + Ui.num(g.optDouble("usd_d") * thb) + "/วัน · เข้าชม " + Ui.num(g.optLong("visits"));
        r.right = Ui.num(g.optLong("playing"));
        pill(r, change(d, "g" + uni, g.optLong("playing")), g.optDouble("age_d") < 14);
        r.series = series(d, "g" + uni);
        r.url = "intel://game/" + uni;
        return r;
    }

    static Store.Row groupRow(Context c, JSONObject d, JSONObject G, double thb) {
        long gid = G.optLong("id");
        String mark = isMine(c, gid) ? "🏠 " : (pinned(c, "G" + gid) ? "📌 " : "👥 ");
        Store.Row r = new Store.Row(Store.GAME, mark + G.optString("name") + (G.optBoolean("verified") ? " ✔" : ""));
        r.rank = "";
        JSONArray ids = G.optJSONArray("games");
        r.sub = (ids != null ? ids.length() : 0) + " แมพ · สมาชิก " + Ui.num(G.optLong("members"))
                + (G.optInt("new30") > 0 ? " · ใหม่ " + G.optInt("new30") : "");
        r.sub2 = "~฿" + Ui.num(G.optDouble("usd_d") * thb) + "/วัน" + (G.optString("top").isEmpty() ? "" : " · " + G.optString("top"));
        r.right = Ui.num(G.optLong("playing"));
        pill(r, change(d, "G" + gid, G.optLong("playing")), false);
        r.series = series(d, "G" + gid);
        r.url = "intel://group/" + gid;
        return r;
    }

    private static void pill(Store.Row r, double pct, boolean isNew) {
        if (!Double.isNaN(pct)) {
            r.pill = Store.pct(pct);
            r.pillStyle = pct > 0.05 ? Store.P_UP : (pct < -0.05 ? Store.P_DOWN : Store.P_FLAT);
        } else {
            r.pill = isNew ? "ใหม่" : "เริ่มเก็บ";
            r.pillStyle = isNew ? Store.P_WARN : Store.P_FLAT;
        }
    }

    private static void addEvents(List<Store.Row> rows, JSONObject d, String tag, int max) {
        JSONArray ev = d.optJSONArray("events");
        List<Store.Row> out = new ArrayList<>();
        for (int i = ev != null ? ev.length() - 1 : -1; i >= 0 && out.size() < max; i--) {
            JSONObject e = ev.optJSONObject(i);
            if (tag != null && !tag.equals(e.optString("tag"))) continue;
            Store.Row r = new Store.Row(Store.ITEM, e.optString("title"));
            r.sub = e.optString("body");
            r.pill = Ui.hours((System.currentTimeMillis() - e.optLong("t")) / 3600_000.0);
            r.dot = e.optString("title").startsWith("📉") || e.optString("title").startsWith("🔒") ? 0 : 1;
            r.url = link(e.optString("link"));
            out.add(r);
        }
        if (out.isEmpty() && max >= 20) {
            rows.add(Store.section("ยังไม่มีความเคลื่อนไหว", "เก็บเทียบทุกรอบอัปเดต"));
            return;
        }
        if (out.isEmpty()) return;
        rows.add(Store.section("⚡ ความเคลื่อนไหว", out.size() + " รายการ"));
        rows.addAll(out);
    }

    private static void trends(Context c, List<Store.Row> rows, int max) {
        JSONObject app = AppStore.load(c);
        JSONArray g = app != null ? app.optJSONArray("games") : null;
        if (g == null) { rows.add(Store.section("ยังไม่มีข้อมูลตลาด", "แตะ ⟳")); return; }
        List<JSONObject> list = new ArrayList<>();
        for (int i = 0; i < g.length(); i++) list.add(g.optJSONObject(i));
        Collections.sort(list, (a, b) -> Double.compare(b.optDouble("mom"), a.optDouble("mom")));
        double thb = thb(c);
        rows.add(Store.section("🔥 แมพมาแรงตอนนี้", "จาก " + g.length() + " เกมในชาร์ต"));
        for (int i = 0; i < Math.min(Math.max(max, 3), list.size()); i++) {
            JSONObject x = list.get(i);
            Store.Row r = new Store.Row(Store.GAME, (Prefs.watching(c, x.optLong("id")) ? "★ " : "") + x.optString("name"));
            r.rank = String.valueOf(i + 1);
            r.sub = x.optString("genre") + " · 👍 " + x.optInt("rating") + "% · " + x.optString("creator");
            double rev = MainActivity.rev(x);
            r.sub2 = rev > 0 ? "~฿" + Ui.num(rev * thb) + "/วัน" : "";
            r.right = Ui.num(x.optDouble("n"));
            double p = x.has("pct24") && !x.isNull("pct24") ? x.optDouble("pct24")
                    : (x.has("pct6") && !x.isNull("pct6") ? x.optDouble("pct6") : Double.NaN);
            r.series = Store.ints(x.optJSONArray("s"));
            if (Double.isNaN(p) && r.series != null && r.series.length >= 2 && r.series[0] > 0) {
                p = (r.series[r.series.length - 1] - r.series[0]) * 100.0 / r.series[0];   // change over the charted window
            }
            pill(r, p, x.optDouble("age_d") < 14);
            r.forecast = Store.fc(x.optJSONObject("fc"));
            r.url = "intel://game/" + x.optLong("id");
            rows.add(r);
        }
    }

    // ------------------------------------------------------------------ io

    private static String read(InputStream in) throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] b = new byte[16384];
        int n;
        while ((n = in.read(b)) > 0) buf.write(b, 0, n);
        return new String(buf.toByteArray(), StandardCharsets.UTF_8);
    }

    static String fmtTime(long t) {
        return new java.text.SimpleDateFormat("d/M HH:mm", new Locale("th", "TH")).format(new java.util.Date(t));
    }
}
