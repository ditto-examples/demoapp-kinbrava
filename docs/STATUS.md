# Status — handoff (2026-11-17)

Where the Rune Raid prototype stands, for the next agent session (Claude Code on the Mac).
Read `AGENTS.md` first, then this file, then `docs/07-prototype-plan.md` (Phase 0 checklist).

## Host split view, inspector and support bundle (2026-11-18)

- **Layout:** the host is a `NavigationSplitView`. The **main view** (left; join code, Start room, NETWORK card, players by hero name, event log, mesh graph icon top right) can be hidden with the sidebar button and starts open. The **detail view** (right) is the raid scene, 98% of the column, aspect-fit, with no visible bars. The old MESH GRAPH text button and the P1–P4 labels are gone (scene included). Details: `docs/guide/06-game-flow-and-screens.md` §Host.
- **New join code:** NEW CODE under the join code (with a confirmation) rewrites the `tables` document's `joinCode` and the host presence metadata. Seated players stay connected. Verified on the iPad simulator (RTRF → FPEV, scene text follows); not yet tested with a player joining by the new code.
- **Inspector Peers tab:** Edge Studio's Peers cards in the game's style: Edge Studio colors inside the pixel card frame, Pixelify text, hero portraits / class / raid icons and pixel radio icons. Only peers connected right now get a card. Verified on iPad (5 peers, live sync rows) and on the Mac host through the accessibility tree (2 connected peers; before the filter it also listed 9 peers with no live link).
- **Mesh graph on the Mac:** it is no longer a fixed-size sheet. `meshGraphCover` puts it over the whole window below the title bar and toolbar (host and player); Escape and CLOSE dismiss it. iOS keeps the full-screen cover. Checked on the Mac host through the accessibility tree (window-sized, Escape closes it); the look was confirmed by hand.
- **Start room / New code:** pixel-art buttons on one row under the join code.
- **Network sheet:** the players' sheet, shared as `TransportSheet`, and nothing else. On the host the toggles set the host's own radios. The old whole-table picker (`TransportPicker`) is removed. Table-wide switching remains only as the `RR_TOUR=1` test switch (`TableHost.setTour` / `setTableTransports`).
- **Inspector** (toolbar button, off by default): App Info (versions, peer key, paths, Ditto log level, GENERATE SUPPORT BUNDLE), Ditto Logs and App Logs terminals. App `print`s now go through `AppLog.log` (still printed), in both apps.
- **Support bundle:** `system_request_support_bundle()` → attachment fetch → tar + app log + app info, zipped and saved where the person picks. Logged as SF-015.
- **Verified:** iPad Pro 13" simulator. Split view, inspector tabs with live Ditto logs, network sheet toggles applied on CLOSE, and a bundle saved to On My iPad with the expected contents. All 12 `tools/build-all.sh` builds pass. Mac host checked with System Events (inspector tabs, live Ditto logs, NEW CODE, mesh graph size and Escape). Scene with a seated player checked on iPad (hero name "Bran" in seat and player card).

## Mesh graph (2026-11-17)

