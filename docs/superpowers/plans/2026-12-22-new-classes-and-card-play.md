# Eight classes, more playable hands and clearer cards

Design and delivery plan · 22 December 2026 · `new-classes` · baseline `df466ed`

## Implementation status

The [card guide](../../guide/12-classes-and-cards.md) and balance 12 supersede the proposal values below. The playable build uses protocol 14, 103 distinct cards, 28 portraits and Kinbrava Pixel with fixed-width digits.

Balance 11 replaces the proposed Barbed Trap with Hunter’s Mark. The tutorial now offers a combo for each class and teaches the difference between a repeated hit bonus and a single-use setup.

The native draw test sampled 512 hands for each of 24 decks and played 12 randomly chosen cards per hand. Across 147,456 replacements, each deck reached a median of 10 or 11 different cards. The share costing one or two power ranged from 67.2% to 86.7%. The share costing four or more ranged from 0% to 9.6%. Mage has no four-power attack in either PvP format. These measurements describe the draw rules. The proposed paired human study remains open.

### First 12 plays in a hand-only simulation

For each original class and mode, 512 seeds selected a random affordable card every 1.5 seconds. A player without an affordable card waited for the cheapest one. This compares the hand and power rules in isolation. It assumes a valid target for each card, counts only printed power costs, and omits combat, healing, power refunds and tactical choices. Waiting time is additional time beyond the normal cadence. The fixed rotation control uses the new 12-card lists in catalog order.

| Mode | Pool and draw | Mean seen | Mean played | Extra wait | Plays at 1–2 | Plays at 4+ |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Raid | v8 rotation | 6.00 | 4.40 | 5.57 s | 69.8% | 2.3% |
| Raid | v9 rotation control | 12.00 | 10.05 | 2.08 s | 80.1% | 2.3% |
| Raid | v9 weighted | 10.04 | 8.07 | 0.25 s | 89.9% | 1.2% |
| 1v1 | v8 rotation | 5.75 | 4.69 | 4.69 s | 67.6% | 2.1% |
| 1v1 | v9 rotation control | 12.00 | 10.44 | 1.76 s | 77.9% | 2.1% |
| 1v1 | v9 weighted | 10.22 | 8.32 | 0.17 s | 88.1% | 0.9% |
| 2v2 | v8 rotation | 6.00 | 4.62 | 3.50 s | 77.8% | 2.1% |
| 2v2 | v9 rotation control | 12.00 | 10.38 | 1.75 s | 80.3% | 2.2% |
| 2v2 | v9 weighted | 10.13 | 8.27 | 0.25 s | 90.1% | 1.0% |

The larger card pool drives variety. The weighted draw sacrifices some of that variety compared with cycling through all twelve in order, while cutting the time spent waiting for power. The original four classes still play about eight different cards in their first twelve plays, up from fewer than five.

## Original design

**Recommendation.** Give every class **12 cards per mode** and keep four cards on screen. Make a quick attack a reliable choice, give each class a two-card play worth looking for, and make saving power for a big spell a decision. Fix small text first so players can actually read those choices. The class and card art is authorized. Card names, values, attack counts and thresholds below are playtest proposals.

## What players will notice

- A Druid sees a charge coming, puts Spring Rain on the tank, then casts Briar Seed. The Mage can ignite that seed, or the Druid can grow it into a Thorn Lash. The heal keeps ticking while the Druid attacks.
- A Warlock with 3 power can spend 1 on Hex, then use Soul Needle immediately, or risk waiting two seconds for Eldritch Blast. Both attacks work without Hex.
- A Ranger can fire two cheap arrows now or lay a trap and let a Warrior spring it. A Monk can keep alternating hands and feet, or bank power for one big kick.
- A player reading a small card can distinguish **5**, **6**, **8** and **B** without opening the detail view. The same holds for HP, floating numbers, names, codes and timers.

## Baseline and targets

[Balance v8](../../../balance/balance.json) contains 31 cards. Power starts at 5, caps at 10 and refills at 1 per second. [Raid](../../../cpp/rules/src/raid/RaidCombat.cpp) and [Arena](../../../cpp/rules/src/ArenaHero.cpp) move the played card to the back of a fixed order. The same opener repeats and every held card further shortens the cycle. Mage already has **no** 4+ card in PvP, so changing the price distribution alone would miss part of the feedback.

