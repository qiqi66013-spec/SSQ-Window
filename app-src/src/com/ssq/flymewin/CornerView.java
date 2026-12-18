package com.ssq.flymewin;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import java.util.Collections;

/**
 * Corner hot zone with selectable shapes (circle / screen-corner arc / pill / rounded rect),
 * optional color or image, optional invisibility. Only swipes trigger actions; a short tap is
 * forwarded to the app underneath so it is not swallowed.
 */
public final class CornerView extends View {
    public interface Listener {
        void onDragStart(int corner, int action, float rawX, float rawY);

        void onDragMove(int corner, int action, float rawX, float rawY);

        void onDragEnd(int corner, int action, float rawX, float rawY);

        void onDragCancel(int corner, int action);

        void onTap(int corner, float rawX, float rawY);

        void onTripleTap(int corner);
    }

    private Config config;
    private final int corner;
    private final Listener listener;
    private final float density;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Path shapePath = new Path();
    private final Rect srcRect = new Rect();
    private final RectF dstRect = new RectF();
    private final RectF oval = new RectF();
    private Bitmap hotImage;
    private boolean down;
    private boolean active;
    private int action = -1;
    private float downX;
    private float downY;
    private long downTime;
    private boolean featuresEnabled = true;
    private int tapCount;
    private long lastTapTime;
    private float lastTapX;
    private float lastTapY;
    private final Handler tapHandler = new Handler(Looper.getMainLooper());
    private final Runnable resolveTap = new Runnable() {
        @Override
        public void run() {
            if (tapCount > 0 && tapCount < 3) {
                listener.onTap(corner, lastTapX, lastTapY);
            }
            tapCount = 0;
        }
    };

    public CornerView(Context context, Config config, int corner, Listener listener) {
        super(context);
        this.config = config;
        this.corner = corner;
        this.listener = listener;
        this.density = context.getResources().getDisplayMetrics().density;
        setBackgroundColor(Color.TRANSPARENT);
        fill.setDither(true);
        glow.setDither(true);
    }

    public void setConfig(Config config) {
        this.config = config;
        invalidate();
    }

    public void setHotImage(Bitmap bmp) {
        this.hotImage = bmp;
        invalidate();
    }

    public void setFeaturesEnabled(boolean enabled) {
        this.featuresEnabled = enabled;
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && h > 0) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    setSystemGestureExclusionRects(Collections.singletonList(new Rect(0, 0, w, h)));
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private void buildShape(int w, int h) {
        shapePath.reset();
        String style = config.hotStyle;
        if ("arc".equals(style)) {
            if (corner == 0) {
                oval.set(-w, 0, w, 2f * h);
                shapePath.moveTo(0, h);
                shapePath.lineTo(0, 0);
                shapePath.arcTo(oval, 270f, 90f, false);
                shapePath.lineTo(0, h);
            } else {
                oval.set(0, 0, 2f * w, 2f * h);
                shapePath.moveTo(w, h);
                shapePath.lineTo(w, 0);
                shapePath.arcTo(oval, 270f, -90f, false);
                shapePath.lineTo(w, h);
            }
            shapePath.close();
        } else if ("pill".equals(style)) {
            float r = Math.min(w, h) / 2f;
            shapePath.addRoundRect(new RectF(0, 0, w, h), r, r, Path.Direction.CW);
        } else if ("roundrect".equals(style)) {
            float r = Math.min(Math.min(w, h) / 2f, 18f * density);
            shapePath.addRoundRect(new RectF(0, 0, w, h), r, r, Path.Direction.CW);
        } else {
            float r = Math.min(w, h) / 2f - 1f * density;
            shapePath.addCircle(w / 2f, h / 2f, Math.max(1f, r), Path.Direction.CW);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0 || config == null) return;
        if (config.hotHidden) return;
        buildShape(w, h);
        int base = Config.colorInt(config.hotColor, Color.WHITE);
        if (!featuresEnabled) base = Color.rgb(148, 163, 184);
        float hint = config.hintAlpha * (featuresEnabled ? 1f : 0.4f);
        float alpha = Math.max(0.15f, Math.min(0.85f, 0.25f + hint));
        if (down || active) alpha = Math.min(1f, alpha + 0.22f);

        float gx = w / 2f;
        float gy = h / 2f;
        if ("arc".equals(config.hotStyle)) {
            gx = corner == 0 ? 0f : w;
            gy = h;
        }
        float radius = Math.max(w, h);
        int halo = Color.argb(Math.round(Math.min(0.5f, 0.12f + hint * 0.9f) * 255f),
                Color.red(base), Color.green(base), Color.blue(base));
        glow.setShader(new RadialGradient(gx, gy, radius * 1.35f, halo, Color.TRANSPARENT, Shader.TileMode.CLAMP));
        canvas.drawCircle(gx, gy, radius * 1.35f, glow);
        glow.setShader(null);

        if (hotImage != null && !hotImage.isRecycled()) {
            int bw = hotImage.getWidth();
            int bh = hotImage.getHeight();
            float scale = Math.max(w / (float) bw, h / (float) bh);
            float sw = w / scale;
            float sh = h / scale;
            float sl = (bw - sw) / 2f;
            float st = (bh - sh) / 2f;
            srcRect.set(Math.round(sl), Math.round(st), Math.round(sl + sw), Math.round(st + sh));
            dstRect.set(0, 0, w, h);
            canvas.save();
            canvas.clipPath(shapePath);
            bitmapPaint.setAlpha(Math.round(Math.min(1f, 0.55f + hint) * 255f));
            canvas.drawBitmap(hotImage, srcRect, dstRect, bitmapPaint);
            canvas.restore();
        } else {
            fill.setColor(Color.argb(Math.round(alpha * 255f), Color.red(base), Color.green(base), Color.blue(base)));
            canvas.drawPath(shapePath, fill);
        }

        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth((active ? 2.6f : 1.6f) * density);
        stroke.setColor(Color.argb(Math.round((down || active ? 0.95f : 0.7f) * 255f),
                Color.red(base), Color.green(base), Color.blue(base)));
        canvas.drawPath(shapePath, stroke);
    }

