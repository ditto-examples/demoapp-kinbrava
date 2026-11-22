# Player fight screen: a game screen, not a hybrid app

Status: draft for the user's approval (2026-11-21). Mockups: `.superpowers/brainstorm/46458-1795288260/content/`
(`player-cards-v7.html` is the chosen direction; `player-bg-v6.html` option A is the chosen background).

## Why

The user played the raid on a phone and found the phone screen feels like "a hybrid app where some elements feel
like a game and others don't". The host (iPad) looks like a real game: monsters stand in a room background. On the
phone, the party frames are nice pixel art, but the action cards are a plain border with a fill colour, the health and
action bars are plain bars, and the cards sit at the bottom so every drag travels the whole screen up to the monsters.
Goal: every element on the phone's fight screen looks like part of the game, cards read instantly as cards you can
pick up and play, and drags are short.

## Decided by the user

- **Order, top to bottom:** Header · Message · Monsters · Party · Cards · Belt · You.
  "It's less dragging then from the cards to the party or to the monster."
- **Message** sits in its own card so it stands out.
- **Monsters** are bigger and stand in front of the room's background art, like on the host.
- **Party** shows only the *other* players ("we are the player, we know our health from the health bar and actions
  bar"), so their frames get bigger.
- **You:** health + actions become a small pixel-art card at the bottom ("a tad bit bigger" than a slim bar so it's an
  easy drop target). Dragging a self-cast card onto it casts on yourself.
- **Cards look like trading cards** (in the spirit of Magic: The Gathering / Hearthstone — an original design, not a
  copy of either) so players understand they are things to drag and use. Straight row (not a fanned hand); the card
  being touched lifts and glows.
- **Card build — option 1:** a pixel-art frame per kind of card + a pixel-art picture per card + cost gem, name
  banner and rules text drawn by the app in the game's pixel font (numbers stay live, unaffordable cards can dim).
- **Art:** "really nice custom pixel art", **one unique picture for each of the 27 cards** ("players will play by the
  look of the cards"); credits are fine. Every piece is approved by the user before it is installed (standing rule).
- **Background** of the whole screen: a darker black/grey gradient — option A, charcoal grey at the top fading to
  near-black at the bottom.

## Calls made (designer's, for the user to check)

- **Both phone apps:** iOS player (`PlayerView.swift`, `CardView`) and Android (`MainActivity.kt`) change together, as
  the repo's parity rule requires. No rule/balance/protocol change: this is presentation only.
- **Frames per kind (6):** physical → steel, fire → fire, ice → ice, holy → gold, poison → poison green, no element
  (defend/heal/support) → a sixth "support" frame. Kind comes from the card's `element` in `balance.json`; no new data.
- **Card picture art** is generated with PixelLab through the existing pipeline (`tools/art/make_art.py` /
  `make_ui.py` → `gallery.py` for review → `install_art.py` into both apps), as a new `cards` set with prompts in
  `art/cards/cards.json`; frames as UI panels. Reviewed in a gallery; nothing installed until approved.
- **Room background on Android:** the Android app gains the same room backgrounds the iOS app already ships, so the
  monster panel can show the current room's art (the host's room id already reaches phones).
- **Party with one other player or none (solo):** the party row shows only others; solo shows no party row and the
  space goes to the monster panel. Ally-target cards with no ally show as unplayable as today.
- **Self-cast:** cards whose target is `self` or `allyOrSelf` can be dropped on the You card; tap-to-target keeps
  working (tap a card, then tap the You card). Existing targeting rules unchanged.
- **Where cards appear elsewhere** (e.g. the PvP Arena hand), they use the same new card component; the Arena layout
  itself is not redesigned here.
- **Landscape / wide layouts and the Fold5 cover screen** keep the same order, fitted to the space (the existing wide
  layout rules and the Fold cover portrait lock stay).
- **Belt** slots get the pixel-art slot frame; belt item art is unchanged (not in scope).
- **What the You card carries:** your health and action pips plus your status effect chips (the ones the party
  frames show for others). Dead/unconscious/revive overlays sit on the You card; the "you died" state replaces the
  cards row as it replaces the hand today; the heal-catch strip overlays the cards row. Belt items dropped on yourself
  land on the You card. Nothing the current screen shows is dropped; on the smallest phones the monster panel gives
  up height first.
- **Wide layouts (landscape, unfolded Fold5, iPad-width):** keep today's two columns and restyle them: the monster
  panel (with its room background) on the left; Message, Party, Cards, Belt and You on the right, in that order. This
  keeps drags short on wide screens; the single column is for portrait phones.
- **Android backgrounds:** every room background the iOS app ships (all themes, including the Ditto Office), decoded
  once off the main thread like the Adam sheets, one at a time for the current room.
- **Build order:** the layout, drag/drop and frames are built first with stand-in art so they can be tested on
  devices early; card pictures and frames are generated and reviewed in parallel and swapped in after approval.
  Generation spend is approved by the user ("we have enough credits"); expect about 27 pictures + 6 card frames + the
  Message and You card frames, with retries.
- **Adam / animated monsters** keep their animations in the larger monster panel; the warning stays out of the art
  (it now lives in the Message card above the monsters).

## Approaches considered

1. **Layered (chosen):** pixel frame per kind + pixel picture per card + live text. Matches the party frames; numbers
   and dimming stay live; 6 frames + 27 pictures.
2. Frames drawn in code + pictures only: fewer generations, but smooth modern frames beside pixel-art party frames —
   the hybrid look the user wants gone.
3. Each card as one baked image: most polished screenshot, but every balance change means new art, no dimming/live
   numbers, and 27 large images per app.

## Goals / non-goals / anti-goals

- Goals: the order above; every element pixel-art styled; cards unmistakably cards; short drags; monsters in a room.
- Non-goals: the app rename (separate project after this); new game rules or balance; Arena layout redesign; belt
  item art; host changes.
- Anti-goals: a screen where some parts still look like a plain app; text baked into art; layouts that push cards off
  screen on the smallest phones (iPhone 17e / Fold5 cover); Android frame-rate regressions (same budgets as Ditto
  Office: gfxinfo jank ≤ 5 %, no per-frame decode/allocation).

## Constraints

- Swift and Kotlin together; Pixelify + palette; numbers via the standard formatter; rules only in `shared/`.
- Art only after the user's approval; installer must not delete other art.
- Finished work ends on the physical devices (iPad host, iPhone 14, Pixel 10a, Fold5) per AGENTS.md; devices restored.
- Docs: guide 06 (screens), 02 (art), STATUS, skills, kept in step.

## Left to the builder

Exact sizes per screen class; frame image format (9-slice insets); card picture resolution (a size that stays crisp
at ~78 pt wide on phones and is not too heavy); the lift/glow animation; how dimming looks; PixelLab prompt wording
and art style references (should match the existing monster/portrait style).
