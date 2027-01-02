# ShelfPlay for Android

Native Kotlin + Jetpack Compose port of the iPhone app (`ios/`). Package `stream.shelfplay.app`.

## Status

| | |
|---|---|
| Barcode scanning | CameraX + ML Kit (on-device), MusicBrainz (+ Apple Music UPC lookup in Apple Music mode), edition picker |
| Search | Apple Music catalogue (iTunes Search API, no key) in Apple Music mode, otherwise MusicBrainz; a typed barcode is looked up |
| Playback | Opens the album in Spotify, Apple Music or YouTube Music (one chosen service; picked at first launch, changed in Settings) |
| Shelf | JSON in the web/iOS library format; search and sort |
| Family shelf | Same worker endpoints as web and iOS |
| Cover recognition | ML Kit OCR on-device, iOS text scoring, Apple Music album + song search or MusicBrainz, "Not this album?" picks. Opt-in Gemini for hard covers with the user's own key (direct to Google), or the admin code via the worker's `/api/vision`. Camera shutter or photo picker |
| Spotify connect | Not yet (PKCE, hidden behind ADMIN_CODE like iOS) |

## Build

Command line only, using the shared toolchain on `D:/android-toolchain` (JDK 17, SDK 36, Gradle cache). Nothing is installed system-wide and nothing writes to C:.

```bash
android/build.sh            # debug APK
android/build.sh staging    # optimised, debug-signed, package .staging — use this for testing
android/build.sh install    # staging build + install; set ANDROID_SERIAL first
android/emulator.sh start   # ShelfPlay's own emulator on emulator-5556
android/build.sh bundle     # release AAB for Play (needs the upload key in secrets.properties)
```

Copy `secrets.example.properties` to `secrets.properties` (gitignored) for the worker host and signing. Every value may be blank. Keep the upload keystore in `D:/android-keys/`, never in the repo.

The shared HMD phone needs a claim on the device board before use, and Nigel has to unlock it. The emulator `emulator-5554` belongs to other sessions.

Not yet: Gemini Nano on-device (ML Kit Prompt API is alpha and limited to flagship phones), artwork matching against covers already on the shelf, Spotify connect.
