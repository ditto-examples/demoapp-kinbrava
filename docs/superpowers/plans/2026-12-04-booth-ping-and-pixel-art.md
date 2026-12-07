# Tournament Booth Ping and Pixel-Art Redesign: Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The iPad booth shows every tournament person's ping to the iPad with a 60 s graph, and its registration, live match, bracket and champion screens are redrawn with framed cards over pixel-art backdrops.

**Architecture:**
- **Phones.** A registered phone keeps its existing tournament match link (`rr_ctrl` on the `.player` hub) open while its Tournament screen shows. A new pure rule, `TourneyLinkGate` (RRFormat and android/core twins), decides when, and a new link mode in `TourneyMatchClientCore` (twins) handles it.
- **Host.** The host's `TourneyMatchCore` answers such a phone with the new role `LINKED` (protocol 13), within a cap of 16 and never on Bluetooth only. It pauses those phones' pings while a match is counting down or live.
- **Ping data.** The host keeps timed ping samples per player (`PingTrack`, RRFormat) from a new `StreamHub` callback.
- **Screens.** New SwiftUI booth views draw the screens. Every word comes from the shared `HostText`. The bracket's geometry is a pure, tested `BracketLayout` (RRFormat).

**Tech Stack:**
- Swift / SwiftUI (RRNet, RRFormat);
- Kotlin Multiplatform (`shared`), android/core, android/net;
- protobuf (`proto/runeraid/v1/messages.proto`; Wire and swift-protobuf);
- Ditto 5.2.0 Data Streams;
- PixelLab through `tools/art/`.

**Spec:** `docs/superpowers/specs/2026-12-04-booth-ping-and-pixel-art-design.md` (approved by the owner 2026-12-04).

## Global Constraints

- **Order.** This work goes first, before the PvP hit-effects phase. It builds on the current uncommitted `pvp-tournament-rules` working tree. It takes **protocol 13**, with the history line "13: tournament booth ping (TourneyRole.LINKED)".
- **Words.** Every word the booth shows comes from shared Kotlin (`HostText` in `shared/.../tournament/Registration.kt`, `Ladder`, `Watch`), reached through the existing Swift adapters. No player-facing literal in Swift.
- **Names.** Players are named by hero name (fallback class), never "P<n>" or slots. Team names are "Vex & Mara".
- **Twins.** RRFormat ↔ android/core keep identical behaviour, with shared test vectors. The two `StreamHub`s change together, except for the host-only hooks in Task 4 (see Decisions).
- **Ping colours.** Green under 60 ms, yellow under 150 ms, red at 150 ms and up. These are `PingColor`'s existing steps; reuse it. The dashed graph line is at 150 ms.
- **Graph window.** 60 s, one-second bins, and a gap where there is no sample.
- **Link limits.**
  - Idle-link cap **16**. Fighters and watchers don't count against it.
  - On Bluetooth only (the same test as `TourneyMatchCore.effectiveWatchCap`), no idle links.
  - A refused phone tries again every **30 s** while its Tournament screen shows.
  - Idle links are not pinged while a match is counting down or live.
- **Unchanged.** The phones' screens, the Raid, the Arena and the staff controls' behaviour stay as they are. cppDitto must still compile when enabled.
- **Art.** PixelLab is approved for three booth backdrops only (hall, bracket, champion). Ask the owner before any other generation.
- **No commits during tasks.** Each "record the tree id" step uses the plan workspace's `snap.sh`. Never stage `ditto.properties`, `apple/Config/Secrets.xcconfig` or `local.properties`.
- **Devices.**
  - Every finished change ends on the physical lab devices.
  - Ask which devices are free before a device step.
  - Never uninstall apps. Back up and restore each device. Never use "iPhone Duo".
  - The iPad host ends launched with only `RR_HOST_CODE=LABX`, in RAID, nothing open.

## Decisions (made while planning)

