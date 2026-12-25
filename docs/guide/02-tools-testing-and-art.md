# 02 — Test switches, local testing, art and the skills process

How to drive the apps in test runs, read their logs, measure latency, make and install art, and follow the Ditto agent-skills test. As built on 2026-11-17. Repo build and install basics are in [01-repo-and-build.md](01-repo-and-build.md).

## Parallel simulations and lab installs

From the repo root on the lab Mac, run the full check in order. Each simulator runs many independent seeded matches in parallel. The Raid report covers all difficulty levels. The Arena report includes peer and host singles, plus all 64 ordered teams against every other team and themselves.

```sh
tools/build-all.sh &&
  ./gradlew :android:core:simulate &&
  ./gradlew :android:core:simulateArena &&
  python3 tools/install-lab.py
```

The last command previews the targets and verifies the packaged balance against the checkout. It needs both Xcode and Android platform tools. Use `--skip-model "Pixel 10"` on both the preview and install commands to leave all phones of that model available for manual review. Use the exact model shown in the preview. Disconnect any devices outside the lab before running `python3 tools/install-lab.py --install`. It checks the inventory again, then updates connected physical iPads with the host and connected iPhones and authorized Android devices with the player in parallel. It skips simulators, emulators and offline devices. A failed install exits with an error after the remaining devices finish. A matching balance file alone cannot verify source changes, so start with the build even for an art or UI change.

An install leaves the existing profiles in place. Launch the devices separately for the physical Raid and PvP checks below. Return the iPad to LABX and the phones to their original selections afterward.

## Test-run switches

