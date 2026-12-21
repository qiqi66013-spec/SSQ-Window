package com.ssq.flymewin;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

import java.util.Collections;

/**
 * A single customizable hot zone: draws a built-in or free-hand shape (colour or image) and
 * recognises three swipe gestures (diagonal, up, toward the screen centre line) without any
 * artificial response delay.
 */
public final class CornerView extends View {
    public interface Listener {
        void onZonePress(int index, boolean down, boolean active);

        void onZoneDragStart(int index, String action, float rawX, float rawY);

        void onZoneDragMove(int index, String action, float rawX, float rawY);

        void onZoneDragEnd(int index, String action, float rawX, float rawY);

        void onZoneDragCancel(int index, String action);

        void onZoneTap(int index, float rawX, float rawY);

        void onZoneTripleTap(int index);
    }

    private Config config;
    private Config.HotZone zone;
    private final int index;
    private final Listener listener;
    private final float density;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint maskPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private final RectF roundRect = new RectF();
    private final Rect srcRect = new Rect();
    private final RectF dstRect = new RectF();
    private final Path path = new Path();
    private Bitmap sourceImage;
    private Bitmap composed;
    private int composedW = -1;
    private int composedH = -1;
    private String composedShape = "";
    private int composedColor = 0;
    private int screenW;
    private int screenH;

    private float pressScale = 1f;
    private ValueAnimator pressAnim;
    private float rippleT = 1f;
    private ValueAnimator rippleAnim;
    private boolean down;
    private boolean active;
    private boolean rearmed;
    private String action = null;
    private float downRawX;
    private float downRawY;
    private float lastRawX;
    private float lastRawY;
    private long downTime;
    private int tapCount;
    private long lastTapTime;
    private boolean featuresEnabled = true;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable resolveTap = new Runnable() {
        @Override
        public void run() {
            if (tapCount > 0 && tapCount < 3) {
                listener.onZoneTap(index, downRawX, downRawY);
            }
            tapCount = 0;
        }
    };

    public CornerView(Context context, Config config, int index, Listener listener) {
        super(context);
        this.config = config;
        this.index = index;
        this.listener = listener;
        this.density = context.getResources().getDisplayMetrics().density;
        setBackgroundColor(Color.TRANSPARENT);
    }

    public void setZone(Config config, Config.HotZone zone, Bitmap image) {
        this.config = config;
        this.zone = zone;
        this.sourceImage = image;
        this.composed = null;
        this.composedW = -1;
        this.composedH = -1;
        invalidate();
    }

    public void setFeaturesEnabled(boolean enabled) {
        this.featuresEnabled = enabled;
        invalidate();
    }

    public void setScreenSize(int w, int h) {
        this.screenW = w;
        this.screenH = h;
    }

    public Config.HotZone getZone() {
        return zone;
    }

    public static int boxWidth(Config.HotZone zone, float density, float aspect) {
        float maxDim = Math.max(1f, zone.size * density);
        if (aspect >= 1f) return Math.round(maxDim);
        return Math.max(1, Math.round(maxDim * aspect));
    }

