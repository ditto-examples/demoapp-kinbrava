# 06 — Game flow and screens

Every screen on the host and the players, in the order people see them, with the code that draws it. This is how the apps behave today; the intended design is in [../01-game-design.md](../01-game-design.md). Rules are in [05-game-rules.md](05-game-rules.md).

## Who decides what

| Thing | Authority | Where |
| --- | --- | --- |
| Raid: seats, damage, combos, monster attacks, heals, loot, score, rooms | **The host**, running the shared `RaidRoom` | `TableHost` (`apple/Packages/RRNet/Sources/RRNet/TableHost.swift`) over `SharedRaidRules` (`apple/RuneRaidHost/RuneRaidHostApp.swift`) |
| Raid: what a phone shows | The host's `State` (10 Hz), `CastResult`, `Hurt`, `CatchPrompt`, `Healed`, `ItemAwarded`, `PhaseChange` | `TableClient` (Swift `RRNet/TableClient.swift`, Kotlin `android/net/.../TableClient.kt`) |
| Raid: power bar between States | The phone predicts it (`TableClient.predictedPower`); the next State corrects it | both `TableClient`s |
| Raid: heal catch timing | The recipient's phone measures accuracy; the host grades it | `CatchOverlay` on the phone, `RaidRoom.catchResult` on the host |
| Arena: my HP, hand, power, weakness, defenses | **My own phone**, running its own `ArenaHero` | `ArenaClient` (Swift `RRNet/ArenaClient.swift`, Kotlin `android/net/.../ArenaClient.kt`) |
| Arena: did a hit land, how much | **The target's phone** (`ArenaHero.receiveHit`), answered with `ArenaHit` | both `ArenaClient`s |
| Arena: who won | Each phone on its own (`ArenaRules.result`), from its HP and the opponent's last `ArenaState` | both `ArenaClient`s |

There is no Android host. Hosts are the Apple `RuneRaidHost` app on iPad or Mac.

## Host (RuneRaidHost, iPad / Mac)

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

Also on the scene: "ROOM n/N · TREASURE/ELITE" ("BOSS · ROOM n/N" in gold), "SCORE n  COMBOS n", glowing weakness, frost, POISONED / MARKED, elite ★, hero tags (SHIELD, DODGE, TAUNT, GUARD, DOWN), monster lunges, BLOCK / DODGE / damage numbers, heals ("+n PERFECT"), BACK UP, combo banners (SHATTER!, STEAM BURST!, TOXIC FLARE!, JUDGMENT!), loot flasks with "TAP ON YOUR PHONE", "NO KNOCKDOWNS +200".

