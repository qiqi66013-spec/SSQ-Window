package com.ssq.flymewin;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Small-window settings, shared with the module WebUI as JSON. */
public final class Config {
    public static final String PREFS = "flymewin";
    public static final String KEY_JSON = "config";

    public static final int ACTION_FAN = 0;
    public static final int ACTION_LETTERS = 1;
    public static final int ACTION_NONE = 2;

    public boolean triggerLeft = true;
    public boolean triggerRight = true;
    public float hotWidth = 56f;     // dp (legacy)
    public float hotHeight = 80f;    // dp (legacy)
    public float hotSize = 64f;      // dp, diameter of the circular hot zone
    public float hotW = 64f;         // dp, width for non-circle hot zone styles
    public float hotH = 64f;         // dp, height for non-circle hot zone styles
    public String hotStyle = "circle"; // circle / arc / pill / roundrect
    public boolean hotHidden = false;
    public String hotImage = "";     // base64 JPEG/PNG shown as the hot-zone background
    public float inset = 4f;         // dp from screen edge (legacy; hotX/hotY take priority)
    public float hotX = 4f;          // dp from the active corner's side, min -10
    public float hotY = 0f;          // dp from the bottom edge (0 = flush with screen bottom)
    public String hotColor = "#FFFFFF";
    public float activation = 24f;   // dp swipe distance before a gesture starts
    public int hotResponseMs = 500; // hold/swipe time required before the hot zone reacts
    public boolean hotResponseEnabled = true; // enable/disable the response delay
    public String launchAnim = "beam"; // none / beam / ripple / flash
    public float hintAlpha = 0.16f;  // corner glow
    public int diagAction = ACTION_FAN;
    public int upAction = ACTION_LETTERS;
    public int tapAction = ACTION_NONE;
    public boolean haptic = true;
    public int hapticStrength = 128; // vibration amplitude 1..255
    public boolean gameBlock = false; // disable hot zone while a game is in the foreground
    public boolean tripleTap = true;  // triple tap on the hot zone toggles gestures
    public float animScale = 1f;
    public float winW = 55f;         // percent of screen width
    public float winH = 40f;         // percent of screen height
    public float winMarginX = 32f;   // dp
    public float winMarginY = 120f;  // dp
    public float letterX = 0f;       // dp from the active side (0 = flush with screen edge)
    public float letterY = 12f;      // percent of screen height (top of the rail)
    public float letterSize = 20f;   // sp
    public float letterSpacing = 2f; // dp
    public int letterWeight = 500;   // font weight 100..900
    public String letterFont = "sans-serif"; // Android typeface family
    public float letterW = 44f;      // dp, 0 = auto
    public float letterH = 70f;      // percent of screen height, 0 = auto
    public String letterBgColor = "#1A1E28";
    public float letterBgAlpha = 84f; // percent, 0 = fully transparent
    public String letterBgImage = ""; // base64 image, optional
    public String letterColor = "#FFFFFF";
    public boolean letterAutoContrast = true;
    public float fanRadius = 180f;    // dp from the corner to fan icons
    public float summonBlur = 22f;    // dp backdrop blur while the hub is summoned (0..60)
    public int summonOpacity = 62;    // 0..100, maps to the backdrop dim strength
    public int hubOpacity = 100;      // 20..100, opacity of the hub controls
    public int panelOpacity = 96;     // 20..100, opacity of panel/preview cards
    public float fontScale = 1f;      // 0.75..1.5, scales hub/panel text
    public int dragSpring = 65;       // 0..100, drag lag + rebound strength
    public boolean hotPressAnim = true; // corner press/ripple animation
    public boolean autoStart = true;
    public boolean autoUpdate = false;
    public final List<Preset> presets = new ArrayList<>();

    public static final class Preset {
        public String name = "";
        public String pkg = "";
        public boolean anchor = true;
        public float x = 8f;
        public float y = 35f;
        public float w = 0f; // 0 -> global winW
        public float h = 0f; // 0 -> global winH
        public boolean locked = false; // locked = always exact configured position (no fair offset)
        public boolean forceStop = false; // force-stop the app before opening it from the fan
    }

    public Config() {
    }

    public static Config load(Context context) {
        SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String json = sp.getString(KEY_JSON, "");
        Config c = fromJson(json);
        if (json == null || json.length() == 0) {
            c.addDefaultPresets();
        }
        return c;
    }

