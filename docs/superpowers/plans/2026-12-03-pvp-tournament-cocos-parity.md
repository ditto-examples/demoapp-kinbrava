# PvP Tournament on the Cocos Android player (parity with Swift, phases 2–7 Tasks 1–6) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The Cocos2d-x Android player (`android-cocos`, flavor `kotlinDitto`) does everything the Swift player does in a PvP tournament, through phase 7 Tasks 1–6:
- registers in 1v1 and in 2v2 (teams, team codes, solo);
- follows the ladder;
- gets YOU'RE UP with the call alert;
- fights its 1v1 or 2v2 match through the host, dragging onto either opponent or the partner;
- watches matches;
- shows every result line (forfeit, booth-changed, team results).

When this plan is done, phase 7 resumes at Task 7 with Swift and Cocos only.

**Architecture:**
- **What already exists.** The tournament logic is already in Kotlin and tested:
  - pure rules and gates in `android/core`: `TourneyMatchClientCore`, `TourneyWatch`, `TourneyCall`, `TourneyPick`, `TournamentSwitch`, `TeamCodeKey`, `DuelSource`/`DuelUi`, `DuelPower`, `MainMenu`;
  - Ditto shells in `android/net`: `TournamentSync`, `TournamentClient`, `TourneyMatchClient`.
- **What is missing is the Cocos front end:**
  - wiring the clients into the `kotlinDitto` runtime;
  - a TOURNAMENT page (Kotlin JSON model in `PlayerNavigation` / a new `CocosTournamentScreen.kt`, drawn by a new C++ page in `PlayerPage.cpp`);
  - a duel adapter (`DuelUi` → `CocosReplayState`, and a `CocosArenaDriver` on `DuelSource`), drawn by the existing `ArenaShellScene` renderer, which learns spectating, a host clock, local power refill and per-slot 2v2 targets;
  - platform pieces: the call-alert sound, launch extras, and accessibility custom actions and live regions.
- **Boundaries.** No rule moves into C++. No rule is duplicated in the Cocos layer: words come from the shared `Registration` / `Ladder` / `Watch` text, and decisions come from the core.

**Tech Stack:** Cocos2d-x (C++, `android-cocos/app/src/main/cpp`), Kotlin (`android-cocos/app/src/main/kotlin` and the `kotlinDitto` flavor source set), `android/core` and `android/net`, shared Kotlin Multiplatform, Ditto 5.2.0 Kotlin SDK.

**Spec:** `docs/superpowers/specs/2026-11-25-pvp-tournament-design.md`. The tournament plans for phases 2–7 are in `docs/superpowers/plans/` (`…-phase-2.md` … `…-phase-7.md`). They are the behaviour to match.

**Reference implementations to match:**
- **Swift:** RRNet `TournamentLobbyView.swift`, `TournamentLadderView.swift`, `ArenaView.swift` / `ArenaViews.swift` (tournament and 2v2 paths), `DuelModel.swift`, `TourneyMatchClient.swift`, `TournamentClient.swift`, and the player app `RuneRaidPlayerApp.swift`.
- **The retired Compose player:** at commit `176dfc2` (`git show 176dfc2:android/app/src/main/kotlin/com/ditto/runeraid/android/TournamentScreens.kt`, `MainActivity.kt`, `ArenaViews.kt`, `RuneRaidApp.kt`, `ScreenClocks.kt`). It is the Android twin that is being ported.
- **Port list:** `.superpowers/sdd/2026-12-01-pvp-tournament-phase-7/merge-main-report.md` §3.
- **How the Cocos player works:** see the survey summary in "Cocos notes" below.

## Global Constraints

