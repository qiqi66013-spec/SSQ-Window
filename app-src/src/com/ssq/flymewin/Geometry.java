package com.ssq.flymewin;

import android.graphics.Rect;

/** Pure geometry helpers shared by the overlay preview and the real launch. */
public final class Geometry {
    private Geometry() {
    }

    /**
     * Bounds of the small window for an app.
     *
     * @param corner 0 = bottom-left, 1 = bottom-right
     * @param preset may be null (letters / other apps use the global defaults)
     */
    public static Rect resolve(Config cfg, Config.Preset preset, int corner, int sw, int sh, float density) {
        float wp = preset != null && preset.w > 0 ? preset.w : cfg.winW;
        float hp = preset != null && preset.h > 0 ? preset.h : cfg.winH;
        int w = Math.round(sw * wp / 100f);
        int h = Math.round(sh * hp / 100f);
        int minW = Math.max(1, Math.round(sw * 0.25f));
        int maxW = Math.max(minW, Math.round(sw * 0.96f));
        int minH = Math.max(1, Math.round(sh * 0.20f));
        int maxH = Math.max(minH, Math.round(sh * 0.90f));
        w = Math.max(minW, Math.min(maxW, w));
        h = Math.max(minH, Math.min(maxH, h));
        int mx = Math.round(cfg.winMarginX * density);
        int my = Math.round(cfg.winMarginY * density);
        int x;
        int y;
        if (preset == null || preset.anchor) {
            x = corner == 0 ? mx : sw - mx - w;
            y = sh - my - h;
        } else {
            x = Math.round(sw * preset.x / 100f);
            y = Math.round(sh * preset.y / 100f);
        }
        if (x < 0) x = 0;
        if (y < 0) y = 0;
        if (x + w > sw) x = Math.max(0, sw - w);
        if (y + h > sh) y = Math.max(0, sh - h);
        return new Rect(x, y, x + w, y + h);
    }

}
