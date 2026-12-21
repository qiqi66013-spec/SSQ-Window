package com.ssq.flymewin;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Full-screen canvas shared by the diagonal fan and the vertical letter rail.
 * Fan icons use the original system app icon (no glow, no plate). The letter rail
 * scales letters in place (selected letter largest, neighbours gradually smaller) and
 * fans the selected letter's apps around the letter as circular icons. Release on an
 * icon opens a small window, dragging outward opens fullscreen, releasing on the rail
 * closes the letter bar.
 */
public final class HubView extends View {
    public interface Listener {
        void onLaunch(AppRepo.App app, boolean fullscreen, float releaseX, float releaseY);

        void onDismiss();
    }

    public static final int MODE_NONE = 0;
    public static final int MODE_FAN = 1;
    public static final int MODE_LETTER = 2;

    private static final String LETTERS = AppRepo.LETTERS;
    private static final String TAG = "FlymeWin";

    private static final class FanItem {
        AppRepo.App app;
        Config.Preset preset;
        float angle;
        float cx;
        float cy;
    }

    private static final class ArcItem {
        AppRepo.App app;
        float cx;
        float cy;
        float fromX;
        float fromY;
        float ctrlX;
        float ctrlY;
        float delay;
    }

    private static final class ArcGhost {
        AppRepo.App app;
        float x;
        float y;
    }

    private Config config = new Config();
    private AppRepo repo;
    private final Listener listener;
    private final float density;
    private final float scaledDensity;
    private int W;
    private int H;

    private int mode = MODE_NONE;
    private int side = 0;
    private float anim = 0f;
    private ValueAnimator animator;
    private float fingerX;
    private float fingerY;
    private float originX;
    private float originY;

    // fan
    private final List<FanItem> fanItems = new ArrayList<>();
    private int selectedFan = -1;
    private float fanRadiusPx;
    private float selectPulse = 0f;
    private ValueAnimator pulseAnim;

    // letter rail
    private float railX;
    private float railY;
    private float railW;
    private float railH;
    private float letterLensY;
    private float slotStep;
    private float lastLetterFy;
    private boolean letterOnRail = true;
    private float arcDir = 1f;
    private float arcHalfSpan = 0f;
    private float letterSizePx;
    private int selectedLetter = -1;
    private float letterFocus = -1f;
    private float letterPulse = 0f;
    private ValueAnimator letterPulseAnim;
    private Typeface letterTypeface;
    private String letterTypefaceFamily = "";
    private int letterTypefaceWeight = -1;
    private long lastLetterHaptic;
    private Bitmap letterBgImage;

    private final List<ArcItem> arcItems = new ArrayList<>();
    private final List<ArcGhost> arcGhosts = new ArrayList<>();
    private int arcLetter = -1;
    private int selectedArc = -1;
    private int fanPresetSource = 0;
    private int letterProfile = 0;
    private boolean fullscreen = false;
    private boolean edgeCancel = false;
    private float arcAnchorX;
    private float arcAnchorY;
    private float arcRadiusPx;
    private float arcStepAngle;
    private float arcAnim = 1f;
    private ValueAnimator arcAnimator;
    private long lastArcHaptic;

    // launch effect
    private boolean effectActive = false;
    private float effectT = 0f;
    private String effectType = "beam";
    private AppRepo.App effectApp;
    private boolean effectFullscreen;
    private float effectX, effectY;
    private ValueAnimator effectAnimator;

    private final Typeface uiTypeface = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint bgBitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF tmp = new RectF();
    private final Rect srcTmp = new Rect();
    private final RectF dstTmp = new RectF();
    private final Path clipPath = new Path();
    private final RectF iconRect = new RectF();

    private static final int ACCENT = 0xFF60B6FF;
    private static final int CARD = 0xF21A1E28;

    public HubView(Context context, Config config, AppRepo repo, Listener listener) {
        super(context);
        this.config = config;
        this.repo = repo;
        this.listener = listener;
        this.density = context.getResources().getDisplayMetrics().density;
        this.scaledDensity = context.getResources().getDisplayMetrics().scaledDensity;
        text.setTypeface(uiTypeface);
        setBackgroundColor(Color.TRANSPARENT);
        setFocusable(false);
        setClickable(false);
    }

    public void setConfig(Config c) {
        this.config = c;
        if (mode != MODE_NONE) {
            rebuild();
            invalidate();
        }
    }

    public void setRepo(AppRepo r) {
        this.repo = r;
    }

    public void setLetterBgImage(Bitmap bmp) {
        this.letterBgImage = bmp;
        invalidate();
    }

    public void setScreenSize(int w, int h) {
        this.W = w;
        this.H = h;
    }

    public int getMode() {
        return mode;
    }

    public boolean isVisibleMode() {
        return mode != MODE_NONE;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        W = w;
        H = h;
        if (mode != MODE_NONE) rebuild();
    }

    private void rebuild() {
        if (mode == MODE_FAN) buildFan();
        else if (mode == MODE_LETTER) {
            buildRail();
            if (selectedLetter >= 0) buildArc(selectedLetter);
        }
    }

    // ------------------------------------------------------------------ public states

    public void showFan(int side, float originX, float originY, float fx, float fy) {
        showFan(side, originX, originY, fx, fy, 0);
    }

    public void showFan(int side, float originX, float originY, float fx, float fy, int presetSource) {
        stopAll();
        this.fanPresetSource = presetSource;
        this.side = side;
        this.mode = MODE_FAN;
        this.originX = originX;
        this.originY = originY;
        fingerX = fx;
        fingerY = fy;
        selectedFan = -1;
        selectPulse = 0f;
        fullscreen = false;
        edgeCancel = false;
        buildFan();
        selectedFan = pickFan(fx, fy);
        haptic(0);
        animateIn(180, true);
    }

    public void showLetter(int side, float originX, float originY, float fx, float fy) {
        showLetter(side, originX, originY, fx, fy, 0);
    }

    public void showLetter(int side, float originX, float originY, float fx, float fy, int profile) {
        stopAll();
        this.letterProfile = profile == 1 ? 1 : 0;
        this.side = side;
        this.mode = MODE_LETTER;
        this.originX = originX;
        this.originY = originY;
        fingerX = fx;
        fingerY = fy;
        selectedArc = -1;
        fullscreen = false;
        arcLetter = -1;
        buildRail();
        // lower-half zones start at A so the upward swipe scrolls A..Z, upper zones start at Z.
        float startFocus = 5f; // always start from F when the letter rail is summoned
        letterFocus = startFocus;
        selectedLetter = Math.round(startFocus);
        lastLetterFy = fy;
        letterOnRail = true;
        buildArc(selectedLetter);
        arcAnim = 1f;
        haptic(0);
        animateIn(150, false);
    }

