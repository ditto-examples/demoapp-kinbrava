#!/usr/bin/env bash
# Measures physical Android Arena baseline windows (untraced dumpsys gfxinfo) with full
# device/OS/ABI/build/refresh/thermal/game-mode/effects/network metadata.
#
# Usage:
#   measure-arena-baseline.sh <device-serial> <arm-label> <pkg> <activity> <apk-path> <out-dir> <reps>
#
# Example:
#   measure-arena-baseline.sh 5C091JEA328801 arm-a-pixel10a com.ditto.runeraid \
#     com.ditto.runeraid/.android.MainActivity build/perf/app-release.apk build/ditto-cpp-perf/arm-a-pixel10a 3

set -euo pipefail

DEVICE="${1:?device serial}"
ARM="${2:?arm label}"
PKG="${3:?package}"
ACTIVITY="${4:?activity}"
APK="${5:?apk path}"
OUT="${6:?output dir}"
REPS="${7:-3}"

mkdir -p "$OUT"
CSV="$OUT/windows.csv"
APK_SHA="$(shasum -a 256 "$APK" | cut -d' ' -f1)"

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

wake_unlock() {
  adb -s "$DEVICE" shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1 || true
  adb -s "$DEVICE" shell wm dismiss-keyguard >/dev/null 2>&1 || true
  local w_try=0
  while [[ "$w_try" -lt 10 ]]; do
    if adb -s "$DEVICE" shell dumpsys power | grep -q 'mWakefulness=Awake'; then
      break
    fi
    adb -s "$DEVICE" shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1 || true
    sleep 0.2
    (( w_try += 1 ))
  done
  adb -s "$DEVICE" shell input keyevent 82 >/dev/null 2>&1 || true
  sleep 0.3
}

ensure_compiled() {
  wake_unlock
  if [[ "${SKIP_INSTALL:-0}" != "1" ]]; then
    if [[ "$DEVICE" == *._tcp* ]]; then
      adb -s "$DEVICE" install --no-streaming -r "$APK"
    else
      adb -s "$DEVICE" install -r "$APK"
    fi
  fi
  local compiled
  compiled=$(adb -s "$DEVICE" shell dumpsys package dexopt | grep -A3 "\[$PKG\]" | grep -m1 -o 'status=[a-z-]*' | cut -d= -f2 || true)
  if [[ "$compiled" != "speed-profile" && "$compiled" != "speed" ]]; then
    adb -s "$DEVICE" shell am start -n "$ACTIVITY" --ez splash false >/dev/null
    sleep 6
    adb -s "$DEVICE" shell cmd package compile -m speed-profile -f "$PKG" >/dev/null || true
    adb -s "$DEVICE" shell am force-stop "$PKG"
  fi
}

find_sf_layer() {
  adb -s "$DEVICE" shell "dumpsys SurfaceFlinger --list" | tr -d '\r' | python3 -c '
import sys
pkg = sys.argv[1]
for line in sys.stdin:
    if f"SurfaceView[{pkg}/" in line and "(BLAST)" in line:
        s = line.strip()
        if s.startswith("RequestedLayerState{"):
            s = s[len("RequestedLayerState{"):]
        print(s.split(" parentId=")[0])
        break
' "$PKG"
}

