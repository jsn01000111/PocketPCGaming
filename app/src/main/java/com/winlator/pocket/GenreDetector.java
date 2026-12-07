package com.winlator.pocket;

import android.content.Context;

import com.winlator.core.FileUtils;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;

/**
 * Guesses what kind of game an imported .exe is, so the right on-screen controls are picked.
 * Works fully offline, from assets/pocket/known_games.json, in three steps:
 *   1. a known game title found in the folder name, exe name or the exe's product name,
 *   2. an exe file name that belongs to only one known game type,
 *   3. keywords in those names ("rally", "strike", "craft", ...).
 * If nothing matches, the result is not confident and the import dialog asks the user.
 */
public class GenreDetector {
    public static class Result {
        public final GameGenre genre;
        public final boolean confident;
        public final String reason;

        Result(GameGenre genre, boolean confident, String reason) {
            this.genre = genre;
            this.confident = confident;
            this.reason = reason;
        }
    }

    private static class KnownGame {
        GameGenre genre;
        /** Letters and digits only: "needforspeed". Matched anywhere, so "NeedForSpeed_MW" works. */
        final ArrayList<String> titleKeys = new ArrayList<>();
        /** Short titles as whole words: " myst ". Matched only between word breaks, so "Mystery" is not "Myst". */
        final ArrayList<String> shortTitleWords = new ArrayList<>();
    }

    private final ArrayList<KnownGame> knownGames = new ArrayList<>();
    private final HashMap<String, HashSet<GameGenre>> exeGenres = new HashMap<>();
    private final HashMap<GameGenre, ArrayList<String>> keywords = new HashMap<>();

    public GenreDetector(Context context) {
        try {
            load(new JSONObject(FileUtils.readString(context, "pocket/known_games.json")));
        }
        catch (JSONException | RuntimeException e) {
            // A broken database must never block an import; detection just becomes keyword-free.
        }
    }

    GenreDetector(JSONObject data) throws JSONException {
        load(data);
    }

    private void load(JSONObject data) throws JSONException {
        JSONArray games = data.getJSONArray("games");
        for (int i = 0; i < games.length(); i++) {
            JSONObject entry = games.getJSONObject(i);
            KnownGame game = new KnownGame();
            game.genre = GameGenre.fromName(entry.getString("genre"), GameGenre.STRATEGY);

            JSONArray titles = entry.getJSONArray("titles");
            for (int j = 0; j < titles.length(); j++) {
                String title = titles.getString(j);
                String key = ExeDetector.normalize(title);
                if (key.length() >= 7) game.titleKeys.add(key);
                else if (key.length() >= 3) game.shortTitleWords.add(" " + toWords(title) + " ");
            }
            knownGames.add(game);

            JSONArray exes = entry.optJSONArray("exes");
            if (exes != null) {
                for (int j = 0; j < exes.length(); j++) {
                    String exe = exes.getString(j).toLowerCase(Locale.ENGLISH);
                    HashSet<GameGenre> set = exeGenres.get(exe);
                    if (set == null) exeGenres.put(exe, set = new HashSet<>());
                    set.add(game.genre);
                }
            }
        }

        JSONObject keywordsObject = data.optJSONObject("keywords");
        if (keywordsObject != null) {
            Iterator<String> genres = keywordsObject.keys();
            while (genres.hasNext()) {
                String genreName = genres.next();
                GameGenre genre = GameGenre.fromName(genreName, null);
                if (genre == null) continue;
                JSONArray words = keywordsObject.getJSONArray(genreName);
                ArrayList<String> list = new ArrayList<>();
                for (int j = 0; j < words.length(); j++) list.add(words.getString(j).toLowerCase(Locale.ENGLISH));
                keywords.put(genre, list);
            }
        }
    }

    public boolean isKnownMainExe(String exeName) {
        return exeGenres.containsKey(exeName.toLowerCase(Locale.ENGLISH));
    }

    /**
     * @param names any text that may contain the game title: the game name, folder name, exe name, product name...
     * @param exeName the chosen exe file name (e.g. "speed.exe")
     */
    public Result detect(String exeName, String... names) {
        StringBuilder joined = new StringBuilder();
        for (String name : names) if (name != null) joined.append(' ').append(name);
        if (exeName != null) joined.append(' ').append(exeName.replaceAll("(?i)\\.exe$", ""));
        String text = joined.toString().toLowerCase(Locale.ENGLISH);
        String normalized = ExeDetector.normalize(text);
        String spacedWords = " " + toWords(text) + " ";

        // 1. Known title. The longest matching key wins, so "need for speed" beats "speed".
        KnownGame bestGame = null;
        String bestKey = "";
        for (KnownGame game : knownGames) {
            for (String key : game.titleKeys) {
                if (key.length() > bestKey.length() && normalized.contains(key)) {
                    bestGame = game;
                    bestKey = key;
                }
            }
            for (String words : game.shortTitleWords) {
                String key = words.replace(" ", "");
                if (key.length() > bestKey.length() && spacedWords.contains(words)) {
                    bestGame = game;
                    bestKey = key;
                }
            }
        }
        if (bestGame != null) return new Result(bestGame.genre, true, "known title");

        // 2. Exe name that only one game type uses.
        if (exeName != null) {
            HashSet<GameGenre> genres = exeGenres.get(exeName.toLowerCase(Locale.ENGLISH));
            if (genres != null && genres.size() == 1) return new Result(genres.iterator().next(), true, "known exe");
        }

        // 3. Keywords, counted per type.
        String[] words = text.split("[^a-z0-9]+");
        GameGenre bestGenre = null;
        int bestHits = 0;
        for (GameGenre genre : new GameGenre[]{GameGenre.STRATEGY, GameGenre.RACING, GameGenre.ACTION, GameGenre.PLATFORMER, GameGenre.GAMEPAD}) {
            ArrayList<String> list = keywords.get(genre);
            if (list == null) continue;
            int hits = 0;
            for (String keyword : list) {
                for (String word : words) {
                    if (word.isEmpty()) continue;
                    boolean match = keyword.length() >= 5 ? word.contains(keyword) : word.equals(keyword);
                    if (match) {
                        hits++;
                        break;
                    }
                }
            }
            if (hits > bestHits) {
                bestHits = hits;
                bestGenre = genre;
            }
        }
        if (bestGenre != null) return new Result(bestGenre, false, "keywords");

        return new Result(GameGenre.STRATEGY, false, "unknown");
    }

    /** "Half-Life 2: Episode" -> "half life 2 episode" */
    private static String toWords(String text) {
        return text.toLowerCase(Locale.ENGLISH).replaceAll("[^a-z0-9]+", " ").trim();
    }

    /** For tests: the number of known game entries loaded. */
    int size() {
        return knownGames.size();
    }
}
