package com.winlator.pocket;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;

import com.winlator.container.Container;
import com.winlator.container.Drive;
import com.winlator.core.FileUtils;
import com.winlator.core.StreamUtils;

import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry;
import org.apache.commons.compress.archivers.sevenz.SevenZFile;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipFile;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Enumeration;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Brings a game into the app from what the user picked:
 *  - a folder (copied into C:\Games\Name, or played in place when it is on a drive the container already maps),
 *  - a .zip or .7z archive (extracted into C:\Games\Name),
 *  - a single .exe (played in place when possible, otherwise its folder or the exe itself is copied).
 * All methods block; call them from a background thread.
 */
public class GameImporter {
    public enum SourceType {FOLDER, ARCHIVE, EXE}

    public interface ProgressListener {
        void onProgress(String fileName, long bytesDone, long bytesTotal);
    }

    public static class Result {
        public File gameDir;
        /** True when the game stays where it was and nothing was copied. */
        public boolean inPlace;
        /** For .exe imports: the exe the user picked. */
        public File pickedExe;
        public String suggestedName;
    }

    public static class ImportException extends Exception {
        public ImportException(String message) {
            super(message);
        }
    }

    /** Folders the user's exe may sit in that must never be copied whole (Download, storage root...). */
    private static final String[] SHARED_ROOT_NAMES = {"download", "downloads", "documents", "desktop", "0", "emulated", "storage", "sdcard", "dcim", "pictures", "music", "movies"};

    private final Context context;
    private final Container container;
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private ProgressListener progressListener;
    private long bytesDone;
    private long bytesTotal;

    public GameImporter(Context context, Container container) {
        this.context = context;
        this.container = container;
    }

    public void setProgressListener(ProgressListener progressListener) {
        this.progressListener = progressListener;
    }

    public void cancel() {
        cancelled.set(true);
    }

    public static File getGamesRoot(Container container) {
        return new File(container.getRootDir(), ".wine/drive_c/Games");
    }

    /** Returns the real file path behind a picker Uri when Android exposes one, otherwise null. */
    public static String resolveRealPath(Uri uri) {
        try {
            if (DocumentsContract.isTreeUri(uri)) {
                String docId = DocumentsContract.getTreeDocumentId(uri);
                return externalStoragePath(uri.getAuthority(), docId);
            }
            return FileUtils.getFilePathFromUri(uri);
        }
        catch (RuntimeException e) {
            return null;
        }
    }

    private static String externalStoragePath(String authority, String docId) {
        if (!"com.android.externalstorage.documents".equals(authority) || docId == null) return null;
        int colon = docId.indexOf(':');
        if (colon == -1) return null;
        String volume = docId.substring(0, colon);
        String relative = docId.substring(colon + 1);
        if (!volume.equalsIgnoreCase("primary")) return null;
        return android.os.Environment.getExternalStorageDirectory() + (relative.isEmpty() ? "" : "/" + relative);
    }

    /** True when this real path is reachable by Wine through one of the container's drive letters (D:, E:...). */
    public boolean isOnMappedDrive(String realPath) {
        if (realPath == null) return false;
        for (Drive drive : container.drivesIterator()) {
            String drivePath = drive.path.endsWith("/") ? drive.path.substring(0, drive.path.length() - 1) : drive.path;
            if (realPath.equals(drivePath) || realPath.startsWith(drivePath + "/")) return new File(realPath).exists();
        }
        return false;
    }

    // ---------------------------------------------------------------- folder

    public Result importFolder(Uri treeUri, boolean playInPlace) throws ImportException {
        Result result = new Result();
        String realPath = resolveRealPath(treeUri);
        String rootDocId = DocumentsContract.getTreeDocumentId(treeUri);
        Uri rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId);
        String displayName = queryDisplayName(rootDocUri);
        if (displayName == null) displayName = realPath != null ? new File(realPath).getName() : "Game";
        result.suggestedName = cleanTitle(displayName);

        if (playInPlace && isOnMappedDrive(realPath)) {
            result.gameDir = new File(realPath);
            result.inPlace = true;
            return result;
        }

