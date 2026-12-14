# 07 — Prototype Plan (Swift + Kotlin monorepo)

The prototype answers one question first: **do Data Streams feel fast enough between an iPad, an iPhone and a Pixel to carry this game?** Everything is ordered to reach that answer with the least code, then to prove the hostless Arena story, then to grow into the full game (06-build-plan.md).

## Prototype goals and non-goals

**Goals**
- A monorepo that builds the iPad/Mac host, the iPhone/iPad/Mac player and the Android client from one checkout.
- One message schema and one rules engine shared by every app.
- Measured stream latency (BLE and Wi-Fi) written down in the repo.
- A playable "one room" Raid slice and a bare 1v1 Arena duel.

**Non-goals (for the prototype)**
- Final art (gray boxes and labelled placeholders only), sound, all 27 cards, doors and wings, bosses, leaderboard, store submission.

---

## Monorepo layout

> **The rules are C++ now.** The Kotlin Multiplatform `shared/` module, its `:shared:*` Gradle tasks and the `RRShared` framework are gone. The rules live in `cpp/rules` and `cpp/claims` (SwiftPM `RRRules` / `RRClaims`, JNI through `android/core`). Tests: `./gradlew :android:core:test`; simulators: `:android:core:simulate`, `:android:core:simulateArena`. The layout and phases below are the original plan. Today's map: [guide 01](guide/01-repo-and-build.md).

```
demoapp-dungeon-crawler/
├── README.md                      # what this is, how to build each app
├── AGENTS.md                      # instructions for every AI agent (commands, rules, where things live)
├── CLAUDE.md                      # imports AGENTS.md for Claude Code
├── .agents/skills/                # skills for all agents (Ditto skills pinned; Xcode skills exported)
├── .claude/skills/                # symlinks to .agents/skills for Claude Code (tools/link-skills.sh)
├── .gitignore  .editorconfig
├── settings.gradle.kts            # root Gradle build: shared KMP + Android modules
├── build.gradle.kts
├── gradle/libs.versions.toml      # one version catalog (Kotlin, Compose, Wire/protobuf, Ditto)
├── gradle.properties  gradlew
│
├── docs/                          # design docs (this folder)
├── proto/
│   ├── runeraid/v1/messages.proto # source of truth
│   └── fixtures/                  # <Message>.bin + <Message>.expected.json
├── balance/
│   └── balance.json               # cards, classes, monsters, scaling, timings
│
├── shared/                        # Kotlin Multiplatform: rules engine (no Ditto, no UI)
│   ├── build.gradle.kts           # targets: android, iosArm64, iosSimulatorArm64, macosArm64, jvm (tests)
│   └── src/commonMain/kotlin/com/ditto/runeraid/rules/
│       ├── Balance.kt  Damage.kt  Weakness.kt  Power.kt  Combo.kt  Scaling.kt  SeededRng.kt
│       └── (later) ItemJudge.kt  Stun.kt  Scoring.kt
│
├── android/
│   ├── app/                       # Compose player client
│   ├── net/                       # Ditto + Data Streams wrapper (StreamHub)
│   ├── proto/                     # generated Kotlin (Wire or protobuf-javalite)
│   └── ui/                        # pixel UI kit (fonts, frames, bars, cards, effects layer)
│
├── apple/
│   ├── RuneRaid.xcodeproj         # checked in; source of truth for the Apple targets
│   ├── project.yml                # spec the project was first generated from (XcodeGen), kept for reference
│   ├── RuneRaidHost/              # SwiftUI + SpriteKit, iPadOS + macOS (Host / Leaderboard modes)
│   ├── RuneRaidPlayer/            # SwiftUI player client: iPhone, iPad, macOS
│   └── Packages/
│       ├── RRProto/               # swift-protobuf generated code (SwiftPM build plugin)
│       ├── RRNet/                 # Ditto + Data Streams wrapper (StreamHub)
│       └── RRUI/                  # pixel UI kit (shared by host + iPhone)
│
├── art/                           # palettes, Aseprite sources, exported PNGs, export script
├── tools/
│   ├── fixturegen/                # SwiftPM CLI: writes proto fixtures
│   ├── latency/                   # scripts to summarize latency CSVs
│   └── build-shared-xcframework.sh
└── .github/workflows/             # CI: proto + rules tests, Android build, Apple build
```

### Why these choices

- **Root Gradle build** for all Kotlin (shared KMP + Android modules): one version catalog, one `./gradlew test`.
- **Apple app consumes the KMP module** through the standard Kotlin direct integration (an Xcode build phase calling `embedAndSignAppleFrameworkForXcode`). Fallback: a prebuilt XCFramework from `tools/build-shared-xcframework.sh` as a SwiftPM binary target. Optional: SKIE for nicer Swift APIs from Kotlin sealed classes and coroutines.
- **A checked-in `RuneRaid.xcodeproj`** (first generated with XcodeGen from `project.yml`), so the repo opens directly in Xcode and Apple's Xcode agent skills can work on the real project.
- **Protobuf codecs stay native** (swift-protobuf on Apple, Wire or javalite on Android) so each app's networking code is idiomatic; fixtures prove both sides agree.
- **StreamHub wrapper on each platform** hides the Data Streams preview API behind one small interface, so API changes during the preview touch one file per platform.