1. **Wire format.** A new enum value `TOURNEY_ROLE_LINKED = 3` in `TourneyRole`, and nothing else on the wire.
   - A phone in link mode sends the existing `TourneyHello` (`watch = false`).
   - The host answers an entrant who is not a fighter in the active match with `LINKED` (within the limits). It answers a refusal (cap or Bluetooth) with `NONE` + `full = true`, and a non-entrant with `NONE`.
   - The spec allowed this one change; it makes protocol 13.
2. **Who is an entrant.** During registration, the live accepted entries of the open registration (`RegistrationView.accepted`, `TournamentHost`). Once running, the frozen bracket's people. This comes to `TourneyMatchCore` as a closure `linkContext: () -> TourneyLinkContext?`, so the engine needs no running tournament to answer a link hello.
3. **The phone in link mode** shows nothing new. On `LINKED` it stays connected and quiet, and the hub's 1 s Ping/Pong keeps the stream alive. On `NONE` (full or not) it closes the hub and says hello again 30 s later while the gate still says link. When its match is called, or WATCH is pressed, it moves to fighter or watch on the same hub, as watching does today.
4. **The host-only hooks.** `StreamHub.onRtt` and `StreamHub.skipPing` go on the Swift `StreamHub` only. The Kotlin `StreamHub` is never a tournament host, so a twin would be dead code. Recorded as a parity exception in guide 03.
5. **Ping samples are kept per player, not per peer** (`PingTrack`), so a player back on a new peer key continues the same graph.
6. **Bracket wording.** It keeps the shared round titles ("ROUND n", "FINAL") and the "Winner of x / y" placeholders that `Ladder.host` already produces. The mockup's "SEMI-FINALS" is not added.
7. **Large brackets.** Up to 16 entrants fit without scrolling. Above that, cards shrink to a floor of 70% size, then the bracket scrolls sideways, with the live match kept in view. It also scrolls vertically, because 16 round-1 cards don't fit the iPad's height at the 0.7 floor; the round titles stay pinned on top (Task 7 fix 1).

## Review Focus

1. **The same player on a new peer.** A phone whose stream drops and comes back with a new peer key must continue its own graph and not start a second one. Test: `aNewPeerKeyContinuesThePlayersTrack` (Task 4).
2. **Leaving and coming back to the Tournament screen.** The link closes, the graph shows a gap, and the link opens again on return. Test: `leavingTheScreenStopsTheLinkAndReturningStartsIt` (Task 2).
3. **A linked entrant whose match is called.** It becomes a fighter on the same hub with no gap in its graph, and stops counting against the idle cap. Test: `aLinkedEntrantCalledBecomesAFighterAndFreesItsPlace` (Task 3).
4. **The 17th idle phone is refused and gets in later.** It gets `NONE` + full; once a linked phone leaves, its next hello 30 s later is `LINKED`. Test: `theSeventeenthIdleLinkIsRefusedUntilAPlaceFrees` (Task 3).
5. **The host goes to Bluetooth only while entrants are linked.** The next hello of each linked phone is refused and no new links are made; back on LAN, phones link again within 30 s. Test: `bluetoothOnlyRefusesAndDropsIdleLinks` (Task 3).

---

### Task 1: Protocol 13 and the booth's shared words

**Files:**
- Modify:
  - `proto/runeraid/v1/messages.proto`: `TourneyRole` gains `TOURNEY_ROLE_LINKED = 3`, with a comment.
  - `apple/Packages/RRNet/Sources/RRNet/StreamHub.swift:141` and `android/net/.../StreamHub.kt` (`PROTOCOL_VERSION`): 12 → 13, plus the history line.
  - `shared/src/commonMain/kotlin/com/ditto/runeraid/tournament/Registration.kt` (`HostText` and its value).
  - The Swift host-rules adapter that maps `HostText`: `TournamentHost.swift` / `TourneyModel.swift`, wherever `HostText` fields are read today.
- Regenerate: `proto/fixtures`. Add one fixture `TourneyWelcome_Linked`.
- Test:
  - `shared/src/commonTest/.../tournament/RegistrationTest.kt` (or the existing HostText test file);
  - `apple/Packages/RRProto` and `android/proto` fixture tests.

