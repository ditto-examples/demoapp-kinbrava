# Android performance: Game Mode support, and screens that redraw only what changes

Status: approved by the user in conversation, 2026-11-22.
- First version: "yes write up a plan".
- Revised after three adversarial reviews, and after the user asked for Game Mode support first: "put in proper game
  mode support … find out which mode the phone is in and if it's not in game mode we know performance is going to tank
  so we can do things like not even animate … add into the plan enabling this before we do any kind of tests".

Reviews: `.superpowers/sdd/2026-11-22-android-fight-performance/reviews/`. Git-ignored, so they're kept with today's
traces and queries.
- `review-1-recomposition.md`: every Compose component.
- `review-2-rendering.md`: the frame pipeline, from the traces.
- `review-3-dataflow-plan.md`: network to pixels, and the plan's soundness.

## Why

"I want to do more animations and effects in the future so if we are already having problems this isn't good."
"the Samsung phone has a very powerful processor in it and this is a simple game it should be able to handle this kind
of app without issues."

The Fold5 inner screen (120 Hz) fails the 5 % janky-frame budget in a human-played Ditto Office fight:
- gfxinfo, untraced: 14–15 %.
- The 60 Hz cover screen passes at 1–2 %.

## What we know (trace 2026-11-22: Fold5 inner, release build, idle human, Adam fight; plus three reviews)

1. **The app is not declared a game.** Android doesn't treat it as one: `cmd game list-modes com.ditto.runeraid` says
   "not of game type". There's no Game Mode support and no `GameManager` use. None of the installed or catalog Android
   skills covers Game Mode or the Performance Hint API (`android skills find` for game, performance, adpf, hint). We go
   by developer.android.com.
2. **CPU clock scaling amplifies everything.** The screen works in bursts, so the Fold5 parks the CPU at its floor:
   - The mid cores sit at 1286 MHz 56–65 % of the time.
   - At the floor, 65 % of frames are late; at 2.8 GHz, 3 %.
   - Frames after more than 30 ms idle are late 80 % of the time.
   - This is why bot mode, which draws every frame, measured 0 %.
   - Drawing *less often* makes the remaining frames colder. Each frame must be cheap enough at the floor clock.
3. **The RenderThread is the bigger half.**
   - 189 of 304 late frames are mostly RenderThread time; 115 are mostly main-thread time.
   - The RenderThread spends about 4.1 ms per frame:
     - about 124 draw ops replayed each frame;
     - 4 offscreen `saveLayer`s every frame (`.alpha(0.4f)` on the empty belt slots, `MainActivity.kt:1228`);
     - an 820×929 alpha `saveLayer` in a third of frames;
     - about 1.4 ms of fixed buffer and swap cost.
   - Bitmaps and texture uploads are not the problem.