| Class | Raid today | Arena and tournament 1v1 today | Tournament 2v2 today | Proposed Raid / 1v1 / 2v2 |
| --- | ---: | ---: | ---: | ---: |
| Warrior | 6 | 6 | 6 | 12 / 12 / 12 |
| Mage | 6 | 5 | 5 | 12 / 12 / 12 |
| Cleric | 6 | 6 | 7 | 12 / 12 / 12 |
| Rogue | 6 | 6 | 6 | 12 / 12 / 12 |
| Each new class | — | — | — | 12 / 12 / 12 |

Keep every existing card in its current modes. Add **72 distinct cards** for 103 total. Each original class gets six new cards and each new class gets twelve. A class can have more than twelve cards in its collection because some existing cards are mode-specific. The proposal revises the [earlier four-attack PvP design](../specs/2026-11-22-pvp-equal-attack-decks-design.md) to **eight attacks and four utility cards** for everyone in PvP. Keep the same eight attacks in both PvP formats. Raid keeps class-specific attack counts. Give every partner ability a solo effect or a replacement in 1v1. Retain the existing power rules, hand size, Raid Interrupt and belt. No packs, unlocks or deck editor required.

## Card list for the first playtest

Each row is one new card. **All** means Raid, both kinds of 1v1 and tournament 2v2. **Solo** means Raid and both kinds of 1v1, with Revive taking Votive’s slot in 2v2. In 1v1, “friendly” always means yourself. The number in the cost column uses the class's power bar.

Damage is base damage to one enemy unless specified. “Spend” consumes a matching effect on the target for the listed bonus. Without it the base hit still lands. A ward absorbs up to the listed damage from the next direct hit within 4 seconds. Use one ward at a time. For attacks that hit all enemies, apply a primary-target effect to the selected enemy only, or the first living enemy on a tap without a selection. Values are deliberately small compared with Cleave (12 for 2) and Firebolt (14 for 2). See the timing rules below.

### Druid · nature spells and gradual healing

The Druid tends a living battlefield. Use Nature as a real element with its own glow. Spring Rain rewards anticipating damage. A Cleric still owns immediate rescue, catch timing and Revive.

| Card | Cost | Modes | Type | Effect |
| --- | ---: | --- | --- | --- |
| Briar Seed | 1 | All | Attack | 4 nature. Plant Seed. |
| Sun Fleck | 1 | All | Attack | 6 fire. Spend Seed for +3. |
| Thorn Lash | 2 | All | Attack | 10 nature. Spend Seed for +6. |
| Root Spike | 2 | All | Attack | 8 nature. Plant Seed. |
| Spore Puff | 1 | All | Attack | 3 nature to each enemy. Plant Seed on the primary target. |
| Vine Whip | 2 | All | Attack | 9 nature. Spend Snare for +6 or Seed for +4. |
| Moon Shard | 3 | All | Attack | 15 ice. A second way to start a Raid Steam Burst. |
| Wildwood | 4 | All | Attack | 13 nature to every enemy. Spend Seed for +5 on each seeded target. |
| Spring Rain | 2 | All | Utility | Heal one friendly hero for 3% of max HP each second for 4 seconds. |
| Oakskin | 2 | All | Utility | Give one friendly hero a 10-point ward. |
| Hare Form | 2 | All | Utility | Dodge the next hit within 2 seconds. |
| Grove Song | 3 | All | Utility | All standing allies including you heal 2% each second for 3 seconds. In 1v1, heal yourself for 2% each second for 6 seconds. |

### Warlock · curses and a signature blast

Hex changes the value of the next spell. Show Eldritch Blast as three converging violet beams with one damage number. The player still gets a substantial hit if the curse expires.

