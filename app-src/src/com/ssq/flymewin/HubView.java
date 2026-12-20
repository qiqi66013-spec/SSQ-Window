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
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * One hardware-accelerated canvas handles the fan, the letter rail and the app panel.
 * Everything is drawn from pre-rendered bitmaps with no per-frame layout work, so the
 * animation follows the display's own VSync / refresh rate.
 */
public final class HubView extends View {
    public interface Listener {
        void onLaunch(AppRepo.App app, Config.Preset preset);

        void onLaunchFullscreen(AppRepo.App app);

        void onDismiss();
    }

    public static final int MODE_NONE = 0;
    public static final int MODE_FAN_DRAG = 1;
    public static final int MODE_LETTER_DRAG = 2;
    public static final int MODE_FAN_TOUCH = 3;
    public static final int MODE_LETTER_RAIL = 4;
    public static final int MODE_APP_PANEL = 5;

    private static final String LETTERS = AppRepo.LETTERS;

    private static final class FanItem {
        AppRepo.App app;
        Config.Preset preset;
        float angle;
        float cx;
        float cy;
    }

    private static final class Slot {
        char label;
        String text;
        float x;
        float y;
        float w;
        float h;
    }

    private Config config = new Config();
    private AppRepo repo;
    private final Listener listener;
    private final float density;
    private final float scaledDensity;
    private int W;
    private int H;

    private int mode = MODE_NONE;
    private int corner = 0;
    private float anim = 0f;
    private float panelAnim = 1f;
    private ValueAnimator animator;
    private ValueAnimator panelAnimator;
    private float fingerX;
    private float fingerY;

    private final List<FanItem> fanItems = new ArrayList<>();
    private int selectedFan = -1;
    private int pressedFan = -1;
    private float fanRadius;
    private float selectPulse = 0f;
    private ValueAnimator pulseAnim;

    private boolean effectActive = false;
    private float effectT = 0f;
    private String effectType = "beam";
    private float effectOriginX, effectOriginY, effectTargetX, effectTargetY;
    private ValueAnimator effectAnimator;
    private final Path effectPath = new Path();

    private final List<Slot> slots = new ArrayList<>();
    private int selectedLetter = -1;
    private int pressedLetter = -1;
    private float railX;
    private float railY;
    private float railW;
    private float railH;
    private float cellH;
    private float letterSizePx;
    private Typeface letterTypeface;
    private String letterTypefaceFamily = "";
    private int letterTypefaceWeight = -1;
    private final Typeface uiTypeface = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final Paint fingerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float dragStartFingerX;
    private float dragStartFingerY;
    private float dragLagX;
    private float dragLagY;

