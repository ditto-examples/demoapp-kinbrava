# C++ Data Streams qualification and issue log

This directory tracks Android qualification of the draft C++ Data Streams stack for the
separate Cocos2d-x Arena POC. The interoperability target is C++ Android against unchanged Kotlin
Android. Swift/SpriteKit is only the visual and behavioral reference; Apple interoperability, Apple
code changes, and Apple devices are outside the POC gates. This is not a collection of Ditto
agent-skill findings; those belong in `docs/skill-findings/`.

## Scope

Initial stacked PR head:

- [#28796](https://github.com/getditto/ditto/pull/28796) — endpoint and topic binding
- [#28827](https://github.com/getditto/ditto/pull/28827) — connections and candidates
- [#28829](https://github.com/getditto/ditto/pull/28829) — messaging, send tracking, closure
- [#28830](https://github.com/getditto/ditto/pull/28830) — guide, example, changelog
- Pinned stack SHA: `201d6ef7f3876e4776f8f94cb784f9986b3792d2`

Record a new SHA in every report if the stack changes. A source-code concern is not a
confirmed SDK defect until it has a minimal reproduction and independent adversarial review.

## Status meanings

| Status | Meaning |
| --- | --- |
| `needs investigation` | A source concern, qualification gap, or unreproduced failure. Not an upstream bug claim. |
| `confirmed SDK defect` | Reproduced through the public API, alternate explanations tested, independently reviewed. |
| `PR regression` | Confirmed on the stacked PR and absent on the recorded base SDK. |
| `application defect` | Evidence points to POC, JNI, protobuf, lifecycle, or rules code. |
| `documented behavior` | Matches the draft contract, including unreliable delivery and closure semantics. |
| `resolved` | A fix is verified at a recorded commit; retain the original evidence. |

Only `confirmed SDK defect` and `PR regression` reports should be proposed as PR bug comments.
Qualification gaps can be reported as missing test coverage without calling them defects.

## Qualification evidence

- [Stage 1B Android build, runtime, and public-header smoke](stage1b-android-build.md): **PASS** for
  the C++↔C++ Stage 1B scope at `201d6ef7f3876e4776f8f94cb784f9986b3792d2` plus the recorded local
  16 KB patch. All four ABIs built; public-header linking, native DQL/restart persistence,
  off-render-thread observers, fail-closed configuration, and physical reliable/unreliable streams
  passed. Final AAR SHA-256 is `a0cff10251ff777870f89f0ab6fb3b8452dbd8ac0fb22229ed370edd9b44ef18`.
  A clean Maven-only consumer also passes dependency resolution, native loading, DQL/restart/
  configuration checks, static 16 KB checks, and (re-verified 2026-11-27 on the exact unchanged APK
  after an initial 2026-11-25 transient TCP-discovery timeout) both reliable (Tablet↔Fold5,
  Tablet↔Pixel 10a) and unreliable (Tablet↔Pixel 10a) raw-byte streams. See
  [003](003-maven-consumer-reliable-tcp-discovery.md).
- [Confirmed 16 KB-page runtime](stage1b-android-build.md#confirmed-16-kb-page-runtime): **PASS** on
  a cold-booted Android 17/API 37 arm64 `google_apis_ps16k` emulator reporting `PAGE_SIZE=16384`.
  Native load, `Ditto::open`, parameterized DQL, observer delivery, force-stop/read-only restart,
  reliable five-message echo, and unreliable five-message echo all passed. The physical Pixel Tablet
  was the TCP stream server. This is emulator correctness evidence, not hardware radio/performance
  qualification.
- [Document-only mixed-SDK evidence](stage1b-android-build.md#document-only-ckotlin-interoperability):
  **PASS** for C++ `5.4.0-dev` document write/merge/restart and physical synchronization to unchanged
  Kotlin `5.2.0`. The Fold5 received the two-player match and both results and ranked the isolated
  event correctly; a clean Kotlin reader on Pixel 10a independently verified the merged match and
  exactly one result per hero through public DQL. No claims or Arena streams were used for that
  document-only gate. Reconnect, stress/soak, radio, thermal, and performance gates remain open.
- [Mixed-SDK Arena match](stage1b-android-build.md#mixed-sdk-arena-match-c-and-kotlin):
  **PASS** for a thin C++↔Kotlin Arena match on physical hardware. C++ `5.4.0-dev` carried the raw
  stream bytes; every rule (the shared hero, the witness, the HLC, the end rules and the records) stayed
  in `shared`. Both peer-key roles passed: the C++ peer in the lower role (`LOWER/connect`) and in the
  higher role (`HIGHER/accept`). Both sides computed the same death stamp, agreed the complementary
  outcomes, and wrote exactly one non-claimable record per hero. Double-KO and timeout gates were
  **not** exercised.
- [Android Arena recovery](stage1b-android-build.md#android-arena-recovery): **PASS** on the physical
  Pixel Tablet C++ POC and unchanged Fold5 Kotlin app. Clean lower-key reconnect (`RC7C`) and
  higher-key abandoned-stream recovery (`RU7A`) each reopened only `rr_live`, retained one `rr_ctrl`,
  ended with two active streams, and produced exactly two complementary confirmed results with no
  claims. The ungraceful run observed 44 stale messages and one stale close rejected by generation.
  Double-KO, timeout, and document-fallback decision paths remain unexercised.
- [Offline Cocos deterministic renderer, Arm B, Stage 2 enhanced, and Stage 5 qualification](stage1b-android-build.md#offline-cocos-deterministic-renderer-arm-b-wiring-and-abc-baselines):
  **PASS ON ATTACHED HARDWARE (2026-11-26/27)**. `OpenGL error 0x0501` is fixed in `AppDelegate.cpp`,
  Arm B (`kotlinDitto`, `:android:net`) is wired, state-matched Arm A vs Arm C visual parity matches
  across Pixel 10a, Pixel Tablet, Fold5 inner, and Fold5 cover (`904x2316`) with user visual sign-off,
  and Stages 3–5 + separately measured Stage 2 enhanced-animation baselines, 20 s Perfetto traces,
  live `effects=full` matches (`transports=lan` on Pixel 10a/Fold5; `transports=p2p` `VHAH` on Galaxy
  S20+ Android 13), device HWASAN (`UDYC`), and a 30-min soak (`1823 s`) all passed (`0.00%–0.13%`
  missed vsyncs on Arms B/C vs `1.40%–12.09%` HWUI jank on Arm A). See
  [POC Go/No-Go recommendation](poc-recommendation.md) (Deliverable 7). Low-end Pixel 6/6a
  (`not verified on hardware`) is deferred.

## Index

| Report | Status | Summary |
| --- | --- | --- |
| [001](001-cpp-destruction-android-transport-globals.md) | needs investigation | Static concern: C++ destruction may clear process-global Android transport state used by a live Kotlin instance. No runtime reproduction yet. |
| [002](002-android-16kb-native-alignment.md) | resolved locally | Independently reviewed SDK packaging defect: original `libditto.so` and bundled STL used 4 KB ELF alignment. Local producer patch passes static checks, 4 KB physical regression, and native/DQL/restart/stream checks on a confirmed 16 KB emulator. |
| [003](003-maven-consumer-reliable-tcp-discovery.md) | resolved | Single 2026-11-25 TCP-discovery timeout did not reproduce on 2026-11-27; exact unchanged APK `f007a90c...` passed reliable Tablet↔Fold5, reliable Tablet↔Pixel 10a, and unreliable Tablet↔Pixel 10a. |
| [POC Recommendation](poc-recommendation.md) | complete | Deliverable 7 Go/No-Go synthesis across Arms A/B/C, Stage 2 enhanced, Stage 5, S20+ Android 13, HWASAN, soak, and Maven consumer checks. |

## Next tasks

All attached-hardware POC gates (Stages 0–5, Stage 2 enhanced animations, Galaxy S20+ Android 13 +
`P2PWiFi`, and the clean Maven consumer stream checks) are complete. See [next-tasks.md](next-tasks.md)
and [poc-recommendation.md](poc-recommendation.md); only low-end Pixel 6/6a (`not verified on
hardware`) remains deferred until a device is attached.

## Triage workflow

1. Record the complete environment, peer matrix, exact SHAs, configuration, and raw evidence.
2. Reproduce without Cocos, then reduce away JNI/session code where possible.
3. Compare the PR stack with its base and reverse bind/connect roles where relevant.
4. Distinguish reliable from unreliable delivery and `SENT` from application-level receipt.
5. Test C++↔C++ and the affected C++↔Kotlin direction on physical Android hardware.
6. Ask an independent adversarial reviewer to disprove the SDK-defect hypothesis.
7. Classify the result and only then prepare an upstream-ready Markdown report.

Use [_TEMPLATE.md](_TEMPLATE.md) for each investigation. Do not include licenses, application
IDs that are secret, tokens, user data, or other credentials in logs or reports.
