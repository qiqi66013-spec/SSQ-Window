package com.ssq.flymewin.shell;

import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Bundle;
import android.view.InputDevice;
import android.view.MotionEvent;

import java.io.RandomAccessFile;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * Small-window helper, executed by app_process as root:
 *   start <pkg> <cls> <userId> <windowingMode> <l,t,r,b> [multi]
 *   promote <taskId> <windowingMode> <l,t,r,b>
 *   windowing <taskId> <mode>
 *   resize <taskId> <l,t,r,b>
 *   refocus <taskId> <mode> <l,t,r,b>
 *
 * Uses only reflection, no Context. Prints OK/ERR and exits with 0/2.
 */
public final class AtmCli {
    private static final String ATM = "android.app.ActivityTaskManager";
    private static final String IFACE = "android.app.IActivityTaskManager";
    private static final String RECT = "android.graphics.Rect";
    private static final String BINDER = "android.os.IBinder";
    private static final String KEY_WINDOWING_MODE = "android.activity.windowingMode";
    private static final String KEY_LAUNCH_BOUNDS = "android:activity.launchBounds";
    private static final String KEY_BAL_MODE = "android.activity.pendingIntentBackgroundActivityStartMode";

    private AtmCli() {
    }

    public static void main(String[] args) {
        String out;
        int code;
        try {
            out = run(args);
            code = out.startsWith("OK") ? 0 : 2;
        } catch (Throwable t) {
            out = "ERR " + t.getClass().getSimpleName() + ": " + message(t);
            code = 1;
        }
        System.out.println(out);
        System.out.flush();
        System.exit(code);
    }

