package com.winlator.pocket;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;

import com.winlator.container.Container;
import com.winlator.container.ContainerManager;
import com.winlator.container.Shortcut;
import com.winlator.core.FileUtils;
import com.winlator.core.WineUtils;
import com.winlator.win32.PEParser;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Locale;

/**
 * The game library is made of ordinary Winlator shortcuts (.desktop files on the container's Wine desktop),
 * so games stay visible in Winlator's Shortcuts screen and use its per-game settings.
 * Pocket PC Gaming keeps its own data in the shortcut's [Extra Data] section:
 *   ppcGenre   - game type, picks the on-screen controls
 *   ppcCover   - path of the cover image chosen by the user
 *   ppcGameDir - folder the app copied the game into (deleted with the game)
 *   ppcAddedAt - import time, for sorting
 */
public class GameLibrary {
    public static final String EXTRA_GENRE = "ppcGenre";
    public static final String EXTRA_COVER = "ppcCover";
    public static final String EXTRA_GAME_DIR = "ppcGameDir";
    public static final String EXTRA_ADDED_AT = "ppcAddedAt";
    public static final String EXTRA_CONTROLS_PROFILE = "controlsProfile";

    public static class Game {
        public final Shortcut shortcut;
        public final GameGenre genre;
        public final boolean hasGenre;

        Game(Shortcut shortcut) {
            this.shortcut = shortcut;
            String genreName = shortcut.getExtra(EXTRA_GENRE);
            this.hasGenre = !genreName.isEmpty();
            this.genre = GameGenre.fromName(genreName, GameGenre.NONE);
        }

        public String getName() {
            return shortcut.name;
        }

        public File getCoverFile() {
            String path = shortcut.getExtra(EXTRA_COVER);
            if (path.isEmpty()) return null;
            File file = new File(path);
            return file.isFile() ? file : null;
        }

        public long getAddedAt() {
            try {
                return Long.parseLong(shortcut.getExtra(EXTRA_ADDED_AT, "0"));
            }
            catch (NumberFormatException e) {
                return 0;
            }
        }
    }

    private final Context context;
    private final ContainerManager containerManager;

    public GameLibrary(Context context) {
        this.context = context;
        this.containerManager = new ContainerManager(context);
    }

    public ContainerManager getContainerManager() {
        return containerManager;
    }

    /** Every shortcut on every container's desktop, folders opened, newest import first. */
    public ArrayList<Game> loadGames() {
        ArrayList<Game> games = new ArrayList<>();
        addGames(containerManager.loadShortcuts(null), games, 0);
        games.sort((a, b) -> {
            int byDate = Long.compare(b.getAddedAt(), a.getAddedAt());
            return byDate != 0 ? byDate : a.getName().compareToIgnoreCase(b.getName());
        });
        return games;
    }

    private void addGames(ArrayList<Shortcut> shortcuts, ArrayList<Game> out, int depth) {
        for (Shortcut shortcut : shortcuts) {
            if (shortcut.file.isDirectory()) {
                if (depth < 2) addGames(containerManager.loadShortcuts(shortcut), out, depth + 1);
            }
            else if (shortcut.path != null && !shortcut.path.isEmpty()) {
                out.add(new Game(shortcut));
            }
        }
    }

    /** Creates the shortcut for an imported game and returns it. */
    public Shortcut createGame(Container container, String name, File exeFile, GameGenre genre, File ownedGameDir) throws IOException {
        String dosPath = WineUtils.unixToDOSPath(exeFile.getPath(), container);
        if (dosPath.length() < 3 || dosPath.charAt(1) != ':') throw new IOException("Wine cannot reach " + exeFile.getPath());

        File desktopDir = new File(container.getUserDir(), "Desktop");
        if (!desktopDir.isDirectory() && !desktopDir.mkdirs()) throw new IOException("Cannot create the desktop folder");

        String baseName = GameImporter.safeFileName(name).replace("[", "(").replace("]", ")");
        File desktopFile = new File(desktopDir, baseName + ".desktop");
        for (int i = 2; desktopFile.exists(); i++) desktopFile = new File(desktopDir, baseName + " (" + i + ").desktop");

        String iconName = saveExeIcon(container, exeFile, desktopFile.getName());

        StringBuilder content = new StringBuilder();
        content.append("[Desktop Entry]\n");
        content.append("Name=").append(name.replace("\n", " ")).append("\n");
        content.append("Exec=env WINEPREFIX=\"/home/xuser/.wine\" wine ").append(escapeExecPath(dosPath)).append("\n");
        content.append("Type=Application\n");
        content.append("StartupNotify=true\n");
        if (iconName != null) content.append("Icon=").append(iconName).append("\n");
        content.append("StartupWMClass=").append(exeFile.getName().toLowerCase(Locale.ENGLISH)).append("\n");
        if (!FileUtils.writeString(desktopFile, content.toString())) throw new IOException("Cannot write the shortcut");

        Shortcut shortcut = new Shortcut(container, desktopFile);
        shortcut.putExtra(EXTRA_GENRE, genre.name());
        shortcut.putExtra(EXTRA_CONTROLS_PROFILE, genre.profileId > 0 ? String.valueOf(genre.profileId) : null);
        shortcut.putExtra(EXTRA_ADDED_AT, String.valueOf(System.currentTimeMillis()));
        // New games: desktop matches the screen shape, and old low-resolution games are enlarged to fill it.
        shortcut.putExtra(DisplaySettings.EXTRA_RESOLUTION, DisplaySettings.RESOLUTION_AUTO);
        shortcut.putExtra(DisplaySettings.EXTRA_FORCE_FULLSCREEN, "1");
        if (ownedGameDir != null) shortcut.putExtra(EXTRA_GAME_DIR, ownedGameDir.getPath());
        shortcut.saveData();
        return new Shortcut(container, desktopFile);
    }

