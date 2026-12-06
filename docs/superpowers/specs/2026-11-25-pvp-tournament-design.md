# PvP Tournament mode — design and phased plan

Date: 2026-11-25. Status: **approved by the user 2026-11-25 as the first version** (to be iterated on until it is fun). Nothing is built yet.

Lines marked **(call)** are choices made while writing this, not decisions by the user. Change any of them.

## What it is

A new mode, next to Raid and the Arena: a **host-run PvP tournament**, 1v1 or 2v2.

1. On the host (iPad / Mac) the organiser switches to **PVP TOURNAMENT** and picks **1V1** or **2V2**.
2. The host opens **registration**. Every phone on the mesh sees the tournament and can enter **one hero per device**.
3. The organiser presses **START TOURNAMENT**. The host builds the bracket from the registered players. The bracket must be full (2, 4, 8, 16… teams): until it is, the host shows how many more players are needed and can't start.
4. The bracket is saved as a document and syncs to every phone.
5. The host runs the bracket **one match at a time**. The phones in the match send their actions to the host; the host works out the game state and sends it back. This is how Raid works today.
6. Registered players who are not playing can **watch the current match** on their phone, and see the ladder: which match is on, and when they play.

Two hard rules from the request:

- **The host decides everything in a match**, so a changed phone app can't cheat. A phone only says "I cast this card at that target".
- **Game state uses Data Streams. Event status uses documents, DQL and sync.**

It changes the host app and both player apps (Swift and Android). There is still no Android host.

## Built for a conference booth

The tournament is run at conferences, by booth staff, for attendees who have never seen the game. Friendly is a requirement, for both groups:

**For attendees**

- **No code to type.** Open the app, press TOURNAMENT, pick a hero, press REGISTER. The tournament is found over the mesh.
- **Always one clear line about where you stand**: "You're in. 5 registered, waiting for 3 more players", "Your next match: round 2 against Mara, about 3 matches from now", "YOU'RE UP: go to the booth screen", "You're out in round 2. Thanks for playing!".
- **You are called, not expected to watch a screen**: when your match is called the phone vibrates and plays a sound, also from the ladder or while watching **(call)**.
- **Losing is gentle**: a "thanks for playing" result with your match numbers, and WATCH stays open. No dead end.
- Plain words, hero names, big buttons; nothing about streams, peers or seats on a player screen.

**For booth staff**

- **One obvious next button at every step** on the host: OPEN REGISTRATION → START TOURNAMENT → START MATCH → NEXT MATCH. Anything destructive (REMOVE, FORFEIT, CANCEL) asks first.
- **The host screen is the booth's display**: during registration it shows "PVP TOURNAMENT · 1V1 · REGISTRATION OPEN", how to join in three steps and the names as they come in; between matches the bracket and "NEXT: Vex against Mara"; during a match the duel, large, with both names.
- **Warnings say what to do**, not only what is wrong: during registration the host always shows how many more players fill the bracket ("3 more players fill a bracket of 8"), so staff know whether to call for more people or start.
- **People wander off at conferences.** A missing player never blocks the event: the host shows who is missing and offers FORFEIT. Staff can remove an entrant before the start.
- **A time estimate** before starting: "16 players · 15 matches · about 55 minutes" (matches × match length plus changeover) **(call)**, so staff can fit it into a session break.
- **Recoverable**: an app restart or a dead iPad battery offers RESUME, not a lost tournament.

## Why this is a full build, and what it reuses

Today's Arena is the opposite design: no host, each phone runs its own `ArenaHero` and the two phones trade hits (`ArenaClient`). It stays as it is. The Tournament is built on the Raid pattern instead:

| Need | Raid has | Tournament gets |
| --- | --- | --- |
| Rules on the host | `RaidRoom` (`shared/.../rules/Raid.kt`) | new `ArenaRoom` (shared Kotlin) |
| Host networking | `TableHost` | new `TournamentHost` (RRNet) |
| Phone networking | `TableClient` (Swift + Kotlin) | new `TournamentClient` (Swift + Kotlin twins) |
| Streams | `StreamHub`, `rr_ctrl` + `rr_live` | the same hub and topics, new messages |
| Finding the host | `tables` document + join code | `tournaments` document (no code: the mesh shows it) |

Reused as they are: `ArenaHero` (hit, shield, weakness, poison rules; exact integer rules on one clock), the Arena decks and HP in `balance/balance.json`, the 16 arena backdrops, the Arena duel screen (`ArenaDuelView` / Android `ArenaScreen`, already drawn for 2v2 by the look-only mock), `ArenaBot`, the hero shelf, `StatsSync`.

*2026-11-26 (user decision):* the decks are reused, but host-run matches get **their own PvP numbers**: a `tournament` section in `balance/balance.json` holds overrides of the Arena HP and card numbers (today: Warrior / Mage / Cleric HP 440 / 340 / 320, Smite 14, Judgment 17, Bandage 18 %), applied only by `ArenaRoom` (`Balance.forTournament()`). The phones' Arena keeps today's numbers. Tuning and limits: `docs/arena-sim.md`, 2026-11-26 note.

