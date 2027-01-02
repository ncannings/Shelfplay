#!/bin/bash
# Builds ShelfPlay for Android with the shared command-line toolchain on D: (no Android Studio).
# Usage: android/build.sh [debug|staging|release|bundle|install]   (default: debug)
#   staging  optimised build signed with the debug key, package stream.shelfplay.app.staging (for testing)
#   install  builds staging and installs on $ANDROID_SERIAL (required; the shared phone or an emulator)
# Nothing writes to C:; Gradle's cache lives in D:/android-toolchain/gradle-home.
set -euo pipefail
TOOLS=D:/android-toolchain
export JAVA_HOME="$TOOLS/jdk/jdk-17.0.21+9"
export ANDROID_HOME="$TOOLS/sdk" ANDROID_SDK_ROOT="$TOOLS/sdk"
export GRADLE_USER_HOME="$TOOLS/gradle-home"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"
cd "$(dirname "$0")"
printf 'sdk.dir=%s\n' "${ANDROID_HOME/:/\\:}" > local.properties

case "${1:-debug}" in
  debug)   ./gradlew --no-daemon :app:assembleDebug; ls -la app/build/outputs/apk/debug/*.apk ;;
  staging) ./gradlew --no-daemon :app:assembleStaging; ls -la app/build/outputs/apk/staging/*.apk ;;
  release) ./gradlew --no-daemon :app:assembleRelease; ls -la app/build/outputs/apk/release/*.apk ;;
  bundle)  ./gradlew --no-daemon :app:bundleRelease; ls -la app/build/outputs/bundle/release/*.aab ;;
  install)
    : "${ANDROID_SERIAL:?Set ANDROID_SERIAL (adb devices) — the shared phone and an emulator are often both attached}"
    ./gradlew --no-daemon :app:installStaging
    adb shell am start -n stream.shelfplay.app.staging/stream.shelfplay.app.MainActivity ;;
  *) echo "usage: $0 [debug|staging|release|bundle|install]"; exit 2 ;;
esac
