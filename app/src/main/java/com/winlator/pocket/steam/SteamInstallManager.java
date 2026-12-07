package com.winlator.pocket.steam;

import android.content.Context;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;

import com.winlator.R;
import com.winlator.container.Container;
import com.winlator.container.ContainerManager;
import com.winlator.container.Shortcut;
import com.winlator.core.FileUtils;
import com.winlator.pocket.ExeDetector;
import com.winlator.pocket.GameGenre;
import com.winlator.pocket.GameImporter;
import com.winlator.pocket.GameLibrary;
import com.winlator.pocket.GenreDetector;
import com.winlator.pocket.PresetControls;
import com.winlator.win32.PEParser;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import in.dragonbra.javasteam.depotdownloader.DepotDownloader;
import in.dragonbra.javasteam.depotdownloader.IDownloadListener;
import in.dragonbra.javasteam.depotdownloader.data.AppItem;
import in.dragonbra.javasteam.depotdownloader.data.DownloadItem;

/**
 * Downloads Steam games with JavaSteam's depot downloader (MIT license), one at a time, into
 * C:\Games\Steam\<folder> of a container, then adds them to the Game Library.
 *
 * Pausing stops the downloader; resuming starts it again on the same folder, and it only fetches
 * the parts that are missing or damaged (files are checked against Steam's checksums).
 */
public final class SteamInstallManager {
    public enum Status {QUEUED, PREPARING, DOWNLOADING, PAUSED, FAILED, INSTALLING, INSTALLED}

    public interface Listener {
        void onInstallsChanged();
    }

    public static class Install {
        public int appId;
        public String name = "";
        public int containerId;
        public String installPath = "";
        public String launchExe = "";
        public String launchArguments = "";
        public String osArch;
        public long totalBytes;
        public volatile long doneBytes;
        public volatile double bytesPerSecond;
        public volatile Status status = Status.QUEUED;
        public volatile String message;
        public String shortcutPath = "";

        public int percent() {
            if (totalBytes <= 0) return -1;
            return (int)Math.max(0, Math.min(100, doneBytes * 100 / totalBytes));
        }

        public boolean isActive() {
            return status == Status.QUEUED || status == Status.PREPARING || status == Status.DOWNLOADING || status == Status.INSTALLING;
        }

        JSONObject toJSON() throws JSONException {
            JSONObject object = new JSONObject();
            object.put("appId", appId);
            object.put("name", name);
            object.put("containerId", containerId);
            object.put("installPath", installPath);
            object.put("launchExe", launchExe);
            object.put("launchArguments", launchArguments);
            object.put("osArch", osArch != null ? osArch : "");
            object.put("totalBytes", totalBytes);
            object.put("doneBytes", doneBytes);
            // A download that was running when the app closed comes back as paused.
            Status saved = isActive() ? Status.PAUSED : status;
            object.put("status", saved.name());
            object.put("message", message != null ? message : "");
            object.put("shortcutPath", shortcutPath);
            return object;
        }

        static Install fromJSON(JSONObject object) {
            Install install = new Install();
            install.appId = object.optInt("appId");
            install.name = object.optString("name");
            install.containerId = object.optInt("containerId");
            install.installPath = object.optString("installPath");
            install.launchExe = object.optString("launchExe");
            install.launchArguments = object.optString("launchArguments");
            String arch = object.optString("osArch");
            install.osArch = arch.isEmpty() ? null : arch;
            install.totalBytes = object.optLong("totalBytes");
            install.doneBytes = object.optLong("doneBytes");
            try {
                install.status = Status.valueOf(object.optString("status", Status.PAUSED.name()));
            }
            catch (IllegalArgumentException e) {
                install.status = Status.PAUSED;
            }
            String message = object.optString("message");
            install.message = message.isEmpty() ? null : message;
            install.shortcutPath = object.optString("shortcutPath");
            return install;
        }
    }

    private static SteamInstallManager instance;

    private final Context context;
    private final File stateFile;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService runner = Executors.newSingleThreadExecutor();
    private final LinkedHashMap<Integer, Install> installs = new LinkedHashMap<>();
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();