**Challenge engine on the host scene** (`RaidScene.swift`, from the snapshot's `telegraph`, `boss`, `roomMsLeft`, `enraged`, `won`):

- **Each room's backdrop** changes with `PhaseChange.wing` (`BackgroundArt.cgImage(wing:)`, files `background_<wing id>.png`; with no image the scene shows the plain floor). Easy walks the castle: `castle_great_hall` → `castle_chapel_crypt` → `castle_throne_room` (wings 5–7). Normal walks the Greenmaw jungle: `jungle_trail` (Overgrown Trail) → `jungle_ruin_crossing` (Ruin Crossing, treasure) → `jungle_temple_courtyard` (Temple Courtyard, elite), then the boss room in `jungle_boss_crater` (Thunderjaw's Crater; wings 9–12). The lobby (Normal is the default) shows the Overgrown Trail. Hard walks Fungal Cavern → Crypt → Frozen Library → Lava Forge, then the boss room in `lava_throne` (Obsidian Throne Hall, wing 8).
- **Telegraph** (`TelegraphNode`, over the monster winding up): the ability name (orange; gold for a boss signature; icy while frozen), a countdown ring that empties with the seconds left (pulsing in the last second; reads `ICE` and stops while the monster is frozen), and the target's portrait + name in their seat color, or `ALL` for a slam. The countdown runs on locally between the 10 Hz snapshots from `landsAtMs` (freeze pauses included). The target's party card gets a pulsing **TARGET!** tag and an orange plate.
- **Boss**: drawn 1.4× an elite (210 pt sprite) using the boss's own sprite where it has one (Count Vharos `monster_349`, Gorrax the Thunderjaw `monster_361`, the Iron Tyrant `monster_335`; all found by wire id) and otherwise the placeholder art in `catalog.monsterArt` (the elite the balance `art` field names: Bone Knight for the Lich Queen, Frost Archivist for the Glacial Scholar), with a gold name and a pixel **crown + BOSS** tag (`CrownTag`), in the middle of 3. Boss rooms draw every monster at 0.78 so the boss fits under the top line. Castle monsters (`monster_341`–`349`) and jungle monsters (`monster_351`–`361`) use the same wire-id lookup on the host and on both phones; no sprite is tinted. Phones show no room or wing name or background, only "ROOM n/N · KIND · DIFFICULTY". The dungeon and castle Ghouls are both named "Ghoul".
- **Room clock** at the top centre: m:ss, orange in the last 10 s. Once it runs out: **ENRAGED!** in blood red, pulsing, over a red wash on the room.
- **Banners**: the ability's name when it lands (with a big lunge), **INTERRUPTED!** (with "by NAME"), **ENRAGED!**, **THE BOSS FALLS!**.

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
| **wide** | width ≥ 600 pt/dp and width ≥ 0.85 × height (unfolded foldables, phones and iPads in landscape) | Battle and Arena duel use two columns. Left: the monsters (or the Arena opponent) with your hand, a row of 4, right under them, so you drag a card up to cast as on a phone; the monster art takes all the spare height. Right (`sideWidth`: 34 % of the width, at most 380; scrolls if needed): last cast and hit, HP, power, the party two to a row, loot (Arena: your hero panel and last hit/cast). A card dropped on a monster also hits that monster. The lobby puts the adventurers and the connection panel side by side |
| **tight** | height < 720 (one column) or < 520 (wide) (closed foldables, small phones, phones in landscape) | Party cards become one-line cards (26 pt portrait, name, HP, thin frame); hand cards are 92–116 tall instead of 120–140; Apple's heal catch overlay drops its sparkles. In one column, the full warning on you is a compact two-row banner (title + countdown, then sweep + counters + the hit, INTERRUPT beside both), and in elite and boss rooms (for the whole room, so nothing jumps with a telegraph) the screen is **squeezed**: one feedback line (whichever came last, the hit on you or your cast result, ordered by a per-client feedback sequence: `FeedbackLine` in RRFormat and android/net; both are cleared when the room changes), single-row HP and power bars, and no idle hint row (it comes back while a card or potion is picked). On the Duo's cover screen this keeps the boss ≈ 75 pt and its neighbour ≈ 54 pt during a warning |
| neither | a phone in portrait, an iPad or Duo held in portrait | The original single-column screens |

Always: monster art shrinks (down to 44) before anything else gives way, so the hand stays on screen; the main screen and the Arena lobby scroll when they don't fit. Drag targeting now measures the finger against the monster row on screen (each tile's frame, else the finger's place across the row), so it works in either arrangement; `Aim` x is that same share of the row.

Measured screens: iPhone Duo closed (cover) ≈ 466 × 678 pt with the status bar in a right-hand column (app area ≈ 360 wide) → one column, tight. Duo open ≈ 951 × 669 pt landscape (iOS shows it in landscape even when the iPhone plist was portrait-only) → wide. Pixel 9 Pro Fold inner ≈ 852 × 883 dp → wide; cover ≈ 411 × 923 dp → the phone layout.

