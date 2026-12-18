package com.ssq.flymewin.shell;

import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Bundle;
import android.view.InputDevice;
import android.view.MotionEvent;

import java.lang.reflect.Method;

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
