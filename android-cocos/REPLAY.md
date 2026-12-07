# Deterministic Arena replay: `rogue_mage_v1`

This is the Stage 0 **parity workload** for arms A (Compose/Kotlin), B (Cocos/Kotlin Ditto),
and C (Cocos/C++ Ditto). The canonical definition and rule execution are in
`shared/src/commonMain/kotlin/com/ditto/runeraid/replay/ArenaReplay.kt`; do not fork the cast
schedule into an app or renderer.

## Fixed contract

| Field | Value |
| --- | --- |
| Balance | version 8; another version fails loudly |
| Local / opponent | Rook, rogue, portrait 2 / Vex, mage, portrait 3 |
| Seed / stage | 3 / `lava_bridge` |
| Countdown | 3,000 ms |
| Local / opponent HP | 250 / 300 |
| Live duration | 28,500 ms, ending in local defeat |
| Golden result | `LOSE`; `You 0/250 HP · Vex 30/300 HP` |
| Local totals | 218 direct damage + 52 poison; 5 weakness hits |
| Opponent totals | 288 damage, including reported overkill; 4 weakness hits |
| Prize code | none |

Every cast has an aim event 250 ms earlier. Due poison ticks execute before a cast at the same
logical timestamp. Attack order is the production order: `prepareCast`, `receiveHit`, then
`recordHit`. Nothing executes after the KO. Rule results and event ordering are deterministic;
wall-clock frame delivery is not expected to be bit-identical under jank.

The predeclared dense current-effects window is **250–4,750 ms** live time. It includes incoming
warnings, weakness, poison, Shadowstep blocking Frost Lance, Bandage, and Exploit. The Android
adapter updates local state at approximately 15 Hz and ordinary opponent snapshots on two of
three ticks, matching the current client's cadence; control events publish immediately.

The parity workload covers only effects the current Compose Arena actually has. It does **not**
claim coverage of `PopLayer`, `FxState`, cast travel, impact particles, or animated HP bars.
Optional manual Exploit taps at 3,750 and 3,900 ms can compare full/reduced card lift, but are
not automated inputs and do not change combat.

## Arm A launch

```sh
./gradlew :android:app:installDebug
adb shell am force-stop com.ditto.runeraid
adb shell am start \
  -n com.ditto.runeraid/com.ditto.runeraid.android.MainActivity \
  --es arenaReplay rogue_mage_v1 --ez splash false
```

The extra is inert when absent or unknown. A repeated intent does not replace a live match or
replay. `ArenaClient.leave()` cancels the runner. The fixed identity is launch-local and does not
create, select, or overwrite a hero. The replay creates no Arena `StreamHub`, protobuf traffic,
`arenaMatches` document, `arenaResults` record, or prize code, and never calls the production
finish/record path. The app's process-wide `DittoService` still starts normally so a configured
baseline remains representative of the production process.

## Arm B launch (Cocos + Kotlin Ditto)

Arm B is the `kotlinDitto` product flavor (`com.ditto.runeraid.cocos.kotlin`, built with
`./gradlew :android-cocos:app:assembleKotlinDittoDebug` or `assembleKotlinDittoRelease`). It links
`:android:net` (Ditto Kotlin `5.2.0`) with `-DENABLE_DITTO_CPP=OFF` and contains no C++ Ditto
libraries. Just like Arm A, launching `MainActivity` starts `DittoService` (`TableClient`,
`ArenaClient`, whole-collection subscriptions, and mDNS presence) process-wide while Cocos drives
rendering via `CocosReplayBridge`:

```sh
./gradlew :android-cocos:app:installKotlinDittoDebug
adb shell am force-stop com.ditto.runeraid.cocos.kotlin
adb shell am start \
  -n com.ditto.runeraid.cocos.kotlin/com.ditto.runeraid.cocos.MainActivity \
  --es arenaReplay rogue_mage_v1 --ez splash false
```

## Arm C launch (Cocos + C++ Ditto / offline renderer)

