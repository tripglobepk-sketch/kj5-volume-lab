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

    static int widthDp(Context c) {
        return sp(c).getInt("width_dp", 300);
    }

    static void setWidthDp(Context c, int v) {
        sp(c).edit().putInt("width_dp", v).apply();
    }

    static int bottomDp(Context c) {
        return sp(c).getInt("bottom_dp", 110);
    }

    static void setBottomDp(Context c, int v) {
        sp(c).edit().putInt("bottom_dp", v).apply();
    }

    static int autoHideMs(Context c) {
        return sp(c).getInt("hold_ms", 2200);
    }

    static void setAutoHideMs(Context c, int v) {
        sp(c).edit().putInt("hold_ms", v).apply();
    }

    static int opacityPercent(Context c) {
        return sp(c).getInt("opacity", 92);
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
