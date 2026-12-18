---
name: rune-raid-game-rules
description: Use when changing Rune Raid's game numbers (balance/balance.json), cards, monsters, wings, loot, classes, or the Raid and Arena rules (RaidRoom, Combat, ArenaHero, ArenaRules, PlayerNames, CardText in the shared C++ rules, cpp/rules), or the host and player screens that show them (RaidScene, PlayerView battle, ArenaView, Android MainActivity Battle/ArenaScreen, hero spellbook). Covers where each rule lives, how Swift (RRRules), Android (JNI in android/core) and MonoGame reach the C++ rules, step-by-step recipes for every platform, the invariants, and the tests to run.
---

# Rune Raid — game rules

Full reference: [05-game-rules.md](../../../docs/guide/05-game-rules.md) (engine) and
[06-game-flow-and-screens.md](../../../docs/guide/06-game-flow-and-screens.md) (screens, phases).
Design intent (not always built): [01-game-design.md](../../../docs/01-game-design.md).

## Where things live

| What | Only here |
| --- | --- |
| Every game number, card, monster, wing, loot item, class | `balance/balance.json` |
| Every rule | `cpp/rules/src/` |
| Rules tests | `android/core/src/test/kotlin/com/ditto/runeraid/rules/` |

Find native Raid combat and state in `cpp/rules/src/raid`, Arena hero and room state in `cpp/rules/src/Arena*.cpp`, and bot decisions in `cpp/rules/src/bot`. Tournament registration, bracket transitions and display text live under `cpp/rules/src/tournament`. Native balance validation and catalog operations live under `cpp/rules/src/catalog`. The platform adapters expose snapshots, commands and generated stream messages to their respective clients.

## The Raid run (challenge engine, slice 1)

