# PvP Equal Attack Decks Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Every class gets exactly 4 attack cards in PvP (Arena), with Taunt gone, through a per-class PvP deck list in `balance/balance.json`. Raid is unchanged.

**Architecture:**
- `HeroClassDef.arenaCard` becomes `HeroClassDef.arenaDeck: List<String>`. It is the complete 1v1 deck, and `ArenaHero.deck` returns it as is.
- Three new `arenaOnly` cards, with new wire ids, go in the balance.
- Card faces read `CardText.summary`, which is shared. Both apps get their Arena hand from the shared `ArenaHero`: Android directly, Swift through `SharedArenaHero` in `RuneRaidPlayerApp.swift`. So text and decks match on both platforms with no per-app deck code.
- A headless bot-vs-bot Arena simulator checks the balance between classes.

**Tech Stack:** Kotlin Multiplatform (`:shared`), kotlinx.serialization, JVM `JavaExec` Gradle task, PixelLab via `tools/art/make_art.py`.

**Spec:** `docs/superpowers/specs/2026-11-22-pvp-equal-attack-decks-design.md`

## Global Constraints

- **Exactly 4 attack cards per class in PvP.** An attack is `CardDef.isAttack`, i.e. `target == MONSTER`.
- **PvP only.** The Raid decks (`HeroClassDef.deck`), the Raid rules and the Raid card texts stay unchanged.
- **Same on Android and iOS.** The deck lives in the shared rules (`ArenaHero.deck`), and Swift reaches it through the existing adapter.
- **The PvP decks, verbatim from the spec:**

  | Class | Deck |
  |---|---|
  | Warrior | Cleave, Shatter Strike, Flame Brand, **Shield Bash** · Shield Wall, Second Wind |
  | Cleric | Smite, Radiant Mark, Holy Nova, **Judgment** · Heal (self), Divine Shield |
  | Rogue | Backstab, Poison Dagger, Exploit, Venom Cloud · Shadowstep, Bandage |
  | Mage | Firebolt, Frost Lance, Fireball, Siphon · **Mana Shield** |

- **New cards** (all `arenaOnly`, new wire ids, in `balance/balance.json`):

  | Card | Wire id | Cost | Effect | Notes |
  |---|---|---|---|---|
  | `shield_bash` | 108 | 2 | 10 physical | |
  | `judgment` | 407 | 3 | 14 holy | |
  | `mana_shield` | 208 | 3 | `target: "self"`, `blockMs: 4000` | No element, like Shield Wall |

  - Wire ids are never reused (`CardDef.wireId`).
  - These numbers are starting points, to be tuned with bot matches.
- **Only Arena-only cards may be tuned.** Every other card is shared with the Raid, so its numbers must not change.
- **Game numbers live only in `balance/balance.json`.** Rebuild `:shared` after editing it.
- **Card art:**
  - 3 PixelLab generations. **Show the user the prompts and get approval before generating** (AGENTS.md).
  - The art entries carry `approved: false` until the user approves the images.
- **Player-facing text names players by hero name, never "P<n>".**
- **Testing:**
  - Android testing is on physical devices, not the emulator; the serials are in `.superpowers/sdd/2026-11-22-pvp-arena-look/constraints.md`.
  - Apple UI checks use scratch simulators the agent creates and deletes. Never use iPhone 17e, "Edge …", iPad Pro 13" M5, iPhone Duo or iPhone 18 Pro.
  - Finished work ends with an Android-vs-iOS Arena match on physical devices.
- **Git:** don't commit unless the user asks, and never commit secrets (`ditto.properties`, `apple/Config/Secrets.xcconfig`, `local.properties`).

## Review Focus

1. **An old phone in the same match.** Before this change, a phone could hold Taunt (106) or Fan of Knives in its hand. With the new build, `receiveHit` and `cardByWireId` must still handle any wire id, so cards from the old balance don't crash anything. Pinned by `arenaStillResolvesRetiredRaidCards` (Task 1).
2. **Mage's deck is the smallest (5 cards against hand size 4).** After cycling, the hand must always hold 4 distinct cards, and Mana Shield must come back round. Pinned by `smallestArenaDeckStillCycles` (Task 1).
3. **Mana Shield blocks exactly one hit, then expires.** It must behave exactly like Shield Wall in the Arena: one block within 4 s. Pinned by `manaShieldBlocksOneHitLikeShieldWall` (Task 1).
4. **A balance file that breaks the rule must fail to load,** not ship lopsided decks. Pinned by `validateRejectsUnequalArenaAttacks` (Task 1).
5. **Missing card art** (before the user approves the images) must show the app's normal fallback on both platforms, not crash or leave a blank card. Checked by screenshots in Task 3.

