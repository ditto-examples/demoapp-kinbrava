# Android performance (Game Mode + redraw only what changes): Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Rune Raid is a proper Android game:
- It supports Game Mode, with full effects in performance mode and reduced effects otherwise.
- Every Android screen recomposes and repaints only what changed.
- The Fold5 inner screen (120 Hz) stays ≤ 5 % janky, with headroom for future effects.

**Architecture:** Android only (`android/app`, `android/net`). The work goes in this order:
1. Game Mode first: manifest, config, a `GameModeMonitor`, and an `EffectsLevel` that every animation respects.
2. Measuring tools and a diagnostic baseline.
3. Then the fixes:
   - `TableClient` reuses unchanged data;
   - one fight clock read only where it is drawn;
   - a `State<UiState>` reader, with panels that select their own inputs;
   - property-only animation and cached static chrome;
   - Adam driven by State;
   - the same on the other screens;
   - a pattern for future effects.

**Tech Stack:** Kotlin, Jetpack Compose (BOM 2026.09.00 → Compose 1.12.x, strong skipping on), `android.app.GameManager`
(API 31+) and `GameState` (API 33+), Perfetto, `dumpsys gfxinfo`. minSdk 29, so guard every Game Mode call by API level.

**Spec:** `docs/superpowers/specs/2026-11-22-android-fight-performance-design.md` (read it first).
- The three adversarial reviews it cites are in `.superpowers/sdd/2026-11-22-android-fight-performance/reviews/`.
- Each task names the review rows it implements, for example R1#9 or R3-S1. Read those rows.
- Today's traces and queries are in the same folder.

## Global Constraints

- **Effects.**
  - Full effects in Game Mode PERFORMANCE.
  - Reduced effects in STANDARD, BATTERY, UNSUPPORTED and on API < 31.
  - The System Configuration override (Auto/Full/Reduced, saved) and the test switch (`--es effects auto|full|reduced`)
    win over Auto.
  - Reduced removes decorative motion only. Every number, text, countdown and warning still shows.
  - Every animation added or touched checks the level.
- **Full effects look exactly as today:**
  - same layout, art, text and colors;
  - the same cadences: power refill smoothness, the warning countdown in tenths with the 83 ms last-second flash, the
    ENRAGED 333 ms pulse, the TARGET! 333 ms blink, HP tween easing and duration, Adam's 12 fps clips including the hit
    (RELEASE) clip, pops (spring rise, flash, fade, the `fresh` rule).
- **Casts, potions and drops always hit the current target:** callbacks read the latest state via `rememberUpdatedState`
  or a holder updated in `SideEffect`. Never `remember(client) { … }` on a lambda that reads `raid`, `mates` or the
  selection.
- **Compose rules.** Follow the `jetpack-compose-performance` skill: read its reference file before each kind of fix.
  - No `@Stable` or `@Immutable` on classes holding collections.
  - A stability config entry only for flat classes from `android/net`.
- **Measurement.**
  - Release APK, zipaligned and signed with the debug key.
  - After install: `adb shell cmd package compile -m speed-profile -f com.ditto.runeraid`.
  - Record the thermal status (`dumpsys thermalservice`) and the active refresh rate (`dumpsys display | grep -i
    "mActiveMode\|refreshRate"`) for every window, and whether it was traced.
  - Gate on untraced windows: the median of 3 × 30 s.
  - Put the debug APK back at the end.
