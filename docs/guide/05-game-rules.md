# 05 — Game rules (the shared Kotlin engine)

This page describes the rules as the code runs them today. The intended design is in [../01-game-design.md](../01-game-design.md); the differences are listed at the end.

Rules live in one place: `shared/` (Kotlin Multiplatform). Game numbers live in one file: `balance/balance.json`. The apps never compute damage, combos or results themselves.

## Module layout

| Path | What it holds |
| --- | --- |
| `shared/build.gradle.kts` | KMP targets: Android, JVM (for tests), `iosArm64`, `iosSimulatorArm64`, `macosArm64`. Apple targets build a static framework named `RRShared`. Also the `generateBalance` task. |
| `shared/src/commonMain/kotlin/com/ditto/runeraid/rules/Balance.kt` | `Balance` and its parts (`PowerBalance`, `CardDef`, `MonsterDef`, …), enums (`Element`, `MonsterTier`, `CardTarget`, `RoomKind`), `Balance.validate()`, `Balance.default`, the Tournament overrides (`TournamentBalance`, `ArenaOverride`, `ClassOverride`, `CardOverride`, `Balance.forTournament()`), and `CardText` |
| `…/rules/Raid.kt` | `Hand`, `CastStatus`, `CatchQuality`, `CastOutcome`, `RaidEvent`, the view types (`MonsterView`, `PlayerView`, `LootView`, `RoomView`) and `RaidRoom` |
| `…/rules/Abilities.kt` | `Telegraph` (a winding-up ability: monster, ability wire id, target, start, lands-at), `AbilityText.counters` (the counter list phones show), and the internal `Abilities` (pick, interval, damage, freeze pause) |
| `…/rules/Combat.kt` | `MonsterState`, `Setup`, `Poison`, `Combo`, `Hit`, `HitResult` and `Combat` (damage, combos, poison ticks, attack delay) |
| `…/rules/Arena.kt` | `ArenaHero`, `ArenaHitOutcome`, `ArenaHeroView`, `ArenaResult`, `ArenaRules` |
| `…/rules/ArenaRoom.kt` | The PvP Tournament's host-run match: `ArenaRoom` (two `ArenaHero`s on the host's clock), `ArenaRoomEvent`, `ArenaRoomEnd`, `ArenaRoomResult`, `ArenaRoomView` (see [The Tournament](#the-tournament-bracket-teams-arenaroom)) |
| `shared/src/commonMain/kotlin/com/ditto/runeraid/tournament/` | `Bracket.kt` (`TourneyFormat`, `BracketFill`, `BracketMatch`, `MatchStatus`, `MatchEnd`, `Bracket`), `Teams.kt` (`TourneyEntry`, `TourneyTeam`, `TeamDraw`, `Teams`): sizes, the draw, team codes, solo pairing; `TourneyDocs.kt` (`TourneyDoc`, `TourneyEntryDoc`, `TourneyStatus`, `TourneyDocs`: the `tournaments` / `tournamentEntries` documents, phase 2; the tolerant JSON reader they share with `stats/RecordDocs` is `docs/DocJson.kt`); `Registration.kt` (`Registration` and its view and text types: who is in, teams, every lobby, phone and host line, phase 2). The phase 2 files have callers on both phones and the host (guide 03); the draw, `advance` and the match have none yet; `Ladder.kt` (`Ladder`, `TourneyBracket`, `HostLadder`, `PhoneLadder`, `LadderState`, `LadderChange`: START, the bracket read back, test results, every ladder line, phase 3) |
| `…/rules/Power.kt` | `PowerBar` (power as a value at an anchor time plus a refill rate) |
| `…/rules/Weakness.kt` | `Weakness.at()` and `WeaknessState` (which element glows when) |
| `…/rules/Scaling.kt` | `Scaling.monsterHp()` |
| `…/rules/SeededRng.kt` | `SeededRng` (SplitMix64, same sequence on every platform) |
| `…/rules/PlayerNames.kt` | `PlayerNames` (hero name rules) |
| `…/rules/RuneRaidRules.kt` | `RuneRaidRules.VERSION` (`"0.2.0-full-combat"`) and `banner()`, the line both Apple apps print at launch to prove the bridge works |
| `shared/src/commonMain/kotlin/com/ditto/runeraid/stats/` | Event stats, all rules, no Ditto: `ClaimCode` (format, check character, typing, iterated SHA-256 hash; `Sha256`, `SecureRandom`), `RunRecord` / `ArenaRecord` / `ClaimRecord` and their document shapes (`Records`, `RecordDocs`), `RunRecords.fromRoom`, `Leaderboard`, `Claims` / `RecordLookup`, `PhoneCodes` (when a phone may show a code), `LocalClaim`. See [10-records-leaderboard-claims.md](10-records-leaderboard-claims.md) |
| `…/bot/BotBrain.kt` | Demo bots: `BotSkill` (MASHER, CASUAL, GOOD, EXPERT), `BotView`, `BotMove`, `BotBrain.decide` (one decision from the bot's picture of the room) |
| `…/bot/BotPlayer.kt` | `BotPlayer`: envelope bytes in (`onMessage`), envelope bytes out (`tick` → `BotOutput` on CTRL or LIVE) plus `BotGesture`s for the screen |
| `shared/src/jvmMain/kotlin/com/ditto/runeraid/bot/` | `SimHost` (a headless table: `RaidRoom` + the envelopes `TableHost` sends, Targeted included) and `Simulate.kt` (`./gradlew :shared:simulate` → `docs/balance-sim.md`, with the gate table; `--balance <json>` simulates another balance file); `ArenaSim.kt` (`./gradlew :shared:simulateArena` → `docs/arena-sim.md`: phone-to-phone duels and host-run `ArenaRoom` duels) |
| `shared/proto/` | `:shared:proto`: Wire-generated Kotlin for `proto/runeraid/v1/messages.proto` on every Kotlin target. `:shared` uses it as `implementation` (so the messages never reach the `RRShared` header, where names like `Difficulty` would clash with the rules' own); `:android:proto` re-exports it |
| `shared/src/commonTest/kotlin/com/ditto/runeraid/` | Common tests (rules, `tournament/`, `bot/BotBrainTest`, `bot/BotPlayerTest`, `stats/`) plus `jvmTest/…/bot/SimHostTest`, `BalanceGatesTest` and `ArenaSimTest`: 653 in all on 2026-11-27 (see [Tests](#tests)) |

`shared/` has no Ditto and no UI. Its dependencies are `kotlinx-serialization-json` and `:shared:proto` (Wire runtime).

## How balance.json gets into the binary

`shared/build.gradle.kts` registers a task `generateBalance`:

1. It reads `balance/balance.json`.
2. It refuses a file that contains `"""` and escapes `$`.
3. It writes `shared/build/generated/balance/kotlin/com/ditto/runeraid/rules/EmbeddedBalance.kt` with one constant: `internal const val EMBEDDED_BALANCE_JSON`.
4. `commonMain` uses that folder as a source dir, so every compile runs the task first.

`Balance.default` (a `lazy` in `Balance.companion`) parses that constant with `Json { ignoreUnknownKeys = false }` and calls `validate()`. So:

- No platform loads a file or a resource at runtime.
- A misspelled key in `balance.json` fails parsing (unknown keys are errors).
- A bad value fails `validate()`: duplicate ids or wire ids, wire id 0, unknown card in a deck, an `arenaOnly` card in a Raid deck, a wing with no grunt, a cost above `power.max`, poison with no duration, and so on.
- After editing `balance.json`, rebuild. Android picks it up through Gradle. The Apple apps pick it up because the Xcode pre-build phase runs `./gradlew :shared:embedAndSignAppleFrameworkForXcode`.

### What is in balance.json

| Block | Used by | Meaning |
| --- | --- | --- |
| `power` | `PowerBar` | max 10, start 5, refill 1 per second |
| `weakness` | `Weakness`, `Combat` | glow 2000 ms, dark 1500 ms, ×3; `resistPct` 50 (a hit that isn't a weakness hit does 50 %) |
| `combo` | `Combat`, `RaidRoom` | window 1000 ms, Shatter ×2, Steam Burst 25, Judgment +100 % |
| `effects` | `RaidRoom`, `ArenaHero`, `Combat` | guard takes 50 %, Arena Taunt (retired from every PvP deck, still honoured from an old phone) reflects 50 %, Backstab window 3000 ms, poison tick 1000 ms |
| `heal` | `RaidRoom.catchResult` | catch window 1500 ms, grace 1000 ms, perfect at accuracy ≥ 0.8; 100 / 70 / 30 % |
| `raid` | `RaidRoom` | hand 4, `resultsTimeoutMs` 10000 (the results screen between rooms), `betweenRoomPower` 6, Revive 100 %, revive window per difficulty (`reviveWindowMs`: easy 30000, normal 25000, hard 15000), `beltSlots` 4, `awayShieldMs` 60000, `interruptWireId` 900, `interruptsPerRun` 1 |
| `treasure` | `RaidRoom.startRoom` (HP), `RaidRoom.checkCleared` → `dropTreasure` (heal, loot) | monsters at 100 % HP (`hpPct`); at the clear: party heal 50 %, 10–12 loot drops |
| `arena` | `ArenaHero`, `ArenaClient` | match 180000 ms, countdown 3000 ms, hero glow 2000 / dark 2000 ms |
| `tournament` | `Balance.forTournament()`, which only `ArenaRoom` calls | overrides of the PvP numbers for host-run tournament matches (2026-11-26). **Empty in the file today** (owner's decision, 2026-11-26), so host-run matches play today's Arena numbers. See [Tournament numbers](#tournament-numbers-balancejson-tournament) |
| `twoVTwo` | `Balance.forTwoVTwo()`, which only `ArenaRoom` calls with 4 heroes | overrides for 2v2 tournament matches only, on top of `tournament` (phase 7): Warrior Arena HP 540, Mage 270, Heal `soloHealPct` 20, Divine Shield cost 4, and `arenaReviveHpPct` 25. See [2v2 matches](#2v2-matches-phase-7) |
| `scaling` | `Scaling`, `RaidRoom`, `Abilities` | HP × (0.1 + 0.65 × players); `brackets` per party size: monsters per room, ordinary attack interval, and `abilityEveryPct` (scales the difficulty's ability interval). See [Party size](#party-size) |
| `scoring` | `RaidRoom.addPoints`, `killPoints`, `checkCleared` | kill 100, elite kill 300, weakness hit 25, combo 150, clean room 200, loot 50, elite room ×150 %; boss 1000 − 10/s, floor 200; full clear 500 |
| `bots` | `BotBrain`, `BotPlayer` | drag time, Aim rate, in-flight timeout, thresholds, host bot names, per-skill numbers (see [Demo bots](#demo-bots-botbrain-and-botplayer)) |
| `classes` | everywhere | 4 classes: HP for Raid (warrior 360, mage 200, cleric 210, rogue 200) and Arena, power bar name, Arena weaknesses, 6-card Raid deck, `arenaDeck` (the complete PvP deck), `arena2v2Deck` (the 2v2 tournament deck, phase 7) |
| `cards` | everywhere | 31 cards (24 Raid + 7 `arenaOnly`: Second Wind, Shield Bash, Siphon, Mana Shield, Scorch, Judgment, Bandage), each with a `wireId` and effect fields |
| `loot` | `RaidRoom` | Health Potion (heal 100 %), Surge Potion (refill power) |
| `abilities` | `Abilities`, `RaidRoom` | 7 telegraphed abilities (`kind` `charge` or `slam`, `damage`, `signature`): Charge 62, Slam 7, and the boss signatures Bone Storm (slam 66), Glacial Crush (charge 65), Molten Charge (charge 65), Blood Tithe (slam 66, Count Vharos), Thunder Rush (charge 65, Gorrax). Wire ids 701–707 |
| `difficulties` | `RaidRoom`, `Abilities`, `BotPlayer` | one `DifficultyProfile` per difficulty: the run's rooms, monster HP and damage %, player damage %, ability timing, room clocks, enrage, lethal signatures. See [Difficulty profiles](#difficulty-profiles-and-runs) |
| `wings` | `Weakness`, `RaidRoom`, apps | 12 wings. The 4 dungeon wings (Fungal Cavern, Crypt, Frozen Library, Lava Forge) have 2 weakness elements each; `lava_throne` (Obsidian Throne Hall, Hard's boss room), the three castle wings (`castle_great_hall`, `castle_chapel_crypt`, `castle_throne_room`) and the four jungle wings (`jungle_trail` Overgrown Trail, `jungle_ruin_crossing` Ruin Crossing, `jungle_temple_courtyard` Temple Courtyard, `jungle_boss_crater` Thunderjaw's Crater) are backgrounds only (no weaknesses). A wing id is also its background art id |
| `monsters` | `RaidRoom`, `RunDraw` | 39 monsters in three **groups** (`group`: `dungeon`, `castle` or `jungle`). Dungeon (19): per wing 3 grunts (180 HP, 15 dmg, no abilities) and 1 elite (`abilities` charge + slam), plus three bosses (`tier` `boss`: The Lich Queen, The Glacial Scholar, The Iron Tyrant, each with `abilities` and a `signature`). Dungeon monsters keep `wing`, so they cycle that wing's weaknesses. Castle (9, wire ids 341–349): 7 grunts, the Vampire Knight (elite, charge) and Count Vharos (boss, charge + slam, signature Blood Tithe); castle monsters have no `wing` and their own `weaknesses` (none physical). Jungle (11, wire ids 351–361, the Greenmaw, Normal): 8 grunts (160–210 HP, 15–16 dmg, no abilities), the Crownhorn Trihorn (elite, 260 HP, 20 dmg, charge + slam) and the Bramblehide Clubtail (elite, 220 HP, 24 dmg, slam + charge), and Gorrax the Thunderjaw (boss, 240 HP, 34 dmg, charge + slam, signature Thunder Rush); like the castle, no `wing`, their own `weaknesses` (none physical, 6 different pairs). Optional `art` borrows another monster's sprite (`Balance.artOf` = `art ?: id`); now only the Lich Queen and the Glacial Scholar borrow, and neither is any run's boss (the Iron Tyrant, Count Vharos and Gorrax have their own art) |

**Wire ids** are the numbers used in stream messages (`Cast.card_id`, `State.hand`, `MonsterState.id`, loot `item_id`). Ranges in use: Warrior 101–108, Mage 201–209, monsters 301–335 (bosses 315, 325, 335) and 341–349 (castle; boss 349) and 351–361 (jungle; boss 361), abilities 701–707, Interrupt 900 (`raid.interruptWireId`, not a card), Cleric 401–407, Rogue 501–507, loot 601–602. Never reuse one: old phones would read it as the old card.

### Card effect fields (`CardDef`)

A card is data. Every effect field has a default of 0 / false, so a card only lists what it does.

| Field | Effect | Cards |
| --- | --- | --- |
| `damage`, `element` | Damage; `element` null = no element | most attacks; Exploit has no element |
| `target` | `monster` (default), `ally`, `self` (Kotlin `CardTarget.CASTER`), `allyOrSelf` | — |
| `targetsAll` | Hit every living monster | Fireball, Blizzard, Holy Nova, Fan of Knives, Venom Cloud |
| `freezeMs` | Freeze the target | Frost Lance 2000, Blizzard 1000 |
| `shatters` | Shatter any frozen target | Shatter Strike |
| `blockMs` / `dodgeMs` | Stop the next hit within this time | Shield Wall, Divine Shield / Shadowstep |
| `guardMs` | Take a teammate's next hit at `guardDamagePct` | Guard Ally |
| `tauntMs` | Raid: draw the next attack. Arena: reflect part of the next hit (no PvP deck holds Taunt any more; kept so an old phone's cast still resolves) | Taunt |
| `poisonPerTick`, `poisonMs` | Damage per tick for a duration | Poison Dagger, Venom Cloud |
| `markPct` | Next damaging hit on the target +this % | Radiant Mark |
| `partyHealPct` | Heal every standing hero on your side | Holy Nova |
| `healCatch` | A teammate catches it (heal block) | Heal (`allyOrSelf`) |
| `soloHealPct` | Heal on yourself, where nobody can catch it: heal yourself this % at once (Arena, and a Raid Heal cast on yourself) | Heal (30) |
| `selfHealPct` | Heal yourself | Second Wind 20, Bandage 15 |
| `siphon` | Heal yourself by the damage dealt (Arena) | Siphon |
| `powerGift` | Give a teammate power | Mana Gift (3) |
| `revive` | Get a knocked-down teammate up (2v2: a knocked-out partner at `twoVTwo.arenaReviveHpPct`) | Revive |
| `backstab` | ×2 if the monster's last attack hit someone else recently | Backstab |
| `alwaysWeakness` | Always a weakness hit | Exploit |
| `arenaOnly` | Only in the Arena deck | Second Wind, Shield Bash, Siphon, Mana Shield, Scorch, Judgment, Bandage |

`CardDef.isAttack` is `target == MONSTER`.

## The Raid: `RaidRoom`

`RaidRoom(balance, seed)` is one table. It runs **only on the host**. The host calls, in this order:

- `cast()` for every Cast, in arrival order;
- `tick()` about 20 times a second;
- `drainEvents()` after both;
- `view()` for each State it sends (10 Hz).

Time is host milliseconds. Phones never run `RaidRoom`.

### Players

- `addPlayer(id, classId, nowMs)` gives a seat: power bar at `power.start`, a `Hand` over the class deck, HP = `raidHp`. Same id and class again keeps the seat as is. An unknown class returns false.
- `removePlayer(id)` frees the seat and clears any guard that player held.
- A seat tracks `hp`, `downUntilMs`, `blockUntilMs`, `dodgeUntilMs`, `guardBy` / `guardUntilMs`, `tauntUntilMs`.

### Hand

`Hand(order, size)`: you hold the first `size` cards (4) of the deck, in deck order. There is no shuffle. `play()` moves the played card to the bottom; the next one slides in.

### Power

`PowerBar` stores thousandths of a point at an anchor time. `milliAt(now)` adds `elapsed ms × refillPerSecond` and caps at `max × 1000`. Nothing needs ticking. `spend()` returns null if there isn't enough. `gain()` adds points (Mana Gift, Surge Potion). Phones show a predicted bar from the last State (`TableClient.predictedPower`); the host's number wins at the next State.

### Difficulty profiles and runs

Design: `docs/superpowers/specs/2026-11-18-challenge-engine-design.md` (challenge engine, slice 1). A run is a fixed list of rooms, then a boss room; killing the boss wins the raid. Each difficulty's run is data in `balance.json` → `difficulties` (`DifficultyProfile`), which also names its monster `group`, its `boss` (a `tier: boss` monster of that group) and optionally a `bossWing` (the boss room's background; without it the boss room uses the last listed room's wing). Themed runs design: `docs/superpowers/specs/2026-11-19-themed-runs-design.md`. Easy is the Morrowgrave castle, Normal the Greenmaw jungle (2026-11-20), Hard the dungeon. `raid.roomCycle` and `raid.startWing` are gone.

| | Easy | Normal | Hard |
| --- | --- | --- | --- |
| Rooms before the boss (`rooms`: wing + kind) | Great Hall normal → Chapel Crypt elite | Overgrown Trail normal → Ruin Crossing treasure → Temple Courtyard elite | Fungal Cavern normal → Crypt treasure → Frozen Library elite → Lava Forge elite |
| Monster group | `castle` (Morrowgrave) | `jungle` (Greenmaw) | `dungeon` |
| Boss and boss room | Count Vharos in the Throne Room (`bossWing`), signature Blood Tithe | Gorrax the Thunderjaw in Thunderjaw's Crater (`jungle_boss_crater`, `bossWing`), Thunder Rush (not lethal) | The Iron Tyrant in the Obsidian Throne Hall (`lava_throne`, `bossWing`), Molten Charge |
| `roomCount` (rooms + boss) | 3 | 4 | 5 |
| Monster HP / damage (`hpPct` / `damagePct`) | 67 % / 142 % | 128 % / 150 % | 176 % / 160 % |
| Player damage (`playerDamagePct`, Raid only; the Arena reads the cards as they are) | 100 % | 100 % | 100 % |
| Ability interval (`abilityEveryMs`, × the party size's `abilityEveryPct`, counted from when the last one ended) / first ability (`firstAbilityMs`) / wind-up (`windupMs`) | 7 s / 6 s / 3 s | 2.7 s / 5.5 s / 2.75 s | 4.5 s / 3.5 s / 3 s |
| Minimum quiet between telegraphs (`minQuietMs`) | 5 s | 3.5 s | 4 s |
| Room clock / boss room clock | 60 s / 90 s | 100 s / 140 s | 130 s / 180 s |
| Enrage: damage / attack interval | ×200 % / ×50 % | ×200 % / ×50 % | ×200 % / ×50 % |
| Lethal signatures (`lethalSignature`) | no | no | yes |
| Revive window (`raid.reviveWindowMs`) | 30 s | 25 s | 15 s |

`difficulties` is optional in the JSON (minimal test balances skip it), but `RaidRoom`'s `init` requires a profile for every difficulty. The difficulty is the lobby vote (below), fixed once the raid starts; `roomCount` follows it in the lobby. The simulator's typical lengths with Good bots (Expert on Hard), parties of 2–4: Easy ≈ 2.3 min, Normal ≈ 4.6 min, Hard ≈ 7.4 min ([balance-sim.md](../balance-sim.md)).

### Rooms

`startRoom(nowMs, roomKind = null)`:

- Room `roomIndex` of the profile's `rooms` gives the wing and the kind (`roomKind` overrides the kind; tests use it). After the last listed room comes a `RoomKind.BOSS` room in the profile's `bossWing` (else the last room's wing); past it the room stays the boss room.
- `wing` (read-only) is the current room's wing; in the lobby, the difficulty's first room's wing. `TableHost` sends it in every `PhaseChange`, so each room has its wing's background, monsters and weaknesses.
- Bracket: `scaling.bracket(players)` for the alive, connected heroes right now (rescaled every room).
- Monster count: random in `monstersMin..monstersMax` of the bracket (1 player: 1; 2–4: 2).
- **The draw (`rules/RunDraw.kt`):** monsters come from the difficulty's group, not the room's wing. At the first `startRoom` of a run (while `!started`; `reset()` clears it) `RunDraw.start` Fisher–Yates-shuffles a grunt deck and an elite deck from the room's own `SeededRng`. The decks hold the group's grunts and elites minus the run's boss and minus every monster whose art equals the boss's art (so the boss never appears twice on screen; today every run's boss has its own art, so nothing is excluded but the boss: Hard can draw every dungeon elite, because the Lich Queen and the Glacial Scholar, who borrow the Bone Knight's and the Frost Archivist's sprites, are no run's boss). Each room takes the next cards, so **no monster repeats within a run**:
  - Boss room: the boss, then grunts up to the count. Elite room: the next elite, then grunts. Normal and treasure rooms: grunts only.
  - Decks, not a fixed per-room list, because the count follows the party size, which can change between rooms.
  - **Same seed, same run**: the deck order is fixed by (seed, difficulty) before gameplay uses the RNG, and `SimHost` uses the same `RaidRoom`, so host and simulator draw identically. A reset continues the same RNG, so the next run differs. A dry deck (impossible with shipped data) is reshuffled rather than leaving a room short.
  - `Balance.validate` enforces: every monster resolves to at least one weakness; `boss` / `bossWing` resolve; each group has one elite per elite room and enough grunts for the largest bracket (`monstersMax` per normal or treasure room, `monstersMax − 1` per elite and boss room), not counting monsters that share the boss's art.
- Weakness lookups (`Raid.kt` spawn offset and view, `Combat.resolveHit`) go through `Balance.weaknessesOf(def)`: the monster's own `weaknesses`, else its home wing's.
- Each monster's HP: `Scaling.monsterHp(base, players)` × the profile's `hpPct` (× `treasure.hpPct`, now 100 %, in a treasure room), rounded half up.
- Each monster gets a random weakness cycle offset and a first attack time from the bracket. A monster with abilities (elites and bosses; grunts have none) gets its first ability at `start + firstAbilityMs`.
- Treasure rooms are an ordinary fight (no loot, no heal at the start). At the **clear** every hero who isn't dead heals `treasure.partyHealPct` (50 %), and 10–12 random loot items drop (`LootDropped` events), to be taken on the results screen (`claimLoot` works between rooms; first tap wins, belt full or knocked down refuses). Untaken potions are gone when the next room starts. Bots with `grabsLoot` take them before tapping CONTINUE.
- The room clock starts (see [Room clock](#room-clock-and-enrage)).

`tick()` starts the next room only when the results phase allows it (see [Results phase](#results-phase-and-hero-stats)), and returns true when it did. There is no fixed pause between rooms any more (`raid.nextRoomDelayMs` is gone). After the boss room there is no next room: the raid is won.

### Party size

`Scaling.monsterHp` = base × (`hpBase` + `hpPerPlayer` × players) = base × (0.1 + 0.65 × players), rounded half up. Heroes now have almost the same HP each to chew through at every party size. Brackets (`scaling.brackets`):

| Heroes | HP × | Monsters per room | Ordinary attack every | Ability interval × (`abilityEveryPct`) |
| --- | --- | --- | --- | --- |
| 1 | 0.75 | 1 | 20–26 s | 200 % |
| 2 | 1.4 | 2 | 25–32 s | 130 % |
| 3 | 2.05 | 2 | 7–11 s | 120 % |
| 4 | 2.7 | 2 | 3.5–6 s | 75 % |

So, for example, a Hard party of 2 gets 5 s × 130 % = 6.5 s of quiet after each telegraph ends, then a 3 s wind-up; a Normal party of 4 would get 2.7 s × 75 % ≈ 2 s, but the room's `minQuietMs` (3.5 s) holds it off (at most one telegraph at a time, below). The simulator reports the quiet gaps per difficulty and party size ([balance-sim.md](../balance-sim.md), "Quiet between telegraphs"). `bossTelegraphEveryMs` is gone (replaced by `abilityEveryPct`).

### Weakness

`Weakness.at(now, cycleStart, weaknesses, timing)`: each element of the wing glows for `glowMs`, goes dark for `darkMs`, then the next element. A hit with the glowing element (or any Exploit) is a weakness hit: ×`weakness.multiplier` (3). Frozen monsters keep cycling.

### Damage and combos: `Combat.resolveHit`

Damage = card damage × `playerDamagePct` × (weakness ×3, or else `resistPct` 50 %) × shatter (2) × backstab (2) × (1 + mark %), plus Toxic Flare's remaining poison. Multipliers stack and are rounded once at the end (Shatter Strike off-weakness: 15 × 50 % × 2 = 15). **A damaging hit always does at least 1.** Exploit always counts as a weakness hit, so it's never resisted. Toxic Flare's poison and Steam Burst's splash aren't resisted (they aren't the hit).

"By another player" below means: the setup was made by a **different** player, no more than `combo.windowMs` (1000 ms) before this hit, in host arrival order.

| Combo (`Combo`) | Trigger | Effect |
| --- | --- | --- |
| `SHATTER` | Physical hit on a frozen monster, frozen by another player | ×2, ends the freeze |
| `STEAM_BURST` | Fire hit after another player's Ice hit | `RaidRoom` deals `steamBurstDamage` (25) to every living monster (`RaidEvent.Splash`) |
| `TOXIC_FLARE` | Fire hit on a monster poisoned by another player | Every poison tick left lands now; poison ends |
| `JUDGMENT` | Any hit on a monster marked by another player | The mark's bonus becomes `judgmentPct` (+100 %) instead of +50 % |

Other rules in `resolveHit`:

- **Shatter Strike** (`shatters`) ends any freeze and doubles damage, even your own freeze or a late hit. It only counts as a combo under the Shatter rule.
- **Freeze**: a new freeze extends the current one (never shortens it) and resets who set it up.
- **Poison**: a new poison replaces the old one. Ticks every `poisonTickMs` until `poisonMs` is over (`Combat.tickPoison`, run from `RaidRoom.tick`).
- **Mark**: lasts until the next damaging hit on that monster, which uses it up. Radiant Mark's own hit then sets a new mark.
- **Backstab**: ×2 if the monster's last attack (`lastAttack`) was at someone else within `backstabWindowMs` (3 s).
- Several combos can complete in one cast. Each scores `scoring.combo` and bumps the combo counter.

### Casting: `RaidRoom.cast`

`cast(playerId, cardWireId, nowMs, monsterIndex = -1, targetPlayerId = null)` returns a `CastOutcome`. Checks in order:

| Status | When |
| --- | --- |
| `INVALID` | Unknown player or card, or the card isn't in the hand |
| `KNOCKED_DOWN` | The caster is down |
| `NO_TARGET` | Attack: the room is cleared or no living monster. Support: no valid hero (`ally` cards, Guard Ally, Mana Gift and Revive, never target yourself; Revive needs a downed hero; every other support card needs a standing one) |
| `NO_POWER` | Not enough power (nothing is paid) |
| `OK` | Paid, card to the bottom of the hand, effects applied |

- Attacks: `monsterIndex` picks the monster; -1 or a dead one means the first living monster. `targetsAll` hits every living monster.
- Support: `ALLY` needs `targetPlayerId`; `ALLY_OR_SELF` falls back to the caster; `CASTER` is always the caster.
- Heal (`healCatch`, `allyOrSelf`) on a teammate doesn't heal yet. It makes a pending heal and a `CatchPrompt` event, and returns `catchId`. On yourself (no `targetPlayerId`, or your own id; user decision 2026-11-21) it lands at once for the card's `soloHealPct` (30 %) of your max HP, no catch (you can't catch your own throw; `catchId` 0, `Healed` with no quality), the same as the 1v1 solo heal, so it is never stronger than a caught heal. It counts as healing, never as a save. `validate()` requires a `soloHealPct` on an `allyOrSelf` caught heal. Tests: `HealSelfTest`.
- `cardWireId == raid.interruptWireId` (900) is the Interrupt button, not a card: see [Interrupt](#interrupt). A belt potion's loot wire id (600s) uses that potion.
- Once the raid is over (lost, ended or won) every cast is `INVALID`.

### Monster attacks, defenses, knockdown

In `tick()`, each living monster attacks when `nextAttackAtMs` comes. The next delay is random in the bracket's `attackEveryMinMs..attackEveryMaxMs` (see [Party size](#party-size)), × `enrageAttackPct` while enraged.

- A frozen monster waits until the freeze ends.
- Damage: the monster's `damage` × the profile's `damagePct` (× `enrageDamagePct` while enraged). A grunt hits 21 / 22 / 23 on Easy / Normal / Hard.
- Target: the first standing hero with an active Taunt (the taunt is used up), else a random standing hero. **While a charge winds up on a hero** (an active taunter, else the named hero), ordinary attacks pick from the other standing heroes, so the block, dodge, guard or taunt raised for the charge is still there when it lands. Only when nobody else is standing is that hero hit (and the counter is used up as the card says).
- Dodge on the target: no damage, dodge used up. Else block: no damage, block used up.
- Else, if a standing guard covers the target, the guard takes `max(1, damage × 50 %)` and the guard ends. Otherwise the target takes the damage.
- 0 HP: **unconscious** (D&D style; design `docs/superpowers/specs/2026-11-18-hero-death-design.md`). Blocks, dodges, taunts and guards are cleared, pending heals to that hero are dropped, and the revive window for `difficulty` starts (`raid.reviveWindowMs`). Saves: Revive (`reviveHpPct`, 100 %, only on the unconscious), **any heal** (a Heal card lands at once at `heal.catchPct`, no catch; Holy Nova and the Treasure party heal include the unconscious), or a Health Potion from a teammate's belt. Nobody in time: `tick()` makes them **dead** for the raid (`HeroDied`; belt lost). Unconscious and dead heroes can't cast, grab loot or use their belt, and monsters never target them.
- **Away** (`setAway`, the host lost the phone): protected like a divine shield. Not targeted, an unconscious hero's clock pauses, and the room **rescales** now for the heroes counted (alive and connected), keeping each monster's HP share. `shieldMs` counts the 60 s bubble; after it the phones show AWAY; it lasts until the phone is back. Room size (`startRoom`, brackets) also counts only alive, connected heroes.
- **Belt** (`beltSlots` 4): `claimLoot` puts the potion in the tapper's belt (false when full, taken, or the tapper is down). A belt potion is used through `cast` with its loot wire id (600s) and `targetPlayerId` (null = yourself), no power: Health Potion heals 100 % and saves the unconscious; Surge Potion refills power, only on a hero who is up (`ItemUsed`).
- **Lost**: when at least one hero is connected and none of the connected heroes is up (`RaidLost`, `view().lost`); the room stops. **Won**: the boss room is cleared (see [Scoring](#scoring)). `reset()` brings everyone seated back alive (fresh hand, power, empty belt) and opens the table. Once started, `addPlayer` refuses new ids and returns a seated player their original hero whatever class they ask for. `difficulty` is the players' majority (`vote(id, d)`, `Difficulty.tally`: ties go to the easier, nobody voted = Normal) and is fixed at the start; votes carry over to the next lobby. A seat leaving the lobby recounts the votes too. The host can set it directly before the start (`difficulty` setter), until a vote or a recount replaces it. The host's System Configuration (and the `RR_DIFFICULTY` switch) calls `setHostDifficulty(d)` (`lockDifficulty(d)` is the same with a pick): with a pick, votes are still recorded but the difficulty stays `d` (votes, leavers, `reset`); with null (PLAYERS VOTE) it goes back to the tally. In the lobby it applies at once; once started it is held in `pendingHostDifficulty` and applied by `reset()` (Back to lobby), so it never changes a run in progress (`RunTest.aHostPickDuringARunAppliesFromTheNextRun`, `playersVoteHandsTheDifficultyBack`). `lockedDifficulty` is null while the players vote.
- Knocked-down heroes can't cast or grab loot. A heal that resolves on them heals 0.
- The attack is recorded as `lastAttack` (for Backstab) even if dodged or blocked.

### Abilities and telegraphs

Big monster moves are telegraphed: they wind up for `windupMs` (shown on the host and the phones), then land. Code: `RaidRoom.runAbilities`, `startTelegraph`, `land` (`Raid.kt`); `Abilities` (`Abilities.kt`).

| Kind | Wind-up names | When it lands | Counters (`AbilityText.counters`) |
| --- | --- | --- | --- |
| **Charge** (`charge`, Glacial Crush, Molten Charge, Thunder Rush) | one standing hero, picked at random | An active taunter takes it instead (the taunt is used up). If the named hero is no longer in the fight (down, away, gone) it **fizzles** (no hits). Otherwise the target's block or dodge absorbs it (used up); Guard Ally makes the guard take `guardDamagePct` (50 %) | SHIELD · DODGE · GUARD · TAUNT · FREEZE · INTERRUPT |
| **Slam** (`slam`, Bone Storm) | ALL | Every hero in the fight is hit, each stopped only by their own block or dodge (no guard) | SHIELD · DODGE · FREEZE · INTERRUPT |

- **Pools and signatures.** Elites and bosses list `abilities` (`charge`, `slam`); each time one comes due it rolls one with the seeded RNG. A boss opens with its `signature`, then alternates signature / pool roll. Grunts have none, so normal and treasure rooms have no telegraphs (Easy's room 1 teaches the basics).
- **Timer.** A monster's first ability is due `firstAbilityMs` after the room starts. Its next one is due `abilityEveryMs × bracket.abilityEveryPct / 100` after the previous one **ended**: landed (a freeze's delay included), fizzled, was interrupted, or was cancelled by its monster's death. Enrage doesn't shorten it. If nobody is in the fight when one comes due, it's skipped until the next interval.
- **Quiet gap.** After any telegraph ends, no telegraph starts in the room for at least the difficulty's `minQuietMs` (Easy 5 s, Normal 3.5 s, Hard 4 s), whatever the monsters' timers say, so big moves come on a readable beat instead of back to back (`AbilityTest.everyTelegraphIsFollowedBySeveralSecondsOfQuiet`, every difficulty × party size on the shipped balance).
- **One telegraph per room.** The room has a single active telegraph. A monster that comes due meanwhile waits until the active one has ended and the quiet gap is over.
- **Freeze pauses the wind-up.** While the monster is frozen the landing time moves later by the frozen time; a due monster that is frozen waits until the freeze ends.
- **Damage** (`Abilities.damage`): ability `damage` × `damagePct` (× `enrageDamagePct` once enraged). On a difficulty with `lethalSignature` (Hard) a **signature** does at least the target's max HP, so only a counter saves them (then the normal knockdown and revive window apply; nobody dies outright). Pool abilities and every ability on Easy and Normal are never lethal to a full-HP hero, even enraged (`AbilityTest.onlyAHardSignatureKnocksOutAFullHpHero`; the largest such hits are Normal enraged Bone Storm, 66 × 150 % × 200 % = 198, and Hard enraged Charge, 62 × 160 % × 200 % = 198, against the 200-HP minimum). Ordinary (unwarned) attacks are held lower still: `Combat.attackDamage(def, profile, enraged)` (monster `damage` × `damagePct`, × `enrageDamagePct` once enraged) stays at or under 80 % of the smallest hero's HP for every monster on every difficulty (`AbilityTest.noOrdinaryAttackComesCloseToKnockingOutAFullHpHero`; the largest is the Glacial Scholar, 50 × 160 % × 200 % = 160 on Hard and 150 on Normal, its own difficulty). A guard takes 50 % of the lethal amount; a taunter's lethal amount uses the taunter's own max HP. `RaidRoom.abilityDamage(wireId, maxHp)` exposes this for the host's `Targeted.damage`.
- **A telegraph ends** with its monster's death, the room clear, a loss, End raid, a win and `reset`; `view` never shows a stale one.
- Events: `AbilityTelegraph(telegraph)` at the start, `AbilityLanded(monsterIndex, abilityWireId, hits)` (each hit a `MonsterAttack`, empty when a charge fizzled), `AbilityInterrupted(monsterIndex, abilityWireId, byId)`. `MonsterView.telegraph` carries the freeze-adjusted `landsAtMs`.

### Interrupt

One per hero per run (`raid.interruptsPerRun` 1). It's a button on the phone, sent as a Cast with `card_id` = `raid.interruptWireId` (900); `RaidRoom.cast` routes it to `interrupt()`. It cancels the room's telegraph, whichever monster `monsterIndex` names (the outcome's `monsterIndex` is the interrupted monster).

| Status | When | Interrupt used up? |
| --- | --- | --- |
| `INVALID` | Already used this run (checked first, so a downed hero who used it also gets INVALID) | — |
| `KNOCKED_DOWN` | The hero is down | no |
| `NO_TARGET` | No live telegraph (it landed, or none was up) | no |
| `OK` | Telegraph cancelled, `AbilityInterrupted` event | yes |

`PlayerView.interruptReady` (→ `State.interrupt_ready`) is true while it's unused. `reset()` gives everyone a fresh one.

### Ditto Office (hidden run, Adam Fish)

A hidden one-room run (design `docs/superpowers/specs/2026-11-20-ditto-office-adam-design.md`; tests `DittoOfficeTest`, `bot/AdamBotTest`). Data: `balance.json` → `specialRuns.ditto_office` (a `DifficultyProfile` with no `rooms`, `bossWing` `office_cubes`, `bossAlone`, its own `reviveWindowMs`, and `hpPct` 180 and `partyHpPct` {1: 96, 2: 132, 3: 129, 4: 185}: Adam's HP × that % for the head count, on top of `hpPct`, also on a rescale; `partyAttackPct` {4: 300} and `partyAbilityPct` {4: 200}: his ordinary-attack interval and his ability interval × that % for the head count, on top of the shared bracket, via `DifficultyProfile.bracket(scaling, players)`; a size not named, and every normal difficulty, paces exactly like `scaling.bracket`; tests `OfficePaceTest`), monster `adam_fish` (wire 362, group `office`, which no difficulty uses, so `RunDraw` never draws him; `validate()` rejects a hidden group shared with a difficulty).

- **Host API** (`RaidRoom`): `requestDittoOffice()` (lobby only; false and no change once started), `clearDittoOffice()` ("back to normal", lobby only), `dittoOffice` (set for the next run, then for that run until `reset()` clears it), `runLabel` (`"ditto_office"`, else the difficulty id; `RunRecords.fromRoom` writes it as the record's `difficulty`, so boards get their own Ditto Office board). While set, `roomCount` is 1, `wing` is `office_cubes`, and every number comes from the office profile whatever the table's difficulty (votes are kept for the next run).
- **Secret entry** (host only, Task 3): in the host's presence viewer type `adam_fish` and tap the search icon (or Return); surrounding spaces and case are ignored, nothing else matches (`SecretEntry` in RRFormat, `SecretEntryTests`). In the lobby the viewer closes and `TableHost.secretSearch` calls `requestDittoOffice()`; during a run or on its results screen it does nothing; phones' viewers have no handler, so there it is an ordinary search. The host lobby then shows a DITTO OFFICE banner ("It takes a team to beat the CEO.", BACK TO NORMAL → `TableHost.backToNormal()` → `clearDittoOffice()`) and the scene shows the Office Cubes with the same two lines; phones see a DITTO OFFICE card in their lobby from `PhaseChange.special_run` (no new message). After the run (victory, defeat or End raid), BACK TO LOBBY resets to normal runs, except that `RR_DITTO_OFFICE=1` asks for it again in every lobby.
- **Moves** (`cycleAbilities`: in order, no roll): Karate Chop (708, charge, 2.6 s tell), Always Rock (709, charge, `counts` 3 over 3.6 s, heavier; always rock; phones read the beats from `AbilityCounts.beatStartsMs(def, windupMs)` / `beatAt(def, windupMs, msLeft)` with State's `ability_windup_ms` and `ability_ms`, phase two included), Vulcan Salute (710, slam, 3 s). Per-ability `windupMs` overrides the profile's; every wind-up is at least `raid.minWindupMs` (2.5 s; validated).
- **Executive Recovery** (711, kind `heal`, the monster's `recovery`): once per fight, the first tick Adam is alive and under `belowPct` 25 % (strictly), with no telegraph up and at least its `quietBeforeMs` (2 s) since the room's last telegraph ended (not the longer room quiet gap or his timer), it winds up 4.5 s. It starts while he is frozen too: a freeze pauses the wind-up, so it delays the heal but never prevents it. Then it then sets his HP to `healToPct` 75 % of max, rounded down (`Abilities.recoveredHp`; never lowers HP). It is spent when it starts. Interrupt cancels it for good; a freeze pauses it; killing him during the wind-up drops it (a cast at the landing millisecond that arrived first, or a poison tick in the landing tick, wins: no heal). Events: `AbilityLanded` (no hits), `MonsterRecovered(monsterIndex, abilityWireId, amount, hp)`, then `PhaseTwo(monsterIndex)` (also after an interrupted recovery). `abilityDamage` is 0 for it.
- **Phase two** (`MonsterView.phaseTwo`): the next-ability interval and the room's quiet gap × `phaseTwoGapPct` (65 %), each wind-up × `phaseTwoWindupPct` (85 %), never under `raid.minWindupMs`.
- **Tuning note**: the bands are two-sided on 200-run samples (about ±3.5 points), so retune by sweeping Adam's `hp` or `partyHpPct` (`./gradlew :shared:simulate --args="out.md --balance copy.json"`), never by widening a gate. Gates: Expert ×3 40–60 %; Expert ×3 with the recovery noticed only half the time (`SimHost.recoveryNoticedPct` 50, a human-like table) ≥ 20 %; Expert solo 10–20 % (he's the CEO: it takes several people); Expert ×4 60–90 % (the one band widened by a ruling, 2026-11-21, from ≤ 70 then ≤ 80: no HP or pace kept Casual ×4 ≥ Casual ×3 with fewer expert wins, and four experts winning ~85 % was accepted; the other bands follow the rule above); Expert win % rising 1 < 2 < 3 < 4; and at every skill (Casual, Good, Expert) the win % never falls by more than 3 points as the party grows 1 → 4 (a fourth player never makes the table worse off). The party-of-4 pace exists because the shared 4-player bracket (attacks every 3.5–6 s, abilities at 75 %) let Expert tables win 90 %+ while Casual tables lost; HP alone could not satisfy both.
- **Bots**: a recovery is answered with Interrupt, else a freeze, never a shield; against a boss whose recovery hasn't come up yet a bot spends its Interrupt only to save itself from a knockout. `BotPlayer` reads the office profile from Adam's wire id (`Balance.specialRunForBoss`), since PhaseChange carries only the table's difficulty. Simulator only: `BotBrain.ignoreRecovery` (set for the whole table per recovery by `SimHost`) lets a recovery through unnoticed.

### Room clock and enrage

Each room has a clock: `roomClockMs`, or `bossClockMs` in the boss room. When it runs out the monsters **enrage** until the room is cleared: `enraged = true`, one `Enraged(roomIndex)` event, ordinary and ability damage × `enrageDamagePct` (200 %), and every pending attack wait is cut to `enrageAttackPct` (50 %) of what was left, with later delays rolled × 50 %. The clock stops at the clear (`roomMsLeft` stays where it was) and `startRoom` resets it. **The clock keeps running while every hero is away** (the spec doesn't pause it; away heroes aren't hit, but the room can enrage). `RoomView.roomMsLeft` / `enraged` → `State.room_ms_left` / `enraged`.

### Heal catch

1. The Cleric casts Heal on a teammate (on yourself it lands at once, `soloHealPct`; see [Casting](#casting-raidroomcast)): `CatchPrompt(catchId, fromId, toId, windowMs)`.
2. The recipient's phone shows "HEAL FROM <NAME>" and the catch bar in its Message card (the healer's hero name, else class; never "P<n>"), and sends `CatchResult` with `success` and `accuracy` 0…1. A tap or swipe up anywhere on the Message card answers; the cards, belt and You card stay usable meanwhile. On the results screen a catch still pending shows as a strip at the bottom.
3. `catchResult()` grades it: not success → MISSED; accuracy ≥ `perfectAccuracy` (0.8) → PERFECT; else CAUGHT. Heals 100 / 70 / 30 % of max HP.
4. No answer by `windowMs + graceMs` (2.5 s) → `tick()` counts a miss (30 %). Clearing the boss room also resolves pending heals as misses; after any other clear they stay pending through the results (the window is paused) and can still be caught.

The phone computes accuracy as `1 − |progress − 0.6| / 0.5`, floored at 0, and a tap at progress ≥ 1 (or none) is a miss (`HealCatchGrade.answer(progress)`: Swift in RRFormat, Kotlin in `android/net/FightMessage.kt`, same test vectors), so the gold zone at 50–70 % of the bar is "perfect".

The `Healed` that follows reports the HP actually restored, so a heal on a hero already at full HP (a caught heal, or Holy Nova's party heal) arrives as 0. The phones show no line for it (`HealLine.text` returns nothing for 0; never "Healed +0").

### Loot

Loot exists only between rooms: a Treasure room's clear drops it, the phones show it as the TREASURE row on the results screen, and the next room's start removes what's left. During a fight no loot buttons ever appear. `claimLoot(playerId, lootId, nowMs)`: the first claim the host receives wins and the potion goes into the tapper's belt (false when the belt is full, the item is taken, or the tapper is down). +`scoring.loot` (50), which counts on the Treasure room's own results: `claimLoot` adds it to the open results' room points and score (and moves the next room's count past it) and emits `ResultsUpdated`, so every board shows the new score at once. Belt potions are used as described under [Monster attacks](#monster-attacks-defenses-knockdown).

### Results phase and hero stats

**Stats.** Each seat keeps `RaidStats(damage, healing, saves)` for the current room and for the whole run (`roomStats`, `runStats`, filled by `credit()`):

- **Damage** is HP actually taken off monsters, never the overkill (`hpBefore − hpAfter` per hit). It goes to the caster of a card, the caster for each Steam Burst splash, the hero who applied a poison for each tick (`Poison.by`) and the Fire caster for Toxic Flare's lump. `CastOutcome.damage` / `CastResult.damage` are unchanged and still include overkill.
- **Healing** is HP actually restored (capped at max HP; overheal does not count; a heal on yourself counts). It goes to the healer for heal catches, Holy Nova's party heal, Revive (the HP it brings back) and Health Potions. The treasure room's party heal has no healer and counts for nobody.
- **Saves** are bringing an unconscious teammate back up (Revive, a heal including Holy Nova, a Health Potion). Never yourself; the treasure heal is nobody's save.
- Credit to a player who is no longer seated is dropped.

**The results phase.** When a room is cleared (`checkCleared`), `openResults` freezes that room's points, score (except a Treasure potion's +50 taken on the results, above), combos, time and every hero's room and run stats, emits `RaidEvent.ResultsUpdated`, and the next room's count starts at the clear: casts are refused while the screen is up (loot claims are the one action allowed, after a Treasure room), so only a heal catch answered over the results can count toward healing (as healing, toward the next room, so the run total equals the sum of the rooms). `results(nowMs)` returns a `ResultsView` (null while a room is fought, in the lobby, after a loss or End raid).

**For the run record.** `RaidRoom.runStats()` gives every seat's run totals and, unlike `results()`, is still there after a loss or End raid. `RaidRoom.roomsCleared` counts the rooms cleared so far. `RunRecords.fromRoom` turns a finished (or ended) room into the `runs` document: outcome `won` or `lost` from the room, otherwise `ended`; the score, rooms cleared and difficulty come from the room. Bot rows (host bots and phones in bot mode) get no code hash. Rankings (TOP TEAMS, TOP DAMAGE, TOP HEALING, ARENA · MOST WINS) are in `Leaderboard`: [10-records-leaderboard-claims.md](10-records-leaderboard-claims.md).

- **The next room starts** (in `tick`) when **any** of these holds: the host continued (`hostContinue`), `resultsTimeoutMs` (10 s) has passed since the clear, or every seated, non-away player has continued (`continueRoom(id, roomIndex, nowMs)`) and there is at least one. Dead and unconscious heroes are waited for (they have phones; their screens show CONTINUE); away (disconnected) players are not. With everyone away the table waits for the timeout.

- **No loss during the results.** `tick` skips the party-loss check while the results are open, so a teammate going away (the last standing hero, with the rest unconscious) can't turn the cleared room into DEFEAT. The check resumes on the next room's first tick: if nobody connected can fight then, the raid is lost as before; a hero who came back plays on.
- **Readiness changes** (an accepted Continue, a player going away, a player coming back) each emit `ResultsUpdated`. A player who goes away and comes back keeps their Continue. `continueRoom` is ignored (returns false) for another room's index (a late tap), a repeat, an unseated player, no open results, or after a loss / End raid.
- **Actions are refused during the results:** casts (cards, belt potions and Interrupt) are rejected without spending anything. Claiming a Treasure room's potions is the exception (`claimLoot`, first tap wins). The screen covers the hand anyway, and it removes every timer edge case of acting between rooms.
- **Power is frozen** at the clear (`heldClock`: casts, `view()` and the State read it at the clear's time). When the next room starts, each hero gets `raid.betweenRoomPower` (**6**) points on top of the frozen value, capped at the max (`leaveResults`). Reading fast or slow changes nothing. (5 left Hard Expert x 3 under its gate once actions were refused between rooms; 8 broke other Hard gates.)
- **Timers stand still:** revive windows pause for every connected unconscious hero (`pausedLeftMs`, the same mechanism as going away) and restart in `leaveResults`; Block, Dodge, Guard and Taunt still up at the clear are pushed back by the length of the results; pending heal catches get the time they had left. The room clock, enrage, attacks, telegraphs and poison are already stopped (the room is empty). Only the away bubble's display countdown (`shieldMs`) still runs.
- **The boss room:** event order is `RoomCleared`, `ResultsUpdated`, `RaidWon`. The results have `lastRoom = true`, `msLeft = 0`, `roomPoints` including the boss bonus and the full clear, and `run` = the whole run's totals. `continueRoom` and `hostContinue` return false and `tick` stays a no-op, so nothing deadlocks; `results()` stays available after VICTORY.
- **Bots** tap CONTINUE once per room after a reading time (`bots.skills.<skill>.readMinMs` / `readMaxMs`: masher 1.5–2 s, casual 2.5–4 s, good 2–3.5 s, expert 1.5–3 s), even when down. The simulator (`SimHost`) answers `ResultsUpdated` / `ContinueRoom` like the host, so the gates include the reading time.

### Scoring

`addPoints()` multiplies every point scored in an elite room by `eliteRoomPct` (150 %).

| Event | Points |
| --- | --- |
| Grunt kill / elite kill (any cause, poison and splash included) | 100 / 300 |
| Boss kill | 1,000 − 10 × whole seconds since **the boss room** started, floor 200 (`bossKill`, `bossKillPerSecond`, `bossKillFloor`); not multiplied |
| Weakness hit (per monster hit) | 25 |
| Each combo | 150 |
| Room cleared with no knockdowns in it | 200 |
| Loot grabbed | 50 |
| Full clear: the raid was **won with no hero dead** (knockdowns are fine) | 500 |

**Victory** (`checkCleared`): when the boss room clears, `RoomCleared` fires first (clean-room bonus as usual), then the full clear is added if nobody died, `won = true`, pending heals are dropped and `RaidWon(score)` fires with the final score. Once won the room stops like a loss: `tick` returns false, no attacks or deaths, `cast` is INVALID, `claimLoot` false, until `reset`.

### Events

`drainEvents()` returns everything since the last call, in order (`RaidEvent`):

`MonsterAttack`, `PoisonTick`, `Splash`, `CatchPrompt`, `Healed`, `HeroDown`, `HeroUp`, `HeroDied`, `ItemUsed`, `LootDropped`, `LootClaimed`, `RoomCleared`, `RaidLost`, `Enraged`, `RaidWon`, `AbilityTelegraph`, `AbilityLanded`, `AbilityInterrupted`, `ResultsUpdated`.

The host turns them into messages (`Hurt`, with `ability` set for an `AbilityLanded` hit; `Targeted` for `AbilityTelegraph`; `CatchPrompt`, `Healed`, …) and animations (`TableHost.handleRuleEvents`).

### View

`view(nowMs)` returns a `RoomView`: room index, kind, wing, monsters (`MonsterView`: HP, `hpPercent` rounded up so 1 HP never shows 0 %, current weakness element and glow, frozen / poisoned / marked, `boss`, `telegraph`), players (`PlayerView`: power in thousandths, hand wire ids, HP, `downMs`, blocking / dodging / guardedBy / taunting, life, belt, vote, `interruptReady`), loot, score, combos, knockdowns, `lost`, `difficulty`, `roomMsLeft`, `enraged`, `won`, `roomCount`.

**End raid:** `RaidRoom.end()` (the host's End raid) stops the room like a loss: `cast` returns INVALID, `tick` does nothing, loot can't be claimed, pending heals are dropped; `reset` reopens it (`EndRaidTest`).

## The Arena: `ArenaHero` and `ArenaRules`

There is no host. **Each phone runs one `ArenaHero` for its own hero** and is the authority for it. Time is that phone's own clock.

| Step | Who | Call |
| --- | --- | --- |
| Pay for a card, cycle the hand | attacker | `prepareCast(cardWireId, now)` → `OK`, `NO_POWER` or `INVALID` |
| Is it sent? | attacker | `sendsToOpponent(cardWireId)`: attacks yes (as `ArenaCast`); everything else lands on the caster in `prepareCast` |
| Apply the hit | target | `receiveHit(cardWireId, multiplier, now)` → `ArenaHitOutcome`, sent back as `ArenaHit` |
| Record the result | attacker | `recordHit(cardWireId, damage, weakness, reflected, now)` |
| Show | both | `view(now)` → `ArenaHeroView` |

Rules:

- **HP**: the class's `arenaHp` (Warrior 420, Mage 300, Cleric 300, Rogue 250; tuned with `./gradlew :shared:simulateArena`, see `docs/arena-sim.md`). Host-run tournament matches read balance.json `tournament` overrides on top ([Tournament numbers](#tournament-numbers-balancejson-tournament)), empty today, so they play the same numbers; the phones' Arena never reads the section. Gated in `ArenaSimTest` with reaction-delay bots ([Host-run vs phone-to-phone balance](#host-run-vs-phone-to-phone-balance-arenasim)).
- **Deck**: `ArenaHero.deck()` = the class's `arenaDeck` from the balance, complete; every class has exactly 4 attacks (`validate()`). Warrior 6, Mage 5 (Firebolt, Frost Lance, Scorch, Siphon, Mana Shield), Cleric 6, Rogue 6 cards. Hand of 4, same `Hand` rules.
- **Weaknesses**: every class glows at least one element another class's PvP deck deals (`ArenaTest.everyClassHasAWeaknessAnOpponentCanHit`).
- **Weakness glow**: the hero cycles through the class's `arenaWeaknesses` with `arena.glowMs` / `arena.darkMs` (2 s / 2 s), starting when the hero is made (after the countdown). The target judges weakness at arrival: glowing element matches, or Exploit → ×3.
- **Self cards** in `prepareCast`: block (Shield Wall, Divine Shield, Mana Shield), dodge, taunt (as reflect; only an old phone sends it), `selfHealPct` + `soloHealPct` heals. `partyHealPct` heals the caster too (Holy Nova heals you and still hits the opponent).
- **Incoming hit** in `receiveHit`: a dodge or block stops it (dodge used first). Else damage × weakness, × (1 + mark %) (mark used up), × `multiplier` (clamped 0–3; the clients always send 1.0). An active Taunt sends `reflectPct` (50 %) back (`reflected`) and the target takes the rest. Then, if still standing, the card's mark and poison land on the target.
- **Ignored in the Arena**: freeze, shatter, Backstab's ×2, combos, Divine Shield on a teammate (it shields yourself).
- **Attacker side** in `recordHit`: totals `damageDealt` and `weaknessHits`; Siphon heals by the damage; a reflected share hurts the attacker.
- **Poison** ticks on the target in `tick()` (also run by `view`).

`ArenaRules`:

- `result(myHpPerMille, myKo, theirHpPerMille, theirKo)`: both KO → DRAW; their KO → WIN; my KO → LOSE; else the higher HP per mille wins; equal → DRAW. `ArenaHeroView.hpPerMille` is 0–1000 so ties are rare.
- `iConnect(myPeerKey, theirPeerKey)`: the smaller peer key connects and says hello first.

**The result and the kill order** (`rules/Hlc.kt`: `Hlc`, `HlcClock`, `ClockOffset`, `ArenaEnd`, `ArenaEndRules`, `EndTracker`; tests `HlcTest`; Swift twins in RRFormat `Hlc.swift`, same vectors in `HlcTests`). Two phones never show different results, and of two knocked-out heroes the one knocked out first loses:

- **A phone never decides alone.** Each phone fixes, once, how the match ended for its own hero (`ArenaEnd`): knocked out at a stamp, or standing with an HP share (at the time-out, or when the other hero's end reached it while it was still playing). From then on nothing changes that hero: no casts go out and none land. The result is `ArenaEndRules.result(mine, theirs)`, a pure function of the two ends, so two phones that have a result have the same one: both knocked out → the earlier stamp loses (an exact tie goes to the smaller peer key); one knocked out → it loses; both standing → the higher HP share wins, the same share is a DRAW on both.
- **How an end travels:** as ArenaKo on rr_ctrl, repeated every `RESEND_MS` (300 ms) until the sender has the other end, and sent again in answer to a repeat; and as `ends.<playerId>` in the `arenaMatches` document (each phone writes only its own key), which Ditto keeps syncing after a stream drops or closes. The first end received counts.
- **Stamps:** every ArenaCast carries a hybrid logical clock stamp (`Hlc`: ms on the match clock, then a counter). A phone that hears a stamp makes only later ones (`HlcClock.merge`). **Every knockout is stamped the same way: on the knocked-out phone's clock at the moment the blow landed** (an attack, a poison tick, a reflected hit), after hearing the cast's stamp, so it is always later than the cast that caused it.
- **The match clock** is the monotonic clock of the phone with the smaller peer key; the other phone adds its measured offset (`Pong.responder_time_ms` → `ClockOffset`, the Pong with the shortest recent round trip; until its first Pong it follows the stamps it hears). Two knockouts closer together than the offset's error (at most half the round trip: a few ms on Wi-Fi, tens of ms on Bluetooth) can be ordered either way, but always the same way on both phones.
- **After a double knockout** the winner's own knockout is undone (`ArenaHero.voidKnockout`: back to the HP from before it, plus the Siphon healing of its blows that landed meanwhile) and the loser's last blow leaves its totals (`ArenaHero.voidBlow`), so both records tell the same match.
- **No answer:** a phone that has no end from the other for `GIVE_UP_MS` (10 s; stream and document both silent) shows "No result: lost the connection to <name>" (recorded as a draw with `confirmed: false`, no prize code). If the other end arrives later while the result screen is up, the real result replaces it, record and code included. Leaving while still waiting records the same "no result".
- **Limits.** With no path at all between two phones, one can hold a real result while the other shows "no result" until Ditto syncs again; they can never hold two different results. A cast's stamp is taken within `STAMP_WINDOW_MS` (2 s) of the receiver's clock and a reported knockout never later than now + 2 s, and wire values are clamped (`Hlc.fromWire`, `ClockOffset.add`), which bounds bad clocks.

**The replay check** (`rules/ArenaWitness.kt`, tests `ArenaWitnessTest`; Swift reaches it through `ArenaRulesProvider.makeWitness` → `SharedArenaWitness` in `RuneRaidPlayerApp.swift`, an adapter with no rules). There is no host in 1v1, so each phone watches the other. It is a diagnostic for a booth demo, not an anti-cheat: **it never changes a result**.

- **The log.** Everything that changes a hero is sent in order, each entry with `log_seq` (1, 2, 3…) and `at_ms` (ms on that hero's own clock since the hero was made): an attack cast (ArenaCast), a hit taken (ArenaHit), a card cast on yourself or an ArenaHit counted (ArenaNote). ArenaKo closes the log with the entry count. Each client writes its log in the order its hero changed (Android: under the client's lock).
- **The replay.** `ArenaHero` is exact integer rules on those inputs (power, hand, weakness glow and poison are functions of time), so the `ArenaWitness` feeds the opponent's log to a second `ArenaHero` and gets the same hero. It checks that a card was in hand and paid for, that each of my hits did what the rules give (damage, weakness, shield, knockout, reflected share), and that the claimed end (knocked out, or standing with that HP share) is the replayed hero's.
- **It only watches (user decision 2026-11-25: a technical demo has to be fair, not cheat-proof).** Both clients use what the other phone reports, for every hit and for the end, so the two phones always hold the same two ends and show the same result even if the replay were wrong. `theyTook` and `theirEnd` still return what the rules give; the clients only compare and log. Two honest phones never differ.
- **Times are boxed in, not proven.** An entry about my cast happened after I sent the cast and before its answer reached me; an entry about my answer, after I sent the answer. Every entry narrows one unknown (their hero clock against my clock); a log whose times fit no single offset (`CLOCK_SLACK_MS`, 25 ms) is refused. A phone can therefore move a hit in time by at most its fastest round trip, not into another glow or shield window seconds away. A reported knockout's stamp must lie within the replayed moment's window (± `STAMP_SLACK_MS`, 500 ms). An attack of mine that is never answered is not a dispute: a stream that drops and reconnects loses messages (seen on the lab phones).
- **A dispute** (`ArenaWitness.dispute`, the first problem found) is written to the log (`arena <id> DISPUTED: …`, and `replay verified` / `not verified` on the `finished:` line) and to that phone's `results.<playerId>` as `dispute`; `verified` there says whether the whole log arrived. Nothing is shown to the player. On a booth with our own builds a dispute means a bug of ours (a hero change without a log entry), so look at it.
- **When it can't check:** a log entry that never arrives (a lost message, a reconnect) stops the replay (`verified` false) and the claims are taken as they come, without a dispute. An end read from the document is used only after `DOC_END_AFTER_MS` (1.5 s) without the stream's copy, which arrives after the whole log.
- **What it does not do:** it doesn't stop or correct a modified app (the Tournament mode, with a host as referee, is where results become authoritative), and it can't see a hit shifted by less than the link's round trip.

`ArenaBot` (`rules/ArenaBot.kt`, test `ArenaBotTest`): the auto-play bot's card choice (`RR_AUTOPLAY` / `--ez autoPlay true` in the Arena), one instance per match, the same on both clients (Swift through `ArenaRulesProvider.makeBot`) and in `ArenaSim`. Among the affordable cards in hand: under 50 % HP and not shielded, the first non-attack; else an attack of the opponent's glowing weakness; else, at 6+ power, an attack that has sat in the hand for `STALE_AFTER_CASTS` (5) of the bot's own casts (the longest held; so Shield Bash and Radiant Mark get played, about 7 times a match); else, at 6+ power, the biggest attack. It counts a card's casts by watching the hand change between picks. The clients pace it (one cast per 1.5 s).

## The Tournament: `Bracket`, `Teams`, `ArenaRoom`

The PvP Tournament (spec `docs/superpowers/specs/2026-11-25-pvp-tournament-design.md`) is a host-run, single-elimination bracket of Arena matches. **Phase 1 (2026-11-25, plan `docs/superpowers/plans/2026-11-25-pvp-tournament-phase-0-1.md`) built its rules** (`Bracket`, `Teams`, `ArenaRoom`), in `shared/`, with tests. **Phase 2 (2026-11-27, plan `docs/superpowers/plans/2026-11-27-pvp-tournament-phase-2.md`) added registration:**

- two documents (`TourneyDocs`) and the pure `Registration` rule below, which calls `Bracket.fill`, `Teams.prebuilt`, `Teams.normalizeCode` and `Teams.makeCode`;
- the host's mode switch and registration screens, the phone Tournament lobby, 1v1 REGISTER and the 2v2 team codes (guides 03, 06, 07);
- **Phase 3 (2026-11-28, plan `docs/superpowers/plans/2026-11-28-pvp-tournament-phase-3.md`) added the bracket:** START TOURNAMENT freezes the counted entrants, pairs the 2v2 solos, draws the bracket and writes it into the `tournaments` document; the host and every phone show the ladder (see "START and the ladder" below). The ladder moved only on test results until phase 4.
- **Phase 4 (2026-11-29, plan `docs/superpowers/plans/2026-11-29-pvp-tournament-phase-4.md`) plays 1v1 matches:** the host calls a match, runs it in `MatchRun` (an `ArenaRoom` plus bot seats) and writes the result through the shared `Match` rules (see "Playing a match" below). Until phase 7 there was no 2v2 match rule (a 2v2 START drew the bracket and the panel said "2v2 matches come in a later build").
- **Phase 7 (2026-12-01 to 12-04, plan `docs/superpowers/plans/2026-12-01-pvp-tournament-phase-7.md`) plays 2v2 matches:** `ArenaRoom` with four heroes, partner cards, the `arena2v2Deck`s and the `twoVTwo` numbers, team results in `Match`, and bot targets (see [2v2 matches](#2v2-matches-phase-7) below).
- **Phase 5 (2026-11-30, plan `docs/superpowers/plans/2026-11-30-pvp-tournament-phase-5.md`) adds watching:** `Match.canWatch`, `PhoneLadder.canWatch`, `Watch.hitLine` and the watch lines (see "Watching a match" below). No change to the match rules, the numbers or the documents.
- `Bracket.draw` and `Teams.pairSolos` are now called, but only by the shared `Ladder.freeze`, which checks `Bracket.fill(...).full` first and catches the exceptions, so **no Kotlin exception reaches Swift** through the host adapter. A Swift caller of the throwing functions directly still needs `try` (see "The draw").

Numbers: the match uses the Arena's `balance.json` numbers with the `tournament` overrides on top (2026-11-26; [Tournament numbers](#tournament-numbers-balancejson-tournament)). The section is empty today, so a host-run 1v1 match plays today's Arena numbers; a 2v2 match adds the `twoVTwo` section on top ([2v2 matches](#2v2-matches-phase-7)).

### Bracket sizes and the fill (`tournament/Bracket.kt`)

- **Sizes, in players:** 1v1 2, 4, 8, 16, 32; 2v2 4, 8, 16, 32 (`Bracket.sizes`, `Bracket.MAX_PLAYERS` = 32). Only a full bracket is played: no byes.
- **`Bracket.fill(registered, format)` → `BracketFill`** tells the lobby how far the count is from a bracket:
  - `nextSize`: the smallest size ≥ registered, capped at 32;
  - `missing` = `nextSize` − registered;
  - `smallerSize`: the largest size below registered (null if none);
  - `over` = registered − `smallerSize`;
  - `full`: registered is exactly a size;
  - `atCapacity`: ≥ 32, where phones show "This tournament is full".

  It never throws. A negative count counts as 0, and 33 gives `nextSize` 32, `missing` 0, `atCapacity` (tests `BracketTest.fillSaysHowManyMore`, `fillAtTheEdges`).

### The draw

`Bracket.draw(teamIds, seed)` needs 2, 4, 8, 16 or 32 distinct team ids, or it throws (`drawRefusesAnUnfilledBracket`).

- **It sorts the ids itself** (natural `String` order) before the shuffle, so the same ids in any order and the same seed give the same bracket (`drawIgnoresTheOrderTheIdsComeIn`; the spec's "same seed, same bracket on a host restart" then holds for any caller). `Teams.pairSolos` sorts by player id for the same reason.
- **Swift must call it with `try`.** `Bracket.draw`, `Teams.pairSolos`, `Teams.draw` and the `ArenaRoom` constructor are `@Throws(IllegalArgumentException::class)`, so the RRShared header exports them with an `error:` parameter (checked in the header). Every other shared function a Swift adapter calls returns a value and never throws (`Registration` included; test `nothingThrowsOnOddInput`).

- **Round 1:** a seeded Fisher–Yates shuffle of the ids (`SeededRng`, so the same seed gives the same bracket on every platform), with neighbours paired. Every later round's matches exist from the start with unknown teams.
- **Match ids:** `r<round>m<index>` (round from 1, index from 0). The winner of index i feeds index i / 2 of the next round: as team A when i is even, else team B. The final feeds nothing. Teams − 1 matches in all (`drawOfEightHasSevenMatches`).
- **`next`:** the not-done match with both teams known, lowest round, then lowest index.
- **`advance(matches, id, winner, how)`:** marks the match DONE (`MatchEnd.PLAYED` or `FORFEIT`) and moves the winner on. An unknown match, a match already done or not ready, or a winner not in it returns the list unchanged, so a result reported twice or for the wrong team does nothing (`aSecondOrWrongResultChangesNothing`).
- **`champion`:** the final's winner (`winnersAdvanceToTheChampion`).
- **`matchesBefore(team)`:** how many ready matches are queued ahead of that team's next one; null when the team is out or champion (`matchesBeforeCountsTheQueue`).

### Teams and team codes (`tournament/Teams.kt`)

A `TourneyEntry` is one registered device: player id, class, typed team code ("" = solo), `registeredAtMs` (its place in line: the registration view passes the entry's `registeredAt`, fix6) and `creator` (the entry made the code with CREATE A TEAM). A team's id is its members' player ids, sorted and joined with "+" (1v1: the player id).

- **Team code:** 4 letters from `Teams.CODE_ALPHABET` `ACDEFHJKMNPRTUVWXY` (the join-code alphabet). `makeCode` draws one not already taken (`codesAreFourLettersOfTheJoinAlphabet`); it loops until it finds a free one, and callers pass only one tournament's codes (a few dozen against 18⁴ = 104,976), so it ends almost at once; with every code but one taken it still ends (`makeCodeEndsWhenOnlyOneCodeIsFree`), with every code taken it would never return. `normalizeCode` trims and upper-cases; anything that isn't then exactly 4 alphabet letters is "" (solo) (`typedCodesAreNormalised`).
- **The team-code rule (2v2):**
  - The two first entries with the same code form a prebuilt team, by `Teams.takeOrder`: the code's creator first, then the earliest `registeredAtMs`, ties by player id. A third or later entry with that code is `demoted` and paired as a solo (`aCodeTakesTheTwoEarliest`). The creator is in its team even when joiners' clocks put them earlier (`theCreatorIsTakenFirst`); entries without the flag (older builds) keep the order by time.
  - A code only one entry typed is a half team, paired as a solo (`aHalfTeamIsPairedAsASolo`).
  - Prebuilt teams may share a class (`prebuiltTeamsMayShareAClass`).
  - `Teams.prebuilt` gives the registration view: complete teams, and everyone still to pair.
- **Solo pairing (`pairSolos(solos, seed)`, an even count):**
  1. Sort the solos by player id (input order doesn't matter), then a seeded Fisher–Yates shuffle.
  2. Group them by class, in the shuffled order.
  3. Repeatedly take the first player of the largest class group (ties by class id) and pair them with the first of the next-largest group, or of the same group when only one class is left.

  That gives the fewest same-class teams possible, `Teams.fewestSameClass` = max(0, (largest − rest) / 2) (`solosMixClassesWheneverPossible` over 2–32 players and 40 seeds each, `fiveWarriorsAndAMage`). The seed fixes the draw (`theSeedFixesTheDraw`).
- **`Teams.draw(entries, format, seed)`:** needs a full bracket (`drawNeedsAFullBracket`). 1v1 ignores codes: one team per entry (`oneVOneIgnoresCodes`). 2v2 = prebuilt teams + paired solos, plus the demoted list.

### Registration: who is in, the teams and every line of text

`tournament/Registration.kt` (phase 2) is the one place every registration decision and every player- or staff-facing tournament line is made: the host's board, the phone lobby, a phone's status, the join check, the next entry to write. It is pure (no Ditto, no UI, nothing throws), so Android calls it directly and Apple reaches it only through the `TourneyHostRules` / `TourneyPhoneRules` protocols its apps adapt (no Swift twin of a rule). The documents it reads are `TourneyDoc` / `TourneyEntryDoc` from [03](03-networking.md#the-tournaments-and-tournamententries-documents). Tests: `RegistrationTest`.

- **Who counts (`Registration.view`).** An entry is live when it is not withdrawn, its player is not in the tournament's `removed` map, and its `rules` and `protocol` equal the tournament's (a tournament without them has no live entries). A repeated document for one player (an observer passing a duplicate) counts once, and every device picks the same winner whatever the order (`aDuplicateDocumentPicksTheSameWinnerInAnyOrder`). `theCountLeavesOutWithdrawnRemovedAndOtherVersions`.
- **The 32 cap.** Live entries are ordered by `(registeredAt, playerId)`; the first `Bracket.MAX_PLAYERS` (32) are `accepted`, the rest are `overLimit` and not counted (`theThirtyThirdIsNotCounted`). An over-limit phone is on a **waiting list**: state FULL, "This tournament is full. You're next in line if a place opens." / "…You're number N in line if places open.", it can WITHDRAW, and it becomes REGISTERED as soon as a place ahead of it opens, because the count is recomputed from the entries every time (`anOverLimitPhoneIsOnAWaitingListAndCanLeave`, `theWaitingListSaysWhereYouAre`, `aWithdrawalAheadPromotesTheFirstInLine`). A phone with no entry while 32 are in sees "This tournament is full." with REGISTER and WITHDRAW off.
- **A removed phone stays out.** The host's `removed` map is permanent for that tournament: the phone's WITHDRAW and REGISTER again make no live entry (`aRemovedPhoneStaysOut`). Its status is "The organiser removed your entry. Ask at the booth." with REGISTER off.
- **The entry (`nextEntry`).** One entry per device (`oneEntryPerDeviceWhateverItDoes`). Its times are the phone's clock, clamped by the `view` the phone passes (`nextEntryClampsASlowClock`): a new `registeredAt` is at least the tournament's `createdAt` and later than every other live entry the phone sees; a new `teamAt` is at least `createdAt` and later than every other live entry carrying the same code; a kept time below `createdAt` is raised to it. So a slow phone's entry is always inside every subscription that holds the tournament, and it never jumps ahead of an entry already on its screen (two phones in a true race are still ordered by their own clocks: [09](09-known-gaps.md)). `createsTeam` (CREATE A TEAM) sets `teamCreator`; a hero change keeps it, another code, solo or a withdrawal clears it (`nextEntryCarriesTheCreatorFlag`). A previous entry counts only if it is for the same tournament and player and not withdrawn: then `registeredAt` is kept (a hero or team change keeps the place), and `teamAt` is kept only while the normalised code is unchanged (`nextEntryKeepsTheTeamTimeOnlyForTheSameCode`). After a withdrawal everything is taken anew: re-registering with the same code is a new join. A `null` team code means "keep the previous live entry's code" (the hero follow; `aNullCodeKeepsTheTeam`); REGISTER passes `""` explicitly; a withdrawal clears the code.
- **2v2 teams (the place in line, fix6).** `Teams.prebuilt` is fed every live entry's `registeredAt` and `teamCreator`, **the waiting list past 32 included**: the code's creator and the other carrier **first in line** (the order the host counts in) are the team, ties by player id (`aRaceForACodeIsSettledByThePlaceInLine`, `theCreatorAlwaysKeepsItsTeam`); "Team: …" names the creator first. `joinCheck` lets only two carry a code, so the order only settles races the phones couldn't see. Ranking by the place in line means a counted taker is always ahead of one on the waiting list (a counted team is never broken by a waiting-list entry: `aCountedTakerIsAheadOfTheWaitingList`), and since it is each entry's own field the team is the same on every device wherever its 32 cut falls and never changes when a place opens (fix5 M1/M2, restated: `aPartialViewPicksTheHostsTeam`, `aPlaceOpeningNeverBreaksAShownTeam`). Ruling: no order by `teamAt` within the counted entries can keep both properties (the counted/waiting split depends on the view), so "first to take the code" gave way. `RegistrationView.teams` holds the teams with both members counted; `demoted` holds every live third taker, counted or on the waiting list (`aWaitingListThirdTakerIsDemotedAndClears`). Phase 3 must draw from `view.teams` and pair `view.toPair`, not call `Teams.draw` on the 32 alone. A DEMOTED phone clears its own code at once (the clients; `aDemotedEntryThatClearsItsCodeIsSolo`), so it is SOLO from then on, stays solo when a member leaves, and retyping the code reads TEAM_FULL. **The waiting list and codes agree (`joinCheckAndTheStatusAgreeAcrossTheLimit`):** `joinCheck` counts over-limit carriers, so a counted entry whose only other carrier is over the limit reads `PARTNER_ON_WAITING_LIST`, "Your partner is on the waiting list · code KHAT" (host row "Partner on the waiting list · KHAT"; LEAVE TEAM, JOIN and PLAY SOLO stay, CREATE is off), and every other phone typing the code gets "That team is already full."; the two are a team as soon as a place opens (`aTeamSplitByTheLimit`). A third phone on a code is `demoted`: registered solo, line "That team is already full. You're registered solo." A phone offered the team buttons while DEMOTED can create, join or play solo again. A code carried by only one entry is a half team ("Waiting for your partner · code KHAT"); when the creator withdraws, the partner waits on that code (`whenTheCreatorLeavesThePartnerWaits`). A team is named by its two hero names in the order they hold the code, the creator then the place in line ("Vex & Mara"), the same on every screen; a blank hero name falls back to the class name, then "Hero" (`aHeroWithoutANameIsNamedByItsClass`).
- **Team codes typed by people.** `typedCode(raw)` is the field as typed: upper-cased, letters A to Z only, at most 4, so "kh at" reads KHAT (`theCodeFieldAsTyped`). `joinCheck(v, typed, myPlayerId)` then answers, in this order: `BAD_CODE` ("A team code is 4 letters.": not 4 letters A to Z), `NO_SUCH_TEAM` for 4 letters with one outside `Teams.CODE_ALPHABET` (which leaves out B, G, I, L, O, Q, S and Z, so no team can have "KHAB"), `OWN_TEAM` (nothing to write), `NO_SUCH_TEAM` ("No team with that code."), `TEAM_FULL` ("That team is already full."), `OK` (`teamCodesTypedByPeople`, `joinLines`). OWN_TEAM is checked before NO_SUCH_TEAM because a phone's own waiting code is a code only it carries. An entry over the 32 limit still carries its code: JOIN says OK and the joiner waits until the creator gets a place (`aCodeHeldOnlyOverTheLimitCanBeJoined`); when the limit falls between the two who took a code there is no team yet, the counted one waits and the other is on the waiting list (`aTeamSplitByTheLimit`); a REMOVE of one member leaves the other waiting on the same code (`aRemovedMemberOfAFullTeamLeavesThePartnerWaiting`). `newTeamCode(v, entries, seed)` / `newTeamCodes(…, count, seed)` pick codes no entry carries **now**: a withdrawal or LEAVE TEAM clears the code, so it can be issued again (`aClearedCodeCanBeIssuedAgain`, `aNewTeamCodeIsFreeInThisTournament`, `newTeamCodesAreDistinctAndNeverAnyCodeTheTournamentCarried`). The two host bots' team codes come from the same rule.
- **The phone's status (`status`).** Precedence: CLOSED (the tournament is not in registration) → NEEDS_UPDATE (my `rules` / `protocol` differ, or the tournament lacks them; a phone updated after it registered still has an entry the host counts, so it reads "This phone and the host run different versions of Rune Raid. Update both to play, or WITHDRAW to free your place." with `canWithdraw`, and its withdrawal, written with its own versions, stops being live; the clients never rewrite such an entry for a hero change; fix5 N1, `anUpdatedPhoneCanWithdrawTheEntryTheHostStillCounts`) → REMOVED → REGISTERED → FULL → NOT_REGISTERED. FULL (on the waiting list) keeps its 2v2 team line, code and LEAVE TEAM (`aWaitingListEntryShowsItsTeam`); a waiting code adds `FULL_WAITING` once 32 are counted (`aWaitingCodeSaysWhenOnlyARegisteredPlayerCanJoin`). `PhoneStatus` says what each button may do (`canRegister`, `canWithdraw`, `canLeaveTeam`, and in 2v2 `canPickTeam` for JOIN, `canCreateTeam` for CREATE and `canPlaySolo`); `withHero(status, hasHero)` switches REGISTER and the team buttons off with "Pick or make a hero first." for a phone with no hero. A TEAM never offers CREATE / JOIN; before registering, and while solo, waiting or demoted, it offers JOIN, and CREATE in every one of those but waiting (a new code would replace the one the creator already gave out; `whoMayPickATeam`, `oneVOneAndClosedNeverOfferTeams`).
- **The lobby (`lobby`).** Only tournaments in `registration`, at most 24 h old, whose host is in the phone's presence **or** that this phone is entered in (a host that has gone leaves its document at `registration` forever; keeping one the phone is in avoids flicker on a presence blip). Newest first. Another version is listed greyed with "Needs update" (`theLobbyHidesWhatCantBeEntered`, `theLobbyIsNewestFirstAndMarksMine`). The card says `title` ("PVP TOURNAMENT · 1V1"), `place` ("Table 4 · DevCon", or either label, or the host's name when both are empty) and `line` (the fill line).
- **The fill line (owner decision 2026-11-27).** `fillLine(registered, format)` says how far the count is from a bracket, from `Bracket.fill`: "No one registered yet", "5 registered · 3 more fill a bracket of 8", "3 registered · 1 more fills a bracket of 4", "8 registered · bracket of 8 ready", "32 registered · bracket of 32 ready · tournament full". 2v2 counts players and names the bracket in teams: "6 registered · 2 more players fill a bracket of 4 teams". It is on the **lobby card and the host board only**; the phone's own status line carries no count, so it never shows twice on one screen (`theFillLineIsOnTheBoardTheLobbyAndThePhone`). The spec's "or remove 2 to play a bracket of 8" belongs to START TOURNAMENT (phase 3).
- **The host board (`board`).** `title` ("PVP TOURNAMENT · 1V1 · REGISTRATION OPEN"), `countLine` (the fill line), in 2v2 a `teamsLine` ("2 teams ready · 2 solo players (paired at the start)") and a `solosLine` ("Solos: 3 Warrior · 1 Mage"), the three `steps`, and the rows in arrival order (accepted, then over-limit) with a `teamLine` ("Team: Vex & Mara", "Waiting for a partner · KHAT", "Solo", "Solo (team was full)", "Over the limit of 32"). `HostRow.className` is never an id (`aHostRowNamesItsClassNeverAnId`).
- **The host screen's words.** `hostText` (every button title, dialog and idle line), `hostLaunchLine(state)` (one line per unresolved `HostLaunchState`; null when READY; `everyLaunchStateButReadyHasAHostLine`), `modeLockLine(registrationOpen, raidTableInUse, inRaid, launch)` (the reason the RAID | PVP TOURNAMENT switch is greyed, null when it is not; the host's `canSwitchMode` is exactly "this is null"; `theModeSwitchSaysWhyItIsLocked`), `openLockLine(raidTableInUse)` (OPEN REGISTRATION greyed with the same "Finish or leave the raid first" while the Raid table is in use; `openIsLockedByTheRaidTable`), `hostText.raidPaused` ("Raid is paused during the tournament", in place of the JOIN CODE in tournament mode) and `removeTitle(name)` ("Remove Vex from the tournament?"; `theRemoveQuestionNamesTheHero`). `phoneText` has the phone's fixed words, including the team buttons' titles and "Give this code to your partner" (`Registration.GIVE_CODE`).
- **Player-facing text names heroes, never slots.** Where a hero name is blank the class name stands in (above).
- **Swift names.** Kotlin/Native exports a function whose name starts with `new` with a `do` prefix (`Registration.doNewTeamCode`, `doNewTeamCodes`), and a property named `register` is renamed in the Objective-C header (`PhoneText.registerTitle`, `withdrawTitle`; the Swift struct keeps `register` / `withdraw`).

### START and the ladder (`tournament/Ladder.kt`)

`Ladder` (phase 3) is the one place every START, bracket and ladder decision and every host and phone ladder line lives. Apple reaches it only through the adapters (`SharedTourneyHostRules`: `ladder`, `hostRows`, `stage`, `freeze`, `testAdvance`; `SharedTourneyPhoneRules`: `ladder`, `stage`). Nothing in it throws or returns a Kotlin exception; a bracket it cannot read is null. Tests: `LadderTest.kt` (`LadderBracketTest` for the ladder), fixtures in `TourneyFixtures.kt`.

- **The gate (`Ladder.canStart`).** START is offered only while the status is `registration` and the counted entrants (`RegistrationView.accepted`, at most 32) are exactly a bracket size of the format (`Bracket.fill(...).full`). The waiting list never counts. `HostBoard.canStart` / `startLine` carry it: "Fill the bracket to start" while locked, the estimate when open, nothing on a started board. When the count changes between showing START and pressing it (8 to 7), `freeze` returns null, nothing is written and the host reads "The bracket is no longer full." (`freezeRefusesWhatIsNotFull`, `startOnlyOnAFullBracket`.)
- **The freeze (`Ladder.freeze`).** The counted entrants become `FrozenEntrant`s (hero name already resolved). 1v1: every player is a team of one (team id = playerId). 2v2: the prebuilt teams (`RegistrationView.teams`) stay as they are, members creator first, then in place in line; the solos, half teams whose partner is on the waiting list and demoted entries (`toPair`) are paired by `Teams.pairSolos` (fewest same-class teams), never `Teams.draw` over the 32. A drawn team is named by its two hero names in place-in-line order (`registeredAt`, then `playerId`), "Vex & Mara", the same words as the registration's team line. Everyone is in the bracket exactly once. The bracket is `Bracket.draw` over the team ids. Tests: `twoVTwoFreezeKeepsPrebuiltAndPairsTheRest`, `aDrawnTeamIsNamedInPlaceInLine`, `theWaitingListIsNotFrozen`, `theSameRegistrationFreezesTheSameBracket`, `aBlankNameFreezesAsTheClassName`.
- **Seeds (`Ladder.seedFor(seed, use)`).** One seed per use, derived from the tournament `seed` (FNV-1a 64 over the UTF-8 of `use`, mixed through `SeededRng`, in 1..2^62, never 0): `"pair"` for the solo pairing, `"draw"` for the bracket, `"test:<matchId>"` for a test result's coin (phase 4 adds `"arena:<matchId>"`). No platform hash code, so both platforms agree (`eachUseGetsItsOwnSeed`, pinned value for `seedFor(42, "draw")`).
- **The estimate (`Ladder.estimate`).** matches x (`arena.matchMs` + `arena.countdownMs` + `CHANGEOVER_MS`, 40 s: a booth estimate, not a game number, so not in `balance.json`), rounded to the nearest 5 minutes, at least 5: "16 players · 15 matches · about 55 minutes", "2 players · 1 match · about 5 minutes", 2v2 "8 players · 4 teams · 3 matches · about 10 minutes". Null unless the count is a bracket size (`theEstimateIsInBoothWords`).
- **The bracket read back (`Ladder.bracketOf`) is strict.** It reads a whole bracket or null: status `running` or `done`; a power-of-two number of teams (2..32) with `teams - 1` matches; unique match ids; exactly one final; every `feedsMatch` names the match one round up at `index / 2` (so no cycle, no self-feed, no sideways feed, at most two feeders); `n / 2` round-1 matches, each with both teams and each team in exactly one round-1 slot; no player in two teams; every named team, winner and member known. Tests: `noLadderWithoutABracket`, `aFeedLoopHasNoBracketAndNothingHangs`.
- **The host's lines (`Ladder.host`).** Title "PVP TOURNAMENT · 1V1 · STARTED" (`· OVER` when done), "NEXT: Vex against Mara" (from `Bracket.next`), the champion's name, and the rounds with their matches (`LadderMatch`: the next one flagged). Round headings read "ROUND 1", "ROUND 2" … and "FINAL".
- **The host's entrant rows (`Ladder.hostRows`, final review #1).** The running and finished sidebar's ENTRANTS come from the frozen bracket only, never the live entries, so a late REGISTER, a withdrawal or a hero change after START never shows there: one `HostRow` per frozen entrant in bracket order (round 1 by index, side A's members then side B's), frozen name, class name, portrait and bot tag, `teamLine` "" in 1v1 and "Team: Vex & Mara" (the drawn or prebuilt team) in 2v2, never over the limit. Empty when no whole bracket can be read.
- **The booth's additions (plan 2026-12-04).** `HostRow.teamId` / `teamName` ("" by default): in 2v2 the counted team the row belongs to (`Registration.board`) or its frozen team (`Ladder.hostRows`), so the booth groups a team's tiles without reading `teamLine`. `LadderMatch.sideA` / `sideB`: each side's player ids in team order (one in 1v1, two in 2v2), empty while undecided, filled by `Ladder.rounds()` for the host and the phone alike; the booth's bracket finds portraits by them. `Ladder.matchNumber(matchId)` is a match's place in its round ("r1m0" → 1, null for any other form; `HostText.matchTitle` "MATCH {n}" on the live stage), and `Ladder.championsLine` is "{team} beat {other} in the final" (`HostText.championsLine`), null until the tournament is done. The other booth words (`pingNotLinked`, `pingBluetooth`, `pingBusy`, `pingBot`, `pingLegend`, `watchingStrip`, `waitingForPartner`, `championsTitle` (2v2), `championTitle` ("CHAMPION", 1v1), `bracketWin`) are plain `HostText` lines. `Registration.watchingStripLine` fills `watchingStrip`, but the Swift booth fills it itself (`HostDuelView`); guide 09 lists it. Guide 06, "The tournament booth: ping and pixel art".
- **The phone's lines (`Ladder.phone`).** Headline by `LadderState`: IN "Your next match: round 2 against Mara, 3 matches from now" ("up next" for 0, "1 match from now", "the final" for the last round), OUT "You're out in round 1. Thanks for playing!" (2v2 "Your team is out in …"), CHAMPION "You're the champion!" (2v2 "Your team is the champion!"), plus "Your partner: Mara" in 2v2, "Next: Vex against Mara", "Champion: Vex", YOUR PATH (my matches: the chain of matches from my round-1 match up, ending after the match I lost, so future matches are on it) and ALL MATCHES as rounds. A phone not in the bracket (registered too late, on the waiting list, a visitor) reads "This tournament has started. Follow the ladder below." (OVER: "This tournament is over.") with no path (`aPhoneTheBracketLeftOutSeesTheLadderOnly`). **Unknown slots:** from the start a round-2 slot reads "Winner of Vex / Mara" while its feeding match has both teams, else "To be decided" (round 3 and up in a 16 bracket); the opponent line reads "against the winner of Vex / Mara" (`anUnknownSlotNamesItsFeedersWhenBothAreKnown`, `anOpponentStillToBeDecided`). No line carries a player id, a slot or a peer key (`noPlayerIdInAnyLine`).
- **The lobby line (`Ladder.lobbyLine`).** "Started · round 1 of 3", "Started · the final", "Over · Champion: Vex"; just "Started" / "Over" when no bracket can be read. `Registration.lobby` lists registration tournaments, running ones (the host is in presence, or this phone is an entrant) and done ones (this phone is an entrant), all within 24 h; a started card is `mine` = entrant, `joinable = false`, `LobbyItem.stage` tells the screens to open the ladder. **The lobby keeps only a host's newest document** (any status): a host runs one tournament at a time, so an older registration of the same host is not listed unless this phone has a live entry in it; running and done tournaments are never dropped by that rule (`aHostRunsOneRegistrationAtATime`, `aNewerCancelledDocumentSupersedesAnOlderRegistration`, `myRunningTournamentStaysWhenTheHostOpensANewRegistration`).
- **Test results (`Ladder.testAdvance`).** Records up to n results (all when negative) in play order with `how: "test"`: the team with a person beats a team of bots (the reverse with `botsWin`), otherwise a seeded coin per match. The result is a `LadderChange` (the changed matches and, when the final fell, the champion), or null when nothing was recorded. `MatchEnd.TEST` (wire `"test"`) is never written by a played match; phase 8 records skip it. Tests: `testResultsPreferPeopleOverBots`, `testAdvanceCountsAndStops`.
- **Modes and fixes.** `Registration.modeLockLine(..., tournamentRunning)` reads "Cancel the tournament first" while one runs (after the launch line, before an open registration). **`Bracket.matchesBefore` fix:** it now counts every not-done match ordered before mine (round, then index), including matches still waiting for a feeder, so "3 matches from now" is how many matches precede mine, not only the ready ones (`matchesBeforeCountsTheQueue`). `MatchStatus` and `MatchEnd` have a `wire` word and `fromWire` (an unknown word reads null).

### Playing a match (`tournament/MatchRun.kt`, `tournament/Match.kt`, phase 4)

- **`MatchRun(balance, classIds, botSlots, startMs)`** wraps one `ArenaRoom` built from the tournament numbers (`Balance.forTournament()`). `cast(slot, cardWireId, targetSlot, nowMs)` refuses a cast from a bot slot (INVALID) and **before `startMs`** (INVALID, nothing changes: the countdown can't be cast through). `tick(nowMs)` first lets each bot cast with the shared `ArenaBot` on the room's own numbers (`ArenaRoom.numbers`; phase 7: the room-view `pick(view, slot)`, cast at `ArenaBot.target(view, slot, card)`; in 1v1 the same cast as before, an attack at the opponent), **at most one cast every `BOT_CAST_MS` = 1500 ms** (the clock advances whenever a card is picked, so a refused cast still waits), none before `startMs`, then ticks the room. `view(slot, now)`, `spectatorView`, `drainEvents` pass through. Tests: `MatchRunTest`.
- **`Match` is the pure rule for the bracket side**, every result a `LadderChange` (so Swift writes it with `Tourney.resultDocument`):
  - `seats(t, matchId)` (2 in 1v1, side A is slot 0; 4 in 2v2, side A's members in slots 0–1, each `MatchSeat` with its `team`; null for an unknown side), `role(t, playerId)` (`Fighter(matchId, slot)` only in a `called` or `live` match, else `None`), `current(t)` (the called or live match);
  - `call(t)` picks `Bracket.next` and marks it `called` (one match at a time, null when its sides aren't both known); `goLive`, `played(winnerTeam)` (needs `live`; team 0 or 1, the champion is set only on the final; `winnerSlot` until phase 7), `winnerTeam(t, matchId)` (the document's winning side), `replay` (back to `called`, nothing advances), `relaunch` (a `live` match back to `called`);
  - `stageSeed(t, matchId)` = `Ladder.seedFor(t.seed, "arena:<matchId>") and 0x7fffffff`, so the stage (`ArenaStage.forSeed`) is the same on both phones; `TourneyBracket` carries `format` and `seed` for this (filled by `freeze` and `bracketOf`).
  - `host(t, seats, live, text, lastMatchId, restarted, saving)` is the host panel (phase 6 changed `ready: Set<String>` to `seats: List<SeatState>`; the phase-6 additions are in "When things go wrong" below): nothing called or live gives NEXT MATCH (and "{name} wins" is kept beside it from the last result until NEXT MATCH is pressed); a champion gives no panel; called gives the NOW title, seat lines (bot, ready or "not here yet") and START MATCH (greyed until every non-bot seat is ready); live gives the countdown or live line (HP percent per seat, m:ss left) and the result line; a REPLAY shows the replay line. 2v2 (phase 7): team names in the title and result ("Vex & Mara win"), four seat lines, one FORFEIT per team. All lines are `HostText` / `PhoneText` words in `Registration`, using hero names (never "P<n>").
  - `Ladder.phone` gains `up` (`PhoneUp {matchId, live, line}`: my match is called or live: YOU'RE UP) and `nowLine` ("Now playing: Vex against Mara": a live match that isn't mine). `LadderMatch` gets `live` and `tag` ("UP" when called, "LIVE" when live), and the "NEXT:" line skips the called or live match.
- **REPLAY** (`ArenaRoomEnd.REPLAY`, a tie on everything): nothing advances, the match goes back to `called` and is played again with the same seats; the fighters stay ready. A room that fails to build (no heroes) goes back to `called` the same way, with a log line.
- **Host relaunch** while a match is `live`: since phase 6 staff press RESUME first, then the live match is rewritten to `called` (`Match.relaunch`; a failed write is tried again every 5 s while the engine is idle and the match is still live), so the match starts again from the beginning. Both phones show YOU'RE UP again: their hubs say hello to the relaunched host, the welcome sends `TourneyReady`, and the CALLED that follows takes a phone still on the old countdown or duel back to ready (a NONE welcome, before the host has adopted the tournament, takes it to connecting, and it says hello every 2 s until it is seated). A relaunch also drops the kept result line.
- Tests: `MatchTest`, `MatchRunTest`, `LadderTest` (`phoneUpWhenMyMatchIsCalled`, `nowPlayingWhenAnotherMatchIsLive`, `nextLineNeverRepeatsTheCalledOrLiveMatch`). The stage seed is pinned (seed 42, "r1m0" -> 1299403663).
- **Not yet:** records and claim codes (phase 8). Watching (phase 5), FORFEIT, RESTART MATCH, CHANGE RESULT and RESUME (phase 6) and 2v2 (phase 7) are built, below.

### When things go wrong (`tournament/Match.kt`, `tournament/Ladder.kt`, phase 6)

All pure; Swift reaches them through the adapters, and every line is `HostText` / `PhoneText` / `WatchText` English. Booth staff always win; nothing here is refused because of match state.

- **`Match.forfeit(t, matchId, loserTeam)`:** a match that is `called` or `live` (phase 7: a team, in 2v2 the whole team; it was `loserSlot`); the other side wins through `Bracket.advance(..., MatchEnd.FORFEIT)` and the champion is set on the final. Null for pending, done, unknown or a bad team.
- **`Match.restart(t, matchId)`:** `live` to `called` (the same move as REPLAY). RESTART is offered while the match counts down or is live (the countdown is part of `live`).
- **`Match.correctable` / `Match.correct(t, matchId, team, how = PLAYED)`:** a `done` match with a winner (phase 7: either format; the argument was `winnerSlot`) whose fed match is `pending` or `called` (the final is always correctable). A winner writes `how: played` (the engine uses `how = FORFEIT` for a staff forfeit over a written result) and replaces the old winner on the fed match's side; a `called` fed match goes back to `pending`. PLAY AGAIN (`team = null`) sets the match `pending` with no winner or `how`, clears its side of the fed match, and on the final reopens the tournament (`LadderChange.reopen`: `champion: null`, `status: "running"`); `Bracket.next` then calls it first. Null when not correctable or nothing changes (the current winner's own option). Every change of the final names the champion or reopens.
- **`Match.correctionSheet(t, matchId, text)`:** the title "Change {a} against {b}" and three options, "{a} WINS", "{b} WINS" and PLAY AGAIN, each with its confirm question ("Change the result?", "{name} goes through instead." (on the final "{name} wins the tournament instead.", `changeConfirmFinalWins`) or "The match is played again."); the option of the current winner has `current = true` (shown greyed).
- **`Match.host(t, seats: List<SeatState>, live, text, lastMatchId, restarted, saving)`:**
  - seat lines, in this order: bot; phone not connected "{name}: connection lost"; ready; clock running "{name}: not here yet · m:ss"; clock out "{name}: not here yet · m:ss waited"; no clock "not here yet". `SeatState(playerId, ready, connected, noShowMsLeft, waitedMs)`;
  - START MATCH only when every person is ready **and** connected;
  - `forfeit`: a "FORFEIT {name}" offer for both seats whenever a match is called or live (bots too), asking "{name} forfeits?" with "{other} goes through to the next round." ("{other} wins the tournament." on the final), buttons FORFEIT / KEEP WAITING; `highlighted` only for a seat that is not ready and whose clock has run out;
  - `restart`: true while live; asks "Restart this match?" / "Both heroes start again at full health.", RESTART / KEEP PLAYING; `restarted` shows "This match starts again from the beginning." while called;
  - `saving`: the status line reads "Saving the result…" or "Still saving. Keep the iPad on; the result is kept." and `locked` is true (the screens grey the match buttons; CANCEL stays);
  - `changeResult`: the match id of the last played match when it is correctable; offered beside NEXT MATCH, not while a match is live. There is no panel once there is a champion, so the final's CHANGE RESULT comes from the done view or the bracket;
  - a forfeit result reads "{name} wins by forfeit" (`Watch.resultLine`).
- **`Ladder.resumeCard(t, text)`:** `ResumeCard(title, line, next)`: "A TOURNAMENT IS RUNNING", "1V1 · 8 players · round 2 of 3", then "Next: {a} against {b}" or, when a match was live, "{a} against {b} was playing and will start again." Null once there is a champion.
- **Phone text:** the forfeit's winner "You win: {name} forfeited.", the forfeiter "This match went to {name} by forfeit.", spectators "{name} wins by forfeit", the ladder row "{a} beat {b} by forfeit" (`LadderMatch.line`), and `PhoneLadder.correctionLine(before, now, playerId, text)`: "The booth changed your last result: {a} beat {b}." / "The booth will replay your last match." (null for a match that has only just finished).
- **`Match.NO_SHOW_MS` = 60 000** and `SavingState { SAVING, STILL_SAVING }`.
- Tests: `MatchTest`, `LadderTest`, `WatchTest`, `TourneyDocsTest` (the shared reopen vector `V_RESULT_REOPEN_WRITE`, also asserted by Swift's `Tourney.resultDocument`).

### Watching a match (`tournament/Watch.kt`, `Match.kt`, phase 5)

- **`Match.canWatch(t, playerId)`** is true (either format since phase 7) for a frozen entrant who is not a bot and is not a fighter in the called or live match. It takes the bracket, not the status, so a finished tournament with no called or live match still answers true for an entrant (the phone also checks that a match is on). Out of the tournament, a person can still watch.
- **`PhoneLadder.canWatch`** (last field, default false) is set by `Ladder.phone`: a match is called or live, mine is not, and `Match.canWatch`. The phone shows WATCH when it is true.
- **`MatchSeat.portraitId`** (the frozen entrant's portrait id as text) lets the booth and the watch screen draw the heroes. Swift reads it with `Int(...)`.
- **`Watch.hitLine(hit, casterName, targetName, cardName, text)`** makes the neutral hit line both the spectator phone and the booth show ("Vex hits Mara with Fireball: 42", then "Weak spot!", "{target} blocks …", "{target} is knocked out!", poison and a self-cast each have their own wording). `WatchHit` is the input, `WatchText` the strings (`Watch.text` has the English ones). Names are hero names with the class as the fallback, never a slot. The fighter's own duel lines stay as phase 4 left them.
- **New text** in `PhoneText`: `watch`, `stopWatching`, `watchFull` ("Watching is full. We'll keep trying."), `watchWaiting`, `watchingRow` ("Watching: {a} against {b}"), `watchWins`; in `HostText`: `boothWins`. Apple reaches them through the `TourneyPhoneRules` / `TourneyHostRules` adapters.
- Tests: `WatchTest`, `MatchTest` (`canWatch`), `LadderTest` (WATCH on the ladder).

### The match: `ArenaRoom` (`rules/ArenaRoom.kt`)

`ArenaRoom(fileBalance: Balance, classIds: List<String>, startMs: Long)` is a host-run match (1v1; 2v2 since phase 7, [below](#2v2-matches-phase-7)) (`fileBalance` is the plain Balance, e.g. `Balance.default`; the room applies its `tournament` section itself. The future Swift host adapter calls it with the label `fileBalance:`). It runs both heroes as two ordinary `ArenaHero`s, both made at `startMs` on the host's one clock, and drives them the way `RaidRoom` drives a raid (`ArenaRoomTest.startsLikeTwoArenaHeroes`). It takes 2 class ids (slot 0 = team 0, slot 1 = team 1) or 4 (slots 0–1 team 0, 2–3 team 1); `teamOf(slot)` = `slot < slots / 2`, `partnerOf(slot)` = `slot xor 1` in 2v2, else null. The phones' rules are not changed; the room uses `ArenaHero`'s public API only.

**Numbers (user decision 2026-11-26):** the room plays the Tournament numbers. It calls `balance.forTournament()` itself on the Balance it is given, so a caller can't forget it: balance.json's `tournament` section, overrides of today's Arena numbers (see [Tournament numbers](#tournament-numbers-balancejson-tournament)). Its `ArenaHero`s get the overridden Balance; `ArenaHero` itself is unchanged, and the phones' Arena (`ArenaClient`, `ArenaHero` with `Balance.default`) never reads the section (`TournamentBalanceTest.aSectionsNumbersReachOnlyTheHostRunRoom`). The file's section is empty today, so the room plays today's numbers (`theFilesSectionIsEmptySoTheRoomPlaysTodaysArenaNumbers`).

**`cast(slot, cardWireId, targetSlot, nowMs)`, in this order:**

1. `tick(nowMs)` first, so due poison or the time limit can end the match. After the end, every cast is `INVALID`.
2. A slot that isn't in the match → `INVALID`.
3. **An attack** (`sendsToOpponent`): the target must be a slot on the other team that isn't knocked out, else `NO_TARGET`. This is checked *before* `prepareCast`, the only step that spends power, so a refused cast costs nothing and emits no event (`refusedCastsCostNothing`). Then:
   - the phones' three steps run in one go at the same time: the caster's `prepareCast` (its `NO_POWER` or `INVALID` is returned as is), the target's `receiveHit(…, 1f, now)`, the caster's `recordHit` (`anAttackLandsAtOnceOnTheHostClock`, `aShieldBlocksTheNextHit`);
   - a `Hit` event, then `KnockedOut` for the target and for the caster (Taunt's reflected share).
   - If the target's team is down, the caster's team wins (KNOCKOUT), even if the reflected share downed the caster too: the target went down first. If only the caster's team is down, the target's team wins.
   - No test reaches the reflected-share branch: Taunt is the only card that reflects, and it is in no PvP `arenaDeck`, so no hero in an `ArenaRoom` can hold it today.
4. **A self card:** `prepareCast`, then a `SelfCast` event.

In 1v1 a knockout ends the match in the same call. So a cast at a knocked-out hero meets "after the end" first and is refused as `INVALID`, costing nothing (`ArenaRoomEndTest.aCastAtAKnockedOutHeroIsRefusedAndCostsNothing`). The `NO_TARGET` branch for a knocked-out target is reachable with four heroes (phase 7): a knocked-out opponent while its partner stands.

**The four end rules** ("no draws"; checked in `tick` and after every cast; the time limit is `startMs + arena.matchMs`, 180 s):

| End (`ArenaRoomEnd`) | When | Test |
| --- | --- | --- |
| `KNOCKOUT` | a team with every hero knocked out loses, at the time of the call that saw it (for a poison knockout, that call's time) | `aKnockoutEndsTheMatch`; for poison, `aPoisonTickThatKnocksOutTheLastHeroEndsTheMatchAsAKnockout` |
| `TIME_HP` | at the time limit, the higher team HP share wins: sum(hp) × 1000 / sum(maxHp) | `atTheTimeLimitTheHigherShareWins` |
| `TIME_DAMAGE` | the same share: more damage dealt wins (hits plus poison, below) | `equalShareGoesToTheDamageDealt`, `atTheTimeLimitWithEqualSharesPoisonDamageDecides` |
| `REPLAY` | still equal: no winner (`winnerTeam` null); the host plays the match again | `nobodyPlayedMeansReplay` |

`forfeit(team, now)` is the host's call: the other team wins with `FORFEIT`, unless due poison or the time limit ends the match first.

- **Two teams down in one `tick`:** the events don't say which went first, so the damage comparison decides. `how` can then be `TIME_DAMAGE` or `REPLAY` before the time limit (`bothTeamsDownInOneTickWithEqualDamageDealtIsAReplayNotATimeLimitEnd`, `bothTeamsDownInOneTickGoToTheDamageDealtAndAreReportedAsTimeDamage`: two poisoned Rogues, both knocked out by one `tick`; the team that dealt more wins even though it was knocked out too).
- **Poison is damage (user decision 2026-11-26):** `ArenaRoom` credits every poison tick to the hero who applied that poison (it records the poisoner in `cast` when a hit that poisons lands unblocked and doesn't knock out; in 1v1 that is the opponent). `ArenaRoomResult.damageDealt` and the team totals of the damage tie-break are hits (`ArenaHero.damageDealt`) plus those ticks, also for two teams down in one `tick` (`theResultsDamageDealtIncludesPoisonCreditedToThePoisoner`). `ArenaHero` still counts only hits; the phones' Arena is unchanged.
- **After the end:** nothing changes. Casts are `INVALID`; `tick` and `forfeit` do nothing; views show the heroes as they were at `endedAtMs`; `Finished` is emitted once (`nothingChangesAfterTheEnd`).
- **Time never goes back:** a `nowMs` below the largest seen counts as that largest, and one before `startMs` is held at the start. No crash and no un-ending (`aClockThatStepsBackIsHeldStill`).
- **Poison:** `tick` lands due poison on every hero, in slot order, no later than the time limit, as `Poison(slot, damage)` events (`poisonTicksAreEventsAndCanKnockOut` asserts only that these events arrive for the poisoned slot and that the HP stays put afterwards; the knockout by poison is `aPoisonTickThatKnocksOutTheLastHeroEndsTheMatchAsAKnockout`).
- **Views:** `view(slot, now)` keeps only that slot's hand and power; the others show an empty hand and 0 power. `spectatorView` shows no hand and no power (`aPhoneSeesOnlyItsOwnHandAndPower`). The same casts at the same times give the same match (`sameCastsGiveTheSameMatch`).
- **Events:** `drainEvents()` returns them in order and empties the list.

### 2v2 matches (phase 7)

Plan `docs/superpowers/plans/2026-12-01-pvp-tournament-phase-7.md` (owner decisions 2026-12-01: simple partner cards with no catch; the 2v2 decks swap partner cards in and are gated at 40–60 %; targeting by dragging onto a hero). Only host-run tournament matches play 2v2; the Arena's own 2v2 (phone to phone) is not built.

**Four heroes.** `ArenaRoom` with 4 class ids: slots 0–1 are team 0 (side A, its members in `TourneyTeam.members` order), slots 2–3 team 1. `partnerOf(slot)` is the other slot of my team. The end rules above hold per team: a team is out when both heroes are knocked out; at the time limit `teamShare(team)` (sum(hp) × 1000 / sum(maxHp), public since Task 4 so the host's live line shows the same share) decides, then the team's damage dealt (hits plus the poison its heroes applied), else REPLAY.

**Numbers.** With 4 heroes the room plays `fileBalance.forTwoVTwo()`: `forTournament()`, then balance.json `twoVTwo` on top (same override shape: `arena`, `classes`, `cards`), plus `twoVTwo.arenaReviveHpPct`. `ArenaRoom.numbers` exposes them, so the host's bots read the costs the room charges. The section today: Warrior `arenaHp` 420 → 540, Mage 300 → 270, Heal `soloHealPct` 30 → 20, Divine Shield cost 3 → 4, `arenaReviveHpPct` 25. `validateTwoVTwo` checks ids (a card must be in some class's 2v2 deck), non-negative numbers, and that the overridden Balance passes every rule; `arenaReviveHpPct` must be 1–100 when a 2v2 deck holds a Revive. Guard Ally's `guardMs` and Mana Gift's `powerGift` have no override field. The phones' 1v1 Arena, the 1v1 tournament and the Raid never read the section; the balance `version` went 7 → 8 in phase 7 for the new decks.

**Decks (`arena2v2Deck`, per class in balance.json).** The `arenaDeck` with partner cards swapped in, keeping the same 4 attacks (`validate()`: known cards of the class, more cards than the hand, the same attack count as the `arenaDeck`; `ally` cards are allowed here). A class without one plays its `arenaDeck`.

| Class | `arena2v2Deck` | Change from 1v1 |
| --- | --- | --- |
| Warrior | Cleave, Shatter Strike, Flame Brand, Shield Bash, Shield Wall, Guard Ally | Second Wind → Guard Ally |
| Mage | Firebolt, Frost Lance, Scorch, Siphon, Mana Gift | Mana Shield → Mana Gift |
| Cleric | Smite, Radiant Mark, Holy Nova, Judgment, Heal, Divine Shield, Revive | adds Revive (7 cards) |
| Rogue | Backstab, Poison Dagger, Exploit, Venom Cloud, Shadowstep, Bandage | unchanged |

**Partner cards** land at once on the partner (`castOnPartner`; no catch, no dive). Each is an `Assist` event (`casterSlot`, `targetSlot`, `cardWireId`, `healed`, `power`, `revived`, `shielded`, `guarded`):

- **Heal** (`allyOrSelf`): onto the partner heals them `soloHealPct` (20 % in 2v2); tapped or cast on myself, its self form as in 1v1.
- **Divine Shield** (`allyOrSelf`): blocks the target's next hit within `blockMs` (4 s), me or the partner.
- **Guard Ally** (`ally`): for `guardMs` (4 s) the partner's next incoming attack hits the guard instead, at `effects.guardDamagePct` (50 %) with the partner's weakness multiplier. The partner's own block or dodge comes first; a knocked-out guard takes nothing; the guard is used up by the hit. The `Hit` event then has `targetSlot` = the guard and `aimedSlot` = the partner.
- **Mana Gift** (`ally`): `powerGift` (+3) to the partner's bar, capped; `power` = the whole points actually gained.
- **Revive** (`ally`): only onto a knocked-out partner; back at `arenaReviveHpPct` (25 %) of max HP (at least 1), with an empty power bar refilling from then, a fresh hand (the deck dealt again) and no poison, mark or defence left over (`ArenaHero.revive`). Any guard the revived hero had placed before going down ends.
- **Refused (NO_TARGET, nothing paid):** a partner card at a knocked-out partner (but Revive), Revive at a standing partner, an `ally` card in 1v1, and in 2v2 any non-attack at an opponent's slot. In 1v1 a non-attack is still a self cast whatever the slot (`aNonAttackAtTheOpponentIn1v1IsStillASelfCast`).

**Attacks** need a standing opponent (`NO_TARGET` at my partner, at a knocked-out opponent or at a slot not in the match). An "all" card (`targetsAll`: Holy Nova, Venom Cloud) hits every standing opponent, the named one first, and skips one an earlier strike of the same cast knocked out (a guard that took the named target's hit). Holy Nova's party heal heals my partner too (an `Assist` with `healed`).

**Views.** `view(slot)` keeps my hand; my partner's power stays (Mana Gift reads it), every other hand and power is empty / 0. `ArenaHeroView.guarded` is set while a standing partner's guard is up.

**Bot targets (`ArenaBot`, Decision 7).** Host bots (`MatchRun`) and phone auto-play use one rule. `pick(view, slot)`, in this order in 2v2: Revive a knocked-out partner; defend with a card whose target is me; a partner card whose target is the partner; then the 1v1 steps with any standing opponent's glow. In 1v1 it picks exactly what the hand form picks. `target(view, slot, card)`: an attack at the standing opponent whose glowing weakness the card hits, else the one with the lowest HP share (ties: the lower slot), never a knocked-out one; Revive at a knocked-out partner; with a standing partner, Heal when the partner is under half HP and lower than me, Divine Shield or Guard Ally when an opponent would aim at the partner (its weakness glows, or its HP share is below mine) and it isn't already shielded or guarded, Mana Gift when the partner's power is under half; otherwise me for a card with a self form, else null. `tapAim(card)` says where a tap sends a card (`TapAim`: opponent, partner, revive, me, me-or-partner). Phones call `targetForPhone` / `pickForPhone` over `PhoneHero`s (their copy of the four heroes; the partner's power reads 0, since it isn't on the wire).

**The tournament side.** `Match.seats` gives 4 seats with `team`; `role`, `canWatch`, `call`, `goLive`, `played(winnerTeam)`, `forfeit(loserTeam)`, `correct(team)` and `restart` work in both formats (in 1v1 team = side = slot). `MatchRun.forfeitTeam(team)` forfeits the whole team. Words (`HostText` / `PhoneText` / `WatchText`): team names are `TeamName.of` the two hero names ("Vex & Mara"); "{team} win", "{team} win by forfeit", "FORFEIT {team}", "{team} forfeit?", "{other} go through to the next round." / "{other} win the tournament.", "{team} WIN", "{team} go through instead.", "{team} win the tournament instead."; my own team's result is "You won!" / "You lost." as in 1v1 (ruling of Task 3). Watch lines (`Watch.assistLine`): "{caster} heals {target}", "shields", "guards", "gives {target} power", "revives"; a guarded hit reads "{target} takes {caster}'s {card} for {aimed}: {n}". The 2v2 duel's words are `TeamDuel` ("Cast {card} on {name}", "GUARDED", "KNOCKED OUT").

**The gate** (`ArenaSimTest`, `ArenaSim.teamTable`): reaction-model bots play every team (each class pair in both seat orders, plus the four same-class teams: 16) against every team, 60 matches per matchup on seed offset 1.7e10. `twoVTwoKeepsEveryClassInRange`: every class's rate (over its seats in matches where the other team has no hero of its class) is 0.40–0.60. `noTeamCompositionDominates`: no composition above 0.70 against the field. The report (`docs/arena-sim.md`, "2v2", 100 per matchup, seed offset 0): Warrior 0.48, Mage 0.53, Cleric 0.50, Rogue 0.50; best composition Rogue & Warrior 0.68, then Cleric & Mage 0.66. The tuning log is in its hand-written notes.

Tests: `ArenaRoomTest` (`fourHeroesMakeTwoTeams` … `teamShareIsTheSumOfHpOverTheSumOfMaxHp`), `ArenaRoomEndTest`, `ArenaBotTest` (`botTargets…`, `botRevivesAKnockedOutPartner`, `botHealsALowPartner`, `otherPartnerCards`, `phoneTargetIsTheRoomViewTarget`), `MatchRunTest` (`matchRunPlaysA2v2BotMatchToAnEnd`, `a2v2BotPicksWithTheRoomsNumbers`, `forfeitTeamIn2v2EndsTheMatchForTheWholeTeam`), `MatchTest` (`seatsFor2v2AreFourInTeamOrder` … `the2v2MatchWordsAreExact`), `WatchTest` (`teamWinLines`, `guardedHitLine`), `BalanceTest`, `TeamDuelTest`.

### Host-run vs phone-to-phone balance (`ArenaSim`)

`ArenaSim.playRoom` / `playRoomDuel` / `roomFullTable` play the simulator's bot duels through `ArenaRoom` with the same step, the same bot and the same random order of the two sides in a step as `play`; the bot reads its cards from the room's numbers (`forTournament()`). `ArenaSim.withoutTournament(balance)` (an empty `tournament` section) makes the room play today's Arena numbers whatever the file holds. Bot options, all off by default and drawn from their own seeded rng, so the defaults (instant bots, fixed 1.5 s beat, 100 ms steps, the unsynced 0–499 ms start) are unchanged: `castSpreadMs` (every gap 1.5 s ± that), `tempoSpreadMs` (each bot's own mean drawn once per match from 1.5 s ± that), `startGapMs` (phones: one hero at 0, the other a seeded 0..g ms later), `stepMs`, and `reactionMs` (each time a bot becomes able to cast it waits a fresh delay from the range, then casts what it would pick then). The 16 class pairs of a table play in parallel; every number is the same as a sequential run.

**The reaction model (owner's decision 2026-11-26).** Bots with no delay cast on the very millisecond their power fills. While the power bar is not full, power fills on whole seconds from the hero's own start (about 90 % of power-triggered casts were on that grid; a spend from a full bar re-anchors it), and the opponent's weakness glow opens every 4 s from the opponent's start, so when two heroes are in exact phase (the host's one clock, or phones at a 0 ms gap) a power-triggered cast lands on the millisecond the glow opens and becomes a ×3 weakness hit (a Mage's Firebolt: 42 in phase, 14 with the Cleric starting 1 ms later). No person does that. It made instant-bot results depend on the start gap and the engine, and the 2026-11-26 tournament overrides were tuned on it. With a 150–450 ms reaction delay the gap stops mattering, the two engines agree within about .02 per class, today's Arena numbers keep every class in 0.40–0.60 on both, and the overrides fail (Mage about .34, Cleric about .66). So the `tournament` section is now empty and the gates use that model: `ArenaSim.REACTION_MS` (150–450 ms), `HUMAN_CAST_SPREAD_MS` / `HUMAN_TEMPO_SPREAD_MS` (±500 ms, tempo 1.2–1.8 s), `REACTION_STEP_MS` (10 ms), `REACTION_START_GAP_MS` (phones 0–30 ms apart, the synced start's residual); `ArenaSim.reactionTable` / `reactionRoomTable`.

The gates (`ArenaSimTest`, seed offset 1.5e10, never used before, 500 matches per pair, both tables played once for the three; phone W .517, M .513, C .519, R .452, host-run W .508, M .519, C .520, R .453; the report's own seeds, offset 0, give .50/.52/.53/.45 and .51/.53/.52/.44):

- **Phone-to-phone** `phoneArenaUnderTheReactionModelKeepsEveryClassInRange`: every class 0.40–0.60.
- **Host-run** `hostRunDuelsUnderTheReactionModelKeepEveryClassInRange`: every class 0.40–0.60.
- **The engines agree** `theTwoEnginesAgreeUnderTheReactionModel`: every class within 0.05, both engines on the same numbers whatever the `tournament` section holds (`ArenaSim.agreementTables`; `theAgreementComparisonPlaysTheSameNumbersOnBothEnginesWhateverTheSectionHolds` pins it).

On three seed sets (1.5e10, 1.7e10, 1.9e10) the smallest margin to the band is .040 (Rogue, host-run) and to 0.05 is .036 (Rogue). Pairs are one-sided and not gated (Mage over Cleric about .91). They replace `syncedArenaKeepsEveryClassInRange`, the ±1000 ms engine check (`hostRunEngineMatchesPhoneToPhoneAtTheSameNumbersAndTiming`) and the Tournament gate (`tournamentDuelsKeepEveryClassInRange`). `aZeroStartGapPhoneDuelIsTheSameDuelAsTheHostRunRoomExceptTimeOutTies` stays: with instant bots, the same numbers and a 0 ms gap, the two engines play the same duel cast for cast over 800 duels; the winner differs only in time-out ties at equal HP (10 of 800 today), a draw on the phones and a damage tie-break in the room.

`./gradlew :shared:simulateArena` writes `docs/arena-sim.md`: the phone-to-phone and the host-run tables under the reaction model (4×4 matrix, per-class rates with an In range column, per-class means, the engines side by side), then a History section with the instant-bot tables (the fixed-beat phone-to-phone table, the host-run table over eight timings, the ±1000 ms engine check). `--tune castSpread,tempoSpread` prints the host-run table at another instant-bot timing (with `--balance <file>`) and writes nothing.

### Tournament numbers (balance.json `tournament`)

User decision 2026-11-26: host-run tournament matches can have their own PvP numbers, so the phones' Arena keeps today's. **The section is empty in the file today** (the owner's later 2026-11-26 decision: the six overrides first tuned were balanced on instant bots and fail under the reaction model above), so both modes play today's Arena numbers. The mechanism stays, so real play can still lead to overrides.

- **Shape** (`TournamentBalance` in `Balance.kt`): `arena` (`ArenaOverride`: `matchMs`, `countdownMs`, `glowMs`, `darkMs`), `classes` by class id (`ClassOverride`: `arenaHp`), `cards` by card id (`CardOverride`: `cost`, `damage`, `blockMs`, `dodgeMs`, `tauntMs`, `poisonPerTick`, `poisonMs`, `markPct`, `partyHealPct`, `soloHealPct`, `selfHealPct`). Every field is optional; a missing one keeps today's number. A missing or empty section is today's Arena (`TournamentBalanceTest.anEmptySectionIsTodaysArena`, `theSectionIsOptionalInTheFile`, `theFilesSectionIsEmptySoTheRoomPlaysTodaysArenaNumbers`). Decks, weaknesses and Raid numbers can't be overridden.
- **`Balance.forTournament()`** returns the Balance with the overrides applied and the section cleared, so applying it twice changes nothing. `ArenaRoom` calls it itself (`aRoomAppliesTheOverridesItself`); `ArenaHero`, `ArenaClient`, the Raid and `Balance.default` never apply it (`aSectionsNumbersReachOnlyTheHostRunRoom`, with a test Balance).
- **Validation** (`validate()`): an unknown class or card id is rejected by name ("tournament.classes names unknown class paladin", "tournament.cards names unknown card …"), as is a card in no class's `arenaDeck`; negative numbers and a non-positive `arenaHp` are rejected; then the overridden Balance must pass every other check (cost ≤ power max, a poison has a duration, the deck rules), with the message prefixed "tournament overrides break a balance rule" (`unknownIdsAreRejectedWithAClearMessage`, `theArenaRulesStillHoldAfterTheOverrides`). Unknown keys fail parsing, as everywhere in balance.json.
- **History:** from earlier on 2026-11-26 until the emptying, the section held Warrior `arenaHp` 440, Mage 340, Cleric 320, Smite 14, Judgment 17, Bandage `selfHealPct` 18 (tuning log in `docs/arena-sim.md`).
- **`version`** is not bumped for a `tournament` change: it is the phones' Arena rules version. If the section gets overrides again, tournament phones (phases 4–5) must show card text and HP from `forTournament()`, and the `tournaments` document's `rules` must then cover the section; while it is empty there is nothing to show.

## Demo bots: `BotBrain` and `BotPlayer`

Design: `docs/superpowers/specs/2026-11-18-demo-bots-design.md`. Numbers: the `bots` block of `balance.json` (`BotsBalance`: drag time, Aim rate, in-flight timeout, heal and low-HP thresholds, host bot names, and per skill `BotSkillDef`: reaction range, mistake %, combos, saves, Cleric power reserve, catch success and accuracy, loot).

**`BotBrain.decide(view)`** returns one `BotMove` (CastCard, UseItem, Grab, Catch, Interrupt, Wait), by priority: nothing while unconscious or dead; answer a pending heal catch; **answer a telegraph** (`counter`, below); save an unconscious teammate (Revive, else a heal, else a Health Potion; Good and Expert only); heal yourself with an `allyOrSelf` Heal when you are under `healBelowPct` and no standing teammate is lower; heal (or shield / guard) a teammate under `healBelowPct` (Guard Ally on the same low teammate at most once per `GUARD_REPEAT_MS`, 12 s, outside a telegraph); after a slam it was answering has landed and someone is hurt, a Cleric opens with Holy Nova; a weakness hit on a glowing monster (or Exploit); a combo a teammate set up (physical on frozen = Shatter, fire on frozen = Steam Burst, fire on poisoned = Toxic Flare, any hit on marked = Judgment; Good and Expert); shield or dodge yourself under `lowHpPct` (or a potion); the best-value attack (damage × monsters hit, at the weakest monster), or a Surge Potion when out of power. Potions are never on the floor in a fight: a bot takes them on a Treasure room's results (`resultsMove`). A mistake (the skill's `mistakePct`) passes over a save, heal, weakness or combo and tries the next priority. A Cleric keeps `reservePower` back when attacking, while a teammate is left to save. MASHER plays the first affordable attack at the first living monster and nothing else (simulator only).

**`BotBrain.counter(view)`** (challenge engine) reads the telegraph from the same State fields phones get (`MonsterState.ability`, `ability_ms`, `ability_target`, `boss`, `State.interrupt_ready`) and answers by skill:

- **A charge on me** (or any charge while I'm taunting): my own block or dodge (Shield Wall, Divine Shield, Shadowstep); else Interrupt if it's a signature or would knock me out (`BotMonster.abilityDamage` ≥ my HP, or a lethal signature on Hard); else freeze the monster (Frost Lance, Blizzard); else, if the block is in hand but not yet affordable and the refill pays for it in time, **Wait** (save power); else a Health Potion once it has landed.
- **A charge on a teammate** (not already covered, nobody taunting): Guard Ally, then an ally Divine Shield, then Taunt, **skipping Guard Ally when the guard's 50 % share would knock me out, and Taunt when the hit as it would land on me would** (a lethal signature on Hard lands on a taunter at least at the taunter's own max HP, so a bot never taunts one); else Interrupt only if it would knock them out; else freeze; else Wait for one of those cards to become affordable.
- **A slam**: my own block or dodge (a guard doesn't cover a slam); else Interrupt a signature; else freeze; else Wait for the block.
- Timing: a drag counter needs the skill's slowest reaction + press + slowest drag + 200 ms left; an Interrupt (a tap) needs the reaction + tap + 200 ms. The mistake chance (`mistakePct`: Casual 25 %, Good 10 %, Expert 3 %) is rolled once per telegraph.
- By skill: **Masher** never counters (the baseline). **Casual** needs at least 1 s left, reacts slowly (900–1500 ms) and never saves power for a counter. **Good** and **Expert** save power for a counter they can afford in time; Expert reacts fastest and errs least.
- `BotPlayer` gets the difficulty from `PhaseChange.difficulty` (it turns into `lethalSignatures` via the profile, forgotten at LOBBY/RESULTS) and computes `abilityDamage` from Balance the way the host does (`Abilities.damage`, enrage included), so it covers teammates who don't receive its Targeted. A telegraph cuts in on a planned card, potion or loot move not yet released (not a catch or another counter); an Interrupt goes out as a tap, a Cast with `card_id` 900 and `Target(monster_index)`.

**`BotPlayer`** keeps its picture of the room from Welcome, PhaseChange, State, CastResult and CatchPrompt; it plays only when seated (Welcome, or `seated(slot)`), not refused, not in LOBBY/RESULTS (both clear its state), and up. Each decision waits a reaction time (skill range), then a card or potion is pressed (90 ms) and dragged (`dragMinMs`–`dragMaxMs`, Aim on LIVE every `aimEveryMs` from the card toward the target, with a wobble) and cast on CTRL; loot and catches are taps. One cast in flight: no new move until its CastResult (or `inFlightTimeoutMs`) and then a State at least two ticks newer than any seen then (`State.tick`; States travel on rr_live and can arrive after the CastResult). A heal catch interrupts a move not yet cast and doesn't wait for one in flight. A Welcome resets the tick memory (a restarted host counts from 1). After a loot grab it also waits for a fresh State (so it never taps the same potion twice). `gestures` lists the recent moves (kind, wire id, target, start/press/release times, wobble seed, catch hit) for the touch dot. Clients that route the bot's Cast through their own `cast()` pass its `cast_id` so the CastResult matches.

### Balance simulator and the gates

`./gradlew :shared:simulate` (about 20 s) plays 200 full runs per setup (parties 1–4 × Easy / Normal / Hard × Masher / Casual / Good / Expert) through `SimHost` (the real `RaidRoom` and envelopes, 20 Hz, 20–80 ms delay each way) and rewrites `docs/balance-sim.md`: victory %, median run time of the wins, rooms, counter and fizzle rates, timeouts (15 min cap), falls / deaths / saves, a per-ability counter table, room lengths, damage taken by source, and the **gate table**. Parties of 2–4 are gated (solo is reported, not gated):

| Difficulty | Run time (median won run) | Win rate |
| --- | --- | --- |
| Easy | ≤ 180 s (Good) | Good ≥ 90 %, Masher ≤ 50 % |
| Normal | 240–360 s (Good) | Good ≥ 85 %, Masher ≤ 25 % |
| Hard | 420–480 s (Expert) | Expert ≥ 80 %, Good ≥ 60 %, Masher ≤ 5 % |

`jvmTest/…/bot/BalanceGatesTest` runs the same gate code (`evaluateGates`) on 60 runs per cell with a different seed offset (1 000 003), so it's an independent sample from the report; it fails `:shared:jvmTest` (and `tools/build-all.sh`) if a balance change breaks a gate. Today all 10 gates pass in both, but some cells are thin: Easy Good × 2 at 93 %, Hard Masher × 3 at 3 %, Hard Expert × 3 at 85 % ([balance-sim.md](../balance-sim.md)); the weak party is warrior + mage + rogue (no cleric). Tune with `--balance <file>` (plus `--runs` / `--seed-offset` to check other samples) before editing `balance.json`.

## Names: `PlayerNames`

- `MAX_LENGTH` = 12.
- `clean(raw)`: keeps letters, digits, spaces, `'` and `-`; trims leading spaces; collapses runs of spaces; cuts to 12. The apps call it on every keystroke.
- `problem(name)`: "Give your hero a name" if empty; "Pick a different name" if a blocked word appears in the lowercased letters. Otherwise null.
- Known gap: `problem()` filters to letters **before** its `0→o, 1→i, 3→e, 4→a, 5→s` replacements, so the replacements never apply (digits are already gone). A name like `sh1t` becomes `sht` and passes. `PlayerNamesTest` doesn't cover this.

## Card text: `CardText`

`CardText.summary(card, heal)` builds the one-line effect on each card face from the card's fields, for example `12 dmg · freezes 2s` or `10 to all · heals party 10%`; the Heal card's percentages come from `balance.heal` (and `CardText.healCatch(heal)` gives the catch overlay's label). `CardText.targetHint(card)` gives "a monster", "all monsters", "a teammate", "yourself" or "a teammate or yourself" for the hint under the hand. Every platform shows the same text. Some strings are fixed rather than read from balance: `take their hit at half`, `×2 from behind`. Change them if you change those numbers.

## Number text: `NumberText`

Scores and other numbers players see (HP, damage, heals) go through `NumberText.grouped(n)`: a comma every three digits whatever the device's locale (`8,202`, never `8202` or `8.202`). Android uses the shared Kotlin `NumberText` (`shared/.../rules/NumberText.kt`, `NumberTextTest`); Apple uses RRNet's Swift twin (`apple/Packages/RRNet/Sources/RRFormat/NumberText.swift`, re-exported by RRNet, tested by `swift test --package-path apple/Packages/RRNet --filter RRFormatTests`). Don't interpolate a number straight into a SwiftUI `Text`: it would use the locale's separator.

## How Swift uses the rules

RRNet is a SwiftPM package. It can't link the Gradle-built `RRShared` framework. So:

1. RRNet defines plain Swift types and protocols in `apple/Packages/RRNet/Sources/RRNet/RaidModel.swift` and `ArenaClient.swift`:
   - `RaidRules` (the host's engine: `addPlayer`, `removePlayer`, `startRoom`, `tick`, `cast`, `catchResult`, `claimLoot`, `drainEvents`, `snapshot`);
   - `ArenaRulesProvider` (`matchMs`, `countdownMs`, `makeHero`, `outcome`, `iConnect`) and `ArenaHeroRules` (`prepareCast`, `receiveHit`, `recordHit`, `sendsToOpponent`, `snapshot`, `damageDealt`, `weaknessHits`);
   - snapshots and enums: `RaidSnapshot`, `RaidMonsterSnapshot`, `RaidPlayerSnapshot`, `RaidLootSnapshot`, `RaidCastOutcome`, `RaidHostEvent`, `ArenaHeroSnapshot`, `ArenaHitResult`, `RaidElement`, `RaidCombo`, `RaidRoomKind`, `RaidCardTarget`, `RaidCastStatus`;
   - `RaidCatalog`: cards (`RaidCard`, with `summary` / `targetHint` from `CardText`), classes, monster and loot names, `powerMax`, `refillPerSecond`, `healWindowMs`.
2. The apps link `RRShared` and adapt:
   - `apple/RuneRaidHost/RuneRaidHostApp.swift`: `SharedRaidRules: RaidRules` wraps a Kotlin `RaidRoom` (seeded with the launch time in seconds) and maps each Kotlin type to its Swift twin. `TableHost(rules: SharedRaidRules())`.
   - `apple/RuneRaidPlayer/RuneRaidPlayerApp.swift`: `SharedArenaRules: ArenaRulesProvider` and `SharedArenaHero: ArenaHeroRules` wrap `ArenaHero` / `ArenaRules`. It also wires `CharacterRoster.cleanName` / `nameProblem` to `PlayerNames`.
   - Both files define the same `RaidCatalog.shared(_ balance:)` extension. Keep the two copies identical.
3. Only translation lives in the adapters. Enums cross by name: `RaidElement(kotlinName:)`, `RaidCombo(kotlinName:)`, `RaidRoomKind(kotlinName:)`, `RaidCardTarget(kotlinName:)`.

Kotlin/Native naming in Swift: `Balance.companion.default_`, `RuneRaidRules.shared`, `CardText.shared`, `PlayerNames.shared`, `ArenaRules.shared`; numbers are `Int32` / `Int64`.

Do not name a Kotlin member `self`, `description`, `hash` or `class` in anything Swift sees. That is why `CardTarget.CASTER` (JSON `"self"`) is not called `SELF`: Kotlin/Native would export it as `self` and crash the Apple apps at launch (comment on `CardTarget.CASTER` in `Balance.kt`).

## How Android uses the rules

Android uses `:shared` directly (`android/net/build.gradle.kts`: `api(project(":shared"))`). There is no adapter.

- `android/net/.../TableClient.kt`: `UiState.balance = Balance.default`, cards as `CardDef`.
- `android/net/.../ArenaClient.kt`: builds `ArenaHero(balance, classId, now())`, calls `ArenaRules.iConnect` and `ArenaRules.result`.
- `android/app/.../MainActivity.kt`: `CardText.summary` / `targetHint` on cards; `android/app/.../CharacterScreens.kt`: `PlayerNames.clean` / `problem` / `MAX_LENGTH`.
- Android has no host app, so it never runs `RaidRoom`.

## Recipes

### Change a number

1. Edit `balance/balance.json`.
2. `./gradlew :shared:jvmTest`. Some tests pin numbers (for example `BalanceTest`, `FullCombatTest`); update them if the change is on purpose.
3. Rebuild the apps (`tools/build-all.sh`). Nothing else to touch.

Exceptions: the fixed strings in `CardText`, the gold zone at 0.6 (`HealCatchGrade.sweet` / `HealCatchGrade.SWEET`), and `AbilityText.counters` (follows the counter rules, not numbers). After a balance change run `./gradlew :shared:simulate` and check the gates (`BalanceGatesTest` runs in `:shared:jvmTest`).

### Add a card

1. Add it to `cards` in `balance/balance.json` with a new, never-used `wireId` in the class's range.
2. Put its id in a class `deck` (or set `arenaOnly: true` and add it to a class's `arenaDeck`).
3. If it only uses existing fields, you're done after a rebuild.
4. If it needs a new effect:
   - add a field with a default to `CardDef` (`Balance.kt`), and a range check in `validate()` if needed;
   - implement it in `Combat.resolveHit` and/or `RaidRoom.castAttack` / `castSupport`, and in `ArenaHero.prepareCast` / `receiveHit` if it works in the Arena;
   - add a phrase to `CardText.summary`;
   - if the phones need the field (beyond `summary`), add it to `RaidCard` in `RaidModel.swift` and to both `RaidCatalog.shared` copies; Android reads `CardDef` directly.
5. Add tests in `shared/src/commonTest` (`FullCombatTest` has examples).

### Add a monster

1. Add it to `monsters` in `balance.json`: `id`, new `wireId`, `group` (`dungeon`, `castle` or `jungle`), `tier` (`grunt`, `elite` or `boss`), `hp`, `damage`; a dungeon monster also a `wing` (its weaknesses), a castle or jungle monster its own `weaknesses`; optional `abilities` (ids from `abilities`), and for a boss a `signature` and optionally `art` (the monster whose sprite it borrows; omit it when the boss has its own art).
2. A monster appears in any difficulty whose `group` it belongs to, via the no-repeat draw (see [Rooms](#rooms)); a boss is reached only if a difficulty's `boss` names it. Validation requires enough grunts and one elite per elite room in the group.
3. Art: add a prompt to `art/monsters/monsters.json`, run `tools/art/make_art.py monsters <id>` (one PixelLab generation each; ask before batches), then `tools/art/install_art.py`, which installs `monster_<wireId>.png` into RRNet's `Monsters/` resources and Android's `assets/monsters/`. Without art, the host shows a gray box.
4. `BalanceTest` and `ThemedRunTest` pin the group contents (19 dungeon monsters, the castle set, the jungle set); update them if you change that.

Note: a wing's monsters appear only in the rooms a difficulty's `rooms` list puts in that wing.

### Add a class

1. `balance.json`: add a class (`id`, `name`, `role`, `raidHp`, `arenaHp`, `powerName`, `arenaWeaknesses`, a `deck`, an `arenaDeck`) and its cards.
2. `proto/runeraid/v1/messages.proto`: add a `HeroClass` value, then regenerate fixtures (`swift run --package-path tools/fixturegen fixturegen`).
3. Swift: `RaidClass.heroClass`, `RaidClass.id(for:)` and `powerColor` in `RaidModel.swift`; the SF Symbol fallback in `ClassIcon.symbol` (`ArenaView.swift`).
4. Android: the class ↔ `HeroClass` maps in `android/net/.../TableClient.kt` (around the `"rogue" -> HeroClass.HERO_CLASS_ROGUE` lines) and `powerColor` in `MainActivity.kt`.
5. Art: a `class_<id>` emblem icon (`ClassEmblem` on both platforms falls back without it).
6. `BalanceTest` lists the class ids; update it. Add rules tests.

## Tests

Run `./gradlew :shared:jvmTest` (JVM target, no emulator). 855 tests on 2026-12-04 (end of phase 7), 0 failing; 653 tests on 2026-11-27 (591 before the two phase 2 Task 1 tests, 593 before the 13 Task 2 `TourneyDocsTest` tests, 606 before the 29 Task 3 `RegistrationTest` tests, 635 before Task 5's `newTeamCodes` test, 636 before Task 6's five host-screen tests, 641 before Task 7's two phone-screen tests; unchanged by Task 8, which removed one assertion with `NOT_READY_LINE`; 643 before Task 9's five 2v2 phone tests, 648 before its review round's two, 650 before the final review's three rule tests), none failing, about 36 s (`./gradlew :shared:macosArm64Test`: 636, the common ones on Kotlin/Native). The table below lists the rules, tournament, bot and balance suites; the `stats/`, `Hlc` and other suites added since 2026-11-20 are not all listed:

| File | Tests | Covers |
| --- | --- | --- |
| `bot/BotBrainTest.kt` | 30 | Bot priorities, catches, saves, counters (shield, guard, freeze, Interrupt, save power, no guard into a knockout, no repeated guard, Holy Nova after a slam) |
| `AbilityTest.kt` | 23 | Telegraphs, wind-up and freeze pause, charge/slam counters, fizzle, taunt, one telegraph per room, Interrupt, lethal Hard signatures and the non-lethal guard, attacks going around a charge's hero |
| `BalanceTest.kt` | 18 | Parsing, validation, content counts |
| `bot/BotPlayerTest.kt` | 16 | Envelopes in and out, one cast in flight, reading telegraphs, expected ability damage, forgetting the difficulty |
| `RunTest.kt` | 16 | Run layouts per difficulty, the boss and victory, resistances, the room clock and enrage, difficulty scaling, boss bonus and full clear |
| `CombatTest.kt` | 15 | Damage, weakness, resist, freeze, Shatter |
| `RaidFullCombatTest` (`FullCombatTest.kt`) | 15 | All four classes' cards, defenses, knockdown, heal catch, loot, scoring |
| `RaidDeathTest` (`DeathTest.kt`) | 14 | Unconscious, saves, death, belt, away, lost raid, locked table |
| `RaidRoomTest` (`RaidTest.kt`) | 10 | Seats, casting, the run layout, the next-room pause |
| `ArenaTest.kt` | 8 | `ArenaHero`, `ArenaRules` |
| `ArenaRoomEndTest.kt` | 15 | Tournament match ends: knockout, time HP share, damage dealt, poison deciding an equal share, poison in the result's damage dealt, replay, nothing after the end, a cast at a knocked-out hero, a clock that steps back, poison events, a poison knockout, both teams down in one tick (equal damage: replay; unequal: time damage); phase 7: the 2v2 ends (a team out only when both are down) |
| `TournamentBalanceTest.kt` | 8 | balance.json `tournament`: empty or missing = today's Arena, the file's section is empty, overrides change only what they name, unknown ids and broken rules rejected, the room applies them itself and the phones' `ArenaHero` never sees them (test Balances) |
| `ArenaRoomTest.kt` | 27 | Tournament match: starts like two `ArenaHero`s, a hit lands at once, own hand and power only, refused casts cost nothing, shields, same casts same match; phase 7: four heroes make two teams, attack and partner targets, Heal / Divine Shield / Guard Ally / Mana Gift / Revive on the partner, refused partner casts, 1v1 self forms, Holy Nova on both opponents and both teammates, a guarded hit, the "all" card skip, a revived guard, the team share |
| `tournament/TeamsTest.kt` | 12 | Team codes (alphabet, typing, the two earliest, `makeCode` ending with one free code), half teams, solo pairing mixes classes, the seed, 1v1 ignores codes, full bracket |
| `tournament/TourneyDocsTest.kt` | 13 | The `tournaments` / `tournamentEntries` documents: reading the shared JSON vectors (same as Swift `TourneyDocsTests`), the registration write form without `removed` reading as no removals, missing `rules` / `protocol` as null, broken documents skipped and named by `idForLog`, entries without `peerKey` / `deviceCode`, the entry write document round trip and key set, older entries without `teamAt` / `bot` / `withdrawn`, floats and extra keys, numbers are not Bools |
| `tournament/RegistrationTest.kt` | 64 | Who is counted (withdrawn, removed, other `rules` / `protocol`, other tournaments, a duplicate document picking the same winner in any order), the 33rd is over the limit: a waiting list that can withdraw, says its place in line and is promoted when a place opens, a removed phone that registers again stays out, the lobby (host gone, older than 24 h, cancelled, another version greyed "Needs update", newest first, mine kept), one entry per device (`nextEntry` keeps `registeredAt` / `teamAt`), typed team codes and the join refusals, a code's team is its creator and the next carrier in line, a counted taker always ahead of the waiting list (named in that order everywhere; fix6), a waiting-list entry's team on its phone and its host row, the fill line in both formats (0, 1, exact size, 32 and past it), a hero without a name named by its class, every host, lobby and phone line, and the host screen's words: a line for every unresolved launch state (`hostLaunchLine`), why the RAID \| PVP TOURNAMENT switch is locked (`modeLockLine`), the REMOVE question (`removeTitle`), the fixed words (`hostText`) and a row's class name ("Hero", never an id); the phone lobby's fixed words (`phoneText`) and `withHero` (no hero selected: "Pick or make a hero first.", REGISTER off; every other state keeps its line), the 2v2 team buttons (who may create, join or play solo, their words, the code field as typed, a null code keeping the team, a cleared code issued again; CREATE off while waiting), a removed member of a full team, a code held only over the 32 limit, a team split by the limit and a whole team made and left on two phones and the board (`aTeamMadeAndLeftOnThePhones`) |
| `tournament/BracketTest.kt` | 8 | Fill (counts, edges 0 / 1 / 32 / 33 / negative), the draw (not depending on the order the ids come in), advancing to the champion, the queue, a second or wrong result |
| `bot/ArenaSimTest.kt` (jvmTest) | 12 | Arena simulator: mirror near even, duels end, the table; host-run duels end with a winner; the exact-duel check (instant bots, 0 ms gap: the same duel on both engines); the reaction-model gates: phone-to-phone and host-run every class 0.40–0.60, the engines within 0.05 (about 18 s), see [Host-run vs phone-to-phone balance](#host-run-vs-phone-to-phone-balance-arenasim); phase 7: the team table, `twoVTwoKeepsEveryClassInRange` (0.40–0.60) and `noTeamCompositionDominates` (≤ 0.70) |
| `ComboTest`, `ArenaEffectsTest` (`FullCombatTest.kt`) | 6 + 6 | The four combos; Arena decks and hits |
| `PowerTest.kt` | 6 | `PowerBar` |
| `SeededRngTest.kt` | 5 | Fixed SplitMix64 sequences |
| `bot/SimHostTest.kt` (jvmTest) | 5 | Full runs end in victory or defeat, time cap, same seed same result, a Good party of 4 wins Easy |
| `WeaknessTest.kt` | 4 | Glow timing |
| `EndRaidTest.kt` | 3 | End raid |
| `HandTest` (`RaidTest.kt`), `ScalingTest.kt`, `PlayerNamesTest.kt` | 2 each | Hand cycling; HP formula; names |
| `RuneRaidRulesTest.kt` | 1 | The banner |
| `bot/BalanceGatesTest.kt` (jvmTest) | 1 | Every simulator gate (60 runs per cell) |

## Where the code differs from 01-game-design.md

| Design (01) | Code today |
| --- | --- |
| Run: lobby with Ready + 5 s countdown, 3 rooms with door votes, boss, results | The host presses "Start room"; the run is a fixed list of rooms per difficulty (Easy 2, Normal 3, Hard 4), then a boss; killing it is VICTORY, a wipe is DEFEAT. No doors, Ready, countdown or team names. |
| Each door leads into one of 4 wings | Each difficulty walks its own fixed rooms: Easy the castle (Great Hall → Chapel Crypt → Throne Room), Normal the jungle (Overgrown Trail → Ruin Crossing → Temple Courtyard → Thunderjaw's Crater), Hard the dungeon (Fungal Cavern → Crypt → Frozen Library → Lava Forge → Obsidian Throne Hall). The boss is the difficulty's `boss`. The Lich Queen and the Glacial Scholar are in the data but no difficulty uses them. |
| Boss: 600 HP, one special move (e.g. fire immunity), ~90 s | Placeholder bosses (an elite's art, drawn larger with a crown) with the charge/slam pool and one telegraphed signature; boss clocks 90 / 140 / 180 s. No immunities or two-phase bosses yet (slice 2). |
| "A run stays in the bracket it started in" | `startRoom` and `attackIfDue` use the seats right now, so the bracket can change between rooms. |
| Grunts hit every 4–6 s for 8 | Per bracket: 20–26 s (solo), 25–32 s (2), 8–12 s (3), 5–8 s (4), for 21–23; harder hits, rarer for small parties. |
| A hero at 0 HP is down for 8 s, then returns at 25 %; the run fails only if everyone is down | D&D-style unconscious with a revive window (30 / 25 / 15 s); dead for the raid if nobody saves them; lost when no connected hero is up. |
| Boss telegraphs only to the targeted phone; Interrupt only on a boss; the dive-behind catch | Elites and bosses telegraph charges and slams; the target's phone gets the full warning, a slam warns every phone, and teammates see a TARGET tag. Interrupt cancels any telegraph, once per hero per run. No dive: Guard Ally takes the hit at half. |
| Player-count scaling HP × (0.6 + 0.4 × players) | HP × (0.1 + 0.65 × players), with per-party attack intervals and ability rates (see [Party size](#party-size)). |
| Hand: deck order not stated | No shuffle: the hand is always the deck in order, cycling. |
| Arena 1v1 deck: each class its own PvP deck with exactly 4 attacks | As designed: `arenaDeck` in the balance; Warrior, Cleric and Rogue 6 cards, Mage 5. |
| Arena: 1v1 or 2v2, items, stuns, Arena scoring and leaderboard | The phone-to-phone Arena is 1v1 only (2v2 is played only in host-run tournament matches, phase 7). No items, stuns, points or leaderboard. Results are written to the `arenaMatches` document. |
| Arena: last standing, or highest HP % at time-out | As designed (`ArenaRules.result`), in per mille. |
| PvP Tournament (spec 2026-11-25): host-run bracket, registration, team codes, watching, 1v1 and 2v2 | Built through phase 7 (registration, bracket, 1v1 and 2v2 matches, watching, staff actions); records and claim codes are phase 8 ([The Tournament](#the-tournament-bracket-teams-arenaroom)). |
| Raid portrait gallery "remembers last pick"; players type a name on Join | Players make saved heroes (name, class, portrait) before joining; see [06-game-flow-and-screens.md](06-game-flow-and-screens.md). |
| Basic word filter | Present, but leetspeak substitutions are ineffective (see [Names](#names-playernames)). |
