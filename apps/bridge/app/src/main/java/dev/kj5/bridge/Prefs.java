package dev.kj5.bridge;

import android.content.Context;
import android.content.SharedPreferences;

import java.security.SecureRandom;

/** The port, the token and whether commands go through su; everything has a default. */
final class Prefs {

    private static final String FILE = "phone_bridge";

    private Prefs() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    static int port(Context c) {
        return sp(c).getInt("port", 8765);
    }

    static void setPort(Context c, int v) {
        sp(c).edit().putInt("port", v).apply();
    }

    static String token(Context c) {
        return sp(c).getString("token", "");
    }

    static void setToken(Context c, String v) {
        sp(c).edit().putString("token", v).apply();
    }

    /** True by default: the whole point is root, and su is only asked for when used. */
    static boolean root(Context c) {
        return sp(c).getBoolean("root", true);
    }

    static void setRoot(Context c, boolean v) {
        sp(c).edit().putBoolean("root", v).apply();
    }

    /** Makes the token the first time the app is opened, so the bridge is never open. */
    static String ensureToken(Context c) {
        String token = token(c);
        if (token == null || token.length() < 16) {
            token = newToken();
            setToken(c, token);
        }
        return token;
    }

    /** 24 random bytes as hex - 48 characters, the only lock on a root shell. */
    static String newToken() {
        SecureRandom random = new SecureRandom();
        StringBuilder sb = new StringBuilder(48);
        for (int i = 0; i < 24; i++) {
            sb.append(Integer.toHexString(random.nextInt(256) | 0x100).substring(1));
        }
        return sb.toString();
    }
}
