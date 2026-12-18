---
name: rune-raid-build-and-test
description: Use when building, running, installing, testing, screenshotting or debugging Rune Raid (this repo's Ditto Data Streams game) on the Mac, iOS simulators or devices, or Android devices and the emulator — including tools/build-all.sh, xcodebuild/Gradle commands, RR_* environment switches and Android intent extras, multi-device local test runs (Mac host + simulators + emulator over TCP 10.0.2.2), simctl/axe screenshots and taps, logs and latency CSVs, and generating or installing PixelLab art (portraits, monsters, backgrounds, icons, UI panels, fonts).
---

# Rune Raid: build, run, test

Full detail: [repo and build](../../../docs/guide/01-repo-and-build.md) · [tools, testing and art](../../../docs/guide/02-tools-testing-and-art.md). Current state: `docs/STATUS.md`. Rules: `AGENTS.md`.

## Done means

`tools/build-all.sh` ends with `ALL BUILDS PASSED` (16 steps: Android core tests, fixtures check, Swift + Kotlin proto tests, the `cpp/fx`, `cpp/rules` and `cpp/sfx` C++ tests (`cpp-sfx-test` with the sound catalog check), the MonoGame desktop build and checks, Android debug + release, host and player × iOS simulator / iOS device / macOS). Logs: `build/logs/<step>.log`; summary: `build/logs/summary.txt`. It takes minutes; for a quick loop run the single command for what you changed.

Then, for finished work: `./gradlew :android:core:simulate` (balance gates), `./gradlew :android:core:simulateArena` (Arena 1v1 and 2v2), `tools/rrnet-view-tests.sh` (Apple scenes, headless), install the final build on the **physical** lab devices (iPad host, iPhone 14, Galaxy Z Fold5, Pixel 10a) and play a run on them. Simulators and the emulator are fine (and fastest) for UI work while building, but they can't test Bluetooth, P2P Wi-Fi/AWDL, radio range or real touch, so the last pass is always on hardware. Report what ran where and list anything seen only on a simulator as "not verified on hardware". Leave the iPad host on plain `RR_HOST_CODE=LABX` and no test state (bot mode, test heroes, switches) on any device. Policy: `AGENTS.md` §How we test.

The default Android player uses Cocos2d-x and the shared C++ game rules (`cpp/rules`, through JNI from `android/core`). For offline UI parity work, use
`python3 android-cocos/tools/bootstrap.py --kotlin-only --android-x86-64`, then
`./gradlew :android-cocos:app:assembleKotlinDittoDebug :android-cocos:app:testKotlinDittoDebugUnitTest`.
During the Cocos UI port, compare the PR #6 SwiftUI simulator build with the Android phone
emulator in portrait and landscape. Fold and unfold the foldable emulator while the screen is open.
The local API 35 AVDs are `Kinbrava_Pixel_6a` and `Kinbrava_Pixel_Fold`. Use the physical
lab for full performance and final device checks. The normal-launch menu and spellbook are reachable by touch. See [android-cocos/README.md](../../../android-cocos/README.md).

## Command cheat sheet (repo root)

| Task | Command |
| --- | --- |
| Shared rules tests | `./gradlew :android:core:test` |
| Fixtures regenerate / check | `swift run --package-path tools/fixturegen fixturegen` / `… fixturegen --check` |
| Message tests | `swift test --package-path apple/Packages/RRProto` · `./gradlew :android:proto:test` |
| Effects module (C++, `cpp/fx`) | `cmake -S cpp/fx -B build/cpp-fx && cmake --build build/cpp-fx && ctest --test-dir build/cpp-fx --output-on-failure` (runs `rrfx_tests`; build-all step `cpp-fx-test`, CI's apple job) |
| Ditto-free Swift tests (number text, gates, settings) | `swift test --package-path apple/Packages/RRNet --filter RRFormatTests` |
| Android net unit tests (gates, settings) | `./gradlew :android:net:testDebugUnitTest` |
| Apple scene and layout tests (not in build-all) | `tools/rrnet-view-tests.sh [--filter DuelSceneTests\|HostDuelViewTests\|DuelRenderTests]` (headless on the Mac; `--ios` runs `DuelRenderTests` on a throwaway iPhone simulator, the only way the iOS `DuelRenderView` is tested; `apple/Packages/RRNetViewTests`: the SpriteKit duel and booth scenes, input, VoiceOver elements, Reduce Motion, stable node counts; a hand of 4 cards fits 390 pt; `RR_VIEWTEST_SHOTS=<dir>` writes scene PNGs) · `./gradlew :android-cocos:app:testKotlinDittoDebugUnitTest` (Android Cocos snapshot tests) |
| Android | `./gradlew :android-cocos:app:assembleKotlinDittoDebug` · `:android-cocos:app:installKotlinDittoDebug` · `:android-cocos:app:assembleKotlinDittoRelease` |
| Apple (any) | `xcodebuild -project apple/RuneRaid.xcodeproj -scheme RuneRaidHost\|RuneRaidPlayer -destination '<dest>' -skipPackagePluginValidation -derivedDataPath build/DerivedData ARCHS=arm64 CODE_SIGN_IDENTITY=- build` |

Destinations: `generic/platform=iOS Simulator`, `generic/platform=iOS`, `platform=macOS`, or `id=<UDID>`. Products: `build/DerivedData/Build/Products/{Debug,Debug-iphonesimulator,Debug-iphoneos}/RuneRaid{Host,Player}.app`.

Ids: host `com.ditto.runeraid.host`, player `com.ditto.runeraid.player`, Android `com.ditto.runeraid.player` / `com.ditto.runeraid.cocos.MainActivity`.

Test runs and the results screen: after every cleared room all phones show CONTINUE (bots tap it after a reading time, `RR_AUTOPLAY=1` / `RR_HOST_BOTS`); a human who never taps just waits out the 10 s timeout, or the host taps its own CONTINUE. Protocol is 13 (the booth ping; 12 was PvP Tournament 2v2, 9 the Arena's agreed start): every device at a table, in an Arena match or in a tournament needs the same build generation.

After editing `messages.proto`: add the fixture in `tools/fixturegen/Sources/fixturegen/Fixtures.swift`, regenerate, rerun both message tests. After editing `balance/balance.json`: rebuild (Android embeds it with `:android:core:generateBalance`; Apple bundles `RRNet/Resources/balance.json`, a symlink to it).

## Test switches

Apple env vars (Mac: set on the binary in `Contents/MacOS/`; simulator: `SIMCTL_CHILD_<NAME>`; device: `devicectl device process launch -e '{…}'` or `DEVICECTL_CHILD_<NAME>`):

| Var | Does |
| --- | --- |
| `RR_HOST_CODE=ABCD` | host: fixed join code |
| `RR_AUTOSTART=1` | host: start when the first player joins |
| `RR_TOUR=1` | host: cycle all transport modes, 20 s each |
| `RR_JOIN_CODE=ABCD` | player: join code |
| `RR_HERO=Name`, `RR_CLASS=warrior\|mage\|cleric\|rogue` | select the hero with that name (and class, when given), or create it (`HeroSwitch`); class |
| `RR_AUTOPLAY=1`, `RR_AUTOAIM=1` | Raid: bot mode (Good) / Arena: auto-play; circle the aim dot |
| `RR_HOST_BOTS=warrior:good,cleric:expert` | host: seat host bots at launch |
| `RR_DIFFICULTY=easy\|normal\|hard\|vote` | host: System Configuration's difficulty for this launch, not saved (`RaidRoom.setHostDifficulty`): phone votes, leavers and back-to-lobby resets don't change a fixed pick. Unset = the saved setting (default: the players' vote). `RR_AUTOSTART` only fires on a phone's Hello, so a bots-only table needs START ROOM tapped (`axe tap --label "START ROOM"`; on an iPad the host starts with the sidebar hidden, so tap the sidebar button first); `RR_AUTOSTART=3` waits for 3 seats |
| `RR_EFFECTS=auto\|full\|reduced` | phone and host: System Configuration's GRAPHICS for this launch, not saved (twin of Android's `--es effects`). Auto = full effects unless Low Power Mode or a serious thermal state; Reduce Motion always reduces |
| `RR_SOUND=off\|on`, `RR_MUSIC=<0-100>`, `RR_SFX=<0-100>` | phone, host and the MonoGame desktop game: SETTINGS' SOUND for this launch, never saved (a SETTINGS change wins per field) (Android `--es sound off\|on`, `--ei music <n>`, `--ei sfx <n>`); bad values logged as `sound switch ignored: …` |
| `RR_SOUND_LOG=1` | log every sound command, `SOUND start v3 sfx.hit.fire g=0.26` (os_log category `sound`; Android `--ez soundLog true`, `adb logcat -s RRSound`, which also logs `other audio: media=… own=…`; MonoGame prints on stdout) |
| `RR_DITTO_OFFICE=1` | host: every run from this launch is Ditto Office (Adam Fish, one room); asked for again in each lobby, never saved |
| `RR_EVENT=Name`, `RR_TABLE_LABEL=Table 4` | event labels for this launch (host; players `RR_EVENT` / `--es event`), not saved |
| `RR_CONFIG=1` | open System Configuration at launch (`--ez config true`); handy on the Duo simulator, which axe can't tap |
| `RR_STATS=leaderboard\|claim` | host: open the LEADERBOARD or CLAIM screen at launch; player: `RR_STATS=codes\|leaderboard` opens MY CODES or the LEADERBOARD (Android `--es stats codes\|leaderboard`) |
| `RR_CLAIM_MODE=SCAN\|ENTER CODE\|SEARCH` | host CLAIM: pick the tab |
| `RR_CLAIM_CODE=RR-…` | host CLAIM: prefill ENTER CODE |
| `RR_CLAIM_QUERY=name`, `RR_CLAIM_WINDOW=1 HOUR\|TODAY\|7 DAYS\|ALL` | host CLAIM: fill SEARCH |
| `RR_REMOVE_BOT_RECORDS=list\|1` | host, this launch only, once per process: lab clean-up. Waits for Ditto and the stats rules, then 20 s for records from the mesh to arrive (later arrivals are left: check the found count in the log, run again if needed). `list` = dry run: logs `would remove N raids and M Arena matches (nothing removed)` and one line per record (ids, start time, event, table, difficulty, hero names with `(bot)`), removes nothing. `1` removes, no dialog, and logs `found … removed …`. Every outcome logs a `stats: RR_REMOVE_BOT_RECORDS` line. **Recipe: `list` first, read it, then `1`.** The Mac host and simulators share the lab mesh: launch `1` only where removal is meant |
| `RR_CLAIM_MARK=1` | host CLAIM: mark the first unclaimed hit once (waits up to 20 s for the record to sync); test launches only |
| `RR_ARENA=create\|join` | Arena match |
| `RR_ARENA_STAGE=<id>` | Arena: force the arena (backdrop and name) for this launch, not saved (`--es arenaStage <id>`); ids in `ArenaStage` (RRFormat / android/net), e.g. `lava_bridge`; an unknown id is ignored and the match seed picks |
| `RR_ARENA_MOCK=2v2` / `--es arenaMock 2v2` | Arena: open the duel at once with look-only 2v2 mock state (opponents Vex and Mara, teammate Gorin, you; no networking; power and HP tick), for this launch, never saved (`ArenaMock`, `ArenaClient.startMock` on both; Apple doesn't change the saved RAID / ARENA choice); your hand is your class's Arena deck; the arena is lava_bridge unless `RR_ARENA_STAGE` / `--es arenaStage` says otherwise |
| `RR_ARENA_SUDDEN=20` / `--es arenaSudden 20` | Arena test, this launch only: my hero is knocked out 20 s into the match (`ArenaHero.testKnockOut`). One phone: a lone knockout. Both phones plus `RR_ARENA_DELAY`: a double knockout; read `arena <id> ends: mine …, theirs … → win\|lose` on both (opposite results, the earlier stamp loses) |
| `RR_ARENA_DELAY=1000` / `--es arenaDelay 1000` | Arena test, this launch only: every Arena rr_ctrl message except ArenaHello and ArenaStart reaches this phone 1 s late (a slow link), so two knockouts a moment apart cross in flight while the start stays in step |
| `--es arenaReplay rogue_mage_v1` | Android-only Stage 0 deterministic Arena parity replay through the Cocos Arena UI; fixed Rook/Vex script and golden defeat at 28.5 s. No Arena streams, records, claims, protobuf traffic, or saved hero changes; process-wide DittoService still starts. See `android-cocos/REPLAY.md` |
| `RR_RENAME_AFTER=20:Beta` | rename hero after 20 s |
| `RR_TRANSPORTS=ble\|lan\|p2p\|all` | start with only these transports |
| `RR_TCP_LISTEN=4040` | TCP listener (for the Android emulator); `RR_TCP_LISTEN_LOCAL=1` binds it to 127.0.0.1 (only this Mac's processes connect); `RR_TCP_CONNECT=127.0.0.1:4040` connects a host or player to it (two simulators with `RR_TRANSPORTS=ble` are each other's only peers) |
| `RR_TOURNEY=1v1\|2v2` | host: PVP TOURNAMENT mode and OPEN REGISTRATION in that format at launch (or keep the one a relaunch re-adopted; the 2V2 choice is open to everyone since phase 7); ignored while a saved registration is unresolved or the Raid table is in use; a running one shows the RESUME card (phase 6) |
| `RR_TOURNEY=cancel` | host: last step of the launch, CANCEL the open registration **or the running tournament** and go back to RAID (a lab host nobody can tap is left with nothing open); a tournament finished in the same launch is not cancelled: NEW TOURNAMENT and RAID. Logs `tourney: RR_TOURNEY=cancel: cancelled tournament <id>; the host is in RAID`, `… is over; nothing to cancel; …` or `… no registration or running tournament is open (…); nothing cancelled` |
| `RR_TOURNEY_REMOVE=<playerId>[,…]` | host, needs an open registration: REMOVE those entries (those player ids can't come back into it) |
| `RR_TOURNEY_START=1` | host: press START TOURNAMENT once the open registration's bracket is full (waits up to 10 s; after `RR_TOURNEY_BOTS` / `RR_TOURNEY_REMOVE`, once the removals have landed and left the board); logged and ignored when it isn't full |
| `RR_TOURNEY_ADVANCE=<n>\|all[:bots]` | host: record the next n or all results of the running tournament as test results (`how: "test"`, no match played); people beat bots unless `:bots`; a relaunch offers RESUME (the switch presses it), so it can be repeated |
| `RR_TOURNEY_PLAY=auto` | host, 1v1 (phase 4) and 2v2 (phase 7): press NEXT MATCH and START MATCH itself until the champion (matches really played; bots 1.5 s per cast; ~21 min for 8 bots). Order: ... `RR_TOURNEY_ADVANCE`, `RR_TOURNEY_PLAY`, then `RR_TOURNEY=cancel` (cancel wins). A person's phone must be ready (on its TOURNAMENT screen) or the match waits. Logged and ignored for another value |
| `RR_TOURNEY=resume` | host (phase 6): press RESUME once the RESUME card shows (a relaunch found its saved tournament `running`; it is no longer re-adopted with no button). Implied by a valid `RR_TOURNEY_ADVANCE`, `RR_TOURNEY_PLAY=auto`, `RR_TOURNEY_FORFEIT=auto`, `RR_TOURNEY_RESTART` or `RR_TOURNEY_CORRECT`; **`RR_TOURNEY=cancel` wins** (it cancels from the card without resuming). The switches after it wait up to 20 s (plus twice `RR_TOURNEY_SLOW_WRITES`) for RESUME and the live to called reset |
| `RR_TOURNEY_NOSHOW=<seconds>` | host (phase 6): the no-show hint clock, 5–600 s, default 60; bad value logged, default kept |
| `RR_TOURNEY_FORFEIT=auto` | host (phase 6; 2v2 since phase 7): press FORFEIT once per match for the first person whose no-show clock ran out (in 2v2 for that person's team) (use with `RR_TOURNEY_NOSHOW=30`: 30 s against a just-relaunched hardware host; the clock starts when the engine first sees the match called, so a relaunch's reconnect time (10–14 s observed on the lab phones) counts against it, and a shorter clock can forfeit the team that is present); exact word `auto` only; implies RESUME |
| `RR_TOURNEY_RESTART=<seconds>` | host (phase 6; 2v2 since phase 7): press RESTART MATCH once, that long (1–600 s) into the first live match; implies RESUME |
| `RR_TOURNEY_CORRECT=<matchId>:a\|b\|again` | host (phase 6; 2v2 since phase 7): one CHANGE RESULT once the document loads (`r1m0:b`; `again` = PLAY AGAIN); the rule can refuse it (logged); implies RESUME |
| `RR_TOURNEY_SLOW_WRITES=<ms>` | host (phase 6): hold each staff write and each RESUME write 0–30000 ms before it goes to Ditto, so "Saving the result…" / "Still saving" can be seen with the buttons greyed; bad value logged and ignored |
| `RR_TOURNEY_WATCH_CAP=<n>` | host (phase 5): how many phones may watch a match at once, 0–40, default 4 (safe on LAN; while the host is on Bluetooth only (the table switched with `TableHost.tableTransports`, or the host's own radios: System Configuration's NETWORK, `RR_TRANSPORTS=ble`) the cap in force is 0 by itself unless `RR_TOURNEY_WATCH_CAP` was given at launch (`TourneyMatchCore.effectiveWatchCap`, logged), because on Bluetooth alone even the fighters failed once the other entrants' phones were on the mesh; staff set nothing, the switch stays as an override); **0 = "full" for everyone, not off** (phones show the full line and retry every 15 s); bad value logged, default kept |
| `RR_TOURNEY_WATCH=1` / `--ez tourneyWatch true` | player (phase 5): press WATCH whenever it shows (an entrant not in the called or live match) |
| `RR_TOURNEY=register\|create\|solo\|join:CODE` | player: open the Tournament lobby and act in the newest open tournament with the selected hero (`register` = 1v1, the rest 2v2; `join:CODE` waits up to 10 s for the team); Android `--es tourney …`, read only when the activity is created afresh, not by a running activity's new intent (`am start -S`, or force-stop first) |
| `RR_TOURNEY_BOTS=<n>\|<class>,<class>+<class>` | host, needs an open registration: write test entries for bots (at most 40; `a+b` = one prebuilt 2v2 team). Bot ids restart at 1 each launch: a relaunch rewrites the same entries instead of adding more |
| `RR_MESH=1` | open the mesh graph at launch |
| `RR_DROP_LIVE=20:close\|abandon\|dup\|orphan` | player: drop only `rr_live` once, 20 s after it connects (`--es dropLive …`); reconnect tests |
| `RR_SPLASH=0` / `--ez splash false` | skip the Kinbrava Mesh launch splash for this launch (screenshots, taps right after launch); both apps show it ~2.8 s on every cold launch otherwise |
| `RR_SNAPSHOT=1` | iOS: window PNG every 10 s → `Documents/snapshots/` |
| `RR_ORIENTATION=landscape\|portrait` | iPhone: turn the window once at launch (works while the Mac is locked; iPads ignore it) |
| `RR_USE_SERVER=1` | force server mode (breaks Data Streams, SF-011) |

Android: `adb shell am start -n com.ditto.runeraid.player/com.ditto.runeraid.cocos.MainActivity` + `--es joinCode ABCD --es classId mage --es hero Name --ez autoPlay true --ez autoAim true --es arena create|join --es arenaStage lava_bridge --es arenaMock 2v2 --es transports ble|lan|p2p|all --es tcpConnect 10.0.2.2:4040 --es tourney register|create|solo|join:CODE --ez tourneyWatch true`. The tournament extras (and `--es joinCode`) are read when `MainActivity` is created afresh (`onCreate` with no saved state); a running activity's new intent re-runs only Arena intents, so use `am start -S`.

## Multi-device recipe (one Mac)

Needs an offline license in `apple/Config/Secrets.xcconfig` and `ditto.properties`; without one the apps use the server and streams fail.

```bash
P=build/DerivedData/Build/Products
RR_HOST_CODE=ABCD RR_AUTOSTART=1 RR_TCP_LISTEN=4040 "$P/Debug/RuneRaidHost.app/Contents/MacOS/RuneRaidHost" &
xcrun simctl install <UDID> "$P/Debug-iphonesimulator/RuneRaidPlayer.app"
SIMCTL_CHILD_RR_JOIN_CODE=ABCD SIMCTL_CHILD_RR_HERO=Alpha SIMCTL_CHILD_RR_AUTOPLAY=1 \
  xcrun simctl launch --console <UDID> com.ditto.runeraid.player
./gradlew :android-cocos:app:installKotlinDittoDebug
adb shell am start -n com.ditto.runeraid.player/com.ditto.runeraid.cocos.MainActivity \
  --es tcpConnect 10.0.2.2:4040 --es hero Beta --es joinCode ABCD --ez autoPlay true
```

The emulator can't find peers over mDNS; `tcpConnect` + `RR_TCP_LISTEN` is the only way in. The launch intent's `--es transports` / `--es tcpConnect` are handed to Ditto before it opens, so on a cold start Ditto opens a short wait (tens to hundreds of ms, at most 2 s) after `MainActivity.onCreate`. `tcpConnect` adds the address to `connect.tcpServers`, so it works with `--es transports ble` too (SF-025). Isolated from the lab mesh: iPad simulator host `RR_TRANSPORTS=ble RR_TCP_LISTEN=4040`, iPhone simulator `RR_TRANSPORTS=ble RR_TCP_CONNECT=127.0.0.1:4040`, emulator `--es transports ble --es tcpConnect 10.0.2.2:4040` on a fresh start (`am force-stop` first): the launch intent's switches apply before `sync.start()`, so LAN never runs; a new intent to a running app applies them only after start. With LAN on, the emulator does reach lab devices over mDNS (guide 02). Simulators and emulators have no Bluetooth: Bluetooth tests need real devices.

**A registration run (PvP Tournament phase 2):** iPad simulator host `RR_TRANSPORTS=ble RR_TCP_LISTEN=4040 RR_TCP_LISTEN_LOCAL=1 RR_TOURNEY=1v1|2v2 RR_TOURNEY_BOTS=… RR_HOST_CODE=TSTX`, iPhone simulator `RR_TRANSPORTS=ble RR_TCP_CONNECT=127.0.0.1:4040 RR_HERO=… RR_TOURNEY=register|create|solo|join:CODE`, emulator with Bluetooth only **saved before its first start**, `am force-stop`, then `--es transports ble --es tcpConnect 10.0.2.2:4040 --es tourney …`, always `adb -s emulator-5554`. Never the Mac host or player (its Bluetooth reaches the lab). Before trusting the run read every log: each remote peer is one of yours (`remote.peer_id` on the host, `tourney: N peer(s) in presence` on the phones), no `mDNS` / `DNS-SD` line. Delete the simulators and uninstall the emulator app afterwards. Details and what to look at: guide 02 "A registration run". On a physical lab host CANCEL the test tournament and relaunch the iPad with only `RR_HOST_CODE=LABX`.

**A bracket run (PvP Tournament phase 3):** same isolation as above on an **iPad simulator host, never the Mac host** (its Bluetooth reaches the lab): `RR_TOURNEY=1v1 RR_TOURNEY_BOTS=6 RR_TOURNEY_START=1` with two iPhone simulators (`RR_TOURNEY=register`) makes a bracket of 8, then relaunch the host with `RR_TOURNEY_ADVANCE=2`, `all:bots`, and last `RR_TOURNEY=cancel`; look at the phones' "Your next match: …, N matches from now" and "Champion: …". On the physical lab the iPad mini is the host by launch switches (`devicectl device process launch -e '{"RR_HOST_CODE":"LABX",…}'`) and Android phones start with `--es tourney register`; afterwards `RR_TOURNEY=cancel`, relaunch the iPad with only `RR_HOST_CODE=LABX`, restore each phone's prefs from its backup and revoke permissions you granted with adb. Details: guide 02 "A bracket run".

**Spectators (phase 5):** same setup as the whole 1v1 run (iPad simulator host, never the Mac), plus host `RR_TOURNEY_WATCH_CAP=1` to see the full line, and `RR_TOURNEY_WATCH=1` / `--ez tourneyWatch true` on phones that are entrants but not in the match. Check the host log (`is watching (n of cap)`, `watching is full`), the watch screen, the booth view and the YOU'RE UP alert. Guide 02 has the recipe.

**When things go wrong (phase 6):** iPad simulator host (never the Mac), same isolation as the whole 1v1 run. A no-show: host `RR_TOURNEY_NOSHOW=30` (30 s against a just-relaunched hardware host: the clock starts when the engine first sees the match called, so the phones' reconnect to the relaunched host, 10–14 s observed, counts against it), a phone registers and is closed, relaunch the host with `RR_TOURNEY_START=1` (then RESUME, by hand or through `RR_TOURNEY_FORFEIT=auto`): the seat counts down, FORFEIT is highlighted at 0. Saving: add `RR_TOURNEY_SLOW_WRITES=20000` and press RESTART or CHANGE RESULT. RESUME: relaunch with no tournament switch to see the card; `RR_TOURNEY_CORRECT=r1m0:a` resumes by itself. Bots: unique names ("Bot Mira", "Bot Mira 2"). The iPad's dialogs are alerts, so KEEP shows.

**A whole 1v1 tournament (phase 4):** iPad simulator host (never the Mac) `RR_TRANSPORTS=ble RR_TCP_LISTEN=4040 RR_TCP_LISTEN_LOCAL=1 RR_TOURNEY=1v1 RR_TOURNEY_BOTS=7 RR_TOURNEY_START=1 RR_TOURNEY_PLAY=auto RR_HOST_CODE=SIMX RR_SPLASH=0`; a phone registers with `RR_TOURNEY=register RR_AUTOPLAY=1` (Android `--es tourney register --ez autoPlay true`; **`RR_AUTOPLAY` with `RR_TOURNEY` means auto-cast the match, not Raid bot mode**). To see YOU'RE UP and the countdown use `RR_TOURNEY_BOTS=1`, no PLAY, and tap NEXT MATCH / START MATCH. Read the host log for `tourney match: called / ready / live / result`, the phone's for `tourney match (phone): YOU'RE UP / welcome / live / finished / stopped`. Restore: `RR_TOURNEY=cancel`, then only `RR_HOST_CODE=LABX` on the iPad; guide 02 has the lab recipe. The match logic is tested in RRFormat (`TourneyMatchCoreTests`, `TourneyMatchClientCoreTests`; RRNet has no test target) and android/net (`TourneyMatchClientCoreTest`).

**The Cocos player in a tournament (2026-12-04):** iPad simulator host `RR_TRANSPORTS=ble RR_TCP_LISTEN=4040` (all interfaces, no `RR_TCP_LISTEN_LOCAL`) plus the tournament switches; physical phones `adb -s <serial> shell am start -S -n com.ditto.runeraid.player/com.ditto.runeraid.cocos.MainActivity --es transports p2p --es tcpConnect <Mac Wi-Fi IP>:4040 --es hero Vex --es classId mage --es tourney register` (2v2 `create` / `join:<code>`; `--ez autoPlay true` for a phone nobody taps; `--ez tourneyWatch true` to watch), radio permissions by `pm grant` for the run. P2P Wi-Fi reaches the lab mesh: end with host `RR_TOURNEY=cancel`, and on each phone `am force-stop`, `pm clear com.ditto.runeraid.player`, HOME. Guide 02 has the recipe. Tests: JVM `./gradlew :android-cocos:app:testKotlinDittoDebugUnitTest :android:core:test`; device `ANDROID_SERIAL=<serial> ./gradlew :android-cocos:app:connectedKotlinDittoDebugAndroidTest -PcocosPlayerAbi=arm64-v8a` (`TournamentLobbyAccessibilityTest`, `TournamentDuelAccessibilityTest` with the rest of the suite; it uninstalls the app when done, so reinstall the debug build after). Arena regression: `--es arenaReplay rogue_mage_v1` must still end as `android-cocos/REPLAY.md` says. Duel perf: `tools/perf/duel-window.sh` (gfxinfo and FrameTimeline don't see the Cocos SurfaceView; guide 02). **Lab phones and signing:** the lab phones used in that plan (Pixel 6, Pixel 10a, Galaxy Z Fold5) had a release player signed with another key; with the owner's approval they were wiped and now carry this Mac's debug build, so `adb install -r` of a debug build from this Mac works there. Their old heroes, prefs and prize-code history are gone. Check another phone's signature before installing (`adb install -r` fails with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`); never uninstall without the owner's approval.

**A whole 2v2 tournament (phase 7):** the same isolation (iPad simulator host, never the Mac): host `RR_TOURNEY=2v2 RR_TOURNEY_BOTS=warrior+cleric,mage+rogue,cleric+warrior RR_TOURNEY_START=1 RR_TOURNEY_PLAY=auto` (one prebuilt bot team per `a+b`; with two phones that is 8 players, a bracket of 4 teams; solos are paired at START; START waits only 10 s for the bracket to fill, so if the phones register later, relaunch the host with `RR_TOURNEY_START=1` or press START TOURNAMENT), one phone `RR_TOURNEY=create` (or `--es tourney create`), its partner `join:<code>` from the creator's log or screen, or both `solo`. Check: four seat lines and FORFEIT per team on the host, the booth's two teams, drag onto either opponent or the partner on the phones (gold rings, "not now" on a wrong hero), aim badges, "You won!" / "Your team is the champion!". 2v2 balance: `./gradlew :android:core:simulateArena` writes the "2v2" section of `docs/arena-sim.md`; `ArenaSimTest.twoVTwoKeepsEveryClassInRange` / `noTeamCompositionDominates` gate it in `:android:core:test`.

**The booth screens and the booth ping (plan 2026-12-04; the recipe that worked).** A Bluetooth-only host takes no link by design, so the usual isolation shows the booth screens but never a ping graph.
- **Screens (isolated, worked):** one iPad simulator host alone (iPad mini and iPad Pro 11 for the sizes), `RR_TRANSPORTS=ble RR_TCP_LISTEN=<port> RR_TCP_LISTEN_LOCAL=1 RR_SNAPSHOT=1 RR_HOST_CODE=SIM? RR_SPLASH=0`, **all bots, no phones**: `RR_TOURNEY=1v1 RR_TOURNEY_BOTS=8 RR_TOURNEY_START=1 RR_TOURNEY_PLAY=auto` (the live match, the called match on the bracket); `RR_TOURNEY_ADVANCE=<n>` for a part-played bracket, `all` for the champion; `RR_TOURNEY_BOTS=32` for the scrolling bracket; `RR_TOURNEY=2v2` with `RR_TOURNEY_BOTS=16` for 8 teams. A simulator has no Bluetooth, so the host log has no `remote.peer_id` and the tournament never leaves the Mac. Rotate with Xcode's DeviceHub (axe can't rotate an iPad simulator). People's rows read "Bluetooth only: no ping" there.
- **Graphs (not isolated):** the host must take links, so not Bluetooth only; every `lan` / `p2p` simulator host tried (even with `RR_TCP_LISTEN_LOCAL=1`, phones on `RR_TCP_CONNECT`) met lab peers over mDNS or AWDL and synced the test tournament to the lab mesh. **A LAN host leaks.** Check graphs on the physical lab instead; if a simulator run is unavoidable, end it with `RR_TOURNEY=cancel` (a `done` all-bot tournament can't be cancelled and stays in lab lobbies for 24 h).
- What to look at: host `tourney match: <player> linked (n of 16)`, `booth ping: n linked; <player>: <ms> ms`, `unlinked (… closed)` when a phone leaves TOURNAMENT, `the host is on Bluetooth only: …, no new links`, `n link(s) dropped (stopped)` on CANCEL; phone `tourney match (phone): welcome: linked to <id>` / `link refused …; hello again in 30 s`. Lab gate (spec): 8 or more idle phones linked on LAN plus a live match; the fighters' `max gap ms live` and RTT within `docs/tournament-fanout.md`'s phase-5 numbers. Logic tests: `TourneyMatchCoreTests` (links), `TourneyMatchClientCoreTests` / `TourneyMatchClientCoreTest` (link mode, twins), `PingTrackTests`, `BracketLayoutTests` (RRFormat), `tools/rrnet-view-tests.sh` (`HostDuelViewTests`).

## Restoring phone prefs

When you back up a phone's prefs (Android `runeraid.xml`, an iOS plist) and put it back after a test, drop `claimCodeNext` and `claimCodeNextRun` from the restored file. A restored backup brings back a claim code that a run already used; the phone then spends it again, two runs share one hash, and a lookup finds both. The app makes a fresh code when the keys are missing. On iOS, restore with the app's own code or reinstall, not a plist copy.

Test runs also leave `runs`, `arenaResults` and `claims` records in the mesh (events such as `LabTest`); they sync to any device that joins. **Lab clean-up:** records played only by bots (a raid of only bots; an Arena match whose two records are both marked `selfBot`) can be removed from the mesh with the host's System Configuration → PRIZES → REMOVE BOT-ONLY RECORDS (it shows the count, asks, then deletes) or by launching the host once with `RR_REMOVE_BOT_RECORDS=list` (read the list), then `=1`; read the count in the row or the log line first and check it is the known lab bot records. Records with a person and `claims` are never removed. A phone offline for more than 7 days can bring a record back: run it again. Use an event name for a run you want to read on its own. The physical iPad can't be tapped from the Mac, so use `RR_STATS` and the `RR_CLAIM_*` switches to open and drive the CLAIM and LEADERBOARD screens, and read the log lines `stats: wrote …` and `stats: <coll> N document(s)`.

## Demo bots

- **Phones open on the Main screen** (plain launch): tap RAID W/HOST or ARENA PVP for a lobby; SETTINGS and PRESENCE VIEWER are only there. A remembered join code only fills the CODE field. `RR_JOIN_CODE` / `joinCode`, `RR_ARENA` / `arena`, the Arena mock, `RR_AUTOPLAY` / `autoPlay` and a saved bot go straight to play. LEAVE and "Back to the lobby" land on that mode's lobby, which has a back arrow to the Main screen (Android: system Back too). Rule: `MainMenu` (RRFormat / android/net).
- **System Configuration (the host's cog; SETTINGS on a phone's Main screen) replaces most demo switches:** host difficulty (PLAYERS VOTE / EASY / NORMAL / HARD, from the next run if one is on), event name + table label, host bots; phones HUMAN / BOT (skill, class, nearest or code), event name, CLEAR PLAYERS FROM DEVICE. CLEAR PLAYERS also gives the phone a fresh player id and forgets its join code. Saved per device (UserDefaults / SharedPreferences); `RR_DIFFICULTY`, `RR_AUTOPLAY`, `RR_EVENT`, `RR_TABLE_LABEL` (and the Android extras) still work and win for one launch without being saved. Before a lab test that clears players or changes settings, back up the app's prefs (Android: `adb shell run-as com.ditto.runeraid.player cat shared_prefs/runeraid.xml`; iOS device: `devicectl device copy from --domain-type appDataContainer --domain-identifier com.ditto.runeraid.player --source Library/Preferences/com.ditto.runeraid.player.plist`) and restore them after.
- Phone bot mode: System Configuration → PLAYER → BOT (5 taps on the brand in a lobby header also open it); or `RR_AUTOPLAY=1` / `--ez autoPlay true` for one launch (Good, `RR_CLASS`/`classId`, `RR_JOIN_CODE`/`joinCode` or the nearest table). Remembered until HUMAN.
- Host bots: "+ ADD BOT" in the host's main view or System Configuration → GAME, or `RR_HOST_BOTS` (RAID only: greyed in PVP TOURNAMENT mode; seated once a registration saved by the last launch is resolved without re-adopting, at once when none is saved, and not when it is re-adopted (logged) unless `RR_TOURNEY=cancel` is set, which seats them once the cancel is written and the host is back in RAID, so add `RR_TOURNEY=cancel` if the last test left one open; with `RR_TOURNEY` the bots are seated first and the tourney switch is ignored with a log line). The physical iPad can't be tapped from the Mac: use `RR_AUTOSTART=1` + `RR_HOST_BOTS` and let one phone's Hello start the raid (stop other players first).
- Simulator: `./gradlew :android:core:simulate` (≈ 20 s) → `docs/balance-sim.md` (generated; don't hand-edit): 200 whole runs per party size × difficulty × skill, and a gate table (parties 2–4: Easy ≤ 180 s, Good ≥ 90 %, Masher ≤ 50 %; Normal 240–360 s, Good ≥ 85 %, Masher ≤ 25 %; Hard 420–480 s, Expert ≥ 80 %, Good ≥ 60 %, Masher ≤ 5 %). `--balance <json>` simulates another balance file, `--runs <n>` changes the runs per setup and `--seed-offset <n>` plays other seeds (tuning; pass them with `--args="<report path> --balance … --runs …"`). `BalanceGatesTest` (in `:android:core:test`, ≈ 6 s) checks the same gates on an independent 60-run sample, so a balance change that breaks a gate fails the build.
- PvP Arena simulator: `./gradlew :android:core:simulateArena` → `docs/arena-sim.md` (generated; 500 bot-vs-bot 1v1 matches per class pair; every class's overall win rate must be 0.40–0.60). Run after changing an `arenaDeck`, `arenaHp`, `arenaWeaknesses` or an Arena-only card.
- Seeing a telegraph / VICTORY quickly: host `RR_DIFFICULTY=easy` + 4 Good host bots wins Easy in ≈ 2.5 min (elite room 2 and the boss room telegraph; room 1 has none). To see ENRAGED, join one idle player (no autoplay) and wait out the 60 s Easy clock.
- iPhone Duo simulator: `axe tap` fails on it; record the drag with `simctl io <udid> recordVideo --display=3 out.mp4` and `ffmpeg -i out.mp4 -vf fps=10 f%03d.png`.

## Screenshots and taps

```bash
xcrun simctl io <UDID> screenshot shot.png
adb exec-out screencap -p > shot.png
axe describe-ui --udid <UDID>            # /opt/homebrew/bin/axe; find labels/frames
axe tap --label "Join" --udid <UDID>     # or -x/-y in points
axe type 'ABCD' --udid <UDID>
axe --output shot.png screenshot --udid <UDID>
```

`RR_SNAPSHOT=1` files: `xcrun simctl get_app_container <UDID> com.ditto.runeraid.player data` → `Documents/snapshots`; on a device use `devicectl device copy from … --source Documents/snapshots`. Look at the screenshot before saying a screen works.

## Foldables and landscape

Layouts follow `PlayerLayout` (wide / tight / short = wide and tight, by size): [06 §Screen sizes](../../../docs/guide/06-game-flow-and-screens.md). Recipes: [02 §Foldables](../../../docs/guide/02-tools-testing-and-art.md).

- **Emulator can't join a Mac host ("Remote peer is at capacity for this transport", or `Rejected(HandshakeFailed)` for a while):** booted simulators running Rune Raid fill the Mac host's TCP slots over the LAN. Start the host with `RR_TRANSPORTS=p2p` and a fresh `RR_TCP_LISTEN` port (e.g. 4057) so only the forced emulator link uses TCP; the first stream handshakes can take ~30 s.
- **Landscape on the emulator:** `adb shell wm user-rotation lock 1` (`lock 0` back; `settings put system user_rotation` alone didn't turn a Pixel 9 Pro Fold AVD). Lab sizes on one AVD: `wm size 1080x2424` (Pixel 10a), `904x2316` (Fold5 cover), `1812x2176` (Fold5 inner), all `wm density 420`; screenshots need `screencap -d <display id>`.
- **Android portrait hold:** a fight on a window whose shorter side is under 380 dp (Fold5 cover) asks for portrait (`ScreenFit.lockPortrait`; logcat `orientation: …`). A Fold AVD's display ignores orientation requests (large screen): `adb shell wm set-ignore-orientation-request false` to see it, `true` to restore.
- **iOS rotation in DeviceHub:** its device window has a **Rotate Right** button (press it via System Events, like `tools/foldables/duo_fold.js`). DeviceHub, `duo_fold.js` and `axe hinge`/`axe rotate` all fail while the Mac is locked ("Motion sample reports invalid angle"), and a new Duo simulator must be opened in DeviceHub once before `axe` can turn it.
- **Physical Fold5:** `adb shell cmd device_state state 0` (cover) / `state 3` (inner, leave it here) / `state reset`; displays `4630947175568309891` inner, `4630946481096930692` cover.
- **Game Mode (Android):** set it with `adb shell cmd game mode performance|standard com.ditto.runeraid.player` (performance = full effects, standard = reduced; the app re-reads it on resume and when its window gets focus back, e.g. after the Game Booster panel closes), record the mode found and put it back (standard); `--es effects auto|full|reduced` forces the level for one launch. Measure in both modes: [02 §Android animation performance](../../../docs/guide/02-tools-testing-and-art.md).
- **Reduce Motion (Apple):** the duel and booth scenes' reduced effects level, whatever GRAPHICS says (GRAPHICS REDUCED, or AUTO in Low Power Mode or heat, give the same level; `RR_EFFECTS=reduced` for one launch). On a simulator: `xcrun simctl spawn <UDID> defaults write com.apple.Accessibility ReduceMotionEnabled -bool true`, relaunch the app, and set it back to `false` afterwards (the app reads it live on a device). The duel's 2v2 look without networking: `RR_ARENA_MOCK=2v2 RR_TRANSPORTS=ble RR_SPLASH=0` (it casts nothing, so bolts need the headless shots or a real match).
- **Android animation performance:** measure a release APK signed with the debug key (gfxinfo/meminfo/logcat per 40 s window, heap across fights by relaunching only the host): recipe and budgets in [02 §Android animation performance](../../../docs/guide/02-tools-testing-and-art.md).

- **iPhone Duo:** Xcode 27's DeviceHub (not Simulator.app) folds it: `osascript -l JavaScript tools/foldables/duo_fold.js Open|Closed`. Screenshot `--display=1` (cover) or `--display=3` (inner).
- **Android:** AVD `-d pixel_9_pro_fold`; `adb emu fold|unfold`; `screencap -p -d <id>` (ids from `dumpsys SurfaceFlinger --display-id`; **the fold emulator has two displays, so a plain `screencap` can grab the wrong one: always pass `-d`**); `settings put system fold_lock_behavior_setting stay_awake_on_fold_key` so folding doesn't pause the app.

## Logs and latency

- Apple stdout lines start with `[RuneRaid]` (peer key, transports, `hub(<role>): …` stats every 5 s). Android: `adb logcat -s RuneRaid`.
- RTT CSVs: `Documents/latency/` (Apple), `files/latency/` (Android: `adb shell run-as com.ditto.runeraid.player cat files/latency/<f> > <f>`), Mac `~/Library/Containers/com.ditto.runeraid.<host|player>/Data/Documents/latency`. Summarize: `tools/latency/summarize.py rtt-*.csv --markdown`; results go in `docs/latency.md`.

## Sound recipe (local models, `tools/audio/`)

1. `uv run tools/audio/make_audio.py <set> [ids…]` (sets `music`, `stings`, `sfx`, `ui`; ACE-Step in `$RR_ACESTEP_HOME`, MOSS in `$TTRPG_SFX_HOME`, sfxr built in). Slow; never part of a build.
2. `uv run tools/audio/review_audio.py <set> --open`: listen, APPROVE or REJECT with a note (writes `audio/<set>/<set>.json` and `build/audio/approved/`; back that folder up).
3. `uv run tools/audio/audiolib.py --summary` must print `all sets complete`.
4. `uv run tools/audio/install_audio.py`, then `--check`: RRNet `Resources/Sound/<cue>.m4a|.caf`, Android `assets/sound/<cue>.ogg`, and `cpp/sfx/src/CatalogData.inc` regenerated (generated: never edit). Rebuild.
5. Tests: `uv run --with pytest --with numpy --with soundfile pytest tools/audio/tests -q`; the C++ rules `cmake -S cpp/sfx -B build/cpp-sfx && cmake --build build/cpp-sfx && ctest --test-dir build/cpp-sfx`.

Details: guide 02, "Sound pipeline".

Playing it (guide 11): the shared `rrsfx::Director` decides, Apple `SoundPlayer` (RRNet), Cocos `SoundPlayer.cpp` and MonoGame `SoundPlayer.cs` play. MonoGame: `python3 monogame/tools/check.py` runs `--check-sound` (headless: shared rules, every cue's Ogg, Raid moments, the player's command log; no window or audio device needed), or run `./RuneRaid --check-sound` from a published build; `RR_SOUND_LOG=1` prints the commands. The same script finds or installs the pinned .NET 11.0.101 SDK on a fresh clone (`build/dotnet-11.0.101`: used, else a linked host SDK, else `dotnet-install.sh`). Check a change with the log on (`RR_SOUND_LOG=1` / `--ez soundLog true`): simulator `xcrun simctl spawn <UDID> log stream --level debug --predicate 'subsystem == "com.ditto.runeraid" AND category == "sound"'`, Android `adb logcat -s RRSound`. A duel's sounds without networking on Android: `--es arenaReplay rogue_mage_v1`. Raid sounds: Apple and Kotlin have the same vector tests (`RaidSoundFeedTests`, `RaidSoundFeedTest`) over the shared `PhoneRaid`; check a Raid run by the log (its hit, kill, room and run cues). Tests: `SoundPlayerTests` in `tools/rrnet-view-tests.sh`, `CocosSoundTest` in `./gradlew :android-cocos:app:testKotlinDittoDebugUnitTest`. Sounds are judged by ear on devices (lag, clicks, loop seams, loudness).

## Art recipe (PixelLab)

1. Edit `art/<set>/<set>.json` (sets: portraits, monsters, backgrounds, icons, ui, cards (one picture per balance card id), plus castle_monsters, castle_rooms, dungeon_extra_monsters, dungeon_extra_rooms, jungle_monsters, jungle_rooms, and `booth` (the iPad tournament booth's three backdrops `hall`, `bracket`, `champion`, 576×432)).
2. **Ask the user before generating.** `make_art.py` = 1 generation per image; `make_ui.py` = 10–25 per panel. Needs `PIXELLAB_API_TOKEN` or the `pixellab` MCP server in `~/.claude.json`.
3. `tools/art/make_art.py <set> [ids]` (missing ones if no ids) or `tools/art/make_ui.py [ids]` (also measures 9-slice into `ui.json`).
4. `tools/art/gallery.py <set> --open` → `build/art/<set>.html`; review.
5. `tools/art/install_art.py` → RRNet `Resources/{Portraits,Monsters,Backgrounds,UI,Icons,Fonts}` and Android `assets/…` + `res/font`. The installer only installs sets listed in its `MONSTER_SETS` / `BACKGROUND_SETS`, and in a set with an `approved` field only approved items. Monsters are renamed `monster_<wireId>.png`; backgrounds are `background_<wing id>.png` (both apps: the host's rooms and the phone's monster panel); the PvP arenas (`ARENA_SETS`: art/arenas, 16) are `background_arena_<id>.png` (approved items only, no wing check); cards `card_<card id>.png` (`Resources/Cards`, `assets/cards`); the booth set (`BOOTH_SETS`) `Backgrounds/booth_<id>.png`, Apple only (RRNet, so the player apps carry them too; not installed for Android). In `ui`, an item with an `approved` field installs only when true. The six card frames are lengthened to 195×300 by `tools/art/stretch_frames.py` from `art/ui/card_frame_*_original.png`: re-run it after any `make_ui.py` on a card frame. Rebuild. Animated monsters (`ANIMATED_SETS`: art/hidden_boss_adam, Adam Fish) are exported by `tools/art/export_hidden_boss_adam.py` (approved prepared frames, no PixelLab) and installed to `Resources/Animations` + `assets/animations` as `monster_<wireId>.json` (clips, fps, hit/beat frames, idle blink; from the art JSON's `native_playback`) and one cropped sheet per clip; the idle frame is also the static `monster_<wireId>.png` and the boss's room its background. Needs ImageMagick (`magick`).

Apps load art via `Portraits`, `MonsterArt`, `BackgroundArt`, `CardArt`, `UIArt.icon` / `FramePanel` (Apple `RaidModel.swift`) and `Portraits.image/monster/icon/panel/card` + `FramePanel`, `RoomBackgrounds` (Android). Font: `.font(.px(...))` on Apple, `PixelTypography` on Android.

## Common failures

| Symptom | Fix |
| --- | --- |
| `unsupported Swift architecture` / x86_64 errors on generic Simulator or macOS | Pass `ARCHS=arm64` on the `xcodebuild` line; the project setting doesn't reach SwiftPM packages (SF-009) |
| xcodebuild stops on plugin trust | Add `-skipPackagePluginValidation` (swift-protobuf plugin) |
| AndroidX needs a newer compileSdk | compileSdk stays 37 (SF-007) |
| Streams never connect: `MissingIdentity`, `Rejected(PeerNotFound\|HandshakeFailed)` | Server mode. Set an offline license on every device; don't use `RR_USE_SERVER` / `dittoUseServer` (SF-011) |
| Mac apps don't sync | Check the target's `ENABLE_*` sandbox settings (network in/out, Bluetooth) match the entitlements |
| `empty host` / URL is just `https:` | In xcconfig write `https:/$()/host` |
| Pixel: `dns error … failed to lookup address` | Screen asleep/locked; keep it on |
| Apple app crashes at launch in `getOrCreateClass` | A Kotlin name that clashes with NSObject (`self`, `description`, `hash`, `class`) is exported to Swift; rename it |
| Fixtures check fails | Regenerate with fixturegen after a schema change; never edit `proto/fixtures` |

## Rules to keep

- Never commit `ditto.properties`, `apple/Config/Secrets.xcconfig`, `local.properties`.
- Edit `apple/RuneRaid.xcodeproj` directly; don't regenerate from `apple/project.yml`.
- Change both `StreamHub`s together. Keep Ditto 5.2.0 on both platforms.
- Ditto code: load the Ditto skill first; log problems in `docs/skill-findings/` and mark workarounds `// SKILL-FINDING SF-###: …`.

## Kinbrava branding exports

`python3 tools/art/install_kinbrava_branding.py` installs approved menu art, the supplied Ditto credit, Apple layered icons and Android adaptive/monochrome icons. The full `install_art.py` calls it too. Icon edits originate in `art/branding/kinbrava`, never the installed copies. `docs/kinbrava-branding.md` records native validation and store-export paths.
