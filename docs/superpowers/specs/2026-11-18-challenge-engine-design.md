# Challenge engine, slice 1: telegraphs, bosses, difficulty runs

Status: approved by the user (2026-11-18). Follows `2026-11-18-demo-bots-design.md`; the problem it
answers is in `docs/balance-sim.md`.

## Why

The balance simulator showed the Raid isn't a challenge: parties of 2–4 win the 6-room raid 100 % of the
time at every skill and difficulty, including a bot that just plays the first affordable card at the
first monster. Monsters hit for 8 every 5–7 s against 80–140 HP, rooms die in 12–16 s on raw damage, and
difficulty only changes the revive window. The user wants a Raid that rewards **reading the room and
cooperating**, not mashing, and stays short.

## The program (three projects, this doc is the first)

1. **Challenge engine** (this doc, in two slices; slice 1 here). Built and tuned against today's dungeon
   content, which becomes **Hard** mode.
2. **Easy content: a vampire castle** (our own gothic castle and lord; no "Strahd", "Ravenloft" or
   "Barovia"): one new background per room, new monsters (vampires, werewolves, skeletons, ghouls,
   ghosts, zombies, bats), a boss in the throne room.
3. **Normal content: a jungle**: new backgrounds per room, animals and dinosaurs, a boss.

Hard = today's dungeon (4 wings, 16 monsters) with harder numbers and a new boss. **Every piece of
generated art is shown to the user (gallery) and approved before it is installed** (bad AI art in the
past).

## Decided by the user

- A run is **rooms then a boss**. Easy: 2 rooms + boss in **≤ 3 minutes**. Normal: one or two more rooms
  and harder monsters, **about 5 minutes**. Hard: more rooms again, hardest numbers, **7–8 minutes**,
  with "counter this or you go down" moments.
- Big monster moves are **telegraphed** and on a **timer** ("once every X seconds"), so they can be
  warned about and don't happen all the time.
- Abilities come from a **pool, picked at random**, so a team can't learn one move and be safe.
- Core monster damage goes up; player base HP and player damage can be retuned.
- Fights must not drag; extra time on harder modes comes from more rooms plus tougher monsters, not
  only from more HP.
- Build order: **Option A, a vertical slice first** (this doc), then the rest of the engine, then the
  castle and jungle content. Art for the castle starts now in parallel (approval only, not installed).

## Goals (slice 1)

