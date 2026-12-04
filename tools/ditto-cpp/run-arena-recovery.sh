#!/bin/zsh
# Runs one physical Task 4 C++ <-> unchanged Kotlin Arena recovery scenario.
#
#   run-arena-recovery.sh clean <fresh-match-id> [kotlin-device]
#   run-arena-recovery.sh ungraceful <fresh-match-id> [kotlin-device]
#
# clean:      C++ profile lo1 (lower key) closes and reconnects its rr_live.
# ungraceful: C++ profile default (higher key) abandons accepted rr_live; Kotlin detects and reconnects.

set -euo pipefail

SCENARIO="${1:?scenario: clean|ungraceful}"
MATCH_ID="${2:?fresh match id}"
KOTLIN_DEVICE="${3:-RFCW90F7G4B}"
TABLET="${DITTO_CPP_TABLET:-adb-4C251HFH80ECTU-FsGgxv._adb-tls-connect._tcp}"
TABLET_IP="${DITTO_CPP_TABLET_IP:-192.168.0.16}"
CPP_PKG="com.ditto.runeraid.cocos"
CPP_ACTIVITY="com.ditto.runeraid.cocos/.MainActivity"
KT_PKG="com.ditto.runeraid"
KT_ACTIVITY="com.ditto.runeraid/.android.MainActivity"
EVENT='C++ Arena Smoke 🧪'

if [[ ! "$MATCH_ID" =~ '^[A-Z0-9]{4,16}$' ]]; then
  echo "Match id must be 4-16 uppercase alphanumeric characters" >&2
  exit 2
fi

case "$SCENARIO" in
  clean)
    CPP_PROFILE="lo1"
    FAULT="2:close"
    EXPECTED_ROLE="LOWER/connect"
    ;;
  ungraceful)
    CPP_PROFILE="default"
    FAULT="2:abandon"
    EXPECTED_ROLE="HIGHER/accept"
    ;;
  *)
    echo "Unknown scenario: $SCENARIO" >&2
    exit 2
    ;;
esac

cd "$(dirname "$0")/../.."
OUT="build/ditto-cpp-recovery/$MATCH_ID"
mkdir -p "$OUT"

capture() {
  adb -s "$TABLET" logcat -d -v threadtime > "$OUT/cpp-logcat.txt" 2>&1 || true
  adb -s "$KOTLIN_DEVICE" logcat -d -v threadtime > "$OUT/kotlin-logcat.txt" 2>&1 || true
}
trap capture EXIT

{
  echo "scenario=$SCENARIO"
  echo "match=$MATCH_ID"
  echo "cppProfile=$CPP_PROFILE"
  echo "fault=$FAULT"
  echo "expectedRole=$EXPECTED_ROLE"
  echo "event=$EVENT"
  echo "tablet=$TABLET"
  echo "kotlin=$KOTLIN_DEVICE"
  echo "tabletIp=$TABLET_IP"
  shasum -a 256 android-cocos/app/build/outputs/apk/cppDitto/debug/app-cppDitto-debug.apk
  # Hash the Compose reference installed on the comparison device.
  adb -s "$KOTLIN_DEVICE" shell "pm path '$KT_PKG' | sed 's/^package://' | xargs sha256sum"
  adb -s "$TABLET" shell getprop ro.build.version.release
  adb -s "$TABLET" shell getprop ro.build.version.sdk
  adb -s "$KOTLIN_DEVICE" shell getprop ro.build.version.release
  adb -s "$KOTLIN_DEVICE" shell getprop ro.build.version.sdk
} > "$OUT/run-metadata.txt"

adb -s "$TABLET" shell am force-stop "$CPP_PKG"
adb -s "$KOTLIN_DEVICE" shell am force-stop "$KT_PKG"
sleep 3
adb -s "$TABLET" logcat -c
adb -s "$KOTLIN_DEVICE" logcat -c

echo "Starting C++ $SCENARIO recovery match=$MATCH_ID profile=$CPP_PROFILE fault=$FAULT"
adb -s "$TABLET" shell am start -n "$CPP_ACTIVITY" \
  --es dittoCppArena "create:$MATCH_ID" --es dittoCppProfile "$CPP_PROFILE" \
  --es dittoCppRecovery "$FAULT" > "$OUT/cpp-start.txt"
sleep 8