    public static int boxHeight(Config.HotZone zone, float density, float aspect) {
        float maxDim = Math.max(1f, zone.size * density);
        if (aspect >= 1f) return Math.max(1, Math.round(maxDim / Math.max(0.05f, aspect)));
        return Math.round(maxDim);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        composed = null;
        composedW = -1;
        composedH = -1;
        if (w > 0 && h > 0) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    setSystemGestureExclusionRects(Collections.singletonList(new Rect(0, 0, w, h)));
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private void drawShape(Canvas canvas, int w, int h, Paint solid, Paint line) {
        String key = zone == null ? Config.SHAPE_CIRCLE : zone.shape;
        if (Config.SHAPE_ARC_LEFT.equals(key)) {
            path.reset();
            path.moveTo(0, h);
            path.lineTo(0, 0);
            oval.set(-w, 0, w, 2f * h);
            path.arcTo(oval, 270f, 90f, false);
            path.lineTo(0, h);
            path.close();
            canvas.drawPath(path, solid);
            return;
        }
        if (Config.SHAPE_ARC_RIGHT.equals(key)) {
            path.reset();
            path.moveTo(w, h);
            path.lineTo(w, 0);
            oval.set(0, 0, 2f * w, 2f * h);
            path.arcTo(oval, 270f, -90f, false);
            path.lineTo(w, h);
            path.close();
            canvas.drawPath(path, solid);
            return;
        }
        if (Config.SHAPE_PILL.equals(key)) {
            float r = Math.min(w, h) / 2f;
            roundRect.set(0, 0, w, h);
            canvas.drawRoundRect(roundRect, r, r, solid);
            return;
        }
        if (Config.SHAPE_ROUNDRECT.equals(key)) {
            float r = Math.min(w, h) * 0.26f;
            roundRect.set(0, 0, w, h);
            canvas.drawRoundRect(roundRect, r, r, solid);
            return;
        }
        Config.ShapeDef def = Shapes.findCustom(config, key);
        float[][] strokes = def == null ? null : Shapes.parseStrokes(def.strokes);
        if (strokes != null && strokes.length > 0) {
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeCap(Paint.Cap.ROUND);
            line.setStrokeJoin(Paint.Join.ROUND);
            line.setStrokeWidth(Math.max(2f, Math.min(w, h) * 0.085f));
            boolean any = false;
            for (float[] pts : strokes) {
                if (pts == null || pts.length < 4) continue;
                path.reset();
                path.moveTo(pts[0] * w, pts[1] * h);
                for (int i = 2; i + 1 < pts.length; i += 2) {
                    path.lineTo(pts[i] * w, pts[i + 1] * h);
                }
                canvas.drawPath(path, line);
                any = true;
            }
            if (any) return;
        }
        oval.set(0, 0, w, h);
        canvas.drawOval(oval, solid);
    }

    private Bitmap buildComposed(int w, int h) {
        if (sourceImage == null || sourceImage.isRecycled()) return null;
        String shape = zone == null ? "" : zone.shape;
        int colorKey = zone == null ? 0 : Config.colorInt(zone.color, Color.WHITE);
        if (composed != null && !composed.isRecycled() && composedW == w && composedH == h
                && composedShape.equals(shape) && composedColor == colorKey) {
            return composed;
        }
        if (composed != null && !composed.isRecycled()) {
            try { composed.recycle(); } catch (Throwable ignored) { }
        }
        Bitmap out = Bitmap.createBitmap(Math.max(1, w), Math.max(1, h), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        int bw = sourceImage.getWidth();
        int bh = sourceImage.getHeight();
        float scale = Math.max(w / (float) bw, h / (float) bh);
        float sw = w / scale;
        float sh = h / scale;
        float sl = (bw - sw) / 2f;
        float st = (bh - sh) / 2f;
        srcRect.set(Math.round(sl), Math.round(st), Math.round(sl + sw), Math.round(st + sh));
        dstRect.set(0, 0, w, h);
        bitmapPaint.setAlpha(255);
        c.drawBitmap(sourceImage, srcRect, dstRect, bitmapPaint);
        Paint white = new Paint(Paint.ANTI_ALIAS_FLAG);
        white.setColor(Color.WHITE);
        Paint whiteLine = new Paint(Paint.ANTI_ALIAS_FLAG);
        whiteLine.setColor(Color.WHITE);
        white.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        whiteLine.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        bitmapPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        drawShape(c, w, h, white, whiteLine);
        bitmapPaint.setXfermode(null);
        composed = out;
        composedW = w;
        composedH = h;
        composedShape = shape;
        composedColor = colorKey;
        return composed;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (config == null || zone == null || config.hotHidden) return;
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        boolean animate = config.hotPressAnim;
        float sc = animate ? pressScale : 1f;
        canvas.save();
        if (Math.abs(sc - 1f) > 0.0005f) canvas.scale(sc, sc, w / 2f, h / 2f);

        int base = featuresEnabled ? Config.colorInt(zone.color, Color.WHITE) : Color.rgb(148, 163, 184);
        float alpha = Math.max(0f, Math.min(1f, zone.alpha / 100f)) * (featuresEnabled ? 1f : 0.45f);
        if (down || active) alpha = Math.min(1f, alpha + 0.12f);

        Bitmap img = buildComposed(w, h);
        if (img != null && !img.isRecycled()) {
            bitmapPaint.setAlpha(Math.round(alpha * 255f));
            canvas.drawBitmap(img, 0, 0, bitmapPaint);
        } else {
            fill.setStyle(Paint.Style.FILL);
            fill.setColorFilter(new PorterDuffColorFilter(base, PorterDuff.Mode.SRC_IN));
            fill.setAlpha(Math.round(alpha * 255f));
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setColorFilter(new PorterDuffColorFilter(base, PorterDuff.Mode.SRC_IN));
            stroke.setAlpha(Math.round(alpha * 255f));
            drawShape(canvas, w, h, fill, stroke);
            fill.setColorFilter(null);
            stroke.setColorFilter(null);
            fill.setAlpha(255);
            stroke.setAlpha(255);
        }

        if (animate && rippleT < 1f) {
            float rt = Math.max(0f, Math.min(1f, rippleT));
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setColorFilter(new PorterDuffColorFilter(base, PorterDuff.Mode.SRC_IN));
            stroke.setStrokeWidth((2f - 1.1f * rt) * density);
            stroke.setAlpha(Math.round(0.5f * (1f - rt) * 255f));
            float r = (0.45f + 0.55f * rt) * Math.max(w, h) * 0.7f;
            canvas.drawCircle(w / 2f, h / 2f, r, stroke);
            stroke.setColorFilter(null);
            stroke.setAlpha(255);
        }
        canvas.restore();
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (config == null || zone == null) return false;
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                down = true;
                active = false;
                action = null;
                pressTo(0.92f, 100L, new DecelerateInterpolator(2f));
                downRawX = ev.getRawX();
                downRawY = ev.getRawY();
                lastRawX = downRawX;
                lastRawY = downRawY;
                downTime = SystemClock.uptimeMillis();
                if (listener != null) listener.onZonePress(index, true, false);
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (!down) return false;
                float rawX = ev.getRawX();
                float rawY = ev.getRawY();
                float dx = rawX - downRawX;
                float dy = rawY - downRawY;
                float dist = (float) Math.sqrt(dx * dx + dy * dy);
                if (dist > 8f * density) handler.removeCallbacks(resolveTap);
                lastRawX = rawX;
                lastRawY = rawY;
                float pad = 6f * density;
                boolean backInZone = ev.getX() >= -pad && ev.getX() <= getWidth() + pad
                        && ev.getY() >= -pad && ev.getY() <= getHeight() + pad;
                if (active && backInZone) {
                    String old = action;
                    active = false;
                    action = null;
                    rearmed = true;
                    downRawX = rawX;
                    downRawY = rawY;
                    downTime = SystemClock.uptimeMillis();
                    pressTo(1f, 110L, new DecelerateInterpolator(2f));
                    rippleT = 1f;
                    invalidate();
                    if (old != null && !"none".equals(old) && listener != null) {
                        listener.onZoneDragCancel(index, old);
                    }
                    return true;
                }
                if (rearmed) {
                    if (backInZone) {
                        downRawX = rawX;
                        downRawY = rawY;
                        downTime = SystemClock.uptimeMillis();
                        return true;
                    }
                    rearmed = false;
                    downRawX = rawX;
                    downRawY = rawY;
                    downTime = SystemClock.uptimeMillis();
                    return true;
                }
                if (!active && featuresEnabled) {
                    int sw = screenW > 0 ? screenW : getResources().getDisplayMetrics().widthPixels;
                    float activation = Math.max(config.activation * density,
                            ViewConfiguration.get(getContext()).getScaledTouchSlop() * 0.6f);
                    if (dist > activation) {
                        activate(dx, dy, sw);
                    }
                }
                if (active && action != null && !"none".equals(action)) {
                    listener.onZoneDragMove(index, action, rawX, rawY);
                }
                return true;
            }
            case MotionEvent.ACTION_UP: {
                if (!down) return false;
                handler.removeCallbacks(resolveTap);
                float rawX = ev.getRawX();
                float rawY = ev.getRawY();
                downRawX = rawX;
                downRawY = rawY;
                if (active) {
                    if (action != null && !"none".equals(action)) {
                        listener.onZoneDragEnd(index, action, rawX, rawY);
                    }
                } else if (!rearmed && SystemClock.uptimeMillis() - downTime < 450) {
                    if (config.tripleTap) {
                        long now = SystemClock.uptimeMillis();
                        if (now - lastTapTime > 650) tapCount = 0;
                        lastTapTime = now;
                        tapCount++;
                        if (tapCount >= 3) {
                            tapCount = 0;
                            listener.onZoneTripleTap(index);
                        } else {
                            listener.onZoneTap(index, rawX, rawY);
                        }
                    } else {
                        listener.onZoneTap(index, rawX, rawY);
                    }
                }
                reset();
                return true;
            }
            case MotionEvent.ACTION_CANCEL: {
                handler.removeCallbacks(resolveTap);
                if (active && action != null && !"none".equals(action)) {
                    listener.onZoneDragCancel(index, action);
                }
                reset();
                return true;
            }
        }
        return super.onTouchEvent(ev);
    }

