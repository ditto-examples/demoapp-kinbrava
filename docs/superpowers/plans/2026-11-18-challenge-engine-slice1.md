# Challenge Engine Slice 1 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make the Raid a challenge that rewards reading the room: difficulty runs (rooms then a boss), resistances, a room clock, telegraphed abilities on a timer (charge-up, party slam, boss signatures), Interrupt, bots that counter, and simulator gates.

**Architecture:** All rules in `RaidRoom`/`Combat` (shared Kotlin) driven by new `balance.json` data (difficulty profiles, abilities, per-wing bosses). The host sends telegraphs in `State` (and `Targeted` to the target); phones and bots read the same fields. Host and phones (Swift + Kotlin) draw them.

**Tech Stack:** Kotlin Multiplatform (`:shared`, `:shared:proto` Wire), SwiftUI/SpriteKit (RRNet, host), Jetpack Compose, protobuf.

**Spec:** `docs/superpowers/specs/2026-11-18-challenge-engine-design.md` (approved; read its "Calls made" section).

## Global Constraints

- Rules only in `shared/`; numbers only in `balance/balance.json`; messages only in `proto/runeraid/v1/messages.proto` (+ `proto/fixtures` via fixturegen); never edit generated code.
- Swift and Kotlin phones change together; host is Swift; Pixelify font + `Palette` / Android palette only.
- Kotlin names exported to Swift must not clash with NSObject (`self`, `description`, `hash`, `class`).
- `tools/build-all.sh` 12 × PASS; UI tasks are seen running (screenshots) before they're done.
- **No commits** (the user commits); "Commit" lines are checkpoints.
- Arena untouched: player damage retune is a Raid-only multiplier, not card edits.
- Protocol version 3 on both platforms (`StreamHub.protocolVersion`, `StreamHub.PROTOCOL_VERSION`).
- Run layout (spec): Easy Fungal Cavern (normal) → Crypt (elite) → Crypt boss; Normal Fungal Cavern (normal) → Crypt (treasure) → Frozen Library (elite) → Frozen Library boss; Hard Fungal Cavern → Crypt → Frozen Library → Lava Forge (normal, treasure, elite, elite) → Lava Forge boss.
- Gates (parties of 2–4): Easy run ≤ 180 s, Good ≥ 90 %, Masher ≤ 50 %; Normal run ≈ 300 s (240–360), Good ≥ 85 %, Masher ≤ 25 %; Hard run 420–480 s, Expert ≥ 80 %, Good ≥ 60 %, Masher ≤ 5 %. Solo reported, not gated.
- Scoring: boss kill 1,000 − 10 per second from the boss room's start (floor 200); full clear +500 = won with no hero dead.
- Lethal signature only on Hard: damage ≥ target's max HP; the normal knockdown + revive window still apply.

## Review Focus

1. The telegraph's target goes down, away or dies mid-wind-up → the charge fizzles (no hit on an away hero), never retargets silently onto someone who had no warning.
2. The monster dies, the room clears, the raid is lost or ended mid-wind-up → the telegraph is gone and nothing lands afterwards.
3. Interrupt with no telegraph active, a second time, or while down → refused and not used up.
4. Two telegraphs never overlap in a room; the boss alternates signature and pool roll.
5. The difficulty is fixed at the start: a vote after the start, or a rejoin mid-boss, doesn't change the run; the rejoining phone sees the current telegraph from the next State.

---

### Task 1: Balance data for runs, abilities and bosses

**Files:**
- Modify: `balance/balance.json`, `shared/src/commonMain/kotlin/com/ditto/runeraid/rules/Balance.kt`
- Test: `shared/src/commonTest/kotlin/com/ditto/runeraid/rules/BalanceTest.kt`