- **Runs are data per difficulty** (`balance.json` → `difficulties`, `DifficultyProfile`): `rooms` (wing + kind), `group` (`dungeon`, `castle` or `jungle`), `boss` (a boss monster of that group) and optional `bossWing` (the boss room's background; else the last room's wing). Easy = Morrowgrave castle: Great Hall → Chapel Crypt (elite) → Throne Room, Count Vharos (castle group, own art, signature Blood Tithe). Normal = Greenmaw jungle: Overgrown Trail → Ruin Crossing (treasure) → Temple Courtyard (elite) → Thunderjaw's Crater (`bossWing`), Gorrax the Thunderjaw (jungle group: 8 grunts, Crownhorn Trihorn + Bramblehide Clubtail elites; own art, signature Thunder Rush, a charge, not lethal; wings 9–12). Hard 4 rooms + Iron Tyrant (own art) in `lava_throne` (wing 8). Monsters are **drawn from the group, not the wing** (`rules/RunDraw.kt`): at run start a seeded Fisher–Yates grunt deck and elite deck, minus the boss and anything sharing the boss's art; each room takes the next cards, so no monster repeats in a run and the same seed gives the same run. Weaknesses come from `Balance.weaknessesOf` (own `weaknesses`, else the wing's; castle and jungle monsters have their own, none physical). Also per profile: `hpPct`, `damagePct`, `playerDamagePct`, `abilityEveryMs`, `firstAbilityMs`, `windupMs`, `roomClockMs`, `bossClockMs`, `enrageDamagePct`, `enrageAttackPct`, `lethalSignature`. `raid.roomCycle` / `startWing` no longer exist. Difficulty = lobby vote (majority, ties easier, none = Normal), fixed at the start.
- **Abilities** (`abilities`: charge, slam, signatures): elites and bosses roll one from `abilities` `abilityEveryMs × bracket.abilityEveryPct` after their last one **ended** (landed, fizzled, interrupted or cancelled); a boss opens with its signature, then alternates. **At most one telegraph per room**, and after one ends the room stays quiet for at least the profile's `minQuietMs` (Easy 5 s, Normal 3.5 s, Hard 4 s; Hard `abilityEveryMs` 4.5 s; `AbilityTest.everyTelegraphIsFollowedBySeveralSecondsOfQuiet`); freeze pauses the wind-up. Charge: one named hero; taunter takes it; fizzles if the hero is no longer in the fight; block/dodge/guard (50 %) counter. Slam: every hero, own block/dodge only. Signature damage ≥ max HP only on Hard (`lethalSignature`); `AbilityTest.onlyAHardSignatureKnocksOutAFullHpHero` guards every other hit (largest: 198, Normal enraged Bone Storm and Hard enraged Charge, vs the 200-HP minimum). Ordinary attacks (`Combat.attackDamage`) stay ≤ 80 % of the smallest hero's HP for every monster × difficulty, enraged (`AbilityTest.noOrdinaryAttackComesCloseToKnockingOutAFullHpHero`; largest 160, the Glacial Scholar on Hard). The host's difficulty choice (System Configuration, or `RR_DIFFICULTY`) goes through `RaidRoom.setHostDifficulty(pick or null)`: a pick ignores votes and leavers, null is the players' vote; during a run it waits in `pendingHostDifficulty` and `reset()` applies it, so a run is never changed mid-way.
- **Ditto Office** (hidden one-room run, Adam Fish 362 alone in `office_cubes`): `specialRuns.ditto_office` in balance.json, fixed numbers whatever the difficulty; host API `RaidRoom.requestDittoOffice()` / `clearDittoOffice()` (lobby only) / `dittoOffice` / `runLabel` ("ditto_office" in records); `reset()` clears it. Entry: the host presence viewer's secret search `adam_fish` + search icon (`SecretEntry` in RRFormat → `TableHost.secretSearch`, lobby only; host lobby banner with BACK TO NORMAL → `TableHost.backToNormal`; phones show a DITTO OFFICE card from `PhaseChange.special_run`); records label it via `RunLabel` (Swift `Stats.RunLabel`): "DITTO OFFICE"; the phones' room header uses `RunLabel.header(specialRun, difficulty)` ("BOSS · ROOM 1/1 · DITTO OFFICE"). Case and surrounding spaces are ignored, Return also submits, and the mode lasts one run (BACK TO NORMAL undoes it in the lobby). Adam is animated on host and phones (presentation only, from State; format in `docs/guide/02-tools-testing-and-art.md` §Animated monsters). Moves cycle Karate Chop 708 → Always Rock 709 → Vulcan Salute 710; Executive Recovery 711 (kind `heal`) once below 25 % after a 2 s beat (`quietBeforeMs`), 4.5 s wind-up (a freeze delays, never prevents it), heals to 75 % of max (rounded down), interruptible, then phase two (`phaseTwoGapPct`/`phaseTwoWindupPct`, wind-ups ≥ `raid.minWindupMs`). Solo/pair/trio/four HP via `partyHpPct` (with `hpPct` 180: {1: 96, 2: 132, 3: 129, 4: 185}, retuned 2026-11-21 for the self-Heal); a party of 4 is also paced by `partyAttackPct` {4: 300} / `partyAbilityPct` {4: 200} (Office-only, × the shared bracket via `DifficultyProfile.bracket`; normal difficulties set none; `OfficePaceTest`); Always Rock's beats via `AbilityCounts`. Events `MonsterRecovered`, `PhaseTwo`. Gates: Expert ×3 40–60 %, ×3 with the recovery noticed 50 % ≥ 20 %, solo 10–20 %, ×4 60–90 %, 1 < 2 < 3 < 4, and per skill (Casual/Good/Expert) never more than 3 points down from n to n+1 heroes. Details: `docs/guide/05-game-rules.md`, "Ditto Office".
- **Heal can target yourself** (user decision 2026-11-21): Heal is `allyOrSelf`. On a teammate it is caught as before (`CatchPrompt`); on yourself (no target, or your own id) it lands at once for the card's `soloHealPct` (30 %, the 1v1 amount), no catch, healing but never a save (`RaidRoom.castSupport`; `validate()` needs `soloHealPct` on an `allyOrSelf` caught heal; tests `HealSelfTest`). Guard Ally, Mana Gift and Revive stay `ally` (never yourself). Phones need no special case: `canDropOnYou` / `FightDrop.selfLegal` read the target, so a Heal dropped on a monster or the You card heals you. Bots self-Heal under `healBelowPct` when no standing teammate is lower.
- **Interrupt**: one per hero per run (`raid.interruptsPerRun`), a Cast with `raid.interruptWireId` 900; INVALID if used, KNOCKED_DOWN while down, NO_TARGET with no telegraph (the last two don't use it up).
- **Room clock**: past `roomClockMs` (`bossClockMs`) the monsters enrage (×`enrageDamagePct`, attacks ×`enrageAttackPct`) until the clear; it keeps running while every hero is away.
- **Ordinary attacks** go around a charge's hero while it winds up (unless nobody else is standing). Party scaling: HP × (0.1 + 0.65 × players); brackets set monsters (1 / 2 / 2 / 2), attack intervals and `abilityEveryPct`. Between rooms the **results phase** runs: per-hero damage / healing / saves are counted for the room and the run; the next room starts when every seated non-away player has continued, after `resultsTimeoutMs` (10 s), or when the host continues; all actions are refused meanwhile, power and revive windows stand still, and the next room adds `betweenRoomPower` (6) (`docs/guide/05-game-rules.md`, "Results phase").
- **Sound events**: the room also emits `RoomStarted {roomIndex, kind, wing, runStart}` (end of `Room::start`), `MonsterDied {monsterIndex, byId, cause: card|splash|poison}` (each kill, before the `CastLanded` of its cast; on a clearing cast the order is `MonsterDied`, [`Splash`, `MonsterDied`], `RoomCleared`, [`LootDropped`], `ResultsUpdated`, `RaidWon` (boss rooms), `CastLanded`, because `Room::attack` calls `checkClear` first; not pinned by a test) and `CastLanded {byId, cardWireId, element|none, attack, weaknessHit, kills, heal}` (once per OK card cast; no interrupts or potions; `heal` includes attack cards that heal). Kotlin's `RaidEvent` and Swift's `RaidHostEvent` decode them. `cpp/sfx` turns them into Raid sounds (guide 11, "Raid moments"); a new rules event the host should hear needs a `hostType` entry there and a test.
- **Scoring**: boss 1,000 − 10/s from the boss room's start (floor 200); full clear +500 = won with no hero dead. `RaidEvent.RaidWon` / `Enraged` / `AbilityTelegraph` / `AbilityLanded` / `AbilityInterrupted`; `RoomView.won`, `roomMsLeft`, `enraged`, `roomCount`; `MonsterView.boss`, `telegraph`; `PlayerView.interruptReady`. `RaidRoom.abilityDamage` is the host's `Targeted.damage`.

Demo bots (`cpp/rules/src/bot/`): `BotBrain` (decisions by priority, skill levels from the `bots` block of balance.json), `BotPlayer` (envelope bytes in/out + gestures; used by phones, host bots and the simulator). `BotBrain.counter` answers telegraphs from the same State fields phones get: a charge on me → own block/dodge, else Interrupt (signature or knockout), else freeze; on a teammate → Guard Ally, ally Divine Shield, Taunt (never into a knockout of the bot itself: the hit as it lands on the taunter, so never a Hard lethal signature), else Interrupt (knockout), else freeze; a slam → block/dodge, else Interrupt a signature, else freeze. Good and Expert `Wait` to save power for a counter they can afford in time (Casual doesn't; Masher never counters), Guard the same low ally at most once per 12 s, and a Cleric opens with Holy Nova after a slam. Messages come from `:android:proto` (Wire). `android/core/src/test/…/bot/SimHost` + `Simulate.kt` = `./gradlew :android:core:simulate` → `docs/balance-sim.md` (whole runs, gate table: Easy ≤ 180 s, Good ≥ 90 %, Masher ≤ 50 %; Normal 240–360 s, Good ≥ 85 %, Masher ≤ 25 %; Hard 420–480 s, Expert ≥ 80 %, Good ≥ 60 %, Masher ≤ 5 %; parties 2–4). Tests: `bot/BotBrainTest`, `bot/BotPlayerTest`, `bot/SimHostTest`, `bot/BalanceGatesTest` (the gates on an independent 60-run sample; a balance change that breaks a gate fails `:android:core:test`). Change a bot number in balance.json; change bot behaviour in `BotBrain`/`BotPlayer` only (both platforms get it).

On Android, `balance.json` is embedded at build time by `generateBalance` in `android/core/build.gradle.kts`
(→ `android/core/build/generated/balance/kotlin/.../EmbeddedBalance.kt`, never edit it). Apple bundles
`RRNet/Resources/balance.json`, a symlink to the file. The C++ rules validate it (`cpp/rules/src/catalog/Validation.cpp`). Unknown keys fail to
parse; `Balance.validate()` rejects bad ids and ranges. **Rebuild after editing balance.json.**

## Who runs what

- Raid: the **host** runs `RaidRoom` (`TableHost` → `SharedRaidRules`). Phones only draw State.
- Arena: **each phone** runs its own `ArenaHero`; the target applies hits (`receiveHit`).
- Android has no host app.

## How each platform reaches the rules

- Android loads `rrrules` through JNI. Its typed models and tests live in `android/core`.
- Apple builds the native C++ target as part of RRNet. Swift adapts room events, snapshots, catalog values and tournament records for the host and player.
- MonoGame imports the C ABI into C#. All three platforms load the same game numbers from `balance/balance.json`.

## Invariants

1. No rules in app code. Swift adapters translate; Android screens display. Damage, combos,
   power, results, name checks and card text all come from `cpp/rules`.
2. No Ditto, UI or platform APIs in `cpp/rules` or `cpp/claims` (C++17 and the bundled `nlohmann/json` only).
3. No game numbers in code. Exceptions to keep in sync by hand: `CardText` fixed strings
   (`take their hit at half`, `×2 from behind`) and the heal catch's 0.6 sweet spot (`HealCatchGrade`
   in RRFormat `FightMessage.swift` and android/net `FightMessage.kt`, same test vectors). The heal numbers are read from `balance.heal`:
   `CardText.summary(card, heal)` and `CardText.healCatch(heal)` (the overlay label; Swift via
   `RaidCatalog.healCatchText`), locked by `BalanceTest.theHealTextComesFromTheBalance`.
   Numbers players see (scores, HP, damage, heals) go through `NumberText.grouped` ("8,202", any
   locale): `NumberText` in `android/core` (over the C++ rule) on Android, RRNet's Swift twin (`Sources/RRFormat`) on Apple.
4. Wire ids (`wireId` on cards, monsters, loot) are protocol: unique, positive, never reused.
5. Keep the C ABI (`cpp/rules/include/`) the only door into the rules: Swift, JNI and C# all call it.
6. Use the rules' seeded SplitMix64 `Random` (`raid::Random`; Kotlin `SeededRng` wraps it), never `rand()` or `<random>`, in rules.
7. Raid time is host ms in arrival order; Arena hero time is each phone's own clock, and Arena stamps (`Hlc`) ride the shared match clock.
8. Swift and Kotlin screens change together (parity).

## Recipes

### Change a number
1. Edit `balance/balance.json`.
2. `./gradlew :android:core:test`; fix tests that pin the old value (`BalanceTest`, `FullCombatTest`, …).
   `BalanceGatesTest` and `AbilityTest.onlyAHardSignatureKnocksOutAFullHpHero` fail if the change
   breaks a simulator gate or makes a non-signature hit lethal. Run `./gradlew :android:core:simulate`
   (`--balance <file>` to try a copy first) and read `docs/balance-sim.md`.
3. Rebuild apps (`tools/build-all.sh`). Check the hand-synced strings in invariant 3.

### Add a card
1. `balance.json` → `cards`: new `id`, new `wireId` in the class range (Warrior 1xx, Mage 2xx,
   Cleric 4xx, Rogue 5xx), `name`, `cost` (≤ `power.max`), effect fields.
2. Add the id to a class `deck` (Raid), or set `arenaOnly: true` and add it to the class's `arenaDeck` (PvP).
3. New effect only:
   - field with a default on `CardDef` (+ check in `validate()`);
   - logic in `Combat.resolveHit` and/or `RaidRoom.castAttack` / `castSupport`, and in
     `ArenaHero.prepareCast` / `receiveHit` if it works 1v1;
   - phrase in `CardText.summary`;
   - if phones need the field: `RaidCard` in `RaidModel.swift` + both `RaidCatalog.shared` copies
     (Android reads `CardDef` directly).
4. Tests in `FullCombatTest.kt`. Update `BalanceTest` card counts (counts of Raid and Arena-only cards).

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
   `arenaWeaknesses`, `deck`, `arenaDeck`) + its cards.
2. `proto/runeraid/v1/messages.proto`: new `HeroClass` value; regenerate fixtures
   (`swift run --package-path tools/fixturegen fixturegen`).
3. Swift: `RaidClass.heroClass`, `RaidClass.id(for:)`, `powerColor` (`RaidModel.swift`);
   `ClassIcon.symbol` (`ArenaView.swift`).
4. Android: class ↔ `HeroClass` maps in `android/net/.../TableClient.kt`; `powerColor` in
   `android/app/.../MainActivity.kt`.
5. Art: `class_<id>` icon for `ClassEmblem` (both platforms).
6. `BalanceTest` class list; rules tests.

### Change a PvP (Arena) deck
1. `balance.json` → the class's `arenaDeck` is the **complete** 1v1 deck (`ArenaHero.deck()` returns it as is). Every class must have exactly 4 attacks (`CardDef.isAttack`, target MONSTER); `Balance.validate()` rejects anything else, so an unequal file fails to load. Self cards (shields, heals) are extra. A class's `arenaWeaknesses` must include an element another class's PvP deck deals (`ArenaTest.everyClassHasAWeaknessAnOpponentCanHit`).
2. Only `arenaOnly` cards may be tuned freely; every other card is shared with the Raid, so its numbers stay put. New cards need a never-used `wireId` (retired ids such as Taunt 106 still resolve in `receiveHit`).
3. Current decks: Warrior Cleave, Shatter Strike, Flame Brand, Shield Bash (108, 8 physical, cost 1) + Shield Wall, Second Wind; Cleric Smite, Radiant Mark, Holy Nova, Judgment (407, 14 holy) + Heal, Divine Shield; Rogue Backstab, Poison Dagger, Exploit, Venom Cloud + Shadowstep, Bandage; Mage Firebolt, Frost Lance, Scorch (209, 8 fire, cost 1), Siphon (17) + Mana Shield (208, blocks one hit within 4 s like Shield Wall). Arena HP: Warrior 420, Mage 300, Cleric 300, Rogue 250 (balance version 8: 7 → 8 in phase 7 for the 2v2 decks; 6 → 7 on 2026-11-26 only so protocol-8 builds grey out protocol-9 matches, no number changed). 2v2 decks (`arena2v2Deck`, host-run 2v2 only): the 1v1 deck with Second Wind → Guard Ally (Warrior), Mana Shield → Mana Gift (Mage), + Revive (Cleric); Rogue unchanged; the same 4 attacks. The Arena auto-play bot (both clients) and `ArenaSim` share one policy, `rules/ArenaBot.kt` (`ArenaBotTest`): defend, the glowing weakness, an attack held for `STALE_AFTER_CASTS` (5) of its casts, the biggest attack; Swift reaches it through `ArenaRulesProvider.makeBot`.
4. **Bump `balance.json` `version`** whenever any Arena number or deck changes (8 today, raised in phase 7 with the 2v2 decks; raised from 6 to 7 on 2026-11-26 with the synced start, so older builds grey out new matches): it is written into each new `arenaMatches` document as `rules`, and phones only join matches with their own version ("needs update" otherwise; `ArenaRules.joinable`), so two builds never duel with different cards. Update `RuneRaidRulesTest`'s banner. Raid is unaffected; revert the date line `:android:core:simulate` writes into `docs/balance-sim.md` if the Raid report is otherwise identical.
5. Rebuild the native rules, run `./gradlew :android:core:test`, then `./gradlew :android:core:simulateArena` → `docs/arena-sim.md`: every class's overall win rate must stay in 0.40–0.60 under the reaction model (bots wait 150–450 ms each time they can cast; cast gap 1.5 s ± 500 ms around each bot's own tempo of 1.2–1.8 s; 10 ms steps), phone-to-phone and host-run (report seeds, offset 0, phone/host-run: W .50/.51, M .52/.53, C .53/.52, R .45/.44; gate seeds, offset 1.5e10: phone W .517 M .513 C .519 R .452, host-run W .508 M .519 C .520 R .453). The gates `ArenaSimTest.phoneArenaUnderTheReactionModelKeepsEveryClassInRange`, `hostRunDuelsUnderTheReactionModelKeepEveryClassInRange` and `theTwoEnginesAgreeUnderTheReactionModel` (within 0.05) must stay green; the instant-bot tables are history only (instant bots cast on the millisecond the glow opens, an artifact). To change only the Tournament, put overrides in `tournament` (empty today; no `version` bump: `version` is the phones' Arena rules).
6. New card art goes through `tools/art/make_art.py cards <ids>` (ask first; PixelLab generations cost credits).

### Change a Raid or Arena rule
1. Change `RaidRoom` / `Combat` / `ArenaHero` / `ArenaRules`.
2. New data out of `RaidRoom`: add it to the view or a `RaidEvent`, then the Swift snapshot /
   `RaidHostEvent` + `SharedRaidRules` mapping, `TableHost` (message or scene event), and if
   phones need it, `messages.proto` (`rune-raid-networking` skill) + both `TableClient`s.
3. New Arena data: `ArenaHeroView` → `ArenaHeroSnapshot` + `SharedArenaHero.snapshot`; Android
   reads `ArenaHeroView` directly.

### Change a screen
- Host: `RRNet/HostLobbyView.swift` (split view: main view left, detail view right), `RRNet/RaidScene.swift`.
- Host tournament booth (the detail view in PVP TOURNAMENT mode, plan 2026-12-04): `HostTournamentBoardView` picks registration (`BoothRegistrationView` in `BoothViews.swift`), the live match (`HostDuelView.swift`, hosting the SpriteKit `BoothDuelScene` in `RRNet/Duel/`), the bracket (`HostLadderView.swift` `HostBracketView`, `BoothBracketView.swift`; geometry RRFormat `BracketLayout`) or the champion (`BoothChampionView.swift`). Every word from `HostText` / `Ladder` / `Watch`; ping colours `PingBand` / `PingColor`. Guide 06, "The tournament booth: ping and pixel art".
- Player Raid: `RRNet/PlayerView.swift`, `RRNet/LobbyView.swift` ↔ `MainActivity.kt`
  (`Battle`, `LobbyScreen`). The fight screen (2026-11-21) is Header · Message · Monsters (room background) ·
  Party (others only) · Cards · Belt · You; wide: monsters left, the rest right. Its pieces (`PlayingCard`,
  `KindFrame`, `MessageFrame`, `YouCard`, `RoomBackdropView`) are in `RRNet/FightViews.swift` ↔
  `android/app/.../FightViews.kt`; the pure choices (`FightSection`, `CardKind`, `FightDrop`, `FightArm`,
  `FightHint`) are twins in RRFormat `FightLayout.swift`/`FightScreen.swift` ↔ android/net
  `FightLayout.kt`/`FightScreen.kt` with the same test vectors. Drop rules: attacks only on monsters; a
  `self`/`allyOrSelf` card on the You card or let go over a monster casts on you (the user's rule: "if they drop a
  healing or helping card on a monster it's a self cast"); `ally` cards only on a teammate; a Heal (or Revive) also on a knocked-down teammate (`FightDrop.heroAccepts`, the tap
  rule). In the Arena an `allyOrSelf` card is tagged SELF. Card frames scale up on wide cards
  (`CardKind.framePixelScale`). One class-name fallback for labels (`PlayerLabel.classTitle` via
  `RaidCatalog.className` / `TableClient.className`). A new card needs its
  picture in `art/cards` (approved) or it shows a stand-in. **Every fight message is in the Message card**
  (2026-11-21), exactly two text lines (62 pt/dp, `FightMessage.Layout`; a warning is one line with a compact 32-tall
  INTERRUPT; 2026-11-22), most urgent first (`FightMessage.rows` / `fightMessageRows`): a warning (with
  INTERRUPT), a heal catch ("HEAL FROM <NAME>" + timing bar; tap or swipe up on the card; `HealCatchGrade`), then
  the latest other message (ROOM CLEARED, dead/down, drop reason, hint, last cast/hit; `HealLine` hides a heal
  of 0). Nothing overlays the cards, belt or You card. The fight header is one line (room · clock · score · ping · BOT · mesh ·
  cog; 22-pt icons with 40-pt hit areas; 5 taps on the room label = System Configuration). A monster's drop/tap
  target is its whole column of the panel (`MonsterColumns`). The monster panel draws each monster's name/BOSS tag, HP
  bar and status above its art (no wind-up line), feet on the panel's bottom edge, as the host's `RaidScene`. No
  loot in a fight: a Treasure room's potions are the TREASURE row on the results screen (`TreasureRow`, both
  apps; the host's shows who took each; a phone keeps a taken potion greyed with "YOU" or the taker's name from
  `LootDrop.claimed_by`, and shows "BELT n/N" — `TreasureLabel`). Heal-catch gesture: a tap or a drag ending
  > 30 up; sideways/down does nothing (Android `HealCatchGesture`). Names: `PlayerLabel.name` / `TableClient.playerName`. Guide 06 §Raid battle.
