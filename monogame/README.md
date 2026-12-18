# Kinbrava Mesh for MonoGame

This desktop worktree contains a playable Raid host and player, peer Arena, and tournament booth and fighter. The UI, input, Ditto integration and renderer run in C# 15 with the .NET 11.0.101 SDK and MonoGame DesktopGL 3.8.6.1. The packages ship the .NET 10.0.16 LTS runtime. Repeated 2v2 tests exposed an intermittent runtime-async crash under Linux x64 emulation on .NET 11.0.0 and 11.0.1. The LTS runtime passed five consecutive four-fighter tournaments and a complete Arena match. C# calls the C ABI in `cpp/rules` for Raid combat, player bots, Arena and tournament matches, registration, brackets, claim lookup and leaderboards. The mobile apps call shared C++ through their native bindings. The project generates C# messages from the mobile protobuf schema, calls the shared C++ effects engine through its C ABI, and packages the original artwork and fonts.

## Play a build

![The MonoGame player menu on macOS, with the seven mobile menu buttons beneath the Kinbrava Mesh emblem.](../docs/articles/monogame-main-menu.png)

Extract the whole archive. On Windows run `win-x64/RuneRaid.exe`. On an Apple Silicon Mac open **Kinbrava Mesh.app** in the `osx-arm64` folder. The command-line launcher `./osx-arm64/RuneRaid` also works. On Linux run `./linux-x64/RuneRaid` or `./linux-arm64/RuneRaid` from a graphical session with OpenGL. The .NET runtime and the native game libraries travel with the executable.

Open **Raid w/Host** and choose **Create your hero**. The spellbook lets you name your hero and pick a class and portrait. On a wide window all 24 portraits fit beside the class choices. Narrow windows scroll. Saved heroes appear on the Raid shelf. [New hero screen on macOS](../docs/articles/monogame-spellbook.png). [Raid entry screen on macOS](../docs/articles/monogame-raid-entry.png). Under **Settings → Extras → Desktop options**, **Raid with bots**, **1v1 duel** and **2v2 duel** work offline. Settings uses the Swift player’s section order, radio cards and action buttons. [Compare Settings on Swift and MonoGame](../docs/articles/monogame-settings.png). Network radios and event labels apply when the sheet closes. Under Player, choose Bot, its skill, class and table, then Start Bot. For one launch use `RR_AUTOPLAY=1`. Drag a card onto a target, or select the card and then the target. Number keys select cards. Tab or the controller D-pad moves between controls, Enter or A activates one, Escape or B goes back, and F11 toggles fullscreen.

The desktop build embeds the same four Ditto client settings that Android reads from the repository’s local `ditto.properties`. The published game uses them automatically for Presence Viewer and multiplayer. A build machine can supply missing keys through `DITTO_DATABASE_ID`, `DITTO_OFFLINE_LICENSE`, `DITTO_CONNECT_URL` and `DITTO_DEVELOPMENT_TOKEN`. To run against another database, set `RR_DITTO_PROPERTIES` to its properties file before launch. A configured desktop relays event records and tournament documents while the menu is open and during local play. The optional `RR_USE_SERVER=1` uses `dittoConnectUrl` and `dittoDevelopmentToken` from the properties file. As on mobile, the server must supply a compatible Data Streams identity. End-to-end networking was tested with the offline license. Choose **Settings → Host a Raid table** on the desktop host and **Raid w/Host** on the player, using the displayed code. **Arena PVP** and **Tournament** discover matches through synced documents. **Settings → Host tournament** runs the registration desk and bracket. **Settings → My prize codes**, **Leaderboards** and **Settings → Prize claims** use the same event records as mobile.

Hero profiles, prize codes and the Ditto store live under the user's local application-data directory in `KinbravaMesh`. Set `RR_DESKTOP_DATA` to use a different data directory per instance. For a controlled TCP test, set `RR_TCP_LISTEN` on the Raid host and `RR_TCP_CONNECT=address:port` on the player.

## Build from source

Install Python 3 (3.12 or later on Windows: the wrapper needs `os.path.isjunction` to find and replace a stale `build/dotnet-11.0.101` junction), Git, CMake and a C++ compiler. The wrapper finds the .NET 11.0.101 SDK itself: it uses `build/dotnet-11.0.101`, else links an installed SDK root that has `sdk/11.0.101` (`~/.dotnet`, `/usr/local/share/dotnet`, `/usr/share/dotnet`, `%ProgramFiles%\dotnet`, or the folder of the `dotnet` on `PATH`), else downloads Microsoft's `dotnet-install.sh` (`dotnet-install.ps1` on Windows) and installs it there. `global.json` allows a later 11.0 feature band. The private Ditto checkout also needs its pinned Rust toolchain, native build prerequisites and access to its Cargo dependencies. The wrapper restores NuGet packages and downloads the pinned AccessKit C release. The Windows package includes the app-local Microsoft C runtime required by AccessKit. Run from the root on the target OS and architecture.

