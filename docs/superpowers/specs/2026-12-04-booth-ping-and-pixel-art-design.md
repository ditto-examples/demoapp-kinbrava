# Tournament booth: player ping and a pixel-art redesign

Date: 2026-12-04. Owner decisions are marked **(owner)**; calls I made are marked **(my call)**.

## Order

This work goes first, before the PvP hit-effects phase **(owner, 2026-12-04)**. It builds on the current `pvp-tournament-rules` working tree (phase 7 and the Cocos parity work, uncommitted). If it raises the protocol, it takes 13, and hit effects take the number after it.

## Why

The iPad booth is what people at the event see from across the room. The owner wants it to look like a game and not a settings page: pixel-art backdrops, framed cards, players shown with their art. Staff also want to see each player's connection to the booth, and how it changes over time, so a player whose link is getting worse can be spotted before a match.

## Goals

- **Ping graphs (owner).** Every person in the tournament shows their current ping to the iPad and a graph of the last 60 s. That covers players registering and waiting, the fighters, and the watchers.
- **Booth screens redrawn with framed cards over pixel-art backdrops (owner):**
  - registration;
  - the live match;
  - the bracket;
  - the champion.
- **Smaller text than today (owner)**, so more fits on the screen.
- **A sports-style bracket (owner):** match cards in columns by round, with standard lines joining each pair of matches to the match their winners play next.

## Non-goals

- The phones' own screens don't change. The only phone change is when they link to the iPad.
- The Raid booth and the Arena don't change.
- No new tournament rules, formats or staff actions.

## Anti-goals

- Making the tournament less reliable for a nicer screen. The extra links must not hurt the fighters, the most important traffic, and above all not on Bluetooth (see Constraints).
- Hard-coding player-facing words in Swift.
- Showing players as "P3" or by slot.

## Constraints

- **Words come from the shared rules.** Every word the booth shows comes from shared Kotlin, the same `Registration` / `Ladder` / `Watch` rules the booth uses today; Swift reaches them through the existing adapters (AGENTS.md). New lines are added there with tests:
  - "not linked";
  - the watcher strip's title;
  - "Winner of semi-final 1" and the other placeholders;
  - "CHAMPIONS" and the final's line.
- **Names.** Players are named by hero name, and teams as "Vex & Mara".
- **Twins stay in step.** The phone rules that decide when to link are twins: RRFormat `TourneyMatchGate` / `TourneyMatchClientCore`, and android/core. Change them together, with shared test vectors.
- **Both phone apps.** The phones are the Swift player and the Cocos Android player (android-cocos, kotlinDitto). Both get the linking change. The cppDitto flavor stays out of scope but must still compile.
- **Bluetooth.** The tournament fan-out measurements (`docs/tournament-fanout.md`) found that on Bluetooth only, even the fighters failed once other phones streamed to the host. So the watch cap in force is 0 there.
- **Art.** PixelLab is approved for this work **(owner)**, through `tools/art/` as usual. No other PixelLab work.
- **Hardware.** Every finished change ends on the physical lab devices, the same as the rest of the tournament work.

## Approaches considered

The screens have one sensible build: SwiftUI in the host's existing tournament views. The choice was how registered phones stay linked so they have a ping.

- **A. Linked while the Tournament screen is open (picked, owner).** A registered phone keeps the match link to the iPad open whenever its Tournament screen shows. Off that screen, or locked, it shows "not linked" with a gap in its graph.
  - Phone and battery use stay as today.
  - It reuses the link the match already uses, which has been tested on hardware.
  - The gap itself tells staff something useful.
- **B. Linked from registration until the tournament ends, on any screen.** It always gives a ping, but needs a background link that iOS and Android limit, costs battery, and is a new kind of link apart from the match link. Not picked.
- **C. Ditto presence instead of a link.** Presence says a peer is on the mesh but carries no round-trip time, so it can't draw a ping graph. Dropped.

## What gets built

### 1. Linking (approach A)

