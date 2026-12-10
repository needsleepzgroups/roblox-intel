package com.needsleep.robloxintel;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;

/** Small bitmap charts for RemoteViews (sparklines with forecast band, heat gauge). */
final class Charts {
    static final int UP = Color.parseColor("#16C784");
    static final int DOWN = Color.parseColor("#EA3943");
    static final int FLAT = Color.parseColor("#8B93A7");

    private Charts() {}

    static int trendColor(int[] v) {
        if (v == null || v.length < 2) return FLAT;
        return v[v.length - 1] >= v[0] ? UP : DOWN;
    }

    /**
     * Line chart of history; when forecast != null the right {@code fcFrac} of the width
     * shows a dashed projection to {pred} with a shaded {lo..hi} band.
     */
    static Bitmap spark(int[] v, long[] forecast, int w, int h, float density, float fcFrac, boolean grid) {
        boolean band = grid;
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        if (v == null || v.length == 0) return bmp;
        Canvas c = new Canvas(bmp);
        float pad = 3 * density;
        float histW = forecast != null || fcFrac > 0 ? w * (1 - fcFrac) : w;
        double min = Double.MAX_VALUE, max = -Double.MAX_VALUE;
        for (int x : v) { min = Math.min(min, x); max = Math.max(max, x); }
        if (forecast != null) {
            min = Math.min(min, band ? forecast[1] : forecast[0]);
            max = Math.max(max, band ? forecast[2] : forecast[0]);
        }
        if (max - min < 1) { max += 1; min -= 1; }
        double span = max - min;
        min -= span * 0.08;
        max += span * 0.08;
        final double lo = min, rng = max - min;
        final float top = pad, bottom = h - pad;
        java.util.function.DoubleUnaryOperator yOf = val -> bottom - (val - lo) / rng * (bottom - top);

        int color = trendColor(v);
        if (forecast != null) color = forecast[0] >= v[v.length - 1] ? UP : DOWN;
        if (v.length >= 2) color = v[v.length - 1] >= v[0] ? UP : DOWN;
        if (v.length < 4 && forecast == null) color = Color.parseColor("#00E5FF"); // too short to call a trend

        if (grid) {
            Paint g = new Paint(Paint.ANTI_ALIAS_FLAG);
            g.setColor(Color.argb(22, 255, 255, 255));
            g.setStrokeWidth(Math.max(1, density * 0.7f));
            g.setPathEffect(new DashPathEffect(new float[]{2 * density, 4 * density}, 0));
            for (int i = 1; i <= 3; i++) {
                float y = top + (bottom - top) * i / 4f;
                c.drawLine(0, y, w, y, g);
            }
        }

        float lastX = histW - pad, lastY;
        if (v.length == 1) {
            lastY = (float) yOf.applyAsDouble(v[0]);
        } else {
            Path line = new Path();
            Path area = new Path();
            for (int i = 0; i < v.length; i++) {
                float x = pad + (histW - 2 * pad) * i / (v.length - 1f);
                float y = (float) yOf.applyAsDouble(v[i]);
                if (i == 0) { line.moveTo(x, y); area.moveTo(x, bottom); area.lineTo(x, y); }
                else { line.lineTo(x, y); area.lineTo(x, y); }
            }
            lastY = (float) yOf.applyAsDouble(v[v.length - 1]);
            area.lineTo(lastX, bottom);
            area.close();
            Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
            fill.setShader(new LinearGradient(0, top, 0, bottom,
                    Color.argb(90, Color.red(color), Color.green(color), Color.blue(color)),
                    Color.argb(0, Color.red(color), Color.green(color), Color.blue(color)), Shader.TileMode.CLAMP));
            c.drawPath(area, fill);
            Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(1.8f * density);
            stroke.setStrokeJoin(Paint.Join.ROUND);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setColor(color);
            c.drawPath(line, stroke);
        }

        if (forecast != null) {
            int fc = forecast[0] >= v[v.length - 1] ? UP : DOWN;
            float endX = w - pad;
            float py = (float) yOf.applyAsDouble(forecast[0]);
            float ly = (float) yOf.applyAsDouble(forecast[1]);
            float hy = (float) yOf.applyAsDouble(forecast[2]);
            Path bandPath = new Path();
            bandPath.moveTo(lastX, lastY);
            bandPath.lineTo(endX, hy);
            bandPath.lineTo(endX, ly);
            bandPath.close();
            Paint bp = new Paint(Paint.ANTI_ALIAS_FLAG);
            bp.setColor(Color.argb(40, Color.red(fc), Color.green(fc), Color.blue(fc)));
            if (band) c.drawPath(bandPath, bp);
            Paint dash = new Paint(Paint.ANTI_ALIAS_FLAG);
            dash.setStyle(Paint.Style.STROKE);
            dash.setStrokeWidth(1.6f * density);
            dash.setColor(fc);
            dash.setPathEffect(new DashPathEffect(new float[]{4 * density, 3 * density}, 0));
            c.drawLine(lastX, lastY, endX, py, dash);
            Paint end = new Paint(Paint.ANTI_ALIAS_FLAG);
            end.setColor(fc);
            c.drawCircle(endX - density, py, 2.2f * density, end);
        }
        if (grid && (forecast != null || fcFrac > 0)) {
            Paint sep = new Paint(Paint.ANTI_ALIAS_FLAG);
            sep.setColor(Color.argb(40, 255, 255, 255));
            sep.setStrokeWidth(density);
            sep.setPathEffect(new DashPathEffect(new float[]{2 * density, 3 * density}, 0));
            c.drawLine(lastX, top, lastX, bottom, sep);
        }
        Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
        halo.setColor(Color.argb(70, Color.red(color), Color.green(color), Color.blue(color)));
        c.drawCircle(lastX, lastY, 4.5f * density, halo);
        Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        dot.setColor(color);
        c.drawCircle(lastX, lastY, 2.6f * density, dot);
        return bmp;
    }

    /** Semicircle gauge 0..100, red -> amber -> green, with a marker at the score. */
    static Bitmap gauge(int score, int w, int h, float density) {
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        float stroke = 7 * density;
        float r = Math.min(w / 2f, h) - stroke;
        float cx = w / 2f, cy = h - stroke / 2f - density;
        RectF oval = new RectF(cx - r, cy - r, cx + r, cy + r);
        Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
        track.setStyle(Paint.Style.STROKE);
        track.setStrokeWidth(stroke);
        track.setStrokeCap(Paint.Cap.ROUND);
        track.setColor(Color.argb(28, 255, 255, 255));
        c.drawArc(oval, 180, 180, false, track);
        Paint arc = new Paint(track);
        arc.setColor(Color.WHITE);
        int[] cols = {Color.parseColor("#3B82F6"), Color.parseColor("#3B82F6"), Color.parseColor("#00E5FF"),
                Color.parseColor("#16C784"), Color.parseColor("#F5A524"), Color.parseColor("#EA3943")};
        float[] pos = {0f, 0.5f, 0.62f, 0.75f, 0.88f, 1f};
        arc.setShader(new SweepGradient(cx, cy, cols, pos));
        float sweep = Math.max(2, 180 * Math.max(0, Math.min(100, score)) / 100f);
        c.drawArc(oval, 180, sweep, false, arc);
        double a = Math.toRadians(180 + sweep);
        float mx = cx + (float) (r * Math.cos(a)), my = cy + (float) (r * Math.sin(a));
        Paint knob = new Paint(Paint.ANTI_ALIAS_FLAG);
        knob.setColor(Color.WHITE);
        c.drawCircle(mx, my, stroke * 0.42f, knob);
        return bmp;
    }
}
