# The SpriteKit duel and PvP hit effects

Date: 2026-12-04. Owner decisions are marked **(owner)**; calls I made are marked **(my call)**.

## Where this sits

This is **project 1 of 6** in moving the Apple apps to SpriteKit **(owner: "it's a SpriteKit demo app")**. The order, agreed with the owner on 2026-12-04:

1. **This project:** the duel, with hit effects.
2. The rest of the iPad booth: registration, bracket and champion.
3. The player's tournament screens: lobby, ladder, YOU'RE UP and the watch card.
4. The Raid on the player.
5. The player's menus: main menu, hero screen, settings and the prize screens.
6. The host's other screens: the Raid table and lobby, System Configuration, and the claim and leaderboard screens.

It is also the "PvP hit effects" phase that STATUS and guide 09 list after phase 7. It builds on the uncommitted `pvp-tournament-rules` working tree (phase 7, the Cocos parity work and the booth ping, protocol 13).

## Why

- **The game should look like a game on every platform (owner).** Today a hit in a duel changes a number and nothing moves on Apple. The Cocos Android player has pops, bursts, bolts and shake, but only in the Arena: its tournament duel gets none.
- **The booth is watched from across the room.** Its live match should show the hits as they land.
- **SpriteKit is the Apple counterpart of the Cocos scenes (owner).** The Apple apps should be "as much SpriteKit as possible".
- **New shared code goes in C++ (owner).** Anything newly shared between the Cocos player and the Swift apps lives in C++. The shared Kotlin is to be moved to C++ in a later project.

## Goals

- **Hit effects, the same on every platform:** the same effects with the same numbers and words, on:
  - the Apple player's Arena;
  - the Apple player's tournament duel (1v1, 2v2, watching);
  - the Cocos player's Arena;
  - the Cocos player's tournament duel (1v1, 2v2, watching);
  - the iPad booth's live match.
- **The Apple player's whole duel is a SpriteKit scene (owner).** That covers both the Arena duel and the tournament duel, on iPhone, iPad and Mac.
- **The booth's live match is a SpriteKit scene.**
- **One shared C++ effects module** for the effect rules, used by the Cocos scene and the SpriteKit scenes.

## Non-goals

- **No other screen moves to SpriteKit in this project.** That includes:
  - the Arena lobby;
  - the Arena's result page (VICTORY with the prize code and "Back to the lobby");
  - the tournament lobby and ladder;
  - the booth's registration, bracket and champion screens;
  - the staff controls around the booth's live match.

  They keep working as they are and move in later projects.
- **No change to the rules, decks, balance or the wire.** Protocol stays 13.
- **No move of the existing shared Kotlin rules to C++.** That is its own later project.
- **No new art from PixelLab.** If the builder finds an effect needs a sprite that doesn't exist, ask first.

## Anti-goals

- **A duel that looks better but plays worse.** That would be any of:
  - losing frames on the iPhone 11;
  - drag-onto-a-hero getting less reliable;
  - VoiceOver losing its "Cast {card} on {name}" actions.
- **The booth's iPad dropping the tournament's pace because of its own effects.** It hosts the match it shows.
- **Platforms that drift apart.** That means hand-copying numbers, colours or effect words into Swift or Kotlin when the C++ module holds them.
- **Showing players as "P3" or by slot.**

## Constraints

- **Names.** Player-facing text names players by hero name, never "P<n>".
- **Text rules:**
  - Existing words keep coming from the shared Kotlin rules, through the existing adapters (AGENTS.md): hit lines, watch lines, banners, the clock's words and INCOMING!.
  - The effect words come from the C++ module **(my call, following the owner's C++ direction)**: BLOCKED!, SHIELD, NO POWER, K.O.!, REFLECT and the weakness "x3!". Today they are typed into the Cocos C++ and the Kotlin event code. Card names in labels (a self-cast's "FIREBALL!") come from the card catalog as today.
- **Platforms.**
  - The Apple player runs natively on iOS, iPadOS and macOS (not Catalyst).
  - The host runs on iPad and Mac.
  - The scenes work on all of them: touch on iOS and iPadOS, the mouse on macOS.
- **Accessibility.**
  - VoiceOver keeps what the duel has today:
    - each hand card's "Cast" action;
    - in 2v2, each hero's "Cast {card} on {name}" actions;
    - the INCOMING! label;
    - the watched winner's announcement.
  - Large text keeps today's cap (the fight's text scale 1.3, the Message card 1.15).
