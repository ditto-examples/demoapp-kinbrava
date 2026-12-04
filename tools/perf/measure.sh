#!/usr/bin/env bash
# measure.sh <label> <seconds> [trace]
#
# One measurement window of the running Rune Raid app (com.ditto.runeraid.player) on a phone:
#   - before: install state, `cmd package compile -m speed-profile -f` when the app isn't compiled that way yet,
#     `cmd game mode`, thermal status and the active refresh rate (all printed and kept in the summary);
#   - reset gfxinfo, then sleep for <seconds>, or with `trace` record a Perfetto trace (tools/perf/jank.pftxt with
#     duration_ms = <seconds>) into build/perf/<label>.pftrace and run tools/perf/frames.sql over it;
#   - save build/perf/gfx-<label>.txt and print: total frames, janky % and janky per minute, 50/90/99th percentiles,
#     Slow UI thread, frame deadline missed. One CSV row per window goes to build/perf/windows.csv.
# record_android_trace and trace_processor are downloaded into build/perf/tools/ when missing.
# ANDROID_SERIAL defaults to the Galaxy Z Fold5. Measure a release APK (README.md), not the debug build.
set -euo pipefail

LABEL="${1:?usage: measure.sh <label> <seconds> [trace]}"
SECS="${2:?usage: measure.sh <label> <seconds> [trace]}"
MODE="${3:-}"
PKG=com.ditto.runeraid.player
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
OUT="$ROOT/build/perf"
TOOLS="$OUT/tools"
export ANDROID_SERIAL="${ANDROID_SERIAL:-adb-RFCW90F7G4B-qt6keM._adb-tls-connect._tcp}"
mkdir -p "$OUT" "$TOOLS"

# The Perfetto helpers, pinned to one upstream commit (google/perfetto main on 2026-11-22; both scripts fetch the v59.1
# binaries) and checked by SHA-256, so a later upstream change can't alter a measurement. To move the pin, change
# PERFETTO_REF and both sums together, and delete build/perf/tools/.
PERFETTO_REF=06996a03bcf7b3df866eef1fafc74a37d5103152
perfetto_sha256() {
  case "$1" in
    record_android_trace) echo 7524159eb1714c65ecb4299d82383be165d413b277eeca1af5bbc48cf4de7ca3 ;;
    trace_processor) echo f4acbe5388d8e5d9f3aac9c509026902a1cf6e50ad0b888bdba9acc12b83d886 ;;
    *) echo "unknown Perfetto helper $1" >&2; return 1 ;;
  esac
}

tool() {  # download a pinned Perfetto helper once
  local t="$TOOLS/$1" want got
  want=$(perfetto_sha256 "$1")
  if [[ ! -x "$t" ]] || [[ "$(shasum -a 256 "$t" | cut -d' ' -f1)" != "$want" ]]; then
    curl -fsSL -o "$t.part" "https://raw.githubusercontent.com/google/perfetto/$PERFETTO_REF/tools/$1"
    got=$(shasum -a 256 "$t.part" | cut -d' ' -f1)
    if [[ "$got" != "$want" ]]; then
      rm -f "$t.part"; echo "$1: SHA-256 $got, expected $want (PERFETTO_REF $PERFETTO_REF)" >&2; return 1
    fi
    mv "$t.part" "$t"; chmod +x "$t"
  fi
  echo "$t"
}

# ------------------------------------------------------------------ before the window
pkginfo=$(adb shell dumpsys package $PKG)
version=$(grep -m1 -o 'versionName=[^ ]*' <<<"$pkginfo" | cut -d= -f2 || true); version=${version:-?}
updated=$(grep -m1 -o 'lastUpdateTime=.*' <<<"$pkginfo" | cut -d= -f2 || true); updated=${updated:-?}
if grep -q 'flags=\[.*DEBUGGABLE' <<<"$pkginfo"; then build=debug; else build=release; fi
compiled=$(adb shell dumpsys package dexopt | grep -A3 "\[$PKG\]" | grep -m1 -o 'status=[a-z-]*' | cut -d= -f2 || true)
if [[ "$compiled" != "speed-profile" && "$compiled" != "speed" ]]; then
  echo "compile state '$compiled' -> cmd package compile -m speed-profile -f $PKG"
  adb shell cmd package compile -m speed-profile -f $PKG >/dev/null
  compiled=$(adb shell dumpsys package dexopt | grep -A3 "\[$PKG\]" | grep -m1 -o 'status=[a-z-]*' | cut -d= -f2 || true)
  echo "   now '$compiled'. The running process keeps its old code: force-stop, relaunch, and measure again." >&2
  # ('verify' right after adb install means ProfileInstaller hasn't written the baseline profile yet: launch once.)
fi
gamemode=$(adb shell cmd game list-modes $PKG 2>/dev/null | grep -o 'current mode: [a-z]*' | cut -d' ' -f3 || true)
effects=$(adb logcat -d -s RuneRaid 2>/dev/null | grep -o 'effects: [A-Z]* ([^)]*)' | tail -1 || true)
# The log line can have rolled out of logcat: then infer it from the mode (Auto; wrong if --es effects was used).
if [[ -z "$effects" ]]; then
  if [[ "$gamemode" == performance ]]; then effects="effects: FULL (inferred from game mode, Auto)"
  else effects="effects: REDUCED (inferred from game mode, Auto)"; fi
