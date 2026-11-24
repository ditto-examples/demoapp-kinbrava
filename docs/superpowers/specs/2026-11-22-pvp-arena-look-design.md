# PvP Arena, Stage 1: a game-like look with 16 arenas

Status: approved by the user 2026-11-22 ("I think the rest of the plan looks ok"; all 16 backdrops approved: "i like them all"). A builder check was run; its two questions are answered in Constraints. The layout was approved in the browser mockup
(`.superpowers/brainstorm/37760-1795370230/content/party-compare.html`, option B).

## Why

The user: "our pvp mode hasn't seen a lot of the improvements we have done from the raid mode … I want to make pvp fun
and right now I played a match and it's boring. Let's start by improving the graphics first and then we can talk about
game play elements."

Today the Arena screen (Android `ArenaScreen`/`ArenaDuel` in `MainActivity.kt`; iOS
`apple/Packages/RRNet/Sources/RRNet/ArenaView.swift`) has these problems:
- It sits on the flat `0xFF14101C` background.
- Health is drawn above the cards.
- Messages don't use Raid's Message card.
- Nothing about it says "arena".

## Stages (approach chosen by the user: option 1)

1. **Stage 1, this document: the look.**
   - The new layout, on Android and iOS.
   - The Message card.
   - 16 arena backdrops, one picked at random per match.
   - The action bar is built as a place on screen, but it's empty and has no rules.
2. **Stage 2, a later design: gameplay.**
   - Arena effects and actions, with DODGE first.
   - Lava Bridge is done first to prove the pattern, then the other 15.
   - Out of scope here. The user's decisions so far are recorded at the end, so they aren't lost.

**Other approaches considered:**
- Building Lava Bridge end to end first. Rejected because it mixes graphics and gameplay, against the user's order.
- Building everything at once. Rejected: it's the slowest route to anything playable.

## Goals

- **The Arena looks and feels like Raid's fight screen.** It uses the same building blocks:
  - `FightBackgroundBrush`;
  - `MessageCard`/`MessageFrame`;
  - `RoomBackdropView`-style backdrops;
  - `FramePanel`;
  - the `YouCard` look.
- **Layout, top to bottom** (user, approved as option B):
  1. **Message card**, the Raid one: match status, countdown, who hit whom, the result.
  2. **Arena backdrop.** The opponent's card stands inside it, with health **below** the card.
  3. **Action bar.** A row below the backdrop, reserved for actions and pick-up items. My call: in Stage 1 it takes
     zero height and shows nothing, since player-facing text shouldn't promise features. The slot stays in the layout
     code, so Stage 2 only adds content.
  4. **Your hand** of cards, as today.
  5. **Your party**, on the same arena art seen from another angle (a different crop or zoom of the same backdrop, or a
     second image; see Art):
     - Your card is large, at the bottom, with a big, clearly readable power gauge. The user: "Seeing your action bar so
       you know when you can do an action is really important."
     - In 2v2 your teammate's card goes full width above yours.
     - In 1v1 your card fills the area alone.
- **16 arenas,** picked at random per match. Both phones show the same arena.
- **Same on Android and iOS** (parity rule).

## Non-goals and anti-goals

- **Out of scope:**
  - No arena effects, no actions, no rule or balance changes, no new stream messages.
  - **No 2v2 matches.** Today `ArenaClient.create()` writes `format: "1v1"`. Stage 1 lays out the party area so that 2v2
    drops in, and checks that with a preview or mock state. Real 2v2 play is a separate project.
- **Failures, even if it builds:**
  - The power gauge is hard to read at a glance, or smaller than today's.
  - The two phones show different arenas.
  - The layout breaks on the Fold5 cover screen (at font scale 1.3) or on a small iPhone.
  - Text names a player "P1" instead of their hero name (AGENTS.md).

## Constraints

- **Android performance work comes first.** The plan `docs/superpowers/plans/2026-11-22-android-fight-performance.md`
  Task 7 rewrites `ArenaScreen`. Stage 1 starts after that plan finishes, and keeps its rules:
  - motion by `graphicsLayer`;
  - state read in leaves;
  - `LocalEffects` respected, so reduced effects means no decorative motion.
  - That plan is running now on branch `android-performance`, uncommitted. Stage 1 builds on top of it once it's
    finished; the user decides when either is committed.
  - Only the Android screen waits for it. The iOS screen, the shared arena pick and the art can be done in any order.
- **Done means the art is in (my call).** Stage 1 is finished only when all 16 approved backdrops are installed and seen
  on hardware. The gradient fallback exists only for robustness.
  - A test switch forces the arena for one launch, so every arena's layout and crop can be checked without playing 16
    matches. Like the other switches, it is never saved: `RR_ARENA_STAGE=lava_bridge` on Apple, `--es arenaStage
    lava_bridge` on Android. Add it to the AGENTS.md switches row.
