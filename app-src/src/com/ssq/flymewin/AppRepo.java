package com.ssq.flymewin;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.Charset;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Cached launcher app list, grouped by pinyin / latin initial. */
public final class AppRepo {
    public static final String LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ#";

    public static final class App {
        public String label;
        public String pkg;
        public String cls;
        public String initial;
        public Drawable icon;
        public Bitmap bitmap;
    }

    private final List<App> apps = new ArrayList<>();
    private final Map<String, App> byPkg = new HashMap<>();
    private final Map<String, List<App>> byInitial = new LinkedHashMap<>();
    private volatile boolean ready = false;

    public boolean isReady() {
        return ready;
    }

    /** Heavy; call on a background thread. */
    public void load(Context context) {
        PackageManager pm = context.getPackageManager();
        Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> list;
        try {
            list = pm.queryIntentActivities(intent, 0);
        } catch (Throwable t) {
            list = Collections.emptyList();
        }
        Map<String, App> found = new HashMap<>();
        float density = context.getResources().getDisplayMetrics().density;
        int iconPx = Math.max(48, Math.round(44f * density));
        String self = context.getPackageName();
        for (ResolveInfo ri : list) {
            try {
                if (ri.activityInfo == null || ri.activityInfo.applicationInfo == null) continue;
                String pkg = ri.activityInfo.packageName;
                if (self.equals(pkg)) continue;
                App a = new App();
                a.pkg = pkg;
                a.cls = ri.activityInfo.name;
                CharSequence cs = ri.loadLabel(pm);
                a.label = cs == null ? pkg : cs.toString().trim();
                if (a.label.length() == 0) a.label = pkg;
                a.initial = initialOf(a.label);
                a.icon = ri.loadIcon(pm);
                App old = found.get(pkg);
                if (old == null || a.label.length() > old.label.length()) found.put(pkg, a);
            } catch (Throwable ignored) {
            }
        }
        List<App> sorted = new ArrayList<>(found.values());
        final Collator collator = Collator.getInstance(Locale.CHINA);
        Collections.sort(sorted, new Comparator<App>() {
            @Override
            public int compare(App a, App b) {
                int c = collator.compare(a.label == null ? "" : a.label, b.label == null ? "" : b.label);
                if (c != 0) return c;
                return a.label.compareToIgnoreCase(b.label);
            }
        });
        synchronized (this) {
            apps.clear();
            byPkg.clear();
            byInitial.clear();
            for (int i = 0; i < LETTERS.length(); i++) byInitial.put(String.valueOf(LETTERS.charAt(i)), new ArrayList<App>());
            for (App a : sorted) {
                // Render icons once, off the UI thread, so the overlay never loads drawables while drawing.
                try {
                    Bitmap bmp = Bitmap.createBitmap(iconPx, iconPx, Bitmap.Config.ARGB_8888);
                    Canvas c = new Canvas(bmp);
                    Drawable d = a.icon;
                    d.setBounds(0, 0, iconPx, iconPx);
                    d.draw(c);
                    a.bitmap = bmp;
                    a.icon = null;
                } catch (Throwable ignored) {
                }
                apps.add(a);
                byPkg.put(a.pkg, a);
                List<App> group = byInitial.get(a.initial);
                if (group == null) {
                    group = new ArrayList<>();
                    byInitial.put(a.initial, group);
                }
                group.add(a);
            }
            ready = true;
        }
    }

    public synchronized List<App> all() {
        return new ArrayList<>(apps);
    }

    public synchronized App byPkg(String pkg) {
        return byPkg.get(pkg);
    }

    public synchronized List<App> byInitial(String letter) {
        List<App> l = byInitial.get(letter);
        return l == null ? Collections.<App>emptyList() : new ArrayList<>(l);
    }

    public synchronized int countByInitial(String letter) {
        List<App> l = byInitial.get(letter);
        return l == null ? 0 : l.size();
    }

    public synchronized String appsJson() {
        JSONArray arr = new JSONArray();
        for (App a : apps) {
            try {
                JSONObject o = new JSONObject();
                o.put("label", a.label);
                o.put("pkg", a.pkg);
                o.put("cls", a.cls);
                o.put("initial", a.initial);
                arr.put(o);
            } catch (Throwable ignored) {
            }
        }
        return arr.toString();
    }

    /** First letter of an app label: english letters, or GB2312 pinyin initial for Chinese. */
    public static String initialOf(String name) {
        if (name == null) return "#";
        for (int i = 0; i < name.length(); i++) {
            char ch = name.charAt(i);
            if (ch >= 'a' && ch <= 'z') return String.valueOf((char) (ch - 32));
            if (ch >= 'A' && ch <= 'Z') return String.valueOf(ch);
            if (Character.isDigit(ch)) return "#";
            if (ch >= 0x4E00 && ch <= 0x9FFF) {
                String py = pinyinInitial(ch);
                if (py != null) return py;
            }
        }
        return "#";
    }

    private static final int[] PY_AREA = {
            1601, 1637, 1833, 2078, 2274, 2302, 2433, 2594,
            2787, 3106, 3212, 3472, 3635, 3722, 3730, 3858,
            4027, 4086, 4390, 4558, 4684, 4925, 5249, 5590
    };
    private static final String PY_LETTERS = "abcdefghjklmnopqrstwxyz";

    private static String pinyinInitial(char ch) {
        try {
            byte[] b = String.valueOf(ch).getBytes(Charset.forName("GBK"));
            if (b.length < 2) return null;
            int high = b[0] & 0xFF;
            int low = b[1] & 0xFF;
            if (high < 0xB0 || high > 0xD7) return null;
            int code = (high - 160) * 100 + (low - 160);
            if (code < PY_AREA[0] || code >= PY_AREA[PY_AREA.length - 1]) return null;
            for (int i = 0; i < PY_AREA.length - 1; i++) {
                if (code >= PY_AREA[i] && code < PY_AREA[i + 1]) {
                    return String.valueOf(PY_LETTERS.charAt(i)).toUpperCase(Locale.ROOT);
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }
}
