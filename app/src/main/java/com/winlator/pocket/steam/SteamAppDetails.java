package com.winlator.pocket.steam;

import java.util.Locale;

import in.dragonbra.javasteam.types.KeyValue;

/**
 * What an install needs from a game's Steam app info: its folder name, which .exe Steam starts
 * on Windows, and how big the Windows download is.
 */
public class SteamAppDetails {
    public final int appId;
    public final String name;
    /** Folder name Steam uses under steamapps/common, e.g. "Half-Life". */
    public final String installDir;
    /** Start .exe relative to the install folder, with forward slashes; empty if Steam doesn't say. */
    public final String launchExe;
    public final String launchArguments;
    /** Size on disk after install, in bytes; 0 when unknown. */
    public final long installSize;
    /** Bytes to download (compressed); 0 when unknown. */
    public final long downloadSize;
    /** "64", "32" or null: which Windows build to download (64-bit when the game has one). */
    public final String osArch;

    SteamAppDetails(int appId, String name, String installDir, String launchExe, String launchArguments, long installSize, long downloadSize, String osArch) {
        this.appId = appId;
        this.name = name;
        this.installDir = installDir;
        this.launchExe = launchExe;
        this.launchArguments = launchArguments;
        this.installSize = installSize;
        this.downloadSize = downloadSize;
        this.osArch = osArch;
    }

    public static SteamAppDetails parse(int appId, KeyValue app) {
        KeyValue common = app.get("common");
        KeyValue config = app.get("config");
        String name = text(common.get("name"));
        String installDir = text(config.get("installdir"));
        if (installDir.isEmpty()) installDir = name;

        // ---- start .exe: the default Windows launch option, preferring 64-bit and no beta branch
        String bestExe = "";
        String bestArgs = "";
        int bestScore = Integer.MIN_VALUE;
        for (KeyValue option : config.get("launch").getChildren()) {
            String exe = text(option.get("executable")).replace('\\', '/');
            if (!exe.toLowerCase(Locale.ENGLISH).endsWith(".exe")) continue;
            KeyValue optionConfig = option.get("config");
            String osList = text(optionConfig.get("oslist")).toLowerCase(Locale.ENGLISH);
            if (!osList.isEmpty() && !osList.contains("windows")) continue;
            if (!text(optionConfig.get("BetaKey")).isEmpty() || !text(optionConfig.get("betakey")).isEmpty()) continue;

            String type = text(option.get("type")).toLowerCase(Locale.ENGLISH);
            String arch = text(optionConfig.get("osarch"));
            String description = text(option.get("description")).toLowerCase(Locale.ENGLISH);
            int score = 0;
            if (type.isEmpty() || type.equals("default")) score += 20;
            if (type.equals("none") || type.equals("editor") || type.equals("server") || type.equals("vr")) score -= 30;
            if (arch.equals("64")) score += 5;
            if (description.contains("vr") || description.contains("server") || description.contains("editor") || description.contains("benchmark")) score -= 20;
            if (score > bestScore) {
                bestScore = score;
                bestExe = exe;
                bestArgs = text(option.get("arguments"));
            }
        }

        // ---- size: Windows depots in English (or language-neutral), 64-bit or arch-neutral
        long installSize = 0;
        long downloadSize = 0;
        boolean has64 = false;
        boolean has32 = false;
        for (KeyValue depot : app.get("depots").getChildren()) {
            if (!isDepot(depot)) continue;
            String arch = text(depot.get("config").get("osarch"));
            if (arch.equals("64")) has64 = true;
            if (arch.equals("32")) has32 = true;
        }
        for (KeyValue depot : app.get("depots").getChildren()) {
            if (!isDepot(depot)) continue;
            KeyValue depotConfig = depot.get("config");
            String osList = text(depotConfig.get("oslist")).toLowerCase(Locale.ENGLISH);
            if (!osList.isEmpty() && !osList.contains("windows")) continue;
            String arch = text(depotConfig.get("osarch"));
            if (!arch.isEmpty() && !arch.equals(has64 ? "64" : arch)) continue;
            String language = text(depotConfig.get("language")).toLowerCase(Locale.ENGLISH);
            if (!language.isEmpty() && !language.equals("english")) continue;
            if (!text(depot.get("depotfromapp")).isEmpty()) continue; // shared redistributables, small

            KeyValue publicManifest = depot.get("manifests").get("public");
            long size = number(publicManifest.get("size"));
            long download = number(publicManifest.get("download"));
            if (size == 0) size = number(depot.get("maxsize"));
            installSize += size;
            downloadSize += download > 0 ? download : size;
        }

        String osArch = has64 ? "64" : (has32 ? "32" : null);
        return new SteamAppDetails(appId, name, installDir, bestExe, bestArgs, installSize, downloadSize, osArch);
    }

    /** Depot sections have numeric names; "branches", "baselanguages" etc. don't. */
    private static boolean isDepot(KeyValue keyValue) {
        String name = keyValue.getName();
        return name != null && !name.isEmpty() && name.matches("[0-9]+");
    }

    private static String text(KeyValue keyValue) {
        String value = keyValue != null ? keyValue.getValue() : null;
        return value != null ? value.trim() : "";
    }

    private static long number(KeyValue keyValue) {
        try {
            return Long.parseLong(text(keyValue));
        }
        catch (NumberFormatException e) {
            return 0;
        }
    }
}
