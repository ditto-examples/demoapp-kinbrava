# 01 — Game Design

Rune Raid is a real-time card battler with two modes. Every fast, short-lived moment in the game rides a Ditto Data Stream; everything that must last rides documents and Big Peer. The design goal is that the reason to use streams is part of the fun, not hidden plumbing.

## Goals

- Show developers, in one 5-minute session, why Data Streams exist: low latency, peer to peer, ephemeral, multi-hop.
- Show the contrast with document sync in the same app (runs, matches and the leaderboard persist and converge).
- Be replayable and competitive enough that people come back to the booth, and a prize makes sense.
- Ship to the App Store and Google Play.

## Constraints

- Data Streams are a public preview in Ditto SDK 5.2.0+, **Swift and Kotlin only**: native apps.
- No Apple TV support: the shared screen is an **iPad or Mac** running the host app.
- No cross-platform game engine; must run well on a mid-range Pixel.
- Original IP only: no Tetris, Pokémon or D&D trademarks or trade dress.
- All art is AI-generated **modern pixel art** (see 05-art-direction.md).

---

## Shared systems (both modes)

### Classes

| Class | Role | Raid HP | Arena HP | Power bar | Stun (Arena) / Interrupt (Raid) |
| --- | --- | --- | --- | --- | --- |
| Warrior | Tank | 140 | 420 | Action (orange) | Shield Bash |
| Mage | Damage | 80 | 300 | Mana (blue) | Frost Snare |
| Cleric | Support | 100 | 300 | Holy Light (gold) | Blinding Light |
| Rogue | Damage | 90 | 250 | Action (orange) | Trip Wire |

### Power bars

