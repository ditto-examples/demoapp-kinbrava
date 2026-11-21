# Hero death, revival, potion belt and the locked table

Status: design, complete, for approval (2026-11-18). Visual summary agreed with the user:
https://claude.ai/artifact/AVKHso643FwDwqXqjCGAaT (private page).

## Why

Playing on real phones, a hero at 0 HP is only "knocked down" for 8 s and then gets up by
itself, so falling has no weight and nobody needs to help. The user wants Dungeons & Dragons
style death: at 0 HP you are unconscious, your teammates get a visible, limited time to bring
you back, and if nobody does you are dead for the rest of the raid. Revival should come from
the cleric or from a potion a teammate carries. Two table rules come with it: once a raid has
started nobody new can join (drop-ins break the room scaling and the game), and a dead player
can't get back in by leaving and rejoining.

Success: in a 3-4 player raid, a fall creates a moment where someone has to act (a heal, the
cleric's Revive, a belt potion), the whole table can see the clock running on the fallen hero's
card, and death is visible and final.

## Goals

- Three hero states in the Raid: **up**, **unconscious** (0 HP, revive window running), **dead**
  (final for this raid).
- Unconscious heroes are saved by the cleric's Revive card, by **any heal**, or by a Health
  Potion from a teammate's belt.
- A **difficulty** the host picks in the lobby (Easy / Normal / Hard) that sets the revive window.
- A **potion belt** (2 slots) per hero: grabbed potions go into it and are used on anyone later.
- A **lost raid** when nobody is left up, with a results screen and a way back to the lobby.
- A **locked table** once the raid starts: new players are turned away with a reason; the same
  player reconnecting (fold, app restart, Wi-Fi drop) gets their seat back, dead or alive.
- A dead player chooses to **watch** the rest of the raid or **leave** to the menu.

## Non-goals

- The Arena (1v1, no host). Its knockout rules stay as they are.
- Other item types, trading items, or an inventory screen. The belt holds the two existing
  potions only.
- Difficulty changing anything but the revive window for now (monster HP, damage, power stay).
- D&D death saving throws, or reviving the dead (no Resurrection).
- Rejoining a raid in progress as a new player, or a spectator mode for people who weren't seated.

## Anti-goals (would make this a failure even if it works)

- A fold, an app restart or a short Wi-Fi drop costing a living player their seat.
- Players unable to tell who is unconscious, how long is left, or that a save worked.
- The two platforms behaving differently (repo rule: Swift and Kotlin twins change together).
- Game numbers outside `balance/balance.json`, or rules outside `shared/` (repo rules).

## The rules (decided)

Marked **(user)** where the user decided, **(proposal accepted)** where the user approved my
proposal on the summary page ("everything else looks good").

### Hero states

- **Up**: as today.
- **Unconscious** at 0 HP **(user)**. Replaces today's knockdown and its automatic return
  (`raid.knockdownMs`, `raid.returnHpPct` go away). The revive window starts
  (difficulty below). While unconscious:
  - can't cast, can't claim loot, can't use the belt; the hand is greyed out;
  - monsters don't target them (same as knocked-down heroes today);
  - their card is greyed and a red fill sweeps from top to bottom over the window **(user)**,
    with the seconds left on the card.
- **Dead** when the window runs out **(user)**: final for this raid. Big skull over the card,
  red outline; the card underneath stays semi-transparent so the name and portrait still show
  **(user)**. A dead hero keeps their seat (and score credit) but can do nothing; their belt is
  lost **(proposal accepted)**.

### What saves an unconscious hero (proposal accepted)

Any of these, while the window is running, brings them back **up**:

- The cleric's **Revive** card: back with `raid.reviveHpPct` (25 %) as today. Revive works only
  on unconscious heroes (not dead, not up).
- **Any heal**: back with the healed HP (at least 1).
  - Heal cards with a catch (the recipient's timing game): an unconscious hero can't play the
    catch, so the heal lands at once at the **caught** amount (`heal.catchPct`), no prompt.
  - Party heals (Holy Nova's `partyHealPct`, the Treasure room's `treasure.partyHealPct`) now
    include unconscious heroes and revive them. Dead heroes get nothing.
- A **Health Potion** used from a teammate's belt (25 %, `healPct`).

### Difficulty (proposal accepted)

**Changed after approval (user):** the **players** pick Easy / Normal / Hard on their lobby screens
and the host applies the **majority**; a tie goes to the easier (so two players who disagree get the
easier of their two picks); nobody voted = Normal. Each player's pick shows on their lobby card; the
host shows the result and the vote counts, read-only. (`Difficulty.tally`, `RaidRoom.vote`,
`DifficultyVote` message, `HeroState.vote`.) Originally: the host picked it. For now it
sets only the revive window: **Easy 30 s, Normal 20 s, Hard 12 s**, in `balance.json`. Players see
the difficulty in their lobby and battle header. It can't change once the raid has started.

### Potion belt (user chose; details proposal accepted)

- Each hero has a belt with **2 slots** (`balance.json`).
- Tapping a potion in a Treasure room puts it in **your belt** instead of using it at once. With
  a full belt the button reads "Belt full" and the potion stays for someone else.
- Use: tap a belt potion, then a party card (yourself included), or drag it onto a party card.
  - **Health Potion**: heals the target 25 %; on an unconscious target it saves them.
  - **Surge Potion**: refills the target's power. Not usable on an unconscious target
    (it doesn't save them).
  - Nothing works on a dead hero.
- Using a potion costs no power. It shows the same pops as cards (green "+20" on the target).
- The belt lasts the whole raid, across rooms. Unconscious players can't use theirs; a dead
  player's belt is lost.

### Losing the raid (proposal accepted)

- The raid is **lost** the moment no hero is up (everyone is unconscious or dead: nobody is left
  who could save anyone).
- Everyone (players and host) sees a results screen: "Defeat", rooms cleared, score.
- The host then starts a fresh raid in its lobby (button "Back to lobby"). Every seated player
  goes back to their lobby screen, everyone alive again, belts empty. Players who left during the
  raid lose their seat at that point. The table is open to new players again.

### The locked table (user)

- Before the raid starts: as today (anyone with the code joins; a seat is freed after 5 s gone).
- After the host starts the raid:
  - A seat belongs to the **player ID** (as today, `slotsByPlayer`). The same player reconnecting
    gets their seat and state back: alive, unconscious or dead.
  - A **new** player ID is refused with a reason, shown on their join screen:
    "This raid has already started. Wait for the next one."
  - A dead player who left and comes back is seated as dead and can only watch.
- The table opens again when the host returns to the lobby (after a loss, or if the host ends the
  raid).

### Coming back as a different hero (my call, from the design review)

The player ID belongs to the phone, not the hero, and every Hello carries a class and portrait.
After the raid has started, a returning player always gets their **original seat and hero**
back (class, portrait, HP, state, belt), whatever hero they picked in the menu meanwhile. The
host ignores the new class and portrait for a seated player until the table is back in the lobby.
The phone shows the hero the host reports, not the one it asked for. (Today `RaidRoom.addPlayer`
deals a fresh full-HP seat when the class differs; that path must not run once started.)

### Ending a raid (my call, from the design review)

Raids never end today unless the party loses. The host gets an **End raid** button during the
raid. It shows the same results screen with "Raid over" instead of "Defeat" (rooms cleared,
score), then the same "Back to lobby" reset as after a loss.

### Disconnected heroes: the protection bubble (user)

A hero whose phone drops off the table (fold, app restart, Wi-Fi drop: the host loses their
`rr_ctrl` stream) is put in a protective bubble, like World of Warcraft's Divine Shield:

- Their card turns **semi-transparent** with a **yellowish glow** around it and the word
  **DISCONNECTED**, on every phone and on the host.
- Monsters **ignore** them. If they were unconscious, their **countdown pauses** until the
  phone is back. Their belt and state are kept.
- The room **rescales down while they are away** so the fight stays fair: the monsters' max HP
  (and anything else scaled by player count) is recomputed for the heroes present, keeping each
  monster's HP **percentage**; it scales back up when they return.
- An away hero doesn't count as "up" for the loss rule.
- The bubble lasts **60 s** (`balance.json`). When it runs out and the phone is still gone, the
  hero **sits out until they're back (user)**: the bubble fades, the card reads **AWAY** (still
  semi-transparent), and everything above still holds (no hits, countdown paused, not counted
  for room size or for the loss rule). When the phone returns, the hero is back in the fight
  where they were, at any time.

### Room size after a death (user: scale to the living)

Rooms are sized for the heroes who are **up or unconscious and present**. Dead and away heroes
don't count. This applies when a room starts and, for away heroes, live during the room (above).

### A dead player's screen (user)

- "You died" panel with two buttons: **Watch** (the battle stays on screen without a hand or
  belt; their own card shows the skull) and **Leave** (back to the menu, same as LEAVE today).
- While unconscious: hand greyed, banner "You're down. 14 s for a teammate to save you."

## Approaches

How a belt-potion use travels from the phone to the host. Everything else has one sensible
shape: the host's shared rules (`RaidRoom`) decide all state, phones only show it and send
actions, as the game already works.

1. **Send it as a cast (chosen).** The phone sends the existing `Cast` message with the potion's
   wire id (600s) in `card_id` and the teammate in `target.hero_slot`. The host's `RaidRoom.cast`
   recognises item ids and uses the belt. The host already accepts, de-duplicates (`cast_id`) and
   answers casts with `CastResult`, and both phones already turn `CastResult` into pops and
   feedback text. Cost: card ids (400s) and item ids (600s) share one field; documented in the
   `.proto` and covered by a test.
2. **A new `UseItem` message with its own reply.** Cleanest naming and room for future item types,
   but a new message, reply and handling in the host and both phones, plus new fixtures, all
   repeating what casts already do.

The user agreed to 1.

## How it fits the code (decided shape)

- **Rules** (`shared/src/commonMain/.../rules/Raid.kt`, `RaidRoom`): hero state per seat
  (up / unconscious-until / dead), the revive window from the room's difficulty, belts, item use
  through `cast`, the "no hero up" loss, and events for the new moments (fell unconscious, died,
  saved by whom, potion used, raid lost). `view()` exposes state, the window, ms left, belt.
  Tests in `shared/src/commonTest` for every rule above.
- **Numbers** (`balance/balance.json` + `Balance.kt`): `difficulty.{easy,normal,hard}.reviveWindowMs`,
  `belt.slots`; remove `raid.knockdownMs` and `raid.returnHpPct`.
- **Messages** (`proto/runeraid/v1/messages.proto`, then regenerate fixtures, Swift and Kotlin
  message tests; bump `StreamHub.protocolVersion` on both platforms since meanings change):
  - `HeroState`: hero state (up / unconscious / dead), ms left in the window, the full window.
    `down_ms` is replaced.
  - `State`: your belt (item wire ids).
  - `PhaseChange`: difficulty; `PHASE_RESULTS` (already in the enum) for the lost raid, with
    rooms cleared and score.
  - A join refusal message to a phone whose Hello is turned away, with a reason (raid in progress,
    table full).
  - `Cast`: comment that `card_id` may carry a belt item's wire id.
- **Host** (`RRNet/TableHost.swift`, the host's `RaidRules` adapter in `RuneRaidHostApp.swift`,
  `HostLobbyView.swift`, the host's player cards and dungeon scene): difficulty picker in the
  lobby; refuse new player IDs after start; send phase/results; "Back to lobby" after a loss
  (fresh `RaidRoom`, drop seats of players who are gone); show unconscious / dead on the host's
  player cards.
- **Players** (both, together): `TableClient` (Swift and Kotlin) decode the new state, belt,
  refusal and results; `HeroCard` states (grey + red sweep, skull over a semi-transparent card
  with red outline); own-screen banners; "You died" with Watch / Leave; results screen; a belt
  strip under HP and power with tap-then-target and drag onto a party card (same drop targets as
  support cards today); "Belt full" on loot; the difficulty in the header.

## Constraints

- Repo rules (`AGENTS.md`): one source of truth (rules in `shared/`, numbers in `balance.json`,
  messages in the `.proto`); never edit generated code; Swift and Kotlin change together; Pixelify
  font and palette only; `tools/build-all.sh` must pass (12 steps) and UI must be seen running.
- Ditto Data Streams are under test (`docs/08-agent-skills-testing.md`): this work shouldn't need
  new Ditto code, but if it does, load the skill first and log findings.
- All four player layouts must work: phone portrait, phone landscape, foldable closed, foldable
  open (`PlayerLayout`). The belt must fit the tight layouts (closed foldable, small phones).
- Accessibility: the unconscious countdown, death and belt need VoiceOver/TalkBack labels; the
  sweep and skull respect reduce-motion (static fill instead of animation).

## Left to the builder

- Exact message field names and numbers, and the refusal reason enum.
- The belt's look (icons from the existing loot art, sizes per layout) within the font/palette
  rules, and where exactly it sits in each layout.
- Animation timing and easing of the sweep (it must track the real ms left from the host, not a
  local timer that drifts) and of the skull appearing.
- Results screen layout, and what the host's dungeon scene shows for unconscious and dead heroes.
- Whether a party heal at a Treasure room's start counts for scoring or combos (keep today's).
- The order of work and the test list, as long as every rule above has a shared test.
