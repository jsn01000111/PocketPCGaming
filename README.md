# Pocket PC Gaming

**Your Windows PC games, in your pocket.** Keep your games on your Android phone, play them on the phone
with touch controls, or plug the phone into a monitor or TV over USB-C, connect a Bluetooth mouse,
keyboard or controller, and play them like on a small PC.

Pocket PC Gaming is a free, open-source fork of [Winlator](https://github.com/brunodev85/winlator) 11.2
(Wine + Box64). It adds a game library, Steam sign-in and downloads, controls that match each game,
external monitor play and tools for games that show a black screen.

> Unofficial project. Not affiliated with or endorsed by Winlator's author, Valve, Steam or Microsoft.
> Use it only with games you legally own.

## Main goal

1. **Put games on the phone**: import a game folder, `.zip`, `.7z` or `.exe`, or download your own Steam games.
2. **Play on the phone**: on-screen controls are picked automatically from the game type.
3. **Plug in and play on a big screen**: the game goes to the external monitor, the phone becomes a
   touchpad and control panel, and Bluetooth mouse, keyboard and controllers work like on a PC.

## Features

| Feature | Where in the code |
|---|---|
| Game Library home screen: cover grid, Play button, long-press game menu | `pocket/GameLibraryFragment.java` |
| Import from folder / .zip / .7z / .exe, copied to `C:\Games\` or played in place from a mapped drive | `pocket/GameImporter.java` |
| Finds the game's main .exe (skips setup, uninstallers, redistributables, crash reporters) | `pocket/ExeDetector.java` |
| Detects the game type offline and picks matching on-screen controls | `pocket/GenreDetector.java`, `assets/pocket/known_games.json` |
| 8 control layouts: Racing, Action/Shooter, Strategy/Mouse, Arcade/Platformer, Fighting, RPG/Adventure, Flight/Driving sim, Neo Geo / Arcade emulator, plus Winlator's Virtual Gamepad | `assets/pocket/profiles/*.icp` |
| Per-game controls: **Edit controls & mapping** gives a game its own copy of its layout to edit, plus gamepad mapping; **Reset controls** goes back | `pocket/GameLibrary.java` |
| Optional physical button → keyboard mapping per game, with export/import | `pocket/PocketGameSettings.java` |
| **External monitor play**: game on the USB-C/HDMI display, phone becomes touchpad + control bar (Esc, Keyboard, Menu, Exit) | `pocket/ExternalDisplayController.java` |
| External Display Manager: scan displays, 15-second colour test, preferred monitor | `pocket/ExternalDisplayManager.java` |
| Resolution & display per game: Auto (matches the screen's shape) or fixed sizes, Fit/Stretch, enlarge low-res games, sharp pixels | `pocket/DisplaySettings.java` |
| Compatibility / black screen profiles: Classic DX9, WineD3D recovery, OpenGL/VirGL fallback, Vortek, DX12, with backup and restore | `pocket/CompatibilityTools.java` |
| Runtime Manager (bundled Windows components), Engine Manager (device checks, Windows desktop for installers) | `pocket/CompatibilityTools.java` |
| Performance presets, DXVK FPS limit, FPS HUD, launch history, saved working configuration | `pocket/PocketGameSettings.java` |
| Last game log is kept after a game closes (`Documents/Winlator/last-game-log.txt`) | `widget/LogView.java` |
| If the app itself crashes, the error is saved to `Documents/Winlator/crash-log.txt` for bug reports | `pocket/CrashLogger.java` |
| **Steam**: sign in with Steam Guard, browse your Windows games with covers, download and install them | `pocket/steam/*` |
| Steam compatibility: optional Steam API stand-in so installed Steam games start without the Steam client (you add the DLLs yourself, see below) | `pocket/steam/SteamCompat.java` |
| Touch controls hide when a Bluetooth controller or keyboard connects; optional tilt steering | `pocket/TouchControlsAutoHider.java`, `pocket/TiltSteering.java` |

## Download

Get the latest APK from [Releases](https://github.com/jsn01000111/PocketPCGaming/releases). Android 8+, 64-bit (arm64).
It replaces Winlator on the phone (same package name), so back up your Winlator games first.

## Build

1. Android Studio (Ladybug or newer) → **Open** → this folder.
2. Let Gradle sync. Accept the prompts to install NDK `24.0.8215888` and CMake `3.22.1`.
3. Select `app` → **Run**, or *Build → Build APK(s)*. Only `arm64-v8a` is built.

To build and publish a signed release APK, see [`RELEASING.md`](RELEASING.md).

The first launch unpacks the Windows system (1–2 minutes).

### Important

* **The package ID stays `com.winlator`.** The bundled Linux system image and native renderers are built
  for `/data/data/com.winlator/`. Changing `applicationId` stops Wine from starting. The app therefore
  replaces Winlator on the phone.
* **Monitor output needs a phone with USB-C video (DisplayPort Alt Mode)** and a cable or adapter that carries video.
  On Samsung phones choose *Screen mirroring*, not DeX.

### Steam compatibility (optional)

Some Steam games refuse to start without the Steam client. The app can place a Steam API stand-in
([gbe_fork](https://github.com/Detanup01/gbe_fork), LGPL-3.0) next to the game. The DLLs are **not**
included in this repository. To enable it:

1. Download `emu-win-release.7z` from the gbe_fork releases.
2. Copy `release/regular/x86/steam_api.dll` and `release/regular/x64/steam_api64.dll` into
   `app/src/main/assets/pocket/goldberg/`.
3. Build. In the app: game menu → **Steam compatibility** → **Turn on**.

This is for running games you own without the Steam client on a phone. It does not unlock games you don't own.

## Adding games to the detection list

Edit `app/src/main/assets/pocket/known_games.json`, e.g. `{"genre": "RACING", "titles": ["my game"], "exes": ["mygame.exe"]}`.
Types: `RACING`, `ACTION`, `STRATEGY`, `PLATFORMER`, `FIGHTING`, `RPG`, `SIM`, `NEOGEO`, `GAMEPAD`, `NONE`.

## License

Pocket PC Gaming is licensed under the **GNU Lesser General Public License v2.1** (see `LICENSE`), the same
license as Winlator, which it is built on. Anyone may use, study, share and modify it. Modified versions
must stay under the same license, keep the credits and publish their source code, so the app can't be
turned into a closed-source product. Bundled components keep their own licenses: see `THIRD_PARTY_NOTICES.md`.

## Authors

* **jsn01000111**: creator. Idea, design, testing on real devices, compatibility and external display work.
* **Claude** (AI assistant by Anthropic): co-developer. Code, Steam integration, controls and documentation.
* **ChatGPT** (AI assistant by OpenAI): co-developer. v1.1–v1.3 updates: black screen / compatibility
  profiles, performance and game settings, External Display Manager.

### Built with AI help

This project is openly made with the help of AI assistants. The idea, testing on real phones, decisions
and final review are by jsn01000111; much of the code was written by Claude and ChatGPT and checked on
real devices. Please report bugs through Issues: AI-written code can still contain mistakes.

## Credits

* **Winlator** by **brunodev85**: the Windows-on-Android runtime this app is built on, including the
  X server, input controls, container system, Vortek and Gladio renderers. <https://github.com/brunodev85/winlator>
* **Wine**, **Box64** (ptitSeb and contributors), **Mesa** (Turnip, VirGL, Zink), **virglrenderer**,
  **DXVK**, **D8VK/D7VK**, **vkd3d**, **cnc-ddraw**, **libadrenotools**, **PulseAudio**, **FluidSynth**
  and the other libraries bundled with Winlator.
* **JavaSteam** (Longi94 and contributors) for Steam sign-in, library and downloads.
* **gbe_fork / Goldberg Steam Emulator** (Mr. Goldberg, Detanup01 and contributors) for Steam compatibility.
* Full list with licenses: [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).

Steam and the Steam logo are trademarks of Valve Corporation. Windows and DirectX are trademarks of
Microsoft Corporation. Game names are used only to pick control layouts and belong to their owners.
