package com.needsleep.robloxintel;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.os.Build;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * Self-update from GitHub: docs/version.json names the newest APK (a GitHub Release asset) and its
 * SHA-256. The APK is downloaded, verified, and handed to PackageInstaller. Android only accepts it
 * when it is signed with the same key as the installed app. Once this app is the installer of
 * record (after its first self-update), Android 12+ installs later updates without asking.
 */
final class Updater {
    static final String AUTO = "auto_update";
    static final String ACTION_STATUS = "com.needsleep.robloxintel.INSTALL_STATUS";
    private static final String JSON = "upd_json", CHECKED = "upd_checked", NOTIFIED = "upd_notified";
    static final String ERR = "upd_err";
    /** Shown when Google Play Protect refuses the self-install (it does this for sideloaded apps that install APKs). */
    static final String BLOCKED = "Google Play Protect บล็อกการติดตั้ง\n"
            + "วิธีแก้ (เลือกอย่างใดอย่างหนึ่ง):\n"
            + "1. กดอัปเดตอีกครั้ง พอ Play Protect เตือน ให้แตะ \"รายละเอียดเพิ่มเติม\" แล้ว \"ยืนยันว่าจะติดตั้ง\"\n"
            + "2. เสียบสาย USB กับคอม แล้วรัน update-phones.ps1 (ลงให้ทุกเครื่องพร้อมกัน)";
    private static final java.util.concurrent.atomic.AtomicBoolean BUSY = new java.util.concurrent.atomic.AtomicBoolean();
    private static final String TRIED = "upd_tried", TRIED_AT = "upd_tried_at";

    private Updater() {}

    static String url(Context c) { return c.getString(R.string.update_url); }