- **Gates** (the spec's "Goals and gates", repeated so tasks can cite them):
  - G1: janky ≤ 5 %, real play and idle, in performance and standard mode.
  - G2: SurfaceFlinger App Deadline Missed ≤ 2 %.
  - G3: main-thread Running ≤ 2.0 ms per drawn frame, p99 ≤ 4.
  - G4: RenderThread ≤ 3.0 ms per frame.
  - G5: ≤ 60 draw ops per frame.
  - G6: no `saveLayer` every frame.
  - G7: cold frames p90 ≤ 7.5 ms.
  - G8: headroom load ≤ 5 %.
- **Devices.**
  - Fold5 `adb-RFCW90F7G4B-qt6keM._adb-tls-connect._tcp`:
    - inner display `4630947175568309891`, cover `4630946481096930692`;
    - `cmd device_state state 3` opens it, `0` is the cover; leave it at 3.
  - Pixel 10a: skip it if `isKeyguardShowing=true`.
  - Leave `stay_on_while_plugged_in` at 0.
  - The iPad host ends with only `RR_HOST_CODE=LABX`.
  - Game Mode is left as it was found, by recording `cmd game mode` output first.
- **Test host on the Mac.**
  - Start: `RR_HOST_CODE=PRFA RR_DITTO_OFFICE=1 RR_DIFFICULTY=normal RR_HOST_BOTS=cleric:expert RR_AUTOSTART=2` on
    `build/DerivedData/Build/Products/Debug/RuneRaidHost.app/Contents/MacOS/RuneRaidHost`.
  - Kill only that path, never the user's simulator hosts.
  - Join codes are letters only.
  - The phone joins with `am start -n com.ditto.runeraid/com.ditto.runeraid.android.MainActivity --es joinCode PRFA`.
- **Never touch** the iPhone 17e or "Edge …" sims. No commits; the user decides. Never commit secrets.
- **Parity.** iOS is unchanged. Say so in the report. Low Power Mode on iOS is a possible follow-up, not this work.

## Review Focus

1. **A card dropped in the same frame as a State** (monster dies, teammate moves): it hits the current target, not a
   stale one.
2. **Game Mode switched while the app is in the background** (Game Booster, or `cmd game mode performance`): on resume,
   the effects change with no restart, and a running fight keeps working.
3. **Adam's wind-up starting during an idle cell** (the 3.25 s "eyes open" cell), and a telegraph that ends with the
   next one starting right away: the wind-up clip starts on time, and the hit clip still plays.
4. **Bot mode** (`--ez autoPlay true`): the finger and the card lift are smooth, and the fight doesn't recompose on
   every frame.
5. **Fold or unfold, and the cover screen at font scale 1.3:** the layout is the same, and no cached offscreen layer
   shows stale content after a resize or a room change.

---

### Task 1: Game Mode support and the effects level

**Files:**
- Read first, and record the facts that matter in the task report:
  - https://developer.android.com/games/optimize/adpf/gamemode/gamemode-api
  - …/gamemode/about-API-and-interventions
  - …/gamemode/gamemode-interventions
  - the `android.app.GameManager`, `android.app.GameState` and `android.os.PerformanceHintManager` reference pages.
- Modify `android/app/src/main/AndroidManifest.xml`.
- Create `android/app/src/main/res/xml/game_mode_config.xml`.
- Create `android/app/.../GameModeMonitor.kt` and `android/app/.../Effects.kt`.
- Modify `MainActivity.kt`: `onResume`, the composition root, and the animation sites listed below.
- Modify `SystemConfig.kt` and `android/net/.../` settings (where System Configuration choices are saved).
- Modify `docs/guide/` (02 and 06), and the `rune-raid-build-and-test` and `rune-raid-overview` skills.
- Test: `android/app/src/test/kotlin/com/ditto/runeraid/android/EffectsTest.kt`.

**Interfaces — Produces:**
- `enum class GameModeKind { UNSUPPORTED, STANDARD, PERFORMANCE, BATTERY }`.
- `enum class EffectsLevel { FULL, REDUCED }`.
- `enum class EffectsChoice { AUTO, FULL, REDUCED }` (saved).
- `fun effectsLevel(mode: GameModeKind, choice: EffectsChoice): EffectsLevel` (pure).
- `class GameModeMonitor(context)`:
  - `val mode: StateFlow<GameModeKind>`;
  - `fun refresh()`, which reads `GameManager.gameMode` on API ≥ 31 and returns UNSUPPORTED below that;
  - `fun setLoading(loading: Boolean)`, which calls `setGameState(GameState(loading, GameState.MODE_GAMEPLAY_INTERRUPTIBLE or …))` on API ≥ 33 and does nothing below.
- `val LocalEffects = staticCompositionLocalOf { EffectsLevel.FULL }`, provided at the root.

Steps:
- [ ] **Tests first** (`EffectsTest`). `effectsLevel`:
  - PERFORMANCE + AUTO → FULL;
  - STANDARD, BATTERY and UNSUPPORTED + AUTO → REDUCED;
  - FULL and REDUCED choices win over every mode.

  Run `./gradlew :android:app:testDebugUnitTest --tests '*EffectsTest*'`. Expected: FAIL (missing). Implement, then
  PASS.
- [ ] **Manifest and config.**
  - Add `android:appCategory="game"` on `<application>`.
  - Add `<meta-data android:name="android.game_mode_config" android:resource="@xml/game_mode_config" />`.
  - `game_mode_config.xml` sets `supportsPerformanceGameMode="true"`, `supportsBatteryGameMode="true"`,
    `allowGameDownscaling="false"` and `allowGameFpsOverride="false"` (exact attribute names from the docs you read).
  - Verify: after install, `adb shell cmd game list-modes com.ditto.runeraid` lists the modes instead of "not of game
    type". `cmd game mode performance com.ditto.runeraid` and `… standard …` switch the mode, and the app reads it.
- [ ] **`GameModeMonitor` in `RuneRaidApp`.**
  - `refresh()` runs in `MainActivity.onResume`, as the docs require.
  - Mark loading with `setLoading(true/false)` while a room's art and animation sheets load (`MonsterAnimations.hold`
    and the backdrop load), and between rooms on the results screen.
  - Log the mode on each change with `AppLog`.
