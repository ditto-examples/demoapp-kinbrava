# 07 — Platform map (Swift ↔ Kotlin)

The Apple apps and the Android app implement the same player features separately. When you change one, change its twin. Paths: Apple files are in `apple/Packages/RRNet/Sources/RRNet/` unless shown; Android files in `android/net/src/main/kotlin/com/ditto/runeraid/net/` (**net**) or `android/app/src/main/kotlin/com/ditto/runeraid/android/` (**app**).

## Networking and data

| Concern | Apple | Android | Must match? |
| --- | --- | --- | --- |
| Ditto open, license, transports at start, peer metadata | `DittoBootstrap.swift` (`DittoBootstrap`, `DittoStatus`), `DittoSettings.swift` | net `DittoService.kt` (`DittoService`, `DittoStatus`); config from `ditto.properties` via `RuneRaidApp.kt` | Same mode (small peers) on every device at a table |
| Data Streams wrapper | `StreamHub.swift` | net `StreamHub.kt` | **Yes** — behave the same (AGENTS.md) |
| Raid client (find table, Hello, state) | `TableClient.swift` | net `TableClient.kt` | Yes |
| Raid host | `TableHost.swift` | — (no Android host) | — |
| Arena (matches doc, duel streams) | `ArenaClient.swift` | net `ArenaClient.kt` | Yes |
| Transport modes / sets | `Transports.swift` (`TransportMode`, `TransportSet`, `TransportDefaults`) | net `TransportMode.kt` | Yes (the `SetTransports` message is shared) |
| RTT CSV log | `RttLog.swift` | net `RttLog.kt` | Same columns |
| Heroes, metadata keys, device code, place | `Characters.swift` (`PlayerMetadata`, `PresencePlace`, `DeviceCode`, `CharacterRoster`) | net `Characters.kt` (`PlayerMetadata`, `Place`, `CharacterRoster`) + `DittoService.deviceCode` | **Yes** — metadata is a cross-platform contract |
| Mesh graph data | `MeshGraph/MeshGraphModel.swift`, `MeshGraphViewModel.swift` | net `MeshPresence.kt`, app `presence/PresenceGraphState.kt` | Same rules for nodes and edges |
| Messages | `apple/Packages/RRProto` (generated at build) | `shared/proto` (Wire, generated; re-exported by `android/proto`) | Generated from the same `.proto` |
| Rules | `RRShared.framework` via adapters in the app targets | `:shared` directly | One Kotlin source |

## Screens

