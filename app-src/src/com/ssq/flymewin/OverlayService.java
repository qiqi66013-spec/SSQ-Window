package com.ssq.flymewin;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.BitmapFactory;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.Base64;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Foreground service owning the corner hot zones and the single canvas hub. */
public final class OverlayService extends Service implements CornerView.Listener, HubView.Listener {
    private static final String TAG = "FlymeWin";
    private static final String CHANNEL_ID = "flymewin_service";
    private static final int NOTIFICATION_ID = 2602;

    private WindowManager wm;
    private Config config;
    private AppRepo repo = new AppRepo();
    private HubView hub;
    private WindowManager.LayoutParams hubParams;
    private boolean hubAdded;
    private boolean hubTouchable;

    private CornerView leftView;
    private CornerView rightView;
    private WindowManager.LayoutParams leftParams;
    private WindowManager.LayoutParams rightParams;
    private boolean leftAdded;
    private boolean rightAdded;

    private int screenW;
    private int screenH;
    private float density;
    private int activeCorner;
    private float dragStartX;
    private boolean tapping;
    private volatile boolean gameBlocked;
    private volatile boolean featuresEnabled = true;
    private ScheduledExecutorService gameScheduler;
    private final Handler main = new Handler(Looper.getMainLooper());
    private View launchScrim;
    private ValueAnimator launchScrimAnim;
    private ValueAnimator hubBlurAnim;
    private int prefModeId = -1;
    private float prefRefresh = 0f;
    private final Runnable fadeScrimRunnable = new Runnable() {
        @Override
        public void run() {
            fadeLaunchScrim();
        }
    };
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;
    private SharedPreferences.OnSharedPreferenceChangeListener prefsListener;

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        startForegroundCompat();
        if (!Settings.canDrawOverlays(this)) {
            Log.w(TAG, "overlay permission missing");
            stopSelf();
            return;
        }
        prefs = getSharedPreferences(Config.PREFS, MODE_PRIVATE);
        featuresEnabled = prefs.getBoolean("enabled", true);
        config = Config.load(this);
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        hub = new HubView(this, config, repo, this);
        updateMetrics();
        addCorners();
        hub.setScreenSize(screenW, screenH);
        prefsListener = new SharedPreferences.OnSharedPreferenceChangeListener() {
            @Override
            public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {
                if (Config.KEY_JSON.equals(key)) reloadConfig();
            }
        };
        prefs.registerOnSharedPreferenceChangeListener(prefsListener);
        gameScheduler = Executors.newSingleThreadScheduledExecutor();
        gameScheduler.scheduleWithFixedDelay(new Runnable() {
            @Override
            public void run() {
                try {
                    checkGameBlock();
                } catch (Throwable ignored) {
                }
            }
        }, 900, 1500, TimeUnit.MILLISECONDS);
        bg.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    repo.load(OverlayService.this);
                    writeAppsJson(repo.appsJson());
                    writeIconsJson();
                } catch (Throwable t) {
                    Log.w(TAG, "load apps: " + t);
                }
            }
        });
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (config == null) return START_NOT_STICKY;
        reloadConfig();
        return START_STICKY;
    }

    private void reloadConfig() {
        if (hub == null) return;
        config = Config.load(this);
        hub.setConfig(config);
        hideHub();
        refreshCorners();
        main.post(new Runnable() {
            @Override
            public void run() {
                if (screenW > 0) hub.setScreenSize(screenW, screenH);
            }
        });
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "SSQ小窗",
                    NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            ch.setDescription("角落小窗服务");
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private void startForegroundCompat() {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            b = new Notification.Builder(this, CHANNEL_ID);
        } else {
            b = new Notification.Builder(this);
        }
        Intent open = new Intent(this, WebSettingsActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent settings = new Intent(this, WebSettingsActivity.class);
        PendingIntent settingsPi = PendingIntent.getActivity(this, 1, settings,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        b.setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("SSQ小窗")
                .setContentText("SSQ小窗运行中 · 点此打开设置")
                .setContentIntent(pi)
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, R.drawable.ic_stat), "设置", settingsPi).build())
                .setOngoing(true)
                .setShowWhen(false);
        Notification n = b.build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, n);
        }
    }

    private int dp(float v) {
        return Math.round(v * density);
    }

    private void updateMetrics() {
        density = getResources().getDisplayMetrics().density;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Rect r = wm.getCurrentWindowMetrics().getBounds();
                screenW = r.width();
                screenH = r.height();
            } else {
                DisplayMetrics dm = new DisplayMetrics();
                wm.getDefaultDisplay().getRealMetrics(dm);
                screenW = dm.widthPixels;
                screenH = dm.heightPixels;
            }
        } catch (Throwable t) {
            DisplayMetrics dm = getResources().getDisplayMetrics();
            screenW = dm.widthPixels;
            screenH = dm.heightPixels;
        }
        if (screenW <= 0 || screenH <= 0) {
            DisplayMetrics dm = getResources().getDisplayMetrics();
            screenW = dm.widthPixels;
            screenH = dm.heightPixels;
        }
        prefModeId = -1;
        prefRefresh = 0f;
        try {
            android.view.Display display = wm.getDefaultDisplay();
            android.view.Display.Mode best = null;
            if (display != null) {
                for (android.view.Display.Mode m : display.getSupportedModes()) {
                    if (best == null || m.getRefreshRate() > best.getRefreshRate() + 0.1f) best = m;
                }
            }
            if (best != null) {
                prefModeId = best.getModeId();
                prefRefresh = best.getRefreshRate();
            }
        } catch (Throwable ignored) {
        }
    }

    private WindowManager.LayoutParams cornerParams(int corner) {
        boolean circleStyle = "circle".equals(config.hotStyle);
        int hotW = dp(circleStyle ? config.hotSize : config.hotW);
        int hotH = dp(circleStyle ? config.hotSize : config.hotH);
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                Math.max(1, hotW), Math.max(1, hotH),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.BOTTOM | (corner == 0 ? Gravity.LEFT : Gravity.RIGHT);
        p.x = dp(config.hotX);
        p.y = dp(config.hotY);
        p.setTitle("FlymeWin-Corner-" + (corner == 0 ? "L" : "R"));
        preferHighRefresh(p);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        return p;
    }

    private void addCorners() {
        removeCorners();
        Bitmap hotBmp = decodeImage(config.hotImage);
        if (hub != null) hub.setLetterBgImage(decodeImage(config.letterBgImage));
        if (config.triggerLeft) addLeftCorner(hotBmp);
        if (config.triggerRight) addRightCorner(hotBmp);
    }

    private void refreshCorners() {
        if (hub != null) hub.setLetterBgImage(decodeImage(config.letterBgImage));
        Bitmap hotBmp = decodeImage(config.hotImage);
        if (config.triggerLeft) {
            if (!leftAdded || leftView == null) {
                addLeftCorner(hotBmp);
            } else {
                leftView.setConfig(config);
                leftView.setHotImage(hotBmp);
                leftView.setFeaturesEnabled(featuresEnabled);
                leftParams = cornerParams(0);
                try {
                    wm.updateViewLayout(leftView, leftParams);
                } catch (Throwable t) {
                    removeViewQuietly(leftView);
                    leftAdded = false;
                    leftView = null;
                    addLeftCorner(hotBmp);
                }
            }
        } else if (leftAdded && leftView != null) {
            removeViewQuietly(leftView);
            leftAdded = false;
            leftView = null;
        }
        if (config.triggerRight) {
            if (!rightAdded || rightView == null) {
                addRightCorner(hotBmp);
            } else {
                rightView.setConfig(config);
                rightView.setHotImage(hotBmp);
                rightView.setFeaturesEnabled(featuresEnabled);
                rightParams = cornerParams(1);
                try {
                    wm.updateViewLayout(rightView, rightParams);
                } catch (Throwable t) {
                    removeViewQuietly(rightView);
                    rightAdded = false;
                    rightView = null;
                    addRightCorner(hotBmp);
                }
            }
        } else if (rightAdded && rightView != null) {
            removeViewQuietly(rightView);
            rightAdded = false;
            rightView = null;
        }
    }

    private void addLeftCorner(Bitmap hotBmp) {
        leftParams = cornerParams(0);
        leftView = new CornerView(this, config, 0, this);
        leftView.setHotImage(hotBmp);
        leftView.setFeaturesEnabled(featuresEnabled);
        try {
            wm.addView(leftView, leftParams);
            leftAdded = true;
        } catch (Throwable t) {
            leftAdded = false;
            leftView = null;
            Log.w(TAG, "add left corner: " + t);
        }
    }

    private void addRightCorner(Bitmap hotBmp) {
        rightParams = cornerParams(1);
        rightView = new CornerView(this, config, 1, this);
        rightView.setHotImage(hotBmp);
        rightView.setFeaturesEnabled(featuresEnabled);
        try {
            wm.addView(rightView, rightParams);
            rightAdded = true;
        } catch (Throwable t) {
            rightAdded = false;
            rightView = null;
            Log.w(TAG, "add right corner: " + t);
        }
    }

    private void removeViewQuietly(View v) {
        if (v == null) return;
        try {
            wm.removeView(v);
        } catch (Throwable ignored) {
        }
    }

    private Bitmap decodeImage(String b64) {
        if (b64 == null || b64.length() == 0) return null;
        try {
            byte[] data = Base64.decode(b64, Base64.DEFAULT);
            return BitmapFactory.decodeByteArray(data, 0, data.length);
        } catch (Throwable t) {
            return null;
        }
    }

    private void removeCorners() {
        if (leftAdded && leftView != null) {
            try {
                wm.removeView(leftView);
            } catch (Throwable ignored) {
            }
        }
        if (rightAdded && rightView != null) {
            try {
                wm.removeView(rightView);
            } catch (Throwable ignored) {
            }
        }
        leftAdded = false;
        rightAdded = false;
        leftView = null;
        rightView = null;
    }

    private void showLaunchScrim() {
        try {
            if (launchScrim == null) {
                View v = new View(this);
                v.setBackgroundColor(Color.argb(78, 0, 0, 0));
                WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                        WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                                | WindowManager.LayoutParams.FLAG_BLUR_BEHIND,
                        PixelFormat.TRANSLUCENT);
                p.gravity = Gravity.TOP | Gravity.LEFT;
                p.setTitle("FlymeWin-LaunchScrim");
                preferHighRefresh(p);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    try {
                        p.setBlurBehindRadius(Math.max(1, Math.round(16f * density)));
                    } catch (Throwable ignored) {
                    }
                }
                wm.addView(v, p);
                launchScrim = v;
            }
        } catch (Throwable ignored) {
        }
    }

    private void fadeLaunchScrim() {
        if (launchScrim == null || launchScrimAnim != null) return;
        try {
            launchScrimAnim = ValueAnimator.ofFloat(1f, 0f);
            launchScrimAnim.setDuration(260);
            launchScrimAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override
                public void onAnimationUpdate(ValueAnimator animation) {
                    if (launchScrim != null) {
                        launchScrim.setAlpha((Float) animation.getAnimatedValue());
                    }
                }
            });
            launchScrimAnim.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    removeLaunchScrim();
                }
            });
            launchScrimAnim.start();
        } catch (Throwable t) {
            removeLaunchScrim();
        }
    }

    private void removeLaunchScrim() {
        try {
            if (launchScrimAnim != null) {
                launchScrimAnim.cancel();
                launchScrimAnim = null;
            }
            if (launchScrim != null) {
                wm.removeView(launchScrim);
                launchScrim = null;
            }
        } catch (Throwable ignored) {
        }
    }

    private void preferHighRefresh(WindowManager.LayoutParams p) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && prefModeId >= 0) {
                p.preferredDisplayModeId = prefModeId;
                p.preferredRefreshRate = prefRefresh;
            }
        } catch (Throwable ignored) {
        }
    }

    private WindowManager.LayoutParams makeHubParams(boolean touchable, float blurDp) {
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
        if (blurDp > 0.01f) flags |= WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
        if (!touchable) {
            flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
        }
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.LEFT;
        p.x = 0;
        p.y = 0;
        p.setTitle("FlymeWin-Hub");
        preferHighRefresh(p);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                p.setFitInsetsTypes(0);
            } catch (Throwable ignored) {
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                p.setBlurBehindRadius(Math.max(0, Math.round(blurDp * density)));
            } catch (Throwable ignored) {
            }
        }
        return p;
    }

    private float clampBlur(float v) {
        if (Float.isNaN(v)) return 0f;
        return Math.max(0f, Math.min(60f, v));
    }

    private void animateHubBlur(float fromDp, float toDp) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || hubParams == null) return;
        if (hubBlurAnim != null) hubBlurAnim.cancel();
        hubBlurAnim = ValueAnimator.ofFloat(clampBlur(fromDp), clampBlur(toDp));
        hubBlurAnim.setDuration(Math.max(80L, Math.round(230L * Math.max(0.4f, config.animScale))));
        hubBlurAnim.setInterpolator(new android.view.animation.DecelerateInterpolator(1.8f));
        hubBlurAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                if (!hubAdded || hubParams == null) return;
                try {
                    float dp = (Float) animation.getAnimatedValue();
                    hubParams.setBlurBehindRadius(Math.max(0, Math.round(clampBlur(dp) * density)));
                    wm.updateViewLayout(hub, hubParams);
                } catch (Throwable ignored) {
                }
            }
        });
        hubBlurAnim.start();
    }

    private void showHub(boolean touchable) {
        hub.setScreenSize(screenW, screenH);
        float targetBlur = clampBlur(config.summonBlur);
        float startBlur = targetBlur > 0.01f ? Math.max(0.5f, targetBlur * 0.12f) : 0f;
        WindowManager.LayoutParams p = makeHubParams(touchable, startBlur);
        boolean addedNow = false;
        if (!hubAdded) {
            try {
                wm.addView(hub, p);
                hubAdded = true;
                hubParams = p;
                hubTouchable = touchable;
                addedNow = true;
            } catch (Throwable t) {
                Log.w(TAG, "add hub: " + t);
            }
        } else if (hubTouchable != touchable) {
            // Remove/re-add instead of updateViewLayout: the touchable flag transition is then
            // guaranteed to be applied on every OEM WindowManager implementation.
            removeViewQuietly(hub);
            hubAdded = false;
            try {
                wm.addView(hub, p);
                hubAdded = true;
                hubParams = p;
                hubTouchable = touchable;
                addedNow = true;
            } catch (Throwable t) {
                Log.w(TAG, "re-add hub: " + t);
            }
        } else {
            try {
                wm.updateViewLayout(hub, p);
                hubParams = p;
            } catch (Throwable ignored) {
            }
        }
        if (hubAdded && (addedNow || targetBlur > 0.01f)) {
            animateHubBlur(startBlur, targetBlur);
        }
    }

    private void hideHub() {
        if (hubBlurAnim != null) {
            hubBlurAnim.cancel();
            hubBlurAnim = null;
        }
        if (hub != null) hub.hide();
        if (hubAdded && hub != null) {
            removeViewQuietly(hub);
        }
        hubAdded = false;
        hubTouchable = false;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        updateMetrics();
        if (hub != null) {
            hub.setScreenSize(screenW, screenH);
            hideHub();
            refreshCorners();
        }
    }

    // ------------------------------------------------------------------ corner gestures

    @Override
    public void onDragStart(int corner, int action, float rawX, float rawY) {
        activeCorner = corner;
        dragStartX = rawX;
        showHub(false);
        if (action == Config.ACTION_FAN) {
            hub.showFanDrag(corner, rawX, rawY);
        } else if (action == Config.ACTION_LETTERS) {
            hub.showLetterDrag(corner, rawX, rawY);
        }
    }

    @Override
    public void onDragMove(int corner, int action, float rawX, float rawY) {
        if (hub != null) hub.dragMove(rawX, rawY);
    }

    @Override
    public void onDragEnd(int corner, int action, float rawX, float rawY) {
        if (hub == null) return;
        if (action == Config.ACTION_FAN) {
            int idx = hub.getSelectedFan();
            AppRepo.App app = hub.fanApp(idx);
            Config.Preset preset = hub.fanPreset(idx);
            hideHub();
            if (app != null) launchWindow(app, preset, corner, true);
        } else if (action == Config.ACTION_LETTERS) {
            boolean inPanel = hub.panelContains(rawX, rawY);
            if (inPanel) {
                // Slid into the app list; the row was chosen by vertical movement, so use the
                // highlighted row instead of recomputing from the (possibly scrolled) position.
                AppRepo.App app = hub.pressedPanelApp();
                if (app == null) app = hub.panelAppAt(rawX, rawY);
                boolean small = hub.isSmallButtonPressed() || hub.panelSmallButtonAt(rawX, rawY) >= 0;
                hideHub();
                if (app != null) {
                    if (small) launchWindow(app, hub.presetForPkg(app.pkg), corner, false);
                    else launchFullscreen(app);
                }
                return;
            }
            int onRail = hub.letterIndexAt(rawX, rawY);
            if (onRail >= 0) {
                // Released on the rail: close the rail. If this letter has exactly one app,
                // open it immediately as a small window.
                String letter = String.valueOf(AppRepo.LETTERS.charAt(onRail));
                AppRepo.App single = hub.singleAppForLetter(letter);
                hideHub();
                if (single != null) launchWindow(single, hub.presetForPkg(single.pkg), corner, false);
                return;
            }
            // Released outside the rail and the app list: close everything.
            hideHub();
        } else {
            hideHub();
        }
    }

    @Override
    public void onDragCancel(int corner, int action) {
        hideHub();
    }

    @Override
    public void onTap(int corner, final float rawX, final float rawY) {
        // The overlay itself does nothing on a tap, but the tap must not be lost. Temporarily
        // remove the hot zones, inject the tap at the same point, then restore them. Without
        // removing our touchable window first, the injected tap would hit the hot zone again.
        if (tapping) return;
        tapping = true;
        removeCorners();
        final int x = Math.round(rawX);
        final int y = Math.round(rawY);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Thread.sleep(40);
                } catch (InterruptedException ignored) {
                }
                Shell.Result r = Shell.appProcess(OverlayService.this, "tap " + x + " " + y, 1800);
                if (!r.ok() || !r.out.contains("OK tap")) {
                    Shell.exec("input tap " + x + " " + y, 2000);
                }
                main.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        tapping = false;
                        addCorners();
                    }
                }, 90);
            }
        }, "flymewin-tap").start();
    }

    @Override
    public void onTripleTap(int corner) {
        featuresEnabled = !featuresEnabled;
        if (prefs != null) {
            prefs.edit().putBoolean("enabled", featuresEnabled).apply();
        }
        if (leftView != null) leftView.setFeaturesEnabled(featuresEnabled);
        if (rightView != null) rightView.setFeaturesEnabled(featuresEnabled);
        if (!featuresEnabled) hideHub();
        try {
            Toast.makeText(this, featuresEnabled ? "热区手势已开启" : "热区手势已关闭，再次三击恢复",
                    Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onLaunch(AppRepo.App app, Config.Preset preset) {
        final int corner = activeCorner;
        final AppRepo.App target = app;
        final Config.Preset targetPreset = preset;
        Runnable go = new Runnable() {
            @Override
            public void run() {
                showLaunchScrim();
                hideHub();
                launchWindow(target, targetPreset, corner, false);
                main.removeCallbacks(fadeScrimRunnable);
                main.postDelayed(fadeScrimRunnable, 1100);
            }
        };
        if (hub != null && target != null) {
            hub.playLaunchEffect(target.pkg, go);
        } else {
            go.run();
        }
    }

    @Override
    public void onLaunchFullscreen(AppRepo.App app) {
        hideHub();
        launchFullscreen(app);
    }

    @Override
    public void onDismiss() {
        hideHub();
    }

    private void launchWindow(AppRepo.App app, Config.Preset preset, int corner, boolean fromFan) {
        if (app == null) return;
        Rect rect = Geometry.resolve(config, preset, corner, screenW, screenH, density);
        int userId = android.os.Process.myUid() / 100000;
        boolean fairPlace = preset == null || (preset.anchor && !preset.locked);
        boolean forceStop = fromFan && preset != null && preset.forceStop;
        Launcher.launch(this, app.pkg, app.cls, app.label, rect, userId, fairPlace, forceStop, true, new Launcher.Callback() {
            @Override
            public void done(boolean ok, String message) {
                fadeLaunchScrim();
                if (!ok) {
                    try {
                        Toast.makeText(OverlayService.this, "无法打开小窗：" + app.label,
                                Toast.LENGTH_SHORT).show();
                    } catch (Throwable ignored) {
                    }
                }
            }
        });
    }

    private void launchFullscreen(AppRepo.App app) {
        if (app == null) return;
        Launcher.launchFullscreen(this, app.pkg, app.cls, new Launcher.Callback() {
            @Override
            public void done(boolean ok, String message) {
                if (!ok) {
                    try {
                        Toast.makeText(OverlayService.this, "无法全屏打开：" + app.label,
                                Toast.LENGTH_SHORT).show();
                    } catch (Throwable ignored) {
                    }
                }
            }
        });
    }

    private void checkGameBlock() {
        Config cfg = config;
        boolean block = false;
        if (cfg != null && cfg.gameBlock) {
            block = isGameForeground();
        }
        if (block != gameBlocked) {
            gameBlocked = block;
            main.post(new Runnable() {
                @Override
                public void run() {
                    if (gameBlocked) {
                        hideHub();
                        removeCorners();
                    } else {
                        addCorners();
                    }
                }
            });
        }
    }

    private boolean isGameForeground() {
        try {
            UsageStatsManager usm = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) return false;
            long now = System.currentTimeMillis();
            UsageEvents events = usm.queryEvents(now - 12000, now);
            if (events == null) return false;
            UsageEvents.Event ev = new UsageEvents.Event();
            String top = null;
            long best = 0;
            while (events.hasNextEvent()) {
                events.getNextEvent(ev);
                int type = ev.getEventType();
                boolean resumed = type == UsageEvents.Event.MOVE_TO_FOREGROUND
                        || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && type == UsageEvents.Event.ACTIVITY_RESUMED);
                if (resumed && ev.getTimeStamp() >= best) {
                    best = ev.getTimeStamp();
                    top = ev.getPackageName();
                }
            }
            if (top == null || getPackageName().equals(top)) return false;
            PackageManager pm = getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(top, 0);
            if ((ai.flags & ApplicationInfo.FLAG_IS_GAME) != 0) return true;
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && ai.category == ApplicationInfo.CATEGORY_GAME;
        } catch (Throwable t) {
            return false;
        }
    }

    private void writeIconsJson() {
        try {
            JSONObject map = new JSONObject();
            List<AppRepo.App> all = repo.all();
            int size = 40;
            for (AppRepo.App a : all) {
                if (a == null || a.pkg == null || a.bitmap == null) continue;
                Bitmap src = a.bitmap;
                Bitmap small = Bitmap.createScaledBitmap(src, size, size, true);
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                small.compress(Bitmap.CompressFormat.PNG, 100, bos);
                String b64 = Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP);
                map.put(a.pkg, "data:image/png;base64," + b64);
                if (small != src) {
                    try { small.recycle(); } catch (Throwable ignored) { }
                }
            }
            byte[] bytes = map.toString().getBytes(Charset.forName("UTF-8"));
            String b64 = Base64.encodeToString(bytes, Base64.NO_WRAP);
            Shell.exec("mkdir -p /data/adb/flymewin; printf '%s' '" + b64
                    + "' | base64 -d > /data/adb/flymewin/icons.json; chmod 600 /data/adb/flymewin/icons.json",
                    4000);
        } catch (Throwable ignored) {
        }
    }

    private void writeAppsJson(String json) {
        try {
            String b64 = android.util.Base64.encodeToString(json.getBytes(Charset.forName("UTF-8")),
                    android.util.Base64.NO_WRAP);
            Shell.exec("mkdir -p /data/adb/flymewin; printf '%s' '" + b64
                    + "' | base64 -d > /data/adb/flymewin/apps.json; chmod 600 /data/adb/flymewin/apps.json",
                    3000);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onDestroy() {
        try {
            if (prefs != null && prefsListener != null) {
                prefs.unregisterOnSharedPreferenceChangeListener(prefsListener);
            }
        } catch (Throwable ignored) {
        }
        hideHub();
        removeCorners();
        if (hubBlurAnim != null) {
            hubBlurAnim.cancel();
            hubBlurAnim = null;
        }
        main.removeCallbacks(fadeScrimRunnable);
        removeLaunchScrim();
        try {
            if (gameScheduler != null) gameScheduler.shutdownNow();
            bg.shutdownNow();
            main.removeCallbacksAndMessages(null);
        } catch (Throwable ignored) {
        }
        try {
            stopForeground(true);
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