---

### Task 1: PvP decks in the balance and the shared rules

**Files:**
- Modify:
  - `balance/balance.json` (`classes[].arenaCard` → `classes[].arenaDeck`; 3 new cards);
  - `shared/src/commonMain/kotlin/com/ditto/runeraid/rules/Balance.kt` (`HeroClassDef`, `validate()`);
  - `shared/src/commonMain/kotlin/com/ditto/runeraid/rules/Arena.kt` (`ArenaHero.deck`, the KDoc).
- Test:
  - `shared/src/commonTest/kotlin/com/ditto/runeraid/rules/ArenaTest.kt`;
  - `shared/src/commonTest/kotlin/com/ditto/runeraid/rules/BalanceTest.kt`.

**Interfaces:**
- **Produces:**
  - `HeroClassDef.arenaDeck: List<String>`. It is required and is the full 1v1 deck in display order. `arenaCard` is removed; grep and update every use.
  - `ArenaHero.deck(balance: Balance, classId: String): List<String>` returns `heroClass(classId).arenaDeck`.
  - Card ids `shield_bash`, `judgment`, `mana_shield`.

- [ ] **Step 1: Write the failing tests** in `ArenaTest.kt` and `BalanceTest.kt`.

```kotlin
@Test fun everyClassHasFourArenaAttacks() {
    val b = Balance.default
    for (c in b.classes) assertEquals(4, ArenaHero.deck(b, c.id).count { b.card(it).isAttack }, c.id)
}
@Test fun arenaDecksMatchTheSpec() {
    val b = Balance.default
    assertEquals(listOf("cleave","shatter_strike","flame_brand","shield_bash","shield_wall","second_wind"), ArenaHero.deck(b,"warrior"))
    assertEquals(listOf("smite","radiant_mark","holy_nova","judgment","heal","divine_shield"), ArenaHero.deck(b,"cleric"))
    assertEquals(listOf("backstab","poison_dagger","exploit","venom_cloud","shadowstep","bandage"), ArenaHero.deck(b,"rogue"))
    assertEquals(listOf("firebolt","frost_lance","fireball","siphon","mana_shield"), ArenaHero.deck(b,"mage"))
    assertTrue(b.classes.none { "taunt" in ArenaHero.deck(b, it.id) })
}
@Test fun raidDecksUnchanged() {
    val b = Balance.default
    assertEquals(listOf("cleave","shatter_strike","shield_wall","flame_brand","guard_ally","taunt"), b.heroClass("warrior").deck)
    assertEquals(listOf("firebolt","frost_lance","fireball","blizzard","arcane_spark","mana_gift"), b.heroClass("mage").deck)
    assertEquals(listOf("smite","heal","radiant_mark","divine_shield","holy_nova","revive"), b.heroClass("cleric").deck)
    assertEquals(listOf("backstab","poison_dagger","shadowstep","exploit","fan_of_knives","venom_cloud"), b.heroClass("rogue").deck)
}
@Test fun newCardsAreArenaOnlyWithTheirNumbers() {
    val b = Balance.default
    with(b.card("shield_bash")) { assertEquals(108, wireId); assertEquals(2, cost); assertEquals(10, damage); assertEquals(Element.PHYSICAL, element); assertTrue(arenaOnly) }
    with(b.card("judgment"))    { assertEquals(407, wireId); assertEquals(3, cost); assertEquals(14, damage); assertEquals(Element.HOLY, element); assertTrue(arenaOnly) }
    with(b.card("mana_shield")) { assertEquals(208, wireId); assertEquals(3, cost); assertEquals(CardTarget.CASTER, target); assertEquals(4000L, blockMs); assertTrue(arenaOnly) }
}
@Test fun manaShieldBlocksOneHitLikeShieldWall()   // mage casts mana_shield at t; the first attack within 4 s → blocked=true, damage 0; the second → damage > 0; an attack after 4 s → not blocked
@Test fun smallestArenaDeckStillCycles()           // mage: cast each held card 10× in turn (power topped up); every Hand.held has 4 distinct ids and mana_shield is held at least once after the first full cycle
@Test fun arenaStillResolvesRetiredRaidCards()     // receiveHit(wireId of fan_of_knives) does damage as before; receiveHit(106 taunt, a non-attack) returns 0 damage without throwing
@Test fun validateRejectsUnequalArenaAttacks()     // parse balance.json with the warrior's arenaDeck missing shield_bash → IllegalArgumentException mentioning "arenaDeck"
```

  Update `BalanceTest`:
  - `assertEquals(6, b.cards.count { it.arenaOnly })`; the non-Arena count stays 24.
  - Replace the `arenaCard` assertion with `assertEquals(listOf(...cleric deck...), b.heroClass("cleric").arenaDeck)`.

