# PvP Tournament phase 7 (2v2 matches) Implementation Plan

> **Status, 2026-12-03 (owner decision).** Main retired the Jetpack Compose Android player. The Android player is now Cocos2d-x (`android-cocos`, flavor `kotlinDitto`). Pure Kotlin lives in `android/core` and the Ditto shells in `android/net`, merged in `ce243e7`.
>
> **Done:** Tasks 1–6 and the Task 6b perf work (the smooth power gauge).
>
> **Dropped with Compose:** the Android screen parts of Tasks 5, 6 and 6b.
>
> **Before Task 7:** run `docs/superpowers/plans/2026-12-03-pvp-tournament-cocos-parity.md`, which brings the Cocos player to Swift parity for tournaments through Task 6.
>
> **From Task 7 on:** every "Android", "Compose", "`MainActivity.kt`" or "android/app" mention in this plan means the Cocos player:
> - `android-cocos/app/src/main/{kotlin,cpp}`;
> - the `kotlinDitto` flavor;
> - `android/core` and `android/net`.
>
> Work is Swift and Cocos only.
>
> **Update, 2026-12-04: Cocos parity is done** (Tasks 1–8 of `docs/superpowers/plans/2026-12-03-pvp-tournament-cocos-parity.md`; `docs/STATUS.md` and guide 09, "PvP Tournament on the Cocos player"). Its Task 9, the lab run, was done the same day with physical phones (Galaxy Z Fold5, Pixel 10a, Pixel 10, iPhone 14, iPhone 11) against an iPad mini **simulator** host, because the physical iPad was locked; the run against the physical iPad host is still to do. A final fix wave followed (`final-fix-report.md`). Then phase 7 resumes at **Task 7**, with Swift and Cocos only (ask the owner before resuming). The Cocos files for the tournament: `CocosTournament.kt`, `CocosTournamentScreen.kt` + `TournamentPage.cpp` (the page), `CocosDuelAdapter.kt` + `ArenaShellScene.cpp` (the duel), `KotlinDittoTournament.kt` (kotlinDitto).

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A 2v2 tournament plays end to end. The host runs four-hero matches. Each class plays a 2v2 deck with partner cards. Players drag a card onto either opponent or onto their partner. Spectators and the booth follow all four heroes. The host's 2V2 choice is no longer a test switch.

**Architecture:**
- **Shared rules.** `ArenaRoom` (shared Kotlin) takes four heroes. Slots 0–1 are side A and slots 2–3 are side B; `teamOf` is unchanged. Partner cards apply at once to the partner (owner decision). Cards that hit "all" hit both opponents.
- **Balance.** Each class gets an `arena2v2Deck`. A new `twoVTwo` balance section holds 2v2-only overrides, which `ArenaRoom` applies when it has four heroes, as it applies `forTournament()`. The 1v1 Arena and Raid never read it.
- **Host engine.** The phase-4–6 match engine and phone clients learn teams: a team per seat, the winner as a team, a cast's `target_slot`, and the partner's assists. This needs protocol **12**.
- **Phone screen.** The duel screen uses the existing 2v2 mock layout and adds drag-to-target.
- **Lab bots.** Bots choose targets with a shared rule.

**Tech Stack:** Kotlin Multiplatform (`shared/`), Swift/SwiftUI (RRFormat, RRNet, both Apple apps), Jetpack Compose (android/app, android/net), protobuf (swift-protobuf + Wire), Ditto 5.2.0 Data Streams.

**Spec:** `docs/superpowers/specs/2026-11-25-pvp-tournament-design.md`. The sections that apply:
- "A match": the Rules paragraph's 2v2 additions;
- "2v2 teams": the end rule and no draws;
- "Phases": phase 7;
- "Screens".

The card list and partner-card intent are in `docs/01-game-design.md` (Card list; Arena mode, How it plays). The match engine this builds on is described in the phase 4–6 plans in `docs/superpowers/plans/`. Phase-6 leftovers are in `.superpowers/sdd/2026-12-01-pvp-tournament-phase-6/progress.md`.

**Owner decisions, 2026-12-01:**
1. Partner cards are simple, with no catch.
2. The 2v2 decks swap partner cards in, keeping the same 4 attacks, and are gated in the simulator at 40–60%.
3. Targeting is by dragging onto a hero.

## Global Constraints

