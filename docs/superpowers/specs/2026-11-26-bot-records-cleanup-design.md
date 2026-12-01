# Bot records: what players see, and removing test records: design

Date: 2026-11-26. Status: the owner delegated the choice ("do whatever is the most fair to the players"); the calls below are the builder's, marked **(call)**.

## Intent

Bots must never stand in a place meant for people, and test runs played only by bots should be removable from the mesh. No person may lose a prize code because of a clean-up.

## How it works today

- Every leaderboard (host, iPhone, Android) already leaves out any raid or Arena match with a bot in it: `Leaderboard.build` filters on `hasBots` / `isBot` (`Leaderboard.kt:149`, `:198-200`).
- Bot records still surface in three places:
  - the host's CLAIM lookup and SEARCH: `RecordLookup.hits` drops bot rows from runs only, so a bot phone's own Arena record can be found by name (`Claims.kt:67`). Guide 10 says lookups never return a bot row;
  - `latestNames` reads bot records, so a name used only in a bot run can become the name shown on a board;
  - `PhoneCodes.ranked` checks only this phone's own Arena record (`PhoneCodes.kt:23`), while the leaderboard drops a match when either side's record has bots. MY CODES can call a match ranked when the board leaves it out.
- Nothing deletes records. Every device subscribes to all of `runs`, `arenaResults` and `claims` and keeps them. Guide 09 lists "test records stay in the mesh" as a known gap.
- A person who plays a raid with bots, or an Arena match against a bot, still gets a prize code, and the host can claim it.
- Ditto: `DELETE` spreads to every device as a tombstone kept 7 days on small peers; a device offline longer can bring the document back. `EVICT` is local only.

## Goals

1. No bot row is ever returned by CLAIM lookup or SEARCH.
2. A name seen only on bot rows never becomes a display name.
3. MY CODES and the leaderboard agree on whether an Arena match is ranked.
4. The host can remove, mesh-wide, the records in which every player was a bot.

## Non-goals

- Deleting records that have a human player, whatever else is in them.
- A general record editor, or deleting by event or date.
- Guaranteeing a deleted record never returns (Ditto cannot, past 7 days offline).

## Anti-goals

- A clean-up that removes a record a person holds a prize code for.
- A destructive action reachable by one accidental tap, or from a phone.

## Approaches

| Approach | Trade-off |
| --- | --- |
| **A. Fix the three read paths; host action that deletes bot-only records (picked)** | Fair to people with codes; small; reuses the existing rules module |
| B. Delete every record with `hasBots` | Simpler query, but takes prize codes away from people who played beside or against a bot |
| C. Soft delete (a `hidden` flag) | Survives long-offline devices, but every reader must honour it and nothing is ever freed; too much for test tidying |
| D. Filter only, no delete | No risk, but the owner asked for a way to remove the test records |

**(call)** A.

## Design

### Read paths (shared rules, with Swift twins in `RRFormat`)

- `RecordLookup.hits`: drop bot rows of Arena records too.
- `latestNames`: ignore bot rows.
- `PhoneCodes.ranked`: an Arena match is ranked only if no record of that match has bots, the same rule `Leaderboard.build` uses. **(call)** Share one helper so the two cannot drift.
- Tests first for each, in the shared tests and the Swift twin tests; update guide 10 where its words were wrong.

### Remove action (host only)

- **Which records (call):** a `runs` document where every player row has `isBot`; and the `arenaResults` documents of a match where every record of that match has `hasBots` from bot play on both sides (no human hero in the match). The rule is a pure function in `shared/.../stats/` with a Swift twin, tested with mixed cases: all bots; one human among bots (kept); human against a bot in the Arena (kept); a match with only one record synced so far (kept: it cannot be proven bot-only).
- `claims` are not touched: a bot row has no code, so a bot-only record has no claim.
- **Where (call):** the host's System Configuration, in PRIZES, a row "REMOVE BOT-ONLY RECORDS". It shows the count first ("5 raids and 2 Arena matches played only by bots"), then asks to confirm. After it, it shows how many were removed. With nothing to remove the row says so and does nothing.
- **How:** DQL `DELETE … WHERE _id IN (…)` for the exact ids found, in the host's `StatsSync`. Load the Ditto skills first (`write-dql`, `swift-sdk`, `sync-subscriptions`); log a skill finding if they are wrong or silent.
- **Limits shown to the user of the action:** devices that are offline get the removal when they next sync; a device offline for more than 7 days can bring a record back, and the action can be run again.
- A test switch `RR_REMOVE_BOT_RECORDS=1` (host, one launch) runs the action without the dialog, for lab clean-up. Documented in AGENTS.md and guide 02.

### Tests and checks

- Shared and Swift twin unit tests as above; `tools/build-all.sh` 12 × PASS.
- Hardware: run the action on the lab host against the 5 known bot-only raid records; check they disappear from the host and, after sync, from an iPhone and an Android phone; check a record with a human player is still there and its code still claims.

## Left to the builder

- The exact wording and layout of the row and dialog, following the existing System Configuration style.
- Whether the count is live or computed when the screen opens.

## Open for the owner (not blocking)

- Whether phones should also hide bot-only records in MY CODES history (today they show with "Bots played…"); not changed here.
