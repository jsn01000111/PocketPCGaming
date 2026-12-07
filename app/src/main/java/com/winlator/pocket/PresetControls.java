package com.winlator.pocket;

import android.content.Context;

import com.winlator.core.FileUtils;
import com.winlator.inputcontrols.ControlsProfile;
import com.winlator.inputcontrols.InputControlsManager;

import java.io.File;
import java.io.IOException;

/** Installs the Pocket PC Gaming controls layouts (racing, action, strategy, platformer, fighting, RPG, sim, Neo Geo) into the profiles folder. */
public final class PresetControls {
    private static final String ASSET_DIR = "pocket/profiles";

    private PresetControls() {}

    public static void installIfNeeded(Context context) {
        // Let Winlator copy its own default profiles first; it only does that while the folder is empty.
        new InputControlsManager(context).loadProfiles(false);

        try {
            String[] assetFiles = context.getAssets().list(ASSET_DIR);
            if (assetFiles == null) return;
            for (String assetFile : assetFiles) {
                int id = parseId(assetFile);
                if (id <= 0) continue;
                File target = ControlsProfile.getProfileFile(context, id);
                if (!target.isFile()) FileUtils.copy(context, ASSET_DIR + "/" + assetFile, target);
            }
        }
        catch (IOException e) {
            // Missing layouts only mean the game starts without on-screen controls.
        }
    }

    /** "controls-101.icp" -> 101 */
    private static int parseId(String fileName) {
        try {
            return Integer.parseInt(fileName.replaceAll("[^0-9]", ""));
        }
        catch (NumberFormatException e) {
            return 0;
        }
    }
}