    private volatile Install current;
    private volatile DepotDownloader downloader;
    private volatile CompletableFuture<String> currentResult;
    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;
    private long lastNotify;

    private SteamInstallManager(Context context) {
        this.context = context.getApplicationContext();
        File dir = new File(this.context.getFilesDir(), "pocket/steam");
        if (!dir.isDirectory()) dir.mkdirs();
        stateFile = new File(dir, "installs.json");
        load();
    }

    public static synchronized SteamInstallManager get(Context context) {
        if (instance == null) instance = new SteamInstallManager(context);
        return instance;
    }

    public void addListener(Listener listener) {
        if (!listeners.contains(listener)) listeners.add(listener);
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    public synchronized Install getInstall(int appId) {
        Install install = installs.get(appId);
        // The game was removed from the library meanwhile: forget it.
        if (install != null && install.status == Status.INSTALLED && !new File(install.shortcutPath).isFile()) {
            installs.remove(appId);
            save();
            return null;
        }
        return install;
    }

    public synchronized List<Install> getAll() {
        return new ArrayList<>(installs.values());
    }

    // ------------------------------------------------------------------ actions (main thread)

    /** Folder a game goes to in this container: C:\Games\Steam\<Steam's folder name>. */
    public static File installFolder(Container container, SteamAppDetails details) {
        return new File(new File(GameImporter.getGamesRoot(container), "Steam"), GameImporter.safeFileName(details.installDir));
    }

    public synchronized void install(SteamAppDetails details, Container container) {
        Install install = new Install();
        install.appId = details.appId;
        install.name = details.name;
        install.containerId = container.id;
        install.installPath = installFolder(container, details).getPath();
        install.launchExe = details.launchExe;
        install.launchArguments = details.launchArguments;
        install.osArch = details.osArch;
        install.totalBytes = details.installSize;
        install.status = Status.QUEUED;
        installs.put(details.appId, install);
        save();
        notifyChanged();
        enqueue(install);
    }

    public synchronized void resume(int appId) {
        Install install = installs.get(appId);
        if (install == null || install.isActive() || install.status == Status.INSTALLED) return;
        install.status = Status.QUEUED;
        install.message = null;
        save();
        notifyChanged();
        enqueue(install);
    }

    public void pause(int appId) {
        Install install;
        synchronized (this) {
            install = installs.get(appId);
            if (install == null || !install.isActive()) return;
            if (install != current) {
                // Still waiting in the queue.
                install.status = Status.PAUSED;
                save();
                notifyChanged();
                return;
            }
        }
        stopCurrent("paused");
    }

    /** Stops the download and deletes everything downloaded so far. */
    public void cancel(int appId) {
        Install install;
        synchronized (this) {
            install = installs.get(appId);
            if (install == null) return;
        }
        if (install == current) stopCurrent("cancelled");
        final Install removed;
        synchronized (this) {
            removed = installs.remove(appId);
            save();
        }
        notifyChanged();
        if (removed != null && removed.status != Status.INSTALLED) {
            runner.execute(() -> deleteInstallFolder(removed));
        }
    }

    /** Removes an installed game from the library and deletes its files. */
    public void uninstall(int appId) {
        Install install;
        synchronized (this) {
            install = installs.remove(appId);
            save();
        }
        notifyChanged();
        if (install == null) return;
        final Install removed = install;
        runner.execute(() -> {
            GameLibrary library = new GameLibrary(context);
            for (GameLibrary.Game game : library.loadGames()) {
                if (game.shortcut.file.getPath().equals(removed.shortcutPath)) {
                    library.removeGame(game, true);
                    return;
                }
            }
            deleteInstallFolder(removed);
        });
    }

    // ------------------------------------------------------------------ download loop (runner thread)

    private void enqueue(Install install) {
        runner.execute(() -> {
            synchronized (this) {
                if (install.status != Status.QUEUED || installs.get(install.appId) != install) return;
            }
            runDownload(install);
            synchronized (this) {
                boolean anyActive = false;
                for (Install other : installs.values()) anyActive |= other.isActive();
                if (!anyActive) mainHandler.post(this::stopBackgroundMode);
            }
        });
    }

    private void runDownload(Install install) {
        SteamSession session = SteamSession.get(context);
        current = install;
        install.status = Status.PREPARING;
        install.bytesPerSecond = 0;
        notifyChanged();
        mainHandler.post(() -> startBackgroundMode(install));

        if (!session.isSignedIn() || session.getSteamClient() == null || session.getLicenses() == null) {
            fail(install, context.getString(R.string.ppc_steam_need_sign_in));
            current = null;
            return;
        }

        File folder = new File(install.installPath);
        if (!folder.isDirectory() && !folder.mkdirs()) {
            fail(install, "Cannot create " + folder.getPath());
            current = null;
            return;
        }

        CompletableFuture<String> result = new CompletableFuture<>();
        currentResult = result;
        final HashMap<Integer, Long> depotBytes = new HashMap<>();
        final long startDone = install.doneBytes;
        final long[] speedSample = {System.currentTimeMillis(), 0};

        IDownloadListener listener = new IDownloadListener() {
            @Override
            public void onItemAdded(DownloadItem item) {}

            @Override
            public void onDownloadStarted(DownloadItem item) {
                install.status = Status.DOWNLOADING;
                notifyChanged();
            }

            @Override
            public void onDownloadCompleted(DownloadItem item) {
                result.complete("done");
            }

            @Override
            public void onDownloadFailed(DownloadItem item, Throwable error) {
                String text = error != null && error.getMessage() != null ? error.getMessage() : String.valueOf(error);
                result.complete("failed:" + text);
            }

            @Override
            public void onStatusUpdate(String message) {
                if (install.doneBytes == 0) {
                    install.message = message;
                    notifyThrottled(install);
                }
            }

            @Override
            public void onFileCompleted(int depotId, String fileName, float depotPercentComplete) {}

            @Override
            public void onChunkCompleted(int depotId, float depotPercentComplete, long compressedBytes, long uncompressedBytes) {
                long total;
                synchronized (depotBytes) {
                    depotBytes.put(depotId, uncompressedBytes);
                    total = 0;
                    for (long bytes : depotBytes.values()) total += bytes;
                }
                install.status = Status.DOWNLOADING;
                install.message = null;
                install.doneBytes = Math.max(startDone, total);
                if (install.totalBytes > 0 && install.doneBytes > install.totalBytes) install.totalBytes = install.doneBytes;

                long now = System.currentTimeMillis();
                synchronized (speedSample) {
                    if (now - speedSample[0] >= 1000) {
                        install.bytesPerSecond = (total - speedSample[1]) * 1000.0 / (now - speedSample[0]);
                        speedSample[0] = now;
                        speedSample[1] = total;
                    }
                }
                notifyThrottled(install);
            }

            @Override
            public void onDepotCompleted(int depotId, long compressedBytes, long uncompressedBytes) {}
        };

        DepotDownloader depotDownloader = null;
        String outcome;
        try {
            depotDownloader = new DepotDownloader(session.getSteamClient(), session.getLicenses(), false, false, 6);
            downloader = depotDownloader;
            depotDownloader.addListener(listener);
            AppItem item = new AppItem(install.appId, false, install.installPath, null, null,
                false, "windows", false, install.osArch, false, "english");
            depotDownloader.add(item);
            depotDownloader.finishAdding();
            outcome = result.get();
        }
        catch (Exception e) {
            outcome = result.isDone() ? result.getNow("failed:") : "failed:" + (e.getMessage() != null ? e.getMessage() : e.toString());
        }
        finally {
            downloader = null;
            currentResult = null;
            if (depotDownloader != null) {
                try {
                    depotDownloader.close();
                }
                catch (RuntimeException e) {
                    // Already closed.
                }
            }
        }

        if ("done".equals(outcome)) {
            finishInstall(install);
        }
        else if ("paused".equals(outcome)) {
            install.status = Status.PAUSED;
            install.bytesPerSecond = 0;
            save();
            notifyChanged();
        }
        else if (!"cancelled".equals(outcome)) {
            fail(install, outcome.startsWith("failed:") ? outcome.substring(7) : outcome);
        }
        current = null;
    }

    private void stopCurrent(String reason) {
        CompletableFuture<String> result = currentResult;
        if (result != null) result.complete(reason);
        DepotDownloader active = downloader;
        if (active != null) {
            try {
                active.close();
            }
            catch (RuntimeException e) {
                // Closing an already-finished downloader.
            }
        }
    }

    private void fail(Install install, String message) {
        install.status = Status.FAILED;
        install.message = message;
        install.bytesPerSecond = 0;
        save();
        notifyChanged();
    }

    // ------------------------------------------------------------------ finishing (runner thread)

    private void finishInstall(Install install) {
        install.status = Status.INSTALLING;
        install.message = null;
        notifyChanged();
        try {
            ContainerManager containerManager = new ContainerManager(context);
            Container container = containerManager.getContainerById(install.containerId);
            if (container == null) throw new IllegalStateException(context.getString(R.string.ppc_steam_container_missing));

            File folder = new File(install.installPath);
            File exe = !install.launchExe.isEmpty() ? findCaseInsensitive(folder, install.launchExe) : null;
            if (exe == null) {
                List<ExeDetector.Candidate> candidates = ExeDetector.findCandidates(folder, new GenreDetector(context));
                if (!candidates.isEmpty()) exe = candidates.get(0).file;
            }
            if (exe == null) throw new IllegalStateException(context.getString(R.string.ppc_no_exe_found));

            PEParser.FileVersionInfo info = ExeDetector.safeVersionInfo(exe);
            GenreDetector.Result genre = new GenreDetector(context).detect(exe.getName(), install.name, folder.getName(),
                info != null ? info.ProductName : null);

            PresetControls.installIfNeeded(context);
            GameLibrary library = new GameLibrary(context);
            Shortcut shortcut = library.createGame(container, install.name, exe, genre.genre, folder);
            shortcut.putExtra("steamAppId", String.valueOf(install.appId));
            if (!install.launchArguments.isEmpty()) shortcut.putExtra("execArgs", install.launchArguments);

            // Steam compatibility: games that need Steam running get the stand-in steam_api DLLs.
            if (SteamCompat.isAvailable(context)) {
                try {
                    int patched = SteamCompat.apply(folder, install.appId, SteamSession.get(context).getAccountName(), SteamCompat.assetSource(context));
                    if (patched > 0) shortcut.putExtra(SteamCompat.EXTRA_ENABLED, "1");
                }
                catch (java.io.IOException e) {
                    // The game is still installed; the user can retry from the game's menu.
                }
            }
            shortcut.saveData();

            // Use the Steam cover in the library too.
            File cover = SteamCoverLoader.cachedCoverFile(context, install.appId);
            if (cover.isFile()) {
                for (GameLibrary.Game game : library.loadGames()) {
                    if (game.shortcut.file.getPath().equals(shortcut.file.getPath())) {
                        library.setCover(game, Uri.fromFile(cover));
                        break;
                    }
                }
            }

            install.shortcutPath = shortcut.file.getPath();
            install.status = Status.INSTALLED;
            install.doneBytes = Math.max(install.doneBytes, install.totalBytes);
            install.bytesPerSecond = 0;
            save();
            notifyChanged();
        }
        catch (Exception e) {
            fail(install, e.getMessage() != null ? e.getMessage() : e.toString());
        }
    }

    /** Steam paths come from Windows ("Bin\Game.exe"); Android file names are case-sensitive. */
    static File findCaseInsensitive(File root, String relativePath) {
        File current = root;
        for (String part : relativePath.replace('\\', '/').split("/")) {
            if (part.isEmpty() || part.equals(".")) continue;
            File exact = new File(current, part);
            if (exact.exists()) {
                current = exact;
                continue;
            }
            File[] children = current.listFiles();
            File match = null;
            if (children != null) {
                for (File child : children) {
                    if (child.getName().equalsIgnoreCase(part)) {
                        match = child;
                        break;
                    }
                }
            }
            if (match == null) return null;
            current = match;
        }
        return current.isFile() ? current : null;
    }

    private void deleteInstallFolder(Install install) {
        File folder = new File(install.installPath);
        // Safety: only ever delete inside a container's C:\Games\Steam folder.
        if (folder.isDirectory() && folder.getPath().contains("/.wine/drive_c/Games/Steam/")) FileUtils.delete(folder);
    }

    // ------------------------------------------------------------------ background mode (main thread)

    private void startBackgroundMode(Install install) {
        try {
            SteamDownloadService.start(context, install.name, context.getString(R.string.ppc_steam_preparing), -1);
        }
        catch (RuntimeException e) {
            // Some phones refuse foreground services from the background; the download still runs while the app is open.
        }
        if (wakeLock == null) {
            PowerManager powerManager = (PowerManager)context.getSystemService(Context.POWER_SERVICE);
            if (powerManager != null) {
                wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PocketPCGaming:SteamDownload");
                wakeLock.setReferenceCounted(false);
                wakeLock.acquire(6 * 60 * 60 * 1000L);
            }
        }
        if (wifiLock == null) {
            WifiManager wifiManager = (WifiManager)context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wifiManager != null) {
                wifiLock = wifiManager.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "PocketPCGaming:SteamDownload");
                wifiLock.setReferenceCounted(false);
                wifiLock.acquire();
            }
        }
    }

    private void stopBackgroundMode() {
        SteamDownloadService.stop(context);
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        wakeLock = null;
        if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        wifiLock = null;
    }

    // ------------------------------------------------------------------ text helpers

    public static String formatSize(long bytes) {
        if (bytes <= 0) return "?";
        if (bytes >= 1024L * 1024 * 1024) return String.format(Locale.getDefault(), "%.1f GB", bytes / (1024.0 * 1024 * 1024));
        if (bytes >= 1024L * 1024) return String.format(Locale.getDefault(), "%.0f MB", bytes / (1024.0 * 1024));
        return String.format(Locale.getDefault(), "%.0f KB", bytes / 1024.0);
    }

    /** "45% · 3.2 MB/s · 4 min left" */
    public String progressText(Install install) {
        StringBuilder text = new StringBuilder();
        int percent = install.percent();
        if (percent >= 0) text.append(percent).append('%');
        else text.append(formatSize(install.doneBytes));
        if (install.bytesPerSecond > 1024) {
            text.append(" · ").append(formatSize((long)install.bytesPerSecond)).append("/s");
            if (install.totalBytes > 0) {
                long seconds = (long)((install.totalBytes - install.doneBytes) / install.bytesPerSecond);
                if (seconds >= 60) text.append(" · ").append(context.getString(R.string.ppc_steam_minutes_left, (seconds + 59) / 60));
                else if (seconds > 0) text.append(" · ").append(context.getString(R.string.ppc_steam_less_than_minute));
            }
        }
        return text.toString();
    }

    // ------------------------------------------------------------------ persistence + events

    private synchronized void load() {
        if (!stateFile.isFile()) return;
        try {
            JSONArray array = new JSONArray(FileUtils.readString(stateFile));
            for (int i = 0; i < array.length(); i++) {
                Install install = Install.fromJSON(array.getJSONObject(i));
                if (install.appId > 0) installs.put(install.appId, install);
            }
        }
        catch (JSONException | RuntimeException e) {
            // A damaged file only loses the download list, never the games.
        }
    }

    private synchronized void save() {
        try {
            JSONArray array = new JSONArray();
            for (Install install : installs.values()) array.put(install.toJSON());
            FileUtils.writeString(stateFile, array.toString());
        }
        catch (JSONException e) {
            // Not fatal.
        }
    }

    private void notifyThrottled(Install install) {
        long now = System.currentTimeMillis();
        if (now - lastNotify < 500) return;
        lastNotify = now;
        notifyChanged();
        String text = install.message != null ? install.message : progressText(install);
        mainHandler.post(() -> SteamDownloadService.update(context, install.name, text, install.percent()));
    }

    private void notifyChanged() {
        mainHandler.post(() -> {
            for (Listener listener : listeners) listener.onInstallsChanged();
        });
    }

    /** For tests and the Steam tab: installs keyed by app id. */
    public synchronized Map<Integer, Install> snapshot() {
        return new HashMap<>(installs);
    }
}