| Card | Cost | Modes | Type | Effect |
| --- | ---: | --- | --- | --- |
| Hex | 1 | All | Attack | 3 shadow. Curse the target. |
| Cinder | 1 | All | Attack | 6 fire. |
| Soul Needle | 2 | All | Attack | 10 shadow. Spend Curse for +5. |
| Ash Sigil | 2 | All | Attack | 8 fire. Curse the target. |
| Imp Sting | 1 | All | Attack | 5 shadow. Spend Curse for +3. |
| Fell Sparks | 2 | All | Attack | 6 fire to each enemy. Curse the primary target. |
| Life Thread | 3 | All | Attack | 12 shadow. Siphon actual direct damage dealt. |
| Eldritch Blast | 4 | All | Attack | 21 shadow. Spend Curse for +9. One block, one weakness check, one hit. |
| Veil | 2 | All | Utility | Give yourself a 10-point ward. |
| Imp Pact | 1 | All | Utility | Pay 5% max HP to gain 2 power after paying the cost. Refuse a lethal payment. |
| Dark Mirror | 3 | All | Utility | Reflect half the next direct hit within 3 seconds. |
| Soul Tether | 2 | All | Utility | Give a partner 2 power and a 5-point ward. In 1v1, clear poison from yourself and gain a 7-point ward. |

### Ranger · bow shots and traps

A trap attaches to a target. The player chooses when to spring it, even on a screen with no movement controls. Tripwire provides a second, defensive trap.

| Card | Cost | Modes | Type | Effect |
| --- | ---: | --- | --- | --- |
| Quick Shot | 1 | All | Attack | 6 physical. Spend Snare for +3. |
| Snare Arrow | 1 | All | Attack | 4 physical. Set Snare. |
| Split Shaft | 2 | All | Attack | 7 physical to each enemy. |
| Barbed Trap | 2 | All | Attack | 8 poison. Set Snare. |
| Flint Arrow | 1 | All | Attack | 5 fire. Spend Seed for +4 or Snare for +3. |
| Frost Net | 2 | All | Attack | 6 ice to each enemy. Set Snare on the primary target. |
| Ember Arrow | 3 | All | Attack | 15 fire. Spend Snare for +6. |
| Long Shot | 4 | All | Attack | 21 physical. Spend Snare for +8. |
| Tripwire | 2 | All | Utility | Protect yourself for 4 seconds. Redirect up to 6 damage from the next direct hit back to its source. |
| Sidestep | 2 | All | Utility | Dodge the next hit within 2 seconds. |
| Field Wrap | 3 | All | Utility | Recover 10% of your max HP. |
| Cover Trail | 2 | All | Utility | Give a partner a 12-point ward. In 1v1, give yourself an 8-point ward. |

### Monk · alternating palms and kicks

Chi is the name on the power bar. Alternating techniques is the rhythm. A three-card sequence costs only 4 Chi. Jab → Low Kick → Palm Strike deals 4 + 8 + 15 before other modifiers.

| Card | Cost | Modes | Type | Effect |
| --- | ---: | --- | --- | --- |
| Jab | 1 | All | Attack | 4 physical. Set Palm. |
| Low Kick | 1 | All | Attack | 5 physical. Spend Palm for +3. Set Kick. |
| Palm Strike | 2 | All | Attack | 10 physical. Spend Kick for +5. Set Palm. |
| Ember Heel | 2 | All | Attack | 10 fire. Spend Palm for +5. Set Kick. |
| Tiger Palm | 1 | All | Attack | 4 physical. Spend Kick for +3. Set Palm. |
| Hook Kick | 2 | All | Attack | 9 physical. Spend Open for +6 or Palm for +4. Set Kick. |
| Crane Sweep | 3 | All | Attack | 9 physical to each enemy. Set Kick on each. |
| Sky Kick | 4 | All | Attack | 20 physical. Spend Palm for +9. |
| Soft Guard | 1 | All | Utility | Give yourself a 5-point ward. |
| Still Breath | 2 | All | Utility | Recover 7% of your max HP. |
| Flow Step | 2 | All | Utility | Dodge the next hit within 2 seconds. |
| Catch Blow | 2 | All | Utility | Guard a teammate for 3 seconds using Guard Ally. In 1v1, reflect half the next direct hit within 2 seconds. |

### Six more cards for every original class

Append the rows to each current deck for the indicated modes. Also bring the Mage’s existing **Arcane Spark** (1 power, 6 physical) into both PvP decks. This fills the extra slot in the Mage’s shorter starting decks and reuses its art. Each class gets a cheap setup and a cheap follow-up in **every** mode. Keep Raid's team combos and each class's current signature cards.

