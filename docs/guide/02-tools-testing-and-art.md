# 02 — Test switches, local testing, art and the skills process

How to drive the apps in test runs, read their logs, measure latency, make and install art, and follow the Ditto agent-skills test. As built on 2026-11-17. Repo build and install basics are in [01-repo-and-build.md](01-repo-and-build.md).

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
| `RR_AUTOPLAY=1` | Player: Raid = bot mode on for this launch, not saved (Good, class from `RR_CLASS`, table from `RR_JOIN_CODE` or the nearest one, hero "Bot <Class>"); Arena = auto-play | `apple/RuneRaidPlayer/RuneRaidPlayerApp.swift`, `TableClient.startBot`, `ArenaClient.swift` |
| `RR_HOST_BOTS=warrior:good,cleric:expert` | Host: seat these host bots at launch (`class:casual\|good\|expert`, comma-separated) | `apple/RuneRaidHost/RuneRaidHostApp.swift` |
| `RR_DIFFICULTY=easy\|normal\|hard\|vote` | Host: System Configuration's difficulty for this launch, not saved. A fixed pick ignores phone votes, leavers and resets to the lobby; `vote` = the players' vote | `TableHost.init` (`HostSettings.applyLaunchSwitches`), `RaidRoom.setHostDifficulty` |
| `RR_EVENT=Name`, `RR_TABLE_LABEL=Table 4` | Event mode on with this event name (host and player) / table label (host), for this launch, not saved | `TableHost.init`, `TableClient.settings` |
| `RR_CONFIG=1` | Open System Configuration at launch (screenshots; the iPhone Duo simulator can't be tapped) | `HostLobbyView.swift`, `PlayerView.swift` |
| `RR_STATS=leaderboard\|claim` | Host: open the LEADERBOARD or the CLAIM screen at launch (the physical iPad can't be tapped from the Mac). Player: `RR_STATS=codes\|leaderboard` opens MY CODES or the LEADERBOARD | `HostLobbyView.swift`, `PlayerView.swift` |
| `RR_CLAIM_MODE=SCAN\|ENTER CODE\|SEARCH` | Host: pick the CLAIM tab | `ClaimViews.swift` |
| `RR_CLAIM_CODE=RR-…` | Host: prefill ENTER CODE (the code is hashed and looked up) | `ClaimViews.swift` |
| `RR_CLAIM_QUERY=name`, `RR_CLAIM_WINDOW=1 HOUR\|TODAY\|7 DAYS\|ALL` | Host: fill SEARCH | `ClaimViews.swift` |
| `RR_CLAIM_MARK=1` | Host: mark the first unclaimed hit claimed once, after waiting up to 20 s for the record to sync. Test launches only | `ClaimViews.swift` |
| `RR_AUTOAIM=1` | Player: move the aim dot in a circle (latency runs, no finger needed) | `TableClient.swift` |
| `RR_CLASS=warrior\|mage\|cleric\|rogue` | Player class (default `warrior`); also the class for `RR_HERO` | `TableClient.swift`, `Characters.swift` |
| `RR_HERO=Name` | Select the saved hero with this name, or create it (`HeroSwitch`, RRFormat; Android twin for `--es hero`). With `RR_CLASS` (`--es classId`) it selects a hero with that name **and** class; if the only one with that name has another class, it leaves that hero alone and creates a new one of the class asked for. No class given: the first hero with the name, else a new warrior | `Characters.swift`, `HeroSwitch.swift` |
| `RR_RENAME_AFTER=20:Beta` | Rename the selected hero after 20 s (tests live presence-metadata updates) | `Characters.swift` |
| `RR_ARENA=create\|join` | Player: switch to Arena and create a match, or join the first open one | `ArenaClient.swift`, `PlayerView.swift` |
| `RR_ARENA_STAGE=<id>` | Player: force the PvP arena (backdrop and the name in the countdown) for this launch, not saved; ids as in `ArenaStage.all` (e.g. `lava_bridge`). An unknown id is ignored and the match seed picks (`ArenaStage.pick`) | `ArenaClient.swift`, `ArenaView.swift` |
| `RR_ARENA_MOCK=2v2` | Player: opens the Arena duel at once with look-only 2v2 mock state, as Android's `--es arenaMock 2v2`: opponents Vex and Mara, teammate Gorin above you, your hand from your class's Arena deck, "Gorin hit Vex with Smite: 12"; no networking, casts go nowhere; power and HP tick until `leave()` stops the ticker. For this launch, never saved (the RAID / ARENA choice isn't changed). Arena lava_bridge unless `RR_ARENA_STAGE` is given | `RuneRaidPlayerApp.swift`, `ArenaClient.startMock` |
| `RR_ARENA_SUDDEN=20` | Player, Arena test: my hero is knocked out 20 s into the match (`ArenaHero.testKnockOut`), to see a knockout on real devices; on both phones with `RR_ARENA_DELAY`, a double knockout. Android: `--es arenaSudden 20` | `ArenaClient.swift`, `ArenaClient.kt` |
| `RR_ARENA_DELAY=1000` | Player, Arena test: every Arena rr_ctrl message reaches this phone 1 s late (a slow link), so two knockouts a moment apart cross in flight. Android: `--es arenaDelay 1000` | `ArenaClient.swift`, `ArenaClient.kt` |
| `RR_TRANSPORTS=ble\|lan\|p2p\|all` | Start with only Bluetooth, Wi-Fi LAN, or P2P Wi-Fi (or all) | `Transports.swift` (`TransportMode.fromEnvironment`), applied in `DittoBootstrap.swift` |
| `RR_TOUR=1` | Host: start the transport tour at launch (all four modes, 20 s each) | `apple/RuneRaidHost/RuneRaidHostApp.swift` |
| `RR_TCP_LISTEN=4040` | Host or player: open a Ditto TCP listener on `0.0.0.0:<port>` (Android emulator access) | `DittoBootstrap.swift` |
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
| `--ez autoPlay true` | Raid: bot mode on for this launch, not saved (Good; class from `classId`, table from `joinCode` or the nearest one). Arena: auto-play | `MainActivity.kt` (`startBot`) |
| `--es event Name` | Event mode on with this name, for this launch (not saved) | `MainActivity.kt`, `TableClient.launchEvent` |
| `--es effects auto\|full\|reduced` | The effects for this launch, not saved (Auto follows Game Mode: full only in performance mode; guide 06) | `MainActivity.kt`, `TableClient.launchEffects`, `EffectsChoice.fromArg` |
| `--ez config true` | Open System Configuration at launch | `MainActivity.kt` |
| `--es stats codes\|leaderboard` | Open MY CODES or the LEADERBOARD at launch | `MainActivity.kt` |
| `--ez autoAim true` | Circle the aim dot | `MainActivity.kt` |
| `--es arena create\|join` | Arena mode; create, or join the first open match | `MainActivity.kt` |
| `--es arenaStage <id>` | Same as `RR_ARENA_STAGE` | `MainActivity.kt`, `ArenaStage.pick` |
| `--es arenaMock 2v2` | Opens the Arena duel at once with look-only 2v2 mock state: two opponents (Vex, Mara), a teammate (Gorin) above you, your hand from your class's Arena deck, "Gorin hit Vex with Smite: 12"; no networking, casts go nowhere; power and HP tick. For this launch, never saved. Arena lava_bridge unless `--es arenaStage` is given. Real matches stay 1v1 | `MainActivity.kt`, `ArenaMock` (android/net), `ArenaClient.startMock` |
| `--es arenaReplay rogue_mage_v1` | Android-only Stage 0 deterministic 1v1 parity replay: Rook (rogue) vs Vex (mage), fixed seed/casts/aims, normal countdown and Compose Arena UI, golden local defeat at 28,500 ms. No Arena streams, match/result documents, claims, protobuf traffic, or saved hero changes; process-wide DittoService still starts. Unknown ids and repeated intents during a match are inert. Contract: `android-cocos/REPLAY.md` | `shared/.../replay/ArenaReplay.kt`, `ArenaReplayRunner`, `ArenaClient.startReplay` |
| `--es transports ble\|lan\|p2p\|all` | Start with only these transports (`TransportMode.fromArg`) | `MainActivity.kt`, `android/net/.../TransportMode.kt` |
| `--es tcpConnect 10.0.2.2:4040` | Force a TCP peer (`TRANSPORTS_DISCOVERED_PEERS`, type `force`) | `MainActivity.kt`, `DittoService.connectTcp` |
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

A Mac player works the same way as the Mac host (`RuneRaidPlayer.app/Contents/MacOS/RuneRaidPlayer` with `RR_JOIN_CODE`). `docs/STATUS.md` records this kind of setup verified with a Mac host, a Mac player, iPhone 18 Pro / iPhone 17e simulators and the Android emulator. Simulators and emulators have no Bluetooth; Bluetooth runs need real devices.

## Demo bots and the balance simulator

Design: `docs/superpowers/specs/2026-11-18-demo-bots-design.md`. One bot brain in `shared/.../bot/` plays for three things:

- **Phone bot mode** (Android and iPhone): SETTINGS on the Main screen (or 5 taps on the brand in a lobby header within 3 s) → System Configuration → PLAYER → BOT: skill (Casual / Good / Expert), class, join the nearest table or a code → START BOT. The phone makes or reuses hero "Bot <Class>", joins, shows a BOT badge in the header (tap it to change or stop: PLAYER → HUMAN), and plays: a touch dot drags each card to its target, the card lifts and follows, the cast goes out through the normal client path (same pops and feedback). Remembered until stopped. Turned away mid-raid ("This raid has already started") it stays on and retries every 6 s. Switches: `RR_AUTOPLAY=1` / `--ez autoPlay true`.
- **Host bots**: in the host's main view, under PLAYERS, "+ ADD BOT" (class and skill pickers) before the start, × to remove. Players see them with a BOT tag. Switch: `RR_HOST_BOTS`.
- **Balance simulator**: `./gradlew :shared:simulate` plays 200 whole headless runs (rooms then the boss) per party size (1–4) × difficulty × skill (Masher, Casual, Good, Expert) and writes `docs/balance-sim.md` (about 20 s on the Mac): win rates, run times, counter rates per ability, room lengths, quiet gaps between telegraphs, damage by source, and the slice-1 gate table (parties 2–4). `--balance <json>` simulates another balance file, `--runs <n>` changes the runs per setup and `--seed-offset <n>` plays other seeds (tuning; pass them with `--args="<report path> --balance … --runs …"`). `BalanceGatesTest` in `:shared:jvmTest` checks the same gates on an independent 60-run sample. Gates and numbers: [05 §Balance simulator](05-game-rules.md#balance-simulator-and-the-gates).
- **PvP Arena simulator**: `./gradlew :shared:simulateArena` (`bot/ArenaSim.kt`, test `ArenaSimTest`) plays 500 bot-vs-bot 1v1 matches per ordered class pair (two shared `ArenaHero`s on one clock, each with the shared `ArenaBot` policy that both clients' auto-play use: defend under 50 % HP, the glowing weakness, at 6+ power an attack held for 5 of its casts, else the biggest; `--stale <n>` tries another N) and writes `docs/arena-sim.md`: the pair win-rate table, each class's overall rate (target 0.40–0.60), damage, cards played. Do not hand-edit it except under "Tuning notes (hand-written)", which the simulator keeps. Run it after any change to `arenaDeck`, `arenaHp`, `arenaWeaknesses` or an Arena-only card.

Lab recipe without touching the iPad (it can't be tapped from the Mac): `devicectl device process launch -e '{"RR_HOST_CODE":"LABX","RR_AUTOSTART":"1","RR_HOST_BOTS":"warrior:good,cleric:expert"}' com.ditto.runeraid.host`, then a phone joins LABX (autostart begins the raid on its Hello). Stop other players first, or one of them may win the race; with several phones use `RR_AUTOSTART=<seats>` so it waits for all of them. The iPad's System Configuration can't be tapped from the Mac either: its difficulty and event come from the same code path through `RR_DIFFICULTY` / `RR_EVENT` / `RR_TABLE_LABEL` (not saved), and the screen itself is checked on the iPad simulator. Android can be tapped (`adb shell input tap`, coordinates from `uiautomator dump`). Host screenshots: a host on an iPad simulator (`simctl io … screenshot`); `RR_SNAPSHOT=1` writes nothing on a device whose screen is off. On the iPhone Duo simulator `axe tap` fails ("Motion sample reports invalid angle or velocity"), so use `RR_AUTOPLAY=1` there; to see the drag, `simctl io <udid> recordVideo --display=3` and pull frames with ffmpeg.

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

Every `StreamHub` pings its peer once a second on the reliable `rr_ctrl` topic and appends one CSV row per round trip (`RttLog.swift`, `RttLog.kt`). Columns: `wall_time_ms,role,local_device,peer_key,peer_device,rtt_ms,transports`.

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
| `portraits` | 24 | 320×320 | `portrait_NN.png` | `make_art.py` (pixen) |
| `monsters` | 16 (4 wings × 4) | 256×256, transparent | `<id>.png` | `make_art.py` |
| `backgrounds` | 4 (one per wing) | 576×432 | `<id>.png` | `make_art.py` |
| `castle_monsters` | 9 (approved 2026-11-18) | 256×256, transparent | `<id>.png` = the balance monster id | `make_art.py` |
| `castle_rooms` | 3 (approved) | 576×432 | `<wing id>.png` | `make_art.py` |
| `dungeon_extra_monsters` | 1: `iron_tyrant` (approved 2026-11-19) | 256×256 | `<id>.png` | `make_art.py` |
| `dungeon_extra_rooms` | 1: `lava_throne` (approved) | 576×432 | `<id>.png` | `make_art.py` |
| `jungle_monsters` | 11 (approved 2026-11-19): 8 grunts, 2 elites, Gorrax the Thunderjaw | 256×256, transparent | `<id>.png` = the balance monster id | `make_art.py` |
| `jungle_rooms` | 4 (approved 2026-11-19/20): `jungle_trail`, `jungle_ruin_crossing`, `jungle_temple_courtyard`, `jungle_boss_crater` | 576×432 | `<wing id>.png` | `make_art.py` |
| `arenas` | 16 PvP arenas (approved 2026-11-22), in `ArenaStage` order: `colosseum` … `pirate_deck` | 576×432 | `<id>.png` = the `ArenaStage` id | `make_art.py` |
| `menu` | 1 (the player apps' Main screen backdrop, installed as `Backgrounds/background_menu.png`) | 432×576 | `<id>.png` | `make_art.py` |
| `icons` | 13 (modes, classes, cog, net_*, presence, menu_demo, menu_leaderboards) | 128×128, transparent | `<id>.png` | `make_art.py` |
| `ui` | 11: `hero_card_frame`, `button_frame`, `spellbook_page`; and (approved 2026-11-21) the six card frames `card_frame_{steel,fire,ice,gold,poison,support}`, `message_frame`, `you_card_frame` | varies; `nineSlice` per item; card frames 195×300 (lengthened, below) | `<id>.png` | `make_ui.py` (create_ui_asset); card frames then `stretch_frames.py` |
| `cards` | 27 (approved 2026-11-21): one picture per balance card id (every Raid and Arena card) | `<id>.png` = the balance card id | `make_art.py` |
| `fonts` | Pixelify Sans Regular/Medium/SemiBold/Bold + `OFL.txt` | — | `.ttf` | Downloaded, not generated |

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
| icons | `Icons/<id>.png` | `assets/icons/` |
| ui | `UI/<id>.png` + `ui.json` (id, width, height, nineSlice) | `assets/ui/` same |
| cards (approved) | `Cards/card_<card id>.png` (27) | `assets/cards/` same |
| fonts | `Fonts/PixelifySans-*.ttf` + `OFL.txt` | `res/font/pixelify_sans_*.ttf`, `assets/fonts/OFL.txt` |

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

- Apple (`PixelFont.swift`): registers the four TTFs from `Bundle.module` at first use (no Info.plist entry). SwiftUI: `.font(.px(.caption, .bold))` or `.font(.px(size: 20, .bold))`; scales with Dynamic Type. SpriteKit labels: `PixelFont.name(.bold)`.
- Android (`MainActivity.kt`): `Pixelify` `FontFamily` (Black maps to Bold) and `PixelTypography`, a Material 3 typography with every style in Pixelify and letter spacing 0.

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