- [ ] **Step 2: Run the tests and check they fail.**
  Run: `./gradlew :shared:jvmTest --tests '*ArenaTest*' --tests '*BalanceTest*'`
  Expected: FAIL. The cause is compile errors on `arenaDeck`, or unknown card `shield_bash`.

- [ ] **Step 3: Implement the data and the code.**
  - **Balance data.** Add the 3 cards to `balance/balance.json`. Replace every class's `arenaCard` with `arenaDeck`, in the exact order of the tests.
  - **`HeroClassDef` KDoc:** "The 1v1 Arena deck, complete (docs/01-game-design.md, Arena mode)."
  - **`validate()`.** For each class's `arenaDeck`, require:
    - every id exists;
    - each card is either in that class's Raid `deck` or `arenaOnly`;
    - no card is `target == ALLY` without `soloHealPct`;
    - the deck size is greater than `raid.handSize`;
    - every class has the same number of attack cards. Messages name the class and the word `arenaDeck`.
  - **Keep the existing Raid-deck checks.** The rule that a Raid deck never holds an `arenaOnly` card stays.
  - **`ArenaHero.deck`** returns `arenaDeck`. Update the class KDoc's "1v1 deck" sentence.

- [ ] **Step 4: Run the tests and check they pass, then the whole shared suite and the Raid balance gates.**
  Run: `./gradlew :shared:jvmTest` and `./gradlew :shared:simulate`
  Expected: all PASS, and 18/18 balance gates unchanged, since the Raid didn't change.

- [ ] **Step 5: Build both apps** so the embedded balance is regenerated.
  Run: `./gradlew :android:app:assembleDebug :android:net:testDebugUnitTest :android:app:testDebugUnitTest` and the AGENTS.md player simulator build.
  Expected: PASS.
  - `ArenaMockTest.yourHandIsYourClassesArenaDeck` must still pass. If it hardcodes the old deck, update it to `ArenaHero.deck`.

---

### Task 2: Headless Arena simulator and tuning

**Files:**
- Create: `shared/src/jvmMain/kotlin/com/ditto/runeraid/bot/ArenaSim.kt`.
- Modify:
  - `shared/build.gradle.kts`: a new `simulateArena` `JavaExec` task, next to `simulate`;
  - `balance/balance.json`: only the 3 new cards, and only if tuning needs it.
- Create (output): `docs/arena-sim.md`.
- Test: `shared/src/jvmTest/kotlin/com/ditto/runeraid/bot/ArenaSimTest.kt`.

**Interfaces:**
- **Consumes:** `ArenaHero`, from Task 1's decks.
- **Produces:**
  - `ArenaSim.duel(balance: Balance, a: String, b: String, seed: Long): String?` returns the winning class id, or null for a draw at the time limit. The time limit is `balance.arena` match length if one exists, otherwise 180 s.
  - `ArenaSim.table(balance, matchesPerPair: Int): Map<String, Double>` gives each class's overall win rate.

**Simulation:**
- Two `ArenaHero`s on one simulated clock, stepping 100 ms.
- Each side runs the Android `ArenaClient.autoPlayTick` policy (`ArenaClient.kt:566-577`). Port it into the sim:
  - one cast at most every 1.5 s;
  - defend below 50 % HP when not shielded;
  - otherwise hit the glowing weakness;
  - otherwise use the biggest attack once power ≥ 6.
- Attacks go straight to the other hero's `receiveHit`, and the result goes back to `recordHit`. Apply siphon and poison exactly the way the clients do. Read `ArenaClient.kt` for the call order, and don't invent rules.
- Seed the start offset and any randomness from `seed`.

- [ ] **Step 1: Write the failing tests.**
  - `mirrorMatchIsNearEven`: warrior against warrior over 200 seeds gives a win rate in 0.40–0.60 for side A.
  - `duelAlwaysEnds`: every pair over 20 seeds returns within the time limit, whether that's a winner or null.
- [ ] **Step 2: Run the tests and check they fail.** Run `./gradlew :shared:jvmTest --tests '*ArenaSimTest*'`. Expected: FAIL, because `ArenaSim` doesn't exist yet.
- [ ] **Step 3: Implement `ArenaSim` and the `simulateArena` task.** The task writes `docs/arena-sim.md` with:
  - a 4×4 win-rate matrix at 500 matches per ordered pair;
  - each class's overall win rate;
  - the median match length.
