#!/bin/zsh
# Runs one clean Task 3 C++<->Kotlin Arena match on physical hardware.
#
#   run-arena-role.sh <role> <cpp-profile> <kotlin-device> [kotlin-extra-adb-args...]
#
#   role          lower | higher   (the C++ peer-key role to exercise)
#   cpp-profile   the C++ persistence profile (its peer key decides the role)
#   kotlin-device the adb serial of the unchanged Kotlin phone
#
# The C++ phone (Pixel Tablet) TCP-lists on 4040; the Kotlin phone connects to it.
# The C++ app is started first so the match document exists before Kotlin looks at the lobby.

set -euo pipefail

ROLE="${1:?role: lower|higher}"
CPP_PROFILE="${2:?cpp profile}"
KOTLIN_DEVICE="${3:?kotlin device serial}"
shift 3
KOTLIN_ARGS=("$@")

TABLET="${DITTO_CPP_TABLET:-adb-4C251HFH80ECTU-FsGgxv._adb-tls-connect._tcp}"
TABLET_IP="${DITTO_CPP_TABLET_IP:-192.168.0.16}"
CPP_PKG="com.ditto.runeraid.cocos"
CPP_ACTIVITY="com.ditto.runeraid.cocos/.MainActivity"
KT_PKG="com.ditto.runeraid"
KT_ACTIVITY="com.ditto.runeraid/.android.MainActivity"

cd "$(dirname "$0")/../.."

echo "=== stop everything (role=$ROLE profile=$CPP_PROFILE kotlin=$KOTLIN_DEVICE) ==="
adb -s "$TABLET" shell am force-stop "$CPP_PKG" || true
adb -s "$KOTLIN_DEVICE" shell am force-stop "$KT_PKG" || true
adb -s RFCW90F7G4B shell am force-stop "$KT_PKG" || true
sleep 3

echo "=== clear logcats ==="
adb -s "$TABLET" logcat -c
adb -s "$KOTLIN_DEVICE" logcat -c

echo "=== start C++ (create a fresh match, TCP-listen) ==="
adb -s "$TABLET" shell am start -n "$CPP_ACTIVITY" \
  --es dittoCppArena create --es dittoCppProfile "$CPP_PROFILE" >/dev/null
sleep 8

# The C++ phone must be listening on 4040 before the Kotlin phone connects to it.
for i in 1 2 3 4 5 6 7 8 9 10; do
  if adb -s "$TABLET" shell "cat /proc/net/tcp /proc/net/tcp6 2>/dev/null | grep -qi 0FC8"; then
    echo "    tablet is listening on 4040"
    break
  fi
  echo "    waiting for the tablet's TCP listener ($i)"
  sleep 2
done

echo "=== start the unchanged Kotlin phone (autoPlay, arena join) ==="
adb -s "$KOTLIN_DEVICE" shell am start -n "$KT_ACTIVITY" \
  --es tcpConnect "$TABLET_IP:4040" --es arena join --ez autoPlay true \
  --es classId mage --ez splash false "${KOTLIN_ARGS[@]}" >/dev/null

echo "=== waiting for the match to finish (up to 150 s) ==="
for i in $(seq 1 75); do
  sleep 2
  if adb -s "$TABLET" logcat -d -s RuneRaidCocos:I '*:S' 2>&1 | grep -q "RECORDS PASS"; then
    echo "    C++ side reports RECORDS PASS after $((i * 2)) s"
    break
  fi
done

echo
echo "=== C++ (Pixel Tablet) ==="
adb -s "$TABLET" logcat -d -v threadtime -s RuneRaidCocos:I '*:S'
echo
echo "=== Kotlin ($KOTLIN_DEVICE) ==="
adb -s "$KOTLIN_DEVICE" logcat -d -v threadtime 2>&1 | grep -E "RuneRaid|hub\(arena\)" || true