**Interfaces:**
- **Produces:**
  - `RRTourneyRole.linked` (Swift) and `TourneyRole.TOURNEY_ROLE_LINKED` (Wire).
  - Protocol 13.
  - New `HostText` fields, all `String`, with these exact values:
    - `pingNotLinked = "not linked"`
    - `pingBluetooth = "Bluetooth only: no ping"`
    - `pingBusy = "no ping (busy)"`
    - `pingBot = "BOT"`
    - `pingLegend = "Ping, round trip to this iPad, last 60 s"`
    - `watchingStrip = "WATCHING ({n} of {cap})"`
    - `waitingForPartner = "WAITING FOR A PARTNER"`
    - `championsTitle = "CHAMPIONS"`
    - `championsLine = "{team} beat {other} in the final"`. In 1v1, `{team}` / `{other}` are hero names.
  - `fun Registration.watchingStripLine(n: Int, cap: Int): String`
  - `fun Ladder.championsLine(t: TourneyDoc): String?` (null until done).

- [ ] **Step 1: Write the failing Kotlin tests.**
  - `watchingStripFillsCountAndCap`: `Registration.watchingStripLine(2, 4) == "WATCHING (2 of 4)"`.
  - `championsLineNamesTheFinal`:
    - a done 2v2 doc where "Kai & Juno" beat "Vex & Mara" in the final gives `"Kai & Juno beat Vex & Mara in the final"`;
    - a done 1v1 doc gives `"Kai beat Vex in the final"`;
    - a running doc gives `null`.
  - `hostTextHasTheBoothPingWords`: each new field equals the value above.
- [ ] **Step 2: Run them and see them fail.** Run `./gradlew :shared:jvmTest --tests '*Registration*' --tests '*Ladder*'`. Expected: FAIL (unresolved references).
- [ ] **Step 3: Implement the fields and the two functions.** `championsLine` reads the final match's winner and loser through the same names `Ladder.host` uses.
- [ ] **Step 4: Change the proto and the protocol, then regenerate and check.**
  - Add the role and bump the protocol on both platforms.
  - Add a fixture generator case for `TourneyWelcome { role: LINKED }`.
  - Run `swift run --package-path tools/fixturegen fixturegen`, then `… fixturegen --check`. Expected: no diff on the second run.
- [ ] **Step 5: Run the tests.** Run `./gradlew :shared:jvmTest :android:proto:test && swift test --package-path apple/Packages/RRProto`. Expected: PASS.
- [ ] **Step 6: Map the new fields in the Swift adapter.** Map them the way the existing `HostText` fields are mapped, then build the host for the iOS simulator (AGENTS.md command). Expected: BUILD SUCCEEDED.
- [ ] **Step 7: Record the tree id.**

### Task 2: The phone's link rule (twins)

**Files:**
- Modify:
  - `apple/Packages/RRNet/Sources/RRFormat/TourneyMatchClientCore.swift`: add `TourneyLinkGate` beside `TourneyMatchGate` (line ~1238), plus the client core's link mode.
  - `android/core/src/main/kotlin/com/ditto/runeraid/net/TourneyMatchClientCore.kt`: the same.
- Test:
  - `apple/Packages/RRNet/Tests/RRFormatTests/TourneyMatchClientCoreTests.swift`;
  - `android/core/src/test/.../TourneyMatchClientCoreTest.kt`, with the same vectors.

**Interfaces:**
- **Consumes:** `TourneyRole.LINKED` (Task 1).
- **Produces** (Swift shown; Kotlin uses the same names):
  - `public enum TourneyLinkGate { public enum Action { case none, start, stop } }`
  - `public static func decide(screenActive: Bool, entrant: Bool, tournamentID: String?, matchOrWatchRunning: Bool, linked: Bool) -> Action`
    - `.start`: screen active, an entrant, a tournament id (registration open or running), no match or watch running, and not linked.
    - `.stop`: linked and any of those turned false. A running match or watch is not "stop": it takes the hub over.
    - otherwise `.none`.
  - On the client core:
    - `func link(tournamentID: String, playerID: Data, heroID: String, nowMs: Int64)` sends hello `watch=false`;
    - `var step` gains `.linked` and `.linkRefused`;
    - `static let linkRetryMs: Int64 = 30_000`;
    - on `LINKED` → `.linked`;
    - on `NONE` (any) while linking → `.linkRefused`, `linkRetryAtMs = now + 30_000`, and the shell closes the hub;
    - `func linkDue(nowMs:) -> Bool` is true once a refused link's 30 s are up.