    static long installed(Context c) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    static String installedName(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "";
        }
    }

    static JSONObject cached(Context c) {
        String s = Prefs.str(c, JSON);
        try {
            return s.isEmpty() ? null : new JSONObject(s);
        } catch (Exception e) {
            return null;
        }
    }

    /** The newer version we know about, or null. */
    static JSONObject available(Context c) {
        JSONObject v = cached(c);
        return v != null && v.optLong("code") > installed(c) ? v : null;
    }

    static boolean due(Context c, double hours) {
        return System.currentTimeMillis() - Prefs.sp(c).getLong(CHECKED, 0) > hours * 3600_000L;
    }

    static long checkedAt(Context c) { return Prefs.sp(c).getLong(CHECKED, 0); }

    static boolean busy() { return BUSY.get(); }

    static JSONObject check(Context c) throws Exception {
        String u = url(c);
        JSONObject v = Lookup.get(u + (u.contains("?") ? "&" : "?") + "t=" + System.currentTimeMillis() / 60000);
        if (v.optLong("code") <= 0 || v.optString("url").isEmpty()) throw new Exception("version.json ไม่ถูกต้อง");
        Prefs.str(c, JSON, v.toString());
        Prefs.sp(c).edit().putLong(CHECKED, System.currentTimeMillis()).apply();
        return v;
    }

    static boolean canInstall(Context c) {
        return c.getPackageManager().canRequestPackageInstalls();
    }

    /** Downloads the APK into the cache and verifies size + SHA-256 from version.json. */
    static File download(Context c, JSONObject v) throws Exception {
        File dir = new File(c.getCacheDir(), "update");
        if (!dir.exists() && !dir.mkdirs()) throw new Exception("สร้างโฟลเดอร์ดาวน์โหลดไม่ได้");
        File[] old = dir.listFiles();
        for (int i = 0; old != null && i < old.length; i++) old[i].delete();
        File out = new File(dir, "RobloxIntel-" + v.optLong("code") + ".apk");
        HttpURLConnection con = (HttpURLConnection) new URL(v.getString("url")).openConnection();
        con.setInstanceFollowRedirects(true);
        con.setConnectTimeout(15000);
        con.setReadTimeout(60000);
        con.setRequestProperty("User-Agent", "roblox-intel-updater");
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        long size = 0;
        try {
            if (con.getResponseCode() != 200) throw new Exception("ดาวน์โหลดไม่สำเร็จ HTTP " + con.getResponseCode());
            try (InputStream in = con.getInputStream(); OutputStream o = new FileOutputStream(out)) {
                byte[] b = new byte[32768];
                int n;
                while ((n = in.read(b)) > 0) {
                    o.write(b, 0, n);
                    md.update(b, 0, n);
                    size += n;
                }
            }
        } finally {
            con.disconnect();
        }
        StringBuilder hex = new StringBuilder();
        for (byte x : md.digest()) hex.append(String.format(Locale.US, "%02x", x));
        long want = v.optLong("size", -1);
        String sha = v.optString("sha256").toLowerCase(Locale.US);
        if ((want > 0 && want != size) || (!sha.isEmpty() && !sha.equals(hex.toString()))) {
            out.delete();
            throw new Exception("ไฟล์อัปเดตไม่ตรงกับ checksum (อาจดาวน์โหลดไม่ครบ)");
        }
        if (sha.isEmpty()) {
            out.delete();
            throw new Exception("version.json ไม่มี sha256 จึงไม่ติดตั้ง");
        }
        return out;
    }

    static void install(Context c, File apk) throws Exception {
        PackageInstaller pi = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        sp.setAppPackageName(c.getPackageName());
        sp.setSize(apk.length());
        if (Build.VERSION.SDK_INT >= 31) sp.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        int id = pi.createSession(sp);
        boolean committed = false;
        try (PackageInstaller.Session s = pi.openSession(id)) {
            try (OutputStream o = s.openWrite("base.apk", 0, apk.length()); InputStream in = new FileInputStream(apk)) {
                byte[] b = new byte[65536];
                int n;
                while ((n = in.read(b)) > 0) o.write(b, 0, n);
                s.fsync(o);
            }
            Intent i = new Intent(c, UpdateReceiver.class).setAction(ACTION_STATUS);
            PendingIntent p = PendingIntent.getBroadcast(c, id, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
            s.commit(p.getIntentSender());
            committed = true;
        } finally {
            if (!committed) {
                try {
                    pi.abandonSession(id);   // do not leave a half-written session behind
                } catch (Exception ignored) {
                    // already gone
                }
            }
        }
    }

    /** Check + download + install. Throws with a readable message on failure. */
    static String updateNow(Context c, boolean force) throws Exception {
        if (!BUSY.compareAndSet(false, true)) return "กำลังอัปเดตอยู่แล้ว";
        try {
            JSONObject v = check(c);
            if (v.optLong("code") <= installed(c)) return "ใช้เวอร์ชันล่าสุดอยู่แล้ว (" + installedName(c) + ")";
            Prefs.sp(c).edit().putLong(TRIED, v.optLong("code")).putLong(TRIED_AT, System.currentTimeMillis()).apply();
            File f = download(c, v);
            install(c, f);
            Prefs.str(c, ERR, "");
            return "กำลังติดตั้ง " + v.optString("name") + "…";
        } catch (Exception e) {
            Prefs.str(c, ERR, e.getMessage() != null ? e.getMessage() : e.toString());
            throw e;
        } finally {
            BUSY.set(false);
        }
    }

    /** From the background job: throttled check; installs on its own when auto-update is on. */
    static void background(Context c) {
        if (!due(c, 6)) {
            JSONObject v = available(c);
            if (v == null || !Prefs.on(c, AUTO)) return;
        }
        try {
            JSONObject v = check(c);
            if (v.optLong("code") <= installed(c)) return;
            // one automatic attempt per version a day: a pending confirmation or a failed install is not retried on every job
            boolean triedRecently = Prefs.sp(c).getLong(TRIED, 0) == v.optLong("code")
                    && System.currentTimeMillis() - Prefs.sp(c).getLong(TRIED_AT, 0) < 24 * 3600_000L;
            if (Prefs.on(c, AUTO) && !triedRecently && canInstall(c)) updateNow(c, false);
            else notifyAvailable(c, v);
        } catch (Exception e) {
            JSONObject v = available(c);
            if (v != null) notifyAvailable(c, v);
        }
    }

    static void notifyAvailable(Context c, JSONObject v) {
        if (Prefs.sp(c).getLong(NOTIFIED, 0) == v.optLong("code")) return;
        Prefs.sp(c).edit().putLong(NOTIFIED, v.optLong("code")).apply();
        Alerts.post(c, 400000, "🆕 Roblox Intel " + v.optString("name") + " พร้อมอัปเดต",
                notes(v) + "\nแตะเพื่อเปิดแอปแล้วกดอัปเดต", "intel://update");
    }

    static String notes(JSONObject v) {
        org.json.JSONArray n = v.optJSONArray("notes");
        if (n == null) return v.optString("notes");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n.length(); i++) sb.append(i == 0 ? "" : "\n").append("• ").append(n.optString(i));
        return sb.toString();
    }
}
