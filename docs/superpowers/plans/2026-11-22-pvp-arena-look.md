# PvP Arena Look (Stage 1) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** give the PvP Arena screen Raid's look (Message card, arena backdrop with the opponent in it, health below
cards, a big "you" card with a readable power gauge), with 16 arenas picked at random per match, on Android and iOS.

**Architecture:**
- Pure, tested logic lives in twins: Kotlin in `android/net`, Swift in `RRFormat`, the same as `FightMessage` today.
  - `ArenaStage`: the 16 arenas, the pick from the match seed, and the test-switch override.
  - `ArenaMessage`: the Message card lines for each match phase.
  - `ArenaLayout`: the vertical split of the screen.
- Both clients expose the match `seed` they already write.
- The screens are rebuilt from Raid's existing pieces:
  - Android: `MessageFrame`, `RoomBackdropView`, `FramePanel`, `PowerBar`;
  - iOS: `MessageFrame`, `RoomBackdropView`, `YouCard`.
- Art installs as `background_arena_<id>.png`, so both `RoomBackdropView`s load it as wing `arena_<id>`.

**Tech Stack:**
- Kotlin, Jetpack Compose (android/app, android/net);
- Swift, SwiftUI (apple/Packages/RRNet: RRNet and RRFormat);
- Python art tools (tools/art).

**Spec:** `docs/superpowers/specs/2026-11-22-pvp-arena-look-design.md`

**Start condition:**
- Task 1 can start any time.
- Task 2 (Android) starts only after `docs/superpowers/plans/2026-11-22-android-fight-performance.md` is complete. Its
  Task 7 rewrites `ArenaScreen`, and its `ArenaClient.hubState` and leaf patterns are the base this plan builds on.

## Global Constraints

- **Scope:** Stage 1 only.
  - No arena effects, no actions, and no rule, balance or protocol changes. No new stream messages and no new
    `arenaMatches` fields.
  - No 2v2 matches. `format` stays `"1v1"`. The party area takes a list so 2v2 drops in, and is checked with
    previews/mock state only.
- **Arena pick:** arena index = `seed mod 16`, in the order of the spec's table: 1 `colosseum` … 16 `pirate_deck`.
  Both phones read the same `seed` from the match document.
- **The 16 ids, in order:**
  1. `colosseum`
  2. `jungle_colosseum`
  3. `frozen_lake`
  4. `lava_bridge`
  5. `storm_rooftop`
  6. `sunken_temple`
  7. `desert_ruins`
  8. `spider_nest`
  9. `haunted_graveyard`
  10. `mushroom_grove`
  11. `clockwork_forge`
  12. `sky_bridge`
  13. `dragons_hoard`
  14. `volcano_crater`
  15. `moonlit_shrine`
  16. `pirate_deck`

  Names are as in `art/arenas/arenas.json`: "Roman Colosseum", "Jungle Colosseum", "Frozen Lake", "Lava Bridge",
  "Storm Rooftop", "Sunken Temple", "Desert Ruins", "Spider Nest", "Haunted Graveyard", "Mushroom Grove",
  "Clockwork Forge", "Sky Bridge", "Dragon's Hoard", "Volcano Crater", "Moonlit Shrine", "Pirate Ship Deck".
- **Art:** all 16 were approved 2026-11-22 (`approved` set in `art/arenas/arenas.json`). They install as
  `background_arena_<id>.png`. Missing art falls back to the existing dark gradient.
- **Test switch, for one launch, never saved:** `RR_ARENA_STAGE=<id>` (Apple) / `--es arenaStage <id>` (Android). An
  unknown id is ignored and the seed pick is used.
- **Layout, top to bottom:**
  1. Message card;
  2. arena backdrop with the opponent's card in it, health **below** the card;
  3. action bar slot, zero height in Stage 1;
  4. hand;
  5. party area: the same arena art zoomed 1.6× from the bottom centre, darkened by a black overlay at alpha 0.45. Your
     card sits at the bottom, large, with a big power gauge. In 2v2 the teammate's card goes full width above it.
