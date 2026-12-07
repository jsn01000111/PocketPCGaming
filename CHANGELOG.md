# Changelog

## Unreleased
- Neo Geo layout: COIN now presses 3 and 5, START presses 1 and Enter, matching NeoRAGEx (3 / 1) and MAME-style emulators (5 / 1). Unedited copies of the old layout update automatically.

## Unreleased — new layouts and per-game controls (Claude)
- Fighting, RPG / Adventure, Flight / Driving sim and Neo Geo / Arcade emulator on-screen layouts, chosen automatically by game type.
- Neo Geo layout: D-pad, A B C D in the Neo Geo arc, A+B and C+D combo buttons, Coin, Start, Esc. Detects NeoRAGEx, Kawaks, Nebula and FinalBurn.
- Edit controls & mapping: each game gets its own editable copy of its layout and gamepad mapping; Reset controls goes back.
- Game settings → Controller → Open layout editor now edits the game's own copy, not the shared layout.

## v1.3 — External Display Edition (ChatGPT, tested by jsn01000111)
- External Display Manager: scan displays, 15-second colour test, preferred monitor.
- Safer external presentation handling (no double presentations, clean dismiss on disconnect).

## v1.2 — Smart Compatibility & Performance (ChatGPT)
- Categorised dark Game settings menu.
- Performance presets, DXVK FPS limit, FPS HUD, device memory/thermal status.
- Controller settings: layout selection, physical button → keyboard mapping, export/import.
- Launch history and saved working configuration.

## v1.1 — Game Compatibility Edition (ChatGPT)
- Compatibility / black screen profiles (Classic DX9, WineD3D recovery, OpenGL/VirGL fallback, Vortek, DX12) with backup and restore.
- Runtime Manager and Engine Manager.
- Safer file deletion, graphics driver setting validation, bounded GPU check.
- Confirmed working: Counter-Strike 1.6 (local) and GTA San Andreas (Steam) with the OpenGL/VirGL fallback.

## v1.0 — First release (Claude, tested by jsn01000111)
- Game Library, import from folder / .zip / .7z / .exe, main .exe and game type detection.
- Racing, Action, Strategy and Platformer on-screen controls chosen by game type.
- External monitor mode with phone control panel; Bluetooth mouse, keyboard and controllers.
- Resolution & display settings per game.
- Steam: sign-in with Steam Guard, library with covers, download and install, Steam compatibility stand-in.
- Last game log kept after a game closes.
