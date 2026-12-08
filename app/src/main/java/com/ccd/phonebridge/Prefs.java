package com.ccd.phonebridge;

import android.content.Context;
import android.content.SharedPreferences;

import java.security.SecureRandom;

/** Small SharedPreferences wrapper. Holds the control port and the agent token. */
public final class Prefs {
    private static final String FILE = "phonebridge";
    public static final String PORT = "port";
    public static final String TOKEN = "token";

    public static final int DEFAULT_PORT = 18080;

    private Prefs() {}

    public static SharedPreferences get(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static int port(Context c) {
        return get(c).getInt(PORT, DEFAULT_PORT);
    }

    public static void setPort(Context c, int p) {
        get(c).edit().putInt(PORT, p).apply();
    }

    /** Returns the agent token, generating and persisting one on first use. */
    public static String token(Context c) {
        SharedPreferences p = get(c);
        String t = p.getString(TOKEN, null);
        if (t == null || t.length() < 16) {
            t = newToken();
            p.edit().putString(TOKEN, t).apply();
        }
        return t;
    }

    public static String regenToken(Context c) {
        String t = newToken();
        get(c).edit().putString(TOKEN, t).apply();
        return t;
    }

    private static String newToken() {
        byte[] b = new byte[24];
        new SecureRandom().nextBytes(b);
        StringBuilder sb = new StringBuilder();
        String hex = "0123456789abcdef";
        for (byte x : b) {
            sb.append(hex.charAt((x >> 4) & 0xF));
            sb.append(hex.charAt(x & 0xF));
        }
        return sb.toString();
    }
}
