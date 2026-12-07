package com.winlator.pocket.steam;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** A Windows game the signed-in Steam account owns. */
public class SteamGame {
    public final int appId;
    public final String name;
    /** Path of the 600x900 library cover under the app's asset folder, e.g. "a27126fb.../library_600x900.jpg"; may be empty. */
    public final String capsulePath;
    /** Path of the wide header image, e.g. "header.jpg"; may be empty. */
    public final String headerPath;
    /** "full", "partial" or "" (keyboard and mouse only). */
    public final String controllerSupport;
    /** True when Steam lists the game without a single-player mode (online-only games rarely work under Wine on Android). */
    public final boolean onlineOnly;

    public SteamGame(int appId, String name, String capsulePath, String headerPath, String controllerSupport) {
        this(appId, name, capsulePath, headerPath, controllerSupport, false);
    }

    public SteamGame(int appId, String name, String capsulePath, String headerPath, String controllerSupport, boolean onlineOnly) {
        this.appId = appId;
        this.name = name;
        this.capsulePath = capsulePath != null ? capsulePath : "";
        this.headerPath = headerPath != null ? headerPath : "";
        this.controllerSupport = controllerSupport != null ? controllerSupport : "";
        this.onlineOnly = onlineOnly;
    }

    public boolean hasControllerSupport() {
        return controllerSupport.equalsIgnoreCase("full") || controllerSupport.equalsIgnoreCase("partial");
    }

    /** Cover image addresses to try in order: the exact library cover, the classic cover address, then the wide header. */
    public List<String> coverUrls() {
        ArrayList<String> urls = new ArrayList<>();
        String base = "https://shared.cloudflare.steamstatic.com/store_item_assets/steam/apps/" + appId + "/";
        if (!capsulePath.isEmpty()) urls.add(base + capsulePath);
        urls.add(base + "library_600x900.jpg");
        urls.add("https://cdn.cloudflare.steamstatic.com/steam/apps/" + appId + "/library_600x900.jpg");
        if (!headerPath.isEmpty()) urls.add(base + headerPath);
        urls.add("https://cdn.cloudflare.steamstatic.com/steam/apps/" + appId + "/header.jpg");
        return urls;
    }

    public JSONObject toJSON() throws JSONException {
        JSONObject object = new JSONObject();
        object.put("appId", appId);
        object.put("name", name);
        object.put("capsule", capsulePath);
        object.put("header", headerPath);
        object.put("controller", controllerSupport);
        object.put("onlineOnly", onlineOnly);
        return object;
    }

    public static SteamGame fromJSON(JSONObject object) {
        return new SteamGame(object.optInt("appId"), object.optString("name"), object.optString("capsule"),
            object.optString("header"), object.optString("controller"), object.optBoolean("onlineOnly"));
    }

    public static String listToJSON(List<SteamGame> games) throws JSONException {
        JSONArray array = new JSONArray();
        for (SteamGame game : games) array.put(game.toJSON());
        return array.toString();
    }

    public static ArrayList<SteamGame> listFromJSON(String json) {
        ArrayList<SteamGame> games = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(json);
            for (int i = 0; i < array.length(); i++) {
                SteamGame game = fromJSON(array.getJSONObject(i));
                if (game.appId > 0 && !game.name.isEmpty()) games.add(game);
            }
        }
        catch (JSONException e) {
            // A damaged cache is simply rebuilt on the next refresh.
        }
        return games;
    }
}
