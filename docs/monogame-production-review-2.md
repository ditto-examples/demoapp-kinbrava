# Second MonoGame release review

**Hold the Windows and Linux Steam release.** Three fresh reviewers started from commit `1af449a`. They examined the desktop game, the Kotlin rules process, the Ditto and C++ integration, the generated protobuf boundary, the Windows and Linux depots, and their tests. They compared contested game behavior with the shipping Apple and Android code.

The reviewers submitted their findings independently. Each then examined the pooled findings and voted on the specific failure. The following changes received three affirmative votes apiece. One proposed change was rejected by all three. Removing a player from the Raid lobby can renumber later seats, but the host sends every player a new authoritative Welcome before play starts. The existing slot handling was kept.

| Finding | Correction and evidence |
| --- | --- |
| Mixed-client Arena verdicts | Desktop now uses the reported opponent end for adjudication, as the mobile clients do. The witness can flag disagreement. A regression exercises an opponent whose report differs from the local reconstruction. |
| Double knockouts | The rules now restore the survivor and reverse the loser's disallowed final blow before computing the result statistics. Tests cover both sides of a double knockout. |
| Opponent weakness and knockout indicators | The desktop projection carries the opponent's reported element and both fighters' knockout flags. The renderer and bot receive the values already present in game state. |
| Duplicate Raid casts | The host remembers the last 64 cast IDs per player. The network check repeats a cast and verifies that a subsequent distinct cast still gets a response. |
| Duplicate tournament casts | The booth suppresses repeats within the appropriate player and match attempt. Tests exercise real fighter links in both tournament formats. |
| Same-match tournament replay and restart | A new attempt clears the previous outcome, hand and selection. Leaving a result for the ladder preserves the match identity needed to receive the next attempt. The tests cover reliable phase messages and a slower tournament document. |
| Tournament number keys | A live fighter can select a card by number with a tournament session. A Linux graphical check sent real keyboard input before and after a replay and used the mouse to return to the ladder. |
| Edits to registered heroes | The next saved hero selection follows the player into compatible open registrations. Multi-peer tests check the hero name, class and identity while preserving the entry's timestamp and team. Frozen bracket seats retain their historical hero. |
| Offline Arena scores and claims | Arena now shares the main local Ditto store. Existing results and claim receipts are imported locally. A packaged Linux test with external networking disabled checked a legacy prize hash, a claimed receipt, a new award and the normal leaderboard. |
| Long-running booths | The host releases closed stream wrappers and their sequence counters. Raid seats now own their last-seen time and last-known identity, and each active tournament guest owns its ping timestamp. A returning fighter keeps their name and device code. Checks cover stream disposal and reconnect on both topics, absent presence metadata, bot labels and guest ping samples. |
| Windows startup dependency | The supplied AccessKit DLL imports `VCRUNTIME140.dll`. The previous archive held it only in the JVM's private directory. Publishing now stages it beside the executable and fails if the target runtime is missing. |

## What ran

| Environment | Observed result |
| --- | --- |
| Apple build host | All 13 steps in this revision’s full build passed, including Swift and Kotlin protobuf tests, the shared rules, C++ effects and both mobile builds. The separate Apple scene suite passed 60 tests. Both Raid and Arena balance simulations completed. |
| Ubuntu ARM64 guest and emulated x64 Steam Linux Runtime 4 | Both packages passed the 66 protobuf fixtures, profile recovery, practice, stream reconnect, Raid prizes and 1v1 tournaments. ARM64 also passed 2v2 tournament recovery, offline Arena records and a two-peer Arena match. The ARM64 graphical test exercised number keys, the result button and replay. The Linux accessibility service (AT-SPI) opened the hero editor and activated Save hero. The x64 graphical test opened the game and played into a 2v2 duel. |
| Native Swift player on an iPhone simulator and packaged MonoGame on Linux ARM64 | The two clients discovered each other over Ditto TCP and played a 1v1 Arena match. After the Swift player's controlled knockout, Linux displayed **Victory** and Swift displayed **Defeat**. The double-knockout cases were exercised separately in the rules tests. |
| Kotlin/Cocos player on an Android emulator and packaged x64 Linux Raid host | The Android player joined the table. The Linux host accepted its cast. |
| Release archives | Every archived file matched the publish directory for its target. All 179 canonical mobile art and font files matched byte for byte. The Windows ZIP contains the VC runtime beside the game executable, with the same bytes as the target JVM copy. |

