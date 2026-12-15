#!/bin/sh
# Opens a simulated Echo Show 8 with Nook as the home screen, using this Mac's microphone.
#   scripts/simulator.sh        the plain one, like the Echo's LineageOS
#   scripts/simulator.sh play   one with Google Play, for installing real music apps
# Run it from Terminal: macOS gives the mic to whichever app started the simulator, and others get silence.
# Needs the "EchoShow8" or "EchoShow8Play" virtual device and a release build. Close the window to stop it.
set -eu
case "${1:-}" in
  "") AVD=EchoShow8 PORT=5580 ;;
  play) AVD=EchoShow8Play PORT=5586 ;;
  *) echo "Usage: $0 [play]" >&2; exit 2 ;;
esac
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
APK="$(cd "$(dirname "$0")/.." && pwd)/app/build/outputs/apk/release/app-release.apk"
adb() { "$SDK/platform-tools/adb" -s "emulator-$PORT" "$@"; }
"$SDK/emulator/emulator" -avd "$AVD" -port "$PORT" -no-snapshot -no-boot-anim -allow-host-audio &
EMULATOR=$!
until [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; do
  kill -0 "$EMULATOR" 2>/dev/null || { echo "The simulator did not start" >&2; exit 1; }
  sleep 2
done
adb install -r "$APK"
# Only the mic. Nook asks for the calendar itself.
adb shell pm grant app.nook android.permission.RECORD_AUDIO
adb shell cmd package set-home-activity app.nook/.MainActivity
adb shell cmd role add-role-holder android.app.role.ASSISTANT app.nook
adb shell appops set app.nook SYSTEM_ALERT_WINDOW allow
adb shell cmd notification allow_listener app.nook/app.nook.music.MusicListener
adb shell input keyevent HOME
adb emu avd hostmicon >/dev/null
echo "Nook is ready"
wait "$EMULATOR"
