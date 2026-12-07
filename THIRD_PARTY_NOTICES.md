# Third-party notices

Pocket PC Gaming includes or uses the projects below. Each keeps its own license. Licenses are listed as
published by each project; check the upstream project for the exact terms of the version you ship.

## Windows runtime (bundled through Winlator)

| Component | Used for | License |
|---|---|---|
| Winlator (brunodev85) | Base app, X server, input controls, containers, Vortek and Gladio renderers | LGPL-2.1 |
| Wine | Runs Windows programs | LGPL-2.1-or-later |
| Box64 (ptitSeb and contributors) | x86_64 emulation on ARM64 | MIT |
| Mesa: Turnip, VirGL, Zink | Graphics drivers | MIT |
| virglrenderer | OpenGL through VirGL | MIT |
| DXVK | Direct3D 8/9/10/11 to Vulkan | zlib |
| D8VK / D7VK | Direct3D 8 / 7 to Vulkan (DXVK forks) | zlib |
| vkd3d | Direct3D 12 to Vulkan | LGPL-2.1-or-later |
| cnc-ddraw | DirectDraw for old 2D games | MIT |
| libadrenotools | Loading custom Adreno drivers | BSD-2-Clause |
| PulseAudio | Audio | LGPL-2.1-or-later |
| FluidSynth, libinstpatch | MIDI music | LGPL-2.1-or-later |
| GLib | Support library for audio components | LGPL-2.1-or-later |
| libsndfile | Audio files | LGPL-2.1-or-later |
| FLAC, Ogg, Vorbis, Opus | Audio codecs | BSD-3-Clause |
| Oboe | Android audio | Apache-2.0 |
| PCRE | Regular expressions (GLib dependency) | BSD-3-Clause |
| libltdl | Library loading | LGPL-2.1-or-later (with exception) |

## Java / Android libraries

| Library | Used for | License |
|---|---|---|
| AndroidX (AppCompat, Preference, Lifecycle) | App framework | Apache-2.0 |
| Material Components for Android | UI | Apache-2.0 |
| Apache Commons Compress | .zip / .7z / .tar extraction | Apache-2.0 |
| zstd-jni | .tzst archives | BSD-2-Clause |
| XZ for Java | .xz / 7z LZMA | 0BSD |
| JavaSteam + depot downloader (Longi94 and contributors) | Steam sign-in, library, downloads | MIT |
| Spongy Castle | Cryptography provider for JavaSteam | MIT-style Bouncy Castle license |
| Protocol Buffers (Java) | Steam network messages | BSD-3-Clause |
| Kotlin standard library | JavaSteam runtime | Apache-2.0 |

Libraries pulled in automatically by these (for example OkHttp, Okio and Kotlin coroutines) are
Apache-2.0 licensed.

## Optional, not included in this repository

| Component | Used for | License |
|---|---|---|
| gbe_fork / Goldberg Steam Emulator (`steam_api.dll`, `steam_api64.dll`) | Steam compatibility for installed Steam games | LGPL-3.0 |

If you distribute an APK that contains these DLLs, include `app/src/main/assets/pocket/goldberg/LICENSE.txt`
and a link to the gbe_fork source: <https://github.com/Detanup01/gbe_fork>.

## Distributing an APK

LGPL libraries must stay replaceable, and their source must be available. When you publish an APK, link to
this repository and to the upstream projects above, and keep `LICENSE` and this file with it.