- Each class has its own bar name and color; mechanically they are identical: 0 to 10, start at 5, refill 1 per second.
- In code and the protocol it is one field called `power`.
- Possible later: make bars feel different (for example Warrior's Action also charges when hit, like rage). Not in v1.

### Hand

- Each class has a fixed 6-card deck (the 1v1 Arena uses its own PvP deck, below). A player holds 4 cards; a played card goes to the bottom of the deck and the next one slides in.
- Casting: drag a card onto a target and flick up. **Tap-to-target is always available** as an accessibility fallback.
- Elements: Fire (red), Ice (blue), Holy (gold), Poison (green), Physical (no color). Every element also has an icon so color is never the only cue.

### Portraits

- Players pick a **portrait from a gallery of pixel-art portraits** when joining, in both modes. The portrait is independent of class (any portrait with any class).
- Gallery: 24 portraits at launch (see 05-art-direction.md). The phone remembers the last pick.
- The portrait shows everywhere the player appears: host lineup, door-vote dots, results, Arena opponent cards, leaderboard (Arena).
- Sent as `portrait_id` in `Hello` / `ArenaHello`.

### Names

- Raid teams get a **generated team name** (adjective + noun, ~10,000 combinations, reroll only, no free text).
- Arena players get a **generated player name** the same way.
- **Raid players type their own name** on Join (decided 2026-11-17): up to 12 characters, trimmed, with a basic word filter for booth use. Team names stay generated.

### Card list (starting balance — tune in playtests)

| Class | Card | Cost | Element | Effect |
| --- | --- | --- | --- | --- |
| Warrior | Cleave | 2 | Physical | 12 damage |
| Warrior | Shatter Strike | 3 | Physical | 15 damage; shatters a frozen target |
| Warrior | Flame Brand | 4 | Fire | 20 damage |
| Warrior | Shield Wall | 3 | — | Block your next hit within 4 s |
| Warrior | Guard Ally | 2 | — | Drag onto a teammate: if they dive behind you in time, you take their next hit at half damage |
| Warrior | Taunt | 3 | — | Raid only: boss's next attack targets you (no longer in the PvP deck) |
| Mage | Firebolt | 2 | Fire | 14 damage |
| Mage | Frost Lance | 3 | Ice | 12 damage; freezes for 2 s |
| Mage | Fireball | 5 | Fire | 18 damage to all enemies |
| Mage | Blizzard | 6 | Ice | 10 damage to all; freezes all for 1 s |
| Mage | Arcane Spark | 1 | Physical | 6 damage |
| Mage | Mana Gift | 3 | — | Drag onto a teammate: +3 to their bar |
| Cleric | Smite | 2 | Holy | 12 damage |
| Cleric | Radiant Mark | 3 | Holy | 8 damage; next hit by anyone does +50% |
| Cleric | Holy Nova | 5 | Holy | 10 damage to all; heals party 10% |
| Cleric | Heal | 3 | — | Drag onto a teammate: they catch it for 30–100% heal |
| Cleric | Divine Shield | 3 | Holy | A shield of light. Tap to shield yourself, or drag onto a teammate: absorbs their next hit within 4 s (Arena: also blocks a stun) |
| Cleric | Revive | 2 | — | Raid: revive a knocked-down teammate. Arena: revive a knocked-out partner at 25% (2v2 only) |
| Rogue | Backstab | 2 | Physical | 14 damage; ×2 if the target is attacking/aiming at someone else |
| Rogue | Poison Dagger | 2 | Poison | 8 damage + 4/s for 3 s |
| Rogue | Venom Cloud | 5 | Poison | 6 damage + 3/s for 3 s to all |
| Rogue | Fan of Knives | 4 | Physical | 7 damage to all |
| Rogue | Exploit | 3 | Any | 10 damage; always counts as a weakness hit |
| Rogue | Shadowstep | 2 | — | Dodge your next hit within 4 s |
| Warrior (Arena only) | Second Wind | 3 Action | — | Heal yourself 20% |
| Mage (Arena only) | Siphon | 3 Mana | Physical | 17 damage, heal yourself the same amount |
| Warrior (Arena only) | Shield Bash | 1 | Physical | 8 damage (the Warrior's quick jab, like the Mage's Scorch) |
| Cleric (Arena only) | Judgment | 3 | Holy | 14 damage |
| Mage (Arena only) | Scorch | 1 | Fire | 8 damage |
| Mage (Arena only) | Mana Shield | 3 | — | Block your next hit within 4 s (like Shield Wall) |
| Rogue (Arena only) | Bandage | 2 Action | — | Heal yourself 15% |

---

## Raid mode (co-op, 2–4 players + host)

### Run structure (~5 minutes)

1. **Lobby (~30 s).** Host shows a join code and QR. Phones join, type a name, pick a portrait and class; any player can reroll the team name. Each phone has a **Ready** button. When every joined player is ready, the host and all phones count down **5, 4, 3, 2, 1** and the run starts. Anyone tapping Not Ready, or a new player joining, cancels the countdown (decided 2026-11-17).
2. **Room (~60 s each).** 1–3 monsters on the host. Players cast from their phones in real time until the wave is cleared.
3. **Door vote (5 s).** 2–3 doors; every player's finger hover shows live on the host. Majority wins at the timer; ties are random.
4. Rooms 2 and 3, each followed by a door vote.
5. **Boss (~90 s).** The boss belongs to the wing the team is in after room 3.
6. **Results (~20 s).** Score breakdown, badges, leaderboard rank.

Party never walks; the game moves them on rails. A hero at 0 HP is knocked down for 8 s, then returns at 25%. The run fails only if everyone is down at once; the team still posts a partial score.

### Doors

| Door | What's behind it | Score effect |
| --- | --- | --- |
| Elite | Tougher monsters, one elite | Room ×1.5 |
| Treasure | Weaker monsters, party heals 30%, loot drops | Normal (+ loot) |
| Mystery | Random: elite, treasure, or a bonus card for everyone | Varies |

Each door also leads into one of 4 wings, so two runs rarely look the same.

### Wings and monsters

| Wing | Palette | Weak to | Monsters | Elite | Boss |
| --- | --- | --- | --- | --- | --- |
| Crypt | Purple-black stone, warm candle glow | Holy, Fire | Skeleton Archer, Ghoul, Wailing Spirit | Bone Knight | The Lich Queen |
| Fungal Cavern | Bioluminescent teal and violet | Fire, Ice | Spore Toad, Mushroom Brute, Cave Moth | Mycelium Hulk | The Rot Mother |
| Frozen Library | Pale blue and white, frosted glass | Fire, Holy | Ink Wraith, Ice Elemental, Frost Golem | Frost Archivist | The Glacial Scholar |
| Lava Forge | Molten orange on near-black | Ice, Poison | Ember Imp, Slag Hound, Magma Golem | Forge Warden | The Iron Tyrant |

Each boss has one special move (for example The Iron Tyrant heats up and is immune to Fire for 5 s). Base stats before scaling: grunt 60 HP / 8 dmg, elite 150 HP / 14 dmg, boss 600 HP / 35 dmg per telegraphed hit.

### Weakness windows

- Each monster cycles through 2 weakness elements from its wing: glow 2.0 s, dark 1.5 s, next element.
- A hit with the glowing element is a **weakness hit: ×3 damage**.
- Phones mirror the glow on their mini monster strip.

### Cross-player combos (two different players, within 1.0 s)

| Combo | Trigger | Effect |
| --- | --- | --- |
| Shatter | Physical hit on a frozen monster | ×2 damage, ends the freeze |
| Steam Burst | Ice hit, then Fire hit | 25 bonus damage to all |
| Toxic Flare | Fire hit on a poisoned monster | All remaining poison lands at once |
| Judgment | Any hit on a Radiant Marked monster | Mark bonus becomes +100% |

The host judges combo timing by message arrival order, not phone clocks.

### Monster attacks and boss telegraphs

- Grunts and elites hit a random hero every 4–6 s; that phone flashes and buzzes.
- Bosses telegraph: a 3 s warning goes **only to the targeted player's phone**. Counters: Shield Wall, Divine Shield, Shadowstep, a teammate's Guard Ally (+ dive), Taunt, or an **Interrupt**.

### Catch moments (support needs two players)

- **Catch a heal:** a glowing orb flies onto the recipient's phone; swipe within 1.5 s. Perfect 45%, catch 30%, miss 15%.
- **Dive behind a guard:** when the boss targets you and a teammate plays Guard Ally on you, swipe toward your guard's portrait within 1.0 s. Made it: guard takes the hit at half damage. Missed: you take it.
- **Party lineup:** heroes stand in a front and back row on the host so the dive is visible.
- Catch moments are limited to support cards so the game doesn't become a reflex test. Every catch accepts a tap.

### Rules settled while building Full combat (2026-11-17)

- **Defensive cards last 4 s** and stop one hit: Shield Wall, Divine Shield (block), Shadowstep (dodge). Unused, they expire.
- **Guard Ally on grunts and elites** redirects the teammate's next hit within 4 s to the guard at half damage, with no dive. The dive-behind catch is for boss telegraphs (Run structure).
- **Taunt** (Raid) draws the next monster attack within 4 s, then ends. It is Raid only: the PvP decks do not hold it, since its reflect was the one effect that worked only in 1v1.
- **Radiant Mark** lasts until the next damaging hit on that monster. Judgment needs that hit from another player within 1.0 s of the mark.
- **Backstab** doubles when the monster's last attack (within 3 s) hit someone else.
- **Poison** ticks once a second for its duration; a new poison replaces the old one.
- **Heal catch:** the gold zone is at 60 % of the 1.5 s bar; accuracy 0.8 or better is perfect.
- **Knocked-down heroes** can't play cards or grab loot. A heal on them fizzles.
- **Until doors exist,** rooms cycle normal → treasure → elite (`raid.roomCycle` in `balance.json`). *Superseded by the challenge engine (below): each difficulty has a fixed run; `roomCycle` is gone.*
- **Arena 1v1 deck (equal attack decks, 2026-11-23):** each class has its own PvP deck in `balance.json` (`arenaDeck`) with **exactly 4 attacks**, so no class is short of ways to hit (the Warrior used to have Taunt as its only extra, which only mattered in PvP). Heal heals yourself 30 %. Hand of 4.

  | Class | Attacks | Other cards | Arena HP | Weaknesses |
  | --- | --- | --- | ---: | --- |
  | Warrior | Cleave, Shatter Strike, Flame Brand, Shield Bash | Shield Wall, Second Wind | 420 | ice, fire |
  | Cleric | Smite, Radiant Mark, Holy Nova, Judgment | Heal (self), Divine Shield | 300 | poison, fire |
  | Rogue | Backstab, Poison Dagger, Exploit, Venom Cloud | Shadowstep, Bandage | 250 | fire, ice |
  | Mage | Firebolt, Frost Lance, Scorch, Siphon | Mana Shield | 300 | poison, ice |

  Balance is checked by bot-vs-bot matches (`./gradlew :android:core:simulateArena`, `docs/arena-sim.md`): win rates Warrior .50, Mage .50, Cleric .55, Rogue .45. Every class has a weakness that another class can hit.

### Interrupt

- Each hero has one **Interrupt per run** (their class stun). Landing it on a boss during a telegraph cancels that attack.

### Treasure loot

- Treasure rooms drop 1–2 potions on the host. First tap on any phone wins (host judges), +50 points.

### Player-count scaling

| Setting | 2 (Duo) | 3 (Trio) | 4 (Squad) |
| --- | --- | --- | --- |
| Monster HP | ×1.4 | ×1.8 | ×2.2 |
| Monsters per room | 1–2 | 2–3 | 2–3 |
| Boss telegraph every | 7 s | 6 s | 5 s |
| Grunt attack every | 5–7 s | 4–6 s | 4–6 s |

*Superseded by the challenge engine (slice 1): grunts now attack every 20–26 s solo, 25–32 s (2), 7–11 s (3) and 3.5–6 s (4), with harder hits; the as-built table is under "Scaling, as built" below.*

Formula: HP × (0.6 + 0.4 × players). Rescales at the start of each room; a run stays in the bracket it started in. All values live in one `Balance` JSON. *As built (challenge engine): HP × (0.1 + 0.65 × players), rescaled every room; see below.*

### Raid scoring

| Event | Points |
| --- | --- |
| Monster defeated | 100 (elite 300) |
| Weakness-window hit | 25 |
| Cross-player combo | 150 |
| Room with no knockdowns | 200 |
| Boss defeated | 1,000 − 10 per second (floor 200) |
| Elite door | That room ×1.5 |
| Loot grabbed | 50 |
| Full clear | 500 |

Tie-break: faster run time. Badges: Wings discovered (x/4), Bosses defeated (x/4), Combo Master (10 combos), Flawless (no knockdowns).

---

### What changed vs this design: challenge engine, slice 1 (2026-11-19)

The balance simulator showed the Raid wasn't a challenge (every party won, mashers included), so slice 1 of the challenge engine (`docs/superpowers/specs/2026-11-18-challenge-engine-design.md`) changed the Raid. What is built: `docs/guide/05-game-rules.md`; screens: `docs/guide/06-game-flow-and-screens.md`.

- **Difficulty runs instead of doors.** The lobby vote picks a run: Easy = 2 rooms + boss (≤ 3 min), Normal = 3 rooms + boss (≈ 4–5 min), Hard = 4 rooms + boss (≈ 7–8 min), walking the wings in order (Fungal Cavern → Crypt → Frozen Library → Lava Forge). The boss is the last room's wing's; killing it is VICTORY. No doors yet; today's dungeon is the Hard content, and new Easy (vampire castle) and Normal (jungle) content is planned.
- **Telegraphs for elites and bosses, not only bosses.** Elites and bosses roll a charge (one hero) or a slam (everyone) from a pool on a timer, one telegraph per room at a time; each boss also has a signature move, lethal only on Hard. The targeted phone gets the full warning, a slam warns everyone, and teammates see a TARGET tag (cooperation over secrecy). No dive-behind catch: Guard Ally takes the hit at half.
- **Interrupt cancels any telegraph**, once per hero per run, as a button (not a class stun card).
- **Resistances and a room clock.** A hit that isn't a weakness hit does 50 %. Each room has a clock (Easy 60 s, Normal 100 s, Hard 130 s; boss rooms 90 / 140 / 180 s); when it runs out the monsters enrage (double damage, attack twice as often).
- **Scaling, as built:**

  | Heroes | Monster HP | Monsters per room | Ordinary attack every | Ability interval |
  | --- | --- | --- | --- | --- |
  | 1 | ×0.75 | 1 | 20–26 s | ×200 % |
  | 2 | ×1.4 | 2 | 25–32 s | ×130 % |
  | 3 | ×2.05 | 2 | 7–11 s | ×120 % |
  | 4 | ×2.7 | 2 | 3.5–6 s | ×75 % |

  The ability interval counts from when the last telegraph ended, and every room keeps at least `minQuietMs` (Easy 5 s, Normal 3.5 s, Hard 4 s) with no telegraph after one ends, so big moves come on a readable beat.

  HP × (0.1 + 0.65 × players), then × the difficulty (Easy 80 %, Normal 128 %, Hard 185 %).
- **Numbers, as built** (all in `balance.json`): grunts 180 HP / 15 damage (21–24 after the difficulty), elites 140–260 HP, bosses 180–400 HP; hero Raid HP warrior 360, mage 200, cleric 210, rogue 200; no ordinary (unwarned) attack, even enraged, takes more than 80 % of the smallest hero's HP (the largest is the Glacial Scholar's 160 on Hard and 150 on Normal; `AbilityTest.noOrdinaryAttackComesCloseToKnockingOutAFullHpHero`); heal catch 30 / 70 / 100 % (was 15 / 30 / 45), Revive and Health Potion 100 %, belt 4 slots, treasure rooms at full HP with 10–12 potions and a 50 % party heal, the results screen between rooms (all players CONTINUE, 10 s, or the host; power frozen, then +6), revive windows 30 / 25 / 15 s. A hero at 0 HP is unconscious (revive window), then dead for the raid (hero-death design), not "back after 8 s".
- **Scoring** as designed: boss 1,000 − 10 per second from the boss room's start (floor 200); full clear +500 = won with no hero dead.

