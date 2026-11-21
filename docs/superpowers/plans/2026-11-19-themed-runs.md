# Themed runs Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Each difficulty draws its rooms' monsters at random, without repeats in a run, from its own monster group; Easy becomes the Morrowgrave castle with the approved art.

**Architecture:** `balance.json` gains a monster group per difficulty and per monster; `RaidRoom` draws the whole run's monsters at run start from the group (seeded RNG, no repeats, boss-art excluded); castle wings/monsters/boss become data and art; the apps draw the new backgrounds and sprites.

**Tech Stack:** Kotlin Multiplatform (`:shared`), protobuf (Wire + swift-protobuf), SwiftUI/SpriteKit, Jetpack Compose, PixelLab art pipeline (`tools/art`).

**Spec:** `docs/superpowers/specs/2026-11-19-themed-runs-design.md`

## Global Constraints

- Rules only in `shared/`; numbers only in `balance/balance.json`; messages only in `proto/runeraid/v1/messages.proto` (+ `proto/fixtures` via fixturegen); never edit generated code.
- Swift and Kotlin phones change together; host is Swift; Pixelify font + palette only.
- `tools/build-all.sh` 12 × PASS; UI is seen running (screenshots) before it's done.
- No commits (the user commits).
- Easy run: Great Hall (normal) → Chapel Crypt (elite) → Throne Room (boss Count Vharos), castle group only.
- No monster twice in a run; no drawn monster shares art with the run's boss.
- Slice-1 safety holds: BalanceGatesTest 10/10, ability C1 test, unwarned attack ≤ 80 % of smallest raidHp, damagePct Easy < Normal < Hard, grunt hits ≥ pre-slice.
- Only approved art is installed (castle set approved 2026-11-18).

## Review Focus

1. A party of 4 on Easy (largest bracket) never runs out of castle monsters; a test pins it for every difficulty.
2. Same seed → same run (host and simulator agree); different runs differ.
3. A rejoining phone and the host scene show the right castle background for each room.
4. Normal/Hard still play exactly as before apart from the random no-repeat draw.
5. The lobby shows Easy's first room (Great Hall) when Easy is chosen.

---

### Task 1: Groups, the no-repeat draw, castle data

**Files:** `balance/balance.json`, `shared/src/commonMain/kotlin/com/ditto/runeraid/rules/{Balance,Raid}.kt`, `proto/runeraid/v1/messages.proto` (castle `Wing` values) + `proto/fixtures`, `StreamHub` protocol version if the proto change needs it (both platforms), simulator (`SimHost`) if it maps wings, tests in `shared/src/commonTest`.

**Produces:** per-difficulty group, per-monster group, castle wings (backgrounds) and castle monsters with weaknesses, Count Vharos boss with signature, `RaidRoom` draw at run start.

- [ ] Step 1: Failing tests: no monster twice in a run (all difficulties × party 1–4 × many seeds); every monster drawn belongs to the difficulty's group; no drawn monster shares `art` with the run's boss; Easy rooms are the three castle wings in order with Count Vharos as boss; same seed → same run.
- [ ] Step 2: Implement data + draw; retune Easy numbers (castle HP/damage/abilities) until `BalanceGatesTest` and all safety tests pass; `./gradlew :shared:jvmTest` and `:shared:simulate`.
- [ ] Step 3: Proto `Wing` additions, fixtures regenerated (`fixturegen`), both message tests pass.

### Task 2: Castle art in both apps, host and phones show it

**Files:** `tools/art/install_art.py` run for the castle sets (and any script changes it needs for the boss/castle naming), app asset catalogs / Android drawables it writes, `RaidScene.swift` / `BackgroundArt`, phone monster art lookups (Swift + Kotlin), lobby wing for Easy.

- [ ] Step 1: Install the approved castle art; host scene shows each castle background; phones and host show the castle sprites and Count Vharos (no crown placeholder needed for a boss with real art, keep the BOSS tag).
- [ ] Step 2: Builds pass; on an iPad simulator host you create, `RR_DIFFICULTY=easy` + 4 Good host bots (and the Duo player): screenshots of all three castle rooms with different monsters and the boss; delete your simulator after.

### Task 3: Docs

- [ ] Update `docs/guide/05-game-rules.md` (groups, draw, castle), `06` (castle screens), `02` (art sets), `docs/STATUS.md`, `09-known-gaps.md`, skills (`rune-raid-game-rules`, `rune-raid-build-and-test` art section); `tools/build-all.sh` 12 × PASS; reinstall on the iPad host (back to `RR_HOST_CODE=LABX`), iPhone 14, Fold5, Pixel, the Duo simulator and the iPad Pro 13" (M5) simulator host the user tests on.
