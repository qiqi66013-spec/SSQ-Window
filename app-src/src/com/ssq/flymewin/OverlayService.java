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
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Icon;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import android.os.SystemClock;

/** Foreground service owning all hot zones, the fan / letter overlay and quick functions. */
public final class OverlayService extends Service implements CornerView.Listener, HubView.Listener {
    private static final String TAG = "FlymeWin";
    private static final String CHANNEL_ID = "flymewin_service";
    private static final int NOTIFICATION_ID = 2602;

    private static final class ZoneHolder {
        String id;
        CornerView view;
        WindowManager.LayoutParams params;
        int imageLen = -1;
        Bitmap image;
    }

    private WindowManager wm;
    private Config config;
    private final AppRepo repo = new AppRepo();
    private HubView hub;
    private WindowManager.LayoutParams hubParams;
    private boolean hubAdded;
    private final Map<String, ZoneHolder> zones = new HashMap<>();
    private final List<String> zoneOrder = new ArrayList<>();

    private int screenW;
    private int screenH;
    private float density;
    private int activeZone = 0;
    private int activeFanSource = 0;
    private String pendingFuncAction = null;
    private float dragStartX;
    private boolean forwardingTap;
    private volatile boolean gameBlocked;
    private volatile boolean featuresEnabled = true;
    private boolean torchOn;
    private ScheduledExecutorService gameScheduler;
    private final Handler main = new Handler(Looper.getMainLooper());
    private View launchScrim;
    private ValueAnimator launchScrimAnim;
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
    private Boolean colorOsCache;
    private Process tapShell;
    private java.io.OutputStream tapShellOut;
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
        updateMetrics();
        hub = new HubView(this, config, repo, this);
        hub.setScreenSize(screenW, screenH);
        hub.setLetterBgImage(decodeImage(config.letterBgImage));
        syncZones();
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
        hub.setLetterBgImage(decodeImage(config.letterBgImage));
        hideHub();
        syncZones();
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