    private void activate(float dx, float dy, int sw) {
        if (active || config == null || zone == null) return;
        active = true;
        pressTo(0.86f, 110L, new DecelerateInterpolator(2f));
        startRipple();
        double angle = Math.toDegrees(Math.atan2(-dy, dx));
        float toward = sw / 2f - downRawX;
        boolean towardRight = Math.abs(toward) > 2f * density ? toward >= 0f : dx >= 0f;
        double centerDir = towardRight ? 0.0 : 180.0;
        double rel = angle - centerDir;
        rel = ((rel + 180.0) % 360.0 + 360.0) % 360.0 - 180.0;
        float upLo = 58f, upHi = 122f, downLo = -122f, downHi = -58f;
        double cLo = -28.0, cHi = 28.0;
        if (zone != null) {
            upLo = Math.min(zone.upMin, zone.upMax);
            upHi = Math.max(zone.upMin, zone.upMax);
            downLo = Math.min(zone.downMin, zone.downMax);
            downHi = Math.max(zone.downMin, zone.downMax);
            cLo = Math.min(zone.centerMin, zone.centerMax);
            cHi = Math.max(zone.centerMin, zone.centerMax);
        }
        String dir;
        if (angle >= upLo && angle <= upHi) {
            dir = "up";
        } else if (angle >= downLo && angle <= downHi) {
            dir = "down";
        } else if (rel >= cLo && rel <= cHi) {
            dir = "center";
        } else if (angle > 4.0) {
            dir = "diagUp";
        } else if (angle < -4.0) {
            dir = "diagDown";
        } else {
            dir = "diag";
        }
        String a = "center".equals(dir) ? zone.center
                : ("up".equals(dir) ? zone.up
                : ("down".equals(dir) ? zone.down
                : ("diagUp".equals(dir) ? zone.diagUp : ("diagDown".equals(dir) ? zone.diagDown : zone.diag))));
        a = Config.normalizeAction(a);
        if (("diagUp".equals(dir) || "diagDown".equals(dir)) && "fan".equals(a)) {
            a = "diagUp".equals(dir) ? "fan_up" : "fan_down";
        }
        if ("down".equals(dir) && "letters".equals(a)) {
            a = "letters_down";
        }
        action = a;
        if (listener != null) {
            listener.onZonePress(index, true, true);
            if (!"none".equals(a)) listener.onZoneDragStart(index, a, lastRawX, lastRawY);
        }
        invalidate();
    }

