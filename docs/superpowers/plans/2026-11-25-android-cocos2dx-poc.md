# Android Cocos2d-x + C++ Ditto 1v1 POC plan

**Date:** 2026-11-25  
**Branch:** `android-cplusplus`  
**Status:** Complete on attached hardware (Stages 0–4, Stage 2 enhanced animations, Stage 5 qualification across Pixel 10a, Pixel Tablet, Galaxy Z Fold5 cover & inner, and Galaxy S20+ Android 13 / API 33, clean Maven consumer `003` re-verified 2026-11-27, and Deliverable 7 [POC recommendation](../../ditto-cpp-datastreams/poc-recommendation.md) written); user visual sign-off granted `2026-11-27`; low-end Pixel 6/6a gate deferred (`not verified on hardware`)  
**Continuation:** [Small context-safe next tasks](../../ditto-cpp-datastreams/next-tasks.md)

## Decision summary

Build a separate Android application under `android-cocos/`, leaving production behavior in
`android/app` and `android/net` unchanged. The only permitted current-app change is the inert,
test-only deterministic replay hook in Stage 0 (or an external harness if that is preferred).
Limit the POC to Arena 1v1, its result record, and an Arena leaderboard.

**The target is Android running C++.** Interoperability gates use unchanged Kotlin Android only.
Swift/SpriteKit is the visual and behavioral reference implementation, not a C++ interoperability
peer. Do not modify Apple code or require Apple devices for any gate.

The first architecture to test is **one C++ Ditto instance for documents, presence, and
Data Streams**, not two Ditto SDK instances:

- Kotlin supplies the Android application context, app-private persistence path, runtime
  permissions, lifecycle, license configuration, and safe-area/window information.
- Kotlin also owns the POC session coordinator and calls the existing shared Kotlin rules
  and Wire protobuf messages. This avoids porting combat rules or wire codecs into C++.
- C++ owns Ditto, Data Streams, and the Cocos2d-x renderer.
- JNI carries commands, complete envelope byte arrays, document JSON, and coarse render
  snapshots. It must never be a per-frame animation boundary.

A render-only deterministic Arena replay and a minimal raw-byte network smoke can proceed in
parallel. Full animation polish waits for the thin C++↔Kotlin match-and-record vertical slice and
then Android recovery, so the largest interoperability and lifecycle risks are retired first.

The merged `origin/main` baseline at `48093761bf96e9c45a51e2787b75ec2783b082f1` makes Arena
protocol 8 authoritative. Later Arena work must reuse the shared HLC/match-clock, `ArenaWitness`,
`ArenaEndRules`, repeated `ArenaKo`, and `arenaMatches` `ends.<playerId>` behavior: both phones
derive the same result from both heroes' ends, and neither decides a result alone.

The performance experiment always has three arms: existing Compose/Kotlin, Cocos with the
existing Kotlin Ditto/StreamHub control, and Cocos with C++ Ditto. Each runs both a parity
workload identical to today's Arena and a separately labelled enhanced-effects workload.
This prevents renderer, networking, and richer-animation changes from being mistaken for one
another.

## Research findings that change the approach

1. **The current C++ SDK source already has Android and document support.** In
   `~/Developer/ditto` on `main`:
   - `sdks/cpp/src/DittoConfig.cpp` has `set_android_context()` and
     `set_persistence_directory()`;
   - `sdks/cpp/src/Ditto.cpp` initializes Android transports, resolves the Android files
     directory, and exposes missing-permission handling;
   - `sdks/cpp/src/store/Store.cpp` implements DQL `execute()`;
   - `sdks/cpp/CMakeLists.txt` has Android ABI build paths, and `sdks/cpp/AGENTS.md`
     documents `make -j build-cpp-android`;
   - `sdks/kotlin/api/ditto-cpp/` packages the C++ SDK as an AAR with Prefab, and
     `sdks/kotlin/examples/ditto-cpp-test/` already demonstrates Kotlin supplying an
     app-private path and Android context to C++ DQL.

   Therefore C++ DQL plus an app-private directory is the first document spike. Android
   app-specific internal storage requires no storage permission. Bluetooth/local-network
   runtime permissions and lifecycle still belong to Kotlin. `Ditto::open()` with an
   Android context must run on the main thread (or another JVM-attached thread with the
   correct class loader), because the Android transport initialization resolves SDK classes
   through JNI.

