# Event stats, prize codes and leaderboard Implementation Plan (project 2 of 2)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task.

**Goal:** Every run and Arena match is saved as a synced Ditto record; every player gets a secret claim code (QR + text); hosts look up and mark claims; an event leaderboard shows top teams, top players and the Arena most-wins board.

**Architecture:** Pure logic (code alphabet/check char/hash, record shapes, ranking, bot exclusion) in `shared/`; Ditto collections `runs`, `arenaResults`, `claims` written by host (runs), phones (Arena, local code history) and hosts (claims), subscribed on every device; UI on host and phones.

**Spec:** `docs/superpowers/specs/2026-11-20-settings-events-stats-design.md` (Project 2 + "Calls made after the builder check").

## Global Constraints

- Rules/logic only in `shared/`; numbers in `balance.json`; stream messages only in the `.proto` (+ fixtures, protocol bump if old phones would misbehave); never edit generated code; Swift and Kotlin together; Pixelify + palette; numbers via the standard formatter.
- Ditto: load data-modeling, write-dql, sync-subscriptions (+ swift-sdk/kotlin-sdk) before Ditto code; log findings per AGENTS.md. One document per run / match / claim; no shared counters; small-peers mode; discovery `_id.eventId = "dev"` unchanged; event is a label.
- **Secret codes:** the phone creates its code; synced records store only its hash; lookup hashes what the host scans/types.
- **No personal data.** A player = hero id + device code; a team = the set of heroes in a run.
- **Bots:** any run/match with a bot is saved (marked has-bots) but never ranked; bot rows get no codes.
- **Rankings:** top team = best single won run per difficulty; top players = each hero's best single run for damage and for healing; Arena = most wins (ties: fewer matches, then earliest).
- Any host can mark a code claimed (records host + time); double claims visible after sync.
- `tools/build-all.sh` 12 × PASS; finished work ends on the physical lab devices (AGENTS.md §How we test); no commits.

## Review Focus

1. A code read from another device's synced data can't be claimed (only hashes are synced).
2. A run whose phone went away or whose host ended early still saves a record, and the phone still has its code.
3. Two offline hosts claiming the same code both see "claimed twice" after they sync.
4. A run or match with any bot never appears on a leaderboard.
5. A renamed hero or a hero on a cleared device still ranks under the same id; the leaderboard shows the latest name.

---

### Task 1: Shared logic (codes, records, rankings)

- [ ] Tests first: code generation/format (no 0/O/1/I, check char, typo rejected), hash stable across platforms (Kotlin test vectors the Swift side reuses), record shapes, rankings incl. ties and bot exclusion, team identity (set of hero ids).
- [ ] Implement in `shared/` (exported for Swift without NSObject clashes; Swift twin only where RRNet can't link RRShared, with shared test vectors).

### Task 2: Records written and synced

- [ ] Hello carries the hero id and the claim-code hash (proto append + fixtures); the host's run record is written at run end (victory, defeat, End raid) with every row's hash; phones keep their own code + row locally (and clear it with CLEAR PLAYERS per spec); Arena phones write their match record + hash; subscriptions on every device; tests where testable.

### Task 3: Screens

- [ ] Phones: QR + text code on the VICTORY/DEFEAT results and Arena result ("SAVE THIS CODE TO CLAIM A PRIZE"), past codes list. Host: LEADERBOARD (event or all-time; top teams per difficulty, top damage, top healing, Arena most wins; each row with when played and table) and CLAIM (scan QR via camera on iPad, text entry on Mac; search by character name + time window; result card; MARK CLAIMED; "claimed twice" state). Phones: leaderboard view.
- [ ] Simulator screenshots; physical run: event mode on, a won run and an Arena match on physical devices, codes shown, scanned/typed on the physical iPad, leaderboard on host and a phone; devices left as found.

### Task 4: Docs

- [ ] Guide 03/04/05/06, a new guide section on records/leaderboard/claims, STATUS, 09, skills; build-all 12 × PASS.