    /**
     * Writes a DOS path the way Wine's menu builder does, which is the form Winlator's Shortcut parser reads back:
     * each backslash doubled twice and each space escaped. Verified against StringUtils.unescapeDOSPath.
     */
    static String escapeExecPath(String dosPath) {
        return dosPath.replace("\\", "\\\\\\\\").replace(" ", "\\\\ ");
    }

    private String saveExeIcon(Container container, File exeFile, String desktopFileName) {
        Bitmap icon = null;
        try {
            icon = PEParser.extractIcon(exeFile);
        }
        catch (Throwable e) {
            // Some exes have broken resources; the library then shows the generic tile.
        }
        if (icon == null) return null;

        String iconName = "ppc_" + Integer.toHexString((desktopFileName + System.nanoTime()).hashCode());
        File iconsDir = container.getIconsDir(64);
        if (!iconsDir.isDirectory()) iconsDir.mkdirs();
        try (FileOutputStream out = new FileOutputStream(new File(iconsDir, iconName + ".png"))) {
            icon.compress(Bitmap.CompressFormat.PNG, 100, out);
            return iconName;
        }
        catch (IOException e) {
            return null;
        }
    }

    public void setGenre(Game game, GameGenre genre) {
        game.shortcut.putExtra(EXTRA_GENRE, genre.name());
        game.shortcut.putExtra(EXTRA_CONTROLS_PROFILE, genre.profileId > 0 ? String.valueOf(genre.profileId) : null);
        game.shortcut.saveData();
    }

    /** Copies and downsizes a picked image to app storage and links it to the game. */
    public boolean setCover(Game game, Uri imageUri) {
        File coversDir = new File(context.getFilesDir(), "pocket/covers");
        if (!coversDir.isDirectory() && !coversDir.mkdirs()) return false;

        int maxSide = 720;
        Bitmap bitmap;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = context.getContentResolver().openInputStream(imageUri)) {
                BitmapFactory.decodeStream(in, null, bounds);
            }
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / (options.inSampleSize * 2) >= maxSide) options.inSampleSize *= 2;
            try (InputStream in = context.getContentResolver().openInputStream(imageUri)) {
                bitmap = BitmapFactory.decodeStream(in, null, options);
            }
        }
        catch (IOException | RuntimeException e) {
            return false;
        }
        if (bitmap == null) return false;

        int width = bitmap.getWidth(), height = bitmap.getHeight();
        if (Math.max(width, height) > maxSide) {
            float scale = (float)maxSide / Math.max(width, height);
            bitmap = Bitmap.createScaledBitmap(bitmap, Math.round(width * scale), Math.round(height * scale), true);
        }

        File oldCover = game.getCoverFile();
        File coverFile = new File(coversDir, "cover_" + System.currentTimeMillis() + ".jpg");
        try (FileOutputStream out = new FileOutputStream(coverFile)) {
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out);
        }
        catch (IOException e) {
            return false;
        }

        if (oldCover != null && oldCover.getParentFile() != null && oldCover.getParentFile().equals(coversDir)) oldCover.delete();
        game.shortcut.putExtra(EXTRA_COVER, coverFile.getPath());
        game.shortcut.saveData();
        return true;
    }

    /** The folder the app copied the game into, or null when the game is played from the user's own folder. */
    public static File getOwnedGameDir(Game game) {
        String path = game.shortcut.getExtra(EXTRA_GAME_DIR);
        if (path.isEmpty()) return null;
        File dir = new File(path);
        // Safety: only ever delete inside a container's C:\Games folder.
        try { File root = GameImporter.getGamesRoot(game.shortcut.container).getCanonicalFile(); File canonical = dir.getCanonicalFile(); return dir.isDirectory() && canonical.getPath().startsWith(root.getPath()+File.separator) && !FileUtils.isSymlink(dir) ? canonical : null; } catch (IOException e) { return null; }
    }

    public void removeGame(Game game, boolean deleteFiles) {
        File cover = game.getCoverFile();
        if (cover != null) { try { if (cover.getCanonicalFile().getParentFile().equals(new File(context.getFilesDir(), "pocket/covers").getCanonicalFile())) cover.delete(); } catch (IOException ignored) {} }
        if (deleteFiles) {
            File gameDir = getOwnedGameDir(game);
            if (gameDir != null) FileUtils.delete(gameDir);
        }
        game.shortcut.remove();
    }
}