    private void pressTo(float target, long duration, android.animation.TimeInterpolator interpolator) {
        if (config == null || !config.hotPressAnim) {
            pressScale = 1f;
            return;
        }
        if (pressAnim != null) pressAnim.cancel();
        pressAnim = ValueAnimator.ofFloat(pressScale, target);
        pressAnim.setDuration(Math.max(50L, Math.round(duration * Math.max(0.4f, config.animScale))));
        pressAnim.setInterpolator(interpolator);
        pressAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                pressScale = (Float) animation.getAnimatedValue();
                postInvalidateOnAnimation();
            }
        });
        pressAnim.start();
    }

    private void startRipple() {
        if (config == null || !config.hotPressAnim) return;
        if (rippleAnim != null) rippleAnim.cancel();
        rippleT = 0f;
        rippleAnim = ValueAnimator.ofFloat(0f, 1f);
        rippleAnim.setDuration(Math.max(120L, Math.round(280L * Math.max(0.4f, config.animScale))));
        rippleAnim.setInterpolator(new DecelerateInterpolator(1.6f));
        rippleAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                rippleT = (Float) animation.getAnimatedValue();
                postInvalidateOnAnimation();
            }
        });
        rippleAnim.start();
    }

    private void reset() {
        boolean wasPressed = down || active;
        down = false;
        active = false;
        rearmed = false;
        action = null;
        if (wasPressed && listener != null) listener.onZonePress(index, false, false);
        pressTo(1f, 220L, new OvershootInterpolator(2.0f));
        invalidate();
    }

    @Override
    protected void onDetachedFromWindow() {
        handler.removeCallbacksAndMessages(null);
        if (pressAnim != null) pressAnim.cancel();
        if (rippleAnim != null) rippleAnim.cancel();
        if (composed != null && !composed.isRecycled()) {
            try { composed.recycle(); } catch (Throwable ignored) { }
        }
        composed = null;
        super.onDetachedFromWindow();
    }
}