## Arena mode (PvP, phones only)

### Format

- **1v1 or 2v2.** No free-for-all.
- No host device. Every phone is the authority for its own hero.
- 3-minute match; last player/team standing wins. At time-out, highest total HP % wins.

### How it plays

- Your weakness element glows on your own portrait (2 s on, 2 s off, cycling). Opponents see it live and hit with the matching element for ×3.
- When someone drags a card at you, your phone flashes **INCOMING!** in that card's element.
- 2v2: Heal, Guard Ally, Mana Gift, Divine Shield and Revive go straight to your partner's phone.
- Each class plays its own PvP deck (`arenaDeck`, below): 6 cards for the Warrior, Cleric and Rogue, 5 for the Mage, always exactly 4 attacks. Warrior and Rogue have an Arena-only self-heal (Second Wind, Bandage).

**2v2 as built (PvP Tournament phase 7, 2026-12-04; host-run tournament matches only).** Owner decisions 2026-12-01: partner cards are simple (no catch, no dive) and land at once on the partner; the 2v2 decks swap partner cards in and keep the same 4 attacks; you target by dragging a card onto a hero (either opponent, your partner or yourself); a tap goes to a default target.

| Class | 2v2 deck (`arena2v2Deck`) | Change from the 1v1 deck |
| --- | --- | --- |
| Warrior | Cleave, Shatter Strike, Flame Brand, Shield Bash, Shield Wall, Guard Ally | Second Wind → Guard Ally |
| Mage | Firebolt, Frost Lance, Scorch, Siphon, Mana Gift | Mana Shield → Mana Gift |
| Cleric | Smite, Radiant Mark, Holy Nova, Judgment, Heal, Divine Shield, Revive | adds Revive (7 cards) |
| Rogue | Backstab, Poison Dagger, Exploit, Venom Cloud, Shadowstep, Bandage | unchanged |

