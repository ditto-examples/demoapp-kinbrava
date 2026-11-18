# 06 — Build Plan

Build the networking first with placeholder art, because the streams are the demo. Art and polish come last.

## Prototype scope (first playable)

- iPad host + 1 iPhone + 1 Pixel, Wi-Fi off.
- One room, one monster, two classes, casting, weakness glow, damage numbers, the "Show the mesh" overlay.
- Gray boxes for art. Goal: measure real stream latency and feel the 1.0 s combo window.

## Milestones

1. **Contract first.** `messages.proto`, fixtures, `Balance` JSON skeleton, KMP rules module with damage/weakness unit tests.
2. **Stream spike.** Host binds `rr_ctrl` and `rr_live`; an iPhone and a Pixel connect, send Hello, and the host shows live aim dots. Record round trips over BLE and Wi-Fi.
3. **One room.** One monster, one class per platform, power bar, casting, weakness glow, damage numbers.
4. **Full combat.** All 4 classes and 24 cards in the KMP module, combos, monster attacks, catch moments, Treasure loot, knockdowns, scaling for 2–4 players. *Done 2026-11-17 except the dive-behind catch (needs boss telegraphs, milestone 5); device test pending.*
5. **Run structure.** Lobby with portrait picker and team names, door voting, 4 wings, 4 bosses with telegraphs, Interrupt, results.
6. **Persistence.** `tables`, `runs`, `events` documents; Big Peer sync; Mac leaderboard mode; booth mode PIN.
7. **Arena.** 1v1 then 2v2: full-mesh connection rule, ArenaState/ArenaAim, cast/hit request-reply, seeded items with claim judging, stuns and immunity, `arenaMatches` lobby and results, Arena leaderboard tab, multi-hop test across a large room.
8. **Art pass.** Portraits, monsters to the art bar, cards, backgrounds; SpriteKit effects on the host; Compose effects layer on Android.
9. **Booth test.** 3 tables + Arena, 12+ devices, 1 hour with no restarts. Then App Store and Google Play submission.

## Open questions

- [ ] Real round-trip latency over BLE vs peer-to-peer Wi-Fi with 4 phones (decides combo and catch windows).
- [ ] Does the store build ship with Data Streams on, given the preview API may change?
- [ ] Which events are first, and who approves prize rules?
- [ ] Sound and music: do we want it, and where does it come from?
- [ ] Is Compose + AGSL + Canvas particles enough on Android, or spike libGDX for the monster strip?
- [ ] Arena 2v2 full mesh over BLE only: how many hops can a match tolerate?
- [ ] Does a 150 ms item claim window feel fair in near-ties?
- [ ] Stun charges: 2 or 1?
- [x] Raid player names: typed by the player (2026-11-17).
- [x] Who starts a Raid run: everyone taps Ready, then a 5→1 countdown (2026-11-17).
- [x] Cleric defense when a boss targets them: Divine Shield, replacing Blessing (2026-11-17).
- [ ] Can AI pixel art hit the monster art bar, or do we commission the four bosses?
- [ ] PixelLab terms require Open RAIL-M compliance: review what that means for shipped art before App Store / Google Play submission.
- [ ] Verify DQL `ORDER BY` / `LIMIT` for the leaderboard query.
