# 07 — Platform map (SwiftUI ↔ Cocos2d-x)

Use the SwiftUI player as the reference for Android screen and animation changes. Apple view files are under `apple/Packages/RRNet/Sources/RRNet/`, with formatting and layout rules in the sibling `RRFormat/` directory.

On Android, **net** is the production Ditto client in `android/net/`. **Core** is the Android model and presentation logic in `android/core/`. The Cocos player lives in `android-cocos/app/`: renderer files are under `src/main/cpp/`, and the Kotlin code that supplies screen state and dispatches actions is under `src/main/kotlin/com/ditto/runeraid/cocos/`. The production networking flavor is `kotlinDitto`. The Compose reference used for comparisons is available at commit `2158818`.

## Networking and data

| Concern | Apple | Android | Must match? |
| --- | --- | --- | --- |
| Ditto open, license, transports at start, peer metadata | `DittoBootstrap.swift` (`DittoBootstrap`, `DittoStatus`), `DittoSettings.swift` | net `DittoService.kt` (`DittoService`, `DittoStatus`); `PocNetworkingLauncher.kt` in the `kotlinDitto` source set reads the generated build settings | Same mode (small peers) on every device at a table |
| Data Streams wrapper | `StreamHub.swift` | net `StreamHub.kt` | **Yes** — behave the same (AGENTS.md) |
| Raid client (find table, Hello, state) | `TableClient.swift` | net `TableClient.kt` | Yes |
| Raid host | `TableHost.swift` | — (no Android host) | — |
| Arena (matches doc, duel streams) | `ArenaClient.swift` | net `ArenaClient.kt` | Yes |
| Transport modes / sets | `Transports.swift` (`TransportMode`, `TransportSet`, `TransportDefaults`) | core `TransportMode.kt` | Yes (the `SetTransports` message is shared) |
| RTT CSV log | `RttLog.swift` | core `RttLog.kt` | Same columns |
| Heroes, metadata keys, device code, place | `Characters.swift` (`PlayerMetadata`, `PresencePlace`, `DeviceCode`, `CharacterRoster`) | core `Characters.kt` (`PlayerMetadata`, `Place`, `CharacterRoster`) + `DittoService.deviceCode` | **Yes** — metadata is a cross-platform contract |
| Mesh graph data | `MeshGraph/MeshGraphModel.swift`, `MeshGraphViewModel.swift` | net `MeshPresence.kt`, core `PresenceGraphState.kt` | Same rules for nodes and edges |
| Messages | `apple/Packages/RRProto` (generated at build) | `shared/proto` (Wire, generated; re-exported by `android/proto`) | Generated from the same `.proto` |
| Rules | `RRShared.framework` via adapters in the app targets | `:shared` directly | One Kotlin source |

## Screens

