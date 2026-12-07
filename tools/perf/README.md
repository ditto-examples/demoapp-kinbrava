# tools/perf: Android fight-performance measuring

Scripts for measuring the Raid fight screen on a physical Android phone (Galaxy Z Fold5 inner screen by default).
Results and the baseline table are in `docs/guide/02-tools-testing-and-art.md`, "Android animation performance".
Everything they write goes to `build/perf/` (git-ignored).

| File | What it does |
| --- | --- |
| `fold-fight.sh [stop \| extras…]` | Restarts the Mac test host (table PRFA, Ditto Office, normal, one expert cleric bot, starts at 2 seats), asks the phone to join, waits ≤ 120 s for `room 1 started` in `build/perf/host.log`. Extra args go to the phone's `am start` (e.g. `--es effects reduced`). `stop` stops the host. Kills only `build/DerivedData/…/RuneRaidHost`, never a simulator host. |
| `measure.sh <label> <seconds> [trace]` | One window: prints build, compile state (compiles `speed-profile` if needed), `cmd game mode`, effects level, thermal status, refresh rate (vsync/render) and fold state; resets gfxinfo; sleeps or records a Perfetto trace; saves `gfx-<label>.txt`; prints frames, janky % and per minute, p50/p90/p99, Slow UI thread, deadline missed; appends a row to `windows.csv`. With `trace` it also runs `frames.sql` into `frames-<label>.txt` and prints the gates row. |
| `play.sh <seconds>` | Scripted real play: a 250 ms swipe from a hand card to the monster every 2 s, cycling the four cards. Inner-screen coordinates, printed at start; override with `CARD_X`, `CARD_Y`, `MONSTER_X`, `MONSTER_Y`. |
| `jank.pftxt` | Perfetto config: sched, cpu_frequency, cpu_idle, gfx/view/wm/am/input atrace plus the app's own, FrameTimeline, process stats. 192 MB ring buffer (64 MB wraps in about 16 s because of HWUI's per-op slices). `measure.sh` sets `duration_ms` to the window. |
| `duel-window.sh <label> <seconds>` | One window of the Cocos player's duel (the Arena or a tournament duel). The scene draws on a GL SurfaceView, which gfxinfo and FrameTimeline don't see, so it records `duel.pftxt` and runs `duel.sql`. **App frames** (the G1 number): each GLThread frame's own time, `onDrawFrame` plus its `eglSwapBuffers` without the two buffer-queue waits, its CPU and wall time, p50/p95/p99, and the % over one frame interval = the app-side missed deadlines. **On screen**: frames SurfaceFlinger latched from the SurfaceView's queue, gaps of 1.5 intervals or more and the frames they skipped (the queue holds about two frames, so app frames up to ~2 intervals late never show as a gap), queue-to-latch. **Latency**, this window's revisions only, from the app's trace counters: a game message received on StreamHub's receive thread (`rr.hubRx`) to the drawn revision it caused (`rr.updToDrawUs`), the receive-thread-to-main hop, and source to drawn for every revision (`rr.tickToDrawUs`: clock seconds and the Arena's publishes, which have no receive pairing). On screen ≈ drawn + queue-to-latch + one vsync. Appends a row to `duel-windows.csv`. Needs the Perfetto helpers (`measure.sh` downloads them). For drags run `play.sh` next to it with the duel's `CARD_X`/`CARD_Y`/`MONSTER_X`/`MONSTER_Y`. |
| `duel.pftxt`, `duel.sql` | The duel trace config (gfx/view/input atrace, the app's own counters, sched, 192 MB) and its query (`trace_processor -q tools/perf/duel.sql <trace>`; its header defines every number). |
| `frames.sql` | `build/perf/tools/trace_processor -q tools/perf/frames.sql <trace>`. Per drawn frame: main-thread Running ms (thread_state) and p99, RenderThread `DrawFrames`/`Drawing` ms, draw ops (`*Op` ÷ `Drawing`), saveLayers by size and % of frames, damage rects and the full-window share, FrameTimeline by jank type and App Deadline Missed %, clock band and CPU for late vs good frames, idle gap vs lateness, cold frames (> 30 ms idle at the floor clock) p90, `Compose:recompose` per second, ADPF hint slices, and a last `gates` row (G2–G7). Finds the app even when the process name is missing. |

`record_android_trace` and `trace_processor` are downloaded from
`https://raw.githubusercontent.com/google/perfetto/<PERFETTO_REF>/tools/` into `build/perf/tools/` on first use, pinned
to commit `06996a03bcf7b3df866eef1fafc74a37d5103152` (google/perfetto main on 2026-11-22; both scripts fetch the v59.1
binaries) and checked by SHA-256. A helper whose sum doesn't match is downloaded again; a download that doesn't match
stops the run. To move the pin, change `PERFETTO_REF` and both sums in `measure.sh` together.

## A measurement session

```bash
# Release APK of the Cocos player signed with the debug key (installs over the debug build and keeps prefs)
./gradlew :android-cocos:app:assembleKotlinDittoRelease -PcocosPlayerAbi=arm64-v8a
BT=~/Library/Android/sdk/build-tools/37.0.0
$BT/zipalign -f -p 4 android-cocos/app/build/outputs/apk/kotlinDitto/release/app-kotlinDitto-release-unsigned.apk build/perf/app-release-aligned.apk
$BT/apksigner sign --ks ~/.android/debug.keystore --ks-pass pass:android --ks-key-alias androiddebugkey \
  --out build/perf/app-release.apk build/perf/app-release-aligned.apk
S=adb-RFCW90F7G4B-qt6keM._adb-tls-connect._tcp
adb -s $S shell cmd game list-modes com.ditto.runeraid.player      # record the current mode, to put it back afterwards
adb -s $S install -r build/perf/app-release.apk
adb -s $S shell am start -n com.ditto.runeraid.player/com.ditto.runeraid.cocos.MainActivity   # ProfileInstaller writes the profile
sleep 12; adb -s $S shell cmd package compile -m speed-profile -f com.ditto.runeraid.player
adb -s $S shell am force-stop com.ditto.runeraid.player                                          # the new code needs a new process
adb -s $S shell am start -n com.ditto.runeraid.player/com.ditto.runeraid.cocos.MainActivity

adb -s $S shell cmd game mode standard com.ditto.runeraid.player      # or performance; the app re-reads it on resume
tools/perf/fold-fight.sh
for i in 1 2 3; do tools/perf/measure.sh std-idle-$i 30; done   # gate = median of 3 untraced 30 s windows
tools/perf/measure.sh std-idle-trace 20 trace                   # one traced window for G2–G7
tools/perf/fold-fight.sh                                         # a fresh fight before each set (the room clock runs out)
for i in 1 2 3; do tools/perf/play.sh 33 & tools/perf/measure.sh std-play-$i 30; wait; done
tools/perf/play.sh 23 & tools/perf/measure.sh std-play-trace 20 trace; wait
```

Notes:

- Right after `adb install` the compile state is `verify` until the app has run once (ProfileInstaller), and a
  process started before `compile` keeps its old code. `measure.sh` compiles when needed and says to restart.
- Gate on **untraced** windows. Tracing (per-op Skia slices) inflates janky % a lot: 21–37 % traced against 13–16 %
  untraced for the same idle screen. A traced window also starts 7–15 s late, so its gfxinfo window is longer than
  the trace.
- Watch the host log between windows: `P2 knocked down`, `room 1 cleared` or `the clock ran out` change what the
  screen draws; restart the fight and repeat the window.
- The logcat ring is small on the Fold5 (256 KB); when the `effects:` line has rolled out, `measure.sh` prints the
  level inferred from the Game Mode, which is wrong if the window used `--es effects`.
- Afterwards: `tools/perf/fold-fight.sh stop`, put the debug APK back (`./gradlew :android-cocos:app:installKotlinDittoDebug`),
  set Game Mode back to what was recorded (standard is the default).
- The Cocos player's screens (the Raid fight included) draw on a GL SurfaceView: `measure.sh`'s gfxinfo and
  `frames.sql`'s HWUI and FrameTimeline sections read the Android views around it, not the scene. Use
  `duel-window.sh` for the scene's own frames.

A tournament-duel session (an iPad simulator host, guide 02 "A whole 1v1 tournament"; the phone with `--es tourney
register`, or `create` / `join:CODE` for 2v2):

```bash
S=adb-RFCW90F7G4B-qt6keM._adb-tls-connect._tcp
tools/perf/duel-window.sh std-1v1-countdown 12 &   # then press START MATCH on the host: the countdown and the switch
CARD_X="327 709 1101 1488" CARD_Y=1355 MONSTER_X=907 MONSTER_Y=798 tools/perf/play.sh 31 &   # Fold5 inner, 1v1 duel
tools/perf/duel-window.sh std-1v1-drag 30
tools/perf/duel-window.sh std-1v1-refill 10      # no input: the gauge refills
```
