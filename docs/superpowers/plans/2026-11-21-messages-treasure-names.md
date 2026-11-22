# Messages, treasure, names Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Every fight message in the Message card (heal catch included, nothing over the cards), Treasure-room potions and heal only on the summary screen after the clear, and players named by hero name instead of "P<n>", on iOS and Android.

**Architecture:** One rule change in `shared/` (`RaidRoom`: treasure drop + heal move from `startRoom` to the clear of a Treasure room; `claimLoot` allowed while that room's results are open; loot cleared by the next `startRoom`; `BotBrain` grabs between rooms). Phone/host presentation changes in RRNet (Swift) and the Android app, kept in step. A small pure "message rows" helper (which ≤2 rows the Message card shows, by priority) and a "display name for a slot" helper live as tested twins in RRFormat and `android/net`.

**Tech Stack:** Kotlin Multiplatform (`shared`), SwiftUI (RRNet), Jetpack Compose (Android).

**Spec:** `docs/superpowers/specs/2026-11-21-messages-treasure-names-design.md`

## Global Constraints

- Message card order (max 2 rows): monster warning (with counter/Interrupt) → heal catch ("HEAL FROM <NAME>" + timing bar, tap/swipe up on the card) → latest other message (down/dead, cast result, hit taken, ROOM CLEARED, drop reason, hint).
- Heal catch timing, grading, accuracy formula `1 − |progress − 0.6| / 0.5`, and miss = 30 % heal: unchanged. Nothing overlays cards, belt or You card during a fight. On the results screen a pending catch keeps the bottom strip.
- Treasure: no loot and no heal at a Treasure room's start; at its clear: `lootMin..lootMax` potions + `partyHealPct` heal to living heroes; potions claimable on the results screen (first claim wins, belt full refused, +`scoring.loot`); gone when the next room starts. No loot buttons in a fight, ever.
- Names: player-facing text never shows "P<n>"; hero name, fallback class name. `AppLog` may keep slots.
- Rules only in `shared/`; Swift and Kotlin together; numbers via the standard formatter; Pixelify + palette; protocol: append-only if a field is needed, regenerate fixtures; never edit generated code.
- Simulators: never touch iPhone 17e or "Edge …" sims; iPad Pro 13" M5 (E53A82D8-4E99-49E1-A005-26CB5735D977), iPhone Duo (56043A67-356D-44DC-8C0D-3CB645F5AEA8) and iPhone 18 Pro (6B12B3AF-5646-4463-9729-F3CAB3585976) are the user's — only Task 4 touches them, at the very end. No commits. Never commit secrets.

## Review Focus

1. A heal catch arriving during a monster warning: both rows visible, Interrupt still tappable, catch still works.
2. A Treasure room cleared on the boss room path (Hard: Crypt is room 2) and a phone rejoining during the results: the TREASURE row shows the right potions.
3. Belt full on the results screen: FULL, no claim sent. Dead heroes get no heal and can't claim (`claimLoot` requires `seat.up`, kept); whatever today's clear does for knocked-down heroes stays.
4. Smallest screens (iPhone 17e-size, Fold5 cover, font scale 1.3): the two-row Message card doesn't push cards, belt or You card off screen.
5. A hero with an empty name: class name shown, never "P<n>".

---

### Task 1: Treasure after the clear (shared rules + bots)

**Files:** `shared/src/commonMain/kotlin/com/ditto/runeraid/rules/Raid.kt` (startRoom ~581, the clear ~1173, claimLoot ~903), `shared/.../bot/BotBrain.kt`, tests in `shared/src/commonTest` (new `TreasureAfterClearTest`), `Simulate.kt` only if the sim needs to drive results-screen grabs.

**Interfaces — Produces:** `RaidRoom` emits `LootDropped` events at a Treasure room's clear (same event type); `view().loot` non-empty only between rooms after a Treasure clear; `claimLoot` returns true while results are open; next `startRoom` empties loot.

- [ ] Tests first: Treasure room start → no loot, no heal event; clear → `lootMin..lootMax` LootDropped + living heroes healed `partyHealPct`; claimLoot between rooms succeeds (belt full → false; taken → false); after next startRoom loot is empty; normal/elite clear → no loot; boss clear → none. Watch fail, implement, pass.
- [ ] BotBrain: bots with `grabsLoot` claim on the results screen (before CONTINUE). Test it.
- [ ] `./gradlew :shared:jvmTest` green; `./gradlew :shared:simulate` 18/18 gates (retune only if a gate fails; ledger it).
- [ ] Check host (`TableHost.swift`) and the protocol still carry loot between rooms (State/LootDropped while RESULTS); note in the report what Tasks 2/3 need.

### Task 2: Message/name helpers (RRFormat + android/net twins)

**Interfaces — Produces:** Swift `FightMessage` (`enum Row { warning, healCatch, other }`) with `static func rows(warning: Bool, healCatch: Bool, other: Bool) -> [Row]` (max 2, priority order above); Kotlin `fightMessageRows(...)` same vectors. Swift/Kotlin `PlayerLabel.name(name: String?, classTitle: String?) -> String` (trimmed name, else class title, else "Hero").

- [ ] Tests first with identical vectors on both sides; implement; pass (`swift test --package-path apple/Packages/RRNet --filter RRFormatTests`, `./gradlew :android:net:test`).

### Task 3: iOS (player + host)

**Files:** `apple/Packages/RRNet/Sources/RRNet/PlayerView.swift` (messageCard ~453, liveHand overlay ~695, results overlay ~257, ROOM CLEARED ~1070, slot tags ~1404/1436, warning target ~1086, ~518), `TableClient.swift` (~985 guard text, ~1009 heal text), `RoomResultsView.swift` (TREASURE row, phone claim + host who-took), host scene/overlay for mid-fight loot flasks (`RaidScene.swift`, `HostLobbyView.swift`).

- [ ] Message card per Global Constraints using `FightMessage.rows`; heal catch (bar + tap/swipe) inside it; remove the overlay on the hand; ROOM CLEARED moved in.
- [ ] Results screen TREASURE row (phones: tap to claim, FULL; host: potions + taker names); no loot UI in a fight on phone or host.
- [ ] Names via `PlayerLabel` everywhere listed; drop the P-tag on teammate frames.
- [ ] Monster panel (`MonsterTile` ~1095–1200 and the monster row): name/BOSS tag + HP bar + status line ABOVE the art, art's feet on the panel's bottom edge (the room floor), matching the host's `RaidScene` monster node (nameLabel/hp above the sprite, ~477–620). Every monster; Adam's animation tile unchanged. User screenshot of the bug: `.superpowers/sdd/2026-11-21-messages-treasure-names/adam-battle-user.png`.
- [ ] "Healed +0" in the Message card (same screenshot): find the cause (TableClient heal text ~1009 and what sends a 0 heal); fix it or suppress a +0 heal line; test in the shared/RRFormat layer if the cause is there.
- [ ] Verify on a sim that is not the user's (create/boot a scratch iPhone sim if needed, delete after) and an iPhone-17e-size layout via a scratch sim: heal during warning, treasure results, names. Screenshots.

### Task 4: Android, docs, full check, devices

**Files:** `android/app/.../MainActivity.kt` (~1029, ~1073 loot, ~1410/1417, ~1789/1815, ~1898 catch, ~2560), `FightViews.kt`, results screen; `android/net/.../TableClient.kt` (~869, ~903); docs: guide 05 (treasure, heal catch), 06 (Message card, results), 09, STATUS, `rune-raid-*` skills, AGENTS.md (names rule).

- [ ] Same changes as Task 3, Compose side (including the monster panel bar-above layout and the +0 heal).
- [ ] `tools/build-all.sh` 12 × PASS; simulate 18/18.
- [ ] Physical: iPad host, iPhone 14, Pixel 10a, Fold5 — play a Normal run through the Treasure room (room 2) with a human/bot phone per platform, a heal catch during a fight; restore devices (iPad: only `RR_HOST_CODE=LABX`). Then install on the user's iPad/Duo/18 Pro sims.