- **Heal:** onto your partner, heals them 20 % at once (2v2 number; tapped, it heals you).
- **Divine Shield** (costs 4 in 2v2): blocks the next hit on you or your partner within 4 s.
- **Guard Ally** (2): for 4 s your partner's next incoming attack hits you instead, at half damage with their weakness multiplier.
- **Mana Gift** (3): +3 to your partner's bar, capped.
- **Revive** (2): only onto a knocked-out partner; back at 25 % HP with a fresh hand and an empty bar.
- **Holy Nova and Venom Cloud** hit both opponents; Holy Nova's party heal also heals your partner.
- **Arena HP in 2v2:** Warrior 540, Mage 270 (1v1: 420 and 300); Cleric 300 and Rogue 250 as in 1v1.
- A team is out when both heroes are down. At the time limit the higher team HP share wins, then more damage dealt, else the match is replayed.
- Every class wins 0.40–0.60 in the simulator, and no team pairing above 0.70 (`docs/arena-sim.md`, "2v2"). The phone-to-phone Arena is still 1v1 only.
- **Lobby:** open matches nearby list the creator's hero name, class and match code. A match made by a phone with different rules (another balance version, so different card numbers) is greyed out with "needs update" and can't be joined; update both phones to the same build. Raid is unaffected.

### Items (first to tap)