| Screen | Apple | Android (app) |
| --- | --- | --- |
| Player root (lobby header, routing) | `PlayerView.swift` (`PlayerView`) | `PlayerNavigation.kt` routes the player. `PlayerPage.cpp` draws menu and lobby pages |
| Main screen (buttons, backdrop) | `MainMenuView.swift` (`MainMenuView`, `MainMenuBackground`) | `PlayerPage.cpp` |
| Main screen rules (buttons, which top screen shows, the way back) | `RRFormat/MainMenu.swift` | core `MainMenu.kt` |
| Raid join screen (host card: CODE + JOIN) | `PlayerView.joinPanel`, `hostCard` | `PlayerPage.cpp` (`raidJoin`), `PlayerNavigation.kt` |
| Hero shelf, spellbook (create/edit hero) | `CharacterViews.swift` (`HeroShelf`, `SpellbookView`, `PixelButton`, `ClassEmblem`) | `PlayerPage.cpp` and `PlayerNavigation.kt` |
| Raid lobby | `LobbyView.swift` (`LobbyView`, `LobbyHeroCard`, `ConnectionPanel`) | `CocosRaidScreen.kt` and `RaidPage.cpp` for the seated party |
| Battle | `PlayerView.battle`, `messageCard`, `HealCatchRow`, `MonsterTile`, `PartyStrip`, `HeroCard`, `PowerBarView` | `CocosRaidScreen.kt` supplies state, `RaidPage.cpp` draws the fight and handles touches, and `CocosRaidActions.kt` dispatches actions |
| Fight pieces (cards, frames, You card, room background) | `FightViews.swift` (`FightBackground`, `KindFrame`, `MessageFrame`, `PlayingCard`, `RoomBackdropView`, `YouCard`) | `RaidPage.cpp`, `PlayingCard.cpp`, `RaidMessagePanel.cpp`, `RaidMonsterSprite.cpp`, `RaidBadges.cpp` |
| Fight choices (order, card kind, drops, arming, hint) | RRFormat `FightLayout.swift`, `FightScreen.swift` | core `FightLayout.kt`, `FightScreen.kt`, `HoldHandoff.kt` |
| Arena | `ArenaView.swift` (`ArenaView`, `ArenaDuelView`, `ClassPortraitPicker`), `ArenaViews.swift` (`ArenaBackground`, `ArenaArtView`, `ArenaMessageCard`, `OpponentCardFace`, `ArenaPartyArea`, `ArenaPartyMember`); `MessageCardShell` in `FightViews.swift`; sizes RRFormat `ArenaStage.swift` (`ArenaDuelLayout`, `ArenaFeedback`) | `PlayerPage.cpp` for the lobby, `CocosArenaPresentation.kt` and `ArenaShellScene.cpp` for the duel, and core `ArenaStage.kt` and `ArenaMock.kt` |
| System Configuration (cog) | `SystemConfigView.swift` (`PlayerConfigSheet`, `HostConfigSheet`), `NetworkSheet.swift` (`CogButton`, `TransportToggles`) | `SettingsSheet.cpp` and `PlayerNavigation.kt` |
| Settings model (saved settings, launch switches, CLEAR PLAYERS) | `RRFormat/DeviceSettings.swift` (`SettingsStore`, `HostSettings`, `PhoneSettings`, `PlayerReset`, `ClaimCodeHistory`); bot mode `BotSettings` (`BotEngine.swift`) | core `DeviceSettings.kt` and `LaunchExtras.kt` for Android intent extras |
| Mesh graph | `MeshGraph/MeshGraphView.swift` (`MeshGraphButton`, `MeshGraphView`) | `CocosMeshScreen.kt` and `MeshPage.cpp` |
| Leaderboards and prize codes | `StatsViews.swift`, `ClaimViews.swift` (host scanner and lookup) | `PlayerPage.cpp` draws rankings and My Codes. `CocosPrizeHistory.kt` supplies prize data |
| Host screen | `HostLobbyView.swift` (split view: main view, detail view, System Configuration) + `RaidScene.swift` (SpriteKit) + `Diagnostics/` (inspector, logs, support bundle) | — |
| Shared bits | `DemoViews.swift` (`RttSparkline`, `PeerCard`, `LinkNames`), `Palette.swift`, `PixelFont.swift`, `RaidModel.swift` (`Portraits`, `UIArt`, `FramePanel`) | `RttGraph.h`, `RoundedPanel.h`, `Portraits.kt` |

## Look and feel

| | Apple | Android |
| --- | --- | --- |
| Font | Pixelify Sans, `Font.px(.caption, .bold)` / `.px(size:)` (`PixelFont.swift`); SpriteKit labels use `PixelFont.name(...)` | Pixelify Sans from `android/player-resources/res/font/`, packaged for the native renderer |
| Colors | `Palette` (`background`, `panel`, `gold`, `text`, `muted`, `warn`, `ok`, `slots`) | Renderer colors in `PlayerPage.cpp`, `RaidPage.cpp`, and `ArenaShellScene.cpp` |
| Art | `Resources/{Portraits,Monsters,Backgrounds,UI,Icons,Fonts}` loaded by `Portraits`, `UIArt.icon`, `FramePanel` | `assets/{portraits,monsters,backgrounds,ui,icons}`, `Portraits.kt` |

Both get their art from `tools/art/install_art.py`; never copy art by hand. See [02-tools-testing-and-art.md](02-tools-testing-and-art.md).

## Parity checklist for a change

1. Did you change a message? Edit only `messages.proto`, regenerate fixtures, rebuild both ([04-messages.md](04-messages.md)).
2. Did you change StreamHub, TableClient or ArenaClient behaviour? Make the same change in the twin.
3. Did you change presence metadata keys or values? Update `PlayerMetadata` on both platforms and both mesh graphs ([08-mesh-graph.md](08-mesh-graph.md)).
4. Did you add a player screen or control? Add it to the corresponding RRNet view and Cocos page, in the pixel font.
5. Run `tools/build-all.sh`; everything must PASS.