- [ ] **Step 1: Write the failing tests (both twins, same vectors).**
  - `theGateStartsALinkForAnEntrantOnTheScreen`: screen active, entrant, id `"t1"`, nothing running, not linked → `.start`.
  - `leavingTheScreenStopsTheLinkAndReturningStartsIt`: linked with `screenActive=false` → `.stop`; then unlinked with `screenActive=true` → `.start`.
  - `aMatchOrWatchTakesTheHubOver`: linked and `matchOrWatchRunning` → `.none`.
  - `noTournamentOrNotAnEntrantNeverLinks`: `tournamentID=nil` → `.none`; `entrant=false` → `.none`.
  - `aLinkedWelcomeIsQuiet`: `link(...)` then a welcome `LINKED` → step `.linked`, and nothing is sent after the hello.
  - `aRefusedLinkRetriesAfter30s`: welcome `NONE` + full at t=0 → `.linkRefused`. `linkDue(29_999) == false` and `linkDue(30_000) == true`.
- [ ] **Step 2: Run the tests and see them fail.** Run `swift test --package-path apple/Packages/RRNet --filter TourneyMatchClientCoreTests` and `./gradlew :android:core:test --tests '*TourneyMatchClientCore*'`. Expected: FAIL.
- [ ] **Step 3: Implement the gate and the link mode in both twins.** In link mode the core never shows anything (the phone's screens are unchanged).
- [ ] **Step 4: Run the tests again.** Use the same two commands. Expected: PASS, with every earlier test still green.
- [ ] **Step 5: Record the tree id.**

### Task 3: The host answers links (cap, Bluetooth, pause)

**Files:**
- Modify: `apple/Packages/RRNet/Sources/RRFormat/TourneyMatchCore.swift`. Change the `hello(...)` branch at ~484–516 and add a `linked: [String: String]` map (peer → player) beside `spectators`.
- Test: `apple/Packages/RRNet/Tests/RRFormatTests/TourneyMatchCoreTests.swift`.

**Interfaces:**
- **Consumes:** `RRTourneyRole.linked` (Task 1).
- **Produces:**
  - `public struct TourneyLinkContext: Equatable, Sendable { public var tournamentID: String; public var entrants: Set<String> /* hex player ids */ }`
  - `public var linkContext: () -> TourneyLinkContext? = { nil }` (set by the shell).
  - `public static let idleLinkCap = 16`
  - `public func playerOf(peer: String) -> String?`, for fighters, spectators and linked peers.
  - `public func pingPaused(peer: String) -> Bool`: true for a linked peer while the active match is counting down or live.
  - `public enum LinkState: Equatable, Sendable { case linked, bluetooth, busy, notLinked }`
  - `public func linkState(player: String) -> LinkState`
- **Hello rules:**
  - A non-watch hello from a player who is not seated in the active match goes to `linkContext()`.
  - If the context's `tournamentID` matches the hello's and the player is an entrant:
    - Bluetooth only → `NONE` + full;
    - else if `linked.count >= idleLinkCap` and the player isn't already linked → `NONE` + full;
    - else `LINKED`, and the player's old peer is replaced.
  - Otherwise `NONE`, as today.
  - Linked peers are pruned like spectators (`isOpen` with the 3 s grace). A player who becomes a fighter or spectator leaves `linked`.

- [ ] **Step 1: Write the failing tests.**
  - `anEntrantDuringRegistrationIsLinked`: no running tournament; `linkContext` = `("t1", {"aa"})`; hello from player `aa` → welcome `LINKED`; `playerOf(peer:) == "aa"`.
  - `aStrangerIsNotLinked`: player `bb`, not an entrant → `NONE`, not full.
  - `theSeventeenthIdleLinkIsRefusedUntilAPlaceFrees`: 16 entrants linked, then the 17th → `NONE` + full and `linkState == .busy`. Close one linked peer (not open, after the grace); the 17th's next hello → `LINKED`.
  - `bluetoothOnlyRefusesAndDropsIdleLinks`: linked `aa`; `bluetoothOnly()` true; `aa` says hello again → `NONE` + full, `linkState(aa) == .bluetooth`, and `linked` is empty. `bluetoothOnly()` false → the next hello is `LINKED`.
  - `aLinkedEntrantCalledBecomesAFighterAndFreesItsPlace`: `aa` linked; its match is called; hello → `FIGHTER`; `linked` no longer has it; `playerOf` still `"aa"`.
  - `idleLinksPauseDuringAMatch`: `aa` linked and `cc` fighting; COUNTDOWN → `pingPaused(aa) == true` and `pingPaused(cc's peer) == false`; after FINISHED → `pingPaused(aa) == false`.
  - `watchersAndFightersDontCountAgainstTheCap`: 4 spectators plus 16 linked → the spectators stay, and a 17th idle hello is refused.
- [ ] **Step 2: Run the tests and see them fail.** Run `swift test --package-path apple/Packages/RRNet --filter TourneyMatchCoreTests`. Expected: FAIL.
- [ ] **Step 3: Implement the rules above.** Keep the fighter and watch branches as they are, and log each link change once with `say(...)`.
- [ ] **Step 4: Run the whole RRNet suite.** Run `swift test --package-path apple/Packages/RRNet`. Expected: PASS, with no regression in the phase 4–7 tests.
- [ ] **Step 5: Record the tree id.**

### Task 4: Ping tracks, the hub hooks and the wiring (host and phones)

**Files:**
- Create:
  - `apple/Packages/RRNet/Sources/RRFormat/PingTrack.swift`;
  - `apple/Packages/RRNet/Sources/RRNet/BoothPing.swift` (`@MainActor @Observable final class BoothPing`).
- Modify:
  - `apple/Packages/RRNet/Sources/RRNet/StreamHub.swift`: add `onRtt` and `skipPing`, applied in `sendPings()` at ~556 and the Pong branch at ~509–519.
  - `apple/Packages/RRNet/Sources/RRNet/TournamentMatchHost.swift`: set `linkContext` from `TournamentHost` (open registration: `accepted` ids) or the running bracket; set `skipPing` to `core.pingPaused`; feed `BoothPing`.
  - The phone shells: `apple/.../RRNet/TournamentClient.swift` + `TourneyMatchClient.swift`, and `android/net/.../TournamentClient.kt` + `TourneyMatchClient.kt`. Run `TourneyLinkGate` wherever `TourneyMatchGate` / `TourneyWatchGate` run today: on document change and on `setScreenActive`, plus a 1 s tick for `linkDue`.
- Test:
  - `apple/Packages/RRNet/Tests/RRFormatTests/PingTrackTests.swift`;
  - the Cocos JVM `TournamentWiringTest` (the link starts and stops with `setScreenActive` through the seam), if the seam passes through.

**Interfaces:**
- **Consumes:** `TourneyLinkGate` and the client link mode (Task 2); `TourneyMatchCore.playerOf`, `pingPaused`, `linkState`, `linkContext` (Task 3).
- **Produces:**
  - `public struct PingTrack: Sendable`:
    - `public init()`
    - `public mutating func record(ms: Int, atMs: Int64)`
    - `public func bins(nowMs: Int64) -> [Int?]`: 60 entries, oldest first, the median ms of each second, nil where there is no sample.
    - `public func latest(nowMs: Int64) -> Int?`: the last sample if under 3 s old.
  - `StreamHub`:
    - `public var onRtt: ((String /*peer*/, Int /*ms*/, Int64 /*atMs*/) -> Void)?`
    - `public var skipPing: ((String) -> Bool)?`
  - `BoothPing`:
    - `func track(player: String) -> PingTrack?`
    - `func state(player: String) -> TourneyMatchCore.LinkState`

- [ ] **Step 1: Write the failing `PingTrack` tests.**
  - `binsHaveGapsWhereNoSampleCame`: samples at 0 s, 1 s and 5 s → `bins` at 5.5 s ends `[…, 20, 30, nil, nil, nil, 40]`.
  - `onlyTheLastSixtySecondsAreKept`: a sample at 0 s is gone from `bins(nowMs: 61_000)`.
  - `latestIsNilWhenStale`: the last sample at 0 s → `latest(3_001) == nil`.
  - `aNewPeerKeyContinuesThePlayersTrack`: a `BoothPing`-level test through a fake core. Peer `p1` then `p2` for the same player feed one track.
- [ ] **Step 2: Run the tests and see them fail.** Run `swift test --package-path apple/Packages/RRNet --filter PingTrackTests`. Expected: FAIL.
- [ ] **Step 3: Implement `PingTrack`, the hub hooks, `BoothPing` and the host wiring.** Then the phone shells: Swift first, then android/net with the same calls. The Cocos player reaches it through `TournamentClient` with no change, unless the seam needs a call (check `KotlinDittoTournament`).
- [ ] **Step 4: Run the tests and the builds.**
  - `swift test --package-path apple/Packages/RRNet`, `./gradlew :android:core:test :android:net:test`, and the Cocos JVM tests. Expected: PASS.
  - Build the host and player for the iOS simulator, and `./gradlew :android-cocos:app:assembleKotlinDittoDebug`. Expected: success.
- [ ] **Step 5: Check it on simulators with two phones.**
  - Run an iPad simulator host with `RR_TOURNEY=1v1` and two player simulators with `RR_TOURNEY=register`.
  - Expected in the host log: two link lines. `BoothPing` has samples for both, and closing one phone's Tournament screen stops its samples.
- [ ] **Step 6: Record the tree id.**

### Task 5: Booth backdrops (PixelLab, 3 generations)

**Files:**
- Create: `art/booth/booth.json`, with three items `booth_hall`, `booth_bracket` and `booth_champion`, 576×432 like `art/backgrounds`. Their subjects:
  - **Hall:** a torch-lit tournament hall with banners and an empty stone floor;
  - **Bracket:** an arena seen from the stands with a cheering pixel crowd and an empty sand floor;
  - **Champion:** a throne room with gold light, a raised dais and banners.

  Style: as `art/backgrounds/backgrounds.json`, with no characters and no text.
- Modify: `tools/art/install_art.py`. Add a `booth` set installed to the RRNet resources `Backgrounds/` as `booth_<id>.png`, host only, not Android. Update the guide 02 art row.

**Interfaces:**
- **Produces:** the images `booth_booth_hall`, `booth_booth_bracket` and `booth_booth_champion`, loaded the way `HostDuelView` loads arena art today. If the doubled prefix reads badly, name the ids `hall`, `bracket` and `champion`, so the images are `booth_hall` and so on.

- [ ] **Step 1: Generate the three backdrops.** Run `tools/art/make_art.py booth` (extend `make_art.py` for the set if needed). Expected: 3 generations, no more.
- [ ] **Step 2: Review them in the gallery.** Run `tools/art/gallery.py booth --open`. Show the controller the three images. A regenerate needs the owner's approval.
- [ ] **Step 3: Install them.** Run `tools/art/install_art.py`, then build the host for the iOS simulator. Expected: the images are in the bundle.
- [ ] **Step 4: Record the tree id.**

### Task 6: Registration and live-match booth screens

**Files:**
- Create: `apple/Packages/RRNet/Sources/RRNet/BoothViews.swift`. It holds `BoothBackdrop`, `BoothCard` (the framed card style), `PingGraph` (SwiftUI `Canvas`), `PingRow`, `WatcherChip` and `BoothTeamTile`.
- Modify:
  - `HostTournamentViews.swift`: `HostTournamentBoardView` at ~699 becomes layout B.
  - `HostDuelView.swift`: the live match layout.
- Test: a SwiftUI snapshot of each screen through `RR_SNAPSHOT=1` on an iPad simulator, plus the layout checks below.

**Interfaces:**
- **Consumes:** `BoothPing` (Task 4), `HostText` (Task 1), the backdrops (Task 5) and `PingColor` (`LobbyView.swift:205`).
- **Produces:** `PingGraph(bins: [Int?])`, `PingRow(name:, className:, portrait:, state: LinkState, track: PingTrack?)` and `BoothCard { … }`, for Task 7.

- [ ] **Step 1: Registration, layout B.**
  - The title runs along the top. On the left, about 27% wide, is a `BoothCard` with the steps (`HostBoard.steps`) and the count line.
  - On the right is a two-column grid of tiles:
    - 2v2: one tile per team, with a header (the team name, or `waitingForPartner`) and one `PingRow` per person;
    - 1v1: one tile per person.
  - A bot's row shows `pingBot` and no graph. A row whose state isn't linked shows the matching word (`pingNotLinked` / `pingBluetooth` / `pingBusy`) in place of the ms value, with an empty graph.
  - The `pingLegend` sits along the bottom, over the `booth_hall` backdrop.
- [ ] **Step 2: The live match.**
  - The arena stage sits on top, about 34% of the height, with the arena name, round and match, the team names and the clock.
  - The two sides sit side by side, one `BoothCard` per fighter with the portrait, name, class, ping, HP bar and `PingGraph`.
  - Then the hit log, then a watcher strip: `watchingStrip` filled, plus one `WatcherChip` per spectator.
  - Text is about 40% smaller than today's booth text.
  - The staff controls keep their places and behaviour, restyled with `BoothCard` only.
- [ ] **Step 3: Snapshot both screens.** Launch an iPad simulator host and four phone simulators: `RR_TOURNEY=2v2 RR_TOURNEY_BOTS=2` and `RR_SNAPSHOT=1`, plus `RR_TOURNEY_START=1 RR_TOURNEY_PLAY=auto` for the live screen. Check:
  - the names are hero names;
  - each linked person has a graph;
  - the bots show BOT;
  - nothing is clipped on the iPad mini and iPad Pro 11 simulators in both orientations.

  Save the shots to the workspace.
- [ ] **Step 4: Build and test.** Run `swift test --package-path apple/Packages/RRNet` and the host build. Expected: PASS and BUILD SUCCEEDED.
- [ ] **Step 5: Record the tree id.**

### Task 7: The bracket with lines, and the champion screen

**Files:**
- Create:
  - `apple/Packages/RRNet/Sources/RRFormat/BracketLayout.swift`;
  - `apple/Packages/RRNet/Sources/RRNet/BoothBracketView.swift`;
  - `apple/Packages/RRNet/Sources/RRNet/BoothChampionView.swift`.
- Modify:
  - `HostLadderView.swift`: it uses `BoothBracketView`.
  - `HostDuelView.swift`: the done state shows `BoothChampionView` with the staff controls kept.
- Test: `apple/Packages/RRNet/Tests/RRFormatTests/BracketLayoutTests.swift`.

**Interfaces:**
- **Consumes:** `HostLadder` / `LadderRound` / `LadderMatch` through the adapter, `Ladder.championsLine` (Task 1), and `BoothCard` (Task 6).
- **Produces:**
  - `public struct BracketLayout`:
    - `public init(matchesPerRound: [Int], card: CGSize, columnGap: CGFloat, rowGap: CGFloat)`
    - `public var frames: [[CGRect]]`: per round, per match.
    - `public var lines: [[CGPoint]]`: each a right-angled polyline from a match's right middle to the next match's left middle, the turn halfway across the gap.
    - `public var size: CGSize`
    - `public static func scale(for entrants: Int) -> CGFloat`: 1.0 up to 16 entrants, then down to a floor of 0.7.

- [ ] **Step 1: Write the failing tests.**
  - `eightPlayersHaveThreeColumnsAndSixLines`: `[4,2,1]` → 3 columns, 6 lines.
  - `aNextMatchSitsMidwayBetweenItsFeeders`: a semi-final's frame `midY` equals the mean of its two round-1 frames' `midY`.
  - `everyLineIsRightAngled`: every line has 4 points, and each segment is horizontal or vertical.
  - `scaleIsOneUpTo16AndNeverBelowTheFloor`: `scale(for: 16) == 1.0`, `scale(for: 32) >= 0.7`.
- [ ] **Step 2: Run the tests and see them fail.** Run `swift test --package-path apple/Packages/RRNet --filter BracketLayoutTests`. Expected: FAIL.
- [ ] **Step 3: Implement `BracketLayout`, then the two views.**
  - **Bracket view:**
    - The match cards come from `LadderMatch`: both entrants' portraits and names (team portraits in 2v2).
    - `live` → a gold border and a `LIVE` tag (`LadderMatch.tag`). `winner` → that side gold with WIN, the other side faded.
    - A line is drawn gold when its feeder match has a winner.
    - Round titles and `nextLine` come from `HostLadder`, over the `booth_bracket` backdrop.
    - Above 16 entrants it scrolls sideways with the live match scrolled into view.
  - **Champion view:** `championsTitle`, a gold `BoothCard` per winner (portrait, name, class) and `championsLine`, over `booth_champion`.
- [ ] **Step 4: Run the tests and snapshot.** Run `swift test --package-path apple/Packages/RRNet`, and snapshot a 1v1 of 8 mid-tournament and a finished 2v2 on the iPad simulators. Expected: PASS, and in the shots the lines join the right cards and nothing is clipped.
- [ ] **Step 5: Record the tree id.**

### Task 8: Docs, skills and the full check

**Files:**
- Modify:
  - **AGENTS.md:** protocol 13; the tournament paragraph gains the booth ping and link mode; the switches are unchanged.
  - **Guide 03:** the link mode, `LINKED`, the cap, Bluetooth, the pause and the `StreamHub` host-only hooks exception.
  - **Guide 04:** the message table.
  - **Guide 06:** the booth screens.
  - **Guide 09:** no ping on Bluetooth only; busy over 16; the graph gap off the Tournament screen.
  - **Guide 02:** the booth art set.
  - The four `rune-raid-*` skills, `docs/STATUS.md`, and `docs/skill-findings/FINDINGS.md` (a summary, or "none found").
- [ ] **Step 1: Update the docs.** Every number and line must match the code.
- [ ] **Step 2: Run the full check.** Run `tools/build-all.sh` (expected: 12 × PASS), then `./gradlew :shared:simulate :shared:simulateArena` (expected: the gates pass). Revert `docs/balance-sim.md` if only its header changed.
- [ ] **Step 3: Record the tree id.**

### Task 9: The physical lab

**Files:**
- Modify: `docs/STATUS.md`, guide 09's booth line, and the workspace's `task-9-report.md`.

- [ ] **Step 1: Install the final build.** Ask the controller which devices are free. Back up each one, then install on the physical iPad host and the lab phones: Cocos Android and iPhones, at least 8 phones.
- [ ] **Step 2: Run a 2v2 and a 1v1 on LAN.** Expected:
  - every registered person's tile has a live graph;
  - a phone that leaves its Tournament screen shows "not linked" and a gap, and links again on return;
  - the fighter and watcher cards have graphs;
  - the bracket draws its lines;
  - the champion screen shows.
- [ ] **Step 3: Pass the load gate.** With at least 8 idle links plus a live match, the fighters' `max gap ms live` and RTT in the `hub(host): stats` / phone stats lines must stay within the phase-5 iPad measurements in `docs/tournament-fanout.md`. If they don't, lower `idleLinkCap` until they do, re-run, and record the number in guide 03 and guide 09.
- [ ] **Step 4: Run one registration on Bluetooth only** (`RR_TRANSPORTS=ble` on the host). Expected: tiles show "Bluetooth only: no ping", and fighters play normally.
- [ ] **Step 5: Update STATUS and restore every device.** Record what ran where, and list "not verified on hardware". Restore every device. The iPad host ends launched with only `RR_HOST_CODE=LABX`, in RAID, nothing open.