**Pops (cast feedback on the target).** Each party card and monster flashes and floats a number when something lands on it, so a drag-and-drop visibly worked: green `+21` for any heal (from the hero's HP rising between States, whoever cast it), red `-8` when a hero is hit, red `-18` (`×3` on a weakness) on the monster your attack hit (from your CastResult; an area attack shows its total once as `-54 ALL`, the other monsters flash), the support card's name in gold on the teammate (`SHIELD`, `HEAL`), and `NO POWER` / `CAN'T` on the target when a cast fails. Anyone's hit on a monster flashes it. `TableClient.pops` (last 2 s) feeds `PopLayer` (RRNet `PopLayer.swift`, Android `PopLayer.kt`); a card rebuilt by a fold doesn't replay old pops. Party cards are also drop targets: a support card dropped on one is played on them with the tap rules (Revive only on a downed teammate), and a dragged card is drawn above the party and the other cards. In the wide layout monster art is at most square, so several monsters stay short tiles with the background showing between them and the hand.

Android: the activity is no longer locked to portrait (folding, unfolding and rotating recreate it). The clients live in `RuneRaidApp`; the activity restores only the RAID/ARENA choice (`onSaveInstanceState`) and runs the launch extras (`--es joinCode` etc.) only on a fresh start. Selected cards, System Configuration's pending choices and the spellbook form (name, class, portrait) are `rememberSaveable`. A drag interrupted by a fold or rotation stops aiming (`CastableCard`'s `finally`; Apple: `onChange(of: layout)`). The Mac player window has a 360 × 640 minimum. Apple: the iPhone plist allows portrait and both landscapes.

### Which screen shows

Both platforms pick the body with the same rule (`PlayerView.body`, `PlayerScreen`):

1. Mode is ARENA → Arena screens (`ArenaView` / `ArenaScreen`).
2. Connected to the host and a room is known (monsters in State, or a `PhaseChange` arrived) → **Battle**.
3. Connected and `Phase.connected` → **Lobby**.
4. Otherwise → **Main screen** (join panel and hero shelf).

"Connected" means the host's `rr_ctrl` stream is open in the hub (`openTopics.contains(.ctrl)`).

### Header (every screen)

"RUNE RAID" (5 taps within 3 s open System Configuration, the old BOT MODE shortcut; a BOT badge follows it while bot mode is on and opens it too), the ping (in a room or Arena match only), LEAVE (lobby only), the mesh-graph icon and the cog. Code: `PlayerView.header`; Android `PlayerScreen`'s top row.

- **Cog** → **System Configuration** (`PlayerConfigSheet` in `RRNet/SystemConfigView.swift`, `SystemConfigContent` in `android/app/.../SystemConfig.kt`; `RR_CONFIG=1` / `--ez config true` open it at launch). Sections:
  - **NETWORK**: Wi-Fi / P2P Wi-Fi / Bluetooth toggles (`TransportToggles`), the "host switched the whole table" notice and the connection card. Applied when the screen closes, only if changed (`TableClient.setLocalTransports`). Details: [03-networking.md](03-networking.md).
  - **PLAYER**: HUMAN / BOT. BOT shows the old BOT MODE sheet's choices (skill, class, JOIN nearest or a code) and START BOT / RESTART BOT, which behave as before (see Bot mode below) and close the screen. HUMAN stops the bot at once.
  - **EVENT** (off by default): ON/OFF and EVENT NAME, saved when the screen closes (`TableClient.setEvent`). At a table with an event, "At this table: Table 4 · DevCon" shows; the host's event is the one used there (`TableClient.eventName`).
  - **CLEAR PLAYERS FROM DEVICE** (for shared booth devices), after a confirmation: bot mode off, leaves the table (the host frees a lobby seat after 5 s; mid-raid the seat stays away until Back to lobby, as for any leaver) and any Arena match, removes every hero, the selection and the device's past claim codes (`CharacterRoster.removeAll` → `PlayerReset.clearSaved`; `ClaimCodeHistory` holds the prize codes, see MY CODES below and guide 10), presence goes back to `{code, at}`, RAID mode, and the spellbook opens on a new hero. The phone also gets a **fresh player id** and forgets the join code (`PlayerReset`, `TableClient.resetPlayer`, `ArenaClient.setPlayerID`): hosts key seats by player id, so the next person can't sit back down in the last person's seat mid-raid (a new id is refused once a raid has started). Network and event settings and the device code stay.
  - **EXTRAS**: device code and Ditto mode, MESH GRAPH.
  - Closing it any way (CLOSE, a drag down) applies the radios and the event. `RR_EVENT` / `--es event` win for that launch without being saved; `RR_AUTOPLAY` / `--ez autoPlay` start bot mode for that launch without saving it.
