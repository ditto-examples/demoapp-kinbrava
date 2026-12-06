#!/usr/bin/env bash
# duel-window.sh <label> <seconds>
#
# One measurement window of the Cocos player's duel (the PvP Arena or a tournament duel) on a phone. The Cocos scene
# draws on a GL SurfaceView: gfxinfo and the app's HWUI timeline never see those frames, and the SurfaceView's buffers
# carry no vsync id, so SurfaceFlinger's FrameTimeline has no row for them either. This records a Perfetto trace
# (tools/perf/duel.pftxt) and runs tools/perf/duel.sql (its header defines every number):
#   - app frames: each frame's own time (onDrawFrame + eglSwapBuffers without the buffer-queue waits), CPU and wall; the
#     % over one frame interval is the app-side missed-deadline rate, the G1 number;
#   - on screen: frames latched by SurfaceFlinger, gaps of 1.5 intervals or more and the frames they skipped (the queue
#     holds ~2 frames, so app frames up to ~2 intervals late don't show here), queue-to-latch;
#   - latency, this window's revisions only: game message received (StreamHub's receive thread) to drawn for the
#     revisions a received update caused, the receive-thread-to-main hop, and source to drawn (update revisions; and
#     every revision, clock seconds and the Arena's publishes included). On screen ≈ drawn + queue-to-latch + a vsync.
#
# Prints game mode, effects level, thermal status, refresh rate and fold state like measure.sh, keeps the trace and the
# window's log in build/perf/, and appends a row to build/perf/duel-windows.csv. ANDROID_SERIAL defaults to the Galaxy
# Z Fold5. Measure a release APK signed with the debug key (README.md). Run play.sh-style input next to it for drags.
set -euo pipefail

LABEL="${1:?usage: duel-window.sh <label> <seconds>}"
SECS="${2:?usage: duel-window.sh <label> <seconds>}"
PKG=com.ditto.runeraid.player
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
OUT="$ROOT/build/perf"
TOOLS="$OUT/tools"
export ANDROID_SERIAL="${ANDROID_SERIAL:-adb-RFCW90F7G4B-qt6keM._adb-tls-connect._tcp}"
mkdir -p "$OUT"
# The pinned Perfetto helpers (measure.sh downloads and checks them).
[[ -x "$TOOLS/record_android_trace" && -x "$TOOLS/trace_processor" ]] \
  || { echo "run tools/perf/measure.sh once (it downloads the pinned Perfetto helpers into $TOOLS)" >&2; exit 1; }

pid=$(adb shell pidof $PKG || true)
[[ -n "$pid" ]] || { echo "$PKG is not running" >&2; exit 1; }
gamemode=$(adb shell cmd game list-modes $PKG 2>/dev/null | grep -o 'current mode: [a-z]*' | cut -d' ' -f3 || true)
effects=$(adb logcat -d -s RuneRaid 2>/dev/null | grep -o 'reduced=[a-z]*' | tail -1 || true)
thermal=$(adb shell dumpsys thermalservice | grep -m1 'Thermal Status:' | grep -o '[0-9]*$' || true); thermal=${thermal:-?}
vsync=$(adb shell dumpsys SurfaceFlinger | grep -m1 -o 'activeMode={[^}]*vsyncRate=[0-9.]*' | grep -o '[0-9.]*$' || true)
fold=$(adb shell cmd device_state state | grep -m1 -o "Committed state: DeviceState{identifier=[0-9]*" | grep -o '[0-9]*$' || true)
echo "== $LABEL: ${SECS}s; game mode $gamemode; effects ${effects:-? (no log line)}; thermal $thermal; vsync ${vsync:-?} Hz; device_state $fold; pid $pid"

cfg="$OUT/duel-$LABEL.pftxt"
sed "s/^duration_ms: .*/duration_ms: $((SECS * 1000))/" "$ROOT/tools/perf/duel.pftxt" >"$cfg"
since=$(adb shell "date '+%m-%d %H:%M:%S.000'")
"$TOOLS/record_android_trace" -c "$cfg" -o "$OUT/$LABEL.pftrace" -n --serial "$ANDROID_SERIAL" >"$OUT/record-$LABEL.log" 2>&1 \
  || { echo "record_android_trace failed, see $OUT/record-$LABEL.log" >&2; exit 1; }