The emulated x64 2v2 check missed its 90-second deadline twice from a Mac-shared install directory. One run reached host recovery. The check also timed out from a fresh extraction on the guest filesystem, with four registrations and no private hands yet. A separate x64 offline-claims check missed its 20-second deadline. With a four-CPU container and the JVM set to two processors, serial GC and first-tier compilation, the same x64 archive recovered the offline claim and both Arena peers saved their result. The 2v2 check still missed its deadline. The ARM64 checks passed with the original deadlines. The panel could not isolate the cause from those runs. The follow-up below records the fixes and retests.

## Follow-up on tournament readiness and claim lookup

Three reviewers agreed on each correction. The previous build also passed both x64 checks in a fresh run, so the original timeouts were intermittent.

- **Tournament connections.** Ditto can deliver queued packets during the call to open a stream. The booth now preserves those packets until it has their stream handle. A control build with the previous behavior failed the regression that delivers HELLO and READY during open and then sends a live packet. Both Linux packages passed with the fix.
- **Fighter readiness.** A fighter retries HELLO every two seconds until the booth welcomes it into the expected match. It then retries READY until its seat is acknowledged or the match advances. The booth confirms the first READY to the room, answers a duplicate directly, and preserves a reconnected fighter's seat when the superseded peer disconnects. The regression deliberately withholds messages on a healthy link and checks a spectator stays quiet. One ARM64 run exposed a called match stuck waiting for a fighter. Its log recorded the stall but could not identify which handshake message had gone missing.
- **Event screens and claims.** The game now starts one stateless event-rules JVM on demand and reuses it between screens. A cancelled or broken request cannot deliver its response to the next caller. Successive lookups of the same normalized code reuse its digest and still read the current claim records. In an x64 probe alternating claimed and unclaimed records, the median repeat lookup went from 77 ms to 6 ms. This is a local measurement under emulation.
- **Acceptance checks.** The checks retain assertions for migrated prizes, roster identity, private hands, cast handling, forfeits and recovered brackets. Each offline operation has its own 20-second limit. Tournament checks identify the stalled phase and have a five-minute overall limit. The positive registration checks read the live booth's store. The frozen-roster test still closes and reopens the fighter's store.

The final packages passed the stream, event-worker, 1v1, 2v2 and offline-claims checks on Ubuntu ARM64 and on emulated x64 in Steam Linux Runtime 4 using default JVM settings. Two x64 runs completed 2v2 recovery in 27.7 and 35.7 seconds. The offline leaderboard and claim checks finished 7.9 and 9.2 seconds after launch. Both Arena peers subsequently saved the result on each run.

A separate 2v2 run on each Linux architecture used five OS processes, each with its own Ditto store and event-rules worker. All four fighters received private hands, the booth accepted a cast from every slot, and all four observed the winning team after the final. The x64 graphical check also exercised card selection before and after replay and returning to the ladder with the mouse.

The packaged ARM64 player also joined the Swift simulator host, received a private hand and cast. On the first Android-emulator run against the final x64 host, one player took a seat but the host timed out waiting for an accepted cast. Repeating with the same package succeeded. The cause of that intermittent mixed-client failure remains open.

## Remaining release gates

- Run the Windows x64 depot on a clean Windows machine, launch it from Steam, and check the GPU, controller, accessibility and camera paths. Checking the packaged DLLs does not exercise the Windows loader or the game window.
- Repeat the 2v2 recovery and offline-claims checks with default settings on native Linux x64, then launch the depot through the Steam client and play using only a controller. The x64 test environment here is Valve's Steam Linux Runtime under CPU emulation.
- Validate production multiplayer provisioning on a fresh install. This review used the offline-license path. Repeat the mixed-device event test over the intended radios and at the planned fighter and spectator counts, including suspension and recovery. The physical iPad, iPhone 14 and Android lab devices were unavailable during this pass.
- Complete the remaining screen-by-screen parity and accessibility checks in the desktop guide. [Desktop verification matrix](../monogame/README.md)

The first panel's findings and regression evidence remain available in the [first review](monogame-production-review.md).