- **Mesh-graph icon** → full-screen presence graph. `MeshGraphView` (`RRNet/MeshGraph/`), `PresenceScreen` (`android/app/.../presence/`). Details: [08-mesh-graph.md](08-mesh-graph.md).
- On the menu, "THIS DEVICE · #K7Q2" (`DeviceCode`). Apple shows it in the header; Android in the join panel.

### Main screen: RAID / ARENA switch, join, hero shelf

| Part | Apple | Android |
| --- | --- | --- |
| RAID / ARENA switch (two pixel tiles: "with a host", "1v1 · no host"). Hidden while connected to a Raid table or in an Arena match | `ModeSwitch` (`PlayerView.swift`). Choice saved (`@AppStorage("playMode")`) | `ModeTile` ×2. Not saved: starts on RAID unless launched with `--es arena` |
| Code field and JOIN. Code is cleaned to 4 uppercase letters. JOIN needs 4 letters, Ditto started and a hero selected | `PlayerView.joinPanel` | `JoinPanel` |
| Status line: "Enter the code…", "Looking for table ABCD…", "Found the host, connecting…", "Player 2 · 18 ms · Wi-Fi" | `PlayerView.phaseText` | `phaseText` |
| "YOUR HEROES" shelf: a framed card per saved hero (PLAYING on the selected one), a NEW HERO card, "Edit <name>". Tap selects; long-press edits. With no heroes: "CREATE YOUR HERO" | `HeroShelf`, `HeroTile`, `NewHeroTile` (`RRNet/CharacterViews.swift`) | `HeroShelf` (`CharacterScreens.kt`) |
| Android only: missing permissions and a "Grant Bluetooth & nearby Wi-Fi" button | — | `PlayerScreen` |

### Spellbook (create or edit a hero)

A parchment page: "A NEW HERO" or "THE BOOK OF <NAME>", a name field (cleaned on every keystroke by `PlayerNames.clean`; `PlayerNames.problem` shows "Give your hero a name" / "Pick a different name"; otherwise "Up to 12 letters. Everyone at the table sees it."), class emblems with name and role (from the balance classes), the portrait gallery ("FACE · <name>"), SAVE, CLOSE THE BOOK, and DELETE when editing and you have more than one hero. Saving selects the hero.

Code: `SpellbookView` (`CharacterViews.swift`; full-screen cover on iOS, sheet on Mac), `SpellbookScreen` (`CharacterScreens.kt`).

### Raid lobby

After `Welcome`, before the host starts. "LOBBY · TABLE ABCD", then the host's event label when it has one ("Table 4 · DevCon 2026", from the `tables` document: `TableClient.tableEventText`), "Waiting for the host to start…", "ADVENTURERS · n" with one framed card per seated hero (YOU on yours; compact cards at 4), and "YOUR CONNECTION TO THE HOST": big ping, link type, a 60-second ping graph with a dashed 100 ms line, median / worst / jitter / messages per second. The hero shelf is gone: the hero is locked once joined. LEAVE in the header disconnects (`TableClient.leave`).

The difficulty row reads "DIFFICULTY · VOTE" (tap to vote; most votes wins, a tie goes to the easier) or, when the host fixed it in System Configuration, "DIFFICULTY · SET BY HOST" with the other choices dimmed and voting off ("The host set this raid to HARD; votes don't count."; `PhaseChange.difficulty_set_by_host`).

Hero names come from presence metadata: the host puts each player's name in `HeroState.name`.

Code: `LobbyView`, `LobbyHeroCard`, `ConnectionPanel` (`RRNet/LobbyView.swift`); `LobbyScreen`, `LobbyHeroCard`, `ConnectionPanel` (`MainActivity.kt`).

### Room results (phone)

