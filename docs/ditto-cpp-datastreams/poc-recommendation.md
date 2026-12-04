# POC Go/No-Go Recommendation (Deliverable 7)

**Date:** 2026-11-27  
**Branch:** `android-cplusplus`  
**Plan:** [Android Cocos2d-x + C++ Ditto 1v1 POC plan](../superpowers/plans/2026-11-25-android-cocos2dx-poc.md)  
**Primary evidence:** [Stage 1B–5 & S20+ log](stage1b-android-build.md)

## Recommendation

**Conditional GO — continue with the Cocos2d-x renderer and single-instance C++ Ditto networking (`Arm C` architecture) for Android Arena, while retaining `Arm B` (`kotlinDitto`) as a build-flavor control until C++ Data Streams (`#28796–#28830`) ships upstream with the 16 KB ELF alignment fix ([002](002-android-16kb-native-alignment.md)).**

Do **not** replace production Android's Raid/Lobby Compose screens or ship `cppDitto` in production before:

1. upstream merges the 16 KB alignment fix (`002`) into the published `ditto-cpp` AAR, and
2. low-end Pixel 6/6a hardware (`full` effects gate, currently `not verified on hardware`) is measured if low-end Android devices are in the target event fleet.

If the goal is **purely fixing Android frame pacing and input feel today on a shipped Ditto SDK** without adopting a draft C++ SDK, **use `Arm B` (Cocos2d-x + existing Kotlin Ditto/`StreamHub`)**—it delivers the same measured `0.00%–0.13%` SurfaceFlinger jank and `120 Hz` Fold5 headroom while using GA Kotlin Ditto `5.2.0`.

---

## Go/No-Go Scorecard

| Criterion (from POC plan) | Status | Measured evidence |
| --- | --- | --- |
| Reproducible build on modern Android toolchain (AGP 9 / NDK 27 / CMake 3.22 / 16 KB) | **PASS** | `android-cocos/` builds signed 16 KB-verified `cppDitto` and `kotlinDitto` release APKs; confirmed `PAGE_SIZE=16384` emulator runtime and clean `com.ditto:ditto-cpp:5.4.0-dev` Maven consumer pass (requires local [002](002-android-16kb-native-alignment.md) AAR 16 KB alignment fix). |
| Single-instance C++ documents persist, sync, relay, and rank correctly | **PASS** | Single C++ `5.4.0-dev` instance handles `arenaMatches`, `arenaResults`, `claims`, whole-collection 3-peer forced TCP relay (`RFCW90F7G4B` → Pixel Tablet → `5C091JEA328801`), process death + relaunch (`S3PD`→`S3OK`), and shared `Leaderboard.arenaWins` with bot exclusion (`S3BT`, `S3NB`, `S3W2`). No dual-instance hack needed. |
| Mixed-SDK 1v1 matches & recovery against unchanged Kotlin `5.2.0` | **PASS** | Protocol-8 `CP1E`/`CP1G` & `NACW`/`WVMY` (both peer-key roles), `RC7C`/`RU7A`/`DL02` reconnect & abandoned-stream recovery, `DK01`/`DK02` crossing double-KO, `FBC1`/`FBK1` `ends.<playerId>` fallback, `T180` timeout, `DQ02`/`DQ10` fault injection, `WVND`/`CRUC` backpressure, and `20/20` match soak (`53` stream cycles) all pass. |
| Clean Maven consumer reliable + unreliable raw-byte streams | **PASS** | After [003](003-maven-consumer-reliable-tcp-discovery.md) (2026-11-25 single-run timeout), exact unchanged APK `f007a90c...` passed reliable Tablet↔Fold5, reliable Tablet↔Pixel 10a, and unreliable Tablet↔Pixel 10a on 2026-11-27. |
| Side-by-side Android visual/feel approval | **PASS** | 7,680 shared layout vectors + state-matched `dense`/`dense-weak`/`result` parity across Pixel 10a, Pixel Tablet, Fold5 inner/cover (`904x2316`) approved by user (`2026-11-27`); Stage 2 interactive tap-lift/drag/target-ring verified (`HCTD`). |
| Full-effects frame rate, jank, deadline, memory, and RTT gates (≥ 20% improvement over Arm A) | **PASS on 4 devices; Pixel 6/6a open** | **100% reduction** in Compose HWUI deadline misses/jank across Pixel 10a, Fold5 inner/cover (`120 Hz`), and Galaxy S20+ (Android 13); `<= 40 MB` PSS budget met in 20-match (`+27.1 MB`) & 30-min (`+38.0 MB`) soaks; RTT non-regressed. **Pixel 6/6a:** `not verified on hardware`. |
| Native safety (ASAN/UBSAN/HWASAN) & 30-min soak | **PASS** | Host ASAN/UBSAN (`callbacks=3`), Pixel 10a device HWASAN live `UDYC` (`0` errors/tombstones), and 1823 s soak (8 cold restarts + 66 `onNewIntent` cycles, `0` crashes/tombstones) all pass. |

