package dev.kj5.glassvolume;

import android.content.Context;
import android.content.SharedPreferences;

/** Tiny settings store; every value has a sane default so the HUD works unconfigured. */
final class Prefs {

    private static final String FILE = "glass_volume";

    private Prefs() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /** Width of the capsule - the vertical pill is a little wider than a fingertip. */
    static int widthDp(Context c) {
        return sp(c).getInt("capsule_w_dp", 56);
    }

    static void setWidthDp(Context c, int v) {
        sp(c).edit().putInt("capsule_w_dp", v).apply();
    }

    /** Height of the capsule - tall, like the iOS panel. */
    static int heightDp(Context c) {
        return sp(c).getInt("capsule_h_dp", 190);
    }

    static void setHeightDp(Context c, int v) {
        sp(c).edit().putInt("capsule_h_dp", v).apply();
    }

    /** Left edge instead of the right edge (where the volume keys usually are). */
    static boolean sideLeft(Context c) {
        return sp(c).getBoolean("side_left", false);
    }

    static void setSideLeft(Context c, boolean v) {
        sp(c).edit().putBoolean("side_left", v).apply();
    }

    /** How far from the screen edge the pill hugs. */
    static int edgeDp(Context c) {
        return sp(c).getInt("edge_dp", 12);
    }

    static void setEdgeDp(Context c, int v) {
        sp(c).edit().putInt("edge_dp", v).apply();
    }

    /** Offset from the vertical centre of the screen, positive is lower. */
    static int centerOffsetDp(Context c) {
        return sp(c).getInt("center_dp", 0);
    }

    static void setCenterOffsetDp(Context c, int v) {
        sp(c).edit().putInt("center_dp", v).apply();
    }

    static int autoHideMs(Context c) {
        return sp(c).getInt("hold_ms", 2200);
    }

    static void setAutoHideMs(Context c, int v) {
        sp(c).edit().putInt("hold_ms", v).apply();
    }

    static int opacityPercent(Context c) {
        return sp(c).getInt("opacity", 96);
    }

    static void setOpacityPercent(Context c, int v) {
        sp(c).edit().putInt("opacity", v).apply();
    }

    static boolean haptics(Context c) {
        return sp(c).getBoolean("haptics", true);
    }

    static void setHaptics(Context c, boolean v) {
        sp(c).edit().putBoolean("haptics", v).apply();
    }

    static boolean blurBehind(Context c) {
        return sp(c).getBoolean("blur_behind", true);
    }

    static void setBlurBehind(Context c, boolean v) {
        sp(c).edit().putBoolean("blur_behind", v).apply();
    }
}
