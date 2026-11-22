# Player fight screen (game-style phone UI) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Rebuild the phone fight screen (iOS player + Android) in the order Header · Message · Monsters · Party · Cards · Belt · You, with pixel-art trading cards (a frame per kind + a unique picture per card), monsters in their room background, a You card that is the self-cast drop target, and a charcoal gradient background.

**Architecture:** Presentation only — no rule, balance or protocol change. A small pure "card kind" mapping (element → frame kind) and the layout order live as tested twins in RRFormat (Swift) and `android/net` (Kotlin). Each app gets a new card component (frame + picture + live text), a You card, a framed Message card and a monster panel with the room background. New art goes through the existing PixelLab pipeline as a `cards` set (pictures) plus `ui` items (frames), reviewed in a gallery and installed into both apps only after the user approves it. Layout work runs on stand-in art first.

**Tech Stack:** SwiftUI (RRNet `PlayerView.swift`), Jetpack Compose (`MainActivity.kt`), Python art tools (`tools/art/`), PixelLab MCP.

**Spec:** `docs/superpowers/specs/2026-11-21-player-fight-screen-design.md` (mockups: `.superpowers/brainstorm/46458-1795288260/content/player-cards-v7.html`, background option A in `player-bg-v6.html`).

## Global Constraints

- Order (portrait phones): Header · Message · Monsters · Party · Cards · Belt · You. Wide layouts: two columns — monster panel left; Message, Party, Cards, Belt, You right.
- Party shows only the other players; solo shows no party row (space goes to the monster panel).
- Cards: straight row; touched card lifts and glows; frame per kind — physical→steel, fire→fire, ice→ice, holy→gold, poison→poison, no element→support; one unique picture per card (27); cost gem, name banner, rules text drawn live in Pixelify; unaffordable cards dim.
- You card: health, action pips, own status chips, dead/unconscious/revive overlays; self (`self`/`allyOrSelf`) cards and self belt items can be dropped on it; tap-card-then-tap-You also works. "You died" replaces the cards row; heal-catch strip overlays the cards row.
- Screen background: linear gradient top `#2a2a30` → `#16161a` at 45 % → `#060607` bottom (option A).
- Monster panel shows the current room's background (same art as the host); Adam keeps his animations; warnings live in the Message card, never over the art.
- Swift and Kotlin change together; rules only in `shared/`; numbers via the standard formatter; Pixelify + palette; never edit generated code.
- Art: PixelLab, style matched to existing monsters/portraits; every piece approved by the user before install; installer must not delete other art. Generation spend approved by the user.
- Android performance: decode each image once off the main thread, no per-frame decode/allocation; physical Pixel 10a + Fold5 gfxinfo jank ≤ 5 % in a fight, no regression vs today.
- Leave the user's iPhone 18 Pro, iPhone 17e and "Edge …" simulators alone; the iPad Pro 13" M5 and iPhone Duo sims may be used but the user may be on them — check before relaunching. Finished work ends on the physical iPad host, iPhone 14, Pixel 10a, Fold5; restore devices (iPad on only `RR_HOST_CODE=LABX`, drop `claimCodeNext`/`claimCodeNextRun`). No commits. Never commit secrets.

## Review Focus

1. Smallest screens (iPhone 17e-size sim, Fold5 cover 344 dp, font scale 1.3): all four cards, belt and You card stay on screen with no clipping; the monster panel shrinks first.
2. Self-cast: dropping a `self` card on a party member or a monster is refused as today; dropping an enemy-target card on the You card is refused; `allyOrSelf` works on both.
3. Dead/unconscious/revive and "you died" states, and the heal-catch strip, still appear and work in the new layout.
4. Room changes mid-run swap the monster background without flicker or a blank panel; a phone joining mid-room shows the right room's art.
5. PvP Arena hand uses the new cards and still plays correctly.

---

### Task 1: Card art — prompts, generation, gallery (no install)

**Files:** Create `art/cards/cards.json` (27 items, ids = card ids in `balance/balance.json`); extend `art/ui/ui.json` with frames `card_frame_{steel,fire,ice,gold,poison,support}`, `message_frame`, `you_card_frame`; extend `tools/art/make_art.py` / `make_ui.py` only if the `cards` set needs a new kind.

