package com.needsleep.robloxintel;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

/**
 * Opens a link tapped in the widget list. The list's PendingIntent template must be
 * mutable (rows fill in the URL), and Android 14+ rejects mutable PendingIntents that
 * wrap an implicit intent, so the template targets this activity explicitly.
 */
public class LinkActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Uri uri = getIntent() != null ? getIntent().getData() : null;
        String scheme = uri != null ? uri.getScheme() : null;
        if ("https".equals(scheme) || "http".equals(scheme) || "roblox".equals(scheme)) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception ignored) {
                startActivity(new Intent(this, MainActivity.class));
            }
        } else if ("intel".equals(scheme)) {          // in-app pages: intel://game/<id>, intel://group/<id>
            startActivity(new Intent(this, MainActivity.class).setData(uri)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        } else {
            startActivity(new Intent(this, MainActivity.class));
        }
        finish();
    }
}