- **Difficulty profiles** (`balance.json`): per difficulty, rooms before the boss (Easy 2, Normal 3,
  Hard 4), monster HP and damage multipliers, how often abilities fire, the telegraph wind-up, the room
  clock, the revive window (today's `reviveWindowMs`), and whether signature moves are lethal.
- **Run structure:** rooms (today's normal → treasure → elite cycle) then a **boss room**; killing the
  boss **wins the raid** (new outcome VICTORY, results on every screen, scoring per the design:
  boss 1,000 − 10 per second, floor 200; full clear +500). Each room has its own background: on today's
  content the run walks through the 4 wings in order (Fungal Cavern, Crypt, Frozen Library, Lava
  Forge), each room using that wing's monsters, background and weaknesses.
- **Resistances:** a hit that isn't a weakness hit does `resistPct` (start 50 %) damage. Weakness hits
  stay ×3; Exploit still always counts as weak. Combos are unchanged.
- **Room clock:** each room has a clock (per difficulty, e.g. Easy 45 s, boss 75 s); when it runs out the
  monsters **enrage** (damage ×2, attack twice as often) until the room is cleared. Shown on host and phones.
- **Abilities (two pool kinds + boss signatures):**
  - **Charge-up:** the monster winds up for `windupMs` on one hero (shown), then hits hard. Counters:
    the target's block (Shield Wall, Divine Shield) or dodge (Shadowstep) absorbs it; Guard Ally on the
    target makes the guard take it at half; an active Taunt redirects it to the taunter; **freezing**
    the monster pauses the wind-up; an **Interrupt** cancels it.
  - **Party slam:** wind-up, then every standing hero takes damage. Counters: each hero's own block or
    dodge; Holy Nova / heals after; freeze pauses; Interrupt cancels.
  - **Boss signature:** each boss has one signature move, built from the same kinds with its own bigger
    numbers and name. On Hard it is **lethal**: damage ≥ the target's max HP, so only a counter saves
    them (then the normal knockdown and revive window apply; nobody dies instantly).
- **Ability timer:** each monster with abilities rolls one from its pool every `abilityEveryMs`
  (difficulty) after an initial delay; **at most one telegraph is active in a room at a time** (readable).
  Grunts in early rooms may have none (Easy room 1 teaches); elites carry the pool; the boss alternates
  its signature with a pool roll. Which monsters get which abilities is data.
- **Interrupt:** one per hero per run. Phones show an INTERRUPT button while a telegraph is active and
  it's unused; it cancels the telegraphed ability (any monster). Sent as a Cast with a reserved
  Interrupt wire id (the proto's Cast comment already allows a class stun id).
- **Telegraph display:**
  - Host: over the monster, the ability name, a countdown ring, and the target's portrait/name (or
    "ALL").
  - Targeted phone: a full-width warning (ability, countdown, the counters it accepts, e.g.
    "SHIELD · DODGE · GUARD · INTERRUPT"), plus a buzz. Party slam warns every phone.
  - Other phones: a small warning tag on the targeted teammate's party card, so a teammate can Guard,
    Taunt or shield them. (The original design sent it only to the target; the user chose cooperation.)
- **Boss:** a bigger monster with more HP, its signature, and the pool. Slice 1 uses **placeholder art**
  (an existing elite drawn larger with a crown/tint) until the user approves real boss art.
- **Messages** (`messages.proto`, protocol version bump to 3): per monster in `State` the active ability
  (wire id), ms until it lands, its target slot (+1; 0 = all) and a boss flag; in `State` the room
  clock (ms left, enraged) and whether your Interrupt is still unused; `RoomKind` BOSS; `RaidOutcome`
  VICTORY; `PhaseChange` carries the wing and the run's room count. Fixtures and both message tests.
- **Bots counter what they see:** a telegraph on me → shield/dodge if I have it, else Interrupt if it's
  lethal or a boss signature; on a teammate → Guard Ally / Divine Shield / Taunt; any telegraph → freeze
  it if I can; party slam → shield myself. Skill levels: Casual reacts late and misses some, Expert
  almost always counters. Masher ignores telegraphs (the baseline).
- **Simulator gates** (slice 1 targets, tuned with `./gradlew :shared:simulate`, per difficulty and party
  of 1–4): Easy run ≤ 3 min with Good ≥ 90 % and Masher ≤ 50 %; Normal about 5 min with Good ≥ 85 % and
  Masher ≤ 25 %; Hard 7–8 min with Expert ≥ 80 %, Good ≥ 60 %, Masher about 0 %. The report gains run
  time and per-ability counter rates.

## Non-goals (slice 1)

- New art (castle, jungle, real boss art): separate projects; generated now only for approval.
- The rest of the ability pool (hunts the weakest, thorns, elemental shell, regenerate, summon), elite
  affixes, two-phase bosses: slice 2.
- Door votes, Silence/hex (takes control away from a player; bad in demos), leaderboards.
- Arena changes.

## Anti-goals

- A reflex test: telegraphs give seconds, not milliseconds; every counter is a normal card or one button.
- Fights that drag: harder modes add rooms; a single fight stays roughly 45–75 s.
- Deaths with no warning: every big hit is telegraphed; lethal only on Hard and only for signatures.
- Bots that stand in telegraphs on a demo call.

## Constraints

- Repo rules (AGENTS.md): rules only in `shared/` (abilities live in `RaidRoom`/`Combat`); numbers only in
  `balance.json`; messages only in the `.proto` (+ fixtures); never edit generated code; Swift and
  Kotlin change together (phones on both, host Swift); Pixelify font and the palette; `tools/build-all.sh`
  passes. Kotlin names exported to Swift avoid NSObject clashes.
- The host stays authoritative: abilities, counters and damage are decided in `RaidRoom` in arrival order.
- Bots and the simulator see telegraphs through the same `State` fields phones get.

## Approaches (decided)

- **A, vertical slice first (chosen):** room clock, resistances, run length per difficulty, an Easy-tier
  boss with one signature, two pool abilities, Interrupt, bot counters, simulator pass; play it on
  devices before building more. Two plans/rounds.
- B, whole engine at once: fewer API changes, but if telegraph timing or UI feels wrong it's wrong
  everywhere. Not chosen.
- Host-only (Swift) abilities: rejected (rules must be in `shared/`; simulator and Android couldn't see them).

## Calls made while writing this (the designer's, for the user to check)

- **Run layout is data, per difficulty.** `balance.json` lists each difficulty's rooms (wing + kind) and
  its boss. Slice 1 on today's content: Easy = Fungal Cavern (normal) → Crypt (elite) → Crypt boss;
  Normal = Fungal Cavern (normal) → Crypt (treasure) → Frozen Library (elite) → Frozen Library boss;
  Hard = Fungal Cavern → Crypt → Frozen Library → Lava Forge (normal, treasure, elite, elite) → Lava Forge
  boss. The boss belongs to the last room's wing (as in `01-game-design.md`) and fights in that wing's
  background. Every difficulty meets at least one elite.
- **Bosses are keyed by wing** (one placeholder boss per wing that a run reaches: Crypt, Frozen Library,
  Lava Forge in slice 1); a boss's signature is one move whose lethality comes from the difficulty
  profile, not a different move.
- **Gates apply to parties of 2–4.** Solo is simulated and reported but not gated: a demo always has at
  least a person plus a bot, and a solo Mage can't counter a lethal signature reliably. (If solo play
  matters later, small-party rules such as an extra Interrupt can be added.)
- **Ability timing = difficulty × party size:** the difficulty profile sets the base `abilityEveryMs`;
  the party-size bracket scales it (replacing the unused `bossTelegraphEveryMs`), so a party of 2 isn't
  hit as often as a party of 4.
- **Scoring:** the boss bonus counts seconds from the boss room's start (1,000 − 10/s, floor 200).
  "Full clear +500" = the raid was won with no hero dead (knockdowns allowed).
- **Arena untouched:** the player damage retune uses Raid-only multipliers in the difficulty profile
  instead of editing card values the Arena also reads.

## Left to the builder

- Exact numbers (multipliers, wind-ups, clocks, cooldowns, ability damage, player HP and card damage
  retune), tuned with the simulator against the gates above.
- Ability wire ids and names; which existing monsters/elites carry which abilities; the placeholder
  boss per wing for slice 1 and its signature name.
- Host and phone telegraph layouts within the font and palette; the Interrupt button's place.
- How difficulty profiles sit in `balance.json` (folding `reviveWindowMs` in or not).