    private void preferHighRefresh(WindowManager.LayoutParams p) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && prefModeId >= 0) {
                p.preferredDisplayModeId = prefModeId;
                p.preferredRefreshRate = prefRefresh;
            }
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------ hot zones

    private WindowManager.LayoutParams zoneParams(Config.HotZone zone) {
        float aspect = Shapes.aspectOf(config, zone.shape);
        int w = CornerView.boxWidth(zone, density, aspect);
        int h = CornerView.boxHeight(zone, density, aspect);
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                Math.max(1, w), Math.max(1, h),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.LEFT;
        p.x = Math.round(zone.x * screenW - w / 2f);
        p.y = Math.round(zone.y * screenH - h / 2f);
        p.setTitle("FlymeWin-Zone-" + zone.id);
        preferHighRefresh(p);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                p.setFitInsetsTypes(0);
            } catch (Throwable ignored) {
            }
        }
        return p;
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

    private void syncZones() {
        if (config == null || wm == null) return;
        zoneOrder.clear();
        if (gameBlocked) {
            removeZonesNotIn(null);
            return;
        }
        List<String> wanted = new ArrayList<>();
        for (int i = 0; i < config.zones.size(); i++) {
            Config.HotZone zone = config.zones.get(i);
            if (zone == null || zone.id == null || zone.id.length() == 0) continue;
            wanted.add(zone.id);
            zoneOrder.add(zone.id);
            int imgLen = zone.image == null ? 0 : zone.image.length();
            Bitmap bmp = null;
            ZoneHolder h = zones.get(zone.id);
            if (h != null) {
                if (h.imageLen != imgLen) {
                    if (h.image != null) {
                        try { h.image.recycle(); } catch (Throwable ignored) { }
                    }
                    h.image = decodeImage(zone.image);
                    h.imageLen = imgLen;
                }
                bmp = h.image;
                WindowManager.LayoutParams p = zoneParams(zone);
                try {
                    if (h.view.getParent() == null) {
                        wm.addView(h.view, p);
                    } else {
                        wm.updateViewLayout(h.view, p);
                    }
                    h.params = p;
                    h.view.setZone(config, zone, bmp);
                    h.view.setScreenSize(screenW, screenH);
                    h.view.setFeaturesEnabled(featuresEnabled);
                } catch (Throwable t) {
                    Log.w(TAG, "update zone " + zone.id + ": " + t);
                    removeZone(zone.id);
                    h = null;
                }
            }
            if (h == null) {
                ZoneHolder nh = new ZoneHolder();
                nh.id = zone.id;
                nh.imageLen = imgLen;
                nh.image = decodeImage(zone.image);
                nh.view = new CornerView(this, config, i, this);
                nh.view.setZone(config, zone, nh.image);
                nh.view.setScreenSize(screenW, screenH);
                nh.view.setFeaturesEnabled(featuresEnabled);
                nh.params = zoneParams(zone);
                try {
                    wm.addView(nh.view, nh.params);
                    zones.put(zone.id, nh);
                } catch (Throwable t) {
                    Log.w(TAG, "add zone " + zone.id + ": " + t);
                }
            }
        }
        removeZonesNotIn(wanted);
    }

    private void removeZonesNotIn(List<String> wanted) {
        Iterator<Map.Entry<String, ZoneHolder>> it = zones.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, ZoneHolder> e = it.next();
            if (wanted != null && wanted.contains(e.getKey())) continue;
            ZoneHolder h = e.getValue();
            try {
                if (h.view != null && h.view.getParent() != null) {
                    wm.removeViewImmediate(h.view);
                }
            } catch (Throwable ignored) {
            }
            if (h.image != null) {
                try { h.image.recycle(); } catch (Throwable ignored) { }
            }
            it.remove();
        }
        if (wanted == null) zoneOrder.clear();
    }

    private void removeZone(String id) {
        ZoneHolder h = zones.remove(id);
        if (h == null) return;
        try {
            if (h.view != null && h.view.getParent() != null) wm.removeViewImmediate(h.view);
        } catch (Throwable ignored) {
        }
        if (h.image != null) {
            try { h.image.recycle(); } catch (Throwable ignored) { }
        }
    }

    private void setZoneTouchable(ZoneHolder h, boolean touchable) {
        if (h == null || h.params == null || h.view == null || h.view.getParent() == null) return;
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
        if (!touchable) flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        h.params.flags = flags;
        try {
            wm.updateViewLayout(h.view, h.params);
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------ hub window

    private WindowManager.LayoutParams makeHubParams(float blurDp) {
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
        if (blurDp > 0.01f) flags |= WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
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
                p.setBlurBehindRadius(Math.max(0, Math.round(Math.max(0f, Math.min(60f, blurDp)) * density)));
            } catch (Throwable ignored) {
            }
        }
        return p;
    }

    private void showHub() {
        if (hub == null || config == null) return;
        hub.setScreenSize(screenW, screenH);
        float blur = Math.max(0f, Math.min(60f, config.summonBlur));
        WindowManager.LayoutParams p = makeHubParams(blur);
        if (!hubAdded) {
            try {
                wm.addView(hub, p);
                hubAdded = true;
                hubParams = p;
            } catch (Throwable t) {
                Log.w(TAG, "add hub: " + t);
            }
        }
    }

    private void hideHub() {
        if (hub != null) hub.hide();
        if (hubAdded && hub != null) {
            try {
                wm.removeViewImmediate(hub);
            } catch (Throwable t) {
                try { wm.removeView(hub); } catch (Throwable ignored) { }
            }
        }
        hubAdded = false;
        hubParams = null;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        updateMetrics();
        if (hub != null) {
            hub.setScreenSize(screenW, screenH);
            hideHub();
            syncZones();
        }
    }

    // ------------------------------------------------------------------ hot zone callbacks

    @Override
    public void onZonePress(int index, boolean down, boolean active) {
    }

    @Override
    public void onZoneDragStart(int index, String action, float rawX, float rawY) {
        activeZone = index;
        dragStartX = rawX;
        Config.HotZone zone = index >= 0 && index < config.zones.size() ? config.zones.get(index) : null;
        if (zone == null) return;
        haptic();
        if ("fan".equals(action) || "fan_up".equals(action) || "fan_down".equals(action)
                || "letters".equals(action) || "letters_down".equals(action)) {
            showHub();
            int side = zone.x < 0.5f ? 0 : 1;
            float ox = zone.x * screenW;
            float oy = zone.y * screenH;
            if ("letters".equals(action) || "letters_down".equals(action)) {
                activeFanSource = 0;
                int lp = "letters_down".equals(action) ? 1 : 0;
                String bg = lp == 1 ? config.letterDown.letterBgImage : config.letterBgImage;
                hub.setLetterBgImage(decodeImage(bg));
                hub.showLetter(side, ox, oy, rawX, rawY, lp);
            } else {
                activeFanSource = "fan_up".equals(action) ? 1 : ("fan_down".equals(action) ? 2 : 0);
                hub.showFan(side, ox, oy, rawX, rawY, activeFanSource);
            }
        } else if (action.startsWith("func:")) {
            // Execute quick functions only after the finger is released (and not back on the zone).
            pendingFuncAction = action;
        }
    }

    @Override
    public void onZoneDragMove(int index, String action, float rawX, float rawY) {
        if (hub != null && hub.getMode() != HubView.MODE_NONE) {
            hub.dragMove(rawX, rawY);
        }
    }

    private boolean insideHotZone(int index, float x, float y) {
        if (config == null || index < 0 || index >= config.zones.size()) return false;
        Config.HotZone z = config.zones.get(index);
        if (z == null) return false;
        float aspect = Shapes.aspectOf(config, z.shape);
        float w = CornerView.boxWidth(z, density, aspect);
        float h = CornerView.boxHeight(z, density, aspect);
        float cx = z.x * screenW, cy = z.y * screenH;
        float pad = dp(10f);
        return Math.abs(x - cx) <= w / 2f + pad && Math.abs(y - cy) <= h / 2f + pad;
    }

    @Override
    public void onZoneDragEnd(int index, String action, float rawX, float rawY) {
        if (hub != null && hub.getMode() != HubView.MODE_NONE) {
            // Fan / letter rail panels keep their normal slide-and-release behavior.
            hub.dragEnd(rawX, rawY);
            return;
        }
        if (insideHotZone(index, rawX, rawY)) {
            pendingFuncAction = null;
            hideHub();
            return;
        }
        hideHub();
        String f = pendingFuncAction;
        pendingFuncAction = null;
        if (f != null && f.startsWith("func:")) runFunction(f.substring(5));
    }

    @Override
    public void onZoneDragCancel(int index, String action) {
        haptic();
        pendingFuncAction = null;
        if (hub != null && hub.getMode() != HubView.MODE_NONE) {
            hub.dragCancel();
        } else {
            hideHub();
        }
    }

    @Override
    public void onZoneTap(int index, float rawX, float rawY) {
        if (forwardingTap) return;
        forwardingTap = true;
        final int x = Math.round(rawX);
        final int y = Math.round(rawY);
        Config.HotZone zone = index >= 0 && index < config.zones.size() ? config.zones.get(index) : null;
        final ZoneHolder holder = zone == null ? null : zones.get(zone.id);
        if (holder == null) {
            forwardingTap = false;
            return;
        }
        setZoneTouchable(holder, false);
        bg.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    Thread.sleep(8);
                } catch (InterruptedException ignored) {
                }
                Shell.exec("input tap " + x + " " + y, 1500);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        setZoneTouchable(holder, true);
                        forwardingTap = false;
                    }
                });
            }
        });
    }

    private synchronized boolean ensureTapShell() {
        try {
            if (tapShell != null && tapShell.isAlive() && tapShellOut != null) return true;
            ProcessBuilder pb = new ProcessBuilder("su");
            pb.redirectErrorStream(true);
            pb.redirectOutput(ProcessBuilder.Redirect.to(new java.io.File("/dev/null")));
            tapShell = pb.start();
            tapShellOut = tapShell.getOutputStream();
            return true;
        } catch (Throwable t) {
            tapShell = null;
            tapShellOut = null;
            return false;
        }
    }

    /** Persistent root shell avoids spawning su for every passthrough tap. */
    private synchronized boolean fastInjectTap(int x, int y) {
        try {
            if (!ensureTapShell() || tapShellOut == null) return false;
            tapShellOut.write(("input tap " + x + " " + y + "\n").getBytes("UTF-8"));
            tapShellOut.flush();
            return true;
        } catch (Throwable t) {
            try { if (tapShell != null) tapShell.destroy(); } catch (Throwable ignored) { }
            tapShell = null;
            tapShellOut = null;
            return false;
        }
    }

    @Override
    public void onZoneTripleTap(int index) {
        featuresEnabled = !featuresEnabled;
        if (prefs != null) prefs.edit().putBoolean("enabled", featuresEnabled).apply();
        if (!featuresEnabled) hideHub();
        for (ZoneHolder h : zones.values()) {
            if (h.view != null) h.view.setFeaturesEnabled(featuresEnabled);
        }
        try {
            Toast.makeText(this, featuresEnabled ? "热区手势已开启" : "热区手势已关闭，再次三击恢复",
                    Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------ hub callbacks

    @Override
    public void onLaunch(AppRepo.App app, boolean fullscreen, float releaseX, float releaseY) {
        Log.i(TAG, "onLaunch " + (app == null ? "null" : app.pkg) + " full=" + fullscreen + " at=" + Math.round(releaseX) + "," + Math.round(releaseY));
        hideHub();
        if (app == null) return;
        if (fullscreen) {
            launchFullscreen(app);
            return;
        }
        Config.Preset preset = presetForPkg(app.pkg);
        Config.HotZone zone = activeZone >= 0 && activeZone < config.zones.size() ? config.zones.get(activeZone) : null;
        int corner = zone != null && zone.x >= 0.5f ? 1 : 0;
        showLaunchScrim();
        launchWindow(app, preset, corner, preset != null, releaseX, releaseY);
        main.removeCallbacks(fadeScrimRunnable);
        main.postDelayed(fadeScrimRunnable, 1100);
    }

    @Override
    public void onDismiss() {
        hideHub();
    }

    private Config.Preset presetForPkg(String pkg) {
        if (pkg == null || config == null) return null;
        List<Config.Preset> list = config.presets;
        if (activeFanSource == 1 && !config.presetsUpDiag.isEmpty()) list = config.presetsUpDiag;
        else if (activeFanSource == 2 && !config.presetsDownDiag.isEmpty()) list = config.presetsDownDiag;
        for (Config.Preset p : list) {
            if (pkg.equals(p.pkg)) return p;
        }
        return null;
    }

    private void launchWindow(AppRepo.App app, Config.Preset preset, int corner, boolean fromFan, float releaseX, float releaseY) {
        if (app == null) return;
        Rect rect = Geometry.resolve(config, preset, corner, screenW, screenH, density);
        startNativeMiniAnim(releaseX, releaseY);
        int userId = android.os.Process.myUid() / 100000;
        boolean fairPlace = preset == null || (preset.anchor && !preset.locked);
        boolean forceStop = fromFan && preset != null && preset.forceStop;
        Launcher.launch(this, app.pkg, app.cls, app.label, rect, userId, fairPlace, forceStop, true, new Launcher.Callback() {
            @Override
            public void done(boolean ok, String message) {
                Log.i(TAG, "launchWindow result ok=" + ok + " msg=" + message + " pkg=" + app.pkg);
                fadeLaunchScrim();
                if (!ok) {
                    toast("打开小窗失败：" + app.label);
                }
            }
        });
    }

    private void launchFullscreen(final AppRepo.App app) {
        if (app == null) return;
        if (app.cls == null || app.cls.length() == 0) {
            bg.execute(new Runnable() {
                @Override
                public void run() {
                    Shell.exec("monkey -p " + app.pkg + " -c android.intent.category.LAUNCHER 1", 4000);
                }
            });
            return;
        }
        Launcher.launchFullscreen(this, app.pkg, app.cls, new Launcher.Callback() {
            @Override
            public void done(boolean ok, String message) {
                Log.i(TAG, "launchFullscreen result ok=" + ok + " msg=" + message + " pkg=" + app.pkg);
                if (!ok) toast("全屏打开失败：" + app.label);
            }
        });
    }

    private void toast(final String text) {
        main.post(new Runnable() {
            @Override
            public void run() {
                try {
                    Toast.makeText(OverlayService.this, text, Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private void haptic() {
        if (config == null || !config.haptic) return;
        try {
            Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (v == null || !v.hasVibrator()) return;
            int amp = Math.max(1, Math.min(255, config.hapticStrength));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createOneShot(18, amp));
            } else {
                v.vibrate(18);
            }
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------ quick functions

    private void runFunction(final String key) {
        if (key == null) return;
        if (key.startsWith("app:")) {
            final String pkg = key.substring(4);
            AppRepo.App app = repo.byPkg(pkg);
            if (app != null) {
                launchFullscreen(app);
            } else {
                bg.execute(new Runnable() {
                    @Override
                    public void run() {
                        Shell.exec("monkey -p " + pkg + " -c android.intent.category.LAUNCHER 1", 4000);
                    }
                });
            }
            return;
        }
        bg.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    if ("flashlight".equals(key)) {
                        toggleTorch();
                    } else if ("wechat_pay".equals(key)) {
                        startWechatPay();
                    } else if ("alipay_pay".equals(key)) {
                        startAlipayPay();
                    } else if ("camera".equals(key)) {
                        startCamera();
                    } else if ("assistant".equals(key)) {
                        startAssistant();
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "function " + key + ": " + t);
                }
            }
        });
    }

    private void toggleTorch() {
        try {
            CameraManager cm = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
            if (cm != null) {
                boolean next = !torchOn;
                String target = null;
                for (String id : cm.getCameraIdList()) {
                    CameraCharacteristics ch = cm.getCameraCharacteristics(id);
                    Boolean flash = ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                    if (flash != null && flash) {
                        target = id;
                        Integer facing = ch.get(CameraCharacteristics.LENS_FACING);
                        if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) break;
                    }
                }
                if (target != null) {
                    cm.setTorchMode(target, next);
                    torchOn = next;
                    return;
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "torch api: " + t);
        }
        Shell.exec("cmd statusbar click-tile com.android.systemui/.qs.tiles.FlashlightTile", 2000);
    }

    private void startWechatPay() {
        Shell.Result r = Shell.exec("am start -n com.tencent.mm/com.tencent.mm.plugin.offline.ui.WalletOfflineCoinPurseUI", 5000);
        if (r.ok() && !hasAmError(r.out)) return;
        Shell.exec("monkey -p com.tencent.mm -c android.intent.category.LAUNCHER 1", 5000);
    }

    private void startAlipayPay() {
        Shell.Result r = Shell.exec("am start -a android.intent.action.VIEW -d 'alipays://platformapi/startapp?appId=20000056'", 5000);
        if (r.ok() && !hasAmError(r.out)) return;
        Shell.exec("monkey -p com.eg.android.AlipayGphone -c android.intent.category.LAUNCHER 1", 5000);
    }

    private void startCamera() {
        Shell.Result r = Shell.exec("am start -a android.media.action.STILL_IMAGE_CAMERA", 5000);
        if (r.ok() && !hasAmError(r.out)) return;
        Shell.exec("am start -a android.media.action.IMAGE_CAPTURE", 4000);
    }

    private void startAssistant() {
        Shell.Result r = Shell.exec("am start -n com.heytap.speechassist/com.heytap.speechassist.launcher.SpeechAssistMainActivity", 5000);
        if (r.ok() && !hasAmError(r.out)) return;
        Shell.exec("am start -a android.intent.action.ASSIST", 5000);
    }

    private static boolean hasAmError(String out) {
        if (out == null) return false;
        String s = out.toLowerCase();
        return s.contains("error:") || s.contains("does not exist") || s.contains("unable to resolve")
                || s.contains("permission denial") || s.contains("no activities found");
    }

    // ------------------------------------------------------------------ native mini window open animation

    /**
     * Vendor native mini windows (ColorOS FlexibleTask etc.) ignore requested bounds and do not
     * expose their true rect in activity dumps. After such a window appears we read its real rect
     * from SurfaceFlinger and replay the two quick drags the user asked for:
     *   1) 0.1s: from slightly outside the bottom-right corner to the window centre (halves it);
     *   2) 0.1s: from the window top to slightly above the finger release point (moves it).
     */
    private void startNativeMiniAnim(final float releaseX, final float releaseY) {
        bg.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    if (config == null || !config.pullEnabled) {
                        Log.i(TAG, "native-mini-anim: disabled by user");
                        return;
                    }
                    final float speed = Math.max(0.1f, Math.min(3f, config.pullSpeed));
                    final String userPath = config.pullPath == null ? "" : config.pullPath;
                    List<int[]> before = queryFlexibleCaptions();
                    Set<Integer> oldIds = new HashSet<>();
                    if (before != null) for (int[] c : before) oldIds.add(c[4]);
                    long deadline = SystemClock.uptimeMillis() + 3600;
                    int[] rect = null;
                    int taskId = -1;
                    while (SystemClock.uptimeMillis() < deadline) {
                        Thread.sleep(60);
                        List<int[]> now = queryFlexibleCaptions();
                        if (now == null) continue;
                        int[] best = null;
                        for (int[] c : now) {
                            if (oldIds.contains(c[4])) continue;
                            if (best == null || c[4] > best[4]) best = c;
                        }
                        if (best == null && oldIds.isEmpty() && now.size() == 1) best = now.get(0);
                        if (best != null) { rect = best; taskId = best[4]; break; }
                    }
                    if (rect == null) {
                        Log.i(TAG, "native-mini-anim: no flexible caption found");
                        return;
                    }
                    // wait for the opening transition to settle (two consecutive stable rects)
                    int[] prev = null;
                    long stableDeadline = SystemClock.uptimeMillis() + 1300;
                    while (SystemClock.uptimeMillis() < stableDeadline) {
                        Thread.sleep(60);
                        int[] cur = newestCaptionRect(queryFlexibleCaptions(), taskId);
                        if (cur == null) continue;
                        rect = cur;
                        if (prev != null && Math.abs(cur[0] - prev[0]) <= 3 && Math.abs(cur[1] - prev[1]) <= 3
                                && Math.abs(cur[2] - prev[2]) <= 3 && Math.abs(cur[3] - prev[3]) <= 3) break;
                        prev = cur;
                    }
                    saveLastRect(rect, null);
                    final int[] openedRect = rect.clone();
                    String g1 = config.pullPath1 == null ? "" : config.pullPath1;
                    String g2 = config.pullPath2 == null ? "" : config.pullPath2;
                    boolean has1 = parsePullPath(g1) != null;
                    boolean has2 = parsePullPath(g2) != null;
                    if (!has1 && !has2) {
                        Log.i(TAG, "native-mini-anim: no custom gestures, built-in gesture removed");
                        return;
                    }
                    int w = Math.max(1, rect[2] - rect[0]), h = Math.max(1, rect[3] - rect[1]);
                    float gain = 1.06f;
                    int moveMs = Math.max(140, Math.min(4800, Math.round(800f / speed)));
                    boolean okMove = false;
                    float curCx = rect[0] + w / 2f, curTop = rect[1];
                    long gapMs = 0;
                    int gestureCount = 0;
                    int pathPts = 0;
                    String[] gestureStrs = new String[]{g1, g2};
                    for (int gi = 0; gi < gestureStrs.length; gi++) {
                        String gs = gestureStrs[gi];
                        if (parsePullPath(gs) == null) continue;
                        if (gestureCount > 0) {
                            // Finish the previous gesture completely and wait for the mini window
                            // to settle, then start the next gesture from its real current bounds.
                            long t0 = SystemClock.uptimeMillis();
                            int[] settled = waitMiniRectSettled(taskId, 900);
                            if (settled != null) {
                                rect = settled;
                                w = Math.max(1, settled[2] - settled[0]);
                                h = Math.max(1, settled[3] - settled[1]);
                                curCx = settled[0] + w / 2f;
                                curTop = settled[1];
                            }
                            gapMs = SystemClock.uptimeMillis() - t0;
                        }
                        float startX, startY;
                        if (gi == 0) {
                            // Gesture 1 (shrink): start inside the mini window's bottom corner
                            // resize handle hot zone (confirmed by live SurfaceFlinger bounds).
                            List<float[]> g1pts = parsePullPath(g1);
                            boolean rightCorner = g1pts == null || g1pts.get(0)[0] >= 0.5f;
                            float inX = dp(8f), inY = dp(2f);
                            startX = clampF(rightCorner ? rect[2] - inX : rect[0] + inX, 2f, screenW - 2f);
                            startY = clampF(rect[3] - inY, 2f, screenH - 2f);
                        } else {
                            // Gesture 2 (move): start on the mini window's top move handle.
                            float handleY = Math.max(dp(8f), Math.min(26, h / 5));
                            startX = clampF(curCx, 2f, screenW - 2f);
                            startY = clampF(curTop + handleY, 2f, screenH - 2f);
                        }
                        List<float[]> touchPath = buildRelativePath(gs, startX, startY);
                        if (touchPath == null || touchPath.size() < 2) continue;
                        injectTouchPath(touchPath, moveMs);
                        float[] last = touchPath.get(touchPath.size() - 1);
                        curCx = last[0];
                        curTop = last[1] - h / 2f;
                        gestureCount++;
                        pathPts += touchPath.size();
                        okMove = true;
                    }
                    Thread.sleep(45);
                    int[] moved = newestCaptionRect(queryFlexibleCaptions(), taskId);
                    saveLastRect(openedRect, moved != null ? moved : rect);

                    Log.i(TAG, "native-mini-anim task=" + taskId
                            + " speed=" + speed + " moveMs=" + moveMs
                            + " gestures=" + gestureCount + " gapMs=" + gapMs + " pathPts=" + pathPts
                            + " customOnly=true moved=" + okMove
                            + (moved != null ? (" now=" + moved[0] + "," + moved[1] + "-" + moved[2] + "," + moved[3]) : ""));
                } catch (Throwable t) {
                    Log.w(TAG, "mini-anim: " + t);
                }
            }
        });
    }

    private static float clampF(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static float pathLength(List<float[]> pts) {
        float total = 0f;
        for (int i = 1; i < pts.size(); i++) {
            total += (float) Math.hypot(pts.get(i)[0] - pts.get(i - 1)[0], pts.get(i)[1] - pts.get(i - 1)[1]);
        }
        return total;
    }

    private static List<float[]> parsePullPath(String json) {
        if (json == null || json.trim().length() == 0) return null;
        try {
            JSONArray arr = new JSONArray(json);
            if (arr.length() < 2) return null;
            List<float[]> out = new ArrayList<>();
            int n = Math.min(arr.length(), 120);
            for (int i = 0; i < n; i++) {
                JSONArray p = arr.optJSONArray(i);
                if (p == null || p.length() < 2) continue;
                double x = p.optDouble(0, Double.NaN);
                double y = p.optDouble(1, Double.NaN);
                if (Double.isNaN(x) || Double.isNaN(y)) continue;
                out.add(new float[]{clampF((float) x, 0f, 1f), clampF((float) y, 0f, 1f)});
            }
            if (out.size() < 2) return null;
            float[] a = out.get(0), b = out.get(out.size() - 1);
            if (Math.hypot((b[0] - a[0]) * 720f, (b[1] - a[1]) * 1570f) < 24f) return null;
            return out;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static List<float[]> chaikin(List<float[]> in) {
        if (in == null || in.size() < 3) return in;
        List<float[]> out = new ArrayList<>();
        out.add(in.get(0));
        for (int i = 0; i < in.size() - 1; i++) {
            float[] a = in.get(i), b = in.get(i + 1);
            out.add(new float[]{a[0] * 0.75f + b[0] * 0.25f, a[1] * 0.75f + b[1] * 0.25f});
            out.add(new float[]{a[0] * 0.25f + b[0] * 0.75f, a[1] * 0.25f + b[1] * 0.75f});
        }
        out.add(in.get(in.size() - 1));
        return out;
    }

    /** Map the user's drawn stroke onto the actual start/end window centres (rotation + uniform scale). */
    private static List<float[]> mapPullPath(List<float[]> custom, float sx, float sy, float ex, float ey) {
        List<float[]> raw = new ArrayList<>();
        for (float[] p : custom) raw.add(new float[]{p[0] * 720f, p[1] * 1570f});
        raw = chaikin(chaikin(raw));
        float[] p0 = raw.get(0), p1 = raw.get(raw.size() - 1);
        float vx = p1[0] - p0[0], vy = p1[1] - p0[1];
        float vlen = (float) Math.hypot(vx, vy);
        float dx = ex - sx, dy = ey - sy;
        float dist = (float) Math.hypot(dx, dy);
        if (vlen < 2f || dist < 1f) return null;
        float scale = dist / vlen;
        float rot = (float) (Math.atan2(dy, dx) - Math.atan2(vy, vx));
        float cs = (float) Math.cos(rot), sn = (float) Math.sin(rot);
        List<float[]> out = new ArrayList<>();
        for (float[] p : raw) {
            float ax = (p[0] - p0[0]) * scale, ay = (p[1] - p0[1]) * scale;
            float rx = ax * cs - ay * sn, ry = ax * sn + ay * cs;
            out.add(new float[]{sx + rx, sy + ry});
        }
        return out;
    }

    private static List<float[]> resamplePath(List<float[]> pts, int segments) {
        if (pts == null || pts.size() < 2 || segments < 1) return null;
        float total = pathLength(pts);
        if (total < 1f) return null;
        List<float[]> out = new ArrayList<>();
        out.add(new float[]{pts.get(0)[0], pts.get(0)[1]});
        float step = total / segments;
        int idx = 1;
        float acc = 0f;
        for (int s = 1; s < segments; s++) {
            float want = step * s;
            while (idx < pts.size()) {
                float seg = (float) Math.hypot(pts.get(idx)[0] - pts.get(idx - 1)[0],
                        pts.get(idx)[1] - pts.get(idx - 1)[1]);
                if (acc + seg >= want) break;
                acc += seg;
                idx++;
            }
            if (idx >= pts.size()) break;
            float seg = (float) Math.hypot(pts.get(idx)[0] - pts.get(idx - 1)[0],
                    pts.get(idx)[1] - pts.get(idx - 1)[1]);
            float t = seg > 0.001f ? (want - acc) / seg : 0f;
            t = clampF(t, 0f, 1f);
            out.add(new float[]{
                    pts.get(idx - 1)[0] + (pts.get(idx)[0] - pts.get(idx - 1)[0]) * t,
                    pts.get(idx - 1)[1] + (pts.get(idx)[1] - pts.get(idx - 1)[1]) * t});
        }
        out.add(new float[]{pts.get(pts.size() - 1)[0], pts.get(pts.size() - 1)[1]});
        return out;
    }

    /** Build an absolute finger path matching the drawn gesture curve (relative screen-space displacement). */
    private List<float[]> buildRelativePath(String json, float startX, float startY) {
        List<float[]> custom = parsePullPath(json);
        if (custom == null) return null;
        float baseX = custom.get(0)[0], baseY = custom.get(0)[1];
        List<float[]> raw = new ArrayList<>();
        for (float[] p : custom) {
            raw.add(new float[]{(p[0] - baseX) * screenW, (p[1] - baseY) * screenH});
        }
        raw = chaikin(chaikin(raw));
        if (raw == null || raw.size() < 2) return null;
        float total = pathLength(raw);
        if (total < dp(16f)) return null;
        int segs = Math.max(2, Math.min(90, Math.round(total / Math.max(1f, dp(24f)))));
        List<float[]> rel = resamplePath(raw, segs);
        if (rel == null || rel.size() < 2) return null;
        List<float[]> out = new ArrayList<>();
        for (float[] p : rel) {
            out.add(new float[]{clampF(startX + p[0], 2f, screenW - 2f),
                    clampF(startY + p[1], 2f, screenH - 2f)});
        }
        out.get(0)[0] = clampF(startX, 2f, screenW - 2f);
        out.get(0)[1] = clampF(startY, 2f, screenH - 2f);
        return out;
    }

    /** Inject one continuous gesture along the absolute points (single down/move/up sequence). */
    private void injectTouchPath(List<float[]> pts, int durationMs) throws InterruptedException {
        if (pts == null || pts.size() < 2) return;
        String dev = null;
        int maxX = 0, maxY = 0;
        Shell.Result info = Shell.exec("getevent -lp 2>/dev/null", 1800);
        if (info != null && info.out != null) {
            String cur = null;
            int mx = 0, my = 0;
            Pattern maxPat = Pattern.compile("max\\s+([0-9]+)");
            String[] lines = info.out.split("\\r?\\n");
            for (int i = 0; i <= lines.length; i++) {
                String line = i < lines.length ? lines[i] : "add device";
                if (line.startsWith("add device")) {
                    if (cur != null && mx > 0 && my > 0) { dev = cur; maxX = mx; maxY = my; break; }
                    int pos = line.indexOf("/dev/input/");
                    cur = pos >= 0 ? line.substring(pos).trim() : null;
                    mx = 0; my = 0;
                } else if (cur != null) {
                    boolean isX = line.contains("ABS_MT_POSITION_X");
                    boolean isY = line.contains("ABS_MT_POSITION_Y");
                    if (isX || isY) {
                        Matcher m = maxPat.matcher(line);
                        if (m.find()) {
                            try {
                                int v = Integer.parseInt(m.group(1));
                                if (isX) mx = v; else my = v;
                            } catch (Throwable ignored) { }
                        }
                    }
                }
            }
        }
        if (dev == null || maxX <= 0 || maxY <= 0) {
            Log.w(TAG, "inject path: no touch device");
            return;
        }
        StringBuilder sb = new StringBuilder("rawpath ").append(dev).append(' ').append(Math.max(40, durationMs));
        for (float[] p : pts) {
            int rx = Math.round(p[0] * maxX / (float) Math.max(1, screenW));
            int ry = Math.round(p[1] * maxY / (float) Math.max(1, screenH));
            sb.append(' ').append(rx).append(' ').append(ry);
        }
        Shell.Result r = Shell.appProcess(OverlayService.this, sb.toString(),
                Math.max(1800, durationMs + 3000));
        if (!r.ok()) Log.w(TAG, "inject rawpath: " + r.out);
    }

    private List<float[]> buildMappedPath(String json, float sx, float sy, float ex, float ey, int[] rect) {
        List<float[]> custom = parsePullPath(json);
        if (custom == null) return null;
        List<float[]> mapped = mapPullPath(custom, sx, sy, ex, ey);
        if (mapped == null || mapped.size() < 2) return null;
        float totalLen = pathLength(mapped);
        int segs = Math.max(3, Math.min(4, Math.round(totalLen / Math.max(1f, dp(220f)))));
        List<float[]> out = resamplePath(mapped, segs);
        if (out == null || out.size() < 2) return null;
        int w = Math.max(1, rect[2] - rect[0]), h = Math.max(1, rect[3] - rect[1]);
        float minCx = w / 2f + dp(6f), maxCx = screenW - w / 2f - dp(6f);
        float minCy = h / 2f + dp(40f), maxCy = screenH - h / 2f - dp(10f);
        for (float[] p : out) {
            p[0] = clampF(p[0], minCx, maxCx);
            p[1] = clampF(p[1], minCy, maxCy);
        }
        out.get(0)[0] = sx;
        out.get(0)[1] = sy;
        return out;
    }

    private void driveGesturePath(float startCx, float startTop, int h, List<float[]> centers,
                                  int moveMs, float gain, float cornerX, float cornerY) throws InterruptedException {
        float totalLen = pathLength(centers);
        if (totalLen < 1f) return;
        float handleY = Math.max(dp(8f), Math.min(26, h / 5));
        boolean fromCorner = cornerX >= 0f && cornerY >= 0f;
        float curCx = startCx, curTop = startTop;
        float curCornerX = cornerX, curCornerY = cornerY;
        for (int i = 1; i < centers.size(); i++) {
            float ddx = centers.get(i)[0] - centers.get(i - 1)[0];
            float ddy = centers.get(i)[1] - centers.get(i - 1)[1];
            float segLen = (float) Math.hypot(ddx, ddy);
            if (segLen < 2f) continue;
            int dur = Math.max(35, Math.min(900, Math.round(moveMs * segLen / totalLen)));
            int dxInj = Math.round(ddx / gain);
            int dyInj = Math.round(ddy / gain);
            int sx, sy;
            if (fromCorner) {
                sx = Math.round(clampF(curCornerX, 2f, screenW - 2f));
                sy = Math.round(clampF(curCornerY, 2f, screenH - 2f));
                curCornerX = clampF(curCornerX + dxInj, 2f, screenW - 2f);
                curCornerY = clampF(curCornerY + dyInj, 2f, screenH - 2f);
            } else {
                sx = Math.round(curCx);
                sy = Math.round(curTop + handleY);
                curCx += ddx;
                curTop += ddy;
            }
            int ex = Math.max(4, Math.min(screenW - 4, sx + dxInj));
            int ey = Math.max(4, Math.min(screenH - 4, sy + dyInj));
            Shell.exec("input swipe " + sx + " " + sy + " " + ex + " " + ey + " " + dur,
                    Math.max(900, dur + 800));
            Thread.sleep(6);
        }
    }

    /** Wait until the mini window bounds stop changing for two consecutive reads. */
    private int[] waitMiniRectSettled(int taskId, long maxMs) {
        int[] prev = null;
        int[] last = null;
        long end = SystemClock.uptimeMillis() + Math.max(160, maxMs);
        while (SystemClock.uptimeMillis() < end) {
            try {
                Thread.sleep(40);
            } catch (InterruptedException e) {
                break;
            }
            int[] cur = newestCaptionRect(queryFlexibleCaptions(), taskId);
            if (cur == null) continue;
            last = cur;
            if (prev != null && Math.abs(cur[0] - prev[0]) <= 3 && Math.abs(cur[1] - prev[1]) <= 3
                    && Math.abs(cur[2] - prev[2]) <= 3 && Math.abs(cur[3] - prev[3]) <= 3) {
                return cur;
            }
            prev = cur;
        }
        return last;
    }

    private List<float[]> buildPullPath(String json, int[] rect, int targetCx, int targetTop) {
        int w = Math.max(1, rect[2] - rect[0]), h = Math.max(1, rect[3] - rect[1]);
        float sx = rect[0] + w / 2f, sy = rect[1] + h / 2f;
        float ex = targetCx, ey = targetTop + h / 2f;
        float dx = ex - sx, dy = ey - sy;
        float dist = (float) Math.hypot(dx, dy);
        if (dist < 2f) return null;
        List<float[]> centers = null;
        List<float[]> custom = parsePullPath(json);
        if (custom != null) centers = mapPullPath(custom, sx, sy, ex, ey);
        float totalLen;
        if (centers != null && centers.size() >= 2) {
            totalLen = pathLength(centers);
        } else {
            int segs = 4;
            float bow = Math.min(dp(48f), dist * 0.14f);
            float px = -dy / dist, py = dx / dist;
            if (py > 0f) { px = -px; py = -py; }
            centers = new ArrayList<>();
            for (int i = 0; i <= segs; i++) {
                float t = i / (float) segs;
                float bulge = (float) Math.sin(Math.PI * t) * bow;
                centers.add(new float[]{sx + dx * t + px * bulge, sy + dy * t + py * bulge});
            }
            totalLen = pathLength(centers);
        }
        int segs = Math.max(3, Math.min(7, Math.round(totalLen / Math.max(1f, dp(130f)))));
        List<float[]> out = resamplePath(centers, segs);
        if (out == null || out.size() < 2) return null;
        float minCx = w / 2f + dp(6f), maxCx = screenW - w / 2f - dp(6f);
        float minCy = h / 2f + dp(40f), maxCy = screenH - h / 2f - dp(10f);
        for (float[] p : out) {
            p[0] = clampF(p[0], minCx, maxCx);
            p[1] = clampF(p[1], minCy, maxCy);
        }
        out.get(0)[0] = sx;
        out.get(0)[1] = sy;
        return out;
    }

    private boolean drivePullPath(int taskId, int[] rect, List<float[]> centers, int moveMs, float gain) throws InterruptedException {
        float totalLen = pathLength(centers);
        if (totalLen < 1f) return false;
        int w = Math.max(1, rect[2] - rect[0]);
        int h = Math.max(1, rect[3] - rect[1]);
        float handleY = Math.max(dp(8f), Math.min(26, h / 5));
        float curCx = rect[0] + w / 2f, curTop = rect[1];
        for (int i = 1; i < centers.size(); i++) {
            float ddx = centers.get(i)[0] - centers.get(i - 1)[0];
            float ddy = centers.get(i)[1] - centers.get(i - 1)[1];
            float segLen = (float) Math.hypot(ddx, ddy);
            if (segLen < 2f) continue;
            int dur = Math.max(35, Math.min(900, Math.round(moveMs * segLen / totalLen)));
            int sx = Math.round(curCx);
            int sy = Math.round(curTop + handleY);
            int ex = Math.max(4, Math.min(screenW - 4, Math.round(sx + ddx / gain)));
            int ey = Math.max(4, Math.min(screenH - 4, Math.round(sy + ddy / gain)));
            Shell.exec("input swipe " + sx + " " + sy + " " + ex + " " + ey + " " + dur,
                    Math.max(900, dur + 800));
            curCx += ddx;
            curTop += ddy;
            Thread.sleep(12);
        }
        Thread.sleep(40);
        int[] now = newestCaptionRect(queryFlexibleCaptions(), taskId);
        return now != null && (Math.abs(now[0] - rect[0]) > 10 || Math.abs(now[1] - rect[1]) > 10);
    }

    private int[] newestCaptionRect(List<int[]> list, int taskId) {
        if (list == null) return null;
        int[] best = null;
        for (int[] c : list) {
            if (c[4] == taskId) return c;
            if (best == null || c[4] > best[4]) best = c;
        }
        return best;
    }

    /** Reads ColorOS FlexibleTask caption layers: returns {left, top, right, bottom, taskId}. */
    private List<int[]> queryFlexibleCaptions() {
        List<int[]> out = new ArrayList<>();
        try {
            Shell.Result res = Shell.exec(
                    "dumpsys SurfaceFlinger 2>/dev/null | grep -A16 'Layer \\[[0-9]*\\] FlexibleTaskCaptionView#[0-9]*Leash#'",
                    1800);
            if (res == null || res.out == null || res.out.length() == 0) return out;
            String[] lines = res.out.split("\\r?\\n");
            int task = -1;
            float scale = 0, tx = 0, ty = 0;
            for (String line : lines) {
                int p = line.indexOf("FlexibleTaskCaptionView#");
                if (p >= 0) {
                    task = -1; scale = 0; tx = 0; ty = 0;
                    int start = p + "FlexibleTaskCaptionView#".length();
                    int q = line.indexOf("Leash", start);
                    if (q > start) {
                        try { task = Integer.parseInt(line.substring(start, q).replaceAll("[^0-9]", "")); } catch (Throwable ignored) { }
                    }
                } else if (line.contains("toDisplayTransform")) {
                    scale = extractFloat(line, "scale x=([0-9.]+)", 0f);
                    tx = extractFloat(line, "tx=(-?[0-9.]+)", 0f);
                    ty = extractFloat(line, "ty=(-?[0-9.]+)", 0f);
                } else if (line.contains("geomLayerBounds=[") && task >= 0 && scale > 0f) {
                    Matcher m = Pattern.compile("geomLayerBounds=\\[(-?[0-9.]+) (-?[0-9.]+) (-?[0-9.]+) (-?[0-9.]+)").matcher(line);
                    if (m.find()) {
                        float x1 = Float.parseFloat(m.group(1)), y1 = Float.parseFloat(m.group(2));
                        float x2 = Float.parseFloat(m.group(3)), y2 = Float.parseFloat(m.group(4));
                        int L = Math.round(tx + x1 * scale), T = Math.round(ty + y1 * scale);
                        int R = Math.round(tx + x2 * scale), B = Math.round(ty + y2 * scale);
                        if (R > L + 30 && B > T + 30) out.add(new int[]{L, T, R, B, task});
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        if (out.isEmpty() && !isColorOsDevice()) {
            out.addAll(queryGenericCaptions());
        }
        return out;
    }

    /** Generic fallback for non-ColorOS ROMs: parse floating-window bounds from dumpsys window windows. */
    private List<int[]> queryGenericCaptions() {
        List<int[]> out = new ArrayList<>();
        try {
            Shell.Result res = Shell.exec(
                    "dumpsys window windows 2>/dev/null | grep -E 'Window #|taskId=|package=|frame=|mFrame=|Frames:'",
                    1600);
            if (res == null || res.out == null || res.out.length() == 0) return out;
            String[] lines = res.out.split("\\r?\\n");
            String pkg = null;
            int taskId = -1;
            int[] bounds = null;
            Pattern winPkg = Pattern.compile("u\\d+ ([^/}\\s]+)");
            Pattern rect1 = Pattern.compile("\\[(-?-?[0-9]+),(-?[0-9]+)\\]\\[(-?[0-9]+),(-?[0-9]+)\\]");
            Pattern rect2 = Pattern.compile("Rect\\((-?[0-9]+), (-?[0-9]+) - (-?[0-9]+), (-?[0-9]+)\\)");
            for (int i = 0; i <= lines.length; i++) {
                String line = i < lines.length ? lines[i] : "Window #";
                if (line.contains("Window #") && line.contains("Window{")) {
                    if (pkg != null && bounds != null) {
                        int l = bounds[0], t = bounds[1], r = bounds[2], b = bounds[3];
                        int w = r - l, h = b - t;
                        boolean small = w >= 140 && h >= 140 && w <= screenW * 0.96f && h <= screenH * 0.96f
                                && (w < screenW * 0.94f || h < screenH * 0.94f);
                        boolean skip = pkg.equals(getPackageName()) || pkg.equals("com.android.systemui");
                        if (small && !skip && r > 0 && b > 0) {
                            boolean dup = false;
                            for (int[] old : out) {
                                if (old[0] == l && old[1] == t && old[2] == r && old[3] == b) { dup = true; break; }
                            }
                            if (!dup) out.add(new int[]{l, t, r, b, taskId > 0 ? taskId : pkg.hashCode()});
                        }
                    }
                    pkg = null; taskId = -1; bounds = null;
                    Matcher pm = winPkg.matcher(line);
                    if (pm.find()) pkg = pm.group(1);
                } else if (pkg != null) {
                    if (line.contains("taskId=")) {
                        Matcher tm = Pattern.compile("taskId=(-?[0-9]+)").matcher(line);
                        if (tm.find()) {
                            try { taskId = Integer.parseInt(tm.group(1)); } catch (Throwable ignored) { }
                        }
                    } else if (line.contains("package=")) {
                        Matcher mm = Pattern.compile("package=([^\\s]+)").matcher(line);
                        if (mm.find()) pkg = mm.group(1);
                    } else if (bounds == null && (line.contains("frame=") || line.contains("mFrame="))) {
                        Matcher m1 = rect1.matcher(line);
                        if (m1.find()) {
                            bounds = new int[]{Integer.parseInt(m1.group(1)), Integer.parseInt(m1.group(2)),
                                    Integer.parseInt(m1.group(3)), Integer.parseInt(m1.group(4))};
                        } else {
                            Matcher m2 = rect2.matcher(line);
                            if (m2.find()) {
                                bounds = new int[]{Integer.parseInt(m2.group(1)), Integer.parseInt(m2.group(2)),
                                        Integer.parseInt(m2.group(3)), Integer.parseInt(m2.group(4))};
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private boolean isColorOsDevice() {
        if (colorOsCache == null) {
            try {
                Shell.Result r = Shell.exec("getprop ro.build.version.oplusrom; getprop ro.build.version.oxygenos", 600);
                colorOsCache = r != null && r.out != null && r.out.trim().length() > 0;
            } catch (Throwable t) {
                colorOsCache = false;
            }
        }
        return colorOsCache;
    }

    private void saveLastRect(int[] open, int[] fin) {
        try {
            StringBuilder sb = new StringBuilder();
            if (open != null && open.length >= 4) {
                sb.append("open=").append(open[0]).append(',').append(open[1]).append(',')
                        .append(open[2]).append(',').append(open[3]).append(';');
            }
            if (fin != null && fin.length >= 4) {
                sb.append("final=").append(fin[0]).append(',').append(fin[1]).append(',')
                        .append(fin[2]).append(',').append(fin[3]);
            }
            if (sb.length() == 0) return;
            Shell.exec("mkdir -p /data/adb/flymewin; printf '%s' '" + sb + "' > /data/adb/flymewin/last_rect.txt", 700);
        } catch (Throwable ignored) {
        }
    }

    private static float extractFloat(String line, String regex, float fallback) {
        try {
            Matcher m = Pattern.compile(regex).matcher(line);
            if (m.find()) return Float.parseFloat(m.group(1));
        } catch (Throwable ignored) {
        }
        return fallback;
    }

    // ------------------------------------------------------------------ launch scrim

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
            launchScrimAnim.setDuration(240);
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

    // ------------------------------------------------------------------ game block / app list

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
                    }
                    syncZones();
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
            int size = 64;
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
            String b64 = Base64.encodeToString(json.getBytes(Charset.forName("UTF-8")), Base64.NO_WRAP);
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
        removeZonesNotIn(null);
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
        try {
            if (tapShellOut != null) tapShellOut.close();
            if (tapShell != null) tapShell.destroy();
        } catch (Throwable ignored) { }
        tapShell = null;
        tapShellOut = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