---

## Controlled A/B/C Comparison Summary

All numbers are from signed 16 KB-verified release APKs (`std-full` / `effects=full` unless noted):

| Device & Workload | Arm A (Compose + Kotlin 5.2) | Arm B (Cocos + Kotlin 5.2) | Arm C (Cocos + C++ 5.4-dev) | Material Improvement (A → B/C) |
| --- | --- | --- | --- | --- |
| **Pixel 10a** (`60 Hz`, parity offline) | `2.25%` HWUI jank (`6` App Deadline Missed, `3` Dropped Frames, `230.5 MB` PSS) | `60.0 fps`, `0.00%` SF jank (`1199/1199` On-time, `258.9 MB` PSS) | `60.0 fps`, `0.00%` SF jank (`1199/1201` On-time, `0` App Deadline Missed, `189.1 MB` PSS) | **-100% App Deadline Missed (`6→0`) & Dropped Frames (`3→0`)**; Arm C PSS **-18.0%** vs Arm A |
| **Pixel 10a** (`60 Hz`, Stage 2 enhanced) | — (no Stage 2 FX on Arm A) | `60.0 fps`, `0.00%–0.13%` SF jank (`sf_ready p99 5.48–5.54 ms`, `271–273 MB` PSS) | `60.0 fps`, `0.00%–0.07%` SF jank (`1199/1199` On-time, `190.5–191.0 MB` PSS) | Holds `60.0 fps` / `0` missed deadlines with full Stage 2 FX (`-29.8%` PSS in C vs B) |
| **Pixel 10a ↔ Tablet** (live `lan`, parity) | `1.12%–1.30%` HWUI jank (`6` App Deadline Missed, RTT `p50/95 = 13–15 / 20–75 ms`) | `58.9–59.7 fps`, `0.03%–0.05%` SF jank (RTT `p50/95 = 14–17 / 18–26 ms`) | `58.4–59.5 fps`, `0.04%–0.12%` SF jank (`0` App Deadline Missed, RTT `16–17 / 21–29 ms`) | **-100% App Deadline Missed (`6→0`)** with non-regressed LAN RTT |
| **Galaxy Z Fold5 Inner** (`1812x2176`, `120 Hz`) | `10.72%–12.09%` HWUI jank (`46–52` missed deadlines) | `119.7–119.8 fps`, `0.03%–0.06%` SF jank (Stage 2 enhanced: `119.7–119.8 fps`, `0.03%`) | `119.7–119.8 fps`, `0.03%–0.07%` SF jank (`onDrawFrame p99 = 7.73 ms < 8.33 ms`, `199–206 MB`) | **-99.4% jank (`12.09%→0.07%`)**; full `120 Hz` headroom under `8.33 ms` |
| **Galaxy Z Fold5 Cover** (`904x2316`, `120 Hz`) | `7.78%–8.33%` HWUI jank (`34–36` missed deadlines) | `119.6–119.7 fps`, `0.03%–0.07%` SF jank | `119.6–119.7 fps`, `0.06%–0.07%` SF jank (`155–160 MB` PSS) | **-99.1% jank (`8.33%→0.07%`)** at `120 Hz` |
| **Galaxy Z Fold5 Inner** (live `lan` `120 Hz`) | — | `120.0 fps`, `0.00%` SF jank (`VHYT`, RTT `13/22 ms`; enhanced `ADFW` `15/28 ms`) | `120.0 fps`, `0.02%` SF jank (`REXU`, RTT `13/28 ms`; enhanced `JTAC` `17/31 ms`) | Smooth `120.0 fps` live play with `2.07 ms` `CALLBACK_TO_PUBLISH` p50 |
| **Galaxy S20+** (Android 13 / API 33, `60 Hz`, Stage 2) | `1.40%–1.86%` HWUI jank (`6–8` missed deadlines, `181–189 MB`) | `60.1 fps`, `0.06%` SF jank (`235–236 MB` PSS; `p2p` hit Kotlin 5.2 Wi-Fi Aware silences) | `60.1 fps`, `0.06%` SF jank (`1204/1204` SF On-time, `170.3 MB`; `p2p` `VHAH` `WIN`, `0` reconnects) | **-96.8% jank (`1.86%→0.06%`)**; C++ `P2PWiFi` completed `VHAH` cleanly |
| **Pixel Tablet** (`60 Hz`, parity / Stage 2) | — (host/bot peer) | `59.0–60.1 fps`, `0.07%–0.27%` SF jank | `60.1 fps`, `0.06%–0.07%` SF jank (`179–183 MB` PSS) | Meets `60 fps` / `<= 0.3%` SF jank at tablet resolution |
| **Pixel 6 / 6a** (low-end gate) | `not verified on hardware` | `not verified on hardware` | `not verified on hardware` | Deferred until a Pixel 6/6a device is attached |

