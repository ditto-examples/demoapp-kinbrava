# Next tasks — small context-safe work items

This is the continuation point for the Android Cocos2d-x/C++ POC. Work on branch
`android-cplusplus`; do not create another branch for follow-ups. Do not commit or push unless the
user asks. Keep production Android unchanged apart from the existing inert replay hook.

Read `docs/superpowers/plans/2026-11-25-android-cocos2dx-poc.md` for the authoritative gates and
`stage1b-android-build.md` for completed evidence. Document-only C++↔Kotlin interoperability, the
16 KB emulator runtime gate, the thin C++↔Kotlin Arena match (Task 3), and Android recovery (Task 4)
have passed; do not claim radio/thermal/performance qualification or animation parity yet. The target
is Android running C++. Swift/SpriteKit is a visual and behavioral reference only: there is no C++↔Swift
interoperability gate, no Apple code change, and no Apple-device requirement.

## Current checkpoint

- Final locally patched AAR SHA-256:
  `a0cff10251ff777870f89f0ab6fb3b8452dbd8ac0fb22229ed370edd9b44ef18`.
- C++↔C++ DQL/restart/observer/configuration and physical reliable/unreliable raw-byte streams pass
  in the POC app.
- Merged `origin/main` at `48093761bf96e9c45a51e2787b75ec2783b082f1` without committing. Arena
  protocol 8 and its shared `ArenaEndRules`/HLC/`ArenaWitness` behavior are now the required baseline.
- The clean temporary Maven-only consumer builds with only
  `implementation("com.ditto:ditto-cpp:5.4.0-dev")`; transitives and all native libraries resolve.
- **Task 1 passed on re-verification (2026-11-27):** after a single 2026-11-25 TCP-discovery timeout
  ([003](003-maven-consumer-reliable-tcp-discovery.md)), the exact unchanged consumer debug APK
  (`f007a90c89ff53803beb9250e63d06cc47fcdb54436cf72bd090f63b48518951`) passed reliable Pixel
  Tablet ↔ Pixel 10a (`5 × 4096 B`), unreliable Pixel Tablet ↔ Pixel 10a (`5 × 1024 B`,
  `max_send_size=1410`), and reliable Pixel Tablet ↔ Galaxy Z Fold5 (`5 × 4096 B`).
- On the physical Pixel Tablet it passes native load, DQL write/restart verify, off-main-thread
  observer delivery, disabled/no-sync fail-closed checks, and every static ELF/ZIP 16 KB check.
- Maven consumer APK SHA-256:
  `f007a90c89ff53803beb9250e63d06cc47fcdb54436cf72bd090f63b48518951`.
- Every attached physical Android device reports `PAGE_SIZE=4096`. The cold-booted `Ditto_16KB`
  Android 17/API 37 arm64 emulator reports `PAGE_SIZE=16384`; native load, DQL/restart, and reliable/
  unreliable C++↔C++ streams to the physical Pixel Tablet all passed there.
- Pixel Tablet, Pixel 10a, and Galaxy Z Fold5 are connected through adb. Recovery uses the Pixel
  Tablet and Fold5 only; the Pixel 10a's earlier TCP failure was a network-layer issue, not evidence
  of a Ditto defect.
- **Task 2 passed on physical peers.** C++ `5.4.0-dev` on Pixel Tablet wrote/merged `dev/CPPC`,
  wrote exactly one result per hero, and passed force-stop/read-only restart verification. Unchanged
  Kotlin `5.2.0` on Fold5 received the match/results over explicit TCP and ranked the isolated event;
  a clean Kotlin `5.2.0` reader on Pixel 10a verified the merged match and both results through public
  DQL. Final POC APK SHA-256:
  `d2a4389979db9e514b0d4ef3cc09d85b6aa31146806157f7622acb9ecdf45e1a`.