- **Reduce Motion (my call).** On Apple, iOS's and macOS's Reduce Motion setting is the "reduced" level. Numbers, words and the input rings still show. Bolts, bursts, shake, pulses and tweens don't. Android keeps its Game Mode rule (guide 06, "Effects level").
- **The C++ module:**
  - plain C++17 with no Cocos and no Apple types;
  - built by Android's CMake and by SwiftPM;
  - its own unit tests, run in `tools/build-all.sh`;
  - the `cppDitto` flavor must still compile.
- **Hardware.** Every finished change ends on the physical lab devices. Ask the owner which devices are free before any device step.
- **Performance gates:**
  - **iPhone 11:** the SpriteKit duel holds 60 fps through a busy 2v2 with full effects.
  - **iPad booth host:** the fighters' live gaps and round trips stay within the booth-ping run's numbers, 28 ms and 336 ms (`docs/tournament-fanout.md`, guide 03 "Load").
  - **Cocos:** the duel with the new tournament effects keeps guide 06's gate on the Fold5 in both Game Modes (G1 ≤ 5 %, and FrameTimeline missed deadlines for the tournament duel).

## Approaches considered

- **A. SwiftUI effect overlays on the existing screens.** It is the smallest change, but leaves the Apple duel in SwiftUI. Not picked.
- **B. The duel rebuilt in SpriteKit (picked, owner).** The whole duel becomes an `SKScene` that draws everything, including the hand and the drag. A thin SwiftUI `SpriteView` holds it, as `RaidScene` is held today. The shared C++ module gives the effects.
- **C. Effect numbers in the shared Kotlin.** Dropped: the owner wants new shared code in C++, and Kotlin can't reach the Cocos C++ without plumbing.
- **Sharing the drawing too (running the Cocos scene on Apple).** Raised and set aside: the owner wants SpriteKit on Apple.

## What gets built

### 1. The shared C++ effects module

- **Where:** a new top-level `cpp/` folder (for example `cpp/fx/`). It is the home for C++ shared between the Cocos player and the Swift apps from now on **(my call on the place)**.
- **What it does:** it turns duel events into a timeline of effects, then answers "what does each live effect look like at time t?". It knows nothing about nodes, layers or fonts.
  - **Input, a duel event:**
    - the kind: cast, hit, heal, shield, block, knockout or "no power";
    - who acted and who was hit, as a hero (a slot), not "local" or "opponent", so 2v2 works;
    - the card id and its element;
    - the amount;
    - the flags: weakness, siphon, reflected amount, knocked out;
    - a label the caller supplies (a card name);
    - a sequence number.
  - **Input, the anchors:** for each hero, the centre and radius the renderer draws it at, plus "me" and the effects level (full or reduced).
  - **Output, each frame:** a list of drawables, each with kind, position, radius or size, colour, alpha, scale, text and text size. Plus the shake offset, and each hero's displayed HP and power (the tweens).
  - **Rules, moved from the Cocos scene with today's numbers:**
    - the event-to-effect table;
    - pops: limits, scatter, rise, the back-ease scale, fade, and the plain variant;
    - bursts: kinds, durations and radii;
    - bolts: charge, flight, arc and trail;
    - shake: amplitude, decay, and no smaller shake replacing a bigger one;
    - HP: the opponent's tween, my bar's ease and the gold damage trail;
    - power: the gauge's ease and the pip flash;
    - the card lift and spring-back;
    - the result shimmer;
    - the continuous pulses (weakness halo, shields, INCOMING! outline, target ring);
    - what reduced keeps: numbers, words and the 2v2 drop rings;
    - `CombatMotion.h` and the curve helpers;
    - the effect words.
  - **Units:** sizes in points. Android multiplies by density, Apple uses points as they are; text sizes are also multiplied by the platform's text scale.
- **Swift reaches it through a small C interface over the C++ (my call).** SwiftPM builds it as a C target that RRNet imports. This avoids turning on Swift's C++ interop mode, which spreads to every target that imports RRNet, and would meet DittoSwift and the Swift 5 language mode. The builder may use direct C++ interop instead if it builds cleanly in every Apple target and the view tests. Record which, with the reason.
- **Tests:** C++ unit tests (no test framework needed; a tiny runner is fine), built with CMake on the Mac and run as a new `tools/build-all.sh` step after the proto tests. They cover:
  - each event kind's effects, full and reduced;
  - the limits;
  - the shake rule;
  - the tweens;
  - the word table.