### Platform targets (prototype)

| App | Min OS | Notes |
| --- | --- | --- |
| RuneRaidHost | iPadOS 17, macOS 14 | One multiplatform SwiftUI target; SpriteKit via `SpriteView` |
| RuneRaidPlayer | iOS/iPadOS 17, macOS 14 | One multiplatform target: iPhone (portrait), iPad (any orientation), Mac |
| Android client | minSdk 29, target latest | AGSL effects only on API 33+, with a plain fallback. Ditto 5.2.0 itself needs minSdk 24 and pulls `kotlin-stdlib` 2.3.21 → use Kotlin 2.3.21+ and coroutines 1.9+ (checked in the published package) |

Confirm Ditto 5.2's required permissions (Bluetooth, local network/Bonjour, nearby Wi-Fi, macOS sandbox entitlements) from Ditto's install docs before Phase 0 ends.

### Secrets and config

- Ditto database ID and token live in `apple/Config/Secrets.xcconfig` and `android/local.properties`, both git-ignored, with checked-in `*.example` files.
- `ngn_data_streams_enabled = true` is set in one place per platform (inside StreamHub's Ditto setup).

---

## The StreamHub interface (both platforms)

One small API, the same shape in Swift and Kotlin:

```
StreamHub
  start(role: host | player | arenaPeer)
  bind(topics: [rr_ctrl reliable, rr_live unreliable])          // host and arena peers
  connect(peerKey, topics) with retry + backoff (250 ms → 4 s)   // players and arena peers
  send(peer, topic, Envelope)                                    // seq stamped automatically
  incoming: stream of (peer, topic, Envelope)                    // queued off the driver thread
  peers: live list with state, RTT, transport, last-seen
  metrics: msgs/sec per topic, RTT samples → CSV
```

Built-in behaviors (from the Data Streams docs): connecting side sends Hello first; dedupe by id on reliable, drop stale seq on unreliable; Ping every 1 s and drop a peer after 3 s of silence; never connect from a presence callback; strong references held to every stream and acceptor.

---

## Phases

Each phase ends with something you can run and a written exit check.

### Phase 0 — Repo foundation

- [x] `git init` and first commit (2026-11-17).
- [x] Root README, `.gitignore` (Xcode, Gradle, secrets, generated project), `.editorconfig`.
- [x] `AGENTS.md` (imported by `CLAUDE.md`): build/test commands, "never edit generated code", where proto and balance live, how to run each app, and the agent-skill rules from 08-agent-skills-testing.md.
- [x] Ditto skills installed in the repo at `75f83fed` (`tools/install-ditto-skills.sh`) and linked for Claude Code.
- [x] Ditto setup, permissions and entitlements done **from the skills** (swift-sdk, kotlin-sdk, native-app-config); log any findings.
- [x] Root Gradle build with `shared` (KMP module) and `android/app` (Compose diagnostics screen). Debug and minified release build verified; `:shared:jvmTest` passes.
- [x] `apple/project.yml` with RuneRaidHost (iPad + Mac) and RuneRaidPlayer (iPhone + iPad + Mac), each showing a diagnostics screen. `RuneRaid.xcodeproj` checked in. All 6 Apple builds pass (`tools/build-all.sh`, 2026-11-17).
- [x] Ditto SDK 5.2.0 added on both platforms; apps start Ditto with Data Streams enabled and log their peer key. Verified on Mac, iPad Pro 11, iPhone 14 and Pixel 10a, all connected to each other (2026-11-17).
- [x] Move `docs/proto/` → `proto/`.
- [x] CI workflow written (`.github/workflows/ci.yml`). Deferred: no remote yet; `tools/build-all.sh` is the local gate.

**Exit:** all three apps launch on real devices and log a Ditto peer key; CI green.

### Phase 1 — Message contract

- [x] Codegen wired: SwiftPM protobuf plugin in `RRProto` (swift-protobuf 1.41.0, builds its own protoc); Wire 7.2.2 in `android/proto`.
- [x] `tools/fixturegen` writes one `.bin` + `.expected.json` per message: all 24 Envelope bodies plus 4 edge cases (28 fixtures); `--check` fails when stale.
- [x] Swift and Kotlin tests decode every fixture and compare it with the expected JSON; both re-encode to identical bytes; Kotlin also checks every body has a fixture.

**Exit:** fixture tests pass on both platforms in CI. ✅ Passing locally in `tools/build-all.sh` (2026-11-17); CI deferred.

### Phase 2 — Shared rules engine (KMP)

- [x] `balance/balance.json` with 2 classes (Warrior, Mage), 6 cards, 1 grunt, timings (weakness 2.0/1.5 s, combo 1.0 s, power refill 1/s).
- [x] Rules: damage, weakness windows, power bar, freeze, one combo (Shatter), seeded RNG.
- [x] JVM unit tests for each rule.
- [x] Called from the Android app and from Swift in RuneRaidHost (prove the bridge works).

**Exit:** `./gradlew :shared:jvmTest` green; both apps print a damage result from the shared engine. ✅ Passed 2026-11-17 (41 tests; Mac host and Pixel minified release print the result).

### Phase 3 — Stream spike (the big risk)

- [x] StreamHub on both platforms (interface above).
- [x] Host: binds topics, shows a **join code**, writes a `tables` document with its peer key.
- [x] Players: enter the code, look up the host in `tables`, connect, send Hello.
- [x] Players send Aim at 15 Hz while dragging; host draws a dot per player.
- [x] Ping/Pong RTT logged to CSV on every device; "Show the mesh" overlay on the host.
- [x] Transport demo control: host switches the whole table between All / Wi-Fi / P2P Wi-Fi / Bluetooth (plus a 20 s tour); live RTT graph per player.
- [ ] Test matrix: iPad + iPhone + Pixel; Wi-Fi on vs off (BLE only); same room vs across a large room. Same room, Wi-Fi on and Bluetooth only: done 2026-11-17. Large room: pending.
- [ ] Write results to `docs/latency.md` (median and p95 RTT per transport). Runs 1–3 done 2026-11-17; large-room runs pending.

**Exit:** three devices connected with Wi-Fi off, dots move smoothly, latency numbers recorded. **Decision point:** keep or adjust the 1.0 s combo window and 1.5 s / 1.0 s catch windows.

### Phase 4 — "One room" Raid slice

- [x] Host: SpriteKit scene at 480×360 (nearest-neighbor scaling), one gray-box monster with weakness glow, HP bar, damage numbers, party lineup.
- [x] Phone (SwiftUI + Compose): monster strip, power bar, hand of 4, drag-and-flick casting with tap fallback.
- [x] Cast → CastResult (reliable); State at 10 Hz (unreliable); host owns damage and power via the shared rules.
- [x] Shatter combo between two players, judged by arrival order.
- [x] Portrait picker stub (4 placeholder portraits) on join.

**Exit:** two or three people kill a monster together and can land a Shatter combo; quick feel check on combo timing. Mechanics verified 2026-11-17 with auto-play on iPad host + iPhone + Pixel (Shatters across iOS and Android); the human feel check is still to do.

### Phase 5 — 1v1 Arena spike (true peer to peer)

- [x] Arena lobby via an `arenaMatches` document (create / join, format 1v1).
- [x] Pair rule: both phones bind; smaller peer key connects and sends ArenaHello first.
- [x] ArenaState at 10 Hz both ways; ArenaCast → target applies → ArenaHit back.
- [x] Weakness glow on each portrait; INCOMING warning from ArenaAim.
- [x] Multi-hop check: two phones out of range with a third Ditto peer between them.

**Exit:** an iPhone and a Pixel duel with no host; the multi-hop path works and shows up in RTT. ✅ 2026-11-17 (auto-play): direct duel, and a duel with no common transport (iPhone Bluetooth only, Pixel Wi-Fi only) relayed through the iPad; RTT in `docs/latency.md`. "Out of range" was simulated with transport settings at the desk.

### After the prototype

Continue with 06-build-plan.md: full combat (all classes, catch moments, loot), run structure (doors, wings, bosses, Interrupt), persistence and leaderboard, 2v2 Arena with items and stuns, art pass, booth test.

---

## Working with AI coding tools

**Agent skills under test:** all Ditto code is written using Ditto's agent skills (swift-sdk, kotlin-sdk, data-streams, native-app-config, ditto-mesh-networking, sync-subscriptions, write-dql, data-modeling). Phase 0 installs and pins them and copies the agent rules from [08-agent-skills-testing.md](08-agent-skills-testing.md) into `CLAUDE.md`. Every phase's exit check adds: **skill findings for this phase are logged in `docs/skill-findings/`, or "none found" is recorded.**


- Keep `AGENTS.md` current: build/test commands, folder map, and rules such as "messages only change in `messages.proto`", "game numbers only change in `balance.json`", "rules logic only in `shared/`".
- One phase per branch; each phase's checklist becomes the task list.
- Generated code (protobuf output, the Xcode project) is never edited by hand.
- Art generation (Retro Diffusion / PixelLab MCP servers) stays out of the prototype until the art pass.

## Hardware for the prototype

- 1 iPad (host), 1 Mac (host/leaderboard testing), 2 iPhones, 2 Pixels (one mid-range or older). Simulators and emulators don't help with Bluetooth; use real devices for Phases 3–5.
