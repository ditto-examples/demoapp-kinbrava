# Fight screen follow-ups: every message in the Message card, treasure after the fight, names not slots

Status: approved by the user in conversation (2026-11-21, "all messages should be in the message card - please fix this",
after the three parts below were laid out). Follows `2026-11-21-player-fight-screen-design.md`.

## Why (the user's words, from playing the new screen)

- "the incoming heals message blocks me from using my cards … I was playing as warrior and an incoming healing message
  blocked me from dragging out my cards". "we have the header above the monster why isn't the message there?"
  "all messages should be in the message card".
- "a bunch of items appeared before the monsters on the second room including some potions … like 8 buttons … why
  during battle". "the treasures should be gone by the time the next battle starts. You should have the summary screen
  and then any loot or treasure found should appear on that screen not when monsters are on during battle."
- "it just says incoming healing from P3 - we already created a rule we call players by names not by the slot".

## Decided

1. **Every message lives in the Message card** (the framed card between the header and the monsters), on both phone
   apps. Nothing covers the cards, belt or You card during a fight.
   - **Heal catch:** "HEAL FROM <NAME>" with the timing bar inside the Message card; tap (or swipe up on) the Message
     card to catch. Same timing, grading and accuracy formula as today (`CatchOverlay` logic); a miss still lands the
     30 % heal. Cards, belt and You card stay usable while it's up.
   - **More than one message at once:** the card shows up to two rows, most urgent first: a monster warning (with its
     counter/Interrupt), then a heal catch, then the latest other message (cast result, hit taken, down/dead,
     "ROOM CLEARED", drop reason, hint). The card is a fixed two text lines tall (user, 2026-11-22: "hard set at 2 lines", then "exactly 2 text lines"): a warning fits on one line (title, countdown, INTERRUPT; counters shrink or drop), line 2 is the heal catch or latest message; it never grows or shrinks. A warning
     no longer hides everything else.
   - **"ROOM CLEARED"** moves from under the monsters into the Message card.
   - On the summary (results) screen there is no Message card or hand: a heal catch still pending there keeps today's
     strip at the bottom of the results (it blocks nothing).
   - Stays where it is (labels on art or chrome, not messages): TARGET!/BOSS tags, floating damage/heal numbers,
     ENRAGED! in the clock, the "You died" panel with Watch/Leave that replaces the cards (the Message card also says it).
2. **Treasure after the fight.** A Treasure room is an ordinary fight: no potions drop at its start and no heal.
   When a Treasure room is cleared, the 10–12 potions (`balance.treasure.lootMin/lootMax`) and the 50 % party heal
   (`partyHealPct`) arrive with the summary screen. The summary screen on every phone shows a **TREASURE** row: tap a
   potion to put it in your belt (+50 points as today; FULL when your belt is full; first tap wins). The host's summary
   shows the potions and who took each. Untaken potions are gone when CONTINUE starts the next room. During a fight no
   loot buttons ever appear. Bots grab potions on the summary screen (bot levels with `grabsLoot`).
   Balance: `./gradlew :shared:simulate` 18/18 gates must still pass (potions now arrive a room later).
3. **Names, not slots.** Every player-facing text names other players by their hero name (fallback: class name), never
   "P<n>": heal catch, "Your heal on <name>", "<name> took <ability> for you", warning targets "… ON <NAME>", the slot
   tag on teammate frames is dropped (the name is already there), results rows with no name show the class. Developer
   logs (`AppLog`) may keep slots. AGENTS.md gains the rule.

4. **Monsters stand on the floor, their bar above them, like the host.** (User, with a screenshot of the Ditto Office
   fight on a phone: "the health information and stuff about adam is below him, and then he is floating in air … Please
   match the UI layout of host app on the player app so they both show the bar above him.") In the phone monster panel
   (both apps, every monster, not only Adam) the name/BOSS tag and HP bar sit above the monster's art, and the art's feet
   sit at the bottom of the panel (on the room's floor), as `RaidScene` lays them out on the host. Status lines
   (MARKED +30 %, FROZEN …) go with the name/bar block, not under the feet. Adam keeps his animations.
5. **"Healed +0"** appeared in the Message card in that fight (user screenshot): find why a heal of 0 is reported and
   either fix the cause or don't show a +0 heal.

## Calls (mine, for the user to check)

- Heal moves to the clear with the potions (user approved the treasure part as a whole; heal placement was offered
  as changeable).
- Message card capped at two rows so the monsters keep most of their height.

## Constraints

Rules only in `shared/`; Swift and Kotlin change together; numbers via the standard formatter; Pixelify + palette; no
protocol bump unless needed (append fields only); finished work ends on the physical iPad host, iPhone 14, Pixel 10a,
Fold5 with devices restored; no commits; Android jank ≤ 5 %.
