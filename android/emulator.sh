#!/bin/bash
# ShelfPlay's own emulator (AVD "shelfplay34", port 5556 → serial emulator-5556), headless.
# emulator-5554 and the HMD phone belong to other sessions; don't use them.
# Usage: android/emulator.sh [create|start|stop]
set -euo pipefail
T=D:/android-toolchain
export JAVA_HOME="$T/jdk/jdk-17.0.21+9" ANDROID_HOME="$T/sdk" ANDROID_SDK_ROOT="$T/sdk"
export ANDROID_AVD_HOME="$T/avd" ANDROID_EMULATOR_HOME="$T/emulator-home"
case "${1:-start}" in
  create)
    echo no | "$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager.bat" create avd -n shelfplay34 \
      -k "system-images;android-34;google_apis;x86_64" -d pixel_6 --force ;;
  start)
    nohup "$ANDROID_HOME/emulator/emulator" -avd shelfplay34 -port 5556 -no-window -no-audio -no-snapshot -no-boot-anim \
      -camera-back emulated > "$T/shelfplay-emulator.log" 2>&1 &
    "$ANDROID_HOME/platform-tools/adb.exe" -s emulator-5556 wait-for-device
    until [ "$("$ANDROID_HOME/platform-tools/adb.exe" -s emulator-5556 shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; do sleep 3; done
    echo "emulator-5556 booted" ;;
  stop) "$ANDROID_HOME/platform-tools/adb.exe" -s emulator-5556 emu kill ;;
esac
