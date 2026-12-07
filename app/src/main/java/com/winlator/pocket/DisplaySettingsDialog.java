package com.winlator.pocket;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.preference.PreferenceManager;

import com.winlator.R;
import com.winlator.container.Shortcut;
import com.winlator.contentdialog.ContentDialog;
import com.winlator.core.AppUtils;

/** Per-game "Resolution & display" settings, with a live preview for the phone and the monitor. */
public class DisplaySettingsDialog extends ContentDialog {
    /** Values behind the resolution list; index 0 and 1 are the special modes. */
    private static final String[] RESOLUTION_VALUES = {
        DisplaySettings.RESOLUTION_AUTO, "native",
        "640x480", "800x600", "1024x768", "1280x960",
        "1280x720", "1366x768", "1600x900", "1920x1080"
    };
    private static final String[] RESOLUTION_LABEL_SUFFIX = {
        "", "", " (4:3)", " (4:3)", " (4:3)", " (4:3)", " (16:9)", " (16:9)", " (16:9)", " (16:9)"
    };

    private final Shortcut shortcut;
    private final SharedPreferences preferences;
    private final Spinner sResolution;
    private final Spinner sQuality;
    private final TextView tvPreview;
    private final View llQuality;

    public DisplaySettingsDialog(Context context, Shortcut shortcut, Runnable onSaved) {
        super(context, R.layout.ppc_display_dialog);
        this.shortcut = shortcut;
        this.preferences = PreferenceManager.getDefaultSharedPreferences(context);
        setTitle(R.string.ppc_display_settings);

        sResolution = findViewById(R.id.SResolution);
        sQuality = findViewById(R.id.SQuality);
        tvPreview = findViewById(R.id.TVResolutionPreview);
        llQuality = findViewById(R.id.LLQuality);
        final Spinner sScaling = findViewById(R.id.SScaling);
        final CheckBox cbFillScreen = findViewById(R.id.CBFillScreen);
        final CheckBox cbSharpPixels = findViewById(R.id.CBSharpPixels);

        // Resolution list
        String[] resolutionLabels = new String[RESOLUTION_VALUES.length];
        resolutionLabels[0] = context.getString(R.string.ppc_res_auto);
        resolutionLabels[1] = context.getString(R.string.ppc_res_native);
        for (int i = 2; i < RESOLUTION_VALUES.length; i++) resolutionLabels[i] = RESOLUTION_VALUES[i] + RESOLUTION_LABEL_SUFFIX[i];
        sResolution.setAdapter(new ArrayAdapter<>(context, android.R.layout.simple_spinner_dropdown_item, resolutionLabels));

        String current = DisplaySettings.getResolutionValue(shortcut, shortcut.container.getScreenSize());
        int resolutionIndex = 0;
        for (int i = 0; i < RESOLUTION_VALUES.length; i++) if (RESOLUTION_VALUES[i].equals(current)) resolutionIndex = i;
        // A custom size from Winlator's own settings that isn't in the list: show it as an extra entry.
        if (resolutionIndex == 0 && !current.equals(DisplaySettings.RESOLUTION_AUTO)) {
            String[] withCustom = new String[resolutionLabels.length + 1];
            System.arraycopy(resolutionLabels, 0, withCustom, 0, resolutionLabels.length);
            withCustom[resolutionLabels.length] = current;
            sResolution.setAdapter(new ArrayAdapter<>(context, android.R.layout.simple_spinner_dropdown_item, withCustom));
            resolutionIndex = resolutionLabels.length;
        }
        sResolution.setSelection(resolutionIndex);
        final String customValue = resolutionIndex >= RESOLUTION_VALUES.length ? current : null;

        // Quality list: index 0 = follow the app default
        DisplaySettings.Quality defaultQuality = PocketSettings.getDefaultQuality(preferences);
        String[] qualityLabels = {
            context.getString(R.string.ppc_quality_default, context.getString(qualityLabel(defaultQuality))),
            context.getString(R.string.ppc_quality_performance),
            context.getString(R.string.ppc_quality_balanced),
            context.getString(R.string.ppc_quality_quality),
            context.getString(R.string.ppc_quality_max)
        };
        sQuality.setAdapter(new ArrayAdapter<>(context, android.R.layout.simple_spinner_dropdown_item, qualityLabels));
        String savedQuality = shortcut.getExtra(DisplaySettings.EXTRA_QUALITY);
        sQuality.setSelection(savedQuality.isEmpty() ? 0 : 1 + DisplaySettings.Quality.fromName(savedQuality, defaultQuality).ordinal());

        // Scaling
        sScaling.setAdapter(new ArrayAdapter<>(context, android.R.layout.simple_spinner_dropdown_item,
            new String[]{context.getString(R.string.ppc_scale_fit), context.getString(R.string.ppc_scale_stretch)}));
        sScaling.setSelection(DisplaySettings.isStretch(shortcut) ? 1 : 0);
        cbFillScreen.setChecked(DisplaySettings.isFillScreen(shortcut));
        cbSharpPixels.setChecked(DisplaySettings.isSharpPixels(shortcut));

        SimpleItemSelectedListener update = new SimpleItemSelectedListener((position) -> updatePreview(customValue));
        sResolution.setOnItemSelectedListener(update);
        sQuality.setOnItemSelectedListener(update);
        updatePreview(customValue);

        setOnConfirmCallback(() -> {
            int index = sResolution.getSelectedItemPosition();
            String value = index < RESOLUTION_VALUES.length ? RESOLUTION_VALUES[index] : customValue;
            if (DisplaySettings.RESOLUTION_AUTO.equals(value)) {
                shortcut.putExtra(DisplaySettings.EXTRA_RESOLUTION, DisplaySettings.RESOLUTION_AUTO);
                shortcut.putExtra(DisplaySettings.EXTRA_SCREEN_SIZE, null);
            }
            else {
                shortcut.putExtra(DisplaySettings.EXTRA_RESOLUTION, DisplaySettings.RESOLUTION_MANUAL);
                shortcut.putExtra(DisplaySettings.EXTRA_SCREEN_SIZE, value);
            }

            int qualityIndex = sQuality.getSelectedItemPosition();
            shortcut.putExtra(DisplaySettings.EXTRA_QUALITY, qualityIndex <= 0 ? null : DisplaySettings.Quality.values()[qualityIndex - 1].name());
            shortcut.putExtra(DisplaySettings.EXTRA_SCALE_MODE, sScaling.getSelectedItemPosition() == 1 ? DisplaySettings.SCALE_STRETCH : null);
            shortcut.putExtra(DisplaySettings.EXTRA_FORCE_FULLSCREEN, cbFillScreen.isChecked() ? "1" : null);
            shortcut.putExtra(DisplaySettings.EXTRA_SHARP_PIXELS, cbSharpPixels.isChecked() ? "1" : null);
            shortcut.saveData();
            AppUtils.showToast(context, R.string.ppc_display_saved);
            if (onSaved != null) onSaved.run();
        });
    }