Every 15–20 s an item drops in the middle of every screen at the same moment. First tap wins.

| Item | Effect | Weight |
| --- | --- | --- |
| Health Potion | Heal 25% | Common |
| Surge Potion | Refill your power bar | Common |
| Scroll of Fireball | One-time Fireball card | Uncommon |
| Scroll of Frost | One-time Frost Lance card | Uncommon |
| Smoke Bomb | Dodge your next 2 hits | Uncommon |
| Rage Draught | Next 3 cards ×1.5 | Rare |
| Mimic Chest | Trap: bites the grabber for 15% HP | Rare |

Who tapped first is judged without a host (details in 02-technical-architecture.md): seeded spawns, a rotating owner phone per item, clock-corrected tap times, a 150 ms claim window. Comeback help: a player under 40% HP gets a 300 ms head start.

### Stuns

| Class | Stun | Screen effect on target |
| --- | --- | --- |
| Warrior | Shield Bash | Shield slam |
| Mage | Frost Snare | Screen ices over |
| Cleric | Blinding Light | Screen whites out |
| Rogue | Trip Wire | Hand knocked askew |

- **2 charges per match** (try 1 in playtests), on a dedicated button, not a card.
- Costs 3 power. Target can't play cards, stun or tap items for **1.5 s**.
- Shield Wall, Divine Shield, Shadowstep and Smoke Bomb block a stun (the charge is still spent).
- After a stun ends, the target is immune for **6 s** (grey ring on their portrait).
- A tap the target made before the stun arrived still counts — the stun has to beat their finger.

### Arena scoring and leaderboard

- Points: win 300, KO 100, weakness hit 25.
- Arena leaderboard tab with **1v1** and **2v2** views, ranked per player by wins today, then KOs.

---

## Leaderboard and prizes

- Raid tabs: Duo, Trio, Squad. Arena tab: 1v1, 2v2. Filters: This hour, Today, Whole event.
- Each run/match belongs to an `eventId`; staff set it in booth mode (PIN).
- Prizes: top team per Raid bracket per day, optional "top score this hour". Post short official rules at the booth; check with marketing/legal.

## Open questions (game design)

- ~~Raid lobby names~~ Decided 2026-11-17: players type their own name.
- ~~Who starts a Raid run~~ Decided 2026-11-17: everyone taps Ready, then a 5-second countdown.
- ~~Cleric defense~~ Decided 2026-11-17: Divine Shield (replaces Blessing).
- Stun charges: 2 or 1?
- Does a 150 ms item claim window feel fair in near-ties?
- Combo (1.0 s) and catch windows depend on measured stream latency over BLE vs Wi-Fi.
