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

    public static final String SHAPE_ARC_LEFT = "arc_left";
    public static final String SHAPE_ARC_RIGHT = "arc_right";
    public static final String SHAPE_CIRCLE = "circle";
    public static final String SHAPE_PILL = "pill";
    public static final String SHAPE_ROUNDRECT = "roundrect";

    public static final int MAX_PRESETS = 8;
    public static final int MAX_ZONES = 8;
    public static final int MAX_SHAPES = 24;

    // ---- legacy hot-zone fields (kept so v1.2x configs migrate cleanly) ----
    public boolean triggerLeft = true;
    public boolean triggerRight = true;
    public float hotWidth = 56f;
    public float hotHeight = 80f;
    public float hotSize = 64f;
    public float hotW = 64f;
    public float hotH = 64f;
    public String hotStyle = "circle";
    public float inset = 4f;
    public float hotX = 4f;
    public float hotY = 0f;
    public float hotResponseMs = 0f;
    public boolean hotResponseEnabled = false;
    public int diagAction = ACTION_FAN;
    public int upAction = ACTION_LETTERS;
    public int tapAction = ACTION_NONE;

    // ---- active settings ----
    public boolean hotHidden = false;
    public String hotColor = "#FFFFFF";
    public String hotImage = "";
    public float activation = 24f;   // dp, 10..100
    public float hintAlpha = 0.16f;  // legacy glow opacity
    public String launchAnim = "beam"; // none / beam / ripple / flash
    public boolean haptic = true;
    public int hapticStrength = 128; // 1..255
    public boolean gameBlock = false;
    public boolean tripleTap = true;
    public float animScale = 1f;
    public float winW = 55f;
    public float winH = 40f;
    public float winMarginX = 32f;
    public float winMarginY = 120f;
    public float letterX = 6f;       // dp from the active side
    public float letterY = 10f;      // percent of screen height (top of the rail)
    public float letterSize = 24f;   // sp
    public float letterSpacing = 4f; // dp
    public int letterWeight = 800;
    public String letterFont = "sans-serif";
    public float letterW = 56f;      // dp, 0 = auto
    public float letterH = 78f;      // percent of screen height
    public int letterPopMs = 600;    // app pop-out animation duration (150..1500ms)
    public float letterArcScale = 1f; // 0.6..1.6 multiplier for app pop-out distance
    public String letterBgColor = "#1A1E28";
    public float letterBgAlpha = 0f; // percent
    public String letterBgImage = "";
    public String letterColor = "#FFFFFF";
    public boolean letterAutoContrast = false;
    public float fanRadius = 180f;
    public float summonBlur = 22f;
    public int summonOpacity = 62;
    public int hubOpacity = 100;
    public int panelOpacity = 96;
    public String iconBorderColor = "#FFFFFF";
    public float fontScale = 1f;
    public int dragSpring = 65;
    public boolean hotPressAnim = true;
    public boolean autoStart = true;
    public boolean autoUpdate = false;
    public boolean pullEnabled = true;
    public float pullSpeed = 2f;      // 0.1..3.0: relative to the original 1s / 0.8s two drags
    public String pullPath = "";      // legacy single gesture
    public String pullPath1 = "";     // gesture 1 (JSON array of normalized [x,y] points)
    public String pullPath2 = "";     // gesture 2 (JSON array of normalized [x,y] points)

    public final LetterProfile letterDown = new LetterProfile();
    public final List<Preset> presets = new ArrayList<>();
    public final List<Preset> presetsUpDiag = new ArrayList<>();
    public final List<Preset> presetsDownDiag = new ArrayList<>();
    public final List<HotZone> zones = new ArrayList<>();
    public final List<ShapeDef> shapes = new ArrayList<>();

    public static final class Preset {
        public String name = "";
        public String pkg = "";
        public boolean anchor = true;
        public float x = 8f;
        public float y = 35f;
        public float w = 0f;
        public float h = 0f;
        public boolean locked = false;
        public boolean forceStop = false;
        public float fx = -1f; // custom fan-screen position (0..1), <0 = auto arc
        public float fy = -1f;
    }

    /** One independently configurable hot zone. x/y are the normalized screen position of its centre. */
    public static final class HotZone {
        public String id = "";
        public String name = "";
        public float x = 0.06f;
        public float y = 0.90f;
        public float size = 88f; // dp, longest side of the shape box
        public String shape = SHAPE_ARC_LEFT; // builtin key or ShapeDef.id
        public String color = "#FFFFFF";
        public String image = "";
        public int alpha = 80; // 0..100
        public String diag = "fan";
        public String diagUp = "fan";
        public String diagDown = "fan";
        public String up = "letters";
        public String center = "none";
        public String down = "none";
        public float dividerDeg = 32f; // angular half-width of up/down zones (20..45)
        public float centerDeg = 28f;  // angular half-width of the toward-center zone (10..45)
        public float upMin = 58f;
        public float upMax = 122f;
        public float downMin = -122f;
        public float downMax = -58f;
        public float centerMin = -28f; // relative to the toward-center direction
        public float centerMax = 28f;
    }

    /** A free-hand shape saved by the user. strokes is a JSON array of normalized polylines. */
    /** Secondary letter-rail profile used when summoned by a downward swipe. */
    public static final class LetterProfile {
        public float letterX = 6f;
        public float letterY = 10f;
        public float letterW = 56f;
        public float letterH = 78f;
        public float letterSize = 24f;
        public float letterSpacing = 4f;
        public int letterWeight = 800;
        public String letterFont = "sans-serif";
        public String letterBgColor = "#1A1E28";
        public float letterBgAlpha = 0f;
        public String letterBgImage = "";
        public String letterColor = "#FFFFFF";
        public boolean letterAutoContrast = false;
        public int letterPopMs = 600;
        public float letterArcScale = 1f;

        public void copyPrimary(Config c) {
            letterX = c.letterX; letterY = c.letterY; letterW = c.letterW; letterH = c.letterH;
            letterSize = c.letterSize; letterSpacing = c.letterSpacing; letterWeight = c.letterWeight;
            letterFont = c.letterFont; letterBgColor = c.letterBgColor; letterBgAlpha = c.letterBgAlpha;
            letterBgImage = c.letterBgImage; letterColor = c.letterColor;
            letterAutoContrast = c.letterAutoContrast; letterPopMs = c.letterPopMs; letterArcScale = c.letterArcScale;
        }
    }

    public static final class ShapeDef {
        public String id = "";
        public String name = "";
        public String strokes = "";
        public float aspect = 1f;
    }

    public Config() {
    }

    public static Config load(Context context) {
        SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String json = sp.getString(KEY_JSON, "");
        Config c = fromJson(json);
        if (json == null || json.length() == 0) {
            c.addDefaultPresets();
            c.addDefaultZones();
        }
        return c;
    }

    public static Config fromJson(String json) {
        Config c = new Config();
        if (json == null || json.trim().length() == 0) return c;
        try {
            JSONObject o = new JSONObject(json);

            c.hotHidden = o.optBoolean("hotHidden", c.hotHidden);
            c.hotColor = normalizeColor(o.optString("hotColor", c.hotColor));
            c.hotImage = o.optString("hotImage", "");
            if (c.hotImage != null && c.hotImage.length() > 300000) c.hotImage = "";
            c.activation = clamp(o.optDouble("activation", c.activation), 10f, 100f);
            c.hintAlpha = clamp(o.optDouble("hintAlpha", c.hintAlpha), 0f, 0.6f);
            c.launchAnim = animOf(o.optString("launchAnim", c.launchAnim));
            c.haptic = o.optBoolean("haptic", c.haptic);
            c.hapticStrength = (int) clamp(o.optInt("hapticStrength", c.hapticStrength), 1f, 255f);
            c.gameBlock = o.optBoolean("gameBlock", c.gameBlock);
            c.tripleTap = o.optBoolean("tripleTap", c.tripleTap);
            c.animScale = clamp(o.optDouble("animScale", c.animScale), 0.4f, 2f);
            c.winW = clamp(o.optDouble("winW", c.winW), 25f, 95f);
            c.winH = clamp(o.optDouble("winH", c.winH), 20f, 90f);
            c.winMarginX = clamp(o.optDouble("winMarginX", c.winMarginX), 0f, 100f);
            c.winMarginY = clamp(o.optDouble("winMarginY", c.winMarginY), 0f, 170f);
            if (Math.abs(c.winW - 62f) < 0.01f && Math.abs(c.winH - 45f) < 0.01f
                    && Math.abs(c.winMarginX - 8f) < 0.01f && Math.abs(c.winMarginY - 8f) < 0.01f) {
                c.winW = 55f;
                c.winH = 40f;
                c.winMarginX = 32f;
                c.winMarginY = 120f;
            }
            c.letterX = clamp(o.optDouble("letterX", c.letterX), 0f, 80f);
            c.letterY = clamp(o.optDouble("letterY", c.letterY), 0f, 86f);
            c.letterSize = clamp(o.optDouble("letterSize", c.letterSize), 10f, 48f);
            c.letterSpacing = clamp(o.optDouble("letterSpacing", c.letterSpacing), 0f, 16f);
            c.letterWeight = (int) clamp(o.optInt("letterWeight", c.letterWeight), 100f, 900f);
            c.letterFont = fontOf(o.optString("letterFont", c.letterFont));
            c.letterW = clamp(o.optDouble("letterW", c.letterW), 0f, 160f);
            c.letterH = clamp(o.optDouble("letterH", c.letterH), 10f, 95f);
            c.letterPopMs = (int) clamp(o.optInt("letterPopMs", c.letterPopMs), 150f, 1500f);
            c.letterArcScale = clamp(o.optDouble("letterArcScale", 1f), 0.6f, 1.6f);
            c.letterBgColor = normalizeColor(o.optString("letterBgColor", c.letterBgColor));
            c.letterBgAlpha = clamp(o.optDouble("letterBgAlpha", c.letterBgAlpha), 0f, 100f);
            c.letterBgImage = o.optString("letterBgImage", "");
            if (c.letterBgImage != null && c.letterBgImage.length() > 300000) c.letterBgImage = "";
            c.letterColor = normalizeColor(o.optString("letterColor", c.letterColor));
            c.letterAutoContrast = o.optBoolean("letterAutoContrast", true);
            c.letterDown.copyPrimary(c);
            JSONObject ld = o.optJSONObject("letterDown");
            if (ld != null) {
                c.letterDown.letterX = clamp(ld.optDouble("letterX", c.letterDown.letterX), 0f, 80f);
                c.letterDown.letterY = clamp(ld.optDouble("letterY", c.letterDown.letterY), 0f, 86f);
                c.letterDown.letterW = clamp(ld.optDouble("letterW", c.letterDown.letterW), 0f, 160f);
                c.letterDown.letterH = clamp(ld.optDouble("letterH", c.letterDown.letterH), 10f, 95f);
                c.letterDown.letterSize = clamp(ld.optDouble("letterSize", c.letterDown.letterSize), 10f, 48f);
                c.letterDown.letterSpacing = clamp(ld.optDouble("letterSpacing", c.letterDown.letterSpacing), 0f, 16f);
                c.letterDown.letterWeight = (int) clamp(ld.optInt("letterWeight", c.letterDown.letterWeight), 100f, 900f);
                c.letterDown.letterFont = fontOf(ld.optString("letterFont", c.letterDown.letterFont));
                c.letterDown.letterBgColor = normalizeColor(ld.optString("letterBgColor", c.letterDown.letterBgColor));
                c.letterDown.letterBgAlpha = clamp(ld.optDouble("letterBgAlpha", c.letterDown.letterBgAlpha), 0f, 100f);
                c.letterDown.letterBgImage = ld.optString("letterBgImage", c.letterDown.letterBgImage);
                if (c.letterDown.letterBgImage != null && c.letterDown.letterBgImage.length() > 300000) c.letterDown.letterBgImage = "";
                c.letterDown.letterColor = normalizeColor(ld.optString("letterColor", c.letterDown.letterColor));
                c.letterDown.letterAutoContrast = ld.optBoolean("letterAutoContrast", c.letterDown.letterAutoContrast);
                c.letterDown.letterPopMs = (int) clamp(ld.optInt("letterPopMs", c.letterDown.letterPopMs), 150f, 1500f);
                c.letterDown.letterArcScale = clamp(ld.optDouble("letterArcScale", c.letterDown.letterArcScale), 0.6f, 1.6f);
            }
            c.fanRadius = clamp(o.optDouble("fanRadius", c.fanRadius), 60f, 420f);
            c.summonBlur = clamp(o.optDouble("summonBlur", c.summonBlur), 0f, 60f);
            c.summonOpacity = (int) clamp(o.optInt("summonOpacity", c.summonOpacity), 0f, 100f);
            c.hubOpacity = (int) clamp(o.optInt("hubOpacity", c.hubOpacity), 20f, 100f);
            c.panelOpacity = (int) clamp(o.optInt("panelOpacity", c.panelOpacity), 20f, 100f);
            c.iconBorderColor = normalizeColor(o.optString("iconBorderColor", c.iconBorderColor));
            c.fontScale = clamp(o.optDouble("fontScale", c.fontScale), 0.75f, 1.5f);
            c.dragSpring = (int) clamp(o.optInt("dragSpring", c.dragSpring), 0f, 100f);
            c.hotPressAnim = o.optBoolean("hotPressAnim", true);
            c.autoStart = o.optBoolean("autoStart", c.autoStart);
            c.autoUpdate = o.optBoolean("autoUpdate", c.autoUpdate);
            c.pullEnabled = o.optBoolean("pullEnabled", c.pullEnabled);
            c.pullSpeed = clamp(o.optDouble("pullSpeed", c.pullSpeed), 0.1f, 3f);
            String pp = o.optString("pullPath", "");
            c.pullPath = (pp != null && pp.length() <= 24000) ? pp : "";
            String pp1 = o.optString("pullPath1", "");
            String pp2 = o.optString("pullPath2", "");
            c.pullPath1 = (pp1 != null && pp1.length() <= 24000) ? pp1 : "";
            c.pullPath2 = (pp2 != null && pp2.length() <= 24000) ? pp2 : "";

            JSONArray shapesArr = o.optJSONArray("shapes");
            if (shapesArr != null) {
                for (int i = 0; i < shapesArr.length() && c.shapes.size() < MAX_SHAPES; i++) {
                    JSONObject s = shapesArr.optJSONObject(i);
                    if (s == null) continue;
                    ShapeDef d = new ShapeDef();
                    d.id = s.optString("id", "");
                    d.name = s.optString("name", "");
                    d.strokes = s.optString("strokes", "");
                    d.aspect = clamp(s.optDouble("aspect", 1f), 0.15f, 6f);
                    if (d.id.length() == 0 || d.strokes == null || d.strokes.length() < 4 || d.strokes.length() > 20000) continue;
                    c.shapes.add(d);
                }
            }

            JSONArray zonesArr = o.optJSONArray("hotZones");
            if (zonesArr != null) {
                for (int i = 0; i < zonesArr.length() && c.zones.size() < MAX_ZONES; i++) {
                    JSONObject z = zonesArr.optJSONObject(i);
                    if (z == null) continue;
                    HotZone hz = new HotZone();
                    hz.id = z.optString("id", "");
                    hz.name = z.optString("name", "");
                    hz.x = clamp(z.optDouble("x", 0.06), 0f, 1f);
                    hz.y = clamp(z.optDouble("y", 0.9), 0f, 1f);
                    hz.size = clamp(z.optDouble("size", 88f), 32f, 320f);
                    hz.shape = z.optString("shape", SHAPE_ARC_LEFT);
                    hz.color = normalizeColor(z.optString("color", "#FFFFFF"));
                    hz.image = z.optString("image", "");
                    if (hz.image != null && hz.image.length() > 300000) hz.image = "";
                    hz.alpha = (int) clamp(z.optInt("alpha", 80), 0f, 100f);
                    hz.diag = normalizeAction(z.optString("diag", "fan"));
                    hz.up = normalizeAction(z.optString("up", "letters"));
                    hz.center = normalizeAction(z.optString("center", "none"));
                    hz.down = normalizeAction(z.optString("down", "none"));
                    hz.dividerDeg = clamp(z.optDouble("dividerDeg", 32f), 20f, 45f);
                    hz.diagUp = normalizeAction(z.optString("diagUp", "fan"));
                    hz.diagDown = normalizeAction(z.optString("diagDown", "fan"));
                    double cd = z.has("centerDeg") ? z.optDouble("centerDeg", 28f) : (60.0 - hz.dividerDeg);
                    hz.centerDeg = clamp(cd, 10f, 45f);
                    double s = hz.dividerDeg;
                    hz.upMin = clamp(z.optDouble("upMin", 90.0 - s), 0f, 180f);
                    hz.upMax = clamp(z.optDouble("upMax", 90.0 + s), 0f, 180f);
                    hz.downMin = clamp(z.optDouble("downMin", -90.0 - s), -180f, 0f);
                    hz.downMax = clamp(z.optDouble("downMax", -90.0 + s), -180f, 0f);
                    hz.centerMin = clamp(z.optDouble("centerMin", -hz.centerDeg), -140f, 140f);
                    hz.centerMax = clamp(z.optDouble("centerMax", hz.centerDeg), -140f, 140f);
                    if (hz.id.length() == 0) hz.id = "zone_" + i;
                    c.zones.add(hz);
                }
            } else if (o.has("triggerLeft") || o.has("triggerRight") || o.has("hotStyle")) {
                c.migrateLegacyZones(o);
            } else {
                c.addDefaultZones();
            }

            JSONArray arr = o.optJSONArray("presets");
            if (arr != null) {
                for (int i = 0; i < arr.length() && i < MAX_PRESETS; i++) {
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
                    pr.fx = clamp(p.optDouble("fx", -1), -1f, 1f);
                    pr.fy = clamp(p.optDouble("fy", -1), -1f, 1f);
                    if (pr.fx < 0f || pr.fy < 0f) { pr.fx = -1f; pr.fy = -1f; }
                    c.presets.add(pr);
                }
            } else {
                c.addDefaultPresets();
            }
            parsePresetList(o.optJSONArray("presetsUpDiag"), c.presetsUpDiag);
            parsePresetList(o.optJSONArray("presetsDownDiag"), c.presetsDownDiag);
        } catch (Throwable ignored) {
            return new Config();
        }
        return c;
    }

    private void migrateLegacyZones(JSONObject o) {
        boolean tl = o.optBoolean("triggerLeft", true);
        boolean tr = o.optBoolean("triggerRight", true);
        float hw = (float) o.optDouble("hotW", o.optDouble("hotSize", 64));
        float hh = (float) o.optDouble("hotH", o.optDouble("hotSize", 64));
        float hx = (float) o.optDouble("hotX", 4);
        float hy = (float) o.optDouble("hotY", 0);
        String style = styleOf(o.optString("hotStyle", "circle"));
        String shape = "arc".equals(style) ? SHAPE_ARC_LEFT : style;
        String color = normalizeColor(o.optString("hotColor", "#FFFFFF"));
        String image = o.optString("hotImage", "");
        if (image != null && image.length() > 300000) image = "";
        String diag = actionKey(actionOf(o.optString("diagAction", "fan")));
        String up = actionKey(actionOf(o.optString("upAction", "letters")));
        float size = Math.max(48f, Math.max(hw, hh));
        float cx = clamp((hx + hw * 0.5f) / 426f, 0.015f, 0.5f);
        float cy = clamp(1f - (hy + hh * 0.55f) / 932f, 0.05f, 0.99f);
        if (tl) {
            HotZone z = new HotZone();
            z.id = "zone_left";
            z.name = "热区1";
            z.x = cx;
            z.y = cy;
            z.size = size;
            z.shape = "arc".equals(style) ? SHAPE_ARC_LEFT : shape;
            z.color = color;
            z.image = image;
            z.diag = diag;
            z.up = up;
            z.center = "none";
            zones.add(z);
        }
        if (tr) {
            HotZone z = new HotZone();
            z.id = "zone_right";
            z.name = "热区2";
            z.x = 1f - cx;
            z.y = cy;
            z.size = size;
            z.shape = "arc".equals(style) ? SHAPE_ARC_RIGHT : shape;
            z.color = color;
            z.image = image;
            z.diag = diag;
            z.up = up;
            z.center = "none";
            zones.add(z);
        }
    }

    private void addDefaultZones() {
        HotZone l = new HotZone();
        l.id = "zone_left";
        l.name = "热区1";
        l.x = 0.052f;
        l.y = 0.90f;
        l.size = 88f;
        l.shape = SHAPE_ARC_LEFT;
        l.diag = "fan";
        l.up = "letters";
        l.center = "none";
        zones.add(l);
        HotZone r = new HotZone();
        r.id = "zone_right";
        r.name = "热区2";
        r.x = 0.948f;
        r.y = 0.90f;
        r.size = 88f;
        r.shape = SHAPE_ARC_RIGHT;
        r.diag = "fan";
        r.up = "letters";
        r.center = "none";
        zones.add(r);
    }

    private static void parsePresetList(JSONArray arr, List<Preset> out) {
        if (arr == null) return;
        for (int i = 0; i < arr.length() && out.size() < MAX_PRESETS; i++) {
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
            pr.fx = clamp(p.optDouble("fx", -1), -1f, 1f);
            pr.fy = clamp(p.optDouble("fy", -1), -1f, 1f);
            if (pr.fx < 0f || pr.fy < 0f) { pr.fx = -1f; pr.fy = -1f; }
            out.add(pr);
        }
    }

    private static JSONArray presetListJson(List<Preset> list) {
        JSONArray arr = new JSONArray();
        try {
            for (Preset p : list) {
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
                j.put("fx", p.fx);
                j.put("fy", p.fy);
                arr.put(j);
            }
        } catch (Throwable ignored) {
        }
        return arr;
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
            o.put("hotHidden", hotHidden);
            o.put("hotColor", hotColor);
            o.put("hotImage", hotImage == null ? "" : hotImage);
            o.put("activation", activation);
            o.put("hintAlpha", hintAlpha);
            o.put("launchAnim", launchAnim);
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
            o.put("letterPopMs", letterPopMs);
            o.put("letterArcScale", letterArcScale);
            o.put("letterBgColor", letterBgColor);
            o.put("letterBgAlpha", letterBgAlpha);
            o.put("letterBgImage", letterBgImage == null ? "" : letterBgImage);
            o.put("letterColor", letterColor);
            o.put("letterAutoContrast", letterAutoContrast);
            JSONObject ldOut = new JSONObject();
            ldOut.put("letterX", letterDown.letterX);
            ldOut.put("letterY", letterDown.letterY);
            ldOut.put("letterW", letterDown.letterW);
            ldOut.put("letterH", letterDown.letterH);
            ldOut.put("letterSize", letterDown.letterSize);
            ldOut.put("letterSpacing", letterDown.letterSpacing);
            ldOut.put("letterWeight", letterDown.letterWeight);
            ldOut.put("letterFont", letterDown.letterFont);
            ldOut.put("letterBgColor", letterDown.letterBgColor);
            ldOut.put("letterBgAlpha", letterDown.letterBgAlpha);
            ldOut.put("letterBgImage", letterDown.letterBgImage == null ? "" : letterDown.letterBgImage);
            ldOut.put("letterColor", letterDown.letterColor);
            ldOut.put("letterAutoContrast", letterDown.letterAutoContrast);
            ldOut.put("letterPopMs", letterDown.letterPopMs);
            ldOut.put("letterArcScale", letterDown.letterArcScale);
            o.put("letterDown", ldOut);
            o.put("fanRadius", fanRadius);
            o.put("summonBlur", summonBlur);
            o.put("summonOpacity", summonOpacity);
            o.put("hubOpacity", hubOpacity);
            o.put("panelOpacity", panelOpacity);
            o.put("iconBorderColor", iconBorderColor);
            o.put("fontScale", fontScale);
            o.put("dragSpring", dragSpring);
            o.put("hotPressAnim", hotPressAnim);
            o.put("autoStart", autoStart);
            o.put("autoUpdate", autoUpdate);
            o.put("pullEnabled", pullEnabled);
            o.put("pullSpeed", pullSpeed);
            o.put("pullPath", pullPath == null ? "" : pullPath);
            o.put("pullPath1", pullPath1 == null ? "" : pullPath1);
            o.put("pullPath2", pullPath2 == null ? "" : pullPath2);

            JSONArray shapesArr = new JSONArray();
            for (ShapeDef s : shapes) {
                if (s == null || s.id.length() == 0 || s.strokes == null || s.strokes.length() < 4) continue;
                JSONObject j = new JSONObject();
                j.put("id", s.id);
                j.put("name", s.name);
                j.put("strokes", s.strokes);
                j.put("aspect", s.aspect);
                shapesArr.put(j);
            }
            o.put("shapes", shapesArr);

            JSONArray zonesArr = new JSONArray();
            for (HotZone z : zones) {
                if (z == null) continue;
                JSONObject j = new JSONObject();
                j.put("id", z.id);
                j.put("name", z.name);
                j.put("x", z.x);
                j.put("y", z.y);
                j.put("size", z.size);
                j.put("shape", z.shape);
                j.put("color", z.color);
                j.put("image", z.image == null ? "" : z.image);
                j.put("alpha", z.alpha);
                j.put("diag", normalizeAction(z.diag));
                j.put("up", normalizeAction(z.up));
                j.put("center", normalizeAction(z.center));
                j.put("down", normalizeAction(z.down));
                j.put("diagUp", normalizeAction(z.diagUp));
                j.put("diagDown", normalizeAction(z.diagDown));
                j.put("dividerDeg", z.dividerDeg);
                j.put("centerDeg", z.centerDeg);
                j.put("upMin", z.upMin);
                j.put("upMax", z.upMax);
                j.put("downMin", z.downMin);
                j.put("downMax", z.downMax);
                j.put("centerMin", z.centerMin);
                j.put("centerMax", z.centerMax);
                zonesArr.put(j);
            }
            o.put("hotZones", zonesArr);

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
                j.put("fx", p.fx);
                j.put("fy", p.fy);
                arr.put(j);
            }
            o.put("presets", arr);
            o.put("presetsUpDiag", presetListJson(presetsUpDiag));
            o.put("presetsDownDiag", presetListJson(presetsDownDiag));
        } catch (Throwable ignored) {
        }
        return o;
    }

    public static String animOf(String s) {
        if ("none".equals(s) || "ripple".equals(s) || "flash".equals(s)) return s;
        return "beam";
    }

    public static String styleOf(String s) {
        if ("arc".equals(s) || "pill".equals(s) || "roundrect".equals(s)) return s;
        return "circle";
    }

    public static String fontOf(String s) {
        if (s == null) return "sans-serif";
        if (s.equals("sans-serif-light") || s.equals("sans-serif-medium") || s.equals("sans-serif-black")
                || s.equals("sans-serif-condensed") || s.equals("serif") || s.equals("monospace")
                || s.equals("cursive") || s.equals("sans-serif")) return s;
        return "sans-serif";
    }

    /** Valid action key: none / fan / letters / func:<flashlight|wechat_pay|alipay_pay|camera|assistant|app:pkg> */
    public static String normalizeAction(String s) {
        if (s == null) return "none";
        String v = s.trim();
        if (v.equals("fan") || v.equals("letters") || v.equals("none")) return v;
        if (v.startsWith("func:")) {
            String k = v.substring(5).trim();
            if (k.startsWith("app:") && k.length() > 4) return "func:" + k;
            if (k.equals("flashlight") || k.equals("wechat_pay") || k.equals("alipay_pay")
                    || k.equals("camera") || k.equals("assistant")) return "func:" + k;
        }
        return "none";
    }

    public static String actionKey(int a) {
        if (a == ACTION_FAN) return "fan";
        if (a == ACTION_LETTERS) return "letters";
        return "none";
    }

    public static int actionOf(String s) {
        if ("fan".equals(s)) return ACTION_FAN;
        if ("letters".equals(s)) return ACTION_LETTERS;
        return ACTION_NONE;
    }

    public static String actionName(int a) {
        if (a == ACTION_FAN) return "fan";
        if (a == ACTION_NONE) return "none";
        return "letters";
    }

    public static String normalizeColor(String s) {
        if (s == null) return "#FFFFFF";
        String v = s.trim();
        if (v.length() == 0) return "#FFFFFF";
        if (v.charAt(0) != '#') v = "#" + v;
        if (v.length() == 4) {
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
