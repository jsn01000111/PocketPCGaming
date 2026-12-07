package com.winlator.pocket;

import android.os.Build;
import android.os.Environment;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Pocket PC Gaming: when the app itself crashes, writes the error to Documents/Winlator/crash-log.txt
 * so it can be reported, then lets Android close the app as usual. Game crashes don't come through here
 * (games run in separate processes; see last-game-log.txt for those).
 */
public final class CrashLogger {
    private static boolean installed;

    private CrashLogger() {}

    public static synchronized void install() {
        if (installed) return;
        installed = true;
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try {
                write(thread, error);
            }
            catch (Throwable ignored) {}
            if (previous != null) previous.uncaughtException(thread, error);
        });
    }

    private static void write(Thread thread, Throwable error) throws Exception {
        File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "Winlator");
        if (!dir.isDirectory()) dir.mkdirs();
        File file = new File(dir, "crash-log.txt");
        // Keep only the latest few crashes: start fresh when the file gets big.
        boolean append = file.length() < 256 * 1024;
        try (PrintWriter out = new PrintWriter(new FileWriter(file, append))) {
            out.println("===== Pocket PC Gaming crash " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()) + " =====");
            out.println("Device: " + Build.MANUFACTURER + " " + Build.MODEL + ", Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
            out.println("Thread: " + thread.getName());
            error.printStackTrace(out);
            out.println();
        }
    }
}