    private static String run(String[] a) throws Exception {
        if (a.length < 2) {
            return "ERR usage";
        }
        String op = a[0];
        Object atm = service();
        if (atm == null) {
            return "ERR activity_task service unavailable";
        }
        if ("start".equals(op)) {
            if (a.length < 6) return "ERR start needs pkg cls userId mode rect";
            String pkg = a[1];
            String cls = a[2];
            int userId = Integer.parseInt(a[3]);
            int mode = Integer.parseInt(a[4]);
            Rect rect = parseRect(a[5]);
            boolean multi = a.length > 6 && ("1".equals(a[6]) || "multi".equals(a[6]));
            Object ret = startAsUser(atm, pkg, cls, userId, mode, rect, multi);
            if (ret instanceof Integer && ((Integer) ret) < 0) {
                return "ERR start ret=" + ret;
            }
            return "OK start taskMode=" + mode + (ret == null ? "" : " ret=" + ret);
        }
        if ("promote".equals(op)) {
            if (a.length < 3) return "ERR promote needs taskId mode rect";
            int taskId = Integer.parseInt(a[1]);
            int mode = Integer.parseInt(a[2]);
            Rect rect = a.length > 3 ? parseRect(a[3]) : null;
            boolean ok = promote(atm, taskId, mode, rect);
            if (!ok) return "ERR promote failed task=" + taskId;
            return "OK promote task=" + taskId + " mode=" + mode;
        }
        if ("windowing".equals(op)) {
            if (a.length < 3) return "ERR windowing needs taskId mode";
            int taskId = Integer.parseInt(a[1]);
            int mode = Integer.parseInt(a[2]);
            if (!setTaskWindowingMode(atm, taskId, mode)) {
                return "ERR no setTaskWindowingMode";
            }
            return "OK windowing task=" + taskId + " mode=" + mode;
        }
        if ("resize".equals(op)) {
            if (a.length < 3) return "ERR resize needs taskId rect";
            int taskId = Integer.parseInt(a[1]);
            Rect rect = parseRect(a[2]);
            markResizeable(atm, taskId);
            resizeTask(atm, taskId, rect);
            return "OK resize task=" + taskId + " rect=" + a[2];
        }
        if ("swipe".equals(op)) {
            if (a.length < 5) return "ERR swipe needs x1 y1 x2 y2 [durationMs] [holdMs]";
            int x1 = Integer.parseInt(a[1]);
            int y1 = Integer.parseInt(a[2]);
            int x2 = Integer.parseInt(a[3]);
            int y2 = Integer.parseInt(a[4]);
            long dur = a.length > 5 ? Long.parseLong(a[5]) : 50;
            long hold = a.length > 6 ? Long.parseLong(a[6]) : 0;
            String se = injectSwipe(x1, y1, x2, y2, dur, hold);
            if (se != null) return "ERR swipe " + se;
            return "OK swipe";
        }
        if ("rawpath".equals(op)) {
            // rawpath <dev> <durationMs> <rawX1> <rawY1> <rawX2> <rawY2> ...
            if (a.length < 6) return "ERR rawpath needs dev durationMs x1 y1 x2 y2 ...";
            String dev = a[1];
            long dur;
            try { dur = Long.parseLong(a[2]); } catch (Throwable t) { return "ERR bad duration"; }
            List<int[]> pts = new ArrayList<>();
            for (int i = 3; i + 1 < a.length; i += 2) {
                try {
                    pts.add(new int[]{Integer.parseInt(a[i]), Integer.parseInt(a[i + 1])});
                } catch (Throwable t) {
                    return "ERR bad point";
                }
            }
            if (pts.size() < 2) return "ERR rawpath needs at least 2 points";
            String se = injectRawPath(dev, pts, dur);
            if (se != null) return "ERR rawpath " + se;
            return "OK rawpath " + pts.size();
        }
        if ("path".equals(op)) {
            if (a.length < 5) return "ERR path needs durationMs x1 y1 x2 y2 ...";
            long dur;
            try { dur = Long.parseLong(a[1]); } catch (Throwable t) { return "ERR bad duration"; }
            List<int[]> pts = new ArrayList<>();
            for (int i = 2; i + 1 < a.length; i += 2) {
                try {
                    pts.add(new int[]{Integer.parseInt(a[i]), Integer.parseInt(a[i + 1])});
                } catch (Throwable t) {
                    return "ERR bad point";
                }
            }
            if (pts.size() < 2) return "ERR path needs at least 2 points";
            String se = injectPath(pts, dur);
            if (se != null) return "ERR path " + se;
            return "OK path " + pts.size();
        }
        if ("tap".equals(op)) {
            if (a.length < 3) return "ERR tap needs x y";
            int x = Integer.parseInt(a[1]);
            int y = Integer.parseInt(a[2]);
            if (!injectTap(x, y)) return "ERR tap failed";
            return "OK tap " + x + "," + y;
        }
        if ("refocus".equals(op)) {
            if (a.length < 2) return "ERR refocus needs taskId";
            int taskId = Integer.parseInt(a[1]);
            boolean ok = refocus(atm, taskId);
            if (a.length >= 4) {
                try {
                    markResizeable(atm, taskId);
                    resizeTask(atm, taskId, parseRect(a[3]));
                } catch (Throwable ignored) {
                }
            }
            return ok ? "OK refocus task=" + taskId : "ERR refocus failed";
        }
        return "ERR unknown op " + op;
    }

