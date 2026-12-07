package com.winlator.pocket.steam;

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import com.winlator.core.FileUtils;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import in.dragonbra.javasteam.enums.EResult;
import in.dragonbra.javasteam.steam.authentication.AuthPollResult;
import in.dragonbra.javasteam.steam.authentication.AuthSessionDetails;
import in.dragonbra.javasteam.steam.authentication.AuthenticationException;
import in.dragonbra.javasteam.steam.authentication.CredentialsAuthSession;
import in.dragonbra.javasteam.steam.authentication.IAuthenticator;
import in.dragonbra.javasteam.steam.handlers.steamapps.License;
import in.dragonbra.javasteam.steam.handlers.steamapps.PICSProductInfo;
import in.dragonbra.javasteam.steam.handlers.steamapps.PICSRequest;
import in.dragonbra.javasteam.steam.handlers.steamapps.callback.PICSProductInfoCallback;
import in.dragonbra.javasteam.steam.handlers.steamapps.callback.PICSTokensCallback;
import in.dragonbra.javasteam.types.AsyncJobMultiple;
import in.dragonbra.javasteam.types.AsyncJobSingle;
import in.dragonbra.javasteam.steam.handlers.steamapps.SteamApps;
import in.dragonbra.javasteam.steam.handlers.steamapps.callback.LicenseListCallback;
import in.dragonbra.javasteam.steam.handlers.steamuser.LogOnDetails;
import in.dragonbra.javasteam.steam.handlers.steamuser.SteamUser;
import in.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOffCallback;
import in.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOnCallback;
import in.dragonbra.javasteam.steam.steamclient.SteamClient;
import in.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackManager;
import in.dragonbra.javasteam.steam.steamclient.callbacks.ConnectedCallback;
import in.dragonbra.javasteam.steam.steamclient.callbacks.DisconnectedCallback;

/**
 * One Steam connection for the whole app, built on JavaSteam (MIT license).
 *
 * Threads: JavaSteam's callbacks are pumped on a dedicated thread; anything that blocks (sign-in, library
 * download) runs on a worker thread; listeners are always called on the main thread.
 */
public final class SteamSession {
    public enum State {
        SIGNED_OUT, CONNECTING, SIGNING_IN, NEEDS_CODE, NEEDS_APPROVAL_CHOICE, WAITING_FOR_APPROVAL, LOGGING_ON, SIGNED_IN
    }

    public enum CodeType {EMAIL, AUTHENTICATOR_APP}

    public interface Listener {
        void onStateChanged(SteamSession session);
        void onLibraryChanged(SteamSession session);
    }

    private static final int LOGIN_ID = 0x50504347; // "PPCG": lets the PC Steam client stay signed in at the same time
    private static final int MAX_RECONNECTS = 4;
    private static SteamSession instance;

    private final Context context;
    private final SteamTokenStore tokenStore;
    private final File libraryCacheFile;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();

    private SteamClient steamClient;
    private CallbackManager callbackManager;
    private SteamUser steamUser;
    private SteamApps steamApps;
    private Thread callbackThread;
    private volatile boolean callbackLoopRunning = false;
    private volatile boolean userDisconnecting = false;
    private int reconnectAttempts = 0;
    private Runnable afterConnect;

    // State shown by the UI (read on the main thread)
    private volatile State state = State.SIGNED_OUT;
    private volatile String message;
    private volatile CodeType codeType = CodeType.EMAIL;
    private volatile String codeEmailHint;
    private volatile boolean codeWasIncorrect;
    private volatile List<SteamGame> games = Collections.emptyList();
    private volatile boolean libraryLoading = false;
    private volatile String libraryProgress;
    private volatile String libraryError;
    private volatile List<License> licenses;

    // Pending answers to Steam Guard questions
    private volatile CompletableFuture<String> pendingCode;
    private volatile CompletableFuture<Boolean> pendingApprovalChoice;
    private volatile CompletableFuture<AuthPollResult> pendingPoll;