### 2. Events on every duel

The module needs events, and today only the Cocos Arena has them.

- **Apple player.** `DuelModel` gains an event list: newest last, each with a sequence number, kept for a short window. It is filled from what the phone already receives:
  - **in the Arena:** `ArenaClient`'s `ArenaHit` (both directions) and casts, plus "not enough power";
  - **in the tournament:** the client core's hit and assist feedback (`TourneyClientFeedback`, from `TourneyHit` and `TourneyAssist`), plus "not enough power";
  - **while watching:** the watch feed's hits.

  The mapping from a hit's fields to a module event is part of the C++ module, so every platform maps the same way **(my call)**.
- **Cocos player.** `CocosDuelAdapter` fills the snapshot's `events` from the same tournament feedback, so the tournament duel, 2v2 and watching get effects. The Arena's event tracker keeps its job, but uses hit fields where it has them instead of parsing the feedback text.
- **Every hero's hits, not just mine (my call).** In 2v2, a fighter's phone shows effects for every hit, including my partner's hits on an opponent. Busy moments drop nothing.
  - Today both client cores (`TourneyMatchClientCore`, Swift and Kotlin) drop hits I'm not part of, and keep only the latest hit taken and the latest result.
  - Both cores therefore gain a numbered list of every hit and assist, alongside the feedback they keep today. Shared test vectors, as for the other twins. It is an extension of an existing rule, so it stays in the cores.
- **The booth uses the host's own match events (my call).** The iPad runs the match (`MatchRun` / `TourneyMatchCore`), so its scene takes every hit and assist straight from there, with no gaps. It does not use the watch feed's newest-6 list. That list stays for the hit log.
- **When a bolt flies in a tournament (my call).** A tournament phone or the booth gets no cast message, only the hit once it has landed.
  - In a tournament, the bolt starts at the hit and takes the bolt's flight time (0.27 s with its charge).
  - The number, burst and shake land when it arrives.
  - The HP bar holds until the impact, then slides. It keeps sliding toward the State's HP, so it never lags more than the flight.

  The Arena keeps today's timing: the bolt leaves at the cast.
- **Nothing new on the wire.** Protocol stays 13. Where the tournament has less than the Arena (my calls):
  - **REFLECT:** `TourneyHit.reflected` is yes or no, so a tournament shows the word REFLECT with no number. The Arena keeps "REFLECT -N".
  - **Siphon:** the tournament has no siphon field, so there is no siphon heal burst there.
- **Tournament events the Arena never had (my calls).** No new words: labels are card names from the card catalog, as the Cocos SHIELD pop already does.

  | Event | Effect |
  | --- | --- |
  | Poison tick | A small "-N" pop in the poison colour, no burst, no shake |
  | A hit taken by a Guard Ally guard | The block burst on the guard, plus the damage pop there |
  | Heal, Divine Shield, Revive, Mana Gift, Guard Ally (`TourneyAssist`) | Heal → the heal burst and "+N". Divine Shield and Guard Ally → the shield burst with the card's name. Revive → the heal burst with the card's name. Mana Gift → the power pip flash on the partner, with the card's name |

### 3. The Apple player's duel scene

- **One `SKScene` for the duel**, hosted by a `SpriteView` (or an `SKView` wrapper, as the mesh graph does) at the three places that show a duel today:
  - the Arena;
  - the tournament fight;
  - tournament watching.

  It replaces `ArenaDuelView` and its pieces in `ArenaViews.swift`. The Arena's lobby, waiting and result pages stay SwiftUI (non-goals).