- [ ] **Saved choice and switch.**
  - Add `EffectsChoice` to the saved System Configuration settings (the same store as the other choices) and a
    test-run switch, intent extra `effects` (`auto|full|reduced`). Like the other switches, it wins for one launch and
    is never saved.
  - Add it to the AGENTS.md switches table.
- [ ] **System Configuration.**
  - Add a GAME MODE row showing the current mode: "Performance", "Standard", "Battery saver" or "Not available
    (Android < 12)".
  - Add a hint line: "Change it in Game Booster (Samsung) or Game Dashboard (Pixel)".
  - Add an EFFECTS chooser: Auto / Full / Reduced, Auto described as "follows Game Mode". Use Pixelify and the palette.
- [ ] **Reduced effects at today's animation sites.** Read `LocalEffects.current`; keep each change minimal, because
  later tasks rewrite some of these sites and must keep the check.
  - `AnimatedMonsterArt`: REDUCED → draw only the idle still. No frame loop runs at all.
  - HP bars (`MainActivity.kt` ~1734, ~1796, ~1976): REDUCED → `snap()` instead of the tween.
  - Power bar refill: REDUCED → whole-number steps, ticking 4 times a second.
  - `TargetTag` blink (~3106), ENRAGED pulse (`RoomClock` ~2888) and the telegraph's 83 ms flash: REDUCED → steady.
  - `PopView` (PopLayer.kt): REDUCED → no rise, no flash or halo. The text shows, then fades out at the same time it
    does today.
  - Card lift tween and the heal-catch marker: unchanged. They're input feedback and information.
- [ ] **Docs.**
  - Guide 06 (fight screen): the effects level, and what REDUCED removes.
  - Guide 02: how to set the Game Mode for tests (`cmd game mode …`), and that measurements are taken in both modes.
  - Skills: one line each.
- [ ] **Verify.**
  - `./gradlew :android:app:testDebugUnitTest :android:app:assembleDebug`.
  - On the Fold5 (debug build is fine here), in a Ditto Office fight:
    - in performance mode Adam animates, the bars tween and TARGET! blinks;
    - in standard mode Adam is still, the bars jump and nothing blinks;
    - switching mode while in the background changes it on resume (Review Focus 2).
  - Screenshots of System Configuration in both modes.

