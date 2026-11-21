# Themed runs: each mode its own place and monsters, drawn at random

Status: approved by the user (2026-11-19: "do the rooms work first then the stats screen after each battle").
Follows `2026-11-18-challenge-engine-design.md` (slice 1, built).

## Why

Playing Easy on 2026-11-19 the user saw the Fungal Cavern, then two Crypt rooms, and the same monster
art in rooms 2 and 3 (the boss is a placeholder that reuses the Crypt elite's sprite). The user's rule:

- **Each mode has its own theme.** Easy = the vampire castle (Morrowgrave), Normal = the jungle,
  Hard = today's dungeon.
- **Each mode has its own group of monsters.**
- **Each room's monsters are random and never repeated within a run.**

## Goals (this project)

- **Monster groups per mode:** each difficulty names the group it draws from (castle, dungeon; jungle
  later). Every monster belongs to one group. Each monster keeps its own weaknesses (today they come
  from its home wing).
- **The draw:** at the start of each run, the rooms' monsters are drawn at random (the room's seeded RNG)
  from the mode's group. A monster used in a run is not used again in that run. Room composition
  rules stay as today (count from the party-size bracket; an elite room has the group's elite(s); a
  boss room has the group's boss). Monsters drawn with the same art as the run's boss are excluded, so
  the boss never looks like a monster you already fought.
- **Easy = Morrowgrave castle:** Great Hall (normal) → Chapel Crypt (elite) → Throne Room (boss: Count
  Vharos). Its group is the approved castle set: 7 grunts, the Vampire Knight (elite), Count Vharos
  (boss, with his own approved art). Install the approved castle art (3 backgrounds, 9 monsters) into
  both apps.
- **Normal and Hard keep the dungeon** for now (Normal's jungle comes when its art is generated and
  approved). Both draw from the dungeon group with no repeats; Hard's 5th room keeps reusing a wing
  background and its boss keeps placeholder art until new art is approved.
- **Castle numbers and abilities** are data in `balance.json`: castle weaknesses, HP/damage, which castle
  monsters carry pool abilities, and Count Vharos's signature (our own name). Easy is retuned so its
  simulator gates still pass and the existing safety tests hold.

## Non-goals

- Jungle content and new Hard art (needs generation + the user's approval; asked separately).
- The per-room stats screen, stats storage/sync, leaderboard, Arena stats (next project).
- Random room order (rooms stay in a fixed order per mode; only the monsters are random).

## Anti-goals

- A monster appearing twice in one run, or the boss looking like a monster already fought.
- Unapproved art in the game.

## Constraints

- Repo rules (AGENTS.md): rules in `shared/`, numbers in `balance.json`, messages in the `.proto`
  (+ fixtures), never edit generated code, Swift and Kotlin together, Pixelify + palette,
  `tools/build-all.sh` 12 × PASS.
- Host authoritative; bots and the simulator see the same `State`.
- Gates and safety tests from slice 1 keep passing (BalanceGatesTest, the ability C1 test, the
  unwarned-attack ≤ 80 % test, damagePct Easy < Normal < Hard).

## Approaches

- **Draw per run from a group per mode (chosen):** one data field per difficulty and per monster, one
  draw at run start; works for the jungle later by adding a group.
- Fixed hand-written monster lists per room: no randomness (rejected: the user asked for random).
- Random per room without run memory: can repeat (rejected: the user said never repeated per run).

## Left to the builder

- Data names (group field, castle wing ids for backgrounds vs the castle monsters' weakness family),
  proto `Wing` values for the castle rooms, castle weaknesses and numbers, castle ability assignment
  and Count Vharos's signature name/kind, how the draw handles a too-small group (must not happen with
  shipped data; a test pins it for the largest bracket).