- **Task 3 passed on physical peers (2026-11-25).** C++ `5.4.0-dev` on Pixel Tablet carried the
  raw stream bytes only; the shared `ArenaHero`, `ArenaWitness`, `HlcClock`, `EndTracker`,
  `ArenaEndRules`, `Balance` and `RecordDocs` stayed in Kotlin/`shared`. Both peer-key roles passed
  on the Fold5 with unchanged Kotlin `5.2.0`: C++ lower (`role=LOWER/connect`, `match=CP1E`) and C++
  higher (`role=HIGHER/accept`, `match=CP1G`). Both sides computed the same death stamp, agreed the
  complementary outcomes, and wrote exactly one non-claimable record per hero
  (`RECORDS PASS … exactlyOnePerHero=true outcomes=LOSE/WIN complementary=true noClaims=true`).
  Final POC APK SHA-256:
  `d2572333f90809fbf365d83264b2ec431a87039fc112b20ac6141410f5af273a`.
- **Task 3 re-verified independently on physical peers (2026-11-26).** Both peer-key roles were
  re-driven on the Fold5 and a separate, read-only Kotlin `5.2.0` DQL reader (its own Ditto
  instance, no writes, no streams, no claims) verified each match's records: C++ lower
  (`role=LOWER/connect`, `match=NACW`) and C++ higher (`role=HIGHER/accept`, `match=WVMY`). Both
  matches are now **replay-verified on both sides** over the same 34 log entries, with the same death
  stamp computed from opposite sides (`Hlc(ms=259048731, counter=0)` and `Hlc(ms=250740746, counter=0)`),
  complementary outcomes, exactly one non-claimable record per hero, and zero claims
  (`PASS sdk=5.2.0 match=… arenaResults=2 exactlyOnePerHero=true outcomes=lose/win
  confirmedEnds=true noClaims=true writes=false`). POC APK SHA-256:
  `a1269389024fd19bfdfc8a358fce731db19059f2d14259c264d56fa836becd9b`. The reader pairs records by
  match id and hero ids, **not** by the opponent's event label: the unchanged Kotlin phone writes its
  own local event label (`null` in event mode) while the C++ phone writes `C++ Arena Smoke 🧪`.
- **Task 4 passed on physical peers (2026-11-25).** Clean `RC7C` used profile `lo1`
  (`LOWER/connect`) and ungraceful `RU7A` used `default` (`HIGHER/accept`). Each retained one
  `rr_ctrl`, reopened `rr_live` once, and had two active streams at reopen. `RU7A` rejected 44 stale
  messages and one stale close from the abandoned generation. Both wrote exactly two complementary
  confirmed records with no claims. Recovery POC APK SHA-256:
  `9f9c1afd8d4a6952114a0de3f5af5f38ffbd1e22c80f8f92f7e89d70b10f367a`.