    private SteamSession(Context context) {
        this.context = context.getApplicationContext();
        this.tokenStore = new SteamTokenStore(this.context);
        File dir = new File(this.context.getFilesDir(), "pocket/steam");
        if (!dir.isDirectory()) dir.mkdirs();
        this.libraryCacheFile = new File(dir, "library.json");
        if (libraryCacheFile.isFile() && tokenStore.getAccountName() != null) {
            games = SteamGame.listFromJSON(FileUtils.readString(libraryCacheFile));
        }
    }

    public static synchronized SteamSession get(Context context) {
        if (instance == null) instance = new SteamSession(context);
        return instance;
    }

    // ------------------------------------------------------------------ getters for the UI

    public State getState() { return state; }
    public String getMessage() { return message; }
    public CodeType getCodeType() { return codeType; }
    public String getCodeEmailHint() { return codeEmailHint; }
    public boolean wasCodeIncorrect() { return codeWasIncorrect; }
    public String getAccountName() { return tokenStore.getAccountName(); }
    public List<SteamGame> getGames() { return games; }
    public boolean isLibraryLoading() { return libraryLoading; }
    public String getLibraryProgress() { return libraryProgress; }
    public String getLibraryError() { return libraryError; }
    public boolean hasSavedSignIn() { return tokenStore.hasToken(); }
    public boolean isSignedIn() { return state == State.SIGNED_IN; }
    public SteamClient getSteamClient() { return steamClient; }
    public List<License> getLicenses() { return licenses; }

    /** Install details for one game (folder, start exe, size). Blocking: call from a background thread. */
    public SteamAppDetails fetchAppDetails(int appId) throws Exception {
        SteamApps apps = steamApps;
        if (apps == null || state != State.SIGNED_IN) throw new IllegalStateException("Not signed in to Steam");

        AsyncJobSingle<PICSTokensCallback> tokenJob = apps.picsGetAccessTokens(Collections.singletonList(appId), Collections.<Integer>emptyList());
        tokenJob.setTimeout(30_000);
        PICSTokensCallback tokens = tokenJob.toFuture().get(35, TimeUnit.SECONDS);
        Long token = tokens != null && tokens.getAppTokens() != null ? tokens.getAppTokens().get(appId) : null;

        AsyncJobMultiple<PICSProductInfoCallback> infoJob = apps.picsGetProductInfo(
            Collections.singletonList(new PICSRequest(appId, token != null ? token : 0L)), Collections.<PICSRequest>emptyList(), false);
        infoJob.setTimeout(30_000);
        AsyncJobMultiple.ResultSet<PICSProductInfoCallback> resultSet = infoJob.toFuture().get(35, TimeUnit.SECONDS);
        if (resultSet != null && resultSet.getResults() != null) {
            for (PICSProductInfoCallback callback : resultSet.getResults()) {
                PICSProductInfo info = callback.getApps() != null ? callback.getApps().get(appId) : null;
                if (info != null) return SteamAppDetails.parse(appId, info.getKeyValues());
            }
        }
        throw new IllegalStateException("Steam returned no information for this game");
    }