- **Ditto:** 5.2.0, Kotlin SDK, small-peers mode, offline license, Data Streams as in AGENTS.md. Load `kotlin-sdk` and `data-streams` before writing Ditto code. A skill gap becomes `docs/skill-findings/SF-###.md` plus a `// SKILL-FINDING SF-###:` marker.
- **Protocol and balance:** the protocol stays **12** and the balance version **8**. No proto, balance or shared-rule changes in this plan, except a missing word added to the shared text where Cocos needs one.
- **Flavor:** the tournament wiring lives in the **`kotlinDitto`** flavor source set, or behind interfaces in `main`. The `cppDitto` POC flavor must still compile when enabled (`-PincludeCppDitto=true`), but it gets no tournament features (out of scope, noted in docs).
- **Where things go:**
  - Rules and words come from shared Kotlin and `android/core`; C++ only draws and reports taps.
  - Pure Kotlin page and duel builders go in testable files under `android-cocos/app/src/main/kotlin/.../cocos/`, with JVM tests in `android-cocos/app/src/test`.
  - New C++ files are added to `RUNERAID_COCOS_SOURCES` in `app/src/main/cpp/CMakeLists.txt`.
- **Text and layout:**
  - Player-facing text uses hero names, never "P<n>". Team names are "Vex & Mara".
  - Phone screens are one stacked column.
  - Words appear exactly as on Swift; screens match the Swift layout in the Pixelify font and palette.
  - Every control is bound with `sceneaccess::control` and a stable action key (guide 06).
