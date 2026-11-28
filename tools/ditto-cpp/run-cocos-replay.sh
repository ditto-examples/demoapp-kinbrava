#!/bin/zsh
# Captures one offline Cocos rogue_mage_v1 replay on a physical Android device.
#
#   run-cocos-replay.sh <device-serial> <evidence-name> [none|repeat|recreate]
#
# The optional repeat mode sends a second launch intent during live play. Recreate mode uses the
# POC's existing delayed activity/EGL recreation switch. Neither mode changes the replay schedule.

set -euo pipefail

DEVICE="${1:?adb device serial}"
NAME="${2:?evidence name}"
MODE="${3:-none}"
PKG="com.ditto.runeraid.cocos"
ACTIVITY="com.ditto.runeraid.cocos/.MainActivity"
APK="android-cocos/app/build/outputs/apk/cppDitto/debug/app-cppDitto-debug.apk"

case "$MODE" in
  none|repeat|recreate) ;;
  *) echo "Mode must be none, repeat, or recreate" >&2; exit 2 ;;
esac
if [[ ! "$NAME" =~ '^[a-z0-9-]+$' ]]; then
  echo "Evidence name must contain only lowercase letters, digits, and hyphens" >&2
  exit 2
fi
cd "$(dirname "$0")/../.."
if [[ ! -f "$APK" ]]; then
  echo "Missing $APK; run ./gradlew :android-cocos:app:assembleCppDittoDebug first" >&2
  exit 1
fi

OUT="build/ditto-cpp-replay/$NAME"
mkdir -p "$OUT"

capture_logs() {
  adb -s "$DEVICE" logcat -d -v threadtime > "$OUT/logcat.txt" 2>&1 || true
}
capture_screen() {
  local remote="/sdcard/rr-cocos-$1.png"
  adb -s "$DEVICE" shell screencap -p "$remote"
  adb -s "$DEVICE" pull "$remote" "$OUT/$1.png" >/dev/null
  adb -s "$DEVICE" shell rm -f "$remote"
}
trap capture_logs EXIT

adb -s "$DEVICE" shell am force-stop "$PKG"
adb -s "$DEVICE" logcat -c

{
  echo "arm=C offline Cocos/Kotlin replay"
  echo "device=$DEVICE"
  echo "model=$(adb -s "$DEVICE" shell getprop ro.product.model | tr -d '\r')"
  echo "android=$(adb -s "$DEVICE" shell getprop ro.build.version.release | tr -d '\r')"
  echo "api=$(adb -s "$DEVICE" shell getprop ro.build.version.sdk | tr -d '\r')"
  echo "abi=$(adb -s "$DEVICE" shell getprop ro.product.cpu.abi | tr -d '\r')"
  echo "build=debug"
  echo "apkSha256=$(shasum -a 256 "$APK" | awk '{print $1}')"
  echo "replay=rogue_mage_v1"
  echo "mode=$MODE"
  echo "display=$(adb -s "$DEVICE" shell wm size | tr -d '\r' | tr '\n' ' ')"
  echo "density=$(adb -s "$DEVICE" shell wm density | tr -d '\r' | tr '\n' ' ')"
  echo "fontScale=$(adb -s "$DEVICE" shell settings get system font_scale | tr -d '\r')"
  echo "gameMode=unchanged; offline POC does not select effects from Game Mode"
  echo "network=none; no Ditto, streams, match document, records, or claims"
} > "$OUT/metadata.txt"

wait_for_log() {
  local pattern="$1"
  local timeout_s="$2"
  local elapsed=0
  while (( elapsed < timeout_s * 10 )); do
    if adb -s "$DEVICE" logcat -d -v brief | grep -qE "$pattern"; then
      return 0
    fi
    sleep 0.1
    (( elapsed += 1 ))
  done
  echo "Timed out waiting for log pattern: $pattern" >&2
  return 1
}

START_ARGS=(--es arenaReplay rogue_mage_v1)
if [[ "$MODE" == "recreate" ]]; then
  START_ARGS+=(--ez cocosEglRecreate true)
fi
adb -s "$DEVICE" shell am start -n "$ACTIVITY" "${START_ARGS[@]}" > "$OUT/start.txt"

# Synchronize to the LIVE phase log so dense captures land in a reproducible replay window.
wait_for_log "arena replay rogue_mage_v1: LIVE" 20
# 3.3s into LIVE: inside [3000, 4000) ms (2:57 clock, Bandage!, Rook 243/250 HP, Vex 264/300 HP, 3/10 power).
sleep 3.3
capture_screen dense
# +1.5s (~4.8s into LIVE): inside [4500, 6000) ms (2:56 clock, Firebolt hit, WEAK: ICE x3).
sleep 1.5
capture_screen dense-weak

if [[ "$MODE" == "repeat" ]]; then
  adb -s "$DEVICE" shell am start -n "$ACTIVITY" --es arenaReplay rogue_mage_v1 > "$OUT/repeat-start.txt"
fi

# Wait for the deterministic golden finish at 28,500 ms live time.
wait_for_log "arena replay rogue_mage_v1: FINISHED elapsed=28500" 35
sleep 0.3
capture_screen result
adb -s "$DEVICE" shell uiautomator dump /sdcard/rr-cocos-replay.xml >/dev/null 2>&1 || true
adb -s "$DEVICE" shell cat /sdcard/rr-cocos-replay.xml > "$OUT/result-ui.xml" 2>/dev/null || true
capture_logs

if grep -q "FATAL EXCEPTION\|Fatal signal\|invalid replay render snapshot" "$OUT/logcat.txt"; then
  echo "Replay logged a fatal error or invalid snapshot; inspect $OUT/logcat.txt" >&2
  exit 1
fi
if ! grep -q "arena replay rogue_mage_v1: FINISHED elapsed=28500 result=LOSE" "$OUT/logcat.txt"; then
  echo "Replay did not log the golden finish; inspect $OUT/logcat.txt" >&2
  exit 1
fi
if [[ "$MODE" == "repeat" ]] && [[ "$(grep -c "arena replay rogue_mage_v1: COUNTDOWN" "$OUT/logcat.txt")" != 1 ]]; then
  echo "Repeated launch restarted the replay; inspect $OUT/logcat.txt" >&2
  exit 1
fi

adb -s "$DEVICE" shell am force-stop "$PKG"
echo "PASS golden finish; captured $OUT. Verify dense/result presentation visually."