- **Stages 3, 4 & Stage 5 (Pixel 10a + Pixel Tablet) complete (2026-11-26/27).**
  - **Stage 3:** Persisted emoji/non-ASCII hero/event/bot reload and BACK lobby cancellation
    (`LV31`→`LV32`), 3-peer forced TCP relay (`RFCW90F7G4B` → Pixel Tablet `192.168.0.16:4040` →
    `5C091JEA328801` across `runs`, `arenaResults`, `claims`), non-bot C++↔Kotlin 5.2 ranking via
    `Leaderboard.arenaWins` (`S3NB`, `S3W2`), bot exclusion (`S3BT`), mid-`LIVE` leave (`S3LV`,
    `ML01`), and process death before record write + relaunch (`S3PD`→`S3OK`) all passed.
  - **Stage 4:** `ends.<playerId>` fallback (`FBC1`, `FBK1`), crossing double-KO (`DK01`, `DK02`),
    immediate `onNewIntent` replace (`IC01`→`IC02`), `dropLive 4:abandon` (`DL02`), ungraceful peer
    kill (`UK01`), background/foreground + fold/rotation mid-`LIVE` (`FG01`), 2 s/10 s `dqlDelay`
    fault injection (`DQ02`, `DQ10`), 180 s match timeout (`T180`), `rr_live` conflation (`WVND`),
    `rr_ctrl` overflow recovery (`CRUC`), refused duplicate streams (`streamRaceTest`), connect
    cancellation (`HEVD`), host ASAN/UBSAN (`callbacks=3`), and a 20-match / 53-stream-cycle
    mixed-SDK soak (`20/20 PASS`, `pidSame=yes`, `+27.1 MB` PSS, `CALLBACK_TO_PUBLISH p50 =
    2.33–6.01 ms`) all passed.
  - **Stage 5 (pooled release, Pixel 10a + Pixel Tablet + Galaxy Z Fold5):** `ArenaShellScene.cpp` pooled
    `ClippingNode`, `Sprite`, `Scale9Sprite`, font-matched `Label`, and card `Node`s + 512-entry
    `textSizeCache`; `AppDelegate.cpp` added `isCocosDirectorReady()` JNI guard. On Pixel 10a
    offline `standard/full`, Arms B/C hit `60.0–60.1 fps` / `0.00%` SF jank / `0` App Deadline
    Missed (`onDrawFrame` p90/p99 `17.48–17.73 / 19.20–19.57 ms` vs `21.03–21.82 / 23.91–23.98 ms`
    pre-pool) vs Arm A `2.25%` gfxinfo jank / `6` App Deadline Missed / `3` Dropped Frames. Live
    `transports=lan` Pixel 10a ↔ Pixel Tablet: Arm C `58.4–59.5 fps`, `0.04–0.12%` SF jank,
    `1198/1199` On-time Present (`0` App Deadline Missed, `0` Dropped Frames), RTT p50/p95
    `16–17 / 21–29 ms` (vs Arm A `13–15 / 20–75 ms`, `6` App Deadline Missed, `5` Dropped Frames).
    On **Galaxy Z Fold5 (`RFCW90F7G4B`)** post-pool: Inner (`1812x2176`, `120 Hz`) hit
    `119.7–119.8 fps` / `0.03%–0.07%` SF jank across all modes (Arm B `248.9–250.0 MB` PSS, Arm C
    `198.8–200.2 MB` PSS); Cover (`CLOSED`, `904x2316`, `120 Hz`) hit `119.7 fps` / `0.03%–0.07%`
    SF jank (Arm B `212.3–215.7 MB`, Arm C `155.4–157.5 MB`); Perfetto 20 s Fold5 Inner cut Arm C
    `onDrawFrame` `p90/p99` from `15.51 / 19.88 ms` to `6.26 / 7.73 ms` (`-59.6% / -61.1%`, all
    under `8.33 ms`) and `GLThread` CPU from `9,407.4 ms` to `7,392.0 ms` (`-21.4%`); live 120 Hz
    `transports=lan` Fold5 ↔ Pixel Tablet hit `120.0 fps` / `0.02%` SF jank (`1/4125` missed) for
    Arm C (`REXU`, `RTT p50/p95 = 13/28 ms`, `CALLBACK_TO_PUBLISH p50 = 2.07 ms`) and `120.0 fps` /
    `0.00%` SF jank (`0/4865` missed) for Arm B (`VHYT`, `RTT p50/p95 = 13/22 ms`). User approved
    the Arm A vs Arm C parity sheets (`build/ditto-cpp-replay/visual-approval/`), and post-pool Fold5
    inner/cover captures matched. Device HWASAN (`UDYC` with `arenaSudden 15`) passed with `0`
    HWASAN errors or tombstones. 30-min `effects=full` / `standard` soak (`1823 s`) completed 8 cold
    restarts + 66 continuous `onNewIntent` cycles (`pid=32109`, `0` crashes, `0` new tombstones,
    `60.0 fps` / `0.00%` SF jank, `+38.0 MB` PSS).
  - **Completed:** Stage 2 enhanced animations + Galaxy S20+ (Android 13 / API 33, `P2PWiFi` `VHAH`),
    clean Maven consumer stream checks ([003](003-maven-consumer-reliable-tcp-discovery.md) resolved
    2026-11-27), and Deliverable 7 ([POC Go/No-Go recommendation](poc-recommendation.md)).
  - **Deferred / not verified on hardware:** low-end Pixel 6/6a (`full` effects gate, not attached).

Temporary clean consumer (not repository content):