### Task 2: Measuring tools and the diagnostic baseline (spec Decided 2; R2 §7.2/§7.5, R3 A0/A5/A6)

**Files:**
- Create `tools/perf/fold-fight.sh`, `tools/perf/measure.sh`, `tools/perf/play.sh`, `tools/perf/jank.pftxt`,
  `tools/perf/frames.sql` and `tools/perf/README.md`.
- Modify guide 02, §Android animation performance.

- [ ] **`jank.pftxt`.**
  - Start from `.agents/skills/android-profiler/recording/workflows/perfetto-trace-recording/references/example-configs/app_jank.pftxt`.
  - Set `atrace_apps: "com.ditto.runeraid"` and `duration_ms: 20000`.
  - Keep `sched`, `power/cpu_frequency`, `cpu_idle` and FrameTimeline.
- [ ] **`fold-fight.sh`.** Restarts the Mac test host from Global Constraints and waits (≤ 120 s) for `room 1 started`
  in `build/perf/host.log`.
- [ ] **`measure.sh <label> <seconds> [trace]`.**
  - Before the window: install state, `cmd package compile -m speed-profile -f`, `cmd game mode` (print it), thermal
    status and active refresh rate.
  - Reset gfxinfo. Then either sleep, or record with `record_android_trace`. Download it and `trace_processor` from
    `https://raw.githubusercontent.com/google/perfetto/main/tools/` into `build/perf/tools/` if missing.
  - Save `build/perf/gfx-<label>.txt`.
  - Print: total frames, janky % and janky per minute, 50/90/99th percentiles, Slow UI thread, deadline missed.
  - `ANDROID_SERIAL` defaults to the Fold5.
- [ ] **`play.sh <seconds>`.** Scripted real play: every 2 s, `input swipe` from a hand card to the monster panel
  (250 ms), cycling the four cards. Coordinates come from the layout on the inner screen; print them so they can be
  checked against a screenshot.
- [ ] **`frames.sql`.**
  - Find the app's main thread through `thread.tid = process.pid`, or the upid of the `RenderThread` with
    `Compose:recompose` slices. The process name can be missing.
  - Per drawn frame:
    - main-thread Running ms (from `thread_state`, not wall time) and p99;
    - RenderThread `DrawFrames`/`Drawing` ms;
    - draw ops (`%Op` slices ÷ `Drawing` count);
    - `saveLayer` slices per frame by size;
    - share of full-window `Drawing` rects.
  - `actual_frame_timeline_slice` by `jank_type`, with App Deadline Missed as its own %.
  - Main-thread and RenderThread CPU index and frequency band for late frames against good ones.
  - Cold frames: frames after more than 30 ms idle, at the floor frequency, with their p90 latency.
  - `Compose:recompose` count and total ms per second.
  - Reviewer 2's queries in `reviews/rev2/` are worked examples.
- [ ] **Diagnostic hour.** Throwaway; revert after; record every result in the ledger.
  1. Release on the Fold5 in **standard** and in **performance** mode: `measure.sh` idle, and idle and real play
     traced. Do the CPU frequency bands and the share of cold frames differ by mode?
  2. Are the system's frame-time hints reaching our threads? Look for `PerformanceHint`/ADPF slices or `uclamp` on our
     main thread and RenderThread in the trace, and `dumpsys performance_hint` if present.
     - If they're absent and performance mode doesn't raise clocks, ledger a Ruling on whether to add our own
       `PerformanceHintManager` session for the main thread and RenderThread (target 8.3 ms, reporting the actual
       duration per frame). Add it as a step in Task 6 if the data says it would help. It's API 31+.
  3. Confirm R3-S1: in a throwaway build, toggle only `graphicsLayer { alpha }` on Adam each 500 ms in an otherwise
     idle screen (`--es effects reduced`), and read the `Drawing` rect. Then toggle a `drawBehind` color instead. Ledger
     whether property-only changes repaint less than the full window.
