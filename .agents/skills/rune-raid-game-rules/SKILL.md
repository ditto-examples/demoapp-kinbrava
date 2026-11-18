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
- `Combat.kt`: `MonsterState`, `Combo`, `Combat.resolveHit` / `tickPoison`.
- `Arena.kt`: `ArenaHero` (each phone's own hero), `ArenaRules` (`result`, `iConnect`).
- `Power.kt` (`PowerBar`), `Weakness.kt`, `Scaling.kt`, `SeededRng.kt`, `PlayerNames.kt`, `RuneRaidRules.kt`.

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
   (`heal 15–45%`, `take their hit at half`, `×2 from behind`), the catch overlay label and its
   0.6 sweet spot (`CatchOverlay` in `RRNet/PlayerView.swift` and `MainActivity.kt`).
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
1. `balance.json` → `monsters`: `id`, new `wireId` (3xx), `wing`, `tier` (`grunt`/`elite`),
   `hp`, `damage`. Only the first elite per wing is used; each wing needs a grunt.
2. Art: prompt in `art/monsters/monsters.json`, `tools/art/make_art.py monsters <id>` (costs a
   PixelLab generation: ask first), `tools/art/install_art.py` → `monster_<wireId>.png` on both
   platforms. No art = gray box.
3. `BalanceTest` expects 3 grunts + 1 elite per wing.
4. Rooms only use `raid.startWing` today; other wings don't appear yet.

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

- `./gradlew :shared:jvmTest`: 94 tests, JVM only, fast. Run after any rules or balance change.
- Then `tools/build-all.sh` (Android + both Apple apps) to catch Swift adapter breaks; Kotlin API
  changes surface as Swift compile errors in the two `*App.swift` files.
- Play check: `RR_AUTOPLAY=1` / `--ez autoPlay true` (see `rune-raid-build-and-test`).

## Known gaps (don't "fix" silently; they're open work)

- No doors, boss, telegraphs, Interrupt, Ready/countdown, results, fail state; rooms loop
  `raid.roomCycle`; wing never changes.
- Arena: 1v1 only, no items/stuns; freeze, Backstab ×2 and combos do nothing 1v1.
- `PlayerNames.problem` strips digits before its leetspeak replacements, so `sh1t` passes.
