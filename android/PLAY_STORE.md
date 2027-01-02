# Google Play submission — ShelfPlay

Everything needed for the Play Console listing. Copy is checked against Google's character limits by `wc`.

## Store listing

| Field | Value |
|---|---|
| App name (30) | ShelfPlay |
| Package | `stream.shelfplay.app` |
| Category | Music & Audio |
| Price | Free, no ads, no in-app purchases |
| Website | https://shelfplay.stream/ |
| Privacy policy | https://shelfplay.stream/privacy |

### Short description (80)

Scan your vinyl and CDs, build your shelf, and find albums in your music app.

### Full description (4000)

Your record shelf, ready to play.

ShelfPlay connects the records on your shelf to the music in your streaming app. Point your phone at a vinyl record or CD — the barcode or the cover — and ShelfPlay identifies the album and finds it in the music service you choose: Apple Music, Spotify or YouTube Music.

SCAN THE BARCODE OR THE COVER
• Barcodes are read on your phone and looked up in music catalogues.
• No barcode? Take a picture of the sleeve, or choose a photo, and ShelfPlay reads the title and artist.
• Nothing to scan? Search by album or artist.

PRIVATE BY DEFAULT
• Covers are read on your phone. Photos aren't sent to us.
• For sleeves your phone can't read, you can choose to use Google's Gemini with your own API key. It's off unless you turn it on.

OPEN IT WHERE YOU LISTEN
• Choose one service: Spotify, Apple Music or YouTube Music. You can switch in Settings.
• Apple Music opens the album itself when there's a match. Spotify and YouTube Music open a search for it.
• Playback happens in that app, with whatever plan you have there.

YOUR SHELF
• Every record you scan is saved to your shelf, searchable and sortable.
• Share a family shelf with your household using a simple code. It works with ShelfPlay on iPhone and on the web, and each of you can use a different music service.

FREE, NO ACCOUNT
No sign-up and no ads.

ShelfPlay is an independent app. It isn't affiliated with or endorsed by Spotify, Apple or Google.

## Release notes (500)

The first release of ShelfPlay for Android.

## App content answers

- **App access:** all functionality is available without special access. No login.
- **Ads:** none.
- **Target audience:** 13 and over (the privacy policy says it isn't directed at children under 13).
- **Content rating:** utility/reference app; no violence, sexual content, gambling or user-to-user chat. Family shelf shares an album list by code.
- **Government, financial, health, news app:** no.

## Data safety (draft; the account owner confirms before submitting)

Encrypted in transit: yes. Users can request deletion: yes (family shelf, via support).

| Data type | Why | Required? | Purpose |
|---|---|---|---|
| Other user-generated content | Family shelf album list, stored under the family code | Optional | App functionality |
| Photos | Sent to Google only if the user turns on Gemini and adds a key | Optional | App functionality |
| In-app search history | Searches, barcodes and cover text go to MusicBrainz and Cover Art Archive, and to Apple if the user chose Apple Music; we don't store them | Required | App functionality |
| Device or other IDs | ML Kit per-installation identifier | Required | Analytics |
| Diagnostics | ML Kit performance and error data | Required | Analytics |
| App interactions | ML Kit feature events | Required | Analytics |

ML Kit source: https://developers.google.com/ml-kit/android-data-disclosure

## Release steps

1. Set `SHELFPLAY_VERSION_CODE` in `android/secrets.properties` higher than any build on Play.
2. `android/release.sh` builds the signed bundle and puts it on the internal testing track.
3. Production is released by a person in Play Console.