- [ ] **Baseline.**
  - Gates G1–G7 measured on the current code, in both modes, idle and real play.
  - Median of 3 untraced windows, plus one traced window each.
  - A table in the ledger and in guide 02.
  - Expected: G1 fails in performance mode. Standard mode with reduced effects is better, but measure it, don't assume.

### Task 3: `TableClient` reuses unchanged data (R1#5/#30, R1-A3, R3-S5/M3)

**Files:** `android/net/src/main/kotlin/com/ditto/runeraid/net/TableClient.kt` (`onState` ~761–816, `popChanges`, `pop`
~818, getters `me`/`teammates` ~140); tests in `android/net/src/test/kotlin/...` (new `TableClientSharingTest.kt`; follow
how existing `android/net` tests build a `TableClient` or extract the pure part into a testable function).

- [ ] **Tests first:**
  - Two identical State messages give the same instances (`===`) for `raid.monsters`, `raid.heroes`, each
    `MonsterView`/`HeroView`, and `teammates`.
  - When one monster's HP changes, only that `MonsterView` and the monsters list are new; heroes stay `===`.
  - Expired pops (older than 2000 ms) are pruned on every State, not only when a new pop arrives.
  - One State produces exactly one `_state` emission, with the pops included.

  Run `./gradlew :android:net:test`: watch them fail, then pass.
- [ ] **Implement:**
  - Structural sharing in `onState`.
  - `me` and `teammates` computed once per `RaidView` (vals).
  - One `_state.update` per State, carrying the pops and the raid.
- [ ] **Stability config** (`android/app/compose-stability.conf` + `composeCompiler { stabilityConfigurationFiles }`).
  - List only flat `android/net` classes without collections. Check each one's fields first: e.g.
    `TableClient.MonsterView`, `HeroView`, `Pop`, `PopTarget` and its subclasses, `LootView`.
  - Never `UiState` or `RaidView`.

### Task 4: One fight clock, read only where it's drawn (R1#1/#9/#10/#11/#12/#13, R1-A6/A7, R3-S4/L1)

**Files:** create `android/app/.../FightClock.kt`; modify `MainActivity.kt`:
- `BattleContent` ~802–804;
- `PowerBar` ~2226, and its caller ~1275;
- the hand affordability ~1310;
- `TelegraphBanner` ~2904–3077;
- `TileTelegraph` ~1131;
- `RoomClock` ~2886;
- `TargetTag` ~3106;
- the HP bars ~1734, ~1796, ~1976.

- [ ] **The clock.** `@Composable fun rememberFightClock(): State<Long>`. One loop per screen: `withFrameMillis` every
  50 ms, i.e. a frame-aligned 50 ms step, so readers wake in phase. Delete `now` from `BattleContent`.
- [ ] **Readers read only what they show, at their exact cadence:**
  - **Room clock:** `derivedStateOf { clock.value / 1000 }`. ENRAGED pulse: a `derivedStateOf { (clock.value / 333) % 2 }`
    read in `graphicsLayer { alpha }`.
  - **TARGET!** blink: a 333 ms toggle read in `graphicsLayer`/`drawBehind` in its own layer.
  - **Telegraph countdown:**
    - The text is a fixed-width leaf (`widthIn(min = width of "9.9s")`) that recomposes on tenths.
    - The sweep and the 83 ms last-second flash are drawn in `drawBehind`, reading the clock.
    - Replace `BoxWithConstraints` and `rememberTextMeasurer` with a `Layout`.
    - `TextStyle`s become top-level vals.
    - Format the tenths by hand: no `String.format`, and also not in `roomClockText`.
  - **Backdrop monster tiles:** get `winding: Boolean`, not `msLeft`.
  - **Power:**
    - The read sits inside `PowerBar`, which takes `() -> Double`.
    - The pips are one row of fixed-size fills, each with `graphicsLayer { scaleX = fill; transformOrigin =
      TransformOrigin(0f, .5f) }`.
    - The "n / max" text via `derivedStateOf { value.toInt() }`.
    - The refill flash via `derivedStateOf { clock - at < 2500 }`.
    - Hand affordability via `remember(hand) { derivedStateOf { … } }`, read per card.
  - **HP bars:** fixed-size fills scaled in `graphicsLayer { scaleX = hp.value }` (R3-M5).
    - The pill bar: the parent clips to `RoundedCornerShape(50)`, and a square-ended fill is scaled.
    - The list bar keeps its 1 dp inset and border.
    - The You card bar's colour switch stays driven by `me.hpFraction`.
  - REDUCED keeps the Task 1 behaviour: steady blinks, snapped bars, step power.