    private String panelLetter = "";
    private List<AppRepo.App> panelApps = new ArrayList<>();
    private final RectF panelRect = new RectF();
    private float rowH;
    private float panelMaxScroll;
    private float panelScroll;
    private float panelOverscroll;
    private ValueAnimator scrollSpringAnim;
    private boolean panelScrolling;
    private int pressedRow = -1;
    private int pressedSmall = -1;
    private float downX;
    private float downY;
    private float scrollStart;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fanGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint bgBitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint.FontMetrics fm = new Paint.FontMetrics();
    private final RectF tmp = new RectF();
    private final Rect iconTmp = new Rect();
    private final Rect srcTmp = new Rect();
    private final RectF dstTmp = new RectF();
    private final Path clipPath = new Path();
    private final Path iconClip = new Path();
    private final RectF iconRect = new RectF();
    private Bitmap letterBgImage;
    private boolean dragInPanel;
    private float dragPanelBaseY;
    private float dragRowStart;
    private int panelVisibleRows = 1;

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
        if (mode == MODE_FAN_DRAG || mode == MODE_FAN_TOUCH) buildFan();
        else if (mode == MODE_LETTER_DRAG || mode == MODE_LETTER_RAIL || mode == MODE_APP_PANEL) {
            buildRail();
            if (mode == MODE_APP_PANEL || (mode == MODE_LETTER_DRAG && selectedLetter >= 0)) buildPanel();
        }
    }

    // ------------------------------------------------------------------ public states

    public void showFanDrag(int corner, float fx, float fy) {
        stopAnim();
        this.corner = corner;
        this.mode = MODE_FAN_DRAG;
        buildFan();
        fingerX = fx;
        fingerY = fy;
        dragStartFingerX = fx;
        dragStartFingerY = fy;
        dragLagX = 0f;
        dragLagY = 0f;
        panelOverscroll = 0f;
        selectedFan = selectFan(fx, fy);
        selectPulse = 0f;
        haptic();
        animateIn(190, true);
    }

    public void showLetterDrag(int corner, float fx, float fy) {
        stopAnim();
        this.corner = corner;
        this.mode = MODE_LETTER_DRAG;
        buildRail();
        fingerX = fx;
        fingerY = fy;
        dragStartFingerX = fx;
        dragStartFingerY = fy;
        dragLagX = 0f;
        dragLagY = 0f;
        panelOverscroll = 0f;
        int idx = letterAt(fx, fy);
        selectedLetter = idx >= 0 ? idx : -1;
        pressedRow = -1;
        pressedSmall = -1;
        dragInPanel = false;
        dragPanelBaseY = 0f;
        dragRowStart = 0f;
        panelAnim = 1f;
        if (selectedLetter >= 0) {
            setPanelData(String.valueOf(LETTERS.charAt(selectedLetter)));
        }
        animateIn(160, false);
    }

    public void showFanTouch(int corner) {
        stopAnim();
        this.corner = corner;
        this.mode = MODE_FAN_TOUCH;
        dragLagX = 0f;
        dragLagY = 0f;
        buildFan();
        selectedFan = -1;
        pressedFan = -1;
        animateIn(190, true);
    }

    public void showLetterRail(int corner, String initial) {
        stopAnim();
        this.corner = corner;
        this.mode = MODE_LETTER_RAIL;
        dragLagX = 0f;
        dragLagY = 0f;
        buildRail();
        selectedLetter = initial == null ? -1 : LETTERS.indexOf(initial);
        pressedLetter = -1;
        animateIn(160, false);
    }

    private void setPanelData(String letter) {
        this.panelLetter = letter == null ? "" : letter;
        this.panelApps = repo == null ? new ArrayList<AppRepo.App>() : repo.byInitial(panelLetter);
        this.panelScroll = 0f;
        this.panelScrolling = false;
        this.pressedRow = -1;
        buildPanel();
    }

    public void showPanel(String letter) {
        if (scrollSpringAnim != null) {
            scrollSpringAnim.cancel();
            scrollSpringAnim = null;
        }
        this.mode = MODE_APP_PANEL;
        this.panelLetter = letter == null ? "" : letter;
        this.selectedLetter = LETTERS.indexOf(panelLetter);
        this.panelScroll = 0f;
        this.panelOverscroll = 0f;
        this.panelScrolling = false;
        this.pressedRow = -1;
        this.pressedSmall = -1;
        setPanelData(panelLetter);
        buildRail();
        buildPanel();
        if (panelAnimator != null) panelAnimator.cancel();
        panelAnim = 0f;
        panelAnimator = ValueAnimator.ofFloat(0f, 1f);
        panelAnimator.setDuration(Math.max(60, (long) (130 * config.animScale)));
        panelAnimator.setInterpolator(new DecelerateInterpolator(1.8f));
        panelAnimator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                panelAnim = (Float) animation.getAnimatedValue();
                invalidate();
            }
        });
        panelAnimator.start();
        invalidate();
    }

    public void dragMove(float fx, float fy) {
        fingerX = fx;
        fingerY = fy;
        float spring = config == null ? 0.65f : Math.max(0f, Math.min(1f, config.dragSpring / 100f));
        float maxLag = (2f + 10f * spring) * density;
        dragLagX = clampF((fx - dragStartFingerX) * 0.055f * spring, -maxLag, maxLag);
        dragLagY = clampF((fy - dragStartFingerY) * 0.055f * spring, -maxLag, maxLag);
        if (mode == MODE_FAN_DRAG) {
            int sel = selectFan(fx, fy);
            if (sel != selectedFan) {
                selectedFan = sel;
                haptic();
                pulse();
            }
        } else if (mode == MODE_LETTER_DRAG) {
            int idx = letterAt(fx, fy);
            if (idx >= 0) {
                if (idx != selectedLetter) {
                    selectedLetter = idx;
                    setPanelData(String.valueOf(LETTERS.charAt(idx)));
                    haptic();
                }
                dragInPanel = false;
                pressedRow = -1;
                pressedSmall = -1;
            } else if (!panelRect.isEmpty() && panelRect.contains(fx, fy)) {
                // Finger moved into the app list. Moving up/down walks the selection through
                // the whole list (not only the visible rows); the list scrolls along with it.
                if (!dragInPanel) {
                    dragInPanel = true;
                    dragPanelBaseY = fy;
                    int startRow = panelRowAt(fx, fy);
                    dragRowStart = Math.max(0, startRow);
                }
                int total = panelApps.size();
                if (total == 0) {
                    pressedRow = -1;
                    pressedSmall = -1;
                } else {
                    float deltaRows = (fy - dragPanelBaseY) / Math.max(1f, rowH);
                    int row = (int) Math.round(dragRowStart + deltaRows);
                    row = Math.max(0, Math.min(total - 1, row));
                    pressedRow = row;
                    int maxFirst = Math.max(0, total - panelVisibleRows);
                    int first = Math.max(0, Math.min(maxFirst, row - panelVisibleRows / 2));
                    float targetScroll = Math.max(0f, Math.min(panelMaxScroll, first * rowH));
                    int oldFirst = Math.max(0, (int) (panelScroll / Math.max(1f, rowH)));
                    int nextFirst = Math.max(0, (int) (targetScroll / Math.max(1f, rowH)));
                    if (nextFirst != oldFirst) {
                        float dir = nextFirst > oldFirst ? 1f : -1f;
                        float sp = Math.max(0f, Math.min(1f, config.dragSpring / 100f));
                        panelOverscroll = dir * 5f * sp * density;
                        springPanelOverscroll(160L);
                    }
                    panelScroll = targetScroll;
                    pressedSmall = inSmallButtonZone(fx) ? row : -1;
                }
            } else {
                dragInPanel = false;
                pressedRow = -1;
                pressedSmall = -1;
            }
        }
        invalidate();
    }

    public int getSelectedFan() {
        return selectedFan;
    }

    public int getSelectedLetter() {
        return selectedLetter;
    }

    public String getSelectedLetterLabel() {
        if (selectedLetter < 0 || selectedLetter >= LETTERS.length()) return null;
        return String.valueOf(LETTERS.charAt(selectedLetter));
    }

    public AppRepo.App fanApp(int index) {
        if (index < 0 || index >= fanItems.size()) return null;
        return fanItems.get(index).app;
    }

    public Config.Preset fanPreset(int index) {
        if (index < 0 || index >= fanItems.size()) return null;
        return fanItems.get(index).preset;
    }

    public boolean isInteractive() {
        return mode == MODE_FAN_TOUCH || mode == MODE_LETTER_RAIL || mode == MODE_APP_PANEL;
    }

    public void hide() {
        stopAnim();
        if (panelAnimator != null) panelAnimator.cancel();
        if (pulseAnim != null) pulseAnim.cancel();
        if (scrollSpringAnim != null) {
            scrollSpringAnim.cancel();
            scrollSpringAnim = null;
        }
        selectPulse = 0f;
        dragLagX = 0f;
        dragLagY = 0f;
        panelOverscroll = 0f;
        mode = MODE_NONE;
        selectedFan = -1;
        selectedLetter = -1;
        pressedFan = -1;
        pressedLetter = -1;
        pressedRow = -1;
        pressedSmall = -1;
        panelApps = new ArrayList<>();
        panelLetter = "";
        invalidate();
    }

    // ------------------------------------------------------------------ geometry

    private void buildFan() {
        fanItems.clear();
        fanRadius = (config != null ? config.fanRadius : 180f) * density;
        List<AppRepo.App> apps = new ArrayList<>();
        List<Config.Preset> presets = new ArrayList<>();
        if (config != null && config.presets != null) {
            for (Config.Preset p : config.presets) {
                if (presets.size() >= 6) break;
                AppRepo.App a = repo == null ? null : repo.byPkg(p.pkg);
                if (a == null) continue;
                apps.add(a);
                presets.add(p);
            }
        }
        if (apps.isEmpty() && repo != null) {
            List<AppRepo.App> all = repo.all();
            for (int i = 0; i < all.size() && i < 6; i++) {
                apps.add(all.get(i));
                presets.add(null);
            }
        }
        int n = apps.size();
        float from = 12f;
        float to = 78f;
        for (int i = 0; i < n; i++) {
            FanItem it = new FanItem();
            it.app = apps.get(i);
            it.preset = presets.get(i);
            it.angle = n == 1 ? 45f : from + (to - from) * i / (n - 1);
            double rad = Math.toRadians(it.angle);
            float dir = corner == 0 ? 1f : -1f;
            it.cx = (corner == 0 ? 0 : W) + dir * (float) Math.cos(rad) * fanRadius;
            it.cy = H - (float) Math.sin(rad) * fanRadius;
            fanItems.add(it);
        }
    }

    private int selectFan(float x, float y) {
        // Only an icon under the finger counts; releasing away from every icon cancels.
        int best = -1;
        float bestD = (34f * density) * (34f * density);
        for (int i = 0; i < fanItems.size(); i++) {
            FanItem it = fanItems.get(i);
            float dx = x - it.cx;
            float dy = y - it.cy;
            float d = dx * dx + dy * dy;
            if (d < bestD) {
                bestD = d;
                best = i;
            }
        }
        return best;
    }

    private int fanAt(float x, float y) {
        int best = -1;
        float bestD = (34f * density) * (34f * density);
        for (int i = 0; i < fanItems.size(); i++) {
            FanItem it = fanItems.get(i);
            float dx = x - it.cx;
            float dy = y - it.cy + 0f;
            float d = dx * dx + dy * dy;
            if (d < bestD) {
                bestD = d;
                best = i;
            }
        }
        return best;
    }

    private void buildRail() {
        slots.clear();
        int n = LETTERS.length();
        float startY = H * config.letterY / 100f;
        float height = config.letterH > 0f ? H * config.letterH / 100f : H - startY - 10f * density;
        float maxHeight = H - startY - 4f * density;
        if (height > maxHeight) height = maxHeight;
        if (height < 80f * density) {
            startY = Math.max(0f, H * 0.04f);
            maxHeight = H - startY - 4f * density;
            height = Math.min(Math.max(height, 80f * density), maxHeight);
        }
        cellH = height / n;
        float fontMul = config == null ? 1f : Math.max(0.75f, Math.min(1.5f, config.fontScale));
        letterSizePx = Math.min(config.letterSize * fontMul * scaledDensity, cellH * 0.78f);
        railW = config.letterW > 0f ? config.letterW * density
                : Math.max(letterSizePx * 1.9f, 40f * density);
        railX = corner == 0 ? config.letterX * density : W - config.letterX * density - railW;
        railX = Math.max(0f, Math.min(W - railW, railX));
        railY = startY;
        railH = height;
        updateGestureExclusion();
        for (int i = 0; i < n; i++) {
            Slot s = new Slot();
            s.label = LETTERS.charAt(i);
            s.text = String.valueOf(s.label);
            s.x = railX;
            s.y = railY + i * cellH;
            s.w = railW;
            s.h = cellH;
            slots.add(s);
        }
    }

    private int letterAt(float x, float y) {
        if (slots.isEmpty()) return -1;
        if (x < railX || x > railX + railW) return -1;
        if (y < railY || y > railY + railH) return -1;
        int idx = (int) ((y - railY) / cellH);
        if (idx < 0 || idx >= slots.size()) return -1;
        return idx;
    }

    private void updateGestureExclusion() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Rect r = new Rect((int) railX, (int) railY, (int) (railX + railW), (int) (railY + railH));
                setSystemGestureExclusionRects(Collections.singletonList(r));
            }
        } catch (Throwable ignored) {
        }
    }

    private void buildPanel() {
        panelRect.setEmpty();
        rowH = 50f * density;
        float headerH = 30f * density;
        float pad = 10f * density;
        int count = Math.max(1, panelApps.size());
        int maxRows = Math.min(7, count);
        float avail = H - 24f * density - headerH - 2 * pad;
        int fit = Math.max(1, (int) (avail / rowH));
        if (maxRows > fit) maxRows = fit;
        panelVisibleRows = Math.max(1, maxRows);
        float panelW = Math.min(212f * density, Math.max(150f * density, W - railW - 24f * density));
        float panelH = headerH + maxRows * rowH + 2 * pad;
        float x = corner == 0 ? railX + railW + 8f * density : railX - 8f * density - panelW;
        x = Math.max(8f * density, Math.min(W - 8f * density - panelW, x));
        float letterCenter = railY + (Math.max(0, selectedLetter) + 0.5f) * cellH;
        float y = letterCenter - panelH / 2f;
        y = Math.max(12f * density, Math.min(H - 12f * density - panelH, y));
        panelRect.set(x, y, x + panelW, y + panelH);
        panelMaxScroll = Math.max(0f, panelApps.size() * rowH - maxRows * rowH);
    }

    public int letterIndexAt(float x, float y) {
        return letterAt(x, y);
    }

    public boolean panelContains(float x, float y) {
        return !panelRect.isEmpty() && panelRect.contains(x, y);
    }

    private boolean inSmallButtonZone(float x) {
        if (corner == 0) return x <= panelRect.left + 58f * density;
        return x >= panelRect.right - 58f * density;
    }

    public int panelSmallButtonAt(float x, float y) {
        int row = panelRowAt(x, y);
        if (row < 0) return -1;
        return inSmallButtonZone(x) ? row : -1;
    }

    public AppRepo.App pressedPanelApp() {
        if (pressedRow < 0 || pressedRow >= panelApps.size()) return null;
        return panelApps.get(pressedRow);
    }

    public boolean isSmallButtonPressed() {
        return pressedSmall >= 0;
    }

    public AppRepo.App singleAppForLetter(String letter) {
        if (repo == null || letter == null) return null;
        List<AppRepo.App> list = repo.byInitial(letter);
        return list.size() == 1 ? list.get(0) : null;
    }

    public AppRepo.App panelAppAt(float x, float y) {
        int row = panelRowAt(x, y);
        if (row < 0 || row >= panelApps.size()) return null;
        return panelApps.get(row);
    }

    private int panelRowAt(float x, float y) {
        if (!panelRect.contains(x, y)) return -1;
        float pad = 10f * density;
        float headerH = 30f * density;
        float top = panelRect.top + pad + headerH;
        float ry = y - top + panelScroll;
        if (ry < 0) return -1;
        int idx = (int) (ry / rowH);
        return idx >= 0 && idx < panelApps.size() ? idx : -1;
    }

    // ------------------------------------------------------------------ animation

    private void animateIn(long duration, boolean overshoot) {
        if (animator != null) animator.cancel();
        anim = 0f;
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(Math.max(60, (long) (duration * config.animScale)));
        animator.setInterpolator(overshoot ? new OvershootInterpolator(0.85f) : new DecelerateInterpolator(1.9f));
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                anim = (Float) animation.getAnimatedValue();
                postInvalidateOnAnimation();
            }
        });
        animator.start();
    }

    private void stopAnim() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    private void haptic() {
        if (config == null || !config.haptic) return;
        try {
            Vibrator v = (Vibrator) getContext().getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null && v.hasVibrator()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    int amp = Math.max(1, Math.min(255, config.hapticStrength));
                    v.vibrate(VibrationEffect.createOneShot(14, amp));
                } else {
                    v.vibrate(12);
                }
                return;
            }
        } catch (Throwable ignored) {
        }
        try {
            performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
        } catch (Throwable ignored) {
        }
    }

    private static float clampF(float v, float lo, float hi) {
        if (Float.isNaN(v)) return lo;
        return Math.max(lo, Math.min(hi, v));
    }

    private Typeface letterTypeface() {
        int weight = Math.max(100, Math.min(900, config == null ? 500 : config.letterWeight));
        String family = config == null ? "sans-serif" : Config.fontOf(config.letterFont);
        if (letterTypeface == null || weight != letterTypefaceWeight || !family.equals(letterTypefaceFamily)) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                letterTypeface = Typeface.create(family, weight);
            } else {
                letterTypeface = Typeface.create(family, weight >= 600 ? Typeface.BOLD : Typeface.NORMAL);
            }
            letterTypefaceWeight = weight;
            letterTypefaceFamily = family;
        }
        return letterTypeface;
    }

    private float sp(float base) {
        float mul = config == null ? 1f : Math.max(0.75f, Math.min(1.5f, config.fontScale));
        return base * mul * scaledDensity;
    }

    private float controlOpacity() {
        return config == null ? 1f : Math.max(0.2f, Math.min(1f, config.hubOpacity / 100f));
    }

    private float cardOpacity() {
        return config == null ? 0.96f : Math.max(0.2f, Math.min(1f, config.panelOpacity / 100f));
    }

    private void springPanelOverscroll(long duration) {
        float start = panelOverscroll;
        if (Math.abs(start) < 0.01f) return;
        if (scrollSpringAnim != null) scrollSpringAnim.cancel();
        scrollSpringAnim = ValueAnimator.ofFloat(start, 0f);
        scrollSpringAnim.setDuration(Math.max(90, (long) (duration * Math.max(0.4f, config.animScale))));
        scrollSpringAnim.setInterpolator(new OvershootInterpolator(2.2f));
        scrollSpringAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                panelOverscroll = (Float) animation.getAnimatedValue();
                postInvalidateOnAnimation();
            }
        });
        scrollSpringAnim.start();
    }

    private void pulse() {
        if (pulseAnim != null) pulseAnim.cancel();
        selectPulse = 0f;
        pulseAnim = ValueAnimator.ofFloat(0f, 1f);
        pulseAnim.setDuration(Math.max(90, (long) (230 * config.animScale)));
        pulseAnim.setInterpolator(new OvershootInterpolator(2.4f));
        pulseAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                selectPulse = (Float) animation.getAnimatedValue();
                postInvalidateOnAnimation();
            }
        });
        pulseAnim.start();
    }

    // ------------------------------------------------------------------ touch

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (mode == MODE_NONE || effectActive) return false;
        float x = ev.getX();
        float y = ev.getY();
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = x;
                downY = y;
                if (mode == MODE_FAN_TOUCH) {
                    pressedFan = fanAt(x, y);
                    return true;
                }
                if (mode == MODE_LETTER_RAIL) {
                    pressedLetter = letterAt(x, y);
                    if (pressedLetter >= 0) {
                        selectedLetter = pressedLetter;
                        haptic();
                    }
                    invalidate();
                    return true;
                }
                if (mode == MODE_APP_PANEL) {
                    if (scrollSpringAnim != null) {
                        scrollSpringAnim.cancel();
                        scrollSpringAnim = null;
                    }
                    panelOverscroll = 0f;
                    pressedRow = panelRowAt(x, y);
                    pressedSmall = panelSmallButtonAt(x, y);
                    scrollStart = panelScroll;
                    panelScrolling = false;
                    int li = letterAt(x, y);
                    pressedLetter = (pressedRow < 0 && li >= 0) ? li : -1;
                    return true;
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (mode == MODE_FAN_TOUCH) {
                    pressedFan = fanAt(x, y);
                    return true;
                }
                if (mode == MODE_LETTER_RAIL) {
                    int li = letterAt(x, y);
                    if (li >= 0 && li != pressedLetter) {
                        pressedLetter = li;
                        selectedLetter = li;
                        haptic();
                        invalidate();
                    }
                    return true;
                }
                if (mode == MODE_APP_PANEL) {
                    if (Math.abs(y - downY) > 8f * density) {
                        panelScrolling = true;
                        pressedSmall = -1;
                        float raw = scrollStart + (downY - y);
                        float spring = Math.max(0f, Math.min(1f, config.dragSpring / 100f));
                        float resist = 0.22f + 0.28f * spring;
                        if (raw < 0f) {
                            panelScroll = 0f;
                            panelOverscroll = raw * resist;
                        } else if (raw > panelMaxScroll) {
                            panelScroll = panelMaxScroll;
                            panelOverscroll = (raw - panelMaxScroll) * resist;
                        } else {
                            panelScroll = raw;
                            panelOverscroll = 0f;
                        }
                        invalidate();
                    }
                    return true;
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (mode == MODE_FAN_TOUCH) {
                    int idx = fanAt(x, y);
                    if (idx >= 0) {
                        launchFan(idx);
                    } else {
                        fireDismiss();
                    }
                    return true;
                }
                if (mode == MODE_LETTER_RAIL) {
                    int idx = letterAt(x, y);
                    if (idx < 0) {
                        // Slid outside the rail: close it.
                        fireDismiss();
                        return true;
                    }
                    pressedLetter = -1;
                    haptic();
                    String letter = String.valueOf(LETTERS.charAt(idx));
                    AppRepo.App single = singleAppForLetter(letter);
                    if (single != null) {
                        if (listener != null) listener.onLaunch(single, presetForPkg(single.pkg));
                    } else {
                        showPanel(letter);
                    }
                    return true;
                }
                if (mode == MODE_APP_PANEL) {
                    if (panelScrolling && Math.abs(panelOverscroll) > 0.01f) {
                        springPanelOverscroll(260L);
                    }
                    if (!panelScrolling) {
                        int row = panelRowAt(x, y);
                        if (row >= 0) {
                            AppRepo.App app = panelApps.get(row);
                            boolean small = panelSmallButtonAt(x, y) >= 0;
                            if (listener != null && app != null) {
                                if (small) listener.onLaunch(app, presetForPkg(app.pkg));
                                else listener.onLaunchFullscreen(app);
                            }
                            return true;
                        }
                        int li = letterAt(x, y);
                        if (li >= 0) {
                            haptic();
                            showPanel(String.valueOf(LETTERS.charAt(li)));
                            return true;
                        }
                    }
                    if (!panelScrolling) fireDismiss();
                    panelScrolling = false;
                    return true;
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (mode == MODE_APP_PANEL && Math.abs(panelOverscroll) > 0.01f) {
                    springPanelOverscroll(240L);
                }
                panelScrolling = false;
                if (mode == MODE_FAN_TOUCH) pressedFan = -1;
                if (mode == MODE_LETTER_RAIL) pressedLetter = -1;
                if (mode == MODE_APP_PANEL) {
                    pressedRow = -1;
                    pressedSmall = -1;
                    pressedLetter = -1;
                }
                return true;
        }
        return true;
    }

    private void launchFan(int idx) {
        AppRepo.App app = fanApp(idx);
        if (app == null) {
            fireDismiss();
            return;
        }
        haptic();
        if (listener != null) listener.onLaunch(app, fanPreset(idx));
    }

    public Config.Preset presetForPkg(String pkg) {
        if (config == null || config.presets == null) return null;
        for (Config.Preset p : config.presets) {
            if (pkg.equals(p.pkg)) return p;
        }
        return null;
    }

    /**
     * The app that opens immediately when a letter is chosen: a configured preset whose
     * initial matches wins, otherwise the first app in that initial's list.
     */
    public AppRepo.App topAppForLetter(String letter) {
        if (repo == null || letter == null || letter.length() == 0) return null;
        if (config != null && config.presets != null) {
            for (Config.Preset p : config.presets) {
                AppRepo.App a = repo.byPkg(p.pkg);
                if (a != null && letter.equals(a.initial)) return a;
            }
        }
        List<AppRepo.App> list = repo.byInitial(letter);
        return list.isEmpty() ? null : list.get(0);
    }

    private void fireDismiss() {
        if (listener != null) listener.onDismiss();
    }

    // ------------------------------------------------------------------ drawing

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (mode == MODE_NONE || W <= 0 || H <= 0) return;
        float alpha = Math.max(0f, Math.min(1f, anim));
        float dimStrength = config == null ? 62f : Math.max(0f, Math.min(100f, config.summonOpacity));
        float dim = dimStrength / 100f * 0.55f;
        fill.setColor(Color.argb(Math.round(dim * alpha * 255f), 0, 0, 0));
        canvas.drawRect(0, 0, W, H, fill);
        boolean dragging = mode == MODE_FAN_DRAG || mode == MODE_LETTER_DRAG;
        boolean shifted = dragging && (Math.abs(dragLagX) > 0.05f || Math.abs(dragLagY) > 0.05f);
        if (shifted) {
            canvas.save();
            canvas.translate(dragLagX, dragLagY);
        }
        if (mode == MODE_FAN_DRAG || mode == MODE_FAN_TOUCH) {
            drawFan(canvas, alpha);
        } else {
            drawRail(canvas, alpha);
            if (mode == MODE_APP_PANEL || (mode == MODE_LETTER_DRAG && selectedLetter >= 0)) {
                drawPanel(canvas);
            }
        }
        if (dragging) drawFingerHalo(canvas, alpha);
        if (shifted) canvas.restore();
        if (effectActive || effectT > 0f) {
            drawLaunchEffect(canvas);
        }
    }

    private void drawFingerHalo(Canvas canvas, float alpha) {
        float sp = config == null ? 0.65f : Math.max(0f, Math.min(1f, config.dragSpring / 100f));
        if (sp <= 0.01f || alpha <= 0.01f) return;
        fingerPaint.setStyle(Paint.Style.FILL);
        fingerPaint.setColor(Color.argb(Math.round((0.08f + 0.06f * sp) * alpha * 255f), 130, 195, 255));
        canvas.drawCircle(fingerX, fingerY, (24f + 10f * sp) * density, fingerPaint);
        fingerPaint.setStyle(Paint.Style.STROKE);
        fingerPaint.setStrokeWidth(1.5f * density);
        fingerPaint.setColor(Color.argb(Math.round(0.45f * alpha * 255f), 220, 242, 255));
        canvas.drawCircle(fingerX, fingerY, (11f + 4f * sp) * density, fingerPaint);
    }

    private void drawLaunchEffect(Canvas canvas) {
        float t = Math.max(0f, Math.min(1f, effectT));
        float fade = Math.max(0f, 1f - t);
        if ("beam".equals(effectType)) {
            float ctrlX = corner == 0 ? 0f : W;
            float ctrlY = H;
            effectPath.reset();
            effectPath.moveTo(effectOriginX, effectOriginY);
            effectPath.quadTo(ctrlX, ctrlY, effectTargetX, effectTargetY);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
            stroke.setColor(Color.argb(Math.round(0.35f * fade * 255f), 120, 190, 255));
            stroke.setStrokeWidth(10f * density * (1f - 0.55f * t));
            canvas.drawPath(effectPath, stroke);
            stroke.setColor(Color.argb(Math.round(0.95f * fade * 255f), 220, 242, 255));
            stroke.setStrokeWidth(2.5f * density);
            canvas.drawPath(effectPath, stroke);
            float u = 1f - t;
            float px = u * u * effectOriginX + 2f * u * t * ctrlX + t * t * effectTargetX;
            float py = u * u * effectOriginY + 2f * u * t * ctrlY + t * t * effectTargetY;
            fill.setColor(Color.argb(Math.round(fade * 255f), 255, 255, 255));
            canvas.drawCircle(px, py, (2.2f + 2.2f * t) * density, fill);
        } else if ("ripple".equals(effectType)) {
            stroke.setStyle(Paint.Style.STROKE);
            for (int i = 0; i < 3; i++) {
                float p = (t + i * 0.16f) % 1f;
                float rr = (16f + 68f * p) * density;
                stroke.setColor(Color.argb(Math.round(0.55f * (1f - p) * fade * 255f), 130, 200, 255));
                stroke.setStrokeWidth((2.5f - 1.2f * p) * density);
                canvas.drawCircle(effectTargetX, effectTargetY, rr, stroke);
            }
            fill.setColor(Color.argb(Math.round(0.25f * fade * 255f), 255, 255, 255));
            canvas.drawCircle(effectTargetX, effectTargetY, 24f * density, fill);
        } else if ("flash".equals(effectType)) {
            fill.setColor(Color.argb(Math.round(0.45f * fade * 255f), 150, 210, 255));
            canvas.drawCircle(effectTargetX, effectTargetY, (24f + 55f * t) * density, fill);
            fill.setColor(Color.argb(Math.round(0.9f * fade * 255f), 255, 255, 255));
            canvas.drawCircle(effectTargetX, effectTargetY, (10f + 16f * t) * density, fill);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setColor(Color.argb(Math.round(0.8f * fade * 255f), 255, 255, 255));
            stroke.setStrokeWidth(2f * density);
            canvas.drawCircle(effectTargetX, effectTargetY, (20f + 50f * t) * density, stroke);
        }
    }

    /** Plays a small transition effect from the hot zone/icon before the app window is opened. */
    public void playLaunchEffect(String pkg, final Runnable end) {
        if (config == null || "none".equals(config.launchAnim) || effectActive
                || !(mode == MODE_FAN_DRAG || mode == MODE_FAN_TOUCH)) {
            if (end != null) end.run();
            return;
        }
        float tx = -1f, ty = -1f;
        for (FanItem it : fanItems) {
            if (it.app != null && pkg != null && pkg.equals(it.app.pkg)) {
                tx = it.cx;
                ty = it.cy;
                break;
            }
        }
        if (tx < 0f || ty < 0f) {
            if (end != null) end.run();
            return;
        }
        boolean circleStyle = "circle".equals(config.hotStyle);
        float hw = (circleStyle ? config.hotSize : config.hotW) * density / 2f;
        float hh = (circleStyle ? config.hotSize : config.hotH) * density / 2f;
        effectOriginX = corner == 0 ? config.hotX * density + hw : W - config.hotX * density - hw;
        effectOriginY = H - config.hotY * density - hh;
        effectTargetX = tx;
        effectTargetY = ty;
        effectType = config.launchAnim;
        effectActive = true;
        effectT = 0f;
        if (effectAnimator != null) effectAnimator.cancel();
        effectAnimator = ValueAnimator.ofFloat(0f, 1f);
        effectAnimator.setDuration(Math.max(90, (long) (190 * config.animScale)));
        effectAnimator.setInterpolator(new DecelerateInterpolator());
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
                effectT = 0f;
                invalidate();
                if (end != null) end.run();
            }
        });
        effectAnimator.start();
    }

    private void drawGhost(Canvas canvas, float alpha) {
        if (selectedFan < 0 || selectedFan >= fanItems.size()) return;
        Config.Preset preset = fanItems.get(selectedFan).preset;
        Rect r = Geometry.resolve(config, preset, corner, W, H, density);
        float a = Math.max(0f, Math.min(1f, anim));
        tmp.set(r);
        fill.setColor(Color.argb(Math.round(0.16f * a * 255f), 96, 182, 255));
        canvas.drawRoundRect(tmp, 18f * density, 18f * density, fill);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(2f * density);
        stroke.setColor(Color.argb(Math.round(0.85f * a * 255f), 96, 182, 255));
        canvas.drawRoundRect(tmp, 18f * density, 18f * density, stroke);
        text.setTypeface(uiTypeface);
        text.setColor(Color.argb(Math.round(0.95f * a * controlOpacity() * 255f), 255, 255, 255));
        text.setTextSize(sp(13f));
        text.setTextAlign(Paint.Align.CENTER);
        text.setShadowLayer(4f * density, 0, 1f * density, 0x99000000);
        text.getFontMetrics(fm);
        float ty = tmp.centerY() - (fm.ascent + fm.descent) / 2f;
        canvas.drawText("小窗 · 松手打开", tmp.centerX(), ty, text);
        text.clearShadowLayer();
    }

    private void drawFan(Canvas canvas, float alpha) {
        float rawAnim = anim;
        float uiMul = controlOpacity();
        float spring = Math.max(0f, Math.min(1f, config.dragSpring / 100f));
        boolean circleStyle = "circle".equals(config.hotStyle);
        float hw = (circleStyle ? config.hotSize : config.hotW) * density / 2f;
        float hh = (circleStyle ? config.hotSize : config.hotH) * density / 2f;
        // Transition starts at the visible hot zone centre and curves past the screen corner.
        float startX = corner == 0 ? config.hotX * density + hw : W - config.hotX * density - hw;
        float startY = H - config.hotY * density - hh;
        float ctrlX = corner == 0 ? 0f : W;
        float ctrlY = H;
        for (int i = 0; i < fanItems.size(); i++) {
            FanItem it = fanItems.get(i);
            boolean sel = i == selectedFan || (mode == MODE_FAN_TOUCH && i == pressedFan);
            float ia = Math.max(0f, rawAnim * 1.45f - i * 0.075f);
            float iaVis = Math.min(1f, ia);
            float selectedScale = 1.07f + (0.08f + 0.08f * spring) * selectPulse;
            float scale = (0.55f + 0.45f * iaVis) * (sel ? selectedScale : 1f);
            float radius = 23f * density * scale;
            float t = Math.max(0f, Math.min(1.02f, ia));
            float one = 1f - t;
            float cx = one * one * startX + 2f * one * t * ctrlX + t * t * it.cx;
            float cy = one * one * startY + 2f * one * t * ctrlY + t * t * it.cy;
            float alphaF = Math.min(1f, ia) * uiMul;
            // Soft halo behind every fan icon; selected icon gets a little extra light.
            int glowA = Math.round((sel ? 0.20f + 0.12f * selectPulse : 0.12f) * alphaF * 255f);
            fanGlow.setColor(Color.argb(glowA, 130, 195, 255));
            canvas.drawCircle(cx, cy, radius * (sel ? 1.75f : 1.55f), fanGlow);
            fanGlow.setColor(Color.argb(Math.round(0.08f * alphaF * 255f), 255, 255, 255));
            canvas.drawCircle(cx, cy, radius * 1.22f, fanGlow);
            fill.setColor(Color.argb(Math.round((sel ? 1f : 0.96f) * alphaF * 255f), 255, 255, 255));
            canvas.drawCircle(cx, cy, radius, fill);
            if (sel) {
                stroke.setStyle(Paint.Style.STROKE);
                stroke.setStrokeWidth(3f * density);
                stroke.setColor(Color.argb(Math.round(alphaF * 255f), 96, 182, 255));
                canvas.drawCircle(cx, cy, radius + 3.2f * density, stroke);
            }
            if (it.app != null && it.app.bitmap != null) {
                float iconR = Math.max(2f * density, radius - 2.5f * density * scale);
                iconRect.set(cx - iconR, cy - iconR, cx + iconR, cy + iconR);
                iconClip.reset();
                iconClip.addCircle(cx, cy, iconR, Path.Direction.CW);
                canvas.save();
                canvas.clipPath(iconClip);
                canvas.drawBitmap(it.app.bitmap, null, iconRect, iconPaint);
                canvas.restore();
            }
        }
    }

    private void drawRail(Canvas canvas, float alpha) {
        if (slots.isEmpty()) return;
        text.setTypeface(letterTypeface());
        float a = Math.max(0f, Math.min(1f, anim)) * controlOpacity();
        float pad = 5f * density;
        tmp.set(railX - pad, railY - pad, railX + railW + pad, railY + railH + pad);
        float bgAlpha = Math.max(0f, Math.min(1f, config.letterBgAlpha / 100f)) * a;
        boolean hasBg = false;
        if (letterBgImage != null && !letterBgImage.isRecycled() && bgAlpha > 0.001f) {
            clipPath.reset();
            clipPath.addRoundRect(tmp, 20f * density, 20f * density, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(clipPath);
            float bw = letterBgImage.getWidth();
            float bh = letterBgImage.getHeight();
            float scale = Math.max(tmp.width() / bw, tmp.height() / bh);
            float sw = tmp.width() / scale;
            float sh = tmp.height() / scale;
            float sl = (bw - sw) / 2f;
            float st = (bh - sh) / 2f;
            srcTmp.set(Math.round(sl), Math.round(st), Math.round(sl + sw), Math.round(st + sh));
            bgBitmapPaint.setAlpha(Math.round(bgAlpha * 255f));
            canvas.drawBitmap(letterBgImage, srcTmp, tmp, bgBitmapPaint);
            canvas.restore();
            hasBg = true;
        } else if (bgAlpha > 0.001f) {
            int color = Config.colorInt(config.letterBgColor, 0xFF1A1E28);
            fill.setColor(Color.argb(Math.round(bgAlpha * 255f), Color.red(color), Color.green(color), Color.blue(color)));
            canvas.drawRoundRect(tmp, 20f * density, 20f * density, fill);
            hasBg = true;
        }
        if (hasBg) {
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(1f * density);
            stroke.setColor(Color.argb(Math.round(0.12f * a * 255f), 255, 255, 255));
            canvas.drawRoundRect(tmp, 20f * density, 20f * density, stroke);
        }
        int letterText = Config.colorInt(config.letterColor, Color.WHITE);
        if (config.letterAutoContrast) {
            int bg = Config.colorInt(config.letterBgColor, 0xFF1A1E28);
            double lum = (0.299 * Color.red(bg) + 0.587 * Color.green(bg) + 0.114 * Color.blue(bg)) / 255.0;
            letterText = lum > 0.55 ? Color.BLACK : Color.WHITE;
        }
        text.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < slots.size(); i++) {
            Slot s = slots.get(i);
            boolean sel = i == selectedLetter || i == pressedLetter;
            if (sel) {
                float hl = railX <= 0.5f ? 0f : s.x + 4f * density;
                float hr = railX + railW >= W - 0.5f ? W : s.x + s.w - 4f * density;
                tmp.set(hl, s.y + 1f * density, hr, s.y + s.h - 1f * density);
                fill.setColor(Color.argb(Math.round(0.24f * a * 255f), 96, 182, 255));
                canvas.drawRoundRect(tmp, 12f * density, 12f * density, fill);
            }
            float size = letterSizePx * (sel ? 1.22f : 1f);
            text.setTextSize(size);
            if (sel) {
                text.setColor(Color.argb(Math.round(0.96f * a * 255f),
                        Color.red(ACCENT), Color.green(ACCENT), Color.blue(ACCENT)));
            } else {
                text.setColor(Color.argb(Math.round(0.95f * a * 255f),
                        Color.red(letterText), Color.green(letterText), Color.blue(letterText)));
            }
            text.getFontMetrics(fm);
            float ty = s.y + (s.h - (fm.ascent + fm.descent)) / 2f;
            canvas.drawText(s.text == null ? String.valueOf(s.label) : s.text, s.x + s.w / 2f, ty, text);
        }
    }

    private void drawLetterPreview(Canvas canvas, float alpha) {
        int idx = mode == MODE_LETTER_DRAG ? selectedLetter : pressedLetter;
        if (idx < 0 || idx >= LETTERS.length()) return;
        String letter = String.valueOf(LETTERS.charAt(idx));
        AppRepo.App app = topAppForLetter(letter);
        if (app == null) return;
        float a = Math.max(0f, Math.min(1f, anim)) * controlOpacity();
        float w = Math.min(206f * density, Math.max(140f * density, W - railW - 26f * density));
        float h = 58f * density;
        float x = corner == 0 ? railX + railW + 10f * density : railX - 10f * density - w;
        x = Math.max(8f * density, Math.min(W - 8f * density - w, x));
        float y = railY + (idx + 0.5f) * cellH - h / 2f;
        y = Math.max(12f * density, Math.min(H - 12f * density - h, y));
        tmp.set(x, y, x + w, y + h);
        fill.setColor(CARD);
        fill.setAlpha(Math.round(cardOpacity() * a * 255f));
        canvas.drawRoundRect(tmp, 16f * density, 16f * density, fill);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1f * density);
        stroke.setColor(Color.argb(Math.round(0.16f * a * 255f), 255, 255, 255));
        canvas.drawRoundRect(tmp, 16f * density, 16f * density, stroke);
        float ir = 18f * density;
        float ix = x + 12f * density;
        float iy = y + h / 2f;
        if (app.bitmap != null) {
            iconTmp.set(Math.round(ix), Math.round(iy - ir), Math.round(ix + 2 * ir), Math.round(iy + ir));
            canvas.drawBitmap(app.bitmap, null, iconTmp, iconPaint);
        }
        float tx = ix + 2 * ir + 9f * density;
        text.setTypeface(uiTypeface);
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(sp(13f));
        text.setColor(Color.argb(Math.round(a * 255f), 255, 255, 255));
        text.getFontMetrics(fm);
        canvas.drawText(ellipsize(app.label, text, w - (tx - x) - 8f * density),
                tx, y + h * 0.43f, text);
        text.setTextSize(sp(10f));
        text.setColor(Color.argb(Math.round(0.72f * a * 255f), 96, 182, 255));
        String tip = mode == MODE_LETTER_DRAG ? "松手打开 · 侧滑选应用" : "点按打开 · 侧滑列表";
        canvas.drawText(tip, tx, y + h * 0.72f, text);
    }

    private void drawPanel(Canvas canvas) {
        if (panelRect.isEmpty()) return;
        float visibility = Math.max(0f, Math.min(1f, anim));
        float a = Math.max(0f, Math.min(1f, panelAnim)) * visibility * controlOpacity();
        float shift = (1f - Math.max(0f, Math.min(1f, panelAnim))) * 16f * density * (corner == 0 ? 1f : -1f);
        canvas.save();
        canvas.translate(shift, panelOverscroll);
        tmp.set(panelRect);
        fill.setColor(CARD);
        fill.setAlpha(Math.round(cardOpacity() * a * 255f));
        canvas.drawRoundRect(tmp, 18f * density, 18f * density, fill);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1f * density);
        stroke.setColor(Color.argb(Math.round(0.14f * a * 255f), 255, 255, 255));
        canvas.drawRoundRect(tmp, 18f * density, 18f * density, stroke);

        float pad = 10f * density;
        float headerH = 30f * density;
        // Header
        text.setTypeface(uiTypeface);
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(sp(17f));
        text.setColor(Color.argb(Math.round(a * 255f), 96, 182, 255));
        float hx = panelRect.left + pad + 2f * density;
        float hty = panelRect.top + pad + headerH * 0.55f;
        text.getFontMetrics(fm);
        hty -= (fm.ascent + fm.descent) / 2f;
        canvas.drawText(panelLetter, hx, hty, text);
        float lw = text.measureText(panelLetter);
        text.setTextSize(sp(11f));
        text.setColor(Color.argb(Math.round(0.6f * a * 255f), 255, 255, 255));
        canvas.drawText(" 开头的应用", hx + lw, hty, text);

        float contentTop = panelRect.top + pad + headerH;
        float contentBottom = panelRect.bottom - pad;
        canvas.save();
        canvas.clipRect(panelRect.left + 1f, contentTop, panelRect.right - 1f, contentBottom);
        if (panelApps.isEmpty()) {
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(sp(12f));
            text.setColor(Color.argb(Math.round(0.7f * a * 255f), 255, 255, 255));
            canvas.drawText("没有以 " + panelLetter + " 开头的应用",
                    panelRect.centerX(), contentTop + rowH * 0.55f, text);
        } else {
            int first = Math.max(0, (int) (panelScroll / rowH));
            int last = Math.min(panelApps.size(), first + (int) ((contentBottom - contentTop) / rowH) + 2);
            for (int i = first; i < last; i++) {
                AppRepo.App app = panelApps.get(i);
                float top = contentTop + i * rowH - panelScroll;
                boolean pressed = i == pressedRow && !panelScrolling;
                if (pressed) {
                    tmp.set(panelRect.left + 6f * density, top + 2f * density,
                            panelRect.right - 6f * density, top + rowH - 2f * density);
                    fill.setColor(Color.argb(Math.round(0.16f * a * 255f), 255, 255, 255));
                    canvas.drawRoundRect(tmp, 10f * density, 10f * density, fill);
                }
                float ir = 15f * density;
                float iy = top + rowH / 2f;
                float bx1, bx2;
                if (corner == 0) {
                    bx1 = panelRect.left + 6f * density;
                    bx2 = bx1 + 48f * density;
                } else {
                    bx2 = panelRect.right - 6f * density;
                    bx1 = bx2 - 48f * density;
                }
                float ix = corner == 0 ? bx2 + 8f * density : panelRect.left + pad + 4f * density;
                if (app.bitmap != null) {
                    iconTmp.set(Math.round(ix), Math.round(iy - ir), Math.round(ix + 2 * ir), Math.round(iy + ir));
                    canvas.drawBitmap(app.bitmap, null, iconTmp, iconPaint);
                }
                float tx = ix + 2 * ir + 8f * density;
                text.setTextAlign(Paint.Align.LEFT);
                text.setTextSize(sp(13f));
                text.setColor(Color.argb(Math.round(0.96f * a * 255f), 255, 255, 255));
                text.getFontMetrics(fm);
                float ty = iy - (fm.ascent + fm.descent) / 2f;
                float maxW = (corner == 0 ? panelRect.right - 6f * density : bx1 - 6f * density) - tx;
                canvas.drawText(ellipsize(app.label, text, Math.max(30f * density, maxW)), tx, ty, text);
                // On the left corner the "小窗" button sits in front of the app name; on the
                // right corner it stays on the right. Releasing elsewhere opens fullscreen.
                float by1 = iy - 14f * density;
                float by2 = iy + 14f * density;
                tmp.set(bx1, by1, bx2, by2);
                boolean btnPressed = i == pressedSmall && !panelScrolling;
                fill.setColor(Color.argb(Math.round((btnPressed ? 0.55f : 0.2f) * a * 255f), 96, 182, 255));
                canvas.drawRoundRect(tmp, 14f * density, 14f * density, fill);
                if (btnPressed) {
                    stroke.setStyle(Paint.Style.STROKE);
                    stroke.setStrokeWidth(1.4f * density);
                    stroke.setColor(Color.argb(Math.round(0.85f * a * 255f), 96, 182, 255));
                    canvas.drawRoundRect(tmp, 14f * density, 14f * density, stroke);
                }
                text.setTextAlign(Paint.Align.CENTER);
                text.setTextSize(sp(10f));
                text.setColor(Color.argb(Math.round(0.95f * a * 255f), 96, 182, 255));
                canvas.drawText("小窗", (bx1 + bx2) / 2f, ty + 1f * density, text);
            }
        }
        canvas.restore();
        // Thin scroll indicator when the list overflows.
        if (panelMaxScroll > 0 && panelApps.size() > 0) {
            float trackTop = contentTop + 2f * density;
            float trackH = contentBottom - contentTop - 4f * density;
            float contentH = panelApps.size() * rowH;
            float thumbH = Math.max(20f * density, trackH * trackH / contentH);
            float thumbTop = trackTop + (trackH - thumbH) * (panelScroll / panelMaxScroll);
            fill.setColor(Color.argb(Math.round(0.35f * a * 255f), 255, 255, 255));
            canvas.drawRoundRect(panelRect.right - 4f * density, thumbTop,
                    panelRect.right - 1.5f * density, thumbTop + thumbH, 2f * density, 2f * density, fill);
        }
        canvas.restore();
    }

    private static String ellipsize(String s, Paint p, float maxWidth) {
        if (s == null) return "";
        if (p.measureText(s) <= maxWidth) return s;
        int end = s.length();
        while (end > 1 && p.measureText(s, 0, end) + p.measureText("…") > maxWidth) end--;
        return s.substring(0, Math.max(0, end)) + "…";
    }
}