Between rooms the results screen replaces the battle (`PlayerView` / `RoomResultsScreen` in `MainActivity.kt`; same `RoomResultsPanel` layout, narrower columns on phones so names fit 360 pt). The hand, belt, loot and Interrupt are gone (actions are refused). Your own row is outlined and filled in your slot color, under the table your rank line ("#1 DAMAGE · #2 HEALING", only real ranks; nothing done shows no line), and "n/N READY · s". The bot tag is not drawn on phone rows (the name gets the room); VoiceOver / TalkBack read each row as "name, bot: n damage, n healing, n saves" ("You, " first for yours). **CONTINUE** sends `ContinueRoom` once (`ContinueGate`: one per room, none for the boss room, none late, and after a reconnect the replayed `RoomResults.continued` decides whether it still counts; nothing is re-sent automatically, and the button comes back if the player hadn't continued), then the button reads "WAITING FOR OTHERS... n/N" (disabled). Dead and unconscious heroes see it too. A heal catch in flight shows its CatchOverlay over the results. The power bar holds still and shows "+6" for 2.5 s when the next room opens (`min(betweenRoomPower, max − power at the clear)`). Rejoining during the results replays the last `RoomResults`. After the boss the same table shows VICTORY with the whole run's totals and "Waiting for the host..." / LEAVE (defeat and RAID OVER are unchanged). Android's CONTINUE button has the same "forward" icon as the Apple one (`PixelButton(forwardIcon = true)`).

### Raid battle

Code: `PlayerView.battle(size:)`, `MonsterList`, `MonsterTile`, `PartyStrip`, `HeroCard`, `HPBarView`, `PowerBarView`, `CardView`, `CatchOverlay` (`PlayerView.swift`); `Battle`, `MonsterTile`, `PartyStrip`, `HeroCard`, `HeroHp`, `PowerBar`, `CastableCard`, `CatchOverlay` (`MainActivity.kt`).

Top to bottom:

1. **Room header**: "ROOM n/N · KIND · DIFFICULTY" ("BOSS · ROOM n/N · DIFFICULTY" in gold; `N` from `PhaseChange.room_count`), the **room clock** (`RoomClock`: m:ss, orange in the last 10 s, then a pulsing blood-red **ENRAGED!**; counted down locally from `State.room_ms_left`, stopped at the clear) and **"SCORE n"**.
2. **Telegraph warning** (`TelegraphBanner` on Apple, `Telegraph()` / `TelegraphBanner` on Android), under the header in both layouts, while a monster winds up:
   - **On you, or any slam (every phone):** a full-width warning: ⚠ "CHARGE ON YOU" / "SLAM · EVERYONE" (gold for a boss signature, e.g. "GLACIAL CRUSH ON YOU"; the title wraps to two lines rather than dropping YOU) with the countdown, a sweep bar, the counters it accepts (`AbilityText.counters`, e.g. "SHIELD · DODGE · GUARD · TAUNT · FREEZE · INTERRUPT"), "Uncountered: -N HP" (from `Targeted.damage`) and the INTERRUPT button. It flashes in the last second and turns icy with "FROZEN" while the monster is frozen. `Targeted` also buzzes the phone (Apple `Haptics.warn()`, Android a two-pulse waveform).
   - **On a teammate:** one line, "CHARGE ON P2 NAME 1.8s", with the INTERRUPT button, so you can Guard, Taunt, shield or Interrupt for them.
   - **INTERRUPT button:** shown while a telegraph is up, your Interrupt is unused (`State.interrupt_ready`) and you're up. A tap sends the Cast (card 900) and locks the button ("INTERRUPT USED") while it's pending (`InterruptGate`: Swift struct in `TableClient.swift`, Kotlin `android/net/.../InterruptGate.kt` with `InterruptGateTest`), so a double tap sends one Interrupt. A refused one (nothing to stop, knocked down) frees it again; an OK keeps it locked until a State shows it spent; with no answer at all it frees after **2 s** (`TIMEOUT_MS`). Results read "INTERRUPTED! The ability is cancelled", "Interrupt: nothing to stop", "You're knocked down" or "Interrupt already used this run", with an INTERRUPTED / CAN'T pop on the monster.
   - The countdown everywhere is the State's `ability_ms`, counted down locally from its arrival and not while frozen (on a slow routed link a late State can set it back a few tenths).
3. **Monster list**: one tile per monster with art, HP %, the glowing weakness (word + icon, color is never the only cue), FROZEN / POISONED / MARKED, DEFEATED, "no weakness showing". While a monster winds up, its tile reads "CHARGE 2.1s · P2/YOU/ALL" (gold for a signature, icy while frozen) with an orange border; while any telegraph is up every tile keeps room for that line so the art doesn't jump. **The boss**: a pixel crown + "BOSS" tag beside its gold name (`BossTag`, not over the art), the placeholder sprite from `catalog.monsterArt`, a wider tile (`MonsterTile.bossWeight` / `BOSS_WEIGHT`, 1.4×) and the neighbours' art capped at 0.7× the boss's measured art height (`besideBoss` / `BESIDE_BOSS`), so it is about 1.4× its neighbours in every state; it drops "no weakness showing", and its combo hint while a telegraph is up. "ROOM CLEARED" when all are dead. Tap a tile to aim the selected attack at it.
4. **Party strip**: every hero as a small framed card (portrait, name, class, HP, status). A charge's target gets a pulsing **TARGET!** tag (`TargetTag`) on every phone. Cards are **compact** for the whole room in the tight layout, in elite and boss rooms, and while loot lies on the floor (chosen per room, so they don't switch size with each telegraph). Tap one to play the selected support card on them.
5. **Loot**: a "GRAB <POTION>" button per unclaimed item (`TableClient.claimLoot`; two to a row on Android). A Treasure room's floor (10–12 potions; more than 4) shows as short chips instead, "HEALTH" / "SURGE", 4 to a row on a phone (one column; the wide layout keeps the buttons in its side column), so the monster art keeps its height. First tap the host receives wins.
6. **Feedback lines**: the last `CastResult` ("Frost Lance 36 · WEAKNESS ×3 · SHATTER!", "not enough power", "pick a teammate", "nobody is knocked down"), heals ("Healed +30 · PERFECT"), loot awards, and the last `Hurt` ("Hit! -8", "Blocked!", "Dodged!", "P1 took the hit for you", "Knocked down!"). An ability `Hurt` names it: "CHARGE! -N", "CHARGE knocked you down!", "Dodged/Blocked CHARGE!", "P2 took CHARGE for you", or on the guard's phone "You took CHARGE for a teammate: -N". Hits buzz on iPhone (`Haptics.hit`; the heavy buzz only when an ability really landed on you).
7. **Your HP** bar; unconscious: "You're down. N s for a teammate to save you." **Belt** (4 slots): tap a potion then a party card, or drag it onto one. Dead: "You died" with Watch (no hand) or Leave. After a loss, End raid or a win: the results screen (`ResultsPanel`; Android `DeathViews.kt`) until the host goes back to the lobby: **VICTORY** with a pixel crown, "The boss is defeated!", "Rooms cleared: n/N" and the score, or DEFEAT / RAID OVER.
   Party cards: unconscious = grey with red filling from the top over the revive window and the seconds; dead = faded card under a pixel skull with a red outline; disconnected = faded in a golden bubble, "DISCONNECTED", then "AWAY" after 60 s. Each monster card is outlined in its own color (`Palette.monsters` / `MonsterColors`, by position) and a hero's damage number takes the color of the monster that hit them (`HeroState.hit_by`). Players vote Easy / Normal / Hard in their lobby (each card shows the pick); the majority wins and a tie goes to the easier; the host's main view shows the result and the counts; the room header shows it. Once the raid has started a new player is turned away ("This raid has already started"); a seated player reconnecting gets their seat and hero back.
