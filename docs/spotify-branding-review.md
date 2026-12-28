# Spotify metadata and artwork review

The provider's official [design guidelines](https://developer.spotify.com/business/documentation/design) govern these changes. Full white logo obtained unmodified on 28 December 2026 from https://developer.spotify.com/images/guidelines/design/2024-spotify-full-logo.zip (Full_Logo_White_RGB.svg and Spotify_Full_Logo_RGB_White.png). Used exclusively to identify and link Spotify content, never to imply endorsement.

## Review before release
- Synthetic Web test: `node tests/spotify-branding.test.cjs`.
- Existing connected Spotify gate remains unchanged. Verify a non-connected user cannot access invited-only features.
- Native Xcode and Gradle compile, simulator/device visual review remain required. Inspect fresh Spotify results, independent Apple Music/MusicBrainz results, ambiguous merged legacy records, linked track rows and family sync round trip. Artwork must fit without any overlays and retain original aspect ratio; use 4-point/8-point rounding according to device size. Verify every logo takes the user to the actual album or track (not a search).
- Legacy entries without reliable Spotify metadata provenance are withheld from display rather than falsely attributed; retained records can be rescanned. Do not interpret this as a data migration or full Spotify policy compliance audit.
- Existing cross-catalogue matching and optional family sync require separate Spotify review under the relevant developer terms; these display changes do not establish eligibility or clear other declarations.

## iOS 1.0.1 draft
Suggested release notes: “Updated artwork presentation and improved source attribution for linked music metadata. Clarified the availability of Spotify features.”

Before archiving, set marketing version to 1.0.1 in the existing Xcode project or release configuration; choose a build number greater than the latest accepted upload in App Store Connect. Use the configured signing settings, test on device, and upload only after separate release approval. Do not submit or publish any binary solely on this source change.

For the website, use the existing configured deployment script, not a public-default Worker build. Confirm the live site and web app before attesting to the application form.