    private static boolean injectTap(int x, int y) {
        try {
            Class<?> imCls = Class.forName("android.hardware.input.InputManager");
            Method getInstance = imCls.getDeclaredMethod("getInstance");
            getInstance.setAccessible(true);
            Object im = getInstance.invoke(null);
            if (im == null) return false;
            long now = android.os.SystemClock.uptimeMillis();
            MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0);
            MotionEvent up = MotionEvent.obtain(now, now + 60, MotionEvent.ACTION_UP, x, y, 0);
            down.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            up.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            Method inject = imCls.getDeclaredMethod("injectInputEvent",
                    Class.forName("android.view.InputEvent"), int.class);
            inject.setAccessible(true);
            inject.invoke(im, down, 0);
            inject.invoke(im, up, 0);
            down.recycle();
            up.recycle();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static String injectSwipe(int x1, int y1, int x2, int y2, long durationMs, long holdMs) {
        try {
            Class<?> imCls = Class.forName("android.hardware.input.InputManager");
            Method getInstance = imCls.getDeclaredMethod("getInstance");
            getInstance.setAccessible(true);
            Object im = getInstance.invoke(null);
            if (im == null) return "no_instance";
            Method inject = null;
            for (Method m : imCls.getMethods()) {
                if ("injectInputEvent".equals(m.getName())) {
                    Class<?>[] ps = m.getParameterTypes();
                    if (ps.length >= 1 && ps[0].getName().equals("android.view.InputEvent")) { inject = m; break; }
                }
            }
            if (inject == null) return "no_inject_method";
            inject.setAccessible(true);
            long downTime = android.os.SystemClock.uptimeMillis();
            MotionEvent down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x1, y1, 0);
            down.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            inject.invoke(im, down, 0);
            down.recycle();
            long dur = Math.max(16, durationMs);
            int steps = Math.max(4, (int) (dur / 8));
            for (int i = 1; i <= steps; i++) {
                android.os.SystemClock.sleep(8);
                float f = i / (float) steps;
                MotionEvent mv = MotionEvent.obtain(downTime, android.os.SystemClock.uptimeMillis(),
                        MotionEvent.ACTION_MOVE, x1 + (x2 - x1) * f, y1 + (y2 - y1) * f, 0);
                mv.setSource(InputDevice.SOURCE_TOUCHSCREEN);
                inject.invoke(im, mv, 0);
                mv.recycle();
            }
            if (holdMs > 0) {
                android.os.SystemClock.sleep(holdMs);
                MotionEvent hold = MotionEvent.obtain(downTime, android.os.SystemClock.uptimeMillis(),
                        MotionEvent.ACTION_MOVE, x2, y2, 0);
                hold.setSource(InputDevice.SOURCE_TOUCHSCREEN);
                inject.invoke(im, hold, 0);
                hold.recycle();
            }
            MotionEvent up = MotionEvent.obtain(downTime, android.os.SystemClock.uptimeMillis(),
                    MotionEvent.ACTION_UP, x2, y2, 0);
            up.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            inject.invoke(im, up, 0);
            up.recycle();
            return null;
        } catch (Throwable t) {
            return t.getClass().getSimpleName() + ":" + t.getMessage();
        }
    }

