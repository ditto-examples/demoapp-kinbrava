# 05 — Game rules (the shared Kotlin engine)

This page describes the rules as the code runs them today. The intended design is in [../01-game-design.md](../01-game-design.md); the differences are listed at the end.

Rules live in one place: `shared/` (Kotlin Multiplatform). Game numbers live in one file: `balance/balance.json`. The apps never compute damage, combos or results themselves.

## Module layout

| Path | What it holds |
| --- | --- |
| `shared/build.gradle.kts` | KMP targets: Android, JVM (for tests), `iosArm64`, `iosSimulatorArm64`, `macosArm64`. Apple targets build a static framework named `RRShared`. Also the `generateBalance` task. |
| `shared/src/commonMain/kotlin/com/ditto/runeraid/rules/Balance.kt` | `Balance` and its parts (`PowerBalance`, `CardDef`, `MonsterDef`, …), enums (`Element`, `MonsterTier`, `CardTarget`, `RoomKind`), `Balance.validate()`, `Balance.default`, and `CardText` |
| `…/rules/Raid.kt` | `Hand`, `CastStatus`, `CatchQuality`, `CastOutcome`, `RaidEvent`, the view types (`MonsterView`, `PlayerView`, `LootView`, `RoomView`) and `RaidRoom` |
| `…/rules/Combat.kt` | `MonsterState`, `Setup`, `Poison`, `Combo`, `Hit`, `HitResult` and `Combat` (damage, combos, poison ticks, attack delay) |
| `…/rules/Arena.kt` | `ArenaHero`, `ArenaHitOutcome`, `ArenaHeroView`, `ArenaResult`, `ArenaRules` |
| `…/rules/Power.kt` | `PowerBar` (power as a value at an anchor time plus a refill rate) |
| `…/rules/Weakness.kt` | `Weakness.at()` and `WeaknessState` (which element glows when) |
| `…/rules/Scaling.kt` | `Scaling.monsterHp()` |
| `…/rules/SeededRng.kt` | `SeededRng` (SplitMix64, same sequence on every platform) |
| `…/rules/PlayerNames.kt` | `PlayerNames` (hero name rules) |
| `…/rules/RuneRaidRules.kt` | `RuneRaidRules.VERSION` (`"0.2.0-full-combat"`) and `banner()`, the line both Apple apps print at launch to prove the bridge works |
| `shared/src/commonTest/kotlin/com/ditto/runeraid/rules/` | 94 tests in 11 files (see [Tests](#tests)) |

`shared/` has no Ditto and no UI. Its only dependency is `kotlinx-serialization-json`.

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
| `weakness` | `Weakness`, `Combat` | glow 2000 ms, dark 1500 ms, ×3 |
| `combo` | `Combat`, `RaidRoom` | window 1000 ms, Shatter ×2, Steam Burst 25, Judgment +100 % |
| `effects` | `RaidRoom`, `ArenaHero`, `Combat` | guard takes 50 %, Arena Taunt reflects 50 %, Backstab window 3000 ms, poison tick 1000 ms |
| `heal` | `RaidRoom.catchResult` | catch window 1500 ms, grace 1000 ms, perfect at accuracy ≥ 0.8; 45 / 30 / 15 % |
| `raid` | `RaidRoom` | hand 4, 3000 ms between rooms, knockdown 8000 ms, back up at 25 %, Revive 25 %, start wing `fungal_cavern`, room cycle `normal, treasure, elite` |
| `treasure` | `RaidRoom.startRoom` | monsters at 60 % HP, party heal 30 %, 1–2 loot drops |
| `arena` | `ArenaHero`, `ArenaClient` | match 180000 ms, countdown 3000 ms, hero glow 2000 / dark 2000 ms |
| `scaling` | `Scaling`, `RaidRoom` | HP × (0.6 + 0.4 × players); `brackets` per party size: monsters per room and attack interval. `bossTelegraphEveryMs` is parsed but unused (no bosses yet). |
| `scoring` | `RaidRoom.addPoints` | kill 100, elite kill 300, weakness hit 25, combo 150, clean room 200, loot 50, elite room ×150 % |
| `classes` | everywhere | 4 classes: HP for Raid and Arena, power bar name, Arena weaknesses, 6-card Raid deck, optional `arenaCard` |
| `cards` | everywhere | 27 cards (24 Raid + 3 `arenaOnly`), each with a `wireId` and effect fields |
| `loot` | `RaidRoom` | Health Potion (heal 25 %), Surge Potion (refill power) |
| `wings` | `Weakness`, `RaidRoom` | 4 wings, each with 2 weakness elements |
| `monsters` | `RaidRoom` | 16 monsters: 3 grunts (60 HP, 8 dmg) and 1 elite (150 HP, 14 dmg) per wing |

**Wire ids** are the numbers used in stream messages (`Cast.card_id`, `State.hand`, `MonsterState.id`, loot `item_id`). Ranges in use: Warrior 101–107, Mage 201–207, monsters 301–334, Cleric 401–406, Rogue 501–507, loot 601–602. Never reuse one: old phones would read it as the old card.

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
| `tauntMs` | Raid: draw the next attack. Arena: reflect part of the next hit | Taunt |
| `poisonPerTick`, `poisonMs` | Damage per tick for a duration | Poison Dagger, Venom Cloud |
| `markPct` | Next damaging hit on the target +this % | Radiant Mark |
| `partyHealPct` | Heal every standing hero on your side | Holy Nova |
| `healCatch` | Recipient catches it (heal block) | Heal |
| `soloHealPct` | Arena: heal yourself instead | Heal (30) |
| `selfHealPct` | Heal yourself | Second Wind 20, Bandage 15 |
| `siphon` | Heal yourself by the damage dealt (Arena) | Siphon |
| `powerGift` | Give a teammate power | Mana Gift (3) |
| `revive` | Get a knocked-down teammate up | Revive |
| `backstab` | ×2 if the monster's last attack hit someone else recently | Backstab |
| `alwaysWeakness` | Always a weakness hit | Exploit |
| `arenaOnly` | Only in the Arena deck | Second Wind, Siphon, Bandage |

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

### Rooms

`startRoom(nowMs, roomKind = null)`:

- Kind: `raid.roomCycle[roomIndex % size]` (normal → treasure → elite, repeating) unless one is passed.
- Bracket: `scaling.bracket(players)` for the seats right now (rescaled every room).
- Monster count: random in `monstersMin..monstersMax` of the bracket (1 player: 1; 2: 1–2; 3–4: 2–3).
- Monsters come from `wing` (always `raid.startWing` today; nothing changes it). An elite room puts the wing's first elite first, then grunts. Other rooms are random grunts.
- Each monster's HP: `Scaling.monsterHp(base, players)` = base × (0.6 + 0.4 × players), rounded half up. Treasure rooms take `treasure.hpPct` (60 %) of that.
- Each monster gets a random weakness cycle offset and a first attack time from the bracket.
- Treasure rooms: every standing hero heals `treasure.partyHealPct` (30 %), and 1–2 random loot items drop (`LootDropped` events).

`tick()` starts the next room by itself `raid.nextRoomDelayMs` (3 s) after a clear, and returns true when it did.

### Weakness

`Weakness.at(now, cycleStart, weaknesses, timing)`: each element of the wing glows for `glowMs`, goes dark for `darkMs`, then the next element. A hit with the glowing element (or any Exploit) is a weakness hit: ×`weakness.multiplier` (3). Frozen monsters keep cycling.

### Damage and combos: `Combat.resolveHit`

Damage = card damage × weakness (3) × shatter (2) × backstab (2) × (1 + mark %), plus Toxic Flare's remaining poison. Multipliers stack.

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
| `NO_TARGET` | Attack: the room is cleared or no living monster. Support: no valid hero (Ally cards never target yourself; Revive needs a downed hero; every other support card needs a standing one) |
| `NO_POWER` | Not enough power (nothing is paid) |
| `OK` | Paid, card to the bottom of the hand, effects applied |

- Attacks: `monsterIndex` picks the monster; -1 or a dead one means the first living monster. `targetsAll` hits every living monster.
- Support: `ALLY` needs `targetPlayerId`; `ALLY_OR_SELF` falls back to the caster; `CASTER` is always the caster.
- Heal (`healCatch`) doesn't heal yet. It makes a pending heal and a `CatchPrompt` event, and returns `catchId`.

### Monster attacks, defenses, knockdown

In `tick()`, each living monster attacks when `nextAttackAtMs` comes. The next delay is random in the bracket's `attackEveryMinMs..attackEveryMaxMs` (1–2 players 5–7 s, 3–4 players 4–6 s).

- A frozen monster waits until the freeze ends.
- Target: the first standing hero with an active Taunt (the taunt is used up), else a random standing hero.
- Dodge on the target: no damage, dodge used up. Else block: no damage, block used up.
- Else, if a standing guard covers the target, the guard takes `max(1, damage × 50 %)` and the guard ends. Otherwise the target takes the monster's `damage`.
- 0 HP: knocked down for `knockdownMs` (8 s). Blocks, dodges, taunts and guards are cleared, and pending heals to that hero are dropped. `tick()` brings them back at `returnHpPct` (25 %). Revive brings them back at `reviveHpPct` (25 %) at once.
- Knocked-down heroes can't cast or grab loot. A heal that resolves on them heals 0.
- The attack is recorded as `lastAttack` (for Backstab) even if dodged or blocked.
- There is no "run failed" state. The host screen shows "PARTY DOWN…" when every hero is down; monsters keep attacking and heroes get back up.

### Heal catch

1. The Cleric casts Heal on a teammate: `CatchPrompt(catchId, fromId, toId, windowMs)`.
2. The recipient's phone shows the catch bar and sends `CatchResult` with `success` and `accuracy` 0…1.
3. `catchResult()` grades it: not success → MISSED; accuracy ≥ `perfectAccuracy` (0.8) → PERFECT; else CAUGHT. Heals 45 / 30 / 15 % of max HP.
4. No answer by `windowMs + graceMs` (2.5 s) → `tick()` counts a miss (15 %). Clearing the room also resolves pending heals as misses.

The phone computes accuracy as `1 − |progress − 0.6| / 0.5` (`CatchOverlay` on Apple and Android), so the gold zone at 50–70 % of the bar is "perfect".

### Loot

`claimLoot(playerId, lootId, nowMs)`: the first claim the host receives wins. Health Potion heals 25 %; Surge Potion fills the power bar. +`scoring.loot` (50).

### Scoring

`addPoints()` multiplies every point scored in an elite room by `eliteRoomPct` (150 %).

| Event | Points |
| --- | --- |
| Grunt kill / elite kill (any cause, poison and splash included) | 100 / 300 |
| Weakness hit (per monster hit) | 25 |
| Each combo | 150 |
| Room cleared with no knockdowns in it | 200 |
| Loot grabbed | 50 |

### Events

`drainEvents()` returns everything since the last call, in order (`RaidEvent`):

`MonsterAttack`, `PoisonTick`, `Splash`, `CatchPrompt`, `Healed`, `HeroDown`, `HeroUp`, `LootDropped`, `LootClaimed`, `RoomCleared`.

The host turns them into messages (`Hurt`, `CatchPrompt`, `Healed`, …) and animations (`TableHost.handleRuleEvents`).

### View

`view(nowMs)` returns a `RoomView`: room index, kind, wing, monsters (`MonsterView`: HP, `hpPercent` rounded up so 1 HP never shows 0 %, current weakness element and glow, frozen / poisoned / marked), players (`PlayerView`: power in thousandths, hand wire ids, HP, `downMs`, blocking / dodging / guardedBy / taunting), loot, score, combos, knockdowns.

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

- **HP**: the class's `arenaHp` (Warrior 420, Mage 240, Cleric 300, Rogue 270).
- **Deck**: `ArenaHero.deck()` = the Raid deck minus `ally` cards that have no `soloHealPct` (Guard Ally, Mana Gift, Revive), plus `arenaCard`. Warrior 6, Mage 6, Cleric 5, Rogue 7 cards. Hand of 4, same `Hand` rules.
- **Weakness glow**: the hero cycles through the class's `arenaWeaknesses` with `arena.glowMs` / `arena.darkMs` (2 s / 2 s), starting when the hero is made (after the countdown). The target judges weakness at arrival: glowing element matches, or Exploit → ×3.
- **Self cards** in `prepareCast`: block, dodge, taunt (as reflect), `selfHealPct` + `soloHealPct` heals. `partyHealPct` heals the caster too (Holy Nova heals you and still hits the opponent).
- **Incoming hit** in `receiveHit`: a dodge or block stops it (dodge used first). Else damage × weakness, × (1 + mark %) (mark used up), × `multiplier` (clamped 0–3; the clients always send 1.0). An active Taunt sends `reflectPct` (50 %) back (`reflected`) and the target takes the rest. Then, if still standing, the card's mark and poison land on the target.
- **Ignored in the Arena**: freeze, shatter, Backstab's ×2, combos, Divine Shield on a teammate (it shields yourself).
- **Attacker side** in `recordHit`: totals `damageDealt` and `weaknessHits`; Siphon heals by the damage; a reflected share hurts the attacker.
- **Poison** ticks on the target in `tick()` (also run by `view`).

`ArenaRules`:

- `result(myHpPerMille, myKo, theirHpPerMille, theirKo)`: both KO → DRAW; their KO → WIN; my KO → LOSE; else the higher HP per mille wins; equal → DRAW. `ArenaHeroView.hpPerMille` is 0–1000 so ties are rare.
- `iConnect(myPeerKey, theirPeerKey)`: the smaller peer key connects and says hello first.

## Names: `PlayerNames`

- `MAX_LENGTH` = 12.
- `clean(raw)`: keeps letters, digits, spaces, `'` and `-`; trims leading spaces; collapses runs of spaces; cuts to 12. The apps call it on every keystroke.
- `problem(name)`: "Give your hero a name" if empty; "Pick a different name" if a blocked word appears in the lowercased letters. Otherwise null.
- Known gap: `problem()` filters to letters **before** its `0→o, 1→i, 3→e, 4→a, 5→s` replacements, so the replacements never apply (digits are already gone). A name like `sh1t` becomes `sht` and passes. `PlayerNamesTest` doesn't cover this.

## Card text: `CardText`

`CardText.summary(card)` builds the one-line effect on each card face from the card's fields, for example `12 dmg · freezes 2s` or `10 to all · heals party 10%`. `CardText.targetHint(card)` gives "a monster", "all monsters", "a teammate", "yourself" or "a teammate or yourself" for the hint under the hand. Every platform shows the same text. Some strings are fixed rather than read from balance: `heal 15–45%`, `take their hit at half`, `×2 from behind`. Change them if you change those numbers.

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

Exceptions: the fixed strings in `CardText` and the catch overlay label ("MISS 15% · CATCH 30% · PERFECT 45%" in `PlayerView.swift` `CatchOverlay` and the Android `CatchOverlay` in `MainActivity.kt`), and the gold zone at 0.6 (`CatchOverlay.sweet` on both).

### Add a card

1. Add it to `cards` in `balance/balance.json` with a new, never-used `wireId` in the class's range.
2. Put its id in a class `deck` (or set `arenaOnly: true` and make it a class's `arenaCard`).
3. If it only uses existing fields, you're done after a rebuild.
4. If it needs a new effect:
   - add a field with a default to `CardDef` (`Balance.kt`), and a range check in `validate()` if needed;
   - implement it in `Combat.resolveHit` and/or `RaidRoom.castAttack` / `castSupport`, and in `ArenaHero.prepareCast` / `receiveHit` if it works in the Arena;
   - add a phrase to `CardText.summary`;
   - if the phones need the field (beyond `summary`), add it to `RaidCard` in `RaidModel.swift` and to both `RaidCatalog.shared` copies; Android reads `CardDef` directly.
5. Add tests in `shared/src/commonTest` (`FullCombatTest` has examples).

### Add a monster

1. Add it to `monsters` in `balance.json`: `id`, new `wireId`, `wing`, `tier` (`grunt` or `elite`), `hp`, `damage`.
2. Only the first elite per wing is used. Grunts are picked at random.
3. Art: add a prompt to `art/monsters/monsters.json`, run `tools/art/make_art.py monsters <id>` (one PixelLab generation each; ask before batches), then `tools/art/install_art.py`, which installs `monster_<wireId>.png` into RRNet's `Monsters/` resources and Android's `assets/monsters/`. Without art, the host shows a gray box.
4. `BalanceTest` expects 3 grunts and 1 elite per wing; update it if you change that.

Note: rooms only use `raid.startWing` today, so monsters in other wings don't appear until wing selection exists.

### Add a class

1. `balance.json`: add a class (`id`, `name`, `role`, `raidHp`, `arenaHp`, `powerName`, `arenaWeaknesses`, a `deck`, optional `arenaCard`) and its cards.
2. `proto/runeraid/v1/messages.proto`: add a `HeroClass` value, then regenerate fixtures (`swift run --package-path tools/fixturegen fixturegen`).
3. Swift: `RaidClass.heroClass`, `RaidClass.id(for:)` and `powerColor` in `RaidModel.swift`; the SF Symbol fallback in `ClassIcon.symbol` (`ArenaView.swift`).
4. Android: the class ↔ `HeroClass` maps in `android/net/.../TableClient.kt` (around the `"rogue" -> HeroClass.HERO_CLASS_ROGUE` lines) and `powerColor` in `MainActivity.kt`.
5. Art: a `class_<id>` emblem icon (`ClassEmblem` on both platforms falls back without it).
6. `BalanceTest` lists the class ids; update it. Add rules tests.

## Tests

Run `./gradlew :shared:jvmTest` (JVM target, no emulator). 94 tests, all passing on 2026-11-17:

| File | Tests | Covers |
| --- | --- | --- |
| `FullCombatTest.kt` | 29 | All four classes' cards, the four combos, defenses, knockdown, heal catch, loot, scoring, Arena decks and hits |
| `CombatTest.kt` | 15 | Damage, weakness, freeze, Shatter |
| `RaidTest.kt` | 12 | `RaidRoom` seats, hand, casting, room cycle |
| `BalanceTest.kt` | 10 | Parsing, validation, content counts |
| `ArenaTest.kt` | 8 | `ArenaHero`, `ArenaRules` |
| `PowerTest.kt` | 6 | `PowerBar` |
| `SeededRngTest.kt` | 5 | Fixed SplitMix64 sequences |
| `WeaknessTest.kt` | 4 | Glow timing |
| `ScalingTest.kt` | 2 | HP formula |
| `PlayerNamesTest.kt` | 2 | Name cleaning and problems |
| `RuneRaidRulesTest.kt` | 1 | The banner |

## Where the code differs from 01-game-design.md

| Design (01) | Code today |
| --- | --- |
| Run: lobby with Ready + 5 s countdown, 3 rooms with door votes, boss, results | The host presses "Start room"; rooms then loop forever, cycling `raid.roomCycle`. No doors, boss, results screen, team names or full-clear bonus. |
| Each door leads into one of 4 wings | Every room uses `raid.startWing` (Fungal Cavern); `TableHost` sends `wing = .fungalCavern` in every `PhaseChange`. |
| "A run stays in the bracket it started in" | `startRoom` and `attackIfDue` use the seats right now, so the bracket can change between rooms. |
| Grunts hit every 4–6 s | Per bracket: 5–7 s for 1–2 players, 4–6 s for 3–4. |
| Run fails when everyone is down | No fail state; heroes get back up after 8 s. |
| Boss telegraphs, Interrupt, the dive-behind catch | Not built. Guard Ally redirects with no dive. `bossTelegraphEveryMs` is unused. |
| Hand: deck order not stated | No shuffle: the hand is always the deck in order, cycling. |
| Non-Clerics get a 7th card in the Arena | Only the Rogue has 7. Warrior and Mage lose a teammate card (Guard Ally, Mana Gift) and gain their Arena card: 6. Cleric 5. |
| Arena: 1v1 or 2v2, items, stuns, Arena scoring and leaderboard | 1v1 only. No items, stuns, points or leaderboard. Results are written to the `arenaMatches` document. |
| Arena: last standing, or highest HP % at time-out | As designed (`ArenaRules.result`), in per mille. |
| Raid portrait gallery "remembers last pick"; players type a name on Join | Players make saved heroes (name, class, portrait) before joining; see [06-game-flow-and-screens.md](06-game-flow-and-screens.md). |
| Basic word filter | Present, but leetspeak substitutions are ineffective (see [Names](#names-playernames)). |
