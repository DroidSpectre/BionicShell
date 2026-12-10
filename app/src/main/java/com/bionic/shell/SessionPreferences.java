package com.bionic.shell;

import android.content.Context;
import android.content.SharedPreferences;

public final class SessionPreferences {
    public static final String UI_DRAWER = "drawer";
    public static final String UI_TABS = "tabs";

    private static final String PREFS = "session_settings";
    private static final String KEY_UI = "ui_mode";
    private static final String KEY_WAKELOCK = "wakelock";
    private static final String KEY_ACTIVE = "active_id";

    private SessionPreferences() {
    }

    public static String getUiMode(Context context) {
        SharedPreferences preferences = context.getSharedPreferences(
                PREFS, Context.MODE_PRIVATE);
        String value = preferences.getString(KEY_UI, "");
        if (UI_DRAWER.equals(value) || UI_TABS.equals(value)) {
            return value;
        }
        return UI_DRAWER;
    }

    public static void setUiMode(Context context, String mode) {
        String value = UI_TABS.equals(mode) ? UI_TABS : UI_DRAWER;
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_UI, value).commit();
    }

    public static boolean isWakelockEnabled(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_WAKELOCK, false);
    }

    public static void setWakelockEnabled(Context context, boolean enabled) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_WAKELOCK, enabled).commit();
    }

    public static int getActiveId(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_ACTIVE, -1);
    }

    public static void setActiveId(Context context, int id) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putInt(KEY_ACTIVE, id).commit();
    }
}
