# 06 — Game flow and screens

Every screen on the host and the players, in the order people see them, with the code that draws it. This is how the apps behave today; the intended design is in [../01-game-design.md](../01-game-design.md). Rules are in [05-game-rules.md](05-game-rules.md).

## Android Cocos accessibility

The Cocos player exposes visible labels, scroll areas, and controls as Android accessibility nodes.
When adding a Cocos control, bind its action, name, disabled state and selection with
`sceneaccess::control`. The shared button helpers in `PlayerPage.cpp` do this for standard buttons.
Use a stable action key for each target so TalkBack can retain focus across live updates. The
mesh detail card and splash take over focus while open. `SceneAccessibilityTest` exercises
navigation, native text entry and Arena card targeting through Android accessibility actions. The
Cocos Raid and Arena lobbies share a horizontal hero shelf. It opens with the selected hero in
view. Tapping a card selects it, and holding a card edits that hero. The shelf keeps its horizontal
position when a nearby Arena match appears or disappears. A horizontal drag on a card moves
the shelf. A vertical drag on a card or match button scrolls the page to the invitations below.
Match rows show the host’s hero, class and match ID. A rules-version mismatch displays
“needs update” and disables joining.

Five taps on the Kinbrava Mesh emblem or wordmark within a rolling three seconds open System
Configuration. This works from either lobby, a seated Raid, and a running Arena match. During
a Raid fight the room title accepts the same gesture. The match keeps running while settings is open.

On Android, System Configuration slides up over the originating screen. A phone in portrait shows
a grabber below the system gesture area. A compact landscape window uses the full screen. Tablets
and larger unfolded windows center the form at up to 580 × 660 dp. Pull the grabber or drag down
from the top of the list to dismiss. A short pull springs back. Starting a downward drag while
scrolled moves the list toward the top. Tapping outside a floating form, tapping Close, swiping
to dismiss and pressing Android Back all save the settings and return to the current lobby or
match. TalkBack exposes the sheet controls while the form is open.

## Who decides what

| Thing | Authority | Where |
| --- | --- | --- |
| Raid: seats, damage, combos, monster attacks, heals, loot, score, rooms | **The host**, running the shared `RaidRoom` | `TableHost` (`apple/Packages/RRNet/Sources/RRNet/TableHost.swift`) over `SharedRaidRules` (`apple/RuneRaidHost/RuneRaidHostApp.swift`) |
| Raid: what a phone shows | The host's `State` (10 Hz), `CastResult`, `Hurt`, `CatchPrompt`, `Healed`, `ItemAwarded`, `PhaseChange` | `TableClient` (Swift `RRNet/TableClient.swift`, Kotlin `android/net/.../TableClient.kt`) |
| Raid: power bar between States | The phone predicts it (`TableClient.predictedPower`); the next State corrects it | both `TableClient`s |
| Raid: heal catch timing | The recipient's phone measures accuracy; the host grades it | `HealCatchGrade` (RRFormat / android/net) via the Message card's `HealCatchRow` on the phone, `RaidRoom.catchResult` on the host |
| Arena: my HP, hand, power, weakness, defenses | **My own phone**, running its own `ArenaHero` | `ArenaClient` (Swift `RRNet/ArenaClient.swift`, Kotlin `android/net/.../ArenaClient.kt`) |
| Arena: did a hit land, how much | **The target's phone** (`ArenaHero.receiveHit`), answered with `ArenaHit` | both `ArenaClient`s |
| Arena: who won | Each phone on its own (`ArenaRules.result`), from its HP and the opponent's last `ArenaState` | both `ArenaClient`s |

There is no Android host. Hosts are the Apple `RuneRaidHost` app on iPad or Mac.

## Host (RuneRaidHost, iPad / Mac)

