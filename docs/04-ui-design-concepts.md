# 04 — UI Design Concepts

Concepts from the mockup canvas: https://claude.ai/artifact/2kx43SyThVKkDQxupKL1Wo. The canvas is a first pass to lock features, not final visual design. Sprites and art are labelled placeholders.

## Visual language

- Dark dungeon base (`#14101C` background, `#241B33` panels, `#0D0A14` bars), chunky 3–4 px black borders, square corners.
- Fonts: Pixelify Sans for UI text, Silkscreen for small-caps labels (both Google Fonts, OFL — confirm before shipping).
- Elements: Fire `#FF7A45`, Ice `#5CC8FF`, Holy `#FFD75E`, Poison `#8BE36B`, Physical `#D6CFE3` — always paired with an icon or label.
- Player colors: P1 orange, P2 blue, P3 gold, P4 purple. Power bars: Action orange, Mana blue, Holy Light gold.
- Weakness glow = colored outline + outer glow on the sprite; cards that would trigger a combo lift and glow.
- Touch targets ≥ 44 px; every gesture has a tap fallback.

## Raid · Host (iPad or Mac, 1194×834 concept)

| Screen | What's on it | Streams / docs |
| --- | --- | --- |
| Lobby | Logo, QR + join code, 4 player slots (name, portrait, class, device, ready), team name, bracket badge (Duo/Trio/Squad with scaling summary), big 5→1 countdown once everyone is ready, Leaderboard mode, Booth settings (PIN) | `tables` doc; Hello on both topics |
| Room battle | Wing + room + door badge, team name, score, run timer; background; monsters with weakness glow, HP and timer chip; teammates' aim reticles; damage numbers; combo banner; loot drop; party lineup (front/back rows) with HP and class power bar; "Show the mesh" overlay | State out (10 Hz), Aim in (15 Hz), Cast/CastResult, ItemClaim/ItemAwarded |
| Door vote | 3 doors (Elite / Treasure / Mystery) with wing hint, live hover dots per player, vote counts, countdown | DoorHover (rr_live), Vote (rr_ctrl), PhaseChange |
| Boss fight | Boss name + big HP bar, boss bonus counter; giant boss sprite with weakness chip and special-move chip; "TARGETING SAM 2.1s" banner; guard-in-progress panel; Interrupts-left panel; lineup with GUARDING / DIVING states | Targeted, CatchPrompt (dive), Cast (Interrupt) |
| Results | Final score, score breakdown, bracket rank and gap to next team, badges, "run saved and syncing" note, Play again / Back to lobby | `runs` doc |

## Raid · Phone (390×844 concept)

| Screen | What's on it |
| --- | --- |
| Join | Raid/Arena switch, table + connection status, **your name** (text field), team name + reroll, **portrait picker**, class grid (bar type, role, stun name, taken-by), class blurb, Ready / Not Ready toggle, 5→1 countdown when everyone is ready |
| Hand | Mini monster strip mirroring glows, combo hint ("Ghoul frozen — Shatter 0.8s"), drag area, loot TAP button, HP + power bar, Interrupt button (boss only), hand of 4 with combo card lifted, "next" preview |
| Catch a heal | "Heal incoming from Sam", glowing orb, swipe-up arrow, timing bar with sweet spot (Miss 15 / Catch 30 / Perfect 45), tap fallback |
| Boss targets you | Full-screen warning with countdown, guard's portrait at the edge, "swipe toward Aaron" with dive window, consequence line, Interrupt button, dimmed hand, tap fallback |

## Arena · Phone

| Screen | What's on it |
| --- | --- |
| Lobby | Raid/Arena switch, nearby matches synced over the mesh (format **1v1 / 2v2**, slots, hops away), join-as-class, player name + reroll, **portrait picker**, Create match (pick 1v1 or 2v2) |
| Battle | Format + team + match timer; opponent cards (portrait with weakness glow, HP, "aiming at you", stun-immune); partner strip (2v2 only); INCOMING banner; item drop with TAP FIRST and judge label; your HP, power bar and current weakness; stun button with charge pips; hand of 4 including the self-heal card |
| Stunned | Stun effect overlay (class-specific), countdown, what you can't do, item someone else grabbed, the 6 s immunity ring explainer, greyed hand and stun button |

## Leaderboard mode (Mac, 1440×900 concept)

Logo, event + date, prize panel; tabs Duo / Trio / Squad / Arena (Arena splits 1v1 and 2v2); filters This hour / Today / Whole event; ranked table (rank, team, score, time, wings, boss); "live at the booth" table statuses from `tables`/`arenaMatches`; sync status (peer-to-peer + Big Peer); QR to learn about Data Streams.

## Changes since the canvas (to apply in the next mockup pass)

- **Arena is 1v1 and 2v2 only.** Lobby and Create Match show a format picker; the 2v2 partner strip hides in 1v1.
- **Portrait picker in both modes:** a scrollable grid of pixel portraits on Join (Raid) and Arena Lobby, with the selected portrait shown large. Portrait appears on the host lineup, door dots, results, opponent cards and the Arena leaderboard.
- **Monster art needs to carry the host screen:** larger sprites, idle animation, element-colored eyes/aura, attack wind-ups (see 05-art-direction.md).

## Decisions the mockups raised

- Decided 2026-11-17: Raid players type their own name; the run starts after everyone taps Ready and a 5→1 countdown; the Cleric defends with Divine Shield.
- Screens not yet mocked: Arena results, Arena leaderboard contents, booth settings (PIN), reconnecting/"please update" states, portrait picker detail.