```text
/private/var/folders/g0/pr8bp8xj75x8btfr4pjwpktr0000gn/T/opencode/ditto-cpp-maven-consumer
```

Draft SDK worktree (contains the recorded local patch; do not call it unedited):

```text
/Users/labeaaa/Developer/ditto-cpp-datastreams-201d6ef
```

## Task 1 — Finish only the Maven-consumer stream check — COMPLETE (2026-11-27)

**Scope:** when this isolated consumer follow-up is resumed, run its reliable and unreliable raw-byte
smokes. No Arena code. The user-directed Android recovery gate takes precedence over this paused item.

1. Install its existing debug APK on the Fold5 and Pixel 10a. The Pixel Tablet already has it.
2. Run Pixel Tablet as server at `192.168.0.16:4040`, Fold5 as `reliableClient`, then Pixel 10a as
   `unreliableClient`. Use the same five-message/payload assertions as the POC.
3. Save filtered logs under ignored `build/` with `ditto-cpp-maven-consumer-*` names.
4. If both pass, mark the corresponding Stage 1B checkbox complete and update the two paragraphs
   that say Maven streams remain open. If either fails, stop and create a minimal issue record;
   do not start mixed-SDK work in the same context.

**Stop after:** the two stream results and documentation are recorded.

Useful commands:

```sh
CONSUMER=/private/var/folders/g0/pr8bp8xj75x8btfr4pjwpktr0000gn/T/opencode/ditto-cpp-maven-consumer
APK="$CONSUMER/app/build/outputs/apk/debug/app-debug.apk"
python3 android-cocos/tools/check_16kb.py "$APK"
adb -s RFCW90F7G4B install -r "$APK"
adb -s 5C091JEA328801 install -r "$APK"
```

Launch component: `example.dittocpp.consumer/.MainActivity`. Modes and extras are identical to the
POC (`dittoCppSmoke`, `dittoCppTcpServer`). Force-stop between launches.

## Task 2 — Document-only mixed-SDK spike — COMPLETE

**Scope:** prove C++ DQL interoperability before adding Arena streams.

**Completed 2026-11-25:** all four checks passed on physical Android peers. See the document-only
section of [stage1b-android-build.md](stage1b-android-build.md) for exact devices, hashes, roles,
transport, assertions, and logs. The match uses the existing `dev` discovery scope; result records
use the isolated `C++ Document Smoke 🧪` event and remain non-claimable. No production Android source
was changed for this spike.

1. Add the smallest reusable native DQL/JNI facade needed by the POC; keep blocking calls off the
   render and session threads.
2. From C++, upsert one existing-shape `arenaMatches` document and one test `arenaResults` document
   built by shared Kotlin rules. Use an isolated test event and no claims.
3. Read/merge both from unchanged Kotlin 5.2 on a physical Android peer. Verify whole-collection
   `runs`, `arenaResults`, and `claims` subscriptions are registered for relay behavior.
4. Verify restart persistence and exactly one result per hero. Do not add leaderboard UI.

**Stop after:** document sync/merge evidence and focused tests. Do not implement animation.

## Task 3 — Stream-envelope mixed-SDK spike — COMPLETE

**Scope:** one thin C++↔Kotlin Arena match using existing Wire `Envelope` bytes and shared rules.

**Completed 2026-11-25:** the match/record gate passed on physical Android peers in **both** C++
peer-key roles. See the mixed-SDK Arena match section of
[stage1b-android-build.md](stage1b-android-build.md) for exact devices, hashes, roles, transport,
assertions, and logs. The isolated event `C++ Arena Smoke 🧪` keeps the records non-claimable
(`codeHash = null`, `hasBots = true`, no claim written). No production Android source was changed.

1. Add only the required JNI byte-array/session bridge and native `rr_ctrl`/`rr_live` handling.
2. Reuse protocol 8, Hello/rules checks, the lower-peer-key connection rule, and
   sequencing/deduplication. Use the merged shared rules: HLC-stamped casts/ends on the shared match
   clock (`Pong.responder_time_ms`), `ArenaWitness` log sequencing/replay, repeated `ArenaKo` plus
   `arenaMatches` `ends.<playerId>` fallback, and `ArenaEndRules` over both heroes' ends. Never decide
   a result from one phone's KO/timeout alone. Use the deterministic replay's cast/hit/KO script where
   practical without bypassing those rules.