- **Picking the arena needs no protocol change.** The match document already carries a random `seed`
  (`ArenaClient.create()`). Arena index = `seed mod 16`.
  - It goes in a small shared function in `shared/` (for example `ArenaStage.forSeed(seed)`), with a Swift twin in
    RRFormat, or reaches Swift through the existing adapters.
  - Both phones read the same document, so they agree.
  - Both `ArenaClient.create()` versions already write the seed, but nothing reads it yet. Add it to each client's UI
    state.
- **The Message card is shared with Raid.** Today's `MessageCard` takes a `Fight`. Split it into a frame plus content,
  so Raid and Arena share the look. Raid must look exactly as it does today.
- **Art:**
  - Backdrops are PixelLab pixen at 576×432, like room backdrops: a new set `art/arenas/arenas.json`, added to
    `BACKGROUND_SETS` in `tools/art/install_art.py` and installed as `background_arena_<id>.png`.
  - About 16 generations. **Show the user the prompts and ask before running the batch** (AGENTS.md).
  - Items carry `approved`, so only approved ones install. Missing art falls back to a dark gradient.
- **Hardware:** finished work ends on the physical devices: Fold5 inner and cover, Pixel 10a if unlocked, iPhone 14,
  and the iPad. An Arena match needs two phones; play at least one Android against iOS match.
- No commits unless the user asks. Never commit secrets.

## The 16 arenas (user's list)

| # | id | Name | Look (prompt seed for PixelLab) |
|---|---|---|---|
| 1 | colosseum | Roman Colosseum | sand floor of a Roman colosseum, tiered stone stands, banners, sun |
| 2 | jungle_colosseum | Jungle Colosseum | overgrown stone arena swallowed by jungle, vines, temple steps |
| 3 | frozen_lake | Frozen Lake | cracked ice lake ringed by pines, snow, pale sky |
| 4 | lava_bridge | Lava Bridge | narrow stone bridge over a lava river, glowing cracks |
| 5 | storm_rooftop | Storm Rooftop | castle rooftop in a thunderstorm, rain, lightning |
| 6 | sunken_temple | Sunken Temple | half-flooded temple hall, shafts of light, water |
| 7 | desert_ruins | Desert Ruins | broken sandstone pillars, dunes, heat haze |
| 8 | spider_nest | Spider Nest | cave draped in thick webs, egg sacs, dim green light |
| 9 | haunted_graveyard | Haunted Graveyard | graves, dead trees, fog, moon |
| 10 | mushroom_grove | Mushroom Grove | giant glowing mushrooms, spores |
| 11 | clockwork_forge | Clockwork Forge | gears, pipes, steam, brass |
| 12 | sky_bridge | Sky Bridge | stone bridge above the clouds, floating islands |
| 13 | dragons_hoard | Dragon's Hoard | cave heaped with gold, a sleeping dragon's tail |
| 14 | volcano_crater | Volcano Crater | crater floor, lava pools, ash |
| 15 | moonlit_shrine | Moonlit Shrine | shrine with lanterns, cherry trees, full moon |
| 16 | pirate_deck | Pirate Ship Deck | ship deck at sea, masts, rigging, waves |

Every prompt follows the room style: a wide empty floor in the lower half for the fighters, no characters, no text. The
builder writes the full prompts. The user approves them before generation.

## Left to the builder

- How the party area gets its "different angle":
  - a second crop or zoom and darkening of the same backdrop, at no art cost;
  - or a second generated image per arena, which costs 16 more generations.
  - Proposal: start with the crop. Ask the user only if it looks flat.
- Exact sizes, so the power gauge reads at a glance on the Fold5 cover and on a small iPhone.
- The Message card's lines for each match phase, reusing today's Arena texts.
- Showing the arena name. Proposal: in the Message card during the countdown, e.g. "Lava Bridge — 3".

## Recorded for Stage 2 (decided by the user, not built now)

- **Arena effects.** Each arena has effects players must interact with. No effect may favour one class: "I don't like
  anything that only effects spell casters".
- **Action buttons:** "for pvp we need to have action buttons that come up, one of which is dodge". Actions cost the same
  power as cards (user's choice A).
- **Lava Bridge:**
  - The match timer is the time until the bridge breaks. When it breaks the match ends, and the most health wins.
  - Random lava bubbles burst and damage players who don't dodge.
- **Spider Nest:** webs lock a random card.
- Items to pick up for bonuses appear in the action bar.
