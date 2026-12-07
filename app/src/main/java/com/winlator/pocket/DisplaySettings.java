package com.winlator.pocket;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.view.Display;

import com.winlator.container.Shortcut;

import java.util.Locale;

/**
 * Picks the Windows desktop resolution for a game, for the phone screen or an external monitor.
 *
 * "Auto" makes the Wine desktop the same shape as the screen it is shown on (20:9 on most phones,
 * 16:9 on monitors), so nothing is wasted on black bars, at a height set by the quality preset.
 * Old games that switch to 640x480 or 800x600 are then scaled up by "Fill screen".
 *
 * Per-game values live in the shortcut's [Extra Data]:
 *   ppcResolution  "auto" | "manual" (manual = Winlator's own screenSize value, incl. "native")
 *   ppcQuality     performance | balanced | quality | max   (empty = the app-wide default)
 *   ppcScaleMode   fit | stretch
 *   ppcSharpPixels 1 = no smoothing when scaling up
 *   forceFullscreen (Winlator's own) 1 = scale game windows smaller than the desktop up to fill it
 */
public final class DisplaySettings {
    public static final String EXTRA_RESOLUTION = "ppcResolution";
    public static final String EXTRA_QUALITY = "ppcQuality";
    public static final String EXTRA_SCALE_MODE = "ppcScaleMode";
    public static final String EXTRA_SHARP_PIXELS = "ppcSharpPixels";
    public static final String EXTRA_FORCE_FULLSCREEN = "forceFullscreen";
    public static final String EXTRA_SCREEN_SIZE = "screenSize";

    public static final String RESOLUTION_AUTO = "auto";
    public static final String RESOLUTION_MANUAL = "manual";
    public static final String SCALE_FIT = "fit";
    public static final String SCALE_STRETCH = "stretch";

    public enum Quality {
        PERFORMANCE(540), BALANCED(720), QUALITY(1080), MAX(0);

        /** Desktop height in pixels; 0 = the screen's full resolution. */
        public final int height;

        Quality(int height) {
            this.height = height;
        }

        public static Quality fromName(String name, Quality fallback) {
            if (name == null || name.isEmpty()) return fallback;
            for (Quality quality : values()) if (quality.name().equalsIgnoreCase(name)) return quality;
            return fallback;
        }
    }

    private DisplaySettings() {}

    // ------------------------------------------------------------------ pure math (unit tested)

    /**
     * Desktop size with the same shape as the screen. Width and height are multiples of 8,
     * which Wine, DXVK and the GPU drivers all handle well, and never larger than the screen.
     */
    public static int[] autoResolution(int screenWidth, int screenHeight, Quality quality) {
        int longSide = Math.max(screenWidth, screenHeight);
        int shortSide = Math.min(screenWidth, screenHeight);
        if (longSide <= 0 || shortSide <= 0) return new int[]{1280, 720};

        int height = quality.height > 0 ? Math.min(quality.height, shortSide) : shortSide;
        height = Math.max(480, height);
        float aspect = (float)longSide / shortSide;
        int width = Math.round(height * aspect);

        width = Math.min(roundTo8(width), longSide - (longSide % 2));
        height = Math.min(roundTo8(height), shortSide - (shortSide % 2));
        return new int[]{Math.max(640, width), Math.max(480, height)};
    }

    /** "native" means the full size of the screen the game is shown on, in landscape. */
    public static int[] nativeResolution(int screenWidth, int screenHeight) {
        int longSide = Math.max(screenWidth, screenHeight);
        int shortSide = Math.min(screenWidth, screenHeight);
        return new int[]{longSide - (longSide % 2), shortSide - (shortSide % 2)};
    }

    private static int roundTo8(int value) {
        return Math.max(8, Math.round(value / 8f) * 8);
    }

    public static String format(int[] size) {
        return size[0] + "x" + size[1];
    }

    // ------------------------------------------------------------------ per-game settings

    /** Which resolution setting this game uses: "auto", or Winlator's screen size value ("1280x720", "native"). */
    public static String getResolutionValue(Shortcut shortcut, String containerScreenSize) {
        if (shortcut == null) return containerScreenSize;
        String mode = shortcut.getExtra(EXTRA_RESOLUTION);
        String screenSize = shortcut.getExtra(EXTRA_SCREEN_SIZE);
        if (mode.equals(RESOLUTION_AUTO)) return RESOLUTION_AUTO;
        if (mode.equals(RESOLUTION_MANUAL)) return !screenSize.isEmpty() ? screenSize : containerScreenSize;
        if (!screenSize.isEmpty()) return screenSize;
        // Games added through the library start on Auto.
        return !shortcut.getExtra(GameLibrary.EXTRA_GENRE).isEmpty() ? RESOLUTION_AUTO : containerScreenSize;
    }

    public static Quality getQuality(Shortcut shortcut, SharedPreferences preferences) {
        Quality fallback = PocketSettings.getDefaultQuality(preferences);
        return shortcut != null ? Quality.fromName(shortcut.getExtra(EXTRA_QUALITY), fallback) : fallback;
    }

    public static boolean isStretch(Shortcut shortcut) {
        return shortcut != null && shortcut.getExtra(EXTRA_SCALE_MODE).equals(SCALE_STRETCH);
    }

    public static boolean isSharpPixels(Shortcut shortcut) {
        return shortcut != null && shortcut.getExtra(EXTRA_SHARP_PIXELS).equals("1");
    }

    public static boolean isFillScreen(Shortcut shortcut) {
        return shortcut != null && shortcut.getExtra(EXTRA_FORCE_FULLSCREEN).equals("1");
    }

    /** Resolves a resolution value to a size for the given screen. */
    public static int[] resolve(String value, int screenWidth, int screenHeight, Quality quality) {
        if (RESOLUTION_AUTO.equals(value)) return autoResolution(screenWidth, screenHeight, quality);
        if ("native".equals(value)) return nativeResolution(screenWidth, screenHeight);
        try {
            String[] parts = value.toLowerCase(Locale.ENGLISH).split("x");
            int width = Integer.parseInt(parts[0].trim());
            int height = Integer.parseInt(parts[1].trim());
            if (width >= 320 && height >= 200) return new int[]{width, height};
        }
        catch (RuntimeException e) {
            // Falls through to a safe default.
        }
        return new int[]{1280, 720};
    }

    // ------------------------------------------------------------------ screens

    /** Real pixel size of the phone's own screen, in landscape (ignores the navigation bar). */
    public static int[] getPhoneScreenSize(Context context) {
        DisplayManager displayManager = (DisplayManager)context.getSystemService(Context.DISPLAY_SERVICE);
        Display display = displayManager != null ? displayManager.getDisplay(Display.DEFAULT_DISPLAY) : null;
        return getRealSize(display, 2400, 1080);
    }

    /** Real pixel size of the connected monitor, or null when there is none. */
    public static int[] getMonitorSize(Context context) {
        DisplayManager displayManager = (DisplayManager)context.getSystemService(Context.DISPLAY_SERVICE);
        Display display = ExternalDisplayController.selectDisplay(context, displayManager);
        return display != null ? getRealSize(display, 1920, 1080) : null;
    }

    private static int[] getRealSize(Display display, int fallbackWidth, int fallbackHeight) {
        if (display == null) return new int[]{fallbackWidth, fallbackHeight};
        Point size = new Point();
        display.getRealSize(size);
        if (size.x <= 0 || size.y <= 0) return new int[]{fallbackWidth, fallbackHeight};
        return new int[]{Math.max(size.x, size.y), Math.min(size.x, size.y)};
    }
}
