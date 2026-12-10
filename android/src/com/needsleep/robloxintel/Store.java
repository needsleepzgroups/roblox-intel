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

    static final class Row {
        final boolean section;
        final String title, right, sub, url;

        Row(boolean section, String title, String right, String sub, String url) {
            this.section = section;
            this.title = title;
            this.right = right;
            this.sub = sub;
            this.url = url;
        }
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

    static List<Row> rows(JSONObject d) {
        List<Row> rows = new ArrayList<>();
        if (d == null) return rows;
        JSONArray ins = d.optJSONArray("insights");
        if (ins != null && ins.length() > 0) {
            rows.add(new Row(true, "🧠 สรุปวิเคราะห์", "", "", null));
            for (int i = 0; i < ins.length(); i++) rows.add(new Row(false, ins.optString(i), "", "", null));
        }
        JSONArray rising = d.optJSONArray("rising");
        if (rising != null && rising.length() > 0) {
            rows.add(new Row(true, "📈 แมพกำลังขึ้น", "", "", null));
            addGames(rows, rising);
        }
        JSONArray falling = d.optJSONArray("falling");
        String note = d.optString("note", "");
        if (falling != null && falling.length() > 0) {
            rows.add(new Row(true, "📉 แมพกำลังลง", "", "", null));
            addGames(rows, falling);
        } else if (!note.isEmpty()) {
            rows.add(new Row(true, "📉 แมพกำลังลง", "", "", null));
            rows.add(new Row(false, note, "", "", null));
        }
        JSONArray genres = d.optJSONArray("genres");
        if (genres != null && genres.length() > 0) {
            rows.add(new Row(true, "🎮 แนวเกมที่ฮิต", "", "", null));
            for (int i = 0; i < genres.length(); i++) {
                JSONObject g = genres.optJSONObject(i);
                String delta = g.optString("d", "");
                String right = g.optString("share") + (delta.isEmpty() ? "" : " (" + delta + ")");
                rows.add(new Row(false, g.optString("g"), right,
                        "เกมใหม่ " + g.optInt("new") + " จาก " + g.optInt("n") + " เกมในชาร์ต", null));
            }
            JSONArray words = d.optJSONArray("words");
            if (words != null && words.length() > 0) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < words.length(); i++) sb.append(i == 0 ? "" : " · ").append(words.optString(i));
                rows.add(new Row(false, "🔤 คำในชื่อเกมที่ฮิต", "", sb.toString(), null));
            }
        }
        JSONArray news = d.optJSONArray("news");
        if (news != null && news.length() > 0) {
            rows.add(new Row(true, "📢 ข่าวนักพัฒนา", "", "", null));
            for (int i = 0; i < news.length(); i++) {
                JSONObject n = news.optJSONObject(i);
                String heat = n.optString("heat");
                rows.add(new Row(false, (heat.isEmpty() ? "" : heat + " ") + n.optString("t"), n.optString("age"),
                        n.optString("why"), n.optString("url", null)));
            }
        }
        JSONArray issues = d.optJSONArray("issues");
        if (issues != null && issues.length() > 0) {
            rows.add(new Row(true, "🐞 ปัญหาที่ dev เจอ", "", "", null));
            for (int i = 0; i < issues.length(); i++) {
                JSONObject s = issues.optJSONObject(i);
                rows.add(new Row(false, s.optString("t"), s.optString("sev"),
                        s.optInt("n") + " กระทู้ · " + s.optString("ex"), s.optString("url", null)));
            }
        }
        return rows;
    }

    private static void addGames(List<Row> rows, JSONArray arr) {
        for (int i = 0; i < arr.length(); i++) {
            JSONObject g = arr.optJSONObject(i);
            long place = g.optLong("place", 0);
            rows.add(new Row(false, g.optString("tag") + " " + g.optString("name"), "👥 " + g.optString("playing"),
                    g.optString("genre") + " · " + g.optString("change") + " · 👍 " + g.optString("rating"),
                    place > 0 ? "https://www.roblox.com/games/" + place : null));
        }
    }
}