2. **PR #28796 is not the complete Data Streams feature.** It is the first PR in this
   stack:
   - [#28796](https://github.com/getditto/ditto/pull/28796): endpoint and topic binding;
   - [#28827](https://github.com/getditto/ditto/pull/28827): connections and candidates;
   - [#28829](https://github.com/getditto/ditto/pull/28829): messaging, send tracking, and
     closure;
   - [#28830](https://github.com/getditto/ditto/pull/28830): guide, example, and changelog.

   Pin the full stack at #28830 head `201d6ef7f3876e4776f8f94cb784f9986b3792d2` for the
   first POC. Record a newer reviewed SHA explicitly if the stack changes. Review the whole
   stacked diff: the first PR also carries store-deletion/encryption-open changes, so it is
   not an isolated Data-Streams-only patch.

3. **The draft is not Android- or device-qualified.** Its own descriptions report macOS
   unit/integration tests, C++ process echoes, basic C++/Rust interoperability, and ASAN.
   They explicitly do not establish Android builds, real-device behavior, mixed C++/Kotlin
   Android interoperability, stress/soak behavior, full CI, or performance. These are POC test
   gates, not assumed capabilities.

4. **The visual reference needs a precise definition.** The Apple Arena player is SwiftUI;
   SpriteKit is used by the Apple host's Raid scene. The POC should preserve the Apple
   Arena layout and assets while borrowing the SpriteKit scene's motion language: pooled
   damage numbers, hit flashes, reticles, easing, banners, and responsive impact feedback.

5. **Cocos2d-x itself is a project risk.** The official latest tag is 4.0 from 2019; the
   `v4` branch head is `7a5282a301a13e467bdcc3466d3cd3883862aadf` from 2024-11-20, and
   the official README steers new users to Cocos Creator. Use official Cocos2d-x v4 for the
   first spike, but stop if modern Android support requires substantial engine surgery.
   Axmol is an actively maintained C++ fork and is the fallback engine evaluation, not a
   silent substitution.

6. **Independent adversarial review permits spikes, not full implementation yet.** The reviewer
   could not disprove the single-C++-Ditto architecture, but rejected uncontrolled performance
   comparisons, renderer polish before mixed-SDK interoperability, blocking DQL on the session
   executor, missing stream-generation/overflow rules, selective relay subscriptions, and
   unspecified persistent identity. Those corrections are mandatory gates below, not optional
   hardening.

## Goals and non-goals

### Goals

- Reuse the approved portraits, card art/frames, Arena backdrops, UI panels, palette, and
  Pixelify Sans font.
- Preserve the current responsive, one-column Arena duel layout and drag/tap casting.
- Deliver polished, deterministic presentation: card anticipation, cast travel, impact,
  damage/heal numbers, HP easing, weakness/shield feedback, KO, and result transitions.
- Play C++ Android against the existing unchanged Kotlin Android player without changing its
  protocol or rules.
- Create/join through `arenaMatches`, write `arenaResults`, and calculate the Arena
  leaderboard from the existing record rules.
- Establish reproducible evidence for rendering performance and C++ Data Streams quality.

### Non-goals

- Raid, an Android host, 2v2, claims UI/prize scanning, the mesh graph, settings UI, audio, or
  a production migration. Whole-collection record subscriptions still include `claims` for relay.
- New artwork generation, new game rules, new stream messages, or a protocol version bump.
- A second C++ implementation of `ArenaHero`, balance, card text, or leaderboard rules.
- C++↔Swift interoperability, Apple code changes, or any Apple-device test requirement.
- A production recommendation based on emulator results.

## Proposed architecture

```text
Kotlin Android shell
  Application / Activity
    app context, filesDir, permissions, lifecycle, license, window/safe areas
  PocArenaController (new)
    rules/session executor: all ArenaHero access, match state, Wire encode/decode
    separate I/O executor: blocking DQL and record reads/writes
    independent candidate + ping/pong handling; completed I/O posts back to session
    shared/: Balance, ArenaHero, ArenaRules, ArenaBot, RecordDocs, Leaderboard
    shared/proto/: existing Wire Envelope encode/decode
                         │ JNI: coarse calls and owned copies only
                         ▼
C++ native layer
  NativeDittoFacade
    one Ditto instance
    DQL store + observers/subscriptions + presence
    generation-scoped rr_ctrl reliable and rr_live unreliable Data Streams
  Native render bridge
    immutable snapshots + deduplicated presentation events
  Cocos2d-x scene graph
    layout, sprites, text, input, animation, interpolation, effects
```

### Boundary rules

- **One Ditto instance and one persistence directory.** Never open the same directory from
  C++ and Kotlin simultaneously. The C++ guide explicitly says a directory cannot be opened
  by two Ditto instances at once.
- **Arm C must not depend on `android/net`.** It would bring in the Kotlin Ditto SDK, creating
  a second Ditto peer and sharing process-global Android transport state with C++. Arm C depends
  on `:shared` plus `:android:proto` (the existing Wire re-export), not `android/net`. Arm B is
  a separate Kotlin-network control variant and may use `android/net`; arms B and C are never
  combined in one APK/process. `ArenaDuelLayout` currently lives in `android/net`, so the POC
  Kotlin shell may carry a small pure presentation twin only with golden parity tests; use a
  test-only `android/net` dependency to compare every layout case. Do not link its Ditto code
  into arm C or create a third layout implementation in C++.
- **Do not add C++ protobuf for the first POC.** Data Streams carry opaque bytes. Kotlin's
  existing generated Wire messages decode and encode those bytes. This preserves
  `proto/runeraid/v1/messages.proto` as the only schema and removes another new native
  dependency.
- **No game rules in C++.** Kotlin creates casts, applies incoming hits, ticks power,
  determines KO/results, builds record documents, and ranks records. Every `ArenaHero` call,
  including the mutating `view()`, is confined to the serial rules/session executor.
- **One clock contract.** Current Arena timing uses `SystemClock.elapsedRealtime()`. Pass
  Android timestamps with events/snapshots or use an explicitly mapped `CLOCK_BOOTTIME`; never
  compare a C++ `steady_clock` value directly with an Android timestamp. Test deep sleep,
  backgrounding, poison, weakness, and match timeout across the boundary.
- **Stable identity outside Ditto.** Persist a 16-byte player ID, hero UUID, four-character
  device code, event label, and bot state before Ditto starts. Do not substitute the Ditto peer
  key for player/hero identity. Either extract Ditto-free identity helpers into a neutral module
  or explicitly implement and test a minimal POC identity store; do not claim parity through
  silent duplication.
- **No rendering in Kotlin.** Cocos2d-x consumes snapshots and presentation events; it does
  not wait on Kotlin, DQL, or Data Streams while drawing a frame.
- **No per-frame JNI.** Expected crossings are user commands, roughly 10 Hz state, roughly
  15 Hz aim while dragging, casts/hits/pings, and document observer updates. Batch or
  conflate state where appropriate.
- **Callbacks only enqueue, with generations.** Ditto callbacks run on Ditto threads and may
  outlive `close()`. Every queued item carries match generation, stream generation, peer,
  topic, and owned bytes; stale generations are dropped. Callbacks capture weak/generation
  state, never an unowned facade pointer. Cocos applies immutable render state at a frame
  boundary.
- **Explicit queue overflow semantics.** Conflate unreliable state/aim to the newest value per
  stream and document observers to the latest snapshot. Never silently drop reliable control:
  overflow fails/closes the session and enters explicit recovery. Blocking DQL runs on a
  separate I/O executor; candidate handling and ping/pong remain independent of DQL and
  leaderboard work. Expensive hashing/ranking also runs off the rules/session executor.
- **Explicit native lifetime.** Retain pending connections, acceptors, and streams until their
  documented resolution/closure. Model `Idle → Connecting → Open → Closing → Backoff` per
  peer/topic and do not reconnect while the previous native topic remains reserved. Explicitly
  cancel store observers and sync subscriptions; destroying their handles is not cancellation
  at the pinned SHA.
- **JNI lifetime and text discipline.** Use the application context, cache class/method IDs
  during initialization, attach/detach native threads correctly, delete local references in
  loops, and use bounded global references. Convert Java strings through UTF-16 or Java UTF-8
  bytes rather than treating modified-UTF-8 `GetStringUTFChars` as ordinary JSON UTF-8. Test
  emoji/non-ASCII hero and event names, and use extended JNI checks where available.
- **Presentation is eventually reconciled.** Reliable control events drive effects once by
  message/event ID. Unreliable state updates reconcile HP, power, position, and phase.
  Animation never delays authoritative game rules or network acknowledgements.

### Separate app and shared inputs

- New module/root: `android-cocos/`, with its own application ID such as
  `com.ditto.runeraid.cocos` so it can coexist with the current app.
- Add only the new module to Gradle settings; do not modify current Android source sets apart
  from Stage 0's optional inert test-only replay hook.
- Package the canonical installed assets from `android/app/src/main/assets` and the
  canonical font through Gradle source-set inputs. Do not commit copied asset trees.
- Read the existing ignored Ditto configuration without copying or logging secrets.
- Pin Cocos2d-x, Ditto, NDK, CMake, and dependency revisions in
  `android-cocos/versions.manifest`; generated/native binaries stay under ignored build
  directories.
- Use a separate Ditto worktree for the PR stack so the existing `~/Developer/ditto`
  checkout and its unrelated untracked files are not disturbed.

## Implementation stages and exit gates

### Stage 0 — Controlled baseline, visual target, and reproducibility

- [x] Record the current Compose Arena on physical hardware using release builds: idle,
  scripted human/bot play (`rogue_mage_v1`), full and reduced effects, both Game Modes where
  supported. (Recorded on Pixel 10a, Pixel Tablet, Galaxy Z Fold5 cover & inner, and Galaxy S20+
  Android 13; Pixel 6/6a not yet attached.)
- [x] During renderer parity, identify the exact cast/hit/KO sequences from the existing Swift Arena
  and SpriteKit motion reference. Use existing source, assets, and captured evidence; do not change
  Apple code or require a new Apple-device capture. (`rogue_mage_v1` + `ArenaReplay.kt` +
  `CocosReplaySnapshot.kt`.)
- [x] Define one deterministic 1v1 replay with a fixed class pair, seed, casts, incoming
  aims, weakness hits, shield, heal, KO, and result. Include a worst-case effects window.
  (`rogue_mage_v1`; see `android-cocos/REPLAY.md` and shared golden tests.)
- [x] Add a test-only Compose replay driver/hook so arm A can execute exactly that replay.
  This is a narrowly scoped exception to leaving current source untouched: no production
  behavior or layout changes, and the hook is excluded or inert in normal runs. If even that
  exception is rejected, use an external input/replay harness; do not claim a controlled
  same-replay comparison without one.
- [x] Predeclare three benchmark arms and keep all three throughout the POC:

  | Arm | Renderer | Networking/session |
  | --- | --- | --- |
  | A | Existing Compose | Existing Kotlin implementation |
  | B | Cocos | Existing Kotlin Ditto/StreamHub control |
  | C | Cocos | C++ Ditto and new coordinator |

  Arms B and C are separate build variants. Never package or run both Ditto SDKs in either arm.

- [x] Define two workloads: **parity**, with identical current art/layout/timings/effects/
  inputs/network traffic; and **enhanced**, with the new animation set. Never compare C's
  enhanced workload with A's parity workload and call the difference a renderer improvement.
- [x] Create the version manifest and the Ditto issue-log index/template described below.
- [x] Record current device/Android/build/refresh/thermal/network metadata with every
  baseline result. (Recorded in `build/ditto-cpp-perf/*/windows.csv` via
  `tools/ditto-cpp/measure-arena-baseline.sh` and summarized in
  `docs/ditto-cpp-datastreams/stage1b-android-build.md`.)

**Exit:** the deterministic replay runs in arm A, a new Compose Arena baseline exists, and the
same replay/workload definitions are ready for arms B/C when built. No claim that Cocos is
faster is made before the later controlled comparison.

### Stage 1 — Toolchain spikes and early interoperability gate

#### 1A. Cocos2d-x Android shell

- [x] Bootstrap a minimal Cocos2d-x scene in `android-cocos/` with a modern pinned
  AGP/SDK/NDK/CMake toolchain.
- [x] Build `arm64-v8a` debug and release; verify every native dependency for 16 KB page
  alignment and test on a 16 KB environment where available. (Both APKs pass ELF and ZIP
  alignment checks. A cold-booted Android 17/API 37 arm64 `google_apis_ps16k` emulator reported
  `PAGE_SIZE=16384`; native load, DQL/restart, and both stream modes passed. See
  `docs/ditto-cpp-datastreams/stage1b-android-build.md`.)
- [x] Load one existing Arena backdrop, portrait, card, panel, and Pixelify Sans without
  copying assets into a second source tree.
- [x] Exercise touch, safe areas, rotation/fold recreation, background/foreground, and EGL
  context loss/restoration. (Emulator UI/correctness evidence; physical installation/launch passed.
  This is not a hardware performance or radio result.)

**Exit:** the static scene builds and runs on an emulator and installs/launches on physical
hardware. If official Cocos2d-x needs extensive modernization, review Axmol before
proceeding.

#### 1B. C++ Ditto Android smoke

- [x] Check out the complete stacked PR head in a separate worktree and build the C++ SDK
  for Android with `make -j build-cpp-android`. (All four ABIs; see
  `docs/ditto-cpp-datastreams/stage1b-android-build.md`.)
- [x] Compile a small public-header consumer and link it into the POC without internal
  Ditto headers. (Standalone public-header compile/link and POC integration passed.)
- [x] Open Ditto on the Android main thread with application context and a fixed app-private
  persistence subdirectory; enable `ngn_data_streams_enabled=true`, leave
  `ngn_sync_enabled` at its default, set the offline license, and start sync. Verify that omitting the
  startup flag or sync start fails clearly, and document the class-loader/thread behavior.
- [x] Execute a parameterized DQL insert/upsert, select it back, close, relaunch using the
  same directory, and read it again. Register an observer and verify updates arrive off the
  render thread. (Final patched-AAR physical write/restart verification passed on Pixel 6a,
  Pixel Tablet, Pixel 10, Pixel 10a, and Galaxy Z Fold5.)
- [x] Run the raw-byte reliable and unreliable echo example/tests, first locally and then
  between two Android targets. Do not interpret expected unreliable loss as an SDK defect.
  (Final physical runs: Pixel Tablet server with Fold5 reliable client and Pixel 10a
  unreliable client; five echoes each.)
- [x] Validate the clean generated-Maven consumer's dependency graph, native compile/link/loading,
  DQL/restart/configuration smoke, and static 16 KB checks using only
  `com.ditto:ditto-cpp:5.4.0-dev`. (Physical Pixel Tablet passed; 4096-byte pages.)
- [x] Run the clean Maven consumer's reliable and unreliable stream smokes on physical devices.
  (2026-11-25: reliable Pixel Tablet/Fold5 timed out before TCP discovery; [003](../../ditto-cpp-datastreams/003-maven-consumer-reliable-tcp-discovery.md).
  **Re-verified 2026-11-27** on the exact unchanged APK `f007a90c...`: reliable Pixel Tablet ↔ Pixel 10a,
  unreliable Pixel Tablet ↔ Pixel 10a, and reliable Pixel Tablet ↔ Galaxy Z Fold5 all passed.)

**Exit:** C++ DQL survives process restart and a raw-byte stream opens, exchanges, and
closes cleanly. Failure here does not prevent the render-only track from continuing.

#### 1C. Thin mixed-SDK Arena vertical slice — blocking gate before polish

Use the simplest possible UI and existing Wire messages/rules; no enhanced animation work.

The document-only prerequisite passed on 2026-11-25: C++ `5.4.0-dev` merged and persisted the
existing match shape and exactly one shared-rules-built result per hero; unchanged Kotlin `5.2.0`
received and ranked them on physical Android hardware. The thin C++↔Kotlin Arena match also passed
on 2026-11-25, in both C++ peer-key roles. See
`docs/ditto-cpp-datastreams/stage1b-android-build.md`.

- [x] Complete one C++ Android match against an unchanged Kotlin 5.2 Android player. **Done
  2026-11-25.** C++ ran as both the lower peer key (`role=LOWER/connect`, `match=CP1E`) and the
  higher peer key (`role=HIGHER/accept`, `match=CP1G`) against unchanged Kotlin `5.2.0` on the
  physical Fold5.
- [x] Exercise `arenaMatches` discovery, peer-key identity, Hello/protocol 8/rules versions,
  per-topic sequencing/deduplication, state, aim, HLC-stamped cast → hit → KO/end, `ArenaNote` log
  entries, `ArenaWitness` replay, repeated `ArenaKo`, and the document `ends.<playerId>` fallback in
  both directions. Derive the result through shared `ArenaEndRules` from both ends, including a
  crossing double-KO and a timeout; never use a local single-ended result.
  **Done 2026-11-25/26:** discovery, peer-key identity, protocol 8, the rules-version check,
  per-topic sequencing/deduplication, state, aim, the HLC-stamped cast → hit → KO/end chain,
  `ArenaNote` log entries, `ArenaWitness` replay, repeated `ArenaKo`, document
  `ends.<playerId>` writes/confirmation, and `ArenaEndRules` over both ends passed in Stage 1C
  (`CP1E`/`CP1G`), and Stage 4 completed the **document fallback (`FBC1`, `FBK1`), crossing
  double-KO (`DK01`, `DK02`), and 180 s timeout (`T180`)** cases.
- [x] Write exactly one correct `arenaResults` document per hero and read it from the existing
  Android peer; verify document merge and ranking semantics. **Done 2026-11-25 for C++↔Kotlin:**
  `RECORDS PASS … records=2 exactlyOnePerHero=true outcomes=LOSE/WIN complementary=true
  confirmedEnds=true noClaims=true`, and the unchanged Kotlin peer's own store read the C++ hero's
  record.
- [x] Pass one clean reconnect and one ungraceful-disappearance recovery between the physical Pixel
  Tablet C++ POC and unchanged Fold5 Kotlin app, covering both C++ peer-key roles across the runs.
  Use fresh match IDs and the isolated `C++ Arena Smoke 🧪` event. Observe stale-callback/message
  and stream-generation rejection, no stuck or duplicate reconnect streams, exactly one correct
  result per hero, no duplicate records or claims, and shared-rules outcome agreement. **Done
  2026-11-25:** clean `RC7C` (`lo1`, lower/connect) and ungraceful `RU7A` (`default`, higher/accept)
  passed. Both reopened only `rr_live`, retained one `rr_ctrl`, and had two active streams at reopen.
  `RU7A` rejected 44 real stale-generation messages and one stale close. Both runs produced exactly
  two complementary confirmed records and no claims. Double-KO, timeout, and document-fallback
  decision paths were not exercised.

**Exit:** the C++↔Kotlin match, record, and Android recovery gates passed. Deterministic Cocos
renderer parity is next. Do not invest in full animation polish before parity evidence exists.

### Stage 2 — Offline Cocos Arena renderer

**Progress 2026-11-26/27:** the Kotlin replay/presentation adapter, generic Cocos renderer,
`kotlinDitto` (Arm B) flavor, and the separately measured **Stage 2 enhanced-animation workload**
are implemented (`OpenGL error 0x0501` resolved in `AppDelegate.cpp`).
Forty-seven focused tests pass per flavor (plus Stage 2 `CocosEffectsTest` / `CocosArenaPresentationTest`
vectors), including 7,680 production-layout vectors. State-matched visual parity (`dense`,
`dense-weak`, `result`) across Arm A and Arm C passes across Pixel 10a, Pixel Tablet, Fold5 inner,
and Fold5 cover (`904x2316`, `CLOSED`), and user visual sign-off was granted `2026-11-27`
(`build/ditto-cpp-replay/visual-approval/`). Controlled A/B/C parity release baselines
(`measure-arena-baseline.sh` + 20 s Perfetto traces + live `transports=lan`) and separately
measured Stage 2 enhanced-animation baselines + 20 s Perfetto traces + live `effects=full`
matches are recorded across Pixel 10a, Pixel Tablet, Galaxy Z Fold5 inner/cover (`transports=lan`),
and Galaxy S20+ Android 13 (`0.00%–0.13%` missed vsyncs on Arms B/C enhanced vs `1.40%–12.09%` HWUI
jank on Arm A, plus live `P2PWiFi` match `VHAH` on S20+). Only the unattached Pixel 6/6a low-end
gate remains open (`not verified on hardware`).

- [x] Implement the Arena lobby minimum needed to choose a hero and enter the deterministic
  replay; launch extras may replace a full hero editor. (The fixed replay identity is supplied by
  the existing launch-gated replay contract; no full hero editor was added.)
- [x] Mirror `ArenaDuelLayout` in the Kotlin shell: Message card, backdrop/opponent, hand,
  and party/self area; always one column, centred/capped on wide windows and filling tablets
  as today. Pass only the resulting primitives to C++.
- [x] Add golden parity tests against the existing `ArenaDuelLayout` through a test-only
  `android/net` dependency, plus screenshot cases for phone portrait/landscape, Fold5
  cover/inner, Pixel Tablet, safe areas, and font scale 1.3. Compare Android screenshots with the
  existing Swift/SpriteKit reference evidence and current Android; no Apple device is required.
  (7,680 layout vectors + state-matched physical captures across Pixel 10a, Pixel Tablet, Fold5
  inner, and Fold5 cover all match; user visual sign-off granted `2026-11-27`.)
- [x] Use nearest-neighbour sampling, intentional pixel alignment, preloaded textures,
  atlases/batching where beneficial, and pooled transient nodes. (2026-11-27: pooled
  `ClippingNode`, `Sprite`, path-keyed `ui::Scale9Sprite`, font-config-matched `Label`, and card
  `Node`s plus bounded 512-entry `textSizeCache` in `ArenaShellScene.cpp`; `AppDelegate.cpp` guards
  early JNI calls behind `isCocosDirectorReady()`.)
- [x] Implement the replay driver and presentation event queue with no Ditto dependency.
- [x] First complete the **parity workload**: current Arena art, layout, timings, effects,
  inputs, and deterministic traffic, with no richer animation. Run arms A and B before
  attributing any difference to rendering. (State-matched A/C parity and signed A/B/C release
  baselines complete on Pixel 10a, Pixel Tablet, Fold5 cover, and Fold5 inner; note Arm C's
  `rogue_mage_v1` runs offline without `NativeDitto`. Post-pool offline A/B/C baselines + Perfetto
  traces + live `transports=lan` also completed on Pixel 10a, Pixel Tablet, and Fold5 inner/cover.)
- [x] Then add the separately measured **enhanced workload**:
  - touch/lift/drag feedback and a valid target ring (`p10a-stage2-tap-lift-ring.png`,
    `p10a-stage2-drag-ring.png`, `p10a-stage2-after-cast.png` verified in live human `HCTD` on
    Pixel 10a);
  - short anticipation, cast travel/trail, impact flash/shake, and damage/heal pop;
  - HP easing, smooth power, weakness pulse, shield response, and INCOMING feedback;
  - KO and victory/defeat transitions.
- [x] Keep gameplay timing unchanged. Effects are skippable/interruptible by a newer
  authoritative state without losing information. (`CocosEventBuffer` 16-entry / 2500 ms monotonic
  `seq` ring; `ArenaShellScene` persistent `fxRoot` clips catch-up backlogs, cancels in-flight
  projectiles on impact, snaps immediately under `reducedEffects`, and leaves shared rules/timings
  untouched.)

**Exit:** parity screenshots and measurements are recorded before enhanced effects; side-by-side
visual review is approved; the full replay is touch-responsive; and the render-only release
build meets the hardware frame/memory gates in Stage 5. Emulator screenshots are UI evidence
only.

### Stage 3 — Documents, identity, relay, and Arena leaderboard through C++

**Completed 2026-11-26/27 (physical Pixel 10a, Pixel Tablet, Fold5):** persisted emoji/non-ASCII
identity (`PlayerNames.MAX_LENGTH` = 12, surrogate-safe), event/bot preferences, `arenaMatches`
create/join/leave (`LV31`→`LV32`), 3-peer forced TCP relay (`RFCW90F7G4B` → `192.168.0.16:4040` →
`5C091JEA328801` across `runs`, `arenaResults`, `claims`), shared `Leaderboard.arenaWins` ranking
with non-bot inclusion (`S3NB`, `S3W2`) and bot exclusion (`S3BT`), mid-`LIVE` `KEYCODE_BACK` leave
(`S3LV`, `ML01`), and process death before record write + relaunch (`S3PD`→`S3OK`).

- [x] Add a native DQL facade accepting a query plus JSON arguments and returning owned
  result JSON. Execute blocking store calls on the separate I/O executor, never the Android,
  GL, candidate/ping, or rules/session thread; post completed results back to session state.
  (Task 2 generic POC facade; Kotlin owns the single-threaded I/O executor.)
- [x] Register whole-collection `runs`, `arenaResults`, and `claims` subscriptions at startup
  regardless of UI scope, preserving the contract that any peer can relay any record. Local
  observers may remain Arena-only. Explicitly cancel every observer/subscription at teardown.
- [x] Implement create/join/leave with the existing `arenaMatches` shape, composite IDs,
  `rules` version, seed, status, and C++ stream peer-key semantics. (`LV31`→`LV32`, `S3LV`, `ML01`.)
- [x] Persist and verify stable player ID, hero UUID, device code, event label, and bot state
  across process restart before writing records. Never use the Ditto peer key as record owner.
- [x] Build final `arenaResults` documents through shared `RecordDocs`; upsert the full
  shape with optional fields explicitly null and `ON ID CONFLICT DO UPDATE`. (Task 2 added
  `RecordDocs.arenaWriteJson`; physical C++ write/restart and Kotlin receipt passed.)
- [x] Calculate the Arena leaderboard through shared `Leaderboard` off the session executor;
  do not create a second derived leaderboard document or duplicate ranking rules in C++.
- [x] Test fresh install, process death/relaunch, offline write then reconnect, duplicate
  delivery, both phones writing their own result, emoji/non-ASCII names, and records syncing
  to existing unchanged Android Kotlin players. (`S3PD`→`S3OK`, `S3NB`, `S3W2`, `LV31`.)
- [x] Use three physical peers with no direct writer-A→reader-C route and force POC peer B to
  relay. Verify `runs`, `arenaResults`, and `claims` all reach C. (`RFCW90F7G4B` → Pixel Tablet
  `192.168.0.16:4040` → `5C091JEA328801`.)
- [x] Separate ranking assertions: a bot-marked match persists and is **excluded**; a non-bot
  match on an isolated test dataset syncs and is **included**. Declare POC records non-claimable
  test data unless local claim generation and `codeHash` behavior are explicitly implemented.
  (`S3BT` excluded; `S3NB`, `S3W2` included.)

**Exit:** a completed non-bot match produces exactly one correct result per hero, survives local
restart, syncs/relays to existing peers, and appears correctly in the existing Arena ranking;
bot-marked records remain excluded and relay subscriptions do not weaken the mesh.

If C++ DQL cannot pass this stage, log the evidence and default to the all-Kotlin networking
control or stop the C++ networking claim. Dual-instance is an exceptional experiment only under
the fallback criteria below, not the default remedy.

### Stage 4 — Networked 1v1 over C++ Data Streams

**Completed 2026-11-26/27 (physical Pixel 10a ↔ Pixel Tablet / Fold5 + host ASAN/UBSAN):**
all Stage 4 protocol, edge-case, fault-injection, and 20-match/53-cycle soak checks passed.

- [x] Pass complete protobuf `Envelope` bytes between C++ streams and the Kotlin session;
  reuse existing fixtures and Wire encode/decode tests.
- [x] Implement the existing protocol-8 Arena state machine: bind both topics, lower peer key
  connects, `ArenaHello`, countdown, `ArenaAim`, `ArenaState`, HLC-stamped `ArenaCast`, `ArenaHit`,
  `ArenaNote`, repeated `ArenaKo`, document-backed ends, shared two-ended result resolution, finish
  linger, and leave. Preserve `Pong.responder_time_ms` clock-offset and `ArenaWitness` behavior.
- [x] Preserve `rr_ctrl` reliable and `rr_live` unreliable behavior, current send rates,
  `max_send_size()` checks, deduplication, and sequence handling.
- [x] Port the existing reconnect/liveness policy to the POC coordinator: bounded backoff,
  ping/pong, 3-second peer silence, 5-second stale/half-open stream cleanup, and explicit
  reopen after actual native closure.
- [x] Implement per-`(peer, topic)` `Idle → Connecting(retained connection) → Open(retained
  stream) → Closing(await native closure) → Backoff` state machines. Tag every callback and
  queued message with match/stream generation so delayed old casts/state/hits cannot mutate a
  new match on the same peer/topics.
- [x] Implement traffic-specific backpressure: reliable-control overflow closes/recovers the
  session explicitly (`CRUC`); live state/aim conflates to newest (`WVND`); document observers
  conflate to the latest snapshot. No silent reliable-message discard.
- [x] Test C++↔C++ and C++↔Kotlin 5.2 on Android. Cover both bind/connect roles, both reliability
  modes, and mixed-version document plus stream interoperability.
- [x] Test immediate leave/create with artificially delayed old callbacks (`IC01`→`IC02`), reliable
  (`CRUC`) and unreliable (`WVND`) floods, refused duplicate streams (`streamRaceTest` →
  `Rejected(ConnectionRejected)`), connect cancellation (`HEVD`), timeout (`T180`),
  background/foreground + fold/rotation mid-drag (`FG01`), process kill (`S3PD`→`S3OK`), crossing
  double-KO (`DK01`, `DK02`), document fallback (`FBC1`, `FBK1`), and one peer disappearing without
  a graceful close (`UK01`, `DL02` via `dropLive 4:abandon`).
- [x] Fault-inject blocking DQL for 2 and 10 seconds during a live match. Candidate handling
  and ping/pong must continue. Two seconds did not cause reconnect (`DQ02`); ten seconds produced
  a controlled attributable application timeout (`DQ10`), not native deadlock or session corruption.
- [x] Complete at least 20 consecutive full matches across the mixed-SDK matrix and 50
  connect/close/reconnect cycles without stale-generation mutation, unexplained refusal/stuck
  session, leaked registration, or native crash. (`build/ditto-cpp-perf/stage4-matrix/summary.csv`/`.txt`:
  `20/20 PASS`, `dropRecoveries=13`, `totalStreamCycles=53`, `pidSame=yes`, PSS `+27.1 MB`,
  `CALLBACK_TO_PUBLISH` p50 `2.33–6.01 ms`.)

**Exit:** mixed-SDK matches have the same outcomes and wire behavior as current players,
with no unresolved severity-1/2 Data Streams defect hidden by an application workaround.
These are POC smoke tests, not production-reliability proof: zero failures still leaves rough
95% upper failure-rate bounds of 14% per match and 6% per reconnect cycle.

### Stage 5 — Physical-hardware visual, performance, and soak qualification

All performance results use release builds on physical devices. The emulator is limited to
quick UI/correctness checks and TCP-only bring-up.

- [x] Compare arms A/B/C using the same replay, device, refresh rate, thermal state, Game
  Mode, effects level, build type, and network scenario. Run parity and enhanced workloads
  separately. A/B isolates rendering; B/C isolates the Ditto/session implementation. (Parity
  offline + live `transports=lan` complete on Pixel 10a, Pixel Tablet, and Galaxy Z Fold5;
  user visual sign-off granted `2026-11-27`; Stage 2 enhanced-animation workload measured separately
  under `build/ditto-cpp-perf/stage2-enhanced/` across Arms B/C offline, 20 s Perfetto traces,
  and live `effects=full` `transports=lan` matches.)
- [x] Measure at least (Pixel 6/6a explicitly deferred by user; all attached devices complete):
  - Galaxy Z Fold5 inner and cover: foldable behavior and 120 Hz headroom (post-pool inner/cover
    baselines + Perfetto 20 s + live 120 Hz `transports=lan` + pooled parity captures verified:
    `119.7–120.0 fps`, `0.00%–0.07%` SF jank, `onDrawFrame p90/p99` `6.26/7.73 ms` under `8.33 ms`);
  - Pixel 10a: current primary phone (offline post-pool + live `transports=lan` + Perfetto + HWASAN
    + 30-min soak verified);
  - Pixel 6 or 6a: low-end full-effects gate (**not verified on hardware** — device not attached);
  - Galaxy S20+ (`SM-G986U`, Android 13 / API 33, `4096`-byte pages, `60 Hz`): Stage 2 A/B/C
    release baselines (`60.1 fps`, `0.06%` SF jank across Arms B/C vs `1.40%–1.86%` HWUI jank on
    Arm A; `GameManager` `UNSUPPORTED` falls back to `reduced` in `auto` and runs `full` under
    `--es effects full`), 20 s Perfetto Arm C trace (`1,195` `onDrawFrame`, `1,204/1,204` SF
    `On-time Present`), and live `effects=full` `P2PWiFi` match `VHAH` (`WIN`, `replayVerified=true`,
    `RTT p50/p95/p99 = 46/109/199 ms`, `0` crashes/tombstones) verified;
  - Pixel Tablet: layout/asset scale, not a primary performance gate (offline post-pool + live
    `transports=lan` peer verified).
- [x] Run full effects in standard mode as well as performance mode. Performance mode must
  provide headroom, not hide a full-effects failure in standard mode. (Verified on Pixel 10a,
  Pixel Tablet, and Galaxy Z Fold5 inner/cover; Pixel 6/6a remains open.)
- [x] Use median-of-three untraced 30-second windows for jank, plus traced Perfetto windows
  for FrameTimeline, CPU frequency/scheduling, native render/update threads, GPU work where
  available, and JNI/GC behavior. (`build/ditto-cpp-perf/traces-pixel10a-pooled/`,
  `traces-pixel10a-live/`, and `traces-fold5-inner-pooled/`.)
- [x] Validate Android frame metrics against native in-app frame markers; do not blindly
  reuse Compose-specific RenderThread/draw-op queries for a Cocos renderer. (Cross-checked
  `DITTO_COCOS_RENDER_LATENCY` with SurfaceFlinger `--latency` and Perfetto `GLThread` /
  `actual_frame_timeline_slice`.)
- [x] Initial acceptance budgets, refined only with recorded baseline evidence (passed on all attached devices; Pixel 6/6a deferred):
  - janky frames ≤ 5% and SurfaceFlinger App Deadline Missed ≤ 2% (Pixel 10a, Pixel Tablet,
    Fold5 inner/cover, and Galaxy S20+ pass: `0.00%–0.13%` SF jank, `0` App Deadline Missed on
    Pixel 10a and S20+ SF Perfetto, Fold5 `onDrawFrame p99 = 7.73 ms < 8.33 ms`; Pixel 6/6a open);
  - smooth 60 fps full-effects replay on the low-end phone, with 120 Hz as the Fold5
    headroom goal (Pixel 10a `60.0–60.1 fps`; Galaxy S20+ `60.1 fps`; post-pool Fold5 inner/cover
    `119.7–120.0 fps` / `0.00%–0.07%` SF jank offline and live `lan`; Pixel 6/6a not verified);
  - no recurring long frames, Choreographer/native skipped-frame bursts, or visible input
    stalls during casts and impacts;
  - no monotonic Java/native/graphics memory growth across 20 matches and no post-warm-up
    growth above the existing 40 MB investigation budget (PSS `+27.1 MB` across 20 completed
    matches in `stage4-matrix`, `+38.0 MB` across 66 rapid `onNewIntent` cycles in `stage5-soak`;
    within 40 MB budget, though native/graphics PSS shows modest upward drift worth watching);
  - stream RTT and callback-to-render latency reported as p50/p95/p99, with no regression
    beyond normal run-to-run variation against the Compose baseline (live LAN RTT p50/p95: Pixel
    10a Arm A `13–15 / 20–75 ms`, Arm B `14–17 / 18–26 ms`, Arm C `16–17 / 21–29 ms`,
    `CALLBACK_TO_PUBLISH` p50/p95 `4.42–4.73 / 7.08–8.53 ms`; Fold5 Arm C `13 / 28 ms` with
    `CALLBACK_TO_PUBLISH` p50/p95 `2.07 / 3.79 ms`, Arm B `13 / 22 ms`).
- [x] Require a material benefit as well as absolute budget compliance: predeclare at least a
  20% improvement in a measured Compose Arena weakness, such as cold-frame p90 or
  input-to-photon p95, outside run-to-run noise. Do not regress jank, deadline misses, memory,
  RTT, or thermal behavior. (On Pixel 10a `standard/full`, Cocos eliminates Arm A's `2.25%`
  HWUI jank / `6` App Deadline Missed / `3` Dropped Frames → `0.00%` SF jank / `0` App Deadline
  Missed / `0` Dropped Frames (`100%` reduction), and in live LAN reduces App Deadline Missed
  `6→0` and Dropped Frames `5→0`; on Fold5 inner/cover, Cocos eliminates Arm A's `7.78%–12.09%`
  HWUI jank → `0.00%–0.07%` SF jank at `120 Hz` with `onDrawFrame p99 = 7.73 ms < 8.33 ms`.
  Arm A→B vs B→C confirms the gain comes from the Cocos renderer, with lower offline PSS and
  non-regressed LAN RTT. On Galaxy S20+ (Android 13), Cocos reduces `std-full` jank `1.86%` (`8`
  missed deadlines) → `0.06%` (`1` missed vsync) and runs live `effects=full` `P2PWiFi` match
  `VHAH` cleanly. Final go/no-go still requires Pixel 6/6a low-end hardware verification.)
- [x] Run a 30-minute worst-case effects/stream soak and repeated app/process restarts. (`1823 s`
  on Pixel 10a ↔ Pixel Tablet in `effects=full` / `standard` Game Mode: 8 cold `am force-stop`
  restarts at 120 s combat each + 66 continuous single-process `onNewIntent` session cycles in
  `pid=32109`, `0` crashes, `0` new tombstones, `60.0 fps` / `0.00%` SF jank, `+38.0 MB` PSS;
  complemented by `stage4-matrix` 20/20 completed full matches at `+27.1 MB`.)
- [x] Run host ASAN/UBSAN tests and device native crash/JNI checks; capture tombstones and
  native/Java/graphics memory. Use HWASAN on a supported device if practical. (Host ASAN/UBSAN
  `HOST ASAN/UBSAN PASS callbacks=3`; device HWASAN live `UDYC` match on Pixel 10a with
  `libclang_rt.hwasan-aarch64-android.so` loaded and `0` HWASAN errors or tombstones.)
- [x] Restore every device's original app, preferences, Game Mode, fold state, and launch
  switches after testing.

## Document-support fallback decision tree

1. **C++ documents and streams both pass:** keep the single C++ Ditto instance. This is the
   preferred architecture and needs no Kotlin Ditto SDK.
2. **C++ documents fail but streams pass:** default to the all-Kotlin networking control or
   stop the C++ networking claim. Only if there is a compelling reason, timebox a dual-instance
   experiment with Ditto reviewer confirmation. It must use separate persistence directories,
   explicit C++ stream peer keys in match documents, distinct presence metadata, and proof that
   two instances are safe in one process. The first test must create/destroy C++ Ditto while
   Kotlin Ditto remains alive: current C++ `~Ditto()` calls
   `ditto_sdk_transports_android_shutdown()`, which clears process-global Android
   VM/context/class-loader state also used by Kotlin. The same code exists at the recorded base
   SHA, so this is not a Data Streams PR regression. Treat it as a suspected SDK lifecycle
   defect until reproduced and independently reviewed. Measure memory/radio/startup costs.
3. **Dual-instance support is unconfirmed, unsafe, or too costly:** do not use it. Separate
   directories solve only the store lock, not identity, presence, radio, memory, or global
   teardown. Never ship an architecture whose document peer key and stream peer key disagree.
4. **C++ Data Streams fail qualification:** retain arm B, the existing Kotlin Ditto/StreamHub
   control, so the Cocos renderer can still be evaluated. File validated C++ findings and make
   no C++ networking production claim.

## Draft Data Streams validation and issue logging

Use `docs/ditto-cpp-datastreams/README.md` as an index and one Markdown file per issue,
for example `001-immediate-rebind-refused.md`. Keep qualification gaps separate from actual
defects. Agent-skill gaps still follow the repo's existing `docs/skill-findings/` process;
they are not mixed into PR bug reports.

### Required triage

1. Capture the exact stacked SHA, native core/library SHA if different, NDK/CMake, device,
   Android version, ABI, build type, peer SDK/version, transports, topics, reliability,
   payload sizes/rates, logs, and a minimal reproduction.
2. Reproduce without Cocos first. Then remove JNI/session code if possible and reduce to the
   smallest public C++ API test.
3. Compare against the base `main` SDK where relevant to distinguish a PR regression from an
   existing core behavior.
4. Test C++↔C++ and the affected mixed-SDK direction. Reverse binder/connector roles when
   possible.
5. Rule out documented semantics before filing: unreliable loss/reordering/duplication,
   `SENT` not meaning application receipt, no automatic reconnect, topic reservation until
   actual close, and delayed remote detection after abrupt Ditto shutdown.
6. Give an independent adversarial reviewer the evidence and ask them to disprove the SDK
   bug hypothesis. They must consider app misuse, lifecycle races, protobuf differences,
   transport/discovery, and expected preview behavior.
7. Classify the result as `confirmed SDK defect`, `PR regression`, `application defect`,
   `documented behavior`, or `needs investigation`. Only the first two are proposed as PR
   bug comments; unknowns remain clearly marked.

### Issue template fields

- Title, status, severity, date, and PR/stack SHA
- Environment and peer matrix
- Expected versus actual behavior
- Minimal reproduction and frequency
- Exact errors, logs, traces, tombstones, and ASAN/HWASAN evidence
- Base-SDK comparison and role/reliability matrix
- Adversarial review: reviewer, alternate explanations tested, and verdict
- Workaround and its cost/risk
- Upstream PR comment/link, owner response, and resolution commit

No issue is presented as a confirmed Ditto defect solely because the full game failed.

## Main risks and mitigations

| Risk | Mitigation / decision |
| --- | --- |
| Official Cocos2d-x is old on modern Android | Timebox the toolchain spike; verify 16 KB and EGL/lifecycle early; evaluate Axmol only as an explicit fallback. |
| Draft C++ streams have no Android/device qualification | Pin the full stack, run raw-byte smoke then the thin mixed-SDK match/record slice before polish, use the adversarial issue protocol, and keep a Kotlin-stream control. |
| Benchmark confounds renderer, networking, and richer effects | Always run arms A/B/C with separate parity and enhanced workloads; require a predeclared material improvement, not just absolute budget compliance. |
| C++ 5.4 development stack does not interoperate with 5.2 players | Test documents and both stream topics against the unchanged Kotlin Android player before polishing further. |
| Two Ditto instances create identity/store/network conflicts | Prefer one C++ instance; never share a persistence directory; require explicit proof before any dual-SDK fallback. |
| C++ destruction clears process-global Android transport state used by Kotlin | Avoid dual SDKs in the preferred build; in any fallback, reproduce this first and do not continue with an unsafe lifecycle. The library filenames can coexist; the global lifetime is the concern. |
| JNI becomes a frame-time or lifetime problem | Coarse byte/JSON/snapshot crossings only, bounded queues, no per-frame calls, cached IDs, strict thread confinement, correct UTF-8 conversion, JNI/native soak tests. |
| Blocking DQL manufactures stream timeouts | Separate I/O and rules/session executors; independent candidate/ping handling; 2/10-second fault-injection gate. |
| Delayed callbacks mutate a new match | Match/stream generations, explicit per-topic state machines, retained native handles, stale-message drop tests, reliable-overflow recovery. |
| Selective subscriptions weaken mesh relay | Subscribe to whole `runs`, `arenaResults`, and `claims` collections regardless of UI; three-peer forced-relay test. |
| Restart changes record ownership or rankings | Persist player/hero/device identity before Ditto starts; separate bot-excluded and non-bot-included record assertions. |
| Rules or protocol diverge | Keep `:shared` rules and Wire messages; confine even `ArenaHero.view()` to the rules executor; no C++ combat or protobuf implementation. |
| Assets/layout drift | Package canonical assets directly; test-only parity with `ArenaDuelLayout` plus golden screenshots across the device matrix. |
| Animation changes game outcomes | Presentation-only events, deduplication, state reconciliation, and unchanged shared rules/timings. |
| Emulator gives misleading results | Emulator for UI/correctness only; every performance/radio conclusion from physical hardware. |

## POC go/no-go criteria

### Continue to a broader alternative Android client only if

- The separate app builds reproducibly on the pinned modern Android toolchain.
- C++ documents persist, sync, and produce correct Arena records/leaderboard results, or a
  reviewed fallback is demonstrably safe and measurably acceptable.
- Mixed-SDK 1v1 matches and reconnect cycles pass without an unresolved high-severity C++
  Data Streams issue.
- The user approves side-by-side Android visual/feel comparisons against the documented Swift/
  SpriteKit reference behavior, without requiring Apple hardware.
- Full-effects rendering meets the agreed physical-hardware frame, responsiveness, memory,
  and network gates, including the low-end device.
- The controlled A/B/C comparison shows the predeclared material improvement outside noise,
  with no regression in other budgets; equivalence or ≤5% jank alone is insufficient.
- The maintenance cost of Cocos2d-x plus the draft SDK is acceptable against that measured
  improvement over Compose.

### Stop or pivot if

- Basic Android support requires sustained forks/patches to both Cocos2d-x and Ditto.
- Documents require an unsupported dual-instance arrangement.
- Mixed 5.4/5.2 stream or document interoperability cannot be made reliable.
- Cocos does not materially improve full-effects frame consistency or input feel on real
  hardware.
- Native/JNI/SDK lifetime defects remain after the minimal reproduction and review process.

## Deliverables

1. `android-cocos/` separate POC app and reproducible bootstrap/build instructions.
2. Deterministic Arena replay for arms A/B/C, separate parity/enhanced workloads, and polished
   Cocos duel/result/leaderboard screens.
3. Single-instance C++ Ditto document/presence/stream integration plus the always-available
   Kotlin-network Cocos control.
4. Android C++↔Kotlin protobuf/document/match/record/relay/reconnect test evidence.
5. Physical-device A/B/C visual, input, thermal, memory, network, and performance comparison.
6. `docs/ditto-cpp-datastreams/` reviewed issue log with upstream-ready reports.
7. A final recommendation: continue with Cocos/C++, change engine, retain Kotlin networking,
   or stop based on measured evidence.