fi
thermal=$(adb shell dumpsys thermalservice | grep -m1 'Thermal Status:' | grep -o '[0-9]*$' || true); thermal=${thermal:-?}
# Active refresh: SurfaceFlinger's active mode (vsync) and DisplayManager's render rate, the first (inner) display.
sf_vsync=$(adb shell dumpsys SurfaceFlinger | grep -m1 -o 'activeMode={[^}]*vsyncRate=[0-9.]*' | grep -o '[0-9.]*$' || true)
render=$(adb shell dumpsys display | grep -m1 -o 'mActiveRenderFrameRate=[0-9.]*' | cut -d= -f2 | cut -d. -f1 || true)
refresh="${sf_vsync%.*}/${render}"
fold=$(adb shell cmd device_state state | grep -m1 -o "Committed state: DeviceState{identifier=[0-9]*" | grep -o '[0-9]*$' || true)
pid=$(adb shell pidof $PKG || true)
[[ -n "$pid" ]] || { echo "$PKG is not running" >&2; exit 1; }

echo "== $LABEL: ${SECS}s ${MODE:-untraced}, $build $version ($updated), compiled $compiled"
echo "   game mode $gamemode; ${effects:-effects: (no log line)}; thermal $thermal; refresh ${refresh} Hz (vsync/render); device_state $fold; pid $pid"
[[ "$thermal" =~ ^[0-9]+$ ]] && (( thermal >= 2 )) && echo "   WARNING: thermal status $thermal (>= 2): let the phone cool and repeat"

# ------------------------------------------------------------------ the window
# Fetch the Perfetto tools before the window, so a first-run download never falls inside it.
RECORD=""; TP=""
if [[ "$MODE" == "trace" ]]; then RECORD=$(tool record_android_trace); TP=$(tool trace_processor); fi
adb shell dumpsys gfxinfo $PKG reset >/dev/null
start_ms=$(python3 -c 'import time; print(int(time.time()*1000))')
if [[ "$MODE" == "trace" ]]; then
  cfg="$OUT/jank-$LABEL.pftxt"
  sed "s/^duration_ms: .*/duration_ms: $((SECS * 1000))/" "$ROOT/tools/perf/jank.pftxt" >"$cfg"
  "$RECORD" -c "$cfg" -o "$OUT/$LABEL.pftrace" -n --serial "$ANDROID_SERIAL" >"$OUT/record-$LABEL.log" 2>&1 \
    || { echo "record_android_trace failed, see $OUT/record-$LABEL.log" >&2; exit 1; }
else
  sleep "$SECS"
fi
end_ms=$(python3 -c 'import time; print(int(time.time()*1000))')
adb shell dumpsys gfxinfo $PKG >"$OUT/gfx-$LABEL.txt"
thermal_end=$(adb shell dumpsys thermalservice | grep -m1 'Thermal Status:' | grep -o '[0-9]*$' || true); thermal_end=${thermal_end:-?}
pid_end=$(adb shell pidof $PKG || true)
[[ "$pid_end" == "$pid" ]] || echo "   WARNING: the app's pid changed during the window ($pid -> $pid_end)"

# ------------------------------------------------------------------ summary
python3 - "$OUT/gfx-$LABEL.txt" "$LABEL" "$(( (end_ms - start_ms) ))" "${MODE:-untraced}" "$gamemode" "$thermal/$thermal_end" \
  "$refresh" "$build" "$OUT/windows.csv" "${effects:-}" <<'EOF'
import re, sys, os, datetime
path, label, ms, traced, gm, thermal, refresh, build, csv, effects = sys.argv[1:]
t = open(path).read()
def num(pat, default="?"):
    m = re.search(pat, t)
    return m.group(1) if m else default
total = int(num(r"Total frames rendered: (\d+)", "0"))
janky = int(num(r"Janky frames: (\d+)", "0"))
pct = num(r"Janky frames: \d+ \(([\d.]+)%\)", "0")
p50, p90, p99 = (num(rf"^{p}th percentile: (\d+)ms" .replace("^", "(?m)^")) for p in (50, 90, 99))
gp90 = num(r"90th gpu percentile: (\d+)ms")
slow = num(r"Number Slow UI thread: (\d+)")
missed = num(r"Number Frame deadline missed: (\d+)")
mins = int(ms) / 60000.0
jpm = janky / mins if mins else 0
print(f"   frames {total}, janky {janky} = {pct} % ({jpm:.0f}/min), p50 {p50} p90 {p90} p99 {p99} ms (gpu p90 {gp90}), "
      f"slow UI thread {slow}, deadline missed {missed}, window {int(ms)/1000:.1f} s")
level = re.search(r"effects: ([A-Z]+)", effects)
new = not os.path.exists(csv)
with open(csv, "a") as f:
    if new:
        f.write("when,label,build,traced,game_mode,effects,thermal_start/end,refresh_hz,window_s,frames,janky,janky_pct,janky_per_min,p50,p90,p99,gpu_p90,slow_ui,deadline_missed\n")
    f.write(",".join(map(str, [datetime.datetime.now().isoformat(timespec="seconds"), label, build, traced, gm,
        level.group(1) if level else "?", thermal, refresh, f"{int(ms)/1000:.1f}", total, janky, pct, f"{jpm:.0f}",
        p50, p90, p99, gp90, slow, missed])) + "\n")
EOF

if [[ "$MODE" == "trace" ]]; then
  "$TP" -q "$ROOT/tools/perf/frames.sql" "$OUT/$LABEL.pftrace" 2>/dev/null \
    | grep -v '^Query executed' >"$OUT/frames-$LABEL.txt" || true
  echo "   trace $OUT/$LABEL.pftrace, frames.sql -> $OUT/frames-$LABEL.txt"
  grep -A1 '^"section","g2' "$OUT/frames-$LABEL.txt" | sed 's/^/   /' || true
fi