- **Power gauge:** at least `ArenaLayout.GAUGE_DP = 28` dp tall, never smaller than today's Arena power bar.
- **Message card shared with Raid:** Raid's Message card must look and behave exactly as today.
- **Player-facing text** names players by hero name, never "P<n>".
- **Effects:**
  - Android respects `LocalEffects`: reduced effects means no decorative motion, but all information is shown. Motion
    uses `graphicsLayer` only, and state is read in leaves (the performance plan's rules).
  - Stage 1 adds no new motion.
- **Parity:** Android and iOS show the same layout, texts and arena for the same match.
- **Hardware:** finished work ends on the physical devices:
  - Fold5 inner and cover at font scale 1.3;
  - Pixel 10a if unlocked;
  - iPhone 14;
  - the iPad.

  Play at least one Android vs iOS Arena match. Restore the devices as AGENTS.md says.
- **Commits:** none unless the user asks. Never commit secrets (`ditto.properties`, `apple/Config/Secrets.xcconfig`,
  `local.properties`).

## Review Focus

1. **Two phones, one match:** the creator and the joiner show the same arena name and backdrop. Tested by
   `ArenaStageTest`/`ArenaStageTests` (same seed → same stage) in Task 1, and checked on hardware in Task 4.
2. **The Fold5 cover screen at font scale 1.3, and a small iPhone:**
   - the power gauge stays ≥ 28 dp;
   - the hand stays fully visible;
   - nothing overlaps.

   Tested by `ArenaLayoutTest` cases at 600 dp and 1.3 scale in Task 1, and by screenshots in Tasks 2–3.
3. **Missing or unknown art** (an old build without the PNGs, or a bad `arenaStage` switch): a gradient, no crash, and
   the arena name still shows. Tested by the `ArenaStage.forOverride` unknown-id test in Task 1 and the fallback check
   in Tasks 2–3.
4. **A seed of 0, a negative seed, or a missing seed** (an older client's document): a valid arena is still picked.
   Tested by `ArenaStageTest` negative and zero cases in Task 1. A missing seed is read as 0.
5. **Raid's Message card after the shared-shell refactor:** Raid looks and behaves as before, including the heal catch
   gesture and INTERRUPT. Covered by before/after Raid screenshots in Tasks 2–3 and the existing
   `FightMessageTest`/`FightMessageTests`.

---

### Task 1: Arena stages, messages, layout maths, seed, art install

**Files:**
- Create:
  - `android/net/src/main/kotlin/com/ditto/runeraid/net/ArenaStage.kt` (`ArenaStage`, `ArenaMessage`, `ArenaLayout`);
  - `android/net/src/test/kotlin/com/ditto/runeraid/net/ArenaStageTest.kt`;
  - `apple/Packages/RRNet/Sources/RRFormat/ArenaStage.swift` (twins);
  - `apple/Packages/RRNet/Tests/RRFormatTests/ArenaStageTests.swift`.
- Modify:
  - `android/net/.../ArenaClient.kt`: `UiState.seed: Int`, read from the match document in `enterMatch`'s observer;
  - `apple/Packages/RRNet/Sources/RRNet/ArenaClient.swift`: `public private(set) var seed: Int`, the same;
  - `tools/art/install_art.py`: an `ARENA_SETS = ['arenas']` list installed as `background_arena_<id>.png`, approved
    items only, with no balance-wing check;
  - `AGENTS.md` (the switches row), `docs/guide/02-tools-testing-and-art.md` (the art set), and the
    `rune-raid-build-and-test` skill (the switch).

**Interfaces:**
- **Produces (Kotlin, package `com.ditto.runeraid.net`):**
  - `data class ArenaStage(val id: String, val name: String)`, with
    `val wing: String get() = "arena_$id"`.
  - `companion object`:
    - `val ALL: List<ArenaStage>` (16, in Global Constraints order);
    - `fun forSeed(seed: Int): ArenaStage` = `ALL[Math.floorMod(seed, 16)]`;
    - `fun forOverride(id: String?): ArenaStage?` (null for null or unknown ids);
    - `fun pick(seed: Int, override: String?): ArenaStage` = `forOverride(override) ?: forSeed(seed)`.
  - `object ArenaMessage { fun lines(phase: ArenaMessagePhase, stage: ArenaStage, countdownS: Int, opponentName: String?, lastLine: String?): List<String> }`.
    - `enum class ArenaMessagePhase { LOBBY, WAITING, CONNECTING, COUNTDOWN, LIVE, WON, LOST, DRAW }`.
    - At most 2 lines.
    - COUNTDOWN's first line is `"${stage.name} — $countdownS"`.
    - LIVE's first line is `lastLine` (today's feedback), or `"Drag a card onto ${opponentName}"`.
    - Every other phase's texts are moved verbatim from today's Arena screens.
  - `object ArenaLayout`:
    - `const val GAUGE_DP = 28`, `const val ZOOM = 1.6f`, `const val SHADE = 0.45f`;
    - `fun split(heightDp: Int, partySize: Int, fontScale: Float): ArenaSplit`;
    - `data class ArenaSplit(val message: Int, val backdrop: Int, val actions: Int, val hand: Int, val party: Int)`, all
      in dp, summing to `heightDp`, with `actions == 0` in Stage 1.
- **Produces (Swift, RRFormat):** the same names and values, Swift-cased:
  - `ArenaStage.forSeed(_:)`, `.forOverride(_:)`, `.pick(seed:override:)`, `.all`, `.wing`;
  - `ArenaMessage.lines(phase:stage:countdownS:opponentName:lastLine:)`;
  - `ArenaLayout.split(heightDp:partySize:fontScale:)`.
- **Produces (clients):** `ArenaClient.UiState.seed` (Kotlin) and `ArenaClient.seed` (Swift). Each is 0 until the
  match document is read, or when the document has no seed.

- [ ] **Step 1: Write the failing Kotlin tests** (`ArenaStageTest`)

```kotlin
@Test fun sixteenStagesInSpecOrder() {
    assertEquals(16, ArenaStage.ALL.size)
    assertEquals("colosseum", ArenaStage.ALL.first().id); assertEquals("pirate_deck", ArenaStage.ALL.last().id)
    assertEquals("Lava Bridge", ArenaStage.ALL[3].name); assertEquals("arena_lava_bridge", ArenaStage.ALL[3].wing)
}
@Test fun seedPicksModSixteen() {
    assertEquals("colosseum", ArenaStage.forSeed(0).id); assertEquals("lava_bridge", ArenaStage.forSeed(19).id)
    assertEquals("pirate_deck", ArenaStage.forSeed(-1).id); assertEquals(ArenaStage.forSeed(777_777), ArenaStage.forSeed(777_777))
}
@Test fun overrideWinsUnlessUnknown() {
    assertEquals("spider_nest", ArenaStage.pick(0, "spider_nest").id)
    assertEquals("colosseum", ArenaStage.pick(0, "nope").id); assertNull(ArenaStage.forOverride(null))
}
@Test fun countdownLineNamesTheArena() {
    assertEquals("Lava Bridge — 3", ArenaMessage.lines(ArenaMessagePhase.COUNTDOWN, ArenaStage.ALL[3], 3, "Mira", null).first())
}
@Test fun liveLineUsesHeroNameNeverSlot() {
    val l = ArenaMessage.lines(ArenaMessagePhase.LIVE, ArenaStage.ALL[0], 0, "Mira", null)
    assertEquals("Drag a card onto Mira", l.first()); assertTrue(l.none { Regex("\\bP\\d\\b").containsMatchIn(it) })
}
@Test fun splitSumsAndKeepsGauge() {
    for (h in listOf(600, 700, 880)) for (p in 1..2) for (f in listOf(1f, 1.3f)) {
        val s = ArenaLayout.split(h, p, f)
        assertEquals(h, s.message + s.backdrop + s.actions + s.hand + s.party); assertEquals(0, s.actions)
        assertTrue(s.party >= p * ArenaLayout.GAUGE_DP + 60, "party too small at $h/$p/$f")
    }
}
```

- [ ] **Step 2: Run it to check it fails.**
  - Run: `./gradlew :android:net:test --tests com.ditto.runeraid.net.ArenaStageTest`
  - Expected: FAIL, unresolved `ArenaStage`.
- [ ] **Step 3: Implement `ArenaStage.kt`** with the Interfaces above.
  - `split`: `message` = `FightMessageLayout.cardHeight × fontScale`.
  - The hand height is today's Arena hand height.
  - The party gets `partySize × (GAUGE_DP + 60)` minimum.
  - The backdrop takes the rest, and is never below 120 dp.
  - If the backdrop would go below 120 dp, shrink the party towards its minimum first.
- [ ] **Step 4: Run it to check it passes.**
  - Run: the same command.
  - Expected: PASS.
- [ ] **Step 5: Write the Swift twins' failing tests** (`ArenaStageTests`): the same six cases.
  - Run: `swift test --package-path apple/Packages/RRNet --filter RRFormatTests.ArenaStageTests`.
  - Expected: FAIL.
- [ ] **Step 6: Implement `ArenaStage.swift` and re-run.**
  - Expected: PASS.
- [ ] **Step 7: Seed in both clients.**
  - Android: in the observer, `seed = v.optInt("seed", 0)` into `_state`.
  - Swift: `seed = ((v["seed"] ?? nil) as? NSNumber)?.intValue ?? 0` on the main actor with `found`.
  - Reset to 0 when leaving a match.
  - Run: `./gradlew :android:net:test` and `swift build --package-path apple/Packages/RRNet`.
  - Expected: both pass.
- [ ] **Step 8: Art install.**
  - Add `ARENA_SETS` to `install_art.py` and run `python3 tools/art/install_art.py`.
  - Expected: 16 `background_arena_*.png` under `android/app/src/main/assets/backgrounds/` and
    `apple/Packages/RRNet/Sources/RRNet/Resources/Backgrounds/`.
  - Nothing else changes: check with `git status`.
- [ ] **Step 9: Docs.**
  - The switch in the AGENTS.md switches row and the `rune-raid-build-and-test` skill.
  - The arena set in guide 02.
- [ ] **Step 10: Snapshot or commit only as the executing controller's rules say.** For this repo that means no
  commits.

### Task 2: Android Arena screen

**Files:**
- Modify:
  - `android/app/src/main/kotlin/com/ditto/runeraid/android/MainActivity.kt`: `ArenaScreen`, `ArenaDuel`,
    `OpponentCard`, `MyPanel`, and the `MessageCard` shell;
  - `FightViews.kt`: a new `MessageCardShell`;
  - `MainActivity.kt` intent parsing: `arenaStage`;
  - `docs/guide/06-game-flow-and-screens.md` (the Arena section).
- Create: `android/app/src/main/kotlin/com/ditto/runeraid/android/ArenaViews.kt` (the new Arena composables, kept out
  of `MainActivity.kt`).

**Interfaces:**
- **Consumes:** Task 1's `ArenaStage.pick`, `ArenaMessage.lines`, `ArenaLayout.split`/`GAUGE_DP`/`ZOOM`/`SHADE`, and
  `ArenaClient.UiState.seed`. The performance plan's `ArenaClient.hubState`, `PingText` and `LocalEffects`.
- **Produces:**
  - `@Composable fun MessageCardShell(accent: Color, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit)`
    in `FightViews.kt`. It draws the shadow, `MessageFrame` and insets. Raid's `MessageCard` uses it, with its gesture
    and `onPlaced` kept on the outer modifier.
  - `ArenaViews.kt`:
    - `ArenaStageBackdrop(stage: ArenaStage, modifier: Modifier, content: @Composable BoxScope.() -> Unit)`, which is
      `RoomBackdropView(stage.wing, …)` plus the content;
    - `ArenaPartyArea(stage: ArenaStage, members: List<ArenaPartyMember>, modifier: Modifier)`;
    - `data class ArenaPartyMember(val name: String, val portraitId: Int, val classId: String, val hp: Int, val maxHp: Int, val power: () -> Double, val maxPower: Int, val isMe: Boolean)`.
      Me is last.

- [ ] **Step 1: Baseline screenshots of Raid's fight (Message card) and today's Arena**, on the Fold5 inner and cover
  screens at font scale 1.3. Save them under the task's workspace.
- [ ] **Step 2: Extract `MessageCardShell`** and switch Raid's `MessageCard` to it.
  - Run: `./gradlew :android:app:assembleDebug :android:net:test`.
  - Expected: pass.
  - Raid screenshots are pixel-identical to Step 1.
- [ ] **Step 3: Build `ArenaViews.kt`.**
  - The party area shows the arena image with `ContentScale.Crop`, `Alignment.BottomCenter`, and
    `graphicsLayer { scaleX = ZOOM; scaleY = ZOOM; transformOrigin = TransformOrigin(0.5f, 1f) }`, clipped, under a
    black `SHADE` overlay. It is a cached `OffscreenLayer` with no alpha on the layer.
  - Members are full-width cards stacked in a column, me last and the largest, with `PowerBar` at `GAUGE_DP` height.
  - The power is read in the bar's draw (a `() -> Double`), as Task 4 of the performance plan does.
- [ ] **Step 4: Rebuild `ArenaDuel`** as `Column` with heights from `ArenaLayout.split`:
  1. `MessageCardShell` with `ArenaMessage.lines(...)`;
  2. `ArenaStageBackdrop` holding `OpponentCard` with its HP bar **below** the card;
  3. a `Spacer(height = split.actions.dp)`;
  4. the hand (unchanged gestures);
  5. `ArenaPartyArea` with `listOf(me)`.

  The screen background is `FightBackgroundBrush`.
- [ ] **Step 5: The `--es arenaStage <id>` switch**, read once at launch into `ArenaClient` or a screen-level value.
  It is never saved.
- [ ] **Step 6: Previews:** a `@Preview` of `ArenaPartyArea` with two members (teammate plus me) and with one, at 360×800
  and the Fold5 cover's size.
- [ ] **Step 7: Verify on hardware.**
  - Install the debug build with `adb -s <fold5> install -r`. Play an Arena match, Fold5 against the Pixel 10a or an
    emulator.
  - Screenshots on the inner and cover screens (font 1.3), and `--es arenaStage` for at least 4 arenas: lava_bridge,
    spider_nest, frozen_lake and pirate_deck.
  - Expected:
    - the layout matches the spec's order;
    - HP is below the opponent card;
    - the gauge is ≥ 28 dp;
    - the hand is fully visible;
    - both phones show the same arena name.
  - Reduced effects (`--es effects reduced`): the same information, with no new motion.
  - Measure one untraced Arena window with `tools/perf/measure.sh`. Expected: janky ≤ 5 %, the same as the performance
    plan's Arena gate.
- [ ] **Step 8: Guide 06's Arena section** updated to the new layout.

### Task 3: iOS Arena screen

**Files:**
- Modify:
  - `apple/Packages/RRNet/Sources/RRNet/ArenaView.swift` (rebuilt);
  - `FightViews.swift`: `MessageCardShell`;
  - `PlayerView.swift`: Raid's `messageCard` uses the shell;
  - `ArenaClient.swift`: `RR_ARENA_STAGE`;
  - `docs/guide/06-game-flow-and-screens.md` (the iOS notes).
- If ArenaView grows past about 400 lines, put the party area in a new `ArenaViews.swift` and add it to
  `apple/RuneRaid.xcodeproj`. It is a SwiftPM package source, so it is picked up automatically; check the build.

**Interfaces:**
- **Consumes:** Task 1's Swift twins and `ArenaClient.seed`.
- **Produces:**
  - `struct MessageCardShell<Content: View>: View { let accent: Color; @ViewBuilder let content: Content }`;
  - `struct ArenaPartyArea: View { let stage: ArenaStage; let members: [ArenaPartyMember] }`;
  - `struct ArenaPartyMember { name, portraitID, classID, hp, maxHp, powerMilli, maxPower, isMe }`, with me last.
  - The names match Task 2's.

- [ ] **Step 1: Baseline screenshots of Raid's fight and today's Arena** on a scratch iPhone simulator you create and
  delete. Never touch iPhone 17e, "Edge …", iPad Pro 13" M5, iPhone Duo or iPhone 18 Pro.
- [ ] **Step 2: Extract `MessageCardShell`** and switch Raid's `messageCard` to it.
  - Run: the AGENTS.md player simulator build and `swift test --package-path apple/Packages/RRNet --filter RRFormatTests`.
  - Expected: pass.
  - Raid screenshots are identical to Step 1.
- [ ] **Step 3: Rebuild `ArenaView`** in the same order and sizes as Task 2:
  - `RoomBackdropView(wing: stage.wing)`;
  - the party area zoomed 1.6× from the bottom centre (`.scaleEffect(ArenaLayout.zoom, anchor: .bottom)`, clipped,
    with a black 0.45 overlay);
  - `YouCard`-style cards with a `GAUGE_DP` power bar;
  - HP below the opponent card;
  - the action spacer at height 0.
- [ ] **Step 4: `RR_ARENA_STAGE`**, read once from the environment. It is never saved.
- [ ] **Step 5: A `#Preview` of `ArenaPartyArea`** with one and with two members.
- [ ] **Step 6: Verify.**
  - Scratch simulator screenshots for the same 4 arenas.
  - Then `tools/build-all.sh`. Expected: 12 × PASS.

### Task 4: Hardware pass and restore

**Files:** none, unless a defect is found. A defect goes back to Task 2 or 3's files.

- [ ] **Step 1: The full check (AGENTS.md):**
  - `tools/build-all.sh` → 12 × PASS;
  - `./gradlew :shared:simulate` → the balance gates are unchanged (there are no rules changes, so they should match
    exactly).
- [ ] **Step 2: Install the final builds:**
  - Fold5 (`adb -s`);
  - Pixel 10a, only if `isKeyguardShowing=false`;
  - iPhone 14;
  - iPad.
- [ ] **Step 3: Play matches.**
  - Fold5 vs iPhone 14: two matches, so two different seeds.
    - Both phones name the same arena in the countdown line and show the same backdrop.
    - HP below the opponent; the gauge readable.
    - Results are recorded as today.
  - One match with the Fold5 on the cover screen at font scale 1.3.
- [ ] **Step 4: Run Raid on the physical iPad host**, one room with a phone. The Message card is unchanged, including
  the heal catch and INTERRUPT.
- [ ] **Step 5: Restore every device:**
  - the iPad host runs with only `RR_HOST_CODE=LABX`;
  - Fold5 open (state 3), on the debug APK, Game Mode as found, `stay_on_while_plugged_in 0`, font scale as found;
  - no test switches, bot mode or test heroes;
  - drop `claimCodeNext`/`claimCodeNextRun` from any restored prefs.
- [ ] **Step 6: Report** what ran on which device, and anything not verified on hardware.