- [ ] Write one prompt per card describing the card's action (e.g. Cleave: a broad axe swing; Fireball: a roaring fireball) in the existing art style; frames as `create_ui_asset` panels with measured `nineSlice` like `hero_card_frame`.
- [ ] Generate with the PixelLab pipeline; retry weak ones; record seeds/asset ids in the JSON.
- [ ] `tools/art/gallery.py cards --open` and `tools/art/gallery.py ui --open`; produce one contact sheet of all 27 pictures and the frames; list it in the report. **Do not install.** The controller shows the gallery to the user for approval; rejected items get regenerated in a fix round.

### Task 2: Card kind + layout order twins (RRFormat + android/net)

**Interfaces — Produces:** Swift `CardKind` enum (`steel, fire, ice, gold, poison, support`) with `static func of(element: String?) -> CardKind`; Kotlin `enum class CardKind` + `fun cardKindOf(element: String?): CardKind`; Swift/Kotlin `FightSection` order list for portrait (`header, message, monsters, party, cards, belt, you`) and for wide (left: `monsters`; right: `message, party, cards, belt, you`); `fun canDropOnYou(target: String?): Boolean` (true for `self`, `allyOrSelf`).

- [ ] Tests first in `RRFormatTests` and `android/net` tests with identical vectors: every element in `balance.json` (physical, fire, ice, holy, poison, null) → expected kind; unknown element → `support`; `canDropOnYou` for `self`, `allyOrSelf`, `ally`, `null`. Watch them fail, implement, pass.

### Task 3: iOS player fight screen

**Files:** `apple/Packages/RRNet/Sources/RRNet/PlayerView.swift` (CardView at ~1459, layout, HP/Power bars), `RoomResultsView.swift` only if the wide layout helper is shared; new `PlayingCardView.swift`, `YouCardView.swift` if the file split helps.

- [ ] New order and two-column wide layout per Global Constraints; party filters out self; solo hides the row.
- [ ] Monster panel with the current room's background (from the room/wing id phones already receive; same mapping the host uses), monsters larger; Adam's animation tile unchanged inside it.
- [ ] Message card (framed) above the monsters, carrying the telegraph warning text and its counter/action button.
- [ ] Playing card component (frame by `CardKind`, picture by card id with a stand-in until Task 5, gem, banner, rules text, dim, lift + glow); used by the raid hand and the Arena hand.
- [ ] You card with health, pips, status chips, overlays; drop target for self cards and self belt items; tap-then-tap.
- [ ] Charcoal gradient background.
- [ ] Verify on the iPad/Duo sims (check the user isn't using them first) and an iPhone-17e-size layout; screenshots at full resolution, portrait and landscape.

### Task 4: Android player fight screen + room backgrounds

**Files:** `android/app/src/main/kotlin/com/ditto/runeraid/android/MainActivity.kt` (CastableCard ~1722, HeroCard ~1542, MonsterTile ~1362, layout), `tools/art/install_art.py` (install every room background into `android/app/src/main/assets/backgrounds/`), a decoder shared with `SharedDecodes` for backgrounds.

- [ ] Same changes as Task 3, Compose side, same `CardKind`/order twins.
- [ ] Backgrounds: install all room backgrounds the iOS app ships; decode the current room's once off main, release on room change.
- [ ] Measure on the physical Pixel 10a and Fold5 (both screens): gfxinfo jank during a fight vs the Ditto Office numbers; screenshots at full resolution including Fold cover and unfolded wide layout.

### Task 5: Install the approved art and swap it in

**Files:** `tools/art/install_art.py` (new `cards` set → `Resources/Cards` + `android/app/src/main/assets/cards`; new ui frames via the existing ui path; register any new Apple resource dir in `apple/Packages/RRNet/Package.swift`).

- [ ] Install only items marked approved; check no other art is removed (diff the resource dirs before/after).
- [ ] Replace stand-ins in both apps; screenshots of all 27 cards in game (a hand of each class) on both platforms.

### Task 6: Docs, full check, physical pass

- [ ] Docs: guide 06 (screens), 02 (art: cards set and frames), STATUS, 09 known gaps, the `rune-raid-*` skills that describe the phone screen.
- [ ] `tools/build-all.sh` 12 × PASS; `./gradlew :shared:simulate` gates unchanged.
- [ ] Install on the physical iPad host, iPhone 14, Pixel 10a, Fold5; play a run with at least one human phone per platform, including a self-cast drop and a Ditto Office fight; restore devices. Then put the final build on the iPad + Duo + iPhone 18 Pro sims for the user (ask/check first, they may be in use).
