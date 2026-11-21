# Room Results Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** After every room, the host and all phones show a results screen (score; per-player damage, healing, saves); the next room starts when all players tap CONTINUE, 10 s pass, or the host taps CONTINUE.

**Architecture:** `RaidRoom` counts per-hero stats and owns a results phase with the continue rule; the host sends one results message and accepts Continue from phones; host and phones draw the screen; bots continue after a reading delay.

**Tech Stack:** Kotlin Multiplatform `:shared`, protobuf, SwiftUI/SpriteKit host, SwiftUI + Compose phones.

**Spec:** `docs/superpowers/specs/2026-11-20-room-results-design.md`

## Global Constraints

- Rules only in `shared/`; numbers (results timeout 10 s, bot reading time) only in `balance/balance.json`; messages only in `proto/runeraid/v1/messages.proto` (+ fixtures); never edit generated code.
- Swift and Kotlin phones change together; host is Swift; Pixelify + palette; numbers via the standard formatter.
- `tools/build-all.sh` 12 × PASS; UI seen running (screenshots); no commits.
- Next room starts when all seated, non-away players have continued, OR 10 s pass, OR the host continues.
- Damage = all damage dealt to monsters; Healing = HP actually restored (no overheal); Saves = bringing an unconscious teammate up.
- BalanceGatesTest 10/10 still passes.

## Review Focus

1. A player who disconnects (away) during the results screen doesn't block the next room.
2. A late or duplicate Continue (after the next room started) is ignored.
3. A rejoining phone during results sees the results screen and can continue.
4. Overheal and self-revive edge cases count correctly (no healing for HP above max; a save only when the target was unconscious).
5. The boss room's results show whole-run totals and lead into VICTORY without a CONTINUE deadlock.

---

### Task 1: Stats and the results phase in shared + proto

**Files:** `shared/.../rules/Raid.kt` (per-hero room and run stats, results phase, continue rule, timeout), `balance/balance.json` (results timeout, bot reading time), proto (results message host→phones, Continue phone→host; fixtures), `StreamHub` protocol version if needed (both), `SimHost` (send results, bots continue), `bot/BotBrain|BotPlayer` (continue after reading time), tests.

- [ ] Step 1: Failing tests for each Review Focus item and the counting rules; continue by all / by timeout / by host; stats per room and per run.
- [ ] Step 2: Implement; `:shared:jvmTest` (gates 10/10), `:shared:simulate`, fixtures + both message tests.

### Task 2: Host and phones show the results; CONTINUE

**Files:** `TableHost.swift`, `RaidModel.swift`, `RaidScene.swift`/`HostLobbyView.swift` (host results + host CONTINUE), `RuneRaidHostApp.swift` (map), `TableClient.swift`/`PlayerView.swift`, `android/net/.../TableClient.kt`, `MainActivity.kt`, `BotMode.kt`/`BotEngine.swift` (bot finger taps CONTINUE).

- [ ] Step 1: Implement on host and both phones; boss results lead into VICTORY.
- [ ] Step 2: Builds pass; on the iPad Pro 13" (M5) simulator host + iPhone Duo simulator + Pixel: screenshots of the room results on host and both phones, "n/4 ready", host CONTINUE moving everyone on, timeout, VICTORY totals.

### Task 3: Docs, full build, installs

- [ ] Update guide 04/05/06, STATUS, 09, skills; `tools/build-all.sh` 12 × PASS; install on the iPad host (back to `RR_HOST_CODE=LABX`), iPhone 14, Fold5, Pixel, iPad Pro 13" (M5) simulator (host), iPhone Duo simulator (player).
