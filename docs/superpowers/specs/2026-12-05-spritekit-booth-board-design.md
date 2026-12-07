# The booth board in SpriteKit: registration, bracket and champion

Date: 2026-12-05. Owner decisions are marked **(owner)**; calls I made are marked **(my call)**.

## Where this sits

This is **project 2 of 6** in moving the Apple apps to SpriteKit (order in `docs/superpowers/specs/2026-12-04-spritekit-duel-and-hit-effects-design.md`). Project 1 built the SpriteKit duel, the booth's live match (`BoothDuelScene`) and the shared C++ effects module `cpp/fx`. This project moves the rest of the iPad booth's display. It builds on the uncommitted `pvp-tournament-rules` working tree (protocol 13), PR #7.

## Why

- **The booth is the show (owner).** It is watched from across an event hall. These screens must look as good as SpriteKit can make them: a redesign, not a straight port.
- **Motion that means something, plus a little life (owner: option B).** Things move when the tournament changes (a person registers, a result lands, a champion is crowned), and the screens breathe gently in between, so the booth looks alive from across the room.
- **"It's a SpriteKit demo app" (owner, project 1).** Apple screens are as much SpriteKit as possible.

## What the owner approved

The mockup `motion-proposal.html` (brainstorm session `.superpowers/brainstorm/27656-1796515650/`), with one change:

- **The look stays the booth's approved look (owner):** the brown `message_frame` / thin brown tile frames, the purple panels, gold, the three PixelLab backdrops (`booth_hall`, `booth_bracket`, `booth_champion`), the portraits, Pixelify Sans. Layout B for registration, the sports bracket, the gold-framed champion cards, all as today.
- **The ping graph stays today's line (owner):** one line through the one-second readings that rises and falls with the round trip, each stretch in its `PingBand` colour, broken at gaps, with the dashed 150 ms line. It scrolls left as readings arrive. (The mockup's bars were a stand-in.)
- **Motion, per screen (owner):**
  - **Registration:** embers drift up over the hall; a new person's tile drops in with a gold flash and the count bumps; the ping graphs scroll; a tile waiting for a partner breathes.
  - **Bracket:** when a result lands, the winner's row flashes and a spark runs the line gold to the next match; the called (UP) match breathes; embers over the crowd.
  - **Champion:** on arrival the cards rise in and a confetti burst falls (pixel squares drawn in code); then slow light rays behind the cards, a shimmer across CHAMPION(S), the cards float gently, and a little confetti now and then.
  - **Reduce Motion:** no ambient motion; events appear at once, with a short fade at most.
- **Approach A (owner):** one booth board scene for everything outside the live match (below).

## Goals