- **Effects:** respect the effects level (`isReducedEffects`) and the Game Mode, as the Arena duel does.
- **Perf:** the steady tournament duel is judged by FrameTimeline missed deadlines and update latency. G1 (≤ 5 % janky) applies to drags, the countdown and animations (guide 06, owner decision 2026-12-02). Measure on the Galaxy Z Fold5 inner screen in both Game Modes.
- **No commits during tasks:** each "record the tree id" step uses the workspace snapshot script. The user decides commits and pushes (PR #7). Never stage `ditto.properties`, `apple/Config/Secrets.xcconfig` or `local.properties`.
- **No PixelLab:** every icon already exists in `android/player-resources/assets/icons`.
- **Builds:**
  - Iterate with `./gradlew :android-cocos:app:assembleKotlinDittoDebug -PcocosPlayerAbi=arm64-v8a`.
  - Run JVM tests with `:android-cocos:app:testKotlinDittoDebugUnitTest :android:core:test`.
  - Every task ends green on `tools/build-all.sh` (12 × PASS).
- **Devices:**
  - Test Android on the **physical lab devices** (Fold5, Pixel 10a; others as needed), not the emulator.
  - Back up and restore each device byte-identical, dropping `claimCodeNext*`.
  - Install with `adb install -r` only; never uninstall.
  - Restore the Game Mode, fold state and settings, and press HOME after a force-stop.
  - Never use the personal iPhone "iPhone Duo".
  - The iPad host ends launched with only `RR_HOST_CODE=LABX`, in RAID, with nothing open.
  - Ask the controller which devices are free; the lab is shared.

## Cocos notes (from the architecture survey)

- **Pages:**
  - `PlayerNavigation.publish()` builds a JSON page and sends it through `CocosReplayBridge.publishPage` → JNI `nativeRenderReplay` → `ArenaShellScene` → `player::makePage` (`PlayerPage.cpp`). C++ owns the layout of menu and lobby pages.
  - Taps come back as action strings: `JniHelper … "pick"` → `PlayerNavigation.action(id)`.
  - Reusable helpers in `PlayerPage.cpp`: `button(…icon…)`, `scroll()` (keeps the offset), `label` / `leftText` / `fit`, `textHit` + `roundedPanel`, opacity 128 for "needs update", and `joinHeader`.
- **Duel:**
  - Kotlin owns the duel layout (`CocosArenaPresentation`, `CocosArenaDuelLayout`). `CocosReplayState` → `CocosReplaySnapshotFactory` → JSON → `ArenaShellScene`. Input goes back through `castReplay` / `aimReplay` / `endAimReplay` / `selectReplay` / `leaveReplay` → `CocosArenaDriver`.
  - The Cocos Arena reads `ArenaClient.UiState`, **not** `DuelSource`.
  - Only the primary opponent is a target (`opponentRect`), and the cast carries no slot.
  - The clock is a Kotlin string from `liveSinceMs`.
  - `renderBase` rebuilds the duel on every new revision.
- **Text input:** a modal `AlertDialog` with an `EditText` (`MainActivity.showTextInputDialog`, → `PlayerNavigation.input`). It supports `maxLength` and `allCaps`, and has no per-key filter and no Go action.
- **Accessibility:** `SceneAccessibility` (C++ items plus Java virtual views) supports click, hold and scroll. It has **no custom actions and no live regions**.
- **Haptics:** `CocosHaptics.buzz` and `buzzWarning`. There is **no sound API**.
- **Launch extras:** `LaunchExtras.fromIntent`. `PocNetworkingLauncher.onCreate` applies them, and `PlayerNavigation.open` picks the start page. It currently starts a Raid bot whenever `autoPlay` is set without `arena`.
- **Back:** `CocosReplayBridge.handleBackPressed` → `backHandler`. A live match is left on Back, and `leave()` returns to ARENA, hard-coded.
- **Perf tools:** `tools/perf` targets the Cocos package but is Raid-shaped, and its README still names the Compose build.

## Decisions (rulings made while planning)

1. **The team code field** uses the existing modal text dialog. It is extended with:
   - an optional per-key filter, so `TeamCodeKey` drops keys that aren't in the alphabet;
   - a submit action that presses JOIN A TEAM;
   - an uppercase visible-password keyboard (`TYPE_TEXT_VARIATION_VISIBLE_PASSWORD | TYPE_TEXT_FLAG_CAP_CHARACTERS`).

   The field shows on the page as a tappable underlined label, like the hero name.
2. **One duel renderer.** The tournament duel reuses `ArenaShellScene`, extended rather than forked. A new `CocosDuelAdapter` maps `DuelUi` → `CocosReplayState`, and a `CocosArenaDriver` built on `DuelSource` drives input. The phone-to-phone Arena keeps its current path, unchanged.
3. **New snapshot fields**, all defaulting to the Arena's current behaviour:
   - `spectating` (no hand, no drag);
   - `countdownLine` ("Starting in {n}");
   - `clockSeconds`, derived in Kotlin from `DuelUi.liveEndsAtMs` with core `wholeSecondsLeft`;
   - `powerMilli` from `DuelPower` while `refillsPowerLocally`;
   - per-slot `targets` (`slot`, rect from the Kotlin layout, `canTarget` per hand card);
   - `aimBadges`;
   - `teamCaptions`;
   - `watchLine`;
   - a message line for assists and guarded hits.

   A cast and an aim carry a target `slot` (`castReplay(id, slot)`), and the Arena path passes the opponent slot.
4. **No needless revisions.** The duel publishes a new revision only when something visible changed: the shown clock second, HP, statuses, hand, power step or lines. A host State that changes nothing visible must not rebuild the scene. This is the Compose clock lesson, and a test pins it.
5. **Back:**
   - While watching, Back and the header arrow call `stopWatching()` and are never blocked.
   - During my countdown or live duel, Back is blocked (`MainMenu.canGoBack(…, inTourneyDuel)`).
   - Leaving a tournament duel or result returns to the TOURNAMENT page, not ARENA.
6. **The call alert.** `CocosHaptics.callAlert(context)`: a 300 ms vibration plus `RingtoneManager.TYPE_NOTIFICATION`, once per match id, only while the tournament page shows. This is `TournamentClient.onCallAlert`, the same as the retired Compose `playCallAlert`.
7. **Accessibility:**
   - `SceneAccessibility` gains custom actions: Java `AccessibilityAction` from a new flag plus an action list per item. They are used for the 2v2 "Cast {card} on {name}" actions on each hero.
   - It also gains a polite live region (or `announceForAccessibility`) for the winner line and "The booth changed your last result". Both use shared words.
8. **Launch extras** (Android twins of the Swift switches):
   - `--es tourney register|create|solo|join:CODE` opens TOURNAMENT and calls `TournamentClient.applyLaunchSwitch`, after `--es hero`.
   - `--ez tourneyWatch true` sets `TournamentClient.autoWatch`.
   - `--ez autoPlay true` together with `--es tourney` sets `matchClient.autoPlay` and never starts Raid bot mode.

   The docs' "not yet in the Cocos player" marks come off.
9. **Out of scope:**
   - the `cppDitto` flavor's tournament support;
   - PvP hit effects such as damage pops (owner decision 2026-12-03: their own phase after phase 7);
   - the Arena's own 2v2 (phone-to-phone).

## Review Focus

1. **A host State that changes nothing visible arrives at 10 Hz during a duel** → the scene isn't rebuilt; the clock ticks once a second. Test: Task 5 `aStateWithNothingVisibleChangedKeepsTheRevision`.
2. **Back is pressed during my live duel, while watching, and on a result** → blocked; stops watching; returns to the ladder. Tests: Task 4 `backWhileWatchingStopsWatching`, `backDuringMyDuelIsBlocked`; Task 5 `leavingATournamentResultReturnsToTheTournament`.
3. **The TEAM CODE dialog gets "kh!a t" typed, then Enter** → the field holds "KHAT" and JOIN A TEAM is pressed once. Test: Task 3 `teamCodeFiltersKeysAndJoinsOnSubmit` (JVM, on the filter and submit logic), plus the device test.
4. **A 2v2 drop on a knocked-out opponent, or Revive on a standing partner** → no cast is sent and "not now" shows; a tap goes to `defaultTarget`. Test: Task 6 `dropOnAnUntargetableSlotSendsNothing`.
5. **The phone is called while on another page or in the Raid** → no alert and no takeover until the TOURNAMENT page is open (the phase-4 rule); the alert fires once on opening. Test: Task 2 `callAlertOnlyWhileTheTournamentPageShows`.

---

### Task 1: Close out phase-7 Task 6b on Swift

**Files:** none changed unless the review finds something. Read `.superpowers/sdd/2026-12-01-pvp-tournament-phase-7/task-6b-report.md` (Round 2) and the Swift parts of `task-6b-r2-diff.md`:
- `DuelPower.swift`;
- the RRFormat client core;
- `ArenaView.swift` / `ArenaViews.swift`;
- `DuelModel.swift`;
- `TourneyMatchClient.swift`.

The Compose half was retired in the merge.

- [ ] **Step 1:** A scoped review of the Swift and shared parts of Task 6b round 2:
  - the gauge refills locally with the room's numbers;
  - affordability still comes from the State;
  - the twin vectors are identical;
  - the Arena and spectators are untouched.
- [ ] **Step 2:** Fix any Important finding (TDD). Run `swift test --package-path apple/Packages/RRNet` and the iOS player simulator build. Expected: PASS and BUILD SUCCEEDED.
- [ ] **Step 3:** Record the tree id.

### Task 2: Wire the tournament clients into the Cocos player

**Files:**
- Modify:
  - `android-cocos/app/src/kotlinDitto/kotlin/com/ditto/runeraid/cocos/PocNetworkingLauncher.kt`: build `TourneyMatchClient` and `TournamentClient` in `KotlinDittoRuntime`; `attach` after start and `attach(null,null)` on failure; hero follow (`heroChanged`); CLEAR PLAYERS (`clearPlayer` before the new id); `onCallAlert`; launch extras per Decision 8; `autoPlay` routed to the match client when `--es tourney` is set.
  - `LaunchExtras.kt`: `tourney`, `tourneyWatch`.
  - `PlayerNavigation.kt`:
    - the TOURNAMENT page route (unfilter `cocosMenuItems`);
    - `setScreenActive` on enter and leave;
    - presence place LOBBY;
    - `open()` no longer starts Raid bot mode when `tourney` is set.
  - `CocosReplayBridge.kt`: pass the clients through, behind interfaces so `main` doesn't import `android/net` classes that the `cppDitto` flavor lacks.
  - `CocosHaptics.kt`: `callAlert` per Decision 6.
- Test: `android-cocos/app/src/test/.../TournamentWiringTest.kt` (JVM, with fakes).

**Interfaces:**
- Produces:
  - `interface CocosTournament { val state: StateFlow<TournamentClient.State>; val match: StateFlow<…>; fun action(id: String); fun setScreenActive(on: Boolean) … }`, the seam `PlayerNavigation` uses. Name it as fits.
  - `CocosHaptics.callAlert(context)`.

- [ ] **Step 1:** Write the failing tests:
  - `tourneyExtraOpensTheTournamentPage`
  - `autoPlayWithTourneyNeverStartsRaidBots`
  - `callAlertOnlyWhileTheTournamentPageShows`
  - `clearPlayersClearsTheTournamentPlayerFirst`
  - `menuShowsTournament`
- [ ] **Step 2:** Run `./gradlew :android-cocos:app:testKotlinDittoDebugUnitTest`. Expected: FAIL.
- [ ] **Step 3:** Implement. Until Task 3, the TOURNAMENT page may be a placeholder page with the heading only.
- [ ] **Step 4:** Run the tests, `assembleKotlinDittoDebug` (also with `-PincludeCppDitto=true` if the AAR is present), and `tools/build-all.sh`. Expected: PASS.
- [ ] **Step 5:** Record the tree id.

### Task 3: Tournament lobby page (1v1 and 2v2 registration)

**Files:**
- Create:
  - `android-cocos/app/src/main/kotlin/.../cocos/CocosTournamentScreen.kt`: pure JSON builders for the lobby; every word from `Registration.phoneText`.
  - The C++ page `tournamentPage` in `PlayerPage.cpp`, or a new `TournamentPage.cpp` added to CMake.
- Modify:
  - `PlayerNavigation.kt`: actions `tourney/select/<id>`, `tourney/register`, `withdraw`, `create`, `join`, `solo`, `leave`, the team code field.
  - `MainActivity.java` (`showTextInputDialog`: key filter, submit action, keyboard type; Decision 1) and `CocosReplayBridge.kt`.
- Test:
  - `CocosTournamentScreenTest.kt` (JVM);
  - `teamCodeFiltersKeysAndJoinsOnSubmit`;
  - a device test in the style of `SceneAccessibilityTest`: menu → TOURNAMENT → REGISTER; the TEAM CODE dialog; Back.

**Content** (match `TournamentLobbyView.swift` and the retired `TournamentScreens.kt` `TournamentLobby` / `TeamButtons`):
- the hero shelf (hidden once a ladder exists);
- heading TOURNAMENTS;
- tournament cards (tap to select; "needs update" greyed at opacity 128 and disabled; the fill line on the card);
- the status line and notice;
- 1v1: REGISTER / WITHDRAW;
- 2v2:
  - the team line;
  - a waiting team's code in monospace with "Give this code to your partner";
  - CREATE A TEAM;
  - the TEAM CODE field;
  - JOIN A TEAM, PLAY SOLO, LEAVE TEAM, WITHDRAW, gated by `PhoneStatus` and `writing`;
- icon buttons (`tourney_*`);
- the permissions line.

- [ ] **Step 1:** Write the failing JVM tests:
  - `lobbyJsonFor1v1RegisterAndWithdraw`
  - `lobbyJsonFor2v2TeamStates`, covering solo, waiting with code, team, full and needs update
  - `needsUpdateCardIsDisabled`
  - `teamCodeFiltersKeysAndJoinsOnSubmit`
- [ ] **Step 2:** Run them. Expected: FAIL.
- [ ] **Step 3:** Implement the Kotlin builders, the actions and the C++ page.
- [ ] **Step 4:** Run the JVM tests and the build. Then run on the **physical Pixel 10a** (backed up and restored) against an iPad simulator host with `RR_TOURNEY=1v1` and then `2v2`, and `RR_TOURNEY_BOTS`. Register 1v1; create a team on one Android phone and join it from the iPhone simulator; play solo. Screenshot each state next to the Swift player. Run the device accessibility test.
- [ ] **Step 5:** Record the tree id.

### Task 4: Ladder, YOU'RE UP card, watching page, Back rules

**Files:**
- Modify: `CocosTournamentScreen.kt`, the C++ tournament page, and `PlayerNavigation.kt`, covering:
  - the ladder: headline, partner, Next, YOUR PATH, ALL MATCHES with icons, the framed current match, WATCH;
  - the match card: YOU'RE UP plus the up line, connecting and ready, the result lines for about 4 s including forfeit, the team result, "The booth changed your last result" and the correction line;
  - the watch card: connecting, the full line with its 15 s retry, "Watching: {a} against {b}", the waiting line, Now playing, STOP WATCHING;
  - the Back rules (Decision 5).
- Test:
  - `ladderJsonMatchesSwift`
  - `matchCardLines`
  - `watchCardStates`
  - `backWhileWatchingStopsWatching`
  - `backDuringMyDuelIsBlocked`

- [ ] **Step 1:** Write the failing tests.
- [ ] **Step 2:** Run them. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run the tests and the build. On the Pixel 10a with the iPad simulator host, run a 1v1 of 4 with bots (`RR_TOURNEY_PLAY=auto`, phone `--es tourney register --ez autoPlay true`). Capture the ladder, YOU'RE UP, the call alert (vibration and sound, logged), a result, and watching with `--ez tourneyWatch true` together with the full line at `RR_TOURNEY_WATCH_CAP=0`.
- [ ] **Step 5:** Record the tree id.

### Task 5: The tournament duel in 1v1 (and watching it)

**Files:**
- Create: `android-cocos/app/src/main/kotlin/.../cocos/CocosDuelAdapter.kt` (`DuelUi` → `CocosReplayState` per Decision 3; the `CocosArenaDriver` on `DuelSource`).
- Modify:
  - `CocosReplaySnapshot.kt` and `CocosArenaPresentation.kt`: the new fields with Arena defaults.
  - `ArenaShellScene.cpp`:
    - spectating: no hand, no drag;
    - `countdownLine`;
    - `clockSeconds`;
    - the local power refill drawn from `powerMilli`;
    - the watch line;
    - Arena-unchanged defaults.
  - `CocosReplayBridge.kt`: `startLive` / `stopLive` for the tournament; leave and back go to TOURNAMENT.
- Test:
  - `CocosDuelAdapterTest.kt`:
    - `aStateWithNothingVisibleChangedKeepsTheRevision`
    - `clockFromLiveEndsAtChangesOncePerSecond`
    - `spectatingHasNoHand`
    - `powerRefillsLocallyBetweenStates`
    - `countdownLineFromDuelUi`
    - `leavingATournamentResultReturnsToTheTournament`
  - An Arena regression check: the deterministic replay `--es arenaReplay rogue_mage_v1` still matches `REPLAY.md`.

- [ ] **Step 1:** Write the failing tests.
- [ ] **Step 2:** Run them. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run the tests, the build and the Arena replay. Play a 1v1 tournament duel on the Fold5 (phone against a bot, then phone against phone with the Pixel 10a), and watch one. Capture the countdown, the live duel, the clock, the gauge filling, a cast, the result and the spectator view.
- [ ] **Step 5:** Record the tree id.

### Task 6: The tournament duel in 2v2

**Files:**
- Modify:
  - `CocosDuelAdapter.kt`: per-slot `targets` from `DuelSource.canTarget` and the layout rects, `aimBadges`, team captions, and assist and guarded-hit lines.
  - `CocosArenaPresentation.kt`: the 2v2 layout, with both opponents at the top and the party column (partner, me) as in the Swift 2v2 duel.
  - `ArenaShellScene.cpp`:
    - each target is a drop target;
    - a valid target shows a ring while dragging; an invalid drop shows "not now";
    - aim badges;
    - team captions;
    - `castReplay` / `aimReplay` carry the slot;
    - a tap casts at `defaultTarget`;
    - the read-only 2v2 watch view with team names.
- Test: `CocosDuelAdapterTest`:
  - `twoVTwoTargetsFollowCanTarget`
  - `dropOnAnUntargetableSlotSendsNothing`
  - `tapUsesDefaultTarget`
  - `aimBadgesForEveryHero`
  - `teamCaptions`
  - `assistAndGuardedLines`
- [ ] **Step 1:** Write the failing tests.
- [ ] **Step 2:** Run them. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run the tests and the build. On the Fold5 and Pixel 10a with the iPad simulator host (`RR_TOURNEY=2v2`, bots), play a 2v2 match. Capture:
  - drags onto each opponent and onto the partner;
  - a refused drop;
  - Revive on a knocked-out partner, if reachable;
  - the 2v2 spectator view;
  - the team result.
- [ ] **Step 5:** Record the tree id.

### Task 7: Accessibility and performance

**Files:**
- Modify: `SceneAccessibility.java`, `SceneAccessibility.cpp/.h` and `ArenaShellScene.cpp` for custom actions and a live region (Decision 7); the "Cast {card} on {name}" actions on each hero card in 2v2; the polite winner and correction announcements.
- Modify: `tools/perf` (README build line → Cocos; a tournament-duel window script), and guide 06's perf note.
- Test: a device test (`SceneAccessibilityTest` style), covering the custom actions on a 2v2 hero and the announcement events.

- [ ] **Step 1:** Write the failing device test.
- [ ] **Step 2:** Run it on the Pixel 10a with `connectedKotlinDittoDebugAndroidTest`. Expected: FAIL.
- [ ] **Step 3:** Implement. Check with TalkBack on, then off, leaving the setting as found.
- [ ] **Step 4:** Perf on the Fold5 inner screen, both Game Modes: the 1v1 and 2v2 tournament duel, plus the phone-to-phone Arena as the baseline. Report the missed deadlines, janky % during drags and the countdown, and the update latency.
- [ ] **Step 5:** Record the tree id.

### Task 8: Docs, skills and the full check

**Files:**
- Modify:
  - `AGENTS.md`: take off the "Android: not yet in the Cocos player" marks; the tournament paragraph names the Cocos files.
  - `docs/guide/02`, `03`, `06`, `07`, `09`; `android-cocos/README.md`; the four `rune-raid-*` skills.
  - `docs/STATUS.md`.
  - The phase-7 plan's note, saying parity is done and phase 7 resumes at Task 7.
- [ ] **Step 1:** Update the docs. Every word must match the code.
- [ ] **Step 2:** Run `tools/build-all.sh` (expected 12 × PASS), `./gradlew :shared:simulate :shared:simulateArena` (gates pass; revert header-only doc changes), and `:android-cocos:app:testKotlinDittoDebugUnitTest :android:core:test`.
- [ ] **Step 3:** Record the tree id.

### Task 9: The physical lab

- [ ] **Step 1:** Ask the controller which devices are free. Back them up. Install the build on the iPad mini host, the iPhone 14, the Fold5, the Pixel 10a, and one more Android phone.
- [ ] **Step 2:** Run a whole **1v1** tournament with Cocos and iPhone phones and bots. Check:
  - registering, the ladder, YOU'RE UP and the call alert;
  - matches between phones;
  - watching;
  - a no-show FORFEIT (`RR_TOURNEY_NOSHOW=10 RR_TOURNEY_FORFEIT=auto`);
  - CHANGE RESULT (`RR_TOURNEY_CORRECT`), which shows the booth-changed line on a Cocos phone;
  - RESUME after a host relaunch.
- [ ] **Step 3:** Run a whole **2v2** tournament with a prebuilt Android + iPhone team, a solo pairing and bots. Check partner cards, drag targets, the team results and 2v2 watching.
- [ ] **Step 4:** Run a phone-to-phone Arena match between Cocos and iPhone as a regression check.
- [ ] **Step 5:** Update STATUS with what ran where and what was not verified on hardware. Restore every device. The iPad host ends launched with only `RR_HOST_CODE=LABX`, in RAID, with nothing open.