adb logcat -d -v time -T "$since" -s RuneRaid RuneRaidCocos 2>/dev/null >"$OUT/log-$LABEL.txt" || true
thermal_end=$(adb shell dumpsys thermalservice | grep -m1 'Thermal Status:' | grep -o '[0-9]*$' || true)
"$TOOLS/trace_processor" -q "$ROOT/tools/perf/duel.sql" "$OUT/$LABEL.pftrace" 2>/dev/null | grep -v '^Query executed' \
  >"$OUT/duel-$LABEL.txt" || true

python3 - "$OUT" "$LABEL" "$SECS" "$gamemode" "${effects:-?}" "$thermal/${thermal_end:-?}" "$fold" "${vsync:-?}" <<'EOF'
import csv, io, os, re, sys, datetime
out, label, secs, gm, effects, thermal, fold, vsync = sys.argv[1:]
sections = {}
for chunk in open(f"{out}/duel-{label}.txt").read().split("\n\n"):
    rows = list(csv.DictReader(io.StringIO(chunk.strip())))
    if rows and "section" in rows[0]:
        sections.setdefault(rows[0]["section"], rows)
def get(section, key, default="?"):
    rows = sections.get(section)
    return rows[0].get(key, default) if rows else default
f = lambda k: get("screen", k)
a = lambda k: get("app_frames", k)
l = lambda k: get("latency", k)
print(f"   app frames {a('frames')}, interval {get('layer', 'app_interval_ms')} ms: own time p50 {a('own_p50_ms')} p95 {a('own_p95_ms')} "
      f"p99 {a('own_p99_ms')} ms, over one interval {a('own_over')} = {a('own_over_pct')} % (app-side missed deadlines, the G1 number); "
      f"CPU p50 {a('cpu_p50_ms')} p99 {a('cpu_p99_ms')} ms ({a('cpu_over_pct')} % over); wall p99 {a('wall_p99_ms')} ms "
      f"({a('wall_over_pct')} % over, buffer-queue waits included)")
print(f"   on screen: {f('latches')} frames in {f('span_s')} s ({f('fps')}/s); gaps {f('gaps')} = {f('gaps_pct')} %, frames skipped "
      f"{f('frames_skipped')}, max gap {f('max_gap_ms')} ms; queue to latch p50 {get('queue_to_latch', 'p50_ms')} "
      f"p95 {get('queue_to_latch', 'p95_ms')} ms")
print(f"   latency ({l('revisions')} revisions, {l('per_s')}/s; {l('updates')} from updates, {l('matched')} matched to a receive): "
      f"received to drawn p50 {l('rx_p50_ms')} p95 {l('rx_p95_ms')} ms, of which receive thread to main p50 {l('hop_p50_ms')} "
      f"p95 {l('hop_p95_ms')} ms; update source to drawn p50 {l('upd_p50_ms')} p95 {l('upd_p95_ms')}; every revision source "
      f"to drawn p50 {l('src_p50_ms')} p95 {l('src_p95_ms')} ms")
path = f"{out}/duel-windows.csv"
new = not os.path.exists(path)
cols = [("app_frames", k) for k in ("frames", "own_p50_ms", "own_p95_ms", "own_p99_ms", "own_over", "own_over_pct", "cpu_p50_ms",
        "cpu_p99_ms", "cpu_over_pct", "wall_p99_ms", "wall_over_pct")] + \
       [("screen", k) for k in ("latches", "fps", "gaps", "gaps_pct", "frames_skipped", "max_gap_ms")] + \
       [("queue_to_latch", "p50_ms"), ("queue_to_latch", "p95_ms")] + \
       [("latency", k) for k in ("revisions", "per_s", "updates", "matched", "rx_p50_ms", "rx_p95_ms", "hop_p50_ms", "hop_p95_ms",
                               "upd_p50_ms", "upd_p95_ms", "src_p50_ms", "src_p95_ms")]
with open(path, "a") as w:
    if new:
        w.write("when,label,game_mode,effects,thermal,device_state,vsync_hz,window_s,interval_ms," + ",".join(f"{a_}.{k}" for a_, k in cols) + "\n")
    w.write(",".join(map(str, [datetime.datetime.now().isoformat(timespec="seconds"), label, gm, effects, thermal, fold, vsync, secs,
        get("layer", "app_interval_ms")] + [get(a_, k) for a_, k in cols])) + "\n")
EOF
echo "   trace $OUT/$LABEL.pftrace, duel.sql -> $OUT/duel-$LABEL.txt"