```sh
python3 monogame/tools/build.py --ditto-repo ~/Developer/ditto
```

The wrapper creates a detached Ditto worktree at revision `09b4c4869dc354a147081a5664524f43d2d0c82e`, the Ditto 5.4.0-preview.1 release (branch `releases/release-5.4.0-preview.1`, the same release the Apple apps use). An existing worktree from an earlier pin moves to it when clean. It compiles the managed SDK from that tree and builds its native FFI and the game's C++ library. On a native build it also runs C++ and protobuf fixture checks. Output is the complete directory under `build/desktop/<rid>/`. Add `--archive` to create a ZIP for Windows or a tar.gz for Linux under `build/desktop-downloads/`.

On an Apple Silicon Mac, start an ARM64 Linux Docker VM. The development machine uses Colima's `vz` backend. Use `--vm-native` to build Ditto, rrfx and rrrules from source in disposable Ubuntu 24.04 containers. Windows uses MinGW-w64, Linux x64 uses the GNU cross-compiler, and Linux ARM64 builds natively. The Windows and Linux x64 packages use the pinned AccessKit release. Linux ARM64 also builds AccessKit from source.

Build both x64 packages from the game worktree.

```sh
python3 monogame/tools/build.py --rid win-x64 --vm-native --archive
python3 monogame/tools/build.py --rid linux-x64 --vm-native --archive
```

For subsequent managed-only changes, `--staged-native` reuses the libraries in `build/desktop-native/<rid>/`. The wrapper checks the native Ditto library’s SHA-256 against the recorded source build for the pinned SDK. Rebuild native libraries once after an SDK update.

## Sound

The game has music, button, card, duel and Raid sounds, and SETTINGS has a SOUND section (ON/OFF, Master, Music, Effects). The
sound rules are the shared C++ `rrsfx` library, which the build ships beside the binary. The cues are the same Ogg files the Android player uses, decoded with NVorbis; effects are decoded once at start and music is streamed. Audio uses MonoGame's OpenAL device, so it plays along with other programs, and the game does not detect their audio. With no audio device the game still runs and the sound checks pass.

For one launch, set `RR_SOUND=off|on`, `RR_MUSIC=<0-100>` or `RR_SFX=<0-100>`; they are never saved, and a SETTINGS change wins for its own field. `RR_SOUND_LOG=1` prints every sound command (`SOUND start v3 sfx.hit.fire g=0.26`). Details: [guide 11](../docs/guide/11-sound.md).

## Verification

`python3 monogame/tools/check.py` is the credential-free desktop gate. It compiles the native C++ libraries, publishes the C# client against the official Ditto 5.4.0-preview.1 package, and runs the protocol, profile, event, Arena and Raid checks. Windows and Linux run this on pull requests. Linux also renders the graphical checks under Xvfb with `--graphics`. The Mac aggregate build runs the headless gate. Check outputs live under `build/desktop-check`. Release depots use the source SDK build described above.

Three panels reviewed the desktop release. The latest five-reviewer panel records its agreement on individual findings, the fixes, and outstanding Steam release checks. [First review](../docs/monogame-production-review.md) · [Second review](../docs/monogame-production-review-2.md) · [Five-reviewer assessment](../docs/monogame-production-review-3.md)

The graphical matching and hit-target check, `--check-screen-layout`, renders the 2v2 duel at 420 × 660, 1440 × 900 and 3840 × 2160. On a Retina Mac it also compares the live OpenGL viewport with the backing surface.

Run the following from a published Linux directory. Use `RuneRaid.exe` on Windows. Pass an absolute fixture directory. The networking checks use independent temporary stores and the test database credentials described above.

