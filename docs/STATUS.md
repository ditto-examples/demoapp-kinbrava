# Status — handoff (2026-11-27)

Where the Rune Raid prototype stands, for the next agent session (Claude Code on the Mac).
Read `AGENTS.md` first, then this file, then `docs/07-prototype-plan.md` (Phase 0 checklist).

## Merge of `main` (Cocos player) into `pvp-tournament-rules` (2026-12-03)

- **`main` retired the Compose player** (`android/app`) for the Cocos2d-x player (`android-cocos/`, flavor `kotlinDitto`) and split the Android Kotlin into `android/core` (pure, package still `com.ditto.runeraid.net`) and `android/net` (Ditto-bound). The merge keeps main's structure.
- **Tournament Kotlin now lives:** pure rules, gates and models in `android/core` (`TourneyMatchClientCore`, `TourneyMatchModels` (`TourneyPhoneMatch`, `TourneyMatchStep`, `TourneyMatchView`), `TourneyWatch`, `TourneyCall`, `TourneyPick`, `TourneyQueries`, `TournamentSwitch`, `TeamCodeKey`, `DuelSource`, `DuelPower`, the `MainMenu` / `TableChoice` additions) with their tests in `android/core/src/test`; the Ditto shells in `android/net` (`TournamentSync`, `TournamentClient`, `TourneyMatchClient`, and the `StreamHub` (protocol 12), `TableClient`, `ArenaClient` (ArenaStart, `DuelSource`) and `DittoService` (`setLaunchNetwork`, `TournamentSync`) changes).
- **Dropped:** the branch's Compose tournament UI (`TournamentScreens.kt`, the tournament parts of `MainActivity.kt`, `RuneRaidApp.kt`, `ArenaViews.kt` (2v2 duel, aim badges, watched party card), `ScreenClocks.kt` (`rememberMatchClockSeconds`) and `MatchClockRecompositionTest`). **The Cocos player has no tournament screens yet** and hides the Main screen's TOURNAMENT button; `--es tourney` / `--ez tourneyWatch` are marked "Android: not yet in the Cocos player". Porting list: `.superpowers/sdd/2026-12-01-pvp-tournament-phase-7/merge-main-report.md`.
- **Merge fixes:** `ArenaReplay.BALANCE_VERSION` 6 → 8 (the golden replay still matches); `RecordDocsTest` write vector carries `selfBot: null`; the Cocos `PocNetworkingLauncher.onCreate` hands `--es transports` / `--es tcpConnect` to `DittoService.setLaunchNetwork` (else every cold start waited 2 s); tournament icons moved to `android/player-resources/assets/icons`.

## PvP Tournament phase 6, when things go wrong (built 2026-12-01; branch `pvp-tournament-rules`, uncommitted; `docs/superpowers/plans/2026-12-01-pvp-tournament-phase-6.md`, reports `.superpowers/sdd/2026-12-01-pvp-tournament-phase-6/`)

