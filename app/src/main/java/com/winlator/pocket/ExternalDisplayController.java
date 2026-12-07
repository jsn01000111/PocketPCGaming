package com.winlator.pocket;

import android.app.Activity;
import android.app.Presentation;
import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;

/**
 * Shows the game on a monitor connected over USB-C (DisplayPort Alt Mode), HDMI adapter or wireless display,
 * while the phone screen stays free to be a touchpad / controller.
 *
 * The game's GL view is placed on the monitor when the game starts. It cannot move between screens while
 * the game runs: moving it would destroy its OpenGL context, which the renderers share. So a monitor
 * plugged in mid-game only shows a hint, and an unplugged monitor ends the session cleanly.
 */
public class ExternalDisplayController implements DisplayManager.DisplayListener {
    public interface Listener {
        void onExternalDisplayLost();
        void onExternalDisplayConnected();
    }

    private final Activity activity;
    private final DisplayManager displayManager;
    private final Listener listener;
    private Presentation presentation;
    private int displayId = -1;
    private boolean releasing = false;
    private boolean registered = false;
    private static final String PREF_DISPLAY = "ppc_preferred_display_name";

    public ExternalDisplayController(Activity activity, Listener listener) {
        this.activity = activity;
        this.listener = listener;
        this.displayManager = (DisplayManager)activity.getSystemService(Context.DISPLAY_SERVICE);
    }

    public static Display findExternalDisplay(DisplayManager displayManager) {
        if (displayManager == null) return null;
        for (Display display : displayManager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)) {
            if (display.getDisplayId() != Display.DEFAULT_DISPLAY && display.isValid()) return display;
        }
        return null;
    }

    public static Display selectDisplay(Context context, DisplayManager manager) {
        if (manager == null) return null;
        String preferred = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context).getString(PREF_DISPLAY, "");
        for (Display d : manager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)) {
            if (d.isValid() && d.getDisplayId() != Display.DEFAULT_DISPLAY && d.getName().equals(preferred)) return d;
        }
        return findExternalDisplay(manager);
    }

    public boolean isOnExternalDisplay() {
        return presentation != null;
    }

    /** Starts watching for monitors being plugged in or out. */
    public void startListening() {
        if (!registered && displayManager != null) {
            displayManager.registerDisplayListener(this, new Handler(Looper.getMainLooper()));
            registered = true;
        }
    }

    /** Puts contentView full screen on the external display. Returns false when there is none. */
    public boolean showOnExternalDisplay(View contentView) {
        Display display = selectDisplay(activity, displayManager);
        if (display == null) return false;

        if (presentation != null || releasing) return false;
        Presentation newPresentation = new Presentation(activity, display, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        Window window = newPresentation.getWindow();
        if (window != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        }

        try {
        if (contentView.getParent() instanceof ViewGroup) ((ViewGroup)contentView.getParent()).removeView(contentView);
        newPresentation.setContentView(contentView, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        newPresentation.setCancelable(false);
        newPresentation.setOnDismissListener((dialog) -> {
            boolean wasShowing = presentation != null;
            presentation = null;
            if (wasShowing && !releasing && listener != null) listener.onExternalDisplayLost();
        });

            newPresentation.show();
        }
        catch (RuntimeException e) {
            if (contentView.getParent() instanceof ViewGroup) ((ViewGroup)contentView.getParent()).removeView(contentView);
            newPresentation.setOnDismissListener(null);
            try { newPresentation.dismiss(); } catch (RuntimeException ignored) {}
            android.util.Log.w("PPCDisplay", "External presentation failed", e);
            return false;
        }

        View decorView = window != null ? window.getDecorView() : null;
        if (decorView != null) {
            decorView.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }

        presentation = newPresentation;
        displayId = display.getDisplayId();
        startListening();
        return true;
    }

    public void release() {
        releasing = true;
        if (registered && displayManager != null) displayManager.unregisterDisplayListener(this);
        registered = false;
        if (presentation != null) {
            try {
                presentation.dismiss();
            }
            catch (RuntimeException e) {
                // The display may already be gone.
            }
            presentation = null;
        }
    }

    @Override
    public void onDisplayAdded(int id) {
        if (presentation == null && !releasing && listener != null && findExternalDisplay(displayManager) != null) {
            listener.onExternalDisplayConnected();
        }
    }

    @Override
    public void onDisplayRemoved(int id) {
        if (presentation != null && id == displayId && !releasing) {
            Presentation lost = presentation;
            presentation = null;
            displayId = -1;
            lost.setOnDismissListener(null);
            try { lost.dismiss(); } catch (RuntimeException ignored) {}
            if (listener != null) listener.onExternalDisplayLost();
        }
    }

    @Override
    public void onDisplayChanged(int id) {}
}