- The booth's **idle, registration, bracket and champion screens** are one SpriteKit scene, with the motion above.
- **The bracket under a finished match's result** is SpriteKit too, with the same bracket node.
- **Screen changes are animated inside the scene** (registration → bracket at START, bracket → champion at the final's result, and back on PLAY AGAIN / CHANGE RESULT).
- **CHANGE RESULT keeps working (owner):** every correctable match card is tappable and opens the same SwiftUI `HostCorrectionSheet`; the champion's CHANGE RESULT button does the same for the final.
- **VoiceOver keeps what the screens have today** (list under Constraints).

## Non-goals

- **The staff sidebar stays SwiftUI (owner).** So do the sheets and alerts it opens (CHANGE RESULT, FORFEIT, RESTART) and the RESUME card in the sidebar.
- **The live match (`BoothDuelScene`, `HostDuelView`) is not reworked.** It is only touched where the bracket under the result is placed.
- **No rule, text, balance or wire change.** Protocol stays 13. No new shared Kotlin.
- **No sound.** The booth plays none today.
- **No new PixelLab art.** Sparks, embers, confetti, rays and glows are drawn in code. If the builder finds a design needs a sprite, ask the owner first.
- **The player's tournament screens** are project 3.

## Anti-goals

- **The booth costing the match pace.** The iPad hosts the matches. These screens never show while a match counts down or plays (the board switches to `HostDuelView` from the countdown until NEXT MATCH), but they do show while a match is only called and phones connect, and right after a result while the result writes. Their motion must not move the booth-ping gates (28 ms live gap, 336 ms round trip; `docs/tournament-fanout.md`).
- **Motion that lies.** An animation must never show a result, person or winner the document doesn't have. Replays of old events after a relaunch count as lying (see "Events").
- **Showing players as "P3"** or by slot or player id.
- **Losing a CHANGE RESULT tap** to a scroll, an animation in flight or a transition.

## Constraints

- **Words.** Every word comes from where it does today: `TourneyHostText` (`HostText`), `TourneyHostBoard` (title, steps, count line, teams line), `TourneyHostLadder` (title, next line, round titles, sides, tags, `bracketWin`, `spoken`), `Ladder.championsLine`, `championTitle` / `championsTitle`, `pingLegend`, `waitingForPartner`, the ping words (`PingReading`), `idleTitle` / `idleLine` / `opening`, `launchLine`, `saving` / `stillSaving`, `changeResult`. Numbers with units through `BoothStyle.ms`. No new words are expected; if one is needed, it goes in the shared Kotlin `HostText` (an existing screen's word) or, for an effect word, `cpp/fx` (project 1's rule), and the owner is told.
- **Names.** Hero names, never "P<n>".
- **Where the new code goes (my call).** The booth is Apple-only, so the scene, its nodes and its motion are Swift (RRNet `Booth/` folder, next to `Duel/`). The pure parts (what changed between two boards or ladders, the bracket fit, the scroll target) go in RRFormat with Swift Testing tests, as `BracketLayout` does. Nothing here is shared with Cocos, so nothing goes in `cpp/`. If the builder finds a rule Cocos will need (for example in project 3's phone ladder), raise it rather than writing it twice.
- **Accessibility, kept from today:**
  - headers: the board title, each round title, CHAMPION(S);
  - registration: each join step as one element ("1, Open Rune Raid on your phone"), the count line, the teams line, each tile's header, each person as one element (name, class, reading), the legend;
  - bracket: each match card one element with `match.spoken(won:against:)`; a correctable card is a button with the hint CHANGE RESULT; the next line and the panel lines;
  - champion: each champion card one element (name, class), the name-only card, the final's line, the CHANGE RESULT button (dimmed while locked) and the saving line;
  - the idle title and line.

  The scene's elements are exposed through the `DuelSKView` accessibility override and stable-id elements, as `DuelAccessibility` does. Decorative motion (embers, rays, confetti, sparks) is hidden.
- **Reduce Motion** is `MotionPreference` (live, mid-screen too): ambient motion off, event animations replaced by an instant change or a fade of 0.2 s at most, transitions a crossfade.
- **No per-frame allocations.** Embers, sparks and confetti come from pools made once (or one `SKEmitterNode` each, made once); no node or texture is made per frame; text and paths are rebuilt only when their content changes. The ping graphs redraw once a second, as today.
- **Pace (my call).** The board view runs at 30 fps (`preferredFramesPerSecond`, as `BoothDuelView`) and is paused, not torn down, while the live match shows, so it costs nothing then and comes back instantly. Ambient effects are capped (about 40 embers, 120 confetti squares at the burst, then about 1 per second).
- **Platforms.** The host runs on iPad and Mac: touch on iPad, mouse, trackpad and scroll wheel on the Mac. The booth's size rule stays `BoothStyle.scale` (700 × 620 point design, 0.8–1.8), text follows that scale, not Dynamic Type (as project 1's booth scene).
- **Simulators** are fine for the UI. Isolated simulator runs stay off the lab mesh (Bluetooth-only host, all bots).
- **Hardware.** Every finished change ends on the physical lab devices; ask the owner which are free first (the lab is shared).

## Approaches considered

- **A. One booth board scene for everything outside the live match (picked, owner).** Idle, registration, bracket and champion are layers of one `SKScene` in one SKView; screen changes animate inside the scene; the bracket is one reusable node, also shown under a finished match in a small SKView of its own. `BoothDuelScene` stays as project 1 left it.
- **B. A scene per screen, switched by SwiftUI.** Smallest step, but a screen change is a hard cut or a plain crossfade (no bracket flowing into the champion), and the ember and texture setup is repeated three times. Not picked.
- **C. One scene for the whole booth, live match included.** The most cinematic (the called card zooming into the live match), but it reopens `BoothDuelScene` and puts this work into the scene that runs while the iPad hosts a match, against the pace anti-goal. Not picked.

## What gets built

### 1. The board scene and its host

- **`BoothBoardScene`** (RRNet), hosted by a `BoothBoardView` (an `UIViewRepresentable` / `NSViewRepresentable` over `DuelSKView`, as `BoothDuelView`). Each SwiftUI update hands the scene a value `Input`; the scene refreshes only what changed.
- **Its `Input`** is everything the four screens read today, as plain values: which screen (idle, registration, bracket, champion, "started/over, unreadable"), the board, the ladder, the frozen rows, the panel lines, the text, `BoothPing` (or its readings), whether staff are locked, the saving line, which matches are correctable, the champions and line, the format, `launchLine`. Callbacks: `onCorrect(matchID)` and `onChangeResult()`.
- **`HostTournamentBoardView`** shows `BoothBoardView` for every state it doesn't hand to `HostDuelView`, keeps `@State correcting` and the `.sheet` as today, and wires the callbacks to it. While `tournament.booth != nil` it shows the live match as today; the board view stays alive (hidden and paused) under it **(my call)**, so coming back after NEXT MATCH is instant and the scene can play the result that just landed.
- **Layers:** the backdrop (cross-fading between hall, bracket and champion art under the dark wash, lighter at the top, as `BoothBackdrop`), the ambient layer, the screen layers, the effect layer on top.
- **The two small states move too (my call):** idle ("PVP TOURNAMENT", the idle line or "opening", `launchLine` in the warn colour) and "started/over but the bracket can't be read" (the board title alone). Both over the hall backdrop with embers.

### 2. Registration (layout B)

- Same layout as `BoothRegistrationView`: the title on top; the steps card (about 27 % wide: numbered gold discs, the steps, the count line, the teams line); a two-column grid of tiles from `BoothTiles.of` (moved to RRFormat or kept, builder's choice); the ping legend along the bottom (`pingLegend`, the three swatches with their bounds, the dashed 150 ms line).
- **Tiles:** header (team name, `waitingForPartner`, or none in 1v1), a ping row per person (portrait, name · class, reading, the 60 s line graph; none for a bot; `BoothPingGraphNode` from project 1). A bots-only tile has the quiet frame; an over-limit tile is faded to 0.6.
- **Motion:**
  - a new tile drops in from above with a gold flash; a person joining an existing tile (a partner) slides in inside it, the tile grows and its header changes with a short gold flash;
  - a tile that leaves (a removed entry, a team split) fades and shrinks out, and the grid closes up with a short slide;
  - the count line's number bumps (scale and brighten) when it changes;
  - a `waitingForPartner` tile breathes (a slow gold glow);
  - the graphs scroll left once a second as readings arrive.
- **Many entrants (up to 40):** today the grid scrolls vertically. In SpriteKit (my call): the grid scrolls with a drag / scroll wheel and, when it overflows, drifts slowly down and back up on its own after 10 s without a touch, so the whole room is seen from across the hall. Reduce Motion: no drift.

### 3. The bracket

- **One `BoothBracketNode`** draws round titles, lines and match cards from `BracketLayout` (RRFormat) and the `Fit` rule of today's `BoothBracketView` (moved to RRFormat so it can be tested): the largest scale up to the booth's that fits, spare room widening the cards up to a quarter and the row gaps up to 2.5 cards; above 16 entrants never below `BracketLayout.minScale` of the booth's scale.
- **The screen** (between matches and while a match is only called): the ladder title, the next line and the panel lines, then the bracket, over the darkened crowd (`booth_bracket` plus today's 0.3 black).
- **Match cards** as `BoothMatchCard`: both sides' portraits (both members in 2v2) and names; a side not known yet the muted placeholder (two lines allowed), no portrait; the winner gold with WIN, the loser faded to 0.45; the live match a gold border with a soft glow; the called match a gold border and the shared tag (UP / LIVE) on the top edge; the next to call a thin gold border; a match with neither side known the quiet purple frame. A correctable card has the dashed gold outline (it may march slowly; static under Reduce Motion).
- **Lines** right-angled, a dark edge under every line, brown, gold once the feeding match has a winner, gold drawn over brown.
- **Motion:**
  - **a result lands:** the winner's row flashes gold, WIN pops in, the loser fades; a spark runs the line from that card to the next, turning it gold behind it; the next card's side changes from the placeholder to the winner's portrait and name with a short flash;
  - **a result is changed** (CHANGE RESULT, PLAY AGAIN): the line that is no longer gold fades back to brown, the new winner's line runs gold; a match put back to pending loses its winner the same way;
  - the called (UP) match breathes; the live match's glow pulses slowly;
  - embers over the crowd.
- **Big brackets (above 16 entrants):** the bracket scrolls both ways with a camera (drag on iPad; drag, trackpad and scroll wheel on the Mac); the round titles stay pinned on top and move sideways with their columns. It glides to the live or called match (else the next to call) when that changes, as `scrollToPlay` does today; after a person scrolls, it doesn't glide again until 10 s without a touch **(my call)**.
- **Taps:** a tap (not a drag) on a correctable card calls `onCorrect(matchID)`. The card's whole frame plus a few points is the target. A tap during an animation still counts.

### 4. The bracket under a finished match

- While a match shows its result, `HostDuelView` is followed by the bracket, fitted to the booth's width; a big one scrolls sideways only, as tall as it needs, inside the board's vertical SwiftUI scroll (today `BoothBracketView(space:)`).
- **It becomes a `BoothBracketView` hosting `BoothBracketNode` in its own small SKView (owner, approach A)**, with the same cards, lines, taps and accessibility. It plays the result's motion (the line running gold) when the result lands. The vertical scroll stays SwiftUI; the SKView takes only sideways drags, so a vertical swipe still scrolls the page **(my call; the builder proves it on the iPad)**.

### 5. The champion

- Same content as `BoothChampionView`: CHAMPION or CHAMPIONS, a gold-framed card per winner (portrait, name, class), or the name-only card when the winners can't be traced; the final's line; CHANGE RESULT of the final bottom right with the saving line, dimmed while locked, over `booth_champion`.
- **CHANGE RESULT is drawn in the scene** (the game's `button_frame` nine-slice, as `PixelButton`) and calls `onChangeResult()` **(my call, SpriteKit first)**. It is a VoiceOver button.
- **Motion:**
  - **arrival** (the final's result lands while the bracket shows): the final's card lifts and glows, the backdrop cross-fades to the throne room, the champion cards rise in one after the other, the title stamps in, and a confetti burst falls;
  - **after that:** slow light rays turning behind the cards, a shimmer across the title every few seconds, the cards float gently out of step, a confetti square now and then;
  - **leaving** (PLAY AGAIN on the final reopens the tournament; CHANGE RESULT to the other side): back to the bracket, or the cards swap to the new champions with a fresh burst.

### 6. Events and transitions

- **What counts as an event (my call):** the scene compares each new `Input` with the last one it showed: a new or removed person or tile, a count change, a match gaining, losing or changing its winner, the stage changing (registration → running → done, and back). The comparison is pure (RRFormat, tested): given two boards or two ladders it lists what changed.
- **No replays (my call):** the first `Input` the scene sees (app launch, a relaunch with RESUME, the board coming back after the live match for the first time in a launch) is shown as it is, with no events. After that, events play. When the board comes back from the live match, the result that landed while it was hidden plays once.
- **Busy moments:** several events at once (bots added by `RR_TOURNEY_BOTS`, `RR_TOURNEY_ADVANCE=all`) are staggered a little and capped: beyond about 6 at once, the rest appear without their animation, so a test switch doesn't make a minute-long show.
- **Transitions:**
  - **registration → bracket (START):** the tiles fade and fall away while the backdrop cross-fades to the crowd and the bracket's columns arrive left to right;
  - **bracket → champion:** as in section 5;
  - **back to the start (CANCEL, NEW TOURNAMENT, RAID):** a crossfade.
  - Reduce Motion: every transition is a 0.2 s crossfade.
- **Taps during a transition** go to the screen being shown, never to the one leaving.

### 7. What goes away

The SwiftUI views the scene replaces are deleted once nothing uses them: `BoothRegistrationView`, `BoothTeamTile`, `PingRow`, `BoothBracketView` (the SwiftUI one), `BoothMatchCard`, `FramesLayout`, `HostBracketView`, `BoothChampionView`, and `BoothCard` / `BoothBackdrop` / `PingGraph` / `WatcherChip` if no SwiftUI user remains (`PingGraph.empty` and `BoothStyle` move or stay for the SpriteKit code). The builder lists what was deleted and what stayed, and why.

### 8. Tests, docs and checks

- **Pure tests (RRFormat, `swift test`):** the event comparison (boards and ladders, including a changed result and PLAY AGAIN), the bracket fit, the scroll target, the event cap.
- **Scene tests (`tools/rrnet-view-tests.sh`, a new `BoothBoardSceneTests` suite, headless on the Mac):** each screen's node tree for 1v1 and 2v2, 4 / 8 / 16 / 32 entrants; the accessibility elements and their labels, hints and button traits (the list under Constraints); a correctable card's tap calling `onCorrect`; no event on the first input; a result producing exactly one gold run; Reduce Motion leaving no ambient node running; text fitting at the smallest and largest booth scale.
- **Screenshots** of each screen and transition on the iPad simulator (13-inch and 11-inch, both orientations) and the Mac host window.
- **Docs:** guide 06 (the booth screens are SpriteKit; the motion table; Reduce Motion), guide 09 (known limits), guide 02 if a test recipe changes, STATUS, AGENTS.md (the booth screens line), the rune-raid skills.
- **Full check:** `tools/build-all.sh` (13 × PASS), `./gradlew :shared:simulate`, `./gradlew :shared:simulateArena`, the view tests, then hardware.
- **Hardware run (ask the owner for devices first):** the physical iPad host runs a 2v2 and a 1v1 tournament with phones and bots: registration filling up (people joining, partners pairing, a removal), START, results landing, a CHANGE RESULT from a bracket card and from the champion screen, PLAY AGAIN on the final, the champion screen; VoiceOver on the iPad over each screen; Reduce Motion on the iPad. The booth-ping gates hold with the board showing between matches; if a USB cable is available, the iPad's frame time is recorded over the board's ambient motion. The iPad ends launched with only `RR_HOST_CODE=LABX`, in RAID, nothing open.

## Left to the builder

- File split, node class names and the exact `Input` shape.
- Embers and confetti as pooled sprites or `SKEmitterNode`s (made once either way); rays as one rotating textured sprite.
- Exact timings and easing of each animation (keep each event under about 1 s; the champion arrival may take up to about 2.5 s).
- Whether the tile grid keeps `BoothTiles` in RRNet or moves it to RRFormat.
- How the under-result SKView passes vertical drags to the SwiftUI scroll on iPad and Mac.