    public static Config fromJson(String json) {
        Config c = new Config();
        if (json == null || json.trim().length() == 0) return c;
        try {
            JSONObject o = new JSONObject(json);
            c.triggerLeft = o.optBoolean("triggerLeft", c.triggerLeft);
            c.triggerRight = o.optBoolean("triggerRight", c.triggerRight);
            c.hotWidth = clamp(o.optDouble("hotWidth", c.hotWidth), 28f, 140f);
            c.hotHeight = clamp(o.optDouble("hotHeight", c.hotHeight), 36f, 260f);
            c.hotSize = clamp(o.optDouble("hotSize", Math.max(c.hotWidth, c.hotHeight)), 28f, 300f);
            c.hotW = clamp(o.optDouble("hotW", o.optDouble("hotWidth", 64)), 28f, 300f);
            c.hotH = clamp(o.optDouble("hotH", o.optDouble("hotHeight", 64)), 28f, 300f);
            c.hotStyle = styleOf(o.optString("hotStyle", "circle"));
            c.hotHidden = o.optBoolean("hotHidden", false);
            c.hotImage = o.optString("hotImage", "");
            if (c.hotImage != null && c.hotImage.length() > 300000) c.hotImage = "";
            c.inset = clamp(o.optDouble("inset", c.inset), 0f, 200f);
            c.hotX = clamp(o.optDouble("hotX", c.inset), -10f, 300f);
            c.hotY = clamp(o.optDouble("hotY", 0), 0f, 300f);
            c.hotColor = normalizeColor(o.optString("hotColor", c.hotColor));
            c.activation = clamp(o.optDouble("activation", c.activation), 10f, 80f);
            c.hotResponseMs = (int) clamp(o.optInt("hotResponseMs", c.hotResponseMs), 0f, 5000f);
            c.hotResponseEnabled = o.optBoolean("hotResponseEnabled", true);
            c.launchAnim = animOf(o.optString("launchAnim", c.launchAnim));
            c.hintAlpha = clamp(o.optDouble("hintAlpha", c.hintAlpha), 0f, 0.6f);
            c.diagAction = actionOf(o.optString("diagAction", "fan"));
            c.upAction = actionOf(o.optString("upAction", "letters"));
            c.tapAction = ACTION_NONE;
            c.haptic = o.optBoolean("haptic", c.haptic);
            c.hapticStrength = (int) clamp(o.optInt("hapticStrength", c.hapticStrength), 1f, 255f);
            c.gameBlock = o.optBoolean("gameBlock", false);
            c.tripleTap = o.optBoolean("tripleTap", true);
            c.animScale = clamp(o.optDouble("animScale", c.animScale), 0.4f, 2f);
            c.winW = clamp(o.optDouble("winW", c.winW), 25f, 95f);
            c.winH = clamp(o.optDouble("winH", c.winH), 20f, 90f);
            c.winMarginX = clamp(o.optDouble("winMarginX", c.winMarginX), 0f, 100f);
            c.winMarginY = clamp(o.optDouble("winMarginY", c.winMarginY), 0f, 170f);
            // Migrate the old default geometry once so existing configs get the new
            // lower-right, taller window shown in the reference screenshot.
            if (Math.abs(c.winW - 62f) < 0.01f && Math.abs(c.winH - 45f) < 0.01f
                    && Math.abs(c.winMarginX - 8f) < 0.01f && Math.abs(c.winMarginY - 8f) < 0.01f) {
                c.winW = 55f;
                c.winH = 40f;
                c.winMarginX = 32f;
                c.winMarginY = 120f;
            }
            c.letterX = clamp(o.optDouble("letterX", c.letterX), 0f, 80f);
            if (c.letterX <= 6f) c.letterX = 0f; // keep the rail/blue highlight on the screen edge
            c.letterY = clamp(o.optDouble("letterY", c.letterY), 0f, 86f);
            c.letterSize = clamp(o.optDouble("letterSize", c.letterSize), 10f, 40f);
            c.letterSpacing = clamp(o.optDouble("letterSpacing", c.letterSpacing), 0f, 16f);
            c.letterWeight = (int) clamp(o.optInt("letterWeight", c.letterWeight), 100f, 900f);
            c.letterFont = fontOf(o.optString("letterFont", c.letterFont));
            c.letterW = clamp(o.optDouble("letterW", c.letterW), 0f, 160f);
            c.letterH = clamp(o.optDouble("letterH", c.letterH), 10f, 95f);
            c.letterBgColor = normalizeColor(o.optString("letterBgColor", c.letterBgColor));
            c.letterBgAlpha = clamp(o.optDouble("letterBgAlpha", c.letterBgAlpha), 0f, 100f);
            c.letterBgImage = o.optString("letterBgImage", "");
            if (c.letterBgImage != null && c.letterBgImage.length() > 300000) c.letterBgImage = "";
            c.letterColor = normalizeColor(o.optString("letterColor", c.letterColor));
            c.letterAutoContrast = o.optBoolean("letterAutoContrast", true);
            c.fanRadius = clamp(o.optDouble("fanRadius", c.fanRadius), 60f, 420f);
            c.summonBlur = clamp(o.optDouble("summonBlur", c.summonBlur), 0f, 60f);
            c.summonOpacity = (int) clamp(o.optInt("summonOpacity", c.summonOpacity), 0f, 100f);
            c.hubOpacity = (int) clamp(o.optInt("hubOpacity", c.hubOpacity), 20f, 100f);
            c.panelOpacity = (int) clamp(o.optInt("panelOpacity", c.panelOpacity), 20f, 100f);
            c.fontScale = clamp(o.optDouble("fontScale", c.fontScale), 0.75f, 1.5f);
            c.dragSpring = (int) clamp(o.optInt("dragSpring", c.dragSpring), 0f, 100f);
            c.hotPressAnim = o.optBoolean("hotPressAnim", true);
            c.autoStart = o.optBoolean("autoStart", c.autoStart);
        c.autoUpdate = o.optBoolean("autoUpdate", false);
            JSONArray arr = o.optJSONArray("presets");
            if (arr != null) {
                for (int i = 0; i < arr.length() && i < 8; i++) {
                    JSONObject p = arr.optJSONObject(i);
                    if (p == null) continue;
                    Preset pr = new Preset();
                    pr.name = p.optString("name", "");
                    pr.pkg = p.optString("pkg", "");
                    if (pr.pkg.length() == 0) continue;
                    pr.anchor = p.optBoolean("anchor", true);
                    pr.x = clamp(p.optDouble("x", pr.x), 0f, 100f);
                    pr.y = clamp(p.optDouble("y", pr.y), 0f, 100f);
                    pr.w = clamp(p.optDouble("w", 0), 0f, 100f);
                    pr.h = clamp(p.optDouble("h", 0), 0f, 100f);
                    pr.locked = p.optBoolean("locked", false);
                    pr.forceStop = p.optBoolean("forceStop", false);
                    c.presets.add(pr);
                }
            } else {
                c.addDefaultPresets();
            }
        } catch (Throwable ignored) {
            return new Config();
        }
        return c;
    }