| Card | Cost | Modes | Type | Effect |
| --- | ---: | --- | --- | --- |
| Warrior · Pommel Tap | 1 | All | Attack | 4 physical. Open the target's guard. |
| Warrior · Riposte | 2 | All | Attack | 10 physical. Spend Open for +6 or Snare for +4. |
| Warrior · Shield Edge | 1 | All | Attack | 5 physical. Spend Open for +3. |
| Warrior · Wide Swing | 2 | All | Attack | 6 physical to each enemy. Set Open on the primary target. |
| Warrior · Brace | 1 | All | Utility | Give yourself a 5-point ward. |
| Warrior · Rally | 3 | All | Utility | Give each standing hero on your side a 6-point ward. In 1v1, gain a 14-point ward. |
| Mage · Kindle | 1 | All | Attack | 4 fire. Set Ember. |
| Mage · Flash Frost | 2 | All | Attack | 10 ice. Spend Ember for +6. No freeze. |
| Mage · Coal Spray | 2 | All | Attack | 6 fire to each enemy. Set Ember on the primary target. |
| Mage · Ice Shell | 2 | All | Utility | Give yourself a 9-point ward. |
| Mage · Blink | 2 | All | Utility | Dodge the next hit within 2 seconds. |
| Mage · Glass Ward | 1 | All | Utility | Reflect half of the next direct hit within 1 second. |
| Cleric · Toll | 1 | All | Attack | 4 holy. Set Echo. |
| Cleric · Chime | 2 | All | Attack | 10 holy. Spend Echo for +6. |
| Cleric · Bell Spark | 1 | All | Attack | 5 holy. Spend Curse for +4 or Echo for +3. |
| Cleric · Cleanse | 2 | All | Utility | Clear poison from a friendly hero and give them a 7-point ward. |
| Cleric · Votive | 1 | Solo | Utility | Give yourself a 5-point ward, doubled below half HP. Revive fills this slot in 2v2. |
| Cleric · Dawn Ray | 2 | All | Attack | 11 fire. Spend Echo for +4. |
| Rogue · Nick | 1 | All | Attack | 4 physical. Open the target's guard. |
| Rogue · Twist | 2 | All | Attack | 10 poison. Spend Open for +6. |
| Rogue · Trip Cut | 2 | All | Attack | 8 physical. Set Snare. |
| Rogue · Parry | 2 | All | Utility | Reflect half the next direct hit within 2 seconds. |
| Rogue · Smoke Veil | 1 | All | Utility | Clear poison from yourself and gain a 3-point ward. |
| Rogue · Pinprick | 1 | All | Attack | 5 poison. Spend Open for +3. |

For example, a Warrior can set Open for a Rogue's Twist. A Rogue can return the favor with Nick before Riposte. Let existing **Firebolt** spend Seed for +4, **Cleave** spend Snare for +4 and **Smite** spend Echo for +3. Apply those bonuses only when the setup is present. When two bonuses are listed, spend the first available one. For example, Riposte prefers Open and otherwise spends Snare for +4. Keep Radiant Mark independent so a cheap Echo never overwrites it.

## Draw rules and first experiment

Use the card's **effective** cost after mode overrides. A quick attack costs 1 or 2. Each proposed deck has at least five. Apply these rules in shared C++.

1. Deal one quick attack, then another 1–2 power card, then two weighted draws. Never show duplicate IDs or more than one 4+ card. Choose within each eligible pool with relative weights **4 for cost 1–2, 2 for cost 3, 1 for cost 4+** per card.
2. After a successful card play, keep the other three and exclude the card just played. If no quick attack remains, draw one. Otherwise use the weights and cap above. Failed casts, potions and Interrupt never advance the draw. Validate that every legal hand has a refill.
3. If no 4+ card has appeared, prioritize one on refill 10 or the next eligible refill. Keeping a quick attack takes precedence. Count the opener as an appearance. Do this once per run or match, skip it in decks with no 4+ card and carry the hand across Raid rooms. A player holding a big spell can still cycle the other slots.
4. Use a separate seeded draw sequence per seat. Keep monster, loot and bot randomness independent. Define a stable seed derivation and catalog order, use the project's SplitMix64, and test identical sequences on all platforms. For peer Arena, derive the draw seed from the shared match ID and stable player ID in both hero and witness. A reconnect must restore hand, draw position and first-big-card flag. Script tutorial deals separately.

**Desk check using the proposed lists.** All 24 decks contain 12 distinct cards each. All 16 PvP decks have eight attacks, with identical attack IDs between each class's 1v1 and 2v2 decks. I tested the weights in a temporary Python model using seed 1222, 1,000 trials per deck per variant, four opening cards and 12 uniformly random slot replacements. I included the 2v2 Divine Shield cost increase. Ranges below are across deck averages.