*2026-11-26, later (owner's decision, amendment to `docs/superpowers/specs/2026-11-26-arena-synced-start-design.md`):* the `tournament` section is emptied (the mechanism stays), so host-run matches play today's Arena numbers; the overrides above were balanced on instant bots and fail with a reaction delay, and the balance gates now use reaction-delay bots (`docs/arena-sim.md`, 2026-11-26 later note).

Not needed here: the Arena's `Hlc` kill-order stamps and `ArenaWitness` replay check. One host clock orders everything.

## Goals, non-goals, anti-goals

**Goals**

- A whole tournament, registration to champion, run from the host with a few buttons.
- Same result on every screen, decided only by the host.
- Phones always know: am I in, when do I play, who is playing now.
- Works on the mesh the booth has (Bluetooth, P2P Wi-Fi, LAN), including phones that reach the host through another peer.
- Swift and Kotlin player apps behave the same.

**Non-goals (first version)**

- Double elimination, round robin, third-place match, seeding by skill.
- Two matches at once, or more than one tournament per host at a time.
- Arena items and stuns (not in today's Arena either).
- An Android host.

**Anti-goals**

- Any path where a phone's own numbers (HP, damage, result) are trusted.
- A tournament that is stuck because one phone walked away.
- Changing how today's Arena or Raid behave.

## Approaches considered

| Approach | Trade-off | Verdict |
| --- | --- | --- |
| **A. Host runs the rules (Raid pattern)**: new `ArenaRoom` on the host, phones send casts, host sends state | Most new code; one clock, one authority, simple spectating | **Chosen.** It is what was asked for |
| B. Keep phone-to-phone Arena matches, host only checks them (`ArenaWitness` as referee) | Less new code, but the phones still decide; the witness can't see a hit shifted by less than a round trip; 2v2 would need 12 streams between phones | Rejected: not host-controlled |
| C. Host only keeps the bracket; matches are normal Arena matches | Cheapest | Rejected: no cheat protection, nothing to watch from the host |

> **Note, 2026-11-29 (phase 4, as built; the plan `docs/superpowers/plans/2026-11-29-pvp-tournament-phase-4.md` and guides 03-06 have the details).** The calls made for 1v1 matches:
>
> 1. **One hub:** `TournamentMatchHost` uses `TableHost`'s hub (a topic binds once per process); `TableHost` forwards messages 50-58 to a `tourneyInbox` before its own switch, so a `TourneyHello` is never seated or refused as a Raid Hello. The decisions are the pure `TourneyMatchCore` in RRFormat (which now depends on RRProto); RRNet has no test target.
> 2. **Calling a match:** NEXT MATCH writes the next `Bracket.next` match `called`. 3. **Ready is automatic** (a fighter's phone connects, says hello, sends `TourneyReady` with no tap); START MATCH (every person ready, bots always) writes `live`, then a 3 s countdown. 4. **Bots** are played by the host in `MatchRun` with `ArenaBot`, one cast per 1.5 s; `RR_AUTOPLAY` with `RR_TOURNEY` makes a fighter phone auto-cast. 5. **REPLAY** puts the match back to `called`. 6. **A host relaunch** rewrites a `live` match to `called`; RESUME, no-show FORFEIT and RESTART MATCH were built in phase 6 (see the phase-6 note under "Flow of one match", about line 263). 7. **Times on the wire are relative** (`ms_left`). 8. **The stage** comes from `Ladder.seedFor(seed, "arena:<matchId>")`. 9. **No records or claim codes** (phase 8). 10. **Watching** is phase 5 (a non-fighter gets `role: NONE`). 11. **START is no longer a dead end for 1v1.** 12. **D1 M2** is fixed (a phone keeps its own running tournament selected).
> - **Protocol 10**, messages 50-58 (`TourneyHello`, `TourneyWelcome`, `TourneyMatch`, `TourneyReady`, `TourneyCast`, `TourneyAim`, `TourneyCastResult`, `TourneyHit`, `TourneyState`). The `TourneyCastStatus` values are the shared `CastStatus` one to one plus `NOT_LIVE`.
> - **The phone duel** is the Arena's duel screen behind `DuelModel` (Swift) / `DuelSource` (Android); a called match takes over the tournament screen only while that screen is open; the back gesture is blocked in a countdown or live duel.

> **Note, 2026-11-30 (phase 5, watching, as built; the plan `docs/superpowers/plans/2026-11-30-pvp-tournament-phase-5.md` and guides 03-06 have the details).** The calls made for watching:
>
> 1. **Who may watch:** a frozen, non-bot entrant of the running 1v1 tournament who is not a fighter in the called or live match, knocked out or not. A visitor who never registered watches the booth screen.
> 2. **WATCH shows** on the ladder while a match is called or live and mine is not. A watching phone keeps watching from match to match until STOP WATCHING, Back, or its own match is called; after its own match it goes back to the ladder.
> 3. **The cap:** `TourneyMatchCore.defaultWatchCap = 4` spectators (fighters not counted; Task 8 briefly set 0, the ruling after it kept 4), host switch `RR_TOURNEY_WATCH_CAP=<n>` (0-40; 0 answers "full", it does not turn watching off). No System Configuration field. The default comes from the iPad host measurement (`docs/tournament-fanout.md`, "iPad host, spectators": Bluetooth only 0, LAN 4); while the host is on Bluetooth only (the table switched with `TableHost.tableTransports`, or the host's own radios: System Configuration's NETWORK, `RR_TRANSPORTS=ble`) the cap in force is 0 by itself unless `RR_TOURNEY_WATCH_CAP` was given at launch (`TourneyMatchCore.effectiveWatchCap`, logged), because on Bluetooth alone even the fighters failed once the other entrants' phones were on the mesh; staff set nothing, the switch stays as an override.
> 4. **Spectators get State at 5 Hz**, with no hand or power; `TourneyMatch` and `TourneyHit` as the fighters do.
> 5. **Full:** `TourneyWelcome {NONE, full}`; the phone shows "Watching is full. We'll keep trying." and says hello again every 15 s. A closed `rr_ctrl` frees a place at the host's next step once the hub's peer snapshot (250 ms) drops it, or up to 3 s later right after a welcome (`snapshotGraceMs`). No live score is written to the document.
> 6. **One hub, two modes:** the phase-4 match client gets a watch mode on the same hub; when my match is called it becomes a fighter with a new hello (`watch: false`) and the host moves it from the spectators to its seat.
> 7. **The phone's watch screen is the duel screen read-only** (side A in the party card, side B as the opponent, no hand, the newest neutral hit line, STOP WATCHING). Back stops watching and is never blocked.
> 8. **The booth view** (`HostDuelView`) shows the match big during the countdown, live and the result; the bracket while a match is only called and between matches. SwiftUI, not SpriteKit (no animated hits).
> 9. **The call alert:** YOU'RE UP vibrates and plays the system sound once per match id, only while the Tournament screen is open.
> 10. **Hit lines are shared text** (`Watch.hitLine`) for the spectator phone and the booth. The fighter's own duel lines stay as phase 4 left them.
> 11. **Lab switches:** `RR_TOURNEY_WATCH=1` / `--ez tourneyWatch true`.
> 12. **Phase-4 cleanup folded in:** the iPhone's countdown HP uses the `Balance.forTournament()` numbers, like Android.
> - **Protocol 11:** `TourneyHello.watch = 7`, `TourneyRole.SPECTATOR = 2`, `TourneyWelcome.full = 4`; no new message.

## Documents (status of the event)

Load `data-modeling`, `write-dql` and `sync-subscriptions` before writing this code (AGENTS.md: the Ditto skills are under test).

> **Note, 2026-11-27 (phase 2, as built; the plan `docs/superpowers/plans/2026-11-27-pvp-tournament-phase-2.md` and guide 03 have the reasons).** The calls that changed the documents below:
>
> - **Times are epoch milliseconds**, not ISO-8601 (`createdAt`, `updatedAt`, `registeredAt`, `removed` values): `arenaMatches` and the stats records already use epoch ms, and `Teams` compares them.
> - **`teamAt`** is a new entry field, the time the current `teamCode` was written, and `Teams` is fed it instead of `registeredAt`: with `registeredAt` a player who registered solo early and typed a code late would push out a partner who took the code first.
>   - **Ruling, 2026-11-28 (fix6, production-readiness review):** reversed for the seat order. `Teams` is fed `registeredAt` (the place in line, the order the host counts in), with the creator still first; `teamAt` is kept and clamped but orders nothing. Reason: with entries past the 32 limit on a waiting list, only the counting order ranks every counted taker ahead of every waiting-list taker on every device (wherever its 32 cut falls) and never changes a team when a place opens. `joinCheck` lets only two carry a code, so the case above now arises only in a race the phones couldn't see, and the earlier-registered player wins it.
> - **Entries carry `protocol`** as well as `rules` (the Arena needed it added later), **`bot`** (true only on test entries the host writes for `RR_TOURNEY_BOTS`) and **`v`** (1) on both documents.
> - **`removed` is written only by the removal document** (`{_id, removed: {playerId: ms}, updatedAt}`); the host's full registration document leaves it out, so a relaunch can never un-remove anyone. There is no un-remove.
> - **`hostName` is `Host #<device code>`**, not the device's own name: the lobby card falls back to it and every visitor's phone would show the owner's device name.
> - **The subscriptions carry an age cutoff**: `... AND createdAt >= :since` (tournaments) and `SELECT * FROM tournamentEntries WHERE registeredAt >= :since`, with `since` = launch time − 24 h, fixed for the process, plus a local `EVICT` of older documents at launch. The cutoff has to be in the subscription, or a peer that still holds an evicted document syncs it straight back (finding SF-024).
> - **Over 32 entries** the first 32 by `(registeredAt, playerId)` are counted and the rest are a waiting list that can withdraw and is told its place (the spec said only "This tournament is full.").
> - **The fill line** ("5 registered · 3 more fill a bracket of 8") is on the host board and the lobby card only, not on the phone's own status line (owner decision 2026-11-27).

> **Note, 2026-11-28 (phase 3, as built; guide 03 has the shapes and sizes).**
>
> - **No `teams` map in 1v1**: a 1v1 team is its player (team id = `playerId`), and the reader derives it. `teams` exists in 2v2 only.
> - **No `peerKey` on a frozen entrant**: `entrants` carry `{heroId, name, heroClass, portraitId, deviceCode, bot}`, with `name` already resolved (a blank name is the class name). A fighter is found by `playerId`.
> - **Null match fields are left out of the START write** and read as null (a round-2 match has no teams yet); a result writes every field of a changed match, nil as null.
> - **`how: "test"`** is a new match-end word, written only by the `RR_TOURNEY_ADVANCE` test switch; phase 8 records skip it.
> - **`startedAt`** (epoch ms) is written by START; `champion` and `status: "done"` by the final's result.
> - **The START document's size** is a soft target of 12 KiB, not a limit: 9405 B (1v1) and 11307 B (2v2) for 32 ASCII names.

### `tournaments` — written only by the host

`_id: {eventId: "dev", tournamentId}`. One writer, so fields are plain registers; `entrants`, `teams` and `matches` are **maps keyed by id** (not arrays) so one match can be updated without rewriting the rest.

| Field | Meaning |
| --- | --- |
| `hostPeerKey`, `hostName` | where phones open their streams |
| `format` | `1v1` or `2v2` |
| `status` | `registration` → `running` → `done` (or `cancelled`) |
| `rules`, `protocol` | balance version and stream protocol version; a phone on another version sees "needs update" and can't register (same rule as the Arena lobby) |
| `eventName`, `tableLabel` | labels from System Configuration |
| `seed` | random; fixes the bracket draw, the 2v2 teams and each match's arena |
| `entrants.<playerId>` | the host's frozen copy of each accepted entry (name, class, portrait, hero id, peer key, device code), written at START |
| `teams.<teamId>` | `{members: [playerId…], name}`; 1v1: a team of one |
| `matches.<matchId>` | `{round, index, teamA, teamB, status: pending/called/live/done, winner, how: played/forfeit, score, arena, feedsMatch}` |
| `currentMatchId` | the match being called or played |
| `champion` | team id, set at the end |
| `createdAt`, `updatedAt` | ISO-8601 |

### `tournamentEntries` — one document per device, written only by that phone

`_id: {tournamentId, playerId}`. `playerId` is the per-install id the apps already have (`Hello.player_id`). The id makes "one hero per device" a property of the data: registering again updates the same document.

Fields: `heroId`, `name`, `heroClass`, `portraitId`, `peerKey`, `deviceCode`, `registeredAt`, `withdrawn`, `rules`, and in 2v2 `teamCode` (empty = solo; see "2v2 teams").

- A phone may change hero or withdraw **only while `status = registration`**. The host ignores entry changes after START: the frozen `entrants` map is the truth.
- The host can **REMOVE** an entrant during registration (a host-side list in the `tournaments` document, `removed.<playerId>`), so a wrong or test entry can't block the start.

### Subscriptions

Every device registers the same two queries, so any peer can relay them (same reasoning as `arenaMatches` and the stats collections): `SELECT * FROM tournaments WHERE _id.eventId = :eventId` and `SELECT * FROM tournamentEntries`. Old tournaments are evicted by age **(call: 24 h)**.

## Bracket rules (shared Kotlin, pure, tested)

New `shared/.../tournament/Bracket.kt`, with Swift twins in `RRFormat` only for what the phones need to read the document ("my next match", "matches until I play").

- **Single elimination.**
- **A full bracket is required** (user decision 2026-11-25; replaces the first "even number" rule). Every place in the bracket has a player, so there are **no byes**: the number of teams is a power of two.
  - 1v1: 2, 4, 8, 16, 32 players.
  - 2v2: 4, 8, 16, 32 players (2, 4, 8, 16 teams).
- **The host always shows how many more players are needed**, live, during registration: "5 registered · **3 more players fill a bracket of 8**". START TOURNAMENT is disabled until the bracket is full, and then reads "8 registered · bracket of 8 is full · START TOURNAMENT".
  - `Bracket.fill(registered, format)` returns the next full size and how many are missing (and the size below with how many are over). One pure function, tested, used by the host and by the phones' lobby line ("Waiting for 3 more players").
  - **(call)** When the count is over a full size, the host also names the smaller option: "10 registered · 6 more fill a bracket of 16, or remove 2 to play a bracket of 8". Staff remove entrants with REMOVE (newest first is suggested); nobody is dropped automatically.
  - **(call)** Largest bracket: 32 players. More can register only up to that; the phone then says "This tournament is full".
- **2v2 teams**: prebuilt teams join with a team code, everyone else is paired by the host. See "2v2 teams" below.

## 2v2 teams (user decision 2026-11-25)

The organiser picks 1V1 or 2V2 when setting the tournament up; the format is fixed once registration opens. In a 2v2 tournament a phone registers one of three ways:

| Button | What happens |
| --- | --- |
| **CREATE A TEAM** | The phone registers its hero and shows a **team code** (4 letters, same alphabet as the Raid join code: `ACDEFHJKMNPRTUVWXY`) with "Give this code to your partner". |
| **JOIN A TEAM** | The partner types the code and registers. Both phones then show "Team: Vex & Mara". |
| **PLAY SOLO** | Registers alone: "We'll find you a partner when the tournament starts." |

Rules (shared Kotlin `tournament/Teams.kt`, pure and tested; the host is the judge):

- **A team is two entries with the same `teamCode`.** The creator's phone makes the code and writes it into its own entry; the partner writes the same code into theirs. Each phone still writes only its own document.
- **A code takes two players.** If a third entry carries the same code (two partners typed it at once, far apart on the mesh), the two earliest by `registeredAt` are the team; the third stays registered as a solo and its phone says "That team is already full. You're registered solo." A phone refuses a code that no entry carries ("No team with that code").
- **Solos are paired by the host at START, mixing classes** (user decision 2026-11-25): two solos of the same class are teamed only when it can't be helped. A created team whose partner never joined counts as a solo then **(call)**, so one missing partner can't block the start.
  - `Teams.pairSolos(solos, seed)`: shuffle the solos with the seed, group them by class, then keep taking one player from the class with the most left and one from the class with the next most. This gives the fewest same-class teams possible: there are none unless one class is more than half of the solos (5 Warriors and 1 Mage → 1 mixed team, 2 Warrior teams).
  - The seed only decides *who* among a class is picked, so the draw is the same if the host restarts, and nobody can predict their partner.
  - Tested: fewest same-class teams for every mix of 2 to 32 solos, everyone paired exactly once, same seed gives the same teams.
  - Prebuilt teams are never touched: two friends may both play Mage.
  - The phone's solo line tells players this: "Solo: we'll pair you with another class if we can."
  - **(call)** The host shows the mix during registration ("Solos: 3 Warrior · 1 Mage · 2 Cleric") so staff can see a lopsided draw coming.
  - **(call)** Class is the only thing matched on. A hero's class is frozen for solos at START, as for everyone.
- **Leaving:** while registration is open either member can leave the team (back to solo) or withdraw; the other becomes a team of one waiting for a partner again.
- **(call) Team names** are the two hero names: "Vex & Mara".
- **The count stays in players.** Because half teams and solos are paired at START, any even number of players makes whole teams, so the fill rule above doesn't change: "6 registered · 2 more players fill a bracket of 4 teams". The host also lists what it has: "2 teams ready · 2 solo players (paired at the start)".
- After START the teams are frozen in `tournaments.teams`, like the entrants. Phones show their drawn partner at once: "Your partner: Gorin".
- Every team code and partner name is shown by hero name; the team code is only for pairing up and is never a secret worth protecting (a stranger who types it simply takes the partner's place before the partner does; the creator sees the name and can leave the team).
- **(call) No draws.** At the time limit: the higher team HP share wins; equal → more damage dealt; still equal → the host replays the match.
  - *2026-11-26 (user decision):* **poison counts as damage dealt.** Each poison tick is credited to the hero who applied the poison, for the damage tie-break and for two teams knocked out in the same tick.
- **(call) A match is one game**, not best of three.

## A match (game state, Data Streams)

Load `data-streams`, `swift-sdk`, `kotlin-sdk` first.

### Rules: `ArenaRoom` (shared Kotlin)

Holds 2 or 4 `ArenaHero`s on the host's clock. `cast(slot, cardId, target, now)` pays for the card on the caster, applies the hit to the target and records it on the caster in one step, then reports events. `tick(now)` runs poison, the match clock and the end. `view(slot)` gives each phone its own hand and power plus everyone's public state; `spectatorView()` leaves the hands out. The host app adapts it to RRNet through a protocol, the way `SharedRaidRules` adapts `RaidRoom`.

*2026-11-26:* `ArenaRoom` applies the `tournament` numbers itself (`Balance.forTournament()`) and counts poison ticks in each hero's damage dealt (see "No draws").

2v2 adds: a target choice (which opponent, or my partner), partner cards (Heal, Guard Ally, Divine Shield, Mana Gift, Revive at 25 %; `docs/01-game-design.md`), a 2v2 deck per class in `balance.json`, and the end rule (a team is out when both heroes are down).

> **Note, 2026-12-04 (phase 7, 2v2 matches, as built; the plan `docs/superpowers/plans/2026-12-01-pvp-tournament-phase-7.md`, guides 03-06 and 09 have the details).** The calls made for 2v2:
>
> **Owner decisions.** 2026-12-01: partner cards are simple, with no catch; the 2v2 decks swap partner cards in, keep the same 4 attacks and are gated in the simulator at 40–60 % per class; targeting is by dragging a card onto a hero. 2026-12-02 (Task 6b): the smooth gauge and an honest gate: the power gauge refills locally between the host's States, and the steady tournament duel is judged by FrameTimeline missed deadlines (guide 06). Task 6 ruling, kept: **aim badges instead of aim lines** (guide 06 forbids a full-screen effects canvas on Android). 2026-12-03: **PvP hit effects are not built** (damage pops, hit flash or shake, sliding HP bars); they come right after phase 7 as their own short phase.
>
> 1. **Slots and teams:** slots 0–1 are side A (team 0, its members in `TourneyTeam.members` order), slots 2–3 side B. Every winner, forfeit and correction is a team (`Match.played(winnerTeam)`, `forfeit(loserTeam)`, `correct(team)`); in 1v1 team = side = slot.
> 2. **Partner cards** land at once on the partner: Heal (`soloHealPct`, 20 % in 2v2), Divine Shield (the next hit within 4 s), Guard Ally (the partner's next attack within 4 s hits the guard at half, with the partner's weakness), Mana Gift (+3, capped), Revive (a knocked-out partner back at `arenaReviveHpPct` 25 %). A partner card at a knocked-out partner (but Revive), Revive at a standing one, an ally card in 1v1 and in 2v2 any non-attack at an opponent are NO_TARGET, nothing paid. "All" cards hit both opponents; Holy Nova's party heal heals the partner too.
> 3. **2v2 decks** (`arena2v2Deck`): Warrior Second Wind → Guard Ally, Mage Mana Shield → Mana Gift, Cleric adds Revive, Rogue unchanged. Balance version 7 → 8.
> 4. **2v2 numbers** in a new `twoVTwo` section (`Balance.forTwoVTwo()` on top of `forTournament()`, applied by `ArenaRoom` with 4 heroes): Warrior Arena HP 540, Mage 270, Heal 20 %, Divine Shield cost 4, Revive 25 %.
> 5. **The gate** (`ArenaSimTest.twoVTwoKeepsEveryClassInRange`, `noTeamCompositionDominates`): every class 0.40–0.60, no composition above 0.70. Report: Warrior .48, Mage .53, Cleric .50, Rogue .50; best composition .68 (thin margin, guide 09).
> 6. **Bot targets** are one shared rule, `ArenaBot.target`, for host bots and phone auto-play.
> 7. **Wire, protocol 12:** `TourneySeat.team = 6`, `TourneyWelcome.team = 5`, `TourneyOutcome.winner_team = 5` (−1 = replay; `winner_slot` stays for 1v1), `TourneyHeroState.guarded = 11`, `TourneyHit.aimed_slot = 10` (a guarded hit), new body `TourneyAssist` (envelope 59). A 1v1 match's bytes are unchanged. A cast's `target_slot` is honoured.
> 8. **Screens:** the phone duel puts both opponents on top and the party column (partner, then me) below, one stacked column; drag onto either opponent, the partner or me; a tap goes to the default target. Spectators see all four heroes. The booth shows two framed teams with AGAINST between them. The host panel has four seat lines and FORFEIT per team ("FORFEIT Vex & Mara"); "Vex & Mara win"; my team's result is "You won!" / "You lost." as in 1v1.
> 9. **The 2V2 lock is off:** the host's 2V2 choice is open to everyone; `RR_TOURNEY=2v2` only opens a 2v2 registration. `RR_TOURNEY_PLAY=auto`, `RR_TOURNEY_FORFEIT`, `RR_TOURNEY_RESTART` and `RR_TOURNEY_CORRECT` work in 2v2.
> - **Android** is the Cocos player (Compose was retired on main, 2026-12-03); it reached Swift parity for 2v2 in `docs/superpowers/plans/2026-12-03-pvp-tournament-cocos-parity.md`.
> - **Not built:** the Arena's own 2v2 (phone to phone); PvP hit effects (next short phase). **Not yet:** records and claim codes (phase 8).

### Messages (`proto/runeraid/v1/messages.proto`, new, numbers 50+)

Sketch; the exact fields are settled in the phase plan. Fixtures regenerated, protocol version bumped.

| Message | Direction, topic | Carries |
| --- | --- | --- |
| `TourneyHello` | phone → host, both topics | player id, tournament id, protocol, claim-code hash |
| `TourneyWelcome` | host → phone, `rr_ctrl` | your role now: fighter (slot, team) or spectator; current match |
| `TourneyMatch` | host → every phone, `rr_ctrl` | match id, phase: called / countdown / live / finished, arena, seats, result |
| `TourneyReady` | fighter → host, `rr_ctrl` | "I'm here" for the called match |
| `TourneyCast` | fighter → host, `rr_ctrl` | cast id, card id, target |
| `TourneyAim` | fighter → host, `rr_live` | card and target while dragging |
| `TourneyCastResult`, `TourneyHit` | host → phones, `rr_ctrl` | what a cast did, to the caster, the target and (trimmed) spectators |
| `TourneyState` | host → phones, `rr_live`, 10 Hz | every hero's HP, shields, weakness glow, who aims at whom; a fighter's copy adds its own hand and power |

The host dedupes cast ids per player and ignores casts from anyone who is not seated in the live match.

### Flow of one match

1. The host marks the match `called` in the document. The fighters' phones show **YOU'RE UP**, connect to the host and send `TourneyReady`.
2. When every fighter is ready the host can press **START MATCH** (3 s countdown, then live).
3. The match runs; the host writes the result into `matches.<id>` and the winner moves on. The host shows **NEXT MATCH**.

Things that go wrong:

- **No-show:** after the call the host shows who is missing and offers **FORFEIT** (walkover) **(call: manual, with a 60 s countdown shown; never automatic)**.
- **A fighter drops mid-match:** the seat is kept (as in Raid) and the hero stands idle; reconnecting gives the seat back. The organiser can also **RESTART MATCH** or **FORFEIT**.
- **The host app restarts:** it finds its own `running` tournament and offers **RESUME**; a match that was live starts again from the beginning.

> **Note, 2026-12-01 (phase 6, when things go wrong, as built; the plan `docs/superpowers/plans/2026-12-01-pvp-tournament-phase-6.md`, guides 03, 05, 06 and 09 have the details).** The calls made for the things that go wrong:
>
> **Owner decisions of 2026-12-01.** Staff always override everything else, and forfeits must be stable. FORFEIT is available at once, and the 60 s clock is a hint. A recorded result can be changed until the match it feeds has started.
>
> 1. **FORFEIT is always there.** From the moment a match is called, through the countdown and live play, the panel offers FORFEIT for both seats (the "manual" call above is kept: nothing forfeits by itself). The 60 s no-show clock (`Match.NO_SHOW_MS`) is a hint: it counts down on each seat whose person is not ready, and FORFEIT is highlighted when it runs out. A seat whose phone dropped reads "connection lost". Bots are always ready.
> 2. **Staff always win.** A confirmed FORFEIT, RESTART MATCH or CHANGE RESULT is never refused because a player arrived, a match ended on its own, or a result is being written; it discards an automatic result not yet written, or overwrites one that is. The only refusals are an unknown match, 2v2 (phase 7), and a correction of a match whose fed match has started. One action runs at a time; CANCEL TOURNAMENT always stays available and wins.
> 3. **Stable saving.** Each action is one document change, retried until it lands (1 s, 2 s, 4 s, then every 5 s; "Still saving" after 15 s). The streams' FINISHED is sent only after the write lands. The engine waits with no time limit for writes still out and for the echoes of the action's own match and fed match. If the host dies before the write lands, the action is lost: RESUME shows the match as the document has it, and staff press it again. The plan's "the panel says nothing was saved" after a host death is not built; RESUME shows the document's truth and staff press again.
> 4. **CHANGE RESULT** works on any `done` match whose fed match is `pending` or `called` (not live, not done), and on the final until NEW TOURNAMENT. The options are "{a} WINS", "{b} WINS" and PLAY AGAIN. A fed match that was only called goes back to `pending`. PLAY AGAIN puts the match back to `pending`; on the final it clears the champion and sets the tournament `running` again.
> 5. **RESTART MATCH** is offered while a match counts down or is live: the match goes `live` to `called`, both phones go back to ready with no tap, and START MATCH plays it again at full health.
> 6. **RESUME.** A relaunched host whose saved tournament is `running` shows a RESUME card ("A TOURNAMENT IS RUNNING", the format, size and round, the next or interrupted match, RESUME and CANCEL TOURNAMENT). Nothing is written and the engine stays parked until RESUME; then a live match is rewritten to `called`.
> 7. **Phones** read every result from the document as well as the stream. Wording: "You win: {name} forfeited.", "This match went to {name} by forfeit.", "{name} wins by forfeit", "{a} beat {b} by forfeit", "The booth changed your last result: {a} beat {b}.", "The booth will replay your last match."
> - **No proto change: protocol stays 11.** A forfeit is `TOURNEY_END_FORFEIT` on the wire and `how: "forfeit"` in the document.
> - **Not yet:** 2v2 (phase 7), records and claim codes (phase 8).

### Watching

- The **host screen** shows the live match big (it is the booth's main screen) and the bracket.
- A registered phone that isn't fighting can press **WATCH**: it opens streams to the host as a spectator and shows the duel screen read-only, from `TourneyState`.
- Phones that are not watching still get the ladder, the current match and each result from the document.
- **Open risk: how many phones one host can stream to at once.** Raid has only ever run 4 phones per host. Phase 0 measures it on the lab devices (Bluetooth-only is the worst case). **(call)** Fighters always get a place; spectators are capped at the measured safe number and the rest see "Watching is full" with the document's live score.
  - *2026-11-25, simulators only:* a Mac host kept 12 iOS simulators over LAN on the 10 Hz State (`RR_FANOUT`; 14 failed once the Mac itself was saturated). This is a floor for the software path, not a radio result. See `docs/tournament-fanout.md`. What is still owed is the run with a physical iPad as the host, and the cap waits for it.
  - *2026-11-25, Mac host with physical phones (Pixel 10, Pixel 6a, Galaxy S20+, iPhone 11, iPad mini; at most 5 phones):* safe phones 2 (Bluetooth-only), 0 (P2P Wi-Fi: even one phone broke the 200 ms RTT rule), 5 (LAN, all we had). See `docs/tournament-fanout.md`, "Hardware run". The host was a Mac, not the booth iPad (a new host install stops at the iOS permission prompts), so the open risk stays and no cap is set. If the iPad host also gives 2 on Bluetooth, the cap rule gives 0 spectators.

## Screens

**Host** (`HostLobbyView`): a RAID | PVP TOURNAMENT switch at the top of the main view (only while nothing is running). Tournament main view: format picker, OPEN REGISTRATION, the entrant list with REMOVE, the count with "N more players fill a bracket of M", START TOURNAMENT (enabled only on a full bracket); then the bracket, the current match with who is ready, START MATCH / FORFEIT / RESTART MATCH, NEXT MATCH; at the end the champion. Detail view: the live duel, or the bracket between matches.

**Phones** (Main screen gets a **TOURNAMENT** button; rule in `MainMenu`, twins):

1. Tournament lobby: the open tournament(s) with their format, the hero shelf, "5 registered · waiting for 3 more players". 1v1: **REGISTER** / **WITHDRAW**. 2v2: **CREATE A TEAM** (shows the team code), **JOIN A TEAM** (type a code), **PLAY SOLO**; then the team line ("Team: Vex & Mara", or "Waiting for your partner · code KHAT", or "Solo: partner drawn at the start"), **LEAVE TEAM** / **WITHDRAW**.
2. Ladder: the bracket, my path marked, "Your next match: round 2 against Mara, 3 matches from now", who is playing now, **WATCH**.
3. YOU'RE UP → countdown → the duel screen (driven by the host) → result.
4. Out of the tournament: the ladder and WATCH stay.

Text names players by hero name, never by slot. Pixelify Sans and the palette everywhere. The Arena's single-column layout rule holds for the duel screen.

## Pixel art for the new buttons

Buttons are the existing `button_frame` plus an icon from `art/icons` (128×128, 1 PixelLab generation each). New icons, added to `art/icons/icons.json` and installed with `install_art.py`:

| Id | Used on | Subject (to refine in the manifest) |
| --- | --- | --- |
| `menu_tournament` | phones' Main screen | a gold trophy cup over two crossed swords |
| `mode_tournament` | host mode switch | a tournament banner on a pole with a laurel |
| `tourney_1v1` | host format picker | two helmets facing each other |
| `tourney_2v2` | host format picker | two pairs of helmets facing each other |
| `tourney_register` | REGISTER | a quill signing a scroll with a wax seal |
| `tourney_team_create` | CREATE A TEAM | two small banners tied together with a gold cord |
| `tourney_team_join` | JOIN A TEAM | two gauntlets clasping in a handshake |
| `tourney_solo` | PLAY SOLO | a single helmet with a question-mark rune beside it |
| `tourney_start` | START TOURNAMENT / START MATCH | a brass war horn |
| `tourney_watch` | WATCH | a brass spyglass |
| `tourney_ladder` | ladder / bracket | a bracket tree carved in stone |
| `tourney_champion` | champion screen | a laurel crown with a gem |

About 12 generations plus retries. **Ask before running the batch**, review with `gallery.py`, mark approved, then install.

## Phases

Each phase ends with `tools/build-all.sh` (12 × PASS) and a run on the physical lab devices, and gets its own step-by-step plan in `docs/superpowers/plans/` before its code is written.

| # | Phase | Result |
| --- | --- | --- |
| 0 | **Measure** | How many phones one iPad host holds on `rr_ctrl` + `rr_live` (LAN, P2P Wi-Fi, Bluetooth-only), with the existing Raid build and bots. Sets the spectator cap |
| 1 | **Rules** | `Bracket` and `ArenaRoom` (1v1) in `shared/`, with tests; `simulateArena` also runs matches through `ArenaRoom` and gives the same win rates |
| 2 | **Registration, both formats** | `tournaments` + `tournamentEntries`, `TournamentSync` on all three apps; host mode switch, 1V1 / 2V2 picker and registration screen; phones' TOURNAMENT button, lobby and REGISTER; for 2v2 the team rules (`Teams.kt`), team codes, CREATE / JOIN / PLAY SOLO and the host's team list. The new icons |
| 3 | **Bracket, both formats** | The 2v2 solo pairing at START; the live "N more players fill a bracket of M" count on the host and phones; START TOURNAMENT on a full bracket only; bracket in the document; ladder screens on host and phones |
| 4 | **1v1 matches** | New messages and fixtures; `TournamentHost`; `TournamentClient` twins; the duel screen driven by the host; results and advancing; a whole 1v1 tournament end to end |
| 5 | **Watching** | Spectator streams, WATCH, the cap, the host's big match view |
| 6 | **When things go wrong** | No-show and FORFEIT, drop and reconnect, RESTART MATCH, host RESUME, cancel; test switches (`RR_TOURNEY=…`, bots that register) |
| 7 | **2v2 matches** | 2v2 decks and partner cards in the rules and balance, the simulator, `ArenaRoom` with four heroes, targeting on the duel screen; a whole 2v2 tournament end to end |
| 8 | **Records and finish** | Host-written match records, prize code for the champion, leaderboard tab; guide, skills and STATUS updated; full hardware check |

*2026-11-26 (user decision), phase 1:* "gives the same win rates" is checked as an engine check, not at the bots' fixed beat: with the same numbers and the same varied bot timing, every class's host-run rate is within 0.05 of phone-to-phone (`ArenaSimTest.hostRunEngineMatchesPhoneToPhoneAtTheSameNumbersAndTiming`, replacing `hostRunDuelsKeepTheClassBalance`). A second test gates the Tournament numbers: with human-like bot timing every class wins 0.40–0.60 (`tournamentDuelsKeepEveryClassInRange`). *Superseded 2026-11-26 (later):* both tests above were replaced by the reaction-model gates `ArenaSimTest.phoneArenaUnderTheReactionModelKeepsEveryClassInRange`, `hostRunDuelsUnderTheReactionModelKeepEveryClassInRange` and `theTwoEnginesAgreeUnderTheReactionModel`; see `docs/arena-sim.md`.

Both formats are part of the mode. Registration, teams and the bracket work for 1v1 and 2v2 from phases 2 and 3. 1v1 matches are playable end to end after phase 4; 2v2 matches after phase 7, because they need rules today's Arena never had (partner cards, four heroes). Until phase 7 the host's 2V2 choice was a test switch only, so no conference build could open a 2v2 tournament it couldn't play; since phase 7 it is open to everyone.

## Left to the builder

- Whether `TournamentHost` shares `TableHost`'s `StreamHub` or owns one (a topic can be bound once per process).
- Exact message fields and numbers, and the new protocol version.
- The host's live match view: SpriteKit like `RaidScene`, or the SwiftUI duel screen scaled up.
- Bracket drawing on small phones (scroll, or "my path" only).