The `cppDitto` product flavor (`com.ditto.runeraid.cocos`, `-DENABLE_DITTO_CPP=ON`) accepts the
same launch-gated id, using the Kotlin `CocosReplayBridge` adapter in `android-cocos`: shared
`ArenaReplayEngine` owns combat, Kotlin owns the layout/presentation snapshot, and C++ only draws
the snapshot and handles touch visuals. In `rogue_mage_v1`, Arm C does **not** open `NativeDitto`
or create streams, records, claims, or a match document (so Arm B vs Arm C in `rogue_mage_v1`
reflects Kotlin Ditto's active background process overhead against offline C++).

```sh
./gradlew :android-cocos:app:installCppDittoDebug
adb shell am force-stop com.ditto.runeraid.cocos
adb shell am start \
  -n com.ditto.runeraid.cocos/.MainActivity \
  --es arenaReplay rogue_mage_v1 --ez splash false
```

The controller survives Cocos scene/EGL recreation and a repeated launch intent does not restart an
active replay. This is the current-effects parity workload; enhanced animation is not included.

For repeatable physical evidence, `tools/ditto-cpp/run-cocos-replay.sh <device> <name> [none|repeat|recreate]`
captures the dense window and result, logcat, and device/build metadata, then stops the POC. `repeat`
sends a duplicate launch intent during live play; `recreate` exercises activity/EGL restoration.

## Tests and current evidence

```sh
./gradlew :shared:jvmTest :android:net:testDebugUnitTest
./gradlew :android:app:assembleDebug :android:app:assembleRelease
./gradlew :android-cocos:app:testCppDittoDebugUnitTest :android-cocos:app:testKotlinDittoDebugUnitTest
./gradlew :android-cocos:app:assembleCppDittoDebug :android-cocos:app:assembleKotlinDittoDebug
./gradlew :android-cocos:app:assembleCppDittoRelease :android-cocos:app:assembleKotlinDittoRelease
```

The focused Cocos suite currently has 47 tests per flavor, including 7,680 production
`ArenaDuelLayout` comparison vectors. These are correctness/layout checks, not screenshot or
performance tests.

On 2026-11-26:

- **Fixed startup `OpenGL error 0x0501`:** `AppDelegate::applicationDidFinishLaunching()` now
  initializes `backend::ProgramCache::getInstance()` and drains the sticky `GL_INVALID_VALUE`
  caused by upstream Cocos2d-x 4.0 compiling unused `ProgramType::POSITION` without
  `v_fragmentColor`. Zero `0x0501` or `FATAL` errors appear in logcat across all parity captures.
- **State-matched visual parity completed across all attached form factors:** paired `dense`,
  `dense-weak`, and `result` captures (`build/ditto-cpp-replay/arm-a-*-sync/` vs
  `arm-c-*-sync/`) match across Pixel 10a (`pixel10a`), Pixel Tablet (`pixel-tablet`), Fold5 inner
  (`fold5-inner`), and awake/unlocked Fold5 cover (`fold5-cover`, `904x2316`, `CLOSED`).
- **Arm B + signed A/B/C release baselines:** `tools/ditto-cpp/measure-arena-baseline.sh` runs
  `rogue_mage_v1` across Pixel 10a, Pixel Tablet, Fold5 cover, and Fold5 inner using
  `dumpsys gfxinfo` (Arm A) / polled `dumpsys SurfaceFlinger --latency` on `SurfaceView(BLAST)`
  (Arms B/C) and `dumpsys meminfo` (all arms), plus 20 s Perfetto traces on Pixel 10a and Fold5
  inner. Results are recorded in `docs/ditto-cpp-datastreams/stage1b-android-build.md`.
- **Stage 2 enhanced-animation & live verification (`2026-11-27`):** Following user visual sign-off,
  enhanced effects (`--es effects auto|full|reduced`) were added and measured separately on Pixel 10a,
  Pixel Tablet, Fold5 inner/cover (`120 Hz`), and Galaxy S20+ (Android 13 / API 33, including live
  `P2PWiFi` match `VHAH`). See `docs/ditto-cpp-datastreams/stage1b-android-build.md` (§7–§8) and
  `docs/ditto-cpp-datastreams/poc-recommendation.md`.
- **Deferred:** lower-end Pixel 6/6a physical gate (`not verified on hardware`, deferred).
