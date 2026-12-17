# 08 — Mesh graph (presence viewer)

The mesh graph shows every Ditto peer in range, who is connected to whom, and over which transport. It's a port of **Ditto Edge Studio's presence viewer** (`ditto-edge-studio/SwiftUI/EdgeStudio/Components/PresenceViewer` and `…/android/…/ui/mainstudio/presence`), restyled for the game and always showing the **full mesh** (Edge Studio's "direct connected only" mode was left out on purpose).

## Where it opens

| App | Entry | Presentation |
| --- | --- | --- |
| Player (iPhone, Mac) | PRESENCE VIEWER on the Main screen (`MainMenuView`, art `presence`); `RR_MESH=1` opens it at launch | `meshGraphCover`: `fullScreenCover` on iOS; on macOS an overlay filling the window below the title bar and toolbar (`MeshGraphOverlay` takes keyboard focus so Escape works) |
| Host (iPad, Mac) | Graph icon top right of the main view (`HostMainView` in `HostLobbyView.swift`) | same |
| Player (Android) | PRESENCE VIEWER on the Main screen (`MainMenuScreen.kt`), screen `PresenceScreen` | full screen, back button |
| Player (Android Cocos) | PRESENCE VIEWER on Main, mesh shortcut in a seated Raid, Settings or the `--ez mesh true` launch extra | Full-screen Cocos graph with an Android search keyboard. Back dismisses peer details, clears search, exits focus and then returns to the originating screen. |

Every version is left with the standard back button, top left: a gold chevron and the place it returns to ("‹ MENU", "‹ RAID", "‹ LOBBY", on the Cocos player "‹ SETTINGS" when opened from SETTINGS; guide 06, "One back button"); Escape and VoiceOver's escape close an open card or the search first. There is no CLOSE button. Test switch: `RR_MESH=1` (Apple) opens it at launch.

The Cocos player subscribes to `DittoService.meshSnapshots()` while the viewer is foregrounded.
`CocosMeshScreen.kt` uses the Android core graph model, focus planner, search and radial layout.
`MeshPage.cpp` renders the nodes and links, animates peer arrival and departure, and handles
drag, pan, pinch, zoom, search and the scrollable detail card. It draws like the Apple viewer's
`MeshNode` / `MeshLine`: parallel transports shift both ends sideways (`CocosMeshScreen.parallelOffset`,
±10 for two), each link is a quadratic curve 2 wide with round-capped dashes. Shapes go through
`SmoothInk.h`, a `DrawNode` that adds a one-pixel alpha fringe to every edge, because Cocos2d-x 4's
`DrawNode` has no anti-aliasing (its shader's smoothstep is commented out) and its circles and
curves are one-pixel GL lines. Peer names and pills are redrawn for the zoom they're seen at
once a zoom settles, and the chrome's labels are snapped to whole pixels, so text stays sharp.

## How peers are drawn

What a node looks like comes from that peer's **presence metadata** (set by `DittoBootstrap.applyPlayerMetadata` on Apple and `DittoService.applyPlayerMetadata` on Android):

| Peer | Metadata | Node |
| --- | --- | --- |
| Player in a lobby or game | `{name, class, portrait, code, at: "lobby" \| "raid" \| "arena"}` | Hero portrait in a frame (border = portrait color) + name. Local peer: gold frame and a **YOU** tag |
| Player on the menu | `{name?, class?, portrait?, code, at: "menu"}` | Edge-Studio pill with the device code: `#K7Q2` (local: blue pill `ME · #K7Q2`; remote: green) |
| Host | `{role: "host", code, table}` | Gold pill `HOST · ABCD` (the join code) |
| Ditto Cloud | (synthetic, only if this device has a server link) | Purple pill, purple cloud line |
| Peer with no metadata | — | Pill with the device name |

- **Device code** (`DeviceCode.current` in `Characters.swift`; `DittoService.deviceCode` on Android): 4 random characters from `ABCDEFGHJKMNPQRSTUVWXYZ23456789`, made once per install (`UserDefaults` / SharedPreferences `runeraid`, key `deviceCode`). Shown on the Main screen as `DEVICE CODE · #K7Q2` while the player is on the menu.
- **`at` (place)**: computed by the player screen (`PlayerView.presencePlace`, `MainActivity`) and pushed with `setPlace`, which re-publishes metadata only when it changes. `lobby` = joined a Raid table, no room yet; `raid` = in a room; `arena` = Arena past its match list; `menu` = everything else.
- Metadata changes reach peers that are already connected (SF-012), so a graph that's open updates live (a hero turns back into a code pill when that player leaves the lobby).
- `name` is always sent once a hero exists, because hosts read it for player names. Before any hero exists, only `{code, at}` is sent.

## Lines (connections)

Colors are Edge Studio's. **Every transport also has its own line shape**, so the graph and legend read without colour (accessibility). Both apps draw them 2 wide with round caps; in a pattern a 0 is a round dot, and the caps eat 2 of every gap, so every gap is at least 5. One source per platform: Apple `MeshColors.dash` (`MeshLineStyleTests`), Kotlin `ConnectionStyles.kt` (`PresenceGraphTest.connectionStylesMatchTheAppleViewer`); keep them equal.

| Transport | Color | Shape | Pattern |
| --- | --- | --- | --- |
| LAN (access point) | green | solid | none |
| Bluetooth | blue | dotted | `[0, 6]` |
| P2P Wi-Fi (AWDL / Wi-Fi Aware) | crimson | dashed | `[10, 7]` |
| WebSocket | orange | dash-dot | `[12, 6, 0, 6]` |
| Multicast | yellow | dash-dot-dot | `[12, 6, 0, 5, 0, 6]` |
| Cloud | purple | long dash + circles along the line | `[20, 8]` |
| Other | grey | short dash | `[4, 6]` |

Edges come from the local peer's **and** every remote peer's `connections`, deduplicated by (sorted peer pair, transport) — some transports are only advertised by one side. Several transports between one pair are fanned out side by side; peer-to-peer chords that don't touch the local peer bow outward so they don't cut through the cluster. Peers in no edge at all (discovered, no session yet) aren't drawn.

## Features (all carried over from Edge Studio unless noted)

- **Layout:** BFS rings from the local peer, expanded packing (radius × 1.75, balanced rings by capacity), ring-1 ordering so connected neighbours sit side by side. Apple: `MeshLayoutEngine` (bigger base radius than Edge Studio, for portrait nodes). Android: `PresenceGraphLayout.kt`, the same algorithm with the Apple numbers (base radius 150, ring step 120, node 80, spacing 24, expanded footprint 130); `PresenceGraphTest.ringsAreSizedLikeTheAppleViewer` pins them. Link colours and dashes (`ConnectionStyles.kt`) are Apple's `MeshColors` too (`connectionStylesMatchTheAppleViewer`).
- **Camera:** drag the canvas to pan; drag a node to move it; pinch, scroll wheel / two-finger scroll (Mac) and the − / + buttons zoom (25 %–200 %, readout in %). Reset re-centres and re-lays out.
- **Auto-fit** (added): the camera keeps the whole mesh in view as peers come and go, until the user zooms or pans; Reset turns it back on.
- **Focus mode:** tap a remote peer → it moves to the centre with its direct neighbours on one orbit; the rest dims to backdrop. Banner `FOCUSED ON <name>` with ✕. Tap empty canvas or ✕ to leave.
- **Detail card:** in focus, tap any peer. Shows device code, hero + class, where they are, device name, peer key, OS, Ditto SDK, cloud link, compatible, peer / identity metadata key counts, and sync rows for directly connected peers (`Synced to commit`, `Last update`) from `SELECT * FROM system:data_sync_info`. "FOCUS THIS PEER" refocuses. Tapping your own node opens your card (added).
- **Search:** matches hero name, `#code` (with or without `#`), device name and peer key; non-matches dim; picking a result focuses it; Return focuses the first hit. The magnifying glass is a button that does the same. On the **host** only, `adam_fish` + the search icon (or Return) in the lobby is the secret entry to Ditto Office: the viewer closes (`MeshGraphView(onSecretSearch:)`, wired by `HostLobbyView` to `TableHost.secretSearch`; see 05-game-rules, "Ditto Office"). Phones pass no handler.
- **Background motes** (Apple; Edge Studio's floating squares in the game's purple/gold), toggle with ✦; they freeze after 3 s idle. **Eye** toggle hides the legend and zoom cluster.
- **Throttle:** presence updates are coalesced to one scene update per 250 ms.
- **Keys (Mac):** Escape closes the card, then clears the search, then leaves focus, then closes the screen.

## Code map

| Piece | Apple (`apple/Packages/RRNet/Sources/RRNet/MeshGraph/`) | Android |
| --- | --- | --- |
| Peer snapshot, edges, search, focus math, layout | `MeshGraphModel.swift` (`MeshPeer`, `MeshEdges`, `MeshSearch`, `MeshFocusPlanner`, `MeshLayoutEngine`) | `net/MeshPresence.kt` (snapshots + sync rows), `presence/PresenceGraphState.kt`, `PresenceGraphLayout.kt`, `PresencePeerSearch.kt` |
| Drawing | SpriteKit: `MeshGraphScene.swift`, nodes/lines/background in `MeshGraphNodes.swift` | Compose `Canvas`: `PresenceGraphView.kt`, `PresenceGraphRenderer.kt`, `ConnectionStyles.kt` |
| Screen state | `MeshGraphViewModel.swift` (presence observer, throttle, search, focus, card, `data_sync_info`) | `PresenceScreen.kt` |
| UI chrome | `MeshGraphView.swift` (`MeshGraphView`, `MeshGraphButton`, `MeshLegend`, `MeshSearchResults`, `MeshPeerCard`) | `PresenceUi.kt`, `PeerDetailCard.kt`, `PeerCardPlacement.kt` |
| Metadata publishing | `DittoBootstrap.setPlayer / setPlace / setHost`, `PlayerMetadata`, `PresencePlace`, `DeviceCode` | `DittoService.setPlayer / setPlace`, `PlayerMetadata` + `Place` |

## Gotchas

- **Swift:** presence callbacks arrive on an SDK thread. `MeshGraphViewModel.start` copies each `DittoPeer` into a Sendable `MeshPeer` inside the callback, then hops to the main actor (swift-sdk skill, presence.md). It also draws `ditto.presence.graph` once before observing, so the screen isn't empty.
- **Swift:** the view takes Ditto lazily (`MeshGraphView(ditto: bootstrap.ditto)` is an autoclosure) and waits for it, because the graph can be opened before Ditto has started.
- **Android (SF-014):** a second collector of `presence.observe()` got no first graph for 7–14 s+, so `MeshPresence.snapshots()` seeds the flow with `ditto.presence.graph` (`.onStart { emit(...) }`).
- **`system:data_sync_info`** has rows only for directly connected peers. `last_update_received_time` may be seconds or milliseconds (the Kotlin skill's example is seconds, Edge Studio treats it as ms); both apps accept either. The Swift skill doesn't cover this query (SF-013).
- **Numbers from metadata:** read `portrait` as `NSNumber` (Swift) — CBOR picks integer widths by value.
- **Mac trackpad:** `scrollWheel` ignores events with no vertical delta and zooms by `exp(scrollingDeltaY × 0.01)`; `magnify` divides the scale by `1 + magnification`. Both set the camera scale directly — animating per event made it jerky and an early version zoomed in on every gesture.
- Keep the two platforms in step: the metadata keys and `at` values are a contract between Swift and Kotlin peers.
