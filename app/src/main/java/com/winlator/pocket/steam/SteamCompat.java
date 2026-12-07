package com.winlator.pocket.steam;

import android.content.Context;

import com.winlator.core.FileUtils;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "Steam compatibility": lets Steam games start without the Steam client.
 *
 * Steam games talk to Steam through steam_api.dll (32-bit) or steam_api64.dll (64-bit). This swaps them
 * for the open-source Goldberg Steam Emulator (gbe_fork, LGPL-3.0, https://github.com/Detanup01/gbe_fork),
 * bundled in assets/pocket/goldberg/, and writes its settings (game id, account name, language) to a
 * steam_settings folder next to each DLL. The game's own DLLs are kept as *.orig and can be restored.
 * It does not remove any copy protection.
 */
public final class SteamCompat {
    public static final String ASSET_DIR = "pocket/goldberg";
    public static final String EXTRA_ENABLED = "ppcSteamCompat";
    public static final String EXTRA_APP_ID = "steamAppId";
    static final String DLL_32 = "steam_api.dll";
    static final String DLL_64 = "steam_api64.dll";
    static final String BACKUP_SUFFIX = ".orig";
    static final String SETTINGS_DIR = "steam_settings";
    /** Marks steam_settings folders this app created, so restoring never deletes a game's own. */
    static final String MARKER = ".pocketpcgaming";
    private static final int MAX_DEPTH = 6;
    static final String INTERFACES_FILE = "steam_interfaces.txt";
    /**
     * Steam interface version names, e.g. SteamClient012, SteamUser016, STEAMAPPS_INTERFACE_VERSION005.
     * Older games ask for older versions; the stand-in only offers them when they are listed in
     * steam_settings/steam_interfaces.txt (what gbe_fork's generate_interfaces tool produces).
     */
    private static final Pattern INTERFACE_NAME = Pattern.compile(
        "(?:Steam[A-Z][A-Za-z]*|STEAM[A-Z]+_INTERFACE_V(?:ERSION)?_?)[0-9]{3}");

    public interface DllSource {
        InputStream open(String dllName) throws IOException;
    }

    private SteamCompat() {}

    /** True when the stand-in DLLs were bundled into the app (see README: Steam compatibility). */
    public static boolean isAvailable(Context context) {
        return hasAsset(context, DLL_32) && hasAsset(context, DLL_64);
    }

    private static boolean hasAsset(Context context, String name) {
        try (InputStream in = context.getAssets().open(ASSET_DIR + "/" + name)) {
            return in.read() != -1;
        }
        catch (IOException e) {
            return false;
        }
    }

    public static DllSource assetSource(Context context) {
        return (dllName) -> context.getAssets().open(ASSET_DIR + "/" + dllName);
    }

    /** All steam_api(64).dll files in the game folder (not the .orig backups). */
    public static List<File> findSteamApiDlls(File gameDir) {
        ArrayList<File> found = new ArrayList<>();
        collect(gameDir, 0, found);
        return found;
    }

    private static void collect(File dir, int depth, List<File> out) {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (file.isDirectory()) {
                if (depth < MAX_DEPTH && !file.getName().equalsIgnoreCase(SETTINGS_DIR)) collect(file, depth + 1, out);
                continue;
            }
            String name = file.getName().toLowerCase(Locale.ENGLISH);
            if (name.equals(DLL_32) || name.equals(DLL_64)) out.add(file);
        }
    }

    /** True when the game folder has DLLs that were swapped by {@link #apply}. */
    public static boolean isApplied(File gameDir) {
        for (File dll : findSteamApiDlls(gameDir)) {
            if (new File(dll.getParentFile(), dll.getName() + BACKUP_SUFFIX).isFile()) return true;
        }
        return false;
    }

    /**
     * Swaps every steam_api DLL in gameDir for the stand-in and writes its settings.
     * @return how many DLLs were set up (0 = the game doesn't use steam_api, nothing to do)
     */
    public static int apply(File gameDir, int appId, String accountName, DllSource source) throws IOException {
        int count = 0;
        for (File dll : findSteamApiDlls(gameDir)) {
            boolean is64 = dll.getName().equalsIgnoreCase(DLL_64);
            File backup = new File(dll.getParentFile(), dll.getName() + BACKUP_SUFFIX);
            if (!backup.exists() && !dll.renameTo(backup)) throw new IOException("Cannot back up " + dll.getPath());
            Set<String> interfaces = readInterfaceNames(backup);

            try (InputStream in = source.open(is64 ? DLL_64 : DLL_32); OutputStream out = new FileOutputStream(dll)) {
                byte[] buffer = new byte[65536];
                int read;
                while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
            }
            File settingsDir = new File(dll.getParentFile(), SETTINGS_DIR);
            writeSettings(settingsDir, appId, accountName);
            writeInterfaces(settingsDir, interfaces);
            count++;
        }
        return count;
    }

    /** Puts the game's own DLLs back and removes the settings this app wrote. */
    public static int restore(File gameDir) {
        int count = 0;
        for (File dll : findSteamApiDlls(gameDir)) {
            File backup = new File(dll.getParentFile(), dll.getName() + BACKUP_SUFFIX);
            if (!backup.isFile()) continue;
            if (dll.delete() && backup.renameTo(dll)) count++;
            File settings = new File(dll.getParentFile(), SETTINGS_DIR);
            if (new File(settings, MARKER).isFile()) FileUtils.delete(settings);
        }
        return count;
    }

    static void writeSettings(File settingsDir, int appId, String accountName) throws IOException {
        // A steam_settings folder the game shipped itself is never marked, so restore() leaves it alone.
        boolean gamesOwnFolder = settingsDir.isDirectory() && !new File(settingsDir, MARKER).isFile();
        if (!settingsDir.isDirectory() && !settingsDir.mkdirs()) throw new IOException("Cannot create " + settingsDir.getPath());
        String name = accountName != null && !accountName.trim().isEmpty() ? accountName.trim().replaceAll("[\\r\\n=\\[\\]]", "") : "Player";

        if (!gamesOwnFolder) write(new File(settingsDir, MARKER), "Created by Pocket PC Gaming (Steam compatibility). Safe to delete.\n");
        write(new File(settingsDir, "steam_appid.txt"), appId + "\n");
        write(new File(settingsDir, "configs.user.ini"),
            "[user::general]\n" +
            "account_name=" + name + "\n" +
            "language=english\n");
        write(new File(settingsDir, "configs.main.ini"),
            "[main::connectivity]\n" +
            "disable_networking=0\n" +
            "offline=0\n");
    }

    /** The Steam interface versions the game's original steam_api DLL was built with. */
    static Set<String> readInterfaceNames(File originalDll) throws IOException {
        byte[] data = java.nio.file.Files.readAllBytes(originalDll.toPath());
        LinkedHashSet<String> names = new LinkedHashSet<>();
        StringBuilder run = new StringBuilder();
        for (int i = 0; i <= data.length; i++) {
            int b = i < data.length ? data[i] & 0xff : 0;
            if (b >= 0x20 && b < 0x7f) {
                run.append((char)b);
                continue;
            }
            if (run.length() >= 8) {
                Matcher m = INTERFACE_NAME.matcher(run);
                while (m.find()) names.add(m.group());
            }
            run.setLength(0);
        }
        return names;
    }

    static void writeInterfaces(File settingsDir, Set<String> interfaces) throws IOException {
        if (interfaces.isEmpty()) return;
        File file = new File(settingsDir, INTERFACES_FILE);
        boolean ours = new File(settingsDir, MARKER).isFile();
        if (file.isFile() && !ours) return; // keep a list the game shipped itself
        StringBuilder text = new StringBuilder();
        for (String name : interfaces) text.append(name).append('\n');
        write(file, text.toString());
    }

    private static void write(File file, String text) throws IOException {
        try (OutputStream out = new FileOutputStream(file)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }
}
