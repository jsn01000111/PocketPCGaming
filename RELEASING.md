# Publishing a release

How to build a signed APK and publish it on GitHub Releases.

## 1. Create your signing key (once)

Your signing key proves updates come from you. **Keep it private and back it up**: if you lose it, you can
never publish an update that installs over your app again. Never commit it to GitHub.

In Android Studio: **Build → Generate Signed App Bundle / APK → APK → Next → Create new…**

* Key store path: somewhere **outside** the project, e.g. `Documents/keys/pocketpcgaming.jks`
* Choose a strong store password and key password, alias `pocketpcgaming`, validity 25+ years
* Certificate: your name or `jsn01000111`

Then cancel the wizard; the next step uses the key automatically.

## 2. Tell Gradle where the key is

Create `keystore.properties` in the project's main folder (next to `settings.gradle`). It's in
`.gitignore`, so it never goes to GitHub:

```properties
storeFile=C:/Users/YOU/Documents/keys/pocketpcgaming.jks
storePassword=your-store-password
keyAlias=pocketpcgaming
keyPassword=your-key-password
```

Use forward slashes `/` in the path, even on Windows.

## 3. Build the release APK

1. Update `versionCode` (+1 every release) and `versionName` in `app/build.gradle`, and add the release to `CHANGELOG.md`.
2. Android Studio: **Build → Build App Bundle(s) / APK(s) → Build APK(s)** with the **release** variant
   (*Build → Select Build Variant → app: release*), or run `gradlew assembleRelease`.
3. The APK is at `app/build/outputs/apk/release/app-release.apk`.
   Rename it, e.g. `PocketPCGaming-v1.3.0.apk`.
4. Install it on a phone and check that a few games still start before publishing.

> **Switching from a debug build:** a release APK is signed with your key, a debug build with Android Studio's
> debug key. Android won't install one over the other. To switch, back up your games
> (`Documents/Winlator`, and Steam games inside the app), uninstall the old build, then install the release.
> After that, every release signed with your key installs as an update.

## 4. Publish on GitHub

1. Repo page → **Releases → Draft a new release**.
2. **Choose a tag** → type `v1.3.0` → *Create new tag on publish*, target `main`.
3. Title: `Pocket PC Gaming v1.3.0`. Paste the notes from `docs/release-notes/v1.3.0.md`.
4. Attach the APK, tick **Set as the latest release**, **Publish release**.

## Licenses

The APK contains LGPL components (Winlator, Wine and others). The release page links to this repository,
which is how the source is made available. Keep `LICENSE` and `THIRD_PARTY_NOTICES.md` in the repo.
Don't put the Steam stand-in DLLs into public APKs unless you also follow `THIRD_PARTY_NOTICES.md`.