- **Ditto:** 5.2.0, small-peers mode, offline license, Data Streams as in AGENTS.md. Load `data-streams`, `swift-sdk` and `kotlin-sdk` before writing Ditto code. A skill gap or failure becomes `docs/skill-findings/SF-###.md` plus a `// SKILL-FINDING SF-###:` marker.
- **Stream messages:** they live only in `proto/runeraid/v1/messages.proto`. Regenerate the fixtures; `fixturegen --check` must pass.
  - Protocol goes **11 → 12** on both platforms, with the history line "12: PvP Tournament 2v2 (TourneySeat.team, TourneyWelcome.team, TourneyOutcome.winner_team, TourneyHeroState.guarded, TourneyAssist)".
  - The balance `version` goes up by one, because the decks change.
- **Numbers and rules:** game numbers live only in `balance/balance.json`. Every rule is shared Kotlin (no Ditto, no UI). Swift reaches rules only through the adapters, and the RRFormat ↔ android/net twins share test vectors. RRNet has no test target, so testable logic goes in RRFormat.
- **Unchanged modes:** the 1v1 Arena, the 1v1 tournament and the Raid must play exactly as today. Their balance gates (`./gradlew :shared:simulate`, `ArenaSimTest`) must stay green, and 1v1 decks don't change.
- **Text and layout:** player-facing text uses hero names (fallback class), never "P<n>", slots or peer keys. Team names are "Vex & Mara". Phone screens are one stacked column; the booth view may use the iPad's width.
- **No commits during tasks:** each "record the tree id" step uses the workspace snapshot script. The user pushes to PR #7 on request. Never stage `ditto.properties`, `apple/Config/Secrets.xcconfig` or `local.properties`.
- **No PixelLab.**
- **End of phase:** `tools/build-all.sh` (12 × PASS), `./gradlew :shared:simulate` (gates pass; revert `docs/balance-sim.md` if only its header changed), `./gradlew :shared:simulateArena`, and a run on the physical lab devices.
- **On devices:**
  - Never uninstall apps; back up and restore each device.
  - Never use the personal iPhone "iPhone Duo".
  - The iPad host ends launched with only `RR_HOST_CODE=LABX`, in RAID, nothing open.
  - Ask the controller which devices are free.

## Decisions (rulings made while planning)