- Duel hit effects (Arena and tournament, both platforms, the booth): no game rule. Their rules, numbers and words are the C++ module `cpp/fx` (`rrfx`; the words `BLOCKED!`, `SHIELD`, `NO POWER`, `K.O.!`, `REFLECT`, ` x3!` live only there; card names come from the catalog). It reads hits as they happened and never decides one. The Apple duel is the SpriteKit `DuelScene` (`RRNet/Duel/`), the Cocos one `ArenaShellScene.cpp`. Guide 06 "The duel scene and hit effects".
- Arena: `RRNet/ArenaView.swift` + `ArenaViews.swift` (lobby, waiting, result; the duel is `RRNet/Duel/DuelScene`) ↔ Cocos `CocosArenaPresentation.kt` + `ArenaShellScene.cpp` (lobby in `PlayerPage.cpp`); the duel's sizes are `ArenaDuelLayout` (RRFormat ↔ android/core `ArenaStage.kt`, same tests). The tournament duel (1v1 and 2v2) reuses `ArenaShellScene` through `CocosDuelAdapter.kt`: no rule in C++ (the core decides targets, `canTarget`, `defaultTarget`; C++ only hit-tests Kotlin's rects and reports the slot, -1 = no slot).
- Heroes: `RRNet/CharacterViews.swift`, `RRNet/Characters.swift` ↔ `CharacterScreens.kt`,
  `android/net/.../Characters.kt`.

