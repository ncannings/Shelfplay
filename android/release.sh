#!/bin/bash
# Builds a signed release bundle and uploads it to Google Play's internal testing track.
# Usage: android/release.sh [internal|alpha|beta]   (default: internal)
# Needs in android/secrets.properties (or the environment):
#   SHELFPLAY_UPLOAD_STORE...        the upload keystore and its passwords (see secrets.example.properties)
#   SHELFPLAY_VERSION_CODE           higher than every build already on Play
#   SHELFPLAY_PLAY_SERVICE_ACCOUNT   path to the Play service-account JSON key (outside the repo)
# Never releases to production; that stays a manual step in Play Console.
set -euo pipefail
cd "$(dirname "$0")"
track="${1:-internal}"
prop() { [ -f secrets.properties ] && sed -n "s/^$1=//p" secrets.properties | tail -1 | tr -d '\r' || true; }
SA="${SHELFPLAY_PLAY_SERVICE_ACCOUNT:-$(prop SHELFPLAY_PLAY_SERVICE_ACCOUNT)}"
: "${SA:?Set SHELFPLAY_PLAY_SERVICE_ACCOUNT in secrets.properties}"
[ -n "${SHELFPLAY_UPLOAD_STORE:-$(prop SHELFPLAY_UPLOAD_STORE)}" ] || { echo "No upload keystore configured (SHELFPLAY_UPLOAD_STORE)"; exit 2; }
bash build.sh bundle
node scripts/play-upload.mjs --package stream.shelfplay.app \
  --aab app/build/outputs/bundle/release/app-release.aab --service-account "$SA" --track "$track"
