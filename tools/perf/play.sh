#!/usr/bin/env bash
# play.sh <seconds>
#
# Scripted real play for a measurement window: every 2 s, `input swipe` (250 ms) from one of the four hand cards to the
# monster panel, cycling the cards left to right. Every card can be dropped on the monster (attacks hit it; heals and
# shields on the monster go to the caster), so each swipe is a cast when the card is affordable: power refills, pops,
# HP tweens and the card lift all run.
#
# Coordinates are pixels on the Galaxy Z Fold5's INNER screen (1812 x 2176, device_state 3, portrait, two columns:
# monster on the left, hand on the right), read from a screenshot of the Ditto Office fight. They are printed at the
# start: check them against `adb shell screencap -d 4630947175568309891 -p` if the layout changes. Override with
#   CARD_X="1039 1249 1458 1665" CARD_Y=1480 MONSTER_X=468 MONSTER_Y=1600 tools/perf/play.sh 30
# Run it next to measure.sh:  tools/perf/play.sh 32 & tools/perf/measure.sh play-std-1 30
# ANDROID_SERIAL defaults to the Galaxy Z Fold5.
set -euo pipefail

SECS="${1:?usage: play.sh <seconds>}"
export ANDROID_SERIAL="${ANDROID_SERIAL:-adb-RFCW90F7G4B-qt6keM._adb-tls-connect._tcp}"
read -r -a XS <<<"${CARD_X:-1039 1249 1458 1665}"
CY="${CARD_Y:-1480}"
MX="${MONSTER_X:-468}"
MY="${MONSTER_Y:-1600}"

echo "play.sh: ${SECS}s, cards at x=${XS[*]} y=$CY -> monster ($MX,$MY), 250 ms swipe every 2 s"
end=$(( $(date +%s) + SECS ))
i=0
while (( $(date +%s) < end )); do
  x=${XS[$(( i % ${#XS[@]} ))]}
  t0=$(python3 -c 'import time; print(time.time())')
  adb shell input swipe "$x" "$CY" "$MX" "$MY" 250
  i=$(( i + 1 ))
  # Keep a 2 s cadence whatever adb's round trip took.
  python3 -c "import time; d = 2.0 - (time.time() - $t0); time.sleep(max(0.0, d))"
done
echo "play.sh: $i swipes"
