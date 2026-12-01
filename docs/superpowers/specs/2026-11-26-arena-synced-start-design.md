# Arena synced start and PvP numbers: design

Date: 2026-11-26. Status: the owner delegated the choice ("do whatever is the most fair to the players"); the calls below are the builder's, marked **(call)**.

## Intent

A phone-to-phone Arena duel should be fair in time and in numbers:

- neither player gets a head start, and the match ends for both at the same moment;
- every class has a fair chance under those conditions.

## How it works today

- Each phone starts its 3 s countdown when the opponent's `ArenaHello` arrives on `rr_ctrl` (`ArenaClient.kt:763`, `ArenaClient.swift:831`), then starts its own hero when its own countdown ends. The phone with the larger peer key always starts first, by about one link delay. Guide 03 says a time-out "can come a few hundred ms apart".
- The first phone to reach the time limit ends the other phone's match early by that gap.
- Each hero's power bar and weakness-glow cycle count from its own start, so the two cycles are out of step by the gap.
- The phones already share a match clock for knockout stamps: `matchNowMs` is the smaller-key phone's monotonic clock; the other phone adds `hub.clockOffsetMs(opponent)`, learned from Ping/Pong (the sample with the shortest round trip of the last 16). A new hub is made per match, so there is no sample at Hello time; samples arrive during the countdown (pings go once a second).
- `balance.json`'s Arena numbers were tuned for that unsynced start with bots on a fixed beat. The `tournament` section (added 2026-11-26) holds numbers tuned for two heroes on one clock, used only by the host-run `ArenaRoom`.

## Goals

1. Both heroes start at one agreed moment, and the time limit ends at one agreed moment, to within the clock-offset error (tens of ms at most on a healthy link).
2. The phone-to-phone Arena uses the numbers tuned for shared clocks. One set of PvP numbers for the Arena and the Tournament.
3. Phones on different numbers never play each other.
4. The simulator models the synced start, and its Arena gate checks class balance under it.

## Non-goals

- Changing Raid numbers or rules.
- Changing the rules inside `ArenaHero`, `ArenaWitness`, `ArenaEndRules` or the knockout-order stamps.
- Lag compensation for casts in flight (a cast still lands when it arrives).
- 2v2.

## Anti-goals

- A match that cannot start because the clock offset never arrives. It must always start.
- A phone showing Arena HP or card text from numbers the match does not use.

## Approaches

| Approach | Trade-off |
| --- | --- |
| **A. Agreed start on the shared match clock + PvP numbers (picked)** | One new message, a protocol bump, the Arena reads the tuned numbers. Fair in time and in numbers. Touches both phone apps |
| B. Synced start only, keep today's Arena numbers | Fair in time, but the simulator puts Rogue near 0.36 and Cleric near 0.58 with locked clocks. Fails the second half of the intent |
| C. Leave the start, only swap numbers | The tuned numbers assume locked clocks; with a random gap they are untested, and the head start and early time-out stay |
| D. Move the Arena onto a host-run room (one phone runs both heroes) | The cleanest clock, but it rewrites the Arena's trust model (each phone owns its hero, witness replay). Far larger, and not needed for fairness |

**(call)** A. It is the smallest change that meets both halves of the intent.

## Design

### Agreed start

- After the Hello exchange both phones enter the countdown as today. **(call)** The phone with the smaller peer key, whose monotonic clock is the match clock, picks `startMatchMs = its now + countdownMs` and sends a new `rr_ctrl` message `ArenaStart { start_match_ms }`.
- The other phone converts `start_match_ms` to its own clock with the hub's clock offset. If it has no offset sample yet, it waits for the first one (pings are 1 s apart; the countdown is 3 s).
- Both phones set the hero's start, `liveSince` and the time limit from that agreed moment, and the countdown on screen counts down to it. `at_ms` stays relative to the same hero start, so `ArenaWitness` is unaffected.
- **Fallback (call):** if the agreed moment passes and the receiving phone still has no offset sample, or `ArenaStart` arrives after the moment it names, the phone starts at once, as today, and logs it. A match always starts.
- The sender logs the agreed moment and each phone logs its own start in match time, so a hardware run can read the real gap.
- `RR_ARENA_DELAY` (holds back ctrl messages, not Hello) must not break the start: **(call)** `ArenaStart` is exempt like `ArenaHello`.
- Swift keeps three time bases (`ArenaClient.nowMs`, `StreamHub.nowMs()`, `Date()` for the time limit and countdown). The conversion must go through one of them consistently; the builder picks and tests it.

### PvP numbers