**Interfaces:**
- Produces:
  - `enum class AbilityKind { CHARGE, SLAM }` (`@SerialName` "charge" / "slam")
  - `data class AbilityDef(id: String, wireId: Int /* 700s */, name: String, kind: AbilityKind, damage: Int, signature: Boolean = false)`
  - `data class RunRoom(wing: String, kind: RoomKind)`; `RoomKind.BOSS` (`"boss"`)
  - `data class DifficultyProfile(rooms: List<RunRoom>, hpPct: Int, damagePct: Int, playerDamagePct: Int, abilityEveryMs: Long, firstAbilityMs: Long, windupMs: Long, roomClockMs: Long, bossClockMs: Long, enrageDamagePct: Int, enrageAttackPct: Int, lethalSignature: Boolean)`
  - `Balance.difficulties: Map<Difficulty, DifficultyProfile>`, `Balance.abilities: List<AbilityDef>`, `Balance.ability(wireId: Int): AbilityDef?`
  - `MonsterDef` gains `abilities: List<String> = emptyList()`, `signature: String? = null`, `art: String? = null` (id of the monster whose art a placeholder uses); bosses: tier `boss`, one per wing reached (crypt, frozen_library, lava_forge), wire ids 315/325/335, `art` = that wing's elite.
  - `WeaknessBalance.resistPct: Int` (start 50); `BracketBalance.abilityEveryPct: Int` replaces `bossTelegraphEveryMs` (2: 140, 3: 115, 4: 100; 1: 160).
  - `RaidBalance.interruptWireId: Int` (900), `interruptsPerRun: Int` (1); `ScoringBalance` gains `bossKill: Int` (1000), `bossKillPerSecond: Int` (10), `bossKillFloor: Int` (200), `fullClear: Int` (500).
  - Starting numbers (Task 6 tunes): abilities `charge` (CHARGE, 30), `slam` (SLAM, 14), signatures `bone_storm` (Crypt, SLAM, 30, signature), `glacial_crush` (Frozen Library, CHARGE, 60, signature), `molten_charge` (Lava Forge, CHARGE, 70, signature); elites carry `["charge","slam"]`, bosses `["charge","slam"]` + their signature; Easy profile hp 100 / dmg 125 / ability 12 s / wind-up 3000 / clock 45 s / boss 75 s, Normal 130 / 150 / 10 s / 2500 / 50 s / 80 s, Hard 170 / 180 / 8 s / 2200 / 55 s / 90 s, lethal only Hard; enrage 200 % damage, 50 % attack interval.

