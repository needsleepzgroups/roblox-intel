package com.needsleep.robloxintel;

import android.content.Context;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Full dataset (docs/app.json) for the in-app screens, cached on disk. */
final class AppStore {
    static final String FILE = "app.json";
    private static JSONObject mem;
    private static long memStamp;

    private AppStore() {}

    static String url(Context ctx) {
        return ctx.getString(R.string.data_url).replace("widget.json", "app.json");
    }

    static void download(Context ctx) throws Exception {
        URL url = new URL(url(ctx) + "?t=" + System.currentTimeMillis() / 60000);
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("Cache-Control", "no-cache");
        try {
            if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
            String body = read(c.getInputStream());
            new JSONObject(body);
            File tmp = new File(ctx.getFilesDir(), FILE + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(new File(ctx.getFilesDir(), FILE))) throw new Exception("cache write failed");
            mem = null;
        } finally {
            c.disconnect();
        }
    }

    static synchronized JSONObject load(Context ctx) {
        File f = new File(ctx.getFilesDir(), FILE);
        if (!f.exists()) return null;
        if (mem != null && memStamp == f.lastModified()) return mem;
        try (FileInputStream in = new FileInputStream(f)) {
            mem = new JSONObject(read(in));
            memStamp = f.lastModified();
            return mem;
        } catch (Exception e) {
            return null;
        }
    }

    static long cacheAgeMinutes(Context ctx) {
        File f = new File(ctx.getFilesDir(), FILE);
        return f.exists() ? (System.currentTimeMillis() - f.lastModified()) / 60000 : -1;
    }

    static void clear(Context ctx) {
        new File(ctx.getFilesDir(), FILE).delete();
        new File(ctx.getFilesDir(), Store.FILE).delete();
        mem = null;
    }

    private static String read(InputStream in) throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] b = new byte[16384];
        int n;
        while ((n = in.read(b)) > 0) buf.write(b, 0, n);
        return new String(buf.toByteArray(), StandardCharsets.UTF_8);
    }
}