- **What:** a port of Ditto Edge Studio's presence viewer, always showing the full mesh (no "direct only" mode). Opened from a pixel-art graph icon (`art/icons/presence.png`) next to the player's cog, and on the host from the icon top right of the main view (it replaces the old "Show the mesh" text overlay). Full screen, CLOSE to dismiss. Everything in Pixelify Sans and the game palette.
- **Nodes:** players in a lobby or game are their hero (portrait in a frame + name, YOU on this device); players on the menu are Edge-Studio pills with their **device code** (`#K7Q2`, random per install, shown on the intro screen as "THIS DEVICE · #K7Q2"); the host is a gold "HOST · ABCD" pill; Ditto Cloud appears if this device has a server link.
- **Kept from Edge Studio:** BFS ring layout with expanded packing, per-transport line colors + dash patterns, parallel-edge fan-out, outward arcs, legend, pan / drag nodes / pinch / scroll / +− zoom with %, reset, focus mode with banner, detail card (peer key, OS, SDK, cloud link, compatible, metadata, sync rows from `system:data_sync_info`, "Focus this peer"), peer search with dimming, background motes (toggle, idle freeze), controls toggle, 250 ms presence throttle, Escape on Mac. Added: auto-fit as peers come and go (until you zoom/pan; Reset re-enables), and tapping your own node opens its card.
- **Presence metadata contract** (both platforms): players `{name, class, portrait, code, at}` with `at` ∈ `menu|lobby|raid|arena`; hosts `{role: "host", code, table}`. A change (e.g. leaving a lobby) reaches open graphs live.
- **Code:** Apple `apple/Packages/RRNet/Sources/RRNet/MeshGraph/` (model + layout, SpriteKit scene/nodes, view model, view); Android `android/app/.../android/presence/` (screen, graph, layout copied from Edge Studio) and `android/net/.../MeshPresence.kt` (snapshots). Test switch `RR_MESH=1` opens it at launch (Apple).
- **Verified:** iPhone 18 Pro simulator with a Mac host, a Mac player and a second simulator: heroes, LAN + P2P Wi-Fi lines, focus, detail card with live sync rows, search, hero→code pill on leaving a lobby. Mac host/player and iPad builds pass; the Mac rendering and mouse/scroll/Escape weren't driven in a test.
- **Skill findings:** SF-013 (swift-sdk has nothing on `system:data_sync_info`), SF-014 (Android: a second presence collector gets no first graph; seeded with the current graph).
- **Android verified** on the emulator with one remote peer: open/close, code on the join screen, hero and pill looks for the local node, LAN line, focus, detail card with sync rows, search, zoom, pan, reset. Not driven: pinch, node drag, host pill, multi-peer graphs.

## Art, font and heroes (2026-11-17)

