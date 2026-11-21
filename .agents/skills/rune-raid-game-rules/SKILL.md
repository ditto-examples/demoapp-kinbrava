---
name: rune-raid-game-rules
description: Use when changing Rune Raid's game numbers (balance/balance.json), cards, monsters, wings, loot, classes, or the Raid and Arena rules (RaidRoom, Combat, ArenaHero, ArenaRules, PlayerNames, CardText in the shared Kotlin Multiplatform module), or the host and player screens that show them (RaidScene, PlayerView battle, ArenaView, Android MainActivity Battle/ArenaScreen, hero spellbook). Covers where each rule lives, how Swift reaches the Kotlin rules through the RaidRules/ArenaRulesProvider adapters and RaidCatalog, step-by-step recipes for every platform, the invariants, and the tests to run.
---

# Rune Raid — game rules

Full reference: [05-game-rules.md](../../../docs/guide/05-game-rules.md) (engine) and
[06-game-flow-and-screens.md](../../../docs/guide/06-game-flow-and-screens.md) (screens, phases).
Design intent (not always built): [01-game-design.md](../../../docs/01-game-design.md).

## Where things live

| What | Only here |
| --- | --- |
| Every game number, card, monster, wing, loot item, class | `balance/balance.json` |
| Every rule | `shared/src/commonMain/kotlin/com/ditto/runeraid/rules/` |
| Rules tests | `shared/src/commonTest/kotlin/com/ditto/runeraid/rules/` |

Files in `rules/`:

- `Balance.kt`: `Balance` + `CardDef`/`MonsterDef`/…, `validate()`, `Balance.default`, `CardText`.
- `Raid.kt`: `Hand`, `CastStatus`, `CastOutcome`, `RaidEvent`, views, `RaidRoom` (host only).
  Hero life (`HeroLife` up / unconscious / dead, revive window per `Difficulty`), the 2-slot potion
  belt (potions are used through `cast` with their loot wire id), `setAway` (protected, clock paused,
  room rescaled), the lost raid, `reset()`, and the locked table (`addPlayer` refuses new ids once
  started). Design: `docs/superpowers/specs/2026-11-18-hero-death-design.md`; tests in `DeathTest.kt`.
  Challenge engine (design `docs/superpowers/specs/2026-11-18-challenge-engine-design.md`; tests
  `RunTest.kt`, `AbilityTest.kt`): the run, boss and VICTORY, room clock + enrage, telegraphed
  abilities and Interrupt (summary below).