- **Phones.** A phone whose hero is in the open registration or the running tournament (an entrant) keeps the iPad link (`rr_ctrl`, the hub the match client already uses) open while its Tournament screen shows. That includes the lobby, the ladder, waiting between matches and after it is knocked out.
  - Today the link opens only when the phone's match is called or it watches.
  - Leaving the screen (or CLEAR PLAYERS) closes the link, unless a match or watching needs it. The existing gate rules for matches and watching stay as they are.
- **The iPad.** The host already pings every open stream once a second, and keeps the last 60 round trips for each peer (`StreamHub` peer state `rttHistory`). It has to know which peer is which player:
  - The phone's hello already carries its player id.
  - The host keeps a map from player to peer for linked entrants who aren't fighting or watching, alongside the fighters' and spectators' maps it has today.
  - An entrant on this link gets no State, no seat and no spectator place, and doesn't count against the watch cap.
- **Wire format (my call).** Reuse the existing `TourneyHello`, without a new field, if the host can tell an entrant from a stranger by the document (the hello's player id is an entrant of the tournament). If that can't be done cleanly, add one field and raise the protocol to 13 on both platforms with fixtures, per AGENTS.md. Either way, the builder records which in the plan.
- **Bluetooth (my call).** While the host is on Bluetooth only (the same test as `TourneyMatchCore.effectiveWatchCap`), it doesn't keep idle entrant links: it answers them so the phone doesn't hold the link open. Fighters and watchers behave as today. Idle tiles then show a "Bluetooth only: no ping" line instead of a graph.
  - **Why:** the anti-goal. Measured fan-out on Bluetooth broke the fighters.
  - **Cost:** on Bluetooth only, registration shows no ping.
- **Who counts as an entrant (builder note).** During registration the match engine has no tournament to check a hello against, because it only reads a running tournament. Entrants are known from the registration side (`TournamentHost`'s entries, whose documents already carry each phone's `peerKey`) until START, and from the frozen bracket after it.
- **Bluetooth retry (my call).** After a Bluetooth-only refusal, the phone closes the link and tries again every 30 s while its Tournament screen shows, so it links again if the host leaves Bluetooth-only. If this needs a new reason on the welcome, that is the wire-format change above (protocol 13).
- **Load (my call).** An idle link costs one Ping and one Pong a second. A tournament has at most 32 entrants (`Bracket.MAX_PLAYERS`), and in the fan-out runs many phones reached the host through other phones. So:
  - **Cap:** at most 16 idle entrant links at once. Any beyond the cap are refused like on Bluetooth, and their tiles read "no ping (busy)". Fighters and watchers never count against it.
  - **Pause:** while a match is counting down or live, idle links stop being pinged by the host (their graph shows a gap). Fighters' and watchers' pings carry on.
  - **Gate for the lab run:** with 8 or more idle phones linked on LAN plus a live match, the fighters' `max gap ms live` and RTT must stay within the phase-5 iPad measurements (`docs/tournament-fanout.md`). If they don't, lower the cap until they do, and record the number.
- **Timed samples (builder note).** The hub's `rttHistory` keeps up to 60 samples with no times. It outlives a closed link, and the peer leaves the hub's list 30 s after it was last seen. A graph with real gaps needs timed samples kept per player, not per peer, so a new peer key for the same player continues the same graph.

### 2. The ping display

- **One shared view.** A ping row is the hero portrait, name and class, the current ping and a 60 s graph under it.
  - Colours: green under 60 ms, yellow under 150 ms, red at 150 ms or above.
  - A dashed line marks 150 ms on the graph. Where samples are missing (not linked) the graph has a gap.
  - The thresholds live in one place in RRFormat, with tests. The colours reuse `PingColor` if it already has these steps; otherwise that type is extended.
- **Bots** show "BOT" and no graph.
- **Where it shows:**
  - every person tile on registration;
  - each fighter card in the live match;
  - each watcher chip.
- **Not on the bracket (my call).** The bracket shows no ping, so it stays easy to read.

### 3. The screens

Mockups (git-ignored, from the brainstorm): `.superpowers/brainstorm/54340-1796418617/content/` (`registration-v3.html`, `live-match.html`, `bracket-v2.html`, `bracket-champion.html`). The shapes below are binding; the exact sizes are the builder's.

- **Registration (layout B, owner).**
  - The title runs along the top.
  - On the left (about 27% wide) is a tall framed card with the three numbered steps and the count line.
  - On the right is a two-column grid of tiles. A 2v2 team is one tile with a team-name header and both people's ping rows. A player still looking for a partner has a tile headed "waiting for a partner". In 1v1, each person is a tile.
  - A legend for the ping colours runs along the bottom.
  - The backdrop is a new pixel-art hall.
- **The live match.**
  - The arena stage stays on top, shorter than today. It shows the arena name, the round and match, both team names and the clock.
  - Below it, the two teams sit side by side, each fighter on its own card: portrait, name, class, current ping, HP bar and the ping graph.
  - Then the hit log, in smaller text.
  - At the bottom, a watcher strip ("WATCHING (n of cap)"), with a small chip per watcher: portrait, name, ping and a small graph.
  - 1v1 has one card per side.
- **The bracket (owner).**
  - Columns by round (round 1, … semi-finals, final), each match a framed card with both entrants (portrait and name, or both team portraits in 2v2).
  - Standard right-angled lines join each pair of matches to the match their winners play next. A line turns gold once its winner has gone through.
  - The live match glows gold with a LIVE tag. Winners turn gold with WIN, losers fade. An undecided slot reads "Winner of semi-final 1" (from the shared rules).
  - A line along the top says the next match (`HostLadder.nextLine`). No time-left line: the shared rules estimate time only for the whole bracket before START (ruling, Task 7).
  - The backdrop is a new pixel-art arena crowd.
  - **Large brackets (my call):** up to 16 entrants fit without scrolling. Larger brackets shrink the cards down to a floor, then scroll horizontally, and the live match is kept in view. They also scroll vertically, because 16 round-1 cards don't fit the iPad's height at the 0.7 floor; the round titles stay pinned on top (Task 7 fix 1).
- **The champion (my call on timing).** The champion screen is the done view. It replaces the final's result view the moment the tournament is done, and stays until NEW TOURNAMENT, CANCEL or RAID, as the final's result does today. CHANGE RESULT and the other staff controls stay on it. Nothing alternates with the bracket.
  - A "CHAMPIONS" title, the winners on gold-framed cards (portrait, name, class), and the final's result line.
  - The backdrop is a new pixel-art throne room.
- **Unchanged:** the staff controls (NEXT MATCH, START MATCH, FORFEIT, RESTART, CHANGE RESULT, RESUME, CANCEL) keep where they are and how they behave. They only take the new card and frame style.
- **Text** is set about 40% smaller than today's booth text; the builder checks it can be read at arm's length on the iPad mini.
- **The look** uses the bundled Pixelify Sans and the existing palette (gold `#f4cf6b`, brown frame `#8a5a2b`, purple panels). Frames reuse the game's existing UI frames (`art/ui/`) **(my call)**.

### 4. Art (PixelLab, approved)

- **Three new booth backdrops (my call), one generation each:** a tournament hall (registration), an arena crowd (bracket) and a throne room (champion).
  - They are made with `tools/art/` as a new set, with prompts in the set's JSON, reviewed in the gallery, and installed into the host app.
  - The live match keeps the match's own arena backdrop.
- **No new frames, unless the builder finds the existing frames don't read at the new size.** In that case, ask before making them.

### 5. Docs and tests

- **Tests:**
  - the new shared text and the link rule, with twin vectors;
  - the ping thresholds;
  - the host's entrant-peer map.
- **Docs:** guide 03 (the link), guide 06 (the booth screens), guide 09 (the Bluetooth trade-off), AGENTS.md, the rune-raid skills and STATUS.
- **Full check:** `tools/build-all.sh`, then a lab run on the physical iPad host. Run a 2v2 and a 1v1, with at least 8 linked phones on LAN, and check the graphs, the gaps when a phone leaves its Tournament screen, and the host's load lines. Also run one Bluetooth-only registration to see the "no ping" line.

## Left to the builder

- Exact sizes, spacing and the graph's drawing (SwiftUI `Canvas` or `Path`).
- How the bracket's lines are laid out in code.
- Whether the wire format needs the new field (see Linking). Record it in the plan.
- The shared-text names, in the existing rule files.
