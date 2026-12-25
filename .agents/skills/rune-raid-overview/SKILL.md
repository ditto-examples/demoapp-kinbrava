---
name: rune-raid-overview
description: >
  Start here for any work in the Rune Raid repo (Ditto Data Streams demo game: SwiftUI/SpriteKit
  host and player apps, Cocos2d-x Android player, MonoGame desktop app, shared C++ rules, protobuf
  stream messages). Explains how the apps fit together, where each kind of change goes, the
  one-source-of-truth rules, Swift/Kotlin parity, and which other rune-raid-* skill to load next
  (networking, game rules, build and test, mesh graph). Use before changing code, docs or art here.
---

# Rune Raid — orientation

Rune Raid is a pixel-art co-op card battler built to show off **Ditto Data Streams** (Ditto 5.4.0-preview.1).
Read `AGENTS.md` (rules), then `docs/STATUS.md` (what's done, what's next), then the guide:
[docs/guide/00-architecture.md](../../../docs/guide/00-architecture.md).

## The apps

| App | Where | Role |
| --- | --- | --- |
| RuneRaidHost | iPad, Mac (`apple/RuneRaidHost`) | Split view: main view (left: join code, network, players) and detail view (right: the dungeon); inspector with app info, Ditto/app logs and support bundle. Runs the Raid rules, table-wide transports |
| RuneRaidPlayer | iPhone, Mac (`apple/RuneRaidPlayer`) | Heroes, join by code, cast cards; Arena 1v1 with no host |
| Android player | `android-cocos/app` | Cocos2d-x/C++ presentation, Kotlin networking and shared rules. The Compose reference is archived at `2158818`. |

