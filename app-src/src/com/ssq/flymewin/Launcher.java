package com.ssq.flymewin;

import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.WindowManager;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Opens apps in the device's system small window. OEM modes are tried first on known vendors
 * (ColorOS / HyperOS / OriginOS / Flyme etc. use 100, AOSP uses 5), then AOSP freeform.
 *
 * Stability rules:
 *  - existing small window: only focus it, never move/resize it;
 *  - existing fullscreen task: convertThat task, never start a second copy;
 *  - new window: start once, wait for the task (apps can take seconds to create it), then
 *    enforce the configured bounds once because some OEM modes ignore launch bounds.
 */
public final class Launcher {
    private static final String TAG = "FlymeWin";
    private static final int FREEFORM = 5;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    private static volatile boolean freeformPrepared = false;

    public interface Callback {
        void done(boolean ok, String message);
    }

    private Launcher() {
    }

    public static void launch(final Context ctx, final String pkg, final String cls, final String label,
                              final Rect rect, final int userId, final boolean fairPlace,
                              final boolean forceStop, final boolean stopIfRunning, final Callback cb) {
        EXEC.execute(new Runnable() {
            @Override
            public void run() {
                boolean ok = false;
                String msg = "";
                try {
                    msg = doLaunch(ctx, pkg, cls, rect, userId, fairPlace, forceStop, stopIfRunning);
                    ok = msg.startsWith("ok");
                } catch (Throwable t) {
                    msg = "exception:" + t;
                }
                final boolean fok = ok;
                final String fmsg = msg;
                Log.i(TAG, "launch " + pkg + " rect=" + rect + " -> " + msg);
                if (cb != null) {
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            cb.done(fok, fmsg);
                        }
                    });
                }
            }
        });
    }

    /** Opens an app fullscreen (used by the sideways slide / non-button area of the app list). */
    public static void launchFullscreen(final Context ctx, final String pkg, final String cls, final Callback cb) {
        EXEC.execute(new Runnable() {
            @Override
            public void run() {
                boolean ok = false;
                String msg = "";
                try {
                    int userId = android.os.Process.myUid() / 100000;
                    Task cur = findTask(dump(ctx), pkg, userId);
                    if (cur != null) {
                        markWindowedByBounds(ctx, cur);
                        if (cur.windowed) {
                            Shell.appProcess(ctx, "promote " + cur.id + " 1", 7000);
                        }
                    }
                    Shell.Result r = Shell.exec("am start --windowingMode 1 -f 0x10200000 -n "
                            + pkg + "/" + cls, 6000);
                    if (r.ok() && !hasAmError(r.out)) {
                        ok = true;
                        msg = "ok-fullscreen-am";
                    } else {
                        try {
                            Intent i = new Intent(Intent.ACTION_MAIN);
                            i.addCategory(Intent.CATEGORY_LAUNCHER);
                            i.setComponent(new ComponentName(pkg, cls));
                            i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                            ctx.startActivity(i);
                            ok = true;
                            msg = "ok-fullscreen-intent";
                        } catch (Throwable t) {
                            msg = "failed-fullscreen:" + t;
                        }
                    }
                } catch (Throwable t) {
                    msg = "failed-fullscreen:" + t;
                }
                final boolean fok = ok;
                final String fmsg = msg;
                Log.i(TAG, "fullscreen " + pkg + " -> " + msg);
                if (cb != null) {
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            cb.done(fok, fmsg);
                        }
                    });
                }
            }
        });
    }

    private static boolean hasAmError(String out) {
        if (out == null) return false;
        return out.contains("Error:") || out.contains("Exception") || out.contains("Permission Denial")
                || out.contains("unable to resolve");
    }

    private static String doLaunch(Context ctx, String pkg, String cls, Rect rect, int userId,
                                   boolean fairPlace, boolean forceStop, boolean stopIfRunning) {
        prepareFreeform();
        String dump0 = dump(ctx);
        Task task = findTask(dump0, pkg, userId);
        if (task != null) markWindowedByBounds(ctx, task);
        // Opening the same app from the corner a second time restarts it cleanly: force-stop
        // the existing small window first, then open a fresh one.
        if (forceStop || (stopIfRunning && task != null && task.windowed)) {
            Shell.exec("am force-stop " + pkg, 3000);
            try {
                Thread.sleep(120);
            } catch (InterruptedException ignored) {
            }
            dump0 = dump(ctx);
            task = findTask(dump0, pkg, userId);
            if (task != null) markWindowedByBounds(ctx, task);
        }
        Rect useRect = rect;
        if (fairPlace) {
            int open = countFreeform(dump0);
            if (open > 0) useRect = cascade(ctx, rect, open);
        }
        String rectStr = useRect.left + "," + useRect.top + "," + useRect.right + "," + useRect.bottom;
        int[] modes = preferredModes();

        if (task != null) {
            if (task.windowed) {
                Shell.Result r = Shell.appProcess(ctx, "refocus " + task.id, 5000);
                if (r.ok()) return "ok-refocus:" + task.id;
            } else {
                // Convert the existing fullscreen task in place (same taskId, no second copy).
                for (int m : modes) {
                    Shell.Result r = Shell.appProcess(ctx, "promote " + task.id + " " + m + " " + rectStr, 7000);
                    if (r.ok() && waitTaskWindowed(ctx, pkg, userId, task.id, 2200)) {
                        if (m != 100) ensureBounds(ctx, task.id, useRect);
                        return "ok-promoted:" + task.id + ":" + m;
                    }
                }
            }
        }

        // New window. Start once with the preferred mode and be patient: cold app launches can
        // take a couple of seconds before the task shows up in dumpsys.
        for (int m : modes) {
            Shell.Result r = Shell.appProcess(ctx, "start " + pkg + " " + cls + " " + userId + " "
                    + m + " " + rectStr, 8000);
            if (!r.ok()) continue;
            Task t = waitForTask(ctx, pkg, userId, 3500);
            if (t == null) continue;
            markWindowedByBounds(ctx, t);
            if (t.windowed) {
                if (m != 100) ensureBounds(ctx, t.id, useRect);
                return "ok-start:" + m;
            }
            if (waitTaskWindowed(ctx, pkg, userId, t.id, 2800)) {
                if (m != 100) ensureBounds(ctx, t.id, useRect);
                return "ok-start:" + m;
            }
            // The task exists but is fullscreen: convert this same task with all known modes.
            for (int m2 : modes) {
                Shell.Result p = Shell.appProcess(ctx, "promote " + t.id + " " + m2 + " " + rectStr, 7000);
                if (p.ok() && waitTaskWindowed(ctx, pkg, userId, t.id, 2200)) {
                    ensureBounds(ctx, t.id, useRect);
                    return "ok-start-promote:" + m2;
                }
            }
            // Do not start another activity here — that is what made windows jump.
            return "failed:not-windowed:" + m;
        }

        // No task was created by the binder helper. Try a direct ActivityOptions bundle.
        for (int m : modes) {
            try {
                Intent i = new Intent(Intent.ACTION_MAIN);
                i.addCategory(Intent.CATEGORY_LAUNCHER);
                i.setComponent(new ComponentName(pkg, cls));
                i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                        | Intent.FLAG_ACTIVITY_NO_ANIMATION);
                Bundle b = ActivityOptions.makeBasic().toBundle();
                b.putParcelable("android:activity.launchBounds", useRect);
                b.putInt("android.activity.windowingMode", m);
                b.putInt("android.activity.pendingIntentBackgroundActivityStartMode", 1);
                if (m == 100) b.putInt("android:activity.mZoomLaunchFlags", 4);
                ctx.startActivity(i, b);
                Task t = waitWindowedTask(ctx, pkg, userId, 3000);
                if (t != null) {
                    ensureBounds(ctx, t.id, useRect);
                    return "ok-intent:" + m;
                }
            } catch (Throwable ignored) {
            }
        }

        // Root `am start`, then apply bounds once.
        for (int m : modes) {
            Shell.Result ar = Shell.exec("am start --windowingMode " + m
                    + " -f 0x10200000 -n " + pkg + "/" + cls, 6000);
            if (!ar.ok()) continue;
            Task t = waitWindowedTask(ctx, pkg, userId, 3000);
            if (t != null) {
                ensureBounds(ctx, t.id, useRect);
                return "ok-am:" + m;
            }
        }

        for (int m : modes) {
            Shell.Result mr = Shell.appProcess(ctx, "start " + pkg + " " + cls + " " + userId + " "
                    + m + " " + rectStr + " 1", 8000);
            if (!mr.ok()) continue;
            Task t = waitWindowedTask(ctx, pkg, userId, 3200);
            if (t != null) {
                ensureBounds(ctx, t.id, useRect);
                return "ok-multi:" + m;
            }
        }

        Task last = findTask(dump(ctx), pkg, userId);
        if (last != null) {
            markWindowedByBounds(ctx, last);
            if (last.windowed) return "ok-present:" + last.id;
        }
        return "failed:no-window";
    }

    private static int[] preferredModes() {
        String s = (Build.MANUFACTURER + " " + Build.BRAND + " " + Build.DISPLAY + " " + Build.HARDWARE).toLowerCase();
        boolean vendor = s.contains("oppo") || s.contains("coloros") || s.contains("oplus") || s.contains("oneplus") || s.contains("oxygenos") || s.contains("realme")
                || s.contains("vivo") || s.contains("originos") || s.contains("xiaomi") || s.contains("hyperos")
                || s.contains("meizu") || s.contains("flyme");
        return vendor ? new int[]{100, 5} : new int[]{5, 100};
    }

    /** Some OEM modes ignore launch bounds; enforce the configured rect once. */
    private static void ensureBounds(Context ctx, int taskId, Rect target) {
        try {
            if (target == null) return;
            Task t = findTaskById(dump(ctx), taskId);
            if (t == null || target == null) return;
            if (t.bounds != null && nearlySame(t.bounds, target)) return;
            String rs = target.left + "," + target.top + "," + target.right + "," + target.bottom;
            Shell.appProcess(ctx, "resize " + taskId + " " + rs, 5000);
            Log.i(TAG, "ensureBounds task=" + taskId + " -> " + rs);
        } catch (Throwable ignored) {
        }
    }

    private static boolean nearlySame(Rect a, Rect b) {
        return Math.abs(a.left - b.left) <= 4 && Math.abs(a.top - b.top) <= 4
                && Math.abs(a.right - b.right) <= 4 && Math.abs(a.bottom - b.bottom) <= 4;
    }

    private static void prepareFreeform() {
        if (freeformPrepared) return;
        Shell.exec("settings put global enable_freeform_support 1; "
                + "settings put global force_resize_activity 1; "
                + "settings put global force_resizable_activities 1; "
                + "settings put secure force_resizable_activities 1", 2500);
        freeformPrepared = true;
    }

    private static String dump(Context ctx) {
        Shell.Result r = Shell.exec("dumpsys activity activities", 3000);
        return r.ok() ? r.out : "";
    }

    private static Task waitForTask(Context ctx, String pkg, int userId, long timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        long wait = 80;
        Task last = null;
        while (System.currentTimeMillis() < end) {
            last = findTask(dump(ctx), pkg, userId);
            if (last != null) return last;
            try {
                Thread.sleep(wait);
            } catch (InterruptedException ignored) {
            }
            wait = Math.min(300, wait + 60);
        }
        return last;
    }

    private static Task waitWindowedTask(Context ctx, String pkg, int userId, long timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        long wait = 80;
        while (System.currentTimeMillis() < end) {
            Task t = findTask(dump(ctx), pkg, userId);
            if (t != null) {
                markWindowedByBounds(ctx, t);
                if (t.windowed) return t;
            }
            try {
                Thread.sleep(wait);
            } catch (InterruptedException ignored) {
            }
            wait = Math.min(300, wait + 60);
        }
        return null;
    }

    private static boolean waitTaskWindowed(Context ctx, String pkg, int userId, int taskId, long timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        long wait = 80;
        while (System.currentTimeMillis() < end) {
            Task t = findTaskById(dump(ctx), taskId);
            if (t != null) {
                markWindowedByBounds(ctx, t);
                if (t.windowed) return true;
            }
            try {
                Thread.sleep(wait);
            } catch (InterruptedException ignored) {
            }
            wait = Math.min(300, wait + 60);
        }
        return false;
    }

    private static void markWindowedByBounds(Context ctx, Task t) {
        if (t == null || t.windowed || t.bounds == null) return;
        try {
            int[] ss = screenSize(ctx);
            float wr = t.bounds.width() / (float) ss[0];
            float hr = t.bounds.height() / (float) ss[1];
            if (Math.min(wr, hr) < 0.88f) t.windowed = true;
        } catch (Throwable ignored) {
        }
    }

    static final class Task {
        int id;
        String mode;
        boolean windowed;
        int userId;
        Rect bounds;
    }

    private static final Pattern MODE = Pattern.compile("(?:mWindowingMode|windowingMode|mode)=([\\w-]+)");
    private static final Pattern USER = Pattern.compile("(?:userId|U)=(\\d+)");
    private static final Pattern TASK_ID = Pattern.compile("#(\\d+)");
    private static final Pattern TASK_ID2 = Pattern.compile("(?:taskId|Task id)=(\\d+)");
    private static final Pattern BOUNDS = Pattern.compile(
            "mBounds=Rect\\((-?\\d+),\\s*(-?\\d+)\\s*-\\s*(-?\\d+),\\s*(-?\\d+)\\)");

    private static List<String> taskBlocks(String dump) {
        List<String> blocks = new ArrayList<>();
        if (dump == null) return blocks;
        StringBuilder cur = new StringBuilder();
        for (String line : dump.split("\n")) {
            boolean start = line.contains("Task{") || line.contains("RootTask{");
            if (start) {
                if (cur.length() > 0) blocks.add(cur.toString());
                cur.setLength(0);
            }
            if (start || cur.length() > 0) cur.append(line).append('\n');
        }
        if (cur.length() > 0) blocks.add(cur.toString());
        return blocks;
    }

    private static Task parseTask(String block) {
        String header = block;
        int nl = block.indexOf('\n');
        if (nl > 0) header = block.substring(0, nl);
        Matcher idm = TASK_ID.matcher(header);
        boolean foundId = idm.find();
        if (!foundId) {
            idm = TASK_ID2.matcher(header);
            foundId = idm.find();
        }
        if (!foundId) {
            idm = TASK_ID.matcher(block);
            foundId = idm.find();
        }
        if (!foundId) return null;
        Task t = new Task();
        t.id = Integer.parseInt(idm.group(1));
        Matcher mm = MODE.matcher(header);
        if (!mm.find()) mm = MODE.matcher(block);
        if (mm.find()) t.mode = mm.group(1);
        Matcher um = USER.matcher(header);
        if (um.find()) t.userId = Integer.parseInt(um.group(1));
        t.windowed = isWindowed(t.mode);
        Matcher bm = BOUNDS.matcher(block);
        if (bm.find()) {
            t.bounds = new Rect(Integer.parseInt(bm.group(1)), Integer.parseInt(bm.group(2)),
                    Integer.parseInt(bm.group(3)), Integer.parseInt(bm.group(4)));
        }
        return t;
    }

    private static boolean belongs(String block, Pattern pkgPattern) {
        String header = block;
        int nl = block.indexOf('\n');
        if (nl > 0) header = block.substring(0, nl);
        if (pkgPattern.matcher(header).find()) return true;
        for (String line : block.split("\n")) {
            if ((line.contains("realActivity=") || line.contains("packageName="))
                    && pkgPattern.matcher(line).find()) {
                return true;
            }
        }
        return false;
    }

    private static Task findTask(String dump, String pkg, int userId) {
        if (dump == null || dump.length() == 0) return null;
        Pattern pkgPattern = Pattern.compile("(?<![\\w.])" + Pattern.quote(pkg) + "(?![\\w.])");
        Task fallback = null;
        for (String block : taskBlocks(dump)) {
            if (!belongs(block, pkgPattern)) continue;
            Task t = parseTask(block);
            if (t == null) continue;
            if (t.userId == userId) return t;
            if (fallback == null) fallback = t;
        }
        return fallback;
    }

    private static Task findTaskById(String dump, int id) {
        if (dump == null) return null;
        for (String block : taskBlocks(dump)) {
            Task t = parseTask(block);
            if (t != null && t.id == id) return t;
        }
        return null;
    }

    private static boolean isWindowed(String mode) {
        if (mode == null) return false;
        if (mode.contains("freeform")) return true;
        try {
            return Integer.parseInt(mode) >= 5;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static int countFreeform(String dump) {
        if (dump == null) return 0;
        int count = 0;
        for (String block : taskBlocks(dump)) {
            int nl = block.indexOf('\n');
            String header = nl > 0 ? block.substring(0, nl) : block;
            Matcher m = MODE.matcher(header);
            if (m.find() && isWindowed(m.group(1))) count++;
        }
        return count;
    }

    private static Rect cascade(Context ctx, Rect base, int open) {
        int[] ss = screenSize(ctx);
        int sw = ss[0];
        int sh = ss[1];
        int idx = open % 5;
        float stepX = sw * 0.04f;
        float stepY = sh * 0.04f;
        boolean rightSide = base.centerX() > sw / 2;
        int x = base.left + Math.round((rightSide ? -1f : 1f) * stepX * idx);
        int y = base.top - Math.round(stepY * idx);
        int w = base.width();
        int h = base.height();
        x = Math.max(0, Math.min(sw - w, x));
        y = Math.max(0, Math.min(sh - h, y));
        return new Rect(x, y, x + w, y + h);
    }

    private static int[] screenSize(Context ctx) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
                if (wm != null) {
                    Rect b = wm.getCurrentWindowMetrics().getBounds();
                    if (b.width() > 0 && b.height() > 0) return new int[]{b.width(), b.height()};
                }
            }
        } catch (Throwable ignored) {
        }
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        return new int[]{dm.widthPixels, dm.heightPixels};
    }
}
