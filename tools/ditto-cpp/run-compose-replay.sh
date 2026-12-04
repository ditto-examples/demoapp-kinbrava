#!/bin/zsh
# Captures one offline Compose (arm A) rogue_mage_v1 replay on a physical Android device
# at the exact same state offsets as run-cocos-replay.sh for visual parity review.
#
#   run-compose-replay.sh <device-serial> <evidence-name>

set -euo pipefail

DEVICE="${1:?adb device serial}"
NAME="${2:?evidence name}"
PKG="com.ditto.runeraid"
ACTIVITY="com.ditto.runeraid/.android.MainActivity"

if [[ ! "$NAME" =~ '^[a-z0-9-]+$' ]]; then
  echo "Evidence name must contain only lowercase letters, digits, and hyphens" >&2
  exit 2
fi
cd "$(dirname "$0")/../.."

OUT="build/ditto-cpp-replay/$NAME"
mkdir -p "$OUT"

capture_logs() {
  adb -s "$DEVICE" logcat -d -v threadtime > "$OUT/logcat.txt" 2>&1 || true
}
capture_screen() {
  local remote="/sdcard/rr-compose-$1.png"
  adb -s "$DEVICE" shell screencap -p "$remote"
  adb -s "$DEVICE" pull "$remote" "$OUT/$1.png" >/dev/null
  adb -s "$DEVICE" shell rm -f "$remote"
}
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
trap capture_logs EXIT

adb -s "$DEVICE" shell am force-stop "$PKG"
adb -s "$DEVICE" logcat -c

{
  echo "arm=A Compose/Kotlin replay"
  echo "device=$DEVICE"
  echo "model=$(adb -s "$DEVICE" shell getprop ro.product.model | tr -d '\r')"
  echo "android=$(adb -s "$DEVICE" shell getprop ro.build.version.release | tr -d '\r')"
  echo "api=$(adb -s "$DEVICE" shell getprop ro.build.version.sdk | tr -d '\r')"
  echo "abi=$(adb -s "$DEVICE" shell getprop ro.product.cpu.abi | tr -d '\r')"
  echo "build=debug"
  echo "replay=rogue_mage_v1"
  echo "display=$(adb -s "$DEVICE" shell wm size | tr -d '\r' | tr '\n' ' ')"
  echo "density=$(adb -s "$DEVICE" shell wm density | tr -d '\r' | tr '\n' ' ')"
  echo "fontScale=$(adb -s "$DEVICE" shell settings get system font_scale | tr -d '\r')"
  echo "network=none; no Ditto, streams, match document, records, or claims"
} > "$OUT/metadata.txt"

adb -s "$DEVICE" shell am start -n "$ACTIVITY" --es arenaReplay rogue_mage_v1 --ez splash false > "$OUT/start.txt"

wait_for_log "arena replay rogue_mage_v1: live" 20
sleep 3.3
capture_screen dense
sleep 1.5
capture_screen dense-weak

wait_for_log "arena replay rogue_mage_v1: finished lose at 28500 ms" 35
sleep 0.3
capture_screen result
capture_logs

if grep -q "FATAL EXCEPTION\|Fatal signal" "$OUT/logcat.txt"; then
  echo "Replay logged a fatal error; inspect $OUT/logcat.txt" >&2
  exit 1
fi

adb -s "$DEVICE" shell am force-stop "$PKG"
echo "PASS compose golden finish; captured $OUT."