    private void addDefaultPresets() {
        addPreset("微信", "com.tencent.mm");
        addPreset("支付宝", "com.eg.android.AlipayGphone");
        addPreset("高德地图", "com.autonavi.minimap");
    }

    private void addPreset(String name, String pkg) {
        Preset p = new Preset();
        p.name = name;
        p.pkg = pkg;
        presets.add(p);
    }

    public void save(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_JSON, toJson().toString()).apply();
    }

    public static void saveJson(Context context, String json) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_JSON, json).apply();
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("triggerLeft", triggerLeft);
            o.put("triggerRight", triggerRight);
            o.put("hotSize", hotSize);
            o.put("hotW", hotW);
            o.put("hotH", hotH);
            o.put("hotStyle", hotStyle);
            o.put("hotHidden", hotHidden);
            o.put("hotImage", hotImage == null ? "" : hotImage);
            o.put("inset", inset);
            o.put("hotX", hotX);
            o.put("hotY", hotY);
            o.put("hotColor", hotColor);
            o.put("activation", activation);
            o.put("hotResponseMs", hotResponseMs);
            o.put("hotResponseEnabled", hotResponseEnabled);
            o.put("launchAnim", launchAnim);
            o.put("hintAlpha", hintAlpha);
            o.put("diagAction", actionName(diagAction));
            o.put("upAction", actionName(upAction));
            o.put("tapAction", actionName(tapAction));
            o.put("haptic", haptic);
            o.put("hapticStrength", hapticStrength);
            o.put("gameBlock", gameBlock);
            o.put("tripleTap", tripleTap);
            o.put("animScale", animScale);
            o.put("winW", winW);
            o.put("winH", winH);
            o.put("winMarginX", winMarginX);
            o.put("winMarginY", winMarginY);
            o.put("letterX", letterX);
            o.put("letterY", letterY);
            o.put("letterSize", letterSize);
            o.put("letterSpacing", letterSpacing);
            o.put("letterWeight", letterWeight);
            o.put("letterFont", letterFont);
            o.put("letterW", letterW);
            o.put("letterH", letterH);
            o.put("letterBgColor", letterBgColor);
            o.put("letterBgAlpha", letterBgAlpha);
            o.put("letterBgImage", letterBgImage == null ? "" : letterBgImage);
            o.put("letterColor", letterColor);
            o.put("letterAutoContrast", letterAutoContrast);
            o.put("fanRadius", fanRadius);
            o.put("summonBlur", summonBlur);
            o.put("summonOpacity", summonOpacity);
            o.put("hubOpacity", hubOpacity);
            o.put("panelOpacity", panelOpacity);
            o.put("fontScale", fontScale);
            o.put("dragSpring", dragSpring);
            o.put("hotPressAnim", hotPressAnim);
            o.put("autoStart", autoStart);
        o.put("autoUpdate", autoUpdate);
            JSONArray arr = new JSONArray();
            for (Preset p : presets) {
                if (p.pkg == null || p.pkg.length() == 0) continue;
                JSONObject j = new JSONObject();
                j.put("name", p.name);
                j.put("pkg", p.pkg);
                j.put("anchor", p.anchor);
                j.put("x", p.x);
                j.put("y", p.y);
                j.put("w", p.w);
                j.put("h", p.h);
                j.put("locked", p.locked);
                j.put("forceStop", p.forceStop);
                arr.put(j);
            }
            o.put("presets", arr);
        } catch (Throwable ignored) {
        }
        return o;
    }

    public static String animOf(String s) {
        if (s == null) return "beam";
        String v = s.trim();
        if ("none".equals(v) || "beam".equals(v) || "ripple".equals(v) || "flash".equals(v)) return v;
        return "beam";
    }

    public static String fontOf(String s) {
        if (s == null) return "sans-serif";
        String v = s.trim();
        String[] allowed = {"sans-serif", "sans-serif-light", "sans-serif-condensed", "sans-serif-medium",
                "sans-serif-black", "serif", "monospace", "cursive"};
        for (String a : allowed) {
            if (a.equals(v)) return v;
        }
        return "sans-serif";
    }

    public static String styleOf(String s) {
        if ("arc".equalsIgnoreCase(s)) return "arc";
        if ("pill".equalsIgnoreCase(s)) return "pill";
        if ("roundrect".equalsIgnoreCase(s)) return "roundrect";
        return "circle";
    }

    public static int actionOf(String s) {
        if ("fan".equalsIgnoreCase(s)) return ACTION_FAN;
        if ("letters".equalsIgnoreCase(s)) return ACTION_LETTERS;
        if ("none".equalsIgnoreCase(s)) return ACTION_NONE;
        return ACTION_LETTERS;
    }

    public static String actionName(int a) {
        if (a == ACTION_FAN) return "fan";
        if (a == ACTION_NONE) return "none";
        return "letters";
    }

    private static String normalizeColor(String s) {
        if (s == null) return "#FFFFFF";
        String v = s.trim();
        if (v.length() == 0) return "#FFFFFF";
        if (v.charAt(0) != '#') v = "#" + v;
        if (v.length() == 4) {
            // #RGB -> #RRGGBB
            v = "#" + v.charAt(1) + v.charAt(1) + v.charAt(2) + v.charAt(2) + v.charAt(3) + v.charAt(3);
        }
        if (v.length() != 7) return "#FFFFFF";
        for (int i = 1; i < v.length(); i++) {
            char ch = v.charAt(i);
            boolean hex = (ch >= '0' && ch <= '9') || (ch >= 'a' && ch <= 'f') || (ch >= 'A' && ch <= 'F');
            if (!hex) return "#FFFFFF";
        }
        return v.toUpperCase();
    }

    public static int colorInt(String hex, int fallback) {
        try {
            return android.graphics.Color.parseColor(normalizeColor(hex));
        } catch (Throwable t) {
            return fallback;
        }
    }

    static float clamp(double v, float lo, float hi) {
        if (Double.isNaN(v)) return lo;
        return (float) Math.max(lo, Math.min(hi, v));
    }
}
