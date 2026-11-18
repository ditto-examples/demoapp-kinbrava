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
| Title | "RUNE RAID HOST". The mesh graph icon sits top right of the main view (the only way to open the graph) | `HostMainView`, `MeshGraphButton` |
| Join code | 4 big letters from `ACDEFHJKMNPRTUVWXY` (`TableHost.makeJoinCode`), and `table dev:<tableNo>` with "published" / "not published yet". **NEW CODE** (after a confirmation) picks a different code: the `tables` document keeps its `_id` and gets the new `joinCode`, and the host presence metadata (mesh graph "HOST · code") follows. Seated players stay connected (they already know the host's peer key); the old code no longer finds the table | `TableHost.joinCode`, `newJoinCode(bootstrap:)`, `tablePublished` |
| Start room | Button. Enabled when someone is seated and no room has started (`TableHost.canStart`). After that it reads "Room N in progress" and does nothing | `TableHost.startRoom()` |
| Network | "NETWORK" card: Wi-Fi / P2P Wi-Fi / Bluetooth chips (lit = on, struck through = off), the whole-table mode if one was set, "Tour running" while touring. The cog (or a tap on the card) opens the network sheet | `NetworkSummary` |
| Players | One card per stream peer, titled with the hero name only (no P1–P4). Big RTT, link badges, 60-second RTT graph, median, messages per second. The number color is the seat color | `PeerCard`, `RttSparkline` (`DemoViews.swift`) |
| Event log | The last 6 hub events | `EventLog` (`RRNet/Palette.swift`), `hub.state.events` |

**Network sheet** (`HostNetworkSheet`). It is the same sheet as the players' (`TransportSheet` in `NetworkSheet.swift`) and nothing else: Wi-Fi / P2P Wi-Fi / Bluetooth pixel toggles (any mix, at least one on) and CLOSE. On the host the toggles set **this host's** radios. CLOSE saves them (`TransportSet.save`) and applies them, but only if they changed since the sheet opened. There is no whole-table picker in the UI any more. `TableHost.setTableTransports` and the tour (`RR_TOUR=1`) still exist for test runs, and a change in the sheet stops the tour.

**Inspector** (`HostInspectorView`, `RRNet/Diagnostics/`), a segmented control with four tabs:

| Tab | What it shows | Code |
| --- | --- | --- |
| App Info | App name, version, build, bundle ID, platform, device, table. Ditto: SDK version, mode, sync active, Data Streams, transports, peer key, remote peers. **Ditto log level** button (Error / Warning / Info / Debug / Verbose; saved and applied before Ditto opens at the next launch). Files: the Ditto store + log directory (`absolutePersistenceDirectory`), the RTT CSV. **GENERATE SUPPORT BUNDLE** | `AppInfoPane`, `DittoLog.setLevel` |
| Peers | Edge Studio's "Peers" cards (`ConnectedPeersView`), one per peer connected to this device right now (at least one live transport link in presence), plus a LOCAL PEER card. Peers reached only through others, and old `system:data_sync_info` rows of peers that left, get no card. Card colors are Edge Studio's per-transport gradients (dominant link: WebSocket > LAN > P2P Wi-Fi > Multicast > Bluetooth), drawn inside the pixel `hero_card_frame`, with Pixelify text. Pixel art: hero portrait (players in a lobby or game), else the raid icon (host), class icon, or presence icon; each active connection shows its pixel radio icon. Rows: name, device/class, OS, session status, peer key (double-click copies on the Mac), Ditto SDK, peer/identity metadata (collapsible), active connections, synced commit, last update. Sync rows refresh every 2 s while the tab is open. No distance: Swift 5.2.0's `DittoConnection` doesn't expose one | `PeersPane`, `PeerListModel` (`Diagnostics/PeersPane.swift`), `MeshSyncStatus.fetchAll` |
| Ditto Logs | Terminal view of Ditto's own log lines at the chosen level, captured with `DittoLogger.setCustomLogCallback`. Filter, follow / pause, copy all, clear. Keeps the last 3000 lines | `LogTerminal`, `DittoLog.buffer` (`LogStore.swift`) |
| App Logs | The same terminal for the app's own log (every `AppLog.log(...)`; these are the `[RuneRaid] …` console lines) | `LogTerminal`, `AppLog.buffer` |

**Support bundle** (`SupportBundle.make`, Ditto 5.2+). It runs `EXECUTE FUNCTION system_request_support_bundle()`, then fetches the returned `file` attachment (a tar with Ditto's logs, metadata and config snapshot). It puts the tar next to `app-log.txt` and `app-info.txt`, zips the folder with the system archiver (`NSFileCoordinator .forUploading`), and opens a save dialog (`.fileExporter`) so the person picks where `RuneRaid-Support-<date>.zip` goes. Ditto allows 3 bundles per 10 minutes by default. A bundle can contain peer keys and file paths. On the Mac this needs the `com.apple.security.files.user-selected.read-write` entitlement. See SF-015.

### Raid scene states

`RaidScene.render()` sets the center label:

| Label | When |
| --- | --- |
| `JOIN WITH CODE ABCD` | No room yet, nobody seated |
| `READY · PRESS START` | No room yet, someone seated |
| (empty) | A room is being fought |
| `ROOM CLEARED!` | All monsters dead; the next room starts 3 s later by itself |
| `PARTY DOWN…` | Every hero is knocked down (they get back up; there is no game over) |

Also on the scene: "ROOM n · TREASURE/ELITE", "SCORE n  COMBOS n", glowing weakness, frost, POISONED / MARKED, elite ★, hero tags (SHIELD, DODGE, TAUNT, GUARD, DOWN), monster lunges, BLOCK / DODGE / damage numbers, heals ("+n PERFECT"), BACK UP, combo banners (SHATTER!, STEAM BURST!, TOXIC FLARE!, JUDGMENT!), loot flasks with "TAP ON YOUR PHONE", "NO KNOCKDOWNS +200".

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

### Which screen shows

Both platforms pick the body with the same rule (`PlayerView.body`, `PlayerScreen`):

1. Mode is ARENA → Arena screens (`ArenaView` / `ArenaScreen`).
2. Connected to the host and a room is known (monsters in State, or a `PhaseChange` arrived) → **Battle**.
3. Connected and `Phase.connected` → **Lobby**.
4. Otherwise → **Main screen** (join panel and hero shelf).

"Connected" means the host's `rr_ctrl` stream is open in the hub (`openTopics.contains(.ctrl)`).

### Header (every screen)

"RUNE RAID", the ping (in a room or Arena match only), LEAVE (lobby only), the mesh-graph icon and the cog. Code: `PlayerView.header`; Android `PlayerScreen`'s top row.

- **Cog** → network sheet: Wi-Fi / P2P Wi-Fi / Bluetooth toggles and the connection card. `NetworkSheet` (`RRNet/NetworkSheet.swift`), `NetworkSheetContent` (`android/app/.../NetworkSheet.kt`). Details: [03-networking.md](03-networking.md).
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

After `Welcome`, before the host starts. "LOBBY · TABLE ABCD", "Waiting for the host to start…", "ADVENTURERS · n" with one framed card per seated hero (YOU on yours; compact cards at 4), and "YOUR CONNECTION TO THE HOST": big ping, link type, a 60-second ping graph with a dashed 100 ms line, median / worst / jitter / messages per second. The hero shelf is gone: the hero is locked once joined. LEAVE in the header disconnects (`TableClient.leave`).

Hero names come from presence metadata: the host puts each player's name in `HeroState.name`.

Code: `LobbyView`, `LobbyHeroCard`, `ConnectionPanel` (`RRNet/LobbyView.swift`); `LobbyScreen`, `LobbyHeroCard`, `ConnectionPanel` (`MainActivity.kt`).

### Raid battle

Code: `PlayerView.battle(size:)`, `MonsterList`, `MonsterTile`, `PartyStrip`, `HeroCard`, `HPBarView`, `PowerBarView`, `CardView`, `CatchOverlay` (`PlayerView.swift`); `Battle`, `MonsterTile`, `PartyStrip`, `HeroCard`, `HeroHp`, `PowerBar`, `CastableCard`, `CatchOverlay` (`MainActivity.kt`).

Top to bottom:

1. **"ROOM n · TREASURE/ELITE"** (elite in warning color) and **"SCORE n"**.
2. **Monster list**: one tile per monster with art, HP %, the glowing weakness (word + icon, color is never the only cue), FROZEN / POISONED / MARKED, DEFEATED, "no weakness showing". "ROOM CLEARED" when all are dead. Tap a tile to aim the selected attack at it.
3. **Party strip**: every hero as a small framed card (portrait, name, class, HP, status). Tap one to play the selected support card on them.
4. **Loot**: in Treasure rooms, a "GRAB <POTION>" button per unclaimed item (`TableClient.claimLoot`). First tap the host receives wins.
5. **Feedback lines**: the last `CastResult` ("Frost Lance 36 · WEAKNESS ×3 · SHATTER!", "not enough power", "pick a teammate", "nobody is knocked down"), heals ("Healed +30 · PERFECT"), loot awards, and the last `Hurt` ("Hit! -8", "Blocked!", "Dodged!", "P1 took the hit for you", "Knocked down!"). Hits buzz on iPhone (`Haptics.hit`).
6. **Your HP** bar, with the knockdown countdown.
7. **Power bar**: class name and color (Action orange, Mana blue, Holy Light gold), refilled locally between States.
8. **Hint** ("Drag a card up to cast · or tap a card, then its target", or "<card>: tap <target hint>") and **"Cast on me"** for self / ally-or-self cards.
9. **Hand**: 4 cards with cost, element color and the `CardText.summary` line. Unaffordable cards are dimmed; a card whose element matches a glowing weakness is outlined in that color; physical cards get an ice outline while a monster is frozen (Shatter hint). While knocked down, the hand is dimmed and disabled.

**Casting** (`PlayerView.release`, Android `release`):

- **Drag up** past 90 pt/dp, or **flick up**: attacks go to the living monster under the finger's x position (`targetsAll` cards hit all); ally cards go to the only eligible teammate, or else select the card so you tap one; self cards just go. While dragging, `Aim` messages at ~15 Hz move a reticle on the host.
- **Tap a card, then a target** (monster tile, hero card, or "Cast on me"). Tapping Revive with nobody down shows "Revive: nobody is knocked down right now".
- Accessibility: each card has a "Cast" action.

**Heal catch overlay** (`CatchOverlay`): covers the hand when a `CatchPrompt` arrives. "HEAL INCOMING FROM P2", a marker running across a bar over `windowMs` (1.5 s), a gold zone at 50–70 %, and "TAP OR SWIPE UP · MISS 15% · CATCH 30% · PERFECT 45%". Tap or swipe sends `CatchResult` with accuracy `1 − |progress − 0.6| / 0.5`; reaching the end sends a miss. (Apple needs an upward swipe; Android accepts any drag.)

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

## Player phase diagrams

`TableClient.Phase` (same cases on both platforms: Swift `idle / lookingUp / connecting / connected`, Kotlin `Idle / LookingUp / Connecting / Connected`). Lobby and Battle are not phases; they are chosen from `connected` plus whether a room is known.

```mermaid
stateDiagram-v2
    [*] --> idle
    idle --> lookingUp: join() with a 4-letter code
    lookingUp --> connecting: tables doc with joinCode, status open (newest updatedAt wins)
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
| Host starts on the first Hello | `RR_AUTOSTART=1` | — |
| Play by itself | `RR_AUTOPLAY=1` (`TableClient.autoPlayTick`, `ArenaClient.autoPlayTick`) | `--ez autoPlay true` |
| Arena at launch | `RR_ARENA=create\|join` | `--es arena create\|join` |
| Open the mesh graph at launch | `RR_MESH=1` | — |

## Differences from the design (screens and flow)

| 01-game-design.md | Today |
| --- | --- |
| Lobby: type a name, pick portrait and class, reroll a team name, everyone taps Ready, 5-second countdown | Heroes are made before joining (spellbook) and locked once joined. No team name, no Ready, no countdown: the host presses "Start room". |
| Join code and QR on the host | Code only. |
| Door vote, boss, results screens | Not built. Rooms loop: normal → treasure → elite. |
| Drag a card onto a target and flick up | Drag up anywhere; the target is the monster under the finger's x position. Tap-to-target works as designed. |
| Catch a heal: swipe within 1.5 s | Tap or swipe on a timing bar; the gold zone gives "perfect". |
| Arena 1v1 and 2v2, items, stuns, leaderboard tab | 1v1 only; none of the rest. |
| Arena opponent cards on the leaderboard / results | Results screen shows only VICTORY / DEFEAT / DRAW and HP. |

Leftovers: both platforms still have an unused `ClassPortraitPicker` (`ArenaView.swift`, `MainActivity.kt`) from before heroes existed. The host title still says "PHASE 4".