| Draw variant | 1–2 power share of refills | Highest 4+ share | Distinct cards seen including opener | Warlock sees Blast by refill 12 |
| --- | ---: | ---: | ---: | ---: |
| 6 / 3 / 1 | 70.7–92.4% | 5.4% | 9.6–10.2 | 30.1–32.0% |
| 4 / 2 / 1 | 70.1–91.3% | 7.1% | 9.8–10.2 | 40.0–44.2% |
| **4 / 2 / 1 with first-big-card priority** | **67.0–86.5%** | **9.5%** | **10.0–10.6** | **99.8–99.9%** |

The first-big-card rule makes Eldritch Blast available in nearly every 12-refill trial while keeping expensive cards below one in ten refills on average in every deck. This measures exposure only. It ignores power, targets, blocked casts, duration, player choices and cards held for emergencies. A Cleric cannot freely cycle Revive. With 12 cards, check time to first Heal or Revive and how often a setup expires before a matching card appears. Test real bots holding support cards and humans saving a finisher. Watch especially for a hand clogged by three situational cards. If necessary, test a limit of one ally-only card in hand before introducing a manual discard.

## Resolving effects consistently

- **Setup and payoff.** Give the target one timed entry per keyword, shared by the attacking side. Refresh the same keyword, never stack it. Try 6 seconds, enough to rebuild power for Blast. Display a matching symbol and short verb on both cards, with a timer on the affected target. For Monk, Palm and Kick replace each other. Consume before setting the next entry. A hit at the exact expiry misses the bonus. Guard redirects to the actual defender. A blocked or dodged hit neither sets nor spends. Clear on target knockout, room end or match reset.
- **Damage order.** Resolve normal damage including the current weakness, mark and existing Raid combo math. Then add at most one flat bonus per target before ward, reflection and HP loss. Never multiply the bonus. Periodic ticks, splash and reflected damage cannot start chains. One attack can spend an entry only once per struck target. Credit actual damage to the finisher. Keep the four existing one-second Raid team combos and scoring intact. Track new chains separately for playtests to avoid inflating leaderboards.
- **Regeneration.** First tick at +1 second, never on cast. At 200 max HP, Spring Rain restores 6 at seconds 1, 2, 3 and 4, up to 24. Round down per tick, minimum 1, cap at missing HP. A hero can have one regeneration effect. Keep the stronger rate and its caster until expiry. A stronger incoming effect replaces the weaker one. Equal strength refreshes duration and changes credit to the latest caster without moving the next tick. Skip weaker applications and refuse a cast that would affect nobody. No catch, overheal, revive or save credit. Count only actual healing. A full-HP hero can be protected ahead of damage.
- **Time and cleanup.** Resolve due ticks in timestamp order before a cast, damage before healing on ties. Stop on down, death, room clear or match end. A tick cannot lift a downed hero. Follow existing pause and away rules. Catch up missed ticks exactly once. Show remaining ticks to both caster and recipient. Test double Druid, poison racing a heal, and a replayed knockout.
- **Defenses and payments.** Full block or dodge fires first. A ward can reduce a hit to zero. Tripwire or an active reflect effect then returns at most the remaining damage and expires. A return cannot reflect again. Attribute a reflected kill and check simultaneous knockouts. Imp Pact must produce a net power gain after the cap and leave at least 1 HP. Refuse invalid payments before spending or drawing.

## Readability and art

**Ship the type change independently.** Pixelify Sans is bundled in [art/fonts](../../../art/fonts). Code screens already use monospaced text in places because of similar glyphs. Keep the pixel face on large headings and compare the current rendering with a bundled high-legibility face such as Atkinson Hyperlegible for small labels, card names and rules, plus tabular figures for live values. Verify the candidate's license, glyph coverage, tabular support and actual rendering before adoption. Preserve the existing code font wherever it tests better.

