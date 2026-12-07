package com.winlator.pocket;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.winlator.ContainerDetailFragment;
import com.winlator.MainActivity;
import com.winlator.R;
import com.winlator.XServerDisplayActivity;
import com.winlator.InputControlsFragment;
import com.winlator.container.Container;
import com.winlator.contentdialog.ContentDialog;
import com.winlator.contentdialog.ShortcutSettingsDialog;
import com.winlator.core.AppUtils;
import com.winlator.core.Callback;
import com.winlator.core.FileUtils;
import com.winlator.core.WineUtils;
import com.winlator.pocket.steam.SteamCompat;
import com.winlator.pocket.steam.SteamSession;
import com.winlator.win32.PEParser;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Home screen: the game library grid, plus the whole "import a game" flow. */
public class GameLibraryFragment extends Fragment {
    private static final int REQUEST_FOLDER = 201;
    private static final int REQUEST_ARCHIVE = 202;
    private static final int REQUEST_EXE = 203;
    private static final int REQUEST_COVER = 204;

    private static final int VIEW_TYPE_GAME = 0;
    private static final int VIEW_TYPE_ADD = 1;

    private RecyclerView recyclerView;
    private View emptyView;
    private GameLibrary library;
    private GenreDetector genreDetector;
    private SharedPreferences preferences;
    private GameLibrary.Game coverTarget;
    private Container importContainer;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setHasOptionsMenu(true);
        preferences = PreferenceManager.getDefaultSharedPreferences(requireContext());
        library = new GameLibrary(requireContext());
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.ppc_game_library_fragment, container, false);
        recyclerView = view.findViewById(R.id.RVGames);
        emptyView = view.findViewById(R.id.LLEmpty);
        view.findViewById(R.id.BTImportEmpty).setOnClickListener((v) -> startImport());

        int columnWidthDp = 168;
        float density = getResources().getDisplayMetrics().density;
        int widthDp = (int)(getResources().getDisplayMetrics().widthPixels / density);
        recyclerView.setLayoutManager(new GridLayoutManager(getContext(), Math.max(2, widthDp / columnWidthDp)));
        return view;
    }

    @Override
    public void onResume() {
        super.onResume();
        ActionBar actionBar = ((AppCompatActivity)requireActivity()).getSupportActionBar();
        if (actionBar != null) actionBar.setTitle(R.string.ppc_game_library);
        refresh();
    }

    @Override
    public void onDestroy() {
        executor.shutdown();
        super.onDestroy();
    }

    public void refresh() {
        library = new GameLibrary(requireContext());
        ArrayList<GameLibrary.Game> games = library.loadGames();
        recyclerView.setAdapter(new GamesAdapter(games));
        boolean empty = games.isEmpty();
        emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
        recyclerView.setVisibility(empty ? View.GONE : View.VISIBLE);
    }

    private GenreDetector getGenreDetector() {
        if (genreDetector == null) genreDetector = new GenreDetector(requireContext());
        return genreDetector;
    }

    // ------------------------------------------------------------------ options menu

    @Override
    public void onCreateOptionsMenu(@NonNull Menu menu, @NonNull MenuInflater inflater) {
        inflater.inflate(R.menu.ppc_library_menu, menu);
        menu.add("External Display Manager").setOnMenuItemClickListener(item -> { ExternalDisplayManager.show(requireActivity()); return true; });
        menu.add("Engine Manager").setOnMenuItemClickListener(item -> { CompatibilityTools.engine(requireActivity(), library.getContainerManager()); return true; });
        menu.findItem(R.id.menu_item_ppc_use_monitor).setChecked(PocketSettings.isUseExternalMonitor(preferences));
        menu.findItem(R.id.menu_item_ppc_tilt).setChecked(PocketSettings.isTiltSteering(preferences));
        menu.findItem(R.id.menu_item_ppc_auto_hide).setChecked(PocketSettings.isAutoHideTouchControls(preferences));
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.menu_item_ppc_import) {
            startImport();
            return true;
        }
        else if (id == R.id.menu_item_ppc_default_quality) {
            DisplaySettings.Quality[] qualities = DisplaySettings.Quality.values();
            String[] labels = new String[qualities.length];
            DisplaySettings.Quality current = PocketSettings.getDefaultQuality(preferences);
            for (int i = 0; i < qualities.length; i++) {
                labels[i] = (qualities[i] == current ? "\u2713 " : "    ") + getString(DisplaySettingsDialog.qualityLabel(qualities[i]));
            }
            chooseOne(getString(R.string.ppc_default_quality), labels, (index) -> PocketSettings.setDefaultQuality(preferences, qualities[index]));
            return true;
        }
        else if (id == R.id.menu_item_ppc_use_monitor || id == R.id.menu_item_ppc_tilt || id == R.id.menu_item_ppc_auto_hide) {
            boolean checked = !item.isChecked();
            item.setChecked(checked);
            String key = id == R.id.menu_item_ppc_use_monitor ? PocketSettings.KEY_USE_EXTERNAL_MONITOR :
                         id == R.id.menu_item_ppc_tilt ? PocketSettings.KEY_TILT_STEERING : PocketSettings.KEY_AUTO_HIDE_TOUCH_CONTROLS;
            preferences.edit().putBoolean(key, checked).apply();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    // ------------------------------------------------------------------ playing

    private void play(GameLibrary.Game game) {
        // Shortcuts made outside this app have no game type yet: detect one the first time.
        if (!game.hasGenre && game.shortcut.getExtra(GameLibrary.EXTRA_CONTROLS_PROFILE).isEmpty()) {
            String exeName = FileUtils.getName(game.shortcut.path);
            GenreDetector.Result result = getGenreDetector().detect(exeName, game.getName());
            if (result.confident) {
                PresetControls.installIfNeeded(requireContext());
                library.setGenre(game, result.genre);
            }
        }

        Intent intent = new Intent(requireActivity(), XServerDisplayActivity.class);
        intent.putExtra("container_id", game.shortcut.container.id);
        intent.putExtra("shortcut_path", game.shortcut.file.getPath());
        startActivity(intent);
    }

    private void showGameMenu(View anchor, GameLibrary.Game game) {
        PopupMenu menu = new PopupMenu(requireContext(), anchor);
        menu.inflate(R.menu.ppc_game_menu);
        menu.getMenu().add("Compatibility / black screen");
        menu.getMenu().add("Runtime Manager");
        // Only games that ship steam_api DLLs need Steam compatibility.
        File folder = gameFolder(game);
        menu.getMenu().findItem(R.id.menu_item_ppc_steam_compat).setVisible(folder != null && !SteamCompat.findSteamApiDlls(folder).isEmpty());
        menu.getMenu().findItem(R.id.menu_item_ppc_reset_controls).setVisible(GameLibrary.hasOwnControls(game));
        menu.setOnMenuItemClickListener((item) -> {
            if ("Compatibility / black screen".contentEquals(item.getTitle())) { CompatibilityTools.game(requireActivity(), game.shortcut, () -> play(game)); return true; }
            if ("Runtime Manager".contentEquals(item.getTitle())) { CompatibilityTools.runtime(requireActivity(), game.shortcut); return true; }
            int id = item.getItemId();
            if (id == R.id.menu_item_ppc_play) play(game);
            else if (id == R.id.menu_item_ppc_edit_controls) editControls(game);
            else if (id == R.id.menu_item_ppc_reset_controls) resetControls(game);
            else if (id == R.id.menu_item_ppc_type) chooseGenre(game);
            else if (id == R.id.menu_item_ppc_display) new DisplaySettingsDialog(requireContext(), game.shortcut, null).show();
            else if (id == R.id.menu_item_ppc_cover) pickCover(game);
            else if (id == R.id.menu_item_ppc_steam_compat) showSteamCompat(game, folder);
            else if (id == R.id.menu_item_ppc_settings) PocketGameSettings.open(requireActivity(), game.shortcut, () -> play(game), () -> new ShortcutSettingsDialog(requireContext(), game.shortcut, this::refresh).show(), () -> editControls(game));
            else if (id == R.id.menu_item_ppc_remove) confirmRemove(game);
            return true;
        });
        menu.show();
    }

    /** Opens Input Controls on this game's own copy of its layout: on-screen buttons and gamepad mapping. */
    private void editControls(GameLibrary.Game game) {
        int profileId = library.ensureOwnControls(game);
        if (profileId <= 0) {
            AppUtils.showToast(requireContext(), R.string.ppc_controls_error);
            return;
        }
        AppUtils.showToast(requireContext(), getString(R.string.ppc_controls_own_hint, game.getName()));
        ((MainActivity)requireActivity()).showFragment(new InputControlsFragment(profileId));
    }

    private void resetControls(GameLibrary.Game game) {
        library.resetControls(game);
        AppUtils.showToast(requireContext(), getString(R.string.ppc_controls_reset_done, getString(game.genre.labelResId)));
        refresh();
    }

    /** The game's own folder: the one the app copied it to, or the folder of its .exe. */
    private static File gameFolder(GameLibrary.Game game) {
        File owned = GameLibrary.getOwnedGameDir(game);
        if (owned != null) return owned;
        try {
            File exe = new File(WineUtils.dosToUnixPath(game.shortcut.path, game.shortcut.container));
            File parent = exe.getParentFile();
            return parent != null && parent.isDirectory() ? parent : null;
        }
        catch (RuntimeException e) {
            return null;
        }
    }

    private void showSteamCompat(GameLibrary.Game game, File folder) {
        if (folder == null) return;
        if (!SteamCompat.isAvailable(requireContext())) {
            ContentDialog.alert(requireContext(), R.string.ppc_steam_compat_missing, null);
            return;
        }

        boolean applied = SteamCompat.isApplied(folder);
        ContentDialog dialog = new ContentDialog(requireContext());
        dialog.setTitle(R.string.ppc_steam_compat);
        dialog.setMessage(applied ? R.string.ppc_steam_compat_on : R.string.ppc_steam_compat_off);
        ((TextView)dialog.findViewById(R.id.BTConfirm)).setText(applied ? R.string.ppc_steam_compat_turn_off : R.string.ppc_steam_compat_turn_on);
        dialog.setOnConfirmCallback(() -> {
            if (applied) {
                executor.execute(() -> {
                    SteamCompat.restore(folder);
                    game.shortcut.putExtra(SteamCompat.EXTRA_ENABLED, null);
                    game.shortcut.saveData();
                    postToast(R.string.ppc_steam_compat_restored);
                });
                return;
            }
            String appId = game.shortcut.getExtra(SteamCompat.EXTRA_APP_ID);
            if (appId.isEmpty()) appId = readSteamAppId(folder);
            if (!appId.matches("[0-9]+")) {
                // Imported game without a known Steam id: ask (shown on the game's Steam store page address).
                ContentDialog.prompt(requireContext(), R.string.ppc_steam_compat_ask_appid, "", (value) -> {
                    String id = value != null ? value.trim() : "";
                    if (id.matches("[0-9]+")) applySteamCompat(game, folder, Integer.parseInt(id));
                });
                return;
            }
            applySteamCompat(game, folder, Integer.parseInt(appId));
        });
        dialog.show();
    }

    private void applySteamCompat(GameLibrary.Game game, File folder, int appId) {
        final Context context = requireContext().getApplicationContext();
        final String account = SteamSession.get(context).getAccountName();
        executor.execute(() -> {
            try {
                int count = SteamCompat.apply(folder, appId, account, SteamCompat.assetSource(context));
                if (count > 0) {
                    game.shortcut.putExtra(SteamCompat.EXTRA_ENABLED, "1");
                    game.shortcut.putExtra(SteamCompat.EXTRA_APP_ID, String.valueOf(appId));
                    game.shortcut.saveData();
                }
                postToast(count > 0 ? R.string.ppc_steam_compat_applied : R.string.ppc_steam_compat_not_needed);
            }
            catch (java.io.IOException e) {
                postToast(R.string.ppc_steam_compat_failed);
            }
        });
    }

    /** A steam_appid.txt the game already has (many Steam game folders include one). */
    private static String readSteamAppId(File folder) {
        File file = new File(folder, "steam_appid.txt");
        if (!file.isFile()) return "";
        String text = FileUtils.readString(file);
        return text != null ? text.trim() : "";
    }

    private void postToast(int messageResId) {
        Activity activity = getActivity();
        if (activity != null) activity.runOnUiThread(() -> AppUtils.showToast(activity, messageResId));
    }

    private void chooseGenre(GameLibrary.Game game) {
        chooseOne(getString(R.string.ppc_change_type), genreLabels(), (index) -> {
            PresetControls.installIfNeeded(requireContext());
            library.setGenre(game, GameGenre.values()[index]);
            refresh();
        });
    }

    private void pickCover(GameLibrary.Game game) {
        coverTarget = game;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        startActivityForResult(intent, REQUEST_COVER);
    }

    private void confirmRemove(GameLibrary.Game game) {
        ContentDialog dialog = new ContentDialog(requireContext(), R.layout.ppc_remove_dialog);
        dialog.setTitle(R.string.ppc_remove_game);
        TextView message = dialog.findViewById(R.id.TVRemoveMessage);
        message.setText(getString(R.string.ppc_remove_confirm, game.getName()));
        CheckBox deleteFiles = dialog.findViewById(R.id.CBDeleteFiles);
        deleteFiles.setVisibility(GameLibrary.getOwnedGameDir(game) != null ? View.VISIBLE : View.GONE);
        dialog.setOnConfirmCallback(() -> {
            library.removeGame(game, deleteFiles.getVisibility() == View.VISIBLE && deleteFiles.isChecked());
            refresh();
        });
        dialog.show();
    }

    // ------------------------------------------------------------------ importing

    private void startImport() {
        ArrayList<Container> containers = library.getContainerManager().getContainers();
        if (containers.isEmpty()) {
            ContentDialog.alert(requireContext(), R.string.ppc_need_container, () -> {
                Activity activity = getActivity();
                if (activity instanceof MainActivity) ((MainActivity)activity).showFragment(new ContainerDetailFragment());
            });
            return;
        }

        Callback<Container> chooseSource = (container) -> {
            importContainer = container;
            String[] sources = {getString(R.string.ppc_import_source_folder), getString(R.string.ppc_import_source_archive), getString(R.string.ppc_import_source_exe)};
            chooseOne(getString(R.string.ppc_import_from), sources, (index) -> {
                Intent intent;
                if (index == 0) {
                    intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                    startActivityForResult(intent, REQUEST_FOLDER);
                }
                else {
                    intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("*/*");
                    if (index == 1) intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip", "application/x-zip-compressed", "application/x-7z-compressed", "application/octet-stream"});
                    startActivityForResult(intent, index == 1 ? REQUEST_ARCHIVE : REQUEST_EXE);
                }
            });
        };

        if (containers.size() == 1) {
            chooseSource.call(containers.get(0));
        }
        else {
            String[] names = new String[containers.size()];
            for (int i = 0; i < names.length; i++) names[i] = containers.get(i).getName();
            chooseOne(getString(R.string.containers), names, (index) -> chooseSource.call(containers.get(index)));
        }
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();

        if (requestCode == REQUEST_COVER) {
            if (coverTarget != null && !library.setCover(coverTarget, uri)) AppUtils.showToast(getContext(), R.string.ppc_cover_failed);
            coverTarget = null;
            refresh();
            return;
        }

        if (importContainer == null) return;
        final GameImporter importer = new GameImporter(requireContext(), importContainer);

        if (requestCode == REQUEST_ARCHIVE) {
            runImport(importer, R.string.ppc_extracting, () -> importer.importArchive(uri));
            return;
        }

        // An .exe picked by mistake in the archive picker (or vice versa) still works.
        if (requestCode == REQUEST_EXE && GameImporter.guessSourceType(importer.queryDisplayName(uri)) == GameImporter.SourceType.ARCHIVE) {
            runImport(importer, R.string.ppc_extracting, () -> importer.importArchive(uri));
            return;
        }

        boolean isFolder = requestCode == REQUEST_FOLDER;
        String realPath = GameImporter.resolveRealPath(uri);
        if (importer.isOnMappedDrive(realPath)) {
            String[] choices = {getString(R.string.ppc_copy_into_app), getString(R.string.ppc_play_in_place)};
            chooseOne(getString(R.string.ppc_where_to_play), choices, (index) -> {
                boolean inPlace = index == 1;
                runImport(importer, R.string.ppc_copying, () -> isFolder ? importer.importFolder(uri, inPlace) : importer.importExe(uri, inPlace));
            });
        }
        else {
            runImport(importer, R.string.ppc_copying, () -> isFolder ? importer.importFolder(uri, false) : importer.importExe(uri, false));
        }
    }

    private interface ImportTask {
        GameImporter.Result run() throws GameImporter.ImportException;
    }

    /** Copies/extracts in the background with a progress dialog, then opens the confirm dialog. */
    private void runImport(GameImporter importer, int titleResId, ImportTask task) {
        final Activity activity = requireActivity();
        final ContentDialog progressDialog = new ContentDialog(activity, R.layout.ppc_progress_dialog);
        progressDialog.setCancelable(false);
        progressDialog.findViewById(R.id.BTConfirm).setVisibility(View.GONE);
        progressDialog.setOnCancelCallback(importer::cancel);
        final TextView tvTitle = progressDialog.findViewById(R.id.TVProgressTitle);
        final TextView tvDetail = progressDialog.findViewById(R.id.TVProgressDetail);
        final ProgressBar progressBar = progressDialog.findViewById(R.id.PBProgress);
        tvTitle.setText(titleResId);
        progressDialog.show();

        importer.setProgressListener((fileName, done, total) -> activity.runOnUiThread(() -> {
            progressBar.setIndeterminate(total <= 0);
            if (total > 0) progressBar.setProgress((int)(1000 * done / total));
            tvDetail.setText(String.format(Locale.ENGLISH, "%s  ·  %d / %d MB", fileName, done / 1048576, Math.max(1, total / 1048576)));
        }));

        final Container container = importContainer;
        executor.execute(() -> {
            GameImporter.Result result = null;
            String error = null;
            List<ExeDetector.Candidate> candidates = null;
            try {
                result = task.run();
                activity.runOnUiThread(() -> {
                    tvTitle.setText(R.string.ppc_scanning);
                    progressBar.setIndeterminate(true);
                    tvDetail.setText("");
                });
                PresetControls.installIfNeeded(activity);
                candidates = ExeDetector.findCandidates(result.gameDir, getGenreDetectorSafe(activity));
                if (result.pickedExe != null) moveToFront(candidates, result.pickedExe);
                if (candidates.isEmpty()) error = activity.getString(R.string.ppc_no_exe_found);
            }
            catch (GameImporter.ImportException e) {
                error = e.getMessage();
            }
            catch (RuntimeException e) {
                error = e.toString();
            }

            final GameImporter.Result finalResult = result;
            final String finalError = error;
            final List<ExeDetector.Candidate> finalCandidates = candidates;
            activity.runOnUiThread(() -> {
                if (progressDialog.isShowing()) progressDialog.dismiss();
                if (!isAdded()) return;
                if (finalError != null) {
                    if (finalResult != null && !finalResult.inPlace && finalResult.gameDir != null) FileUtils.delete(finalResult.gameDir);
                    if (!"Cancelled".equals(finalError)) AppUtils.showToast(activity, getString(R.string.ppc_import_failed, finalError));
                    return;
                }
                showConfirmDialog(container, finalResult, finalCandidates);
            });
        });
    }

    private GenreDetector getGenreDetectorSafe(Context context) {
        if (genreDetector == null) genreDetector = new GenreDetector(context);
        return genreDetector;
    }

    private static void moveToFront(List<ExeDetector.Candidate> candidates, File exe) {
        for (int i = 0; i < candidates.size(); i++) {
            if (candidates.get(i).file.getAbsolutePath().equals(exe.getAbsolutePath())) {
                candidates.add(0, candidates.remove(i));
                return;
            }
        }
    }

    private void showConfirmDialog(Container container, GameImporter.Result result, List<ExeDetector.Candidate> candidates) {
        final Context context = requireContext();
        final ContentDialog dialog = new ContentDialog(context, R.layout.ppc_import_dialog);
        dialog.setTitle(R.string.ppc_import_game);
        dialog.setCancelable(false);

        final EditText etName = dialog.findViewById(R.id.ETGameName);
        final Spinner sExe = dialog.findViewById(R.id.SExe);
        final Spinner sGenre = dialog.findViewById(R.id.SGenre);
        final TextView tvGenreHint = dialog.findViewById(R.id.TVGenreHint);
        final TextView tvLocation = dialog.findViewById(R.id.TVLocation);

        // Prefer the product name stored in the exe ("Need for Speed Most Wanted") over a folder name.
        ExeDetector.Candidate best = candidates.get(0);
        PEParser.FileVersionInfo bestInfo = ExeDetector.safeVersionInfo(best.file);
        String name = result.suggestedName;
        if (bestInfo != null && bestInfo.ProductName.trim().length() >= 3 && looksGeneric(name)) name = bestInfo.ProductName.trim();
        etName.setText(name);

        sExe.setAdapter(new ArrayAdapter<>(context, android.R.layout.simple_spinner_dropdown_item, candidates));
        sGenre.setAdapter(new ArrayAdapter<>(context, android.R.layout.simple_spinner_dropdown_item, genreLabels()));

        final boolean[] userPickedGenre = {false};
        final Runnable detect = () -> {
            ExeDetector.Candidate candidate = candidates.get(Math.max(0, sExe.getSelectedItemPosition()));
            PEParser.FileVersionInfo info = ExeDetector.safeVersionInfo(candidate.file);
            GenreDetector.Result detection = getGenreDetector().detect(candidate.file.getName(),
                etName.getText().toString(), result.gameDir.getName(), candidate.relativePath,
                info != null ? info.ProductName : null, info != null ? info.FileDescription : null);
            sGenre.setSelection(detection.genre.ordinal());
            tvGenreHint.setText(detection.confident ? R.string.ppc_genre_detected :
                ("unknown".equals(detection.reason) ? R.string.ppc_genre_unknown : R.string.ppc_genre_guess));
        };
        detect.run();

        sExe.setOnItemSelectedListener(new SimpleItemSelectedListener((position) -> {
            if (!userPickedGenre[0]) detect.run();
        }));
        // Only a selection the user touched counts as a manual choice; setSelection() from detect() must not.
        final boolean[] genreTouched = {false};
        sGenre.setOnTouchListener((v, event) -> {
            genreTouched[0] = true;
            return false;
        });
        sGenre.setOnItemSelectedListener(new SimpleItemSelectedListener((position) -> {
            if (!genreTouched[0]) return;
            userPickedGenre[0] = true;
            tvGenreHint.setText("");
        }));

        tvLocation.setText(getString(result.inPlace ? R.string.ppc_location_in_place : R.string.ppc_location_copied, result.gameDir.getPath()));

        dialog.setOnCancelCallback(() -> {
            if (!result.inPlace) executor.execute(() -> FileUtils.delete(result.gameDir));
        });
        dialog.setOnConfirmCallback(() -> {
            String gameName = etName.getText().toString().trim();
            if (gameName.isEmpty()) gameName = result.suggestedName;
            ExeDetector.Candidate exe = candidates.get(Math.max(0, sExe.getSelectedItemPosition()));
            GameGenre genre = GameGenre.values()[Math.max(0, sGenre.getSelectedItemPosition())];
            try {
                library.createGame(container, gameName, exe.file, genre, result.inPlace ? null : result.gameDir);
                AppUtils.showToast(context, getString(R.string.ppc_game_added, gameName));
            }
            catch (java.io.IOException e) {
                AppUtils.showToast(context, getString(R.string.ppc_import_failed, e.getMessage()));
            }
            refresh();
        });
        dialog.show();
    }

    /** Folder names like "Game", "Setup" or "GOG Games" say nothing; the exe's product name is better then. */
    private static boolean looksGeneric(String name) {
        String key = ExeDetector.normalize(name);
        return key.length() < 3 || key.equals("game") || key.equals("games") || key.equals("setup") || key.equals("install") ||
               key.startsWith("gog") || key.equals("bin") || key.equals("pc") || key.matches("[0-9]+");
    }

    private String[] genreLabels() {
        GameGenre[] genres = GameGenre.values();
        String[] labels = new String[genres.length];
        for (int i = 0; i < genres.length; i++) labels[i] = getString(genres[i].labelResId);
        return labels;
    }

    /** A list dialog where tapping an item picks it straight away. */
    private void chooseOne(String title, String[] items, Callback<Integer> callback) {
        final ContentDialog dialog = new ContentDialog(requireContext());
        dialog.setTitle(title);
        dialog.findViewById(R.id.BTConfirm).setVisibility(View.GONE);
        ListView listView = dialog.findViewById(R.id.ListView);
        listView.getLayoutParams().width = AppUtils.getPreferredDialogWidth(requireContext());
        listView.setAdapter(new ArrayAdapter<>(requireContext(), R.layout.ppc_list_item, items));
        listView.setVisibility(View.VISIBLE);
        listView.setOnItemClickListener((parent, view, position, id) -> {
            dialog.dismiss();
            callback.call(position);
        });
        dialog.show();
    }

    // ------------------------------------------------------------------ grid

    private class GamesAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private final List<GameLibrary.Game> games;

        GamesAdapter(List<GameLibrary.Game> games) {
            this.games = games;
        }

        @Override
        public int getItemViewType(int position) {
            return position < games.size() ? VIEW_TYPE_GAME : VIEW_TYPE_ADD;
        }

        @Override
        public int getItemCount() {
            return games.size() + 1;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            int layout = viewType == VIEW_TYPE_GAME ? R.layout.ppc_game_card : R.layout.ppc_add_game_card;
            View view = LayoutInflater.from(parent.getContext()).inflate(layout, parent, false);

            // Box-art shape: covers are 3:4, the size follows the column width.
            GridLayoutManager layoutManager = (GridLayoutManager)recyclerView.getLayoutManager();
            int columnWidth = (parent.getWidth() - parent.getPaddingLeft() - parent.getPaddingRight()) / layoutManager.getSpanCount();
            View cover = view.findViewById(R.id.FLCover);
            if (columnWidth > 0) cover.getLayoutParams().height = (int)((columnWidth - 12 * getResources().getDisplayMetrics().density) * 4 / 3);
            cover.setClipToOutline(true);

            return new RecyclerView.ViewHolder(view) {};
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            View view = holder.itemView;
            if (getItemViewType(position) == VIEW_TYPE_ADD) {
                view.findViewById(R.id.FLCover).setOnClickListener((v) -> startImport());
                return;
            }

            final GameLibrary.Game game = games.get(position);
            ImageView ivCover = view.findViewById(R.id.IVCover);
            ImageView ivIcon = view.findViewById(R.id.IVIcon);
            TextView tvGenre = view.findViewById(R.id.TVGenre);
            TextView tvTitle = view.findViewById(R.id.TVTitle);
            TextView tvSubtitle = view.findViewById(R.id.TVSubtitle);

            Bitmap cover = decodeCover(game.getCoverFile());
            if (cover != null) {
                ivCover.setImageBitmap(cover);
                ivCover.setVisibility(View.VISIBLE);
                ivIcon.setVisibility(View.GONE);
            }
            else {
                ivCover.setVisibility(View.GONE);
                ivIcon.setVisibility(View.VISIBLE);
                if (game.shortcut.icon != null) ivIcon.setImageBitmap(game.shortcut.icon);
                else ivIcon.setImageResource(R.drawable.ppc_icon_game);
            }

            if (game.hasGenre && game.genre != GameGenre.NONE) {
                tvGenre.setText(getString(game.genre.labelResId).toUpperCase(Locale.getDefault()));
                tvGenre.setVisibility(View.VISIBLE);
            }
            else tvGenre.setVisibility(View.GONE);

            tvTitle.setText(game.getName());
            tvSubtitle.setText(game.shortcut.container.getName());

            view.findViewById(R.id.BTPlay).setOnClickListener((v) -> play(game));
            view.findViewById(R.id.FLCover).setOnClickListener((v) -> play(game));
            view.setOnClickListener((v) -> showGameMenu(tvTitle, game));
            view.findViewById(R.id.FLCover).setOnLongClickListener((v) -> {
                showGameMenu(tvTitle, game);
                return true;
            });
        }
    }

    private static Bitmap decodeCover(File file) {
        if (file == null) return null;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = file.length() > 400 * 1024 ? 2 : 1;
        return BitmapFactory.decodeFile(file.getPath(), options);
    }
}
