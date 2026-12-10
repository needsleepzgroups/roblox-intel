package com.needsleep.robloxintel;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;

/** Install results from PackageInstaller, plus the "this app was just updated" broadcast. */
public class UpdateReceiver extends BroadcastReceiver {
    private static final int NOTE = 401000;

    @Override
    public void onReceive(Context c, Intent i) {
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(i.getAction())) {
            IntelWidget.schedule(c);
            IntelWidget.render(c, false);
            FollowWidget.render(c);
            Prefs.str(c, Updater.ERR, "");
            Alerts.post(c, NOTE, "✅ อัปเดต Roblox Intel เป็น " + Updater.installedName(c) + " แล้ว", "เปิดแอปเพื่อดูสิ่งที่เพิ่มเข้ามา", null);
            return;
        }
        if (!Updater.ACTION_STATUS.equals(i.getAction())) return;
        int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999);
        String msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = Build.VERSION.SDK_INT >= 33
                    ? i.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class)
                    : i.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm == null) return;
            confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (MainActivity.visible) {
                try {
                    c.startActivity(confirm);
                    return;
                } catch (Exception ignored) {
                    // fall back to a notification
                }
            }
            PendingIntent pi = PendingIntent.getActivity(c, NOTE, confirm, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Alerts.postIntent(c, NOTE, "🆕 แตะเพื่อติดตั้งอัปเดต Roblox Intel", "Android ขอให้ยืนยันการติดตั้งครั้งนี้ (ครั้งต่อไปจะติดตั้งเองได้)", pi);
        } else if (st != PackageInstaller.STATUS_SUCCESS) {
            boolean blocked = st == PackageInstaller.STATUS_FAILURE_BLOCKED
                    || (msg != null && msg.contains("VERIFICATION_FAILURE"));
            String err = blocked ? Updater.BLOCKED : "ติดตั้งไม่สำเร็จ (" + st + ")" + (msg != null ? ": " + msg : "");
            Prefs.str(c, Updater.ERR, err);
            if (st != PackageInstaller.STATUS_FAILURE_ABORTED) {
                Alerts.post(c, NOTE, blocked ? "Play Protect บล็อกอัปเดต Roblox Intel" : "อัปเดต Roblox Intel ไม่สำเร็จ",
                        blocked ? "แตะเพื่อดูวิธีติดตั้ง" : err, "intel://update");
            }
        }
    }
}
