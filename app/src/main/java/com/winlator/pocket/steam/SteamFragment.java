package com.winlator.pocket.steam;

import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.winlator.ContainerDetailFragment;
import com.winlator.MainActivity;
import com.winlator.R;
import com.winlator.XServerDisplayActivity;
import com.winlator.container.Container;
import com.winlator.container.ContainerManager;
import com.winlator.contentdialog.ContentDialog;
import com.winlator.core.AppUtils;
import com.winlator.core.Callback;
import com.winlator.core.PreloaderDialog;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Steam tab: sign in (with Steam Guard), then browse the Windows games the account owns. */
public class SteamFragment extends Fragment implements SteamSession.Listener, SteamInstallManager.Listener {
    private SteamSession session;
    private SteamInstallManager installManager;
    private final ExecutorService detailsExecutor = Executors.newSingleThreadExecutor();
    private View svSignIn;
    private View llProgress;
    private View llLibrary;
    private EditText etUsername;
    private EditText etPassword;
    private TextView tvSignInError;
    private TextView tvProgress;
    private TextView tvAccount;
    private TextView tvLibraryStatus;
    private EditText etSearch;
    private RecyclerView recyclerView;
    private final GamesAdapter adapter = new GamesAdapter();
    private ContentDialog codeDialog;
    private ContentDialog approvalDialog;
    private SteamSession.State shownDialogState;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setHasOptionsMenu(true);
        session = SteamSession.get(requireContext());
        installManager = SteamInstallManager.get(requireContext());
    }

    @Override
    public void onDestroy() {
        detailsExecutor.shutdown();
        super.onDestroy();
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.ppc_steam_fragment, container, false);
        svSignIn = view.findViewById(R.id.SVSignIn);
        llProgress = view.findViewById(R.id.LLSteamProgress);
        llLibrary = view.findViewById(R.id.LLSteamLibrary);
        etUsername = view.findViewById(R.id.ETSteamUsername);
        etPassword = view.findViewById(R.id.ETSteamPassword);
        tvSignInError = view.findViewById(R.id.TVSteamSignInError);
        tvProgress = view.findViewById(R.id.TVSteamProgress);
        tvAccount = view.findViewById(R.id.TVSteamAccount);
        tvLibraryStatus = view.findViewById(R.id.TVSteamLibraryStatus);
        etSearch = view.findViewById(R.id.ETSteamSearch);
        recyclerView = view.findViewById(R.id.RVSteamGames);

        view.findViewById(R.id.BTSteamSignIn).setOnClickListener((v) -> signIn());
        etPassword.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                signIn();
                return true;
            }
            return false;
        });
        view.findViewById(R.id.BTSteamCancel).setOnClickListener((v) -> session.cancelSignIn());

        float density = getResources().getDisplayMetrics().density;
        int widthDp = (int)(getResources().getDisplayMetrics().widthPixels / density);
        recyclerView.setLayoutManager(new GridLayoutManager(getContext(), Math.max(2, widthDp / 150)));
        recyclerView.setAdapter(adapter);

        etSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                updateLibrary();
            }
        });
        return view;
    }

    @Override
    public void onResume() {
        super.onResume();
        ActionBar actionBar = ((AppCompatActivity)requireActivity()).getSupportActionBar();
        if (actionBar != null) actionBar.setTitle(R.string.ppc_steam);
        session.addListener(this);
        installManager.addListener(this);
        session.resume();
        onStateChanged(session);
        onLibraryChanged(session);
    }

    @Override
    public void onPause() {
        session.removeListener(this);
        installManager.removeListener(this);
        dismissDialogs();
        super.onPause();
    }

    private void signIn() {
        String username = etUsername.getText().toString();
        String password = etPassword.getText().toString();
        if (username.trim().isEmpty() || password.isEmpty()) return;
        etPassword.setText("");
        session.signIn(username, password);
    }

    // ------------------------------------------------------------------ menu

    @Override
    public void onCreateOptionsMenu(@NonNull Menu menu, @NonNull MenuInflater inflater) {
        MenuItem refresh = menu.add(Menu.NONE, 1, Menu.NONE, R.string.ppc_steam_refresh);
        MenuItem signOut = menu.add(Menu.NONE, 2, Menu.NONE, R.string.ppc_steam_sign_out);
        boolean signedIn = session.getState() == SteamSession.State.SIGNED_IN || session.hasSavedSignIn();
        refresh.setVisible(signedIn);
        signOut.setVisible(signedIn);
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == 1) {
            session.refreshLibrary();
            return true;
        }
        if (item.getItemId() == 2) {
            ContentDialog.confirm(requireContext(), R.string.ppc_steam_sign_out_confirm, () -> session.signOut());
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    // ------------------------------------------------------------------ session events

    @Override
    public void onStateChanged(SteamSession session) {
        if (!isAdded() || getView() == null) return;
        SteamSession.State state = session.getState();

        svSignIn.setVisibility(state == SteamSession.State.SIGNED_OUT ? View.VISIBLE : View.GONE);
        llLibrary.setVisibility(state == SteamSession.State.SIGNED_IN ? View.VISIBLE : View.GONE);
        boolean working = state != SteamSession.State.SIGNED_OUT && state != SteamSession.State.SIGNED_IN;
        llProgress.setVisibility(working ? View.VISIBLE : View.GONE);

        String message = session.getMessage();
        tvSignInError.setText(message != null ? message : "");
        tvSignInError.setVisibility(message != null && !message.isEmpty() ? View.VISIBLE : View.GONE);

        switch (state) {
            case CONNECTING: tvProgress.setText(R.string.ppc_steam_connecting); break;
            case LOGGING_ON: tvProgress.setText(R.string.ppc_steam_logging_on); break;
            case WAITING_FOR_APPROVAL: tvProgress.setText(R.string.ppc_steam_waiting_approval); break;
            default: tvProgress.setText(R.string.ppc_steam_signing_in); break;
        }

        if (state == SteamSession.State.NEEDS_CODE) showCodeDialog();
        else if (state == SteamSession.State.NEEDS_APPROVAL_CHOICE) showApprovalDialog();
        else dismissDialogs();

        requireActivity().invalidateOptionsMenu();
    }

    @Override
    public void onInstallsChanged() {
        if (isAdded() && getView() != null) adapter.notifyDataSetChanged();
    }

    @Override
    public void onLibraryChanged(SteamSession session) {
        if (!isAdded() || getView() == null) return;
        updateLibrary();
    }

    private void updateLibrary() {
        List<SteamGame> all = session.getGames();
        String query = etSearch.getText().toString().trim().toLowerCase(Locale.getDefault());
        ArrayList<SteamGame> shown = new ArrayList<>();
        for (SteamGame game : all) if (query.isEmpty() || game.name.toLowerCase(Locale.getDefault()).contains(query)) shown.add(game);
        adapter.setGames(shown);

        String account = session.getAccountName();
        tvAccount.setText(getString(R.string.ppc_steam_signed_in_as, account != null ? account : "", all.size()));

        String status = null;
        if (session.isLibraryLoading()) {
            String progress = session.getLibraryProgress();
            status = progress != null ? getString(R.string.ppc_steam_loading_library_progress, progress) : getString(R.string.ppc_steam_loading_library);
        }
        else if (session.getLibraryError() != null) status = session.getLibraryError();
        else if (all.isEmpty()) status = getString(R.string.ppc_steam_no_games);
        else if (shown.isEmpty()) status = getString(R.string.ppc_steam_no_match);
        tvLibraryStatus.setText(status != null ? status : "");
        tvLibraryStatus.setVisibility(status != null ? View.VISIBLE : View.GONE);
    }

    // ------------------------------------------------------------------ Steam Guard dialogs

    private void showCodeDialog() {
        if (codeDialog != null && codeDialog.isShowing() && shownDialogState == SteamSession.State.NEEDS_CODE) {
            // Same dialog, new attempt: just show the "wrong code" line.
            codeDialog.findViewById(R.id.TVSteamCodeError).setVisibility(session.wasCodeIncorrect() ? View.VISIBLE : View.GONE);
            return;
        }
        dismissDialogs();

        codeDialog = new ContentDialog(requireContext(), R.layout.ppc_steam_code_dialog);
        codeDialog.setCancelable(false);
        boolean email = session.getCodeType() == SteamSession.CodeType.EMAIL;
        codeDialog.setTitle(email ? R.string.ppc_steam_code_email_title : R.string.ppc_steam_code_app_title);

        TextView tvMessage = codeDialog.findViewById(R.id.TVSteamCodeMessage);
        String hint = session.getCodeEmailHint();
        tvMessage.setText(email ? getString(R.string.ppc_steam_code_email, hint != null && !hint.isEmpty() ? " (" + hint + ")" : "") : getString(R.string.ppc_steam_code_app));
        codeDialog.findViewById(R.id.TVSteamCodeError).setVisibility(session.wasCodeIncorrect() ? View.VISIBLE : View.GONE);

        final EditText etCode = codeDialog.findViewById(R.id.ETSteamCode);
        codeDialog.setOnConfirmCallback(() -> session.submitCode(etCode.getText().toString()));
        codeDialog.setOnCancelCallback(() -> session.cancelSignIn());
        shownDialogState = SteamSession.State.NEEDS_CODE;
        codeDialog.show();
        etCode.requestFocus();
    }

    private void showApprovalDialog() {
        if (approvalDialog != null && approvalDialog.isShowing()) return;
        dismissDialogs();

        approvalDialog = new ContentDialog(requireContext());
        approvalDialog.setCancelable(false);
        approvalDialog.setTitle(R.string.ppc_steam_approval_title);
        approvalDialog.setMessage(R.string.ppc_steam_approval_message);
        ((TextView)approvalDialog.findViewById(R.id.BTConfirm)).setText(R.string.ppc_steam_approve_in_app);
        ((TextView)approvalDialog.findViewById(R.id.BTCancel)).setText(R.string.ppc_steam_use_code);
        approvalDialog.setOnConfirmCallback(() -> session.chooseApproval(true));
        approvalDialog.setOnCancelCallback(() -> session.chooseApproval(false));
        shownDialogState = SteamSession.State.NEEDS_APPROVAL_CHOICE;
        approvalDialog.show();
    }

    private void dismissDialogs() {
        if (codeDialog != null && codeDialog.isShowing()) codeDialog.dismiss();
        if (approvalDialog != null && approvalDialog.isShowing()) approvalDialog.dismiss();
        codeDialog = null;
        approvalDialog = null;
        shownDialogState = null;
    }

    // ------------------------------------------------------------------ game grid

    private void onGameClicked(SteamGame game) {
        SteamInstallManager.Install install = installManager.getInstall(game.appId);
        if (install == null) {
            startInstall(game);
            return;
        }

        switch (install.status) {
            case INSTALLED:
                showChoice(game.name, null, R.string.ppc_steam_play, () -> play(install),
                    R.string.ppc_steam_uninstall, () -> confirm(getString(R.string.ppc_steam_uninstall_confirm, game.name),
                        () -> installManager.uninstall(game.appId)));
                break;
            case PAUSED:
                showChoice(game.name, getString(R.string.ppc_steam_paused, installManager.progressText(install)),
                    R.string.ppc_steam_resume, () -> resumeOrSignIn(game.appId),
                    R.string.ppc_steam_cancel_download, () -> confirmCancel(game));
                break;
            case FAILED:
                showChoice(game.name, getString(R.string.ppc_steam_failed_message, install.message != null ? install.message : "?"),
                    R.string.ppc_steam_retry, () -> resumeOrSignIn(game.appId),
                    R.string.ppc_steam_cancel_download, () -> confirmCancel(game));
                break;
            default: // queued, preparing, downloading, installing
                showChoice(game.name, statusText(install), R.string.ppc_steam_pause, () -> installManager.pause(game.appId),
                    R.string.ppc_steam_cancel_download, () -> confirmCancel(game));
                break;
        }
    }

    private void resumeOrSignIn(int appId) {
        if (!session.isSignedIn()) {
            AppUtils.showToast(getContext(), R.string.ppc_steam_need_sign_in);
            session.resume();
            return;
        }
        installManager.resume(appId);
    }

    private void confirmCancel(SteamGame game) {
        confirm(getString(R.string.ppc_steam_cancel_confirm, game.name), () -> installManager.cancel(game.appId));
    }

    private void alert(String message) {
        ContentDialog dialog = new ContentDialog(requireContext());
        dialog.setMessage(message, R.drawable.content_dialog_type_alert);
        dialog.findViewById(R.id.BTCancel).setVisibility(View.GONE);
        dialog.show();
    }

    private void confirm(String message, Runnable onConfirm) {
        ContentDialog dialog = new ContentDialog(requireContext());
        dialog.setMessage(message, R.drawable.content_dialog_type_confirm);
        dialog.setOnConfirmCallback(onConfirm);
        dialog.show();
    }

    /** Two-action dialog: confirm button = first action, the other button = second action; tap outside to close. */
    private void showChoice(String title, String message, int firstLabel, Runnable first, int secondLabel, Runnable second) {
        ContentDialog dialog = new ContentDialog(requireContext());
        dialog.setTitle(title);
        if (message != null) dialog.setMessage(message);
        ((TextView)dialog.findViewById(R.id.BTConfirm)).setText(firstLabel);
        ((TextView)dialog.findViewById(R.id.BTCancel)).setText(secondLabel);
        dialog.setOnConfirmCallback(first);
        dialog.setOnCancelCallback(second);
        dialog.show();
    }

    private void play(SteamInstallManager.Install install) {
        File shortcut = new File(install.shortcutPath);
        if (!shortcut.isFile()) {
            onInstallsChanged();
            return;
        }
        Intent intent = new Intent(requireActivity(), XServerDisplayActivity.class);
        intent.putExtra("container_id", install.containerId);
        intent.putExtra("shortcut_path", shortcut.getPath());
        startActivity(intent);
    }

    // ------------------------------------------------------------------ install flow

    private void startInstall(SteamGame game) {
        ArrayList<Container> containers = new ContainerManager(requireContext()).getContainers();
        if (containers.isEmpty()) {
            ContentDialog.alert(requireContext(), R.string.ppc_need_container, () -> {
                if (getActivity() instanceof MainActivity) ((MainActivity)getActivity()).showFragment(new ContainerDetailFragment());
            });
            return;
        }

        Callback<Container> withContainer = (container) -> fetchDetailsThenConfirm(game, container);
        if (containers.size() == 1) {
            withContainer.call(containers.get(0));
            return;
        }
        String[] names = new String[containers.size()];
        for (int i = 0; i < names.length; i++) names[i] = containers.get(i).getName();
        ContentDialog.showSelectionList(requireContext(), R.string.ppc_steam_choose_container, names, false, (positions) -> {
            if (!positions.isEmpty()) withContainer.call(containers.get(positions.get(0)));
        });
    }

    private void fetchDetailsThenConfirm(SteamGame game, Container container) {
        final PreloaderDialog preloader = new PreloaderDialog(requireActivity());
        preloader.show(R.string.ppc_steam_getting_details);
        detailsExecutor.execute(() -> {
            SteamAppDetails details = null;
            String error = null;
            try {
                details = session.fetchAppDetails(game.appId);
            }
            catch (Exception e) {
                error = e.getMessage() != null ? e.getMessage() : e.toString();
            }
            final SteamAppDetails finalDetails = details;
            final String finalError = error;
            if (getActivity() == null) return;
            getActivity().runOnUiThread(() -> {
                preloader.close();
                if (!isAdded()) return;
                if (finalDetails == null) {
                    alert(getString(R.string.ppc_steam_details_failed, finalError));
                    return;
                }
                confirmInstall(game, finalDetails, container);
            });
        });
    }

    private void confirmInstall(SteamGame game, SteamAppDetails details, Container container) {
        File target = SteamInstallManager.installFolder(container, details);
        File existing = target;
        while (existing != null && !existing.exists()) existing = existing.getParentFile();
        long free = existing != null ? existing.getUsableSpace() : 0;
        long needed = details.installSize > 0 ? details.installSize + 200L * 1024 * 1024 : 0;

        String message = details.installSize > 0 ?
            getString(R.string.ppc_steam_install_details, SteamInstallManager.formatSize(details.downloadSize),
                SteamInstallManager.formatSize(details.installSize), SteamInstallManager.formatSize(free), target.getName()) :
            getString(R.string.ppc_steam_install_unknown_size, SteamInstallManager.formatSize(free), target.getName());
        if (game.onlineOnly) message = getString(R.string.ppc_steam_online_warning) + "\n\n" + message;

        ContentDialog dialog = new ContentDialog(requireContext());
        dialog.setTitle(getString(R.string.ppc_steam_install_title, game.name));
        dialog.setMessage(message);
        ((TextView)dialog.findViewById(R.id.BTConfirm)).setText(R.string.ppc_steam_install);
        dialog.setOnConfirmCallback(() -> {
            if (needed > 0 && free > 0 && needed > free) {
                alert(getString(R.string.ppc_steam_not_enough_space,
                    SteamInstallManager.formatSize(needed), SteamInstallManager.formatSize(free)));
                return;
            }
            installManager.install(details, container);
        });
        dialog.show();
    }

    private String statusText(SteamInstallManager.Install install) {
        switch (install.status) {
            case QUEUED: return getString(R.string.ppc_steam_queued);
            case PREPARING: return install.message != null ? install.message : getString(R.string.ppc_steam_preparing);
            case DOWNLOADING: return install.message != null && install.doneBytes == 0 ? install.message : installManager.progressText(install);
            case PAUSED: return getString(R.string.ppc_steam_paused, installManager.progressText(install));
            case FAILED: return getString(R.string.ppc_steam_failed);
            case INSTALLING: return getString(R.string.ppc_steam_installing);
            case INSTALLED: return getString(R.string.ppc_steam_installed);
            default: return getString(R.string.ppc_steam_not_installed);
        }
    }

    private class GamesAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private List<SteamGame> games = new ArrayList<>();

        void setGames(List<SteamGame> games) {
            this.games = games;
            notifyDataSetChanged();
        }

        @Override
        public int getItemCount() {
            return games.size();
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.ppc_game_card, parent, false);
            GridLayoutManager layoutManager = (GridLayoutManager)recyclerView.getLayoutManager();
            int columnWidth = (parent.getWidth() - parent.getPaddingLeft() - parent.getPaddingRight()) / layoutManager.getSpanCount();
            View cover = view.findViewById(R.id.FLCover);
            if (columnWidth > 0) cover.getLayoutParams().height = (int)((columnWidth - 12 * getResources().getDisplayMetrics().density) * 3 / 2);
            cover.setClipToOutline(true);
            return new RecyclerView.ViewHolder(view) {};
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            final SteamGame game = games.get(position);
            View view = holder.itemView;
            final ImageView ivCover = view.findViewById(R.id.IVCover);
            final ImageView ivIcon = view.findViewById(R.id.IVIcon);
            TextView tvGenre = view.findViewById(R.id.TVGenre);
            TextView tvTitle = view.findViewById(R.id.TVTitle);
            TextView tvSubtitle = view.findViewById(R.id.TVSubtitle);

            tvTitle.setText(game.name);
            SteamInstallManager.Install install = installManager.getInstall(game.appId);
            tvSubtitle.setText(install != null ? statusText(install) : getString(R.string.ppc_steam_not_installed));
            tvSubtitle.setTextColor(install != null && install.status == SteamInstallManager.Status.FAILED ? 0xfff87171 :
                (install != null && install.isActive() ? 0xff22d3ee : tvTitle.getCurrentTextColor() & 0xb3ffffff));

            if (game.onlineOnly) {
                tvGenre.setText(R.string.ppc_steam_online_badge);
                tvGenre.setVisibility(View.VISIBLE);
            }
            else {
                tvGenre.setText(getString(R.string.ppc_steam_controller).toUpperCase(Locale.getDefault()));
                tvGenre.setVisibility(game.hasControllerSupport() ? View.VISIBLE : View.GONE);
            }

            View playButton = view.findViewById(R.id.BTPlay);
            boolean installed = install != null && install.status == SteamInstallManager.Status.INSTALLED;
            playButton.setVisibility(installed ? View.VISIBLE : View.GONE);
            playButton.setOnClickListener((v) -> play(install));

            ivCover.setImageDrawable(null);
            ivCover.setVisibility(View.GONE);
            ivIcon.setVisibility(View.VISIBLE);
            ivIcon.setImageResource(R.drawable.ppc_icon_cloud);
            SteamCoverLoader.get(requireContext()).load(game, ivCover, (Bitmap bitmap, boolean portrait) -> {
                ivCover.setScaleType(portrait ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_CENTER);
                ivCover.setImageBitmap(bitmap);
                ivCover.setVisibility(View.VISIBLE);
                ivIcon.setVisibility(View.GONE);
            });

            view.setOnClickListener((v) -> onGameClicked(game));
            view.findViewById(R.id.FLCover).setOnClickListener((v) -> onGameClicked(game));
        }
    }
}