- **It draws everything the duel shows today, same layout, same words:**
  - the Message card;
  - the arena backdrop;
  - the opponent card or cards, with HP, statuses, WEAK ring, GUARDED, KNOCKED OUT, INCOMING! and aim badges;
  - team captions;
  - the hand and its cards;
  - the party area, with my card, my partner's card, the HP bars and the smooth power gauge;
  - the clock and countdown;
  - watch mode (watch line, watch row, side A's hero, no gauge, no input).
- **Plus the effects from the module.** That includes the HP bars sliding, which the module's tweens give.
- **Layout:**
  - `ArenaDuelLayout` (RRFormat) stays the source of sizes.
  - Art comes from the existing loaders, as `SKTexture`s:
    - portraits, backdrops and card art;
    - UI frames as nine-slice sprites.
  - Text uses `PixelLabel` (Pixelify Sans, with the ligature fix).
- **Input:**
  - **Tap and drag on iOS and iPadOS; click and drag on macOS.** Same thresholds as today: 8 pt to start a drag; in 1v1 a drop on the opponent, a drag up of 90 pt or a flick casts; in 2v2 a drop on a hero.
  - The gold and warn drop rings and `canTarget` behave as today.
  - A layout change mid-drag cancels the drag, as today.
- **VoiceOver:**
  - SpriteKit nodes carry the accessibility labels and custom actions that the SwiftUI views carry today.
  - If a node can't carry something on one platform, an accessibility element over the view does it. The builder names each such case in the plan.
- **Reduce Motion** switches the module to reduced at once, mid-match too.

### 4. The booth's live match

- **The whole `HostDuelView` becomes a SpriteKit scene, inside the staff controls that stay as they are.** It draws:
  - the stage strip: arena backdrop, round and match title, team names, clock, countdown and the result banners;
  - the fighter cards: portrait, name, class, HP bar, ping and ping graph;
  - the hit log;
  - the watcher strip.
- **The look:** the cards and frames look as they do after the booth-ping project.
- **Ping:**
  - The ping numbers and graphs come from `BoothPing` as today.
  - The graph is drawn as a SpriteKit path.
  - The ping colour steps (`PingBand`) and the 60 s window are unchanged.
- **Effects:** the host's own match hits (section 2) play on the stage and on the fighter cards (pops, bursts, shake on the card that was hit, HP sliding), at booth size. Bolts fly between the fighter cards.
- **No Reduce Motion question on the booth:** it follows the iPad's setting like the player.

### 5. The Cocos player

- `ArenaShellScene` uses the C++ module for the event table, the effect timelines, the tweens and the words. Its drawing code stays Cocos, so it looks the same as today.
- The tournament duel, 2v2 and watching get the effects (section 2). 2v2 targets are heroes by slot: today's "local / opponent" sides are not enough there.
- **The Arena replay is the regression check (my call).** `--es arenaReplay rogue_mage_v1` must look the same before and after the move to the module. Before changing the scene, the plan takes screenshots at fixed replay moments, and compares them after. Moving from "local / opponent" to slots must not show.
- The `cppDitto` flavor compiles. Its Arena session event code switches to the module's words if it shares the same path. Otherwise it is left alone and recorded.

### 6. Docs and checks

- **Docs:**
  - AGENTS.md: the C++ module, and the rule that new shared code and words go in `cpp/`;
  - guide 01: the new build step;
  - guide 06: the duel scene, the booth scene, the effects table, and Reduce Motion as Apple's reduced level;
  - guide 09: known limits;
  - STATUS;
  - the rune-raid skills.

  Guide 06's "SwiftUI, no SpriteKit, no animated hits" lines for the booth and "Stage 1 adds no motion" go.
- **Full check:**
  1. `tools/build-all.sh`, with the new C++ step;
  2. `./gradlew :shared:simulate`;
  3. `./gradlew :shared:simulateArena`;
  4. then the hardware.
- **Hardware run** (ask for devices first):
  - the iPad host running a 1v1 and a 2v2 tournament, with the iPhone 14, iPhone 11, Fold5, Pixel 10a and the Mac player as fighters and watchers;
  - an Arena duel on iPhone and on Cocos;
  - VoiceOver and TalkBack checks of the cast actions;
  - Reduce Motion on one iPhone;
  - the performance gates above.
  - If the iPhone 11 isn't free, the gate runs on the lowest Apple phone that is, and the report says so (my call).

## Left to the builder

- **Code layout:** the module's API names and file split; the C bridge's shape. Record in the plan whether C++ interop was used directly.
- **Drawing:**
  - how drawables become nodes (a node pool is expected: no node churn per frame);
  - shapes as pre-rendered textures or `SKShapeNode` where few.
- **Hosting:** whether the duel is one scene class with modes or a few, and how it's hosted.
- **Tests:** how the scenes are tested headlessly (node-tree checks on the Mac in `RRNetViewTests`, for example).
- **The deployment-target gap.** The Xcode project's targets say 26.6 while the packages say iOS 17 and macOS 14. Note it; changing it is not part of this project unless it blocks the build.
