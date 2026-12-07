package com.winlator.pocket.steam;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import in.dragonbra.javasteam.steam.handlers.steamapps.License;
import in.dragonbra.javasteam.steam.handlers.steamapps.PICSProductInfo;
import in.dragonbra.javasteam.steam.handlers.steamapps.PICSRequest;
import in.dragonbra.javasteam.steam.handlers.steamapps.SteamApps;
import in.dragonbra.javasteam.steam.handlers.steamapps.callback.PICSProductInfoCallback;
import in.dragonbra.javasteam.steam.handlers.steamapps.callback.PICSTokensCallback;
import in.dragonbra.javasteam.types.AsyncJobMultiple;
import in.dragonbra.javasteam.types.AsyncJobSingle;
import in.dragonbra.javasteam.types.KeyValue;

/**
 * Turns the account's licenses into the list of Windows games it owns, using Steam's product info (PICS):
 * licenses -> packages -> app ids -> app info (name, type, supported systems, cover paths).
 * Blocking; run on a background thread while the callback loop is running.
 */
public class SteamLibraryLoader {
    public interface Progress {
        void onProgress(int done, int total);
    }

    private static final int PACKAGE_BATCH = 200;
    private static final int APP_BATCH = 150;
    private static final long JOB_TIMEOUT_MS = 60_000;

    private final SteamApps steamApps;

    public SteamLibraryLoader(SteamApps steamApps) {
        this.steamApps = steamApps;
    }

    public List<SteamGame> load(List<License> licenses, Progress progress) throws Exception {
        // 1. Packages the account owns -> app ids inside them. Package 0 is Steam's own free package; skip it.
        ArrayList<PICSRequest> packageRequests = new ArrayList<>();
        for (License license : licenses) {
            if (license.getPackageID() != 0) packageRequests.add(new PICSRequest(license.getPackageID(), license.getAccessToken()));
        }

        LinkedHashSet<Integer> appIds = new LinkedHashSet<>();
        for (List<PICSRequest> batch : batches(packageRequests, PACKAGE_BATCH)) {
            for (PICSProductInfo packageInfo : productInfo(Collections.<PICSRequest>emptyList(), batch, true)) {
                for (KeyValue app : packageInfo.getKeyValues().get("appids").getChildren()) {
                    int appId = app.asInteger(0);
                    if (appId > 0) appIds.add(appId);
                }
            }
        }

        // 2. Access tokens for those apps (some apps hide their info without one).
        HashMap<Integer, Long> tokens = new HashMap<>();
        for (List<Integer> batch : batches(new ArrayList<>(appIds), 500)) {
            AsyncJobSingle<PICSTokensCallback> job = steamApps.picsGetAccessTokens(batch, Collections.<Integer>emptyList());
            job.setTimeout(JOB_TIMEOUT_MS);
            PICSTokensCallback callback = job.toFuture().get(JOB_TIMEOUT_MS + 5000, TimeUnit.MILLISECONDS);
            if (callback != null && callback.getAppTokens() != null) tokens.putAll(callback.getAppTokens());
        }

        // 3. App info, filtered to Windows games.
        ArrayList<PICSRequest> appRequests = new ArrayList<>();
        for (int appId : appIds) {
            Long token = tokens.get(appId);
            appRequests.add(new PICSRequest(appId, token != null ? token : 0L));
        }

        ArrayList<SteamGame> games = new ArrayList<>();
        int done = 0;
        for (List<PICSRequest> batch : batches(appRequests, APP_BATCH)) {
            for (PICSProductInfo appInfo : productInfo(batch, Collections.<PICSRequest>emptyList(), false)) {
                SteamGame game = parseApp(appInfo.getId(), appInfo.getKeyValues());
                if (game != null) games.add(game);
            }
            done += batch.size();
            if (progress != null) progress.onProgress(done, appRequests.size());
        }

        Collections.sort(games, (a, b) -> a.name.compareToIgnoreCase(b.name));
        return games;
    }

    private List<PICSProductInfo> productInfo(List<PICSRequest> apps, List<PICSRequest> packages, boolean wantPackages) throws Exception {
        AsyncJobMultiple<PICSProductInfoCallback> job = steamApps.picsGetProductInfo(apps, packages, false);
        job.setTimeout(JOB_TIMEOUT_MS);
        AsyncJobMultiple.ResultSet<PICSProductInfoCallback> resultSet = job.toFuture().get(JOB_TIMEOUT_MS + 5000, TimeUnit.MILLISECONDS);

        ArrayList<PICSProductInfo> infos = new ArrayList<>();
        if (resultSet == null || resultSet.getResults() == null) return infos;
        for (PICSProductInfoCallback callback : resultSet.getResults()) {
            Map<Integer, PICSProductInfo> map = wantPackages ? callback.getPackages() : callback.getApps();
            if (map != null) infos.addAll(map.values());
        }
        return infos;
    }

    /** Returns the game when this app is a Windows game with a name, otherwise null (tools, DLC, soundtracks, demos...). */
    static SteamGame parseApp(int appId, KeyValue appKeyValues) {
        if (appKeyValues == null) return null;
        KeyValue common = appKeyValues.get("common");
        String name = valueOf(common.get("name"));
        String type = valueOf(common.get("type")).toLowerCase(Locale.ENGLISH);
        String osList = valueOf(common.get("oslist")).toLowerCase(Locale.ENGLISH);

        if (name.isEmpty() || !type.equals("game")) return null;
        // Old games often have no oslist at all; they are Windows games.
        if (!osList.isEmpty() && !osList.contains("windows")) return null;

        String capsule = valueOf(common.get("library_assets_full").get("library_capsule").get("image").get("english"));
        String header = valueOf(common.get("header_image").get("english"));
        String controller = valueOf(common.get("controller_support"));

        // Steam store categories: 2 = single-player; 1, 36, 38, 49 = online multiplayer / PvP / co-op.
        KeyValue categories = common.get("category");
        boolean hasCategories = !categories.getChildren().isEmpty();
        boolean singlePlayer = !valueOf(categories.get("category_2")).isEmpty();
        boolean online = !valueOf(categories.get("category_1")).isEmpty() || !valueOf(categories.get("category_36")).isEmpty() ||
                         !valueOf(categories.get("category_38")).isEmpty() || !valueOf(categories.get("category_49")).isEmpty();
        boolean onlineOnly = hasCategories && online && !singlePlayer;
        return new SteamGame(appId, name, capsule, header, controller, onlineOnly);
    }

    private static String valueOf(KeyValue keyValue) {
        String value = keyValue != null ? keyValue.getValue() : null;
        return value != null ? value.trim() : "";
    }

    static <T> List<List<T>> batches(List<T> items, int size) {
        ArrayList<List<T>> batches = new ArrayList<>();
        for (int i = 0; i < items.size(); i += size) batches.add(new ArrayList<>(items.subList(i, Math.min(items.size(), i + size))));
        return batches;
    }
}