```sh
./RuneRaid --check-fixtures /path/to/poc-monogame/proto/fixtures
./RuneRaid --check-profile
./RuneRaid --check-event-rpc
./RuneRaid --check-practice
./RuneRaid --check-streams
./RuneRaid --check-table
./RuneRaid --check-arena-result
./RuneRaid --check-tournament 1v1
./RuneRaid --check-tournament 2v2
./RuneRaid --check-sound          # headless; sound rules, every cue's Ogg, the player's command log, Raid moments
./RuneRaid --check-settings       # graphical; settings controls, persistence, and compact layout
./RuneRaid --check-presence       # graphical; opens Presence Viewer using the packaged configuration
./RuneRaid --check-mesh-graph     # Presence viewer rings, names, edges, search and focus (Apple MeshGraphModel)
./RuneRaid --check-mesh-view      # graphical; Presence viewer chrome, focus, peer card, search, drag, pan, zoom (RR_CHECK_PNG=<dir> saves frames)
./RuneRaid --check-raid-menu       # graphical; with credentials also joins an isolated loopback host
./RuneRaid --check-tournament-ui  # requires a graphical session
```

The event-rules check exercises concurrent requests, cancellation, rankings and prize lookups through the C++ library. Tournament and Arena checks print the phase they are waiting for, including host recovery and offline claim lookup.

| Area | Evidence and remaining checks |
| --- | --- |
| Linux | ARM64 Ubuntu ran under Apple's Virtualization.framework. The graphical game rendered and handled input there. Linux x64 rendered a playable 2v2 duel from a read-only install and exercised the network modes inside Valve's Steam Linux Runtime 4 under emulation. Native x64 GPU, Steam client launch and Steam Deck remain to test. |
| Windows | The self-contained x64 build includes the Windows Ditto, rrfx and AccessKit DLLs. An attempted compatibility-layer check stopped during Wine initialization on the ARM host. Startup, gameplay, Narrator, camera and GPU behavior on Windows remain to test. |
| Protocol and rules | All 66 mobile protobuf fixtures round-tripped. The desktop Raid player joined the Swift simulator host and cast a card. A Kotlin/Cocos emulator player joined the packaged x64 host in the Steam Linux Runtime and cast a card. The original port passed the 13 steps in its baseline build. This branch also builds and tests the native rules library. The x64 Steam Linux Runtime player also joined the physical iPad host, received its private hand and cast successfully over LAN TCP. A graphical ARM64 Linux player and two host bots played the hidden Office raid through a defeat at 1,880 points on the same iPad. The iPad was then relaunched with only its usual LABX host code. Bluetooth, native peer-to-peer Wi-Fi, suspension and reconnection still need mixed-device tests. |
| Events | Integration checks cover independent peers, private hands, Raid record and prize redemption, peer Arena results, tournament registration, forfeit and final correction in both formats. On each Linux architecture, a booth and four fighters in separate processes played a 2v2 final and agreed on the winner. Larger brackets, spectator fan-out, disconnects during staff writes and booth performance remain to validate against mobile. |
| Presentation and input | Shared art and native duel effects are integrated. Linux AT-SPI activated Hero and Save hero. The hidden Office boss uses its animation sheet and match telegraphs. The booth plots 60 seconds of fighter ping samples. A tournament call plays a chime and requests controller vibration. Full scene-by-scene visual and accessibility parity, system alerts, power-saving behavior, camera capture and physical controller tests remain open. The game also plays the shared C++ sound rules (`cpp/sfx`): music, stings, effects, UI clicks and Raid sounds through MonoGame audio (`docs/guide/11-sound.md`). Desktop uses small peers for the verified multiplayer path. Platform-specific mobile launch switches, booth recovery under prolonged write failures, and complete screen-reader and controller navigation remain part of the parity audit. |

### C++ rules migration

The desktop game runs the same native Raid, Arena, bot and tournament rules as the mobile clients. The migration check compared Raid views and events across 15 seeds and compared 169 tournament responses with the former implementation. All four classes at all four bot skill levels produced byte-identical protobuf messages on desktop and mobile. The Swift, Cocos and MonoGame renderers consume the resulting state independently.

Three reviewers traced the published application's entry points and inspected the native packages. The desktop game imports the rules through the C ABI. The Linux ARM64, Linux x64 and Windows x64 archives contain no Java runtime, JARs, Kotlin sources or class files.

The migration run paired the Linux ARM64 player with a Swift simulator host. The packaged x64 host also accepted a cast from the Android emulator. After the migration, the packaged Linux x64 player joined the physical 11-inch iPad Pro running host 1.1 (6) with Ditto 5.4.0-preview.1. It received its private hand and cast over LAN using the built-in client settings.

The article draft follows a single card cast through all three renderers. [One card cast in SpriteKit, Cocos2d-x, and MonoGame](../docs/articles/monogame-desktop.md)

SwiftPM builds the same rules directly for the Apple apps, and the Cocos player calls them through JNI. Android owns its Wire messages, platform bindings and JVM test harness. Run `./gradlew :android:core:test :android:proto:test` for the Android-side contract checks.