- [ ] Capture the same small hand and duel on iPhone 14, Pixel 6a, Pixel 10a and closed Fold5, portrait and landscape. Include cost gems, HP and power, names, damage pops, timers, results, bracket and claim screens. Check the iPad from across the table and desktop at minimum window size.
- [ ] Test randomized strings including `568`, `685`, `B8B`, `8B6`, `56/68`, `+58` and real card labels over light and dark scenes. Compare a 5 with a flat top, a 6 with an open upper stroke, an 8 with two clear counters and a B with a straight spine. Remove heavy outlines that fill the holes. Enlarge the gem or shorten the copy before shrinking text.
- [ ] Counterbalance old and candidate screens for at least 10 readers. Record first-read errors and time separately for each glyph at normal viewing distance. Aim for ≥98% correct overall, ≥95% per glyph and no clipping at supported text scales. Recheck with VoiceOver, TalkBack, reduced motion and color removed. Do not rely on color alone for combos.
- [ ] Route small text through common type roles. Cover SwiftUI and SpriteKit including the booth, Cocos `PlayingCard.cpp`, `PlayerWidgets`, `RaidFightHeader` and `ArenaShellScene`, plus MonoGame `DesktopGame.cs` and font loading. Package fonts and notices via [install_art.py](../../../tools/art/install_art.py) and the desktop asset build. Test assets and fallbacks in release builds.

**Approved production list.** Budget 72 new card pictures, 4 class icons and 4 new selectable portraits, **80 first-pass images**. Reuse existing pictures for existing cards in every mode. The portrait gallery stays independent of class. Add IDs 25–28 after checking all 24-item limits, including Cocos launch arguments, profile validation and selectors. Render simple combo badges with shared shapes. Reuse frames initially with distinct leaf and crescent symbols for Nature and Shadow. Explicitly map these frames everywhere, including the tutorial.

| Class | Portrait and icon direction | Distinguish at card size |
| --- | --- | --- |
| Druid | Moss cloak, antler-shaped branch clasp, sprouting acorn | Downward rain beads for healing, hooked thorns for attack |
| Warlock | Ink robes, cracked violet seal | Hex is a closed ring, Blast is three beams |
| Ranger | Amber hood, bent bow and fletching | Arrows travel diagonally, traps sit low and open |
| Monk | Saffron wraps, knotted hand wraps | Open palm, heel and sweeping arc use different silhouettes |

- [x] After names and effects survive a playable test, add original subjects to `art/{cards,icons,portraits}` manifests. Use the existing palette and PixelLab pipeline. No borrowed characters, franchise symbols, text or numbers baked into art.
- [x] Review a small first batch at the actual ~62 × 52 pt picture window. Run `tools/art/make_art.py <set> <ids>`, review via `tools/art/gallery.py <set> --open`, then install through `tools/art/install_art.py`. Check every balance ID against Apple, Cocos and desktop assets. Track retries separately.

## Delivery sequence

### 1 · Measure the current game and fix readability

- [ ] Record a fresh v8 baseline for fixed seeds and current hardware. Measure distinct cards seen and played in the first 12 successful casts, time waiting for power, time without an affordable attack, expensive cards held, share of casts by card and Raid combo frequency. Use local test logs without player names.
- [ ] Run the type comparison above, ship the readable treatment and retain before/after screenshots as test fixtures. Test it again with the longest proposed strings.

### 2 · Prove the mechanics before producing the full set

- [ ] Build a headless test with Warrior, Mage, Druid and Warlock using temporary catalog data. Compare fixed rotation against weighted draws with identical deck contents. Try Seed → Firebolt, Hex → Soul Needle versus saving for Blast, and Spring Rain before a hit. Include a bad opening, a missed window and a partner taking the payoff.
- [x] Extend [catalog validation](../../../cpp/rules/src/catalog/Validation.cpp), factories, card summaries, C ABI and typed bindings. Keep all costs, weights, durations, stats and effect fields in `balance/balance.json` for production. Check unique IDs, legal targets, eligible refills, 12 distinct cards in every production deck, eight matching attacks per class across PvP formats, setup/payoff reachability and every weakness being hittable. Keep scenario-specific test catalogs usable.
- [x] Implement shared draw, status and tick logic in `cpp/rules`. Integrate Raid seats, combat, views and results, then `ArenaHero.cpp`, `ArenaRoom.cpp` and `ArenaWitness.cpp`. Use one resolution order across engines. Cover the 2v2 partner payment path, per-target area attacks, guard, restart, revive, reconnect, timeout and late hit replay. Require deterministic replay of every accepted and refused cast.

### 3 · Integrate all eight classes and every mode together