3. Run on physical Android hardware with C++ in both lower and higher peer-key roles.
4. Confirm exactly one correct result per hero is readable by the Kotlin peer.

**Stop after:** the C++↔Kotlin match/record gate and logs. No enhanced effects.

### How the run is driven

- The C++ peer: `am start -n com.ditto.runeraid.cocos/.MainActivity --es dittoCppArena create:<id>
  --es dittoCppProfile <name>`. The match id must be fresh per run (a stale document from an earlier
  run still lists the other phone's old player entry, so the Kotlin lobby will not list it as
  joinable). The profile selects the C++ peer's persistence directory, and therefore its peer key;
  the C++ peer derives its role with the shared `ArenaRules.iConnect`.
- The unchanged Kotlin peer:
  `am start -n com.ditto.runeraid/.android.MainActivity --es tcpConnect 192.168.0.16:4040 --es arena
  join --ez autoPlay true --es classId mage --es event 'C++ Arena Smoke 🧪' --ez splash false`.
- Force-stop both apps between runs, and clear logcat on both, so one run's evidence is one file.
- The two roles are selected by the C++ peer's peer key relative to the Kotlin peer's
  (`pkAocCgkMDFKMT6jD…` on the Fold5). Profile `lo1` is lower, profile `default` is higher.
- Use the **Fold5** as the Kotlin peer for replay-verified runs. The Pixel 10a's link to the tablet is
  poor enough that `rr_ctrl` can gap for ~3 s, which trips the unchanged Kotlin peer's 3-second
  silence timer: both sides then close and reconnect, one log entry is lost, and the replay cannot be
  verified even though the result and the records still agree. That is a radio effect, not a Ditto
  defect.
- Capture with `adb logcat -v threadtime > file` running in the background for the whole run. The
  on-device ring buffer is small and rotates during a match, which can drop the middle of the log.

## Task 4 — Android recovery only — COMPLETE

**Scope:** one clean reconnect and one ungraceful peer disappearance between the physical Pixel Tablet
(C++ POC) and Galaxy Z Fold5 (unchanged Kotlin production app). Cover both C++ peer-key roles across
the two tests: profile `lo1` supplies the lower C++ key and `default` the higher C++ key. Use a fresh
match ID for every run and the isolated event `C++ Arena Smoke 🧪`.

1. Verify that stale native callbacks and stale messages cannot mutate a new match, and that
   stream-generation rejection is observed rather than merely inferred from code.
2. Verify that reconnect neither gets stuck nor creates duplicate streams.
3. Verify that exactly one correct result per hero survives recovery, with no duplicate records or
   claims, and that both peers derive complementary outcomes through the shared rules.
4. Record the clean and ungraceful scenarios separately. Do not claim double-KO, timeout, or
   document-fallback decision coverage unless those paths are actually exercised.
5. Use the Fold5 as the Kotlin peer. Do not substitute the Pixel 10a or reinterpret its previous TCP
   failure as a Ditto defect.