Apple switches are environment variables (Xcode scheme environment, `SIMCTL_CHILD_<NAME>` for `xcrun simctl launch`, `devicectl device process launch -e '{"RR_…":"…"}'` or `DEVICECTL_CHILD_<NAME>` for devices, or plain env when you run a Mac app's binary). The shared schemes set none. Android switches are intent extras on `adb shell am start -n com.ditto.runeraid.player/com.ditto.runeraid.cocos.MainActivity …`, read in `MainActivity.onCreate`. They are also read in `onNewIntent` when the app is already running (the activity is `singleTop`; `am start` prints "intent has been delivered to currently running top-most instance"). Before that change, a running app dropped them and kept its saved bot mode's table. A `joinCode` equal to the table the phone is already at is ignored.

### Apple (environment)

All paths are under `apple/Packages/RRNet/Sources/RRNet/` unless shown.

**Where a phone starts.** A plain launch of either player app opens on the Main screen (guide 06): tap RAID W/HOST or ARENA PVP to reach a lobby, and SETTINGS or PRESENCE VIEWER for those screens (they are not in the lobbies or the fight any more). The switches that start play (`RR_JOIN_CODE`, `RR_ARENA`, `RR_ARENA_MOCK`, `RR_AUTOPLAY` and their Android extras) and a saved bot go straight to that mode; `RR_CONFIG`, `RR_MESH` and `RR_STATS` open their screen over the Main screen. After LEAVE or "Back to the lobby" the phone is in that mode's lobby, with a back arrow to the Main screen (Android: system Back too).

**Switches and System Configuration.** The System Configuration screen (the host's cog; SETTINGS on the phones' Main screen) saves demo choices on the device (difficulty, event, bot mode, radios), so a presenter no longer needs `RR_DIFFICULTY`, `RR_AUTOPLAY`, `RR_EVENT` or `RR_TABLE_LABEL` for demos. The switches still work and win for that launch only: they are never saved, so the next plain launch is back to the saved settings (`SettingsStore` in RRFormat's `DeviceSettings.swift`, `PhoneSettingsStore` / `BotModeStore` in `android/net/.../DeviceSettings.kt`; tests: `DeviceSettingsTests`, `DeviceSettingsTest`).

| Variable | Effect | Read in |
| --- | --- | --- |
| `RR_JOIN_CODE=ABCD` | Player: join this table at launch, skipping the Main screen (without the switch the phone opens on the Main screen and a remembered code only fills the CODE field) | `TableClient.swift` |
| `RR_HOST_CODE=ABCD` | Host: fix the 4-letter join code (first 4 chars, uppercased) so players can use `RR_JOIN_CODE` | `TableHost.swift` |
| `RR_AUTOSTART=1` | Host: start the room when the first player joins; `RR_AUTOSTART=3`: once three seats are filled (bots count), so several phones can join first | `TableHost.swift` (`autoStartSeats`) |
| `RR_AUTOPLAY=1` | Player: Raid = bot mode on for this launch, not saved (Good, class from `RR_CLASS`, table from `RR_JOIN_CODE` or the nearest one, hero "Bot <Class>"); Arena = auto-play; **together with `RR_TOURNEY`** (phase 4) it is neither: the phone auto-casts its tournament match (the shared `ArenaBot`, one cast per 1.5 s while live) and Raid bot mode is not started | `apple/RuneRaidPlayer/RuneRaidPlayerApp.swift`, `TableClient.startBot`, `ArenaClient.swift` |
| `RR_HOST_BOTS=warrior:good,cleric:expert` | Host: seat these host bots at launch (`class:casual\|good\|expert`, comma-separated), once per process however many windows appear (`HostBotSpec`, `LaunchOnce`) | `apple/RuneRaidHost/RuneRaidHostApp.swift` |
| `RR_DIFFICULTY=easy\|normal\|hard\|vote` | Host: System Configuration's difficulty for this launch, not saved. A fixed pick ignores phone votes, leavers and resets to the lobby; `vote` = the players' vote | `TableHost.init` (`HostSettings.applyLaunchSwitches`), `RaidRoom.setHostDifficulty` |
| `RR_EVENT=Name`, `RR_TABLE_LABEL=Table 4` | Event mode on with this event name (host and player) / table label (host), for this launch, not saved | `TableHost.init`, `TableClient.settings` |
| `RR_CONFIG=1` | Open System Configuration at launch (screenshots; the iPhone Duo simulator can't be tapped) | `HostLobbyView.swift`, `PlayerView.swift` |
| `RR_STATS=leaderboard\|claim` | Host: open the LEADERBOARD or the CLAIM screen at launch (the physical iPad can't be tapped from the Mac). Player: `RR_STATS=codes\|leaderboard` opens MY CODES or the LEADERBOARD | `HostLobbyView.swift`, `PlayerView.swift` |
| `RR_CLAIM_MODE=SCAN\|ENTER CODE\|SEARCH` | Host: pick the CLAIM tab | `ClaimViews.swift` |
| `RR_CLAIM_CODE=RR-…` | Host: prefill ENTER CODE (the code is hashed and looked up) | `ClaimViews.swift` |
| `RR_CLAIM_QUERY=name`, `RR_CLAIM_WINDOW=1 HOUR\|TODAY\|7 DAYS\|ALL` | Host: fill SEARCH | `ClaimViews.swift` |
| `RR_CLAIM_MARK=1` | Host: mark the first unclaimed hit claimed once, after waiting up to 20 s for the record to sync. Test launches only | `ClaimViews.swift` |
| `RR_REMOVE_BOT_RECORDS=list\|1` | Host, this launch only, once per process (like every launch switch: `LaunchOnce`; the Mac apps have one window), never saved: lab clean-up of records played only by bots. Waits up to 60 s for Ditto and the stats rules, then a fixed 20 s (`BotRecordsCleanup.settleSeconds`) that gives records from the mesh time to arrive; anything that arrives later is left, so check the found count in the log and run it again if needed. Then it counts. **`list` is the dry run:** it logs `stats: RR_REMOVE_BOT_RECORDS=list: would remove N raids and M Arena matches (nothing removed)` and then one line per record (raid: host code/run id, start time, event, table, difficulty, each player's hero name with `(bot)`; Arena match: match id, play time, event, both hero names) and removes nothing. **`1` removes** (no dialog) and logs `found N raids, M Arena matches; removed …` (an error line with the failure text if a delete failed). Every outcome logs a line; if the count is not ready it logs an error line `not ready …`. **Recipe: `list` first, read it, then `1`.** Same action as System Configuration → PRIZES → REMOVE BOT-ONLY RECORDS (guide 10). The Mac host and simulators share the lab mesh, so only launch `1` where removal is meant | `RuneRaidHostApp.swift` (`BotRecordsCleanup`) |
| `RR_AUTOAIM=1` | Player: move the aim dot in a circle (latency runs, no finger needed) | `TableClient.swift` |
| `RR_CLASS=warrior\|mage\|cleric\|rogue` | Player class (default `warrior`); also the class for `RR_HERO` | `TableClient.swift`, `Characters.swift` |
| `RR_HERO=Name` | Select the saved hero with this name, or create it (`HeroSwitch`, RRFormat; Android twin for `--es hero`). With `RR_CLASS` (`--es classId`) it selects a hero with that name **and** class; if the only one with that name has another class, it leaves that hero alone and creates a new one of the class asked for. No class given: the first hero with the name, else a new warrior | `Characters.swift`, `HeroSwitch.swift` |
| `RR_RENAME_AFTER=20:Beta` | Rename the selected hero after 20 s (tests live presence-metadata updates) | `Characters.swift` |
| `RR_ARENA=create\|join` | Player: switch to Arena and create a match, or join the first open one | `ArenaClient.swift`, `PlayerView.swift` |
| `RR_ARENA_STAGE=<id>` | Player: force the PvP arena (backdrop and the name in the countdown) for this launch, not saved; ids as in `ArenaStage.all` (e.g. `lava_bridge`). An unknown id is ignored and the match seed picks (`ArenaStage.pick`) | `ArenaClient.swift`, `ArenaView.swift` |
| `RR_ARENA_MOCK=2v2` | Player: opens the Arena duel at once with look-only 2v2 mock state, as Android's `--es arenaMock 2v2`: opponents Vex and Mara, teammate Gorin above you, your hand from your class's Arena deck, "Gorin hit Vex with Smite: 12"; no networking, casts go nowhere; power and HP tick until `leave()` stops the ticker. For this launch, never saved (the RAID / ARENA choice isn't changed). Arena lava_bridge unless `RR_ARENA_STAGE` is given | `RuneRaidPlayerApp.swift`, `ArenaClient.startMock` |
| `RR_ARENA_SUDDEN=20` | Player, Arena test: my hero is knocked out 20 s into the match (`ArenaHero.testKnockOut`), to see a knockout on real devices; on both phones with `RR_ARENA_DELAY`, a double knockout. Android: `--es arenaSudden 20` | `ArenaClient.swift`, `ArenaClient.kt` |
| `RR_ARENA_DELAY=1000` | Player, Arena test: every Arena rr_ctrl message except ArenaHello and ArenaStart reaches this phone 1 s late (a slow link), so two knockouts a moment apart cross in flight while the start stays in step. Android: `--es arenaDelay 1000` | `ArenaClient.swift`, `ArenaClient.kt` |
| `RR_TRANSPORTS=ble\|lan\|p2p\|all` | Start with only Bluetooth, Wi-Fi LAN, or P2P Wi-Fi (or all) | `Transports.swift` (`TransportMode.fromEnvironment`), applied in `DittoBootstrap.swift` |
| `RR_TOUR=1` | Host: start the transport tour at launch (all four modes, 20 s each) | `apple/RuneRaidHost/RuneRaidHostApp.swift` |
| `RR_FANOUT=1` | Host: send State to phones without a seat too; fan-out measurements. A phone that finds no seat is not refused (it keeps `rr_ctrl` + `rr_live`) and gets slot 0's State at 10 Hz; seated phones are unaffected. The host logs `fanout: <n> peers with rr_live, <sent>/s sent, <refused> refused` every 5 s; a phone without a seat ignores the State on screen (both platforms). **Side effect:** a phone without a seat still gets the run's phase changes, so it records the run and saves a prize claim code for a raid it did not play. Those codes can't be claimed (the host holds no hash for them) and only clutter MY CODES, so clear them after a fan-out test. With the switch off a phone without a seat is refused and leaves. When WATCH is built (tournament phase 5), keep spectators out of run records | `TableHost.swift` (`fanoutTest`) |
| `RR_TCP_LISTEN=4040` | Host or player: open a Ditto TCP listener on `0.0.0.0:<port>` (Android emulator access) | `DittoBootstrap.swift` |
| `RR_TCP_LISTEN_LOCAL=1` | With `RR_TCP_LISTEN`: bind the listener to `127.0.0.1`, so only processes on this Mac (simulators) can connect | `DittoBootstrap.swift` |
| `RR_TCP_CONNECT=127.0.0.1:4040` | Host or player: connect to a TCP listener (`connect.tcpServers`; `host:port` only, else ignored and logged). An isolated host + phone on two simulators: host `RR_TRANSPORTS=ble RR_TCP_LISTEN=4040 RR_TCP_LISTEN_LOCAL=1`, phone `RR_TRANSPORTS=ble RR_TCP_CONNECT=127.0.0.1:4040` (simulators have no Bluetooth, so they are each other's only peer; the phone logs `tourney: 1 peer(s) in presence`) | `DittoBootstrap.swift`, RRFormat `TcpAddress` |
| `RR_TOURNEY=1v1\|2v2` | Host: PVP TOURNAMENT mode and OPEN REGISTRATION in that format at launch, or keep the registration a relaunch re-adopted (`tourney: RR_TOURNEY=…: registration <id> is already open; kept`). (Until phase 7 `2v2` also unlocked the 2V2 choice; the choice is open to everyone now.) Exact words only (`2V2` is ignored with an error log). Ignored, with a log line (`tournament <id> is running; kept`), while a tournament is running (relaunch order for a saved running one: older than 24 h is forgotten first, then another build's is cancelled, then a Raid table in use holds it, else it shows the RESUME card, phase 6); ignored too while the saved registration from the last launch is unresolved (`TournamentHost.launchState` is not `ready`) and when the Raid table is in use (`RR_HOST_BOTS`, seated just before it; the host stays in RAID). A registration resolved late (after the Raid table emptied) skips this launch's `RR_TOURNEY` / `RR_TOURNEY_BOTS` | `TourneySwitch.host`, `TournamentHost.applyLaunchSwitches` |
| `RR_TOURNEY=cancel` | Host: once the saved registration from the last launch is resolved (re-adopted, forgotten or cancelled after the timeout), CANCEL the open registration through the same `cancel()` as the button (the same write, `cancelled <id>` in the log), then switch back to RAID once the write succeeded (`tourney: RR_TOURNEY=cancel: cancelled tournament <id>; the host is in RAID`). With none open (or the saved one held because the Raid table is in use) it does nothing but log `tourney: RR_TOURNEY=cancel: no registration or running tournament is open (…); nothing cancelled`. A tournament that just finished in the same launch (`RR_TOURNEY_ADVANCE` recorded the final) has nothing to cancel: it presses NEW TOURNAMENT and goes back to RAID, logged `tourney: RR_TOURNEY=cancel: tournament <id> is over; nothing to cancel; the host is in RAID`. Runs after `RR_TOURNEY_BOTS` and `RR_TOURNEY_REMOVE`. Phase 3: it also cancels a **running** tournament (`cancelling running tournament <id>`), the same CANCEL as the button. Use it to close a test tournament on the physical iPad host without a hand at the iPad, then relaunch with only `RR_HOST_CODE=LABX`. A running tournament whose document hasn't arrived within the 20 s wait is held, not cancelled, and the 5 s retry shows its RESUME card later: the launch switches have already run by then, so this cancel only logs "nothing cancelled" and the card stays with no switch to cancel it (press CANCEL TOURNAMENT, or relaunch with the switch again). Phase 6: on a RESUME card it cancels the tournament without resuming it (`cancelling running tournament <id> (not resumed, from the RESUME card)`) and wins over every switch that implies RESUME. Check the log for the `cancelled tournament` line; if it isn't there, relaunch with `RR_TOURNEY=cancel` again | `TourneySwitch.host`, `TournamentHost.applyLaunchSwitches` |
| `RR_TOURNEY_REMOVE=<playerId>[,<playerId>…]` | Host, needs an open registration (logged and ignored otherwise): REMOVE those entries at launch, as the button (`Tourney.removalDocument`; no un-remove). Ids are trimmed, each once; test bots are `bot-<device code>-<n>`, a phone's id is in its `tourney:` log lines. Runs after `RR_TOURNEY_BOTS`, before `RR_TOURNEY=cancel` | `TourneySwitch.removals`, `TournamentHost.applyLaunchSwitches` |
| `RR_TOURNEY_START=1` | Host, phase 3: press START TOURNAMENT through the same `start()` as the button once the open registration's bracket is full, after `RR_TOURNEY_BOTS` / `RR_TOURNEY_REMOVE`. It waits up to 10 s for the bracket to fill and, with `RR_TOURNEY_REMOVE` in the same launch, for the removals' writes to land and the removed entries to leave this device's board (`TourneySwitch.removalsLanded`; before, START could freeze a removed entrant in), then for START's write. Logged and ignored when the bracket isn't full (`tourney: RR_TOURNEY_START: the bracket is not full (7 registered · 1 more fills a bracket of 8, …); not started`) or no registration is open (`… no registration is open (running); not started`). Success logs `tourney: started <id>: 8 players, 7 matches` | `TourneySwitch.start`, `TournamentHost.applyStartSwitch` |
| `RR_TOURNEY_ADVANCE=<n>\|all[:bots]` | Host, phase 3: record the next n results (or all) of the running tournament as **test results** (`how: "test"`; no match is played; for played matches use `RR_TOURNEY_PLAY`), in play order. People beat bots unless `:bots`; otherwise a seeded coin. Waits for the running document when the host just relaunched (it implies RESUME and waits for it to land) or START is in flight; stops at once with `no tournament is running (…); nothing recorded` otherwise. A relaunch offers RESUME (this switch presses it), so `ADVANCE=1` on each relaunch moves it one match. The final's result writes the champion and `done` (`tournament <id> is over; champion <team id>`) and clears the saved tournament | `TourneySwitch.advance`, `TournamentHost.applyAdvanceSwitch` |
| `RR_TOURNEY_PLAY=auto` | Host, phase 4 (1v1; 2v2 since phase 7): the host presses NEXT MATCH and START MATCH itself until the champion, every 0.5 s (bots are always ready; a person's phone must be ready, so a match with a phone waits for it). Needs a running tournament: it waits for the document like ADVANCE. **Order at launch:** resume, `RR_TOURNEY`, `RR_TOURNEY_BOTS`, `RR_TOURNEY_REMOVE`, `RR_TOURNEY_START`, `RR_TOURNEY_ADVANCE`, `RR_TOURNEY_PLAY`, then `RR_TOURNEY=cancel` (**cancel wins**: with both, PLAY is logged and ignored). A value other than `auto` is logged and ignored. A relaunch offers RESUME (this switch presses it) and a live match is called again from the start. After a result it waits 4 s (`TourneyMatchClientCore.resultMs`) before START MATCH. A whole 1v1 of 8 bots takes about 21 minutes. Logs: `tourney: RR_TOURNEY_PLAY: playing tournament <id> to the end`, `tourney match: called / live / result / replay …` | `TourneySwitch.play`, `TournamentHost.applyPlaySwitch`, `TourneyMatchCore.autoPlay` |
| `RR_TOURNEY=resume` | Host, phase 6: press RESUME once the RESUME card shows, i.e. a relaunch found its saved tournament `running` (before the card, the host re-adopted it with no button). **These switches imply it**, each only with a valid value: `RR_TOURNEY_ADVANCE`, `RR_TOURNEY_PLAY=auto`, `RR_TOURNEY_FORFEIT=auto`, `RR_TOURNEY_RESTART`, `RR_TOURNEY_CORRECT` (a bad value implies nothing). **`RR_TOURNEY=cancel` wins**: it cancels the tournament from the card without resuming it. The switches after it wait up to 20 s for RESUME and the live to called reset to land. Logs: `tourney: running tournament <id> found at launch: RESUME card shown; nothing is written …`, `tourney: <switches> implies RESUME: pressing RESUME on <id>`, `tourney: RESUME <id>: writing its host document`, `resumed running tournament <id>: its host document landed; serving it`, then `its live match is called again` when one was live. `RR_TOURNEY=resume` with no card logs `nothing to resume` (or "pressed once it shows" while the launch is unresolved) | `TourneySwitch.host`, `TourneySwitch.impliesResume`, `TournamentHost.offerResume`, `resume` |
| `RR_TOURNEY_NOSHOW=<seconds>` | Host, phase 6: the no-show hint clock, whole seconds 5 to 600, default 60. Applied at once. A bad value is logged (`RR_TOURNEY_NOSHOW=… is not 5…600 seconds; the clock stays 60 s`) and ignored | `TourneySwitch.noShowMs`, `TournamentHost.applyNoShowSwitch` |
| `RR_TOURNEY_FORFEIT=auto` | Host, phase 6 (2v2 since phase 7): press FORFEIT once per match for the first person seat whose no-show clock has run out, in 2v2 for that seat's team (never for bots; a staff press cancels it). Only the exact word `auto`. Needs the tournament shown (it waits for the document and implies RESUME). Log `tourney: RR_TOURNEY_FORFEIT=auto: FORFEIT is pressed for a seat whose no-show clock runs out`. Use with `RR_TOURNEY_NOSHOW` (30 s against a just-relaunched hardware host) to see a no-show without waiting a minute. The clock starts when the engine first sees the match called, so the phones' reconnect to a relaunched host (10–14 s observed on the lab phones, phase 7 Task 9) counts against it; with 10 s the present team was forfeited | `TourneySwitch.forfeit`, `TournamentHost.applyStaffSwitches`, `TourneyMatchCore.autoForfeit` |
| `RR_TOURNEY_RESTART=<seconds>` | Host, phase 6 (2v2 since phase 7): press RESTART MATCH once, that many seconds (1 to 600) into the first match that goes live; logged as not pressed if that match ended first. Implies RESUME. A bad value is logged and ignored | `TourneySwitch.restartMs`, `TourneyMatchCore.restartAfterMs` |
| `RR_TOURNEY_CORRECT=<matchId>:a\|b\|again` | Host, phase 6 (2v2 since phase 7): one CHANGE RESULT once the tournament's document has loaded, e.g. `r1m0:b` (side B wins) or `r2m0:again` (PLAY AGAIN); match ids are `r<round>m<index>`. The rule can refuse it (a match that is not done, a fed match that has started: logged `staff: CHANGE RESULT … refused`). Implies RESUME. A bad value is logged and ignored | `TourneySwitch.correct`, `TournamentHost.applyStaffSwitches` |
| `RR_TOURNEY_SLOW_WRITES=<ms>` | Host, phase 6: hold each staff write (FORFEIT, RESTART, CHANGE RESULT) and each of RESUME's two writes this many ms (0 to 30000, digits only) **before** it goes to Ditto, so its answer and the document change both come that much later: "Saving the result…" and, past 15 s, "Still saving" can be seen with the buttons greyed. The hold is logged (`RR_TOURNEY_SLOW_WRITES: holding … for n ms`); a CANCEL during it still wins. The switches after an implied RESUME wait 20 s plus both RESUME holds (`TourneySwitch.resumeWaitMs`). A bad value is logged and ignored (full speed) | `TourneySwitch.slowWritesMs`, `TournamentHost.slowWrite` |
| `RR_TOURNEY_WATCH_CAP=<n>` | Host, phase 5: how many phones may watch a tournament match at once, 0 to 40, default 4 (fighters are not counted; safe on LAN in the phase-5 iPad measurement, `docs/tournament-fanout.md`; while the host is on Bluetooth only (the table switched with `TableHost.tableTransports`, or the host's own radios: System Configuration's NETWORK, `RR_TRANSPORTS=ble`) the cap in force is 0 by itself unless `RR_TOURNEY_WATCH_CAP` was given at launch (`TourneyMatchCore.effectiveWatchCap`, logged), because on Bluetooth alone even the fighters failed once the other entrants' phones were on the mesh; staff set nothing, the switch stays as an override). **0 does not mean "off"**: the host answers "full", so phones show "Watching is full" and try again every 15 s. A bad value is logged (`RR_TOURNEY_WATCH_CAP: …`) and the default kept. Applied first when the launch switches run. | `TournamentHost.applyWatchCapSwitch`, `TourneySwitch.watchCap` |
| `RR_TOURNEY=register\|create\|solo\|join:CODE` | Player: open the Tournament lobby at launch and act in the newest open tournament with the selected hero, polling every 0.5 s until one appears. `register` enters the newest joinable **1v1**; `create`, `solo` and `join:CODE` act in the newest joinable **2v2** (`join:CODE` keeps looking for up to 10 s while the answer is "No team with that code.", e.g. a partner launched together with its creator; any other refusal shows its line and stops). Done at once when the phone is already in the wanted state. Exact lower-case words; the code is trimmed and upper-cased. Android: `--es tourney …` | `TourneySwitch.phone`, `TournamentClient.applyLaunchSwitch` |
| `RR_TOURNEY_WATCH=1` | Player, phase 5: press WATCH whenever the ladder shows it, so a phone nobody can tap can watch (it needs an entrant that is not in the called or live match, e.g. one that is out). Twin `--ez tourneyWatch true`. | `TournamentClient` |
| `RR_TOURNEY_BOTS=<n>\|<class>,<class>+<class>` | Host, needs an open registration (logged and ignored otherwise; it waits up to 20 s for the tournament document to load): write test entries for bots. `<n>` = n solos in class order, cycling, at most 40 (past the 32 limit, to test the waiting list); a list = one bot per class id, `a+b` = one prebuilt 2v2 team with a fresh code (in 1v1 both are written as solos). An unknown class is dropped; `a+b+c` is dropped whole. Bot ids restart at 1 on every launch (`bot-<device code>-<n>`), so **a relaunch with the switch rewrites the same bot entries** (each gets a new place in line) instead of adding more, and a bot the host removed stays removed | `TourneySwitch.bots`, `TournamentHost` |
| `RR_HOST_SCREEN=tutorial\|raid\|tournament` | Open the server tutorial, Raid table or tournament at launch | `HostLobbyView.swift` |
| `RR_MESH=1` | Open the mesh graph at launch (host lobby and player) | `HostLobbyView.swift`, `PlayerView.swift` |
| `RR_DROP_LIVE=20:close\|abandon\|dup\|orphan` | Player: once, 20 s after `rr_live` connects, drop only `rr_live` (`rr_ctrl` untouched): `close` closes it, `abandon` forgets it without closing (half-open, the host keeps its end), `dup` tries a second `rr_live` while the first is open, `orphan` closes it and gives the next 3 `rr_live` connects a 25 ms handshake timeout (the host opens, the phone times out). Reconnect tests ([03 §Silence](03-networking.md)) | `StreamHub.swift` (`testDrop`) |
| `RR_SPLASH=0` | skip the launch splash for this launch (Android `--ez splash false`); otherwise it covers the first ~2.8 s of every cold launch, so a tap or screenshot right after launch hits the splash | `LaunchSplash.swift` / `LaunchSplash.kt` |
| `RR_SNAPSHOT=1` | iOS only: save the key window to `Documents/snapshots/NNN.png` every 10 s (no-op on macOS) | `DebugSnapshots.swift` |
| `RR_USE_SERVER=1` | Use the Ditto server (connect URL + token) even when an offline license is set. Data Streams then fail (SF-011) | `DittoSettings.swift` |

### Android (intent extras)

| Extra | Effect | Read in |
| --- | --- | --- |
| `--es joinCode ABCD` | Set the join code and join | `MainActivity.kt` |
| `--es classId mage` | Player class; also the class for `hero` | `MainActivity.kt` |
| `--es hero Name` | Select the saved hero with this name (and `--es classId`'s class, when given), or create it with a random portrait; the same rule as `RR_HERO` (`HeroSwitch`) | `MainActivity.kt`, `HeroSwitch.kt` |
| `--ez autoPlay true` | Raid: bot mode on for this launch, not saved (Good; class from `classId`, table from `joinCode` or the nearest one). Arena: auto-play; **together with `--es tourney …`** (phase 4) the phone auto-casts its tournament match and Raid bot mode is not started (`TournamentWiring.startsRaidBot`) | `PlayerNavigation.kt` (`startBot`), `TournamentWiring` |
| `--es event Name` | Event mode on with this name, for this launch (not saved) | `MainActivity.kt`, `TableClient.launchEvent` |
| `--es effects auto\|full\|reduced` | The effects for this launch, not saved (Auto follows Game Mode: full only in performance mode; guide 06). Apple twin: `RR_EFFECTS=auto\|full\|reduced` (Auto: full unless Low Power Mode or heat) | `MainActivity.kt`, `TableClient.launchEffects`, `EffectsChoice.fromArg` |
| `--ez config true` | Open System Configuration at launch | `MainActivity.kt` |
| `--es stats codes\|leaderboard` | Open MY CODES or the LEADERBOARD at launch | `MainActivity.kt` |
| `--ez autoAim true` | Circle the aim dot | `MainActivity.kt` |
| `--es arena create\|join` | Arena mode; create, or join the first open match | `MainActivity.kt` |
| `--es arenaStage <id>` | Same as `RR_ARENA_STAGE` | `MainActivity.kt`, `ArenaStage.pick` |
| `--es arenaMock 2v2` | Opens the Arena duel at once with look-only 2v2 mock state: two opponents (Vex, Mara), a teammate (Gorin) above you, your hand from your class's Arena deck, "Gorin hit Vex with Smite: 12"; no networking, casts go nowhere; power and HP tick. For this launch, never saved. Arena lava_bridge unless `--es arenaStage` is given. Real matches stay 1v1 | `MainActivity.kt`, `ArenaMock` (android/net), `ArenaClient.startMock` |
| `--es arenaReplay rogue_mage_v1` | Android-only Stage 0 deterministic 1v1 parity replay: Rook (rogue) vs Vex (mage), fixed seed/casts/aims, normal countdown and Compose Arena UI, golden local defeat at 28,500 ms. No Arena streams, match/result documents, claims, protobuf traffic, or saved hero changes; process-wide DittoService still starts. Unknown ids and repeated intents during a match are inert. Contract: `android-cocos/REPLAY.md` | `android/core/.../replay/ArenaReplay.kt` (C++ `cpp/rules/src/replay/ArenaReplay.cpp`), `ArenaReplayRunner`, `ArenaClient.startReplay` |
| `--es transports ble\|lan\|p2p\|all` | Start with only these transports (`TransportMode.fromArg`). Handed to Ditto before it opens and applied before `sync.start()` (with `--es tcpConnect`, below), so on a cold start Ditto opens a short wait (tens to hundreds of ms, at most 2 s) after the Cocos activity's `onCreate` | `PocNetworkingLauncher.kt` (kotlinDitto), `DittoService.setLaunchNetwork`, `android/core/.../TransportMode.kt` |
| `--es tcpConnect 10.0.2.2:4040` | Connect straight to a TCP host: adds the address to the transport config's `connect.tcpServers` (twin of `RR_TCP_CONNECT`); works with any transports, also `--es transports ble` (SF-025: the old `TRANSPORTS_DISCOVERED_PEERS` route did not connect with LAN off in our run) | `PocNetworkingLauncher.kt` (kotlinDitto), `DittoService.connectTcp` |
| `--es tourney register\|create\|solo\|join:CODE` | Open the TOURNAMENT page and act in the newest open tournament, as `RR_TOURNEY` on a phone; applied after `--es hero` so the selected hero is the one that registers. Wins over the Main screen, not over a Raid table (`--es joinCode`, or a table in play), the mesh, System Configuration or the stats screens. A bad value opens the Main screen. **Read only when the activity is created afresh** (`MainActivity.onCreate` with no saved state runs `PocNetworkingLauncher.onCreate`; a recreation keeps the open pages): `PocNetworkingLauncher.onNewIntent` re-runs only Arena intents (as for `--es joinCode`), so force-stop first (`adb shell am force-stop com.ditto.runeraid.player`) or use `am start -S`. The `cppDitto` flavor ignores it (no tournament) | `LaunchExtras.kt`, `TournamentWiring` (`CocosTournament.kt`), core `TournamentSwitch.kt`, net `TournamentClient.applyLaunchSwitch` |
| `--ez tourneyWatch true` | Press WATCH whenever it shows (phase 5; twin of `RR_TOURNEY_WATCH=1`), this launch only (read when the activity is created afresh, as `--es tourney`) | `LaunchExtras.kt`, `TournamentWiring.applyLaunch`, net `TournamentClient.autoWatch` |
| `--es dropLive 20:close\|abandon\|dup\|orphan` | Same as `RR_DROP_LIVE` | `MainActivity.kt`, `StreamHub.setTestDrop` |

Android has no extras for `RR_MESH`, `RR_RENAME_AFTER`, `RR_SNAPSHOT` or `RR_USE_SERVER`. Server mode on Android is a build-time setting: `dittoUseServer=true` in `ditto.properties` (or `DITTO_USE_SERVER`), read by `android/app/build.gradle.kts`.

**Restoring a phone's prefs backup.** If you back up a phone's prefs file (or plist) before a test and put it back afterwards, drop the `claimCodeNext` key (and `claimCodeNextRun`) from the restored file. Otherwise the phone gets back a claim code that a run already used and spends it again: two runs then share one hash, and a lookup finds both (seen on the Fold5 in the event-stats work). The app makes a fresh code when the key is missing. On iOS, restore prefs with the app's own code or reinstall, not by copying the plist (see STATUS). Test runs also leave `runs`, `arenaResults` and `claims` records in the mesh; see `09-known-gaps.md`.

## Multi-device local test (one Mac)

Small-peers mode needs an offline license in `Secrets.xcconfig` and `ditto.properties` (see [01](01-repo-and-build.md#secrets-never-commit)). Build first (`tools/build-all.sh`, or the single `xcodebuild` lines with `-derivedDataPath build/DerivedData`).

```bash
P=build/DerivedData/Build/Products
# 1. Host on the Mac, fixed code, auto-start, TCP listener for the emulator
RR_HOST_CODE=ABCD RR_AUTOSTART=1 RR_TCP_LISTEN=4040 \
  "$P/Debug/RuneRaidHost.app/Contents/MacOS/RuneRaidHost" &

# 2. Player on an iOS simulator (find UDIDs with: xcrun simctl list devices booted)
xcrun simctl install <UDID> "$P/Debug-iphonesimulator/RuneRaidPlayer.app"
SIMCTL_CHILD_RR_JOIN_CODE=ABCD SIMCTL_CHILD_RR_HERO=Alpha SIMCTL_CHILD_RR_CLASS=mage \
SIMCTL_CHILD_RR_AUTOPLAY=1 SIMCTL_CHILD_RR_SNAPSHOT=1 \
  xcrun simctl launch --console <UDID> com.ditto.runeraid.player

# 3. Player on the Android emulator, straight to the Mac host
./gradlew :android-cocos:app:installKotlinDittoDebug
adb shell am start -n com.ditto.runeraid.player/com.ditto.runeraid.cocos.MainActivity \
  --es tcpConnect 10.0.2.2:4040 --es hero Beta --es classId rogue --es joinCode ABCD --ez autoPlay true
```

**Isolated from the lab mesh** (no device on the Wi-Fi can join): a host on an iPad simulator with `SIMCTL_CHILD_RR_TRANSPORTS=ble SIMCTL_CHILD_RR_TCP_LISTEN=4040` (simulators have no Bluetooth, and with LAN off nothing advertises the port), an iPhone simulator player with `SIMCTL_CHILD_RR_TRANSPORTS=ble SIMCTL_CHILD_RR_TCP_CONNECT=127.0.0.1:4040`, and the emulator with `--es transports ble --es tcpConnect 10.0.2.2:4040`. On Android both switches of the launch intent are applied before `sync.start()` (`DittoService.setLaunchNetwork`, the twin of Swift applying `RR_TRANSPORTS` in `DittoBootstrap.open`), so even a fresh install with nothing saved never runs LAN/mDNS. The price is a short wait on every cold start: Ditto opens only after `MainActivity.onCreate` has handed the switches over (tens to hundreds of milliseconds; at most 2 s if nothing arrives); the log shows `transports: Bluetooth` and `direct TCP peer` before `Ditto 5.2.0 started`. A switch sent later with a new intent (the app already running) applies only after start, with LAN running until then, so start the app fresh for an isolated run (`am force-stop` first). The emulator is not cut off from the Mac's LAN: with LAN on it does find lab devices over mDNS (2026-11-27). Each log then lists only these peers (`tourney: N peer(s) in presence: …` on the phones, `remote.peer_id=` on the host). Checked 2026-11-27 (PvP Tournament phase 2 Task 8).

**A bracket run (PvP Tournament phase 3; the recipes that worked, 2026-11-28).** Host smoke tests (START, the ladder, ADVANCE, CANCEL, relaunch) run on an **iPad simulator host, never the Mac host**: the Mac's Bluetooth reaches the lab devices and would put a test tournament on the lab phones. Same isolation as the registration run below; read every log for `TCP listener on 127.0.0.1:4040`, `transports: Bluetooth` and no `remote.peer_id` you don't own.

```bash
# Host (iPad simulator): 1v1 registration with 6 bots, START as soon as two phones make 8
SIMCTL_CHILD_RR_TRANSPORTS=ble SIMCTL_CHILD_RR_TCP_LISTEN=4040 SIMCTL_CHILD_RR_TCP_LISTEN_LOCAL=1 \
SIMCTL_CHILD_RR_TOURNEY=1v1 SIMCTL_CHILD_RR_TOURNEY_BOTS=6 SIMCTL_CHILD_RR_TOURNEY_START=1 \
SIMCTL_CHILD_RR_HOST_CODE=TSTX SIMCTL_CHILD_RR_SPLASH=0 xcrun simctl launch --console <HOST_UDID> com.ditto.runeraid.host
# iPhone simulators: SIMCTL_CHILD_RR_TOURNEY=register with RR_HERO / RR_CLASS as in the registration run
# Later: relaunch the host with only the isolation switches plus RR_TOURNEY_ADVANCE=2 (then all, or all:bots), and finally RR_TOURNEY=cancel
```

What to look at: the phones' "Your next match: …, N matches from now" moves with each ADVANCE; a phone relaunched with another hero (`RR_HERO=Zed`) writes no entry (no `wrote tournamentEntries` line) and still shows the frozen hero; the last ADVANCE ends with "Champion: …" and the card "Over · Champion: …"; a 2v2 run (`RR_TOURNEY=2v2`) shows "Your partner: …". Delete the simulators afterwards.

**On the physical lab (Task 8 recipe).** The lab iPad mini is the host, driven only by launch switches because it can't be tapped from the Mac: `xcrun devicectl device process launch -e '{"RR_HOST_CODE":"LABX","RR_TOURNEY":"1v1","RR_TOURNEY_BOTS":"6","RR_TOURNEY_START":"1"}' com.ditto.runeraid.host`, phones on Android by `adb -s <serial> shell am start … --es tourney register --es hero Vex --es classId mage` (list serials with `adb devices -l`). Then relaunch the iPad with `RR_TOURNEY_ADVANCE=2`, `all:bots`, and screenshot each phone. **Restore afterwards:** `RR_TOURNEY=cancel` once (after an `all` that recorded the final there is nothing to cancel: it goes back to RAID, logged `… is over; nothing to cancel; the host is in RAID`), then relaunch the iPad with only `RR_HOST_CODE=LABX`; restore each phone's prefs from the backup taken before the run, and revoke any runtime permissions you granted with adb. A physical lab phone sees every host on the lab mesh, so cancel the test tournament before another run (an older registration of the same host is hidden by the lobby's newest-document rule, but a stale one from another launch can still list for a moment).

**A whole 1v1 tournament (PvP Tournament phase 4; recipes that worked, 2026-11-29).** Same isolation as the bracket run (an iPad simulator host, never the Mac host). The host plays itself with `RR_TOURNEY_PLAY=auto`; a phone that registers with `RR_AUTOPLAY=1` / `--ez autoPlay true` together with `RR_TOURNEY=register` / `--es tourney register` auto-casts its match.

```bash
# Host (iPad simulator): 7 bots, START at 8, play every match to the champion (about 21 minutes with all bots)
SIMCTL_CHILD_RR_TRANSPORTS=ble SIMCTL_CHILD_RR_TCP_LISTEN=4040 SIMCTL_CHILD_RR_TCP_LISTEN_LOCAL=1 \
SIMCTL_CHILD_RR_TOURNEY=1v1 SIMCTL_CHILD_RR_TOURNEY_BOTS=7 SIMCTL_CHILD_RR_TOURNEY_START=1 \
SIMCTL_CHILD_RR_TOURNEY_PLAY=auto SIMCTL_CHILD_RR_HOST_CODE=SIMX SIMCTL_CHILD_RR_SPLASH=0 \
xcrun simctl launch --console <HOST_UDID> com.ditto.runeraid.host
# iPhone simulator fighter (one of the 8): the phone must be on TOURNAMENT when its match is called
SIMCTL_CHILD_RR_TOURNEY=register SIMCTL_CHILD_RR_AUTOPLAY=1 SIMCTL_CHILD_RR_TRANSPORTS=ble SIMCTL_CHILD_RR_TCP_CONNECT=127.0.0.1:4040 \
SIMCTL_CHILD_RR_HERO=SimHero SIMCTL_CHILD_RR_CLASS=mage SIMCTL_CHILD_RR_SPLASH=0 xcrun simctl launch --console <PHONE_UDID> com.ditto.runeraid.player
# Android emulator fighter: --es transports ble --es tcpConnect 10.0.2.2:4040 --es tourney register --ez autoPlay true --es hero EmuHero --es classId rogue
```

To see YOU'RE UP and the countdown (auto-play presses START within about 0.5 s), leave `RR_TOURNEY_PLAY` off, use `RR_TOURNEY_BOTS=1` (a bracket of 2) and press NEXT MATCH and START MATCH by hand. What to look at in the logs: host `tourney match: called r1m1`, `ready <hero>`, `live r1m1`, `result r1m1 <winner> <end>`; phone `tourney match (phone): YOU'RE UP in r1m1`, `welcome: fighter in slot n`, `live`, `finished r1m1: won|lost`, `stopped`; no `cast ignored` lines for the phone's own casts, no `match engine stopped`. **On the physical lab** (the iPad host driven only by launch switches): `devicectl device process launch -e '{"RR_HOST_CODE":"LABX","RR_TOURNEY":"1v1","RR_TOURNEY_BOTS":"6","RR_TOURNEY_START":"1","RR_TOURNEY_PLAY":"auto"}' com.ditto.runeraid.host` with at least two real phones opened on TOURNAMENT (so START fills at 8); a phone that is not on its TOURNAMENT screen when called is "not here yet" and the match waits (since phase 6 staff can FORFEIT that seat at once; CANCEL TOURNAMENT also works). **Restore afterwards** as in the bracket run: `RR_TOURNEY=cancel` once, then relaunch the iPad with only `RR_HOST_CODE=LABX`, restore each phone's prefs backup (drop `claimCodeNext`), and delete simulators.

**Physical Cocos phones against a simulator host (Cocos parity plan, 2026-12-04; the recipe that worked).** The iPad simulator host listens on every interface (`RR_TRANSPORTS=ble RR_TCP_LISTEN=4040`, no `RR_TCP_LISTEN_LOCAL`), and each Android phone connects to the Mac's Wi-Fi address: `adb -s <serial> shell am start -S -n com.ditto.runeraid.player/com.ditto.runeraid.cocos.MainActivity --es transports p2p --es tcpConnect <Mac IP>:4040 --es hero Vex --es classId mage --es tourney register` (2v2: `--es tourney create`, then the partner `--es tourney join:<code>`; add `--ez autoPlay true` for a phone nobody taps, `--ez tourneyWatch true` to watch). Always `-S` (or `am force-stop` first): a running app ignores the tournament extras. Grant the radio permissions for a run with `pm grant com.ditto.runeraid.player android.permission.BLUETOOTH_SCAN` (and `BLUETOOTH_CONNECT`, `NEARBY_WIFI_DEVICES`). The phones also see other lab peers over P2P Wi-Fi, so the test tournament reaches the lab mesh: CANCEL it (`RR_TOURNEY=cancel`) at the end. Clean up with `am force-stop`, `pm clear com.ditto.runeraid.player` (removes the test heroes and the granted permissions) and HOME. The Cocos duel's frame and latency numbers: `tools/perf/duel-window.sh` (below, and `tools/perf/README.md`).

**A run with spectators (PvP Tournament phase 5).** Same isolation as the whole-tournament run above: an iPad simulator host (never the Mac host), phones that register and one or more that watch. A phone can only watch when it is an entrant who is not in the match that is called or live, so register at least three phones, or let some be knocked out and watch after. Set the cap on the host to test "full" (`RR_TOURNEY_WATCH_CAP=1`, two watchers: the second shows the full line and gets in about 15 s after the first presses STOP WATCHING). Do not use `RR_TOURNEY_WATCH_CAP=0` to test "off": it only shows the full line.

```bash
# Host: as the whole-tournament run, plus a cap of 1 (fighters play by auto, START by hand or RR_TOURNEY_START=1)
SIMCTL_CHILD_RR_TOURNEY_WATCH_CAP=1 SIMCTL_CHILD_RR_TOURNEY_PLAY=auto ... xcrun simctl launch --console <HOST_UDID> com.ditto.runeraid.host
# A phone that watches every match it can: add RR_TOURNEY_WATCH=1 to its register launch
SIMCTL_CHILD_RR_TOURNEY=register SIMCTL_CHILD_RR_TOURNEY_WATCH=1 SIMCTL_CHILD_RR_TRANSPORTS=ble SIMCTL_CHILD_RR_TCP_CONNECT=127.0.0.1:4040 ... xcrun simctl launch --console <PHONE_UDID> com.ditto.runeraid.player
# Android: --es tourney register --ez tourneyWatch true
```

What to look at: host `is watching (n of cap)` and `watching is full` lines, the phone's watch screen (hit lines, "wins", then the waiting line and the next match), the booth view on the host, and the phone leaving the spectators when its own match is called (YOU'RE UP, with the alert). Host logs `cast ignored (a spectator: …)` if a changed app casts.

**The booth screens and booth ping on simulators (plan 2026-12-04; what worked and what didn't).** The booth's ping needs linked phones, and a Bluetooth-only host takes no link by design (guide 03, "Booth ping"), so the usual isolation (`RR_TRANSPORTS=ble` everywhere) shows the screens but never a graph. **For the screens** (registration layout B, the live match, the bracket, the champion) use one iPad simulator host alone with `RR_TRANSPORTS=ble RR_TCP_LISTEN=<port> RR_TCP_LISTEN_LOCAL=1`, all bots and no phones, e.g. `RR_TOURNEY=1v1 RR_TOURNEY_BOTS=8 RR_TOURNEY_START=1 RR_TOURNEY_PLAY=auto` (8 bots fill a bracket of 8; `RR_TOURNEY=2v2` with `RR_TOURNEY_BOTS=16` for 8 teams, 32 for the scrolling bracket) (or `RR_TOURNEY_ADVANCE=<n>` for a part-played bracket, `all` for the champion); a simulator has no Bluetooth, so the host log shows no `remote.peer_id` and the tournament never leaves the Mac. Tiles then read BOT, the people's rows "Bluetooth only: no ping". **For the graphs** the host must not be Bluetooth only, and no tried setup was isolated: a `lan` or `p2p` host (even with `RR_TCP_LISTEN_LOCAL=1`) and its phones met lab peers over LAN (mDNS) or AWDL and synced the test tournament to the lab mesh (Tasks 4 and 6). So run graph checks on the physical lab, or accept the leak and CANCEL the test tournament (`RR_TOURNEY=cancel`) at the end; an all-bot tournament that ended `done` can't be cancelled and shows in lab lobbies until its 24 h eviction. What to look at in the host log: `tourney match: <player> linked (n of 16)`, `booth ping: n linked; <player>: <ms> ms`, `unlinked (… closed)` when a phone leaves TOURNAMENT, and `n link(s) dropped (stopped)` on CANCEL; on the phone `welcome: linked to <id>`.

**A registration run (PvP Tournament phase 2; the recipe that worked, 2026-11-27).** Three devices, isolated: an iPad Pro simulator host, an iPhone simulator player and the Android emulator, each the others' only peers.

```bash
# Host (iPad Pro simulator): opens a 2v2 registration with bots at launch, TCP on loopback only
SIMCTL_CHILD_RR_TRANSPORTS=ble SIMCTL_CHILD_RR_TCP_LISTEN=4040 SIMCTL_CHILD_RR_TCP_LISTEN_LOCAL=1 \
SIMCTL_CHILD_RR_TOURNEY=2v2 SIMCTL_CHILD_RR_TOURNEY_BOTS=warrior+cleric,mage \
SIMCTL_CHILD_RR_HOST_CODE=TSTX SIMCTL_CHILD_RR_SPLASH=0 \
  xcrun simctl launch --console <HOST_UDID> com.ditto.runeraid.host
# iPhone simulator: straight into the lobby, a hero, a new team
SIMCTL_CHILD_RR_TRANSPORTS=ble SIMCTL_CHILD_RR_TCP_CONNECT=127.0.0.1:4040 SIMCTL_CHILD_RR_HERO=Cara \
SIMCTL_CHILD_RR_CLASS=mage SIMCTL_CHILD_RR_TOURNEY=create SIMCTL_CHILD_RR_SPLASH=0 \
  xcrun simctl launch --console <PHONE_UDID> com.ditto.runeraid.player
# Emulator: fresh install, Bluetooth only SAVED before the first start (shared_prefs/runeraid.xml, transports=001), then
adb -s emulator-5554 shell am force-stop com.ditto.runeraid
adb -s emulator-5554 shell am start -n com.ditto.runeraid/com.ditto.runeraid.android.MainActivity \
  --es transports ble --es tcpConnect 10.0.2.2:4040 --es hero Pell --es classId rogue --es tourney solo --ez splash false
```

- **Why this is isolated.** Simulators have no Bluetooth, and with LAN off nothing advertises the port. Both Android switches reach Ditto before it opens, so a fresh install runs no LAN either. The emulator is **not** cut off from the Mac's LAN on its own: with LAN on it found lab devices over mDNS (the 2026-11-27 incident, [STATUS](../STATUS.md)). Always address the emulator with `adb -s emulator-5554` and start the app fresh (`am force-stop`) so the switches are applied at launch. Do not use the Mac host or player for these runs: the Mac's Bluetooth can reach the lab devices, and there is no transport mode with no radio.
- **Check isolation in the logs before trusting a run.** Host: every `remote.peer_id=` is one of your own phones (and `TCP listener on 127.0.0.1:4040`, `transports: Bluetooth`). Phones: `tourney: N peer(s) in presence: …` lists only the host (and the other phone). No `mDNS` / `DNS-SD` line anywhere. An unknown peer means stop the run, quit all three apps and note it.
- **What to see.** 1v1: the lobby card ("3 registered · 1 more fills a bracket of 4"), REGISTER ("You're in.", the card and the host row "4 registered · bracket of 4 ready"), a hero change on the shelf (the host row changes name, keeps its place), WITHDRAW and REGISTER again (a new place at the end), the host's REMOVE (the phone says "The organiser removed your entry. Ask at the booth.", REGISTER greyed, and it stays out after WITHDRAW and REGISTER), CANCEL ("This tournament was cancelled." on the phone, none under a later new registration), a relaunch of the host (`tourney: resumed registration <id>`, same entries), CLEAR PLAYERS FROM DEVICE (the old entry is withdrawn first). 2v2: CREATE A TEAM (the code large under "Give this code to your partner"), JOIN A TEAM with a typed code ("kh at" reads KHAT; "A team code is 4 letters.", "No team with that code.", "That team is already full."), LEAVE TEAM, PLAY SOLO, a partner withdrawing. Read the log: no `subscription failed`, no `observer update failed`, one `tourney: evicted … older than 24 h` per collection per launch, no ` [on main]` suffix on a count line.
- **Delete what you made.** Delete the simulators (their stores go with them), `pm clear` and uninstall the app on the emulator, kill it (`adb emu kill`), check port 4040 is free.
- **Test tournaments on a physical lab host.** A registration written there syncs to every lab device and is removed by each device's launch clean-up after 24 h. CANCEL it when the test is over (by hand, or with no one at the iPad by a launch with `RR_TOURNEY=cancel`, which also brings the host back to RAID; `RR_TOURNEY_REMOVE=bot-<device code>-1` removes a bot the same way), and leave the iPad launched with only `RR_HOST_CODE=LABX` (no `RR_TOURNEY*`, which would open a registration on every launch, or re-adopt one nobody cancelled).

A Mac player works the same way as the Mac host (`RuneRaidPlayer.app/Contents/MacOS/RuneRaidPlayer` with `RR_JOIN_CODE`). `docs/STATUS.md` records this kind of setup verified with a Mac host, a Mac player, iPhone 18 Pro / iPhone 17e simulators and the Android emulator. Simulators and emulators have no Bluetooth; Bluetooth runs need real devices.

## Demo bots and the balance simulator

Design: `docs/superpowers/specs/2026-11-18-demo-bots-design.md`. One bot brain in `cpp/rules/src/bot/` (Kotlin API in `android/core/.../bot/`) plays for three things:

- **Phone bot mode** (Android and iPhone): SETTINGS on the Main screen (or 5 taps on the brand in a lobby header within 3 s) → System Configuration → PLAYER → BOT: skill (Casual / Good / Expert), class, join the nearest table or a code → START BOT. The phone makes or reuses hero "Bot <Class>", joins, shows a BOT badge in the header (tap it to change or stop: PLAYER → HUMAN), and plays: a touch dot drags each card to its target, the card lifts and follows, the cast goes out through the normal client path (same pops and feedback). Remembered until stopped. Turned away mid-raid ("This raid has already started") it stays on and retries every 6 s. A host running a PvP tournament that turned it away is left alone for 60 s ("nearest" keeps re-reading the tables every 6 s, leaves that host out and joins a Raid table that appears meanwhile (hw7); with a join code it waits the minute; only tables whose host is in presence count, so a stale document for the code doesn't keep it trying: `TableChoice.botJoinDue` / `codeBotHosts`, fix6/fix6b); a host that has just launched ("This table is starting up") is tried again every 6 s. Switches: `RR_AUTOPLAY=1` / `--ez autoPlay true`.
- **Host bots**: in the host's main view, under PLAYERS, "+ ADD BOT" (class and skill pickers) before the start, × to remove. Players see them with a BOT tag. Switch: `RR_HOST_BOTS`.
- **Balance simulator**: `./gradlew :android:core:simulate` plays 200 whole headless runs (rooms then the boss) per party size (1–4) × difficulty × skill (Masher, Casual, Good, Expert) and writes `docs/balance-sim.md` (about 20 s on the Mac): win rates, run times, counter rates per ability, room lengths, quiet gaps between telegraphs, damage by source, and the slice-1 gate table (parties 2–4). `--balance <json>` simulates another balance file, `--runs <n>` changes the runs per setup and `--seed-offset <n>` plays other seeds (tuning; pass them with `--args="<report path> --balance … --runs …"`). `BalanceGatesTest` in `:android:core:test` checks the same gates on an independent 60-run sample. Gates and numbers: [05 §Balance simulator](05-game-rules.md#balance-simulator-and-the-gates).
- **PvP Arena simulator**: `./gradlew :android:core:simulateArena` (`bot/ArenaSim.kt`, test `ArenaSimTest`) plays 500 bot-vs-bot 1v1 matches per ordered class pair (two shared `ArenaHero`s on one clock, each with the shared `ArenaBot` policy that both clients' auto-play use: defend under 50 % HP, the glowing weakness, at 6+ power an attack held for 5 of its casts, else the biggest; `--stale <n>` tries another N) and writes `docs/arena-sim.md`. Its main tables (2026-11-26) use the reaction model the balance gates use (each bot waits 150–450 ms each time it becomes able to cast, cast gap 1.5 s ± 500 ms around each bot's own tempo of 1.2–1.8 s, 10 ms steps): phone-to-phone (heroes 0–30 ms apart) and host-run through `ArenaRoom`, each with the pair win-rate table, each class's overall rate with "In range" (target 0.40–0.60), damage, cards played, and the two engines side by side (within 0.05). A History section keeps the instant-bot tables (fixed beat, eight timings host-run, the ±1000 ms engine check). The 64 ordered class pairs play in parallel. For each matchup in `ArenaSim.TRACKED_PAIRS`, the test checks a 0.35–0.65 win rate across both seat orders on each engine. Do not hand-edit it except under "Tuning notes (hand-written)", which the simulator keeps. Run it after any change to `arenaDeck`, `arenaHp`, `arenaWeaknesses`, an Arena-only card or the `tournament` section (empty today). `--tune castSpread,tempoSpread` (with `--balance <file>`) prints the host-run instant-bot table at that timing and writes nothing. **2v2 (phase 7):** the report also has a "2v2" section: host-run four-hero matches through `ArenaRoom` (each class its `arena2v2Deck`, the `tournament` then `twoVTwo` numbers), all 64 ordered teams including the eight same-class teams against every team, 100 matches per matchup (409,600), with per-class rates, compositions against the field and composition against composition. `--teams <n>` (with `--balance <file>`, `--seed-offset <n>`) prints the 2v2 table at n matches per matchup and writes nothing. The 2v2 gate is `ArenaSimTest.twoVTwoKeepsEveryClassInRange` (every class 0.40–0.60) and `noTeamCompositionDominates` (no composition above 0.70), 60 matches per matchup on seed offset 1.7e10, inside `:android:core:test`. Run it after any change to `arena2v2Deck` or `twoVTwo` too.

Lab recipe without touching the iPad (it can't be tapped from the Mac): `devicectl device process launch -e '{"RR_HOST_CODE":"LABX","RR_AUTOSTART":"1","RR_HOST_BOTS":"warrior:good,cleric:expert"}' com.ditto.runeraid.host`, then a phone joins LABX (autostart begins the raid on its Hello). The bots are seated once the host has resolved any registration saved by the last launch (at once when none is saved; not at all when it is re-adopted: the host is then in PVP TOURNAMENT, logged), so if the last test left one open, add `RR_TOURNEY=cancel`: the bots are then kept and seated once the cancel is written and the host is back in RAID (fix6b). Stop other players first, or one of them may win the race; with several phones use `RR_AUTOSTART=<seats>` so it waits for all of them. The iPad's System Configuration can't be tapped from the Mac either: its difficulty and event come from the same code path through `RR_DIFFICULTY` / `RR_EVENT` / `RR_TABLE_LABEL` (not saved), and the screen itself is checked on the iPad simulator. Android can be tapped (`adb shell input tap`, coordinates from `uiautomator dump`). Host screenshots: a host on an iPad simulator (`simctl io … screenshot`); `RR_SNAPSHOT=1` writes nothing on a device whose screen is off. On the iPhone Duo simulator `axe tap` fails ("Motion sample reports invalid angle or velocity"), so use `RR_AUTOPLAY=1` there; to see the drag, `simctl io <udid> recordVideo --display=3` and pull frames with ffmpeg.

## Foldables and landscape

How the screens adapt is in [06-game-flow-and-screens.md](06-game-flow-and-screens.md) §Screen sizes, rotation and foldables. To look at them:

**iPhone Duo (simulator, Xcode 27).** Xcode 27 replaced Simulator.app with **DeviceHub** (`/Applications/Xcode.app/Contents/Applications/DeviceHub.app`). Select the iPhone Duo in its sidebar; its window has **Closed / Partially Open / Open** buttons. From a script: `osascript -l JavaScript tools/foldables/duo_fold.js Open` (or `Closed`). The Duo has two internal screens, so screenshots need `--display`: `1` is the cover screen (1398 × 2034 px, closed), `3` the inner screen (2007 × 2853 px, open; the app runs in landscape on it):

```bash
xcrun simctl io <UDID> screenshot --display=1 closed.png
xcrun simctl io <UDID> screenshot --display=3 open.png
```

The screen being switched away from shows black for a second or two. Don't power displays off with `simctl io … screenConfig power off`: it doesn't fold the device and left the simulator black until a reboot.

**Android foldable (emulator).** Create a Pixel 9 Pro Fold AVD and fold it from adb:

```bash
avdmanager create avd -n RR_Pixel9ProFold -k "system-images;android-36.1;google_apis_playstore;arm64-v8a" -d pixel_9_pro_fold
emulator -avd RR_Pixel9ProFold &
adb emu fold      # cover screen;   adb emu unfold   # inner screen
adb shell cmd device_state state                   # CLOSED / HALF_OPENED / OPENED
adb shell dumpsys SurfaceFlinger --display-id      # display ids for screenshots
adb exec-out screencap -p -d <display id> > shot.png
```

**Emulator screenshots need `-d`.** The `rr_fold` emulator has two displays, so a plain `adb exec-out screencap -p` can grab the wrong one (or a black frame) while the app is on the other; take `screencap -p -d <display id>` with the id of the display the app is on (ids from `dumpsys SurfaceFlinger --display-id`).

By default Android shows "swipe up to continue" when you fold, and the app is paused behind it long enough for the host to drop the streams. For testing, keep apps running on fold: `adb shell settings put system fold_lock_behavior_setting stay_awake_on_fold_key` (Settings › Display › Continue using apps on fold).

**Landscape.** iPhone simulator: the **Rotate Right** button in the device's DeviceHub window (there is no Orientation menu in Xcode 27's DeviceHub). Android: `adb shell wm user-rotation lock 1` (`lock 0` for portrait, `free` to follow the sensor; `settings put system user_rotation 1` alone didn't turn a Pixel 9 Pro Fold AVD). To try the lab phones' sizes on one AVD: `adb shell wm size 1080x2424` (Pixel 10a), `904x2316` (Fold5 cover), `1812x2176` (Fold5 inner), each with `wm density 420`, and `wm size reset; wm density reset` after. A Fold AVD's display ignores apps' orientation requests (it's a large screen), so to see the Fold5 cover's portrait hold in a fight run `adb shell wm set-ignore-orientation-request false` (and `true` after).

**Physical Galaxy Z Fold5.** `adb shell cmd device_state state 0` folds it to the cover screen and `state 3` opens it; `state reset` hands control back to the hinge. The app keeps running across the change. Leave it OPENED (3) after a test. Its two displays are `4630947175568309891` (inner) and `4630946481096930692` (cover) for `screencap -d`. Re-check that the Bluetooth and Nearby permissions are still granted after reinstalling: `dumpsys package com.ditto.runeraid.player | grep granted`.

**Rotation needs an unlocked Mac.** DeviceHub, `duo_fold.js`, `axe hinge` and `axe rotate` on the Duo all fail while the Mac's screen is locked ("Motion sample reports invalid angle or velocity"). A fresh Duo simulator also needs to be opened once in DeviceHub before `axe` can turn it.

## Android animation performance (physical phones)

**Game Mode first.** The app is a game (`android:appCategory="game"`, `res/xml/game_mode_config.xml`: performance and battery modes supported, OEM downscaling and FPS override off), and its effects follow the mode: full effects only in performance mode, reduced in every other (guide 06, "Effects level"). Set the mode for a test with `adb shell cmd game mode performance|standard|battery com.ditto.runeraid.player` (`cmd game list-modes com.ditto.runeraid.player` lists them; the app reads it again on resume and when its window gets focus back (pull the notification shade down and up to test that path with the app in front), logcat `game mode: STANDARD -> PERFORMANCE` and `effects: FULL …`). Record `cmd game mode` output first and put it back afterwards (standard is the default). **Measurements are taken in both modes** (performance = full effects, standard = reduced), and each window records which. `--es effects full|reduced` forces the level for one launch without changing the mode.

The budgets are in the Ditto Office spec (`docs/superpowers/specs/2026-11-20-ditto-office-adam-design.md`): janky frames ≤ 5 % and no frame-time regression against a normal room on the same device, no `Choreographer` "Skipped frames" while clips play, heap growth ≤ 40 MB and no growth across fights, input responsive, and RTT not worse during clips.

1. **Measure a release build, signed with the debug key.** Debug builds are well over budget on the Fold5 with or without animation. Sign with `zipalign -p 4` then `apksigner sign --ks ~/.android/debug.keystore --ks-pass pass:android --ks-key-alias androiddebugkey`, and `adb install -r`; it installs over the debug build and keeps the prefs. Put the debug build back afterwards.
2. **Per window** (40 s works well):
   - `dumpsys gfxinfo com.ditto.runeraid.player reset`, then play;
   - read `dumpsys gfxinfo` (janky %, 50/90/95/99th percentiles, "Slow UI thread") and `dumpsys meminfo` (Java, Native, Graphics, TOTAL PSS);
   - `logcat -T '<start time>'` for the app pid: `Skipped N frames`, the phone hub's `stats … median N ms` (RTT) and `silent for 3 s` (a reconnect).
3. **Heap across fights:** keep the phone app running and relaunch only the host for each fight (the phones rejoin the same code by themselves). The animation sheets live in Graphics; after a fight they're released and Graphics drops by about 25 MB.
4. **Normal-room baseline:** the same host without `RR_DITTO_OFFICE`, `RR_DIFFICULTY=hard`, room 1.
5. **Human input while clips play:**
   - drag a card from the hand to the monster with `adb shell input swipe x1 y1 x2 y2 250` (hand at the bottom, monster at the top);
   - count the phone's casts in the host log (`P<n> <card> → …` lines), and read the gfxinfo percentiles of the dragging window;
   - gfxinfo's "High input latency" is inflated by injected `adb input` events, so don't use it.

### Fight-performance tools and gates (`tools/perf/`)

`tools/perf/README.md` has the full recipe. In short: `fold-fight.sh` restarts the Mac test host (PRFA, Ditto Office, normal, an expert cleric bot) and waits for room 1; `measure.sh <label> <s> [trace]` runs one window and records build, compile state, Game Mode, effects, thermal status and refresh rate with it; `play.sh <s>` drags a card to the monster every 2 s (scripted real play, Fold5 inner-screen coordinates); `frames.sql` turns a `jank.pftxt` trace into per-frame costs and a gates row. Everything lands in `build/perf/`.

**The Cocos player's duel** (the Arena and the tournament duel) draws on a GL SurfaceView, which gfxinfo and FrameTimeline don't see, so `measure.sh` and `frames.sql` don't measure it. Use `duel-window.sh <label> <s>` (trace `duel.pftxt`, query `duel.sql`): G1 is the % of app frames (GLThread `onDrawFrame` plus its `eglSwapBuffers`, without the buffer-queue waits) over one frame interval; on-screen gaps understate it (the queue holds about two frames). Update latency comes from the app's trace counters: `rr.hubRx` (android/net `StreamHub`, each game message received), `rr.updToDrawUs` / `rr.tickToDrawUs` / `rr.jniToDrawUs` (`ArenaShellScene.cpp`, each drawn revision). They are set only while a trace runs. Numbers: guide 06, "The Cocos player's duel".

Gates (fight-performance plan): **G1** gfxinfo janky ≤ 5 %, idle and real play, both modes (median of 3 untraced 30 s windows); **G2** FrameTimeline App Deadline Missed ≤ 2 %; **G3** main-thread Running ≤ 2.0 ms per drawn frame, p99 ≤ 4; **G4** RenderThread `DrawFrames` ≤ 3.0 ms; **G5** ≤ 60 draw ops per frame; **G6** no saveLayer in every frame; **G7** cold frames (> 30 ms idle, floor clock) p90 ≤ 7.5 ms; **G8** headroom.

**Baseline, 2026-11-22** (Task 1 code: Game Mode support, before any fix). Galaxy Z Fold5 inner screen, release APK signed with the debug key, `speed-profile`, thermal 0 throughout, 120 Hz, Ditto Office fight against the Mac test host. G1 is the median of 3 untraced 30 s windows (the three values in brackets); G2–G7 come from one traced 20 s window.

| Mode (effects) | Window | G1 janky % (per min) | p50/p90/p99 ms | G2 ADM % | G3 main ms (p99) | G4 RT ms | G5 ops | G6 105×95 saveLayer, % frames | G7 cold p90 ms (share) |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| standard (reduced) | idle | **31.7** (603) [24.3, 31.7, 32.5] | 7/9/11 | 1.5 | 2.20 (6.78) | 4.76 | 101 | 99.0 | 11.6 (22 %) |
| standard (reduced) | real play | **12.2** (456) [11.7, 12.2, 13.2] | 6/8/11 | 1.5 | 1.81 (6.62) | 4.22 | 104 | 93.4 | 11.7 (13 %) |
| performance (full) | idle | **15.2** (484) [12.9, 15.2, 16.3] | 6/9/11 | 5.7 | 2.32 (6.92) | 5.03 | 102 | 99.6 | 11.1 (28 %) |
| performance (full) | real play | **5.3** (304) [5.1, 5.3, 5.4] | 5/8/11 | 1.4 | 1.39 (6.74) | 4.25 | 104 | 96.6 | 12.2 (6 %) |

What it shows:

- **Every gate fails somewhere.** G1 fails in all four; standard mode with reduced effects is *worse*, not better (31.7 % idle): it draws fewer frames (about 33 a second idle against 53), so more of them start cold. G4, G5, G6, G7 and the G3 p99 fail in all four.
- **Game Mode performance does not raise clocks.** The app opts out of interventions (`dumpsys game`: `Modes: {}`), and the mid cluster sits at its 1286 MHz floor 63 % (standard) and 69 % (performance) of the idle window. The mode changes only our effects. Real play is better because frames come back to back and touches boost the CPU (SurfaceFlinger `notifyPowerBoost : Touch`).
- **The clock decides lateness.** At the floor clock 40–63 % of frames are late; in the top band 0–2 %. Frames after more than 30 ms idle are late 79–88 % of the time.
- **No frame-time hints reach the app.** `dumpsys performance_hint` says hint sessions are supported, but the only session is SystemUI's. HWUI's `sendCpuLoadResetHint` runs every frame with no session behind it.
- **Every frame repaints the whole 1812×2176 window**, including when the only change is a `graphicsLayer { alpha }` property (checked with a throwaway probe on a static screen: no `AndroidOwner:draw`, still full-window damage). Property-only changes are cheaper on the main thread (0.63 against 0.89 ms for a `drawBehind` colour change), not on the RenderThread.
- Traced windows read much worse than untraced ones (21–37 % against 13–16 % idle), so gate gfxinfo on untraced windows only.
- **GPU time per frame, by component** (added in the PvP Arena work, fix round 5): `dumpsys gfxinfo com.ditto.runeraid.player framestats` right after a window gives the last 120 frames with µs timings; GPU time is `GpuCompleted − SwapBuffers` (what gfxinfo's whole-ms GPU percentiles bin). That is precise enough to bisect a screen by turning one part off per launch. Two findings that apply to every screen: a full-window **gradient as the first drawing** stops the frame from starting with a clear (the GPU loads the old frame into every tile, about 0.5 ms a frame at idle clocks), so draw an opaque solid first (`FightBackground`); and the dithered gradient's own fill costs about 0.6 ms a frame over the inner screen, which is why the Arena's background is flat (`ArenaBackgroundColor`).

**After, 2026-11-22** (the whole fight-performance plan, Tasks 1–8; measured in Task 9). Same phone, setup and method as the baseline: release APK signed with the debug key, `speed-profile`, thermal 0 in every window, inner screen 120 Hz, Ditto Office fight against the Mac test host.

| Mode (effects) | Window | G1 janky % (per min) before → **after** [after windows] | p50/p90/p99 ms | G2 ADM % | G3 main ms (p99) | G4 RT ms | G5 ops | G6 saveLayer of any size, max % frames ¹ | G7 cold p90 ms |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| standard (reduced) | idle | 31.7 (603) → **10.4** (136) [10.96, 10.40, 6.28]; repeat set **7.6** (114) [9.06, 6.47, 7.63] | 6/8/11 | 5.7 | 2.32 (7.17) | 4.16 | 34 | 0 | 8.5 |
| standard (reduced) | real play | 12.2 (456) → **3.7** (114) [3.72, 3.82, 3.66] | 5/7/10 | 1.7 | 1.26 (6.50) | 3.17 | 42 | 12.0 (pop-text fades) | 9.4 |
| performance (full) | idle | 15.2 (484) → **4.4** (148) [6.31, 3.98, 4.42] | 5/7/10 | 4.6 | 1.54 (6.05) | 2.98 | 33 | 0 | 8.6 |
| performance (full) | real play | 5.3 (304) → **1.6** (84) [1.49, 1.94, 1.56] | 5/6/9 | 1.6 | 1.08 (5.55) | 3.15 | 39 | 9.8 (pop-text fades) | 8.6 |

¹ The baseline's G6 column counts only the 105×95 belt-slot saveLayer. This column counts saveLayers of any size (the largest share of frames for any one size). For a like-for-like comparison: the 105×95 saveLayer is at 0 % in every after window (it was in 93–100 % of frames before).

Other windows (untraced median of 3 × 30 s unless noted):

| Screen | Window | G1 janky % (per min) | Notes |
| --- | --- | --- | --- |
| Fold5 cover, performance (full) | real play | **1.2** (66) [1.18, 1.24, 1.74] | `device_state 0`; 60 Hz when the window starts, 120 Hz while the drags run |
| Fold5 cover, standard (reduced) | real play | **3.4** (118) [3.38, 3.06, 3.58] | same |
| Fold5 inner, bot mode (`--ez autoPlay true`), performance | bot play | **0.6** (36), one window | traced: G2 0.4, G3 1.06 (4.97), G4 3.64, G5 37, G7 7.7 |
| Pixel 10a | – | not measured: locked | `isKeyguardShowing=true` |

What changed and what's left:

- **G1 passes in performance mode** (idle and play, inner and cover) **and in standard real play.** Standard idle stays red (7.6–10.4 % across two sets; 6.1 % in Task 6). Its late frames per minute (112–146) are the same as Task 6's (104–130) and its traced per-frame cost is the same; only the number of good frames drawn varies between sets. The remaining late frames are isolated frames, triggered by States or the network, at the floor clock. The frames are already cheap (34 ops); the CPU is cold.
- **G5 and G6 pass:** 101–104 → 33–42 draw ops per frame; no saveLayer in every frame (the remaining ones are pop-text fades).
- **Still over budget:**
  - G3 p99 5.5–7.2 ms (composing an incoming card; pre-composing the card node would be a design change).
  - G4 2.98–4.16 ms (the fixed flush/swap cost; over in every row except performance idle).
  - G7 8.5–9.4 ms (cold frames).
  - **G2 in idle** (traced 20 s windows; the gate is ≤ 2 %):
    - standard: 5.7 % against the baseline's 1.5 %, which is 63 misses a minute against 45 (21 against 15 misses in the window), over 62 % fewer frames (370 against 971);
    - performance: 4.6 % against 5.7 %, which is 90 misses a minute against 144.
  - Conclusion: the standard idle rise is mostly a ratio effect (far fewer frames), with at most a small real rise. 21 against 15 events in single 20 s traces is within noise, and Task 6's trace also had 21. Performance idle has fewer misses than before. Real play passes G2 in both modes (1.6 and 1.7 %).
- **Bot mode:** smooth (0.6 %). The fight body doesn't recompose. Small inner scopes recompose in most bot frames (about 0.17 ms per pass), as they already did when Task 5 checked bot mode.

## Headless view tests (Apple, `tools/rrnet-view-tests.sh`)

`apple/Packages/RRNetViewTests` tests RRNet's screens on the Mac with no simulator. RRNet links DittoSwift, which SwiftPM copies unsigned and xctest won't load, so the script builds, signs the copy ad hoc and runs with `--skip-build`; it passes its arguments on (`tools/rrnet-view-tests.sh --filter DuelSceneTests`). Not part of `build-all.sh`.

- `DuelSceneTests`: the SpriteKit duel (`DuelScene`, guide 06 "The duel scene and hit effects") in 1v1, 2v2 and watching: layout and text caps, names not slots, the drag rule (8 pt, 90 pt, the flick), a tap vs a swipe on the opponent, a layout change mid-drag, VoiceOver elements and cast actions, INCOMING! and the watched winner announcement, Reduce Motion, effects on screen, a stable node count over 300 busy frames, and no label set on a frame with no change.
- `HostDuelViewTests`: the booth's live match (`BoothDuelScene`): stage, cards, hit log and watchers, the banner per phase, the host's hits played once, the ping graph's gap, pops kept inside the view, a restart snapping the bars, a stable node count.
- `DuelRenderTests`: the effects level follows the GRAPHICS choice live (`MotionPreference(choice:)`, a choice of the test's own so other suites never see a change), 30 fps at the reduced level, and on iOS the `DuelRenderView` set-up (one renderer, the `SKView` kept paused when SpriteKit unpauses it, touches and VoiceOver on the `SKView`, a resize reaching the scene). `tools/rrnet-view-tests.sh --ios` runs it on a throwaway iPhone 17 simulator (created and deleted by the script), the only place the iOS path runs.
- Also `CardWidthTests` (the hand fits a 390 pt iPhone), `ArenaMockTests`, `ArenaHpTests`, `CharacterRosterSwitchTests`.
- `RR_VIEWTEST_SHOTS=<dir>` makes `writeShots`, `writeEffectShots` and `writeBoothShots` write PNGs of the scenes there (they do nothing without it). The scene paints the Arena's flat colour (#16161A) since 2026-12-06.

## Screenshots and UI automation

| Method | Command | Notes |
| --- | --- | --- |
| In-app snapshots (iOS) | `RR_SNAPSHOT=1` | PNG every 10 s to the app's `Documents/snapshots/`. Simulator: `xcrun simctl get_app_container <UDID> com.ditto.runeraid.player data` then `Documents/snapshots`. Device: `xcrun devicectl device copy from --device <UDID> --domain-type appDataContainer --domain-identifier com.ditto.runeraid.player --source Documents/snapshots --destination ./snaps` |
| Simulator screenshot | `xcrun simctl io <UDID> screenshot shot.png` | Any time |
| Android | `adb exec-out screencap -p > shot.png` | Used in Phase 4 (`docs/STATUS.md`) |
| Tap / type in a simulator | AXe CLI, `/opt/homebrew/bin/axe` (2.0.4 on this Mac) | Every command needs `--udid` |

AXe recipe:

```bash
axe list-simulators
axe describe-ui --udid <UDID>                 # accessibility tree as JSON: find labels and frames
axe tap --label "Join" --udid <UDID>          # or: axe tap -x 200 -y 400 --udid <UDID>
axe type 'ABCD' --udid <UDID>                 # into the focused field (US layout)
axe swipe … / axe drag …                      # e.g. drag a card up to cast
axe --output shot.png screenshot --udid <UDID>
```

## Logs

| Platform | Where | Filter |
| --- | --- | --- |
| Apple | stdout (`print`), lines start with `[RuneRaid]`: Ditto start + peer key, login errors, transports, presence metadata, TCP listener, Arena results, StreamHub stats every 5 s | `xcrun simctl launch --console …`, or the Mac binary's stdout |
| Android | logcat tag `RuneRaid` (`DittoService.TAG`, `StreamHub.TAG`); hub lines look like `hub(player): …` | `adb logcat -s RuneRaid` |

Apple also has `DiagnosticsView.swift` (Ditto version, mode, sync, Data Streams flag, peer key, remote peers), but no screen uses it now.

## Latency measurement

Every `StreamHub` pings its peer once a second on the reliable `rr_ctrl` topic and appends one CSV row per round trip (`RttLog.swift`, `RttLog.kt`). Exception: an Arena hub pings its opponent every 250 ms for the first 5 s after the stream opens (the clock-offset burst), so about 20 rows in that window instead of 5. That weights per-match medians and p95 in `summarize.py`, the 5 s summary line and the mesh graph's 60-sample history slightly toward the first seconds of a stream. Columns: `wall_time_ms,role,local_device,peer_key,peer_device,rtt_ms,transports`.

| Device | File location | Pull it |
| --- | --- | --- |
| Android | `files/latency/rtt-<role>-<device>-<start>.csv` | `adb shell run-as com.ditto.runeraid.player ls files/latency`, then `… cat files/latency/<file> > <file>` |
| iPhone / iPad | `Documents/latency/` | `xcrun devicectl device copy from --device <UDID> --domain-type appDataContainer --domain-identifier com.ditto.runeraid.player --source Documents/latency --destination ./rtt` |
| Mac | `~/Library/Containers/com.ditto.runeraid.<host\|player>/Data/Documents/latency` | Finder |

Then: `tools/latency/summarize.py rtt-*.csv [--markdown]` prints count, median, p95 and max per (device, peer, transports). Put raw CSVs in `tools/latency/raw/` (git-ignored) and the tables in `docs/latency.md`. Use `RR_AUTOAIM=1` / `--ez autoAim true` for steady traffic and `RR_TRANSPORTS` / `--es transports` to isolate a transport.

## Art pipeline

### Sets and manifests

Each set lives in `art/<set>/<set>.json`: shared `style`, `model`, size, `seed`, `outline`, `detail`, then one `subject` per item.

| Set | Items | Size | Files | Made by |
| --- | --- | --- | --- | --- |
| `portraits` | 28 | 320×320 | `portrait_NN.png` | `make_art.py` (pixen) |
| `monsters` | 16 (4 wings × 4) | 256×256, transparent | `<id>.png` | `make_art.py` |
| `backgrounds` | 4 (one per wing) | 576×432 | `<id>.png` | `make_art.py` |
| `booth` | 3 (`hall`, `bracket`, `champion`: the iPad tournament booth's backdrops, made 2026-12-04, one generation each, no text; `bracket` is an arena with a cheering crowd, and a row of crowd figures (backs, raised arms) runs along its bottom edge; the owner may regenerate it) | 576×432 | `<id>.png` | `make_art.py` |
| `castle_monsters` | 9 (approved 2026-11-18) | 256×256, transparent | `<id>.png` = the balance monster id | `make_art.py` |
| `castle_rooms` | 3 (approved) | 576×432 | `<wing id>.png` | `make_art.py` |
| `dungeon_extra_monsters` | 1: `iron_tyrant` (approved 2026-11-19) | 256×256 | `<id>.png` | `make_art.py` |
| `dungeon_extra_rooms` | 1: `lava_throne` (approved) | 576×432 | `<id>.png` | `make_art.py` |
| `jungle_monsters` | 11 (approved 2026-11-19): 8 grunts, 2 elites, Gorrax the Thunderjaw | 256×256, transparent | `<id>.png` = the balance monster id | `make_art.py` |
| `jungle_rooms` | 4 (approved 2026-11-19/20): `jungle_trail`, `jungle_ruin_crossing`, `jungle_temple_courtyard`, `jungle_boss_crater` | 576×432 | `<wing id>.png` | `make_art.py` |
| `arenas` | 16 PvP arenas (approved 2026-11-22), in `ArenaStage` order: `colosseum` … `pirate_deck` | 576×432 | `<id>.png` = the `ArenaStage` id | `make_art.py` |
| `menu` | 1 (the player apps' Main screen backdrop, installed as `Backgrounds/background_menu.png`) | 432×576 | `<id>.png` | `make_art.py` |
| `icons` | 41 (modes, classes, cog, net_*, presence, menu_demo, menu_leaderboards) | 128×128, transparent | `<id>.png` | `make_art.py` |
| `ui` | 11: `hero_card_frame`, `button_frame`, `spellbook_page`; and (approved 2026-11-21) the six card frames `card_frame_{steel,fire,ice,gold,poison,support}`, `message_frame`, `you_card_frame` | varies; `nineSlice` per item; card frames 195×300 (lengthened, below) | `<id>.png` | `make_ui.py` (create_ui_asset); card frames then `stretch_frames.py` |
| `cards` | 103, one picture per balance card id (every Raid and Arena card) | `<id>.png` = the balance card id | `make_art.py` |
| `fonts` | Kinbrava Pixel, Jersey sources and Pixelify Sans | — | `.ttf` | See Fonts below |

### Scripts (`tools/art/`)

| Script | What it does |
| --- | --- |
| `pixellab.py` | Minimal client for PixelLab's hosted MCP server. Token from `$PIXELLAB_API_TOKEN`, else the `pixellab` server in `~/.claude.json`. Never prints the token. Waits for a free job slot. |
| `make_art.py <set> [ids]` | Makes missing images (or the named ids) with `create_image_pixen`, 1 generation each; prints the remaining balance |
| `make_ui.py [ids]` | Makes UI panels with `create_ui_asset`, downloads, trims transparent margins, measures the 9-slice borders and writes them back to `ui.json`. **10–25 generations per panel.** |
| `clean_page.py <in> <out>` | Erases the ink inside the spellbook frame (`spellbook_page_original.png` → `spellbook_page.png`) |
| `gallery.py <set> [--open]` | Review page `build/art/<set>.html` (opens in Chrome) |
| `contact.py <set> [tile]` | Contact sheet `build/art/<set>_contact.png` |
| `card_sheets.py` | Review sheets for the card art: every picture in its kind's frame (`build/art/cards_contact.png`, `build/art/card_frames_sheet.png`); reads `ui.json`, so it shows the frames as installed |
| `stretch_frames.py` | Makes the six card frames card-shaped: PixelLab drew them about 4:5 (164×203), so it repeats the plainest border rows and columns (6 places each, away from the corners and the mid-edge ornament) until each is 195×300, i.e. 78×120 pt at 0.4 pt per pixel. Always starts from `art/ui/card_frame_*_original.png` (the approved originals, never installed), so re-running is safe; corners don't change, so the 9-slice stays. Needs `magick`. **Re-running `make_ui.py` on a card frame regenerates it and loses the lengthening: run `stretch_frames.py` again after.** The 0.4 scale and the 78×120 target are hard-coded and must match `KindFrame.pixelScale` (Apple `FightViews.swift`, Android `FightViews.kt`) |
| `install_art.py` | Copies the game's sets into both apps (below). Installs only the sets listed in `MONSTER_SETS` (`monsters`, `castle_monsters`, `dungeon_extra_monsters`, `jungle_monsters`) and `BACKGROUND_SETS` (`backgrounds`, `castle_rooms`, `dungeon_extra_rooms`, `jungle_rooms`), and the PvP arenas in `ARENA_SETS` (`arenas`, as `background_arena_<id>.png`, approved items only, no balance-wing check). A set whose items carry an `approved` field installs only approved items (`skip <set>/<id> (not approved)`); the two original sets predate the field and install everything. The `cards` step copies approved `art/cards` items whose id is a balance card id. The `ui` step gates per item: an item with an `approved` field installs only when it is true (the first three panels have none and always install), so a new frame never reaches the apps before the user approves it. Every monster item id must be a balance monster id (an unknown id is skipped; two sets writing the same file is an error); a background id with no balance wing is reported but installed |

### Recipe

1. Edit or add the item in `art/<set>/<set>.json`.
2. **Ask the user before any batch.** Each portrait/monster/icon/background costs 1 generation; each UI panel 10–25.
3. `tools/art/make_art.py <set> <id …>` (or `tools/art/make_ui.py <id>`).
4. `tools/art/gallery.py <set> --open` and review.
5. Add the set to `MONSTER_SETS` / `BACKGROUND_SETS` (or `ARENA_SETS` for PvP arena backdrops) in `install_art.py` if it is new, mark approved items `approved` in its json, then `tools/art/install_art.py`, then rebuild both apps.

### Where `install_art.py` puts things

It deletes old PNGs in each target folder before copying.

| Set | Apple (`apple/Packages/RRNet/Sources/RRNet/Resources/`) | Android (`android/player-resources/`) |
| --- | --- | --- |
| portraits | `Portraits/portrait_NN.png` + `portraits.json` (id, name) | `assets/portraits/` same |
| monsters (all `MONSTER_SETS`) | `Monsters/monster_<wireId>.png` (wire ids from `balance/balance.json`, e.g. 301, 335, 341–349, 351–361, and 362 Adam Fish's idle frame; 38 files) | `assets/monsters/` same |
| animated monsters (`ANIMATED_SETS`: `hidden_boss_adam`) | `Animations/monster_<wireId>.json` (the clip description: per clip its ability wire id, sheet, crop on the 256 canvas, frame count, fps, `warp`/`loop`, hit and beat frames; the idle blink 3250/83/84/83 ms) + `monster_<wireId>_<clip>.png` sheets (frames cropped to the clip's figure, 5 wide). Made from the approved prepared `detail` frames via `tools/art/export_hidden_boss_adam.py` and ImageMagick; only `monster_*` files in this folder are replaced | `assets/animations/` same |
| backgrounds (all `BACKGROUND_SETS`, plus each animated boss's approved room: `office_cubes`, plus `ARENA_SETS`) | `Backgrounds/background_<id>.png` (13 room files; the host's rooms and the phones' monster panel) and `background_arena_<id>.png` (16 PvP arenas, `ArenaStage.wing`; missing art falls back to the dark gradient); 29 files | `assets/backgrounds/` same (the fight's monster panel, 2026-11-21) |
| booth (`BOOTH_SETS`: `art/booth`) | `Backgrounds/booth_<id>.png` (`booth_hall`, `booth_bracket`, `booth_champion`; the host's tournament booth; RRNet is shared, so the player apps carry them too) | not installed (host only) |
| icons | `Icons/<id>.png` | `assets/icons/` |
| ui | `UI/<id>.png` + `ui.json` (id, width, height, nineSlice) | `assets/ui/` same |
| cards (approved) | `Cards/card_<card id>.png` (27) | `assets/cards/` same |
| fonts | `Fonts/KinbravaPixel-*.ttf` + `Jersey-OFL.txt` | `res/font/kinbrava_pixel_*.ttf`, `assets/fonts/Jersey-OFL.txt` |

RRNet declares the eight folders (with `Animations` and `Cards`) as `.copy` resources in `Package.swift`.

### How the apps load art

| Apple (`RaidModel.swift`) | Android (`Portraits.kt`, `MainActivity.kt`) |
| --- | --- |
| `Portraits.ids/name/cgImage(id)`; falls back to ids 1–4 and a colored initial (`PortraitBadge`) | `Portraits.init(context)`, `ids`, `name`, `image(id)` |
| `MonsterArt.cgImage(wireID:)`; gray box if missing | `Portraits.monster(wireId)` |
| `BackgroundArt.cgImage(wing:)` | `RoomBackgrounds` (`FightViews.kt`): only the current room's, decoded once on IO as a HARDWARE bitmap, recycled 5 s after it's let go |
| `CardArt.cgImage(cardID:)` (`Resources/Cards`) | `Portraits.card(id)` / `cardIfLoaded(id)`; `preloadFightArt` decodes the 27 pictures and the frames on IO at app start |
| Fight frames: `KindFrame` (card frames at 0.4 pt/px, content padding from each 9-slice: border × 0.4 − 3), `MessageFrame` (0.3), `YouCard` (0.28) in `FightViews.swift` | `KindFrame`, `MessageFrame`, You card, same scales, in `FightViews.kt` |
| `UIArt.icon(id)`, `UIArt.cgImage(id)`, `UIArt.nineSlice(id)` | `Portraits.icon(id)`, `Portraits.panel(id)` |
| `FramePanel(id, pixelScale: 0.5)`: `resizable(capInsets:)` from the nineSlice, `.interpolation(.none)`; falls back to a `Palette.panel` rounded rect | `FramePanel(id, modifier, pixelDp = 0.5f)`: draws 9 pieces on a `Canvas` with `FilterQuality.None`; falls back to a `Panel` rounded box |

All PNGs are decoded once and cached (`ArtCache` / a `ConcurrentHashMap`).

### Animated monsters (Adam Fish, the prototype for animating more)

Adam Fish (wire 362, Ditto Office) is the first animated monster. Every part is generic per wire id, so another monster
follows the same path. A monster with no description keeps its static `monster_<wireId>.png`.

**1. Source art.** An art set with approved, prepared frames per clip (`art/hidden_boss_adam/`), plus a `native_playback`
block in its JSON. That block says, per clip: the ability it belongs to, `mode` and the marker frames. Frame numbers
count from 0.

| Mode | Wind-up (the telegraph) | After the move lands |
| --- | --- | --- |
| `warp` | frames `start`…`hit` are stretched over the ability's wind-up, so the strike frame shows when the host lands the move. `beats` (counted moves, e.g. Always Rock's 0 / 7 / 12) pin the frame each count starts on, from `AbilityCounts.beatStartsMs` (phase two included) | the rest plays at `fps`, then the idle |
| `loop` | `start`…loop end plays at `fps`, then the `loop` range repeats while the wind-up lasts (Executive Recovery's emerald effect) | the rest plays at `fps`, then the idle |

**2. Install.** `tools/art/install_art.py` (`ANIMATED_SETS`) runs the set's exporter
(`export_hidden_boss_adam.py`, no PixelLab) and writes, for both apps:

- `Animations/monster_<wireId>.json`, the description:
  - `canvas` (256) and `displayUnits` (the host draws him 220 scene units tall);
  - `idle`: sheet, columns, crop and `[cell, ms]` frames (the blink, 3250/83/84/83 ms);
  - per clip: `id`, `ability` (wire id), `sheet`, `columns` (5), `frameCount`, `fps` (12), `crop` `[x, y, w, h]` on
    the canvas, `mode`, `start`, `hit`, `loopFrom` and `beats`.
- One sheet per clip, cropped to the union bounding box of that clip's frames (ImageMagick), so every frame keeps
  its place on the canvas. All four clips plus the idle decode to about 13 MB; full 256² sheets would be 33 MB.
- The idle's open frame as the static `Monsters/monster_<wireId>.png`, and the boss's room as its background.

**3. Parse and play.** These are pure code, twins with the same vectors (`MonsterAnimationTests` /
`MonsterAnimationTest`): Swift `RRFormat/MonsterAnimation.swift`, Kotlin `android/net/.../MonsterAnimation.kt`.

- `MonsterAnimation.parse` returns nil (static art) if any part is missing.
- `MonsterAnimator` turns State observations (the monster's `ability`, `ability_ms`, `ability_windup_ms`, frozen,
  alive) into one pose per frame:
  - A phone that joins mid-move seeks to the right frame.
  - A freeze pauses the clip.
  - A move that ends more than 300 ms early (interrupted) or a dead monster cuts straight back to the idle.
- Presentation only: every effect comes from the host's rules, never from an animation callback.

**4. Draw.** Decode once, draw one frame by source rect, never allocate per frame.

| Where | How |
| --- | --- |
| Host (`RaidScene`) | One `SKTexture` per sheet with nearest-filtered sub-textures made once; the sprite changes only when the pose changes, driven by the snapshot's telegraph. An animated monster gets no generic lunge (shake and hit flash stay) |
| iOS phone (`AnimatedMonsterArt` in `MonsterTile`) | One `Canvas` in `TimelineView(.animation(minimumInterval: 1/30))`, interpolation none. Sheets are decoded once on a background queue; frames are `CGImage.cropping` views. Sheets stay loaded for the app's life (known gap) |
| Android phone (`MonsterAnimationArt.kt`) | Sheets decoded once on `Dispatchers.IO` as HARDWARE bitmaps (out of the Java/native heap), reference-counted per wire id and recycled 5 s after the last tile goes (logcat `animation 362: sheets released`). One `Canvas` on its own `graphicsLayer`; a `withFrameNanos` loop writes an Int pose state that is read only in the draw phase, so a clip never recomposes the raid screen |

**To animate another monster:**
1. Add its approved frames and a `native_playback` block.
2. Add the set to `ANIMATED_SETS`, with an exporter if its frames need preparing.
3. Run the installer and rebuild.

No app code changes, unless the new clip needs a mode other than `warp` or `loop`.

**Weakness glow.** On the host every monster's glowing weakness is a silhouette outline: eight copies of the current
frame, a few units out, drawn as a solid silhouette in the element's color by one shared `SKShader` that uses only
alpha. It hugs the figure, animated or not. The old 1.08× scaled copy left a dark "ghost" and is gone. The phones keep
their own glow: iOS a soft circle plus a shadow that follows the art's alpha; Android a radial circle.

### Fonts

The apps use **Kinbrava Pixel**. Both faces are based on Jersey 10 from [Soft Type Jersey](https://github.com/scfried/soft-type-jersey). Bold capitals, all digits and both capital Bs use custom seven-row pixel shapes. Both faces use a cap height close to two thirds of the requested size. Digits have equal advances, so timers and HP values stay aligned. The straight left side of B and the opening in 6 distinguish them from 8. Keep platform fallback for unsupported symbols and player names.

The upstream TTF in `art/fonts/jersey/` and the modified family ship under the SIL Open Font License in `art/fonts/Jersey-OFL.txt`. To rebuild, run `uv run --with fonttools tools/art/prepare_fonts.py`, then `python3 tools/art/install_art.py`. Pixelify Sans remains available for historical art previews.

- Apple registers both faces from the RRNet bundle in `PixelFont.swift`. SwiftUI uses `.font(.px(.caption, .bold))` with Dynamic Type. SpriteKit uses `PixelFont.name(.bold)`. Keep optional ligatures disabled in measurement and rendering.
- Android Cocos loads `kinbrava_pixel_regular.ttf` and `kinbrava_pixel_bold.ttf` from the packaged assets. Check the smallest rules text in a four-card hand.
- MonoGame loads both TTFs in `DesktopGame.cs`. `EventUiCheck` verifies fallback symbols.
- On a phone, compare **5 6 8 B**, a countdown, a changing HP value and a full hand. Use **Tutorial → Learn 1v1 PvP** for a paused opening hand.

### Palette

| Role | Apple `Palette.swift` | Android `MainActivity.kt` |
| --- | --- | --- |
| background | (0.08, 0.06, 0.11) | `0xFF14101C` |
| panel | (0.13, 0.10, 0.18) | `0xFF21192E` |
| gold | (1.0, 0.84, 0.37) | `0xFFFFD75E` |
| text | (0.95, 0.92, 0.85) | `0xFFF2EAD8` |
| muted | (0.73, 0.68, 0.82) | `0xFFB9AED0` |
| warn | (1.0, 0.48, 0.27) | `0xFFFF7A45` |
| ok | (0.45, 0.85, 0.55) | `0xFF73D98C` |
| slots (4 players) | red, blue, green, yellow | `SlotColors` (same four) |

Android also has `Ice` (`0xFF73C7FF`) and `Action` (`0xFFFF8C33`). Rendering is nearest-neighbor everywhere (`docs/05-art-direction.md`).

## Sound pipeline (`tools/audio/`)

Music, stings, effects and UI sounds, made with local generators and approved by ear before anything ships (spec
`docs/superpowers/specs/2026-12-07-game-sound-design.md`). Python scripts run with `uv run` (inline deps: numpy,
soundfile); ffmpeg must be on the PATH.

### Sets, takes and approvals

- **Sets:** `audio/<set>/<set>.json` (committed) for `music`, `stings`, `sfx`, `ui`: the prompts, every take (engine,
  seed, processed length), each item's `status` (`pending` / `approved` with `approvedTake` / `rejected` with a note)
  and the approved file's `approvedSha256`. An item may carry `"gainDb"` (its base gain; defaults by category: music
  and stings 0, effects −4, UI −10). The `cue` field (`sfx.hit.fire`, `music.wing.crypt`, …) is the cue id the game and
  the file names use.
- **Takes:** raw and processed takes live in `build/audio/takes/<set>/<id>/` (git-ignored).
- **Approved files:** `build/audio/approved/<set>/<id>.wav` (git-ignored). **Back this folder up**: it is the only copy
  of what was approved, and regenerating can't reproduce it bit for bit. The installer refuses any file whose sha256
  differs from the set's record.
- **Generators and licences:** `audio/LICENSES.md`. ACE-Step 1.5 (MIT) for music and stings, in `$RR_ACESTEP_HOME`
  (default `~/Developer/ACE-Step-1.5`, MLX); MOSS-SoundEffect v2 (Apache 2.0) for combat and monster effects, in
  `$TTRPG_SFX_HOME` (default `~/Developer/ttrpg-sfx`, MPS); the sfxr port `tools/audio/sfxr.py` (MIT) for UI and card
  sounds. Never Stable Audio, PixelLab, MusicGen/AudioGen, MMAudio, Woosh or a paid service.

### Scripts

| Step | Command |
| --- | --- |
| Make takes (slow; asks a local model) | `uv run tools/audio/make_audio.py <set> [ids…] [--takes N]` (never touches approved items) |
| Listen, approve, reject | `uv run tools/audio/review_audio.py <set> --open` (127.0.0.1 only, and choices only from its own page; music plays through its loop seam; APPROVE on a take whose preview file is gone shows an error) |
| Is everything approved? | `uv run tools/audio/audiolib.py --summary` (exit 0 and `all sets complete` only when every item is approved with its file intact) |
| Regenerate the cue catalog | `uv run tools/audio/gen_catalog.py` (writes `cpp/sfx/src/CatalogData.inc`; `--check` exits 1 when stale; build-all step `cpp-sfx-test` runs the check) |
| Install into both apps | `uv run tools/audio/install_audio.py`, then `uv run tools/audio/install_audio.py --check` (fails on a file no cue owns; hidden files such as `.DS_Store` are ignored) |
| Tests | `uv run --with pytest --with numpy --with soundfile pytest tools/audio/tests -q` |

`install_audio.py` refuses, writing nothing, unless every set is complete. It writes
`apple/Packages/RRNet/Sources/RRNet/Resources/Sound/<cue>.m4a` (music and stings, AAC 96 kbps) or `<cue>.caf`
(effects and UI, 16-bit LPCM: no AAC priming delay on short sounds), and
`android/player-resources/assets/sound/<cue>.ogg` (everything, Ogg Vorbis ≈ q3), removes files no cue owns, and
regenerates the catalog when stale. `audio/installed.json` records which approved file each installed file came from,
so a re-run encodes only what changed (Vorbis output differs from run to run). Sizes at the first install
(2026-12-09): Apple 28.5 MB (music 25.6 MB), Android 31.8 MB (music 31.0 MB). Rebuild both apps after installing.

### Notes

- **ffmpeg 9 (Homebrew) has no libvorbis**, only the experimental native encoder, so Android files are written with
  soundfile/libsndfile, in blocks of 32768 frames: one big `write` segfaults libsndfile 1.2.2 on a 2-minute loop.
- **torchaudio can't load Homebrew's ffmpeg 9** (through torchcodec), so the MOSS runner writes its WAV with soundfile.
- **ACE-Step's first model download** can stall on Hugging Face's Xet transfer: run it with `HF_HUB_DISABLE_XET=1`.
- Generation is never part of a build; the apps only see installed files.

## Agent-skills testing process

Building the app also tests Ditto's agent skills (`docs/08-agent-skills-testing.md`).

- **Skills under test** (8): `swift-sdk`, `kotlin-sdk`, `data-streams`, `native-app-config`, `ditto-mesh-networking`, `sync-subscriptions`, `write-dql`, `data-modeling`. Pinned at `getditto/agent-skills@75f83fed81ae7124f8b0fd9843b67f036440cfda` (`.agents/skills/DITTO_SKILLS_VERSION`). Don't edit them.
- **Install / update:** `tools/install-ditto-skills.sh [ref]` shallow-fetches the ref, replaces the 8 folders in `.agents/skills/`, rewrites `DITTO_SKILLS_VERSION`, then runs `tools/link-skills.sh`. Record a new ref in `docs/skill-findings/README.md`.
- **Link for Claude Code:** `tools/link-skills.sh` makes `.claude/skills/<name> -> ../../.agents/skills/<name>` for every folder with a `SKILL.md`, skips real folders, and reports stale links. Never put real skill folders in `.claude/skills/`.
- **Xcode skills:** `xcrun agent skills export --output-dir .agents/skills`, then `tools/link-skills.sh`. Re-export after Xcode updates. Their problems go in commit messages, not in `skill-findings/`.
- **Android skills** came from `android skills add --all` (`docs/STATUS.md`).

### Findings workflow

1. Load the relevant Ditto skill before writing Ditto code.
2. When skill-based code fails, or a skill contradicts the docs or SDK, or a skill has nothing on what you need (*Missing*): copy `docs/skill-findings/_TEMPLATE.md` to the next `SF-###.md`. Fill in status, severity (S1 breaks build/runtime, S2 likely-copied wrong guidance, S3 minor), type, exact quote with file and line, SDK version, real error text, evidence tier.
3. Add a row to `docs/skill-findings/FINDINGS.md`.
4. Mark the workaround in code: `// SKILL-FINDING SF-###: <one line>` (`#` in ProGuard/Gradle/shell, `<!-- -->` in plists).
5. Name the finding in the commit message.
6. At the end of each phase, add a phase summary to `FINDINGS.md`, or "none found".

Current markers: SF-003 (`DittoService.kt`), SF-006 (`proguard-rules.pro`), SF-009 (`tools/build-all.sh`, `project.yml`), SF-010 (both `Info.plist`), SF-011 (`DittoSettings.swift`, `RuneRaidApp.kt`, `android/app/build.gradle.kts`), SF-013 (`MeshGraphViewModel.swift`), SF-014 (`MeshPresence.kt`). Findings logged: SF-001 to SF-014.

## Kinbrava Mesh branding

Approved sources: `art/branding/kinbrava` and `art/ditto-logo`. Run `tools/art/install_kinbrava_branding.py` to refresh the native logo/credit resources and launcher icons; the full `install_art.py` includes it. Apple RRNet copies `Resources/Branding`, both Xcode targets compile `apple/Branding/KinbravaMesh.icon`; Android loads `assets/branding` and references the adaptive/theme-aware launcher resources in its manifest. Details, store exports and validation: [branding guide](../kinbrava-branding.md).
