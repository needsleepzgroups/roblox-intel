package com.needsleep.robloxintel;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/** Tiny view toolkit for the code-built UI. */
final class Ui {
    static final int BG = 0xFF0B0E14, CARD = 0xFF141924, CARD2 = 0xFF1A2030, STROKE = 0xFF222A3A,
            TEXT = 0xFFF4F5F8, MUTED = 0xFF8B93A7, DIM = 0xFF5C6478, ACCENT = 0xFF00E5FF,
            UP = 0xFF16C784, DOWN = 0xFFEA3943, WARN = 0xFFF5A524;

    private Ui() {}

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable round(int fill, float radiusDp, int stroke, Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(c, radiusDp));
        if (stroke != 0) g.setStroke(Math.max(1, dp(c, 1)), stroke);
        return g;
    }

    static TextView text(Context c, CharSequence s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setLineSpacing(dp(c, 1), 1f);
        return t;
    }

    static LinearLayout col(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static LinearLayout card(Context c) {
        LinearLayout l = col(c);
        l.setBackground(round(CARD, 18, STROKE, c));
        int p = dp(c, 14);
        l.setPadding(p, p, p, p);
        return l;
    }

    static LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    static LinearLayout.LayoutParams matchWrap(Context c, float topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(c, topDp);
        return p;
    }

    static LinearLayout.LayoutParams weight(float w) {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w);
    }

    static TextView pill(Context c, String s, int color) {
        TextView t = text(c, s, 11, color, true);
        t.setBackground(round((color & 0x00FFFFFF) | 0x24000000, 8, 0, c));
        t.setPadding(dp(c, 7), dp(c, 2), dp(c, 7), dp(c, 2));
        t.setSingleLine(true);
        return t;
    }

    static TextView chip(Context c, String s, boolean selected, View.OnClickListener click) {
        TextView t = text(c, s, 12.5f, selected ? BG : TEXT, selected);
        t.setBackground(round(selected ? ACCENT : CARD2, 16, selected ? 0 : STROKE, c));
        t.setPadding(dp(c, 12), dp(c, 6), dp(c, 12), dp(c, 6));
        t.setSingleLine(true);
        t.setOnClickListener(click);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        p.rightMargin = dp(c, 6);
        t.setLayoutParams(p);
        return t;
    }

    static HorizontalScrollView chips(Context c, LinearLayout inner) {
        HorizontalScrollView h = new HorizontalScrollView(c);
        h.setHorizontalScrollBarEnabled(false);
        h.addView(inner);
        return h;
    }

    static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(STROKE);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 1)));
        p.topMargin = dp(c, 10);
        p.bottomMargin = dp(c, 10);
        v.setLayoutParams(p);
        return v;
    }

    static TextView sectionTitle(Context c, String title, String tag) {
        TextView t = text(c, tag == null || tag.isEmpty() ? title : title + "   ·   " + tag, 15, TEXT, true);
        t.setPadding(dp(c, 2), dp(c, 18), 0, dp(c, 8));
        return t;
    }

    static String num(double n) {
        double a = Math.abs(n);
        if (a >= 1e9) return trim(n / 1e9) + "B";
        if (a >= 1e6) return trim(n / 1e6) + "M";
        if (a >= 1e3) return trim(n / 1e3) + "K";
        return String.valueOf(Math.round(n));
    }

    private static String trim(double v) {
        String s = String.format(Locale.US, Math.abs(v) >= 100 ? "%.0f" : "%.1f", v);
        return s.endsWith(".0") ? s.substring(0, s.length() - 2) : s;
    }

    /** "฿12.3M ($364K)" from a USD amount and the USD->THB rate. */
    static String money(double usd, double thb) {
        return "฿" + num(usd * thb) + " ($" + num(usd) + ")";
    }

    static String pct(double v) {
        return (v >= 0 ? "+" : "−") + String.format(Locale.US, Math.abs(v) >= 100 ? "%.0f" : "%.1f", Math.abs(v)) + "%";
    }

    static int signColor(double v) {
        return v > 0.05 ? UP : (v < -0.05 ? DOWN : MUTED);
    }

    static String hours(double h) {
        if (h < 1) return Math.max(1, Math.round(h * 60)) + " นาที";
        if (h < 48) return Math.round(h) + " ชม.";
        if (h < 24 * 60) return Math.round(h / 24) + " วัน";
        return Math.round(h / 24 / 30) + " เดือน";
    }
}