- **PixelLab art** (`art/`, `tools/art/`, see `docs/05-art-direction.md`): 24 portraits (320×320), 16 monsters (256×256), 4 room backgrounds, mode and class icons, and UI panels (hero card frame, pixel button, spellbook page, all 9-slice). Installed into both apps by `tools/art/install_art.py`.
- **Font:** Pixelify Sans everywhere (Apple `Font.px(...)`, Android `Pixelify` typography).
- **Heroes:** players make named heroes (name, class, portrait) on a spellbook page and pick one from "YOUR HEROES" cards on the main screen; several heroes per device, stored locally (`CharacterRoster`, Swift and Kotlin). The selected hero's name/class/portrait go into **Ditto presence peer metadata**; hosts, the mesh overlay and Arena opponents show that name. Name rules are shared Kotlin (`PlayerNames`). A metadata change reaches connected peers live (SF-012). Join and Create match need a hero.
- **Network sheet (players):** pixel cog, top right → a sheet with Wi-Fi / P2P Wi-Fi / Bluetooth pixel toggles (any mix, at least one on; radios Ditto didn't start with are greyed). Close saves the choice (`TransportSet`, UserDefaults / SharedPreferences) and applies it with read-modify-write `updateTransportConfig`; it's re-applied at every launch. The host's table-wide switch still overrides it, and the 8 s safety net now returns to the player's own choice instead of All. The old NETWORK section at the bottom is gone (its host link card is in the sheet).
- **Lobby (players, after Join):** "LOBBY · TABLE ABCD", every seated hero as a framed card (name from presence metadata, sent by the host in `HeroState.name`; one row, compact cards at 4 players), and "YOUR CONNECTION TO THE HOST": big ping, link type, the host's gold line graph (60 s, dashed 100 ms line), median / worst / jitter / messages per second. LEAVE (pixel button next to the cog) disconnects; before the room starts the host frees a seat after 5 s without streams. Hero is locked once joined. Verified with 4 clients: Mac player, iPhone 18 Pro, iPhone 17e simulators and the Android emulator.
- **Android emulator against a Mac host:** the emulator can't discover peers over mDNS; start the host with `RR_TCP_LISTEN=4040` and the app with `--es tcpConnect 10.0.2.2:4040` (TRANSPORTS_DISCOVERED_PEERS, type force).
- Test switches: `RR_HERO=Name`, `RR_RENAME_AFTER=20:Beta`, `RR_HOST_CODE=ABCD` (Apple); `--es hero Name` (Android).

 — rules, messages and both apps done; device test pending

**Full combat (2026-11-17):**
- **Rules (shared Kotlin, 94 JVM tests):** all 4 classes with 6-card Raid decks (24 cards) plus the 3 Arena-only self-heals; Divine Shield replaces Blessing. Card effects are data in `balance.json` (block, dodge, guard, taunt, poison, mark, party heal, heal catch, power gift, revive, backstab, always-weak). All four cross-player combos: Shatter, Steam Burst (ice then fire, 25 to all), Toxic Flare (fire on poison: the rest of the poison lands now), Judgment (a hit on another player's Radiant Mark: +100% instead of +50%). Monsters come from the current wing (4 wings, 3 grunts + 1 elite each); a monster's weaknesses come from its wing.
- **Raid room:** 1–3 monsters per room by party size (brackets in `scaling.brackets`), each attacking a random standing hero every 5–7 s (1–2 players) or 4–6 s (3–4 players) (frozen monsters wait). Shield Wall / Divine Shield block and Shadowstep dodges the next hit within 4 s; Guard Ally takes a teammate's next hit at half damage; Taunt draws the next attack. 0 HP = knocked down for 8 s, back at 25 %; Revive gets them up now. Heal: the recipient's phone gets a catch prompt (1.5 s timing bar): perfect 45 %, caught 30 %, missed/no answer 15 %. Room kinds cycle normal → treasure → elite (`raid.roomCycle`) until door votes exist: treasure rooms have weaker monsters, heal the party 30 % and drop 1–2 potions (first tap on any phone wins, judged by arrival order); elite rooms add the wing's elite and score ×1.5. Scoring per the design table (kills, weakness hits, combos, clean rooms, loot).
- **Arena:** the same cards work 1v1 (`ArenaHero.deck`: teammate-only cards dropped, Heal heals yourself 30 %, plus the class's Arena card); shields and dodges block, Taunt reflects half of the next hit (`ArenaHit.reflected`), poison ticks on the target, Siphon heals the attacker, marks boost the next hit.
- **Messages:** new `Hurt` (27), `Healed` (28), `HeroState` / `LootDrop` in `State`, combos/kills/catch_id in `CastResult`, room kind in `PhaseChange`, `ArenaHit.reflected`, cast outcomes NO_TARGET / KNOCKED_DOWN. 31 fixtures.
- **Host scene:** up to 3 monsters with glow, frost, POISONED / MARKED, elite ★; party lineup with HP and power bars and SHIELD / DODGE / TAUNT / GUARD / DOWN tags; monster lunges, hit / block / dodge numbers, heals, all four combo banners, potions, score.
- **Phones (SwiftUI + Compose):** 4-class picker; monster list (tap to target; drag-release picks the monster under the finger); party strip (tap a teammate for support cards; "Cast on me" for self cards); your HP and knocked-down state; hit feedback with a buzz; heal catch overlay (tap or swipe up in the gold zone); potion buttons; card faces show a one-line effect from the shared `CardText`.
- **Not in this milestone:** bosses, telegraphs, Interrupt and the dive-behind catch (milestone 5, Run structure); Guard Ally on grunts applies without a dive. Typed names and the ready countdown are also milestone 5.
- **Verified (auto-play, 2026-11-17):** Mac host + Mac player (Cleric) + iPhone simulator (Rogue), 12 rooms: normal / treasure / elite cycle, Judgment combo, Backstab ×2, Radiant Mark +50 %, heal catches answered on the other phone, monster hits and "Healed" feedback on the phone, clean-room and elite ×1.5 scoring. Screens checked by simulator screenshot. All 12 `tools/build-all.sh` builds pass.
- **Gotcha fixed:** a Kotlin enum value named `SELF` crashes the Apple apps at launch (Kotlin/Native exports it as `self`, shadowing NSObject's `-self`: endless recursion in `getOrCreateClass`). It's `CardTarget.CASTER` now (JSON still `"self"`). Avoid Kotlin names that clash with NSObject (`self`, `description`, `hash`, `class`) in anything Swift sees.
- **Still to do:** the physical devices (iPad host, iPhones, Pixel; none were attached), including Android, and a by-hand play test.

### Phase 5 (1v1 Arena spike) — done with auto-play

**Phase 5 (2026-11-17):**
- **Rules (shared Kotlin):** `ArenaHero` (each phone's own hero: arena HP, power, hand, weakness glowing 2 s on / 2 s off from `arenaWeaknesses`; `prepareCast` on the attacker, `receiveHit` on the target at arrival, tallies for results) and `ArenaRules` (result by KO, else HP %; pair rule). `balance.json` gained an `arena` block (3-minute match, 3 s countdown, glow timings) and per-class `arenaWeaknesses`. 63 JVM tests.
- **Lobby:** `arenaMatches` documents, `_id` {eventId, matchId}, `players` and `results` maps keyed by playerId; each phone upserts only its own key (`INSERT … ON ID CONFLICT DO UPDATE`), and the per-key MAP merge kept both entries. Players see "open matches nearby" and tap Join; creators can cancel. Hosts subscribe to `arenaMatches` too so they can relay it.
- **Streams:** a separate `StreamHub` (role arena) per match; both phones bind, the smaller peer key connects and sends ArenaHello, the other answers; 3 s countdown; ArenaState ~10 Hz, ArenaAim while dragging (INCOMING banner on the target in the card's element), ArenaCast → target applies → ArenaHit, ArenaKo; results written to my own key.
- **Screens:** Raid / Arena switch on the player (SwiftUI + Compose); Arena lobby, waiting, countdown, duel (opponent portrait with weakness glow ring, HP, timer, INCOMING, your HP / weakness / power / hand, drag-up or tap-then-target casting), result.
- **Verified (auto-play):** iPhone vs Mac, iPhone vs Pixel direct (median 19–35 ms), and iPhone (Bluetooth only) vs Pixel (Wi-Fi only) relayed through the iPad (median 87–100 ms, p95 ~160 ms, "routed"). Both phones agree on the winner every time.
- **Not done (prototype scope):** items, stuns, 2v2, self-heal cards, real out-of-range test with distance.
- Test switches: Apple `RR_ARENA=create|join` (+ `RR_AUTOPLAY`, `RR_CLASS`, `RR_TRANSPORTS`); Android `--es arena create|join`.

### Phase 4 (Raid slice) — playable; human feel check pending


**Phase 4 (2026-11-17):**
- **Rules (shared Kotlin):** `RaidRoom` (seats with power bar and hand, cast = power check → damage/freeze/Shatter, room cycle with a 3 s pause, `view()` for State) and `Hand` (hold 4, played card to the bottom). `balance.json` now has wire ids for cards and monsters, a `raid` block (hand size 4, next-room delay), and Fireball + Blizzard so the Mage has a real hand of 4. The Warrior deck is still 3 cards (its other design cards need monster attacks). 55 JVM tests.
- **Host (iPad/Mac):** SpriteKit scene at 480×360 (`RaidScene`): gray-box monster with weakness glow, frost overlay, HP bar, damage numbers, SHATTER! banner, combo counter, aim reticles, party lineup with placeholder portrait and power bar. `TableHost` seats players on Hello, answers Cast with CastResult (dedupe by cast_id), sends a tailored State to each phone at 10 Hz, PhaseChange on each room. RRNet can't link the Gradle-built RRShared, so it defines a `RaidRules` protocol and the host app adapts the Kotlin `RaidRoom` to it (`RuneRaidHostApp.swift`).
- **Phones (SwiftUI + Compose):** join with class (Warrior/Mage) and one of 4 placeholder portraits; monster strip (HP, glowing weakness with word + icon, FROZEN hint), cast feedback, power bar that refills between States, hand: drag a card up or flick it to cast, or tap a card then the monster (also an accessibility "Cast" action); aim reticle on the host while dragging. Network details folded into a "NETWORK" section.
- **Verified:** iPad host + iPhone 14 (Warrior) + Pixel 10a (Mage) with auto-play: 31 casts, 10 kills, 9 Shatters in 60 s, combos judged by arrival order across iOS and Android. Screens checked with `RR_SNAPSHOT=1` / `adb exec-out screencap`.
- **Still to do for the Phase 4 exit:** two or three people play it by hand and judge the 1.0 s combo window (auto-play reacts within ~100 ms, people won't).
- New test switches: Apple `RR_AUTOSTART=1` (host starts when the first player joins), `RR_AUTOPLAY=1`, `RR_CLASS=warrior|mage`, `RR_SNAPSHOT=1` (iOS: window PNG every 10 s to Documents/snapshots); Android `--es classId mage --ez autoPlay true`.

### Phase 3 (stream spike) — done except the large-room runs


**Phase 3 (2026-11-17):** StreamHub on both platforms (`apple/Packages/RRNet/Sources/RRNet/StreamHub.swift`, `android/net/.../StreamHub.kt`), same behavior: host binds `rr_ctrl` (reliable) + `rr_live` (unreliable); players connect with backoff 250 ms → 4 s and send Hello first; seq dedupe; Ping every 1 s both ways; streams closed after 3 s of silence; RTT CSV on every device; stats line in the console every 5 s.

- **Host** (RuneRaidHost, Mac/iPad): shows a 4-letter join code, writes `tables` {`_id`: {eventId: "dev", tableNo}, hostPeerKey, joinCode, status, updatedAt}, assigns slots on Hello (Welcome back), draws one dot per player from Aim, peer table with RTT/transport/msgs per second, "Show the mesh" toggle.
- **Players** (RuneRaidPlayer on iPhone/Mac, Android app): subscribe to `tables` for the event, observe by join code, connect, drag on the pad → Aim at 15 Hz. New `:android:net` module holds DittoService (moved from the app), StreamHub, TableClient.
- **Verified 2026-11-17:** Mac host + iPhone 14 + Pixel 10a at one desk, Wi-Fi on: both phones connected, Aim 14–16/s at the host from each, RTT median 9 ms (iPhone) / 42 ms (Pixel). Pixel kill → host closed its streams after 3 s → relaunch reconnected. Numbers in `docs/latency.md`.
- **SF-011 (S1):** Data Streams fail in server mode (Ditto server + development token): no NGN X.509 identity from the server (`MissingIdentity`, `no server certificate chain resolved`, `Rejected(PeerNotFound|HandshakeFailed)`). Apps now default to small peers + offline license; server sync is off until that's solved (opt in: `RR_USE_SERVER=1` / `dittoUseServer=true`).
- **iPad host runs (2026-11-17):** Wi-Fi on and Bluetooth only (Ditto Wi-Fi transports off in the app via `RR_TRANSPORTS=ble` / `--es transports ble`), iPad + iPhone 14 + Pixel 10a. Bluetooth only works across iOS/Android: Pixel ↔ iPad median ~105 ms, p95 ~170 ms; iPhone ↔ iPad ~58 / ~100 ms. Pixel ↔ iPad with Wi-Fi on was worse (median ~230 ms, p95 ~1 s); Run 6 traced it to Bluetooth running alongside Wi-Fi: Pixel on Wi-Fi LAN only gets median 18 ms, p95 ~90 ms. Phase 4 options in `docs/latency.md`. Tables in `docs/latency.md`.
- **Still to do for the Phase 3 exit:** the large-room runs (needs someone to carry devices). Combo/catch windows: keep (see `docs/latency.md`). Xcode GUI builds will ask once to trust the swift-protobuf plugin (RRNet now depends on RRProto); command-line builds pass `-skipPackagePluginValidation`.
- **Transport demo control (2026-11-17):** host "TRANSPORTS · WHOLE TABLE" picker (All / Wi-Fi / P2P Wi-Fi / Bluetooth) sends `SetTransports` (new message, field 40) to every phone, then switches the host 0.4 s later; phones joining a switched table get the table mode after Welcome. Each phone also has its own picker. "Tour" toggle (or `RR_TOUR=1`) cycles the table through all four modes, 20 s each. Host shows a card per player with big RTT, link names and a 60-second RTT graph; phones show the same for the host. Safety net: after a table switch, a phone that can't reach the host for 8 s reverts to All (needed for P2P Wi-Fi, where Android's Wi-Fi Aware can't reach an Apple host). "All" restores the transports Ditto started with. Verified on iPad host + iPhone 14 + Pixel 10a through two full tours: streams mostly survive a switch (Ditto reroutes); Wi-Fi: iPhone 5–15 ms, Pixel 12–16 ms; Bluetooth: 30–100 ms; P2P Wi-Fi: iPhone stays on, Pixel drops, reverts, and rejoins on the next mode (~17 s, mostly Bluetooth discovery).
- Test switches: Apple `RR_JOIN_CODE=ABCD RR_AUTOAIM=1 RR_TRANSPORTS=ble|lan|p2p RR_TOUR=1` (host) (scheme environment or `devicectl … -e`), Android `adb shell am start -n com.ditto.runeraid/com.ditto.runeraid.android.MainActivity --es joinCode ABCD --ez autoAim true --es transports ble|lan|p2p`.

### Phase 2 (shared rules) — done

**Phase 2 (2026-11-17):** `balance/balance.json` holds every game number: Warrior and Mage, 6 cards (Cleave, Shatter Strike, Flame Brand, Firebolt, Frost Lance, Arcane Spark), 1 grunt (Spore Toad, weak to Fire then Ice), weakness 2.0 s glow / 1.5 s dark, combo window 1.0 s, power 0–10 starting at 5, refilling 1/s. The `:shared` build embeds the file as a generated Kotlin constant, so every platform reads the same data without file access. Rules in `shared/src/commonMain/.../rules/`: `Balance` (parse + validate, kotlinx-serialization 1.12.0), `Weakness`, `PowerBar`, `Combat` (damage, freeze, Shatter), `Scaling`, `SeededRng` (SplitMix64, checked against reference values). 41 JVM tests. Mac host and Pixel (minified release) both print the engine's result at launch: `Spore Toad 84 HP; Frost Lance 36 (weakness), Cleave 24 (shatter), 24 HP left`.

Design calls made in code (revisit in playtests): the Shatter combo needs a Physical hit from a *different* player within 1.0 s of the freezing hit. Shatter Strike shatters any frozen target (×2, ends the freeze) but only scores as a combo under that same rule. A new freeze extends the old one and resets who set up the combo. A frozen monster doesn't attack; its weakness cycle keeps running. Multipliers stack (weakness ×3 × shatter ×2). Time is host milliseconds; the host applies casts in arrival order.

**Phase 1 (2026-11-17):** `messages.proto` generates Swift (`apple/Packages/RRProto`, swift-protobuf 1.41.0) and Kotlin (`android/proto`, Wire 7.2.2). `tools/fixturegen` writes 28 fixtures to `proto/fixtures`. Swift and Kotlin both decode every fixture to the expected values and re-encode identical bytes. All of it runs in `tools/build-all.sh`. Not yet used by the apps: RRProto joins the Xcode project and `:android:proto` joins the Android app in Phase 3. Xcode will then ask once to trust the swift-protobuf plugin; `xcodebuild` will need `-skipPackagePluginValidation`.

### Phase 0 (repo foundation) — done except the iPad player permission check

**CI deferred (2026-11-17):** no git remote until the app does something worth showing. Use `tools/build-all.sh` locally instead. `.github/workflows/ci.yml` is ready for when a remote is added.

**Exit check:** all apps build, launch on real devices, show their Ditto peer key, and see each other as remote peers. CI green.

## Do this first

1. ✅ **`tools/build-all.sh` prints `ALL BUILDS PASSED`** (2026-11-17, Xcode 27.2). It builds:
   - `shared-jvmTest`, `android-debug`, `android-release` (Gradle)
   - `RuneRaidHost` and `RuneRaidPlayer` × iOS simulator, iOS device, macOS (xcodebuild)
   - Logs: `build/logs/<name>.log`; summary: `build/logs/summary.txt`.
2. ~~Make the first git commit~~ (done). Keep checking `git status` shows no `ditto.properties` or `apple/Config/Secrets.xcconfig`.
3. ✅ **Device run (2026-11-17):** Mac host, Mac player, iPhone 14 player and Pixel 10a all start Ditto 5.2.0 with Data Streams on, show their peer key, and connect to each other and to the Ditto server (see table below). Still to do: host and player on an **iPad**.
   Was: run on real devices (iPad + Mac host, iPhone/iPad/Mac player, Pixel) and confirm the Phase 0 exit check. Simulators/emulators have no Bluetooth.
4. Log any Ditto-skill problems in `docs/skill-findings/` (rules in `AGENTS.md`), then write the Phase 0 summary in `FINDINGS.md`.

## What is verified vs not

| Area | State |
| --- | --- |
| Shared KMP rules (`shared/`) | ✅ `:shared:jvmTest` passed (Linux build, 2026-11-16) |
| Android debug + minified release | ✅ Built on the Mac (2026-11-17, Ditto 5.2.0) |
| Apple host + player, all destinations | ✅ Built: iOS device, iOS Simulator, macOS (2026-11-17, Xcode 27.2). Needed `ARCHS=arm64` (SF-009) |
| Kotlin/Native `RRShared` framework for Apple | ✅ Built by the Xcode pre-build phase (`./gradlew :shared:embedAndSignAppleFrameworkForXcode`) |
| Runtime on devices | ✅ Mac host, Mac player, iPhone 14 player, Pixel 10a (2026-11-17). ⏳ iPad not run |

Direct connections seen in 60 seconds of logs (2026-11-17). Every pair connected; all four also connected to the Ditto server over WebSocket.

| | Mac host | Mac player | iPhone 14 | Pixel 10a |
| --- | --- | --- | --- | --- |
| Mac host | — | Wi-Fi P2P (AWDL), TCP | AWDL, TCP, Bluetooth | TCP, Bluetooth |
| Mac player | | — | AWDL, TCP, Bluetooth | TCP |
| iPhone 14 | | | — | TCP, Bluetooth |

## Setup already done

- **Versions:** Ditto 5.2.0 (Swift `DittoSwiftPackage` exact; Kotlin `com.ditto:ditto-kotlin`), Kotlin 2.4.21, AGP 9.5.1, Gradle 9.8.2, compileSdk 37 / targetSdk 36 / minSdk 29, iOS 17 / macOS 14.
- **Apple project:** `apple/RuneRaid.xcodeproj` is checked in and is the source of truth (first generated by XcodeGen 2.47.0 from `apple/project.yml`, which is now reference only — don't regenerate over the project).
  - `RuneRaidHost`: one target, iPad (landscape) + native macOS.
  - `RuneRaidPlayer`: one target, iPhone (portrait) + iPad (all orientations) + native macOS.
  - Mac entitlements per target (`*-macOS.entitlements`): sandbox, network client/server, Bluetooth. Xcode's `ENABLE_*` sandbox build settings were corrected to match (network in/out YES, Bluetooth YES, camera NO) — keep them in sync with the entitlements files.
  - `LD_RUNPATH_SEARCH_PATHS[sdk=macosx*] = @executable_path/../Frameworks` added so DittoSwift loads on macOS.
  - `DEVELOPMENT_TEAM` is set in the project (set in Xcode).
  - Pre-build phase runs Gradle → needs a JDK visible to Xcode (`JAVA_HOME`, e.g. Android Studio's JBR).
- **Ditto config (git-ignored):** `ditto.properties` (Android) and `apple/Config/Secrets.xcconfig` (Apple) hold the database ID, connect URL, **development token** (the portal's current name — never "playground") and optional offline license. `apple/Config/Shared.xcconfig` is committed and must stay blank. In xcconfig, URLs are written `https:/$()/…`.
- **Data Streams:** enabled with `ngn_data_streams_enabled = true` only (no env vars, `ngn_sync_enabled` left at default). Swift starts sync on a 64 MB-stack thread.
- **Agent setup:** `AGENTS.md` holds all instructions (`CLAUDE.md` imports it). Skills live in `.agents/skills/` (56: 8 pinned Ditto skills via `tools/install-ditto-skills.sh`, Xcode skills via `xcrun agent skills export`, Android skills via `android skills add --all`) and are symlinked into `.claude/skills/` by `tools/link-skills.sh`.

## Known gotchas (already handled — don't undo)

- **Android Studio: open the repo root**, not `android/` or `android/app`. The run configuration is `android.app`.
- **Pixel asleep or locked:** Android blocks app network access, so Ditto login fails with `dns error … failed to lookup address`. Keep the screen on while testing.
- On a fresh install, grant Bluetooth and nearby-devices permissions on Android, and tap Allow for Bluetooth and Local Network on iOS. Debug shortcut: `adb shell pm grant com.ditto.runeraid android.permission.<NAME>`.
- In `Secrets.xcconfig`, write the URL as `https:/$()/host`. `https://host` becomes `https:` (the app now says so).
- `NSBonjourServices` needs `_http-alt._udp.` as well as `_tcp.` with Data Streams on (SF-010). Still open: the macOS apps log UDP mDNS `NoAuth` every 5 seconds; they connect anyway.

- R8 release build needs the `-dontwarn` rules in `android/app/proguard-rules.pro` (SF-006).
- Current AndroidX needs compileSdk 37 (SF-007).
- Ditto 5.1+ is arm64-only: pass `ARCHS=arm64` to `xcodebuild` for generic Simulator/macOS destinations. The project also sets it, but SwiftPM packages (RRNet) ignore that (SF-009).
- `DittoStatus` is `@MainActor`; create it inside main-actor code, not as a default argument.
- After opening the project, Xcode may add `ENABLE_*` sandbox settings with network/Bluetooth **off** — check them if Mac sync fails.

## Skill findings so far (`docs/skill-findings/FINDINGS.md`)

| ID | Sev | Status | Summary |
| --- | --- | --- | --- |
| SF-001 | S3 | Observed | Skills say Ditto doesn't document Swift Data Streams; the docs now do |
| SF-002 | S3 | Deprioritized | Kotlin 5.1.0 floor cites docs that now say 5.2.0 (irrelevant: we use latest) |
| SF-003 | S2 | Observed | Kotlin 5.2.0 sample uses deprecated NGN parameter names / env vars |
| SF-004 | — | Not a bug | `ngn_sync_enabled = false` matches the documented default |
| SF-005 | S3 | Observed | agent-skills issue template has no 5.2.x option |
| SF-006 | **S1** | Verified | Minified Android release fails in R8 with only the documented keep rules |
| SF-007 | S3 | Verified | "Pin compileSdk 36" conflicts with current AndroidX (needs 37) |
| SF-008 | S3 | Observed | Kotlin skill calls the development token a "playground" token |
| SF-010 | S2 (provisional) | Observed | With Data Streams on, Ditto also uses `_http-alt._udp.`; skills declare only `_tcp.` (macOS `NoAuth` still unexplained) |
| SF-009 | S3 | Verified | arm64-only note omits generic macOS builds and that `ARCHS` must be on the `xcodebuild` command line |
| SF-011 | **S1** | Verified | Data Streams fail in server-connected mode; skills show small-peers only |
| SF-012 | S3 | Verified | Kotlin skill says peer metadata only goes out at handshake; changes reach peers live |
| SF-013 | S3 | Verified | swift-sdk has nothing on `system:data_sync_info` |
| SF-014 | S2 | Observed | Kotlin: a second `presence.observe()` collector gets no first graph for seconds |

Full list: `docs/skill-findings/FINDINGS.md`.

Ready to file at getditto/agent-skills: SF-006 first, then SF-001, 003, 005, 007, 008, 009.

## Open items after Phase 0

- Prune unrelated Android skills from `.agents/skills/` (cars, TV, glasses, LiteRT, ML Kit, etc.) and re-run `tools/link-skills.sh`.
- Phase 1: protobuf codegen (swift-protobuf, Wire/javalite) from `proto/runeraid/v1/messages.proto`, cross-platform fixtures.
- Then Phase 2 (shared rules), Phase 3 (Data Streams spike + latency), per `docs/07-prototype-plan.md`.

## Links

- Design docs: `docs/README.md` · UI mockups: https://claude.ai/artifact/2kx43SyThVKkDQxupKL1Wo
- Ditto Data Streams: https://docs.ditto.live/sdk/latest/sync/data-streams · Ditto skills: https://github.com/getditto/agent-skills