run_window() {
  local label="$1"
  local kind="$2"       # idle | replay
  local game_mode="$3"  # standard | performance
  local effects="$4"    # reduced | full
  local secs="$5"

  wake_unlock
  adb -s "$DEVICE" shell am force-stop "$PKG"
  adb -s "$DEVICE" shell cmd game mode "$game_mode" "$PKG" >/dev/null 2>&1 || true
  adb -s "$DEVICE" logcat -c

  if [[ "$kind" == "replay" ]]; then
    adb -s "$DEVICE" shell am start -n "$ACTIVITY" \
      --ez splash false \
      --es arenaReplay rogue_mage_v1 \
      --es effects "$effects" >/dev/null
    if [[ "$PKG" == "com.ditto.runeraid" ]]; then
      wait_for_log "arena replay rogue_mage_v1: live" 25
    else
      wait_for_log "arena replay rogue_mage_v1: LIVE" 25
    fi
    sleep 0.2
  else
    adb -s "$DEVICE" shell am start -n "$ACTIVITY" \
      --ez splash false \
      --es arena join \
      --es effects "$effects" >/dev/null
    sleep 4
  fi

  local pkginfo build compiled thermal_start sf_vsync render refresh fold model android_ver api_ver abi pid_start
  pkginfo=$(adb -s "$DEVICE" shell dumpsys package "$PKG")
  if grep -q 'flags=\[.*DEBUGGABLE' <<<"$pkginfo"; then build=debug; else build=release; fi
  compiled=$(adb -s "$DEVICE" shell dumpsys package dexopt | grep -A3 "\[$PKG\]" | grep -m1 -o 'status=[a-z-]*' | cut -d= -f2 || true)
  compiled=${compiled:-unknown}
  thermal_start=$(adb -s "$DEVICE" shell dumpsys thermalservice | grep -m1 'Thermal Status:' | grep -o '[0-9]*$' || true)
  thermal_start=${thermal_start:-?}
  sf_vsync=$(adb -s "$DEVICE" shell dumpsys SurfaceFlinger | grep -m1 -o 'activeMode={[^}]*vsyncRate=[0-9.]*' | grep -o '[0-9.]*$' || true)
  render=$(adb -s "$DEVICE" shell dumpsys display | grep -m1 -o 'mActiveRenderFrameRate=[0-9.]*' | head -n1 | cut -d= -f2 | cut -d. -f1 || true)
  refresh="${sf_vsync%.*}/${render:-?}"
  fold=$(adb -s "$DEVICE" shell cmd device_state state 2>/dev/null | grep -m1 -o "Committed state: DeviceState{identifier=[0-9]*" | grep -o '[0-9]*$' || true)
  fold=${fold:-na}
  model=$(adb -s "$DEVICE" shell getprop ro.product.model | tr -d '\r')
  android_ver=$(adb -s "$DEVICE" shell getprop ro.build.version.release | tr -d '\r')
  api_ver=$(adb -s "$DEVICE" shell getprop ro.build.version.sdk | tr -d '\r')
  abi=$(adb -s "$DEVICE" shell getprop ro.product.cpu.abi | tr -d '\r')
  pid_start=$(adb -s "$DEVICE" shell pidof "$PKG" || true)

  local sf_layer=""
  if [[ "$PKG" == com.ditto.runeraid.cocos* ]]; then
    local sf_try=0
    while [[ -z "$sf_layer" && "$sf_try" -lt 15 ]]; do
      sf_layer=$(find_sf_layer || true)
      [[ -n "$sf_layer" ]] && break
      sleep 0.2
      (( sf_try += 1 ))
    done
  fi

  adb -s "$DEVICE" shell dumpsys gfxinfo "$PKG" reset >/dev/null
  local start_ms end_ms
  start_ms=$(python3 -c 'import time; print(int(time.time()*1000))')
  if [[ -n "$sf_layer" ]]; then
    python3 - "$DEVICE" "$sf_layer" "$secs" "$OUT/sf-$label.txt" <<'PY'
import subprocess, sys, time
device, layer, secs_s, out_path = sys.argv[1:]
secs = float(secs_s)
samples = {}
vsync_ns = None
t0 = time.monotonic()
while True:
    now = time.monotonic()
    if now - t0 >= secs:
        break
    try:
        out = subprocess.check_output(
            ["adb", "-s", device, "shell", f"dumpsys SurfaceFlinger --latency '{layer}'"],
            text=True, stderr=subprocess.DEVNULL, timeout=4.0,
        )
        lines = [l.strip() for l in out.splitlines() if l.strip()]
        if lines and lines[0].isdigit():
            vsync_ns = int(lines[0])
            for l in lines[1:]:
                parts = l.split()
                if len(parts) == 3:
                    d, a, r = map(int, parts)
                    if a > 0 and a < 9223372036854775807 and r < 9223372036854775807:
                        samples[a] = (d, a, r)
    except Exception:
        pass
    rem = secs - (time.monotonic() - t0)
    if rem <= 0:
        break
    time.sleep(min(0.5, rem))

with open(out_path, "w") as f:
    f.write(f"{vsync_ns or 0}\n")
    for d, a, r in sorted(samples.values(), key=lambda x: x[1]):
        f.write(f"{d}\t{a}\t{r}\n")
PY
  else
    : > "$OUT/sf-$label.txt"
    sleep "$secs"
  fi
  end_ms=$(python3 -c 'import time; print(int(time.time()*1000))')

  adb -s "$DEVICE" shell dumpsys gfxinfo "$PKG" > "$OUT/gfx-$label.txt"
  adb -s "$DEVICE" shell dumpsys meminfo "$PKG" > "$OUT/mem-$label.txt" || true
  local thermal_end pid_end
  thermal_end=$(adb -s "$DEVICE" shell dumpsys thermalservice | grep -m1 'Thermal Status:' | grep -o '[0-9]*$' || true)
  thermal_end=${thermal_end:-?}
  pid_end=$(adb -s "$DEVICE" shell pidof "$PKG" || true)

  python3 - "$OUT/gfx-$label.txt" "$OUT/sf-$label.txt" "$OUT/mem-$label.txt" "$ARM" "$label" "$kind" "$build" "$compiled" "$model" "$android_ver" "$api_ver" "$abi" \
    "$APK_SHA" "$game_mode" "$effects" "$thermal_start/$thermal_end" "$refresh" "$fold" "$(( end_ms - start_ms ))" \
    "$pid_start" "$pid_end" "$CSV" <<'EOF'
import csv, os, re, sys
(gfx_path, sf_path, mem_path, arm, label, kind, build, compiled, model, android_ver, api_ver, abi,
 apk_sha, gm, effects, thermal, refresh, fold, ms, pid_start, pid_end, csv_path) = sys.argv[1:]
t = open(gfx_path).read()
def num(pat, default="0"):
    m = re.search(pat, t, re.MULTILINE)
    return m.group(1) if m else default
total = int(num(r"Total frames rendered:\s*(\d+)"))
janky = int(num(r"Janky frames:\s*(\d+)"))
pct = float(num(r"Janky frames:\s*\d+\s*\(([\d.]+)%\)"))
p50 = int(num(r"^50th percentile:\s*(\d+)ms"))
p90 = int(num(r"^90th percentile:\s*(\d+)ms"))
p99 = int(num(r"^99th percentile:\s*(\d+)ms"))
gp90 = int(num(r"90th gpu percentile:\s*(\d+)ms"))
slow = int(num(r"Number Slow UI thread:\s*(\d+)"))
missed = int(num(r"Number Frame deadline missed:\s*(\d+)"))

# SurfaceFlinger --latency metrics (populated for Cocos SurfaceView BLAST layer)
sf_lines = [l.strip() for l in open(sf_path).read().splitlines() if l.strip()]
sf_vsync_ns = int(sf_lines[0]) if sf_lines and sf_lines[0].isdigit() else 0
sf_rows = [tuple(map(int, l.split("\t"))) for l in sf_lines[1:] if "\t" in l]
sf_frames = len(sf_rows)
sf_missed = 0
sf_jank_pct = 0.0
sf_fps = 0.0
sf_delta_p50 = sf_delta_p90 = sf_delta_p99 = 0.0
sf_ready_p50 = sf_ready_p90 = sf_ready_p99 = 0.0
if sf_frames >= 2 and sf_vsync_ns > 0:
    span_s = (sf_rows[-1][1] - sf_rows[0][1]) / 1e9
    if span_s > 0:
        sf_fps = (sf_frames - 1) / span_s
    deltas = sorted((sf_rows[i][1] - sf_rows[i-1][1]) / 1e6 for i in range(1, sf_frames))
    sf_missed = sum(1 for dt in deltas if dt > (sf_vsync_ns / 1e6) * 1.5)
    sf_jank_pct = 100.0 * sf_missed / len(deltas)
    def q(arr, p):
        return arr[min(len(arr) - 1, int(p * len(arr)))] if arr else 0.0
    sf_delta_p50 = q(deltas, 0.50)
    sf_delta_p90 = q(deltas, 0.90)
    sf_delta_p99 = q(deltas, 0.99)
    ready = sorted((r - d) / 1e6 for d, _, r in sf_rows if d > 0)
    sf_ready_p50 = q(ready, 0.50)
    sf_ready_p90 = q(ready, 0.90)
    sf_ready_p99 = q(ready, 0.99)

mem_text = open(mem_path).read() if os.path.exists(mem_path) else ""
def mem_kb(pat):
    m = re.search(pat, mem_text, re.MULTILINE)
    return int(m.group(1)) if m else 0
total_pss_mb = mem_kb(r"TOTAL PSS:\s*(\d+)") / 1024.0
java_mb = mem_kb(r"Java Heap:\s*(\d+)") / 1024.0
native_mb = mem_kb(r"Native Heap:\s*(\d+)") / 1024.0
gfx_mb = mem_kb(r"Graphics:\s*(\d+)") / 1024.0

new = not os.path.exists(csv_path)
with open(csv_path, "a", newline="") as f:
    w = csv.writer(f)
    if new:
        w.writerow(["arm", "label", "kind", "build", "compiled", "model", "android", "api", "abi",
                    "apk_sha256", "game_mode", "effects", "thermal_start_end", "refresh_hz",
                    "fold_state", "window_s", "frames", "janky", "janky_pct", "p50_ms", "p90_ms",
                    "p99_ms", "gpu_p90_ms", "slow_ui", "deadline_missed",
                    "sf_frames", "sf_fps", "sf_missed_vsync", "sf_jank_pct",
                    "sf_delta_p50_ms", "sf_delta_p90_ms", "sf_delta_p99_ms",
                    "sf_ready_p50_ms", "sf_ready_p90_ms", "sf_ready_p99_ms",
                    "total_pss_mb", "java_heap_mb", "native_heap_mb", "graphics_mb",
                    "pid_match"])
    w.writerow([arm, label, kind, build, compiled, model, android_ver, api_ver, abi,
                apk_sha[:12], gm, effects, thermal, refresh, fold, f"{int(ms)/1000:.1f}",
                total, janky, f"{pct:.2f}", p50, p90, p99, gp90, slow, missed,
                sf_frames, f"{sf_fps:.1f}", sf_missed, f"{sf_jank_pct:.2f}",
                f"{sf_delta_p50:.2f}", f"{sf_delta_p90:.2f}", f"{sf_delta_p99:.2f}",
                f"{sf_ready_p50:.2f}", f"{sf_ready_p90:.2f}", f"{sf_ready_p99:.2f}",
                f"{total_pss_mb:.1f}", f"{java_mb:.1f}", f"{native_mb:.1f}", f"{gfx_mb:.1f}",
                pid_start == pid_end and pid_start != ""])
if total > 0:
    print(f"  {label}: gfx frames={total} janky={janky} ({pct:.2f}%) p50={p50} p90={p90} p99={p99} gpu_p90={gp90} slow_ui={slow} missed={missed} pss={total_pss_mb:.1f}MB thermal={thermal} refresh={refresh}")
else:
    print(f"  {label}: sf frames={sf_frames} fps={sf_fps:.1f} missed_vsync={sf_missed} ({sf_jank_pct:.2f}%) delta_p50/90/99={sf_delta_p50:.2f}/{sf_delta_p90:.2f}/{sf_delta_p99:.2f} ready_p50/90/99={sf_ready_p50:.2f}/{sf_ready_p90:.2f}/{sf_ready_p99:.2f} pss={total_pss_mb:.1f}MB thermal={thermal} refresh={refresh}")
EOF
  adb -s "$DEVICE" shell am force-stop "$PKG"
}

echo "=== Baseline $ARM on $DEVICE ($PKG) ==="
ensure_compiled
run_window "idle-std" "idle" "standard" "reduced" 20
for i in $(seq 1 "$REPS"); do
  run_window "replay-std-reduced-$i" "replay" "standard" "reduced" 25
done
for i in $(seq 1 "$REPS"); do
  run_window "replay-std-full-$i" "replay" "standard" "full" 25
done
for i in $(seq 1 "$REPS"); do
  run_window "replay-perf-full-$i" "replay" "performance" "full" 25
done
adb -s "$DEVICE" shell cmd game mode standard "$PKG" >/dev/null 2>&1 || true
echo "=== Done $ARM -> $CSV ==="
