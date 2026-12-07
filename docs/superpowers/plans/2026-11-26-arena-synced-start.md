# Arena Synced Start and PvP Numbers Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Both heroes of a phone-to-phone Arena duel start and time out at one agreed moment, and the Arena plays with the PvP numbers tuned for shared clocks.

**Architecture:** The phone whose clock is already the match clock (smaller peer key) names the start in a new `rr_ctrl` message; the other phone converts it with the hub's clock offset. The conversion and its fallback are one pure function in `shared/`, with a Swift twin. The `tournament` balance section is renamed `pvp` and read by `ArenaRoom` and by both phones' Arena. The simulator models the synced start and gates class balance under it.

**Tech Stack:** Kotlin Multiplatform (`:shared`), Swift (RRNet, RRFormat, RRProto), Android (`android/net`, app), protobuf, Ditto Data Streams 5.2.0.

**Spec:** `docs/superpowers/specs/2026-11-26-arena-synced-start-design.md`

## Global Constraints

- Branch `pvp-tournament-rules`. Do not commit, push or stash; leave changes uncommitted (owner's rule). Where a step would commit, skip it.
- **Stop rule (Task 1):** if a synced Arena with the PvP numbers does not keep every class's overall win rate in 0.40–0.60 at start gaps of 0, 30 and 100 ms, stop and show the owner the tables. Do not retune, do not widen the band, do not go on to the apps.
- No existing `balance.json` value changes. The only balance change is renaming the `tournament` section to `pvp`.
- Raid never reads the `pvp` section. The rules inside `ArenaHero`, `ArenaWitness`, `ArenaEndRules` and the knockout stamps do not change.
- A match always starts: no path may wait forever for a clock offset.
- Stream messages are defined only in `proto/runeraid/v1/messages.proto`; regenerate `proto/fixtures` with `swift run --package-path tools/fixturegen fixturegen`; never hand-edit generated code or fixtures.
- `protocol_version` goes from 8 to 9 on both platforms together. Swift and Kotlin `ArenaClient` and `StreamHub` stay twins: change both in the same task.
- Before writing Ditto stream code load the Ditto skills `data-streams` and `swift-sdk` / `kotlin-sdk`; log `docs/skill-findings/SF-###.md` if one is wrong or silent.
- Player-facing text names heroes, never "P<n>". The Arena is one stacked column on every device.
- Tests first in every task. No PixelLab generations. Never commit secrets.

## Review Focus

1. `ArenaStart` arrives before the receiving phone has any clock-offset sample: it waits for the first sample and still starts at the agreed moment. Test in Task 3.
2. No offset sample ever arrives, or `ArenaStart` arrives after the moment it names: the phone starts at once and logs it. Test in Task 3.
3. A reconnect during the countdown resends Hello: the start is not agreed twice and the hero is not made twice. Test in Task 4 (client level, where the code allows) and checked on hardware in Task 6.
4. An old build (version 8) meets a new one: neither starts a match on mixed numbers; both show a clear message. Checked in Task 4.
5. A phone shows Arena HP or card numbers from the base numbers while the match uses PvP numbers. Test in Task 5 (one test per place that formats Arena numbers, where testable) and screenshots in Task 6.

---

### Task 1: Simulator models the synced start (stop rule)

**Files:**
- Modify: `shared/src/jvmMain/kotlin/com/ditto/runeraid/bot/ArenaSim.kt`
- Test: `shared/src/jvmTest/kotlin/com/ditto/runeraid/bot/ArenaSimTest.kt`

**Interfaces:**
- Produces: `ArenaSim.play(..., startGapMs: Int? = null, ...)`: `null` keeps today's random 0–499 ms offsets (history); a value `g` starts the first hero at 0 and the second at a seeded uniform 0..g ms (0 = exactly together). Table helpers pass it through. Nothing else about `play` changes at the default.

- [ ] **Step 1: Write the failing tests**
  - `aZeroStartGapPhoneDuelIsTheSameDuelAsTheHostRunRoomExceptTimeOutTies`: same numbers (PvP-applied), same seed, same timing options, `startGapMs = 0`: `play` and `playRoom` give the same winner for every class pair over seeds 1..50. If "which side acts first in a step" draws from different streams in the two functions, line the streams up (simulator code only) so this is exact.
  - `syncedArenaKeepsEveryClassInRange`: PvP numbers, cast spread ±500 ms, tempo 1.2–1.8 s, `startGapMs = 30`, seeds not used for tuning (not offsets 0, 1e8, 2e8, 7e9, 9e9): every class overall in 0.40..0.60.
- [ ] **Step 2: Run, expect failure** (unknown parameter).
- [ ] **Step 3: Implement** the parameter.
- [ ] **Step 4: Run both tests.** Then print, at 500 matches per pair, the per-class table and 4×4 matrix for start gaps 0, 30 and 100 ms. **Apply the stop rule.** Put the tables in the task report either way.
- [ ] **Step 5:** `./gradlew :shared:jvmTest` green; `./gradlew :shared:simulateArena` not yet rewritten (Task 5 does the report).

### Task 2: Rename the balance section to `pvp`

**Files:**
- Modify: `balance/balance.json` (key `tournament` → `pvp`, values untouched), `shared/src/commonMain/kotlin/com/ditto/runeraid/rules/Balance.kt`, `ArenaRoom.kt`, `shared/src/jvmMain/.../bot/ArenaSim.kt`, the tests that name it (`TournamentBalanceTest.kt` → `PvpBalanceTest.kt`, `ArenaRoom*Test.kt`, `ArenaSimTest.kt`)
- Docs: every mention in `AGENTS.md`, `docs/guide/02`, `05`, `07`, `docs/arena-sim.md` (notes), `docs/STATUS.md`, `.agents/skills/rune-raid-game-rules/SKILL.md`; a dated line in `docs/superpowers/specs/2026-11-25-pvp-tournament-design.md` beside its 2026-11-26 notes

**Interfaces:**
- Produces: `Balance.pvp: PvpBalance`, `fun Balance.forPvp(): Balance` (was `tournament` / `TournamentBalance` / `forTournament`), validation messages starting `pvp.`; `withoutTournament` helpers in tests and the simulator become `withoutPvp`.

- [ ] **Step 1:** Rename the tests first; run, expect compile failure.
- [ ] **Step 2:** Rename in code and JSON. No behaviour change.
- [ ] **Step 3:** `./gradlew :shared:jvmTest` (same totals as before plus Task 1's two), `:shared:macosArm64Test`, `:shared:compileKotlinIosSimulatorArm64` green; `./gradlew :shared:simulate` 18 of 18 gates and `docs/balance-sim.md` unchanged (restore its date line).
- [ ] **Step 4:** Docs, so no file says `tournament` for the section or `forTournament`.

### Task 3: The start rule (pure) and the `ArenaStart` message

**Files:**
- Create: `shared/src/commonMain/kotlin/com/ditto/runeraid/rules/ArenaStartRule.kt`, `apple/Packages/RRNet/Sources/RRFormat/ArenaStartRule.swift`
- Test: `shared/src/commonTest/kotlin/com/ditto/runeraid/rules/ArenaStartRuleTest.kt`, RRFormat twin test
- Modify: `proto/runeraid/v1/messages.proto`, `tools/fixturegen/Sources/fixturegen/Fixtures.swift`, regenerated `proto/fixtures`
- Docs: `docs/guide/04-messages.md`

**Interfaces:**
- Produces:
  - proto: `message ArenaStart { uint64 start_match_ms = 1; }` and an `arena_start` field in the envelope's oneof (next free number), `rr_ctrl`, phone to phone.
  - `sealed class ArenaStartDecision { data class At(val localMs: Long); object WaitForOffset; data class Now(val reason: String) }`
  - `fun arenaStartDecision(startMatchMs: Long, offsetMs: Long?, localNowMs: Long, isClockOwner: Boolean): ArenaStartDecision` where local = match − offset for the non-owner (state the sign convention against `matchNowMs` in the KDoc): owner → `At(startMatchMs)`; no offset and the agreed moment not yet certainly passed → `WaitForOffset`; the converted moment already past → `Now("late")`; otherwise `At(local)`.
  - `const val ARENA_START_OFFSET_WAIT_MS = 2_500L`: how long a phone without an offset waits after receiving `ArenaStart` before `Now("no offset")`.
  - Swift twin with the same names and cases.

- [ ] **Step 1: Write the failing tests**: owner starts at the named moment; non-owner converts with a positive and a negative offset; no offset → wait; the converted moment in the past → `Now`; a moment exactly equal to now → `At(now)`.
- [ ] **Step 2: Run, expect failure. Step 3: Implement. Step 4:** `./gradlew :shared:jvmTest`, native compile, Swift twin and its tests green.
- [ ] **Step 5:** Add the message; set it in `Fixtures.swift` with a non-default value; regenerate fixtures; `swift run --package-path tools/fixturegen fixturegen --check`, `swift test --package-path apple/Packages/RRProto`, `./gradlew :android:proto:test` green. Guide 04 updated.

### Task 4: Both `ArenaClient`s start at the agreed moment; protocol 9

**Files:**
- Modify: `android/net/src/main/kotlin/com/ditto/runeraid/net/ArenaClient.kt`, `StreamHub.kt` (`PROTOCOL_VERSION = 9`), `apple/Packages/RRNet/Sources/RRNet/ArenaClient.swift`, `StreamHub.swift`
- Docs: `docs/guide/03-networking.md` (the lines that say each phone starts on its own Hello and time-outs come a few hundred ms apart), `docs/guide/06-game-flow-and-screens.md`

**Interfaces:**
- Consumes: `arenaStartDecision`, `ARENA_START_OFFSET_WAIT_MS`, `ArenaStart` from Task 3.
- Produces: on both platforms the countdown phase carries the agreed local moment (`Phase.Countdown(untilMs)` / `.countdown(until:)` now means the agreed start); a developer log line `arena start: agreed <matchMs>, mine <matchMs>, gap <ms>, via <at|now:reason>`.

- [ ] **Step 1:** Load the Ditto skills named in Global Constraints.
- [ ] **Step 2: Tests first**, where each client's structure allows it without a device (the Hello handler deciding who sends `ArenaStart`; a second Hello not sending a second `ArenaStart`; `ArenaStart` exempt from the `RR_ARENA_DELAY` hold). If a client has no seam for a unit test, say so in the report and rely on Task 6.
- [ ] **Step 3: Implement on both platforms, same behaviour:**
  - on the Hello exchange both enter the countdown as today; the smaller-key phone sends `ArenaStart(start_match_ms = its matchNow + countdownMs)` once;
  - the other phone applies `arenaStartDecision`; on `WaitForOffset` it re-evaluates on each new offset sample and at `ARENA_START_OFFSET_WAIT_MS`;
  - hero start, `liveSince` and the time limit all come from the agreed moment; on Swift keep one time base for it and convert once (the spec lists the three bases);
  - `at_ms` stays relative to the hero start;
  - `ArenaStart` is not held back by `RR_ARENA_DELAY` / `arenaDelay`.
- [ ] **Step 4:** Protocol 9: check how a version mismatch is handled in the Arena today (Hello carries `protocol_version`); if a mismatched pair can start a match, make both refuse with a message that tells the players to update, and test the pure part.
- [ ] **Step 5:** `./gradlew :android:app:assembleDebug`, both Apple apps for the iOS simulator (AGENTS.md commands), RRNet tests green. Guides 03 and 06 updated.

### Task 5: The Arena reads the PvP numbers; simulator report

**Files:**
- Modify: both `ArenaClient`s (the Balance given to `ArenaHero`, the bot when a phone plays by itself, `arenaHp`), every Arena screen that shows HP or card numbers (`ArenaView.swift`, `ArenaViews.swift`, the Apple apps' `RaidCatalog` / Arena catalog adapter; Android `MainActivity` ArenaScreen, `ArenaMock.kt`, card text helpers), `shared/src/jvmMain/.../bot/ArenaSim.kt` (report), the `arenaMatches` `rules` value if it covers the balance
- Docs: `docs/arena-sim.md` (regenerated + a dated note), `docs/guide/05-game-rules.md`, `docs/guide/07-platform-map.md`, `.agents/skills/rune-raid-game-rules/SKILL.md`, `docs/STATUS.md`

**Interfaces:**
- Consumes: `Balance.forPvp()` from Task 2, `startGapMs` from Task 1.

- [ ] **Step 1: Find every reader**: list each place a phone reads an Arena number (HP, card damage, heal, cost, durations, timings) and what Balance it reads; put the list in the report.
- [ ] **Step 2: Tests first** for the testable ones: the Balance a phone's Arena builds its hero from is `forPvp()` (e.g. the Mage's Arena HP is the `pvp` value, not the base); Arena card text shows the `pvp` number for a card the section overrides; the Raid spellbook still shows the Raid number for the same card.
- [ ] **Step 3: Implement** on both platforms; the 2v2 look-only mock reads the same Balance.
- [ ] **Step 4: Simulator report**: `simulateArena`'s phone-to-phone section becomes the synced Arena (PvP numbers, `startGapMs = 30`, human-like timing) with the 0.40–0.60 column and the 4×4 matrix; the old fixed-beat random-gap table is kept under a "history" heading. The former Arena gate test is replaced by Task 1's `syncedArenaKeepsEveryClassInRange`; the ±1000 ms engine check is replaced by Task 1's exact check. Regenerate `docs/arena-sim.md` and add a dated note saying what changed and why.
- [ ] **Step 5:** `./gradlew :shared:jvmTest`, `:shared:macosArm64Test`, RRNet tests green; docs true to the code.

### Task 6: Full build and hardware duel

**Files:** none in the repo beyond `docs/STATUS.md`.

- [ ] **Step 1:** `tools/build-all.sh` — 12 × PASS; `./gradlew :shared:simulate` 18 of 18.
- [ ] **Step 2: Hardware** (recipes in the `rune-raid-build-and-test` skill; back up each phone's app data first; devices left as found; the iPad host ends launched with only `RR_HOST_CODE=LABX`): install the final build on a physical iPhone and a physical Android phone and play Arena duels with `RR_ARENA=create|join`, bot mode for the launch only:
  - one match to a knockout and one to the time limit: read `arena start:` on both phones, report the start gap and the time-out gap in ms;
  - both creator/joiner arrangements, so each platform is once the clock owner if the peer keys allow;
  - one match with `RR_ARENA_SUDDEN=20` on both phones: both show the same result;
  - one match with `RR_ARENA_DELAY=1000` on one phone: the start is still in step;
  - screenshots of the duel on each platform showing the PvP HP for a class the section overrides.
- [ ] **Step 3:** `docs/STATUS.md`: what ran where, the measured gaps, anything not verified on hardware.

---

## Amendment, 2026-11-26 (after Task 1's stop rule; see the spec's amendment)

- **Task 1 (done, blocked by the stop rule)** is followed by **Task 1b: reaction-delay gates and empty overrides.** Empty the `tournament` section of `balance/balance.json` (keep the key and the code). Replace `syncedArenaKeepsEveryClassInRange`, the ±1000 ms engine check and the tournament gate in `ArenaSimTest.kt` with three tests under the reaction model (`reactionMs = 150..450`, cast spread ±500 ms, tempo 1.2–1.8 s, step 10 ms if the run time allows, otherwise say which step and why; seeds not used before): the phone-to-phone Arena with a start gap drawn 0–30 ms keeps every class in 0.40–0.60; host-run duels keep every class in 0.40–0.60; the two agree within 0.05 per class. Keep Task 1's exact-duel test. `simulateArena` reports both tables under the reaction model and keeps the older tables as history. Docs: `docs/arena-sim.md` (dated note), guide 05, guide 07, the game-rules skill, `docs/STATUS.md`, AGENTS.md's "Game numbers" line, and a dated line beside the 2026-11-26 notes in `docs/superpowers/specs/2026-11-25-pvp-tournament-design.md`. Tests that pin "the room uses the file's tournament numbers" change to pin the mechanism with a test Balance, since the file's section is now empty.
- **Task 2 (rename to `pvp`) is dropped.**
- **Tasks 3 and 4 stand** (the start rule, `ArenaStart`, both `ArenaClient`s, protocol 9).
- **Task 5 is reduced** to nothing in the apps: the phones keep reading today's Arena numbers. Its simulator-report step moved into Task 1b.
- **Task 6 stands**, without the "PvP HP" screenshots.

---

## Task 7 (added 2026-11-27): more clock samples during the countdown

**Why:** on hardware (final build, 7 duels) the median start gap was 4 ms, but one duel started about 0.1 s early: the 3 s countdown got only three offset samples (Pings are once a second) and all three were slow (round trips 253–299 ms); better samples arrived only after the start. More samples in the countdown give the shortest-round-trip choice in `ClockOffset` something better to choose from.

**Files:** `android/net/src/main/kotlin/com/ditto/runeraid/net/StreamHub.kt`, `apple/Packages/RRNet/Sources/RRNet/StreamHub.swift` (twins, same change); if the ping cadence rule is pure, put it in `shared/` with a Swift twin in RRFormat and test it there; docs: guide 03, the `rune-raid-networking` skill, `docs/STATUS.md`.

**Requirements:**
- Arena hubs only (`HubRole.arena` on Swift; the Kotlin equivalent): during a burst window, Ping on `rr_ctrl` every 250 ms instead of every 1 s. The window opens when the opponent's `rr_ctrl` stream opens and closes after 5 s (the 3 s countdown plus margin) or when the hero starts, whichever is first; the ArenaClient may tell the hub the hero started, or the hub simply uses the fixed 5 s window (builder's choice; say which). Host and player (Raid) hubs are unchanged. `rr_live` pings unchanged.
- Liveness rules, silence timeouts and the RTT log are unchanged in meaning; check that extra Pings and Pongs do not change any liveness or "quiet stream" decision, and that the RTT CSV is not flooded in a way that breaks `tools/latency/summarize.py` (a few extra lines per match are fine; say how many).
- `ClockOffset` keeps the 16 most recent samples and chooses the shortest round trip: with 4 samples a second for 5 s that is about 20 samples, so the oldest burst samples age out of the 16 a few seconds into the match: confirm that this does not matter for the start (it does not after the start) and does not make `matchNowMs` worse later; if it does, say so and propose the minimal change, do not make it without saying.
- No message, protocol or fixture change.
- Tests: the cadence rule (burst window open/closed by time and by role) as a pure function with tests on both platforms if it is extracted; otherwise state what is verified only by the hardware run.
- Hardware (after review): 6 duels as in Task 6 part 2 on the new build, same independent start-gap method; report median and worst against the final build's −4 / −122 ms, and the number of offset samples each non-owner had during the countdown.