- [ ] **Step 4: Run the tests, then the sim.** Run `./gradlew :shared:jvmTest --tests '*ArenaSimTest*'` and `./gradlew :shared:simulateArena`. Expected: PASS, and `docs/arena-sim.md` is written.
- [ ] **Step 5: Tune.**
  - **Target:** every class's overall win rate is within 0.40–0.60.
  - **Allowed changes:** only `shield_bash`, `judgment` and `mana_shield` (cost, damage, blockMs). Change in small steps and rerun after each.
  - **If the target can't be reached that way:** stop at the closest result. Write in `docs/arena-sim.md` which class is out of range and which non-Arena card is driving it. Don't touch shared cards; that's the user's call.
  - **Record the final numbers** in the report.
  - **If tuning changed a number,** update the values in Task 1's `newCardsAreArenaOnlyWithTheirNumbers` test to match.

---

### Task 3: Card art prompts, docs, and the look on both apps

**Files:**
- Modify:
  - `art/cards/cards.json`: 3 items with `approved: false`;
  - `docs/01-game-design.md` (Arena mode);
  - `docs/guide/06-game-flow-and-screens.md`;
  - `.agents/skills/rune-raid-game-rules/SKILL.md`;
  - `docs/STATUS.md`.

- [ ] **Step 1: Write the 3 art entries** in the style of the existing `art/cards/cards.json` items: `id`, `name`, `element`, `frame` per element, `subject` and `seed`.

  | Id | Frame | Subject |
  |---|---|---|
  | `shield_bash` | `card_frame_steel` (physical) | A heavy iron round shield slamming forward with a burst of impact sparks and a shockwave ring |
  | `judgment` | Holy frame, matching `smite` and `radiant_mark` | A great golden sword of light plunging down from a break in dark clouds, rays of holy light |
  | `mana_shield` | `card_frame_support` | A shimmering blue-violet arcane barrier sphere with floating runes. Use the bandage item's no-people `style_override` |

  - **Do not generate.** Report the three prompts: the full style plus subject, as `make_art.py` would send them.
  - The controller shows them to the user and runs `tools/art/make_art.py cards shield_bash judgment mana_shield` only after approval. Then it runs `tools/art/gallery.py cards --open` for the user to approve, sets `approved: true`, and runs `tools/art/install_art.py`.
- [ ] **Step 2: Check the missing-art fallback** with the art not yet installed. On a physical Android phone (Pixel 6 or 10), start an Arena match as a warrior. Check that the hand shows Shield Bash with the app's normal fallback picture and the text "10 dmg", and that there's no crash and no blank card. Do the same on a scratch iPhone simulator with `RR_ARENA_MOCK=2v2` and `RR_CLASS=warrior`. Save screenshots.
- [ ] **Step 3: Docs.** Update all of these to say that each class has 4 attacks in PvP:
  - **`docs/01-game-design.md`, Arena mode:** the deck table and the reason (Taunt only reflected in PvP).
  - **Guide 06 and the game-rules skill:** `arenaDeck` replaces `arenaCard`, plus the recipe for changing a PvP deck (balance.json `arenaDeck`; the `validate()` rules; `:shared:simulateArena`).
  - **`docs/STATUS.md`:** a dated entry.

---

### Task 4: Hardware pass

- [ ] **Step 1:** Install the final build on the physical devices:
  - the Android Fold5 and Pixel 10a;
  - the iPhone 14 player;
  - the iPad host, launched with only `RR_HOST_CODE=LABX`.
- [ ] **Step 2: Play at least one Android-vs-iOS Arena match.** Use the Fold5 against the iPhone 14, the warrior on one side and the mage on the other. Check that:
  - each hand shows only the new PvP deck: no Taunt, no Fan of Knives, no Blizzard, no Arcane Spark;
  - Shield Bash and Judgment land on the other phone and do the right damage;
  - Mana Shield blocks one hit.
- [ ] **Step 3: Play one Raid run on the iPad host.** Check that the warrior still has Taunt and Guard Ally there.
- [ ] **Step 4: Restore the devices.**
  - The iPad host keeps only `RR_HOST_CODE=LABX`.
  - Remove any test switches, bot mode and test heroes.
  - Uninstall the game from the lab phones that didn't have it.
  - Report what ran where. Anything seen only on a simulator is listed as "not verified on hardware".
