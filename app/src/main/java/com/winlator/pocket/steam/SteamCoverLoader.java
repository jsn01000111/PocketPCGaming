package com.winlator.pocket.steam;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Downloads Steam cover art once and keeps it on disk (cache folder) and in memory.
 * Tries the exact library cover first, then older addresses, then the wide header image.
 */
public class SteamCoverLoader {
    public interface Target {
        /** @param portrait true for a 600x900 cover, false for a wide header image */
        void onCover(Bitmap bitmap, boolean portrait);
    }

    private static SteamCoverLoader instance;

    private final File cacheDir;
    private final ExecutorService executor = Executors.newFixedThreadPool(4);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final LruCache<Integer, Bitmap> memoryCache;

    private SteamCoverLoader(Context context) {
        cacheDir = new File(context.getApplicationContext().getCacheDir(), "steam_covers");
        if (!cacheDir.isDirectory()) cacheDir.mkdirs();
        int cacheSize = (int)Math.min(48L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 8);
        memoryCache = new LruCache<Integer, Bitmap>(cacheSize) {
            @Override
            protected int sizeOf(Integer key, Bitmap value) {
                return value.getByteCount();
            }
        };
    }

    public static synchronized SteamCoverLoader get(Context context) {
        if (instance == null) instance = new SteamCoverLoader(context);
        return instance;
    }

    /** Loads the cover into imageView unless the view has been reused for another game meanwhile. */
    public void load(SteamGame game, ImageView imageView, Target target) {
        imageView.setTag(game.appId);
        Bitmap cached = memoryCache.get(game.appId);
        if (cached != null) {
            target.onCover(cached, isPortrait(cached));
            return;
        }

        executor.execute(() -> {
            Bitmap bitmap = loadFromDisk(game.appId);
            if (bitmap == null) bitmap = download(game);
            if (bitmap == null) return;
            memoryCache.put(game.appId, bitmap);
            final Bitmap result = bitmap;
            mainHandler.post(() -> {
                Object tag = imageView.getTag();
                if (tag instanceof Integer && (Integer)tag == game.appId) target.onCover(result, isPortrait(result));
            });
        });
    }

    private static boolean isPortrait(Bitmap bitmap) {
        return bitmap.getHeight() > bitmap.getWidth();
    }

    private File cacheFile(int appId) {
        return new File(cacheDir, appId + ".jpg");
    }

    /** Where a game's downloaded cover is kept (may not exist yet). */
    public static File cachedCoverFile(Context context, int appId) {
        return new File(new File(context.getApplicationContext().getCacheDir(), "steam_covers"), appId + ".jpg");
    }

    private Bitmap loadFromDisk(int appId) {
        File file = cacheFile(appId);
        if (!file.isFile()) return null;
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), bounds);
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = bounds.outWidth >= 600 ? 2 : 1; // 300x450 is plenty for a grid tile
        return BitmapFactory.decodeFile(file.getPath(), options);
    }

    private Bitmap download(SteamGame game) {
        for (String address : game.coverUrls()) {
            HttpURLConnection connection = null;
            try {
                connection = (HttpURLConnection)new URL(address).openConnection();
                connection.setConnectTimeout(8000);
                connection.setReadTimeout(15000);
                connection.setRequestProperty("User-Agent", "PocketPCGaming");
                if (connection.getResponseCode() != 200) continue;

                File file = cacheFile(game.appId);
                File partial = new File(cacheDir, game.appId + ".part");
                try (InputStream in = connection.getInputStream(); FileOutputStream out = new FileOutputStream(partial)) {
                    byte[] buffer = new byte[16384];
                    int read;
                    while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
                }
                if (!partial.renameTo(file)) continue;
                Bitmap bitmap = loadFromDisk(game.appId);
                if (bitmap != null) return bitmap;
                file.delete();
            }
            catch (IOException | RuntimeException e) {
                // Try the next address.
            }
            finally {
                if (connection != null) connection.disconnect();
            }
        }
        return null;
    }
}
