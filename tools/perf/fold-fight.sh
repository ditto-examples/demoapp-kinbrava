#!/usr/bin/env bash
# fold-fight.sh [stop | am-start extras…]
#
# Restarts the Mac test host for a Ditto Office fight (table PRFA, normal, one expert cleric bot, starts at 2 seats),
# asks the phone to join it, and waits (<= 120 s) for "room 1 started" in build/perf/host.log.
#   tools/perf/fold-fight.sh                      # restart host, phone joins PRFA, wait for the room
#   tools/perf/fold-fight.sh --es effects reduced # extra intent extras go to the phone's am start (one launch only)
#   tools/perf/fold-fight.sh stop                 # stop the test host
#
# Only the test host binary under build/DerivedData is ever killed, never a simulator host. Build it first with
#   xcodebuild -project apple/RuneRaid.xcodeproj -scheme RuneRaidHost -destination 'platform=macOS' \
#     -derivedDataPath build/DerivedData -skipPackagePluginValidation ARCHS=arm64 CODE_SIGN_IDENTITY=- build
# ANDROID_SERIAL defaults to the Galaxy Z Fold5.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
HOST_BIN="$ROOT/build/DerivedData/Build/Products/Debug/RuneRaidHost.app/Contents/MacOS/RuneRaidHost"
LOG="$ROOT/build/perf/host.log"
CODE=PRFA
export ANDROID_SERIAL="${ANDROID_SERIAL:-adb-RFCW90F7G4B-qt6keM._adb-tls-connect._tcp}"
mkdir -p "$ROOT/build/perf"

stop_host() {
  local pids
  pids=$(pgrep -f "^$HOST_BIN" || true)
  if [[ -n "$pids" ]]; then
    echo "stopping test host: $pids"
    kill $pids 2>/dev/null || true
    for _ in $(seq 1 20); do pgrep -f "^$HOST_BIN" >/dev/null || break; sleep 0.25; done
    pids=$(pgrep -f "^$HOST_BIN" || true)
    [[ -n "$pids" ]] && kill -9 $pids 2>/dev/null || true
  fi
}

if [[ "${1:-}" == "stop" ]]; then stop_host; exit 0; fi
[[ -x "$HOST_BIN" ]] || { echo "no test host at $HOST_BIN (build it, see the header)" >&2; exit 1; }

stop_host
rm -f "$LOG"   # a stale "room 1 started" from the last run must not count
echo "starting test host $CODE (Ditto Office, normal, cleric:expert bot, autostart at 2 seats) -> $LOG"
# `script -F` gives the host a pseudo-terminal, so its prints reach the log line by line (a plain redirect buffers
# them for minutes, which delays "room 1 started" and hides events from measurement windows).
RR_HOST_CODE=$CODE RR_DITTO_OFFICE=1 RR_DIFFICULTY=normal RR_HOST_BOTS=cleric:expert RR_AUTOSTART=2 \
  nohup script -q -F "$LOG" "$HOST_BIN" </dev/null >/dev/null 2>&1 &
disown || true

# The phone rejoins a known code by itself; the am start covers a phone that is at another table or idle.
sleep 3
adb shell am start -n com.ditto.runeraid.player/com.ditto.runeraid.cocos.MainActivity --es joinCode "$CODE" "$@" >/dev/null

for i in $(seq 1 120); do
  if grep -q "room 1 started" "$LOG" 2>/dev/null; then
    echo "room 1 started after ${i} s: $(grep -m1 'room 1 started' "$LOG")"
    exit 0
  fi
  sleep 1
done
echo "timed out after 120 s waiting for 'room 1 started' in $LOG" >&2
tail -20 "$LOG" >&2
exit 1