- [ ] Step 1: Failing tests in `BalanceTest`: `everyDifficultyHasAProfileWithRoomsAndABossWing` (Easy 2 rooms, Normal 3, Hard 4; the last room's wing has a `boss`-tier monster), `abilityReferencesResolve` (every monster ability / signature id exists; wire ids unique among cards, monsters, loot, abilities, interrupt), `onlyHardIsLethal`, `interruptWireIdIsNotACard`. `validate()` must reject a profile room with an unknown wing and a monster ability that doesn't exist.
- [ ] Step 2: `./gradlew :shared:jvmTest --tests '*BalanceTest*'` → FAIL (unresolved `difficulties`).
- [ ] Step 3: Add the types, JSON and `validate()` checks; remove `bossTelegraphEveryMs` everywhere it's read (grep both apps).
- [ ] Step 4: Tests pass; `./gradlew :shared:jvmTest` all green. Checkpoint "balance: difficulty profiles, abilities, bosses".

### Task 2: Runs, bosses, resistances, room clock, victory

**Files:**
- Modify: `shared/.../rules/Raid.kt`, `shared/.../rules/Combat.kt`
- Test: `shared/src/commonTest/kotlin/com/ditto/runeraid/rules/RunTest.kt`

**Interfaces:**
- Consumes: Task 1 types.
- Produces:
  - `RaidRoom.startRoom(nowMs)` uses `difficulties[difficulty].rooms[roomIndex]` (wing + kind) and, after the last room, a `RoomKind.BOSS` room with that wing's boss (+ grunts per bracket minus one); `RaidRoom.roomCount: Int` (rooms + 1).
  - Monster HP × `hpPct`, monster damage × `damagePct` (and × `enrageDamagePct` when enraged), player hit damage × `playerDamagePct`.
  - `Combat.resolveHit(monster, hit, balance, damagePct: Int = 100)`: a damaging hit that isn't a weakness hit deals `resistPct` %.
  - Room clock: `roomMsLeft` from `roomClockMs` (`bossClockMs` in the boss room); at 0 → `enraged`, attack delay × `enrageAttackPct`; event `RaidEvent.Enraged(roomIndex)`.
  - Boss cleared → `won = true`, `RaidEvent.RaidWon(score)`, score + boss bonus (seconds since boss room start) + `fullClear` if no hero died; the room stops like `lost`/`ended`.
  - Views: `RoomView` gains `roomMsLeft: Long`, `enraged: Boolean`, `won: Boolean`, `roomCount: Int`; `MonsterView` gains `boss: Boolean`.
  - Difficulty fixed at `startRoom` of room 0 (existing setter guard); `reset` clears won/enraged.

- [ ] Step 1: Failing tests in `RunTest`: `easyIsTwoRoomsThenTheCryptBoss`, `hardWalksAllFourWings`, `killingTheBossWinsTheRaid` (won, RaidWon event, boss bonus 1000 − 10/s, +500 when nobody died, none when someone died), `aNonWeaknessHitDealsHalf`, `weaknessAndExploitAreNotResisted`, `theRoomClockEnragesTheMonsters` (damage ×2, attacks twice as often), `monstersScaleWithTheDifficulty`, `aVoteAfterTheStartChangesNothing` (Review Focus 5), `nothingHappensAfterTheRaidIsWon`.
- [ ] Step 2: Run → FAIL. Step 3: implement. Step 4: `RunTest` + full `:shared:jvmTest` green (fix older tests that assumed the 3-room cycle by giving them the profile's layout, not by weakening them). Checkpoint "rules: difficulty runs, bosses, resistances, room clock".

### Task 3: Telegraphed abilities and Interrupt

**Files:**
- Create: `shared/src/commonMain/kotlin/com/ditto/runeraid/rules/Abilities.kt` (ability state per monster, scheduler, resolution; `AbilityText.counters(def): String` for phones)
- Modify: `shared/.../rules/Raid.kt` (scheduler in `tick`, interrupt in `cast`, view fields)
- Test: `shared/src/commonTest/kotlin/com/ditto/runeraid/rules/AbilityTest.kt`

**Interfaces:**
- Produces:
  - `data class Telegraph(monsterIndex: Int, abilityWireId: Int, targetId: String? /* null = all */, startMs: Long, landsAtMs: Long)`; `MonsterView.telegraph: Telegraph?` with `msLeft(nowMs)`; `PlayerView.interruptReady: Boolean`.
  - Scheduling: each monster with abilities gets `nextAbilityAtMs = start + firstAbilityMs` then `+ abilityEveryMs × bracket.abilityEveryPct/100`; at most one telegraph per room; a boss alternates signature / pool roll (pool roll seeded `rng`). Charge targets a random active hero; slam targets all.
  - Wind-up `windupMs`; time doesn't run while the monster is frozen.
  - Landing — CHARGE: target's block/dodge absorbs it (consumed); guard (Guard Ally) takes `guardDamagePct`; an active taunter takes it instead; damage × profile (lethal on Hard signature: `max(damage, target.maxHp)`). SLAM: every active hero, each own block/dodge. Uses the existing knockdown path; events `RaidEvent.AbilityTelegraph(telegraph)`, `RaidEvent.AbilityLanded(monsterIndex, abilityWireId, hits: List<RaidEvent.MonsterAttack>)`, `RaidEvent.AbilityInterrupted(monsterIndex, abilityWireId, byId)`.
  - Interrupt: `cast(playerId, balance.raid.interruptWireId, …)` → OK and cancels the active telegraph; `NO_TARGET` (not used up) when none is active; `INVALID` when used up; `KNOCKED_DOWN` when down. Interrupts reset with `reset`.
  - `AbilityText.counters(def)`: CHARGE → "SHIELD · DODGE · GUARD · TAUNT · FREEZE · INTERRUPT"; SLAM → "SHIELD · DODGE · FREEZE · INTERRUPT".

- [ ] Step 1: Failing tests in `AbilityTest`: `anEliteTelegraphsAfterTheFirstDelayThenOnItsTimer`, `aChargeHitsItsTargetWhenItLands`, `aShieldOrDodgeAbsorbsTheCharge`, `aGuardTakesTheChargeAtHalf`, `aTauntDrawsTheCharge`, `freezingPausesTheWindup`, `aSlamHitsEveryStandingHero`, `anInterruptCancelsItOncePerRun`, `anInterruptWithNothingToStopIsNotUsedUp` (Review Focus 3, also while down), `onHardTheSignatureIsLethalUnlessCountered` (knocked down, revive window runs), `onEasyTheSignatureIsNotLethal`, `neverTwoTelegraphsAtOnce` (Review Focus 4), `theBossAlternatesSignatureAndPool`, `aChargeFizzlesIfItsTargetGoesDownOrAway` (Review Focus 1), `aTelegraphEndsWithItsMonsterOrTheRoom` (dies, clear, lost, ended; Review Focus 2).
- [ ] Step 2: FAIL. Step 3: implement. Step 4: green + full suite. Checkpoint "rules: telegraphed abilities and Interrupt".

### Task 4: Messages

**Files:**
- Modify: `proto/runeraid/v1/messages.proto`, `tools/fixturegen/Sources/fixturegen/Fixtures.swift`, both `StreamHub` protocol versions → 3
- Test: fixturegen `--check`, `swift test --package-path apple/Packages/RRProto`, `./gradlew :android:proto:test`

**Interfaces:**
- Produces: `MonsterState` + `uint32 ability = 7; uint32 ability_ms = 8; uint32 ability_windup_ms = 9; uint32 ability_target = 10; /* slot+1, 0 = all */ bool boss = 11;`; `State` + `uint32 room_ms_left = 10; bool enraged = 11; bool interrupt_ready = 12;`; `PhaseChange` + `uint32 room_count = 10;` (wing now real); `Hurt` + `uint32 ability = 7;` (0 = a plain attack); `RoomKind ROOM_KIND_BOSS = 4`; `RaidOutcome RAID_OUTCOME_VICTORY = 3`; `Targeted` (existing) is sent on every telegraph to the targeted phone (slam: every phone) with `monster_index`, `ms_until_hit`, `damage`.

- [ ] Step 1: Edit the proto and the `State`/`PhaseChange`/`Hurt` fixtures (every new field non-default); add a `Targeted` fixture if missing.
- [ ] Step 2: `swift run --package-path tools/fixturegen fixturegen` then the three checks → all pass. Checkpoint "proto: telegraphs, boss, victory (v3)".

### Task 5: Bots counter, simulator reports runs

**Files:**
- Modify: `shared/.../bot/BotBrain.kt`, `BotPlayer.kt`, `shared/src/jvmMain/.../bot/SimHost.kt`, `Simulate.kt`
- Test: `BotBrainTest.kt`, `BotPlayerTest.kt`, `SimHostTest.kt`

**Interfaces:**
- Consumes: Tasks 2–4.
- Produces: `BotMonster` + `abilityWireId: Int?`, `abilityMsLeft: Long`, `abilityTarget: Int?` (slot; −1 = all), `boss: Boolean`; `BotView` + `interruptReady: Boolean`; `BotMove.Interrupt(monster: Int)` (sent as a Cast with `interruptWireId`, gesture kind `BotGesture.Kind.INTERRUPT`, a tap on the phone's button). Brain priority right after the catch: telegraph on me → own block/dodge card, else Interrupt if lethal or signature, else Health Potion after; on a teammate → Guard Ally / Divine Shield / Taunt; slam → own block/dodge; any telegraph and a freeze card → freeze that monster. Casual counters with its mistake chance and only once ≥ 1 s left; Masher ignores telegraphs. `SimResult` + `victory: Boolean`, `runMs: Long`, `telegraphs: Int`, `countered: Int`; SimHost fills the new State fields and sends `Targeted`; report gains per-difficulty run time, victory % and counter rate, and a gate table (PASS/FAIL per spec gate).

- [ ] Step 1: Failing tests: `shieldsAChargeAimedAtMe`, `interruptsALethalSignatureWithoutAShield`, `guardsATeammateUnderACharge`, `freezesATelegraphingMonster`, `masherIgnoresTelegraphs` (BotBrain); `readsTelegraphsFromState` (BotPlayer); `aGoodPartyOfFourWinsEasy`, `runsEndWithVictoryOrDefeat` (SimHost).
- [ ] Step 2: FAIL. Step 3: implement. Step 4: green. Checkpoint "bots: counter telegraphs; sim: runs".

### Task 6: Tune to the gates

**Files:**
- Modify: `balance/balance.json` (numbers only; player `raidHp` and profile multipliers allowed)
- Create: `shared/src/jvmTest/kotlin/com/ditto/runeraid/bot/BalanceGatesTest.kt`
- Output: `docs/balance-sim.md`

- [ ] Step 1: `BalanceGatesTest`: 60 runs per (party 2–4 × difficulty × MASHER/GOOD/EXPERT); asserts every Global Constraints gate. Run → FAIL with the starting numbers (record the table in the ledger).
- [ ] Step 2: Tune numbers, rerun `./gradlew :shared:jvmTest --tests '*BalanceGatesTest*'` until PASS; then `./gradlew :shared:simulate` → `docs/balance-sim.md` with the gate table all PASS. Checkpoint "balance: tuned to the slice-1 gates".

### Task 7: Host shows runs, telegraphs, bosses and victory

**Files:**
- Modify: `apple/Packages/RRNet/Sources/RRNet/RaidModel.swift` (snapshot fields), `TableHost.swift` (wing/room count/victory in PhaseChange, new State fields, `Targeted` on `AbilityTelegraph`, `Hurt.ability`, Interrupt casts), `RaidScene.swift` (per-room wing backdrop, boss drawn 1.4× with a gold crown tag and the placeholder `art`, telegraph label + countdown ring + target name/“ALL” over the monster, room clock and ENRAGED at the top, VICTORY), `HostLobbyView.swift` (VICTORY results), `apple/RuneRaidHost/RuneRaidHostApp.swift` (`SharedRaidRules` maps the new view fields)
- Test: host builds; iPad simulator host with `RR_HOST_BOTS` 4 Good bots on Easy: screenshots of a telegraph, the boss, ENRAGED, VICTORY.

- [ ] Step 1: Implement; `xcodebuild … RuneRaidHost …` both destinations pass.
- [ ] Step 2: Run on an iPad simulator you create (delete it after); screenshots show each state. Checkpoint "host: telegraphs, bosses, victory".

### Task 8: Phones warn, show the clock, Interrupt, victory

**Files:**
- Modify: `apple/Packages/RRNet/Sources/RRNet/TableClient.swift`, `PlayerView.swift`, `BotEngine.swift` (gesture kind `.interrupt`), `apple/RuneRaidPlayer/RuneRaidPlayerApp.swift`; `android/net/.../TableClient.kt`, `android/app/.../MainActivity.kt`, `BotMode.kt`
- Test: Pixel 10a (human) + Duo simulator (bot) against the iPad host on Normal.

**Interfaces:** phone views gain per monster `ability`, `abilityMs`, `abilityTarget`, `boss`; `roomMsLeft`, `enraged`, `interruptReady`; `client.interrupt(monster: Int)` sends the Cast with `interruptWireId`.

- [ ] Step 1: Implement on both: targeted phone = full-width warning (ability name, countdown, `AbilityText.counters`) + buzz on `Targeted`; slam warns all; teammate under a charge gets a warning tag on their party card; monster tile shows the ability and countdown; INTERRUPT button while a telegraph is up and `interruptReady` (the bot's Interrupt taps it); room clock + ENRAGED in the room header; VICTORY results; BOSS tag on the boss tile.
- [ ] Step 2: Both player builds pass; on devices: screenshots of the targeted warning, the teammate tag, Interrupt used, VICTORY on both platforms. Checkpoint "phones: telegraphs, Interrupt, victory".

### Task 9: Docs and full build

- [ ] Update `docs/guide/04-messages.md`, `05-game-rules.md` (profiles, abilities, Interrupt, resist, clock, scoring), `06-game-flow-and-screens.md` (telegraph UI, boss, victory), `docs/01-game-design.md` (what changed vs the design), `docs/STATUS.md`, `.agents/skills/rune-raid-game-rules` and `rune-raid-build-and-test`.
- [ ] `tools/build-all.sh` → 12 × PASS; install on the iPad host, iPhone 14, Fold5, Pixel and the Duo simulator; iPad back to plain `RR_HOST_CODE=LABX`. Checkpoint "docs: challenge engine slice 1".