8. **Power bar**: class name and color (Action orange, Mana blue, Holy Light gold), refilled locally between States.
9. **Hint** ("Drag a card up to cast · or tap a card, then its target", or "<card>: tap <target hint>") and **"Cast on me"** for self / ally-or-self cards.
10. **Hand**: 4 cards with cost, element color and the `CardText.summary` line. Unaffordable cards are dimmed; a card whose element matches a glowing weakness is outlined in that color; physical cards get an ice outline while a monster is frozen (Shatter hint). While knocked down, the hand is dimmed and disabled.

**Casting** (`PlayerView.release`, Android `release`):

- **Drag up** past 90 pt/dp, or **flick up**: attacks go to the living monster under the finger's x position (`targetsAll` cards hit all); ally cards go to the only eligible teammate, or else select the card so you tap one; self cards just go. While dragging, `Aim` messages at ~15 Hz move a reticle on the host.
- **Tap a card, then a target** (monster tile, hero card, or "Cast on me"). Tapping Revive with nobody down shows "Revive: nobody is knocked down right now".
- Accessibility: each card has a "Cast" action.

**Heal catch overlay** (`CatchOverlay`): covers the hand when a `CatchPrompt` arrives. "HEAL INCOMING FROM P2", a marker running across a bar over `windowMs` (1.5 s), a gold zone at 50–70 %, and "TAP OR SWIPE UP · MISS 30% · CATCH 70% · PERFECT 100%", built from `balance.heal` by `CardText.healCatch` (Apple through `RaidCatalog.healCatchText`). Tap or swipe sends `CatchResult` with accuracy `1 − |progress − 0.6| / 0.5`; reaching the end sends a miss. (Apple needs an upward swipe; Android accepts any drag.)

