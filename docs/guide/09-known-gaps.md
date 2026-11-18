# 09 — Known gaps and loose ends (2026-11-18)

Things the code does differently from the design docs, or leftovers found while writing this guide by reading the code. Nothing here has been changed yet; each item is a candidate task. Remove an item when it's fixed.

## Behaviour vs the design (`01-game-design.md`)

| Area | Design | Code today | Where |
| --- | --- | --- | --- |
| Run structure | Ready button, countdown, doors with votes, boss, results, full-clear bonus, game over | Host presses "Start room"; rooms loop normal → treasure → elite forever; all heroes down only shows "PARTY DOWN…" | `TableHost`, `RaidRoom` |
| Wings | Four wings | Always Fungal Cavern (`PhaseChange.wing` hard-coded); other wings' monsters never appear | `TableHost.swift` |
| Scaling | Bracket fixed at run start | Re-picked from who is seated at each room and attack | `shared/.../Scaling.kt`, `Raid.kt` |
| Grunt attack timer | Every 4–6 s | 5–7 s (1–2 players), 4–6 s (3–4); boss telegraph timing read but unused | `balance.json`, `Raid.kt` |
| Hand | Shuffled deck | Always draws in deck order | `Raid.kt` |
| Arena decks | 7 cards for non-Clerics | Rogue 7, Warrior/Mage 6, Cleric 5 | `balance.json` |
| Arena effects | Freeze, combos, Backstab ×2, stuns, items, 2v2, scoring | Not in 1v1: freeze/combos/×2 do nothing, casts always send multiplier 1.0, Divine Shield only self; no 2v2, items, stuns or Arena scoring | `Arena.kt`, `ArenaClient` |
| Names | Typed on Join | Saved heroes made in the spellbook; locked once joined | `CharacterRoster` |

## Bugs

- **Name filter:** `PlayerNames.problem` strips digits before mapping digits to letters (0→o, 1→i…), so the mapping never applies; e.g. `sh1t` passes. No test covers it. (`shared/.../PlayerNames.kt`)

## Configuration

- **Server-mode fallback:** with no offline license configured, both apps open in server mode (`DittoSettings.fromInfoPlist`, `RuneRaidApp.kt`), where Data Streams fail (SF-011). `apple/Config/Secrets.xcconfig.example` still calls server mode "recommended"; `ditto.properties.example` doesn't list `dittoUseServer`.

## Networking / messages

- **StreamHub parity:** Swift `HubPeer.secondsSinceSeen` has no Kotlin twin; Swift `connectLoop` closes a stream that connects after cancellation, Kotlin doesn't.
- **Declared but never sent:** `Vote`, `DoorHover`, `Targeted`, `ArenaStun`, `ArenaStunResult`; `ArenaState` stun fields never set; `PhaseChange.doors` unused.
- **`ArenaKo.knocked_out_by`** carries UTF-8 of the hex player id, not the raw 16 bytes `ArenaHello.player_id` uses (nothing reads it yet).
- **Proto comment** says stale `seq` is dropped on `rr_live`; both hubs dedupe on both topics.
- **`tables` document:** `status` is always `"open"`, `updatedAt` only set at launch; nothing closes the table. `joinCode` changes every launch while `tableNo` stays per install.
- **Host "All" transports** puts phones on all radios rather than back on each player's saved network-sheet choice.

## UI / code leftovers

- Unused `ClassPortraitPicker` (`ArenaView.swift`, `MainActivity.kt`) and `DiagnosticsView.swift`.
- Host title still says "PHASE 4" (`HostLobbyView`).
- `RaidCatalog.shared` is duplicated in both Apple app files.
- Android doesn't remember the RAID/ARENA choice between launches (Apple does, `@AppStorage("playMode")`).
- Strings that repeat balance numbers by hand: the Heal card's "15–45%", the heal-catch overlay label and its 0.6 sweet spot.
- `tools/build-all.sh --help` isn't handled (it starts the full build).

## Docs / housekeeping

- `docs/STATUS.md` has an orphaned fragment near the top and Phase 1–3 "open items" that are already done; the unrelated Android skills in `.agents/skills/` haven't been pruned.
