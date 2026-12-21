package com.ssq.flymewin;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

import org.json.JSONArray;

/** Renders built-in and user-drawn hot-zone shapes into alpha masks. */
public final class Shapes {
    public static final int MASK_MAX = 192;

    public static final class Rendered {
        public Bitmap mask;
        public float aspect; // width / height
    }

    private Shapes() {
    }

    public static boolean isBuiltin(String key) {
        return Config.SHAPE_ARC_LEFT.equals(key) || Config.SHAPE_ARC_RIGHT.equals(key)
                || Config.SHAPE_CIRCLE.equals(key) || Config.SHAPE_PILL.equals(key)
                || Config.SHAPE_ROUNDRECT.equals(key);
    }

    public static float builtinAspect(String key) {
        if (Config.SHAPE_ARC_LEFT.equals(key) || Config.SHAPE_ARC_RIGHT.equals(key)) return 0.66f;
        if (Config.SHAPE_PILL.equals(key)) return 0.55f;
        return 1f;
    }

    public static Config.ShapeDef findCustom(Config config, String id) {
        if (config == null || id == null) return null;
        for (Config.ShapeDef s : config.shapes) {
            if (s != null && id.equals(s.id)) return s;
        }
        return null;
    }

    public static float aspectOf(Config config, String key) {
        if (isBuiltin(key)) return builtinAspect(key);
        Config.ShapeDef d = findCustom(config, key);
        if (d != null) return Math.max(0.2f, Math.min(5f, d.aspect));
        return 1f;
    }

    public static Rendered render(Config config, String key) {
        Rendered out = new Rendered();
        out.aspect = aspectOf(config, key);
        int w;
        int h;
        if (out.aspect >= 1f) {
            w = MASK_MAX;
            h = Math.max(24, Math.round(MASK_MAX / out.aspect));
        } else {
            h = MASK_MAX;
            w = Math.max(24, Math.round(MASK_MAX * out.aspect));
        }
        Bitmap mask = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(mask);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.WHITE);
        boolean drawn = false;
        if (Config.SHAPE_ARC_LEFT.equals(key)) {
            Path path = new Path();
            path.moveTo(0, h);
            path.lineTo(0, 0);
            path.arcTo(new RectF(-w, 0, w, 2f * h), 270f, 90f, false);
            path.lineTo(0, h);
            path.close();
            canvas.drawPath(path, p);
            drawn = true;
        } else if (Config.SHAPE_ARC_RIGHT.equals(key)) {
            Path path = new Path();
            path.moveTo(w, h);
            path.lineTo(w, 0);
            path.arcTo(new RectF(0, 0, 2f * w, 2f * h), 270f, -90f, false);
            path.lineTo(w, h);
            path.close();
            canvas.drawPath(path, p);
            drawn = true;
        } else if (Config.SHAPE_PILL.equals(key)) {
            float r = Math.min(w, h) / 2f;
            canvas.drawRoundRect(new RectF(0, 0, w, h), r, r, p);
            drawn = true;
        } else if (Config.SHAPE_ROUNDRECT.equals(key)) {
            float r = Math.min(w, h) * 0.26f;
            canvas.drawRoundRect(new RectF(0, 0, w, h), r, r, p);
            drawn = true;
        } else {
            Config.ShapeDef def = findCustom(config, key);
            float[][] strokes = def == null ? null : parseStrokes(def.strokes);
            if (strokes != null && strokes.length > 0) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeJoin(Paint.Join.ROUND);
                p.setStrokeWidth(Math.max(3f, Math.min(w, h) * 0.085f));
                int count = 0;
                for (float[] line : strokes) {
                    if (line == null || line.length < 4) continue;
                    Path path = new Path();
                    path.moveTo(line[0] * w, line[1] * h);
                    for (int i = 2; i + 1 < line.length; i += 2) {
                        path.lineTo(line[i] * w, line[i + 1] * h);
                    }
                    if (line.length == 4 && line[0] == line[2] && line[1] == line[3]) {
                        canvas.drawPoint(line[0] * w, line[1] * h, p);
                    } else {
                        canvas.drawPath(path, p);
                    }
                    count++;
                }
                drawn = count > 0;
            }
        }
        if (!drawn) {
            canvas.drawOval(new RectF(0, 0, w, h), p);
        }
        out.mask = mask;
        return out;
    }

    public static float[][] parseStrokes(String json) {
        if (json == null || json.length() < 4) return null;
        try {
            JSONArray arr = new JSONArray(json);
            java.util.List<float[]> list = new java.util.ArrayList<>();
            for (int i = 0; i < arr.length() && list.size() < 64; i++) {
                JSONArray line = arr.optJSONArray(i);
                if (line == null || line.length() < 2) continue;
                int n = Math.min(line.length(), 4000);
                float[] pts = new float[(n / 2) * 2];
                int k = 0;
                for (int j = 0; j + 1 < n; j += 2) {
                    float x = (float) Math.max(0, Math.min(1, line.optDouble(j, 0)));
                    float y = (float) Math.max(0, Math.min(1, line.optDouble(j + 1, 0)));
                    pts[k++] = x;
                    pts[k++] = y;
                }
                if (k >= 2) list.add(pts);
            }
            return list.toArray(new float[list.size()][]);
        } catch (Throwable t) {
            return null;
        }
    }
}
