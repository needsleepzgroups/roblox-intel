package com.needsleep.robloxintel;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Downloads widget.json, caches it on disk, and flattens it into display rows. */
final class Store {
    static final String FILE = "widget.json";

    static final int SECTION = 0, INSIGHT = 1, GAME = 2, GENRE = 3, ITEM = 4;
    static final int P_FLAT = 0, P_UP = 1, P_DOWN = 2, P_WARN = 3;

    static final class Row {
        final int type;
        String title = "", sub = "", sub2 = "", right = "", pill = "", icon = "", rank = "", url;
        int pillStyle = P_FLAT, progress = -1, dot = 0;
        int[] series;
        long[] forecast;

        Row(int type, String title) {
            this.type = type;
            this.title = title;
        }

        boolean section() { return type == SECTION; }
    }

    static Row section(String title, String tag) {
        Row r = new Row(SECTION, title);
        r.right = tag;
        return r;
    }
    private Store() {}

    static String download(Context ctx) throws Exception {
        URL url = new URL(ctx.getString(R.string.data_url) + "?t=" + System.currentTimeMillis() / 60000);
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setRequestProperty("Cache-Control", "no-cache");
        try {
            if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
            String body = read(c.getInputStream());
            new JSONObject(body); // validate before replacing the cache
            try (FileOutputStream out = new FileOutputStream(new File(ctx.getFilesDir(), FILE))) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
            return body;
        } finally {
            c.disconnect();
        }
    }

    static JSONObject load(Context ctx) {
        File f = new File(ctx.getFilesDir(), FILE);
        if (!f.exists()) return null;
        try (FileInputStream in = new FileInputStream(f)) {
            return new JSONObject(read(in));
        } catch (Exception e) {
            return null;
        }
    }