- [ ] **Verify.**
  - Unit tests and assemble.
  - Release on the Fold5, performance mode: `measure.sh` traced real play plus `frames.sql`. Expected: `Compose:recompose`
    total ms per second down by more than half from the baseline.
  - A screen recording (not measured) of the clock, the power refill, the last-second flash and ENRAGED, compared with
    a baseline recording: same cadence.

### Task 5: The fight reads state through a reader; panels skip; callbacks never go stale (R1#2/#3/#4/#6/#7/#18/#19/#20, R1-A1/A2/A4/A5/A8/A9, R3-S6/M1/M8)

**Files:** `MainActivity.kt` (`Content` ~320–340, `PlayerScreen`, `Battle`, `BattleContent` ~757–1400, `RoomHeader`, the
hub ping ~468–572), `FightViews.kt`, `DeathViews.kt` (`BeltPotion`), `BotMode.kt`, `MonsterAnimationArt.kt` (signature).

- [ ] **The reader.**
  - `Battle(state: State<UiState>, …)`.
  - The `BattleContent` body reads only layout values.
  - Top-level panels: header, Message card, monster panel, party column, hand, belt, You card, bot finger. Each
    selects its own inputs with `remember(state) { derivedStateOf { … } }`, or `computedStateOf` if this Compose version
    has it (check the BOM's runtime version first).
  - `selected` and `selectedBelt` stay `rememberSaveable` in `BattleContent` (R3-L1).
- [ ] **Callbacks.**
  - A remembered `FightInputs` holder, updated in `SideEffect` or `rememberUpdatedState`, carries `raid`, `mates`,
    `selectedCard` and `selectedBelt`.
  - `monsterUnder`, `heroUnder`, `drop`, `tapHero` and `release` read the holder at event time, and are created once.
  - Add a test or a scripted check for Review Focus 1.
- [ ] **Ping and connection.** The hub state is no longer collected at the root for the fight. A `PingText` leaf collects
  `hub.state.map { …rttMs }.distinctUntilChanged()`; `connected` gets its own distinct flow. The same for the arena hub.
- [ ] **Small fixes.**
  - `receivedAtMs: () -> Long` into `MonsterTile` and `AnimatedMonsterArt`.
  - Layout frames go in a plain remembered holder of `LayoutCoordinates` (no snapshot state). Compute bounds at
    drop or finger time, or use `onLayoutRectChanged` throttled. This replaces the ~20 `onGloballyPositioned` state
    writes.
  - Remove the backwards writes: `bossArtPx` becomes a custom `Layout` sizing the other monsters from the boss's
    measured height; `PlayingCardFace.sizeDp` becomes a frame scale computed in draw or layout.
  - `BeltPotion` `zIndex` via `derivedStateOf`.
- [ ] **Bot mode.**
  - The frame clock lives inside the bot finger overlay.
  - The finger is a small dot moved by `graphicsLayer { translationX/Y }` (not the full-screen Canvas at
    `BotMode.kt:105`).
  - Dragged cards get a `botDragProvider` read in `Modifier.offset { }`.
  - `lifted` and `pressed` via `derivedStateOf`.
  - No `frameNow` read in `BattleContent`.
- [ ] **Verify.**
  - Unit tests and assemble.
  - Composition tracing: add `androidx.compose.runtime:runtime-tracing` to the release perf build. If the trace doesn't
    name the composables, use Layout Inspector recomposition counts on a debug build instead.
  - Expected: no `BattleContent` or `PlayerScreen` recomposition on an idle State, and in bot mode none per frame.
  - `measure.sh` traced plus `frames.sql`: G3 met or close.

### Task 6: Cheap frames at the floor clock: property-only motion, cached chrome, no every-frame saveLayers, Adam by State (R2 §7.3/§7.4/§7.6, R3-S1/M4/L1, R1#16/#17/#24, R1-A10/A11)

**Files:** `MainActivity.kt` (`FramePanel` ~1818, belt slots ~1228, alphas ~1209/1299/2107/2138/2142, `WarnTriangle`
~3081), `PopLayer.kt` ~64–65, `DeathViews.kt` (`heroLifeFilter`, `HeroLifeOverlay`, `PixelSkull`), `FightViews.kt`
(card glow), `MonsterAnimationArt.kt`, `android/net/.../MonsterAnimation.kt` with tests in `android/net/src/test`.

- [ ] **Remove the every-frame saveLayers.**
  - Belt slots: pass the alpha into `FramePanel`'s `drawImage` instead of `.alpha(0.4f)`.
  - `CompositingStrategy.ModulateAlpha` on the other alpha layers listed.
  - `heroLifeFilter`: a top-level `Paint`, a cached modifier, and no `saveLayer` where `graphicsLayer { colorFilter }`
    or `RenderEffect` does the same. `HeroLifeOverlay`'s sweep in `drawBehind`.
  - `FramePanel` slice rects and the `WarnTriangle` path in `drawWithCache`; `PixelSkull` cached; the card glow in
    `drawWithCache`.
- [ ] **Cached static chrome.**
  - `CompositingStrategy.Offscreen` on the busy static subtrees: party cards, the Message card frame, the header frame,
    the monster backdrop with its gradient, and hand cards at rest (padded for the gem and tag).
  - Never on a full-screen layer, and never with alpha.
  - Log the texture memory (`dumpsys gfxinfo` "Total GPU memory") before and after.
  - Check Review Focus 5 for stale content.
- [ ] **Adam.**
  - **Tests first** for `MonsterAnimator.msUntilNextChange(nowMs): Long` against `frameAt` across: idle cell
    boundaries, including the 3250 ms cell; WARP with beats (Always Rock); LOOP; the RELEASE end; frozen (∞).
  - `observe()` is driven by State changes (`LaunchedEffect` keyed on ability, abilityMs, frozen and receivedAtMs).
    The pose loop sleeps exactly `msUntilNextChange`, then `withFrameNanos`, and restarts on a new State.
  - The pose is drawn by a child layer holding the sheet, moved by `graphicsLayer { translationX/Y }` to the cell, with
    the parent clipping. A pose change is then property-only; a clip change, once per clip, is a content change.
  - REDUCED: no loop (Task 1).
- [ ] **Hint session** (only if Task 2 ruled for it): a `PerformanceHintManager` session for the main thread and
  RenderThread tids, target 8.33 ms on the inner screen (from the display's refresh rate), reporting each frame's
  actual work duration from `Choreographer` and frame metrics. API 31+, performance mode only.
- [ ] **Verify.** Release on the Fold5, performance mode, real play: traced `frames.sql` meets G4, G5, G6 and G7, then
  the untraced G1 and G2. If any gate is still red, use systematic-debugging on the trace before changing more, and
  ledger the finding.

### Task 7: The other screens (R1#26/#27/#28/#29/#31/#32, R1-A12, R3-M7)

**Files:** `MainActivity.kt`:
- `RoomResultsScreen` ~1413: the 100 ms `now`, bot `frameNow`, stats and stars;
- `CatchOverlay` ~2215;
- `ArenaScreen` ~2457;
- `LobbyScreen` ~2713;
- the System Configuration call ~624;
- the `ClassPortraitPicker` LazyRow ~683.

`StatsScreens.kt` ~156.

- [ ] **Clocks inside leaves.**
  - Each clock sits inside the leaf that shows it, waking on whole-second boundaries where the display is whole
    seconds: results "n s", Arena countdown (only in `Phase.Countdown`), lobby dots.
  - The results screen reads state through a reader, as in Task 5; the bot finger as in Task 5.
  - `CatchOverlay`'s marker via `offset { }` or a Canvas, like `HealCatchBar`.
  - System Configuration gets only the fields it shows.
  - LazyRow `key` and `contentType`.
  - The prefs read in `produceState` on IO.
  - Reduced effects apply here too.
- [ ] **Verify.** Measure the results screen (between rooms of a Normal run, with `RR_DITTO_OFFICE` unset) and an Arena
  match (Fold5 against the Pixel or emulator, `--es arena create|join`): janky ≤ 5 %.

### Task 8: Pattern for future effects (spec Decided 6; R2 §5, R3-S3/A4)

**Files:** create `android/app/.../FxTimeline.kt` and `android/app/.../Fx.kt`; test `android/app/src/test/.../FxTimelineTest.kt`; modify guide 06 and AGENTS.md.

- [ ] **Tests first:** `FxTimeline`.
  - `add(effect, atMs)`.
  - `active(nowMs)` returns (effect, progress 0..1): progress 0 at start and 0.5 at half; gone after its duration.
  - `prune` keeps the order.
  - `isEmpty` once all have expired.
- [ ] **`Fx.kt` helpers.**
  - A composable that runs a frame clock only while its timeline is non-empty, and animates its children only through
    `graphicsLayer` properties (`ModulateAlpha`).
  - A small sized Canvas variant for true particles.
  - Both return nothing at `EffectsLevel.REDUCED`, unless the effect carries information.
  - `PopLayer` is not migrated: it already follows this pattern.
- [ ] **Docs.**
  - Guide 06 gains "Adding an effect on Android": property-only, own small layer, respects the effects level, measured
    with `tools/perf` in both Game Modes.
  - AGENTS.md gains one line: new Android animations follow that section and are measured before they're done.
- [ ] **Headroom gate (G8).**
  - A throwaway debug flag adds 8 looping `Fx` sparkles over the monster panel, or 2 ms of main-thread busy work per
    frame.
  - Real play in performance mode stays ≤ 5 %.
  - Ledger it, then remove the flag.

### Task 9: Full check and devices

- [ ] **Builds and tests.**
  - `tools/build-all.sh` 12 × PASS.
  - `./gradlew :shared:simulate` 18/18.
  - `:android:net:test` and `:android:app:testDebugUnitTest` green.
  - `tools/rrnet-view-tests.sh` green (iOS untouched, as proof).
- [ ] **Fold5 release, the full gate table in both Game Modes:**
  - inner: idle and real play;
  - cover: real play;
  - bot mode: smooth, no per-frame recomposition.

  Pixel 10a the same at its active refresh rate if it's unlocked; otherwise write "not measured: locked". Before and
  after tables in guide 02 and `docs/STATUS.md`.
- [ ] **Run on the physical iPad host.** Normal, through the Treasure room, with the Fold5 as a human in performance mode
  and the iPhone 14 as a bot.
  - Screenshots: fight, results, treasure, System Configuration GAME MODE row.
  - Then one room in standard mode (reduced).
- [ ] **Restore.**
  - The debug APK back on the Fold5, and on the Pixel if touched.
  - The Game Mode as found.
  - Fold state 3; prefs untouched; `stay_on_while_plugged_in` 0.
  - The iPad host with only `RR_HOST_CODE=LABX`.
  - The Mac test hosts stopped.