- **(call)** Rename the `tournament` section of `balance.json` to `pvp`, and `Balance.forTournament()` and its types to match. Both `ArenaRoom` and the phones' Arena read it. Today's Arena values stay in the file as the base the section overrides, and Raid never reads the section.
- The phones build their `ArenaHero` from the PvP-applied Balance, and every Arena screen that shows HP, card text or card numbers reads the same Balance (duel screen, Arena lobby and hero cards where they show Arena numbers; the 2v2 look-only mock too). The Raid spellbook keeps Raid numbers.
- **(call)** Bump `protocol_version` (8 → 9). The numbers change what a match means, and an old phone would ignore `ArenaStart`. Today's mismatch handling applies; if the Arena has none, add a refusal with a clear message on both phones.
- If the `arenaMatches` document's `rules` value covers the balance, make it cover the `pvp` section.

### Simulator

- `ArenaSim.play` takes the start gap as a parameter. **(call)** Default: both heroes start together, plus a small random residual (0–30 ms) for clock-offset error.
- The Arena gate becomes: PvP numbers, synced start, human-like bot timing (cast spread ±500 ms, tempo 1.2–1.8 s), every class 0.40–0.60, on seeds not used for tuning.
- The engine check becomes exact and reproducible: with the same numbers, the same timing and a zero start gap, phone-to-phone and host-run give the same winner in every compared duel (or within 0.05 per class if "who acts first in a step" cannot be lined up; say which).
- `docs/arena-sim.md` reports the new phone-to-phone table and keeps the history in its notes.

**Stop rule:** the simulator work comes first. If a synced Arena with the PvP numbers does not keep every class in 0.40–0.60 at residual gaps of 0, 30 and 100 ms, stop and show the owner the tables before touching the apps.

### Tests and checks

- Shared: unit tests for the start conversion rule if it lives in `shared/` (preferred: a small pure function for "my local start from start_match_ms, offset and now", with the fallback cases), and the simulator tests above.
- Message fixtures regenerated for `ArenaStart`; Swift and Kotlin message tests.
- `tools/build-all.sh` 12 × PASS; `./gradlew :shared:simulate` gates unchanged.
- Hardware: a duel between a physical iPhone and a physical Android phone, both directions of peer-key order if it can be forced; read the start gap and the time-out gap from the logs; one match to the time limit; one with `RR_ARENA_SUDDEN` on both; one with `RR_ARENA_DELAY`. Devices left as found.

## Left to the builder

- Whether the offset wait and fallback live in `shared/` (preferred) or in each `ArenaClient`.
- The exact residual-gap default in the simulator and the gate's match count.
- Which Swift time base carries the agreed moment.
- Whether today's fixed-beat, random-gap table stays in the report as history.

## Open for the owner (not blocking)

- People, not bots, are the real test of the PvP numbers.
- Warrior over Rogue sits at 0.74–0.79 with the current PvP numbers; pairs are not gated.

## Amendment, 2026-11-26 (owner: "continue forward" on the recommendations below)

Task 1's stop rule fired, and the diagnostics that followed changed the design. What was found (all in the simulator):

- The bots cast on the exact millisecond their power fills. When two heroes are in exact phase, that is also the millisecond the opponent's weakness glow opens, so the cast becomes a triple-damage weakness hit. A start gap removes that coincidence for the hero that started first (its power filling no longer lands on the opponent's glow opening), but instant bots still react to the glow at any gap: Mage's exact-opening hits fell from 4,856 to 3,881 at a 1 ms gap and to 2,873 at 30 ms, not to zero. People cannot react that fast.
- With a reaction delay on the bots (150–450 ms, or 250–750 ms), the start gap stops mattering, and phone-to-phone and host-run duels agree within 0.02 per class.
- Under that model **today's Arena numbers keep every class in 0.40–0.60 in both modes**, and the tournament overrides tuned on 2026-11-26 do not (Mage about 0.34, Cleric about 0.66).

What changes:

1. **Goal 2 is withdrawn.** The Arena keeps today's numbers. The "PvP numbers" section of this design, the rename of the balance section to `pvp`, and "the phones read the PvP numbers" are dropped.
2. **The `tournament` overrides are emptied.** The section and its code stay (an empty section means today's Arena numbers), so real play can still lead to overrides later. Host-run matches therefore play today's numbers.
3. **The balance gates use bots with a reaction delay** (150–450 ms, with the cast spread and tempo options as before), for the phone-to-phone Arena and for host-run matches, each 0.40–0.60 per class, on seeds not used before. The engine check compares the two engines under the same model, within 0.05 per class. The earlier gates (fixed beat; ±1000 ms; the 100 ms-step tournament gate) are replaced and kept in the report's history.
4. **The synced start stays, for fairness in time only** (Goal 1): no head start, one time-out moment. One new message and the protocol bump to 9 stay.
5. Not changed: a phone duel that times out at equal HP is still a draw, while a host-run match breaks the tie on damage dealt. One-sided class pairs (for example Mage over Cleric near 0.90 under the reaction model) are a known balance question, not gated.
