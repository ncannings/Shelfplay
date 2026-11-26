# ShelfPlay for Android

Native Kotlin + Jetpack Compose port of the iPhone app (`ios/`). Package `stream.shelfplay.app`.

## Status

| | |
|---|---|
| Barcode scanning | CameraX + ML Kit (on-device), MusicBrainz + Apple Music UPC lookup, edition picker |
| Search | Apple Music catalogue (iTunes Search API, no key); a typed barcode is looked up |
| Playback | Opens the album in Spotify, Apple Music or YouTube Music (preferred service in Settings) |
| Shelf | JSON in the web/iOS library format; search and sort |
| Family shelf | Same worker endpoints as web and iOS |
| Cover recognition | Not yet: next up (ML Kit OCR + Gemini Nano where available, opt-in cloud fallback) |
| Spotify connect | Not yet (PKCE, hidden behind ADMIN_CODE like iOS) |

## Build

Command line only, using the shared toolchain on `D:/android-toolchain` (JDK 17, SDK 36, Gradle cache). Nothing is installed system-wide and nothing writes to C:.

```bash
android/build.sh            # debug APK
android/build.sh install    # debug build + install; set ANDROID_SERIAL first
android/build.sh bundle     # release AAB for Play (needs the upload key in secrets.properties)
```

Copy `secrets.example.properties` to `secrets.properties` (gitignored) for the worker host and signing. Every value may be blank. Keep the upload keystore in `D:/android-keys/`, never in the repo.

The shared HMD phone needs a claim on the device board before use, and Nigel has to unlock it. The emulator `emulator-5554` belongs to other sessions.