### Arena

Code: `ArenaView` (`RRNet/ArenaView.swift`); `ArenaScreen`, `ArenaLobby`, `WaitingCard`, `OpponentCard`, `ArenaDuel` (`MainActivity.kt`).

| Phase | Screen |
| --- | --- |
| `lobby` | Hero shelf, "CREATE A 1V1 MATCH" (needs a hero), "OPEN MATCHES NEARBY" with portrait, name, class and match code; tap to join. Open matches are `arenaMatches` documents with `status = 'lobby'`, exactly one player who isn't you, created in the last 10 minutes |
| `waiting(matchID)` | "Match ABCD · Waiting for an opponent to join…" and Cancel (marks the document `cancelled`) |
| `connecting(matchID)` | "Opponent: <name> · Connecting peer to peer… (no host)" and Cancel |
| `countdown(until)` | Opponent card and a big 3, 2, 1 |
| `live` | The duel (below) |
| `finished(outcome)` | VICTORY / DEFEAT / DRAW, both HP totals, "Back to the lobby" |

**Duel**, top to bottom:

- **Opponent card**: portrait with a ring in their glowing weakness color, name, class, SHIELDED, "WEAK: FIRE ×3" or "no weakness showing" / KNOCKED OUT, the match timer (3:00 down), their HP bar, and an **INCOMING! <card>** banner in the card's element while they drag a card at you (from `ArenaAim`, shown for 0.5 s after the last one). Tap it to cast a selected card.
- Last hit taken ("Mira hit you with Firebolt: 42 · WEAKNESS") and last cast result.
- **Your panel**: "YOU · <Class>", "you're weak to <element> now", HP, SHIELD UP / TAUNT: reflecting / POISONED / MARKED, power bar.
- **Hand**: drag up (or flick) to cast, or tap then tap the opponent. Self cards land at once ("Shield Wall!").

Match flow in `ArenaClient`:

1. Create writes an `arenaMatches` document (`_id` {eventId, matchId}, `status: lobby`, `players` map with my key). Join upserts only my own key in `players`.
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
- **The finger:** the battle screen records where the hand cards, belt potions, loot buttons and the catch bar are; for the current `BotGesture` it draws a touch dot (press, eased drag with a wobble, release, 260 ms fade) and offsets the dragged card along with it (`BotFinger` / `botFingerAt`). On Apple the times come from the TimelineView's `context.date` (`BotClock.ms(at:)`), and the card's frame is measured outside its offset.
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
| Drag a card onto a target and flick up | Drag up anywhere; the target is the monster under the finger's x position. Tap-to-target works as designed. |
| Catch a heal: swipe within 1.5 s | Tap or swipe on a timing bar; the gold zone gives "perfect". |
| Arena 1v1 and 2v2, items, stuns, leaderboard tab | 1v1 only; none of the rest. |
| Arena opponent cards on the leaderboard / results | Results screen shows only VICTORY / DEFEAT / DRAW and HP. |

Leftovers: both platforms still have an unused `ClassPortraitPicker` (`ArenaView.swift`, `MainActivity.kt`) from before heroes existed. The host title still says "PHASE 4".