## Tests

- `./gradlew :android:core:test`: 653 tests (BalanceGatesTest and ArenaSimTest included, about 36 s), the C++ rules through JNI on the JVM, none failing (2026-11-27, after the phase 2 final-review fixes). The rules' own C++ tests: `cmake -S cpp/rules -B build/cpp-rules && cmake --build build/cpp-rules && ctest --test-dir build/cpp-rules`. Run after any rules or balance change. `ArenaSimTest` holds the three reaction-model gates (seed offset 1.5e10, 500 per pair: phone-to-phone 0–30 ms apart and host-run, every class 0.40–0.60; the engines within 0.05) and the engine-agreement input check `theAgreementComparisonPlaysTheSameNumbersOnBothEnginesWhateverTheSectionHolds` and the exact-duel check `aZeroStartGapPhoneDuelIsTheSameDuelAsTheHostRunRoomExceptTimeOutTies` (instant bots, 0 ms gap, the same duel on both engines).
- Then `tools/build-all.sh` (Android, MonoGame and both Apple apps) to catch adapter breaks; C ABI
  changes surface as compile errors in RRNet's `Native*.swift` files, the JNI glue and the MonoGame `Native*.cs` files.
- Play check: `RR_AUTOPLAY=1` / `--ez autoPlay true` (bot mode) or host bots; balance check: `./gradlew :android:core:simulate` (see `rune-raid-build-and-test`).

## Known gaps (don't "fix" silently; they're open work)

- No doors or Ready/countdown; the run is fixed per difficulty. Bosses use placeholder art; the
  rest of the ability pool, elite affixes and two-phase bosses are slice 2.
- Thin gate margins (Hard Expert×3 +1–3 points, Easy Good gate test +2, Hard Masher×3 1 % (test 2 %, limit 5)); no human playtest; the Lich Queen is unused by any difficulty
  of the slice-1 balance yet.
- PvP balance (decided 2026-11-26): both modes play today's Arena numbers (`tournament` empty), gated with reaction-delay bots; a simple bot model, not people. Smallest margins over three seed sets: .040 to the band (Rogue, host-run), .036 to 0.05 between the engines (Rogue). Pairs are one-sided and not gated (Mage over Cleric about .91, Rogue over Mage .85–.86, Warrior over Rogue .82–.84). Don't widen the 0.05 or the 0.40–0.60 band. Notes in `docs/arena-sim.md` (2026-11-26, later).
- Arena: 1v1 only, no items/stuns; fair but not cheat-proof (the replay check only logs); freeze, Backstab ×2 and combos do nothing 1v1.
- `PlayerNames.problem` strips digits before its leetspeak replacements, so `sh1t` passes.
