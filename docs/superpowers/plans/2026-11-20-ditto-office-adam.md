# Ditto Office (hidden Adam Fish boss) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task.

**Goal:** A secret `adam_fish` search in the host's presence viewer unlocks the one-room Ditto Office level with an animated, hard-but-beatable Adam Fish boss, animated on the host and on iOS and Android phones.

**Architecture:** Adam's moves and the Ditto Office run live in shared Kotlin (`RaidRoom`, `Abilities`, `RunDraw`) with numbers in `balance.json`; a small per-monster animation description plus the approved prepared frames are installed into both apps; the host `RaidScene` and both phone UIs play clips on the host-authoritative events phones already receive (proto change only if needed).

**Spec:** `docs/superpowers/specs/2026-11-20-ditto-office-adam-design.md`. Art/behaviour handoff: `docs/hidden-boss-adam.md`.

## Global Constraints

- Rules/logic only in `shared/`; numbers only in `balance/balance.json`; stream messages only in the `.proto` (+ fixtures, protocol bump if old phones would misbehave); never edit generated code; Swift and Kotlin together; Pixelify + palette; numbers via the standard formatter.
- Use the approved prepared `detail` assets from `art/adam_boss_h3_animations/prepared/detail/` and `art/office_rooms/office_cubes.png` (export: `tools/art/export_hidden_boss_adam.py`); no PixelLab generation; don't let the installer's deletion remove other art.
- Effects (damage, heal, phase) come from host rules; animations only follow events.
- Adam never appears in normal runs; difficulty gate: Expert bot ×3 wins 40–60 % in `:shared:simulate`; existing gates still pass.
- Android performance budgets from the spec (gfxinfo jank ≤ 5 %, no skipped-frame warnings, heap growth ≤ 40 MB with no leak, input responsive, RTT not worse), measured on the physical Pixel 10a and Fold5.
- Simulators for the user's review: iPad Pro 13" M5 sim host + iPhone Duo sim player. Leave the iPhone 18 Pro and 17e sims alone. Finished work ends on the physical lab devices (AGENTS.md §How we test); restore devices (iPad on only `RR_HOST_CODE=LABX`; drop `claimCodeNext` when restoring phone prefs). No commits.

## Review Focus

1. Executive Recovery fires at most once, heals **to** 75 % of max (not +75), and never after lethal damage, even when the lethal hit and the recovery trigger land in the same tick.
2. `adam_fish` typed while a run is in progress, or on a phone, does nothing; the mode clears after the run and with "back to normal".
3. A phone that joins mid-Adam-fight, or reconnects, shows the right idle/clip state rather than a stuck or blank sprite.
4. Android: clips under load (cards being dragged, fold/unfold, background/foreground) neither jank past budget nor leak.
5. Normal runs, the leaderboard and records are unchanged apart from Ditto Office runs carrying their own label.

---

### Task 1: Adam rules and the Ditto Office run (shared)

- [ ] Tests first (`:shared:jvmTest`): Ditto Office run is one room with Adam only; Karate Chop single-target heavy with a blockable tell; Always Rock three-count then heavy hit, always rock; Vulcan Salute party-wide with a defend window; Executive Recovery once below 25 % → exactly 75 % of max (rounding defined), never after lethal damage; phase two shortens gaps but warnings stay ≥ the readable minimum; party scaling; normal runs never draw Adam.
- [ ] Implement in `Balance.kt`/`balance.json` (fresh unique ids), `Abilities.kt`, `Raid.kt`/`RaidRoom`, `RunDraw.kt`; host API to request "Ditto Office for the next run" and clear it.
- [ ] `:shared:simulate` gains an Adam gate (Expert ×3 wins 40–60 %); all gates pass; `docs/balance-sim.md` regenerated.

### Task 2: Animation assets and players (host, iOS phone, Android phone)

- [ ] Animation description format (per monster: clips with frames/sheet, frame count, fps; idle blink timing) and its loader in both apps (pure parsing tested on both sides: RRFormat + `android/net` or shared).
- [ ] Installer path for animated monsters (both apps' resources; register any new Apple resource dir in `Package.swift`); Ditto Office Cubes background installed.
- [ ] Clip↔event mapping: telegraph/attack/heal/phase events → `karate_chop`, `always_rock`, `vulcan_salute`, `executive_recovery`; idle blink otherwise; join/reconnect lands on idle. Proto change only if phones can't tell the move (fixtures + parity).
- [ ] Host `RaidScene` plays clips (nearest filtering, 220-unit display); iOS player and Android player animate Adam wherever the monster shows. Android per the spec's performance rules (decode once off main, one canvas, frame clock, no per-frame allocation).

### Task 3: Secret entry, lobby and records

- [ ] Host presence viewer: search `adam_fish` + search icon → close the viewer, set Ditto Office for the next run (lobby only; ignored mid-run; phones ignore it). Host lobby shows a DITTO OFFICE banner with "back to normal"; joined phones show "Ditto Office" in their lobby; mode clears after the run. Records/leaderboard label Ditto Office runs.
- [ ] Test switch to open the level for automated tests (e.g. `RR_DITTO_OFFICE=1`); tests where testable.

### Task 4: User review on simulators, Android performance, docs, physical pass

- [ ] Build; push to the iPad Pro 13" M5 sim (host) and iPhone Duo sim (player), launched ready for the user to type `adam_fish`; screenshots/recordings of each clip on host and phone.
- [ ] Android performance: measure the spec's budgets on the physical Pixel 10a and Fold5 (several fights, bot and human, fold/unfold, background/foreground, two Android phones + iPad); fix anything over budget; report numbers per device.
- [ ] Docs: guides (05 rules, 06 screens, 02 art/testing), STATUS, 09, skills, AGENTS.md switches, `hidden-boss-adam.md` status. `tools/build-all.sh` 12 × PASS; `:shared:simulate`; final run on the physical devices; devices left as found.
