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
                String assetPath = ASSET_DIR + "/" + assetFile;
                if (!target.isFile()) FileUtils.copy(context, assetPath, target);
                else if (isUnchangedOldVersion(id, target) && !sha1(target).equals(sha1(context.getAssets().open(assetPath)))) {
                    // An older layout the user never edited: replace it with the improved one.
                    FileUtils.copy(context, assetPath, target);
                }
            }
        }
        catch (IOException e) {
            // Missing layouts only mean the game starts without on-screen controls.
        }
    }

    /**
     * SHA-1 of earlier versions of each layout as the app installed them. A file that still matches one of
     * these was never edited, so it's safe to update; edited layouts are left alone.
     */
    private static final java.util.Map<Integer, String[]> OLD_VERSIONS = new java.util.HashMap<>();
    static {
        // 108 v1: COIN = Alt, START = Enter (NeoRAGEx uses 3 for coin and 1 for start)
        OLD_VERSIONS.put(108, new String[]{"26c2d3b57ea83a9909e81c69aa7df6274ff82182"});
    }

    private static boolean isUnchangedOldVersion(int id, File file) {
        String[] hashes = OLD_VERSIONS.get(id);
        if (hashes == null) return false;
        try {
            String hash = sha1(new java.io.FileInputStream(file));
            for (String old : hashes) if (old.equals(hash)) return true;
        }
        catch (IOException e) {}
        return false;
    }

    private static String sha1(File file) throws IOException {
        return sha1(new java.io.FileInputStream(file));
    }

    private static String sha1(java.io.InputStream in) throws IOException {
        try (java.io.InputStream input = in) {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-1");
            byte[] buffer = new byte[8192];
            int n;
            while ((n = input.read(buffer)) > 0) digest.update(buffer, 0, n);
            StringBuilder hex = new StringBuilder();
            for (byte b : digest.digest()) hex.append(String.format("%02x", b));
            return hex.toString();
        }
        catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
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