- **What was built (Tasks 1-7; Task 8 is the hardware run):** booth staff always win. **FORFEIT** for either fighter from the moment a match is called (the 60 s no-show clock is only a hint; FORFEIT is highlighted when it runs out; a dropped phone reads "connection lost"), **RESTART MATCH**, **CHANGE RESULT** (until the match it feeds has started; PLAY AGAIN; the final can be changed or reopened) and a **RESUME card** after a host relaunch (nothing is written, and the engine stays parked, until RESUME). Staff actions run one at a time and are saved until they land (retries 1 s, 2 s, 4 s, then every 5 s; "Still saving" after 15 s); FINISHED goes to the phones only after the write. Phones show the forfeit lines and "The booth changed your last result", and a late or second FINISHED ends on the true result. The phase-5 leftovers are fixed too (stale held CALLED, unique test-bot names, one iOS winner announcement per result, auto-play waits 4 s before START MATCH).
- **No proto change: protocol stays 11**, balance version 7, `fixturegen --check` passes.
- **New host switches:** `RR_TOURNEY=resume` (implied by the switches that press a staff action or play; `RR_TOURNEY=cancel` wins), `RR_TOURNEY_NOSHOW=<5-600 s>`, `RR_TOURNEY_FORFEIT=auto`, `RR_TOURNEY_RESTART=<1-600 s>`, `RR_TOURNEY_CORRECT=<matchId>:a|b|again`, `RR_TOURNEY_SLOW_WRITES=<0-30000 ms>`. Guide 02.
- **Where:** rules `Match.kt` (`forfeit`, `restart`, `correct`, `correctionSheet`, `host`), `Ladder.kt` (`resumeCard`, `correctionLine`), `Watch.kt` (`resultLine`); host `TourneyMatchCore` (the staff queue), `TournamentHost` (RESUME, the final's change), `HostTournamentViews`; phones `TourneyMatchClientCore` (Swift and Kotlin twins). Guides 03 ("Staff actions and RESUME"), 05, 06, 09 ("PvP Tournament, phase 6", with the known limits).
- **Skill findings:** none found (FINDINGS.md).
- **Checks run (2026-12-01, Task 7):** `tools/build-all.sh` 12 × PASS; `./gradlew :shared:simulate` gates pass. Tests at the end of Task 6: shared 787, Swift RRNet 569, android/net 311.
- **Seen where:** iPad and iPhone simulators (screenshots in `.superpowers/sdd/2026-12-01-pvp-tournament-phase-6/shots/`) and the Pixel 10a for the phone screens during Tasks 1-7.
- **Task 8 on hardware (2026-12-01):** `tools/build-all.sh` 12 × PASS on the tested tree, installed in place (data kept). Devices: the iPad mini host, driven by launch switches; players iPhone 14, iPhone 11, Pixel 10a and Galaxy Z Fold5 (folded), driven by launch switches and intent extras. For the radio drops, the Pixel 10a or Fold5 ran with `--es transports ble` and had its Bluetooth switched off; Wi-Fi stayed on, because the Android lab is driven over wireless adb. Four tournaments ran.
  - **No-show (PASS):** a 1v1 of 4 (2 phones, 2 bots), `RR_TOURNEY_NOSHOW=10 RR_TOURNEY_FORFEIT=auto RR_TOURNEY_PLAY=auto`, with the Pixel 10a force-stopped before START. FORFEIT was pressed 10.05 s after the call, the write landed 29 ms later, and the iPhone 14 showed "You win: P10Bot forfeited.". The relaunched Pixel 10a showed the ladder line "Bot Cleric beat P10Bot by forfeit". A cold-relaunched phone shows no result card, by design: the card is for a phone still running its match. When the forfeited phone was alive but off the air, it logged `finished … from the document: lost (forfeit)` on its return. Spectators on the iPhone 11 and Fold5 showed "Bot Cleric wins by forfeit".
  - **Drop and reconnect (PASS):** the host logged `silent for 3 s, closing its streams` 4 s after Bluetooth went off. In 2 of 3 drops the opponent knocked the dropped phone out before it got back, because Bluetooth reconnects took 38-90 s. In the third, the phone came back as `welcome: fighter in slot 0` / `the host is back … live`, and its casts took the other side from 280 HP to a knockout.
  - **RESTART (PASS):** pressed 20.0 s into play; both phones logged `called again during the duel … ready`, and the match went live again.
  - **CHANGE RESULT (PASS):** r1m0 was changed to its loser. The booth's final then read P10Bot / Bot Cleric, and both phones of r1m0 showed "The booth changed your last result: P10Bot beat Skyler.".
  - **RESUME (PASS):** a relaunch with no switches wrote nothing, and both fighters got `welcome: no seat yet` (NONE) while keeping their ladder. With `RR_TOURNEY=resume` the phones reconnected with no tap and the live match was called again. After a resume, the 20 s no-show clock ran its full 20.07 s, counted from the re-call.
  - **Slow saving (PASS on the log, not on screen):** with `RR_TOURNEY_SLOW_WRITES=16000`, CHANGE RESULT and FORFEIT were each held 16.0 s, and the winner's FINISHED arrived 9 ms after the FORFEIT landed.
- **Not verified on hardware:**
  - Everything in the iPad's sidebar. It needs a tap: the iPad opens detail-only and no switch opens the sidebar. That covers the RESUME card itself (the board showed the bracket and the log showed it parked), the "connection lost" seat line, "Saving the result…" / "Still saving…", and the no-show countdown.
  - The confirmation dialogs (FORFEIT / RESTART / CHANGE / RESUME taps).
  - The START TOURNAMENT popover tap.
  - The forfeiter's "This match went to {name} by forfeit." on screen. It was logged; it shows for 4 s and the screenshot came later.
  - Wi-Fi off on a phone.
  - Also still not seen: the macOS host at runtime, the RESUME card with an unreadable bracket, a question closing itself, the iOS winner announcement.
- **Found on hardware, fixed in the final fix wave, re-checked on hardware:** `RR_TOURNEY_SLOW_WRITES` ≥ ~10 s together with `RR_TOURNEY_CORRECT` on a relaunch over a *live* match: RESUME needs two held writes (32 s) and the switches waited 20 s, so CORRECT ran against the still-live fed match and was refused. The wait now adds both holds (`TourneySwitch.resumeWaitMs`). Details: Task 8 report and the final fix report.
- **Final fix wave re-checked on hardware (2026-12-01, `final-hw-report.md`, evidence in `hw2/`):** the 12 × PASS products of the final tree, installed in place on the iPad mini host, iPhone 14, iPhone 11, Pixel 10a and Fold5. Three tournaments ran, all ended done.
  - **No-show (PASS):** two 1v1s of 4 (2 phones, 2 bots), `RR_TOURNEY_NOSHOW=10 RR_TOURNEY_FORFEIT=auto RR_TOURNEY_PLAY=auto`, with the Pixel 10a force-stopped. FORFEIT was confirmed (the document showed it) 44-45 ms after its write landed, and auto-play went on to the next match and the champion. A phone winner, in a 4-phone final with `NOSHOW=20`: `finished r2m0: won (forfeit)` 8 ms after the confirm.
  - **CHANGE over a live fed match with 16 s slow writes (PASS):** the order was RESUME (two 16 s holds), the reset, then the CHANGE, which was applied, not refused. The final was reset with the new finalist, and the r1m0 phones logged "The booth changed your last result: …" (the Fold5 showed it on screen; on the iPhone 14 the watch screen covered it).
  - **RESUME (PASS):** the reset is written through the engine (`wrote tournaments match RESUME reset of …`); both fighters were welcomed again with no tap, and the match went live again.
  - **RESTART (PASS):** confirmed 47 ms after the write. Both phones logged `called again during the duel … ready`, and START followed 54 ms after the confirm.
  - **No stuck saving:** the longest gap from a landed write to its confirm was 47 ms (RESTART; the slow CHANGE: 37 ms after its 16 s hold). No "is saving" or "ignored" lines.
  - **Observation:** a 10 s no-show clock started right after a host relaunch can run out before the waiting fighter's streams are up (two `HandshakeTimedOut`). That phone was never welcomed, so it shows only the ladder line "{a} beat {b} by forfeit", not "You win". This is only a risk with short lab clocks; the default is 60 s.
- **Open:** 2v2 matches (phase 7); records and claim codes (phase 8). Known limits of phase 6 are in guide 09.

## PvP Tournament phase 5, watching (built 2026-11-30; branch `pvp-tournament-rules`, uncommitted; `docs/superpowers/plans/2026-11-30-pvp-tournament-phase-5.md`, reports `.superpowers/sdd/2026-11-30-pvp-tournament-phase-5/`)

- **What was built (Tasks 1-7; Task 8 is the hardware run):** phones that are entrants but not in the called or live match can press **WATCH** on the ladder and follow the match read-only (the duel screen without a hand, a neutral hit line, STOP WATCHING; Back stops watching). The host's detail view shows the match big (**booth view**, `HostDuelView`): countdown, live, result; the bracket while a match is only called and between matches. A phone whose match is called vibrates and plays the system sound once per match id (only while the Tournament screen is open).
- **Protocol 11** (no new message): `TourneyHello.watch = 7`, `TourneyRole.SPECTATOR = 2`, `TourneyWelcome.full = 4`. Spectators get State at 5 Hz with no hand or power. Every device must be on the same protocol.
- **The cap:** 4 spectators by default (`TourneyMatchCore.defaultWatchCap`). In the iPad-host measurement on LAN 4 held the safe rule (the most the lab allowed), on Bluetooth only none did (`docs/tournament-fanout.md`, "iPad host, spectators"). The ruling after Task 8 kept 4: while the host is on Bluetooth only (the table switched with `TableHost.tableTransports`, or the host's own radios: System Configuration's NETWORK, `RR_TRANSPORTS=ble`) the cap in force is 0 by itself unless `RR_TOURNEY_WATCH_CAP` was given at launch (`TourneyMatchCore.effectiveWatchCap`, logged), because on Bluetooth alone even the fighters failed once the other entrants' phones were on the mesh; staff set nothing, the switch stays as an override. Host switch `RR_TOURNEY_WATCH_CAP=<n>` (0-40). **0 does not turn watching off**: the host answers "full", so phones show the full line and retry every 15 s.
- **New switches:** host `RR_TOURNEY_WATCH_CAP=<n>`; player `RR_TOURNEY_WATCH=1` / `--ez tourneyWatch true`. Guide 02 has a run recipe with spectators.
- **Where:** rules `Watch.kt`, `Match.canWatch`, `PhoneLadder.canWatch`; host `TourneyMatchCore` (spectators, `feed`); phones `TourneyMatchClientCore` watch mode (Swift and Kotlin twins); guides 03 ("Watching the tournament match"), 04, 05, 06, 09.
- **Skill findings:** none found (FINDINGS.md).
- **Task 8 on hardware (2026-11-30, `.superpowers/sdd/2026-11-30-pvp-tournament-phase-5/task-8-report.md`, screenshots and logs in `hw/`):** the final build on the iPad mini host (launch switches only), iPhone 14, iPhone 11, iPad Pro 11-inch (as a player), Pixel 10, Pixel 10a, Pixel 6a and the Galaxy Z Fold5 (folded, cover screen). The Pixel 6 and the Pixel Tablet are locked (not used); the Pixel 10 dropped off adb half-way (used for the whole-tournament run only).
  - **A whole 1v1 of 8 with spectators** (7 phones + 1 bot, all transports, every phone `RR_TOURNEY_WATCH=1` + auto-play, cap 40): all 7 matches played (time/HP), champion on the booth and every phone. Non-fighters watched read-only in one column with hero names on iPhone, iPad Pro and Android (up to 5 at once in the final); each fighter phone left the spectators when its match was called (`… stops watching: rXmY is theirs`, Review Focus 1), logged `call alert … (was watching)` and fought; spectators followed match to match without reconnecting (Review Focus 5). The booth view showed each match big (stage, both heroes with HP, clock, "Starting in n", hit line) and the final's "Vex wins!".
  - **Call alert:** Android vibration (one ~300-390 ms buzz in `dumpsys vibrator_manager` at each call) and the notification sound (an audio player with `USAGE_NOTIFICATION_RINGTONE`) seen on the Pixel 10, 10a, 6a and Fold5. iPhone: the `call alert` log line only (vibration and sound can't be sensed from the Mac).
  - **The iPhone watch screen during a countdown** shows "Starting in 3 … 1" with no "(you)" on the spectator's cards. **Android watch screen on a narrow phone** (Fold5 cover, Pixel 6a): the watch row fits; on the Fold5 cover the title loses its second line ("WITH A HOST").
  - **Cap 1 (Review Focus 2) and host relaunch while watching (Review Focus 4), on LAN:** relaunching the host with `RR_TOURNEY_WATCH_CAP=1` while the iPhone 14 and the Pixel 6a watched: both reconnected with no tap; the iPhone got the place, the Pixel 6a showed "Watching is full. We'll keep trying." and said hello every 15 s; stopping the iPhone let the Pixel 6a in 4 s later. **Back while watching** on the Pixel 6a (Android): the ladder with WATCH again, the host logged the spectator gone. With the cap at 0 the reinstalled host answered "watching is full (0 of 0)" (Task 8's build; the default is 4 again, so a Bluetooth-only booth sets `RR_TOURNEY_WATCH_CAP=0` to get this).
  - **The cap measurement** (`docs/tournament-fanout.md`, "iPad host, spectators"): LAN safe up to 4 spectators (the most tested) with two phones fighting; Bluetooth only safe for no spectator (even the two fighters failed while the other entrants' phones were on the Bluetooth mesh; one spectator failed twice with only the match's phones running). Task 8 set `TourneyMatchCore.defaultWatchCap` to 0; the ruling after it put it back to **4**: while the host is on Bluetooth only (the table switched with `TableHost.tableTransports`, or the host's own radios: System Configuration's NETWORK, `RR_TRANSPORTS=ble`) the cap in force is 0 by itself unless `RR_TOURNEY_WATCH_CAP` was given at launch (`TourneyMatchCore.effectiveWatchCap`, logged), because on Bluetooth alone even the fighters failed once the other entrants' phones were on the mesh; staff set nothing, the switch stays as an override.
  - **Booth view cost on the iPad mini:** the host app averaged 50 % of one core with a live match on the booth, 30 % with the result and bracket; the fighters' State rate stayed at 10 Hz.
  - **Bugs found** (1 and 3 fixed in fix round 1, `task-8-fix1-report.md`, re-checked on hardware in the final pass below: the host counts a peer as open for `TourneyMatchCore.snapshotGraceMs` = 3 s after its welcome, a watching phone with no duel on says hello again after 15 s of host silence, and a fighter shows its result from the `played` document when FINISHED hasn't come): (1) the host drops a new spectator right after welcoming it when its hello beats the hub's 250 ms peer snapshot (`pruneSpectators` uses `hub.state.peers`): seen on nearly every first join; the phone recovers after its 10 s silence rule when the match is live, but two iPhones that joined while the match was only called stayed on an empty watch screen for over 2 minutes; (2) `RR_TOURNEY_REMOVE` with `RR_TOURNEY_START` in one launch froze the removed entrant into the bracket (fixed in the final fix wave: START waits for the removals to land); (3) two winners (iPhone 14, Pixel 6a) never got FINISHED (`stopped`, no `finished`), so "You won!" wasn't shown.
  - **Not verified on hardware:** the booth's non-final result banner (auto-play presses NEXT MATCH within a second, so it was never on screen long enough to capture; the final's was), the iPhone's Back while watching (iPhones can't be touched from the Mac), a cast from a spectator (Review Focus 3, needs a changed app), the booth's stacked layout (Mac only), the Pixel 6, the Pixel Tablet, the S20+, P2P Wi-Fi as a measured hold.
- **Final fix wave (2026-11-30, `final-fix-report.md`; unit tests and builds only, owed to the hardware pass):** a spectator keeps the winner line for the full 4 s when NEXT MATCH's CALLED comes sooner (held, applied after; COUNTDOWN / LIVE still preempt); CANCEL ends watching at once (only `done` keeps it); a host on Bluetooth only (table switch or its own radios) has a cap in force of 0 unless `RR_TOURNEY_WATCH_CAP` was given (logged); VoiceOver / TalkBack announce only the winner line, the booth banner is `.updatesFrequently`; Android sends no claim-code hash while watching under auto-play; "a card" and the Back label "Stop watching" are shared text; `RR_TOURNEY_START` waits for `RR_TOURNEY_REMOVE`'s writes to land and leave the board; the Android lobby header shrinks to fit two lines (Fold5 cover). Checked on hardware in the final pass below.
- **Final hardware pass (2026-11-30, `.superpowers/sdd/2026-11-30-pvp-tournament-phase-5/final-hw-report.md`, evidence in `hw2/`):** the final build (`tools/build-all.sh` 12 × PASS) on the iPad mini host (launch switches only); the iPhone 14, iPhone 11 and iPad Pro 11-inch as players; the Galaxy Z Fold5 (folded), Pixel 10a and Pixel 6a. The Pixel 6 got the build, but it and the Pixel Tablet are locked with a fingerprint, so neither was used. The Pixel 10 is still off adb. The Pixel 6a dropped off adb after the first run.
  - **Bug 1 fixed on hardware.** Across three tournaments there were 22 spectator joins, during *called* and *live* matches: 0 were dropped within 3 s, and no idle hello was needed. Spectators got State at 5-7 `live`/s. Nobody sat on an empty watch screen.
  - **Bug 3 fixed on hardware.** In a whole 1v1 of 8 (6 phones + 2 bots, all transports, cap 40, auto-play), every fighter phone logged its result: 10 `finished …: won|lost`, 3 of them `finished … from the document` (two of the iPhone 14's wins and a Pixel 10a loss). "You won!" was seen on the champion's iPhone.
  - **Bug 2 fixed on hardware:** `RR_TOURNEY_REMOVE=bot-…-3` and `RR_TOURNEY_START=1` in one launch. START came 0.28 s after the removal write, with 8 of 9 entries, and the bracket had no Bot Tess.
  - **Bug 4 fixed on hardware:** the Fold5 cover title shows "PVP TOURNAMENT · WITH A HOST" on two lines.
  - **I2: partly.** A held CALLED was logged 25 times (`rX is called: shown after the result`). But with `RR_TOURNEY_PLAY=auto`, START MATCH follows within 0.5-1.6 s when both fighters are ready, and the COUNTDOWN preempts the hold as designed. So in 5 of 6 non-final transitions the spectators saw "{name} wins!" for only about 1-1.6 s. Where the countdown came 4.2 s later, the line stayed about 3 s, then the CALLED card showed for about 1 s. The booth's non-final result was likewise on screen for under 1 s ("Beta14 wins!" captured once).
  - **M2:** CANCEL by relaunch during a watched live match: the Fold5 left the duel 0.64 s after the cancel write (`is not running any more: watching ends`), with no 10 s frozen duel.
  - **Cap:** the default cap of 4 (no switch, all transports): 4 watched and the 5th phone showed the full line. Cap 1: the second watcher got in 13.2 s after the first stopped. **M3:** with the host on `RR_TRANSPORTS=ble` and no cap switch, the host logged `the host is on Bluetooth only: the spectator cap is 0 (RR_TOURNEY_WATCH_CAP not given)` and answered `watching is full (0 of 0)`. With `RR_TOURNEY_WATCH_CAP=1`, one watcher got in.
  - **Bluetooth re-measure** (`docs/tournament-fanout.md`, "Bluetooth re-measure"): no count of spectators was safe (0, 1, 2), and even the two fighters alone failed a full hold. The cap in force on Bluetooth only stays 0, and the code is unchanged. The Pixel 10 and Pixel 6a still ran the app on the mesh (unreachable), so this isn't a clean "only the match's phones" run.
  - **M4 TalkBack (Pixel 10a spectator):** no speech at all during a watched 3-minute match, then one 1.5 s utterance after the result (TalkBack's audio focus requests in `dumpsys audio`). The spoken words couldn't be read back. TalkBack was turned off after, and the settings match the backup.
  - **Not verified on hardware:** VoiceOver on an iPhone, Back while watching on an iPhone, the booth's stacked layout (the iPad mini can't be turned from the Mac), a cast from a spectator, the Pixel 6, the Pixel Tablet and the S20+.
  - **Restore:** iPad mini host on `RR_HOST_CODE=LABX` only, RAID, nothing open, prefs identical to the backup. iPhone 14, iPhone 11, Fold5 and Pixel 10a are restored and stopped. **Not restored:** the Pixel 10 (test hero Vex, still off adb) and the Pixel 6a (test hero Brin and four granted permissions; it dropped off adb). The iPad Pro still has the test hero Prowl: another client opened a host app on it during the run, so it was left alone.
- **Open:** 2v2 matches (phase 7); records and claim codes (phase 8). (FORFEIT, RESTART MATCH and RESUME were built in phase 6, above.) Guide 09 "PvP Tournament, phase 5".


## PvP Tournament phase 4, 1v1 matches (built 2026-11-29; branch `pvp-tournament-rules`, uncommitted; `docs/superpowers/plans/2026-11-29-pvp-tournament-phase-4.md`, reports `.superpowers/sdd/2026-11-29-pvp-tournament-phase-4/`)

- **What was built (Tasks 1-8; Task 9 is the hardware run):** a whole 1v1 tournament plays end to end. The host's panel offers **NEXT MATCH** (writes the next match `called`) and **START MATCH** (greyed until every person is ready; writes `live`, a 3 s countdown, then play); the host runs the match in the shared `MatchRun` (an `ArenaRoom` plus `ArenaBot` seats, one cast per 1.5 s) and writes the result (`played`, or a tie goes back to `called` as a REPLAY). The two fighters' phones show YOU'RE UP, connect to the host over Data Streams by themselves, send Ready, and fight on the Arena's duel screen driven by the host; then "You won!" / "You lost." and the ladder. The bracket shows UP / LIVE tags; other phones show "Now playing: ...". A host relaunch rewrites a live match to `called`.
- **Stream messages 50-58** (`TourneyHello`, `TourneyWelcome`, `TourneyMatch`, `TourneyReady`, `TourneyCast`, `TourneyAim`, `TourneyCastResult`, `TourneyHit`, `TourneyState`), **protocol 10** (balance version still 7). Every device must be on the protocol-10 build.
- **How it works:** `TournamentMatchHost` uses `TableHost`'s hub (`tourneyInbox`); its decisions are the pure `TourneyMatchCore` in RRFormat (RRFormat now depends on RRProto, no Ditto; RRNet has no test target because the unsigned Ditto framework can't load under `swift test`). Phones: `TourneyMatchClientCore` (RRFormat and android/net twins, same vectors), thin `TourneyMatchClient` shells, the start / keep / stop `TourneyMatchGate`, and `DuelModel` / `DuelSource` shared with the Arena's client. Shared rules `MatchRun` and `Match`. Guides 03, 04, 05, 06, 02 (recipe), 09 and the four `rune-raid-*` skills describe it.
- **New switch:** host `RR_TOURNEY_PLAY=auto` (after `RR_TOURNEY_ADVANCE`, before `RR_TOURNEY=cancel`; cancel wins). `RR_AUTOPLAY=1` / `--ez autoPlay true` together with `RR_TOURNEY` / `--es tourney` now means the fighter phone auto-casts its match (not Raid bot mode).
- **Fixed on the way:** D1 M2 (a phone with a running tournament of its own keeps it selected: `TourneyPick.kept(... mineRunning)`, both twins); guide 03's relaunch sentence; the 1v1 START warning is retired.
- **As built, differing from the plan:** the testable cores live in RRFormat, not RRNet (no RRNet test target); the match snapshot types moved to RRFormat `TourneyMatchModel.swift`; `TourneyBracket` gained `format` and `seed`; `TourneyHostRules.activeMatch` was added (now the shared `Match.current`); `RR_AUTOPLAY` with `RR_TOURNEY` is tournament auto-cast; a called match takes over the tournament screen only while that screen is open (a fighter elsewhere shows "not here yet" on the host); a phone follows its own running tournament whichever card is selected; the back gesture is blocked during my countdown and live duel and a 10 s host silence falls back to the connecting line.
- **Tests:** unit tests in shared (`MatchTest`, `MatchRunTest`, `LadderTest`), RRFormat (`TourneyMatchCoreTests`, `TourneyMatchClientCoreTests`, `TourneyPickTests`) and android/net (`TourneyMatchClientCoreTest`, `TourneyPickTest`); reviews clean after fix rounds (Task 4 one, Task 6 one, Task 7 three). Full check (`tools/build-all.sh`, `:shared:simulate`): on the Task 8 tree `tools/build-all.sh` 12 x PASS and `:shared:simulate` 18 of 18 gates pass (`docs/balance-sim.md` changed in its header only; reverted).
- **What ran where so far:** the match flow on **simulators and the Android emulator only**: an iPad simulator host playing a whole 8-bot tournament (7 matches, about 21 minutes) and with an iPhone simulator and the `rr_fold` emulator as fighters (isolated, Bluetooth only plus loopback TCP: YOU'RE UP, countdown, duel, result, the ladder after). The only physical device used was the Pixel 10, for the unchanged Arena look (mock before / after the `DuelSource` change). Task 9 then ran it on the physical lab (next bullet).
- **Task 9 on hardware (2026-11-29, `task-9-report.md`, screenshots in `hw/`; no code changed):** the final build (`tools/build-all.sh` 12 x PASS on this tree) on the iPad mini host (launch switches only), iPhone 14, iPhone 11, Pixel 10, Pixel 10a, Pixel 6a and the Galaxy Z Fold5 (folded). The Pixel 6 is fingerprint-locked (left untouched), the Pixel Tablet PIN-locked, the S20+ absent.
  - **A whole 1v1 of 8** (6 phones + 2 bots; `RR_TOURNEY=1v1 RR_TOURNEY_BOTS=2`, then `RR_TOURNEY_START=1 RR_TOURNEY_PLAY=auto`): all 7 matches played to a written result (knockout or time/HP), the ladders moved on every phone, champion shown on the booth and every phone. YOU'RE UP, Ready, the countdown, the one-column duel with hero names and "You won!" / "You lost." seen on the fighters. The Pixel 10 fought by hand (real `adb input` drags; its casts hit); the Pixel 6a was Bluetooth only; the others auto-cast. Booth: UP and LIVE tags, NOW / NEXT lines, live HP and time.
  - **A fighter not on its TOURNAMENT screen:** the host waited (`ready Fourteen` only, no START) until the Pixel 10 opened TOURNAMENT, then started at once. The greyed START MATCH and "not here yet" in the sidebar were **not seen**: the physical iPad's sidebar can't be opened from the Mac.
  - **Host relaunch during a live match (Review Focus 3):** both phones fell back to connecting, got `welcome: fighter` (ready) again, and the match was written back to `called` and replayed from full HP with a new countdown. The YOU'RE UP card itself was on screen too briefly to screenshot (auto-play presses START within 0.5 s); the logs show it.
  - **Bluetooth dropped for about 10 s mid-match on the Bluetooth-only Pixel 6a (Review Focus 5):** its hero idled; after 10 s it showed "Connecting to the host…" with no stale hit line (N2 not seen); it came back to the **same slot** ("the host is back … live", `welcome: fighter in slot 0`) and its casts landed again (opponent 240 → 198 HP after the return). Reconnecting took 25-35 s after Bluetooth came back. In one of three tries the link came back routed through another phone with 2-3 s round trips and dropped twice more; in two tries the hero was knocked out while away.
  - **System Back during a live duel on the Fold5:** the app goes to the launcher (the known pre-existing Android behaviour). The duel goes on at the host with the hero idle (it lost by knockout); reopening shows the Main screen. **The iPhone's blocked back gesture is not verified on hardware** (the physical iPhones can't be touched from the Mac).
  - **Logs:** 0 hits for crashes, `subscription failed`, `observer update failed`, `cast ignored` (no cast from an unseated peer reached the host) and `match engine stopped` in 9 iPad, 2 iPhone and 9 Android logs.
  - **Not verified on hardware (still):** the iPad sidebar (START MATCH greyed, "not here yet"), the iPhone back gesture during a duel, the Pixel 6, Pixel Tablet and S20+, a 2v2 panel.
- **Left as is (minor, deferred):** the hello's code hash is read once per start; the duel's fallback feedback lines are per-platform text; a failed `played` write clears the result line; `RR_TOURNEY_ADVANCE` leaves the previous winner line; the greyed START MATCH has no accessibility hint (greyed START MATCH with a real phone and a 2v2 panel are Task 9 checks); the called and next-match outlines are both gold; a result shown before the document said `live`, with the host relaunched, is not restarted on the phone; Android's system Back during a duel exits to the launcher (pre-existing); no hit vibration on Android's duel; Android's INCOMING! goes stale after 500 ms (Apple 600 ms); the champion panel replaces the final's "wins" line.
- **Final review fixes (2026-11-29, `final-fix-report.md`):** a phone on a countdown or duel goes back to ready (YOU'RE UP) on CALLED, so a host relaunched mid-match gets both phones ready again, and to connecting on a NONE welcome (both twins, same tests; plus a host-and-phone end-to-end test); only tournament messages for my match restart the phone's 10 s silence clock, not Raid broadcasts; the host sends REPLAY at once (as FINISHED) and retries the `called` write, so a failed write no longer leaves the phones on a frozen LIVE 0:00; a failed relaunch reset is retried every 5 s; Android's countdown HP uses the tournament numbers (`Balance.forTournament()`); stale comments and docs (guides 03, 05, 09, AGENTS.md) fixed.
- **Open:** 2v2 matches (phase 7); records and claim codes (phase 8). (Watching was built in phase 5, no-show FORFEIT, RESTART MATCH and RESUME in phase 6.) A failed CANCEL write after the engine stopped needs CANCEL pressed again. Guide 09 "PvP Tournament, phase 4".

## PvP Tournament phase 3, bracket (built 2026-11-28; branch `pvp-tournament-rules`, uncommitted; `docs/superpowers/plans/2026-11-28-pvp-tournament-phase-3.md`, reports `.superpowers/sdd/2026-11-28-pvp-tournament-phase-3/`)

- **What was built (Tasks 1-9; Task 10 is the full hardware run, done on 2026-11-29, Mac click checks included, see below):** the host's START TOURNAMENT (enabled only on a full bracket, with the time estimate and a confirmation) freezes the counted entrants, pairs the 2v2 solos, draws the bracket and writes it into the `tournaments` document as `running` (`entrants`, `teams` in 2v2, `matches`, `startedAt`; the final's result adds `champion` and `done`). The host shows the bracket with a champion slot (booth) and the running / done sidebar (CANCEL TOURNAMENT, NEW TOURNAMENT); every phone shows its ladder (headline, partner, NEXT, YOUR PATH, ALL MATCHES) in the Tournament lobby, now headed TOURNAMENTS, which also lists running and done tournaments. **No match is played**: a host launch switch records test results (`RR_TOURNEY_START`, `RR_TOURNEY_ADVANCE`, `how: "test"`) so the ladder can be seen moving. Documents only: protocol 9, balance version 7, no proto change, `fixturegen --check` unchanged.
- **How it works:** one pure shared rule, `tournament/Ladder.kt` (gate, freeze, seeds by use, estimate, strict `bracketOf`, every host and phone line, `testAdvance`), plus `Registration` changes (host trim line, `LobbyItem.stage`, running / done in the lobby, newest document per host, `modeLockLine`). Swift has write twins only (`Tourney.Start`, `startDocument`, `resultDocument`, `hostDocument`) tested on the same JSON vectors; both platforms read the bracket through Kotlin. Guides 03, 05 ("START and the ladder"), 06, 02 ("A bracket run"), 07, 09 and the four `rune-raid-*` skills describe it.
- **As built, differing from the plan:** round-2 slots read "Winner of a / b" from the start (the plan's "To be decided" was a defect); `bracketOf` is stricter than the plan (feeds to round+1 at index/2, no player in two teams, each team in one round-1 slot); the phone lobby heading is "TOURNAMENTS"; **Task 8b (not in the plan):** the lobby keeps only a host's newest document (any status), hiding its older registrations unless this phone has a live entry in them; a done tournament no longer keeps a phone's selection (`selected(…, done)` required in both twins); no phone writes its entry once it sees `running` (`writable`, both twins); CANCEL works on a running tournament and wins over an in-flight START or final-result write; a relaunch with a running tournament forgets one older than 24 h first, then cancels another build's, then re-adopts; the booth shows only the title when a started bracket can't be read; the host's done sidebar offers NEW TOURNAMENT.
- **START document size** (Task 2): 9405 B for 1v1 and 11307 B for 2v2 at 32 ASCII names; 12-letter names in 3-byte scripts put a full 2v2 near 12.6 KB, so the 12 KiB figure is a soft target (it syncs fine; Bluetooth speed only).
- **Tests (after Task 8b):** `:shared:jvmTest`, `:shared:macosArm64Test` and `:android:net:test` BUILD SUCCESSFUL, `swift test --package-path apple/Packages/RRNet` 396 tests passed, host and player builds for the iOS simulator and macOS succeed, `:android:app:assembleDebug` succeeds. `tools/build-all.sh` (12 x PASS) has not been re-run for phase 3: it belongs to Task 10.
- **What ran where so far:** unit tests on the JVM, macOS native, Swift and Android. Screens and sync on **simulators only**: an iPad simulator host with iPhone simulators (isolated, Bluetooth only plus loopback TCP): START (8 and 32 players, 1v1 and 2v2), ADVANCE, champion, NEW TOURNAMENT, CANCEL of a running tournament, relaunch re-adoption, the phone ladder (portrait, one landscape iPhone shot, a phone not in the bracket). **Task 8 on hardware:** the lab iPad mini host (launch switches only, restored to only `RR_HOST_CODE=LABX`) with a Pixel 10 and a Pixel 6a (a Pixel 6 registered but is locked and was not screenshotted): the Android ladder at START, after ADVANCE, out in round 1 and "Champion: …", a hero change after START writing nothing, a finished tournament not holding the phone off a newer one. **Not verified on hardware:** the host's START / bracket screens on the iPad (taps, landscape, popover "Not yet"), the iPhone ladder, the Galaxy Z Fold5, Pixel 10a, Galaxy S20+, a 2v2 run, the Mac.
- **Task 10 (2026-11-29, `task-10-report.md`; 6 PASS, 1 FAIL, 2 NOT RUN):**
  - **Checks:** `tools/build-all.sh` 12 × PASS. `fixturegen --check` unchanged. `swift test` RRNet 401 passed. `:shared:jvmTest :shared:macosArm64Test :android:net:test` 1665 tests, 0 failures. `:shared:simulate` 18/18 gates pass (`docs/balance-sim.md` changed in its header only; reverted).
  - **Hardware:** only the lab iPad mini was reachable. No Android phone was on adb (wireless debugging off), the iPhone 11 was unavailable and the Mac was locked.
  - **The run:** the iPad host ran on hardware by launch switches, and four throwaway iPhone simulators joined it on the lab mesh as the phones.
    - 1v1: 7 registered → START "not full", then 8 → START (7 matches), re-adoption on a plain launch, ADVANCE 2 / 1:bots / all → champion, and a plain launch back to RAID.
    - 2v2: CREATE, JOIN, two SOLO, START with "Your partner: …" on the drawn solos and on the team, ADVANCE 1, then `RR_TOURNEY=cancel` of the running tournament → the iPad in RAID.
    - No bot-only records. The iPad was left with only `RR_HOST_CODE=LABX`, in RAID, with no `resumed` line in the log.
  - **New defect D1 (minor):** a running tournament cancelled while another tournament is still listed (e.g. the host's finished one) isn't announced on the phones. They show no "This tournament was cancelled." and jump to the old tournament's ladder (`TourneyPick.selected` falls back to the newest listed; both twins). **Fixed in code (2026-11-29, `d1-fix-report.md`, reviewed):** a phone keeps its cancelled or closed pick (twin rule `TourneyPick.kept`) until a tournament it hadn't listed before appears or the player taps a card; unit-tested on both twins with the same vectors, and **seen on hardware in the phone rerun below**. Left as is (minor): a phone that tapped another host's registration stays on that one's cancelled line instead of going back to its own running tournament (decide before phase 4).
  - **Phone rerun on hardware (2026-11-29 afternoon, `task-10-hw-report.md`; Steps 4, 5 and 8 PASS):** `tools/build-all.sh` 12 × PASS on the tree with the D1 fix, installed on the iPad mini host (launch switches), the iPhone 11, the Pixel 10, the Pixel 6a and the Pixel 6 (Bluetooth only, `--es transports ble`).
    - 1v1 (4 bots and the 4 phones): START "not full" at 7, START at 8. Every phone shows its ladder (LADDER / YOUR PATH / ALL MATCHES, one column, hero names), the same NEXT line and its own "Your next match" line, the Bluetooth-only Pixel 6 too. A hero change after START writes nothing and keeps the frozen hero. Re-adoption on a plain launch. ADVANCE 2 / 1:bots / all move the lines to "You're out in round 1.", "You're out in the final.", "You're the champion!" and "Champion: Vex" on every phone.
    - 2v2: iPhone CREATE, Pixel 10 JOIN, Pixel 6a and Pixel 6 SOLO; START shows "Your partner: …" on the team and the drawn solos; ADVANCE 1. **D1 on hardware:** `RR_TOURNEY=cancel` of the running 2v2 puts "This tournament was cancelled." on all four phones (the finished 1v1 listed, not selected), still there 60 s later.
    - No phone wrote its entry after either START. Logs clean. Every device left as found: the iPad with only `RR_HOST_CODE=LABX`, in RAID, nothing open, no bot-only records.
    - Seen (pre-existing, the Task 8 concern; not fixed): a phone launched with `--es tourney register` can act on a stale local copy of an older tournament it was in before its first sync. It rewrites its hero into that (already cancelled) entry, and the switch stops as "already registered". One REGISTER tap fixes it.
  - **Remaining lab devices and the Mac (2026-11-29 evening, `task-10-hw-report.md` "Second hardware pass"; all PASS, no code changed):** the current debug build on the Galaxy Z Fold5, Pixel 10a and iPhone 14 against the physical iPad mini host (launch switches; bots filled the rest).
    - 1v1 of 8 (5 bots, the three phones): every phone showed LADDER / YOUR PATH / ALL MATCHES with hero names only, in one stacked column on the Fold5 cover screen **and** unfolded (inner screen), on the Pixel 10a and on the iPhone 14; ADVANCE 2 then all moved every line to the champion ("You're the champion!", "You're out in the final.", "You're out in round 2.", "Champion: …").
    - Then a 1v1 of 4 (one bot): START, ADVANCE 1, then `RR_TOURNEY=cancel` of the **running** tournament: "This tournament was cancelled." on all three phones (Fold5 folded and unfolded), the finished 1v1 listed but not selected.
    - **The iPhone ladder down to its last row:** in the 4-bracket after one result the iPhone 14's first screen shows the whole ladder, down to the FINAL row of ALL MATCHES (the same rows the Pixels show below their fold).
    - **The Mac click checks (Mac host, `RR_TRANSPORTS=p2p`, bots only, no peer connected):** START greyed at 7 with "Fill the bracket to start"; at 8 enabled, the dialog "8 players · 7 matches · about 25 minutes"; "Not yet" keeps the registration; Start → the bracket; CANCEL TOURNAMENT on the running tournament → the format picker with the mode switch free, RAID back on one click; after a done run NEW TOURNAMENT → the format picker; a plain relaunch is in RAID.
    - **The iPad sidebar:** the same START greyed / enabled states and the "Start the tournament?" popover were checked on an isolated iPad mini **simulator** (Bluetooth only, so no peer). On the physical iPad the sidebar starts hidden and no launch switch opens it; an XCUITest run to tap it stopped at the iPad's "Enable UI Automation" Touch ID prompt, so the physical iPad only showed the "not full; not started" log line and the booth count.
  - **Not verified on hardware:** the iPad sidebar on the physical iPad (it needs a person, or a launch switch that opens the sidebar); the Pixel Tablet (PIN-locked); the Galaxy S20+ (not on adb).
- **START was for lab use in phase-3 builds** (they couldn't play matches); **since phase 4 it is not a dead end for 1v1** (the host plays the matches). 2v2 stays "later build" (phase 7) and CANCEL TOURNAMENT is its way out (final review #8: not gated).
- **Final review fixes (2026-11-29, `final-fix-report.md`):** the running ENTRANTS come from the frozen bracket (`Ladder.hostRows`); a slow relaunch decides again on a fresh read before cancelling and holds a running tournament it can't read (`Tourney.afterWait`, UserDefaults `tourneyOpenRunning`); started / finished lobby cards are not greyed; the champion box fits a one-round bracket; REMOVE greyed while START writes; `RR_TOURNEY=cancel` after a finished tournament goes back to RAID; Android's "won" from shared; the `writable` vectors match on both twins.
- **Open:** see guide 09 "PvP Tournament, phase 3: bracket" (since phase 4: 1v1 matches are played; test results still work; (RESUME, FORFEIT and WATCH came in phases 5 and 6) no `currentMatchId`, no drawn tree on phones, duplicate test-bot names at 32). Task 10's phone steps and the D1 fix passed on the physical phones (2026-11-29), and the Fold5, Pixel 10a, iPhone 14 and Mac checks passed the same evening. Phase 4 (host-run matches) is built, see the section above.

## PvP Tournament phase 2, registration (built 2026-11-27, run on the lab hardware 2026-11-27 in Task 11; branch `pvp-tournament-rules`, uncommitted; `docs/superpowers/plans/2026-11-27-pvp-tournament-phase-2.md`, reports `.superpowers/sdd/2026-11-27-pvp-tournament-phase-2/`)

- **What was built (Tasks 1-10; Task 11 is the hardware run, Task 12 the icons):** a host can switch to PVP TOURNAMENT, pick 1V1 (2V2 only behind `RR_TOURNEY=2v2`), OPEN REGISTRATION, see entrants and 2v2 teams arrive, REMOVE an entrant and CANCEL; every phone finds the open tournament from its Main screen's TOURNAMENT button, picks a hero and registers (1v1) or creates a team, joins one by code, plays solo, leaves a team and withdraws (2v2). Two synced collections carry it, `tournaments` (the host writes) and `tournamentEntries` (each phone writes its own); **no stream message** (protocol stays 9, balance version 7). Every decision and every line of text is the pure shared `tournament/Registration.kt`. Docs: guide 03 ("The `tournaments` and `tournamentEntries` documents"), 05 ("Registration"), 06 ("Tournament lobby"), 07, 09; switches in AGENTS.md and guide 02 (with a lab recipe for a registration run).
- **As built, differing from the plan:** `removed` is written only by the removal document (a relaunch never writes it, so it can't un-remove anyone); the host has launch states (`TournamentHost.launchState`), a resume gate and holds, with no registration open, going back to RAID never needs the Raid table to be idle, and while a registration is open or the saved one is unresolved no switch is allowed (CANCEL first); the tournament's `hostName` is `Host #<device code>`, not the device's name (privacy); entries over 32 are a waiting list (they can withdraw and are told their place); the fill line is on the lobby card and the host board only, the phone's own status line carries no count; ligatures are off app-wide (Apple root `.pixelText()` with `.tracking`, never `.kerning`; SpriteKit `PixelLabel`; Android `NO_LIGATURES`) because Pixelify Sans drew "fi" as "A"; the Android launch switches `--es transports` / `--es tcpConnect` are handed to Ditto before it opens, so Ditto opens a short wait after `MainActivity.onCreate` on a cold start.
- **Test totals (fresh run after the final-review fixes, 2026-11-27):** `:shared:jvmTest` 653, `:shared:macosArm64Test` 636, `:android:net:testDebugUnitTest` 244, RRNet `swift test` 350 tests in 55 suites, all 0 failures. `:shared:compileKotlinIosSimulatorArm64`, `:android:app:assembleDebug` / `assembleRelease` and the host and player for the iOS simulator and macOS build. Task 11 (with the 15 new icons installed): `tools/build-all.sh` 12 × PASS (`ALL BUILDS PASSED`), RRNet `swift test` 350 in 55 suites, `:android:net:testDebugUnitTest` 244, `:shared:macosArm64Test` 636, `:shared:jvmTest` 653, all 0 failures; `./gradlew :shared:simulate` 18 of 18 gates pass and the report differed only in its header line (date, and balance version 6 → 7 from the empty `tournament` section), reverted as before.
- **Hardware run (Task 11, 2026-11-27):** the final build (protocol 9, balance version 7) on the iPad mini host, the iPhone 11, the Pixel 10 and the Pixel 6a (also installed on the Pixel 6, which stayed locked and was not played; the Galaxy Z Fold5, Pixel 10a, Galaxy S20+, iPhone 14 and iPad Pro were not reachable: the Pixel 10 stood in for the Fold5 and the Pixel 6a for the Pixel 10a). The iPad was driven by launch switches only (`RR_TOURNEY=1v1|2v2|cancel`, `RR_TOURNEY_BOTS`, `RR_TOURNEY_REMOVE`), the iPhone by `RR_TOURNEY=register|create` with its existing hero, the two Pixels by real taps and typing over adb (Gboard). **1v1:** all four screens showed the same count at each step (5, 4 after a WITHDRAW, 5 after REGISTER again, 4 after the host's REMOVE of a bot); a hero change on the Pixel 10's shelf kept its place on the host's booth grid; the host's REMOVE of a phone's entry showed "The organiser removed your entry. Ask at the booth." with REGISTER greyed; 32 bot entries showed "tournament full" and a phone that withdrew got "This tournament is full." on REGISTER; a relaunch resumed the registration; `RR_TOURNEY=cancel` put "This tournament was cancelled." on every phone and the host back in RAID. **Bluetooth only:** the Pixel 6a with `--es transports ble` (log `transports: Bluetooth`) saw the tournament, its count, the REMOVE, the CANCEL and the new 2v2 registration (without a stale cancelled line). **2v2** (`RR_TOURNEY=2v2 RR_TOURNEY_BOTS=warrior+mage,cleric`): the iPhone CREATE A TEAM (code large, "Give this code to your partner", CREATE greyed), the Pixel 10 typed it in lower case (upper-cased in the field) and joined ("Team: … & …" on both phones), the Pixel 6a got "A team code is 4 letters.", "No team with that code." and, with the team's code, "That team is already full.", then PLAY SOLO; the host lines "2 teams ready · 2 solo players (paired at the start)", "Solos: 1 Mage · 1 Cleric"; Pixel 10 LEAVE TEAM → the iPhone "Waiting for your partner · code …"; a plain relaunch resumed the 2v2 registration as 2v2; CANCEL as in 1v1. No "Save password?" sheet or password chip on Gboard. The new tournament icons show on the iPad's PVP TOURNAMENT button, the phones' TOURNAMENT tile and REGISTER / WITHDRAW / CREATE A TEAM / JOIN A TEAM / PLAY SOLO / LEAVE TEAM (the 1V1 / 2V2 picker's icons only on an iPad simulator, as the physical iPad can't be tapped). Logs on every device: no `subscription failed`, no `observer update failed`, no ` [on main]`, one `tourney: evicted …` per collection per launch, no crash. Clean-up: `RR_REMOVE_BOT_RECORDS=list` found no bot-only records, so `=1` was not run. Every device left as found; the iPad host launched with only `RR_HOST_CODE=LABX`, in RAID, no registration open. Findings (task report), **fixed the same day** (fix-hw report, checked on the Pixel 6a and the iPad mini): the Android Tournament lobby never offered the Bluetooth / nearby-devices permission prompt (only the Raid lobby did; the Arena lobby had the same gap), now every lobby shows the "Missing: …" line and the grant button; on the Pixel 6a the keyboard covered JOIN A TEAM and the action key did nothing, now the field and JOIN A TEAM come into view together above the keyboard and the action key joins (or only closes the keyboard when JOIN is off); the iPad host's sidebar sometimes opened as an overlay over the booth display, now the iPad host starts with the sidebar hidden (the Mac keeps it open).
- **What ran where (before Task 11):** the rules on the JVM and macOS native (unit tests). The screens and the sync on simulators and an emulator only, always isolated: an iPad Pro simulator host, an iPhone simulator player and the Android emulator, connected over loopback TCP only (`RR_TRANSPORTS=ble`, `RR_TCP_LISTEN_LOCAL`, `RR_TCP_CONNECT`, `--es tcpConnect 10.0.2.2:4040`), each the other's only peer in every log. Seen: the 1v1 and 2v2 boards, REGISTER / WITHDRAW / hero change / REMOVE / CANCEL / relaunch resume / CLEAR PLAYERS, team create, join by typed code, refusals, leave, solo, and an Apple phone and an Android phone in one tournament. The Ditto behaviour was also proved on 5.2.0 in scratch collections (the age cutoff and EVICT, the per-key `removed` merge). Two real findings: SF-024 and SF-025.
- **Hardware run 2 (2026-11-28, `hw2-report.md`):** the Mac host and Mac player (macOS builds, driven by clicks until the Mac's screen locked mid-run), the iPad mini host, the iPhone 11, the Pixel 10 and the Pixel 6a. Now verified on hardware: the 1V1 / 2V2 picker and its icons, OPEN REGISTRATION by hand (1V1), the REMOVE and CANCEL confirmations (Keep / Keep it open, then confirm), hero names in the entrant rows and the booth grid in a narrow and a wide Mac window; RAID mode with a real phone seated ("Finish or leave the raid first", the switch does nothing); a phone joining the Raid table by code during a registration (it sat, the host listed it under PLAYERS, the booth stayed; since the adversarial-review fixes below the table refuses new seats in tournament mode, seen on hardware in the run after these); the 2v2 resume on a plain launch (Mac); the waiting list (two registrations raced at 31: "This tournament is full. You're next in line if a place opens.", the host row "Over the limit of 32", promoted to "You're in." when a place opened); DEMOTED ("That team is already full. You're registered solo.", reached by joining offline); a hero change inside a team ("Team: MacT6 & Sneaky"); "Pick or make a hero first." (Pixel 6a after `pm clear`); CREATE / JOIN / SOLO across the Mac player, the iPhone and an Android phone; the Android permission line clearing after a grant made in the background; the ligature fix in a typed Android name field, the Android mesh search field, the mesh graph names on the Mac, iPad and Android, and the Raid scene's "…fire next"; the iPad host's hidden-sidebar start.
- **Hardware run 2 fixes (2026-11-28, `fix2-report.md`):** Mac apps single-window and launch-once, the Raid scene's end line clear of the boss's weakness line (both under "Open for the owner" below), the macOS UDP `NoAuth` rechecked (SF-010, nothing to change in the apps), and `docs/balance-sim.md` regenerated and kept (only its header changed: date and balance version 7; 18 of 18 gates). Tests: RRNet `swift test` 353 in 56 suites (3 new `LaunchOnceTests`), `tools/build-all.sh` 12 × PASS. Not on hardware: the scene fix (iPad simulator only); File → New Window by click (the Mac's screen was locked; the File menu is gone, read through accessibility).
- **Adversarial-review fixes on hardware (2026-11-28, `adv/hw-report.md`):** the iPad mini host (launch switches only, `RR_HOST_CODE=LABX`), the iPhone 11 (switches), the Pixel 10 and the Pixel 6a (adb taps and typing); the Mac host only by switches and logs (its screen was locked and window captures failed). F3: with the host in PVP TOURNAMENT, the iPhone (`RR_JOIN_CODE`) and the Pixel 10 (`--es joinCode`, then JOIN tapped again with the remembered code) were refused with "This table is running a PvP tournament. The Raid is paused until it ends." (host log `turned a player away: PvP tournament mode`, 3 times); after `RR_TOURNEY=cancel` both joined the same code and sat in the lobby. F1: a relaunch's resume followed by `RR_TOURNEY=cancel` (1v1 and 2v2 on the iPad, 1v1 on the Mac host) logged the rewrite then the cancel, and the phones showed "This tournament was cancelled." and kept showing it. F5 / F6: the iPhone created a 2v2 team; the Pixel 6a joined it online while the Pixel 10 joined it offline (Bluetooth off, BLE only); back online the Pixel 10 rewrote its entry by itself (log `team was full: code cleared, solo`), showed "Solo: …" with the notice "That team is already full. You're registered solo." (below WITHDRAW, off screen until scrolled), the creator kept "Team: Skyler & Talia", retyping the code gave "That team is already full.", and when the Pixel 6a then left the team the Pixel 10 stayed solo while the iPhone showed "Waiting for your partner · code …". F7: with 30 bot entries and the creator (31), the Pixel 10's PLAY SOLO and the Pixel 6a's JOIN A TEAM raced; the Pixel 6a went over the limit with the code, the creator showed "Your partner is on the waiting list · code …", a third phone typing the code got "That team is already full.", and once the Pixel 10 withdrew the two became a team. F2 and the host's tournament view only on an isolated iPad simulator host (axe taps): "Raid is paused during the tournament" in place of the JOIN CODE; after CANCEL by hand the host stays in PVP TOURNAMENT, and with a bot seated from System Configuration OPEN REGISTRATION is greyed with "Finish or leave the raid first" and a tap writes nothing (a phone can no longer be seated there, by F3). Logs on every device: no `subscription failed`, `observer update failed`, ` [on main]` or crash; one `tourney: evicted …` per collection per process. No bot-only records to remove; every test registration cancelled; devices left as found.
- **Hardware run 4 (2026-11-28, `hw4-report.md`; Mac unlocked, real clicks):** 11 PASS, 1 FAIL, 1 NOT RUN. PASS: one window and one Ditto start for the Mac host and Mac player (re-open and Cmd-N add none); Mac host PVP TOURNAMENT with the JOIN CODE replaced, OPEN REGISTRATION 1V1, three registrations (iPhone 11, Pixel 10, Mac player), CANCEL and back to RAID; System Configuration HOST BOTS greyed with "Raid bots: switch to RAID first…" and + ADD BOT does nothing (fix3); the Mac player's Tournament lobby, and its Raid JOIN refused with the tournament line; RAID OVER hides the monster's weakness / "…ice next" lines; the fix3 notice "That team is already full. You're registered solo." right under "Solo: …" without scrolling on the Pixel 10 and the iPhone 11 (2v2 on the iPad host); logs clean. **FAIL (new):** after a raid ends and the host goes BACK TO LOBBY with no one seated, the RAID | PVP TOURNAMENT switch stays greyed with "Finish or leave the raid first" until the host app is relaunched (Mac host). **New defects:** an AWAY hero's seat and its run record show the peer key ("pkAocCgkMD…") instead of the hero name; the Android Tournament lobby keeps the DEMOTED notice when a new tournament opens. NOT RUN: OPEN REGISTRATION refused by a seated table (F2), no longer reachable on hardware since fix3.
- **Hardware run 5 (2026-11-28, `hw5-report.md`; re-test of fix4, `tools/build-all.sh` 12 × PASS, installed on the iPad mini, iPhone 11, Pixel 10 and Pixel 6a; Pixel 6 locked):** 7 PASS, 0 FAIL, 0 NOT RUN. The hw4 FAIL and both hw4 defects are fixed on hardware:
  - Mac host, with two bot phones seated: PVP TOURNAMENT stays locked with "Finish or leave the raid first". After END RAID → BACK TO LOBBY, it stays locked while one phone is still seated. It unlocks about 7 s after that phone leaves, with no relaunch, and OPEN REGISTRATION 1V1 works.
  - A phone force-stopped mid-raid keeps its hero name on the seat card (DISCONNECTED), and the run record names it (`RR_REMOVE_BOT_RECORDS=list`: "Bot Warrior (bot), Bot Warrior (bot)").
  - 2v2 on the Mac host: after DEMOTED → CANCEL → a new 2V2 registration, the "already full" notice is gone on both the Pixel 10 and the iPhone 11.
  - Regression: the notice sits right under "Solo: …" on both phones; HOST BOTS is greyed in tournament mode; logs are clean on every device.
  - **New minor defect:** the host's PLAYERS panel briefly shows a peer-key prefix ("pkAocCgk") for a phone that just left. `HubPeer.deviceName` falls back to the key prefix when presence has dropped (`StreamHub.swift:637`, drawn by `HostLobbyView.swift:254`).
  - Not on hardware: the iPad host for the lock and dropped-name checks (the Mac host was used).
- **Hardware run 6 (2026-11-28, `hw6-report.md`; re-test of the PLAYERS-panel name fix (`knownNames` in both StreamHubs), `tools/build-all.sh` 12 × PASS, installed on the iPhone 11 and Pixel 10, Mac host):** 4 PASS, 0 FAIL. The hw5 minor defect is fixed on hardware: a bot phone force-stopped mid-raid (Pixel 10) and a phone that left from the lobby (iPhone 11) each kept "Bot Warrior" on its PLAYERS card through "routed via another peer" until the card went (about 30 s after each stop), in Mac host captures every ~1 s; never a peer-key prefix. Seat cards kept "Bot Warrior / Warrior" (DISCONNECTED / AWAY) and the run record named both bots; logs clean. Not on hardware: the Android `knownNames` twin (only the Apple host draws the PLAYERS panel) and the iPad host.
- **Hardware run 7 (2026-11-28, `hw7-report.md`; final production run of phase 2 after fix5/fix6/fix6b, `tools/build-all.sh` 12 × PASS, installed on the iPad mini, iPhone 11, Pixel 10 and Pixel 6a; Pixel 6 locked; Mac screen locked, so host clicks ran on a throwaway iPad simulator host on the lab mesh with the physical phones):** 5 PASS, 0 FAIL, 2 NOT RUN, plus partial items. On hardware: 1v1 end to end on the iPad host by switches (3 phones register, a hero change keeps its place, WITHDRAW / REGISTER goes to the end of the line, `RR_TOURNEY_REMOVE` with the phone reading "The organiser removed your entry" and REGISTER doing nothing, CANCEL, counts equal on every screen); 2v2 CREATE / JOIN typed on Gboard (also offline) / SOLO / LEAVE TEAM; the new seat rule (a phone earlier in line that joined the code later, offline, kept the seat and the iPhone that joined first online was DEMOTED with its code cleared and the notice under "Solo: …"); a waiting-list 2v2 phone shows its code line, its team once a counted phone joins ("Your partner is on the waiting list · code …") and LEAVE TEAM; the creator at 32 reads the truthful "only a player already in the 32" line; relaunch resume, `RR_TOURNEY=cancel`, `RR_HOST_BOTS` dropped with a log on a re-adopt and seated after `RR_TOURNEY=cancel` (fix6b); a 4-seat Easy Raid on the iPad with an Android and the iPhone in bot mode, hero names on seats, results and the record; a bot-mode Android refused by the tournament host once a minute, then seated at the Mac host's Raid table; CLEAR PLAYERS during a registration withdrew the entry; logs clean. Click checks on the simulator host: the switch locked while a phone is seated and unlocked 3 s after the raid emptied (no relaunch), the cog's EXTRAS shows "Raid is paused during the tournament" with no JOIN CODE, REMOVE's new words, CANCEL and back to RAID; a phone refused there with the tournament line. New minor defect: a bot held off by a tournament host doesn't notice a new Raid table until that host's 60 s hold ends (`botHosts` is only refreshed on a try).
- **Hardware run 8 (2026-11-28, `hw8-report.md`; re-test of the nearest-table bot fix (no hold hosts passed to `TableChoice.botJoinDue` for nearest, both TableClients), `tools/build-all.sh` 12 × PASS, installed on the iPad mini, iPhone 11 and Pixel 10; Mac screen locked, so the second host was the Mac host by switches):** PASS. The hw7 minor defect is fixed on hardware for both twins. The iPad host was in PVP TOURNAMENT, and a bot phone joining nearest was refused about once a minute. The Mac host then published MACX, and the bot sat in its lobby ~4.6 s later on the Pixel 10 and ~3 s later on the iPhone 11, about 40 s before the iPad's hold would have ended. Logs clean; no new defect. Not on hardware: a join-code bot still waiting out the hold (unit tests only).
- **Not verified on hardware (after hardware run 7):** the Galaxy Z Fold5 (cover and inner), Pixel 10a, Galaxy S20+ (Samsung Keyboard), iPhone 14 and iPad Pro (not reachable); the Pixel 6 (locked); taps on the iPad host and the iPhone (the iPhone's TEAM CODE field on the real keyboard, REGISTER / WITHDRAW tapped on an iPhone); any host or Mac player click on hardware (the Mac screen was locked in hw7; host clicks were on an iPad simulator host); the launch pause's "This table is starting up" refusal and "Raid opens once the last registration is closed" line (the pause lasted under a second on every relaunch, too short for a phone to connect); the host row "Over the limit of 32 · …" (sidebar only); F1's CANCEL-during-rewrite race; F5 under clock skew and F4 (clocks can't be set); a failed OPEN / CANCEL, the cancel retry and the hand-over after 3 failed cancels (no way to make a store write fail); "Needs update" withdraw and a registration from another build (no older-rules build exists).
- **2026-11-27 isolation incident (Task 8):** on the first cross-platform attempt two transport changes on the emulator ran at once (`--es transports ble` and `--es tcpConnect`) and the second turned LAN back on, so the emulator briefly found two **unknown peers on the Mac's LAN over mDNS** and synced with one. The run was stopped at once and all three apps and both simulators were removed. Lab records (`runs`, `arenaResults`, `claims`) came **in** to the throwaway installs (deleted). The run's test tournament and its entries may have gone **out** to those peers if one runs a phase 2 build; that is harmless (no lobby lists a tournament whose host is not in presence, and the 24 h cutoff evicts it on the next launch) and the peers were not identified at the time (Task 11 matched their key prefixes in its logs: they were the lab iPad mini host and the lab iPhone 11, so nothing left the lab). Fixed: every transport change is serialised under one lock, and the launch intent's switches apply before `sync.start()`. The earlier claim that the emulator's NAT keeps it off the lab LAN was wrong: it is not isolated unless LAN is off (guide 02).
- **Open for the owner:**
  - **Fixed (2026-11-28, `fix2-report.md`): Mac host, a second window (hardware run 2).** File → New Window opened a second host window and a second Ditto on the locked store, and macOS restored every window at the next launch, each seating the `RR_HOST_BOTS` bots again. Both Mac apps now have one `Window` scene (no File menu, so no New Window; a launch always presents it, which also fixes the Mac player starting with no window), the launch work runs once per process (`LaunchOnce`, `HostBotSpec`, RRFormat, `LaunchOnceTests`) and `DittoBootstrap.start` ignores a second call. Checked on this Mac (screen locked, so by window lists, menus read through accessibility and logs): one window for each app on a plain launch, after a graceful quit and after a kill; the menu bar is Apple, app, Edit, View, Window, Help; 2 bots asked → 2 seated each time, no "File already locked". The Raid scene's end line (DEFEAT / RAID OVER, also ROOM CLEARED! and PARTY DOWN…) no longer draws over a boss's weakness line: the monsters' lines under their art hide while it shows (seen on an iPad simulator host, RAID OVER in a boss room).
  - **Adversarial review (2026-11-28, `adv/consensus.md`):** five independent reviewers; only defects found by at least 3 were fixed (`adv/fix-report.md`, re-reviewed clean in `adv/fix-review.md`): a relaunch's resume rewrite can no longer reopen a cancelled registration (cancel re-sent); OPEN REGISTRATION is refused while the Raid table is in use; in tournament mode the Raid JOIN CODE is not shown as joinable and the table refuses new seats (`JOIN_REFUSAL_TOURNAMENT`); entry stamps are never earlier than the tournament's `createdAt` or any visible entry; a 2v2 code's creator always keeps their team (`teamCreator`); a demoted phone clears its team code, so it never silently becomes a partner; a creator whose partner is over the limit is told "Your partner is on the waiting list". Built and unit-tested (`tools/build-all.sh` 12 × PASS, `:shared:jvmTest` 660, `:android:net:testDebugUnitTest` 247, RRNet 355); on hardware the same day (above), except F2 and the host's hidden JOIN CODE (simulator only) and F4 (not run). Fewer than 3 votes: two more verifiers checked each (`adv/verify-X.md`, `adv/verify-Y.md`) and the valid ones are **fixed in fix5 (2026-11-28, `fix5-report.md`, built and unit-tested, not yet on hardware)**: a NEEDS_UPDATE phone can withdraw its counted entry (N1); a relaunch cancels a registration made under other rules/protocol (N2); a phone's entry writes per tournament are serialised, so CLEAR PLAYERS can't be overtaken (N3); OPEN is greyed with a line while Ditto isn't running and a failed OPEN says so (N4); REMOVE's question says the lock-out is per entry (N5, ruling: keyed by player id as planned); the Raid seats are paused from launch while a saved registration resolves (N6); 2v2 teams are picked among every live taker, so a place opening never breaks a shown team (M1, M2); bot mode backs off 60 s after a tournament refusal (M5); a `JoinRefused_Tournament` fixture and a seat-decision test (M6); the staff cog shows the paused line instead of the JOIN CODE (M7). Not fixed (both verifiers: not a defect): N7 (launch-switch parity nit), N8 (Swift twins of the Arena start rules), M3 (a fast clock's +1 clamp carries forward; housekeeping only).
  - **Production-readiness review fix6 (2026-11-28, `fix6-report.md`, built and unit-tested, not yet on hardware):** 2v2 code seats go by the place in line (a waiting-list entry never breaks a counted team; a waiting-list third taker is demoted and clears its code; a waiting-list entry shows its team, code and LEAVE TEAM); bot mode's tournament back-off is per host; the launch seat pause refuses with `JOIN_REFUSAL_STARTING` and every host screen shows its line, never changes the mode, seats `RR_HOST_BOTS` once resolved, and retries a failed cancel every 5 s; OPEN REGISTRATION redraws when Ditto starts.
  - **Fixed in the final review (2026-11-27):** CREATE A TEAM is greyed while waiting with a code (shared `canCreateTeam`), so a waiting creator can't replace the code they gave out; four letters outside the code alphabet answer "No team with that code."; a registered phone stays on its own tournament when a newer one opens; the iPad host can close a test registration without a hand (`RR_TOURNEY=cancel`, `RR_TOURNEY_REMOVE=<playerId>,…`).
  - Smaller: no un-remove; 2v2 stays a test switch until phase 7; two phones registering in the same moment, before either sees the other, are still ordered by their own clocks (guide 09); test entries (`bot: true`) are not cleaned up by the app (24 h eviction at each device's next launch). The full list is guide 09, "PvP Tournament, phase 2".
- **Per-task detail** (what each task built, its review rounds and what was seen):


- **Task 2 (the `tournaments` and `tournamentEntries` documents, `tournament/TourneyDocs.kt` + RRFormat `TourneyDocs.swift`):** `:shared:jvmTest` 606 tests (593 before; 13 `TourneyDocsTest`), `:shared:macosArm64Test` 589 (576 before), RRNet `swift test` 308 tests in 48 suites (302 in 47 before; 6 `TourneyDocsTests`), all 0 failures; `:shared:compileKotlinIosSimulatorArm64` builds. No screens or Ditto writes yet (Tasks 4–9).
- **Task 3 (the registration rule, `tournament/Registration.kt`: who is counted, the 32 cap, 2v2 teams, the entry a phone writes, every lobby, phone and host line, and the owner's fill line "5 registered · 3 more fill a bracket of 8"):** `:shared:jvmTest` 635 tests (606 before; 29 `RegistrationTest`, review round 1 included: an over-limit entry is a waiting list), `:shared:macosArm64Test` 618 (589 before), all 0 failures; `:shared:compileKotlinIosSimulatorArm64` builds. Pure rule only; the screens use it from Task 5 on.
- **Task 4 (`TournamentSync` on every device, RRNet + android/net, started next to `StatsSync`):** subscriptions `SELECT * FROM tournaments WHERE _id.eventId = :eventId AND createdAt >= :since` and `SELECT * FROM tournamentEntries WHERE registeredAt >= :since` (`since` = launch − 24 h, fixed for the process), a local `EVICT` of older documents at launch, one observer per collection, writes with `INSERT … ON ID CONFLICT DO UPDATE`; statements built by `Tourney.Queries` (RRFormat) / `TourneyQueries` (android/net), twin tests. RRNet `swift test` 313 tests in 49 suites (308 in 48 before; 5 `TourneyQueriesTests`), `:android:net:testDebugUnitTest` 230 (5 `TourneyQueriesTest`), `:shared:jvmTest` 635 unchanged, all 0 failures; `:android:app:assembleDebug` and both Apple apps for the iOS simulator build. Ditto proof on 5.2.0 in scratch collections (3 local peers, no lab mesh): an evicted old document does not come back. New finding SF-024. Not run: the apps themselves on any device or the lab mesh (Task 5 Step 5, Task 7 Step 5).
- **Task 5 (the host's registration: RRNet `TournamentHost` (RAID | PVP TOURNAMENT mode, format, OPEN REGISTRATION / REMOVE / CANCEL, the relaunch that re-adopts an open registration with no button, `RR_TOURNEY=1v1|2v2` and `RR_TOURNEY_BOTS=<n>|<class>,<class>+<class>`), `TourneyModel.swift` (`TourneyHostRules`, `TourneyHostBoard`), RRFormat `TourneySwitch` / `Tourney.resume`, and the host app's `SharedTourneyHostRules` adapter):** RRNet `swift test` 335 tests in 52 suites (313 in 49 before; 7 `TourneySwitchTests`, 5 `TourneyResumeTests`, 10 `TourneyLaunchGateTests`), `:shared:jvmTest` 636 (635 before; 1 `RegistrationTest` for the new `Registration.newTeamCodes`), `:shared:macosArm64Test` 619, 0 failures; review round 1: no second registration while the saved one is unresolved (`Tourney.LaunchGate`; a timed-out wait cancels it first), CANCEL clears only after its write succeeds, a resume holds while the Raid table is in use; review round 2: that hold is re-checked once a second and resolves again once the table is idle, and `TournamentHost.launchState` says why a saved registration is unresolved; the host builds for macOS and the iOS simulator, the player for the iOS simulator. Runtime check on a throwaway iPad simulator with Bluetooth only (simulators have no Bluetooth, so no peer could connect; simulator deleted after): launch with `RR_TOURNEY=1v1 RR_TOURNEY_BOTS=3` wrote the tournament and three bot entries, and a relaunch resumed the registration (see the task report). No screens yet (Task 6); not run on the lab mesh or hardware.
- **Task 6 (the host's screens: RRNet `HostTournamentViews.swift` (`HostModeSwitch` RAID | PVP TOURNAMENT, `HostTournamentControls` with the 1V1 / 2V2 picker, OPEN REGISTRATION, the entrants with REMOVE and CANCEL TOURNAMENT behind confirmations, `HostTournamentBoardView` the booth display in the detail view), `HostLobbyView` wiring, and the shared host lines `Registration.hostText` / `hostLaunchLine` / `modeLockLine` / `removeTitle` through `TourneyHostRules`):** `:shared:jvmTest` 640 (636 before; 4 `RegistrationTest`), `:shared:macosArm64Test` 623, RRNet `swift test` 335 in 52 suites (unchanged), host builds for macOS and the iOS simulator, player for the iOS simulator. Checked on a throwaway iPad simulator with Bluetooth only (deleted after): the 1v1 and 2v2 boards, REMOVE (count drops, row goes, removal kept after a relaunch), CANCEL (switch enabled again, back to RAID), relaunch resume, and the Raid-table hold line clearing once the bot left. Not checked: landscape on the iPad simulator (the Mac was locked, so it could not be turned), the Mac host at runtime (its Bluetooth could reach the lab devices), a failed CANCEL write, hardware.
- **Task 7 (the iPhone/iPad player's side: TOURNAMENT on the Main screen (`MainMenu`, both platforms, same vectors; Android opens a placeholder until Task 8), RRNet `TournamentClient` (lobby, status, REGISTER / WITHDRAW, a hero change rewrites a live entry keeping its place, CLEAR PLAYERS withdraws before the new player id is used, `RR_TOURNEY=register`), `TournamentLobbyView` (one stacked column in the Arena lobby's style), `TourneyPhoneRules` and the player app's `SharedTourneyPhoneRules` adapter, RRFormat `Tourney.Pick`, and the shared phone words `Registration.phoneText` / `withHero`):** `:shared:jvmTest` 643 (641 before; 2 `RegistrationTest`), `:shared:macosArm64Test` 626, RRNet `swift test` 347 in 55 suites (335 in 52 before; 6 `TourneyPickTests`, 4 `TourneyPendingTests`, 2 `TcpAddressTests`, `MainMenuTests` extended), android/net `MainMenuTest` extended (230 in all); player and host build for macOS and the iOS simulator, Android debug builds. Checked on throwaway iPhone 17 Pro and iPad Pro 13" simulators with Bluetooth only (no peer could connect; deleted after): the Main screen's TOURNAMENT button, the empty lobby in portrait and landscape and on the iPad (one column), back to the Main screen, Raid and Arena lobbies unchanged; the log shows no `subscription failed`, one `tourney: evicted …` per collection and no `[on main]`. Review round 1: new test switches `RR_TCP_LISTEN_LOCAL=1` and `RR_TCP_CONNECT=host:port` give an isolated host + phone on two simulators (each other's only peer, checked in both logs); on them: the lobby card, REGISTER (host "4 registered"), hero change at launch and on the shelf (same row on the host), WITHDRAW (3), REGISTER again, host REMOVE ("The organiser removed your entry. Ask at the booth.", REGISTER off), CANCEL ("This tournament was cancelled." under the empty lobby), a new OPEN (no stale cancelled line), CLEAR PLAYERS (entry withdrawn, host back to 0). Not checked: hardware, the waiting list and needs update on a phone.
- **Task 8 (the Android phone's side, the twin of Task 7: android/net `TournamentClient` (lobby, status, REGISTER / WITHDRAW, pending writes, a hero change rewrites a live entry keeping its place, CLEAR PLAYERS withdraws before the new player id is used), `TourneyPick` / `PendingEntries` / `carries` (twins of RRFormat `Tourney.Pick` / `PendingEntries`, same vectors), `TournamentSwitch` (`--es tourney register|create|solo|join:CODE`, twin of `TourneySwitch.phone`), android/app `TournamentScreens.kt` (one stacked column, Arena background, presence `lobby`), wiring in `RuneRaidApp` / `MainActivity`; the placeholder and `Registration.NOT_READY_LINE` removed):** `:android:net:testDebugUnitTest` 243 (230 before; 3 `TournamentSwitchTest`, 10 `TourneyPickTest`), `:shared:jvmTest` 643 and `:shared:macosArm64Test` 626 unchanged (one assertion removed with the line), all 0 failures; Android debug and minified release build; the host builds for the iOS simulator. First run of the Kotlin `TournamentSync` against real Ditto: an Android emulator connected only over TCP (`10.0.2.2:4040`) to an iPad simulator host (`RR_TRANSPORTS=ble RR_TCP_LISTEN=4040`), each the other's only peer in both logs; the walk (lobby card, REGISTER, hero change, WITHDRAW, REGISTER again, host REMOVE, CANCEL, reopen, `--es tourney register`, a new OPEN with no stale cancelled line, CLEAR PLAYERS) as on Apple, the second half on the minified release APK; logcat: no `subscription failed`, one `tourney: evicted …` per collection per launch, no `observer update failed`. Review round 1: a failed hero-change write no longer retries in a loop (as Swift: retried on the next data or presence change); the lobby attaches when Ditto fails to start too (heading and empty line, as iOS); the join code is trimmed like Swift's `.whitespaces` (new vector on both platforms, android/net 243, RRNet `swift test` 348 in 55 suites); `TournamentSync.write` rethrows cancellation. **`--es tcpConnect` fixed (SF-025):** the kotlin-sdk skill's `TRANSPORTS_DISCOVERED_PEERS` force entry did not connect with LAN off within 37 s (one run, LAN off from start), so `connectTcp` now adds the address to `connect.tcpServers`, and transport changes are serialized (two at once had turned LAN back on, which let the emulator find two unknown LAN peers over mDNS in an aborted run: stopped at once, simulators deleted). Review round 2: `--es transports` / `--es tcpConnect` of the launch intent now apply before `sync.start()` (`DittoService.setLaunchNetwork`, as Swift does in `open`), so a fresh install never runs LAN for a moment; checked on the emulator (both lines before `Ditto 5.2.0 started`, no mDNS, the host its only peer). **Isolation incident (2026-11-27):** an emulator test briefly reached two unknown peers on the LAN over mDNS (two transport changes at once had turned LAN back on); a test tournament and its entries may have reached them. Harmless: no phone lists a tournament without its host present, and the 24 h cutoff evicts them. Cause fixed (serialized transport changes, switches applied before sync starts). Cross-platform, isolated: iPad simulator host, iPhone simulator player (`RR_TCP_CONNECT`) and the emulator (`--es transports ble --es tcpConnect`, Bluetooth-only saved before the first start, no mDNS at all), only these three as peers in all three logs: both phones registered ("4 registered · bracket of 4 ready", "You're in." on both), the iPhone withdrew and both showed "3 registered · 1 more fills a bracket of 4". Simulator deleted, emulator app uninstalled. Not checked: hardware, the waiting list and needs update on a phone, "Pick or make a hero first." on screen.
- **Task 9 (2v2 teams on both phones): CREATE A TEAM, JOIN A TEAM (TEAM CODE field: upper-cased, letters only, at most 4, `Registration.typedCode`), PLAY SOLO, LEAVE TEAM on the Apple and Android lobbies; a waiting team's code large and monospaced with "Give this code to your partner"; the choices come from the shared rule (`PhoneStatus.canPickTeam` / `canPlaySolo`: before registering, and while solo, waiting or demoted; never in a team); a hero change keeps the entry's team code; `RR_TOURNEY` / `--es tourney` `create|solo|join:CODE` now act (join waits up to 10 s for the team to appear). `:shared:jvmTest` 650, `:shared:macosArm64Test` 633, RRNet 348, android net 243 (after review round 1: `nextEntry` keeps the code when given none; the iPhone field filters in UIKit so fast typing and paste land as VTMF; the Android lobby makes room for the keyboard; the field clears after a write).** Isolated run (iPad simulator host `RR_TOURNEY=2v2 RR_TOURNEY_BOTS=warrior+cleric,mage`, iPhone simulator, emulator over TCP only; only these three as peers in every log, no mDNS): iPhone `RR_TOURNEY=create` showed its code; Android typed the bots' code ("That team is already full."), `kha` ("A team code is 4 letters."), `xycd` ("No team with that code."), then the iPhone's code as `jt vf` → "Team: Cara & Pell" on both phones and the host; Android LEAVE TEAM → solo, the iPhone "Waiting for your partner · code JTVF", the host row "Waiting for a partner · JTVF", "1 team ready · 3 solo players", "Solos: 2 Mage · 1 Rogue"; iPhone PLAY SOLO; the reverse (Android creates, the iPhone types `vt mf`) → "Team: Pell & Cara" on both; iPhone WITHDRAW → Android waits again; iPhone relaunched with `RR_TOURNEY=join:vt mf` joined. Simulators deleted, emulator app uninstalled. Not checked: hardware, DEMOTED on a phone (a race), a hero change in a team at runtime, `--es tourney create|solo|join` on Android at runtime.

## Arena synced start, protocol 9 (2026-11-26; branch `pvp-tournament-rules`, uncommitted; Task 4 of `docs/superpowers/plans/2026-11-26-arena-synced-start.md`)

- **Built (hardware result below):** both heroes of a phone-to-phone duel start, and time out, at one agreed moment. The smaller peer key (the clock owner) sends `ArenaStart` once on the Hello exchange (its match clock now + 3 s); the other phone moves its countdown there (`ArenaStartFlow`, shared + Swift twin, over `arenaStartDecision`), waits up to 2.5 s for a clock offset, starts at once when late, falls back to its own countdown (never earlier) with no `ArenaStart`, no offset in time or an implausible moment, and re-decides with each better offset until the hero starts (final-review fix, 2026-11-26: the `no offset` give-up used to start up to ~0.5 s early). Hero start, `liveSince` and the time limit come from that moment; on Swift the time limit and the on-screen match clock now both follow the hero clock (`nowMs - heroStartMs`), as on Android (one clock, `elapsedRealtime`). Log on both phones: `arena start: agreed …, mine …, gap …, via …` (`gap` is 0 by construction with `via at`; it proves the sequence ran, not that the starts coincided: guide 03). `RR_ARENA_DELAY` / `arenaDelay` no longer hold back `ArenaStart`.
- **Protocol 9** on both StreamHubs. Arena phones write `protocol` in their `arenaMatches` players entry; a protocol-9 phone greys out an older creator's match ("needs update") and, meeting one in a match, stays in connecting with "Update Rune Raid on both phones to play". An older phone shows nothing (it can't). Raid: the host ignores another protocol's Hello as before (the phone never gets a Welcome).
- **Balance version 7** (was 6; no number changed): an older phone (protocol 8) reads only a match's `rules`, so with 6 it could join a protocol-9 creator's match and stall it in connecting. With 7 it greys the match out ("needs update"). `Balance.version` feeds only the Arena `rules` join check, the rules banner in the app log and the two simulator report headers (regenerated: only the header changed; `:shared:simulate` 18 of 18); no record, leaderboard or claim code stores it.
- **Every device must be on the protocol-9 build.** An older phone in a Raid gets no Welcome from a protocol-9 host and shows no message (it sits in connecting). In the Arena the newer phone shows "Update Rune Raid on both phones to play" (and, when the refusal comes from the opponent's `ArenaHello`, stops its streams and Pings; Cancel still works); the older phone shows nothing.
- **Ping burst (Task 7, 2026-11-27; on hardware, one open Raid finding):** an Arena hub pings its opponent's `rr_ctrl` every 250 ms for the first 5 s after the stream opens (1 s otherwise; Host/Player hubs and `rr_live` unchanged), so the countdown gets about 12 clock-offset samples instead of 3. Pure rule `pingDue` (`PingCadence`, shared + Swift twin, 7 tests each); guide 03.
  - **Build tested:** the Task 7 tree (device builds 09:28, APK 09:20), installed as an update on the iPad mini (host and player), iPhone 11, Pixel 10, Galaxy S20+ and Pixel 6a; Pixel 6 still locked, not updated. Report: `task-7-hw-report.md` in the plan's workspace.
  - **8 bot duels (7 on default transports: iPhone 11 / Pixel 10 ×4, S20+ / iPhone 11 ×2, S20+ / Pixel 10; 1 on Bluetooth only), all to the time limit:** `via at` on both phones every time, no `via now:…`, same result on both phones every time. The non-owner had 11–12 offset samples before its start (was 2–3).
  - **Start gap:** median about −7 ms (was −4), worst about −52 to −65 ms (was −122). Every own-clock time-out window includes 0 (the earlier −122 was proven at least 44 ms early).
  - **Not gone:** in one duel all 11 of the non-owner's own samples were slow (123–413 ms) while the owner measured 13 ms. The Wi-Fi route's round trip climbs about 35 ms a second and resets every 10–15 s, as it already did at 1 Ping a second, so a countdown that lands on the climb gets correlated slow samples.
  - **Wi-Fi measurement caveat:** today's adb clock correction for the Pixel 10 read 13–38 ms early (impossible negative one-way times), so the wall-clock estimates there are floored at a one-way time of 0.
  - **Bluetooth only:** burst round trips (median 100 / 105 ms) were no worse than the 1 s samples after 5 s (97 / 99 ms), and the round trips did not grow during the burst. On Wi-Fi, a lone Ping is held about 250–300 ms until the next message, so burst samples come in fast/slow pairs; the same hold shows at 1 Ping a second.
  - **RTT CSV:** 17–19 rows per phone in a stream's first 5 s (was 5), 193–200 per duel (was 185–187); a reconnect adds another burst. `tools/latency/summarize.py` runs clean.
  - **Raid (iPad mini host with `LABX`, Pixel 10 and S20+ as bot seats):** State flowed and room 1 was cleared. `dropLive 20:abandon` recovered as before (5 s close, `rr_live` back in 3.6 s). **Open finding:** the host closed the Pixel 10's streams for "silent for 3 s" 7 s after it joined, and later the S20+'s, 39 s after it joined; both reconnected within about 1 s. At the first close both links stalled 3–5 s at the same moment (the S20+ logged 2.9 s round trips), so it looks like a link stall, but that is not proven. The previous build's Raid had no early close. **Rerun (`task-7-raid-report.md`):** 3 more Raids of about 3 minutes on the Task 7 build (same host and seats, no `dropLive`, all into room 2) had 0, 0 and 0 early "silent for" closes on host and phones (no gap over 2 s, worst round trip 1.2 s), so the previous build was not rebuilt; the first run's stall lined up with Ditto adding Bluetooth links to both phones while other Wi-Fi/UDP connects were failing, and the host's ticker and its `rr_live` sends kept running through it, so it reads as a link stall, not Task 7's Ping change (not proven: once in 4 Raids).
  - **Not verified on hardware:** the Raid's early close, cause unknown; reconnect during the countdown; the iPhone in a Raid; the Pixel 6.
- **Checked on the Task 7 build (2026-11-27):** `:shared:jvmTest` 591 tests (584 + 7 `PingCadenceTest`), `:shared:macosArm64Test` 574, `:android:net:testDebugUnitTest` 225, RRNet `swift test` 302 tests in 47 suites, all 0 failures; `:shared:compileKotlinIosSimulatorArm64`, `:android:app:assembleDebug` and the player for the iOS simulator built. **Checked earlier (before Task 7; not re-run on it):** the host for the iOS simulator and the player for macOS; one bot duel between two iOS simulators (one machine clock, so it checks the sequence, not real offsets): both phones logged `gap 0, via at`, both timed out at 180 s with matching results.
- **Hardware (Task 6, 2026-11-26; bot duels, default transports; reports in the plan's workspace `task-6-report.md`, `task-6b-report.md`):**
  - Part 1 tested an **earlier build** (balance 6, before the final-review fixes; 7 duels: iPhone 11 / Pixel 10, Galaxy S20+ / iPhone 11). Part 2 tested the **final build** (balance 7), which is what is installed (8 duels: iPhone 11 / Pixel 10 ×4, S20+ / iPhone 11 ×2, S20+ / Pixel 10 ×2).
  - **Clock owner:** always the smaller peer key (S20+ < iPhone 11 < Pixel 10), whoever created. `via at` on both phones in all 15 duels; one `sent ArenaStart` each; no `via now:…`; both phones always showed the same result.
  - **Start gap, how it was estimated:** the owner starts at its `sent ArenaStart` + 3,000 ms. Log times are corrected to the Mac clock: Android by adb `date`, ±29–44 ms; iPhone by Ditto's own log stamps. A second check uses only each phone's own clock: the `ends:` lines at the time limit bound the gap from both sides.
  - **Earlier build:** the non-owner started early every time: median −42 ms, worst −131 ms. The single-clock bounds prove it early in 3 of its 4 time-limit duels (≤ −15, ≤ −14, ≤ −23 ms).
  - **Final build, Android non-owner:**
    - −39, −8, −17, 0, +6 ms; no single-clock bound shows it early.
    - One outlier: −122 ms (±34), confirmed by the knockout stamp (≥ 44 ms early). There, all three Pings the non-owner sent during the countdown took 253–299 ms (an outbound delay on its own Pings), while the owner measured 12 ms on the same link.
  - **Final build, iPhone non-owner:** +55 and +81 ms by wall clock, but the owner's own clock caps it at ≤ +65 and ≤ +35 ms: that is iPhone log lag and conversion, not a late start.
  - **Verdict:** the early bias is much smaller and usually within the ±35–44 ms measurement error, but not gone. With 1 Ping a second the countdown gets only 2–3 offset samples, so when all of them are slow it can still start about 0.1 s early.
  - **Old against new (part 1):** a phone on protocol 9 greys out an older creator's match ("needs update"), and shows "Update Rune Raid on both phones to play" when it meets an older phone.
  - **`arenaSudden 20` on both, and `arenaDelay 1000` on the non-owner:** same result on both phones, start `via at`.
  - **Raid:** a protocol-9 Raid ran on the iPad mini host with the Pixel 10 and the Galaxy S20+ as bot seats; State flowed to both, and room 1 was cleared.
  - **On the final build:** iPad mini (host and player), iPhone 11, Pixel 10, Galaxy S20+, Pixel 6a. **Not updated:** Pixel 6 (locked).
  - **Not verified on hardware:**
    - Reconnect during the countdown: `RR_DROP_LIVE` acts only on a player-role hub and does nothing in an Arena hub; nothing else could drop a stream from the Mac within 3 s.
    - The iPhone in a Raid: `RR_AUTOPLAY` there saves a "Bot" hero.
    - The "Update…" line clearing on Cancel: it can't be tapped from the Mac.
    - The REMOVE BOT-ONLY RECORDS row's confirm dialog on screen.
- **Lab mesh clean-up (done 2026-11-26):** `RR_REMOVE_BOT_RECORDS=list` on the iPad mini host listed only the test matches: 16 Arena matches (7 `Task6HW`, 8 `Task6bHW`, 1 `Task4Sim`), no raids. `=1` removed all 16 (32 `arenaResults` documents), and `list` afterwards found nothing. The Raid check wrote no run record.

## Bot records clean-up (2026-11-26; branch `pvp-tournament-rules`, uncommitted)

- **Built:** bots no longer appear in lookups, names or MY CODES (Task 1); the rule for "played only by bots" (`BotOnlyRules`, Kotlin only, Task 2: no Swift twin; the Apple host calls the Kotlin rule through the shared framework); the host's `StatsSync.removeRecords` and `BotRecordsCleanup` (count, then delete exactly the counted ids; Task 3); the host's System Configuration → PRIZES → REMOVE BOT-ONLY RECORDS row (count, confirm, result) and the lab switch `RR_REMOVE_BOT_RECORDS=list|1` (Task 4; `list` is a dry run that logs each record). Guide 10 "Removing bot-only records" has what it removes and never removes, and the 7-day limit.
- **Tests:** RRNet `swift test` (incl. `BotRecordsTextTests` for the row, dialog and result texts), `:shared:jvmTest`, `tools/build-all.sh` 12 x PASS.
- **Hardware run (2026-11-26):** on the lab iPad mini host, `list` showed 42 raids played only by bots (of 129 raid records; no Arena match qualified), every player a bot; `RR_REMOVE_BOT_RECORDS=1` then removed exactly those 42 with no failure, and `list` afterwards found nothing. The removal reached the Mac host and a Pixel 10 (87 raid records on each afterwards). The 87 that stay are the raids with at least one person; CLAIM search on the iPad still finds them, including the 2026-11-25 fan-out raid the iPad played as a person. The 42 documents were backed up before the removal (git-ignored, in the plan's workspace). **Not verified on hardware:** the iPhone 11 (unavailable; it gets the removal when it next syncs), the other Android phones, and the row and its dialog on screen (the row is in PRIZES, below the fold of the sheet; it needs a hand on the iPad). Restoring a document from the backup was not tried.
- Plan `docs/superpowers/plans/2026-11-26-bot-records-cleanup.md`.

## PvP Tournament, phases 0–1 (2026-11-25, follow-up 2026-11-26; branch `pvp-tournament-rules`, uncommitted)

- **What:**
  - Spec `docs/superpowers/specs/2026-11-25-pvp-tournament-design.md`; plan `docs/superpowers/plans/2026-11-25-pvp-tournament-phase-0-1.md`; reports `.superpowers/sdd/2026-11-25-pvp-tournament-phase-0-1/`.
  - **Phase 0 (host fan-out):**
    - New host test switch `RR_FANOUT=1`: the host also sends the 10 Hz State on `rr_live` to phones without a seat, and doesn't refuse a phone that finds no seat.
    - Phones now ignore a State until they are seated (both platforms).
    - Measured in `docs/tournament-fanout.md`: 12 phones safe on LAN on simulators (not under combat load); on physical phones with a Mac host, 2 over Bluetooth, 0 over P2P Wi-Fi, 5 over LAN. With the switch on, a phone without a seat also records the run and saves a prize claim code it can never claim (see the fan-out doc).
  - **Phase 1 (rules only, `shared/`):**
    - `tournament/Bracket.kt`: sizes 2–32, the fill, the seeded draw, advancing, the queue.
    - `tournament/Teams.kt`: team codes; the two earliest entries of a code are a team; solos paired to mix classes.
    - `rules/ArenaRoom.kt`: the host-run 1v1 match on one host clock, with the end rules KNOCKOUT, TIME_HP, TIME_DAMAGE, REPLAY and FORFEIT.
    - `ArenaSim.playRoom` / `roomTable`, and a host-run table in `docs/arena-sim.md`.
    - **2026-11-26 (the user's three decisions, task 8):**
      - **Poison is damage:** `ArenaRoom` credits each poison tick to the hero who applied it, in `ArenaRoomResult.damageDealt` and the TIME_DAMAGE tie-break (also two knockouts in one tick).
      - **Tournament-only numbers:** balance.json `tournament`, `Balance.forTournament()`, applied by `ArenaRoom` itself. The phones' Arena and the Raid never read it. *Later on 2026-11-26 the section was emptied (below): host-run matches play today's Arena numbers.*
      - **The parity test is replaced** by an engine check and a Tournament gate. *Both replaced later on 2026-11-26 (below).*
    - **2026-11-26, later (the owner's decision on the synced-start spec's amendment, Task 1b of `docs/superpowers/plans/2026-11-26-arena-synced-start.md`):**
      - **Why:** the simulator's bots cast on the exact millisecond their power fills, which with two heroes in exact phase (the host's one clock) is the millisecond the opponent's weakness glow opens: a ×3 hit no person lands. The six tournament overrides, the 2026-11-25 host-run gap and the ±1000 ms engine check all rested on it (`docs/arena-sim.md`, 2026-11-26 later note).
      - **The `tournament` section is empty** (key and code kept). Both modes play today's Arena numbers.
      - **The balance gates use bots with a 150–450 ms reaction delay** (cast gap 1.5 s ± 500 ms around each bot's own tempo of 1.2–1.8 s, 10 ms steps), 500 per pair: phone-to-phone (heroes 0–30 ms apart) and host-run. On the gates' seeds (offset 1.5e10): phone W .517, M .513, C .519, R .452; host-run W .508, M .519, C .520, R .453. On the report's seeds (offset 0): phone W .50, M .52, C .53, R .45; host-run W .51, M .53, C .52, R .44. The engines within .01. Smallest margins over three seed sets: .040 to 0.40–0.60 (Rogue, host-run), .036 to 0.05 (Rogue).
      - `simulateArena` writes those tables first and keeps the instant-bot tables under History.
    - No app code calls the new rules yet; no Swift twins, documents, messages or screens (phases 2–4); no 2v2 match rules (phase 7).
  - `ArenaHero`, `ArenaRules`, `ArenaWitness` and `RaidRoom` are unchanged. `balance.json` gained only the `tournament` key (2026-11-26; empty since the later decision); every existing value and `version` (6) are unchanged. Docs: guides 05 and 07, the game-rules skill, `docs/arena-sim.md` (notes), the spec (dated 2026-11-26 notes), AGENTS.md (game numbers line).
- **What ran where:**
  - **Phase 0, simulators (earlier run):** the Mac host app and up to 14 iPhone 17 simulators, all over LAN (`RR_TRANSPORTS=lan`): 12 phones stayed safe. A simulator number, not a hardware one.
  - **Phase 0, hardware (2026-11-25):** a **Mac host** with physical phones (an iPhone 11, an iPad mini, a Pixel 10, a Pixel 6a, a Galaxy S20+), `RR_FANOUT=1`, one raid per mode, three minutes per hold. Safe phones per host: **Bluetooth 2, P2P Wi-Fi 0, LAN 5** (5 was all the phones there were, so not a limit; the LAN number has the caveats in `docs/tournament-fanout.md`). "All transports" at once was unsafe from 4 phones (SF-022).
  - **Phase 1 (2026-11-26):** JVM tests and the simulators on the Mac. `./gradlew :shared:jvmTest`: **593 tests, 0 failures**, about 36 s (after the Arena synced start and its final-review fixes, 2026-11-26; no test fails on purpose). `./gradlew :shared:macosArm64Test` (Kotlin/Native): 576 tests, 0 failures (2026-11-27); `:shared:compileKotlinIosSimulatorArm64` and `:shared:compileKotlinMacosArm64` compile.
  - `./gradlew :shared:simulateArena`: the reaction-model tables above; the History section's fixed-beat phone-to-phone table and ±1000 ms engine check are byte-identical to 2026-11-25's (the instant-bot host-run table now shows today's numbers, since the section is empty). `./gradlew :shared:simulate` (Raid): the report is identical apart from its date line (reverted), 18 of 18 gates.
  - `tools/build-all.sh`: on 2026-11-25 11 × PASS and 1 FAIL (the shared tests step, only the parity test that failed on purpose). Rerun on the final tree on 2026-11-26: **12 × PASS**.
  - **Final hardware check (2026-11-26):** the final build installed as an update on an iPad mini (host and player), an iPhone 11, a Pixel 10, a Galaxy S20+ and a Pixel 6a. One Easy Raid run with the **iPad mini as host**, default transports, `RR_FANOUT` off: the iPhone 11 and the Pixel 10 joined by code as bot seats, State flowed to both, the run was won and showed VICTORY on the host and both phones, no crash; the Galaxy S20+, without a seat, was refused ("raid in progress"). Median round trip: iPhone about 14 ms; Pixel 10 about 169 ms, rising to 633 ms late in the run (not explained; worth a look).
- **Not verified on hardware:**
  - The **fan-out measurement with an iPad as the host.** The 2026-11-25 attempt stopped at the iOS permission prompts on a first install, so every fan-out number is from a Mac host. An iPad mini did host one normal run on 2026-11-26 (above), but that is not a fan-out measurement. The spec's open risk (the booth iPad's own limit, and so the spectator cap) stays open; nothing sets a cap yet.
  - A human player in the final run (both seats were bots), and the iPad host on Bluetooth only or P2P only.
  - Anything on the iPhone 14, the iPad Pro, the Galaxy Z Fold5 and the Pixel 10a (not reachable during the run). The Pixel 6 was locked.
  - More than 5 phones on hardware.
  - Phase 1 is pure rules with no device behaviour.
- **Needs the owner (left on devices and in the mesh by the hardware run):**
  - **SF-022** (`docs/skill-findings/SF-022.md`, S2, Missing and Inconsistent) is logged for Ditto: the data-streams and mesh skills give no capacity numbers for Bluetooth, and say the fastest transport is chosen while "all transports" was worse than LAN alone.
  - **Test claim codes** made by `RR_FANOUT` phones without a seat (see `docs/tournament-fanout.md`) were removed on 2026-11-26 from the iPhone 11 (4) and the iPad mini (3) by editing the app's saved settings; heroes and earlier codes were kept. iOS keeps a cached copy of the settings, so each device needed a reboot for the change to show. The Android phones were restored.
  - **The iPad mini** has Local Network and Bluetooth access (it hosted the final run) and is launched with only `RR_HOST_CODE=LABX`.
  - ~~**5 bot raid records** (`runs`) are in the mesh~~ *(resolved 2026-11-26: the host's removal took out all 42 raids played only by bots, these 5 among them; see "Bot records clean-up" above. Left now: the two bot-only Arena records of the `Task4Sim` simulator duel, and whatever the synced-start hardware duel adds; see "Arena synced start" above.)*
- **Decided 2026-11-26** (were open on 2026-11-25):
  - **Host-run Arena balance:** first tournament-only numbers; later the same day, today's Arena numbers in both modes (`tournament` empty), gated with reaction-delay bots (above).
  - **Poison counts in damage dealt**, credited to the poisoner.
- **Open:**
  - **The PvP numbers are balanced for these bots, not for people.** The reaction model is a simple one (one uniform delay each time a bot can cast). Pairs are one-sided and not gated: Mage over Cleric about .91, Rogue over Mage .85–.86, Warrior over Rogue .82–.84, Cleric over Warrior .75–.79. Rogue is the lowest class (.44–.46). A human playtest is owed.
  - ~~The engines still differ at moderate bot timing~~ *(resolved 2026-11-26: only for instant bots; with a reaction delay they agree within about .02 at ±500 ms.)*
  - **Warrior beats Rogue** about .85 phone-to-phone at every instant-bot timing and .82–.84 under the reaction model (card balance).
  - **Today's phone-to-phone balance with instant bots** holds only for the bots' fixed beat (history; under the reaction model it holds, above). With varied timing Warrior rises to .57–.61; Rogue falls to .42 at ±500 ms and .38 at ±750 ms (2026-11-25 table, report seeds; .39–.42 and .36–.38 over the 2026-11-26 seed sets) and to .34–.35 at ±1000 ms (the engine-check timing); at ±250 ms Rogue is .50.
  - **Tournament phones (phases 4–5)** must show card text and HP from `forTournament()`, and the `tournaments` document's `rules` must cover the `tournament` section (`version` is the phones' Arena rules version and was not bumped). *Does not apply while the section is empty; it returns if overrides come back.*
- **Known items for phases 2–4 (from the final review, none blocks phase 1):**
  - `Bracket.draw` gives the same bracket for the same seed only when the team ids come in the same order; sort them first (`Teams.draw` already returns them sorted).
  - `Bracket.matchesBefore` skips an earlier match that is still waiting for a feeder, so the queue position can be too low if results arrive out of order; count every match that isn't done.
  - `Bracket.draw`, `Teams.draw`, `Teams.pairSolos` and the `ArenaRoom` constructor throw on bad input, and an unannotated Kotlin exception ends a Swift app; add `@Throws` or check `Bracket.fill(...).full` first, before the host calls them.
  - A match where both teams go down in one `tick` is reported as `TIME_DAMAGE` or `REPLAY` before the time limit (tests: `ArenaRoomEndTest`); a screen that reads `how` would say "on damage at the time limit". Consider an end value of its own.
  - `Teams.pairSolos` and `Bracket.draw` start the same `SeededRng(seed)`, so the two shuffles are correlated; derive a seed per use (as `CastTiming` does), and the spec wants a third use for each match's arena.
  - `ArenaRoom` computes `startMs + matchMs` in `remainingMs` although `endMs` exists.
  - In the damage tie-break a killing hit counts its full face value (overkill), while a killing poison tick counts only the HP that was left (existing `ArenaHero` behaviour; not changed on 2026-11-26).
  - The Swift host adapter (phase 4) makes the room with the label `fileBalance:` (`ArenaRoom(fileBalance:classIds:startMs:)`), passing the plain `Balance.default`; the room applies the `tournament` section itself.
  - A cast at an opponent's Taunt is not tested because no PvP deck holds Taunt (the reflected-share branch in `ArenaRoom.cast` can't be reached with today's cards).
  - ~~**Open question:** poison is not counted in `damageDealt`~~ *Decided and built 2026-11-26:* `ArenaRoom` counts each poison tick for the hero who applied it; `ArenaHero` is unchanged.
## Android Cocos player UI (2026-12-02, branch `android-cplusplus`)

- The Android CI job, build-all script and setup guide now build the Kotlin-networked Cocos
  player. Its side-by-side ID is `com.ditto.runeraid.player`. The earlier
  `com.ditto.runeraid.cocos.kotlin` experiment on two lab devices had incompatible signatures.
  The new ID installed alongside existing apps. The default APK covers ARM64, ARMv7, x86 and
  x86_64. All 16 shared libraries passed the 16 KB alignment check. All 164 packaged assets
  matched the prior APK byte for byte after moving Android art and fonts to
  `android/player-resources/`. The Compose UI module has been retired. Revision
  `2158818` retains the buildable reference player. All 18 instrumentation tests passed separately
  on Pixel 6a and Pixel 10a. Lab artifacts are in `build/parity/cutover/`.
- Pixel 10 and Pixel 6a completed all three Easy rooms against the physical iPad host using scripted
  card drags with bot mode off. Both the Android and iPad Top Teams screens showed Fern · Rhea
  with 3,764 points.
- On December 3, the physical iPad Pro scanned the Fold5’s prize QR and opened Briar’s unclaimed
  Ditto Office raid. The host now starts camera capture on appearance, resumes after interruptions,
  and displays camera failures in the scan view.
- The physical iPad and an isolated macOS host independently claimed the same prize from the
  three-player Easy raid. The iPad still showed it as unclaimed after the isolated Mac had
  written its claim. Reconnecting the two hosts over LAN displayed CLAIMED TWICE with both
  entries on the iPad.

- The preceding side-by-side Kotlin Ditto build used **Kinbrava Cocos**
  (`com.ditto.runeraid.cocos.kotlin`) and **Kinbrava Mesh** (`com.ditto.runeraid`) both
  launched independently on the physical Pixel 6a and Pixel 10. Their Android UIDs and local
  player stores are separate. Legacy signing certificates are only relevant to the optional
  in-place upgrade. The APK and device results are in `build/parity/side-by-side/`.

- Ordinary launches now show the timed, skippable branded splash and the Cocos Main screen. The
  menu uses the six entries defined by this revision of `MainMenu`. Short landscape windows split
  the brand and scrolling buttons. Resize and fold events redraw against the current surface and
  its safe insets. The spellbook keeps its draft while the window changes size.
- Raid join now shows the branded header, host code, live join status, hero shelf and spellbook
  actions. Short landscape uses independently scrolling host and hero columns. On the Pixel 6a
  emulator, checked opening the spellbook, Back, and launching with a saved hero and join code.
  Compared the empty shelf with the PR's iPhone simulator in both orientations. Captures:
  `build/parity/raid-join-comparison.png`. Routine UI checks use virtual devices until the
  full performance passes. The Pixel Fold AVD retained Raid through cover
  rotation and unfolding; opening the spellbook and using Android Back worked on both displays.
- Physical UI smoke test on Pixel 6, Pixel 3a XL, Galaxy S20+ (SM-G986U, wireless ADB)
  and Pixel Tablet: opened Raid and the spellbook in portrait, rotated with the book open, and
  used Back to reach Raid and Main in landscape. On the tablet, corrected portrait row height
  to match the SwiftUI book and checked selecting a second-row face after rotation.
  All four Android devices completed the offline Arena replay with the same outcome at 28.5 s.
  The iPad Pro 11-inch (M4) host published LABX. Xcode reached the iPhone 13 Pro but lacked
  a current provisioning profile for the player. Local captures are in `build/parity/lab-requested/`.
- Navigation now reaches the Raid and Arena lobbies, hero creation/editing, and initial settings,
  leaderboard and peer views. Create/join and results return are wired to the existing Arena
  session. Once a host welcomes the player, Raid shows its seated lobby, fight, room scoreboard,
  treasure, continue and final results. Card and potion taps and drags, interrupts, heal catches and
  difficulty votes use the existing Kotlin TableClient. The final prize card waits for the synced
  record before revealing the code and QR. System Configuration can start or stop a Raid bot,
  choose its class, skill and table, and edit the event. The one-launch autoplay uses the same bot.
- Device tests publish local table states to the real Cocos scene, rotate the surface, capture
  each phase, and distinguish a pending prize from a QR confirmed by a fixture record. Pixel 6,
  Pixel 3a XL, Galaxy S20+ and Pixel Tablet ran the suite. Cover and inner layouts ran on the API
  35 Pixel Fold emulator. SwiftUI comparisons use the same two heroes and an iPhone simulator.
  Test evidence is in `build/parity/raid-fixtures/` and `build/parity/raid-table/`. Pixel 6a
  emulator touch tests exercised bot settings, launch-only autoplay, and event naming.
- Animated monster sheets use the existing Kotlin MonsterAnimator to choose the clip and frame.
  Cocos draws each cropped pose at its position in the original canvas. The hidden boss's
  wind-up, reduced-motion pose, freeze and thaw were checked using consecutive GL captures;
  per-device timestamps and changed-pixel counts are in `boss-motion/frames.csv` beside the
  screen captures.
- Two full three-room Raids ran against a physical iPad Pro 11-inch (M4). In the first, a Pixel 6
  bot and a manually controlled Pixel Tablet cleric reached the boss and lost. Casting Heal spent
  power and replaced the card, Continue advanced the rooms, and the tablet's prize QR decoded
  after the host record synced. In the second, a landscape Galaxy S20+ and a SwiftUI iPhone
  simulator played together and won with 5,449 points. Closing the S20+'s live stream during
  combat triggered a reconnect in 327 ms while the control stream stayed up. The warrior dealt
  447 damage, continued after both intermediate rooms, and displayed a QR matching the saved claim.
  Captures are local under `build/parity/live-rcqa/`. The iPad was returned to LABX.
- Raid results now use the SwiftUI score columns, seat colors, ready indicators and whole-run
  labels. In short landscape windows, the rankings and prize/continue controls scroll independently.
  On the S20+, scrolling the prize panel left the ranking rows stationary. Confirmed fixture prize
  codes scanned in both orientations, and pending codes stayed hidden. The ready check and
  victory crown were verified on the S20+ in both orientations.
- On the Android victory and room scoreboards, each numeric column now aligns to its right edge.
  A leader's star sits beside the measured number, including thousands separators. The physical
  Pixel 6a and Pixel Tablet verified single-digit leaders, ties and long scores in both orientations.
  On the Fold5 cover, the star left 9 pixels before `1,689` and 8 pixels before `1,234,567`.
  All eleven Raid screen tests passed on the Pixel 10a, including a pixel check for the gap.
  See `build/parity/victory-stars/phone/portrait-victory-stars.jpg` for the before-and-after.
- The Cocos leaderboard opens from Main, Settings, or the launch switch. It shows up to ten
  entries per board with score, rank, portrait and details. On the S20+, the event filter showed
  the correct empty state, All Time showed synced damage, healing and Arena wins, and both routes
  returned to their originating screen. A deterministic ranked dataset checked the ten-row limit,
  event filtering and bot exclusion on the Pixel Fold emulator's cover and inner displays.
  Captures are in `build/parity/leaderboard/`.
- My Codes opens from Settings or the `--es stats codes` launch switch. It follows the selected
  hero's local history and the synced Raid/Arena records. Registered codes support QR expand/hide
  and long-press copy. Pending codes stay hidden. On the physical Pixel Tablet, Rowan's completed
  Raid against the iPad host produced a scannable saved code. Copy and the QR matched the saved
  claim. Fern had empty history; returning to Rowan showed the earlier result. The S20+ passed
  navigation and the synthetic Arena, pending and claimed-twice fixture. The same QR scanned
  on the cover and inner displays of the Pixel Fold emulator. Local captures and the SwiftUI
  empty-state references are in `build/parity/my-codes/`.
- Settings now draws the Network, Player, Event, Prizes, Clear Players, Effects and Extras panels
  in Cocos. Radio selections use the existing Kotlin transport controller on dismissal. On the S20+,
  a Wi-Fi-only draft survived rotation; attempting to turn off the last radio left Wi-Fi enabled.
  Closing applied the choice, and a cold launch restored it. On a physical Pixel Tablet joined to
  LABX, the iPad host card showed live RTT, a changing graph and receive rates through rotation.
  Closing Settings returned to the seated lobby. A confirmed Clear Players returned
  the disposable Fold emulator to hero creation and removed both test heroes and their local
  prize history while preserving event settings. Cancel preserved the data. Settings captures
  are in `build/parity/settings/`.
- The Cocos Presence Viewer draws the live mesh with transport-specific edges, hero portraits,
  host and device pills, search, peer and sync details, and animated focus. It supports peer drag,
  camera pan and pinch zoom. On the physical S20+ the keyboard searched live hosts and pinch
  reached 200%. On the Pixel Tablet a seated hero changed to a device pill after leaving LABX.
  Both orientations were checked against the SwiftUI simulator. The Pixel Fold emulator retained
  the selected peer and query across a cover/inner display change. IME text matched the rendered
  text on both devices. As in the compact iPhone reference, open search results can cover the
  focus banner. Clear the query to reveal it. Captures are in `build/parity/mesh/`.
- TalkBack can focus and activate Cocos controls, including the hero shelf, spellbook, Settings,
  mesh peers, combat cards and targets. The S20+ opened Settings by touch exploration and double-tap,
  then scrolled in landscape. On the Pixel Tablet an accessibility action selected Cleave, targeted
  Adam Fish, landed damage, drew a replacement, and returned to Join after the Raid against the iPad.
  The Pixel Fold emulator verified focus, scroll, selected and disabled controls, and the native
  host-code dialog on the cover and inner displays. Device evidence is in `build/parity/accessibility/`.
- Raid and Arena now use SwiftUI’s 150 ms ease-out for selecting and deselecting cards. The
  bottom edge rises 14 dp and the card grows to 1.06×. Drag releases use the 200 ms spring.
  Raid hand replacements and HP bars, including the Arena opponent’s bar, ease over 200 ms.
  Raid damage uses the attacking monster’s color. The flash fades over 500 ms and the number
  rises 40 dp and fades by 1.2 s. Room results and the next fight appear directly. These timings
  apply with Full effects. Reduced keeps the immediate card pose and simpler hit feedback.
- The iPhone simulator reference measured 147 ms for Raid selection, 145 ms for Arena selection
  and 200 ms for Arena opponent HP. In the Pixel Fold emulator recording the Raid card rose in
  152 ms, a health bar moved in 188 ms, and a released drag reached its original pixel position
  in 225 ms. Both displays passed portrait and landscape Raid checks. The Arena replay reached
  the defeat screen across inner → cover → inner. On first launch with the recorder running,
  the Arena game surface was black through 4.2 s. A process relaunch showed the countdown by 1 s.
- A physical Pixel Tablet warrior cleared all three rooms against the physical iPad host.
  The recording covers selection, a canceled drag, casts, damage, both intermediate results,
  and both room changes. The live run preceded a final cleanup for canceled Arena gestures
  and stale Raid flashes. The tablet then passed the selection/deselection PixelCopy test on
  the final APK. Local recordings and timing data are in `build/parity/combat-motion/` and
  `build/parity/motion/fold/`. The iPad returned to LABX.
- The final Android instrumentation suite passed all seven tests on both the physical Fold5
  and Pixel 10a. The Arena regression checked the resting and selected card bounds across
  a fresh state update, cast on an opponent, and checked the return to the resting bounds.
  The Pixel 3a XL passed Raid’s frame regression. Its Arena accessibility test timed out
  finding the menu, and wireless ADB disconnected during diagnosis. The Pixel 6 stayed at
  the lock screen during its Raid test.
- Arena card taps select attacks and support cards. Target taps and upward flicks submit the cast
  to the shared rules, including when power is low. Rotating during a drag ends the aim. The
  existing 2v2 preview now draws both opponents and the visible party through rotation. A physical
  Pixel Tablet matched the layout of the SwiftUI iPad preview in portrait and landscape. The
  corrected Arena backdrop fills the whole window after rotating. Screenshots and comparisons
  are in `build/parity/arena-claims/`. The SwiftUI 2v2 preview also uses local fixtures.
  All seven instrumentation tests passed on the final Pixel 10 build.
- Arena results show a pending prize until the matching synced record arrives. A live Fold5
  versus Pixel 10 match wrote both results, and the prize on the Pixel 10 scanned. Fixture captures
  on both phones yielded a QR only after confirmation. The same panel handles already-claimed
  and unranked results through the existing My Codes model.
- The opt-in Cocos update preserves the Compose package, launcher, backup settings and local store.
  An offline emulator upgraded a seeded Compose v1 install to Cocos v2 and reopened the original
  launcher with the same two heroes, selected hero, identity, claim history and registered prize.
  The installed UID and all three synced collection counts were preserved. A physical Pixel 6a
  ran the ARMv7 release process and reached the expected Arena defeat at 28.5 s. See
  `android-cocos/tools/check_compose_upgrade.py` and `build/parity/upgrade/`.
- The upgrade APK and app bundle now cover all four Compose ABIs. The Intel 64-bit build
  uses the pinned Android NDK to compile the 17 archives missing from Cocos v4. All 16 ELF
  libraries in the APK passed the 16 KB checks. Bundletool validated the production-ID bundle
  and its generated ABI splits passed the same checks. The ARM64, ARMv7 and 32-bit Intel
  libraries matched the previous release rehearsal byte for byte. Build and split evidence
  is in `build/parity/four-abi/`. A clean download and build passed, as did offline verification.
  A fresh arm64 emulator installed the four-ABI debug update over Compose with the host stopped
  and networking disabled. Both heroes, the selected hero, device identity, package UID and the
  registered prize survived. See `build/parity/four-abi/offline-upgrade/result.txt`.
- An isolated Android 11 x86_64 guest ran the same signed release in both Intel modes. Android
  selected a 64-bit process for x86_64 and a 32-bit process when forced to x86. Both rendered
  the Arena battle and reached the expected defeat at 28.5 s. An ordinary x86_64 launch opened
  Settings and returned to Main using Android Back. The 32-bit launch exceeded the shell's wait
  timeout under software emulation before rendering normally. See `build/parity/x86-runtime/`.
- The four-ABI release ran on a physical Pixel 6a. Settings survived rotation and Back, the Arena
  replay finished at 28.5 s, and the phone cleared the Ditto Office boss with the physical iPad
  host over Wi-Fi. The Pixel 10a opened Settings in portrait before another lab session took
  the phone. The iPad returned to LABX with four open seats. Screenshots and logs are in
  `build/parity/four-abi-lab/`.
- The Pixel 6a and Pixel 10a each completed two 180-second live Arena matches on the release
  build, one per Game Mode, using Auto effects. At 60 Hz, the Pixel 6a sustained 59.94 fps in
  Standard and 59.92 in Performance. The Pixel 10a sustained 60.02 fps in both. Across all four
  runs the 95th-percentile frame interval was 16.71–16.85 ms. Thermal status was normal at the
  beginning and end of each run. The deterministic offline replay also finished at 28.5 s on both.
  Per-device data and measurement details are in `build/parity/sustained-arena/candidate/`.
- The PR's signed SwiftUI player ran on the physical iPhone 13 Pro alongside the Cocos Pixel 6a
  against the physical iPad Pro 11-inch host. Both phone bots cast attacks in the one-room
  Ditto Office Raid. Both phones and the host reported defeat, 0/1 rooms and 1,300 points.
  The host recorded two bot seats and zero prize codes.
- Comparing that run's screenshots exposed missing empty belt slots, unframed cast feedback,
  and differences in cards, hero tiles and defeat results. The Cocos combat panel now grows to
  fill portrait height. The hand shows cost, rules text and target tags. Party and You tiles
  lay out the portrait beside health and power. The belt follows the shared slot count,
  supports selecting duplicate potions by slot, and validates the slot again on drop.
  Defeat displays the pixel skull, room total, score and a compact Leave button.
- In a second Raid, two manually controlled phones and two host bots registered 1,500 points,
  0/1 rooms and two prize codes. On the iPhone 13 Pro, dragging Smite onto the boss dealt
  36 damage. On the Pixel 6a, Flame Brand replaced the card and spent four power; Shield Wall
  targeted the player. On each phone, the result QR matched that hero's new entry in My Codes.
  `build/parity/signed-iphone-raid/combat-comparison.png` pairs combat captures from that run.
- The final Cocos build shows each class's named resource and offers Watch and Leave when a
  hero dies. Watch dismisses the choices while the player follows the remaining party.
  All four Raid device tests passed on the physical Pixel Tablet, including portrait and landscape
  captures of a fallen hero, spectating and defeat. Hardware captures verified ACTION, MANA and
  HOLY LIGHT for the four classes. In a separate test, the tablet received a fixture of a connected
  dead player. Tapping Watch kept the client connected and the party visible. Tapping Leave from
  a fresh death prompt cleared the table and returned to Raid join. The test drove real touchscreen
  events, Cocos controls, navigation and the Kotlin client with synthetic incoming state.
  Captures are in `build/parity/raid-tablet-death-final/` and `build/parity/raid-tablet-death-taps/`.
- The final release also joined a live Raid on the physical Pixel 6a. During 30.47 seconds in
  Standard Game Mode at 60 Hz, SurfaceFlinger presented the Cocos layer at 59.69 fps. The p95
  interval was 16.85 ms, and 9 of 1,819 intervals exceeded 1.5 refresh periods. The live death
  prompt appeared before the party wiped. A later run displayed the mage resource and reconnected
  after a Wi-Fi stream timeout and player relaunch. The iPad host returned to LABX with four seats open.
- Raid now uses a single two-row message frame for warnings, the heal catch and status text.
  It shares Kotlin's message priority with Compose. The countdown, Interrupt and independently
  tappable or swipeable heal meter can coexist without moving the hand or the monster panel.
  Cocos displays the downed, spectator, selected-card and refused-drop messages in the same frame.
  Fresh SwiftUI portrait and landscape captures are under `build/parity/raid-message/apple/`.
  SwiftUI's portrait idle hint adds 22 pt above the monster compared with a single warning in the
  reference fixture. Cocos keeps that height fixed across idle and warning to preserve target positions.
- The Pixel 6a in Standard Game Mode reproduced a still Adam Fish during live combat. Auto used the
  reduced decorative effects tier, which had also pinned the boss to the first idle cell. Auto now
  plays the idle blink and all four ability sprite sheets using the existing Kotlin pose clock.
  An explicit Reduced effects choice keeps the still pose. Freezing an ability holds its wind-up pose.
  A mixed physical Raid with the iPad Pro 11 host and SwiftUI iPhone 13 Pro captured the Android
  chop, held pose and return to idle in `build/parity/raid-panel-phone/pixel6a-karate-chop.gif`.
  The Pixel 6a also captured a natural idle blink. Both phones finished the raid in victory at 4,675 points.
  A Pixel 10a fixture sampled only the boss pixels and verified the idle blink, Karate Chop,
  Always Rock, Vulcan Salute, Executive Recovery, freeze and thaw. The timestamp sent to the Kotlin
  pose clock uses an explicit 64-bit JNI argument on every Android ABI.
- The Cocos Raid screen now lifts and drags the bot's actual card or potion to its live target.
  It draws the same touch indicator as SwiftUI and uses the shared bot's press and release times.
  Standard Game Mode with Auto effects now shows damage and healing numbers rising over their
  targets. Own attack results and hero HP changes use points. Other observed monster HP changes,
  including recovery, use the percentages the host sends. Explicit Reduced holds the numbers still.
- The SwiftUI, Cocos and Compose players now scale and position Adam with the Office backdrop.
  All use the SpriteKit host's composition: a 220-unit canvas centered at (240, 190) in its
  480×360 scene. In the 576×432 source background, the idle sprite extends from y≈77 to y≈332.
  Both Android players place damage and healing beside or above the full set of animation poses.
  Rotation and folding change the crop of the room as a whole. The physical iPhone 14, Pixel 6a,
  Pixel Tablet, and Fold5 (cover, inner portrait and inner landscape) matched the iPad Pro host's
  head and foot positions to within one source pixel. The iPad host, iPhone 14, Cocos Fold5 and
  Compose tablet finished a mixed raid at 6,350 points.
- On the physical iPad Pro 11 host, the Pixel Tablet cleric, Pixel 6a warrior, iPhone 14 mage and
  iPhone 11 rogue defeated Adam twice. The first run reproduced the missing card motion despite
  77 cleric casts and 83 warrior casts. In the corrected 7,175-point run the Pixel 6a recorded Cleave
  crossing its empty hand slot toward Adam, and the tablet recorded cleric card travel in landscape.
  Both the orange −10 over Adam and the green +36 on the warrior rose in successive frames.
  The warrior interrupted Executive Recovery. A separate physical Pixel 10a fixture changed Adam's
  HP from 40% to 56% and captured the green +16% rising over his sprite.
  Recordings and the paired number crops are in `build/parity/adam-casts/`.
- Compared Adam's crossed-arm pose on the Pixel 6a, Pixel Tablet and SwiftUI iPhone 14. The thin
  peach highlight along his left shirt shoulder is present in the shared idle sheet and on both
  platforms. Cocos had uniformly darkened the Office wall and floor. Raid backdrops now retain
  their original colors above the midpoint and shade the floor to 55% black like SwiftUI.
  All 299 sampled shoulder pixels on the Pixel 6a retained their RGB values across the lighting
  change. The fixed-pose comparison is in `build/parity/adam-line/shoulder-comparison.png`.
- The Cocos Raid HUD shows the pixel crown and BOSS tag, the monster-colored HP border, weakness,
  freeze, poison, mark and defeat. The 1.4× boss width in mixed monster rows follows SwiftUI.
  Shields sit on hero portraits. The local hero has protection chips, teammates have guard/taunt
  icons, and the charge target carries TARGET! until the target changes or goes down. The bot tag
  stays next to the hero's name. Semantic descriptions include the same states.
- Verified on the physical Pixel 6a and Pixel Tablet in both orientations; all eight Raid screen
  instrumentation tests passed on the Pixel 10a. Six Pixel Fold emulator layouts covered both
  displays and narrow covers. At 320dp a long boss name can use two lines to remain legible.
  The Fold5 lock screen prevented a physical badge check during this pass. Visual evidence is in
  `build/parity/combat-badges/` and `build/parity/badges-fold/boss-fold-four-layouts.jpg`.
- Wide Raid fights now place the room header above the monsters and anchor the hand and You card
  to the bottom of the right column. Short windows place the belt beside You. Taller windows stack
  the belt above You and arrange teammates two per row. Changing party size, dying or choosing Watch
  preserves the footer. The room clock advances between snapshots; five room-title taps or one BOT
  tap open System Configuration.
- The physical Pixel 6a and SwiftUI iPhone 14 displayed the same Always Rock warning at 1.8 s.
  Both and the Pixel Tablet finished the Adam fight on the iPad Pro 11-inch host at 7,675 points.
  The Pixel 6a and tablet also passed cross-column drops, both Settings shortcuts, Interrupt, Catch,
  Watch and rotation. All eight Raid screen tests passed on Pixel 10a. The Pixel Fold emulator
  covered unfolding, refolding and narrow-cover portrait behavior. The physical Fold5 was locked.
  See `build/parity/short-landscape/apple/physical-landscape.png` and
  `build/parity/short-fight-fold/candidate-fold-four-layouts.jpg`.
- The Raid hand draws each card at display resolution with cropped artwork, its element's name
  banner, Pixelify rules text and an overlaid cost gem and tag. Below the card's cost the whole
  face uses 25% saturation and 55% opacity, and TalkBack includes “not enough power.” The card
  remains selectable and draggable while the hero is up. The You meter and hand advance together
  from the host's last power reading and refill rate. Between rooms the display holds that reading.
- The Pixel 6a and Pixel Tablet verified zero, mixed and full power in portrait and landscape,
  including a return to full color without another room snapshot. All nine Raid screen tests
  passed on the physical Pixel 10a, including a pixel-color and accessibility regression.
  The SwiftUI iPhone 14 comparison captured two 3-cost cards changing together as mana fell
  from 3 to 2. On the Pixel Fold emulator the card faces and hit targets survived unfolding,
  refolding and going Home and back. The 320dp, 344dp and standard covers showed all four cost
  gems. The Fold5 was locked during that pass; its later hardware check is recorded below. Captures are under `build/parity/low-power/`,
  including `pixel6a-power-threshold.jpg` and `apple/pows/iphone14-2-to-3-mana.png`.
- The final release defeated Adam for 6,250 points with a physical iPad Pro host, SwiftUI iPhone
  14, Cocos Pixel 6a and Pixel Tablet. In an 18.8-second combat sample the Pixel 6a in Standard
  mode averaged 60.03 fps (p95 frame interval 16.83 ms). The tablet in Performance mode averaged
  60.01 fps over 18.7 seconds (p95 16.69 ms).
- Raid cards now show the elemental color around their silhouette when a living monster has the
  matching active weakness. A frozen primary monster gives physical attacks an ice glow. Selecting
  or dragging the card, or the bot pressing it, takes precedence with a broader gold glow. When the
  press ends, the current hint returns. The shadow includes the cost gem and tag and remains
  visible behind a translucent low-power card. SwiftUI rendering references and device captures
  are under `build/parity/raid-hand-glow/`.
- The unlocked physical Galaxy Z Fold5 verified low power and the new shadows on its 904×2316
  cover and 1812×2176 inner display. Android's posture override switched the real active panel
  during a fight; the hinge sensor stayed open. The cover retains portrait during combat. Inner
  portrait and landscape, low-power refill, native drags, refolding and all four cost gems passed.
  A cover screenshot exposed a cropped gold edge on the leftmost card. The scroll viewport now
  extends into the side padding while the cards keep their touch bounds. See
  `fold/gutter-cover-glow-states.jpg` in the same evidence directory.
- The Pixel 6a and Pixel Tablet verified all five elemental colors, shatter and gold selection
  in portrait and landscape. Comparisons with the compiled SwiftUI card showed a small difference
  in the fade at the outer edge. At 12 dp from the selected card, the Pixel 6a's measured gold
  opacity was 0.14 and SwiftUI measured 0.11 at 12 pt. All ten Raid screen tests passed on Pixel 10a.
- The physical iPhone 14, Galaxy Z Fold5, Pixel 6a and Pixel Tablet defeated Adam on the iPad
  host at 6,900 points. During 25.9 seconds of combat the Fold5 inner display presented 120.01 fps
  (p95 interval 8.33 ms). The Pixel 6a and Pixel Tablet each averaged about 60 fps in 19-second
  combat samples. Results and recordings are under `build/parity/raid-hand-glow/`.
- Arena and Raid now share the Cocos card face. Arena caches the visible faces across duel updates.
  The primary opponent's active weakness colors matching cards. Tapping or dragging overrides that
  hint with gold. Low power desaturates and dims the entire face, including the gem and artwork.
  A tap selection stays armed when a different card is dragged to cast. Resizing during a drag ends aim.
  Each card exposes a single TalkBack target with its name, cost, rules and low-power status.
- The physical Pixel 6a and Pixel Tablet verified power thresholds, weakness changes and casts in
  portrait and landscape. The Galaxy Z Fold5 verified them on its cover and inner displays and
  canceled active aims without casting during Android posture changes. The physical SwiftUI iPhone
  14 showed Poison Dagger resting, selected, low on power and dragged. Captures are in
  `build/parity/arena-hand/`. Both accessibility tests and all eleven Raid screen tests passed
  on the Pixel 10a.
- The Arena lobby now shares the Raid hero shelf. Saved heroes show their portrait, class, name
  and selection marker. Tapping a hero animates the selection in place over 150 ms. Holding a hero
  opens their spellbook. The shelf centers the selected hero on entry and retains its position
  when nearby matches change. Match invitations show the creator, class, portrait, match ID and
  compatibility below the create buttons. As in SwiftUI, creating a live 2v2 match is unavailable.
- The Galaxy Z Fold5 kept the selected hero across both displays in portrait and landscape. A
  120 fps recording of a tap showed the selection fade reaching 98% in about 142 ms. From the
  nearby match list, the Fold5 joined a physical SwiftUI iPhone 14. Both devices showed Rhea
  winning the Sky Bridge duel at 300/300 HP with Briar at 0/250. All three accessibility tests
  and eleven Raid screen tests passed on the Pixel 10 and 10a. The Pixel 10 also passed the mesh
  screen test. The Pixel 6a exposed a short-landscape touch bug. Vertical drags starting on
  a hero or a create button now reach the nearby matches. On the fixed build the Fold5 scrolled to
  a second iPhone invitation in cover landscape and cast attacks in the Mushroom Grove duel.
  Both devices reported Rhea at 208/300 HP and Briar at 0/250. The Fold5 and iPhone also completed
  a four-seat Office raid on the physical iPad Pro. Adam defeated the party at 5,425 points.
  Screenshots and recordings are in `build/parity/arena-shelf/`.
- Five taps within a rolling three seconds now open System Configuration from the Kinbrava
  Mesh logo in either lobby, the seated Raid header, and the active Arena match header. The Raid
  fight room title uses the same timing. On the physical SwiftUI iPhone 14, taps one through five
  spanning 3.201 seconds kept the seated lobby open. Tap six opened settings when taps two
  through six spanned 2.249 seconds. Android exposes the logo as one TalkBack target.
- Close and Android Back return to the originating lobby or current match phase. The Pixel 10
  and 10a passed all four accessibility tests and eleven Raid tests. The Arena test opens settings
  from a waiting match, advances the match while settings is open, then returns and casts a card.
  The Pixel 10 also passed the mesh screen test. On the Pixel 6a, Back restored the partly entered
  host code and the exact horizontal bounds of three browsed hero cards. During a four-player
  Office raid, the physical Fold5 and SwiftUI iPhone 14 each opened settings from the boss room
  title, returned to combat and defeated Adam on the iPad Pro host for 6,775 points.
  The Pixel Tablet kept Arena invitation HHHN open through Close and Back. The Pixel 6a joined
  while Settings was open, and the tablet showed the opponent’s live connection there.
  Device captures are in `build/parity/lobby-shortcut/`.
- The Cocos System Configuration sheet slides over the current lobby or match. Compact portrait
  places the grabber below Android’s mandatory gesture inset. Compact landscape fills the window.
  A large window shows a centered form up to 580 × 660 dp, measured on the SwiftUI iPad Pro.
  The list scrolls independently. A short pull restores the form. Releasing a long pull saves
  the settings through the same path as Close and Android Back. TalkBack focus stays in the sheet.
  The Fold5 cover recorded a 480 ms opening slide at 120 Hz. The SwiftUI iPad recording measured
  483 ms. A physical Fold5 and Pixel 6a both exposed a conflict between the original grabber
  position and Android's mandatory system gestures. The Galaxy S20+ also passed the regression
  that swipes through the OS input dispatcher. A release launch with system animations disabled
  returned from the sheet to Main. The Pixel 6a and Pixel Tablet retained the selected hero and edited event
  name after swipe dismissal in both orientations. The Pixel 10 and 10a each passed the five
  accessibility tests and eleven Raid tests. Captures are in `build/parity/settings-sheet/`.
- System Configuration now uses the shaped Pixelify Sans Bold title and Regular SDK version on
  the same baseline. The portrait title measured 245.3 dp on Pixel 6a and 245.0 dp on Pixel Tablet,
  compared with 245.7 pt on the SwiftUI iPhone. On the Fold5 cover the two labels fit with a
  9.9 dp gap. At large text sizes a narrow window can place the version on a second row.
  Screenshots and typography regression results are in `build/parity/settings-title/`.
- Live Arena snapshots now redraw the board beneath System Configuration. On the physical
  Pixel Tablet, a screenshot regression samples both sides of the open sheet as an opponent
  joins. It failed against the previous APK and passed against the fix. Closing the sheet then
  exposed the live hand and the test cast Backstab through the same match driver. Results are
  in `build/parity/arena-backdrop/`.
- A physical SwiftUI iPhone 14 joined separate Arena matches advertised by a Fold5 and a Pixel
  Tablet while each Android player had System Configuration open. The board redrew behind the
  sheet on both. The Fold5 kept the sheet on its cover and rotated inner display, and the tablet
  kept it through rotation. After Back, each Android player cast Backstab on Rhea. Both peers
  showed 14 damage and 286/300 HP. Each Android player reached Defeat and the iPhone reached
  Victory. Screenshots and the tablet recording are in `build/parity/arena-peer-sheet/`.
- Rehearsed the Compose v1 → Cocos v2 upgrade again on a disposable arm64 emulator. A human
  Compose hero played a raid against an iPad simulator, received a registered prize, and selected
  Reduced effects in Settings. With networking disabled, installing the candidate over Compose
  retained both heroes, selection, identity, Android UID, saved settings and the same visible
  prize. This used matching debug signatures and the rehearsal package ID. The checker now
  compares optional event, effects, bot and last-join settings for older installs as well.
- The primary Arena opponent's red HP gauge now animates on its own Cocos draw node. Its
  previous gold damage trail remained visible after the red fill settled. In a physical
  Pixel Tablet versus iPhone 14 match, the updated gauge showed just the moving red fill.
  Sampling the middle 80% of the visible width change gave 134 ms on the tablet and 125 ms
  in the SwiftUI iPhone simulator recording. These are single hits with different damage
  amounts. The recordings and sampled frames are in `build/parity/production-motion/`.
- Checked release APK updates under the real `com.ditto.runeraid` ID on a disposable emulator.
  The Mac-signed Compose and Cocos releases retained the UID, two heroes and Reduced effects
  offline. APKs copied from the lab show two earlier signing certificates. The Pixel 6, 6a,
  10, 10a and Fold5 share one, and the Pixel Tablet and S20+ share the other. Android rejected
  the Mac-signed update over a copy from each group. Preserving the installed player data
  during a rollout requires signing for the corresponding group. The SM-X400 and A51 had no
  installation under that ID at inspection. All tests used copies of the distributed APKs.
- Xcode signed the player and host with the lab team's development credentials. The full build
  script passed all 12 steps, including iOS hardware and macOS builds. All 18 Raid balance gates
  passed. The separate Cocos four-ABI Kotlin Ditto release passed APK and ELF 16 KB alignment
  checks. Cross-platform captures and logs are local under `build/parity/signed-iphone-raid/`.
- Menu captures in `build/parity/` compare a SwiftUI iPhone simulator build of the PR with physical
  Android phones in portrait and landscape. The Pixel 3a XL, Galaxy A51, Pixel 6a and Pixel 10a
  displayed the menu; the Galaxy Z Fold5 displayed it on cover and inner screens. On the Pixel 10a,
  tested opening Arena and the spellbook, rotating
  while the book was open, and using system Back twice to return to the Main screen.
- The Galaxy A51 (SM-A515U) and Galaxy S20+ ran the current Cocos release on Android 13.
  Both completed the Arena replay at 28.5 seconds with the expected 0/250 versus 30/300 HP.
  Both passed Arena selection and casting. The A51 exposed a cold-start race in the Adam
  recovery test. Waiting for the native menu before publishing its Office fixture passed on
  cold starts in both A51 orientations, on the Pixel 10a and on the Galaxy Z Fold5.
  Both Samsung phones won a 7,225-point Office raid with an iPhone 14 and iPad Pro host.
  The A51 averaged 59.72 fps over
  17.87 seconds in portrait and 59.83 fps over 17.68 seconds in landscape. The S20+ averaged
  60.18 fps over 14.72 seconds in landscape. The 95th-percentile frame intervals were 16.84,
  16.85 and 16.70 ms respectively. Logs and screenshots are in `build/parity/samsung-check/`.
- On the SM-X400 (Android 17), tapping Arena on the cold-launch menu opened the lobby. The
  signed release completed the reference Arena replay at 28.5 seconds in portrait and landscape.
  Touch and accessibility checks covered card selection, targeted casts and canceling a drag on
  rotation. Adam’s rising +16% heal cleared his sprite in both orientations. Measured against
  the original Office backdrop, his head and soles matched the iPad host within one source pixel.
  The tablet and SwiftUI iPhone 14 won a 7,500-point raid on the iPad Pro host. During 16.7-second
  combat samples the tablet presented 89.56 fps in each orientation. The 95th-percentile frame
  interval was 11.37 ms in portrait and 11.35 ms in landscape. Screenshots, frame timestamps
  and test results are in `build/parity/samsung-check/x400/`.
- Three short portrait runs of the signed `kotlinDitto` release with the deterministic Arena replay
  and full effects sampled SurfaceFlinger presentation times for about four seconds of live replay
  per run. FPS ranges: Pixel 3a XL 56.7–58.5, SM-A515U 59.1–59.6, Pixel 6a 59.7, Pixel 10a 60.0.
  One Pixel 3a XL run reached 33.27 ms at p95. These short samples cover the offline replay.
  Per-run values are in `build/parity/offline-arena-release.csv`.
- The installed physical iPhone 14 has an additional Tournament menu entry absent from the checked-out
  SwiftUI and shared sources. Tournament is separate work. PR #6 is the agreed parity reference. The `cppDitto` build requires its pinned SDK artifacts.

## Android Cocos2d-x/C++ POC (2026-11-25, branch `android-cplusplus`)

- **Scope:** the target is Android running C++. C++ interoperates with the unchanged Kotlin Android
  player; Swift/SpriteKit is only the visual and behavioral reference. There is no C++↔Swift gate,
  no Apple code change, and no Apple-device requirement. Production Android remains unchanged apart
  from the existing inert `rogue_mage_v1` replay hook.
- **Passed:** Task 2 document interoperability and Task 3 thin protocol-8 C++↔Kotlin Arena matches on
  the physical Pixel Tablet and Galaxy Z Fold5, with C++ in both peer-key roles (`CP1E` lower/connect,
  `CP1G` higher/accept). C++ carries opaque Wire `Envelope` bytes only; Kotlin/`shared` owns all game,
  HLC, witness, ending, and record rules. Both sides derived identical death stamps and complementary
  outcomes and wrote exactly one non-claimable result per hero, with no claims. Final Task 3 POC APK
  SHA-256: `d2572333f90809fbf365d83264b2ec431a87039fc112b20ac6141410f5af273a`.
- **Recovery passed:** clean lower-key reconnect `RC7C` and ungraceful higher-key disappearance `RU7A`
  passed on the physical Pixel Tablet C++ POC and unchanged Fold5 Kotlin app. Both retained one
  `rr_ctrl`, reopened `rr_live` once with two active streams, and wrote exactly two complementary
  confirmed results with no claims. `RU7A` observed 44 stale messages and one stale close rejected by
  generation. Recovery POC APK SHA-256:
  `9f9c1afd8d4a6952114a0de3f5af5f38ffbd1e22c80f8f92f7e89d70b10f367a`.
- **Stages 3, 4 & Stage 5 (Pixel 10a + Pixel Tablet) complete (2026-11-26/27):**
  - **Stage 3/4:** persisted emoji/non-ASCII identity and event/bot prefs, 3-peer forced TCP relay (`RFCW90F7G4B`→`192.168.0.16:4040`→`5C091JEA328801` across `runs`, `arenaResults`, `claims`), shared `Leaderboard.arenaWins` with bot exclusion, `ends.<playerId>` fallback (`FBC1`, `FBK1`), crossing double-KO (`DK01`, `DK02`), 2 s / 10 s `dqlDelay` fault injection (`DQ02`, `DQ10`), 180 s timeout (`T180`), `rr_live` conflation (`WVND`), `rr_ctrl` overflow recovery (`CRUC`), refused duplicate streams (`streamRaceTest`), host ASAN/UBSAN (`callbacks=3`), and a 20-match / 53-stream-cycle mixed-SDK soak (`20/20 PASS`, `pidSame=yes`, `+27.1 MB` PSS) all passed.
  - **Stage 5 (pooled release, Pixel 10a + Pixel Tablet + Galaxy Z Fold5):** `ArenaShellScene.cpp` pooling + `AppDelegate.cpp` `isCocosDirectorReady()` guard. On Pixel 10a `standard/full`, Cocos (Arms B/C) hits `60.0–60.1 fps` / `0.00%` SF jank / `0` App Deadline Missed (`1199/1199` On-time Present) vs Arm A `2.25%` gfxinfo jank / `6` App Deadline Missed / `3` Dropped Frames. Live `transports=lan` Pixel 10a ↔ Pixel Tablet: Arm C `58.4–59.5 fps`, `0.04–0.12%` SF jank, `1198/1199` On-time Present (`0` App Deadline Missed, `0` Dropped Frames), RTT p50/p95 `16–17 / 21–29 ms` (vs Arm A `13–15 / 20–75 ms`, `6` App Deadline Missed), `CALLBACK_TO_PUBLISH` p50 `4.42–4.73 ms`. On **Galaxy Z Fold5 (`RFCW90F7G4B`)** post-pool: Inner (`1812x2176`, `120 Hz`) & Cover (`904x2316`, `120 Hz`) both hit `119.7–119.8 fps` / `0.03%–0.07%` SF jank; Perfetto 20 s Fold5 Inner cut Arm C `onDrawFrame` `p90/p99` from `15.51 / 19.88 ms` to `6.26 / 7.73 ms` (`-59.6% / -61.1%`, under `8.33 ms`) and `GLThread` CPU `-21.4%`; live 120 Hz `transports=lan` Fold5 ↔ Pixel Tablet hit `120.0 fps` / `0.02%` SF jank (`REXU`, Arm C, `RTT p50/p95 = 13/28 ms`) and `120.0 fps` / `0.00%` SF jank (`VHYT`, Arm B, `RTT p50/p95 = 13/22 ms`). User visually approved the parity sheets (`build/ditto-cpp-replay/visual-approval/`). Device HWASAN (`UDYC`) passed with `0` errors/tombstones, and a 30-min `effects=full` / `standard` soak (`1823 s`) completed 8 cold restarts + 66 continuous `onNewIntent` cycles (`0` crashes, `0` new tombstones, `60.0 fps` / `0.00%` SF jank, `+38.0 MB` PSS).
  - **Stage 2 enhanced-animation workload (measured separately, 2026-11-27):** Implemented behind `CocosEffectsChoice`/`CocosGameMode`, `CocosEventBuffer` (16-entry / 2500 ms `seq` ring), `KotlinEventTracker`, and an interruptible `fxRoot` layer in `ArenaShellScene.cpp` with unchanged shared gameplay timing. Signed 16 KB release baselines (`build/ditto-cpp-perf/stage2-enhanced/` & `s20plus-stage2/`) hold `60.0 fps` / `0.00%–0.13%` SF jank on Pixel 10a, `59.1–60.1 fps` / `0.06%–0.27%` on Pixel Tablet, `119.6–119.8 fps` / `0.03%–0.07%` on Fold5 inner/cover, and `60.1 fps` / `0.06%` on **Galaxy S20+** (`SM-G986U`, Android 13 / API 33, `1.40%–1.86%` HWUI jank on Arm A; `GameManager` `UNSUPPORTED` uses `--es effects full`). 20 s Perfetto `std-full` traces report `1,199/1,199` On-time Present (`0` App Deadline Missed) on Pixel 10a, `2,393` `onDrawFrame` calls (`119.7 fps`) on Fold5 inner, and `1,195` `onDrawFrame` calls / `1,204/1,204` SF `On-time Present` on Galaxy S20+. Live `effects=full` matches completed across Pixel 10a Arm C (`YWHP`, `KWYK`, `CERJ`), Fold5 Arm C (`JTAC`), Fold5 Arm B (`ADFW`), Galaxy S20+ Arm C over `P2PWiFi` (`VHAH`: `WIN`, `replayVerified=true`, `RTT p50/p95/p99 = 46/109/199 ms`, `0` crashes/tombstones), plus interactive tap-lift/drag/target-ring verification (`HCTD`).
  - **Clean Maven consumer streams (`003`, 2026-11-27):** Exact unchanged consumer APK (`f007a90c...`) passed reliable Tablet↔Pixel 10a (`5 × 4096 B`), unreliable Tablet↔Pixel 10a (`5 × 1024 B`, `max_send_size=1410`), and reliable Tablet↔Fold5 (`5 × 4096 B`); `003` marked resolved (transient 2026-11-25 network/environment event).
  - **POC Go/No-Go Recommendation (Deliverable 7):** See `docs/ditto-cpp-datastreams/poc-recommendation.md` (Conditional GO on Cocos + C++ Ditto `Arm C` with `Arm B` control retained until `002` 16 KB alignment lands upstream).
  - **Deferred / not verified on hardware:** low-end Pixel 6/6a (not attached). Details: `docs/ditto-cpp-datastreams/next-tasks.md` and `stage1b-android-build.md`.

## Player Main screen and mode lobbies (2026-11-24, branch `new-main-screen`)

- **Main screen (both player apps):** after the splash, a centred column over a backdrop: Kinbrava Mesh wordmark, emblem, six buttons with pixel art (DEMO, RAID W/HOST, ARENA PVP, LEADERBOARDS, SETTINGS, PRESENCE VIEWER), the device code and the Ditto credit. DEMO does nothing yet; LEADERBOARDS opens the existing leaderboard. Rules and text are twins (`MainMenu`, tested on both).
- **Lobbies:** the RAID / ARENA tiles are gone. Raid join screen: back arrow, brand, "RAID · WITH A HOST", the host card (CODE + JOIN), the hero shelf. Arena lobby: brand, "ARENA PVP · NO HOST", the hero shelf, CREATE A 1V1 MATCH, CREATE A 2V2 MATCH (shown, does nothing: 2v2 isn't built), open matches. The cog and the mesh-graph icon are gone from the lobbies and the fight header; Settings and the Presence Viewer open from the Main screen only (the 5-tap shortcut and the BOT badge still open Settings).
- **Launch:** a remembered join code no longer joins by itself (the phone opens on the Main screen); `RR_JOIN_CODE` / `--es joinCode`, the Arena switches and a saved bot still go straight to play.
- **After play:** LEAVE (Raid lobby, results) lands on the Raid join screen, "Back to the lobby" on the Arena lobby; each has the back arrow to the Main screen (the Raid one also while a join is still looking or connecting).
- **Art (PixelLab, 5 generations, 2026-11-24):** `art/icons` `menu_demo` (spellbook) and `menu_leaderboards` (trophy), and the backdrop `art/menu` (a moonlit fantasy castle, `background_menu.png`; third try: the first had teal "mesh" beams the user asked to drop, the second stray light rays), installed in both apps.
- **Checked:** `tools/build-all.sh` 12/12 PASS; RRFormat `MainMenuTests`, android/net `MainMenuTest`. A raid on a Mac host with a physical Pixel 10a and the iPhone 18 Pro simulator as bots (Easy, won in 3:12), then both as humans: LEAVE on VICTORY → Raid join screen → back → Main screen. Pixel 10a: Arena match created, Cancel → Arena lobby → back → Main screen.
- **Not verified:** a full Arena duel and "Back to the lobby" after it (needs two physical phones); the iPad host, iPhone 14, Fold5 and the other lab devices (not attached); `:shared:simulate` not run (no rules changed).

## Launch splash (2026-11-23, branch `start-screen`)

- **What:** every cold launch of the host, the Apple player and the Android player opens on a Kinbrava Mesh splash (wordmark, emblem, "Powered by", Ditto logo; navy-to-black glow), ~2.8 s, tap to skip. One splash: the iOS launch screen and the Android 12+ system splash are plain black and lead into it. Details: guide 06, "Launch splash". Skip switch: `RR_SPLASH=0` / `--ez splash false`.
- **Verified on hardware:** iPad Pro host and iPhone 11 player (iPhone 14 wasn't connected); Pixel 10, Pixel Tablet, Galaxy Z Fold5 inner screen and S20+ (Android 13) splash screenshots; a Pixel 10 cold-launch recording shows black, then the splash, then the menu (no second splash); tap-to-skip and no replay on rotation (Pixel 10). Installed on every Android lab device. Not run: a raid on the new build.

## PvP equal attack decks (2026-11-23)

- **What:** every class has exactly 4 attacks in the PvP Arena, through a per-class `arenaDeck` in `balance/balance.json` (replaces `arenaCard`; Raid decks unchanged). Taunt is out of every PvP deck. New Arena-only cards: Shield Bash (108), Judgment (407), Scorch (209), Mana Shield (208), with approved PixelLab art installed in both apps. Siphon is 17 damage; Mage Arena HP 300; Mage weaknesses poison + ice, Rogue fire + ice (every class has a weakness another class can hit). `Balance.validate()` rejects a file with an unequal attack count. Fix wave: Shield Bash is cost 1, 8 physical; balance version 5 is the Arena rules version, written as `rules` in each `arenaMatches` document, and the lobby shows a match from another version as "needs update" (not joinable; auto-join skips it). Small fixes (2026-11-23): the Arena auto-play bot and `ArenaSim` share `ArenaBot` with a "stale card" rule (an attack held for 5 of its casts is played at 6+ power), so Shield Bash and Radiant Mark get cast; Rogue Arena HP 270 → 250 keeps every class 0.40–0.60; balance version 6.
- **Balance:** new `./gradlew :shared:simulateArena` (bot-vs-bot 1v1) writes `docs/arena-sim.md`; win rates Warrior .50, Mage .50, Cleric .55, Rogue .45 (target 0.40-0.60). Plan: `docs/superpowers/plans/2026-11-23-pvp-equal-attack-decks.md`; reports: `.superpowers/sdd/2026-11-23-pvp-equal-attack-decks/`.
- **Docs:** game design (Arena mode), guides 02, 05 and 06, the game-rules and build-and-test skills, AGENTS.md.
- **Verified:** see `.superpowers/sdd/2026-11-23-pvp-equal-attack-decks/task-3-report.md` (mock-2v2 hands on a physical Android phone and an iOS simulator). The Android-vs-iOS match on the physical lab devices is not yet run.

## Kinbrava Mesh branding (2026-11-23)

Approved artwork is installed into Apple host/player and Android. Native menu titles and Ditto credit use the approved art; app display names use Kinbrava Mesh. Apple uses the layered Icon Composer file, Android adaptive + monochrome icons. The six-button starting screen remains a design preview; existing navigation is retained. Validation: all 12 builds/checks and 18 balance gates pass; physical iPad + iPhone 14 + Pixel 10a + Fold5 raid won with all three rooms cleared. See [branding integration and validation](kinbrava-branding.md).

## Android fight performance: Game Mode support and cheap frames (2026-11-22)

- **What:**
  - The Android app is a game (Game Mode). Full effects in performance mode, reduced effects otherwise; System Configuration shows the mode and has an Auto/Full/Reduced override.
  - The fight redraws only what changes: per-State reads, no fight-wide recomposition at 20 Hz (the FightClock still ticks every 50 ms, read only in draw and layout), cached chrome and cards, property-only motion, Adam's loop sleeping between poses.
  - Spec: `docs/superpowers/specs/2026-11-22-android-fight-performance-design.md`. Plan: `docs/superpowers/plans/2026-11-22-android-fight-performance.md`. Reports: `.superpowers/sdd/2026-11-22-android-fight-performance/`. Tools and full tables: `tools/perf/`, guide 02 §Android animation performance. iOS unchanged.
- **Before → after** (Fold5 inner, 120 Hz, thermal 0, release, untraced median of 3 × 30 s; janky %):

  | Mode (effects) | Idle | Real play |
  | --- | --- | --- |
  | performance (full) | 15.2 → **4.4** | 5.3 → **1.6** |
  | standard (reduced) | 31.7 → **7.6–10.4** (red) | 12.2 → **3.7** |

  - Cover, real play: 1.2 % (performance) and 3.4 % (standard). Bot mode: 0.6 %.
  - Draw ops per frame: about 102 → 33–42. No saveLayer in every frame.
  - Still red:
    - G3 p99: 5.5–7.2 ms against 4.
    - G4: 3.0–4.2 ms against 3.0. Over in standard idle (4.16), bot mode (3.64), standard play (3.17) and performance play (3.15); performance idle is 2.98.
    - G7 (cold frames): 8.5–9.4 ms against 7.5.
    - G2 in idle, in traced 20 s windows:
      - standard: 5.7 % (63 misses a minute) against the baseline's 1.5 % (45 a minute);
      - performance: 4.6 % (90 a minute) against 5.7 % (144 a minute).
      - The standard rise is mostly a ratio effect: 62 % fewer frames, and 21 against 15 misses is within single-trace noise. Real play passes G2.
    - Standard idle stays red on G1 because isolated frames at the floor clock are late.
  - Pixel 10a not measured (locked).
- **Verified:**
  - `tools/build-all.sh` 12 × PASS; `:shared:simulate` 18/18; Android unit tests green; `tools/rrnet-view-tests.sh` green.
  - A Normal run on the physical iPad host through the Treasure room. The Fold5 played as a human in performance mode, then one room in standard; the iPhone 14 was a bot.
  - Game Mode switched with the app in the background mid-fight: effects changed on resume, with no restart.
  - Fold and unfold mid-fight at font scale 1.3: nothing stale.
  - Not covered:
    - In the iPad run the Fold5 claimed no Treasure potion: the tap missed the 7 s window. The TREASURE row and the bot's claims did show.
    - Bot mode was measured in performance mode only.

## Messages in the Message card, treasure after the fight, names not slots (2026-11-21)

- **What** (user feedback on the new fight screen; spec `docs/superpowers/specs/2026-11-21-messages-treasure-names-design.md`, plan `docs/superpowers/plans/2026-11-21-messages-treasure-names.md`, reports `.superpowers/sdd/2026-11-21-messages-treasure-names/`):
  - **Every fight message is in the Message card**, up to two rows (warning, then heal catch, then the latest other message). The heal catch ("HEAL FROM <NAME>" + timing bar) is caught by tapping or swiping up on the card; nothing covers the cards, belt or You card. ROOM CLEARED moved into the card. A heal of 0 shows no line (it was "Healed +0").
  - **Treasure after the fight:** a Treasure room fights like a normal room; its 10–12 potions and the 50 % party heal come at the clear. Phones claim potions from the TREASURE row on the results screen (FULL when the belt is full); the host's results show who took each. No loot buttons during a fight.
  - **Your claim shows (final fix wave):** on the phones a taken potion stays in the TREASURE row, greyed and labelled "YOU" (green) or with the taker's name, and the header shows your belt ("BELT 2/4 · TAP ONE · +50"). The taker travels as `LootDrop.claimed_by` (field 4, appended; fixtures regenerated). Also: Android's heal catch now matches iOS (a tap or a ≥ 30 dp swipe up; sideways or down does nothing; the results strip grades at the release, not with a stale progress), and Android party frames keep the name's case like iOS.
  - **Names, not slots:** hero name, else class, everywhere players read (heal catch, heal and guard lines, warnings, party frames, results rows); the lobby status line no longer says "Player N". AGENTS.md has the rule.
  - **Monsters stand on the floor** in the phone's monster panel with name, HP bar and status above them (as on the host); no wind-up line on the tile.
- **Done:** shared rules (Task 1), helpers (Task 2), iOS (Task 3), Android and docs (Task 4: Message card, TREASURE row, names, monster panel, `HealLine` / `HealCatchGrade` twins with the Swift vectors). Android checked on the emulator (Pixel-10a size and a Fold5-cover-size window / font scale 1.3) against a Mac host.
- **Verified:** `tools/build-all.sh` 12 × PASS and `:shared:simulate` 18 of 18 gates (before the final fix wave; after it: RRNet / RRFormat 158 tests, android/net 138, shared jvmTest 416, fixtures check, both Apple schemes and the Android debug build).
- **In progress:** the physical run (iPad host, iPhone 14, Pixel 10a, Fold5: a Normal run through the Treasure room with a heal catch during a fight). Until it lands every item above is **not verified on hardware**.
- **Open:** `docs/guide/09-known-gaps.md` §Messages, treasure and names.

## Player fight screen: a game screen, not a hybrid app (2026-11-21)

- **What:** the phone's Raid fight is rebuilt as a game screen on iOS and Android.
  - Spec: `docs/superpowers/specs/2026-11-21-player-fight-screen-design.md`. Plan: `docs/superpowers/plans/2026-11-21-player-fight-screen.md`. Reports: `.superpowers/sdd/2026-11-21-player-fight-screen/`.
  - Order: Header · Message · Monsters (in the room's background art) · Party (the others only) · Cards · Belt · You. Wide: monsters left, the rest right.
  - Cards are pixel trading cards: a frame per kind (steel, fire, ice, gold, poison, support) + one picture per card (27, user-approved) + live cost, name, rules and tag.
  - The You card is a drop target. A helping card let go over a monster casts on you (the user's rule). Heal may now target yourself (30 %, no catch); Ditto Office got a party-of-4 pace and HP.
  - How it works: guide 06 §Raid battle; art: guide 02 (`cards` set, card frames, `stretch_frames.py`).
- **Fixed in the final pass (Task 6):**
  - iOS: on every non-tight portrait iPhone (390–402 pt: iPhone 14, iPhone 17) the fight was wider than the screen once the card art was installed (a filled picture sized its card). Seen on the physical iPhone 14, reproduced on an iPhone 17 simulator, fixed (`PlayingCard` picture as an overlay) and rechecked on both.
  - Android: a hand slot kept the previous card's picture under the new card's name after a cast (`produceState` kept its value across keys). Fixed and rechecked on the Pixel.
  - Android: the room background panel keeps the old room held until the new image arrives (`HoldHandoff`, unit tested), so a slow decode can't draw a recycled bitmap.
- **Verified:** `tools/build-all.sh` 12 × PASS; `:shared:simulate` 18 of 18 gates; android/net unit tests 130/0.
  - Hardware (physical iPad Pro 11 host, iPhone 14 human seat, Pixel 10a human-driven, Fold5 bot): normal Easy raids and a Ditto Office fight. On the Pixel: Heal dropped on a monster healed the caster; Divine Shield dropped on the You card shielded the caster; Heal / Divine Shield on a teammate; attacks; knocked-down state; telegraph with INTERRUPT and TARGET! on the You card. Fold5 inner screen: the wide layout and Ditto Office with Adam animating.
  - Not verified on hardware: a self-cast drop on the physical iPhone (it can't be tapped from the Mac; its seat was a human one that didn't play); the heal-catch strip in pixels.
- **Open:** `docs/guide/09-known-gaps.md` §Player fight screen.

## Ditto Office: the hidden Adam Fish level (2026-11-21)

- **What:** a hidden one-room level with Ditto's CEO, Adam Fish, as the boss. He is the first animated monster.
  - Spec: `docs/superpowers/specs/2026-11-20-ditto-office-adam-design.md`.
  - Plan: `docs/superpowers/plans/2026-11-20-ditto-office-adam.md`.
  - Reports: `.superpowers/sdd/2026-11-20-ditto-office-adam/`.
- **Secret entry.** In the host's presence viewer, type `adam_fish` and tap the search icon (Return also works).
  - Case and surrounding spaces are ignored.
  - Host only and lobby only; phones and runs treat it as an ordinary search.
  - The host lobby shows a DITTO OFFICE banner ("It takes a team to beat the CEO.") with BACK TO NORMAL; phones show a DITTO OFFICE card.
  - The mode lasts one run. Test switch: `RR_DITTO_OFFICE=1`.
- **Fight.** Fixed Hard-level numbers, the same on every table.
  - Gates: an Expert team of 3 wins 40–60 % and a solo Expert 10–20 %, and the win rate rises with party size.
  - Moves: Karate Chop, Always Rock (three counts) and Vulcan Salute, then once Executive Recovery (heals to 75 %, can be interrupted) and phase two.
  - Phones' header reads "BOSS · ROOM 1/1 · DITTO OFFICE". Records are labelled DITTO OFFICE and get their own TOP TEAMS board.
- **Animations** on the host, the iOS phone and the Android phone.
  - Format: one JSON description per monster plus a cropped sheet per clip, played from the State (presentation only).
  - It is the prototype for animating more monsters: `docs/guide/02-tools-testing-and-art.md` §Animated monsters.
  - The host's weakness glow is now a silhouette outline for every monster.
- **Android performance** (release builds on the physical phones; budgets in the spec):
  - **Jank:** every fight window was ≤ 2.3 % (≤ 1.2 % outside the fold transitions themselves), against 0.07–0.95 % in normal rooms.
  - **Skipped frames:** one Choreographer warning, 69 frames on the Pixel, 1 s after a 170 ms GC at about 116 MB live heap (about 100 MB of it leak; below). None in the other fight windows, or in two profileable-release fights at normal heap.
  - **Memory:** the animations pass. The sheets (Graphics) are released after each fight, and fights don't grow the Java heap: two dumps a fight apart were 26 MB reachable each.
    - The release build's live Java heap does grow about 8 MB an hour with uptime, in any screen, from a Ditto 5.2.0 JNI-local leak in its network-interface sweep (SF-020; control: 39 minutes idle on the join screen shows the same).
    - Over a 10-hour idle that reached 84–110 MB, over the spec's 40 MB heap budget. That budget is not met while the SDK leaks; the workaround is to relaunch the phone apps daily at events.
  - **RTT:** the same in normal rooms and Adam fights.
  - **Not reproduced:** the 21.76 % Fold5 spike.
  - Full tables: `task-4-report.md`.
- **Phone protocol 8** (the Arena's kill order; protocol 9 since 2026-11-26). Every device at a table needs this generation.
- **Open:** `docs/guide/09-known-gaps.md` §Ditto Office.

## Pixel `Rejected(InvalidTarget)`: phones join a table whose host is in presence (2026-11-20)

- **Root cause:** the Pixel was never connecting to the iPad. Ditto's DEBUG log shows every failing connect aimed at the Mac host `pk<peer>` (table FUPH, not running): "Failed to find next hop … NoRoute" → `Rejected(InvalidTarget)`. The phone's saved bot mode joins FUPH, and that table's document (status `open` forever) named the gone Mac. The launch-only `--es joinCode LABX` was silently dropped when the app was already running (`am start`: "intent has been delivered to currently running top-most instance"; no `onNewIntent`). The hub log printed `pkAocCgk` for every peer, so it looked like the iPad. The same failure hits any phone when a newer `tables` document with the same code belongs to a gone host (reproduced with an iPad simulator host).
- **Fix:**
  - `TableChoice` (RRFormat + `android/net`, twin tests). `rr_ctrl` to the current host open: never switch (also with no document after NEW CODE). Closed: keep it 10 s from the close, then another host in presence wins; with none, keep reconnecting. Joining: a host in presence first, then newest. Both `TableClient`s choose again every second (`repickTable`) and log the choice (`table LABX: … → iPad [pk<peer>] in presence …`). A seated phone moves about 13 s after its host quits (fix rounds 1–3, `report.md`).
  - Android `MainActivity` is `singleTop` and applies launch switches in `onNewIntent`.
  - Both StreamHubs log 17-character keys (Ditto's prefix) and add `[not in presence]` to failed connects.
  - SF-019: no skill lists `InvalidTarget`.
- **Verified:**
  - `TableChoiceTest` / `TableChoiceTests`, 8 each: 4 red on the old rule, then green.
  - `tools/build-all.sh`: 12 × PASS. `:shared:simulate`: 10/10 gates.
  - Hardware (iPad Pro 11 M4 host, Pixel 10a, Fold5, iPhone 14), with a gone simulator host's LABX table in the mesh:
    - 3 host restarts × 2 Android phones: all joined without a relaunch, 0.4–6.4 s after Ditto started, every connect aimed at the iPad.
    - 2 runs where the gone table was newer: both phones connected on attempt 1, 1.1–2.4 s after start. The old build stayed on the gone host for good.
    - A warm `am start` with switches on the Pixel: joined on attempt 1.
    - The iPhone 14 (Swift path) joined.
    - An Easy bot raid (Pixel + iPhone 14) was won.
  - Report: `.superpowers/sdd/2026-11-20-pixel-invalidtarget/report.md`.
- **Device state:**
  - iPad: final host build, only `RR_HOST_CODE=LABX`.
  - Pixel: final build, prefs identical to the backup (saved bot mode FUPH, which now matches no table, so it sits looking up).
  - Fold5: final build, prefs restored (a fresh `claimCodeNext` on launch, as for any human phone).
  - iPhone 14: final player build, the test hero "Bot Warrior" removed, "Fourteen" selected.
  - iPad Pro 13" M5 simulator: its host table moved to code SIMX, app stopped.

## Stream reconnect: a half-open `rr_live` no longer blocks a phone (2026-11-20, fix round 1)

- **What:** fixes the Pixel 10a's `rr_live` being refused with `Rejected(ConnectionRejected)` for the rest of a run (Jungle Normal run A). **Root cause:** Ditto refuses a new stream on a (peer, topic) while the other side's end of an old one is still open, before the bind callback runs (SF-016). The host closed streams only when a whole peer went silent, and `rr_ctrl` Pings kept the peer "alive", so a dead `rr_live` stayed open on the host for good. **Two triggers shown on hardware:**
  - (a) a phone reconnect whose handshake timed out (`Rejected(HandshakeTimedOut)`) after the host had already opened the stream. The reliable orphan ends `closedByRemote`; the unreliable one stays open (SF-017). This one is in a lab log.
  - (b) the phone's end vanishing without the host hearing (reproduced with `abandon`; what does it in the field is unknown).
- **Fix (both StreamHubs, `StreamLiveness` in RRFormat / `android/net`):**
  - Ping/Pong go on every open stream (Pong on the same topic; RTT from `rr_ctrl` only).
  - Peer rule unchanged: 3 s.
  - Per-stream rules, 5 s, while the peer still talks on the other topic: a topic the peer pings on (remembered across reopens) that goes quiet, or an **accepted** stream that never hears its Hello (every build sends Hello first on each stream it connects). Either is closed alone.
  - Never closed alone: a connected stream that hears nothing, or an accepted one that got a Hello from a non-pinging (older) peer. So no protocol bump; the field case needs the new **host**.
  - Why 5 s: in a Bluetooth-only Normal raid the longest gap on any stream was 1.1 s, with 0 closes; 5 s allows 4 lost Pings in a row.
  - Kept diagnostics: accept/connect attempts and results, every close with its cause and status, open streams and `max gap ms` per stream in the `stats` line.
  - Test switch `RR_DROP_LIVE=<s>:close|abandon|dup|orphan` / `--es dropLive …`.
  - Docs: 03-networking §Silence; SF-016, SF-017; report `.superpowers/sdd/2026-11-20-stream-reconnect/report.md`.
- **Verified:**
  - Tests: twin `StreamLivenessTests` / `StreamLivenessTest`, 10 each. Red first: a compile error, then 3 failing assertions per platform (the accepted rule, sticky pinging, the stream limit) before the rules were added. RRFormatTests 41, `:android:net` 42; all 12 `tools/build-all.sh` steps PASS.
  - **Physical iPad Pro 11 M4 host + Pixel 10a:**
    - `orphan` against the previous host: stuck for good (`live 0/s`, refused every 4 s).
    - `orphan` against the new host: the host closed the never-heard `rr_live` and the phone reconnected in 4.2 s (3 s limit) and 9.9 s (final 5 s limit).
    - `abandon` recovered in 4.5 s (round-0 build, 3 s limit only; not re-run on the final 5 s build).
    - A Bluetooth-only Normal raid: won, 0 stream closes.
    - A final full Normal raid with a forced `orphan` drop: all 4 rooms, the phone live again after the drop. It ended in DEFEAT at the boss (gameplay, with 2 Good host bots + the bot phone), and no other stream closes or refusals except one whole-peer 3 s close at raid start during a host pause (it reconnected; the 3 s peer limit is untested against host stalls).
  - iOS phone path: iPhone Duo **simulator** vs the physical iPad, `abandon` recovered. `orphan` didn't trigger there: the 25 ms handshake finished in time.
- **Not verified:** a physical iPhone (the iPhone 14 is still unavailable to devicectl); the field cause of trigger (b); the host's end dying while the phone keeps its own (unit tests only); an older host (it keeps the bug).
- **Device state at handoff:**
  - iPad host: final build, launched with only `RR_HOST_CODE=LABX`.
  - Pixel 10a: final build, prefs byte-identical (bot mode FUPH), launched.
  - Fold5: final build, prefs unchanged, launched normally.
  - iPhone Duo simulator: final build, prefs byte-identical, launched.
  - iPhone 14: unavailable, not touched.
  - Other simulators: untouched.

## System Configuration screen (2026-11-20)

- **What:** the cog opens **System Configuration** on the host and both phones (spec project 1: `docs/superpowers/specs/2026-11-20-settings-events-stats-design.md`; screens: `docs/guide/06-game-flow-and-screens.md`). Host: NETWORK (its radios), GAME (difficulty PLAYERS VOTE / EASY / NORMAL / HARD; a fixed pick overrides the votes, never mid-run: `RaidRoom.setHostDifficulty` holds a change made during a run until Back to lobby; host bots), EVENT (off by default; event name + table label), EXTRAS (mesh graph, logs & support bundle). Phones: NETWORK, PLAYER (HUMAN / BOT with skill, class, nearest or code: replaces the BOT MODE sheet; 5 taps on the title and the BOT badge open the screen), EVENT (name), **CLEAR PLAYERS FROM DEVICE** (confirmation; bot off, leaves the table/Arena, every hero + selection + claim-code hook + remembered join code gone, a fresh player id so the old seat can't be reclaimed, lands on hero creation; network and event stay), EXTRAS. Settings are saved per device (`SettingsStore` in RRFormat, `PhoneSettingsStore` / `BotModeStore` in `android/net`); `RR_DIFFICULTY`, `RR_AUTOPLAY`, `RR_EVENT`, `RR_TABLE_LABEL` (`--ez autoPlay`, `--es event`) win for one launch and are never saved. The host shares event name + table label in the `tables` document (`eventName`, `tableLabel`; a label, discovery stays `_id.eventId = "dev"`); phones show "Table 4 · DevCon" in the lobby. New `PhaseChange.difficulty_set_by_host` (field 11, appended: no protocol bump; fixture regenerated): phones show "DIFFICULTY · SET BY HOST" and stop voting. New test switches: `RR_CONFIG=1` / `--ez config true`, `RR_AUTOSTART=<seats>`. Doc fix: the jungle has 6 different weakness pairs, not 7.
- **Verified:** 276 shared JVM tests (new `RunTest.aHostPickDuringARunAppliesFromTheNextRun`, `playersVoteHandsTheDifficultyBack`), 32 `:android:net` tests (new `DeviceSettingsTest`: persistence, launch switch not saved, bot mode store, CLEAR keeps network/event), `RRFormatTests` 31 (new `DeviceSettingsTests`), all 12 `tools/build-all.sh` steps PASS. Simulators: the host screen on the iPad Pro 13" simulator (difficulty HARD from the screen → "SET BY HOST", event typed into the screen → "Table 4 · DevCon 2026" under the join code), the Duo player lobby showing the label and SET BY HOST, the player screen and CLEAR PLAYERS (→ "A NEW HERO", presence back to `{code, at}`) on a temporary player install on the iPad simulator. **Physical:** iPad host (LABX, Easy + event via the launch switches, `RR_AUTOSTART=3`) with iPhone 14 (`RR_AUTOPLAY`), Pixel 10a (`autoPlay`, launch-only: its saved FUPH bot stayed saved) and Galaxy Z Fold5 (bot mode started **from the new screen**: CLERIC, CODE LABX) won an Easy run (VICTORY, 3 seats); lobby on the Fold showed "Table 4 · DevCon" and SET BY HOST; then CLEAR PLAYERS on the Fold in the lobby: heroes, selection and bot keys gone, spellbook opened, and the host freed the seat (the Pixel's lobby went from 2 adventurers to 1). Devices restored afterwards (prefs backed up and put back).
- **Not verified on hardware:** the host's System Configuration screen itself (the physical iPad can't be tapped from the Mac; its difficulty/event came from the same `TableHost` path through the switches), a mid-run difficulty change on a device (unit tests only), CLEAR PLAYERS mid-raid and in an Arena match (code review only), the iPhone's PLAYER/CLEAR screen on a physical iPhone (simulator only), macOS apps (builds only). Known gaps added to `docs/guide/09-known-gaps.md` (no whole-table transport picker, event not yet stamped on records, closing applies settings).
- **Device state at handoff:** iPad host on plain `RR_HOST_CODE=LABX` (nothing saved in its System Configuration), Pixel back in its saved FUPH bot mode, Fold5 prefs restored (hero Fold), iPhone Duo / iPad simulators restored. The iPhone 14's prefs file was restored, but iOS kept the old values cached (the app still showed the test hero "Bot Warrior"), so it was rebooted to drop the cache; after the reboot it stayed "unavailable" to devicectl, so its state after the reboot and the final build (the dismiss-applies fix) are not confirmed there. Lesson for the build-and-test recipe: on iOS, restore prefs with the app's own code or reinstall, not by copying the plist.
- **Found and fixed during the run:** on Android the `autoPlay` extra (now launch-only) was overridden by the saved bot when Ditto attached; `TableClient.launchBot` now wins for that launch. On iPad a tap outside the form sheet closed it without applying the event; both screens now apply on any dismissal.

## Event stats: run records, prize codes, leaderboard, claims (2026-11-20)

- **What:** every Raid run and Arena match is saved as a record that syncs over the mesh (`runs` written by the host, `arenaResults` by each phone, `claims` by a host). Each human player gets a secret prize code (`RR-XXXX-XXXX-XXX`, QR + text); only its hash (50,000-round SHA-256) is ever synced. Phones show the code card on VICTORY, DEFEAT, END RAID and the Arena result, plus MY CODES and a LEADERBOARD (System Configuration, PRIZES). The host has a LEADERBOARD and a CLAIM screen (SCAN, ENTER CODE, SEARCH, MARK CLAIMED). Rankings: TOP TEAMS per difficulty (best won run), TOP DAMAGE, TOP HEALING, ARENA most wins; runs and matches with a bot are saved but never ranked. `Hello` carries `hero_id`, `code_hash`, `bot_mode`; `PhaseChange` carries `run_id` (protocol stays 6). Codes are shown in a monospaced font on purpose. Spec: `docs/superpowers/specs/2026-11-20-settings-events-stats-design.md`; guide: `docs/guide/10-records-leaderboard-claims.md`.
- **Verified:** 348 shared JVM tests, 57 `:android:net` tests, 82 RRFormat tests; `tools/build-all.sh` 12 × PASS. **Physical:** the iPad host with the Fold5 and Pixel (and the iPhone 14 for hash timing) wrote and synced run and Arena records, the phone cards matched the hashes in the host's records, ENTER CODE found a run and MARK CLAIMED synced to the phones' MY CODES, SEARCH and the leaderboard (bot runs hidden) showed on the iPad. The Mac host was typed by hand and MARK CLAIMED clicked.
- **User checks still open:** (1) a camera SCAN on the iPad (needs a person to tap Allow and aim); (2) one human-played won Easy run with no bots, so TOP TEAMS shows on hardware (scripted play couldn't win). "Claimed twice" is unit-tested only. Big Peer sync waits for SF-011.
- **Left in the mesh:** test `runs`, `arenaResults` (events `LabTest`, `LabTest2`) and `claims` records on the lab devices. The Pixel's `Rejected(InvalidTarget)` after a host restart is queued for investigation. Deferred minors and the rest are in `docs/guide/09-known-gaps.md`, "Event stats".
- **Testing note:** when restoring a phone's prefs backup, drop `claimCodeNext` or a spent code is reused.

## Normal = the Greenmaw jungle (2026-11-20)

- **What:** Normal now walks its own four jungle rooms, Overgrown Trail (normal) → Ruin Crossing (treasure) → Temple Courtyard (elite) → Thunderjaw's Crater (boss), and draws only from a new `jungle` group: 8 grunts, 2 elites (Crownhorn Trihorn, Bramblehide Clubtail; both charge + slam) and Gorrax the Thunderjaw (boss; own art; signature **Thunder Rush**, a charge, 65 damage, not lethal on Normal). Every jungle monster has its own weaknesses (6 different pairs, none physical). Wire ids 351–361, ability 707, `Wing` 9–12, **protocol version 6**, balance.json version 4, 38 fixtures (new `PhaseChange_Jungle`). The approved `art/jungle_monsters` (11) and `art/jungle_rooms` (4) are installed (`install_art.py` set lists). Normal's `hpPct` / `damagePct` and timings are unchanged; the jungle's own numbers carry the tuning. Hard (dungeon group) and Easy are unchanged. Rules: `docs/guide/05-game-rules.md`; known gaps: `docs/guide/09-known-gaps.md`.
- **Verified:** 274 shared JVM tests (new: `ThemedRunTest.normalIsTheGreenmawJungle`, `theJungleGroupIsTheApprovedSet`, the jungle pool size for a party of 4; `SimHostTest` jungle wings), `BalanceGatesTest` and the simulator 10 of 10 gates (Normal 200-run report: Good 92 / 95 / 100 %, Masher 4 / 9 / 9 %, run 288 / 272 / 272 s; Easy and Hard unchanged), fixtures + Swift and Kotlin message tests, all 12 `tools/build-all.sh` steps (12 × PASS). Simulators: a Normal raid won on the iPad Pro 13-inch (M5) simulator host (3 Good host bots) with the iPhone Duo simulator as a Good bot phone: all four jungle rooms, 8 different monsters, Gorrax, Thunder Rush (dodged and interrupted), VICTORY, on host and phone. **Physical (three Normal raids, all won, iPad Pro 11 host with 3 Good host bots + one bot phone each):** with the iPhone 14 (all four rooms, "THUNDER RUSH ON YOU", VICTORY on the phone and the iPad); with the Pixel 10a twice (second run: all four rooms with sprites, Thunder Rush on the phone, VICTORY; first run: see below). Screenshots: `.superpowers/sdd/2026-11-20-jungle-normal/shots/`.
- **Not verified / problems:** in the first Pixel 10a run the `rr_live` stream dropped during room 1 and every reconnect for the rest of the run was refused (`Failed to connect stream: Rejected(ConnectionRejected)`, every 4 s), so the Pixel's tiles stayed on room 1's monsters while `rr_ctrl` kept the header, results and VICTORY current (its bot dealt 6 damage in the run). The repeat run on the same build had no failure. Likely a Data Streams reconnect problem, not jungle content; not yet explained (host log not captured). Gorrax's name is cut to "GORRAX THE THUNDERJ…" on the Pixel's boss tile. The Galaxy Z Fold5 had the build installed and launched only. A human playtest of the jungle's feel; an old (protocol 5) phone being refused on a real table (logic only).

## Room results screen after every room (2026-11-20)

- **What:** after every cleared room all screens show a results table (design: `docs/superpowers/specs/2026-11-20-room-results-design.md`; rules: `docs/guide/05-game-rules.md` "Results phase"; screens: `docs/guide/06-game-flow-and-screens.md`). `RaidRoom` counts per-hero **damage** (HP actually removed), **healing** (HP actually restored) and **saves** for the room and the run. The next room starts when every seated non-away player taps CONTINUE, after 10 s, or when the host taps CONTINUE. Actions are refused during the results; power is frozen and the next room adds `betweenRoomPower` 6; revive windows and other combat timers are paused. `raid.nextRoomDelayMs` (5 s) is gone. Messages `RoomResults` (41) and `ContinueRoom` (18), **protocol version 5**, 37 fixtures. Host and phones (iOS, Android) show the table with stars, ranks, "n/N READY" and "+6" on the power bar; bots tap CONTINUE after a reading time; after the boss the same table is VICTORY with the whole run's totals. Polish: result rows say ", bot" to VoiceOver / TalkBack, the Android CONTINUE button has the forward icon, the boss room's results are sent once.
- **Verified:** 270 shared JVM tests, `BalanceGatesTest` and the simulator 10 of 10 gates (Hard Expert x 3 is thin; `betweenRoomPower` 5 failed it, 8 broke other Hard gates), 37 fixtures + Swift and Kotlin message tests, 22 `:android:net` tests, `RRFormatTests`, all 12 `tools/build-all.sh` steps (12 x PASS, 2026-11-20). Seen running (iPad Pro 13" M5 simulator host with bots, iPhone Duo simulator, Pixel 10a; three raids won, screenshots in `.superpowers/sdd/2026-11-20-room-results/task-2-shots/`): results after each room, ready marks, the 10 s timeout, all-ready start, the host's CONTINUE, "+6" on the power bar, VICTORY with run totals. Final builds installed on the iPad Pro 11 host (code LABX), iPhone 14, Fold5, Pixel 10a and the two simulators (launched, not played).
- **Not verified:** a rejoin, a player going away or a heal-catch prompt arriving during the results: only by code review and unit tests. The finisher's "+N" refill number: only by unit tests. The macOS host and player (builds only). The accessibility ", bot" label and the Android forward icon were built, not looked at on a device. A real-people playtest of the 10 s pace.

## Themed runs: Easy = Morrowgrave castle, monster groups, Hard boss art (2026-11-20)

- **What:** each difficulty draws its monsters from a **group** (`dungeon` or `castle`) with a seeded, no-repeat deck at run start (`RunDraw`; same seed, same run). **Easy** is the Morrowgrave castle (Great Hall → Chapel Crypt elite → Throne Room, Count Vharos with the signature Blood Tithe; 9 castle monsters with their own weaknesses, none physical). **Hard**'s Iron Tyrant has its own art and a new boss room, `lava_throne` (Obsidian Throne Hall). `Wing` 5–8 added, **protocol version 4**, balance.json version 3. `install_art.py` installs only the listed sets and only items marked `approved`. Retunes: Easy `hpPct` 67; Hard `hpPct` 172, `abilityEveryMs` 4.5 s, Iron Tyrant 160 HP / 32 damage, Forge Warden 200 HP (also affects Normal). Design: `docs/superpowers/specs/2026-11-19-themed-runs-design.md`; rules: `docs/guide/05-game-rules.md`; known gaps: `docs/guide/09-known-gaps.md`.
- **Verified:** 234 shared JVM tests, balance simulator 10 of 10 gates (thin: Hard Expert × 3 +1 to +3, Easy Good gate test +2), 35 fixtures + Swift and Kotlin message tests, all 12 `tools/build-all.sh` builds (12 x PASS, 2026-11-20), and host screenshots of an Easy run (all three castle rooms, Count Vharos, victory) and a Hard run (Lava Forge, the Iron Tyrant in the lava throne, victory) on the iPad Pro 13-inch (M5) simulator, and phone screenshots of the Easy run only on the iPhone Duo simulator.
- **Not verified:** the castle and lava-throne art on the physical devices (final builds installed and launched on the iPad Pro 11 host (code LABX), iPhone 14, Fold5 and Pixel 10a; not played); Normal (still the dungeon: the jungle art is made and approved for monsters but not installed, 3 of 4 jungle rooms await approval); a human playtest of Easy's feel; an older (protocol 3) build refusing the new one on a real table (logic only).

## Challenge engine, slice 1: telegraphs, bosses, difficulty runs (2026-11-19)

- **What:** the Raid is now a run that ends at a boss (design: `docs/superpowers/specs/2026-11-18-challenge-engine-design.md`; rules: `docs/guide/05-game-rules.md`; screens: `docs/guide/06-game-flow-and-screens.md`). Each difficulty is a profile in `balance.json` → `difficulties`: Easy = Fungal Cavern → Crypt elite → the Lich Queen; Normal adds a Crypt treasure room and ends at the Glacial Scholar; Hard walks all four wings to the Iron Tyrant (`raid.roomCycle` / `startWing` are gone). Killing the boss is **VICTORY** (boss 1,000 − 10/s from the boss room's start, floor 200; full clear +500 = no hero dead). Non-weakness hits do 50 % (`resistPct`); a damaging hit does at least 1. Each room has a **clock** (Easy 60 s, Normal 100 s, Hard 130 s; boss 90 / 140 / 180 s); past it the monsters **enrage** (×2 damage, attack twice as often; the clock also runs while every hero is away). Elites and bosses **telegraph** a charge (one hero) or a slam (everyone) on a timer that counts from when the last one ended, one per room at a time, with at least `minQuietMs` of quiet after each (Easy 5 s, Normal 3.5 s, Hard 4 s; final-review fix: before, with 3–4 heroes the next wind-up could start within 0.2 s), and each boss has a signature (Bone Storm, Glacial Crush, Molten Charge) that is lethal only on Hard. Counters: block, dodge, Guard Ally (half), Taunt, freeze (pauses the wind-up), and **Interrupt** (one per hero per run, a phone button sent as a Cast with card id 900; refused with no telegraph, a second time, or while down). While a charge winds up on a hero, ordinary attacks go for someone else. Party scaling is now HP × (0.1 + 0.65 × players) with per-party attack and ability rates. Bots counter by skill (Good/Expert save power for a counter, never Guard/Taunt into a knockout, don't re-guard the same ally); the simulator plays whole runs and gates them (`BalanceGatesTest`). Host: telegraph name + countdown ring + target over the monster, boss 1.4× with a crown (placeholder: the wing's elite art), room clock / ENRAGED, VICTORY. Phones: full-width warning on the target (+ buzz; a slam warns all), teammate line and TARGET! tag, countdowns on monster tiles, INTERRUPT button (pending lock, 2 s timeout), compact party cards in elite/boss/loot rooms, the boss ≈ 1.4× its neighbours with a BOSS tag by its name, VICTORY results. Messages: protocol version **3**; new State / MonsterState / PhaseChange / Hurt fields, `Targeted` now sent, `ROOM_KIND_BOSS`, `RAID_OUTCOME_VICTORY`; 33 fixtures. New host test switch `RR_DIFFICULTY=easy|normal|hard`.
- **Final-review fix wave (2026-11-19):** quiet gap + retune (numbers in `balance.json`, `minQuietMs` added to each difficulty profile; treasure rooms now drop 10–12 potions, shown as 4-to-a-row chips on phones so the monster art keeps its height on Android and iOS); Heal card and catch overlay read `balance.heal` (`CardText.summary(card, heal)`, `CardText.healCatch`); `messages.proto` comments fixed (no wire change); the host's start button names the result (VICTORY / DEFEAT / RAID OVER) on the results screen; bots no longer Taunt a Hard lethal signature (it would knock out the taunter).
- **Follow-up fixes (2026-11-19, after the final re-review):** one number format everywhere: scores, HP, damage and heals read "8,202" on every platform and locale (`NumberText.grouped`: shared Kotlin for Android, RRNet's Swift twin in `Sources/RRFormat` with its own `swift test` target). No ordinary (unwarned) attack takes more than 80 % of the smallest hero's HP, even enraged (new `AbilityTest` case; the Glacial Scholar's damage 64 → 50, its HP 240 → 260 to keep Normal's Masher gate; Normal's boss room now 76–81 s). The host's `RR_DIFFICULTY` is sticky for the session (`RaidRoom.lockDifficulty`; votes and leavers no longer replace it). Short one-column screens (closed iPhone Duo, short Android phones) in elite and boss rooms: a two-row warning banner, one feedback line (the newer of the last hit and the last cast result, cleared each room), single-row HP and power bars and no idle hint, so the monster art keeps its height during warnings (Duo cover: boss ≈ 75 pt, neighbour ≈ 54 pt, was ≈ 46 / 36). New test: the room's quiet gap after a monster dies mid-wind-up. Report: `.superpowers/sdd/2026-11-18-challenge-engine-slice1/followup-report.md`.
- **Verified:** 213 shared JVM tests (AbilityTest 26, BotBrainTest 31, BalanceTest incl. the heal text, BalanceGatesTest), `android/net` InterruptGateTest 6, fixtures and both message tests; all 12 `tools/build-all.sh` builds (2026-11-19, after the fix wave). Simulator: 10 of 10 gates pass in the 200-run report and in the independent 60-run test (Easy runs ≈ 2.6 min, Normal ≈ 4.2, Hard ≈ 7.5). Pixel 10a (bot) against a Mac host on Normal with 2 host bots: the treasure room's 12 potions as chips with both monster sprites visible. iPad simulator host with 4 Good host bots: telegraph ring and target, boss signature with crown, ENRAGED, VICTORY (Easy won in ≈ 2 min 20 s). Pixel 10a (human) + iPhone Duo simulator (bot) against a simulator host: charge-on-you and teammate warnings, slam warning, TARGET! tags, a human Interrupt in the boss room, INTERRUPT USED, a double tap sending one Interrupt, the boss larger than its neighbours on both phones, ENRAGED, VICTORY and DEFEAT results. Installed on the iPad host, iPhone 14, Galaxy Z Fold5, Pixel 10a and the iPhone Duo simulator; the iPad is back on plain `RR_HOST_CODE=LABX`.
- **Not verified:** a telegraph on a frozen monster (icy ring / FROZEN banner); the Interrupt lock's 2 s timeout after a lost Cast on a device (unit tests only); a treasure room during a warning (treasure monsters have no abilities today); the guard's-phone text ("You took CHARGE for a teammate"); a human playtest of the new balance (the damage now comes mostly from ordinary attacks, 21–24 per grunt hit, and Good survives on heals, revives and 10–12 treasure potions). Thin simulator gate margins: Easy Good × 2 at 93 % (≥ 90; 92 % in the 60-run test), Hard Masher × 3 at 3 % (≤ 5), Hard Expert × 3 at 85 % (≥ 80); Hard boss rooms run 100–101 s, Normal's boss room 76–81 s. The physical iPad host, iPhone 14 and Fold5 haven't played a slice-1 run yet.

## Demo bots (2026-11-18)

- **What:** one shared bot brain (`shared/.../bot/`: `BotBrain` decides by priority, `BotPlayer` reads and writes the real envelopes and reports finger gestures; numbers in the `bots` block of `balance.json`). Used three ways: **phone bot mode** on Android and iPhone (5 taps on the RUNE RAID title → BOT MODE sheet: Casual / Good / Expert, class, nearest table or a code; hero "Bot <Class>", BOT badge, a touch dot that drags each card to its target while the card follows; remembered until stopped; turned away mid-raid it retries); **host bots** ("+ ADD BOT" in the host's main view before the start, × to remove; players see a BOT tag via `HeroState.bot = 17`); and the **balance simulator** (`./gradlew :shared:simulate` → `docs/balance-sim.md`). Wire codegen moved to a new KMP module `:shared:proto` (kept out of the RRShared header: with it inside, `Difficulty` became `Difficulty_` in Swift). `RR_AUTOPLAY=1` / `--ez autoPlay true` now mean bot mode (Good) in the Raid; new `RR_HOST_BOTS`. Design: `docs/superpowers/specs/2026-11-18-demo-bots-design.md`.
- **Simulator finding:** parties of 2–4 win the 6-room raid 100 % at every skill and difficulty, including the button-masher; only solo play separates skills (endurance, up to 60 rooms: Masher 17, Casual 48, Good 58, Expert 60 rooms; survives all 60: 0 / 70 / 90 / 99 %). Difficulty changes nothing in the numbers (it only sets the revive window). The Raid isn't a challenge yet: monster abilities, telegraphs or harder scaling are next.
- **Verified:** 136 shared JVM tests (15 BotBrain, 12 BotPlayer, 3 SimHost new; the final review's three fixes are covered: no second cast from a stale State, a heal catch interrupts a move, no Cleric reserve with nobody to save); fixtures and both message tests; Pixel 10a bot (sheet, nearest join, refused + retry, drag screenshot, defeat screen); iPhone Duo simulator bot (drag screenshot; found and fixed two iOS drag bugs); iOS sheet on a fresh simulator; real iPad host + Fold5 + 2 host bots to room 9; iPad simulator host with 4 bots (combos, reticles, Back to lobby keeps them).
- **Not verified:** the iPad's reticle during a phone bot's drag (no iPad screenshots from the Mac); a bot falling and being saved live (parties almost never fall); the iPhone 14 and the real Duo (not installed); Casual/Expert bots on a phone.

## Hero death, belts and the locked table (2026-11-18)

- **What:** D&D-style death in the Raid (design: `docs/superpowers/specs/2026-11-18-hero-death-design.md`, approved). 0 HP = unconscious with a revive window per difficulty (players vote Easy 30 s / Normal 20 s / Hard 12 s in the lobby; majority wins, ties go to the easier), saved by Revive, any heal or a belt Health Potion; otherwise dead for the raid (skull card, Watch or Leave). Potions go into a 2-slot belt and are used on anyone (sent as a Cast with the loot wire id). Disconnected heroes are protected (no hits, clock paused, room rescaled) with a golden "DISCONNECTED" bubble, then "AWAY". Lost when no connected hero is up; the host also has End raid; results on every screen, then Back to lobby. The table locks at the start (`JoinRefused`). Monsters have their own outline colors and color the damage numbers they deal. Protocol version 2 (both platforms).
- **Verified:** 105 shared tests (13 new in `DeathTest.kt`), fixtures and both message tests; all 12 builds; installed on the iPad host, iPhone 14, Galaxy Z Fold5 and Pixel 10a, all three players in the LABX lobby. **Not yet seen running:** a death, a save, the belt, the bubble, the results screen.
- **Build note:** a Gradle daemon running VS Code's Java runtime (no `jlink`) breaks Android builds in `tools/build-all.sh`; workaround `JAVA_HOME=<Gradle's Temurin 25> ./gradlew --no-daemon -Dorg.gradle.java.home=…`, or stop that daemon.

## Foldables, landscape and screen sizes (2026-11-18)

- **What:** the player apps (Apple and Android) now adapt to the space they get, so they play on the iPhone Duo and Android foldables open or closed, and in landscape. One rule on both platforms, `PlayerLayout` (by size, never by device): **wide** (≥ 600 wide and not much taller than wide) puts the monsters (or Arena opponent) on the left with your hand right under them (drag up to cast, as on a phone) and you and the party on the right (last cast and hit, HP, power, party, loot), with bigger monster art and side-by-side lobby panels; **tight** (short screens) uses one-line party cards and shorter hand cards. Monster art always shrinks first so the hand stays on screen; the main screen and Arena lobby scroll. Dropping a card on a monster (or the opponent) casts at it. (The first version put the hand on the right, beside the monsters; changed after trying it on a Galaxy Z Fold5 because dragging sideways to the monster was awkward.) Tall phones in portrait keep the original layout; shorter ones (under 720 pt/dp of height, e.g. iPhone SE, many Android phones with 3-button navigation) get the tight cards. Details: `docs/guide/06-game-flow-and-screens.md` §Screen sizes, rotation and foldables.
- **Orientation:** the iPhone plist allows landscape; Android no longer locks portrait. Android survives the activity being recreated on fold/unfold/rotate: the RAID/ARENA choice is saved, launch extras run only on a fresh start (they used to re-join), selections, the network sheet choice and the spellbook form are `rememberSaveable`. A fold or rotation mid-drag ends the aim (no stuck aim marker on the host or "INCOMING!" for an Arena opponent). Adversarial review (2026-11-18) fixes: drop targets read the live monster list on Android, spare height goes to the monster art instead of empty space, the heal catch is compact in landscape.
- **Testing foldables:** iPhone Duo in Xcode 27's DeviceHub (`tools/foldables/duo_fold.js Open|Closed`, screenshots with `--display=1|3`); Android AVD `pixel_9_pro_fold` with `adb emu fold|unfold`. Recipes in `docs/guide/02-tools-testing-and-art.md` §Foldables and landscape.
- **Verified (simulators, screenshots):** iPhone Duo **open** (Raid battle in two columns, whole hand on screen; before, the hand was cut off) and **closed** (battle and Arena duel in one column, compact party, whole hand visible; before, the hand was cut off); iPhone 17 portrait Arena unchanged; Pixel 9 Pro Fold **open** Raid battle in two columns, playing with the Duo at one table. All 12 `tools/build-all.sh` builds pass.
- **Not verified yet:** phone landscape and the Arena / lobby in the wide layout (DeviceHub stopped exposing windows, so rotate/hinge couldn't be driven); Android cover-screen battle live and the fold → recreation → reconnect path end to end (the emulator couldn't reach the shared test host: "Remote peer is at capacity"); real devices; the Duo's Partially Open (tabletop) posture, which has no layout of its own. Android's default "swipe up to continue" on fold pauses the app long enough to drop the host streams (`docs/guide/09-known-gaps.md`).

## Host split view, inspector and support bundle (2026-11-18)

- **Layout:** the host is a `NavigationSplitView`. The **main view** (left; join code, Start room, NETWORK card, players by hero name, event log, mesh graph icon top right) can be hidden with the sidebar button; it starts open on the Mac and hidden on the iPad (2026-11-27, so the booth display is never covered). The **detail view** (right) is the raid scene, 98% of the column, aspect-fit, with no visible bars. The old MESH GRAPH text button and the P1–P4 labels are gone (scene included). Details: `docs/guide/06-game-flow-and-screens.md` §Host.
- **New join code:** NEW CODE under the join code (with a confirmation) rewrites the `tables` document's `joinCode` and the host presence metadata. Seated players stay connected. Verified on the iPad simulator (RTRF → FPEV, scene text follows); not yet tested with a player joining by the new code.
- **Inspector Peers tab:** Edge Studio's Peers cards in the game's style: Edge Studio colors inside the pixel card frame, Pixelify text, hero portraits / class / raid icons and pixel radio icons. Only peers connected right now get a card. Verified on iPad (5 peers, live sync rows) and on the Mac host through the accessibility tree (2 connected peers; before the filter it also listed 9 peers with no live link).
- **Mesh graph on the Mac:** it is no longer a fixed-size sheet. `meshGraphCover` puts it over the whole window below the title bar and toolbar (host and player); Escape and CLOSE dismiss it. iOS keeps the full-screen cover. Checked on the Mac host through the accessibility tree (window-sized, Escape closes it); the look was confirmed by hand.
- **Start room / New code:** pixel-art buttons on one row under the join code.
- **Network sheet:** the players' sheet, shared as `TransportSheet`, and nothing else. On the host the toggles set the host's own radios. The old whole-table picker (`TransportPicker`) is removed. Table-wide switching remains only as the `RR_TOUR=1` test switch (`TableHost.setTour` / `setTableTransports`).
- **Inspector** (toolbar button, off by default): App Info (versions, peer key, paths, Ditto log level, GENERATE SUPPORT BUNDLE), Ditto Logs and App Logs terminals. App `print`s now go through `AppLog.log` (still printed), in both apps.
- **Support bundle:** `system_request_support_bundle()` → attachment fetch → tar + app log + app info, zipped and saved where the person picks. Logged as SF-015.
- **Verified:** iPad Pro 13" simulator. Split view, inspector tabs with live Ditto logs, network sheet toggles applied on CLOSE, and a bundle saved to On My iPad with the expected contents. All 12 `tools/build-all.sh` builds pass. Mac host checked with System Events (inspector tabs, live Ditto logs, NEW CODE, mesh graph size and Escape). Scene with a seated player checked on iPad (hero name "Bran" in seat and player card).

## Mesh graph (2026-11-17)

- **What:** a port of Ditto Edge Studio's presence viewer, always showing the full mesh (no "direct only" mode). Opened from a pixel-art graph icon (`art/icons/presence.png`) next to the player's cog, and on the host from the icon top right of the main view (it replaces the old "Show the mesh" text overlay). Full screen, CLOSE to dismiss. Everything in Pixelify Sans and the game palette.
- **Nodes:** players in a lobby or game are their hero (portrait in a frame + name, YOU on this device); players on the menu are Edge-Studio pills with their **device code** (`#K7Q2`, random per install, shown on the Main screen as "DEVICE CODE · #K7Q2"); the host is a gold "HOST · ABCD" pill; Ditto Cloud appears if this device has a server link.
- **Kept from Edge Studio:** BFS ring layout with expanded packing, per-transport line colors + dash patterns, parallel-edge fan-out, outward arcs, legend, pan / drag nodes / pinch / scroll / +− zoom with %, reset, focus mode with banner, detail card (peer key, OS, SDK, cloud link, compatible, metadata, sync rows from `system:data_sync_info`, "Focus this peer"), peer search with dimming, background motes (toggle, idle freeze), controls toggle, 250 ms presence throttle, Escape on Mac. Added: auto-fit as peers come and go (until you zoom/pan; Reset re-enables), and tapping your own node opens its card.
- **Presence metadata contract** (both platforms): players `{name, class, portrait, code, at}` with `at` ∈ `menu|lobby|raid|arena`; hosts `{role: "host", code, table}`. A change (e.g. leaving a lobby) reaches open graphs live.
- **Code:** Apple `apple/Packages/RRNet/Sources/RRNet/MeshGraph/` (model + layout, SpriteKit scene/nodes, view model, view); Android `android/app/.../android/presence/` (screen, graph, layout copied from Edge Studio) and `android/net/.../MeshPresence.kt` (snapshots). Test switch `RR_MESH=1` opens it at launch (Apple).
- **Verified:** iPhone 18 Pro simulator with a Mac host, a Mac player and a second simulator: heroes, LAN + P2P Wi-Fi lines, focus, detail card with live sync rows, search, hero→code pill on leaving a lobby. Mac host/player and iPad builds pass; the Mac rendering and mouse/scroll/Escape weren't driven in a test.
- **Skill findings:** SF-013 (swift-sdk has nothing on `system:data_sync_info`), SF-014 (Android: a second presence collector gets no first graph; seeded with the current graph).
- **Android verified** on the emulator with one remote peer: open/close, code on the join screen, hero and pill looks for the local node, LAN line, focus, detail card with sync rows, search, zoom, pan, reset. Not driven: pinch, node drag, host pill, multi-peer graphs.

## Art, font and heroes (2026-11-17)

- **PixelLab art** (`art/`, `tools/art/`, see `docs/05-art-direction.md`): 24 portraits (320×320), 16 monsters (256×256), 4 room backgrounds, mode and class icons, and UI panels (hero card frame, pixel button, spellbook page, all 9-slice). Installed into both apps by `tools/art/install_art.py`.
- **Font:** Pixelify Sans everywhere (Apple `Font.px(...)`, Android `Pixelify` typography).
- **Heroes:** players make named heroes (name, class, portrait) on a spellbook page and pick one from "YOUR HEROES" cards on the main screen; several heroes per device, stored locally (`CharacterRoster`, Swift and Kotlin). The selected hero's name/class/portrait go into **Ditto presence peer metadata**; hosts, the mesh overlay and Arena opponents show that name. Name rules are shared Kotlin (`PlayerNames`). A metadata change reaches connected peers live (SF-012). Join and Create match need a hero.
- **Network sheet (players):** pixel cog, top right → a sheet with Wi-Fi / P2P Wi-Fi / Bluetooth pixel toggles (any mix, at least one on; radios Ditto didn't start with are greyed). Close saves the choice (`TransportSet`, UserDefaults / SharedPreferences) and applies it with read-modify-write `updateTransportConfig`; it's re-applied at every launch. The host's table-wide switch still overrides it, and the 8 s safety net now returns to the player's own choice instead of All. The old NETWORK section at the bottom is gone (its host link card is in the sheet).
- **Lobby (players, after Join):** "LOBBY · TABLE ABCD", every seated hero as a framed card (name from presence metadata, sent by the host in `HeroState.name`; one row, compact cards at 4 players), and "YOUR CONNECTION TO THE HOST": big ping, link type, the host's gold line graph (60 s, dashed 100 ms line), median / worst / jitter / messages per second. LEAVE (pixel button next to the cog) disconnects; before the room starts the host frees a seat after 5 s without streams. Hero is locked once joined. Verified with 4 clients: Mac player, iPhone 18 Pro, iPhone 17e simulators and the Android emulator.
- **Android emulator against a Mac host:** the emulator can't discover peers over mDNS; start the host with `RR_TCP_LISTEN=4040` and the app with `--es tcpConnect 10.0.2.2:4040` (TRANSPORTS_DISCOVERED_PEERS, type force).
- Test switches: `RR_HERO=Name`, `RR_RENAME_AFTER=20:Beta`, `RR_HOST_CODE=ABCD` (Apple); `--es hero Name` (Android).

 — rules, messages and both apps done; device test pending

**Full combat (2026-11-17):** *Superseded in part by challenge engine slice 1 (above): `raid.roomCycle` is gone (each difficulty has a fixed run of rooms, then a boss), the party brackets and monster attack timings were retuned (`scaling.brackets`), and the heal catch is now 30 / 70 / 100 %. The numbers below are as they were on 2026-11-17.*
- **Rules (shared Kotlin, 94 JVM tests):** all 4 classes with 6-card Raid decks (24 cards) plus the 3 Arena-only self-heals (superseded 2026-11-23: see PvP decks); Divine Shield replaces Blessing. Card effects are data in `balance.json` (block, dodge, guard, taunt, poison, mark, party heal, heal catch, power gift, revive, backstab, always-weak). All four cross-player combos: Shatter, Steam Burst (ice then fire, 25 to all), Toxic Flare (fire on poison: the rest of the poison lands now), Judgment (a hit on another player's Radiant Mark: +100% instead of +50%). Monsters come from the current wing (4 wings, 3 grunts + 1 elite each); a monster's weaknesses come from its wing.
- **Raid room:** 1–3 monsters per room by party size (brackets in `scaling.brackets`), each attacking a random standing hero every 5–7 s (1–2 players) or 4–6 s (3–4 players) (frozen monsters wait). Shield Wall / Divine Shield block and Shadowstep dodges the next hit within 4 s; Guard Ally takes a teammate's next hit at half damage; Taunt draws the next attack. 0 HP = unconscious; saved by Revive, any heal or a belt potion within the revive window, else dead for the raid (see the top section). Heal: the recipient's phone gets a catch prompt (1.5 s timing bar): perfect 45 %, caught 30 %, missed/no answer 15 %. Room kinds cycle normal → treasure → elite (`raid.roomCycle`) until door votes exist: treasure rooms have weaker monsters, heal the party 30 % and drop 1–2 potions (first tap on any phone wins, judged by arrival order); elite rooms add the wing's elite and score ×1.5. Scoring per the design table (kills, weakness hits, combos, clean rooms, loot).
- **Arena:** the same cards work 1v1 (`ArenaHero.deck`: teammate-only cards dropped, Heal heals yourself 30 %, plus the class's Arena card; superseded 2026-11-23: see PvP decks); shields and dodges block, Taunt reflects half of the next hit (`ArenaHit.reflected`), poison ticks on the target, Siphon heals the attacker, marks boost the next hit.
- **Messages:** new `Hurt` (27), `Healed` (28), `HeroState` / `LootDrop` in `State`, combos/kills/catch_id in `CastResult`, room kind in `PhaseChange`, `ArenaHit.reflected`, cast outcomes NO_TARGET / KNOCKED_DOWN. 31 fixtures.
- **Host scene:** up to 3 monsters with glow, frost, POISONED / MARKED, elite ★; party lineup with HP and power bars and SHIELD / DODGE / TAUNT / GUARD / DOWN tags; monster lunges, hit / block / dodge numbers, heals, all four combo banners, potions, score.
- **Phones (SwiftUI + Compose):** 4-class picker; monster list (tap to target; drag-release picks the monster under the finger); party strip (tap a teammate for support cards; "Cast on me" for self cards); your HP and knocked-down state; hit feedback with a buzz; heal catch overlay (tap or swipe up in the gold zone); potion buttons; card faces show a one-line effect from the shared `CardText`.
- **Not in this milestone:** bosses, telegraphs, Interrupt and the dive-behind catch (milestone 5, Run structure); Guard Ally on grunts applies without a dive. Typed names and the ready countdown are also milestone 5.
- **Verified (auto-play, 2026-11-17):** Mac host + Mac player (Cleric) + iPhone simulator (Rogue), 12 rooms: normal / treasure / elite cycle, Judgment combo, Backstab ×2, Radiant Mark +50 %, heal catches answered on the other phone, monster hits and "Healed" feedback on the phone, clean-room and elite ×1.5 scoring. Screens checked by simulator screenshot. All 12 `tools/build-all.sh` builds pass.
- **Gotcha fixed:** a Kotlin enum value named `SELF` crashes the Apple apps at launch (Kotlin/Native exports it as `self`, shadowing NSObject's `-self`: endless recursion in `getOrCreateClass`). It's `CardTarget.CASTER` now (JSON still `"self"`). Avoid Kotlin names that clash with NSObject (`self`, `description`, `hash`, `class`) in anything Swift sees.
- **Still to do:** the physical devices (iPad host, iPhones, Pixel; none were attached), including Android, and a by-hand play test.

### Phase 5 (1v1 Arena spike) — done with auto-play

**Phase 5 (2026-11-17):**
- **Rules (shared Kotlin):** `ArenaHero` (each phone's own hero: arena HP, power, hand, weakness glowing 2 s on / 2 s off from `arenaWeaknesses`; `prepareCast` on the attacker, `receiveHit` on the target at arrival, tallies for results) and `ArenaRules` (result by KO, else HP %; pair rule). `balance.json` gained an `arena` block (3-minute match, 3 s countdown, glow timings) and per-class `arenaWeaknesses`. 63 JVM tests.
- **Lobby:** `arenaMatches` documents, `_id` {eventId, matchId}, `players` and `results` maps keyed by playerId; each phone upserts only its own key (`INSERT … ON ID CONFLICT DO UPDATE`), and the per-key MAP merge kept both entries. Players see "open matches nearby" and tap Join; creators can cancel. Hosts subscribe to `arenaMatches` too so they can relay it.
- **Streams:** a separate `StreamHub` (role arena) per match; both phones bind, the smaller peer key connects and sends ArenaHello, the other answers; 3 s countdown; ArenaState ~10 Hz, ArenaAim while dragging (INCOMING banner on the target in the card's element), ArenaCast → target applies → ArenaHit, ArenaKo; results written to my own key.
- **Screens:** Raid / Arena switch on the player (SwiftUI + Compose); Arena lobby, waiting, countdown, duel (opponent portrait with weakness glow ring, HP, timer, INCOMING, your HP / weakness / power / hand, drag-up or tap-then-target casting), result.
- **Verified (auto-play):** iPhone vs Mac, iPhone vs Pixel direct (median 19–35 ms), and iPhone (Bluetooth only) vs Pixel (Wi-Fi only) relayed through the iPad (median 87–100 ms, p95 ~160 ms, "routed"). Both phones agree on the winner every time.
- **Not done (prototype scope):** items, stuns, 2v2, self-heal cards, real out-of-range test with distance.
- Test switches: Apple `RR_ARENA=create|join` (+ `RR_AUTOPLAY`, `RR_CLASS`, `RR_TRANSPORTS`); Android `--es arena create|join`.

### Phase 4 (Raid slice) — playable; human feel check pending


**Phase 4 (2026-11-17):**
- **Rules (shared Kotlin):** `RaidRoom` (seats with power bar and hand, cast = power check → damage/freeze/Shatter, room cycle with a 3 s pause, `view()` for State) and `Hand` (hold 4, played card to the bottom). `balance.json` now has wire ids for cards and monsters, a `raid` block (hand size 4, next-room delay), and Fireball + Blizzard so the Mage has a real hand of 4. The Warrior deck is still 3 cards (its other design cards need monster attacks). 55 JVM tests.
- **Host (iPad/Mac):** SpriteKit scene at 480×360 (`RaidScene`): gray-box monster with weakness glow, frost overlay, HP bar, damage numbers, SHATTER! banner, combo counter, aim reticles, party lineup with placeholder portrait and power bar. `TableHost` seats players on Hello, answers Cast with CastResult (dedupe by cast_id), sends a tailored State to each phone at 10 Hz, PhaseChange on each room. RRNet can't link the Gradle-built RRShared, so it defines a `RaidRules` protocol and the host app adapts the Kotlin `RaidRoom` to it (`RuneRaidHostApp.swift`).
- **Phones (SwiftUI + Compose):** join with class (Warrior/Mage) and one of 4 placeholder portraits; monster strip (HP, glowing weakness with word + icon, FROZEN hint), cast feedback, power bar that refills between States, hand: drag a card up or flick it to cast, or tap a card then the monster (also an accessibility "Cast" action); aim reticle on the host while dragging. Network details folded into a "NETWORK" section.
- **Verified:** iPad host + iPhone 14 (Warrior) + Pixel 10a (Mage) with auto-play: 31 casts, 10 kills, 9 Shatters in 60 s, combos judged by arrival order across iOS and Android. Screens checked with `RR_SNAPSHOT=1` / `adb exec-out screencap`.
- **Still to do for the Phase 4 exit:** two or three people play it by hand and judge the 1.0 s combo window (auto-play reacts within ~100 ms, people won't).
- New test switches: Apple `RR_AUTOSTART=1` (host starts when the first player joins), `RR_AUTOPLAY=1`, `RR_CLASS=warrior|mage`, `RR_SNAPSHOT=1` (iOS: window PNG every 10 s to Documents/snapshots); Android `--es classId mage --ez autoPlay true`.

### Phase 3 (stream spike) — done except the large-room runs


**Phase 3 (2026-11-17):** StreamHub on both platforms (`apple/Packages/RRNet/Sources/RRNet/StreamHub.swift`, `android/net/.../StreamHub.kt`), same behavior: host binds `rr_ctrl` (reliable) + `rr_live` (unreliable); players connect with backoff 250 ms → 4 s and send Hello first; seq dedupe; Ping every 1 s both ways; streams closed after 3 s of silence; RTT CSV on every device; stats line in the console every 5 s.

- **Host** (RuneRaidHost, Mac/iPad): shows a 4-letter join code, writes `tables` {`_id`: {eventId: "dev", tableNo}, hostPeerKey, joinCode, status, updatedAt}, assigns slots on Hello (Welcome back), draws one dot per player from Aim, peer table with RTT/transport/msgs per second, "Show the mesh" toggle.
- **Players** (RuneRaidPlayer on iPhone/Mac, Android app): subscribe to `tables` for the event, observe by join code, connect, drag on the pad → Aim at 15 Hz. New `:android:net` module holds DittoService (moved from the app), StreamHub, TableClient.
- **Verified 2026-11-17:** Mac host + iPhone 14 + Pixel 10a at one desk, Wi-Fi on: both phones connected, Aim 14–16/s at the host from each, RTT median 9 ms (iPhone) / 42 ms (Pixel). Pixel kill → host closed its streams after 3 s → relaunch reconnected. Numbers in `docs/latency.md`.
- **SF-011 (S1):** Data Streams fail in server mode (Ditto server + development token): no NGN X.509 identity from the server (`MissingIdentity`, `no server certificate chain resolved`, `Rejected(PeerNotFound|HandshakeFailed)`). Apps now default to small peers + offline license; server sync is off until that's solved (opt in: `RR_USE_SERVER=1` / `dittoUseServer=true`).
- **iPad host runs (2026-11-17):** Wi-Fi on and Bluetooth only (Ditto Wi-Fi transports off in the app via `RR_TRANSPORTS=ble` / `--es transports ble`), iPad + iPhone 14 + Pixel 10a. Bluetooth only works across iOS/Android: Pixel ↔ iPad median ~105 ms, p95 ~170 ms; iPhone ↔ iPad ~58 / ~100 ms. Pixel ↔ iPad with Wi-Fi on was worse (median ~230 ms, p95 ~1 s); Run 6 traced it to Bluetooth running alongside Wi-Fi: Pixel on Wi-Fi LAN only gets median 18 ms, p95 ~90 ms. Phase 4 options in `docs/latency.md`. Tables in `docs/latency.md`.
- **Still to do for the Phase 3 exit:** the large-room runs (needs someone to carry devices). Combo/catch windows: keep (see `docs/latency.md`). Xcode GUI builds will ask once to trust the swift-protobuf plugin (RRNet now depends on RRProto); command-line builds pass `-skipPackagePluginValidation`.
- **Transport demo control (2026-11-17):** host "TRANSPORTS · WHOLE TABLE" picker (All / Wi-Fi / P2P Wi-Fi / Bluetooth) sends `SetTransports` (new message, field 40) to every phone, then switches the host 0.4 s later; phones joining a switched table get the table mode after Welcome. Each phone also has its own picker. "Tour" toggle (or `RR_TOUR=1`) cycles the table through all four modes, 20 s each. Host shows a card per player with big RTT, link names and a 60-second RTT graph; phones show the same for the host. Safety net: after a table switch, a phone that can't reach the host for 8 s reverts to All (needed for P2P Wi-Fi, where Android's Wi-Fi Aware can't reach an Apple host). "All" restores the transports Ditto started with. Verified on iPad host + iPhone 14 + Pixel 10a through two full tours: streams mostly survive a switch (Ditto reroutes); Wi-Fi: iPhone 5–15 ms, Pixel 12–16 ms; Bluetooth: 30–100 ms; P2P Wi-Fi: iPhone stays on, Pixel drops, reverts, and rejoins on the next mode (~17 s, mostly Bluetooth discovery).
- Test switches: Apple `RR_JOIN_CODE=ABCD RR_AUTOAIM=1 RR_TRANSPORTS=ble|lan|p2p RR_TOUR=1` (host) (scheme environment or `devicectl … -e`), Android `adb shell am start -n com.ditto.runeraid/com.ditto.runeraid.android.MainActivity --es joinCode ABCD --ez autoAim true --es transports ble|lan|p2p`.

### Phase 2 (shared rules) — done

**Phase 2 (2026-11-17):** `balance/balance.json` holds every game number: Warrior and Mage, 6 cards (Cleave, Shatter Strike, Flame Brand, Firebolt, Frost Lance, Arcane Spark), 1 grunt (Spore Toad, weak to Fire then Ice), weakness 2.0 s glow / 1.5 s dark, combo window 1.0 s, power 0–10 starting at 5, refilling 1/s. The `:shared` build embeds the file as a generated Kotlin constant, so every platform reads the same data without file access. Rules in `shared/src/commonMain/.../rules/`: `Balance` (parse + validate, kotlinx-serialization 1.12.0), `Weakness`, `PowerBar`, `Combat` (damage, freeze, Shatter), `Scaling`, `SeededRng` (SplitMix64, checked against reference values). 41 JVM tests. Mac host and Pixel (minified release) both print the engine's result at launch: `Spore Toad 84 HP; Frost Lance 36 (weakness), Cleave 24 (shatter), 24 HP left`.

Design calls made in code (revisit in playtests): the Shatter combo needs a Physical hit from a *different* player within 1.0 s of the freezing hit. Shatter Strike shatters any frozen target (×2, ends the freeze) but only scores as a combo under that same rule. A new freeze extends the old one and resets who set up the combo. A frozen monster doesn't attack; its weakness cycle keeps running. Multipliers stack (weakness ×3 × shatter ×2). Time is host milliseconds; the host applies casts in arrival order.

**Phase 1 (2026-11-17):** `messages.proto` generates Swift (`apple/Packages/RRProto`, swift-protobuf 1.41.0) and Kotlin (`android/proto`, Wire 7.2.2). `tools/fixturegen` writes 28 fixtures to `proto/fixtures`. Swift and Kotlin both decode every fixture to the expected values and re-encode identical bytes. All of it runs in `tools/build-all.sh`. Not yet used by the apps: RRProto joins the Xcode project and `:android:proto` joins the Android app in Phase 3. Xcode will then ask once to trust the swift-protobuf plugin; `xcodebuild` will need `-skipPackagePluginValidation`.

### Phase 0 (repo foundation) — done except the iPad player permission check

**CI deferred (2026-11-17):** no git remote until the app does something worth showing. Use `tools/build-all.sh` locally instead. `.github/workflows/ci.yml` is ready for when a remote is added.

**Exit check:** all apps build, launch on real devices, show their Ditto peer key, and see each other as remote peers. CI green.

## Do this first

1. ✅ **`tools/build-all.sh` prints `ALL BUILDS PASSED`** (2026-11-17, Xcode 27.2). It builds:
   - `shared-jvmTest`, `android-debug`, `android-release` (Gradle)
   - `RuneRaidHost` and `RuneRaidPlayer` × iOS simulator, iOS device, macOS (xcodebuild)
   - Logs: `build/logs/<name>.log`; summary: `build/logs/summary.txt`.
2. ~~Make the first git commit~~ (done). Keep checking `git status` shows no `ditto.properties` or `apple/Config/Secrets.xcconfig`.
3. ✅ **Device run (2026-11-17):** Mac host, Mac player, iPhone 14 player and Pixel 10a all start Ditto 5.2.0 with Data Streams on, show their peer key, and connect to each other and to the Ditto server (see table below). Still to do: host and player on an **iPad**.
   Was: run on real devices (iPad + Mac host, iPhone/iPad/Mac player, Pixel) and confirm the Phase 0 exit check. Simulators/emulators have no Bluetooth.
4. Log any Ditto-skill problems in `docs/skill-findings/` (rules in `AGENTS.md`), then write the Phase 0 summary in `FINDINGS.md`.

## What is verified vs not

| Area | State |
| --- | --- |
| Shared KMP rules (`shared/`) | ✅ `:shared:jvmTest` passed (Linux build, 2026-11-16) |
| Android debug + minified release | ✅ Built on the Mac (2026-11-17, Ditto 5.2.0) |
| Apple host + player, all destinations | ✅ Built: iOS device, iOS Simulator, macOS (2026-11-17, Xcode 27.2). Needed `ARCHS=arm64` (SF-009) |
| Kotlin/Native `RRShared` framework for Apple | ✅ Built by the Xcode pre-build phase (`./gradlew :shared:embedAndSignAppleFrameworkForXcode`) |
| Runtime on devices | ✅ Mac host, Mac player, iPhone 14 player, Pixel 10a (2026-11-17). ⏳ iPad not run |

Direct connections seen in 60 seconds of logs (2026-11-17). Every pair connected; all four also connected to the Ditto server over WebSocket.

| | Mac host | Mac player | iPhone 14 | Pixel 10a |
| --- | --- | --- | --- | --- |
| Mac host | — | Wi-Fi P2P (AWDL), TCP | AWDL, TCP, Bluetooth | TCP, Bluetooth |
| Mac player | | — | AWDL, TCP, Bluetooth | TCP |
| iPhone 14 | | | — | TCP, Bluetooth |

## Setup already done

- **Versions:** Ditto 5.2.0 (Swift `DittoSwiftPackage` exact; Kotlin `com.ditto:ditto-kotlin`), Kotlin 2.4.21, AGP 9.5.1, Gradle 9.8.2, compileSdk 37 / targetSdk 36 / minSdk 29, iOS 17 / macOS 14.
- **Apple project:** `apple/RuneRaid.xcodeproj` is checked in and is the source of truth (first generated by XcodeGen 2.47.0 from `apple/project.yml`, which is now reference only — don't regenerate over the project).
  - `RuneRaidHost`: one target, iPad (landscape) + native macOS.
  - `RuneRaidPlayer`: one target, iPhone (portrait) + iPad (all orientations) + native macOS.
  - Mac entitlements per target (`*-macOS.entitlements`): sandbox, network client/server, Bluetooth. Xcode's `ENABLE_*` sandbox build settings were corrected to match (network in/out YES, Bluetooth YES, camera NO) — keep them in sync with the entitlements files.
  - `LD_RUNPATH_SEARCH_PATHS[sdk=macosx*] = @executable_path/../Frameworks` added so DittoSwift loads on macOS.
  - `DEVELOPMENT_TEAM` is set in the project (set in Xcode).
  - Pre-build phase runs Gradle → needs a JDK visible to Xcode (`JAVA_HOME`, e.g. Android Studio's JBR).
- **Ditto config (git-ignored):** `ditto.properties` (Android) and `apple/Config/Secrets.xcconfig` (Apple) hold the database ID, connect URL, **development token** (the portal's current name — never "playground") and optional offline license. `apple/Config/Shared.xcconfig` is committed and must stay blank. In xcconfig, URLs are written `https:/$()/…`.
- **Data Streams:** enabled with `ngn_data_streams_enabled = true` only (no env vars, `ngn_sync_enabled` left at default). Swift starts sync on a 64 MB-stack thread.
- **Agent setup:** `AGENTS.md` holds all instructions (`CLAUDE.md` imports it). Skills live in `.agents/skills/` (56: 8 pinned Ditto skills via `tools/install-ditto-skills.sh`, Xcode skills via `xcrun agent skills export`, Android skills via `android skills add --all`) and are symlinked into `.claude/skills/` by `tools/link-skills.sh`.

## Known gotchas (already handled — don't undo)

- **Android Studio: open the repo root**, not `android/` or `android/app`. The run configuration is `android.app`.
- **Pixel asleep or locked:** Android blocks app network access, so Ditto login fails with `dns error … failed to lookup address`. Keep the screen on while testing.
- On a fresh install, grant Bluetooth and nearby-devices permissions on Android, and tap Allow for Bluetooth and Local Network on iOS. Debug shortcut: `adb shell pm grant com.ditto.runeraid android.permission.<NAME>`.
- In `Secrets.xcconfig`, write the URL as `https:/$()/host`. `https://host` becomes `https:` (the app now says so).
- `NSBonjourServices` needs `_http-alt._udp.` as well as `_tcp.` with Data Streams on (SF-010). Still open: the macOS apps log UDP mDNS `NoAuth` every 5 seconds; they connect anyway (TCP mDNS registers and browses fine, LAN TCP links form; the declarations and entitlements match native-app-config, and a minimal sandboxed probe registers `_http-alt._udp` without error, so the cause is in Ditto's NGN UDP DNS-SD call: SF-010, recheck 2026-11-28).

- R8 release build needs the `-dontwarn` rules in `android/app/proguard-rules.pro` (SF-006).
- Current AndroidX needs compileSdk 37 (SF-007).
- Ditto 5.1+ is arm64-only: pass `ARCHS=arm64` to `xcodebuild` for generic Simulator/macOS destinations. The project also sets it, but SwiftPM packages (RRNet) ignore that (SF-009).
- `DittoStatus` is `@MainActor`; create it inside main-actor code, not as a default argument.
- After opening the project, Xcode may add `ENABLE_*` sandbox settings with network/Bluetooth **off** — check them if Mac sync fails.

## Skill findings so far (`docs/skill-findings/FINDINGS.md`)

| ID | Sev | Status | Summary |
| --- | --- | --- | --- |
| SF-001 | S3 | Observed | Skills say Ditto doesn't document Swift Data Streams; the docs now do |
| SF-002 | S3 | Deprioritized | Kotlin 5.1.0 floor cites docs that now say 5.2.0 (irrelevant: we use latest) |
| SF-003 | S2 | Observed | Kotlin 5.2.0 sample uses deprecated NGN parameter names / env vars |
| SF-004 | — | Not a bug | `ngn_sync_enabled = false` matches the documented default |
| SF-005 | S3 | Observed | agent-skills issue template has no 5.2.x option |
| SF-006 | **S1** | Verified | Minified Android release fails in R8 with only the documented keep rules |
| SF-007 | S3 | Verified | "Pin compileSdk 36" conflicts with current AndroidX (needs 37) |
| SF-008 | S3 | Observed | Kotlin skill calls the development token a "playground" token |
| SF-010 | S2 (provisional) | Observed | With Data Streams on, Ditto also uses `_http-alt._udp.`; skills declare only `_tcp.` (macOS `NoAuth` still unexplained) |
| SF-009 | S3 | Verified | arm64-only note omits generic macOS builds and that `ARCHS` must be on the `xcodebuild` command line |
| SF-011 | **S1** | Verified | Data Streams fail in server-connected mode; skills show small-peers only |
| SF-012 | S3 | Verified | Kotlin skill says peer metadata only goes out at handshake; changes reach peers live |
| SF-013 | S3 | Verified | swift-sdk has nothing on `system:data_sync_info` |
| SF-014 | S2 | Observed | Kotlin: a second `presence.observe()` collector gets no first graph for seconds |

Full list: `docs/skill-findings/FINDINGS.md`.

Ready to file at getditto/agent-skills: SF-006 first, then SF-001, 003, 005, 007, 008, 009.

## Open items after Phase 0

- Prune unrelated Android skills from `.agents/skills/` (cars, TV, glasses, LiteRT, ML Kit, etc.) and re-run `tools/link-skills.sh`.
- Phase 1: protobuf codegen (swift-protobuf, Wire/javalite) from `proto/runeraid/v1/messages.proto`, cross-platform fixtures.
- Then Phase 2 (shared rules), Phase 3 (Data Streams spike + latency), per `docs/07-prototype-plan.md`.

## Links

- Design docs: `docs/README.md` · UI mockups: https://claude.ai/artifact/2kx43SyThVKkDQxupKL1Wo
- Ditto Data Streams: https://docs.ditto.live/sdk/latest/sync/data-streams · Ditto skills: https://github.com/getditto/agent-skills