LISTENING=false
for i in $(seq 1 10); do
  if adb -s "$TABLET" shell "cat /proc/net/tcp /proc/net/tcp6 2>/dev/null | grep -qi 0FC8"; then
    LISTENING=true
    break
  fi
  sleep 2
done
if [[ "$LISTENING" != true ]]; then
  echo "C++ tablet is not listening on TCP 4040" >&2
  exit 1
fi

echo "Starting unchanged Kotlin peer on $KOTLIN_DEVICE"
# `arena join` picks the first joinable id, which can be a stale lobby. An unknown mode opens the
# existing Arena screen without auto-starting; select this run's exact row through the normal UI.
adb -s "$KOTLIN_DEVICE" shell am start -n "$KT_ACTIVITY" \
  --es tcpConnect "$TABLET_IP:4040" --es arena manual --ez autoPlay true \
  --es classId mage --es event "$EVENT" --ez splash false > "$OUT/kotlin-start.txt"

TAPPED=false
for i in $(seq 1 30); do
  adb -s "$KOTLIN_DEVICE" shell uiautomator dump /sdcard/rr-cpp-recovery.xml >/dev/null
  adb -s "$KOTLIN_DEVICE" shell cat /sdcard/rr-cpp-recovery.xml > "$OUT/kotlin-lobby-ui.xml"
  POINT="$(python3 - "$OUT/kotlin-lobby-ui.xml" "$MATCH_ID" <<'PY'
import re
import sys
import xml.etree.ElementTree as ET

root = ET.parse(sys.argv[1]).getroot()
parents = {child: parent for parent in root.iter() for child in parent}
target = f" match {sys.argv[2]}"
for node in root.iter("node"):
    if not (node.get("text") or "").endswith(target):
        continue
    current = node
    while current is not None:
        if current.get("clickable") == "true":
            match = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", current.get("bounds") or "")
            if match:
                left, top, right, bottom = map(int, match.groups())
                print((left + right) // 2, (top + bottom) // 2)
                sys.exit(0)
        current = parents.get(current)
    raise SystemExit(f"Match {sys.argv[2]} has no tappable row")
PY
)"
  if [[ -n "$POINT" ]]; then
    adb -s "$KOTLIN_DEVICE" shell input tap $POINT
    TAPPED=true
    echo "Joined exact Kotlin lobby match=$MATCH_ID"
    break
  fi
  sleep 2
done
if [[ "$TAPPED" != true ]]; then
  echo "Kotlin lobby did not show match=$MATCH_ID" >&2
  exit 1
fi

PASSED=false
for i in $(seq 1 90); do
  sleep 2
  CPP_LOG="$(adb -s "$TABLET" logcat -d -s RuneRaidCocos:I '*:S' 2>&1)"
  if print -r -- "$CPP_LOG" | grep -q "DITTO_CPP_ARENA FAIL"; then
    echo "C++ reported FAIL" >&2
    break
  fi
  if print -r -- "$CPP_LOG" | grep -q "RECOVERY PASS match=$MATCH_ID" && \
      print -r -- "$CPP_LOG" | grep -q "RECORDS PASS match=$MATCH_ID"; then
    PASSED=true
    echo "C++ recovery and records passed after $((i * 2)) s"
    break
  fi
done

capture
if [[ "$PASSED" != true ]]; then
  echo "Recovery markers did not pass; logs are in $OUT" >&2
  exit 1
fi

grep -q "role=$EXPECTED_ROLE" "$OUT/cpp-logcat.txt"
grep -q "arena $MATCH_ID ends:" "$OUT/kotlin-logcat.txt"
grep -q "arena $MATCH_ID finished:" "$OUT/kotlin-logcat.txt"
grep -q "stats: wrote arenaResults $MATCH_ID/" "$OUT/kotlin-logcat.txt"
# Startup may hash a previously saved code. The match-scoped C++ claims query is the no-claims assertion.

print -r -- "PASS $SCENARIO match=$MATCH_ID role=$EXPECTED_ROLE"
grep "DITTO_CPP_ARENA RECOVERY PASS\|DITTO_CPP_ARENA RECORDS PASS" "$OUT/cpp-logcat.txt"
grep "arena $MATCH_ID ends:\|arena $MATCH_ID finished:\|stats: wrote arenaResults $MATCH_ID/" "$OUT/kotlin-logcat.txt"
echo "Evidence: $OUT"