| Screen | Apple | Android (app) |
| --- | --- | --- |
| Player root (lobby header, routing) | `PlayerView.swift` (`PlayerView`) | `MainActivity.kt` `PlayerScreen` |
| Main screen (buttons, backdrop) | `MainMenuView.swift` (`MainMenuView`, `MainMenuBackground`) | `MainMenuScreen.kt` (`MainMenuScreen`, `MainMenuBackground`) |
| Main screen rules (buttons, which top screen shows, the way back) | `RRFormat/MainMenu.swift` | `android/net/.../MainMenu.kt` |
| Raid join screen (host card: CODE + JOIN) | `PlayerView.joinPanel`, `hostCard` | `JoinCode` |
| Hero shelf, spellbook (create/edit hero) | `CharacterViews.swift` (`HeroShelf`, `SpellbookView`, `PixelButton`, `ClassEmblem`) | `CharacterScreens.kt` (`HeroShelf`, `SpellbookScreen`, `PixelButton`, `ClassEmblem`) |
| Raid lobby | `LobbyView.swift` (`LobbyView`, `LobbyHeroCard`, `ConnectionPanel`) | `LobbyScreen`, `LobbyHeroCard`, `ConnectionPanel` |
| Battle | `PlayerView.battle`, `messageCard`, `HealCatchRow`, `MonsterTile`, `PartyStrip`, `HeroCard`, `PowerBarView` | `Battle` (`MessageCard`), `HealCatchRow`, `MonsterTile`, `PartyStrip`, `HeroCard`, `CastableCard` |
| Fight pieces (cards, frames, You card, room background) | `FightViews.swift` (`FightBackground`, `KindFrame`, `MessageFrame`, `PlayingCard`, `RoomBackdropView`, `YouCard`) | `FightViews.kt` (`FightBackgroundBrush`, `FightBackground`, `ArenaBackgroundColor`, `KindFrame`, `MessageFrame`, `PlayingCardFace`, `RoomBackgrounds`, `RoomBackdropView`, `SoftHalo`) |
| Fight choices (order, card kind, drops, arming, hint) | RRFormat `FightLayout.swift`, `FightScreen.swift` | android/net `FightLayout.kt`, `FightScreen.kt`, `HoldHandoff.kt` (Android only) |
| Arena | `ArenaView.swift` (`ArenaView`, `ArenaDuelView`, `ClassPortraitPicker`), `ArenaViews.swift` (`ArenaBackground`, `ArenaArtView`, `ArenaMessageCard`, `OpponentCardFace`, `ArenaPartyArea`, `ArenaPartyMember`); `MessageCardShell` in `FightViews.swift`; sizes RRFormat `ArenaStage.swift` (`ArenaDuelLayout`, `ArenaFeedback`) | `ArenaScreen`, `ArenaLobby`, `ArenaWaiting`, `ArenaMessageCard`, `OpponentCard`, `OpponentCardFace`, `ArenaDuel`, `HpBar` (`MainActivity.kt`); `ArenaStageBackdrop`, `ArenaPartyArea` (`ArenaViews.kt`); `MessageCardShell` (`FightViews.kt`); `ArenaDuelLayout`, `ArenaFeedback`, `ArenaMock` (android/net) |
| System Configuration (cog) | `SystemConfigView.swift` (`PlayerConfigSheet`, `HostConfigSheet`), `NetworkSheet.swift` (`CogButton`, `TransportToggles`) | `SystemConfig.kt` (`SystemConfigContent`), `NetworkSheet.kt` (`CogButton`, `TransportToggles`) |
| Settings model (saved settings, launch switches, CLEAR PLAYERS) | `RRFormat/DeviceSettings.swift` (`SettingsStore`, `HostSettings`, `PhoneSettings`, `PlayerReset`, `ClaimCodeHistory`); bot mode `BotSettings` (`BotEngine.swift`) | `android/net/.../DeviceSettings.kt` (`PhoneSettingsStore`, `BotModeStore`, `PlayerReset`, `ClaimCodeHistory`) |
| Mesh graph | `MeshGraph/MeshGraphView.swift` (`MeshGraphButton`, `MeshGraphView`) | `NetworkSheet.kt` `PresenceButton`, `presence/PresenceScreen.kt` |
| Host screen | `HostLobbyView.swift` (split view: main view, detail view, System Configuration) + `RaidScene.swift` (SpriteKit) + `Diagnostics/` (inspector, logs, support bundle) | — |
| Shared bits | `DemoViews.swift` (`RttSparkline`, `PeerCard`, `LinkNames`), `Palette.swift`, `PixelFont.swift`, `RaidModel.swift` (`Portraits`, `UIArt`, `FramePanel`) | `TransportPicker`, `RttSparkline`, `HostCard`, `EventLog`, `FramePanel` in `MainActivity.kt`; `Portraits.kt` |

## Look and feel

| | Apple | Android |
| --- | --- | --- |
| Font | Pixelify Sans, `Font.px(.caption, .bold)` / `.px(size:)` (`PixelFont.swift`); SpriteKit labels use `PixelFont.name(...)` | Pixelify Sans in `res/font`, app typography in `MainActivity.kt` |
| Colors | `Palette` (`background`, `panel`, `gold`, `text`, `muted`, `warn`, `ok`, `slots`) | Equivalent constants in `MainActivity.kt` |
| Art | `Resources/{Portraits,Monsters,Backgrounds,UI,Icons,Fonts}` loaded by `Portraits`, `UIArt.icon`, `FramePanel` | `assets/{portraits,monsters,backgrounds,ui,icons}`, `Portraits.kt` |

Both get their art from `tools/art/install_art.py`; never copy art by hand. See [02-tools-testing-and-art.md](02-tools-testing-and-art.md).

## Parity checklist for a change

1. Did you change a message? Edit only `messages.proto`, regenerate fixtures, rebuild both ([04-messages.md](04-messages.md)).
2. Did you change StreamHub, TableClient or ArenaClient behaviour? Make the same change in the twin.
3. Did you change presence metadata keys or values? Update `PlayerMetadata` on both platforms and both mesh graphs ([08-mesh-graph.md](08-mesh-graph.md)).
4. Did you add a player screen or control? Add it to both `PlayerView`/RRNet and `MainActivity`/Compose, in the pixel font.
5. Run `tools/build-all.sh`; everything must PASS.