    private boolean hit(float x, float y, int w, int h) {
        String style = config.hotStyle;
        if ("arc".equals(style)) {
            float cx = corner == 0 ? 0f : w;
            float nx = (x - cx) / w;
            float ny = (y - h) / (float) h;
            return nx * nx + ny * ny <= 1.02f;
        }
        if ("circle".equals(style)) {
            float cx = w / 2f;
            float cy = h / 2f;
            float radius = Math.min(w, h) / 2f + 3f * density;
            float dx = x - cx;
            float dy = y - cy;
            return dx * dx + dy * dy <= radius * radius;
        }
        return x >= 0 && x <= w && y >= 0 && y <= h;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (config == null) return false;
        float x = ev.getX();
        float y = ev.getY();
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                if (!hit(x, y, getWidth(), getHeight())) return false;
                down = true;
                active = false;
                action = -1;
                downX = ev.getRawX();
                downY = ev.getRawY();
                downTime = SystemClock.uptimeMillis();
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (!down) return false;
                float rawX = ev.getRawX();
                float rawY = ev.getRawY();
                float dx = corner == 0 ? rawX - downX : downX - rawX;
                float dy = downY - rawY;
                float dist = (float) Math.sqrt(dx * dx + dy * dy);
                if (dist > 8f * density) tapHandler.removeCallbacks(resolveTap);
                if (!featuresEnabled) return true;
                float activation = Math.max(config.activation * density,
                        android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop());
                if (!active && dist > activation) {
                    long needDelay = config.hotResponseEnabled ? config.hotResponseMs : 0L;
                    if (SystemClock.uptimeMillis() - downTime < needDelay) {
                        return true;
                    }
                    active = true;
                    action = (dx > Math.abs(dy) * 0.55f) ? config.diagAction : config.upAction;
                    if (action != Config.ACTION_NONE) {
                        listener.onDragStart(corner, action, rawX, rawY);
                    }
                    invalidate();
                }
                if (active && action != Config.ACTION_NONE) {
                    listener.onDragMove(corner, action, rawX, rawY);
                }
                return true;
            }
            case MotionEvent.ACTION_UP: {
                if (!down) return false;
                float rawX = ev.getRawX();
                float rawY = ev.getRawY();
                if (active && action != Config.ACTION_NONE) {
                    listener.onDragEnd(corner, action, rawX, rawY);
                } else if (SystemClock.uptimeMillis() - downTime < 450) {
                    if (config.tripleTap) {
                        // Delay single-tap forwarding a little so three quick taps can be detected.
                        long now = SystemClock.uptimeMillis();
                        if (now - lastTapTime > 650) tapCount = 0;
                        lastTapTime = now;
                        lastTapX = rawX;
                        lastTapY = rawY;
                        tapCount++;
                        tapHandler.removeCallbacks(resolveTap);
                        if (tapCount >= 3) {
                            tapCount = 0;
                            listener.onTripleTap(corner);
                        } else {
                            tapHandler.postDelayed(resolveTap, 200);
                        }
                    } else {
                        listener.onTap(corner, rawX, rawY);
                    }
                }
                // Long press: intentionally does nothing.
                reset();
                return true;
            }
            case MotionEvent.ACTION_CANCEL: {
                tapHandler.removeCallbacks(resolveTap);
                if (active && action != Config.ACTION_NONE) {
                    listener.onDragCancel(corner, action);
                }
                reset();
                return true;
            }
        }
        return super.onTouchEvent(ev);
    }

    private void reset() {
        down = false;
        active = false;
        action = -1;
        invalidate();
    }
}