Shared Apple code is the SwiftPM package `apple/Packages/RRNet` (Ditto, streams, every screen).
Android uses `android/net` for Ditto, `android/core` for Android models, and `android-cocos/app` for the player UI.
Code shared between the Cocos player, the Swift apps and the MonoGame desktop app is C++17 in `cpp/`: `cpp/rules` (every game rule, C ABI in `rules/include/`), `cpp/claims` (prize codes) and `cpp/fx` (the duel's hit effects). Swift reaches them through C headers (SwiftPM C targets `RRRules`, `RRClaims`, `RRFx`, directory symlinks in RRNet; no Swift C++ interop), Android through JNI (`android/core`) and CMake `add_subdirectory`, MonoGame through the C ABI.

## Where a change goes (one source of truth each)

| You want to change… | Edit | Then |
| --- | --- | --- |
| A stream message | `proto/runeraid/v1/messages.proto` only | Regenerate fixtures; bump the protocol version (14 today) if old builds would misread it; rebuild both platforms → `rune-raid-networking` |
| A game number (incl. a difficulty's run, abilities, bosses) | `balance/balance.json` only | Rebuild the native rules; `./gradlew :android:core:simulate` and the gates → `rune-raid-game-rules` |
| A game rule | `cpp/rules/src/` only | `./gradlew :android:core:test` → `rune-raid-game-rules` |
| Ditto setup, streams, tables, presence metadata, transports | RRNet + `android/net`, both | → `rune-raid-networking` |
| PvP Tournament registration (phase 2: the `tournaments` / `tournamentEntries` documents, who is in, teams, the host's board, the phone's Tournament lobby) | Rules and every line of text: `cpp/rules/src/tournament/Registration.cpp` only (Kotlin API `android/core/.../tournament/Registration.kt`); documents: `TourneyDocs` (`Documents.cpp`, Kotlin `TourneyDocs.kt`) + Swift write twins `Tourney.*` in RRFormat. Sync and state: `TournamentSync` (RRNet + `android/net`), `TournamentHost` (Apple host only), `TournamentClient` (twins). Apple reaches `Registration` only through the `TourneyHostRules` / `TourneyPhoneRules` adapters | `./gradlew :android:core:test`, RRNet `swift test`, `:android:core:test` (phone rules) → `rune-raid-game-rules`, `rune-raid-networking` |
| PvP Tournament bracket (phase 3: START TOURNAMENT, the frozen `entrants` / `teams` (2v2) / `matches` / `champion` in the `tournaments` document, the host's bracket and the phone's ladder; 1v1 matches are played since phase 4, below; `RR_TOURNEY_ADVANCE` test results still work) | Rules and every ladder line: `cpp/rules/src/tournament/Ladder.cpp` only (`Registration.cpp` for the board and lobby; Kotlin API in `android/core/.../tournament/`). Swift: write twins only (`Tourney.Start`, `startDocument`, `resultDocument`, `hostDocument`); reads through the `TourneyHostRules` / `TourneyPhoneRules` adapters. Host: `TournamentHost` (`stage`, `start`, `newTournament`), `HostTournamentViews.swift`, `HostLadderView.swift`; phones: `TournamentLadderView.swift` ↔ Cocos `CocosTournamentScreen.kt` (pure JSON builder) + `TournamentPage.cpp` | `rune-raid-game-rules` (Ladder), `rune-raid-networking` (document, sizes), `rune-raid-build-and-test` (bracket run) |
| PvP Tournament matches (phase 4: NEXT / START MATCH, the host-run match, YOU'RE UP and the duel on the phones; stream messages 50–58, protocol 10; phase 5 added watching, protocol 11: WATCH on the ladder, spectators up to the cap (default 4; 0 by itself while the host is on Bluetooth only, unless `RR_TOURNEY_WATCH_CAP` was given), the read-only duel, the host's booth view `HostDuelView`, the YOU'RE UP alert, `RR_TOURNEY_WATCH_CAP` / `RR_TOURNEY_WATCH`; rules `Watch.kt` + `Match.canWatch`; phase 6 added FORFEIT, RESTART MATCH, CHANGE RESULT and the RESUME card, protocol still 11: `Match.forfeit` / `restart` / `correct`, the staff queue in `TourneyMatchCore`, `Tourney.ResumeOffer`, host switches `RR_TOURNEY=resume` / `_NOSHOW` / `_FORFEIT` / `_RESTART` / `_CORRECT` / `_SLOW_WRITES`; phase 7 added 2v2 matches, protocol 12: four-hero `ArenaRoom`, partner cards, `arena2v2Deck`, balance.json `twoVTwo`, `ArenaBot.target`, team results (`winnerTeam`), FORFEIT per team, `TourneyAssist`, drag onto a hero, aim badges, the booth's two teams; the 2V2 choice is open to everyone; the booth plan (2026-12-04) added the booth ping, protocol 13: `TourneyRole.LINKED`, an entrant's phone stays linked while its Tournament screen shows and the app is in the foreground (`TourneyLinkGate`, twins; Cocos `setAppVisible`), the host's idle-link cap 16 and no idle link on Bluetooth only, ping graphs per player (`PingTrack`), and the pixel-art booth screens: `BoothRegistrationView`, `HostDuelView`, `BoothBracketView` (`BracketLayout`), `BoothChampionView`, backdrops `art/booth`) | Rules and text: `cpp/rules/src/tournament/Match.cpp` (+ `Ladder.cpp`, `Registration.cpp`, `Staff.cpp`) and the room `cpp/rules/src/ArenaRoom.cpp`; Kotlin API `MatchRun.kt`, `Match.kt` in `android/core/.../tournament/`. Host: `TournamentMatchHost` (RRNet, on `TableHost`'s hub) over the pure `TourneyMatchCore` (RRFormat, which depends on RRProto; RRNet has no test target). Phones: `TourneyMatchClientCore` (RRFormat and `android/core` twins, same vectors) + `TourneyMatchClient` shells (RRNet / `android/net`) + `DuelModel` / `DuelSource` (`android/core`); Cocos player: the TOURNAMENT page `CocosTournamentScreen.kt` + `TournamentPage.cpp`, the duel `CocosDuelAdapter.kt` (`DuelUi` → the Arena's snapshot) + `ArenaShellScene.cpp`, the seam `CocosTournament` (`KotlinDittoTournament` in `kotlinDitto`; `cppDitto` has no tournament). Booth (host only): `BoothViews.swift`, `HostDuelView.swift`, `HostLadderView.swift`, `BoothBracketView.swift`, `BoothChampionView.swift`, `BoothPing.swift` (RRNet); RRFormat `BracketLayout.swift`, `PingTrack.swift` | Tests: `MatchTest`, `MatchRunTest`, `ArenaRoomTest`, `ArenaBotTest`, `ArenaSimTest` (the 2v2 gate), `TourneyMatchCoreTests`, `TourneyMatchClientCoreTests` / `TourneyMatchClientCoreTest` → `rune-raid-networking`, `rune-raid-game-rules`, guides 03-06 and 09 ("PvP Tournament, phase 7") |
| A screen (keep it working wide, tight and in one column: `PlayerLayout`) | RRNet view + Cocos page. Raid combat: `PlayerView.swift` and `FightViews.swift` ↔ `CocosRaidScreen.kt` and `RaidPage.cpp`. Layout choices live in RRFormat and `android/core` | → [docs/guide/07-platform-map.md](../../../docs/guide/07-platform-map.md), [06 §Raid battle](../../../docs/guide/06-game-flow-and-screens.md) |
| Tutorial and class guide | The Mesh Server starts on the `server` route and links to the player options via `server/player`. Shared local pages and practice steps in `cpp/rules/src/catalog/Tutorial.cpp`, tested in `GameCatalogTest.cpp`. Drawn by SwiftUI `TutorialView`, Cocos `PlayerPage.cpp` and MonoGame `TutorialView.cs` | → `rune-raid-game-rules` |
| The player's Main screen (buttons, which top screen shows) | Rules: `RRFormat/MainMenu.swift` + `android/core/.../MainMenu.kt` (twins, `MainMenuTests` / `MainMenuTest`). Screens: `MainMenuView.swift` + `PlayerPage.cpp`. Art: `art/icons` (`menu_*`), `art/menu`. Castle animation: `cpp/fx/src/Menu.cpp` (`rrfx_menu_frame`), drawn by `CastleBackdrop`, Cocos `castle` and MonoGame `DrawCastle` | [06 §Main screen](../../../docs/guide/06-game-flow-and-screens.md) |
| A device setting (System Configuration: SETTINGS on the Main screen) | `RRFormat/DeviceSettings.swift` + `android/core/.../DeviceSettings.kt` (model, saved, `RR_*` switches win for one launch), `SystemConfigView.swift` + `SettingsSheet.cpp` (screen) | Tests: `DeviceSettingsTests` (`swift test --package-path apple/Packages/RRNet --filter RRFormatTests`), `DeviceSettingsTest` (`:android:core:test`) |
| Run/Arena records, prize codes, rankings, claims | Rules (code format and hash, document shapes, `Leaderboard`, `Claims`, `PhoneCodes`): `cpp/rules/src/Records.cpp` and `cpp/claims/` only (Kotlin API `android/core/.../stats/`), with Swift twins in `RRFormat` (`Stats.*`). Sync: `StatsSync` in RRNet + `android/net`. Screens: `StatsViews.swift` / `ClaimViews.swift` + `PlayerPage.cpp` | `./gradlew :android:core:test`, `swift test --package-path apple/Packages/RRNet --filter RRFormatTests`; [docs/guide/10-records-leaderboard-claims.md](../../../docs/guide/10-records-leaderboard-claims.md) |
| Game sound (music, effect, card, button sounds; SOUND settings) | Decisions: the shared C++ `rrsfx::Director` and its cue rules in `cpp/sfx` (catalog generated by `tools/audio`, never hand-edited). The screen rules (`Rules.h`) and the Raid moments (`Raid.h`: `hostMoments`, `PhoneRaid`) are there too; Swift, Kotlin and C# hold only facades. Players: Apple `RRNet/Sound/SoundPlayer.swift`, Cocos `SoundPlayer.cpp` + `CocosSound.kt`, MonoGame `monogame/Game/SoundPlayer.cs` (NVorbis). The game never takes audio focus | `ctest --test-dir build/cpp-sfx`, `swift test --package-path apple/Packages/RRNet --filter RRFormatTests`, `tools/rrnet-view-tests.sh`, `CocosSoundTest`, `RaidSoundFeedTests` / `RaidSoundFeedTest`, `monogame/tools/check.py` (`--check-sound`); [docs/guide/11-sound.md](../../../docs/guide/11-sound.md) |
| A duel hit effect (pops, bursts, bolts, shake, HP and power tracks, pulses, the effect words `BLOCKED!` `SHIELD` `NO POWER` `K.O.!` `REFLECT` ` x3!`) | `cpp/fx` only (`rrfx`: `map`, `Engine`, `Tracks`, `Pulse`, `Words`, `Palette`; C API `include/rrfx.h`), with a test in `cpp/fx/tests`. Renderers: Cocos `ArenaShellScene.cpp`; Apple `RRNet/Duel/` (`DuelScene`, `BoothDuelScene`, `FxHost`, `FxNodePool`) over RRFormat `FxEngine`. Inputs: `DuelFxInput` twins, `fxHits` in the tournament cores and `TourneyMatchCore` | `cmake -S cpp/fx -B build/cpp-fx && cmake --build build/cpp-fx && ctest --test-dir build/cpp-fx`, `tools/rrnet-view-tests.sh`; [06 §The duel scene and hit effects](../../../docs/guide/06-game-flow-and-screens.md) |
| Any other new code shared by Cocos and Swift, and its words | `cpp/` (C++17; a C header for Swift) | `cpp/README.md`, `AGENTS.md` ("Shared C++") |
| The mesh graph | `RRNet/MeshGraph/` + `android-cocos/app/src/main/cpp/MeshPage.cpp` | → `rune-raid-mesh-graph` |
| Art | `art/<set>/<set>.json` + `tools/art/*.py`, never hand-copied | → `rune-raid-build-and-test` |
| An animated monster (Adam Fish is the prototype) | its art set's approved frames + `native_playback` block, `ANIMATED_SETS` in `tools/art/install_art.py`; players are the twins `MonsterAnimation` (RRFormat / `android/core`) | Reinstall art, rebuild → [02 §Animated monsters](../../../docs/guide/02-tools-testing-and-art.md) |
| Versions | `gradle/libs.versions.toml` and `apple/project.yml`/xcodeproj (same Ditto version) | |

## Rules that bite

- **Never edit generated code:** protobuf output, `proto/fixtures`, `android/core/build` (the embedded balance).
- **`apple/RuneRaid.xcodeproj` is the source of truth** for Apple targets; `apple/project.yml` is history. RRNet is SwiftPM, so new `.swift` files in `Sources/RRNet` are picked up automatically.
- **Parity:** the Swift and Kotlin StreamHubs, TableClients, ArenaClients and presence metadata must behave the same. Change both. The one exception: the Swift hub's host-only booth-ping hooks (`onRtt`, `skipPing`). Map: [07-platform-map.md](../../../docs/guide/07-platform-map.md).
- **Ditto code is a test of Ditto's agent skills.** Load the Ditto skill first (`swift-sdk`, `kotlin-sdk`, `data-streams`, `ditto-mesh-networking`, `sync-subscriptions`, `write-dql`, `data-modeling`, `native-app-config`). If a skill is wrong or missing something, add `docs/skill-findings/SF-###.md`, a row in `FINDINGS.md`, a `// SKILL-FINDING SF-###:` marker at the workaround, and mention it in the commit. Don't edit the Ditto skills. Process: [docs/08-agent-skills-testing.md](../../../docs/08-agent-skills-testing.md).
- **Small-peers mode** with the offline license is the default (Data Streams fail in server mode, SF-011). Every device at a table must use the same mode.
- **Names, not slots:** player-facing text names players by hero name (fallback class), never "P<n>" (`PlayerLabel.name`, `TableClient.playerName`); developer logs may use slots.
- **Shared code is C++:** new code shared by the Cocos player and the Swift apps, and its words, go in `cpp/`, never typed again in Swift or Kotlin. Swift uses the C header only (Swift C++ interop would spread to every importer, DittoSwift and the Swift 5 apps included).
- **Apple effects:** the effects module's level comes from System Configuration's GRAPHICS (AUTO / FULL / REDUCED; AUTO is reduced in Low Power Mode or heat) and the system's Reduce Motion, which always reduces (`GraphicsSetting` → `MotionPreference`), read live; on iOS the reduced level also draws the duel at 30 fps. Check full and reduced.
- **Android effects:** check Auto, Full and Reduced. Auto keeps Adam animated in Standard Game Mode. See `GameModeMonitor.kt`, `CocosMonsterPose.kt` and `RaidMonsterSprite.cpp`. Measure combat changes with `tools/perf` in both Game Modes.
- **Look:** use the packaged Kinbrava Pixel fonts and match the corresponding SwiftUI view. Use the platform map for the Cocos page that draws each screen.
- **Secrets:** never commit `ditto.properties`, `apple/Config/Secrets.xcconfig`, `local.properties`.
- **Art costs money:** PixelLab generations cost credits; ask before batches.
- Don't ask the user about committing; they decide when.

## Done means

`tools/build-all.sh` → every line in `build/logs/summary.txt` is PASS (shared tests, proto checks,
Android debug + minified release, host and player for iOS simulator, iOS device and macOS). For UI
changes, also look at it running (`rune-raid-build-and-test` has the multi-device and screenshot
recipes). Update `docs/STATUS.md` and the guide when behaviour changes.

## Guide index

| Page | Covers |
| --- | --- |
| [01-repo-and-build](../../../docs/guide/01-repo-and-build.md) | Repo map, toolchain, secrets, builds |
| [02-tools-testing-and-art](../../../docs/guide/02-tools-testing-and-art.md) | Test switches, devices, screenshots, art, fonts, skills process |
| [03-networking](../../../docs/guide/03-networking.md) | Ditto setup, presence, StreamHub, tables, Arena, transports |
| [04-messages](../../../docs/guide/04-messages.md) | Protobuf schema, codegen, fixtures |
| [05-game-rules](../../../docs/guide/05-game-rules.md) | Shared C++ rules and balance |
| [06-game-flow-and-screens](../../../docs/guide/06-game-flow-and-screens.md) | Every screen and phase |
| [07-platform-map](../../../docs/guide/07-platform-map.md) | Swift ↔ Kotlin file pairs |
| [08-mesh-graph](../../../docs/guide/08-mesh-graph.md) | Presence/mesh graph |
| [10-records-leaderboard-claims](../../../docs/guide/10-records-leaderboard-claims.md) | `runs` / `arenaResults` / `claims`, prize codes, leaderboard, CLAIM |
| [11-sound](../../../docs/guide/11-sound.md) | Game sound: the shared Director and rules, the three players, Raid moments, which screen plays what, the cues, SOUND settings, `RR_SOUND*` switches, the log, `--check-sound` |
| [09-known-gaps](../../../docs/guide/09-known-gaps.md) | Known differences from the design, bugs, leftovers — check before "fixing" something that looks wrong |

## Kinbrava Mesh branding

Menu artwork and modern app icons are approved in `art/branding/kinbrava`. `tools/art/install_kinbrava_branding.py` installs both platforms and is called by `install_art.py`. Apple targets compile `apple/Branding/KinbravaMesh.icon`; Android uses adaptive and monochrome resources. See `docs/kinbrava-branding.md` for native wiring and the separate six-button menu preview.