    private DisplaySettings.Quality selectedQuality() {
        int index = sQuality.getSelectedItemPosition();
        return index <= 0 ? PocketSettings.getDefaultQuality(preferences) : DisplaySettings.Quality.values()[index - 1];
    }

    private void updatePreview(String customValue) {
        int index = sResolution.getSelectedItemPosition();
        String value = index < RESOLUTION_VALUES.length ? RESOLUTION_VALUES[Math.max(0, index)] : customValue;
        boolean isAuto = DisplaySettings.RESOLUTION_AUTO.equals(value);
        llQuality.setVisibility(isAuto ? View.VISIBLE : View.GONE);

        Context context = getContext();
        DisplaySettings.Quality quality = selectedQuality();
        int[] phone = DisplaySettings.getPhoneScreenSize(context);
        int[] monitor = DisplaySettings.getMonitorSize(context);
        String phoneText = context.getString(R.string.ppc_preview_phone, DisplaySettings.format(DisplaySettings.resolve(value, phone[0], phone[1], quality)));
        String monitorText = monitor != null ?
            context.getString(R.string.ppc_preview_monitor, DisplaySettings.format(DisplaySettings.resolve(value, monitor[0], monitor[1], quality))) :
            context.getString(R.string.ppc_preview_monitor_example, DisplaySettings.format(DisplaySettings.resolve(value, 1920, 1080, quality)));
        tvPreview.setText(phoneText + "\n" + monitorText);
    }

    public static int qualityLabel(DisplaySettings.Quality quality) {
        switch (quality) {
            case PERFORMANCE: return R.string.ppc_quality_performance;
            case QUALITY: return R.string.ppc_quality_quality;
            case MAX: return R.string.ppc_quality_max;
            default: return R.string.ppc_quality_balanced;
        }
    }
}