    public void addListener(Listener listener) {
        if (!listeners.contains(listener)) listeners.add(listener);
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    // ------------------------------------------------------------------ actions (call from the main thread)

    /** Opens the Steam screen: signs in with the saved token if there is one. */
    public void resume() {
        if (state == State.SIGNED_OUT && tokenStore.hasToken()) {
            setState(State.LOGGING_ON, null);
            connectThen(this::logOnWithSavedToken);
        }
    }

    public void signIn(String username, String password) {
        if (username == null || username.trim().isEmpty() || password == null || password.isEmpty()) return;
        setState(State.CONNECTING, null);
        final String user = username.trim();
        connectThen(() -> worker.execute(() -> authenticate(user, password)));
    }

    public void submitCode(String code) {
        CompletableFuture<String> future = pendingCode;
        if (future != null && code != null && !code.trim().isEmpty()) {
            setState(State.SIGNING_IN, null);
            future.complete(code.trim().toUpperCase(java.util.Locale.ENGLISH));
        }
    }

    /** @param approveInApp true = approve the sign-in in the Steam mobile app, false = type a code instead */
    public void chooseApproval(boolean approveInApp) {
        CompletableFuture<Boolean> future = pendingApprovalChoice;
        if (future != null) {
            setState(approveInApp ? State.WAITING_FOR_APPROVAL : State.SIGNING_IN, null);
            future.complete(approveInApp);
        }
    }

    public void cancelSignIn() {
        cancelPending();
        disconnect();
        setState(State.SIGNED_OUT, null);
    }

    public void signOut() {
        cancelPending();
        tokenStore.clearToken();
        licenses = null;
        games = Collections.emptyList();
        libraryCacheFile.delete();
        afterConnect = null;
        userDisconnecting = true;
        reconnectAttempts = 0;
        // Network calls are not allowed on the main thread.
        final SteamClient client = steamClient;
        final SteamUser user = steamUser;
        worker.execute(() -> {
            try {
                if (client != null && user != null && client.isConnected()) user.logOff();
            }
            catch (RuntimeException e) {
                // Already gone.
            }
            try {
                if (client != null) client.disconnect();
            }
            catch (RuntimeException e) {
                // Nothing to do.
            }
        });
        setState(State.SIGNED_OUT, null);
        notifyLibrary();
    }

    public void refreshLibrary() {
        if (state == State.SIGNED_IN && licenses != null) loadLibrary(licenses);
        else resume();
    }

    // ------------------------------------------------------------------ connection

    private synchronized void ensureClient() {
        if (steamClient != null) return;
        steamClient = new SteamClient();
        callbackManager = new CallbackManager(steamClient);
        steamUser = steamClient.getHandler(SteamUser.class);
        steamApps = steamClient.getHandler(SteamApps.class);

        callbackManager.subscribe(ConnectedCallback.class, this::onConnected);
        callbackManager.subscribe(DisconnectedCallback.class, this::onDisconnected);
        callbackManager.subscribe(LoggedOnCallback.class, this::onLoggedOn);
        callbackManager.subscribe(LoggedOffCallback.class, this::onLoggedOff);
        callbackManager.subscribe(LicenseListCallback.class, this::onLicenseList);
    }

    private synchronized void startCallbackLoop() {
        if (callbackLoopRunning) return;
        callbackLoopRunning = true;
        callbackThread = new Thread(() -> {
            while (callbackLoopRunning) {
                try {
                    callbackManager.runWaitCallbacks(1000L);
                }
                catch (RuntimeException e) {
                    // One bad callback must not stop the loop.
                }
            }
        }, "SteamCallbacks");
        callbackThread.setDaemon(true);
        callbackThread.start();
    }

    private void connectThen(Runnable action) {
        ensureClient();
        startCallbackLoop();
        if (steamClient.isConnected()) {
            action.run();
            return;
        }
        afterConnect = action;
        userDisconnecting = false;
        worker.execute(() -> {
            try {
                steamClient.connect();
            }
            catch (RuntimeException e) {
                post(() -> setState(State.SIGNED_OUT, "Couldn't reach Steam: " + e.getMessage()));
            }
        });
    }

    private void disconnect() {
        afterConnect = null;
        userDisconnecting = true;
        reconnectAttempts = 0;
        if (steamClient != null) {
            final SteamClient client = steamClient;
            worker.execute(() -> {
                try {
                    client.disconnect();
                }
                catch (RuntimeException e) {
                    // Nothing to do.
                }
            });
        }
    }

    private void onConnected(ConnectedCallback callback) {
        reconnectAttempts = 0;
        Runnable action = afterConnect;
        afterConnect = null;
        if (action != null) post(action);
    }

    private void onDisconnected(DisconnectedCallback callback) {
        if (callback.isUserInitiated() || userDisconnecting) return;

        // Dropped by the network: come back quietly if we were signed in or signing in with the saved token.
        boolean wasUsingToken = state == State.SIGNED_IN || state == State.LOGGING_ON;
        if (wasUsingToken && tokenStore.hasToken() && reconnectAttempts < MAX_RECONNECTS) {
            reconnectAttempts++;
            long delay = 2000L * reconnectAttempts;
            mainHandler.postDelayed(() -> {
                setState(State.LOGGING_ON, null);
                connectThen(this::logOnWithSavedToken);
            }, delay);
            return;
        }

        cancelPending();
        post(() -> setState(State.SIGNED_OUT, wasUsingToken || state != State.SIGNED_OUT ? "Lost the connection to Steam. Check the internet connection and try again." : null));
    }

    // ------------------------------------------------------------------ sign-in

    private final IAuthenticator authenticator = new IAuthenticator() {
        @Override
        public CompletableFuture<String> getDeviceCode(boolean previousCodeWasIncorrect) {
            return askForCode(CodeType.AUTHENTICATOR_APP, null, previousCodeWasIncorrect);
        }

        @Override
        public CompletableFuture<String> getEmailCode(String email, boolean previousCodeWasIncorrect) {
            return askForCode(CodeType.EMAIL, email, previousCodeWasIncorrect);
        }

        @Override
        public CompletableFuture<Boolean> acceptDeviceConfirmation() {
            CompletableFuture<Boolean> future = new CompletableFuture<>();
            pendingApprovalChoice = future;
            post(() -> setState(State.NEEDS_APPROVAL_CHOICE, null));
            return future;
        }
    };

    private CompletableFuture<String> askForCode(CodeType type, String emailHint, boolean previousIncorrect) {
        CompletableFuture<String> future = new CompletableFuture<>();
        pendingCode = future;
        post(() -> {
            codeType = type;
            codeEmailHint = emailHint;
            codeWasIncorrect = previousIncorrect;
            setState(State.NEEDS_CODE, null);
        });
        return future;
    }

    /** Runs on the worker thread. */
    private void authenticate(String username, String password) {
        post(() -> setState(State.SIGNING_IN, null));
        try {
            AuthSessionDetails details = new AuthSessionDetails();
            details.username = username;
            details.password = password;
            details.persistentSession = true;
            details.guardData = tokenStore.getGuardData();
            details.deviceFriendlyName = "Pocket PC Gaming (" + Build.MODEL + ")";
            details.authenticator = authenticator;

            CredentialsAuthSession authSession = steamClient.getAuthentication().beginAuthSessionViaCredentials(details).get(60, TimeUnit.SECONDS);
            CompletableFuture<AuthPollResult> poll = authSession.pollingWaitForResult();
            pendingPoll = poll;
            AuthPollResult result = poll.get();
            pendingPoll = null;

            tokenStore.save(result.getAccountName(), result.getRefreshToken(), result.getNewGuardData());
            post(() -> {
                setState(State.LOGGING_ON, null);
                logOnWithSavedToken();
            });
        }
        catch (CancellationException e) {
            // The user pressed Cancel.
        }
        catch (ExecutionException e) {
            String text = describeAuthError(e.getCause());
            post(() -> setState(State.SIGNED_OUT, text));
        }
        catch (Exception e) {
            String text = describeAuthError(e);
            post(() -> setState(State.SIGNED_OUT, text));
        }
        finally {
            pendingCode = null;
            pendingApprovalChoice = null;
        }
    }

    static String describeAuthError(Throwable error) {
        if (error instanceof CancellationException) return null;
        if (error instanceof java.util.concurrent.TimeoutException) return "Steam didn't answer in time. Please try again.";
        if (error instanceof AuthenticationException) {
            EResult result = ((AuthenticationException)error).getResult();
            if (result == EResult.InvalidPassword) return "Wrong account name or password.";
            if (result == EResult.RateLimitExceeded || result == EResult.AccountLoginDeniedThrottle) return "Too many sign-in attempts. Wait a while, then try again.";
            if (result == EResult.AccountDisabled) return "This Steam account is disabled.";
            if (result == EResult.Expired || result == EResult.Timeout) return "The sign-in request expired. Please try again.";
            if (result != null) return "Steam refused the sign-in (" + result + ").";
        }
        String message = error != null ? error.getMessage() : null;
        return "Sign-in failed" + (message != null && !message.isEmpty() ? ": " + message : ".");
    }

    private void logOnWithSavedToken() {
        if (!tokenStore.hasToken()) {
            setState(State.SIGNED_OUT, null);
            return;
        }
        final String account = tokenStore.getAccountName();
        final String token = tokenStore.getRefreshToken();
        if (steamClient == null || !steamClient.isConnected()) {
            connectThen(this::logOnWithSavedToken);
            return;
        }
        worker.execute(() -> {
            try {
                LogOnDetails details = new LogOnDetails();
                details.setUsername(account);
                details.setAccessToken(token);
                details.setShouldRememberPassword(true);
                details.setLoginID(LOGIN_ID);
                details.setMachineName("Pocket PC Gaming");
                steamUser.logOn(details);
            }
            catch (RuntimeException e) {
                post(() -> setState(State.SIGNED_OUT, "Steam sign-in failed: " + e.getMessage()));
            }
        });
    }

    private void onLoggedOn(LoggedOnCallback callback) {
        EResult result = callback.getResult();
        if (result == EResult.OK) {
            reconnectAttempts = 0;
            post(() -> setState(State.SIGNED_IN, null));
            return;
        }

        if (result == EResult.InvalidPassword || result == EResult.AccessDenied || result == EResult.Expired ||
            result == EResult.Revoked || result == EResult.InvalidSignature || result == EResult.AccountLogonDenied) {
            // The saved sign-in is no longer valid.
            tokenStore.clearToken();
            disconnect();
            post(() -> setState(State.SIGNED_OUT, "Your Steam sign-in has expired. Please sign in again."));
        }
        else {
            disconnect();
            post(() -> setState(State.SIGNED_OUT, "Steam is busy right now (" + result + "). Try again in a moment."));
        }
    }

    private void onLoggedOff(LoggedOffCallback callback) {
        EResult result = callback.getResult();
        if (userDisconnecting) return;
        String text = result == EResult.LogonSessionReplaced ?
            "Steam signed this app out because the account signed in somewhere else. Open Steam here again to reconnect." :
            "Signed out by Steam (" + result + ").";
        disconnect();
        post(() -> setState(State.SIGNED_OUT, text));
    }

    // ------------------------------------------------------------------ library

    private void onLicenseList(LicenseListCallback callback) {
        if (callback.getResult() != EResult.OK || callback.getLicenseList() == null) return;
        List<License> list = new ArrayList<>(callback.getLicenseList());
        licenses = list;
        post(() -> loadLibrary(list));
    }

    private void loadLibrary(List<License> list) {
        if (libraryLoading) return;
        libraryLoading = true;
        libraryError = null;
        libraryProgress = null;
        notifyLibrary();

        final SteamApps apps = steamApps;
        worker.execute(() -> {
            try {
                List<SteamGame> loaded = new SteamLibraryLoader(apps).load(list, (done, total) -> {
                    libraryProgress = done + " / " + total;
                    post(this::notifyLibrary);
                });
                if (!tokenStore.hasToken()) return; // signed out while loading
                try {
                    FileUtils.writeString(libraryCacheFile, SteamGame.listToJSON(loaded));
                }
                catch (Exception e) {
                    // The list still shows; it just isn't cached.
                }
                games = loaded;
            }
            catch (Exception e) {
                libraryError = "Couldn't load your Steam library" + (e.getMessage() != null ? ": " + e.getMessage() : ".");
            }
            finally {
                libraryLoading = false;
                libraryProgress = null;
                post(this::notifyLibrary);
            }
        });
    }

    // ------------------------------------------------------------------ helpers

    private void cancelPending() {
        CompletableFuture<String> code = pendingCode;
        if (code != null) code.cancel(true);
        CompletableFuture<Boolean> approval = pendingApprovalChoice;
        if (approval != null) approval.cancel(true);
        CompletableFuture<AuthPollResult> poll = pendingPoll;
        if (poll != null) poll.cancel(true);
        pendingCode = null;
        pendingApprovalChoice = null;
        pendingPoll = null;
    }

    private void setState(State newState, String newMessage) {
        state = newState;
        message = newMessage;
        for (Listener listener : listeners) listener.onStateChanged(this);
    }

    private void notifyLibrary() {
        for (Listener listener : listeners) listener.onLibraryChanged(this);
    }

    private void post(Runnable runnable) {
        if (Looper.myLooper() == Looper.getMainLooper()) runnable.run();
        else mainHandler.post(runnable);
    }
}
