# Kinbrava Mesh — Ditto Data Streams demo game

Kinbrava Mesh is a pixel-art, real-time co-op card battler that shows off **Ditto Data Streams**. Raid mode: 2–4 phones and an iPad/Mac host. Arena mode: 1v1 / 2v2 phones only, true peer to peer. Design docs are in [docs/](docs/README.md).

The player app is named **Kinbrava Mesh**, and the host app is **Kinbrava Mesh Host**. Existing project, target, and package identifiers retain their `RuneRaid` / `RR` names. See [branding and app icons](docs/kinbrava-branding.md) for artwork and platform integration details.

Status: playable prototype (Raid with an iPad/Mac host, Arena 1v1, heroes, lobby, mesh graph). Current state: [docs/STATUS.md](docs/STATUS.md). **How the code works:** [docs/guide/](docs/guide/README.md).

## Repo layout

| Path | What |
| --- | --- |
| `docs/` | Design, research, prototype plan, agent-skill findings; `docs/guide/` = how the code works today |
| `proto/` | `messages.proto` — the one schema for every stream message |
| `shared/` | Kotlin Multiplatform rules engine (no Ditto, no UI); Android dependency + `RRShared` framework for Apple |
| `android-cocos/app/` | Kinbrava Cocos Android player (Cocos2d-x/C++ UI, Kotlin networking and shared game rules) |
| `android/player-resources/` | Installed Android game art and fonts |
| `android/app/` | Legacy Compose player for parity and upgrade checks |
| `android/net/` | Android Ditto setup, StreamHub, Raid/Arena clients, mesh presence |
| `android/proto/` | Generated Kotlin messages (Wire) |
| `apple/` | `RuneRaid.xcodeproj`: `RuneRaidHost` (iPad + Mac), `RuneRaidPlayer` (iPhone + iPad + Mac); `Packages/RRNet` (Ditto, streams and every screen), `Packages/RRProto` (generated Swift messages) |
| `balance/` | `balance.json` — every game number |
| `art/` | PixelLab art sources and manifests (installed into the apps by `tools/art/install_art.py`) |
| `tools/` | `build-all.sh`, art scripts, fixture generator, latency summary, skill linking |
| `.agents/skills/` | Agent skills: Ditto skills under test + `rune-raid-*` project skills |
| `gradle/libs.versions.toml` | Versions for every Kotlin module |

## Versions

| | Version |
| --- | --- |
| Ditto SDK | 5.2.0 (Kotlin `com.ditto:ditto-kotlin`, Swift `DittoSwiftPackage`) |
| Kotlin / AGP / Gradle | 2.4.21 / 9.5.1 / 9.8.2 (wrapper) |
| Android | minSdk 29, compileSdk/targetSdk 37/36 |
| Apple | Xcode 27 (builds verified on 27.2), iOS/iPadOS 17, macOS 14 |
| JDK | 17 or newer |

## Setup

1. **Ditto credentials** (never commit them):
   - Android: copy `ditto.properties.example` → `ditto.properties`.
   - Apple: copy `apple/Config/Secrets.xcconfig.example` → `apple/Config/Secrets.xcconfig` (also set `DEVELOPMENT_TEAM`).
     In xcconfig, `//` starts a comment, so write the connect URL as `https:/$()/your-host`. Writing `https://your-host` leaves just `https:` and Ditto fails with `empty host`.
   - Use either Ditto Server (connect URL + **development token** from the portal) or an offline license (peer-to-peer only).
2. **Android:** Install Android SDK platform 37, NDK 27.3.13750724 and CMake 3.22.1. Set `ANDROID_HOME` to your SDK. From the repo root, run `python3 android-cocos/tools/bootstrap.py --kotlin-only --android-x86-64`, then `./gradlew :android-cocos:app:installKotlinDittoDebug`. For Android Studio, open the repo root, select the Cocos app and choose the `kotlinDittoDebug` variant. Launch **Kinbrava Cocos**.
3. **Apple:** `open apple/RuneRaid.xcodeproj`. Run `RuneRaidHost` on an iPad or "My Mac", and `RuneRaidPlayer` on an iPhone, iPad or "My Mac". The build runs Gradle to produce the `RRShared` framework, so a JDK must be on the path for Xcode (set `JAVA_HOME` if needed).
4. **Tests:** `./gradlew :shared:jvmTest`.

The host opens on its table screen (join code, players, transports); the player opens on the hero/join screen. Grant Bluetooth / local network when asked, and run on real devices (simulators and emulators have no Bluetooth).

## Ditto agent skills

All Ditto code is written using Ditto's agent skills (https://github.com/getditto/agent-skills), and errors in them are logged in [docs/skill-findings/](docs/skill-findings/FINDINGS.md). Rules for agents are in [AGENTS.md](AGENTS.md) (Claude Code reads it through `CLAUDE.md`). Skills for every agent live in `.agents/skills/`; `tools/link-skills.sh` exposes them to Claude Code.