- [x] Enter the full card matrix. Preserve existing IDs. Allocate unused card IDs after checking historical reservations, loot, abilities and Interrupt 900. Start new classes at comparable roles' HP and tune from results. Try Druid Mana (fire/poison weaknesses), Warlock Mana (holy/ice), Ranger Action (nature/fire) and Monk Chi (shadow/ice). Add Nature and Shadow to selected monster and wing rotations. Audit weakness opportunities across all runs, including Ditto Office, so new elements have useful targets without starving existing classes.
- [ ] In [messages.proto](../../../proto/runeraid/v1/messages.proto), append four HeroClass and two Element values. Carry necessary effect, source, timer and payoff state in Raid, Arena and tournament snapshots and hit events. Keep private hands private. Follow the project's networking and Ditto skills when implementing. Bump protocol 13 and balance version 8 for the incompatible release, regenerate fixtures with `swift run --package-path tools/fixturegen fixturegen` and update compatibility tests. Verify older peers see an update message and never silently map a new class to Warrior. Test persisted heroes, historical results, claims and tournament registration across versions.
- [ ] Update Swift and Kotlin mappings together, JNI and MonoGame bindings, class colors and icons, hero creation, bot selection, join screens, spellbooks, combat, booth, watch mode and rankings. Replace fixed rosters including `DesktopGame.cs` and `ArenaSimTest.kt`. Keep four seats separate from eight available classes. Check layout and navigation to the last class on narrow screens.
- [ ] Update [Tutorial.cpp](../../../cpp/rules/src/catalog/Tutorial.cpp), practice deals and class tips. Show a short card hint such as “Hexed? +9” with exact timing and full mode-specific rules in the guide. Highlight legal follow-ups while aiming. Teach one successful chain and one defensive response. Keep current scripted Heal, Mana Shield and Interrupt lessons solvable.
- [ ] Complete the approved art list. Map new elements and outcomes in `cpp/fx` and `cpp/sfx`. Verify effect words, sounds and reduced motion. Avoid a separate loud cue for every heal tick. Update guides 03–07 and 11, relevant skills and status when behavior ships.

### 4 · Balance and playtest

- [ ] Teach Raid and Arena bots to recognize active effects, hold power when a payoff is reachable, avoid wasting heals and target partners. Compare with cheap-card spamming and a strategy that always waits for a big card. Include duplicate-class parties and parties with no Cleric. Preserve existing Raid difficulty, timing, Masher and Ditto Office gates.
- [x] Run all 64 ordered 1v1 matchups in peer and host engines and all 36 unordered 2v2 compositions including doubles, varying seat order. Keep each class at 40–60% in each PvP format, peer versus host difference ≤5 percentage points and no 2v2 composition above 70%. Inspect extreme individual matchups, draw rates, repeat healing stalls and first-player advantage even when averages pass.
- [ ] Run a paired playtest with at least 10 people, including returning testers. Alternate old/new order and use the same original class first, then try a new one. Include Raid, peer Arena and tournament partner play. Check whether players can explain a setup, intentionally finish one without coaching and distinguish regeneration from rescue. Target at least 8 of 10 completing a deliberate combo and preferring the new hand variety.
- [x] For each deck, target a median of at least 9 distinct cards seen by refill 12, at least half of replacements costing 1–2 and at most 15% costing 4+. Require four distinct cards in every hand and at least one quick attack. Compare wait time and actual cards **played** with baseline. If variety rises only on paper, adjust the overused cards or weights and repeat before release.

### 5 · Release checks

- [ ] Run focused native rules, balance, draw, bot, tutorial, witness, fixture, accessibility and rendering tests. Bootstrap the renderer before standalone Android commands. Verify Apple scene tests, MonoGame checks and Android effects performance in both Game Modes.
- [x] Run `tools/build-all.sh` (16 passes), then `./gradlew :android:core:simulate` and `./gradlew :android:core:simulateArena`. Keep generated reports and review the hand-written tuning notes.
- [ ] Install final builds on the physical iPad host, iPhone 14, Fold5, Pixel 10a and affected lab devices including Pixel 6a. Play a mixed-platform Raid, peer duel and hosted 1v1 and 2v2 with a spectator. Check real touch, tiny text, reconnect and timer alignment. Smoke-test desktop hosting and playing. Report hardware gaps, restore profiles and leave the iPad running with only `RR_HOST_CODE=LABX`.