4. **Every app frame repaints the whole 1812×2176 window.**
   - The first version of this spec cited a 1812×80 frame as proof that partial repaint works. That frame was SystemUI,
     not us.
   - In Compose 1.12.1, any *content* change inside a layer re-records the root view (text, `drawBehind`, Canvas,
     Adam's pose). See `GraphicsLayerOwnerLayer.invalidate` → `ownerView.invalidate()`.
   - Only *property* changes skip that re-record: alpha, translation, scale.
   - So "a layer per panel" alone doesn't shrink repaints. Ticking visuals must become property animations, and busy
     static chrome must be cached as offscreen textures.
5. **The main thread rebuilds far too much** (~3.5 ms per drawn frame, ~34 full recompositions a second):
   - `BattleContent`'s 50 ms `now` (`MainActivity.kt:802`) recomposes the whole fight 20 times a second.
   - The whole `UiState` is passed by value from the root (`:325`). Each State (10 Hz) re-runs the whole fight body.
   - `TableClient.onState` (`TableClient.kt:761`) builds new lists and views every State, so nothing can skip.
   - Inline callbacks capture `raid` and `mates`.
   - `receivedAtMs` is a `MonsterTile` parameter.
   - The hub ping is collected at the root (`:326`).
   - HP bars tween via `fillMaxWidth(hp)` in composition.
   - The warning banner re-measures with `BoxWithConstraints` and `String.format` every tick.
   - The TARGET! tag blinks outside a layer.
   - About 20 `onGloballyPositioned` callbacks write snapshot state every layout.
   - Two backwards writes: `bossArtPx` and the card `sizeDp`.
   - `heroLifeFilter` allocates a `Paint` and draws through a `saveLayer`.
   - Bot mode recomposes the whole fight every frame (`frameNow`, `:832`).
   - Adam's loop wakes on every vsync (`MonsterAnimationArt.kt:147`).
6. **Other screens have the same patterns:**
   - the results screen: 100 ms clock, plus a per-frame bot finger;
   - Arena: 100 ms;
   - the lobby: 500 ms;
   - System Configuration: recomposes at the State rate while open.
7. **Players see less than gfxinfo says.**
   - SurfaceFlinger counts 3 % of frames presented late. The rest of gfxinfo's figure is latency hidden by triple
     buffering.
   - gfxinfo swings 15–30 % between windows. Gates must use repeated untraced windows plus SurfaceFlinger's
     App Deadline Missed.
8. **Things already right, to copy:**
   - `PopView`: all motion via `graphicsLayer`. It stays as is.
   - `CastableCard` drag: `offset { }` with `derivedStateOf`.
   - `HealCatchBar`: the marker drawn in the draw phase.
   - `AnimatedMonsterArt`: the pose is read only in draw.
   - Threads are fine: stream decoding, logging and state building run on `Dispatchers.Default`.

## Decided

1. **Game Mode support, first, before any measurement (user).**
   - Declare the app a game: `android:appCategory="game"`.
   - Ship a `game_mode_config` that supports the performance and battery modes and opts out of OEM downscaling and FPS
     override.
   - Read `GameManager.getGameMode()` (API 31+) at start and on every resume.
   - Tell the system when the app is loading: `GameManager.setGameState` (API 33+).
   - **Effects follow the mode.** Performance mode gets full effects. Any other mode gets reduced effects: standard,
     battery, unsupported, or Android < 12.
   - Reduced effects means no decorative motion, but every piece of information still shows:
     - monsters show their still sprite (no clips);
     - HP and power bars jump instead of tweening;
     - blinks (TARGET!, ENRAGED!, the countdown's last-second flash) hold steady;
     - floating numbers appear and fade without the rise and flash;
     - countdown text, numbers and the warning card stay.
   - System Configuration shows the current Game Mode and how to change it: Samsung Game Booster, or Pixel's Game
     Dashboard.
   - System Configuration also has an **Effects: Auto / Full / Reduced** setting, saved, so a demo phone can be forced.
     Auto follows the mode. A test-run switch (`--es effects auto|full|reduced`) overrides it for one launch.
   - (My call: the override is for demos and A/B measurement. The user's rule is the Auto default.)
2. **Measure before and after with Game Mode in place**, on the Fold5, in performance mode (full effects) and standard
   mode (reduced). A first diagnostic hour answers three questions:
   - Do frames at the floor clock dominate?
   - Do property-only changes repaint less than the full window?
   - Do the system's frame-time hints (`PerformanceHintManager`) reach our threads in each mode?
3. **Make each frame cheap enough at the floor clock:**
   - ticking visuals become property animations: bar fills scale, Adam's cell is chosen by translation, blinks change
     alpha;
   - busy static chrome is cached with `CompositingStrategy.Offscreen`;
   - the every-frame `saveLayer`s are removed.
4. **Stop rebuilding:**
   - `TableClient` reuses unchanged view objects and lists, and emits once per State.
   - The fight reads state through a `State<UiState>` reader. Each panel selects its own inputs.
   - Callbacks read the latest values through `rememberUpdatedState`. Never `remember(client)`: that would freeze stale
     targets.
   - One fight clock, read only where it's drawn, through `derivedStateOf` at today's exact cadences.
   - Layout frames are kept in a plain holder, not snapshot state.
   - The backwards writes are removed.
   - Bot-mode motion is read in layout and draw lambdas.
   - Adam's `observe()` is driven by State, and his loop sleeps exactly until the next pose change.
5. **Every screen, not only the fight:** the results screen, Arena, the lobby and System Configuration get the same
   treatment.
6. **Future effects:**
   - A tested `FxTimeline` (what's alive, its progress).
   - Each effect is a small composable animated only through `graphicsLayer` properties (`ModulateAlpha`, no
     saveLayer). A small Canvas is used only for real particles.
   - No full-screen effects canvas. `PopLayer` stays as is: it is already right.
   - Effects respect the effects level.
   - A guide section and an AGENTS.md rule.
   - A headroom gate: the fight must stay within budget with a synthetic extra load.

## Goals and gates

Measured on release APKs signed with the debug key. Compile after install with `cmd package compile -m speed-profile -f`.
Record thermal state and the active refresh rate.

- **Primary.** gfxinfo janky ≤ 5 %, as the median of 3 untraced 30 s windows. Fold5 inner at 120 Hz, in:
  - a scripted real-play window (a card dragged and cast every ~2 s);
  - an idle window.
  - Both in performance mode (full effects) and standard mode (reduced effects).
  - Report janky frames per minute too.
- **User-visible.** SurfaceFlinger "App Deadline Missed" ≤ 2 % of frames.
- **Trace, 20 s, real play, performance mode:**
  - main-thread *Running* ≤ 2.0 ms per drawn frame (p99 ≤ 4 ms);
  - RenderThread ≤ 3.0 ms per frame;
  - ≤ 60 draw ops per frame;
  - no `saveLayer` on every frame;
  - no `BattleContent` recomposition on an idle State, if composition tracing names it.
- **Cold frames.** Frames at the floor clock after more than 30 ms idle: p90 latency ≤ 7.5 ms.
- **Headroom.** The real-play window with a synthetic extra load (+2 ms main-thread busy work per frame, or 8 extra
  animated layers) stays ≤ 5 % in performance mode.
- **Other screens.** Fold5 cover ≤ 5 %. Pixel 10a ≤ 5 % at its active refresh rate, if it's unlocked. The results screen
  and an Arena match: measured and ≤ 5 %.
- **No visible change in full effects:**
  - same layout, art, text and timings: power refill, the 83 ms flash, the 333 ms pulses, HP tween easing, Adam's
    clips including the hit clip, pops;
  - casts land on the current target.

## Non-goals and anti-goals

- **Not changed:**
  - game rules, protocol, the host, iOS behaviour;
  - the frame rate or refresh rate, which we don't cap or lower to hide jank.
- **Not measured:** debug builds.
- **Failures, even if the numbers pass:**
  - a countdown, the power bar or Adam stuttering, or a pose skipped in full effects;
  - reduced effects hiding information.

## Constraints

- **Android only.** iOS has no Game Mode. Low Power Mode is the nearest iOS equivalent; using it the same way is a
  possible follow-up, not part of this work.
- **Rules and protocol untouched.**
- **Hardware:**
  - finished work ends on the physical Fold5 (inner and cover), the Pixel 10a if unlocked, and a run against the
    physical iPad host;
  - devices are restored afterwards, including the Game Mode left as found: `cmd game mode standard`, or whatever was
    set.
- **No commits** unless the user asks.
