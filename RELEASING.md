# Releasing PocketHF

## One time: make a signing key

Android only installs updates signed with the same key as the version already on the phone, so
make one key and keep it safe forever. **Back it up**: if it's lost, people will have to uninstall
PocketHF (and lose their settings) to install a new version.

```
mkdir -p ~/keys
keytool -genkeypair -v -keystore ~/keys/pockethf-release.jks -alias pockethf \
        -keyalg RSA -keysize 4096 -validity 36500
```

Then create `keystore.properties` in the project folder (it's in .gitignore; never commit it):

```
storeFile=/home/YOU/keys/pockethf-release.jks
storePassword=the store password
keyAlias=pockethf
keyPassword=the key password
```

## Each release

Replace `1.0.0` below with the new version.

1. Bump `versionCode` (always up by 1) and `versionName` in `app/build.gradle`.
2. Add the changes to `CHANGELOG.md`.
3. Run the tests (see README).
4. Build and check the signed APK:
   ```
   ./gradlew assembleRelease
   ~/Android/Sdk/build-tools/*/apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk
   cp app/build/outputs/apk/release/app-release.apk PocketHF-1.0.0.apk
   ```
5. Commit, tag and publish:
   ```
   git add -A && git commit -m "PocketHF 1.0.0"
   git tag v1.0.0 && git push && git push --tags
   gh release create v1.0.0 PocketHF-1.0.0.apk --title "PocketHF 1.0.0" --notes "See CHANGELOG.md"
   ```
   (Or on github.com: Releases, Draft a new release, pick the tag, attach the APK, and paste this
   version's section of the changelog as the notes. The app shows those notes on its Update page.)

## How phones get it

- PocketHF checks GitHub once a day and offers **Download & install** on its Update page. It
  downloads the APK itself and hands it to Android's installer (from APRS2TAK 1.5.3), so the
  browser isn't involved. "Download in the browser instead" is the fallback if a download fails.
- Attach **one** APK per release, named `PocketHF-<version>.apk`. The app takes the first `.apk`
  asset it finds.
- Tag `v<versionName>`, and bump versionCode **and** versionName. The app compares versionName,
  and refuses a download that isn't newer than what's installed.
- Sign every release with the same key, or Android refuses the update.
- A debug build (`./gradlew assembleDebug`) is signed with a different key. A phone running a debug
  build has to uninstall once before it can take a release build.