**Attribution (A→B vs B→C):**
- **Frame consistency & 120 Hz headroom** come cleanly from the **Cocos2d-x renderer** (`A→B` eliminates nearly all deadline misses and achieves `120 Hz` on Fold5, matching `B→C`).
- **Memory footprint & Android 13 `P2PWiFi` stability** favor **C++ Ditto (`Arm C`)**: Arm C saves `50–80 MB` PSS over Arm B across offline runs (`189–206 MB` vs `259–289 MB`) because it drops the JVM/Kotlin Ditto layer, and Arm C completed live `P2PWiFi` match `VHAH` on S20+ (Android 13) with `0` reconnects while Arm B hit Kotlin `5.2.0` `WifiAwareStateManager` 3-second silences.

---

## Tradeoffs & Maintenance Costs Observed

1. **Cocos2d-x `v4` age and engine touchpoints:**
   - Official `v4` (`7a5282a...`, 2024-11-20) required NDK 27 / 16 KB alignment flags, pooling (`DrawNode`, `ClippingNode`, `Sprite`, `Scale9Sprite`, font-matched `Label`, card `Node`s) and bounded label-size caches to keep Fold5 `120 Hz` `onDrawFrame p99` under `8.33 ms`, plus `isCocosDirectorReady()` JNI guards in `AppDelegate.cpp` to avoid `0x0501` GL errors on early `onResume`/`onWindowFocusChanged`.
   - If the team wants long-term engine updates beyond a demo client, evaluate **Axmol** before expanding to full Raid/Lobby UI in C++.
2. **Draft C++ Data Streams (`5.4.0-dev`) dependencies:**
   - The stacked PR (`#28796–#28830`) required a local 16 KB ELF alignment fix ([002](002-android-16kb-native-alignment.md)) in the producer AAR (`a0cff102...`). That fix must land in `getditto/ditto` before shipping any production APK targeting Android 15+/16 KB devices.
   - Keeping game rules, `ArenaHero`, `ArenaWitness`, HLC, `RecordDocs`, `Leaderboard`, and Wire protobufs in Kotlin/`:shared` (while C++ handles Ditto + rendering) eliminated duplicate rules/codec drift and proved clean in `stage4-matrix` and `stage5-soak`.
3. **Android 13 `GameManager` behavior:**
   - On Samsung Android 13 (Galaxy S20+), `GameManager.getGameMode()` returns `UNSUPPORTED` (`0`), so `CocosEffectsChoice.AUTO` runs reduced effects unless overridden (`--es effects full`), whereas Android 17 devices (Pixel 10a, Pixel Tablet, Fold5) switch `PERFORMANCE` / `STANDARD` normally via `adb shell cmd game mode`.
4. **Remaining gaps (`001` & Pixel 6/6a):**
   - [001](001-cpp-destruction-android-transport-globals.md) (`~Ditto()` clearing process-global Android transport state) remains a static concern if anyone ever tried dual-SDK in one process—our single-instance `cppDitto` vs `kotlinDitto` flavor isolation avoids it completely.
   - Low-end Pixel 6/6a (`full` effects) was not tested (`not verified on hardware`).