    private static String read(InputStream in) throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while ((n = in.read(b)) > 0) buf.write(b, 0, n);
        return new String(buf.toByteArray(), StandardCharsets.UTF_8);
    }

    static String pct(double v) {
        return (v >= 0 ? "+" : "−") + (Math.abs(v) >= 100 ? String.valueOf(Math.round(Math.abs(v)))
                : String.format(java.util.Locale.US, "%.1f", Math.abs(v))) + "%";
    }

    static String pct0(double v) {
        return (v >= 0 ? "+" : "−") + Math.round(Math.abs(v)) + "%";
    }

    static int[] ints(JSONArray a) {
        if (a == null) return null;
        int[] v = new int[a.length()];
        for (int i = 0; i < v.length; i++) v[i] = a.optInt(i);
        return v;
    }

    static long[] fc(JSONObject f) {
        if (f == null) return null;
        return new long[]{f.optLong("pv"), f.optLong("lo"), f.optLong("hi")};
    }

    /** Leading emoji (if any) and the rest of an insight line. */
    static String[] splitIcon(String s) {
        int sp = s.indexOf(' ');
        if (sp > 0 && sp <= 4 && !Character.isLetterOrDigit(s.codePointAt(0))) {
            return new String[]{s.substring(0, sp), s.substring(sp + 1)};
        }
        return new String[]{"•", s};
    }

    static List<Row> rows(JSONObject d, android.content.Context ctx) {
        List<Row> rows = new ArrayList<>();
        if (d == null) return rows;
        if (ctx != null) {
            try {
                d = new JSONObject(d.toString());
            } catch (Exception e) {
                return rows;
            }
            if (!Prefs.on(ctx, Prefs.W_AI)) d.remove("ai");
            if (!Prefs.on(ctx, Prefs.W_INSIGHTS)) d.remove("insights");
            if (!Prefs.on(ctx, Prefs.W_FALLING)) { d.remove("falling"); d.remove("note"); }
            if (!Prefs.on(ctx, Prefs.W_GENRES)) { d.remove("genres"); d.remove("words"); }
            if (!Prefs.on(ctx, Prefs.W_NEWS)) d.remove("news");
            if (!Prefs.on(ctx, Prefs.W_ISSUES)) d.remove("issues");
        }
        JSONObject ai = d.optJSONObject("ai");
        if (ai != null) {
            String model = ai.optString("model", "");
            int slash = model.indexOf('/');
            model = (slash >= 0 ? model.substring(slash + 1) : model).replace(":free", "");
            rows.add(section("มุมมอง AI", ("AI · " + model).toUpperCase(java.util.Locale.US)));
            addAi(rows, "🤖", ai.optString("summary"));
            addAi(rows, "🔭", ai.optString("outlook"));
            JSONArray mv = ai.optJSONArray("movers");
            for (int i = 0; mv != null && i < mv.length(); i++) {
                JSONObject m = mv.optJSONObject(i);
                addAi(rows, "🎯", m.optString("name") + ": " + m.optString("why"));
            }
            JSONArray tr = ai.optJSONArray("trends");
            for (int i = 0; tr != null && i < tr.length(); i++) addAi(rows, "💡", tr.optString(i));
            JSONArray w = ai.optJSONArray("watch");
            for (int i = 0; w != null && i < w.length(); i++) addAi(rows, "👀", w.optString(i));
            double age = ai.optDouble("age_h", 0);
            addAi(rows, "ⓘ", "AI วิเคราะห์จากข้อมูลด้านล่าง"
                    + (age >= 1 ? " เมื่อ " + Math.round(age) + " ชม.ก่อน" : "") + " · อาจคลาดเคลื่อน ควรตรวจสอบก่อนตัดสินใจ");
        }
        JSONObject tldr = ai != null ? ai.optJSONObject("news") : null;
        JSONArray rising = d.optJSONArray("rising");
        if (rising != null && rising.length() > 0) {
            rows.add(section("แมพกำลังขึ้น", "TOP GAINERS"));
            addGames(rows, rising);
        }
        JSONArray falling = d.optJSONArray("falling");
        String note = d.optString("note", "");
        if (falling != null && falling.length() > 0) {
            rows.add(section("แมพกำลังลง", "TOP LOSERS"));
            addGames(rows, falling);
        } else if (!note.isEmpty()) {
            rows.add(section("แมพกำลังลง", "TOP LOSERS"));
            Row r = new Row(INSIGHT, splitIcon(note)[1]);
            r.icon = "⏳";
            rows.add(r);
        }
        JSONArray ins = d.optJSONArray("insights");
        if (ins != null && ins.length() > 0) {
            rows.add(section("บทวิเคราะห์", "INSIGHTS"));
            for (int i = 0; i < ins.length(); i++) {
                String[] p = splitIcon(ins.optString(i));
                Row r = new Row(INSIGHT, p[1]);
                r.icon = p[0];
                rows.add(r);
            }
        }
        JSONArray genres = d.optJSONArray("genres");
        if (genres != null && genres.length() > 0) {
            rows.add(section("ส่วนแบ่งตามแนวเกม", "MARKET SHARE"));
            double top = 1;
            for (int i = 0; i < genres.length(); i++) top = Math.max(top, genres.optJSONObject(i).optDouble("sv", 0));
            for (int i = 0; i < genres.length(); i++) {
                JSONObject g = genres.optJSONObject(i);
                Row r = new Row(GENRE, g.optString("g"));
                r.right = g.optString("share");
                r.progress = (int) Math.round(g.optDouble("sv", 0) / top * 100);
                String delta = g.optString("d", "");
                if (!delta.isEmpty()) {
                    double dv = Double.parseDouble(delta);
                    r.pill = (dv >= 0 ? "▲ " : "▼ ") + String.format(java.util.Locale.US, "%.1f", Math.abs(dv)) + " จุด";
                    r.pillStyle = dv > 0.05 ? P_UP : (dv < -0.05 ? P_DOWN : P_FLAT);
                }
                int n = g.optInt("n"), nw = g.optInt("new");
                r.sub = n + " เกมในชาร์ต · เกมใหม่ " + Math.round(nw * 100.0 / Math.max(n, 1)) + "%";
                rows.add(r);
            }
            JSONArray words = d.optJSONArray("words");
            if (words != null && words.length() > 0) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < words.length(); i++) sb.append(i == 0 ? "" : "  ·  ").append(words.optString(i));
                Row r = new Row(INSIGHT, "คำในชื่อเกมที่มาแรง: " + sb);
                r.icon = "🔤";
                rows.add(r);
            }
        }
        JSONArray news = d.optJSONArray("news");
        if (news != null && news.length() > 0) {
            rows.add(section("ข่าวนักพัฒนา", "DEV NEWS"));
            for (int i = 0; i < news.length(); i++) {
                JSONObject n = news.optJSONObject(i);
                Row r = new Row(ITEM, n.optString("t"));
                String sum = tldr != null ? tldr.optString(String.valueOf(i), "") : "";
                r.sub = sum.isEmpty() ? n.optString("why") : "🤖 " + sum;
                r.pill = n.optString("age");
                r.dot = n.optString("heat").isEmpty() ? 2 : 1;
                r.url = n.optString("url", null);
                rows.add(r);
            }
        }
        JSONArray issues = d.optJSONArray("issues");
        if (issues != null && issues.length() > 0) {
            rows.add(section("ปัญหาที่ dev เจอ", "ISSUES"));
            for (int i = 0; i < issues.length(); i++) {
                JSONObject s = issues.optJSONObject(i);
                Row r = new Row(ITEM, s.optString("t"));
                String sev = s.optString("sev");
                r.pill = sev.replaceAll("^[^\\p{L}]+", "").trim();
                r.pillStyle = sev.contains("🔴") ? P_DOWN : (sev.contains("🟠") ? P_WARN : P_FLAT);
                r.dot = sev.contains("🔴") || sev.contains("🟠") ? 1 : 2;
                r.sub = s.optInt("n") + " กระทู้ · " + s.optString("ex");
                r.url = s.optString("url", null);
                rows.add(r);
            }
        }
        return rows;
    }

    private static void addAi(List<Row> rows, String icon, String text) {
        if (text == null || text.trim().isEmpty()) return;
        Row r = new Row(INSIGHT, text.trim());
        r.icon = icon;
        rows.add(r);
    }

    private static void addGames(List<Row> rows, JSONArray arr) {
        for (int i = 0; i < arr.length(); i++) {
            JSONObject g = arr.optJSONObject(i);
            Row r = new Row(GAME, g.optString("name"));
            r.rank = String.valueOf(i + 1);
            r.right = g.optString("playing");
            r.sub = g.optString("genre") + " · 👍 " + g.optString("rating");
            r.series = ints(g.optJSONArray("s"));
            JSONObject f = g.optJSONObject("fc");
            r.forecast = fc(f);
            if (f != null) {
                r.sub2 = "คาด " + f.optString("p") + " (" + pct0(f.optDouble("pct")) + ") · ขึ้นต่อ " + f.optInt("up") + "%";
            } else {
                r.sub2 = g.optString("change");
            }
            if (!g.isNull("pct") && g.has("pct")) {
                double p = g.optDouble("pct");
                r.pill = pct(p);
                r.pillStyle = p >= 0 ? P_UP : P_DOWN;
            } else {
                String t = g.optString("trend", "flat");
                r.pill = "up".equals(t) ? "▲ มาแรง" : ("down".equals(t) ? "▼ อ่อนตัว" : "ทรงตัว");
                r.pillStyle = "up".equals(t) ? P_UP : ("down".equals(t) ? P_DOWN : P_FLAT);
            }
            long place = g.optLong("place", 0);
            r.url = place > 0 ? "https://www.roblox.com/games/" + place : null;
            rows.add(r);
        }
    }
}