    private static String injectPath(List<int[]> pts, long durationMs) {
        try {
            Class<?> imCls = Class.forName("android.hardware.input.InputManager");
            Method getInstance = imCls.getDeclaredMethod("getInstance");
            getInstance.setAccessible(true);
            Object im = getInstance.invoke(null);
            if (im == null) return "no_instance";
            Method inject = null;
            for (Method m : imCls.getMethods()) {
                if ("injectInputEvent".equals(m.getName())) {
                    Class<?>[] ps = m.getParameterTypes();
                    if (ps.length >= 1 && ps[0].getName().equals("android.view.InputEvent")) { inject = m; break; }
                }
            }
            if (inject == null) return "no_inject_method";
            inject.setAccessible(true);
            int n = pts.size();
            float[] acc = new float[n];
            float total = 0f;
            for (int i = 1; i < n; i++) {
                total += (float) Math.hypot(pts.get(i)[0] - pts.get(i - 1)[0], pts.get(i)[1] - pts.get(i - 1)[1]);
                acc[i] = total;
            }
            if (total < 1f) return "zero_length";
            long downTime = android.os.SystemClock.uptimeMillis();
            int x0 = pts.get(0)[0], y0 = pts.get(0)[1];
            MotionEvent down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x0, y0, 0);
            down.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            inject.invoke(im, down, 0);
            down.recycle();
            long dur = Math.max(16, durationMs);
            int steps = Math.max(4, Math.min(800, (int) (dur / 8)));
            int seg = 1;
            for (int s = 1; s <= steps; s++) {
                android.os.SystemClock.sleep(8);
                float target = total * (s / (float) steps);
                while (seg < n - 1 && acc[seg] < target) seg++;
                int x1 = pts.get(seg - 1)[0], y1 = pts.get(seg - 1)[1];
                int x2 = pts.get(seg)[0], y2 = pts.get(seg)[1];
                float prev = acc[seg - 1], cur = acc[seg];
                float f = cur > prev ? (target - prev) / (cur - prev) : 1f;
                f = Math.max(0f, Math.min(1f, f));
                float mx = x1 + (x2 - x1) * f, my = y1 + (y2 - y1) * f;
                MotionEvent mv = MotionEvent.obtain(downTime, android.os.SystemClock.uptimeMillis(),
                        MotionEvent.ACTION_MOVE, mx, my, 0);
                mv.setSource(InputDevice.SOURCE_TOUCHSCREEN);
                inject.invoke(im, mv, 0);
                mv.recycle();
            }
            int ex = pts.get(n - 1)[0], ey = pts.get(n - 1)[1];
            MotionEvent up = MotionEvent.obtain(downTime, android.os.SystemClock.uptimeMillis(),
                    MotionEvent.ACTION_UP, ex, ey, 0);
            up.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            inject.invoke(im, up, 0);
            up.recycle();
            return null;
        } catch (Throwable t) {
            return t.getClass().getSimpleName() + ": " + t.getMessage();
        }
    }

    private static byte[] rawEvent(short type, short code, int value) {
        byte[] b = new byte[24];
        ByteBuffer bb = ByteBuffer.wrap(b);
        bb.order(ByteOrder.LITTLE_ENDIAN);
        bb.putLong(0L); // tv_sec
        bb.putLong(0L); // tv_usec
        bb.putShort(type);
        bb.putShort(code);
        bb.putInt(value);
        return b;
    }

    private static void rawAbs(RandomAccessFile raf, int code, int value) throws Exception {
        raf.write(rawEvent((short) 3, (short) code, value));
    }

    private static void rawSyn(RandomAccessFile raf) throws Exception {
        raf.write(rawEvent((short) 0, (short) 0, 0));
    }

    private static String injectRawPath(String dev, List<int[]> pts, long durationMs) {
        RandomAccessFile raf = null;
        try {
            int n = pts.size();
            raf = new RandomAccessFile(dev, "rw");
            int id = (int) (System.currentTimeMillis() & 0x7fff) + 1;
            rawAbs(raf, 0x2f, 0); // ABS_MT_SLOT
            rawAbs(raf, 0x39, id); // ABS_MT_TRACKING_ID
            rawAbs(raf, 0x35, pts.get(0)[0]); // ABS_MT_POSITION_X
            rawAbs(raf, 0x36, pts.get(0)[1]); // ABS_MT_POSITION_Y
            raf.write(rawEvent((short) 1, (short) 0x14a, 1)); // EV_KEY BTN_TOUCH DOWN
            rawSyn(raf);
            long dur = Math.max(24, durationMs);
            float[] acc = new float[n];
            float total = 0f;
            for (int i = 1; i < n; i++) {
                total += (float) Math.hypot(pts.get(i)[0] - pts.get(i - 1)[0], pts.get(i)[1] - pts.get(i - 1)[1]);
                acc[i] = total;
            }
            if (total < 1f) {
                rawAbs(raf, 0x39, -1);
                raf.write(rawEvent((short) 1, (short) 0x14a, 0));
                rawSyn(raf);
                return null;
            }
            long start = android.os.SystemClock.uptimeMillis();
            int steps = Math.max(4, Math.min(800, (int) (dur / 8)));
            int seg = 1;
            for (int s = 1; s <= steps; s++) {
                long targetTime = start + Math.round(dur * (s / (float) steps));
                long now = android.os.SystemClock.uptimeMillis();
                if (targetTime > now) android.os.SystemClock.sleep(targetTime - now);
                float target = total * (s / (float) steps);
                while (seg < n - 1 && acc[seg] < target) seg++;
                int x1 = pts.get(seg - 1)[0], y1 = pts.get(seg - 1)[1];
                int x2 = pts.get(seg)[0], y2 = pts.get(seg)[1];
                float prev = acc[seg - 1], cur = acc[seg];
                float f = cur > prev ? (target - prev) / (cur - prev) : 1f;
                f = Math.max(0f, Math.min(1f, f));
                rawAbs(raf, 0x35, Math.round(x1 + (x2 - x1) * f));
                rawAbs(raf, 0x36, Math.round(y1 + (y2 - y1) * f));
                rawSyn(raf);
            }
            long end = start + dur;
            long now2 = android.os.SystemClock.uptimeMillis();
            if (end > now2) android.os.SystemClock.sleep(end - now2);
            rawAbs(raf, 0x39, -1); // tracking id up
            raf.write(rawEvent((short) 1, (short) 0x14a, 0)); // BTN_TOUCH UP
            rawSyn(raf);
            return null;
        } catch (Throwable t) {
            return t.getClass().getSimpleName() + ": " + t.getMessage();
        } finally {
            if (raf != null) {
                try { raf.close(); } catch (Throwable ignored) { }
            }
        }
    }

    private static Rect parseRect(String s) {
        String[] p = s.split(",");
        if (p.length != 4) throw new IllegalArgumentException("rect needs l,t,r,b");
        return new Rect(Integer.parseInt(p[0].trim()), Integer.parseInt(p[1].trim()),
                Integer.parseInt(p[2].trim()), Integer.parseInt(p[3].trim()));
    }

    private static Object service() throws Exception {
        try {
            Method m = Class.forName(ATM).getDeclaredMethod("getService");
            m.setAccessible(true);
            Object svc = m.invoke(null);
            if (svc != null) return svc;
        } catch (Throwable ignored) {
        }
        Class<?> sm = Class.forName("android.os.ServiceManager");
        Method get = sm.getDeclaredMethod("getService", String.class);
        get.setAccessible(true);
        Object binder = get.invoke(null, "activity_task");
        if (binder == null) return null;
        Class<?> stub = Class.forName(IFACE + "$Stub");
        Method asInterface = stub.getDeclaredMethod("asInterface", Class.forName(BINDER));
        asInterface.setAccessible(true);
        return asInterface.invoke(null, binder);
    }

    private static Object startAsUser(Object atm, String pkg, String cls, int userId, int mode,
                                      Rect rect, boolean multi) throws Exception {
        Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_LAUNCHER);
        intent.setComponent(new ComponentName(pkg, cls));
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                | Intent.FLAG_ACTIVITY_NO_ANIMATION
                | (multi ? Intent.FLAG_ACTIVITY_MULTIPLE_TASK : 0));
        Bundle bundle = new Bundle();
        bundle.putInt(KEY_WINDOWING_MODE, mode);
        if (rect != null) bundle.putParcelable(KEY_LAUNCH_BOUNDS, rect);
        bundle.putInt(KEY_BAL_MODE, 1);
        if (mode == 100) bundle.putInt("android:activity.mZoomLaunchFlags", 4);
        // Xiaomi needs a dedicated launch stack for floating windows when using some ROMs.
        if (mode == 5) {
            // harmless on other ROMs; the key is ignored unless the ROM knows it
            try {
                String brand = String.valueOf(Class.forName("android.os.SystemProperties")
                        .getMethod("get", String.class).invoke(null, "ro.product.brand"));
                if (brand != null && (brand.toLowerCase().contains("xiaomi")
                        || brand.toLowerCase().contains("redmi") || brand.toLowerCase().contains("poco"))) {
                    bundle.putInt("android:activity.launchStackId", 2);
                }
            } catch (Throwable ignored) {
            }
        }
        Method m = null;
        for (Method cand : Class.forName(IFACE).getMethods()) {
            if ("startActivityAsUser".equals(cand.getName()) && cand.getParameterTypes().length >= 10) {
                if (m == null || cand.getParameterTypes().length > m.getParameterTypes().length) m = cand;
            }
        }
        if (m == null) throw new NoSuchMethodException("startActivityAsUser");
        Class<?>[] ps = m.getParameterTypes();
        Object[] args = new Object[ps.length];
        int bundleIndex = -1;
        boolean firstString = false;
        for (int i = 0; i < ps.length; i++) {
            if (ps[i] == Intent.class) {
                args[i] = intent;
            } else if (ps[i] == Bundle.class) {
                args[i] = bundle;
                bundleIndex = i;
            } else if (ps[i] == String.class) {
                if (!firstString) {
                    firstString = true;
                    args[i] = "com.android.shell";
                }
            } else if (ps[i] == int.class) {
                args[i] = 0;
            } else if (ps[i] == boolean.class) {
                args[i] = false;
            } else if (ps[i] == long.class) {
                args[i] = 0L;
            } else if (ps[i].isPrimitive()) {
                args[i] = 0;
            }
        }
        int userIdIndex = -1;
        if (bundleIndex >= 0 && bundleIndex + 1 < ps.length && ps[bundleIndex + 1] == int.class) {
            userIdIndex = bundleIndex + 1;
        } else if (ps.length > 0 && ps[ps.length - 1] == int.class) {
            userIdIndex = ps.length - 1;
        }
        if (userIdIndex >= 0) args[userIdIndex] = userId;
        m.setAccessible(true);
        return m.invoke(atm, args);
    }

    private static boolean setTaskWindowingMode(Object atm, int taskId, int mode) {
        try {
            Method m = Class.forName(IFACE).getMethod("setTaskWindowingMode", int.class, int.class, boolean.class);
            m.setAccessible(true);
            m.invoke(atm, taskId, mode, Boolean.TRUE);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Convert an existing task in place; startActivityFromRecents is the AOSP recents freeform path. */
    private static boolean promote(Object atm, int taskId, int mode, Rect rect) {
        boolean attempted = false;
        if (setTaskWindowingMode(atm, taskId, mode)) {
            attempted = true;
        } else {
            try {
                Bundle b = new Bundle();
                b.putInt(KEY_WINDOWING_MODE, mode);
                if (rect != null) b.putParcelable(KEY_LAUNCH_BOUNDS, rect);
                b.putInt(KEY_BAL_MODE, 1);
                if (mode == 100) b.putInt("android:activity.mZoomLaunchFlags", 4);
                Method m = Class.forName(IFACE).getMethod("startActivityFromRecents", int.class, Bundle.class);
                m.setAccessible(true);
                Object ret = m.invoke(atm, taskId, b);
                if (ret instanceof Integer && ((Integer) ret) < 0) return false;
                attempted = true;
            } catch (Throwable t) {
                return false;
            }
        }
        if (!attempted) return false;
        markResizeable(atm, taskId);
        if (rect != null) {
            try {
                resizeTask(atm, taskId, rect);
            } catch (Throwable ignored) {
            }
        }
        try {
            refocus(atm, taskId);
        } catch (Throwable ignored) {
        }
        return true;
    }

    private static void markResizeable(Object atm, int taskId) {
        try {
            Method m = Class.forName(IFACE).getMethod("setTaskResizeable", int.class, int.class);
            m.setAccessible(true);
            m.invoke(atm, taskId, 2);
        } catch (Throwable ignored) {
        }
    }

    private static void resizeTask(Object atm, int taskId, Rect rect) throws Exception {
        Class<?> rectCls = Class.forName(RECT);
        Method use = null;
        for (Method m : Class.forName(IFACE).getMethods()) {
            if (!"resizeTask".equals(m.getName())) continue;
            Class<?>[] ps = m.getParameterTypes();
            if (ps.length < 3 || ps[0] != int.class || ps[2] != int.class) continue;
            if (!ps[1].isAssignableFrom(rectCls)) continue;
            if (use == null || ps.length < use.getParameterTypes().length) use = m;
        }
        if (use == null) throw new NoSuchMethodException("resizeTask");
        Class<?>[] ps = use.getParameterTypes();
        Object[] vals = new Object[ps.length];
        vals[0] = taskId;
        vals[1] = rect;
        for (int i = 2; i < ps.length; i++) {
            if (ps[i] == boolean.class) vals[i] = Boolean.FALSE;
            else vals[i] = 0;
        }
        use.setAccessible(true);
        use.invoke(atm, vals);
    }

    private static boolean refocus(Object atm, int taskId) {
        try {
            Method m = Class.forName(IFACE).getMethod("setFocusedTask", int.class);
            m.setAccessible(true);
            m.invoke(atm, taskId);
            return true;
        } catch (Throwable ignored) {
        }
        try {
            Method m = null;
            for (Method cand : Class.forName(IFACE).getMethods()) {
                if ("moveTaskToFront".equals(cand.getName())) {
                    if (m == null || cand.getParameterTypes().length < m.getParameterTypes().length) m = cand;
                }
            }
            if (m == null) return false;
            Class<?>[] ps = m.getParameterTypes();
            Object[] args = new Object[ps.length];
            for (int i = 0; i < ps.length; i++) {
                if (ps[i] == int.class) args[i] = (i > 0 ? 0 : 0);
                else if (ps[i] == String.class) args[i] = "com.android.shell";
                else if (ps[i] == boolean.class) args[i] = false;
                else args[i] = null;
            }
            // The task id is the only int that is not a flag; locate it by position after callingPackage.
            int ints = 0;
            for (int i = 0; i < ps.length; i++) {
                if (ps[i] == int.class) {
                    args[i] = (ints == 0) ? taskId : 0;
                    ints++;
                }
            }
            m.setAccessible(true);
            m.invoke(atm, args);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static String message(Throwable t) {
        Throwable cur = t;
        while (cur.getCause() != null && cur.getCause() != cur) cur = cur.getCause();
        String msg = cur.getMessage();
        return msg == null ? cur.getClass().getName() : msg;
    }
}