1. **Slots and teams.** Slots 0–1 are side A (`teamA`'s members in `TourneyTeam.members` order) and slots 2–3 are side B. `ArenaRoom.teamOf(slot)` stays `slot < slots/2`.
   - A match's side 0/1 = team 0/1.
   - Every "winner" in the match engine and on the wire is a **team** (`winner_team`). The old `winner_slot` stays in the proto, filled for 1v1 only.
2. **Partner cards in 2v2.** The partner is the other slot on my team. Each card applies at once:
   - **Heal:** dragged onto the partner, it heals them `soloHealPct` (30%). Tapped or dropped on yourself, it heals you 30% (as in 1v1).
   - **Divine Shield:** blocks the target's next hit within `blockMs` (4 s), whether yourself or the partner. In the Arena it also blocks a stun.
   - **Guard Ally:** for `guardMs` (4 s), the partner's next incoming attack hits the guard instead, at half damage, with the weakness multiplier still applied. Nothing happens if the guard is knocked out first.
   - **Mana Gift:** `powerGift` (+3) to the partner's power bar, capped at its max.
   - **Revive:** only onto a knocked-out partner. It brings them back at `arenaReviveHpPct` (new key, **25**), with an empty hand cycle restarted and their poison cleared.
   - **Refused casts:**
     - a partner card on a knocked-out partner (except Revive): `NO_TARGET`, nothing paid;
     - Revive on a standing partner: `NO_TARGET`;
     - any partner card in 1v1: the self form, or `NO_TARGET` for ally-only cards.
3. **"All" cards** (`Holy Nova`, `Venom Cloud`, and any `target: all` card) hit every opponent still standing. Holy Nova's party heal heals both teammates.
4. **2v2 decks.** These are the 1v1 `arenaDeck` with partner cards swapped in, keeping exactly 4 attacks. The deck rule is relaxed: a 2v2 deck may hold `ally` cards.

   | Class | `arena2v2Deck` |
   | --- | --- |
   | Warrior | `cleave`, `shatter_strike`, `flame_brand`, `shield_bash`, `shield_wall`, `guard_ally` |
   | Mage | `firebolt`, `frost_lance`, `scorch`, `siphon`, `mana_gift` |
   | Cleric | `smite`, `radiant_mark`, `holy_nova`, `judgment`, `heal`, `divine_shield`, `revive` |
   | Rogue | `backstab`, `poison_dagger`, `exploit`, `venom_cloud`, `shadowstep`, `bandage` |

   Changes from the 1v1 decks: the Warrior's Second Wind becomes Guard Ally; the Mage's Mana Shield becomes Mana Gift; the Cleric adds Revive (7 cards); the Rogue's deck is unchanged.
5. **2v2 numbers** live in a new `balance.json` section `twoVTwo` with the same override shape as `tournament`: `arena`, `classes`, `cards`, plus `arenaReviveHpPct`.
   - `Balance.forTwoVTwo()` applies it on top of `forTournament()`.
   - `ArenaRoom` applies both when it has 4 heroes.
   - Task 2 tunes it until the gate passes. It starts empty except `arenaReviveHpPct: 25`.
6. **The 2v2 simulator gate.** In `ArenaSimTest.twoVTwoKeepsEveryClassInRange`, reaction-model bots play every team composition with two different classes, in both orders, plus same-class teams. Over those matches, every class's win rate is within **0.40–0.60**. No team composition may win above **0.70** against the field.
   - The results go in `docs/arena-sim.md` under a "2v2" section, written by `simulateArena`.
7. **Bot targets** (a shared rule, `ArenaBot.target(...)`, used by host bots and phone auto-play):
   - **Attacks:** the opponent whose weakness glows if the card matches it; else the opponent with the lowest HP share; never a knocked-out one.
   - **Partner cards:**
     - Revive when the partner is knocked out;
     - Heal when the partner is under 50% and lower than me;
     - Divine Shield or Guard Ally when an opponent aims at the partner;
     - Mana Gift when the partner's power is under half;
     - otherwise the card is cast on myself where it has a self form, or not picked.
8. **Wire (protocol 12).**
   - `TourneySeat.team = 6`.
   - `TourneyWelcome.team = 5` (the fighter's team).
   - `TourneyOutcome.winner_team = 5` (−1 = replay).
   - `TourneyHeroState.guarded = 11` (a guard is up for this hero).
   - New body `TourneyAssist { caster_slot = 1; target_slot = 2; card_id = 3; healed = 4; power = 5; revived = 6; shielded = 7; guarded = 8; }`, envelope field **59**, sent on `rr_ctrl` to the match's fighters and spectators.
   - A cast's `target_slot` is now honoured. A cast at a slot on the wrong team, or a non-Revive cast at a knocked-out slot, gets `TOURNEY_CAST_NO_TARGET`.
9. **Duel screen in 2v2** (owner decision: drag onto a hero). Both opponents are at the top, side by side as in the mock, and below them the party column (partner, then me).
   - **Drag:** a card can be dragged onto either opponent, onto the partner, or onto myself.
   - **Tap:**
     - an attack goes at the last opponent I targeted, or else the bot rule's choice;
     - a partner card goes at the partner;
     - a self card goes at me.
   - **Drop targets:** a knocked-out opponent is not one; a knocked-out partner is one only for Revive.
   - **Aim lines** show for every hero.
   - **Spectators** see all four heroes read-only.
   - **The booth** (`HostDuelView`) shows the four heroes as two pairs.
10. **The tournament rules.**
    - `Match.seats` gives 4 seats for 2v2; `MatchSeat` gains `team`.
    - `role`, `canWatch`, `call`, `goLive`, `played(winnerTeam)`, `forfeit(team)`, `correct` and `restart` all work for 2v2.
    - The host panel lists four seat lines. In 2v2, FORFEIT is **per team**: "FORFEIT Vex & Mara". The no-show clock runs per person, and FORFEIT highlights when any member's clock runs out.
    - The phone result lines use the team name: "Vex & Mara win", and "You win!" / "You lost." for my team.
    - `Match.winnerSlot` becomes `winnerTeam` for both formats. 1v1 keeps working because team = side.
11. **The 2V2 lock comes off.** The host's 2V2 choice is enabled. `twoVTwoLocked` and `twoVTwoLater` and their guards are removed. `RR_TOURNEY=2v2` stays as the launch switch that opens a 2v2 registration. `RR_TOURNEY_PLAY=auto`, `RR_TOURNEY_FORFEIT`, `RR_TOURNEY_RESTART` and `RR_TOURNEY_CORRECT` work for 2v2.
12. **Out of scope:** the phone-to-phone 2v2 Arena (the Arena lobby's "CREATE A 2V2 MATCH" stays disabled). Records and claim codes are phase 8.
13. **Phase-6 leftovers in Task 8:**
    - the misleading `stop()` log during the confirm phase;
    - M5: a re-welcome during a FORFEIT save shows a stale COUNTDOWN `msLeft`, or a natural FINISHED that the forfeit reverses; send the forfeit's outcome-to-be instead;
    - M8: the iOS correction announcement repeats when the ladder reappears; announce once per correction.

## Review Focus

1. **A partner card cast at a knocked-out partner, a Revive on a standing partner, or an attack at my own partner** (a changed app, or a drag that lands wrong) → refused with `NO_TARGET` and nothing paid; the phone shows the existing "not now" feedback. Tests: Task 1 `partnerCardOnAKnockedOutPartnerIsRefused`, `reviveOnAStandingPartnerIsRefused`, `attackAtMyPartnerIsRefused`; Task 4 `castAtTheWrongTeamGetsNoTarget`.
2. **One hero of each team is knocked out** → the match goes on with two heroes; the team is out only when both are down; at time-out, the team HP share decides. Tests: Task 1 `aTeamIsOutOnlyWhenBothHeroesAreDown`, `timeOutUsesTeamHpShare`.
3. **A fighter in a 2v2 match drops, or never shows** → its partner keeps playing; staff FORFEIT the whole team, never one player. Tests: Task 3 `forfeitIn2v2NamesTheTeam`; Task 4 `aDroppedFighterIn2v2KeepsItsPartnerPlaying`.
4. **Both opponents are dead except one, and a player taps an attack** → it goes to the standing opponent, never a knocked-out one. Tests: Task 1 `ArenaBot.target` vectors; Task 5 `tapAttackSkipsAKnockedOutOpponent` (both twins).
5. **A 1v1 tournament after this phase** → plays exactly as before: same decks, same numbers, same messages apart from the new fields, which stay at their defaults. Tests: Task 2 the existing 1v1 gates unchanged; Task 3 the existing `MatchTest` 1v1 suite; Task 4 the existing `TourneyMatchCoreTests`.

---

### Task 1: Four-hero rules, partner cards, 2v2 decks, bot targets

**Files:**
- Modify:
  - `shared/src/commonMain/kotlin/com/ditto/runeraid/rules/ArenaRoom.kt` (4 heroes, target rules, partner cards, "all" cards);
  - `Arena.kt` (the `ArenaHero` partner effects: guard, revive, gift, shield or heal applied by another hero);
  - `Balance.kt` (`arena2v2Deck`, the `twoVTwo` section, `forTwoVTwo()`, validation);
  - `ArenaBot.kt` (`target`, partner-aware `pick`);
  - `shared/.../tournament/MatchRun.kt` (bots use `ArenaBot.target`);
  - `balance/balance.json` (decks, `twoVTwo: { "arenaReviveHpPct": 25 }`, `version` +1).
- Test: `shared/src/commonTest/kotlin/com/ditto/runeraid/rules/ArenaRoomTest.kt`, `ArenaRoomEndTest.kt`, `ArenaBotTest.kt`, `BalanceTest.kt`; `shared/.../tournament/MatchRunTest.kt`.

**Interfaces:**
- Produces:
  - `ArenaRoom(balance, classIds: List<String>, startMs)`, which accepts 2 or 4.
  - `fun partnerOf(slot: Int): Int?`.
  - `ArenaRoomEvent.Assist(casterSlot, targetSlot, cardWireId, healed: Int, power: Int, revived: Boolean, shielded: Boolean, guarded: Boolean)`.
  - `ArenaHeroView.guarded: Boolean`.
  - `Balance.forTwoVTwo(): Balance`.
  - `ClassDef.arena2v2Deck: List<String>`.
  - `fun ArenaBot.target(view: ArenaRoomView, slot: Int, cardWireId: Int): Int?`. Its rule is Decision 7.
  - `ArenaBot.pick(...)` gains the view, so it can choose partner cards.
- [ ] **Step 1: Write the failing tests:**
  - rules:
    - `fourHeroesMakeTwoTeams`
    - `aTeamIsOutOnlyWhenBothHeroesAreDown`
    - `timeOutUsesTeamHpShare`
    - `attackAtMyPartnerIsRefused`
    - `attackAtAKnockedOutOpponentIsRefused`
  - partner cards:
    - `healOnPartnerHeals30Percent`
    - `divineShieldOnPartnerBlocksTheirNextHit`
    - `guardAllyTakesThePartnersNextHitAtHalf` (weakness still applied)
    - `guardEndsAfterGuardMs`
    - `manaGiftAddsThreePowerCapped`
    - `reviveBringsAKnockedOutPartnerBackAt25Percent`
    - `reviveOnAStandingPartnerIsRefused`
    - `partnerCardOnAKnockedOutPartnerIsRefused` (nothing paid)
    - `partnerCardsIn1v1KeepTheirSelfForm`
  - "all" cards: `holyNovaHitsBothOpponentsAndHealsBothTeammates`
  - balance:
    - `twoVTwoDecksHaveFourAttacks`
    - `twoVTwoNumbersApplyOnlyWithFourHeroes`
    - `oneVOneDecksAreUnchanged`
  - bot targets:
    - `botTargetsTheGlowingWeakOpponent`
    - `botTargetsTheLowerHpOpponent`
    - `botNeverTargetsAKnockedOutOpponent`
    - `botRevivesAKnockedOutPartner`
    - `botHealsALowPartner`
  - `MatchRun`: `matchRunPlaysA2v2BotMatchToAnEnd`
- [ ] **Step 2:** Run `./gradlew :shared:jvmTest --tests '*Arena*' --tests '*Balance*' --tests '*MatchRun*'`. Expected: FAIL.
- [ ] **Step 3:** Implement per Decisions 1–5 and 7. Remove the `require(classIds.size == 2)` and its doc line.
- [ ] **Step 4:** Run `./gradlew :shared:jvmTest`. Expected: PASS, with the existing 1v1 tests unchanged.
- [ ] **Step 5:** Record the tree id.

### Task 2: The 2v2 simulator and gate

**Files:**
- Modify: `shared/src/jvmMain/kotlin/com/ditto/runeraid/bot/ArenaSim.kt` (team matches through `ArenaRoom` with reaction-model bots and `ArenaBot.target`), the `simulateArena` task output, `docs/arena-sim.md` ("2v2" section), and `balance/balance.json`'s `twoVTwo` section (tuning only, while the gate fails).
- Test: `shared/src/jvmTest/kotlin/com/ditto/runeraid/bot/ArenaSimTest.kt`.

**Interfaces:**
- Consumes: Task 1.
- Produces: `ArenaSim.playTeams(teamA: List<String>, teamB: List<String>, seed: Long): ArenaRoomResult`.

- [ ] **Step 1:** Write `twoVTwoKeepsEveryClassInRange` per Decision 6, and `noTeamCompositionDominates` (≤ 0.70).
- [ ] **Step 2:** Run `./gradlew :shared:jvmTest --tests '*ArenaSimTest*'`. Expected: FAIL (no `playTeams`), or the gate fails before tuning.
- [ ] **Step 3:** Implement. Tune only `twoVTwo` overrides (class HP, card numbers, `arenaReviveHpPct`) until both gates pass. Record each change and why in `docs/arena-sim.md`.
- [ ] **Step 4:** Run `./gradlew :shared:jvmTest` and `./gradlew :shared:simulateArena :shared:simulate`. Expected: every gate passes, and the 1v1 numbers are unchanged.
- [ ] **Step 5:** Record the tree id.

### Task 3: Messages and shared tournament rules for 2v2

**Files:**
- Modify:
  - `proto/runeraid/v1/messages.proto` (Decision 8) and `tools/fixturegen/.../Fixtures.swift`; regenerate `proto/fixtures/*`;
  - `StreamHub.swift` / `StreamHub.kt` (protocol 12 plus the history line);
  - `shared/.../tournament/Match.kt`, `Ladder.kt`, `Watch.kt` and `Registration.kt`: Decision 10, and remove `twoVTwoLocked` and `twoVTwoLater`;
  - the host and player app adapters, minimally, to keep builds compiling.
- Test: `MatchTest.kt`, `LadderTest.kt`, `WatchTest.kt`, `RegistrationTest.kt`; the proto tests.

**Interfaces:**
- Produces:
  - `MatchSeat.team: Int`.
  - `Match.seats` gives 4 seats for 2v2, in slot order teamA members then teamB members.
  - `Match.played(t, matchId, winnerTeam: Int)`.
  - `Match.forfeit(t, matchId, loserTeam: Int)`.
  - `Match.winnerTeam(t, matchId): Int?`, which replaces `winnerSlot`.
  - `ForfeitOffer.team` replaces `slot`.
  - `HostText.forfeitTeamButton = "FORFEIT {team}"`.
  - `PhoneText.teamWins = "{team} win"`.
  - `WatchText.teamWins = "{team} win"`.
  - `Watch.assistLine(...)` gives "Mara heals Vex", "Mara shields Vex", "Gorin guards Mara", "Vex gives Mara power" and "Mara revives Vex" (shared text, exact).
  - `TeamName.of(names) = "Vex & Mara"`, reusing the registration helper if one exists.

- [ ] **Step 1: Write the failing tests:**
  - in `Match`:
    - `seatsFor2v2AreFourInTeamOrder`
    - `roleFindsAFighterIn2v2`
    - `callAndGoLiveIn2v2`
    - `playedRecordsTheWinningTeam`
    - `forfeitIn2v2NamesTheTeam`
    - `correctIn2v2`
    - `canWatchIn2v2`
    - `hostPanelHasFourSeatLines`
    - `forfeitHighlightsWhenAnyMembersClockRunsOut`
  - lines and text:
    - `watchAssistLines`
    - `teamWinLines`
    - `the2v2LockIsGone` (the strings are removed)
  - fixtures:
    - `TourneySeat_Team`
    - `TourneyWelcome_Team`
    - `TourneyOutcome_WinnerTeam`
    - `TourneyHeroState_Guarded`
    - `TourneyAssist`
- [ ] **Step 2:** Run `./gradlew :shared:jvmTest :android:proto:test`. Expected: FAIL.
- [ ] **Step 3:** Implement. Regenerate the fixtures. Set protocol 12.
- [ ] **Step 4:** Run `./gradlew :shared:jvmTest :android:proto:test`, `swift test --package-path apple/Packages/RRProto` and `swift run --package-path tools/fixturegen fixturegen --check`. Then build the host and player for the iOS simulator. Expected: PASS and BUILD SUCCEEDED.
- [ ] **Step 5:** Record the tree id.

### Task 4: The host engine and booth in 2v2

**Files:**
- Modify:
  - `apple/Packages/RRNet/Sources/RRFormat/TourneyMatchCore.swift`:
    - 4 seats, with teams on the wire;
    - `target_slot` honoured;
    - `TourneyAssist` sent;
    - `winner_team`;
    - forfeit by team;
    - the team-vs-slot fixes at the places that read `winnerTeam` as a slot (the `seats.first { $0.slot == r.winnerTeam }` lookups and `outcome.winnerSlot`);
    - the spectator feed for 4 heroes.
  - `TourneyMatchModel.swift`, `TourneyWatch.swift`.
  - `TournamentHost.swift`: remove the `twoVTwoUnlocked` lock and the 2v2 guards on NEXT MATCH, `RR_TOURNEY_PLAY` and the staff switches.
  - `TournamentMatchHost.swift`.
  - `HostTournamentViews.swift`: the 2V2 picker enabled, and FORFEIT per team.
  - `HostDuelView.swift`: four heroes as two pairs, and assist lines.
  - `apple/RuneRaidHost/RuneRaidHostApp.swift`: the adapter.
- Test: `apple/Packages/RRNet/Tests/RRFormatTests/TourneyMatchCoreTests.swift` and the switch tests.

**Interfaces:**
- Consumes: Tasks 1 and 3.
- Produces: `TourneyMatchCore.forfeit(team: Int)`, which replaces `forfeit(slot:)`. The UI passes `ForfeitOffer.team`. `TourneyWatchFeed` gains 4 heroes and the assist lines.

- [ ] **Step 1: Write the failing tests:**
  - match flow:
    - `a2v2MatchSeatsFourAndSendsTeams`
    - `castHonoursTargetSlot`
    - `castAtTheWrongTeamGetsNoTarget`
    - `assistIsSentToFightersAndSpectators`
  - results and forfeit:
    - `outcomeCarriesTheWinningTeam`
    - `forfeitTeamIn2v2`
  - drops and staff actions:
    - `aDroppedFighterIn2v2KeepsItsPartnerPlaying`
    - `autoPlayPlaysA2v2TournamentToTheChampion`
    - `staffSwitchesWorkIn2v2`
  - 1v1 regression: `oneVOneOutcomeStillFillsWinnerSlot`
- [ ] **Step 2:** Run `swift test --package-path apple/Packages/RRNet --filter TourneyMatchCore`. Expected: FAIL.
- [ ] **Step 3:** Implement. 1v1 behaviour stays byte-identical except for the new default fields.
- [ ] **Step 4:** Run `swift test --package-path apple/Packages/RRNet`. Then build the host for the iOS simulator and macOS. Expected: PASS and BUILD SUCCEEDED. Capture on the iPad simulator:
  - a 2v2 registration (2V2 picker enabled);
  - a bot-only 2v2 tournament with `RR_TOURNEY=2v2 RR_TOURNEY_BOTS=4 RR_TOURNEY_START=1 RR_TOURNEY_PLAY=auto`: the booth's four-hero view, the panel's four seat lines and the team FORFEIT.
- [ ] **Step 5:** Record the tree id.

### Task 5: Phone match client cores (both twins)

**Files:**
- Modify: `apple/Packages/RRNet/Sources/RRFormat/TourneyMatchClientCore.swift`, `android/net/src/main/kotlin/com/ditto/runeraid/net/TourneyMatchClientCore.kt`, and the `TourneyMatchClient` shells. Changes:
  - My team and my partner come from the welcome and seats.
  - `cast(card, target)` replaces `cast(card)`. A tap's default target follows Decision 9.
  - `aim(card, target, progress)`.
  - A win is by team.
  - Every hero's aims are kept, not only the first.
  - `TourneyAssist` gives partner feedback lines.
  - `documentResult` uses `Match.winnerTeam`.
- Test: `TourneyMatchClientCoreTests.swift` and `TourneyMatchClientCoreTest.kt`.

**Interfaces:**
- Consumes: Tasks 3 and 4.
- Produces:
  - `TourneyMatchClientCore.myTeam: Int?`, `partnerSlot: Int?` and `opponents: [Int]`;
  - `defaultTarget(card) -> Int?`;
  - `cast(card:target:)` and `aim(card:target:progress:)`;
  - `assistLines`.

  Twin names are identical.
- [ ] **Step 1:** Write the shared vectors in both twins:
  - `aFighterIn2v2KnowsItsPartnerAndOpponents`
  - `tapAttackGoesToTheLastTargetedOpponent`
  - `tapAttackSkipsAKnockedOutOpponent`
  - `tapPartnerCardGoesToThePartner`
  - `reviveOnlyTargetsAKnockedOutPartner`
  - `myTeamWins`
  - `myTeamLoses`
  - `aSpectatorSeesFourHeroes`
  - `assistShowsALine`
  - `oneVOneStillCastsAtTheOpponent`
- [ ] **Step 2:** Run `swift test --package-path apple/Packages/RRNet --filter TourneyMatchClientCore` and `./gradlew :android:net:test`. Expected: FAIL.
- [ ] **Step 3:** Implement in both twins.
- [ ] **Step 4:** Run both suites. Expected: PASS.
- [ ] **Step 5:** Record the tree id.

### Task 6: Phone duel screens in 2v2 (iOS and Android)

**Files:**
- Modify:
  - iOS: `apple/Packages/RRNet/Sources/RRNet/ArenaView.swift`, `ArenaViews.swift` and `DuelModel.swift`.
  - Android: `android/app/src/main/kotlin/com/ditto/runeraid/android/MainActivity.kt`, `ArenaViews.kt`, and `android/net/.../DuelSource.kt`.
  - Changes:
    - The tournament duel uses the 2v2 layout: both opponents at the top, then the party column with my partner above me.
    - Cards drag onto any eligible hero (Decision 9), and a tap casts at `defaultTarget`.
    - The highlight shows a valid drop target, and an invalid one is refused with the existing "not now".
    - Aim lines show for all heroes.
    - Assist lines go in the Message card.
    - Spectators get the read-only 2v2 view.
    - VoiceOver and TalkBack: each hero's card has a "Cast {card} on {name}" custom action per playable card.

**Interfaces:**
- Consumes: Task 5's client core API.

- [ ] **Step 1:** Build and run a 2v2 tournament with the host on the iPad simulator (Task 4's switches) and one human phone per platform. Use the iPhone simulator, and the **physical Pixel 10a** for Android after asking the controller. Capture:
  - the countdown;
  - a drag onto each opponent and onto the partner;
  - a Revive on a knocked-out partner;
  - a refused drop;
  - the spectator view;
  - the team result.
  Check the screen-reader actions.
- [ ] **Step 2:** Build the player for the iOS simulator and run `./gradlew :android:app:assembleDebug`. Expected: BUILD SUCCEEDED. Run `swift test --package-path apple/Packages/RRNet` and `./gradlew :android:net:test`. Expected: PASS.
- [ ] **Step 3:** Record the tree id.

### Task 7: Docs, skills and the full check

**Files:**
- Modify:
  - AGENTS.md: the tournament paragraph gains phase 7; "Not yet" becomes records (8); protocol 12; the `RR_TOURNEY=2v2` row no longer says it unlocks the choice.
  - `docs/01-game-design.md`: the partner cards as built in 2v2, and the 2v2 decks.
  - `docs/guide/03`, `04`, `05`, `06`, `09`. Guide 09 gets a "PvP Tournament, phase 7" section.
  - `docs/arena-sim.md` (written by Task 2's run).
  - The four `rune-raid-*` skills.
  - `docs/skill-findings/FINDINGS.md`.
  - The spec: a phase-7 "as built" note with the owner decisions.
  - `docs/STATUS.md`.
- [ ] **Step 1:** Update the docs. Every number and line must match the code.
- [ ] **Step 2:** Run `tools/build-all.sh`. Expected: 12 × PASS. Then run `./gradlew :shared:simulate :shared:simulateArena`. Expected: gates pass. Revert `docs/balance-sim.md` if only its header changed.
- [ ] **Step 3:** Record the tree id.

### Task 8: Phase-6 leftovers

**Files:**
- Modify: `TourneyMatchCore.swift` (the `stop()` log during the confirm phase; the M5 re-welcome during a FORFEIT save) and `TournamentLadderView.swift` (M8: announce once per correction).
- Test: `TourneyMatchCoreTests` (`aReWelcomeDuringAForfeitSaveGetsTheForfeitOutcome`); M8 as a view check.

- [ ] **Step 1:** Write the failing test.
- [ ] **Step 2:** Run it. Expected: FAIL.
- [ ] **Step 3:** Fix the three items.
- [ ] **Step 4:** Run `swift test --package-path apple/Packages/RRNet`. Expected: PASS.
- [ ] **Step 5:** Record the tree id.

### Task 9: The physical lab

**Files:**
- Modify: `docs/STATUS.md`, guide 09's phase-7 hardware line, and the workspace's `task-9-report.md`.

- [ ] **Step 1:** Ask the controller which devices are free. Back up each, then install the final build on the iPad mini host and four lab phones (two per platform where possible).
- [ ] **Step 2:** Run a whole 2v2 tournament of 4 teams: 2 prebuilt human teams via `RR_TOURNEY=create` / `join:CODE`, plus bots via `RR_TOURNEY_BOTS`. Use `RR_TOURNEY=2v2 RR_TOURNEY_START=1 RR_TOURNEY_PLAY=auto`, with phones on auto-play. Expected:
  - every match plays to a result;
  - partner cards fire (assist lines in the logs);
  - the team result shows on all four phones;
  - spectators see four heroes;
  - the champion team is shown everywhere.
- [ ] **Step 3:** Drop one fighter's radios for 20 s mid-match. Expected: its partner keeps playing, and the seat comes back. Then run a team no-show with `RR_TOURNEY_NOSHOW=10 RR_TOURNEY_FORFEIT=auto`. Expected: the whole team is forfeited.
- [ ] **Step 4:** Run a 1v1 tournament of 4 as a regression check. Expected: it plays as in phase 6.
- [ ] **Step 5:** Update STATUS with what ran where, and list "not verified on hardware" for the rest (the drag gestures need a human). Restore every device. The iPad host ends launched with only `RR_HOST_CODE=LABX`, in RAID, nothing open.