- `Abilities.kt`: `Telegraph`, `AbilityText.counters`, internal `Abilities` (pick, interval, damage).
- `Combat.kt`: `MonsterState`, `Combo`, `Combat.resolveHit` (weakness ×3 or `resistPct` 50 %, ≥ 1 per damaging hit) / `tickPoison`.
- `Arena.kt`: `ArenaHero` (each phone's own hero), `ArenaRules` (`result`, `iConnect`).
- `stats/` (own folder, `com.ditto.runeraid.stats`): `ClaimCode` (RR-XXXX-XXXX-XXX, 10 random + 1 check character, alphabet without 0 O 1 I L, 50,000-round SHA-256 hash), `Records`/`RecordDocs` (the `runs`, `arenaResults`, `claims` documents), `RunRecords.fromRoom`, `Leaderboard` (TOP TEAMS by difficulty, TOP DAMAGE, TOP HEALING, ARENA most wins; bots never ranked), `Claims`/`RecordLookup`, `PhoneCodes`, `LocalClaim`. Tests in `commonTest/.../stats/`. Swift twins live in `RRFormat` (same vectors). `RaidRoom.runStats()` and `roomsCleared` feed the run record. See `docs/guide/10-records-leaderboard-claims.md`.
- `Power.kt` (`PowerBar`), `Weakness.kt`, `Scaling.kt`, `SeededRng.kt`, `PlayerNames.kt`, `RuneRaidRules.kt`.

## The Raid run (challenge engine, slice 1)

- **Runs are data per difficulty** (`balance.json` → `difficulties`, `DifficultyProfile`): `rooms` (wing + kind), `group` (`dungeon`, `castle` or `jungle`), `boss` (a boss monster of that group) and optional `bossWing` (the boss room's background; else the last room's wing). Easy = Morrowgrave castle: Great Hall → Chapel Crypt (elite) → Throne Room, Count Vharos (castle group, own art, signature Blood Tithe). Normal = Greenmaw jungle: Overgrown Trail → Ruin Crossing (treasure) → Temple Courtyard (elite) → Thunderjaw's Crater (`bossWing`), Gorrax the Thunderjaw (jungle group: 8 grunts, Crownhorn Trihorn + Bramblehide Clubtail elites; own art, signature Thunder Rush, a charge, not lethal; wings 9–12). Hard 4 rooms + Iron Tyrant (own art) in `lava_throne` (wing 8). Monsters are **drawn from the group, not the wing** (`rules/RunDraw.kt`): at run start a seeded Fisher–Yates grunt deck and elite deck, minus the boss and anything sharing the boss's art; each room takes the next cards, so no monster repeats in a run and the same seed gives the same run. Weaknesses come from `Balance.weaknessesOf` (own `weaknesses`, else the wing's; castle and jungle monsters have their own, none physical). Also per profile: `hpPct`, `damagePct`, `playerDamagePct`, `abilityEveryMs`, `firstAbilityMs`, `windupMs`, `roomClockMs`, `bossClockMs`, `enrageDamagePct`, `enrageAttackPct`, `lethalSignature`. `raid.roomCycle` / `startWing` no longer exist. Difficulty = lobby vote (majority, ties easier, none = Normal), fixed at the start.
- **Abilities** (`abilities`: charge, slam, signatures): elites and bosses roll one from `abilities` `abilityEveryMs × bracket.abilityEveryPct` after their last one **ended** (landed, fizzled, interrupted or cancelled); a boss opens with its signature, then alternates. **At most one telegraph per room**, and after one ends the room stays quiet for at least the profile's `minQuietMs` (Easy 5 s, Normal 3.5 s, Hard 4 s; Hard `abilityEveryMs` 4.5 s; `AbilityTest.everyTelegraphIsFollowedBySeveralSecondsOfQuiet`); freeze pauses the wind-up. Charge: one named hero; taunter takes it; fizzles if the hero is no longer in the fight; block/dodge/guard (50 %) counter. Slam: every hero, own block/dodge only. Signature damage ≥ max HP only on Hard (`lethalSignature`); `AbilityTest.onlyAHardSignatureKnocksOutAFullHpHero` guards every other hit (largest: 198, Normal enraged Bone Storm and Hard enraged Charge, vs the 200-HP minimum). Ordinary attacks (`Combat.attackDamage`) stay ≤ 80 % of the smallest hero's HP for every monster × difficulty, enraged (`AbilityTest.noOrdinaryAttackComesCloseToKnockingOutAFullHpHero`; largest 160, the Glacial Scholar on Hard). The host's difficulty choice (System Configuration, or `RR_DIFFICULTY`) goes through `RaidRoom.setHostDifficulty(pick or null)`: a pick ignores votes and leavers, null is the players' vote; during a run it waits in `pendingHostDifficulty` and `reset()` applies it, so a run is never changed mid-way.
- **Interrupt**: one per hero per run (`raid.interruptsPerRun`), a Cast with `raid.interruptWireId` 900; INVALID if used, KNOCKED_DOWN while down, NO_TARGET with no telegraph (the last two don't use it up).
- **Room clock**: past `roomClockMs` (`bossClockMs`) the monsters enrage (×`enrageDamagePct`, attacks ×`enrageAttackPct`) until the clear; it keeps running while every hero is away.
- **Ordinary attacks** go around a charge's hero while it winds up (unless nobody else is standing). Party scaling: HP × (0.1 + 0.65 × players); brackets set monsters (1 / 2 / 2 / 2), attack intervals and `abilityEveryPct`. Between rooms the **results phase** runs: per-hero damage / healing / saves are counted for the room and the run; the next room starts when every seated non-away player has continued, after `resultsTimeoutMs` (10 s), or when the host continues; all actions are refused meanwhile, power and revive windows stand still, and the next room adds `betweenRoomPower` (6) (`docs/guide/05-game-rules.md`, "Results phase").
- **Scoring**: boss 1,000 − 10/s from the boss room's start (floor 200); full clear +500 = won with no hero dead. `RaidEvent.RaidWon` / `Enraged` / `AbilityTelegraph` / `AbilityLanded` / `AbilityInterrupted`; `RoomView.won`, `roomMsLeft`, `enraged`, `roomCount`; `MonsterView.boss`, `telegraph`; `PlayerView.interruptReady`. `RaidRoom.abilityDamage` is the host's `Targeted.damage`.

Demo bots (`shared/.../bot/`): `BotBrain` (decisions by priority, skill levels from the `bots` block of balance.json), `BotPlayer` (envelope bytes in/out + gestures; used by phones, host bots and the simulator). `BotBrain.counter` answers telegraphs from the same State fields phones get: a charge on me → own block/dodge, else Interrupt (signature or knockout), else freeze; on a teammate → Guard Ally, ally Divine Shield, Taunt (never into a knockout of the bot itself: the hit as it lands on the taunter, so never a Hard lethal signature), else Interrupt (knockout), else freeze; a slam → block/dodge, else Interrupt a signature, else freeze. Good and Expert `Wait` to save power for a counter they can afford in time (Casual doesn't; Masher never counters), Guard the same low ally at most once per 12 s, and a Cleric opens with Holy Nova after a slam. Messages come from `:shared:proto` (Wire, `implementation` so they stay out of the RRShared header). `jvmMain/…/bot/SimHost` + `Simulate.kt` = `./gradlew :shared:simulate` → `docs/balance-sim.md` (whole runs, gate table: Easy ≤ 180 s, Good ≥ 90 %, Masher ≤ 50 %; Normal 240–360 s, Good ≥ 85 %, Masher ≤ 25 %; Hard 420–480 s, Expert ≥ 80 %, Good ≥ 60 %, Masher ≤ 5 %; parties 2–4). Tests: `bot/BotBrainTest`, `bot/BotPlayerTest`, `jvmTest/…/SimHostTest`, `jvmTest/…/BalanceGatesTest` (the gates on an independent 60-run sample; a balance change that breaks a gate fails `:shared:jvmTest`). Change a bot number in balance.json; change bot behaviour in `BotBrain`/`BotPlayer` only (both platforms get it).

`balance.json` is embedded at build time by `generateBalance` in `shared/build.gradle.kts`
(→ `shared/build/generated/balance/.../EmbeddedBalance.kt`, never edit it). Unknown keys fail to
parse; `Balance.validate()` rejects bad ids and ranges. **Rebuild after editing balance.json.**

## Who runs what

- Raid: the **host** runs `RaidRoom` (`TableHost` → `SharedRaidRules`). Phones only draw State.
- Arena: **each phone** runs its own `ArenaHero`; the target applies hits (`receiveHit`).
- Android has no host app.

## How each platform reaches the rules

- **Android**: depends on `:shared` directly (`android/net/build.gradle.kts`). `TableClient` /
  `ArenaClient` use `Balance.default`, `CardDef`, `ArenaHero`, `ArenaRules`; screens use `CardText`
  and `PlayerNames`. No adapter.
- **Apple**: RRNet (SwiftPM) can't link `RRShared`. RRNet declares protocols and plain snapshots:
  - `RaidRules`, `RaidSnapshot`, `RaidCastOutcome`, `RaidHostEvent`, `RaidCatalog`, `RaidCard`,
    enums `RaidElement`/`RaidCombo`/`RaidRoomKind`/`RaidCardTarget` → `RRNet/RaidModel.swift`
  - `ArenaRulesProvider`, `ArenaHeroRules`, `ArenaHeroSnapshot`, `ArenaHitResult` →
    `RRNet/ArenaClient.swift`
  - Adapters (translation only, no rules):
    - `SharedRaidRules` + `RaidCatalog.shared` in `apple/RuneRaidHost/RuneRaidHostApp.swift`
    - `SharedArenaRules`, `SharedArenaHero` + `RaidCatalog.shared` in
      `apple/RuneRaidPlayer/RuneRaidPlayerApp.swift`
    - The two `RaidCatalog.shared` copies must stay identical.
  - Kotlin/Native names in Swift: `Balance.companion.default_`, `CardText.shared`,
    `PlayerNames.shared`, `ArenaRules.shared`; Ints are `Int32`/`Int64`.

## Invariants

1. No rules in app code. Swift adapters translate; Android screens display. Damage, combos,
   power, results, name checks and card text all come from `shared/`.
2. No Ditto, UI or platform APIs in `shared/` (only `kotlinx-serialization-json`).
3. No game numbers in code. Exceptions to keep in sync by hand: `CardText` fixed strings
   (`take their hit at half`, `×2 from behind`) and the catch overlay's 0.6 sweet spot (`CatchOverlay`
   in `RRNet/PlayerView.swift` and `MainActivity.kt`). The heal numbers are read from `balance.heal`:
   `CardText.summary(card, heal)` and `CardText.healCatch(heal)` (the overlay label; Swift via
   `RaidCatalog.healCatchText`), locked by `BalanceTest.theHealTextComesFromTheBalance`.
   Numbers players see (scores, HP, damage, heals) go through `NumberText.grouped` ("8,202", any
   locale): shared Kotlin `NumberText` on Android, RRNet's Swift twin (`Sources/RRFormat`) on Apple.
4. Wire ids (`wireId` on cards, monsters, loot) are protocol: unique, positive, never reused.
5. Never name a Kotlin member Swift sees `self`, `description`, `hash` or `class` (Kotlin/Native
   export crashes the Apple apps; see `CardTarget.CASTER`).
6. Use `SeededRng`, never `kotlin.random`, in rules.
7. Raid time is host ms in arrival order; Arena time is each phone's own clock.
8. Swift and Kotlin screens change together (parity).

## Recipes

### Change a number
1. Edit `balance/balance.json`.
2. `./gradlew :shared:jvmTest`; fix tests that pin the old value (`BalanceTest`, `FullCombatTest`, …).
   `BalanceGatesTest` and `AbilityTest.onlyAHardSignatureKnocksOutAFullHpHero` fail if the change
   breaks a simulator gate or makes a non-signature hit lethal. Run `./gradlew :shared:simulate`
   (`--balance <file>` to try a copy first) and read `docs/balance-sim.md`.
3. Rebuild apps (`tools/build-all.sh`). Check the hand-synced strings in invariant 3.

### Add a card
1. `balance.json` → `cards`: new `id`, new `wireId` in the class range (Warrior 1xx, Mage 2xx,
   Cleric 4xx, Rogue 5xx), `name`, `cost` (≤ `power.max`), effect fields.
2. Add the id to a class `deck`, or `arenaOnly: true` + the class's `arenaCard`.
3. New effect only:
   - field with a default on `CardDef` (+ check in `validate()`);
   - logic in `Combat.resolveHit` and/or `RaidRoom.castAttack` / `castSupport`, and in
     `ArenaHero.prepareCast` / `receiveHit` if it works 1v1;
   - phrase in `CardText.summary`;
   - if phones need the field: `RaidCard` in `RaidModel.swift` + both `RaidCatalog.shared` copies
     (Android reads `CardDef` directly).
4. Tests in `FullCombatTest.kt`. Update `BalanceTest` card counts (24 Raid + 3 Arena-only now).

### Add a monster
1. `balance.json` → `monsters`: `id`, new `wireId` (3xx), `group` (`dungeon`/`castle`/`jungle`), `tier`
   (`grunt`/`elite`/`boss`), `hp`, `damage`, optional `abilities`; a boss also `signature`. A
   dungeon monster has a `wing` (its weaknesses); a castle or jungle monster has its own `weaknesses`. `art`
   only to borrow another monster's sprite (a monster whose art equals the boss's art is left out
   of that run's draw). The monster appears in any room of a difficulty that uses its `group`
   (the draw); a difficulty's `boss` names its boss. Validation needs enough grunts and one elite per elite room.
2. Art: prompt in `art/monsters/monsters.json`, `tools/art/make_art.py monsters <id>` (costs a
   PixelLab generation: ask first), `tools/art/install_art.py` → `monster_<wireId>.png` on both
   platforms. No art = gray box.
3. `BalanceTest` expects 3 grunts + 1 elite per wing.

### Add a class
1. `balance.json`: class (`id`, `name`, `role`, `raidHp`, `arenaHp`, `powerName`,
   `arenaWeaknesses`, `deck`, optional `arenaCard`) + its cards.
2. `proto/runeraid/v1/messages.proto`: new `HeroClass` value; regenerate fixtures
   (`swift run --package-path tools/fixturegen fixturegen`).
3. Swift: `RaidClass.heroClass`, `RaidClass.id(for:)`, `powerColor` (`RaidModel.swift`);
   `ClassIcon.symbol` (`ArenaView.swift`).
4. Android: class ↔ `HeroClass` maps in `android/net/.../TableClient.kt`; `powerColor` in
   `android/app/.../MainActivity.kt`.
5. Art: `class_<id>` icon for `ClassEmblem` (both platforms).
6. `BalanceTest` class list; rules tests.

### Change a Raid or Arena rule
1. Change `RaidRoom` / `Combat` / `ArenaHero` / `ArenaRules`.
2. New data out of `RaidRoom`: add it to the view or a `RaidEvent`, then the Swift snapshot /
   `RaidHostEvent` + `SharedRaidRules` mapping, `TableHost` (message or scene event), and if
   phones need it, `messages.proto` (`rune-raid-networking` skill) + both `TableClient`s.
3. New Arena data: `ArenaHeroView` → `ArenaHeroSnapshot` + `SharedArenaHero.snapshot`; Android
   reads `ArenaHeroView` directly.

### Change a screen
- Host: `RRNet/HostLobbyView.swift` (split view: main view left, detail view right), `RRNet/RaidScene.swift`.
- Player Raid: `RRNet/PlayerView.swift`, `RRNet/LobbyView.swift` ↔ `MainActivity.kt`
  (`Battle`, `LobbyScreen`).
- Arena: `RRNet/ArenaView.swift` ↔ `MainActivity.kt` (`ArenaScreen`, `ArenaDuel`).
- Heroes: `RRNet/CharacterViews.swift`, `RRNet/Characters.swift` ↔ `CharacterScreens.kt`,
  `android/net/.../Characters.kt`.

## Tests

- `./gradlew :shared:jvmTest`: 348 tests (BalanceGatesTest included, under a minute), JVM only. Run after any rules or balance change.
- Then `tools/build-all.sh` (Android + both Apple apps) to catch Swift adapter breaks; Kotlin API
  changes surface as Swift compile errors in the two `*App.swift` files.
- Play check: `RR_AUTOPLAY=1` / `--ez autoPlay true` (bot mode) or host bots; balance check: `./gradlew :shared:simulate` (see `rune-raid-build-and-test`).

## Known gaps (don't "fix" silently; they're open work)

- No doors or Ready/countdown; the run is fixed per difficulty. Bosses use placeholder art; the
  rest of the ability pool, elite affixes and two-phase bosses are slice 2.
- Thin gate margins (Hard Expert×3 +1–3 points, Easy Good gate test +2, Hard Masher×3 1 % (test 2 %, limit 5)); no human playtest; the Lich Queen is unused by any difficulty
  of the slice-1 balance yet.
- Arena: 1v1 only, no items/stuns; freeze, Backstab ×2 and combos do nothing 1v1.
- `PlayerNames.problem` strips digits before its leetspeak replacements, so `sh1t` passes.