**Completed 2026-11-25:** clean `RC7C` and ungraceful `RU7A` passed with the required physical
recovery, stale-generation, stream-uniqueness, complementary-outcome, and record assertions. See
[stage1b-android-build.md](stage1b-android-build.md#android-arena-recovery). Broader soak/stress,
double-KO, timeout, and document-fallback decision coverage remain separate.

## Task 5 — Android Cocos renderer parity — CURRENT GATE

**Scope:** after recovery passes, run deterministic replay `rogue_mage_v1` and match the existing
game's layout, assets, timing, input, effects, KO, and result behavior. Use Swift/SpriteKit only as
the reference; do not change Apple code or require Apple hardware. Validate on the physical Fold5,
Pixel Tablet, and a lower-end Pixel, then run the controlled Compose/Kotlin, Cocos/Kotlin-network,
and Cocos/C++-network comparison. Keep enhanced-animation work out of the parity workload.

**Completed evidence (2026-11-26):**

- Kotlin owns replay/combat, immutable snapshots, presentation, and layout; C++ only renders and
  handles touch visuals. Scene/EGL recreation reuses the latest snapshot and repeated launch does
  not restart replay. Ordinary and unknown-replay launches remain on the inert shell.
- `AppDelegate.cpp` resolves startup `OpenGL error 0x0501` via `backend::ProgramCache::getInstance()`.
- Arm B (`kotlinDitto`, `com.ditto.runeraid.cocos.kotlin`) is wired to `:android:net` (`DittoService`,
  `TableClient`, `ArenaClient`) without C++ Ditto. Both `cppDitto` and `kotlinDitto` pass 47 unit
  tests per flavor, including 7,680 `ArenaDuelLayout` vectors.
- State-matched Arm A vs Arm C visual parity (`dense`, `dense-weak`, `result`) matches on Pixel 10a,
  Pixel Tablet, Fold5 inner, and valid awake/unlocked Fold5 cover (`904x2316`, `CLOSED`).
- Controlled signed release A/B/C baselines + 20 s Perfetto traces ran on Pixel 10a, Pixel Tablet,
  Fold5 inner, and Fold5 cover; results are in
  [stage1b-android-build.md](stage1b-android-build.md#offline-cocos-deterministic-renderer-arm-b-wiring-and-abc-baselines)
  and [android-cocos/REPLAY.md](../../android-cocos/REPLAY.md).

**Status (2026-11-27):**

1. Low-end Pixel 6/6a full-effects gate deferred (`not verified on hardware`). Galaxy S20+
   (Android 13 / API 33) Stage 2 A/B/C baselines, 20 s Perfetto trace, and live `effects=full`
   `P2PWiFi` match (`VHAH`) passed on `2026-11-27` (`stage1b-android-build.md` §8).
2. Clean Maven consumer reliable/unreliable stream smoke ([003](003-maven-consumer-reliable-tcp-discovery.md))
   resolved & passed on `2026-11-27` on the exact unchanged APK `f007a90c...`.

## Later independent tasks

- **COMPLETE:** confirmed `PAGE_SIZE=16384` Android 17 emulator; native load, DQL/restart, and both
  stream modes passed. See [stage1b-android-build.md](stage1b-android-build.md#confirmed-16-kb-page-runtime).
- **COMPLETE:** three-peer forced relay (`RFCW90F7G4B` → `192.168.0.16:4040` → `5C091JEA328801`),
  20 mixed matches / 53 reconnect cycles (`20/20 PASS`), reliable/unreliable floods, 30-min soak
  (`1823 s`), host ASAN/UBSAN, device HWASAN, user visual parity sign-off, Pixel 10a / Pixel Tablet /
  Fold5 inner & cover offline + live `transports=lan` parity qualification, the separately
  measured Stage 2 enhanced-animation workload (offline A/B/C, 20 s Perfetto traces, live
  `effects=full` `transports=lan`, and interactive touch/lift/drag verification), Galaxy S20+
  (Android 13 / API 33) Stage 2 A/B/C baselines, Perfetto trace, and live `P2PWiFi` verification
  (`VHAH`), clean Maven consumer reliable/unreliable streams (`003`), and Deliverable 7
  [POC recommendation](poc-recommendation.md).
- **DEFERRED:** Pixel 6/6a low-end hardware verification (`not verified on hardware`, deferred).

## Housekeeping at the end of every task

- Record exact device, OS, ABI, build type, SDK/AAR hash, roles, transports, and result.
- Keep credentials only in git-ignored `ditto.properties`; never print them into reports.
- Leave test apps force-stopped and restore any production app preferences/settings touched.
- Update `docs/ditto-cpp-datastreams/README.md`, the Stage 1B report, and the authoritative plan.
- Do not silently work around a suspected SDK defect; use the minimal-reproduction and independent
  adversarial-review protocol.