    public void dragMove(float fx, float fy) {
        if (mode == MODE_NONE || effectActive) return;
        fingerX = fx;
        fingerY = fy;
        if (mode == MODE_FAN) {
            updateFanMode(fx, fy);
        } else if (mode == MODE_LETTER) {
            updateLetterMode(fx, fy);
        }
    }

    public void dragEnd(float fx, float fy) {
        if (mode == MODE_NONE || effectActive) return;
        fingerX = fx;
        fingerY = fy;
        if (mode == MODE_FAN) {
            updateFanMode(fx, fy);
            if (selectedFan >= 0 && selectedFan < fanItems.size()) {
                finishLaunch(fanItems.get(selectedFan).app, fullscreen, fx, fy);
            } else {
                listener.onDismiss();
            }
        } else if (mode == MODE_LETTER) {
            updateLetterMode(fx, fy);
            if (selectedArc >= 0 && selectedArc < arcItems.size()) {
                finishLaunch(arcItems.get(selectedArc).app, fullscreen, fx, fy);
            } else {
                listener.onDismiss();
            }
        } else {
            listener.onDismiss();
        }
    }

    public void dragCancel() {
        stopAll();
        mode = MODE_NONE;
        anim = 0f;
        listener.onDismiss();
    }

    public void hide() {
        stopAll();
        mode = MODE_NONE;
        anim = 0f;
        invalidate();
    }

