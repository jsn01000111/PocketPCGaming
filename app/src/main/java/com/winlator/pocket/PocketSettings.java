package com.winlator.pocket;

import android.content.SharedPreferences;

/** Pocket PC Gaming switches, kept in the app's default SharedPreferences. */
public final class PocketSettings {
    public static final String KEY_USE_EXTERNAL_MONITOR = "ppc_use_external_monitor";
    public static final String KEY_TILT_STEERING = "ppc_tilt_steering";
    public static final String KEY_AUTO_HIDE_TOUCH_CONTROLS = "ppc_auto_hide_touch_controls";
    public static final String KEY_DEFAULT_QUALITY = "ppc_default_quality";

    private PocketSettings() {}

    public static boolean isUseExternalMonitor(SharedPreferences preferences) {
        return preferences.getBoolean(KEY_USE_EXTERNAL_MONITOR, true);
    }

    public static boolean isTiltSteering(SharedPreferences preferences) {
        return preferences.getBoolean(KEY_TILT_STEERING, false);
    }

    public static boolean isAutoHideTouchControls(SharedPreferences preferences) {
        return preferences.getBoolean(KEY_AUTO_HIDE_TOUCH_CONTROLS, true);
    }

    /** Resolution quality used by games set to Auto that don't pick their own. */
    public static DisplaySettings.Quality getDefaultQuality(SharedPreferences preferences) {
        return DisplaySettings.Quality.fromName(preferences.getString(KEY_DEFAULT_QUALITY, null), DisplaySettings.Quality.BALANCED);
    }

    public static void setDefaultQuality(SharedPreferences preferences, DisplaySettings.Quality quality) {
        preferences.edit().putString(KEY_DEFAULT_QUALITY, quality.name()).apply();
    }
}