        File gameDir = createUniqueGameDir(result.suggestedName);
        try {
            bytesDone = 0;
            bytesTotal = sizeOfTree(treeUri, rootDocId);
            ensureFreeSpace(gameDir, bytesTotal);
            copyTree(treeUri, rootDocId, gameDir);
        }
        catch (IOException | RuntimeException e) {
            FileUtils.delete(gameDir);
            throw new ImportException(e.getMessage() != null ? e.getMessage() : "Copy failed");
        }

        if (cancelled.get()) {
            FileUtils.delete(gameDir);
            throw new ImportException("Cancelled");
        }

        result.gameDir = gameDir;
        return result;
    }

    // ---------------------------------------------------------------- archive

    public Result importArchive(Uri uri) throws ImportException {
        Result result = new Result();
        String fileName = queryDisplayName(uri);
        if (fileName == null) fileName = "Game.zip";
        String lower = fileName.toLowerCase(Locale.ENGLISH);
        result.suggestedName = cleanTitle(fileName.replaceAll("(?i)\\.(zip|7z)$", ""));

        File gameDir = createUniqueGameDir(result.suggestedName);
        File tempArchive = new File(context.getCacheDir(), "import_" + System.currentTimeMillis() + (lower.endsWith(".7z") ? ".7z" : ".zip"));
        try {
            // Archives need random access, so copy the picked file to the cache first.
            bytesDone = 0;
            bytesTotal = querySize(uri) * 2;
            try (InputStream in = context.getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("Cannot open the archive");
                copyStream(in, tempArchive, fileName);
            }

            ensureFreeSpace(gameDir, tempArchive.length() * 2);
            if (lower.endsWith(".7z")) extract7z(tempArchive, gameDir);
            else extractZip(tempArchive, gameDir);

            if (cancelled.get()) throw new IOException("Cancelled");
            gameDir = unwrapSingleFolder(gameDir);
        }
        catch (IOException | RuntimeException e) {
            FileUtils.delete(gameDir);
            throw new ImportException(e.getMessage() != null ? e.getMessage() : "Extraction failed");
        }
        finally {
            tempArchive.delete();
        }

        result.gameDir = gameDir;
        return result;
    }

    private void extractZip(File archive, File destination) throws IOException {
        try (ZipFile zipFile = ZipFile.builder().setFile(archive).get()) {
            Enumeration<ZipArchiveEntry> entries = zipFile.getEntries();
            while (entries.hasMoreElements()) {
                if (cancelled.get()) return;
                ZipArchiveEntry entry = entries.nextElement();
                File target = safeTarget(destination, entry.getName());
                if (target == null) continue;
                if (entry.isDirectory()) {
                    target.mkdirs();
                }
                else if (!entry.isUnixSymlink()) {
                    try (InputStream in = zipFile.getInputStream(entry)) {
                        copyStream(in, target, entry.getName());
                    }
                }
            }
        }
    }

    private void extract7z(File archive, File destination) throws IOException {
        try (SevenZFile sevenZFile = SevenZFile.builder().setFile(archive).get()) {
            SevenZArchiveEntry entry;
            byte[] buffer = new byte[StreamUtils.BUFFER_SIZE];
            while ((entry = sevenZFile.getNextEntry()) != null) {
                if (cancelled.get()) return;
                File target = safeTarget(destination, entry.getName());
                if (target == null) continue;
                if (entry.isDirectory()) {
                    target.mkdirs();
                    continue;
                }
                File parent = target.getParentFile();
                if (parent != null && !parent.isDirectory()) parent.mkdirs();
                try (OutputStream out = new BufferedOutputStream(new FileOutputStream(target), StreamUtils.BUFFER_SIZE)) {
                    int read;
                    while ((read = sevenZFile.read(buffer)) > 0) {
                        out.write(buffer, 0, read);
                        addProgress(entry.getName(), read);
                    }
                }
            }
        }
    }

    /** Rejects entries such as "../../evil" that would land outside the game folder. */
    private static File safeTarget(File destination, String entryName) throws IOException {
        if (entryName == null || entryName.isEmpty()) return null;
        File target = new File(destination, entryName.replace('\\', '/'));
        String destPath = destination.getCanonicalPath() + File.separator;
        String targetPath = target.getCanonicalPath();
        if (!targetPath.startsWith(destPath) && !targetPath.equals(destination.getCanonicalPath())) return null;
        return target;
    }

    /** "Games/Foo/Foo Game/..." with only one folder inside becomes "Games/Foo Game". */
    private static File unwrapSingleFolder(File gameDir) {
        File[] children = gameDir.listFiles();
        if (children == null || children.length != 1 || !children[0].isDirectory()) return gameDir;
        File inner = children[0];
        File unwrapped = new File(gameDir.getParentFile(), gameDir.getName() + "_tmp");
        if (!inner.renameTo(unwrapped)) return gameDir;
        if (!gameDir.delete()) return unwrapped;
        return unwrapped.renameTo(gameDir) ? gameDir : unwrapped;
    }

    // ---------------------------------------------------------------- exe

    public Result importExe(Uri uri, boolean playInPlace) throws ImportException {
        Result result = new Result();
        String realPath = resolveRealPath(uri);
        String fileName = queryDisplayName(uri);
        if (fileName == null) fileName = realPath != null ? new File(realPath).getName() : "game.exe";

        File realExe = realPath != null ? new File(realPath) : null;
        File parent = realExe != null ? realExe.getParentFile() : null;
        boolean parentIsSharedRoot = parent == null || isSharedRoot(parent);
        result.suggestedName = cleanTitle(!parentIsSharedRoot ? parent.getName() : fileName.replaceAll("(?i)\\.exe$", ""));

        if (playInPlace && realExe != null && realExe.isFile() && isOnMappedDrive(realPath)) {
            result.gameDir = parent;
            result.pickedExe = realExe;
            result.inPlace = true;
            return result;
        }

        File gameDir = createUniqueGameDir(result.suggestedName);
        try {
            bytesDone = 0;
            if (realExe != null && realExe.canRead() && !parentIsSharedRoot) {
                // The game's data files sit next to the exe, so take the whole folder.
                bytesTotal = sizeOfDir(parent);
                ensureFreeSpace(gameDir, bytesTotal);
                copyDir(parent, gameDir);
                result.pickedExe = new File(gameDir, realExe.getName());
            }
            else {
                // Only the exe is reachable (or it lies loose in Download): copy just that file.
                bytesTotal = querySize(uri);
                File target = new File(gameDir, fileName);
                try (InputStream in = context.getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new IOException("Cannot open the file");
                    copyStream(in, target, fileName);
                }
                result.pickedExe = target;
            }
        }
        catch (IOException | RuntimeException e) {
            FileUtils.delete(gameDir);
            throw new ImportException(e.getMessage() != null ? e.getMessage() : "Copy failed");
        }

        if (cancelled.get()) {
            FileUtils.delete(gameDir);
            throw new ImportException("Cancelled");
        }

        result.gameDir = gameDir;
        return result;
    }

    private static boolean isSharedRoot(File dir) {
        String name = dir.getName().toLowerCase(Locale.ENGLISH);
        for (String rootName : SHARED_ROOT_NAMES) if (name.equals(rootName)) return true;
        return dir.getPath().equals(android.os.Environment.getExternalStorageDirectory().getPath());
    }

    // ---------------------------------------------------------------- helpers

    private File createUniqueGameDir(String name) throws ImportException {
        File root = getGamesRoot(container);
        if (!root.isDirectory() && !root.mkdirs()) throw new ImportException("Cannot create " + root.getPath());
        String safeName = safeFileName(name);
        File dir = new File(root, safeName);
        for (int i = 2; dir.exists(); i++) dir = new File(root, safeName + " (" + i + ")");
        if (!dir.mkdirs()) throw new ImportException("Cannot create " + dir.getPath());
        return dir;
    }

    public static String safeFileName(String name) {
        String safe = name.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f]", " ").replaceAll("\\s+", " ").trim();
        if (safe.length() > 80) safe = safe.substring(0, 80).trim();
        while (safe.endsWith(".")) safe = safe.substring(0, safe.length() - 1);
        return safe.isEmpty() ? "Game" : safe;
    }

    /** "need_for_speed-most.wanted_v1.3" -> "need for speed most wanted v1.3" */
    public static String cleanTitle(String name) {
        String title = name.replace('_', ' ').replaceAll("(?<=[a-zA-Z])[.-](?=[a-zA-Z])", " ").replaceAll("\\s+", " ").trim();
        return title.isEmpty() ? "Game" : title;
    }

    private void ensureFreeSpace(File dir, long needed) throws IOException {
        long free = dir.getUsableSpace();
        if (needed > 0 && free > 0 && needed + 50L * 1024 * 1024 > free) {
            throw new IOException(String.format(Locale.ENGLISH, "Not enough storage: needs %d MB, %d MB free", needed / 1048576, free / 1048576));
        }
    }

    private void copyTree(Uri treeUri, String docId, File targetDir) throws IOException {
        if (!targetDir.isDirectory() && !targetDir.mkdirs()) throw new IOException("Cannot create " + targetDir.getName());
        ContentResolver resolver = context.getContentResolver();
        Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId);
        String[] projection = {DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE};
        try (Cursor cursor = resolver.query(childrenUri, projection, null, null, null)) {
            if (cursor == null) return;
            while (cursor.moveToNext()) {
                if (cancelled.get()) return;
                String childId = cursor.getString(0);
                String name = safeFileName(cursor.getString(1));
                String mimeType = cursor.getString(2);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mimeType)) {
                    copyTree(treeUri, childId, new File(targetDir, name));
                }
                else {
                    Uri childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId);
                    try (InputStream in = resolver.openInputStream(childUri)) {
                        if (in != null) copyStream(in, new File(targetDir, name), name);
                    }
                }
            }
        }
    }

    private long sizeOfTree(Uri treeUri, String docId) {
        long total = 0;
        Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId);
        String[] projection = {DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE};
        try (Cursor cursor = context.getContentResolver().query(childrenUri, projection, null, null, null)) {
            if (cursor == null) return 0;
            while (cursor.moveToNext()) {
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(cursor.getString(1))) total += sizeOfTree(treeUri, cursor.getString(0));
                else if (!cursor.isNull(2)) total += cursor.getLong(2);
            }
        }
        catch (RuntimeException e) {
            return total;
        }
        return total;
    }

    private void copyDir(File source, File target) throws IOException {
        if (!target.isDirectory() && !target.mkdirs()) throw new IOException("Cannot create " + target.getName());
        File[] files = source.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (cancelled.get()) return;
            if (file.isDirectory()) copyDir(file, new File(target, file.getName()));
            else try (InputStream in = new FileInputStream(file)) {
                copyStream(in, new File(target, file.getName()), file.getName());
            }
        }
    }

    private static long sizeOfDir(File dir) {
        long total = 0;
        File[] files = dir.listFiles();
        if (files == null) return 0;
        for (File file : files) total += file.isDirectory() ? sizeOfDir(file) : file.length();
        return total;
    }

    private void copyStream(InputStream in, File target, String label) throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) throw new IOException("Cannot create " + parent.getName());
        byte[] buffer = new byte[StreamUtils.BUFFER_SIZE];
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(target), StreamUtils.BUFFER_SIZE)) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                if (cancelled.get()) return;
                out.write(buffer, 0, read);
                addProgress(label, read);
            }
        }
        FileUtils.chmod(target, 0771);
    }

    private long lastReport;

    private void addProgress(String label, long bytes) {
        bytesDone += bytes;
        long now = System.currentTimeMillis();
        if (progressListener != null && now - lastReport > 150) {
            lastReport = now;
            progressListener.onProgress(label, bytesDone, Math.max(bytesTotal, bytesDone));
        }
    }

    public String queryDisplayName(Uri uri) {
        try (Cursor cursor = context.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) return cursor.getString(0);
        }
        catch (RuntimeException e) {
            return null;
        }
        return null;
    }

    private long querySize(Uri uri) {
        try (Cursor cursor = context.getContentResolver().query(uri, new String[]{OpenableColumns.SIZE}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) return cursor.getLong(0);
        }
        catch (RuntimeException e) {
            return 0;
        }
        return 0;
    }

    public static SourceType guessSourceType(String fileName) {
        String lower = fileName != null ? fileName.toLowerCase(Locale.ENGLISH) : "";
        if (lower.endsWith(".zip") || lower.endsWith(".7z")) return SourceType.ARCHIVE;
        return SourceType.EXE;
    }
}