    private void stopAll() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        if (pulseAnim != null) {
            pulseAnim.cancel();
            pulseAnim = null;
        }
        if (letterPulseAnim != null) {
            letterPulseAnim.cancel();
            letterPulseAnim = null;
        }
        if (arcAnimator != null) {
            arcAnimator.cancel();
            arcAnimator = null;
        }
        if (effectAnimator != null) {
            effectAnimator.cancel();
            effectAnimator = null;
        }
        effectActive = false;
        arcGhosts.clear();
        arcItems.clear();
        arcAnim = 1f;
    }

    private void finishLaunch(final AppRepo.App app, final boolean full, float fx, float fy) {
        Log.i(TAG, "finishLaunch app=" + (app == null ? "null" : app.pkg) + " full=" + full + " anim=" + config.launchAnim);
        if (app == null) {
            listener.onDismiss();
            return;
        }
        effectApp = app;
        effectFullscreen = full;
        effectType = config.launchAnim == null ? "none" : config.launchAnim;
        effectX = fx;
        effectY = fy;
        haptic(60);
        if ("none".equals(effectType)) {
            mode = MODE_NONE;
            listener.onLaunch(app, full, effectX, effectY);
            return;
        }
        effectActive = true;
        effectT = 0f;
        effectAnimator = ValueAnimator.ofFloat(0f, 1f);
        effectAnimator.setDuration(180);
        effectAnimator.setInterpolator(new DecelerateInterpolator(1.5f));
        effectAnimator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                effectT = (Float) animation.getAnimatedValue();
                postInvalidateOnAnimation();
            }
        });
        effectAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                effectActive = false;
                mode = MODE_NONE;
                Log.i(TAG, "launchEffectEnd " + app.pkg);
                listener.onLaunch(app, full, effectX, effectY);
            }
        });
        effectAnimator.start();
    }

    private void animateIn(long duration, boolean overshoot) {
        if (animator != null) animator.cancel();
        anim = 0f;
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(Math.max(60L, Math.round(duration * Math.max(0.4f, config.animScale))));
        animator.setInterpolator(overshoot ? new OvershootInterpolator(1.25f) : new DecelerateInterpolator(1.8f));
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                anim = (Float) animation.getAnimatedValue();
                postInvalidateOnAnimation();
            }
        });
        animator.start();
    }

    private void pulse(float amount) {
        if (pulseAnim != null) pulseAnim.cancel();
        selectPulse = amount;
        pulseAnim = ValueAnimator.ofFloat(amount, 0f);
        pulseAnim.setDuration(220);
        pulseAnim.setInterpolator(new DecelerateInterpolator(1.6f));
        pulseAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                selectPulse = (Float) animation.getAnimatedValue();
                postInvalidateOnAnimation();
            }
        });
        pulseAnim.start();
    }

    private void pulseLetter() {
        if (letterPulseAnim != null) letterPulseAnim.cancel();
        letterPulse = 1f;
        letterPulseAnim = ValueAnimator.ofFloat(1f, 0f);
        letterPulseAnim.setDuration(180);
        letterPulseAnim.setInterpolator(new DecelerateInterpolator(1.5f));
        letterPulseAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                letterPulse = (Float) animation.getAnimatedValue();
                postInvalidateOnAnimation();
            }
        });
        letterPulseAnim.start();
    }

    private void haptic(long minIntervalMs) {
        if (config == null || !config.haptic) return;
        long now = System.currentTimeMillis();
        if (minIntervalMs > 0 && now - lastLetterHaptic < minIntervalMs) return;
        lastLetterHaptic = now;
        try {
            Vibrator v = (Vibrator) getContext().getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null || !v.hasVibrator()) return;
            int amp = Math.max(1, Math.min(255, config.hapticStrength));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createOneShot(14, amp));
            } else {
                v.vibrate(14);
            }
        } catch (Throwable ignored) {
        }
    }

    private float sp(float base) {
        return base * scaledDensity * (config == null ? 1f : Math.max(0.75f, Math.min(1.5f, config.fontScale)));
    }

    private float dp(float v) {
        return v * density;
    }

    // ------------------------------------------------------------------ fan geometry

    private void buildFan() {
        fanItems.clear();
        if (repo == null || config == null) return;
        float cx = W / 2f;
        float cy = H / 2f;
        float baseAngle = (float) Math.atan2(cy - originY, cx - originX);
        int n = 0;
        List<Config.Preset> sourcePresets = config.presets;
        if (fanPresetSource == 1 && !config.presetsUpDiag.isEmpty()) sourcePresets = config.presetsUpDiag;
        else if (fanPresetSource == 2 && !config.presetsDownDiag.isEmpty()) sourcePresets = config.presetsDownDiag;
        for (Config.Preset p : sourcePresets) {
            AppRepo.App app = repo.byPkg(p.pkg);
            if (app == null) continue;
            FanItem it = new FanItem();
            it.app = app;
            it.preset = p;
            fanItems.add(it);
            n++;
        }
        if (n == 0) return;
        float spread = n <= 1 ? 0f : (float) Math.toRadians(Math.min(132f, (n - 1) * 24f));
        float step = n <= 1 ? 0f : spread / (n - 1);
        fanRadiusPx = dp(config.fanRadius);
        float iconR = dp(26f);
        for (int i = 0; i < n; i++) {
            FanItem it = fanItems.get(i);
            it.angle = baseAngle - spread / 2f + step * i;
            it.cx = originX + (float) Math.cos(it.angle) * fanRadiusPx;
            it.cy = originY + (float) Math.sin(it.angle) * fanRadiusPx;
            it.cx = Math.max(iconR + dp(6f), Math.min(W - iconR - dp(6f), it.cx));
            it.cy = Math.max(iconR + dp(54f), Math.min(H - iconR - dp(64f), it.cy));
            if (it.preset != null && it.preset.fx >= 0f && it.preset.fy >= 0f
                    && it.preset.fx <= 1f && it.preset.fy <= 1f) {
                it.cx = Math.max(iconR + dp(6f), Math.min(W - iconR - dp(6f), it.preset.fx * W));
                it.cy = Math.max(iconR + dp(54f), Math.min(H - iconR - dp(64f), it.preset.fy * H));
            }
        }
    }

    private void updateFanMode(float fx, float fy) {
        int next = pickFan(fx, fy);
        if (fullscreen && next >= 0) {
            // Dragged back into the fan app area: cancel the current selection.
            fullscreen = false;
            selectedFan = -1;
            selectPulse = 0f;
            haptic(35);
            invalidate();
            return;
        }
        if (next >= 0) {
            if (next != selectedFan) {
                selectedFan = next;
                pulse(1f);
                haptic(40);
            }
            if (fullscreen) {
                fullscreen = false;
                haptic(30);
            }
        } else if (selectedFan >= 0 && !fullscreen) {
            // Only dragging outside the fan app area enters fullscreen.
            fullscreen = true;
            haptic(35);
        }
        invalidate();
    }

    private static float normAngle(float a) {
        return (float) Math.atan2(Math.sin(a), Math.cos(a));
    }

    private int pickFan(float x, float y) {
        if (fanItems.isEmpty()) return -1;
        int best = -1;
        float bestD = Float.MAX_VALUE;
        for (int i = 0; i < fanItems.size(); i++) {
            FanItem it = fanItems.get(i);
            float dx = x - it.cx;
            float dy = y - it.cy;
            float d = (float) Math.sqrt(dx * dx + dy * dy);
            if (d < bestD) {
                bestD = d;
                best = i;
            }
        }
        if (bestD <= dp(56f)) return best;
        // Fan-sector selection: anywhere inside the wedge from the hot-zone origin can select by angle.
        float dx = x - originX, dy = y - originY;
        float dist = (float) Math.hypot(dx, dy);
        if (dist < dp(4f)) return -1;
        float maxR = fanRadiusPx + dp(90f);
        for (int i = 0; i < fanItems.size(); i++) {
            FanItem it = fanItems.get(i);
            maxR = Math.max(maxR, (float) Math.hypot(it.cx - originX, it.cy - originY) + dp(75f));
        }
        if (dist > maxR) return -1;
        // Use the icons' ACTUAL displayed positions (custom preset positions included).
        float ang = (float) Math.atan2(dy, dx);
        float baseAng = (float) Math.atan2(H / 2f - originY, W / 2f - originX);
        float fingerRel = normAngle(ang - baseAng);
        int bestA = -1;
        float bestDiff = Float.MAX_VALUE;
        float minRel = Float.MAX_VALUE, maxRel = -Float.MAX_VALUE;
        for (int i = 0; i < fanItems.size(); i++) {
            FanItem it = fanItems.get(i);
            float ia = (float) Math.atan2(it.cy - originY, it.cx - originX);
            float rel = normAngle(ia - baseAng);
            if (rel < minRel) minRel = rel;
            if (rel > maxRel) maxRel = rel;
            float diff = Math.abs(normAngle(ia - ang));
            if (diff < bestDiff) {
                bestDiff = diff;
                bestA = i;
            }
        }
        float margin;
        int n = fanItems.size();
        if (n <= 1) {
            margin = (float) Math.toRadians(55f);
        } else {
            float span = Math.max((float) Math.toRadians(1f), maxRel - minRel);
            float per = span / (n - 1);
            margin = Math.max((float) Math.toRadians(10f), per * 0.6f);
        }
        if (fingerRel < minRel - margin || fingerRel > maxRel + margin) return -1;
        return bestA;
    }

    // ------------------------------------------------------------------ letter rail geometry

    private Config.LetterProfile downLetterProfile() {
        return (letterProfile == 1 && config != null) ? config.letterDown : null;
    }
    private float lX() { Config.LetterProfile p = downLetterProfile(); return p != null ? p.letterX : config.letterX; }
    private float lY() { Config.LetterProfile p = downLetterProfile(); return p != null ? p.letterY : config.letterY; }
    private float lW() { Config.LetterProfile p = downLetterProfile(); return p != null ? p.letterW : config.letterW; }
    private float lH() { Config.LetterProfile p = downLetterProfile(); return p != null ? p.letterH : config.letterH; }
    private float lSize() { Config.LetterProfile p = downLetterProfile(); return p != null ? p.letterSize : config.letterSize; }
    private float lSpacing() { Config.LetterProfile p = downLetterProfile(); return p != null ? p.letterSpacing : config.letterSpacing; }
    private int lWeight() { Config.LetterProfile p = downLetterProfile(); return p != null ? p.letterWeight : config.letterWeight; }
    private String lFont() { Config.LetterProfile p = downLetterProfile(); return p != null ? p.letterFont : config.letterFont; }
    private boolean lAutoContrast() { Config.LetterProfile p = downLetterProfile(); return p != null ? p.letterAutoContrast : config.letterAutoContrast; }
    private String lColor() { Config.LetterProfile p = downLetterProfile(); return p != null ? p.letterColor : config.letterColor; }
    private float lBgAlpha() { Config.LetterProfile p = downLetterProfile(); return p != null ? p.letterBgAlpha : config.letterBgAlpha; }
    private String lBgColor() { Config.LetterProfile p = downLetterProfile(); return p != null ? p.letterBgColor : config.letterBgColor; }
    private int lPopMs() { Config.LetterProfile p = downLetterProfile(); return p != null ? p.letterPopMs : config.letterPopMs; }
    private float lArcScale() { Config.LetterProfile p = downLetterProfile(); return p != null ? p.letterArcScale : config.letterArcScale; }

    private void buildRail() {
        if (config == null) return;
        float x0 = dp(Math.max(0f, lX()));
        railW = dp(lW() > 0 ? lW() : Math.max(40f, lSize() * 2.2f));
        railH = Math.max(dp(120f), H * Math.max(10f, Math.min(95f, lH())) / 100f);
        railY = H * Math.max(0f, Math.min(86f, lY())) / 100f;
        if (railY + railH > H - dp(6f)) railY = Math.max(dp(4f), H - railH - dp(6f));
        if (railY < dp(4f)) railY = dp(4f);
        railX = side == 0 ? x0 : W - x0 - railW;
        letterSizePx = lSize() * scaledDensity;
        slotStep = letterSizePx * 1.18f + dp(lSpacing());
        letterLensY = railY + railH * 0.42f;
        letterTypeface = null;
    }

    private float letterCenterY(int idx) {
        return letterLensY + (idx - letterFocus) * slotStep;
    }

    /** Wheel scroll: the letter column rolls with the finger under the fixed lens. */
    private void updateLetterWheel(float fy) {
        float dy = lastLetterFy - fy;
        lastLetterFy = fy;
        if (Math.abs(dy) < 0.01f) return;
        // pull speed +0.5x (1.5x finger tracking) so every letter is reachable on a short rail
        float next = Math.max(0f, Math.min(LETTERS.length() - 1f, letterFocus + dy / slotStep * 1.5f));
        letterFocus = next;
        int idx = Math.round(next);
        if (idx != selectedLetter) {
            selectedLetter = idx;
            buildArc(idx);
            pulseLetter();
            haptic(24);
        }
    }

    private void updateLetterMode(float fx, float fy) {
        float iconR = dp(27f);
        boolean onRail = fx >= railX - dp(14f) && fx <= railX + railW + dp(14f)
                && fy >= railY - dp(24f) && fy <= railY + railH + dp(24f);
        // Once an app is selected: drag out to screen edge = fullscreen; drag back onto the
        // letter rail = clear selection so another letter/app can be chosen (release closes).
        if (selectedArc >= 0 && selectedArc < arcItems.size()) {
            if (onRail) {
                selectedArc = -1;
                fullscreen = false;
                edgeCancel = false;
                letterOnRail = true;
                lastLetterFy = fy;
                haptic(25);
                invalidate();
                return;
            }
            // Only the area around the arc icons counts as the app area.
            int next = pickArcNear(fx, fy, iconR);
            if (next >= 0) {
                if (next != selectedArc) {
                    selectedArc = next;
                    haptic(35);
                }
                if (fullscreen) {
                    fullscreen = false;
                    haptic(30);
                }
            } else if (!fullscreen) {
                // Dragged outside the app icons: release opens fullscreen.
                fullscreen = true;
                haptic(35);
            }
            edgeCancel = false;
            invalidate();
            return;
        }
        if (onRail) {
            if (!letterOnRail) {
                letterOnRail = true;
                lastLetterFy = fy;
            }
            updateLetterWheel(fy);
            invalidate();
            return;
        }
        letterOnRail = false;
        if (arcItems.isEmpty()) {
            invalidate();
            return;
        }
        int nearest = -1;
        float nearestD = Float.MAX_VALUE;
        for (int i = 0; i < arcItems.size(); i++) {
            ArcItem it = arcItems.get(i);
            float dx = fx - it.cx;
            float dy = fy - it.cy;
            float d = (float) Math.sqrt(dx * dx + dy * dy);
            if (d < nearestD) {
                nearestD = d;
                nearest = i;
            }
        }
        int pick = -1;
        if (nearest >= 0 && nearestD <= iconR * 1.8f) {
            pick = nearest;
        } else {
            // pointing from the lens toward an icon still selects it
            float sideDist = (fx - arcAnchorX) * arcDir;
            if (sideDist > dp(34f)) {
                float fa = (float) Math.atan2(fy - arcAnchorY, sideDist);
                float bestDiff = Float.MAX_VALUE;
                for (int i = 0; i < arcItems.size(); i++) {
                    ArcItem it = arcItems.get(i);
                    float ia = (float) Math.atan2(it.cy - arcAnchorY, Math.max(dp(1f), (it.cx - arcAnchorX) * arcDir));
                    float diff = Math.abs(fa - ia);
                    if (diff < bestDiff) {
                        bestDiff = diff;
                        pick = i;
                    }
                }
                float tolerance = Math.max((float) Math.toRadians(18f), (float) Math.toRadians(arcStepAngle * 0.75f));
                if (bestDiff > arcHalfSpan + (float) Math.toRadians(10f) || bestDiff > tolerance * 3) pick = -1;
            }
        }
        if (pick >= 0) {
            haptic(35);
            selectedArc = pick;
            fullscreen = false;
            edgeCancel = false;
        }
        invalidate();
    }

    private int pickArcNear(float fx, float fy, float iconR) {
        if (arcItems.isEmpty()) return -1;
        int nearest = -1;
        float nearestD = Float.MAX_VALUE;
        for (int i = 0; i < arcItems.size(); i++) {
            ArcItem it = arcItems.get(i);
            float d = (float) Math.hypot(fx - it.cx, fy - it.cy);
            if (d < nearestD) {
                nearestD = d;
                nearest = i;
            }
        }
        return (nearest >= 0 && nearestD <= iconR * 1.8f) ? nearest : -1;
    }

    private int pickArcItem(float fx, float fy, float iconR) {
        if (arcItems.isEmpty()) return -1;
        int nearest = -1;
        float nearestD = Float.MAX_VALUE;
        for (int i = 0; i < arcItems.size(); i++) {
            ArcItem it = arcItems.get(i);
            float dx = fx - it.cx;
            float dy = fy - it.cy;
            float d = (float) Math.sqrt(dx * dx + dy * dy);
            if (d < nearestD) {
                nearestD = d;
                nearest = i;
            }
        }
        int pick = -1;
        if (nearest >= 0 && nearestD <= iconR * 1.8f) {
            pick = nearest;
        } else {
            float sideDist = (fx - arcAnchorX) * arcDir;
            if (sideDist > dp(34f)) {
                float fa = (float) Math.atan2(fy - arcAnchorY, sideDist);
                float bestDiff = Float.MAX_VALUE;
                for (int i = 0; i < arcItems.size(); i++) {
                    ArcItem it = arcItems.get(i);
                    float ia = (float) Math.atan2(it.cy - arcAnchorY,
                            Math.max(dp(1f), (it.cx - arcAnchorX) * arcDir));
                    float diff = Math.abs(fa - ia);
                    if (diff < bestDiff) {
                        bestDiff = diff;
                        pick = i;
                    }
                }
                float tolerance = Math.max((float) Math.toRadians(18f),
                        (float) Math.toRadians(arcStepAngle * 0.75f));
                if (bestDiff > arcHalfSpan + (float) Math.toRadians(10f) || bestDiff > tolerance * 3) pick = -1;
            }
        }
        return pick;
    }

    private void buildArc(int letterIdx) {
        String letter = null;
        List<AppRepo.App> apps = null;
        if (letterIdx >= 0 && letterIdx < LETTERS.length() && repo != null) {
            letter = String.valueOf(LETTERS.charAt(letterIdx));
            apps = repo.byInitial(letter);
        }
        // Remember where the currently visible icons are, so they can glide from there.
        Map<String, float[]> currentPos = new HashMap<>();
        if (!arcItems.isEmpty() && arcAnim > 0f) {
            for (ArcItem old : arcItems) {
                if (old.app == null || old.app.pkg == null) continue;
                float t = (arcAnim - old.delay) / Math.max(0.05f, 1f - old.delay);
                t = Math.max(0f, Math.min(1f, t));
                float e = easeOutSoftBack(t);
                currentPos.put(old.app.pkg, new float[]{
                        old.fromX + (old.cx - old.fromX) * e,
                        old.fromY + (old.cy - old.fromY) * e});
            }
        }
        // Icons that do not belong to the new letter fade out from where they were.
        arcGhosts.clear();
        for (ArcItem old : arcItems) {
            if (old.app == null || old.app.pkg == null) continue;
            if (apps != null) {
                boolean stillThere = false;
                for (AppRepo.App a : apps) {
                    if (a != null && old.app.pkg.equals(a.pkg)) { stillThere = true; break; }
                }
                if (stillThere) continue;
            }
            float[] pos = currentPos.get(old.app.pkg);
            ArcGhost g = new ArcGhost();
            g.app = old.app;
            g.x = pos != null ? pos[0] : old.cx;
            g.y = pos != null ? pos[1] : old.cy;
            arcGhosts.add(g);
        }
        arcItems.clear();
        selectedArc = -1;
        fullscreen = false;
        edgeCancel = false;
        arcLetter = letterIdx;
        if (apps == null || apps.isEmpty()) return;
        int n = Math.min(apps.size(), 12);
        arcAnchorX = railX + railW / 2f;
        arcAnchorY = letterCenterY(letterIdx);
        float dir = arcAnchorX < W / 2f ? 1f : -1f;
        arcDir = dir;
        float iconDia = dp(54f);
        float gap = dp(10f);
        float stepDeg;
        if (n <= 1) {
            stepDeg = 0f;
        } else {
            stepDeg = Math.min(24f, 132f / (n - 1));
        }
        arcHalfSpan = (float) Math.toRadians(stepDeg * (n - 1) / 2f);
        float stepRad = (float) Math.toRadians(stepDeg);
        float needed = n <= 1 ? dp(128f) : (iconDia + gap) / (2f * (float) Math.sin(stepRad / 2f));
        float radius = Math.max(dp(112f), Math.min(dp(310f), needed));
        float distScale = config == null ? 1f : Math.max(0.6f, Math.min(1.6f, lArcScale()));
        radius = Math.max(dp(70f), radius * distScale);
        float halfSpan = stepRad * (n - 1) / 2f;
        float maxVertical = Math.max(dp(70f), Math.min(arcAnchorY - dp(62f), H - arcAnchorY - dp(86f)));
        if (halfSpan > 0.05f) {
            float allowed = maxVertical / (float) Math.sin(halfSpan);
            radius = Math.min(radius, Math.max(dp(84f), allowed));
        }
        float maxHorizontal = dir > 0 ? (W - dp(40f) - arcAnchorX) : (arcAnchorX - dp(40f));
        if (maxHorizontal > dp(70f)) radius = Math.min(radius, maxHorizontal);
        arcRadiusPx = radius;
        arcStepAngle = stepDeg;
        float maxDelay = n <= 1 ? 0f : Math.min(0.34f, 0.045f * (n - 1));
        for (int i = 0; i < n; i++) {
            ArcItem it = new ArcItem();
            it.app = apps.get(i);
            float ang = stepDeg == 0f ? 0f : (float) Math.toRadians(-stepDeg * (n - 1) / 2f + stepDeg * i);
            it.cx = arcAnchorX + dir * (float) Math.cos(ang) * radius;
            it.cy = arcAnchorY + (float) Math.sin(ang) * radius;
            it.cx = Math.max(dp(26f), Math.min(W - dp(26f), it.cx));
            it.cy = Math.max(dp(54f), Math.min(H - dp(70f), it.cy));
            it.delay = maxDelay > 0f ? maxDelay * i / Math.max(1, n - 1) : 0f;
            float[] pos = (it.app == null || it.app.pkg == null) ? null : currentPos.get(it.app.pkg);
            if (pos != null) {
                it.fromX = pos[0];
                it.fromY = pos[1];
            } else {
                // slide out from the selected letter itself
                it.fromX = arcAnchorX + dir * dp(8f);
                it.fromY = arcAnchorY + dp(2f);
            }
            // gentle curved path: control point pushed sideways from the straight line
            float midX = (it.fromX + it.cx) * 0.5f;
            float midY = (it.fromY + it.cy) * 0.5f;
            float dx = it.cx - it.fromX;
            float dy = it.cy - it.fromY;
            float len = (float) Math.hypot(dx, dy);
            float curve = Math.min(dp(34f), len * 0.16f) * -dir;
            if (len > 1f) {
                it.ctrlX = midX + (-dy / len) * curve;
                it.ctrlY = midY + (dx / len) * curve;
            } else {
                it.ctrlX = midX;
                it.ctrlY = midY;
            }
            arcItems.add(it);
        }
        if (arcAnimator != null) arcAnimator.cancel();
        arcAnim = 0f;
        arcAnimator = ValueAnimator.ofFloat(0f, 1f);
        int popMs = config == null ? 600 : Math.max(150, Math.min(1500, lPopMs()));
        arcAnimator.setDuration(popMs);
        arcAnimator.setInterpolator(new android.view.animation.LinearInterpolator());
        arcAnimator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                arcAnim = (Float) animation.getAnimatedValue();
                postInvalidateOnAnimation();
            }
        });
        arcAnimator.start();
    }

    /** Soft spring easing: tiny overshoot so icons settle gracefully instead of popping. */
    private static float easeOutSoftBack(float t) {
        float c1 = 1.15f;
        float c3 = c1 + 1f;
        float u = t - 1f;
        return 1f + c3 * u * u * u + c1 * u * u;
    }

    // ------------------------------------------------------------------ drawing

    private Typeface letterTypeface() {
        String fam = lFont() == null ? "sans-serif" : lFont();
        int wt = lWeight();
        if (letterTypeface != null && fam.equals(letterTypefaceFamily) && wt == letterTypefaceWeight) {
            return letterTypeface;
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                java.lang.reflect.Method m = Typeface.class.getMethod("create", String.class, int.class, boolean.class);
                letterTypeface = (Typeface) m.invoke(null, fam, wt, false);
            } else {
                letterTypeface = Typeface.create(fam, wt >= 600 ? Typeface.BOLD : Typeface.NORMAL);
            }
        } catch (Throwable t) {
            letterTypeface = Typeface.create(fam, wt >= 600 ? Typeface.BOLD : Typeface.NORMAL);
        }
        letterTypefaceFamily = fam;
        letterTypefaceWeight = wt;
        return letterTypeface;
    }

    private int letterColor(int bgColor, float bgAlpha) {
        if (lAutoContrast() && bgAlpha >= 0.35f) {
            double lum = (0.299 * Color.red(bgColor) + 0.587 * Color.green(bgColor) + 0.114 * Color.blue(bgColor)) / 255.0;
            return lum > 0.6 ? 0xFF0F172A : 0xFFFFFFFF;
        }
        return Config.colorInt(lColor(), Color.WHITE);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (mode == MODE_NONE || W <= 0 || H <= 0) return;
        float alpha = Math.max(0f, Math.min(1f, anim));
        float dimStrength = config == null ? 62f : Math.max(0f, Math.min(100f, config.summonOpacity));
        float dim = dimStrength / 100f * 0.55f;
        fill.setColor(Color.argb(Math.round(dim * alpha * 255f), 0, 0, 0));
        canvas.drawRect(0, 0, W, H, fill);
        drawSnow(canvas, alpha);

        if (mode == MODE_FAN) {
            drawFan(canvas, alpha);
        } else {
            drawRail(canvas, alpha);
            drawArc(canvas, alpha);
        }
        if (effectActive) drawEffect(canvas);
        // Keep the tiny app-icon bounce running while the fan/letter overlay is visible.
        postInvalidateOnAnimation();
    }

    private static final long BOB_PERIOD_MS = 1450L;

    private float bobY(int index) {
        long now = android.os.SystemClock.uptimeMillis();
        float phase = (now % BOB_PERIOD_MS) / (float) BOB_PERIOD_MS;
        return (float) Math.sin(phase * Math.PI * 2f + index * 0.62f) * dp(4.2f);
    }

    private float bobScale(int index) {
        long now = android.os.SystemClock.uptimeMillis();
        float phase = (now % BOB_PERIOD_MS) / (float) BOB_PERIOD_MS;
        return 1f + (float) Math.sin(phase * Math.PI * 2f + index * 0.62f + 0.9f) * 0.034f;
    }

    /** Snow layer drawn behind the rail/fan icons. */
    private void drawSnow(Canvas canvas, float alpha) {
        long now = android.os.SystemClock.uptimeMillis();
        float sec = now / 1000f;
        float spanY = H + dp(120f);
        for (int i = 0; i < 64; i++) {
            float fx = ((i * 37) % 97) / 97f;
            float fy = ((i * 53) % 89) / 89f;
            float speed = dp(22f) + (i % 5) * dp(8f) + ((i * 7) % 9) * dp(1.6f);
            float y = (sec * speed + fy * spanY) % spanY - dp(60f);
            float sway = (float) Math.sin(sec * (0.85f + (i % 4) * 0.17f) + i * 1.37f)
                    * dp(8f + (i % 3) * 4f);
            float x = fx * W + sway;
            float r = (i % 6 == 0 ? dp(3.4f) : (i % 3 == 0 ? dp(2.3f) : dp(1.6f)));
            int a = Math.round(Math.max(0f, Math.min(1f, alpha)) * (80 + (i % 4) * 32));
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(Color.argb(a, 255, 255, 255));
            canvas.drawCircle(x, y, r, fill);
            if (i % 7 == 0) {
                stroke.setStyle(Paint.Style.STROKE);
                stroke.setStrokeWidth(Math.max(1f, density * 0.75f));
                stroke.setColor(Color.argb(a, 255, 255, 255));
                canvas.drawLine(x - r * 1.8f, y, x + r * 1.8f, y, stroke);
                canvas.drawLine(x, y - r * 1.8f, x, y + r * 1.8f, stroke);
            }
        }
    }

    private void drawFan(Canvas canvas, float alpha) {
        if (fanItems.isEmpty()) return;
        float appear = Math.min(1f, Math.max(0f, anim));
        float iconHalf = dp(26f);
        int plateA = Math.round(210f * (config.panelOpacity / 100f));
        int controlA = Math.round(255f * Math.max(0.35f, Math.min(1f, config.hubOpacity / 100f)));
        for (int i = 0; i < fanItems.size(); i++) {
            FanItem it = fanItems.get(i);
            boolean sel = i == selectedFan;
            float local = Math.max(0f, Math.min(1f, appear * 1.25f - i * 0.04f));
            float grow = 0.62f + 0.38f * local;
            float scale = grow * (sel ? 1.14f + 0.05f * selectPulse : 1f) * bobScale(i);
            float cx = originX + (it.cx - originX) * local;
            float cy = originY + (it.cy - originY) * local + bobY(i);
            float half = iconHalf * scale;
            float a = local * alpha;
            // 3D floating: layered drop shadows, no halo glow.
            tmp.set(cx - half * 0.78f, cy + half * 0.98f, cx + half * 0.78f, cy + half * 1.28f);
            fill.setColor(Color.argb(Math.round(40f * a), 0, 0, 0));
            canvas.drawOval(tmp, fill);
            tmp.set(cx - half * 0.56f, cy + half * 1.04f, cx + half * 0.56f, cy + half * 1.24f);
            fill.setColor(Color.argb(Math.round(56f * a), 0, 0, 0));
            canvas.drawOval(tmp, fill);
            fill.setColor(Color.argb(Math.round(plateA * a), 28, 33, 45));
            canvas.drawCircle(cx, cy, half, fill);
            float inner = half * 0.86f;
            if (it.app != null && it.app.bitmap != null && !it.app.bitmap.isRecycled()) {
                clipPath.reset();
                clipPath.addCircle(cx, cy, inner, Path.Direction.CW);
                canvas.save();
                canvas.clipPath(clipPath);
                iconPaint.setAlpha(Math.round(255f * a * controlA / 255f));
                dstTmp.set(cx - inner, cy - inner, cx + inner, cy + inner);
                canvas.drawBitmap(it.app.bitmap, null, dstTmp, iconPaint);
                iconPaint.setAlpha(255);
                canvas.restore();
            }
            // Top-left bevel highlight for a 3D tile feel.
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(Math.max(1f, density * 1.15f));
            stroke.setColor(Color.argb(Math.round(85f * a), 255, 255, 255));
            tmp.set(cx - half * 0.72f, cy - half * 0.72f, cx + half * 0.72f, cy + half * 0.72f);
            canvas.drawArc(tmp, 202f, 78f, false, stroke);
            drawIconEdge(canvas, cx, cy, half, a, sel);
            if (sel) {
                drawLabel(canvas, fullscreen ? "全屏打开" : (it.app == null ? "" : it.app.label),
                        cx, cy + half + dp(13f), alpha);
            }
        }
    }

    private void drawLabel(Canvas canvas, String label, float cx, float cy, float alpha) {
        if (label == null) label = "";
        if (label.length() > 10) label = label.substring(0, 10) + "…";
        text.setTypeface(uiTypeface);
        text.setTextSize(sp(12f));
        text.setTextAlign(Paint.Align.LEFT);
        float maxW = dp(118f);
        float tw = Math.min(maxW, text.measureText(label));
        float padX = dp(10f);
        float h = dp(24f);
        float left = cx - tw / 2f - padX;
        float top = cy - h / 2f;
        float a = Math.max(0f, Math.min(1f, alpha * (config.panelOpacity / 100f)));
        fill.setColor(Color.argb(Math.round(a * 230f), 22, 26, 36));
        tmp.set(left, top, left + tw + padX * 2f, top + h);
        canvas.drawRoundRect(tmp, h / 2f, h / 2f, fill);
        text.setColor(Color.argb(Math.round(a * 245f), 255, 255, 255));
        Paint.FontMetrics m = text.getFontMetrics();
        float baseY = top + h / 2f - (m.ascent + m.descent) / 2f;
        canvas.drawText(label, cx - tw / 2f, baseY, text);
    }

    private void drawRail(Canvas canvas, float alpha) {
        if (railW <= 0f || railH <= 0f) return;
        float bgAlpha = Math.max(0f, Math.min(1f, (lBgAlpha() / 100f) * (config.hubOpacity / 100f)));
        boolean hasImage = letterBgImage != null && !letterBgImage.isRecycled();
        boolean hasBg = hasImage || bgAlpha > 0.01f;
        int bgColor = Config.colorInt(lBgColor(), 0xFF1A1E28);
        float radius = Math.min(railW / 2f, dp(26f));
        if (hasBg) {
            clipPath.reset();
            tmp.set(railX, railY, railX + railW, railY + railH);
            clipPath.addRoundRect(tmp, radius, radius, Path.Direction.CW);
            if (hasImage) {
                canvas.save();
                canvas.clipPath(clipPath);
                drawCenterCrop(canvas, letterBgImage, railX, railY, railW, railH, Math.round(alpha * bgAlpha * 255f));
                canvas.restore();
            } else {
                fill.setColor(Color.argb(Math.round(alpha * bgAlpha * 255f),
                        Color.red(bgColor), Color.green(bgColor), Color.blue(bgColor)));
                tmp.set(railX, railY, railX + railW, railY + railH);
                canvas.drawRoundRect(tmp, radius, radius, fill);
            }
        }
        float effBgAlpha = hasImage ? 1f : bgAlpha;
        int col = letterColor(bgColor, effBgAlpha);
        int baseA = Color.alpha(col);
        int r = Color.red(col);
        int g = Color.green(col);
        int b = Color.blue(col);
        text.setTypeface(letterTypeface());
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(letterSizePx);
        Paint.FontMetrics m = text.getFontMetrics();
        float baseY = -(m.ascent + m.descent) / 2f;
        float cx = railX + railW / 2f;
        float dir = cx < W / 2f ? 1f : -1f;
        float bulgeMax = railW * 0.24f;
        float clipR = Math.min(railW / 2f, dp(26f));
        canvas.save();
        tmp.set(railX, railY, railX + railW, railY + railH);
        clipPath.reset();
        clipPath.addRoundRect(tmp, clipR, clipR, Path.Direction.CW);
        canvas.clipPath(clipPath);
        for (int i = 0; i < LETTERS.length(); i++) {
            float cy = letterCenterY(i);
            if (cy < railY - letterSizePx || cy > railY + railH + letterSizePx) continue;
            String ch = String.valueOf(LETTERS.charAt(i));
            float d = letterFocus < 0f ? Math.abs(i - selectedLetter) : Math.abs(i - letterFocus);
            // Niagara-style wheel lens: the letter under the finger is largest, neighbours fall off smoothly.
            float scale = Math.max(0.42f, 1.30f - 0.26f * d);
            float fade = Math.max(0.22f, 1f - 0.17f * d);
            if (i == selectedLetter) {
                scale += 0.05f * letterPulse;
                fade = 1f;
            }
            float closeness = Math.max(0f, 1f - d / 3.2f);
            float bulge = dir * bulgeMax * closeness * closeness;
            text.setColor(Color.argb(Math.round(baseA * fade * alpha), r, g, b));
            canvas.save();
            canvas.translate(cx + bulge, cy);
            canvas.scale(scale, scale);
            canvas.drawText(ch, 0f, baseY, text);
            canvas.restore();
        }
        canvas.restore();
    }

    private void drawArc(Canvas canvas, float alpha) {
        float iconR = dp(27f);
        // fading ghosts of icons that belonged to the previous letter
        if (!arcGhosts.isEmpty()) {
            float gt = Math.max(0f, Math.min(1f, arcAnim * 2.2f));
            float ga = alpha * (1f - gt);
            if (ga > 0.01f) {
                for (ArcGhost g : arcGhosts) {
                    if (g.app == null) continue;
                    drawRoundIcon(canvas, g.app, g.x, g.y, iconR * (1f - 0.16f * gt), ga, false, false);
                }
            }
        }
        if (arcItems.isEmpty()) return;
        for (int i = 0; i < arcItems.size(); i++) {
            ArcItem it = arcItems.get(i);
            if (it.app == null) continue;
            float t = (arcAnim - it.delay) / Math.max(0.05f, 1f - it.delay);
            t = Math.max(0f, Math.min(1f, t));
            if (t <= 0f) continue;
            float e = easeOutSoftBack(t);
            float u = 1f - e;
            float ax = u * u * it.fromX + 2f * u * e * it.ctrlX + e * e * it.cx;
            float ay = u * u * it.fromY + 2f * u * e * it.ctrlY + e * e * it.cy + bobY(i);
            boolean sel = i == selectedArc;
            float vis = Math.min(1f, t * 2.6f);
            float r = iconR * (0.62f + 0.38f * Math.min(1.05f, Math.max(0f, e))) * (sel ? (fullscreen ? 1.08f : 1.15f) : 1f) * bobScale(i);
            float a = alpha * vis;
            drawRoundIcon(canvas, it.app, ax, ay, r, a, sel, fullscreen);
            if (sel) {
                drawLabel(canvas, fullscreen ? "全屏打开" : it.app.label, ax, ay + r + dp(13f), alpha);
            }
        }
    }

    /** Frosted glass rim and configurable colored icon border. */
    private void drawIconEdge(Canvas canvas, float cx, float cy, float r, float alpha, boolean sel) {
        float aa = Math.max(0f, Math.min(1f, alpha));
        if (aa <= 0.01f) return;
        stroke.setStyle(Paint.Style.STROKE);
        // Soft frosted-glass feathered rings outside the plate.
        for (int i = 0; i < 3; i++) {
            stroke.setStrokeWidth(dp(1.9f - i * 0.38f));
            stroke.setColor(Color.argb(Math.round((46f - i * 10f) * aa), 255, 255, 255));
            canvas.drawCircle(cx, cy, r + dp(2.4f - i * 0.6f), stroke);
        }
        // Inner frosted glass ring.
        stroke.setStrokeWidth(Math.max(1f, density * 1.0f));
        stroke.setColor(Color.argb(Math.round(58f * aa), 255, 255, 255));
        canvas.drawCircle(cx, cy, r - dp(1.1f), stroke);
        // User-configurable border color.
        int bc = Config.colorInt(config == null ? "#FFFFFF" : config.iconBorderColor, Color.WHITE);
        stroke.setStrokeWidth((sel ? 2.4f : 1.55f) * density);
        stroke.setColor(Color.argb(Math.round((sel ? 255f : 190f) * aa),
                Color.red(bc), Color.green(bc), Color.blue(bc)));
        canvas.drawCircle(cx, cy, r, stroke);
        // Bottom glass refraction arc.
        stroke.setStrokeWidth(Math.max(1f, density * 1.15f));
        stroke.setColor(Color.argb(Math.round(72f * aa), 255, 255, 255));
        tmp.set(cx - r * 0.84f, cy - r * 0.84f, cx + r * 0.84f, cy + r * 0.84f);
        canvas.drawArc(tmp, 28f, 124f, false, stroke);
    }

    private void drawRoundIcon(Canvas canvas, AppRepo.App app, float ax, float ay, float r, float a, boolean sel, boolean full) {
        if (app == null || a <= 0.01f) return;
        float aa = Math.max(0f, Math.min(1f, a));
        int plateA = Math.round(210f * (config.panelOpacity / 100f) * aa);
        // 3D floating shadows, no halo glow.
        tmp.set(ax - r * 0.78f, ay + r * 0.98f, ax + r * 0.78f, ay + r * 1.28f);
        fill.setColor(Color.argb(Math.round(40f * aa), 0, 0, 0));
        canvas.drawOval(tmp, fill);
        tmp.set(ax - r * 0.56f, ay + r * 1.04f, ax + r * 0.56f, ay + r * 1.24f);
        fill.setColor(Color.argb(Math.round(56f * aa), 0, 0, 0));
        canvas.drawOval(tmp, fill);
        fill.setColor(Color.argb(plateA, 28, 33, 45));
        canvas.drawCircle(ax, ay, r, fill);
        float inner = r * 0.86f;
        if (app.bitmap != null && !app.bitmap.isRecycled()) {
            iconRect.set(ax - inner, ay - inner, ax + inner, ay + inner);
            clipPath.reset();
            clipPath.addCircle(ax, ay, inner, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(clipPath);
            iconPaint.setAlpha(Math.round(255f * aa));
            canvas.drawBitmap(app.bitmap, null, iconRect, iconPaint);
            iconPaint.setAlpha(255);
            canvas.restore();
        }
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(Math.max(1f, density * 1.15f));
        stroke.setColor(Color.argb(Math.round(85f * aa), 255, 255, 255));
        tmp.set(ax - r * 0.72f, ay - r * 0.72f, ax + r * 0.72f, ay + r * 0.72f);
        canvas.drawArc(tmp, 202f, 78f, false, stroke);
        drawIconEdge(canvas, ax, ay, r, aa, sel);
    }

    private void drawCenterCrop(Canvas canvas, Bitmap bmp, float x, float y, float w, float h, int alpha) {
        int bw = bmp.getWidth();
        int bh = bmp.getHeight();
        float scale = Math.max(w / bw, h / bh);
        float sw = w / scale;
        float sh = h / scale;
        float sl = (bw - sw) / 2f;
        float st = (bh - sh) / 2f;
        srcTmp.set(Math.round(sl), Math.round(st), Math.round(sl + sw), Math.round(st + sh));
        dstTmp.set(x, y, x + w, y + h);
        bgBitmapPaint.setAlpha(alpha);
        canvas.drawBitmap(bmp, srcTmp, dstTmp, bgBitmapPaint);
    }

    private void drawEffect(Canvas canvas) {
        float t = Math.max(0f, Math.min(1f, effectT));
        float a = 1f - t;
        if ("flash".equals(effectType)) {
            fill.setColor(Color.argb(Math.round(0.32f * (1f - t) * 255f), 255, 255, 255));
            canvas.drawRect(0, 0, W, H, fill);
            return;
        }
        int idx = -1;
        if (mode == MODE_FAN) idx = selectedFan;
        else if (mode == MODE_LETTER) idx = selectedArc;
        float cx = effectX;
        float cy = effectY;
        if (mode == MODE_FAN && idx >= 0 && idx < fanItems.size()) {
            cx = fanItems.get(idx).cx;
            cy = fanItems.get(idx).cy;
        } else if (mode == MODE_LETTER && idx >= 0 && idx < arcItems.size()) {
            cx = arcItems.get(idx).cx;
            cy = arcItems.get(idx).cy;
        }
        if ("ripple".equals(effectType)) {
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth((2.6f - 1.6f * t) * density);
            stroke.setColor(Color.argb(Math.round(0.75f * a * 255f), 96, 182, 255));
            canvas.drawCircle(cx, cy, dp(26f) + dp(84f) * t, stroke);
            stroke.setColor(Color.argb(Math.round(0.4f * a * 255f), 255, 255, 255));
            canvas.drawCircle(cx, cy, dp(26f) + dp(52f) * t, stroke);
        } else {
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(3f * density);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setColor(Color.argb(Math.round(0.85f * a * 255f), 96, 182, 255));
            float px = originX + (cx - originX) * Math.min(1f, t * 2f);
            float py = originY + (cy - originY) * Math.min(1f, t * 2f);
            canvas.drawLine(originX, originY, px, py, stroke);
            canvas.drawCircle(cx, cy, dp(26f) * (1f + 0.25f * (1f - a)), stroke);
        }
        stroke.setStrokeCap(Paint.Cap.BUTT);
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAll();
        super.onDetachedFromWindow();
    }
}
