package com.winlator.pocket;

import com.winlator.R;

/**
 * Game types used to pick an on-screen controls layout automatically.
 * Each type maps to a controls profile id. Ids 101-108 are installed by {@link PresetControls}
 * from assets/pocket/profiles; id 3 is Winlator's built-in "Virtual Gamepad" profile.
 */
public enum GameGenre {
    RACING(R.string.ppc_genre_racing, 101),
    ACTION(R.string.ppc_genre_action, 102),
    STRATEGY(R.string.ppc_genre_strategy, 103),
    PLATFORMER(R.string.ppc_genre_platformer, 104),
    FIGHTING(R.string.ppc_genre_fighting, 105),
    RPG(R.string.ppc_genre_rpg, 106),
    SIM(R.string.ppc_genre_sim, 107),
    NEOGEO(R.string.ppc_genre_neogeo, 108),
    GAMEPAD(R.string.ppc_genre_gamepad, 3),
    NONE(R.string.ppc_genre_none, 0);

    public final int labelResId;
    public final int profileId;

    GameGenre(int labelResId, int profileId) {
        this.labelResId = labelResId;
        this.profileId = profileId;
    }

    public static GameGenre fromName(String name, GameGenre fallback) {
        if (name == null || name.isEmpty()) return fallback;
        for (GameGenre genre : values()) if (genre.name().equalsIgnoreCase(name)) return genre;
        return fallback;
    }
}