**Launch splash (all three apps).** Every cold launch opens on the Kinbrava Mesh splash: the wordmark, the emblem, "Powered by" and the Ditto logo, centred on a navy-to-black radial glow. The backdrop is opaque at once (the black iOS launch screen, `apple/Branding/Launch.xcassets` `LaunchBackground`, and Android's black system splash with no icon, `values-v31/themes.xml`, lead straight into it), the art fades in (0.4 s), holds 2 s, and the whole splash fades out (0.4 s) over the first screen; a tap skips it. Once per process: Android remembers it in `RuneRaidApp.splashShown`, so folding or rotating doesn't show it again. Apple `.launchSplash()` (`RRNet/LaunchSplash.swift`) on `HostLobbyView` and `PlayerView`; Android `LaunchSplash` (`LaunchSplash.kt`) over `Content()` in `MainActivity`. Sizes: wordmark 190 / emblem 230 / Ditto 100 pt, or 230 / 250 / 120 when the shorter side is ≥ 600. `RR_SPLASH=0` / `--ez splash false` skip it. Mockup approved 2026-11-23.

Entry: `RuneRaidHostApp` builds `TableHost(rules: SharedRaidRules())` and shows `HostLobbyView` (`RRNet/HostLobbyView.swift`). At launch it prints `RuneRaidRules.banner()`, starts Ditto, sets host presence metadata (`setHost(table:)`), then `table.start(ditto:)`.

There is one host screen, a SwiftUI `NavigationSplitView` (`HostLobbyView`) with an inspector. **Naming used in code and docs:**

- **Main view**: the left column (`HostMainView`). It holds the table controls and the player list. The sidebar button in the toolbar hides and shows it. It starts open (`columnVisibility = .all`, `.balanced` style).
- **Detail view**: the right column (`HostDetailView`), with the raid scene: a SpriteKit scene at 480×360 with the wing background, up to 3 monsters, a party lineup of 4 seats, loot, aim reticles, damage numbers and banners (`RaidScene` in `RRNet/RaidScene.swift`, `MonsterNode`, `SlotNode`). Seats and scene text use hero names, not P1–P4. The scene sits in a box 98% of the column's width and height. It keeps its 4:3 shape (aspect-fit), and the space around it is the scene's own background color (`Palette.scene`), so no bars show.
- **Inspector**: a drawer on the far right (SwiftUI `.inspector`). It is off by default. The toolbar button on the detail view (`sidebar.right`) opens and closes it.

**Main view**

| Part | What it shows | Code |
| --- | --- | --- |
| Title | "RUNE RAID HOST". The mesh graph icon and the cog (System Configuration) sit top right of the main view | `HostMainView`, `MeshGraphButton`, `CogButton` |
| Join code | 4 big letters from `ACDEFHJKMNPRTUVWXY` (`TableHost.makeJoinCode`), and `table dev:<tableNo>` with "published" / "not published yet". **NEW CODE** (after a confirmation) picks a different code: the `tables` document keeps its `_id` and gets the new `joinCode`, and the host presence metadata (mesh graph "HOST · code") follows. Seated players stay connected (they already know the host's peer key); the old code no longer finds the table | `TableHost.joinCode`, `newJoinCode(bootstrap:)`, `tablePublished` |
| Event label | With event mode on: "Table 4 · DevCon 2026" under the table line (what phones see, `TableHost.sharedEvent`) | `TableEventLabel` |
| Difficulty | Before the start: "DIFFICULTY · PLAYERS' VOTE" with the vote counts, or "DIFFICULTY · SET BY HOST" when System Configuration fixed it | `HostMainView.raidControls` |
| Start room | Button. Enabled when someone is seated and no room has started (`TableHost.canStart`). After that it reads "ROOM N IN PROGRESS" ("BOSS IN PROGRESS" in the boss room) and does nothing. On the results screen it names the result (VICTORY, DEFEAT or RAID OVER, `RaidResults.title`) until Back to lobby | `TableHost.startRoom()` |
| Ditto Office banner | In the lobby when the next run is Ditto Office (the presence viewer's secret entry `adam_fish`, or `RR_DITTO_OFFICE=1`): DITTO OFFICE · NEXT RUN, "It takes a team to beat the CEO.", and a small BACK TO NORMAL. The scene shows the Office Cubes with the same two lines on a small dark plate under the wall's Ditto logo, so the logo stays in view. Gone after that run (Back to lobby) | `HostDittoOfficeBanner`, `TableHost.dittoOfficeNext`, `secretSearch`, `backToNormal` |
| Results | After a loss, End raid or a win: "VICTORY · The boss is defeated! · Rooms cleared: 3/3 · Score: 6,892" (or DEFEAT / RAID OVER) and **Back to lobby** | `HostLobbyView`, `TableHost.results` (`RaidResults.victory`, `roomCount`, `title`) |
| Network | "NETWORK" card: Wi-Fi / P2P Wi-Fi / Bluetooth chips (lit = on, struck through = off), the whole-table mode if one was set, "Tour running" while touring. The cog (or a tap on the card) opens System Configuration | `NetworkSummary` |
| Players | One card per stream peer, titled with the hero name only (no P1–P4). Big RTT, link badges, 60-second RTT graph, median, messages per second. The number color is the seat color | `PeerCard`, `RttSparkline` (`DemoViews.swift`) |
| Event log | The last 6 hub events | `EventLog` (`RRNet/Palette.swift`), `hub.state.events` |

**System Configuration** (`HostConfigSheet` in `RRNet/SystemConfigView.swift`; spec `docs/superpowers/specs/2026-11-20-settings-events-stats-design.md`, project 1). The cog opens it (`RR_CONFIG=1` opens it at launch). Sections:

- **NETWORK**: this host's Wi-Fi / P2P Wi-Fi / Bluetooth toggles (`TransportToggles`, any mix, at least one on), the whole-table mode or "tour running" line. Applied when the screen closes, only if they changed: saved (`TransportSet.save`), applied, and the tour stops. There is still no whole-table picker in the UI: `TableHost.setTableTransports` and the tour (`RR_TOUR=1`) are for test runs.
- **GAME**: DIFFICULTY PLAYERS VOTE / EASY / NORMAL / HARD (`TableHost.setDifficultyChoice`, saved at once). A fixed pick overrides the phones' votes (`RaidRoom.setHostDifficulty`); PLAYERS VOTE hands it back and recounts the votes. In the lobby it applies at once; during a run (or on the results) it waits for the next run ("From the next run: HARD. This run stays EASY.", `RaidRoom.pendingHostDifficulty`), applied by Back to lobby (`RaidRoom.reset`). Phones get `PhaseChange.difficulty_set_by_host`. HOST BOTS: the same `HostBotsSection` as the main view.
- **EVENT** (off by default): ON/OFF, EVENT NAME and TABLE LABEL (24 characters each). Applied when the screen closes (`TableHost.setEvent`), shared through the `tables` document (`eventName`, `tableLabel`; "" = none). A change made during a run waits for the lobby, so the run keeps the label it started with (`sharedEvent`, `runEvent`). A label only: discovery stays `_id.eventId = "dev"`.
- **EXTRAS**: join code, table number and device code; MESH GRAPH and LOGS & SUPPORT (opens the inspector).

Closing the screen any way (CLOSE, or a tap outside the sheet on iPad) applies the radios and the event. Settings are saved in UserDefaults (`hostSettings`, `SettingsStore<HostSettings>` in RRFormat); `RR_DIFFICULTY`, `RR_EVENT`, `RR_TABLE_LABEL` win for that launch without being saved.

**Inspector** (`HostInspectorView`, `RRNet/Diagnostics/`), a segmented control with four tabs:

| Tab | What it shows | Code |
| --- | --- | --- |
| App Info | App name, version, build, bundle ID, platform, device, table. Ditto: SDK version, mode, sync active, Data Streams, transports, peer key, remote peers. **Ditto log level** button (Error / Warning / Info / Debug / Verbose; saved and applied before Ditto opens at the next launch). Files: the Ditto store + log directory (`absolutePersistenceDirectory`), the RTT CSV. **GENERATE SUPPORT BUNDLE** | `AppInfoPane`, `DittoLog.setLevel` |
| Peers | Edge Studio's "Peers" cards (`ConnectedPeersView`), one per peer connected to this device right now (at least one live transport link in presence), plus a LOCAL PEER card. Peers reached only through others, and old `system:data_sync_info` rows of peers that left, get no card. Card colors are Edge Studio's per-transport gradients (dominant link: WebSocket > LAN > P2P Wi-Fi > Multicast > Bluetooth), drawn inside the pixel `hero_card_frame`, with Pixelify text. Pixel art: hero portrait (players in a lobby or game), else the raid icon (host), class icon, or presence icon; each active connection shows its pixel radio icon. Rows: name, device/class, OS, session status, peer key (double-click copies on the Mac), Ditto SDK, peer/identity metadata (collapsible), active connections, synced commit, last update. Sync rows refresh every 2 s while the tab is open. No distance: Swift 5.2.0's `DittoConnection` doesn't expose one | `PeersPane`, `PeerListModel` (`Diagnostics/PeersPane.swift`), `MeshSyncStatus.fetchAll` |
| Ditto Logs | Terminal view of Ditto's own log lines at the chosen level, captured with `DittoLogger.setCustomLogCallback`. Filter, follow / pause, copy all, clear. Keeps the last 3000 lines | `LogTerminal`, `DittoLog.buffer` (`LogStore.swift`) |
| App Logs | The same terminal for the app's own log (every `AppLog.log(...)`; these are the `[RuneRaid] …` console lines) | `LogTerminal`, `AppLog.buffer` |

**Support bundle** (`SupportBundle.make`, Ditto 5.2+). It runs `EXECUTE FUNCTION system_request_support_bundle()`, then fetches the returned `file` attachment (a tar with Ditto's logs, metadata and config snapshot). It puts the tar next to `app-log.txt` and `app-info.txt`, zips the folder with the system archiver (`NSFileCoordinator .forUploading`), and opens a save dialog (`.fileExporter`) so the person picks where `RuneRaid-Support-<date>.zip` goes. Ditto allows 3 bundles per 10 minutes by default. A bundle can contain peer keys and file paths. On the Mac this needs the `com.apple.security.files.user-selected.read-write` entitlement. See SF-015.

### Raid scene states

### Room results (host)

After every cleared room `HostResultsOverlay` (`HostLobbyView.swift`, SwiftUI over the SpriteView, scaled to the scene box, scrolls if short) shows `RoomResultsPanel` (`RoomResultsView.swift`, shared with the phones) from `TableHost.roomResults`: "ROOM n CLEAR · WING" (+ " · ELITE" / " · TREASURE"; "BOSS CLEAR" in the boss room), "+points POINTS · SCORE n", one row per hero (portrait, name in the slot color, BOT tag, DAMAGE, HEALING, SAVES with a gold star on each column's top value (ties share it; a column of zeros has none), a ready mark: check, "..." or "AWAY"), "ROOM TIME · COMBOS", "n/N READY · s" and a big **CONTINUE** ("Moves everyone on") that calls `TableHost.hostContinue`. The scene's own labels are hidden while it is up. Bots show a finger tapping CONTINUE on the phones. After the boss it shows VICTORY with the crown, "BOSS CLEAR · ROOM", "+points BOSS ROOM · FINAL SCORE n", WHOLE RUN totals, RUN TIME and run combos, and **Back to lobby**. A loss or End raid has no results table (DEFEAT / RAID OVER as before).

`RaidScene.render()` sets the center label:

| Label | When |
| --- | --- |
| `JOIN WITH CODE ABCD` | No room yet, nobody seated |
| `READY · PRESS START` | No room yet, someone seated |
| (empty) | A room is being fought |
| `ROOM CLEARED!` | All monsters dead; the results overlay (below) covers it until the next room starts |
| `PARTY DOWN…` | Every seated hero is down but the raid isn't over yet (rare: the loss needs a connected hero, so this shows when the ones left are away) |
| `VICTORY!` + `BOSS DEFEATED · SCORE n` (big, gold) | The boss room was cleared. The main view shows the results and **Back to lobby** |
| `DEFEAT` / `RAID OVER` | No connected hero is up (lost), or the host pressed End raid. The main view shows the results and **Back to lobby** |

Also on the scene: "ROOM n/N · TREASURE/ELITE" ("BOSS · ROOM n/N" in gold), "SCORE n  COMBOS n", glowing weakness (a silhouette outline in the element's color around every monster's own shape, animated or not), frost, POISONED / MARKED, elite ★, hero tags (SHIELD, DODGE, TAUNT, GUARD, DOWN), monster lunges, BLOCK / DODGE / damage numbers, heals ("+n PERFECT"), BACK UP, combo banners (SHATTER!, STEAM BURST!, TOXIC FLARE!, JUDGMENT!), "NO KNOCKDOWNS +200". No loot is drawn in the room: a Treasure room's potions are listed on the host's results (the TREASURE row, below).

**Challenge engine on the host scene** (`RaidScene.swift`, from the snapshot's `telegraph`, `boss`, `roomMsLeft`, `enraged`, `won`):

- **Each room's backdrop** changes with `PhaseChange.wing` (`BackgroundArt.cgImage(wing:)`, files `background_<wing id>.png`; with no image the scene shows the plain floor). Easy walks the castle: `castle_great_hall` → `castle_chapel_crypt` → `castle_throne_room` (wings 5–7). Normal walks the Greenmaw jungle: `jungle_trail` (Overgrown Trail) → `jungle_ruin_crossing` (Ruin Crossing, treasure) → `jungle_temple_courtyard` (Temple Courtyard, elite), then the boss room in `jungle_boss_crater` (Thunderjaw's Crater; wings 9–12). The lobby (Normal is the default) shows the Overgrown Trail. Hard walks Fungal Cavern → Crypt → Frozen Library → Lava Forge, then the boss room in `lava_throne` (Obsidian Throne Hall, wing 8).
- **Telegraph** (`TelegraphNode`, over the monster winding up): the ability name (orange; gold for a boss signature; icy while frozen), a countdown ring that empties with the seconds left (pulsing in the last second; reads `ICE` and stops while the monster is frozen), and the target's portrait + name in their seat color, or `ALL` for a slam. The countdown runs on locally between the 10 Hz snapshots from `landsAtMs` (freeze pauses included). The target's party card gets a pulsing **TARGET!** tag and an orange plate.
- **Boss**: drawn 1.4× an elite (210 pt sprite) using the boss's own sprite where it has one (Count Vharos `monster_349`, Gorrax the Thunderjaw `monster_361`, the Iron Tyrant `monster_335`; all found by wire id) and otherwise the placeholder art in `catalog.monsterArt` (the elite the balance `art` field names: Bone Knight for the Lich Queen, Frost Archivist for the Glacial Scholar), with a gold name and a pixel **crown + BOSS** tag (`CrownTag`), in the middle of 3. Boss rooms draw every monster at 0.78 so the boss fits under the top line. Castle monsters (`monster_341`–`349`) and jungle monsters (`monster_351`–`361`) use the same wire-id lookup on the host and on both phones; no sprite is tinted. Phones show no room or wing name or background, only "ROOM n/N · KIND · DIFFICULTY". The dungeon and castle Ghouls are both named "Ghoul".
- **Room clock** at the top centre: m:ss, orange in the last 10 s. Once it runs out: **ENRAGED!** in blood red, pulsing, over a red wash on the room.
- **Banners**: the ability's name when it lands (with a big lunge), **INTERRUPTED!** (with "by NAME"), **ENRAGED!**, **THE BOSS FALLS!**.

### Ditto Office (the hidden level)

**Opening it.** Open the host's presence viewer (the mesh graph icon), type `adam_fish` and tap the search icon; Return or the keyboard's Search key does the same.
- **Matching:** case and surrounding spaces don't matter; "adam fish", "adamfish" and anything else don't match.
- **Host only, lobby only.** The viewer closes, and the host lobby shows the DITTO OFFICE banner; the scene shows the Office Cubes and its plate.
  - Joined phones get a DITTO OFFICE card from the next PhaseChange.
  - During a run or on its results screen the word is an ordinary search, and the viewer stays open.
  - On phones it is always an ordinary search.
- **BACK TO NORMAL** on the banner undoes it in the lobby.
- **The mode lasts one run.** After that run (victory, defeat or End raid), Back to lobby returns the table to its normal themed runs.
  - A host relaunch also starts normal.
  - `RR_DITTO_OFFICE=1` asks for it again in every lobby.

**The fight.** One room: Adam Fish alone in the Office Cubes, with fixed Hard-level numbers whatever the table's difficulty (rules: [05 §Ditto Office](05-game-rules.md)).
- Phones' room header reads "BOSS · ROOM 1/1 · DITTO OFFICE".
- Adam is **animated on the host and on both phone apps**: Karate Chop, Always Rock (three counts), Vulcan Salute and Executive Recovery play during their warnings and land on the host's hit, and he blinks while idle.
- How the animations work, and how to animate another monster: [02 §Animated monsters](02-tools-testing-and-art.md#animated-monsters-adam-fish-the-prototype-for-animating-more).
- The host shows "EXECUTIVE RECOVERY!" with +N HEALED, and "PHASE TWO!".
- Phones get the recovery as a full-width green warning: "EXECUTIVE RECOVERY", "IT HEALS · INTERRUPT · FREEZE" and the INTERRUPT button.
- The run is recorded like any other, with the difficulty label DITTO OFFICE, so it gets its own TOP TEAMS board.

### Host loop

- 20 Hz: `RaidRoom.tick`, then events → messages and scene animations (`TableHost.handleRuleEvents`). Every other tick (10 Hz): one `State` per connected player, each with that player's own power and hand (`TableHost.sendStates`).
- `Hello` on `rr_ctrl`: seat the player (same player id keeps its seat; otherwise the lowest free of 4), `RaidRoom.addPlayer`, reply `Welcome`, send the table's transports if switched, and send `PhaseChange` if a room is already running (late joiners play straight in). `RR_AUTOSTART=1` starts the room on the first Hello.
- Before the first room, a player whose streams are gone for 5 s loses the seat (`TableHost.refreshConnected`). After it starts, seats are kept.
- `Cast`: deduped by `cast_id` (last 64 per player), applied with `RaidRoom.cast`, answered with `CastResult`.
- `CatchResult`, `ItemClaim`: passed to `catchResult` / `claimLoot`. `Aim`: moves that player's reticle on the scene.
- The host also subscribes to `arenaMatches`, only so it can relay Arena lobby documents between phones.

## Player (RuneRaidPlayer on iPhone / iPad / Mac, and Android)

| | Apple | Android |
| --- | --- | --- |
| Entry | `RuneRaidPlayerApp` → `PlayerView` (`RRNet/PlayerView.swift`) | `RuneRaidApp` (wiring) → `MainActivity` → `PlayerScreen` (`android/app/.../MainActivity.kt`) |
| Raid client | `TableClient` (`RRNet/TableClient.swift`) | `TableClient` (`android/net/.../TableClient.kt`), `StateFlow<UiState>` |
| Arena client | `ArenaClient` (`RRNet/ArenaClient.swift`) | `ArenaClient` (`android/net/.../ArenaClient.kt`) |
| Heroes | `CharacterRoster` (`RRNet/Characters.swift`), UserDefaults | `CharacterRoster` (`android/net/.../Characters.kt`), SharedPreferences |

Selecting a hero (`CharacterRoster.onSelect`) sets the client's class and portrait, the Arena name, and the Ditto presence metadata (`setPlayer`). The app announces it before Ditto starts, so the first presence handshake already carries the name.

### Screen sizes, rotation and foldables

The player apps run in portrait and landscape, and on foldables open or closed (iPhone Duo, Pixel Fold and other Android foldables). One rule picks the arrangement from the space the screen gets, never from the device: `PlayerLayout` (Swift, top of `PlayerView.swift`; Kotlin, `MainActivity.kt`). It is re-evaluated whenever the size changes, so folding, unfolding, rotating or resizing a Mac window just re-lays the screen.

| `PlayerLayout` | When | What changes |
| --- | --- | --- |
| **wide** | width ≥ 600 pt/dp and width ≥ 0.85 × height (unfolded foldables, phones and iPads in landscape) | Battle uses two columns (the Arena never does: "Arena is always one column", below). **Battle:** left, the monster panel (room background, monsters, all the spare height); right (`min(460, max(sideWidth, 46 %))` of the width, 50 % when short), Message · Party · Cards · Belt · You in that order (`FightSection.wideRight`), so a drag from the cards to a teammate, to YOU or across to the monsters stays short. The lobby puts the adventurers and the connection panel side by side |
| **tight** | height < 720 (one column) or < 520 (wide) (closed foldables, small phones, phones in landscape) | Fight: party frames are the compact ones (`FightSection.compactParty`, below), the Message card is 56 instead of 62 tall, the heal catch strip is compact; Apple's heal catch overlay drops its sparkles. Arena and lobby cards get smaller |
| **short** (wide and tight) | a phone on its side (Pixel 10a ≈ 923 × 411 dp, iPhone 14 ≈ 750 × 369 pt), the Fold5 cover screen in landscape (882 × 344 dp) | The title row moves into a column (the join screen's left column, the fight's side column) and the outer padding is 8 top and bottom. Join screen: two columns that each scroll (title, tiles, code on the left; heroes on the right). Fight: the side column is 50 % wide, slimmer party frames and padding, and the belt and the You card share one row. Room results and VICTORY: the table on the left; clock, ranks, CONTINUE and the prize code on the right. DEFEAT with a prize code: outcome and LEAVE on the left, the QR card on the right |
| neither | a phone in portrait, an iPad or Duo held in portrait | Single column. Fight: Header · Message · Monsters · Party · Cards · Belt · You (`FightSection.portrait`) |

Always: the monster panel gives up height before anything else, so the cards, belt and You card stay on screen (iPhone 17e, Duo cover, Fold5 cover at font scale 1.3 all checked); the Main screen, the Raid join screen and the Arena lobby scroll when they don't fit. Android: the root keeps the safe areas without the keyboard, and only the join screen's scroll makes room for it (`imePadding`), bringing the CODE field into view as the keyboard comes up; iOS's keyboard avoidance does the same for the join scroll. Drag targeting now measures the finger against the monster row on screen (each tile's frame, else the finger's place across the row), so it works in either arrangement; `Aim` x is that same share of the row.

Measured screens: iPhone Duo closed (cover) ≈ 466 × 678 pt with the status bar in a right-hand column (app area ≈ 360 wide) → one column, tight. Duo open ≈ 951 × 669 pt landscape (iOS shows it in landscape even when the iPhone plist was portrait-only) → wide. Pixel 9 Pro Fold inner ≈ 852 × 883 dp → wide; cover ≈ 411 × 923 dp → the phone layout.

**Pops (cast feedback on the target).** Each party card and monster flashes and floats a number when something lands on it, so a drag-and-drop visibly worked: green `+21` for any heal (from the hero's HP rising between States, whoever cast it), red `-8` when a hero is hit, red `-18` (`×3` on a weakness) on the monster your attack hit (from your CastResult; an area attack shows its total once as `-54 ALL`, the other monsters flash), the support card's name in gold on the teammate (`SHIELD`, `HEAL`), and `NO POWER` / `CAN'T` on the target when a cast fails. Anyone's hit on a monster flashes it. `TableClient.pops` (last 2 s) feeds `PopLayer` (RRNet `PopLayer.swift`, Android `PopLayer.kt`); a card rebuilt by a fold doesn't replay old pops. Monsters standing in their room get a soft radial glow instead of the tinted box (`PopLayer(soft:)` / `soft = true`); party cards and the You card keep the box flash. A dragged card is drawn above the party and the other cards. In the Ditto Office, the Android and SwiftUI players use the SpriteKit host's 480×360 stage. The backdrop and Adam move and scale as a unit. The animation manifest supplies his 220-unit canvas, centered at (240, 190) from the lower left. Both Android players use the bounds of all animation poses to place damage and healing beside or above him as the viewport changes. Simultaneous hits have separate positions. The name, health bar and statuses stay in the header.

Android: the activity is not locked in the manifest (folding, unfolding and rotating recreate it). One runtime rule: a fight or its room results on a window whose shorter side is under 380 dp (the Fold5 cover screen, 344 dp) is held in portrait (`requestedOrientation = USER_PORTRAIT`, `ScreenFit.lockPortrait` in android/net); leaving the room, finishing the run or unfolding sets it back to unspecified. The shorter side doesn't change when the phone turns, so the hold can't flip with the rotation it causes; the Pixel 10a (411 dp) and the Fold5 inner screen (690 dp) always rotate. Android 16+ ignores orientation requests on large screens (shorter side ≥ 600 dp), and so does an emulator whose physical display is a large one (`wm set-ignore-orientation-request false` to test). Logcat: `orientation: portrait held …` / `orientation: free`. The clients live in `RuneRaidApp`; the activity restores only the RAID/ARENA choice (`onSaveInstanceState`) and runs the launch extras (`--es joinCode` etc.) only on a fresh start. Selected cards, System Configuration's pending choices and the spellbook form (name, class, portrait) are `rememberSaveable`. A drag interrupted by a fold or rotation stops aiming (`CastableCard`'s `finally`; Apple: `onChange(of: layout)`). The Mac player window has a 360 × 640 minimum. Apple: the iPhone plist allows portrait and both landscapes.

### Which screen shows

Every launch opens on the **Main screen** (under the splash, and after it). Which of the three top screens shows is one rule, `MainMenu.screen` (twins: `RRFormat/MainMenu.swift`, `android/net/.../MainMenu.kt`, same tests): the player's choice (Main screen, Raid or Arena), except that play in progress always shows, an Arena match first (waiting, on, or the look-only mock), then a Raid table being joined or joined. So a launch switch (`RR_JOIN_CODE`, `RR_ARENA`, `RR_AUTOPLAY` and the Android extras) or a saved bot never leaves the phone on the Main screen while it plays, and what shows becomes the choice (LEAVE comes back to that mode's lobby). The choice is never saved between launches; Android keeps it across a fold or rotation (`onSaveInstanceState`).

A remembered join code only fills the CODE field: the phone no longer joins the last table by itself at launch (only `RR_JOIN_CODE` / `--es joinCode` and a saved bot do), so a relaunched phone opens on the Main screen; RAID, then JOIN, takes its seat back.

Then both platforms pick the body with the same rule (`PlayerView.content`, `PlayerScreen`):

1. Main screen → `MainMenuView` / `MainMenuScreen`.
2. Arena → Arena screens (`ArenaView` / `ArenaScreen`).
3. Connected to the host and a room is known (monsters in State, or a `PhaseChange` arrived) → **Battle**.
4. Connected and `Phase.connected` → **Lobby**.
5. Otherwise → **Raid join screen** (host card and hero shelf).

"Connected" means the host's `rr_ctrl` stream is open in the hub (`openTopics.contains(.ctrl)`).

### Main screen

One centred column over the menu backdrop (`MainMenuBackground`: the art `background_menu.png` from `art/menu`, filling the window under a dark scrim; the splash's navy glow when it isn't installed): the Kinbrava Mesh wordmark, the emblem, six buttons, "DEVICE CODE · #K7Q2" (`DeviceCode`) and the Ditto credit. A phone on its side puts the brand on the left and the buttons on the right. Buttons, text and art come from `MainMenu.Item` (each button carries its pixel art from `art/icons`):

| Button | Art | Does |
| --- | --- | --- |
| DEMO | `menu_demo` | Nothing yet |
| RAID W/HOST | `mode_raid` | Opens the Raid join screen |
| ARENA PVP | `mode_arena` | Opens the Arena lobby |
| LEADERBOARDS | `menu_leaderboards` | Opens the LEADERBOARD (guide 10) |
| SETTINGS | `cog` | Opens System Configuration |
| PRESENCE VIEWER | `presence` | Opens the mesh graph ([08-mesh-graph.md](08-mesh-graph.md)) |

Settings and the Presence Viewer open only from here. Code: `RRNet/MainMenuView.swift`; Android `MainMenuScreen.kt`.

### Header (the lobbies, results)

A back arrow to the Main screen (the Raid join screen, also while it looks for the table or connects, which going back gives up; the Arena lobby; `MainMenu.canGoBack`; Android's system Back does the same). Once seated at a table, LEAVE is the way out and lands on the Raid join screen; after a match, "Back to the lobby" lands on the Arena lobby. So a finished raid or match always ends in that mode's lobby, one tap from the Main screen, the brand (5 taps within 3 s open System Configuration, for test runs; a BOT badge follows it while bot mode is on and opens it too) and the mode ("RAID · WITH A HOST" / "ARENA PVP · NO HOST", `MainMenu.Screen.header`), then the ping (an Arena match only) and LEAVE (the Raid lobby only). No mesh-graph icon and no cog: not here, and not in the fight's one-line header. Code: `PlayerView.header`; Android `PlayerScreen`'s `TitleRow`.

- **SETTINGS** (Main screen) → **System Configuration** (`PlayerConfigSheet` in `RRNet/SystemConfigView.swift`, `SystemConfigContent` in `android/app/.../SystemConfig.kt`; `RR_CONFIG=1` / `--ez config true` open it at launch). Sections:
  - **NETWORK**: Wi-Fi / P2P Wi-Fi / Bluetooth toggles (`TransportToggles`), the "host switched the whole table" notice and the connection card. Applied when the screen closes, only if changed (`TableClient.setLocalTransports`). Details: [03-networking.md](03-networking.md).
  - **PLAYER**: HUMAN / BOT. BOT shows the old BOT MODE sheet's choices (skill, class, JOIN nearest or a code) and START BOT / RESTART BOT, which behave as before (see Bot mode below) and close the screen. HUMAN stops the bot at once.
  - **EVENT** (off by default): ON/OFF and EVENT NAME, saved when the screen closes (`TableClient.setEvent`). At a table with an event, "At this table: Table 4 · DevCon" shows; the host's event is the one used there (`TableClient.eventName`).
  - **CLEAR PLAYERS FROM DEVICE** (for shared booth devices), after a confirmation: bot mode off, leaves the table (the host frees a lobby seat after 5 s; mid-raid the seat stays away until Back to lobby, as for any leaver) and any Arena match, removes every hero, the selection and the device's past claim codes (`CharacterRoster.removeAll` → `PlayerReset.clearSaved`; `ClaimCodeHistory` holds the prize codes, see MY CODES below and guide 10), presence goes back to `{code, at}`, RAID mode, and the spellbook opens on a new hero. The phone also gets a **fresh player id** and forgets the join code (`PlayerReset`, `TableClient.resetPlayer`, `ArenaClient.setPlayerID`): hosts key seats by player id, so the next person can't sit back down in the last person's seat mid-raid (a new id is refused once a raid has started). Network and event settings and the device code stay.
  - **EXTRAS**: device code and Ditto mode, MESH GRAPH.
  - Closing it any way (CLOSE, a drag down) applies the radios and the event. `RR_EVENT` / `--es event` win for that launch without being saved; `RR_AUTOPLAY` / `--ez autoPlay` start bot mode for that launch without saving it.
- **PRESENCE VIEWER** (Main screen) → full-screen presence graph. `MeshGraphView` (`RRNet/MeshGraph/`), `PresenceScreen` (`android/app/.../presence/`). Details: [08-mesh-graph.md](08-mesh-graph.md).

### Raid join screen: host card, hero shelf

| Part | Apple | Android |
| --- | --- | --- |
| The host card: "HOST", the CODE field and JOIN, with the status line inside. Code is cleaned to 4 uppercase letters. JOIN needs 4 letters, Ditto started and a hero selected | `PlayerView.hostCard` | `JoinCode` |
| Status line: "Enter the code…", "Looking for table ABCD…", "Found the host, connecting…", "Connected · 18 ms · Wi-Fi" | `PlayerView.phaseText` | `phaseText` |
| "YOUR HEROES" shelf: a framed card per saved hero (PLAYING on the selected one), a NEW HERO card, "Edit <name>". Tap selects; long-press edits. With no heroes: "CREATE YOUR HERO" | `HeroShelf`, `HeroTile`, `NewHeroTile` (`RRNet/CharacterViews.swift`) | `HeroShelf` (`CharacterScreens.kt`) |
| Android only: missing permissions and a "Grant Bluetooth & nearby Wi-Fi" button | — | `PlayerScreen` |

### Spellbook (create or edit a hero)

A parchment page: "A NEW HERO" or "THE BOOK OF <NAME>", a name field (cleaned on every keystroke by `PlayerNames.clean`; `PlayerNames.problem` shows "Give your hero a name" / "Pick a different name"; otherwise "Up to 12 letters. Everyone at the table sees it."), class emblems with name and role (from the balance classes), the portrait gallery ("FACE · <name>"), SAVE, CLOSE THE BOOK, and DELETE when editing and you have more than one hero. Saving selects the hero.

Code: `SpellbookView` (`CharacterViews.swift`; full-screen cover on iOS, sheet on Mac), `SpellbookScreen` (`CharacterScreens.kt`).

### Raid lobby

After `Welcome`, before the host starts. "LOBBY · TABLE ABCD", then the host's event label when it has one ("Table 4 · DevCon 2026", from the `tables` document: `TableClient.tableEventText`), "Waiting for the host to start…", "ADVENTURERS · n" with one framed card per seated hero (YOU on yours; compact cards at 4), and "YOUR CONNECTION TO THE HOST": big ping, link type, a 60-second ping graph with a dashed 100 ms line, median / worst / jitter / messages per second. The hero shelf is gone: the hero is locked once joined. LEAVE in the header disconnects (`TableClient.leave`). When the host has opened Ditto Office for the next run (`PhaseChange.special_run` = `ditto_office`), a gold-framed DITTO OFFICE card with "It takes a team to beat the CEO." sits under the header, and the difficulty note reads "Ditto Office has its own numbers; the difficulty counts from the run after." (`DittoOfficeLobbyBanner` in `LobbyView.swift` / `MainActivity.kt`).

The difficulty row reads "DIFFICULTY · VOTE" (tap to vote; most votes wins, a tie goes to the easier) or, when the host fixed it in System Configuration, "DIFFICULTY · SET BY HOST" with the other choices dimmed and voting off ("The host set this raid to HARD; votes don't count."; `PhaseChange.difficulty_set_by_host`).

Hero names come from presence metadata: the host puts each player's name in `HeroState.name`.

Code: `LobbyView`, `LobbyHeroCard`, `ConnectionPanel` (`RRNet/LobbyView.swift`); `LobbyScreen`, `LobbyHeroCard`, `ConnectionPanel` (`MainActivity.kt`).

### Room results (phone)

Between rooms the results screen replaces the battle (`PlayerView` / `RoomResultsScreen` in `MainActivity.kt`; same `RoomResultsPanel` layout, narrower columns on phones so names fit 360 pt). The hand, belt and Interrupt are gone (casts are refused). After a Treasure room (not the boss room) a **TREASURE** row sits above the room time and combos (the right column on a phone on its side): "TREASURE" with your belt in the header ("BELT 2/4 · TAP ONE · +50", or "BELT 4/4 · FULL" in warn colour), and an adaptive grid of every potion the clear dropped on the pixel `button_frame` (at least 72 pt/dp wide, 66 when tight): a flask (Health red, Surge gold) and "HEALTH" / "SURGE", or "FULL" when your belt is full; dimmed and disabled while you're down or dead. A tap sends `ItemClaim` (`TableClient.claimLoot`; first tap wins); each untaken button's frame goes to the bot's finger. **A taken potion stays in its place**, greyed, with a grey flask and its taker: "YOU" in green when it's yours, decided by seat (`TreasureLabel.mine`; a teammate whose hero is named "You" isn't lit) (so you see your claim land, and the belt count goes up), else the taker's name (`PlayerLabel`, class fallback), "TAKEN" if the taker's seat is gone. The taker comes from `LootDrop.claimed_by` (slot + 1) in every State; the label and header are `TreasureLabel` (RRFormat `FightMessage.swift` / android/net `FightMessage.kt`, same vectors: `treasureTakerLabel`, `treasureHeaderShowsTheBelt`). "ALL POTIONS TAKEN" shows when the State has no potions; a phone that rejoins during the results and has no State yet shows "…" until it arrives (`TreasureLabel.emptyLine`). Each potion taken adds +50 to the board's points and score at once (the rules count it on the Treasure room's results, guide 05). The host's results show every potion and who took it ("→ BOT MIRA" / "ON THE FLOOR", "n/N TAKEN"); a taker who has left keeps their name (`TableHost.nameBook`, `NameBook` in RRFormat). Untaken potions are gone when the next room starts. Code: `RoomResultsPanel(treasure:)`, `TreasureShelf`, `TreasureRow` (`RoomResultsView.swift`); `TreasureRow` (`MainActivity.kt`). Row names are hero names, else the class (`PlayerLabel`; the one class fallback on each platform is the catalog's class name, `RaidCatalog.className` / `TableClient.className` over `PlayerLabel.classTitle`, also used by party frames, warnings and messages), never "P<n>". Your own row is outlined and filled in your slot color, under the table your rank line ("#1 DAMAGE · #2 HEALING", only real ranks; nothing done shows no line), and "n/N READY · s". The bot tag is not drawn on phone rows (the name gets the room); VoiceOver / TalkBack read each row as "name, bot: n damage, n healing, n saves" ("You, " first for yours). **CONTINUE** sends `ContinueRoom` once (`ContinueGate`: one per room, none for the boss room, none late, and after a reconnect the replayed `RoomResults.continued` decides whether it still counts; nothing is re-sent automatically, and the button comes back if the player hadn't continued), then the button reads "WAITING FOR OTHERS... n/N" (disabled). Dead and unconscious heroes see it too. A heal catch in flight shows its strip at the bottom of the results ("HEAL INCOMING FROM <NAME>", `CatchOverlay`); it covers nothing you need there. The power bar holds still and shows "+6" for 2.5 s when the next room opens (`min(betweenRoomPower, max − power at the clear)`). Rejoining during the results replays the last `RoomResults`. After the boss the same table shows VICTORY with the whole run's totals and "Waiting for the host..." / LEAVE (defeat and RAID OVER are unchanged). Android's CONTINUE button has the same "forward" icon as the Apple one (`PixelButton(forwardIcon = true)`).

### Raid battle

Design: `docs/superpowers/specs/2026-11-21-player-fight-screen-design.md` (a game screen, not a hybrid app). Code: `PlayerView.battle(size:layout:)`, `messageCard`, `HealCatchRow`, `HealCatchBar`, `MonsterTile`, `PartyStrip`, `HeroCard` (`PlayerView.swift`) and `FightBackground`, `KindFrame`, `MessageFrame`, `PlayingCard`, `RoomBackdropView`, `YouCard` (`RRNet/FightViews.swift`); `Battle` (`MessageCard`), `HealCatchRow`, `HealCatchBar`, `MonsterTile`, `BackdropText`, `HeroCard`, `CastableCard`, `TreasureRow` (`MainActivity.kt`) and `FightBackgroundBrush`, `KindFrame`, `MessageFrame`, `PlayingCardFace`, `RoomBackgrounds` / `RoomBackdropView`, `SoftHalo` (`android/app/.../FightViews.kt`). The pure choices are twins with the same test vectors: RRFormat `FightLayout.swift` + `FightScreen.swift` (`FightLayoutTests`, `FightScreenTests`, `FightDropTests`, `CardDropTests`, `PartyFrameTests`, `FightHintTests`) and android/net `FightLayout.kt` + `FightScreen.kt` (`FightLayoutTest`, `FightScreenTest`, `FightDropTest`, `CardDropTest`, `PartyFrameTest`, `FightHintTest`, `FightArmTest`).

The whole screen sits on a charcoal gradient (#2a2a30 at the top, #16161a at 45 %, #060607 at the bottom). Every part is pixel art: no plain bars or system boxes. **Portrait, top to bottom** (`FightSection.portrait`; `FightSection.shown` drops the party row when you're alone):

1. **Header, one line** (2026-11-22, the user: smaller header and icons so the monsters can be bigger; the lobby header is not shown in a fight): "ROOM n/N · KIND · DIFFICULTY" ("BOSS · ROOM n/N · DIFFICULTY" in gold; `N` from `PhaseChange.room_count`; in a Ditto Office run "BOSS · ROOM 1/1 · DITTO OFFICE": `RunLabel.header` / `Stats.RunLabel.header` from `special_run`), the **room clock** (`RoomClock`: m:ss, orange in the last 10 s, then a pulsing blood-red **ENRAGED!**; counted down locally from `State.room_ms_left`, stopped at the clear) and **"SCORE n"**, then the ping and the BOT badge (compact). No mesh-graph or cog icon: Settings and the Presence Viewer are on the Main screen only (2026-11-24). The room label shrinks first (to 50 % / 7 sp, then truncates). **5 taps on the room label** (within 3 s) open System Configuration, the brand's secret in the lobby headers (for test runs).
2. **Message card** (`MessageFrame`: the `message_frame` art at 0.3 pt per pixel): **every fight message lives here**; nothing covers the cards, belt or You card during a fight. Exactly **two text lines** (the user, 2026-11-22; it was a two-line first row plus a second row, 92 tall): one message per line, most urgent first (`FightMessage.rows` / `fightMessageRows`, same vectors): a monster warning, then a heal catch, then the latest other message; with one message line 2 stays empty, so the card never changes height during a fight. `FightMessage.Layout` / `FightMessageLayout` (tested): lines 24 + 20, 2 apart, inset 13 × 8 pt/dp: **62 tall** at the default text size; the lines grow with the text up to `messageTextCap` / `MESSAGE_FONT_SCALE_MAX`. The freed height goes to the monster panel. Accent: the warning's colour, else green while a catch is up.
   - **A telegraph is one line** (`TelegraphBanner(oneLine:)`): ⚠ the title ("CHARGE ON YOU", "SLAM · EVERYONE", gold for a boss signature; on a teammate "CHARGE ON MIRA"), shrinking to fit; then the counters it accepts and the hit ("SHIELD · DODGE · … · -96 HP", small) only when they fit at their size, otherwise dropped; the countdown; and a compact INTERRUPT (32 pt/dp tall, reaching into the line's margins, `FightMessage.Layout.interruptHeight`). The sweep is a thin underline. It flashes in the last second and turns icy with "FROZEN" while the monster is frozen. `Targeted` also buzzes the phone (Apple `Haptics.warn()`, Android a two-pulse waveform). The warning is only here, never over the monster art.
   - **A heal catch** (`HealCatchRow`): "✦ HEAL FROM MIRA" and the timing bar on one line (min 70 wide, 10 tall, gold zone 50–70 %, white marker). The timing hint ("TAP OR SWIPE UP · MISS 30% · CATCH 70% · PERFECT 100%", `CardText.healCatch`) is no longer on the card; VoiceOver / TalkBack read it. While it's up the **whole card** is the target: a tap, or a drag that ends more than 30 pt/dp up, catches; a sideways or downward drag does nothing (Apple: `onTapGesture` + `DragGesture(minimumDistance: 20)`; Android: `Modifier.healCatchGesture`, rule `HealCatchGesture` in android/net, tested by `healCatchGestureIsATapOrASwipeUp`). The INTERRUPT button keeps its own taps. The row is the accessibility button ("Heal incoming from Mira"; activating it catches at the sweet spot). The bot's finger catches on the card's frame. Grading: `HealCatchGrade` (guide 05); the window running out answers a miss.
   - **The latest other message**, in this order: "ROOM CLEARED" (green; it moved here from under the monsters), "YOU DIED · YOUR PARTY FIGHTS ON", "YOU'RE DOWN · N S…", a drop's reason ("Heal: no teammate to help", "Revive: nobody is knocked down", Android also for a refused drop), the picked card or potion's hint ("Guard Ally: tap a teammate", "Shield Wall: tap yourself"), the last cast and the last hit ("Frost Lance 36 · WEAKNESS ×3 · SHATTER!", "Healed +30 · PERFECT", "CHARGE! -N", "Mira took the hit for you"; one line each, shrinking to fit; only whichever came last, `FeedbackLine`). A heal of 0 has no line (`HealLine`).
   - With no rows, the idle hint (`FightHint.idle`, the one text that may use both lines): "Drag attacks up to a monster · support onto a teammate or YOU".
   **INTERRUPT button:** shown while a telegraph is up, your Interrupt is unused (`State.interrupt_ready`) and you're up. A tap sends the Cast (card 900) and locks the button ("INTERRUPT USED") while it's pending (`InterruptGate`: Swift struct in `TableClient.swift`, Kotlin `android/net/.../InterruptGate.kt` with `InterruptGateTest`), so a double tap sends one Interrupt. A refused one frees it again; an OK keeps it locked until a State shows it spent; with no answer it frees after **2 s**. The countdown is the State's `ability_ms`, counted down locally and not while frozen.
3. **Monster panel**: the current room's background behind the monsters, the same art the host draws the room in (`BackgroundArt` by `TableClient.roomWing`, from `PhaseChange.wing` through `RoomBackdrop.wing`, which keeps the last known wing so the panel never goes blank; a late joiner gets it from the phase sent on join). Android decodes only the current room's PNG, once, on IO (`RoomBackgrounds`, a `SharedDecodes` holder) and keeps the old room held until the new one has arrived (`HoldHandoff`, `HoldHandoffTest`), so it never draws a recycled bitmap. Darker at the bottom. Monster art is larger (up to 240 pt/dp, or 30 % of the window height on a tall one; unbounded in the wide column) and stands on the floor with a soft halo (the weakness colour), not in a tinted box. As on the host's `RaidScene`, each monster's slim text strip sits **above** its art: name (and BOSS tag), HP bar edged in the monster's colour (`Palette.monsters` / `MonsterColors`), then the weakness and status on one or two lines (WEAK: ICE, FROZEN / POISON / MARKED, DEFEATED). There is no wind-up line on the tile (the warning is in the Message card). The art is bottom-aligned and the panel has no bottom padding, so every monster's feet stand on the panel's bottom edge (the room's floor); the row's tiles are bottom-aligned. Adam Fish's square animation canvas stands on the floor the same way (the animation itself is unchanged). A monster is outlined only while armed (a card that can hit it is held) or winding up. **The boss**: crown + "BOSS" tag by its gold name, a 1.4× wider tile, neighbours capped at 0.7× its art. Adam Fish keeps his animation (`MonsterAnimation`) in the bigger panel. Tap a monster to aim the selected attack at it. **A monster's target is its whole column of the panel** (the panel's full height across its tile's width, small gaps to the nearer column; `MonsterColumns`, tested twins), not just its art: drops, taps and the picked attack all use it.
4. **Party**: only the *other* heroes (`client.teammates` / `table.teammates`; you are the You card). Larger frames (`hero_card_frame` at 0.38 pt per pixel, guard/taunt beside the name) on normal portrait phones; compact frames (0.28) when `FightSection.compactParty`: a window under 770 pt/dp tall (iPhone 17e class), or tight (Duo cover, phone on its side). Portrait, the hero's name in the slot colour (else the class; no "P<n>" tag; on Android it shrinks before it is cut), HP, status chips; a charge's target gets a pulsing **TARGET!** tag. Unconscious = grey with red filling over the revive window; dead = faded under a pixel skull; disconnected = faded in a golden bubble, "DISCONNECTED", then "AWAY" after 60 s. Each is a drop target. No loot appears during a fight: a Treasure room's potions come with its results (the TREASURE row above).
5. **Cards**: your hand of 4 (in the PvP Arena the hand is drawn from the class's `arenaDeck`, not Raid's `deck`: every class holds exactly 4 attacks, so Shield Bash, Judgment, Scorch, Siphon "17 dmg · heal that much" and Mana Shield show the same text on both apps from the shared `CardText`) as pixel trading cards (`PlayingCard` / `PlayingCardFace`), in a straight centred row, up to 132 pt/dp wide each. A card is a frame by kind (`CardKind.of(element:)` / `cardKindOf`: physical → steel, fire, ice, holy → gold, poison, no element → support; `card_frame_<kind>`, 195 × 300 art drawn at 0.4 pt/dp per pixel on a phone and larger on a wide card, `CardKind.framePixelScale`: at most 1.2× stretch across and 0.85× down, so a 132 pt iPad card is drawn at about 0.55; padding from each frame's 9-slice at that scale) + the card's own picture (`card_<balance id>`, nearest-neighbour) + app-drawn cost gem, name banner, `CardText.summary` rules text (it wraps only between words: it shrinks until its longest word fits a line, Android `WordSafeAutoSize`, iOS `CardRulesText`; the Fold5 cover at 1.3 split "shatters" before, 2026-11-23) and a tag (`CardKind.tag`: STRIKE / FIRE / ICE / HOLY / POISON / SELF / ALLY / ALLY · SELF; in the PvP Arena an ALLY · SELF card reads SELF, since 1v1 it can only go on you), all in Pixelify. Unaffordable cards dim (desaturated); a card whose element matches a glowing weakness is outlined in that colour; physical cards get an ice outline while a monster is frozen (Shatter hint). The touched card lifts and glows. Knocked down: the hand dims and is disabled. Dead: "YOU DIED" (Watch / Leave) replaces the row. Nothing lies over the hand (the heal catch is in the Message card).

   In the Android Cocos Raid player, the card artwork, text, gem and tag are cached as a single
   face at display resolution. Low power applies the SwiftUI face treatment (25% saturation,
   55% opacity) and adds “not enough power” to the card's accessibility description. A low-power
   drag still goes through the normal cast path. As power refills, the hand and You meter update
   between host snapshots, and the next host reading corrects both. The Cocos renderer derives
   its soft shadows from the cached card silhouette. Selection and drag use gold, shatter uses ice,
   and an elemental match uses the matching element's color. A bot press uses gold until its
   drag starts.

6. **Belt** (4 slots on the pixel `button_frame`): tap a potion then a target, or drag it onto a teammate or YOU. Dims while you're knocked down.
7. **You card** (`YouCard`; `you_card_frame` at 0.28): your portrait, name, SHIELD / GUARDED / TAUNT chips, HP bar and power pips (class name and colour: Action orange, Mana blue, Holy Light gold; refilled locally between States; "+6" for 2.5 s when the next room opens), the knocked-down / dead / revive overlays, TARGET!, and the pops that land on you. It is a drop target ("a tad bigger" than a bar, so it's easy to hit): it writes `heroFrames[mySlot]`, so card drops, potion drops, tap-then-tap and the bot finger all find it. While a card or potion that can go on you is held, it has a dashed green outline.

**Effects level (Android).** Design: `docs/superpowers/specs/2026-11-22-android-fight-performance-design.md`, "Decided 1". Full effects only in Game Mode **performance**; every other mode (standard, battery, unsupported, Android < 12) gets **reduced** effects: no decorative motion, but every number, text, countdown and warning still shows. `GameModeMonitor` (in `RuneRaidApp`) reads `GameManager.getGameMode()` at start, on every resume and whenever the window gets focus back (`onWindowFocusChanged`: Game Booster and Game Dashboard are in-game overlays that may not pause the app), so a mode changed there or with `cmd game mode` reaches a running fight with no restart; a read that finds the same mode changes nothing; `effectsLevel(mode, choice)` (`Effects.kt`, `EffectsTest`) gives the level, provided at the root as `LocalEffects`. System Configuration's **EFFECTS** section shows the GAME MODE ("Performance", "Standard", "Battery saver", "Not available (Android < 12)") and how to change it, and the **Auto / Full / Reduced** chooser (saved as `effects` in `PhoneSettings`, applied at once; Auto, the default, follows Game Mode; Full and Reduced are for demos and A/B measurement); `--es effects` wins for one launch. **Reduced removes:** Adam Fish's clips (the idle still only, no frame loop), the HP bars' spring (they jump), the power bar's smooth refill (whole points, checked 4 times a second; the Arena's gauge stays smooth, "Party area" below), the TARGET! blink, the ENRAGED! pulse and the warning's last-second flash (held steady: on), and the pops' rise, flash and halo (the text shows where a pop settles and fades out at the same time), and the card lift's 150 ms tween (the picked card jumps to the same lifted spot). Unchanged: the heal-catch marker (information). The app also tells the platform when it loads (`GameManager.setGameState`, API 33+: a monster's sheets, the room's backdrop, the room results between rooms; not VICTORY, which no room follows). iOS has no Game Mode and is unchanged.

**Fight clock (Android).** The fight screen has one clock (`FightClock.kt`, `rememberFightClock`, provided as `LocalFightClock`): one loop writes `elapsedRealtime` on a frame every 50 ms. Nothing reads it in the fight body. Readers read it where they draw: the power pips and HP bars are fixed-size fills scaled in `graphicsLayer`, the warning's sweep and last-second flash are drawn in `drawBehind`, and the ENRAGED! pulse is a 333 ms toggle on the clock read in its own layer. The TARGET! tag doesn't use the clock: it runs its own 333 ms loop, and its flag is read only in the tag's draw. The numbers sit behind `derivedStateOf`, so each recomposes only when its text changes: the room clock (seconds), the countdown (tenths, its own small leaf), the power number (whole points) and the cards you can pay for. The countdown and room clock are formatted by hand (`FightClockTest` checks them against `String.format`).

**Fight state reader (Android).** The root collects the table's `UiState` as a `State` and never reads it in composition: `PlayerScreen` picks the screen from a derived `TableRoute`, the non-fight screens read the State in their own scope (`ReadTable`), and `Battle(state, …)` passes the reader on. `BattleContent` reads only layout values (the window, how many teammates). Each panel (header, Message card and its warning and "other" rows, monster panel, monsters, party, hand, belt, You card, each card's and monster's pops, the bot finger) selects its own inputs with `derivedStateOf`, so a State recomposes only the panels whose inputs changed. A monster's countdown and the State's arrival time change every State, so the panels take the monster without its countdown and the art, the tile line and the warning read it live at the fight clock. The ping is a `PingText` leaf collecting only the round trip, and "connected" its own distinct flow; the hubs' state isn't collected at the root. Callbacks are made once per fight (`FightInputs.kt`: `FightInputs`, `FightActions`) and read the latest State and picks when the finger lifts, so a card dropped in the same frame as a State hits the current target (`FightInputsTest`). Where things are on screen is a plain holder of `LayoutCoordinates` (`FightFrames`, set in `onPlaced`), turned into bounds only at drop or finger time. The monsters beside the boss are sized from the boss's art in the layout pass, and a card's frame scale is worked out in its draw and layout, so no measured size goes back into composition. Bot mode: the finger's frame clock runs inside the finger overlay only while a gesture plays; the dot moves in its own layer, a dragged card reads the finger in `offset { }`, and the card lift and the INTERRUPT press are derived flags.

**Adding an effect on Android.** Design: `docs/superpowers/specs/2026-11-22-android-fight-performance-design.md`, "Decided 6". Every screen repaints the whole window on each frame it draws, even when only a layer property changed (guide 02, "Android animation performance"), so a new effect (a sparkle, a hit burst, a glow) must cost almost nothing to draw:
- **Property-only.** Animate only `graphicsLayer` properties (alpha, scale, rotation, translation) with `CompositingStrategy.ModulateAlpha`; the drawing itself stays static, so a frame changes layer properties and records nothing. No `saveLayer` per frame, no `Offscreen` layer that carries alpha, no state read in composition (read it in `graphicsLayer { }` / `drawBehind { }`).
- **Its own small layer.** Each effect is a small composable the size of what it shows, placed over its target. Never a full-screen effects canvas. A `Canvas` is only for real particles, and then a small sized one in its own layer.
- **Use `Fx.kt`.** `rememberFx<E>()` gives an `FxState` (an `FxTimeline` of `FxEffect`s: `durationMs`, `loops`, `carriesInfo`; `FxTimelineTest`); call `fx.add(effect)` from the event. `FxLayer(fx, transform = { e, progress -> alpha = …; scaleX = … }) { e, layer -> Box(Modifier.align(…).then(layer).size(…)…) }` puts each effect in its own layer; `FxCanvas(fx, size) { e, progress -> drawCircle(…) }` is the particle variant. Both run their frame clock only while an effect is alive (it stops by itself, so an idle screen draws nothing) and recompose only when one starts or ends. Draw each `FxState` with one composable (each runs its own clock). `add` drops an effect the current level won't show and prunes ended ones, so nothing piles up with reduced effects or while nothing draws.
- **Respects the effects level.** With reduced effects `FxLayer` and `FxCanvas` show nothing and run no clock, unless the effect sets `carriesInfo` (it tells the player something no text does). A hand-written effect checks `reducedEffects` itself, as `PopLayer` does (`PopLayer` already follows this pattern and stays as it is).
- **Measured before it's done.** Run `tools/perf` (release APK, `speed-profile`) on the Fold5 with the effect playing, in Game Mode performance (full effects) and standard (reduced), and keep G1 ≤ 5 % in both; a trace window shows it adds no `saveLayer` and few draw ops. For scale (G8, 2026-11-22): eight looping `FxLayer` sparkles over the monster panel kept real play at 0.00–0.03 % janky (120 frames a second), and 2 ms of extra main-thread work on every frame at 3.8 %, against 1.6 % without either.

**Wide** (unfolded foldables, landscape): the monster panel on the left; Message · Party · Cards · Belt · You on the right (`FightSection.wideRight`); a phone on its side puts the belt and the You card in one row. The fight caps text size (Apple `.xxLarge`, Android font scale 1.3), and the always-two-row Message card stops sooner (`messageTextCap` `.xLarge`, `MESSAGE_FONT_SCALE_MAX` 1.15) so the monster panel keeps most of its height (about 88 % of default on an iPhone 17e at the largest size); the compact warning title shrinks to fit (to 40 % / 6 sp) rather than lose its end ("ALWAYS ROCK ON YOU" on the Fold5 cover). Menus keep the full range.

After a loss, End raid or a win: the results screen (`ResultsPanel`; Android `DeathViews.kt`) until the host goes back to the lobby: **VICTORY** with a pixel crown, "The boss is defeated!", "Rooms cleared: n/N" and the score, or DEFEAT / RAID OVER. Players vote Easy / Normal / Hard in their lobby; the majority wins, a tie goes to the easier. Once the raid has started a new player is turned away ("This raid has already started"); a seated player reconnecting gets their seat and hero back.

**Casting and drop rules** (`FightDrop.outcome` / `FightDrop.result` / `FightDrop.heroAccepts`, `FightArm`; all twins in RRFormat and android/net; `PlayerView.release`, Android `release`). A card's `target` is balance's: `monster`, `self`, `ally`, `allyOrSelf`. You may be the target of `self` and `allyOrSelf` cards (`FightDrop.selfLegal` = `FightSection.canDropOnYou`); Heal became `allyOrSelf` on 2026-11-21 (on yourself it heals 30 % at once, no catch; guide 05). The user's rule: **"if they drop a healing or helping card on a monster it's a self cast."**

| Card target | Cards | Let go over a monster | On YOU | On a teammate |
| --- | --- | --- | --- | --- |
| `monster` | every attack | attacks it (`targetsAll` hits all) | nothing | nothing |
| `self` | Shield Wall, Taunt (Raid), Second Wind, Shadowstep, Bandage, Mana Shield (PvP) | casts on you | casts on you | refused |
| `allyOrSelf` | Heal, Divine Shield | casts on you | casts on you (not while you're down) | casts on them; a Heal also on a knocked-down teammate (it saves them, as a tap always did) |
| `ally` | Guard Ally, Mana Gift, Revive | a lone eligible teammate gets it, else "pick a teammate"; nobody eligible → a short reason | refused | casts on them if the tap rule allows (Revive only on a downed teammate) |

- **Drag up** past 90 pt/dp, or **flick up**, anywhere else: attacks go to the living monster under the finger (the finger measured against the monster row on screen); a self card goes on you; an ally card as above. While dragging, `Aim` messages at ~15 Hz move a reticle on the host.
- **Tap a card, then a target** (a monster, a teammate, or the You card). A support card released away from any hero (not dragged up) casts nothing.
- **What lights up while you hold something** (`FightArm`): teammates for a potion and ally / allyOrSelf cards (gold outline); the You card for a potion and self / allyOrSelf cards (dashed green); monsters for attacks.
- Accessibility: each card has a "Cast" action (on iOS VoiceOver it casts Heal on you).

**Heal catch**: in the Message card during a fight (above); on the results screen a pending catch keeps the bottom strip (`CatchOverlay`, "HEAL INCOMING FROM <NAME>"). A marker runs across the bar over `windowMs` (1.5 s); the hint is built from `balance.heal` by `CardText.healCatch` (Apple through `RaidCatalog.healCatchText`). A tap or an upward swipe (more than 30 pt/dp up; a sideways or downward drag does nothing, on both platforms and on both the card and the strip) sends `CatchResult` with `HealCatchGrade.answer(progress)` (accuracy `1 − |progress − 0.6| / 0.5`), graded at the release; the window ending sends a miss.

### Arena

Code: `ArenaView`, `ArenaDuelView` (`RRNet/ArenaView.swift`) and `ArenaBackground`, `ArenaArtView`, `ArenaMessageCard`, `OpponentCardFace`, `ArenaPartyArea`, `ArenaPartyMember` (`RRNet/ArenaViews.swift`, with `#Preview`s of the party area 1v1 and 2v2 and of the opponent card's states); Android `ArenaScreen`, `ArenaLobby`, `ArenaWaiting`, `ArenaMessageCard`, `OpponentCard`, `ArenaDuel` (`MainActivity.kt`) and `ArenaStageBackdrop`, `ArenaPartyArea`, `ArenaPartyMember` (`ArenaViews.kt`). Design: `docs/superpowers/specs/2026-11-22-pvp-arena-look-design.md` (Stage 1, the look; layout option B).

**The arena.** Each match is fought in one of 16 arenas (`ArenaStage`, android/net ↔ RRFormat): `ArenaStage.forSeed(seed)` = `ALL[seed mod 16]`, from the match document's `seed`, so both phones show the same one. Its backdrop is `background_arena_<id>.png` (art set `art/arenas`), drawn like a Raid room (wing `arena_<id>`; Android `RoomBackdropView`, iOS `ArenaArtView`, neither with Raid's bottom gradient); missing art falls back to the dark gradient. `--es arenaStage <id>` (Android) / `RR_ARENA_STAGE=<id>` (Apple) forces it for one launch, never saved; an unknown id is ignored and the seed picks.

**Message card.** Raid's Message card frame is shared (`MessageCardShell`, `FightViews.kt` / RRNet `FightViews.swift`, where `messageCardFinish()` adds the shadow room and the text cap around the caller's gestures; Raid's `MessageCard` draws its warning, heal catch and INTERRUPT inside it, unchanged). The Arena's lines come from `ArenaMessage.lines` (android/net ↔ RRFormat), always two rows tall, text capped at the Message card's font scale:

| Phase | Screen | Message card |
| --- | --- | --- |
| `lobby` | The lobby header (back arrow, brand, "ARENA PVP · NO HOST"), the hero shelf, "CREATE A 1V1 MATCH" (needs a hero, and Ditto running: without it the button is greyed out with "The Arena needs Ditto, which didn't start on this phone…"), "CREATE A 2V2 MATCH" (shown, does nothing: 2v2 isn't built), the Message card, then the open matches with portrait, name, class and match code; tap to join. Open matches are `arenaMatches` documents with `status = 'lobby'`, exactly one player who isn't you, created in the last 10 minutes. A match with a different or missing `rules` (another balance version) is greyed out with "needs update" and can't be joined | "OPEN MATCHES NEARBY" · "None yet. Create one, or wait for someone nearby to." (only with none) |
| `waiting(matchID)` | Message card and Cancel (marks the document `cancelled`) | "Match ABCD" · "Waiting for an opponent to join…" |
| `connecting(matchID)` | Message card and Cancel | "Opponent: <name>" · "Connecting peer to peer… (no host)" |
| `countdown(until)` | The duel layout (below) with an empty hand and party | "<Arena name> — 3", 2, 1 |
| `live` | The duel (below) | The newer (by the client's feedback `seq`, `ArenaFeedback.newest`) of the last hit on you ("Mira hit you with Firebolt: 42 · WEAKNESS") and your last cast, then "Drag a card onto <name>" (or "Now tap your opponent" with a card picked) |
| `finished(outcome)` | Message card, the prize code card, "Back to the lobby" (the streams already stopped 5 s after the result; guide 03) | VICTORY / DEFEAT / DRAW · "You x/y HP · <name> x/y HP" |

**Background: one flat colour in every Arena phase**, lobby to result (`#16161A`, the fight gradient's 45 % stop and its mean over the screen's height; user, 2026-11-23, "Flat background in Arena"): Android `ArenaBackgroundColor`, iOS `ArenaBackground` (PlayerView's background whenever the Arena is on screen). A Raid fight keeps the gradient on both.

**Duel** (and its countdown), top to bottom, sizes from `ArenaDuelLayout.of(width, height, messageScale, fontScale, tight)` (android/net ↔ RRFormat; built on `ArenaLayout.split`; `tight` is `PlayerLayout.tight`):

1. **Message card** (above).
2. **Arena backdrop**, taking the rest of the height (at least `BACKDROP_MIN_DP` 120 while the party can give way): the arena's name top left and the match timer (3:00 down) top right, drawn on the art with a shadow; the **opponent card** standing at the bottom: portrait with a ring in their glowing weakness colour, name, class, SHIELDED, "WEAK: FIRE ×3" or "no weakness showing" / KNOCKED OUT, and their **HP bar below the card**. **INCOMING! <card>** is a badge across the card's top edge in the card's element while they drag a card at you (from `ArenaAim`, shown for 0.5 s after the last one). **The opponent card keeps one height for the whole match** (user, 2026-11-22: "it should be static in height"): the badge is drawn over the edge in a 10 dp reserve, not laid out; the portrait's weakness ring sits in a box that is always the ring's size; every status line is always one line, shrinking to fit a narrow card (to half size) rather than cutting the word off, at the full-size line's height (`OpponentStatusLine` / iOS `statusLine`; a 2v2 opponent on a 390 dp/pt phone read "WEAK: POISON…" before, 2026-11-23); until their first ArenaState it shows their class's full PvP HP; the armed/aim ring is a drawn border (1 or 3 dp) that moves nothing. `OpponentCardHeightPreview` renders the idle, INCOMING!, armed and knocked-out states side by side at one height. iOS mirrors this. A short backdrop (under 210 dp) uses a smaller portrait; a large one column with at least 240 dp of arena uses the large card (96 dp portrait, up to 520 dp wide). Tap the card to cast a selected card; drop a dragged card on it.
3. **Action bar**: a slot of `ArenaSplit.actions` dp, 0 in Stage 1 (Stage 2 adds actions such as DODGE).
4. **Hand**: the same pixel trading cards as the Raid (`PlayingCard` / `PlayingCardFace`, lifting while dragged), `HAND_DP` (140 + 6 + 6 dp padding; 116 + 12 when tight); in a large one column the cards grow (below). Drag up (or flick) to cast, or tap then tap the opponent. Self cards land at once ("Shield Wall!"); Heal heals you 30 %.
5. **Party area** (`ArenaPartyArea`): the same arena art zoomed `ArenaLayout.ZOOM` (1.6×) from the bottom centre darkened by exactly a black `SHADE` (0.45) (a colour filter on the art, no bottom gradient); your card at the bottom (`you_card_frame`): portrait, "<name> (you)", class, HP bar and numbers, SHIELD UP / TAUNT: reflecting / POISONED / MARKED / WEAK: <element> (on their own line when there's room, else in the class's place), and the **power gauge** `GAUGE_DP` (28 dp) tall, read only where it draws. **The gauge fills smoothly at every effects level.** Stepping it at reduced effects (whole pips only, fix round 4, after the user's "Step the gauge") cut the frames about 4× but made it worse by the measure that counts: each lone frame then started at the floor clocks, and janky frames per minute about doubled (fix round 5: about 190 a minute stepped against about 100 smooth, Fold5 inner, Game Mode standard), so it is smooth again; `PowerBar(stepped = true)` from `ArenaMemberCard` is the one-line way back. Raid's bar is untouched (its own reduced path, above). iOS keeps the smooth gauge too. With room (about 57 + 50 dp per unit of font scale) the power's name and numbers sit over a full-width gauge; otherwise one row (name, gauge, numbers). `ArenaPartyMember` takes a list, me last: 2v2 puts the teammate's card (a 14 dp gauge) full width above yours (checked in the `@Preview`s only; matches are 1v1).

**Arrangement (`ArenaDuelLayout`; iOS mirrors it, the iPad and iPhone landscape included):**

- The Cocos Arena and Raid hands share the native `PlayingCard` face. In Arena, affordability follows the latest local power reading. A matching active weakness on the primary opponent colors the card's shadow. Tapping or dragging a card lifts it and gives it a gold shadow, including at low power. An independent drag leaves the tapped selection armed. Folding or rotating during a drag ends the aim.

- **Arena is always one column (user, 2026-11-22).** "In arena mode I thought we agreed this would be collapsed to a single view": Message card · arena · action bar · hand · party, in every orientation and window size (phones, the Fold5 cover and inner screen in portrait and landscape, tablets). There is no two-column Arena layout, on the duel or on the lobby, waiting and result screens. A very wide phone or foldable window (landscape) centres the column at most `MAX_COLUMN_DP` 720 dp wide instead of stretching the cards. **A tablet fills the width** (user, 2026-11-23: "grow wider", still one column): when the window's smallest width is at least `TABLET_SW_DP` 720 dp (`LocalConfiguration.smallestScreenWidthDp`; the Pixel Tablet is 800 in both orientations, the Fold5 inner 690, so the Fold5 and phones are unchanged), `ArenaDuelLayout.of(fillWidth = true)` makes the column the whole width: the arena, the opponent and party cards stretch with it, and the hand's cards grow with the column (`CARD_MAX_DP` × column / 720, at the 1.4 aspect, inside their quarter of the row) but never take more height than the arena keeps (in landscape the height decides).
- **A short window (landscape) stays usable:** the arena shrinks first (to `BACKDROP_SHORT_MIN_DP` 80 dp), then the cards shrink to fit (not under `CARD_MIN_DP` 72 dp); the party keeps its card and the 28 dp gauge.
- **A wide column uses the width** (`LARGE_DP` 480 dp and up, e.g. the Fold5 inner screen; the user: "way too much wasted space"): the hand's cards grow to a quarter of the row (up to `CARD_MAX_DP` 140 dp wide, `CARD_ASPECT` 1.4 tall, at most `CARD_TALL_MAX_DP` 176), your party card gets its large size (72 dp portrait, bigger text, the gauge `GAUGE_LARGE_DP` 40 dp; height `largeMemberDp` = 86 + 58 dp × font scale), and the arena takes the rest, never under `BACKDROP_LARGE_MIN_DP` 200 (the hand gives way first; if even that doesn't fit, the plain split).
- The arena backdrops draw their small bitmap straight (no full-size cached layer): the Arena redraws the whole window on every frame it draws (at full effects that is every power tick), and a full-size layer per panel cost about 1 ms of GPU a frame (fix round 1). Raid's monster panel keeps its cached layer.
- **The arena art is the same at every effects level** (Android FULL and REDUCED; iOS, which has no effects levels). Dimming or simplifying it at REDUCED was measured on the Fold5 (fix round 3: ½-resolution art, no party art, no art at all) and none of it reached the gate, so it was not kept. Don't add a reduced-art path on iOS.
- **What the Arena's frames cost, found by a per-component bisect (fix round 5, Fold5 inner, Game Mode standard):** not the art, the cards, the frames, the layers or the clips (each removed alone moved GPU time per frame by ≤ 0.2 ms), but the full-window **fight gradient**: a gradient as the frame's first drawing makes the GPU load the previous frame into every tile (no clear), and the dithered gradient itself costs about 0.6 ms a frame at the idle clocks. So the Arena draws one flat colour (above), which is the frame's clear, and Raid's `FightBackground` (`FightViews.kt`) draws an invisible solid before its gradient (pixel-identical).

- **More than one opponent or party member** (`UiState.otherOpponents`, `UiState.teammates`; real matches are 1v1 and leave both empty, so they look exactly as above): the opponents stand side by side at the bottom of the arena, each with its HP below and its one fixed height (the compact card when the column is under 560 dp, e.g. the Fold5 cover); the teammates' cards go full width above yours, yours keeps the big gauge; `ArenaDuelLayout.of(…, partySize)` sizes the party. Seen today only through the look-only `--es arenaMock 2v2` (Android, `ArenaMock`) / `RR_ARENA_MOCK=2v2` (Apple, `ArenaClient.startMock`): Vex and Mara against Gorin and you, your hand dealt from your class's Arena deck, no networking; `leave()` stops its ticker; guide 02.

The duel caps text at the fight's font scale (1.3), the Message card at 1.15, as Raid does (iOS: `PlayerView.fightTextCap` / `messageTextCap`; the INCOMING! badge never scales, so it clears the name line at every text size). Stage 1 adds no motion: reduced effects show the same screen. iOS (no effects levels) keeps the full art and the smooth gauge; its tablet test is the window's smallest side with the safe area (≥ 720 pt: every iPad full screen, both orientations), and the iPad Arena is the same one column.

Match flow in `ArenaClient`:

1. Create writes an `arenaMatches` document (`_id` {eventId, matchId}, `status: lobby`, `seed`, `rules` = the balance version, `players` map with my key). Join upserts only my own key in `players`, and only for a match with my `rules` (a different or missing one shows "needs update").
2. Each side's match observer finds the other player. The creator sets `status: live`.
3. Both bind a `StreamHub(role: .arena)`. The smaller peer key (`ArenaRules.iConnect`) connects and sends `ArenaHello`; the other answers on `rr_ctrl`. Receiving `ArenaHello` on `rr_ctrl` starts the countdown.
4. After `arena.countdownMs`, each phone makes its `ArenaHero` and goes live. A ~15 Hz loop sends `ArenaAim` while dragging and `ArenaState` about 10 times a second.
5. A cast: `prepareCast`; attacks go out as `ArenaCast` (multiplier 1.0); the target runs `receiveHit` and replies `ArenaHit`; a knocked-out target also sends `ArenaKo`.
6. The match ends on a KO or when `arena.matchMs` passes on that phone. Each phone writes only its own key in `results` (`placed`, `kos`, `damage`, `weaknessHits`) and sets `status: done`.

### Prize codes, leaderboard and claims

Full detail: [10-records-leaderboard-claims.md](10-records-leaderboard-claims.md).

- **Phone, results screens.** VICTORY (under the run totals), DEFEAT, END RAID and the Arena result show a prize code card: "SAVE THIS CODE TO CLAIM A PRIZE", a QR code and the text code (`RR-XXXX-XXXX-XXX`). Until a synced record holds the code's hash the card says "SAVING YOUR PRIZE CODE…". A run or match with a bot says "Bots played, so this one isn't on the leaderboard". A phone in bot mode gets no card. `ResultsPanel` scrolls and has a compact size. Codes are shown in a monospaced font, not Pixelify, so 2/8 and 5/S can't be confused.
- **Phone, System Configuration, PRIZES.** MY CODES (the selected hero's past codes only, none when no hero is selected, newest first, QR toggle, CLAIMED / CLAIMED TWICE badge, "can't be claimed" for an entry no record holds) and LEADERBOARD (read only; the table's event, the phone's event, or ALL TIME; TOP TEAMS per difficulty, TOP DAMAGE, TOP HEALING, ARENA · MOST WINS; live). CLEAR PLAYERS FROM DEVICE empties MY CODES.
- **Host.** LEADERBOARD and CLAIM buttons in the main view and in System Configuration, PRIZES. The leaderboard is the same boards in two columns. CLAIM has SCAN (iPad camera; not on Mac or the simulator), ENTER CODE (the field keeps what is typed; "Reads as RR-XXXX-XXXX-XXX" under it, orange on a typo) and SEARCH (character name plus 1 HOUR / TODAY / 7 DAYS / ALL; a search result can't be claimed). A found run shows its card with UNCLAIMED, CLAIMED or CLAIMED TWICE, and MARK CLAIMED (only for an unclaimed code).
- **Files.** Apple: `RRNet/StatsViews.swift` (`ClaimCodeCard`, `MyCodesView`, `LeaderboardView`, `StatsScreen`), `RRNet/ClaimViews.swift` (`ClaimView`, `HitCard`, `QRScanner`), `RRNet/StatsModel.swift`. Android: `android/app/.../StatsScreens.kt` (`ClaimCodeCard`, `MyCodesScreen`, `LeaderboardScreen`), `android/net/.../StatsModels.kt`. There is no host on Android, so CLAIM and the host leaderboard are Apple only.

### Bot mode (phones) and host bots

- **Bot mode** (System Configuration → PLAYER → BOT; it replaced the BOT MODE sheet): skill CASUAL / GOOD / EXPERT, class, JOIN nearest table (one whose host this phone is connected to directly, newest first) or a code, START BOT / RESTART BOT, and HUMAN to stop. Starting selects (or makes) hero "Bot <Class>" with a random portrait; turned on mid-raid, the bot takes over the seat's own hero and class instead. "Nearest" skips a host that turned this phone away in the last 30 s while another table is in reach. Settings are saved (`BotSettings` in UserDefaults; `BotModeStore` in SharedPreferences) and resumed at launch; the `RR_AUTOPLAY` / `autoPlay` switch starts it without saving (`startBot(…, remember: false)`).
- **While on:** `TableClient` feeds every host envelope to the bot after the screen has handled it, ticks it every 33 ms, and sends its outputs through its own `cast`/`useItem` (with the bot's cast id), `aim`/`endAim`, `answerCatch` and `claimLoot`, so pops and feedback are the same as for a finger. Turned away, it retries the join every 6 s. A dead bot stays on "You died" (it never taps Leave).
- **The finger:** the battle screen records where the hand cards, belt potions and the Message card (the heal catch) are, and the results screen where CONTINUE, the catch strip and the TREASURE potions are; for the current `BotGesture` it draws a touch dot (press, eased drag with a wobble, release, 260 ms fade) and offsets the dragged card along with it (`BotFinger` / `botFingerAt`). On Apple the times come from the TimelineView's `context.date` (`BotClock.ms(at:)`), and the card's frame is measured outside its offset.
- **Host bots** (`TableHost.addBot(classID:level:)`, `removeBot(slot:)`; `HostBotsSection` in the main view under PLAYERS and in System Configuration → GAME): seats with peer key `bot:<n>`, names "Bot Mira", "Bot Bran", … from `bots.names`. They get the same envelopes a phone would (`deliver`/`broadcast` hand them to the engine in memory) and their replies go through `handle`, so they aim (reticle), cast, catch and grab. They never disconnect, never vote, stay seated through Back to lobby. End raid calls `RaidRoom.end()`, so nothing (bot or late Cast) lands after RAID OVER. `HeroState.bot` makes phones show a BOT tag on party and lobby cards.

## Player phase diagrams

`TableClient.Phase` (same cases on both platforms: Swift `idle / lookingUp / connecting / connected`, Kotlin `Idle / LookingUp / Connecting / Connected`). Lobby and Battle are not phases; they are chosen from `connected` plus whether a room is known.

```mermaid
stateDiagram-v2
    [*] --> idle
    idle --> lookingUp: join() with a 4-letter code
    lookingUp --> connecting: tables doc with joinCode, status open (host in presence first, then newest updatedAt)
    connecting --> connected: Welcome(slot)
    connected --> connected: Hello again on class or portrait change
    lookingUp --> idle: leave()
    connecting --> idle: leave()
    connected --> idle: leave() (LEAVE button)

    state connected {
        [*] --> Lobby
        Lobby --> Battle: PhaseChange or State with monsters
    }
```

If the stream drops while `connected`, the phase stays and the status line reads "Reconnecting…"; the hub reconnects with backoff.

`ArenaClient.Phase`:

```mermaid
stateDiagram-v2
    [*] --> lobby
    lobby --> waiting: create()
    lobby --> connecting: join(match)
    waiting --> connecting: opponent's key appears in players
    connecting --> countdown: ArenaHello on rr_ctrl
    countdown --> live: after arena.countdownMs (3 s)
    live --> finished: KO (ArenaHit / ArenaKo) or match time up
    waiting --> lobby: leave() (Cancel)
    connecting --> lobby: leave() (Cancel)
    finished --> lobby: leave() (Back to the lobby)
```

## Test switches that drive these flows

| Flow | Apple (environment) | Android (intent extras) |
| --- | --- | --- |
| Make / select a hero | `RR_HERO=Name`, `RR_CLASS=mage` | `--es hero Name --es classId mage` |
| Join a table at launch | `RR_JOIN_CODE=ABCD` (host: `RR_HOST_CODE=ABCD`) | `--es joinCode ABCD` |
| Host starts on the first Hello | `RR_AUTOSTART=1` (`RR_AUTOSTART=3`: once three seats are filled) | — |
| Play by itself | `RR_AUTOPLAY=1` (Raid: bot mode, `TableClient.startBot`; Arena: `ArenaClient.autoPlayTick`) | `--ez autoPlay true` |
| Host bots at launch | `RR_HOST_BOTS=warrior:good,cleric:expert` | — |
| Table difficulty at launch | `RR_DIFFICULTY=easy\|normal\|hard\|vote` (host; System Configuration's GAME choice for this launch, not saved: `RaidRoom.setHostDifficulty`) | — |
| Event at launch | `RR_EVENT=Name`, host also `RR_TABLE_LABEL=Table 4` (not saved) | `--es event Name` |
| Effects level at launch | — (no Game Mode on iOS) | `--es effects auto\|full\|reduced` (not saved) |
| Open System Configuration at launch | `RR_CONFIG=1` | `--ez config true` |
| Open prize screens at launch | host `RR_STATS=leaderboard\|claim` (then `RR_CLAIM_MODE`, `RR_CLAIM_CODE`, `RR_CLAIM_QUERY`, `RR_CLAIM_WINDOW`, `RR_CLAIM_MARK=1`); player `RR_STATS=codes\|leaderboard` | `--es stats codes\|leaderboard` |
| Arena at launch | `RR_ARENA=create\|join` | `--es arena create\|join` |
| Open the mesh graph at launch | `RR_MESH=1` | — |

## Differences from the design (screens and flow)

| 01-game-design.md | Today |
| --- | --- |
| Lobby: type a name, pick portrait and class, reroll a team name, everyone taps Ready, 5-second countdown | Heroes are made before joining (spellbook) and locked once joined. No team name, no Ready, no countdown: the host presses "Start room". |
| Join code and QR on the host | Code only. |
| Door vote, boss, results screens | No doors. A fixed run per difficulty ends at a boss (every difficulty's boss has its own art; the unused Lich Queen and Glacial Scholar still borrow); VICTORY / DEFEAT / RAID OVER results on every screen. |
| Boss telegraph warning only on the targeted phone | The targeted phone gets the full warning; a slam warns every phone; teammates get a one-line warning and a TARGET! tag (the user chose cooperation). |
| Drag a card onto a target and flick up | Drop it on a monster, a teammate or the You card, or drag up anywhere (the monster under the finger). A helping card let go over a monster goes on you (the user's rule, 2026-11-21). Tap-to-target works as designed. |
| Catch a heal: swipe within 1.5 s | Tap or swipe on a timing bar; the gold zone gives "perfect". |
| Arena 1v1 and 2v2, items, stuns, leaderboard tab | 1v1 only; none of the rest. |
| Arena opponent cards on the leaderboard / results | Results screen shows only VICTORY / DEFEAT / DRAW and HP. |

Leftovers: both platforms still have an unused `ClassPortraitPicker` (`ArenaView.swift`, `MainActivity.kt`) from before heroes existed. The host title still says "PHASE 4".
