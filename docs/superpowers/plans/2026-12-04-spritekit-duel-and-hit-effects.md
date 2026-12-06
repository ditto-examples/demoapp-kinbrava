# The SpriteKit Duel and PvP Hit Effects: Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Every duel (Arena, tournament 1v1, tournament 2v2, watching, and the iPad booth's live match) shows the same hit effects on Apple and Cocos. The effects come from one shared C++17 module. The Apple player's duel and the booth's live match become SpriteKit scenes.

**Architecture:**
- **`cpp/fx/` (new, plain C++17).** It maps duel inputs (an Arena cast or hit, a tournament hit or assist, a refused cast) to effect events. It keeps their timelines and answers each frame with a list of drawables (discs, rings, text), the shake offset, and the HP and power tweens. It also has the curve helpers, the pulse styles and the effect words.
  - Cocos compiles it into `runeraid_cocos`.
  - SwiftPM compiles it as a C target, `RRFx`, with a C header over the C++, and RRFormat wraps it in a Swift `FxEngine`.
  - A standalone CMake project builds its test runner for `tools/build-all.sh`.
- **Inputs.**
  - The Arena clients (Swift and Kotlin) keep a numbered `fxInputs` list built from the messages they already handle.
  - The tournament client cores (twins) keep every hit and assist in `fxHits`.
  - The host's `TourneyMatchCore` keeps every hit and assist of the match it runs.
  - Nothing new goes on the wire; the protocol stays 13.
- **Apple.**
  - `DuelScene` (SpriteKit) replaces `ArenaDuelView` at its three call sites, and `BoothDuelScene` replaces the inside of `HostDuelView`. Both are hosted in an `SKView` wrapper, as the mesh graph is.
  - VoiceOver is served by accessibility elements on the hosting view.
- **Cocos.**
  - `ArenaShellScene` swaps its own effect code for the module. Its drawing stays Cocos.
  - Events carry slots, so the tournament duel, 2v2 and watching get effects.

**Tech Stack:**
- C++17 with CMake: Android NDK 27.3 and CMake 3.22.1, plus the Mac's own CMake for the test runner.
- SwiftPM: a C target, Swift 5 language mode.
- SpriteKit, and SwiftUI for hosting.
- Kotlin: android/core, android/net, android-cocos.
- Cocos2d-x.

**Spec:** `docs/superpowers/specs/2026-12-04-spritekit-duel-and-hit-effects-design.md` (approved by the owner 2026-12-04). Read it with this plan.

## Global Constraints

- **Wire and rules.** No change to rules, decks, balance or the wire. The protocol stays **13**. No move of the existing shared Kotlin rules to C++.
- **Words.**
  - Existing words keep coming from the shared Kotlin rules through the existing adapters: hit lines, watch lines, banners, the clock's words and INCOMING!.
  - The effect words live **only** in `cpp/fx`: `BLOCKED!`, `SHIELD`, `NO POWER`, `K.O.!`, `REFLECT` and ` x3!`.
  - Card names come from the card catalog (`RaidCatalog.card(_:)` on Swift, `Balance.cardByWireId` on Kotlin).
  - No effect word or effect number is typed in Swift or Kotlin.
- **Names.** Players are named by hero name (fallback class), never "P<n>" or a slot.
- **Today's numbers.** Every effect number moves from `ArenaShellScene.cpp` and `CombatMotion.h` unchanged. The Cocos Arena replay must look the same before and after.
- **Units.**
  - Module sizes are in points. Cocos passes `density`; Apple passes `1`.
  - Text sizes are also multiplied by the platform's text scale.
  - Both renderers are y-up.
- **Slots.**
  - Events name heroes by slot.
  - In the Arena (1v1, no slots on the wire), **my slot is 0 and the opponent's is 1** on both platforms.
  - Tournament slots are the wire's slots.
- **Effects level.**
  - On Apple, the system's Reduce Motion is the "reduced" level, read live (`UIAccessibility.isReduceMotionEnabled` / `NSWorkspace.shared.accessibilityDisplayShouldReduceMotion` and their notifications).
  - Android keeps its Game Mode rule.
- **Text caps.** The fight text scale is capped at **1.3** and the Message card at **1.15**.
- **Input thresholds.**
  - A drag starts at **8 pt**.
  - In 1v1, a drop on the opponent, a drag up of **90 pt**, or a flick casts.
  - In 2v2, a drop on a hero casts.
- **Platforms.**
  - The scenes run on iOS, iPadOS and macOS (not Catalyst): touch on iOS and iPadOS, the mouse on macOS.
  - The packages still compile for iOS 17 / macOS 14.
- **cppDitto** is out of scope but must still compile when enabled (`-PincludeCppDitto=true`).
- **Art.** No PixelLab without the owner's approval. If an effect needs a sprite that doesn't exist, stop and ask.
- **No git commits, pushes or stashes.**
  - Each "Record the tree id" step runs the workspace's `snap.sh` (below), which writes a tree object through a temporary index and touches no ref.
  - Never stage `ditto.properties`, `apple/Config/Secrets.xcconfig` or `local.properties`.
- **Devices.**
  - Android runs on the physical lab, not the emulator. Apple simulators are fine for UI work.
  - **The controller asks the owner which devices are free before every device step**; the lab is shared.
  - Back up and restore app prefs byte-identical (drop `claimCodeNext*`). Install with `adb install -r`, never uninstall.
  - Restore Game Mode, fold state and settings. Press HOME after a force-stop. Never use "iPhone Duo".
  - Don't kill processes you didn't start.
  - Isolated simulator runs stay off the lab mesh (Bluetooth-only host, all bots).
  - The iPad host ends launched with only `RR_HOST_CODE=LABX`, in RAID, nothing open.

**Workspace (the controller creates it before Task 1):** `/private/tmp/claude-501/-Users-labeaaa-Developer-demoapp-dungeon-crawler/0f0892e9-61b2-424d-843a-3ef96e425e53/scratchpad/sk-duel/`. It holds:
- `snap.sh`:
  ```sh
  #!/bin/sh
  # Records the working tree as a tree object, with no commit and no ref.
  set -e
  cd /Users/labeaaa/Developer/demoapp-dungeon-crawler
  idx=$(mktemp)
  GIT_INDEX_FILE=$idx git read-tree HEAD
  GIT_INDEX_FILE=$idx git add -A -- . ':!ditto.properties' ':!apple/Config/Secrets.xcconfig' ':!local.properties'
  t=$(GIT_INDEX_FILE=$idx git write-tree)
  rm -f "$idx"
  echo "$(date +%FT%T) ${1:-} $t" >> "$(dirname "$0")/trees.txt"
  echo "$t"
  ```
- `trees.txt`, the baseline screenshots, and the per-task reports.

## Decisions (made while planning)

1. **The C bridge, not Swift C++ interop.** `RRFx` is a SwiftPM C-family target. Its only public header is the C header `cpp/fx/include/rrfx.h`; the C++ headers sit under `cpp/fx/rrfx/` and are not public.
   - Reason: interop mode would spread to every importer of RRFormat and RRNet, including DittoSwift and the host and player apps in Swift 5 mode.
   - Record this in guide 06. Direct interop was not tried.
2. **Where SwiftPM finds the sources.** A SwiftPM target must live inside its package, so `apple/Packages/RRNet/Sources/RRFx` is a **directory symlink** to `../../../../cpp/fx`, as the RRProto `.proto` is a symlink.
   - The target excludes `tests` and `CMakeLists.txt`, and sets `cxxLanguageStandard: .cxx17`.
   - If SwiftPM refuses a directory symlink, fall back to a real `Sources/RRFx/` that holds symlinks to `include/`, `rrfx/` and `src/`, and record that.
3. **One input type for every source.** `rrfx::Input` (C: `rrfx_input`) has a `source` (`ArenaCast`, `ArenaHit`, `SelfCast`, `NoPower`, `TourneyHit`, `TourneyAssist`) and the union of the fields. The module maps each source to effect events (`rrfx::Event`), so every platform maps the same way.
   - The old side-based Cocos events, still sent by the offline replay controller and by cppDitto, are converted in the Cocos scene straight to `rrfx::Event`: LOCAL is my anchor's slot, OPPONENT is the primary opponent's slot. That is why cppDitto needs no change.
4. **Drawables are three shapes:** `Disc`, `Ring` (with `segments`, where 6 is the hex ring) and `Text`. Each is on one of three layers: `Stage`, `Party` or `Overlay`. Bolts, bursts and sparks are made of these.
   - Cocos draws them with its `DrawNode`s and pooled labels, as today.
   - SpriteKit draws them from a pool:
     - discs: `SKSpriteNode` with a pre-rendered white disc texture, tinted;
     - rings: `SKShapeNode` with a unit circle or hexagon path, scaled, with `lineWidth = thickness / scale`;
     - text: `PixelLabel`.
   - The pool is 24 discs, 24 rings and 12 labels, and no node is created per frame.
5. **The tournament's bolt starts at the hit.** For a `TourneyHit` that isn't poison or a self-cast, the module spawns the bolt at the hit (anticipate 0.05 s plus flight 0.22 s, so 0.27 s). The pop, burst, shake and KO land when it arrives.
   - The target's HP track gets `holdUntil = arrival`. The displayed HP holds until then, then tweens toward the newest target.
   - At reduced level there is no bolt, and everything lands at once.
   - The Arena keeps "the bolt leaves at the cast".
6. **Where the effects come from on each device.**
   - Swift player: `DuelModel.fxInputs: [DuelFxInput]`, newest last, at most 32.
     - `ArenaClient` fills it from its own casts, incoming `ArenaCast`, `ArenaHit` and NO_POWER.
     - `TourneyMatchClient` fills it from the core's `fxHits`, in both fight and watch mode.
   - The booth: from `TourneyMatchCore.fxHits`, newest last, at most 32.
   - Cocos: the snapshot's new `fxInputs` array, from Kotlin's `ArenaClient` `fxInputs` (Arena) or the core's `fxHits` (tournament).
   - Each renderer pushes the inputs whose `seq` is above the last one it pushed. The module also drops a repeated `seq`.
7. **The flick rule** (the SwiftUI drag reported `predictedEndTranslation`, which SpriteKit doesn't have): a release casts as a flick when `translation.dy + velocity.dy * 0.2 < -260` pt (y-down screen sense, so upward). The velocity is measured over the last 0.1 s of the drag. The rule is `DuelDragRule` in RRFormat and is unit tested.
8. **VoiceOver** comes from accessibility elements on the hosting `SKView`, rebuilt when the scene's layout or hand changes: `UIAccessibilityElement` on iOS and iPadOS, `NSAccessibilityElement` on macOS.
   - Every node that carried a label or action in SwiftUI is one element, with the same label, traits and custom actions:
     - each hand card ("Cast");
     - each hero ("Cast {card} on {name}" in 2v2);
     - the opponent card (button, hint);
     - INCOMING! ("Incoming {card}, {element}");
     - the message card;
     - the party cards ("You, {name}, {class}, {hp}").
   - The watched winner and the INCOMING! changes are posted as announcements.
   - **Named case:** SpriteKit nodes don't reliably expose custom actions on macOS, so one path, the view's elements, serves both platforms. This is the spec's "accessibility element over the view" for every duel element.
9. **The booth's fighter-card effects** use the same `FxEngine`, with one anchor per fighter card on the `Overlay` layer. The booth's text scale is its `BoothStyle.scale`. The shake is applied to the hit card only (`Frame.shakeSlot`).
10. **The deployment-target gap.** The app targets say 26.6 and the packages say iOS 17 / macOS 14. Noted in guide 09, not changed. The new code must compile for the packages' floor.

## Review Focus

1. **A busy 2v2 moment.** Four heroes hit within 100 ms, plus a poison tick and an assist. The module must drop nothing from the inputs, while its own limits (6 bolts, 8 bursts, 10 pops) cap what draws. Test: `busyTwoVTwoKeepsEveryInputAndCapsDrawables` (Task 2). Twin: `partnersHitOnOpponentIsKept` (Task 5).
2. **A layout change mid-drag** (rotation, the Fold5 unfolding, a Mac window resize). The drag cancels, `endAim()` runs, and no cast is sent. Test: `layoutChangeCancelsTheDrag` (Task 9).
3. **Reduce Motion turned on mid-match.** In-flight bolts, bursts and shake clear at once. Numbers and words still show as plain pops. HP snaps. Tests: `switchingToReducedClearsMotion` (Task 2) and `reduceMotionFlipsTheEngine` (Task 10).
4. **A phone that joins a match late, or watches mid-match.** The first `fxInputs` it sees are older than 2.5 s. They must not all burst at once: only the last 2 of more than 4 new inputs play, as Cocos does today. Test: `aBacklogPlaysOnlyTheLastTwo` (Task 2).
5. **The tournament HP bar during a bolt.** A State that lowers HP before the bolt lands must not move the bar until the impact. After the impact the bar reaches the State's HP within the flight time. Test: `hpHoldsUntilImpactThenSlides` (Task 3).

---

### Task 1: The `cpp/fx` module: curves, words, colours and the test step

**Files:**
- Create:
  - `cpp/README.md`: what `cpp/` is for (C++ shared by Cocos and Swift). New shared code and words go here.
  - `cpp/fx/CMakeLists.txt`: a standalone project.
    - Library `rrfx` (STATIC) with sources `cpp/fx/src/*.cpp`; include dirs `cpp/fx` and `cpp/fx/include`; `cxx_std_17`; no other dependencies.
    - When it is the top-level project, the `rrfx_tests` executable and `add_test`.
  - `cpp/fx/rrfx/Motion.h`: the contents of `CombatMotion.h` in namespace `rrfx`, plus `clamp01`, `easeOutCubic`, `easeOutBack` (moved from `ArenaShellScene.cpp:171-185`).
  - `cpp/fx/rrfx/Words.h`, `cpp/fx/src/Words.cpp`.
  - `cpp/fx/rrfx/Palette.h`, `cpp/fx/src/Palette.cpp`.
  - `cpp/fx/tests/TestMain.cpp`: a tiny runner with `CHECK(cond)`, `CHECK_NEAR(a,b,eps)`, a registry and an exit code.
  - `cpp/fx/tests/MotionTests.cpp`, `cpp/fx/tests/WordsTests.cpp`.
- Modify:
  - `tools/build-all.sh`: a new step after `proto-kotlin-test`: `run cpp-fx-test sh -c 'cmake -S cpp/fx -B build/cpp-fx -DCMAKE_BUILD_TYPE=Debug && cmake --build build/cpp-fx && ctest --test-dir build/cpp-fx --output-on-failure'`. Change the "12 steps" comment and the docs' "12 × PASS" to 13 in Task 13.
  - `.github/workflows/ci.yml`: the same three commands as a step in the `apple` job, after the RRProto tests.

**Interfaces:**
- Produces (namespace `rrfx`):
  - `float easeOut(float)`, `float spring(float seconds, float duration, float bounce)`.
  - `struct Tween { start, end, elapsed, duration; bool running() const; float value() const; void target(float next, float seconds); void advance(float dt); }`.
  - Constants `liftSeconds=.15f, healthSeconds=.2f, handSeconds=.2f, liftPoints=14, liftScale=.06f, returnPeriod=.2f, returnSettled=.3f`.
  - `float clamp01(float)`, `float easeOutCubic(float)`, `float easeOutBack(float)`.
  - `enum class Element { None, Physical, Fire, Ice, Holy, Poison }` and `Element elementFrom(std::string_view)`. The names are lowercase, as in today's JSON: "fire", "ice", "poison", "physical", "holy"; anything else is None.
  - `uint32_t elementColor(Element)` (0xRRGGBB: fire `FF613D`, ice `73C7FF`, poison `73E066`, physical `CCC7BD`, holy `FFD75E`, None `CCB8FF`).
  - The named colours in `Palette.h`: `gold FFD75E`, `hurt FF613D`, `heal 73D98C`, `block 73C7FF`, `warn FF9E45`, `dropWarn FF7A45`, `hpRed D94040`, `trackDark` and the other constants `ArenaShellScene.cpp` uses for effects.
  - `namespace words { const char* blocked(); shield(); noPower(); knockOut(); reflect(); weaknessSuffix(); }`, giving "BLOCKED!", "SHIELD", "NO POWER", "K.O.!", "REFLECT" and " x3!".
  - `std::string reflectAmount(int n)` gives "REFLECT -N", with `groupedInt` thousands.
  - `std::string groupedInt(int)`, `std::string upper(std::string_view)` (ASCII).

- [ ] **Step 1: Write the failing tests.**
  - `easeOutMatchesSwiftUI`: `easeOut(0)==0`, `easeOut(1)==1`, and `easeOut(0.5)` within 0.001 of the value today's `combatmotion::easeOut(0.5)` returns. Compute it once from the old header and paste it in.
  - `tweenTargetSameValueDoesNotRestart`, `tweenZeroSecondsSnaps`.
  - `easeOutBackOvershoots`: `easeOutBack(0.6) > 1`.
  - `wordsAreTheEffectWords`: each `words::` value is the string above. `reflectAmount(1200)=="REFLECT -1,200"`.
  - `elementColorsMatchToday`: every element's colour, plus `elementFrom("ice")==Ice` and `elementFrom("")==None`.
- [ ] **Step 2: Run them and see them fail.** Run the three cmake commands above. Expected: a build failure (missing headers).
- [ ] **Step 3: Implement the headers and sources.** Copy `CombatMotion.h` and the helpers verbatim. Change only the namespace.
- [ ] **Step 4: Run them and see them pass.** Expected: `100% tests passed`. Then run `tools/build-all.sh` far enough to see `cpp-fx-test PASS` (it is fine to stop it after that step).
- [ ] **Step 5: Record the tree id.** `snap.sh task-1`.

### Task 2: The module's event table, timelines and frame

**Files:**
- Create:
  - `cpp/fx/rrfx/Fx.h`: types and the `Engine`.
  - `cpp/fx/src/Map.cpp`: Input → Events.
  - `cpp/fx/src/Engine.cpp`: timelines and the frame.
  - `cpp/fx/tests/MapTests.cpp`, `cpp/fx/tests/EngineTests.cpp`.

**Interfaces:**
- Consumes: Task 1 (`Motion.h`, `Palette.h`, `Words.h`).
- Produces:
  ```cpp
  namespace rrfx {
  enum class Level { Full, Reduced };
  enum class Source { ArenaCast, ArenaHit, SelfCast, NoPower, TourneyHit, TourneyAssist };
  enum class SelfEffect { Cast, Heal, Shield };   // the caller's card-stat pick for a self cast, as the replay controller does
  struct Input {
    int64_t seq; Source source; int caster = -1, target = -1, aimed = -1;
    std::string label;            // the card's catalog name ("" if none)
    Element element = Element::None;
    int amount = 0;               // damage, or hp change magnitude
    bool weakness = false, blocked = false, knockedOut = false, poison = false, siphon = false;
    int reflected = 0;            // Arena: the number; tournament: 1 = yes
    bool selfCast = false; SelfEffect selfEffect = SelfEffect::Cast;
    int healed = 0, power = 0; bool revived = false, shielded = false, guarded = false;
  };
  enum class Kind { Cast, Hit, Heal, Shield, Block, KnockOut, NoPower, Poison, PowerGift };
  struct Event { int64_t seq; Kind kind; int actor = -1, target = -1; Element element; int amount = 0;
                 bool weakness = false, siphon = false; int reflected = 0; bool reflectedWord = false;
                 std::string label; bool boltAtHit = false; };
  std::vector<Event> map(const Input&);   // pure
  enum class Layer { Stage, Party, Overlay };
  struct Anchor { int slot; float x, y, radius; Layer layer; bool isMe; };
  enum class Shape { Disc, Ring, Text };
  struct Drawable { Shape shape; Layer layer; float x, y, radius, thickness; int segments;
                    uint32_t rgb; float alpha /*0..255*/; float scale; std::string text; float textSize; };
  struct Frame { std::vector<Drawable> drawables; float shakeX = 0, shakeY = 0; int shakeSlot = -1;
                 float cardFailOffsetX = 0; };
  class Engine {
   public:
    void setUnits(float density, float textScale);
    void setLevel(Level);                       // switching to Reduced clears bolts, bursts, shake, fail shake and the shimmer
    void setAnchors(const std::vector<Anchor>&);
    void setHandRect(float midX, float top);    // where NO POWER shows
    void setCastOrigin(int slot, float x, float y); // the Arena's card origin for my next bolt (Cocos resolveCastOrigin)
    void push(const Input&);                    // map + push; drops seq <= the last pushed
    void pushEvents(const std::vector<Event>&); // already-mapped events (Cocos side-based); same seq rule
    void pushResult(int outcome /*1 win, -1 lose, 0 other*/, float cx, float cy, float h);
    void step(float dt);                        // dt clamped to 0.05
    bool active() const;                        // anything still animating
    const Frame& frame();                       // rebuilt in place, no reallocation once warm
    double clock() const;
  };
  }
  ```
- The rules come from `ArenaShellScene.cpp:2228-2828`, with today's numbers. The controller's Cocos map (in the task brief) lists them. Each rule is a named function in `Engine.cpp`: `spawnPop`, `spawnBurst`, `spawnBolt`, `triggerShake`, `renderBolts`, `renderBursts`, `renderPops`.
  - The limits: 6 bolts, 8 bursts, 10 pops (12 text drawables at most).
  - Backlog: of more than 4 new inputs in one push batch, only the last 2 play. "One batch" is all the inputs pushed between two `step` calls.
  - Shake: a smaller shake never replaces a running bigger one.
- `map` rules (each pins one test):

  | Input | Events |
  | --- | --- |
  | `ArenaCast` | `Cast(actor=caster, target)`, with the bolt at the cast |
  | `ArenaHit`, blocked | `Block` |
  | `ArenaHit`, otherwise | `Hit(amount, weakness, siphon, reflected=N)`, plus `KnockOut` if knocked out |
  | `SelfCast` | `Cast(self)` with label `name+"!"` when `selfEffect==Cast`; `Heal` with label `name` uppercased when Heal; `Shield` with label `name` uppercased when Shield. This is what `CocosReplayController` passes today, so the module formats the label |
  | `NoPower` | `NoPower` |
  | `TourneyHit`, poison | `Poison(target, amount)`: a "-N" pop in the poison colour, no burst, no shake |
  | `TourneyHit`, self-cast | `Cast(self)` with label `name+"!"` |
  | `TourneyHit`, blocked or `aimed>=0` | `Cast(boltAtHit)` then `Block` on the target (the guard when aimed), plus a `Hit` pop with the amount when amount>0 |
  | `TourneyHit`, otherwise | `Cast(boltAtHit)` then `Hit(amount, weakness, reflectedWord=reflected)`, plus `KnockOut` if knocked out |
  | `TourneyAssist` | revived → `Heal` with label `upper(name)`; shielded or guarded → `Shield` with label `upper(name)`; healed>0 → `Heal("+N")`; power>0 → `PowerGift(target)` (the pip flash on the target, plus a gold label pop `upper(name)`) |

  Effect sub-events of one input share its seq, in order.
- [ ] **Step 1: Write the failing tests** (`MapTests.cpp`, `EngineTests.cpp`):
  - one test per row of the map table, named after the row, e.g. `tourneyPoisonIsAPoisonPopOnly`, `tourneyGuardedHitBlocksOnTheGuard`, `assistManaGiftFlashesThePartner`;
  - `hitFullSpawnsBurstShakeAndPop` / `hitReducedSpawnsOnlyAPlainPop`: the burst radius, duration 0.25 / 0.34 (weak), shake 3.5 / 7.5 pt, and pop text "-12" / "-12 x3!" with size 17 / 20 × textScale;
  - the same full and reduced pair for Block, Heal, Shield, KnockOut, NoPower and Poison;
  - `reflectWordInTournamentReflectNumberInArena`;
  - `limitsCapBoltsBurstsPops`: push 20 casts and 20 hits, then step; at most 6 bolts, 8 bursts and 10 pops;
  - `smallerShakeNeverReplacesBigger`;
  - `aBacklogPlaysOnlyTheLastTwo`;
  - `repeatedSeqIsDropped`;
  - `tournamentBoltLandsAfterFlight`: after a `TourneyHit` push, no hit pop at t=0.26 s and a pop at t=0.28 s; at reduced level, the pop at t=0;
  - `switchingToReducedClearsMotion`;
  - `busyTwoVTwoKeepsEveryInputAndCapsDrawables`: 4 anchors, 4 hits by different casters, 1 poison and 1 assist in one batch. Every input is accepted: the last seq pushed is the max. The caps hold, and the backlog rule applies;
  - `frameDoesNotReallocateWhenWarm`: the `drawables.capacity()` is unchanged over 100 steps after a warm-up.
- [ ] **Step 2: Run them and see them fail.** Same cmake commands. Expected: a compile failure.
- [ ] **Step 3: Implement `map` and `Engine`.** Port the rules line by line from the cited `ArenaShellScene.cpp` ranges. Sizes are in points × density. Text size is pt × density × textScale.
- [ ] **Step 4: Run them and see them pass.** Expected: all pass.
- [ ] **Step 5: Record the tree id.**

### Task 3: Tracks, pulses and the C header

**Files:**
- Create:
  - `cpp/fx/rrfx/Tracks.h`, `cpp/fx/src/Tracks.cpp`;
  - `cpp/fx/rrfx/Pulse.h`, `cpp/fx/src/Pulse.cpp`;
  - `cpp/fx/include/rrfx.h` (C only, `extern "C"` guarded), `cpp/fx/src/CApi.cpp`;
  - `cpp/fx/tests/TracksTests.cpp`, `cpp/fx/tests/CApiTests.c` (compiled as C by the test CMake, linked into the runner).

**Interfaces:**
- Produces:
  - **`HpTrack`**: `{ void set(float hp, float max, bool mine, Level); void holdUntil(double clock); void step(float dt, double clock); float shown() const; float trail() const; }`.
    - The opponent's bar is a `Tween` over `healthSeconds` (0 at reduced level or before the first State).
    - My bar eases with `1-exp(-18dt)` and snaps within 0.25. The gold trail holds 0.14 s and then eases with `1-exp(-7dt)`.
    - A hold freezes `shown()` until the clock passes it.
    - `Engine` owns one track per anchor slot: `Engine::setHp(int slot, float hp, float max)`, `Engine::hp(int slot) -> const HpTrack&`. A `boltAtHit` event sets `holdUntil(arrival)` on its target.
  - **`PowerTrack`**: `{ void set(double powerMilli, double refillPerSecond, int max, Level); void step(float dt); float shown() const; float pipFlash() const /*0..1*/; int flashPip() const; }`. It eases with `1-exp(-14dt)` and snaps at 0.005. The flash is 0.28 s when the whole number rises. A `PowerGift` event flashes the target's pip. The engine exposes `Engine::setPower(slot, …)` and `Engine::power(slot)`.
  - **Card motion:** `float cardLiftProgress(Tween&)` (lift over `liftSeconds`, 0 at reduced level), `CardLift liftFor(float progress)` (scale `1+0.06p`, raise `14p`), and `float springBackFactor(float age)` (`1-spring(age,.2,0)`, done at `age>=.3`).
  - **`Pulse.h`:** `struct RingStyle { float alpha, pad, thickness, radius; uint32_t rgb; bool visible; }` and `RingStyle pulse(PulseKind, double clock, Level, uint32_t baseRgb, bool hovered, bool allowed)`. The kinds are `WeaknessHalo, OpponentShield, MyShield, Incoming, DropRing, TargetRing, DragAura`, with today's numbers from `ArenaShellScene.cpp:2548-2700`. At reduced level only `DropRing` and `TargetRing` are visible, and `TargetRing` is fixed at pulse 0.5.
  - **C header `rrfx.h`:**
    - Types: an opaque `rrfx_engine`, plus `rrfx_input`, `rrfx_anchor`, `rrfx_drawable` (with `const char* text`, valid until the next `rrfx_frame`) and `rrfx_ring_style`, each mirroring the C++ structs. Enums as `int32_t` constants `RRFX_SOURCE_*`, `RRFX_LAYER_*`, `RRFX_SHAPE_*`, `RRFX_PULSE_*`, `RRFX_LEVEL_*`.
    - Functions: `rrfx_engine_new/free`, `rrfx_set_units`, `rrfx_set_level`, `rrfx_set_anchors(e, const rrfx_anchor*, int n)`, `rrfx_set_hand_rect`, `rrfx_set_cast_origin`, `rrfx_push(e, const rrfx_input*)`, `rrfx_push_result`, `rrfx_step`, `rrfx_active`, `rrfx_frame(e) -> int count`, `rrfx_drawable_at(e, int i, rrfx_drawable* out)`, `rrfx_shake(e, float* x, float* y, int* slot)`, `rrfx_card_fail_offset`, `rrfx_set_hp`, `rrfx_hp(e, slot, float* shown, float* trail)`, `rrfx_set_power`, `rrfx_power(e, slot, float* shown, float* flash, int* pip)`, `rrfx_pulse(kind, clock, level, rgb, hovered, allowed, rrfx_ring_style*)`, `rrfx_lift(float progress, float* scale, float* raise)`, `rrfx_spring_back(float age)`.
    - Words: `const char* rrfx_word(int32_t id)` with `RRFX_WORD_BLOCKED…RRFX_WORD_WEAKNESS_SUFFIX`.
    - Strings in `rrfx_input` are `const char*` and are copied in.
- [ ] **Step 1: Write the failing tests:**
  - `opponentHpTweensOverPointTwo`, `myHpEasesAndTrailHoldsThenFollows`, `reducedHpSnaps`;
  - `hpHoldsUntilImpactThenSlides`: push a `TourneyHit` on slot 1, then `setHp(1, 50, 100)` from 100. `hp(1).shown()==100` at t=0.25 s. After t=0.27+0.2 s it is within 0.5 of 50;
  - `powerEasesAndFlashesOnAWholeRise`, `manaGiftFlashesThePip`;
  - `pulseReducedKeepsOnlyDropAndTargetRings`;
  - `liftAndSpringBackMatchToday`;
  - In `CApiTests.c`, `cApiRoundTrip`: a C file creates an engine, pushes a `TourneyHit`, steps 0.3 s and reads a Text drawable "-12". `rrfx_word(RRFX_WORD_KNOCK_OUT)` is "K.O.!".
- [ ] **Step 2: Run them and see them fail.**
- [ ] **Step 3: Implement the tracks, the pulses and the C API.** The C API is a thin copy-in and copy-out over `Engine`, with no rules of its own.
- [ ] **Step 4: Run them and see them pass.**
- [ ] **Step 5: Record the tree id.**

### Task 4: Cocos baseline shots (device step, before any scene change)

**Files:**
- Create: in the workspace, `baseline/` with the shots and `baseline/README.md` (the device, the commands, the Game Mode).

- [ ] **Step 1: Ask for a device.** The controller asks the owner which Android device is free (Pixel 10a preferred, the Fold5 otherwise). Back up the app prefs.
- [ ] **Step 2: Install today's build.** Run `./gradlew :android-cocos:app:assembleKotlinDittoDebug`, then `adb -s <serial> install -r` the APK.
- [ ] **Step 3: Take the shots.** Run `tools/ditto-cpp/run-cocos-replay.sh` (the kotlinDitto arm; read its header for the flavor flag) three times. Keep the `dense`, `dense-weak` and `result` shots from each run, plus one run with `--es effects reduced`. Expected: each run logs `FINISHED elapsed=28500 result=LOSE`.
- [ ] **Step 4: Restore the device.** Press HOME, restore the prefs and Game Mode. Record the tree id.

### Task 5: Every hit and assist in the cores (twins) and on the host

**Files:**
- Modify:
  - `apple/Packages/RRNet/Sources/RRFormat/TourneyMatchClientCore.swift`: `hit` :686, `assisted` :712, `watchHit`, `watchAssist`, `resetMatch` :413, and the COUNTDOWN reset :596.
  - `android/core/src/main/kotlin/com/ditto/runeraid/net/TourneyMatchClientCore.kt`: `hit` :642, `assisted` :661, `watchHit` :1109, `watchAssist` :1122, and the resets.
  - `apple/Packages/RRNet/Sources/RRFormat/TourneyMatchCore.swift`: `forward` :1550.
- Test:
  - `apple/Packages/RRNet/Tests/RRFormatTests/TourneyMatchClientCoreTests.swift`;
  - `android/core/src/test/kotlin/com/ditto/runeraid/net/TourneyMatchClientCoreTest.kt`;
  - the host core's test file (`TourneyMatchCoreTests.swift`).

**Interfaces:**
- Produces:
  - Swift: `public private(set) var fxHits: [TourneyWatchHit]` on `TourneyMatchClientCore` and on `TourneyMatchCore`, plus `static let fxHitCap = 32`.
  - Kotlin: `var fxHits: List<TourneyWatchHit>` (private set) and `FX_HIT_CAP = 32`.
  - The list is newest last. Each entry is a `TourneyWatchHit` built from the `TourneyHit` or `TourneyAssist`, with the seq from the existing `takeSeq()` (the watch mode's own seq while watching), and `aimed`, `poison` and `selfCast` filled.
  - It is kept alongside today's `lastHitTaken`, `lastResult` and `assistLines`, which stay unchanged.
  - It is cleared where `lastHitTaken` is cleared.
  - On the host, `forward` appends every hit, poison tick and assist (the same `TourneyWatchHit` it puts in `feedHits`) and keeps the newest 32. `feedHits` is unchanged.
- The twin tests have the same names and the same input and expected values on both sides, which is how these twins share vectors (there are no JSON vectors for the cores).
- [ ] **Step 1: Write the failing twin tests:**
  - `everyHitAndAssistIsNumberedInOrder`: a hit taken, my hit, then an assist. `fxHits.map(\.seq)` rises, and there are 3 entries.
  - `partnersHitOnOpponentIsKept`: 2v2, me slot 0, partner slot 1, an opponent at slot 2. `TourneyHit(caster 1, target 2, damage 9)` is in `fxHits`, and `lastResult` is unchanged (nil).
  - `poisonTickOnOpponentIsKept`.
  - `fxHitsKeepTheNewest32`: after 40 hits, the count is 32 and the first entry is the 9th hit.
  - `fxHitsClearOnNewCountdown`.
  - `watchingFillsFxHits`.
  - Host: `forwardKeepsEveryEventBeyondSix`: 10 events give `feed.hits.count==6` and `fxHits.count==10`.
- [ ] **Step 2: Run them and see them fail.** Run `swift test --package-path apple/Packages/RRNet --filter RRFormatTests` and `./gradlew :android:core:test`. Expected: FAIL.
- [ ] **Step 3: Implement.** Append in each intake path before today's early returns, so dropped hits are still listed.
- [ ] **Step 4: Run them and see them pass.** Run the same commands plus `./gradlew :shared:jvmTest`. Expected: PASS, with no change in other tests.
- [ ] **Step 5: Record the tree id.**

### Task 6: The Cocos scene on the module (Arena unchanged)

**Files:**
- Modify:
  - `android-cocos/app/src/main/cpp/CMakeLists.txt`: `add_subdirectory(${CMAKE_CURRENT_SOURCE_DIR}/../../../../../cpp/fx ${CMAKE_BINARY_DIR}/rrfx)`, link `rrfx`, and raise `runeraid_cocos` to `cxx_std_17`. `rrfx`'s tests build only at top level.
  - `android-cocos/app/src/main/cpp/ArenaShellScene.cpp/.h`: remove the effect rules and the FX structs (h:42-78, 147-222). Keep `fxRoot`, its draw nodes and the label pool. Add `rrfx::Engine fx_;`. The Arena then works as follows:
    - `processPresentationEvents` converts the side-based JSON events to `rrfx::Event` (decision 3) and calls `pushEvents`.
    - `resolveCastOrigin` feeds `setCastOrigin`.
    - Each frame, `update` calls `fx_.step(dt)`.
    - `renderFxFrame` draws `fx_.frame()`: a Disc becomes `drawSolidCircle`, a Ring becomes `drawRing` with its segments, Text goes to the pool labels, and the layer picks the clipped node.
    - The HP and power bars read `fx_.hp(slot)` and `fx_.power(slot)`.
    - The pulses come from `rrfx::pulse`, and the lift and spring-back from the module.
    - Anchors: my portrait is slot 0 on `Party`, the primary opponent is slot 1 on `Stage`. In 2v2, each `DropTarget.slot` and party member's slot at its portrait.
  - Delete `android-cocos/app/src/main/cpp/CombatMotion.h`, and include `rrfx/Motion.h` where it was used (`grep -rn CombatMotion android-cocos/app/src/main/cpp`).

**Interfaces:**
- Consumes: Tasks 1–3 (`rrfx::Engine`, `map`, `Tracks`, `Pulse`, `Motion`).

- [ ] **Step 1: Build both flavors before the change.** Run `./gradlew :android-cocos:app:assembleKotlinDittoDebug :android-cocos:app:testKotlinDittoDebugUnitTest` and `./gradlew -PincludeCppDitto=true :android-cocos:app:assembleCppDittoDebug`. Expected: PASS. If cppDitto can't build on this Mac (its AAR is absent), record that and use a compile-only check of the C++ sources instead.
- [ ] **Step 2: Move the scene to the module.** `grep -n '"BLOCKED!"\|"K.O.!"\|"SHIELD"\|"NO POWER"\|"REFLECT\| x3!' android-cocos/app/src/main/cpp/*.cpp` must find nothing in `ArenaShellScene.cpp` (`RaidBadges.cpp`'s Raid "SHIELD" stays).
- [ ] **Step 3: Build and run the unit tests.** Same commands as Step 1. Expected: PASS.
- [ ] **Step 4: Run the replay on the same device as Task 4** (ask first). Take the same shots and compare them side by side with the baseline (the controller looks at them). Expected:
  - the layout is identical;
  - pops, bursts and bolts look the same, allowing for frame timing;
  - `FINISHED elapsed=28500 result=LOSE`.

  Write the comparison into the workspace's `task-6-report.md`. Restore the device.
- [ ] **Step 5: Record the tree id.**

### Task 7: Cocos inputs with slots: Arena hit fields, the tournament duel, 2v2 and watching

**Files:**
- Create: `android/core/src/main/kotlin/com/ditto/runeraid/net/DuelFxInput.kt` (pure), with its test `DuelFxInputTest.kt`.
- Modify:
  - `android/net/src/main/kotlin/com/ditto/runeraid/net/ArenaClient.kt`: the `UiState` gains `fxInputs: List<DuelFxInput>` (newest last, at most 32). It is appended at my cast (:931: `ArenaCast` 0→1, or `SelfCast` with `selfEffect` from the card's stats, as `CocosReplayController.recordCastEvents` decides), at an incoming cast (:853: `ArenaCast` 1→0 and `ArenaHit` 1→0), at `arena_hit` (:889: `ArenaHit` 0→1) and at NO_POWER (:958).
  - `android-cocos/app/src/main/kotlin/com/ditto/runeraid/cocos/CocosReplaySnapshot.kt`: the snapshot and `CocosReplayState` gain `fxInputs` (JSON array key `"fxInputs"`, the fields of `DuelFxInput`, with the element as the lowercase name and the label as the card's catalog name).
  - `CocosDuelAdapter.kt`: fills `fxInputs` from `TourneyMatchClientCore.fxHits`, through `DuelFxInput.of(TourneyWatchHit, Balance)`, in fight and watch mode.
  - kotlinDitto `PocNetworkingLauncher.kt` `KotlinEventTracker` (:498-681): it passes `ui.fxInputs` through, and its text-parsing branches for hits, blocks, NO POWER and self-casts go. Only the state-edge detection stays: the opponent's shield rising, the opponent's heal, and KO. That emits side-based events as today with `label = null`, so the module supplies the words. Its "BLOCKED!", "NO POWER" and "+N" literals go.
  - `CocosReplayController.kt`: drop the literals at :303 and :351 (pass `label = null`). It keeps its side-based events (decision 3).
  - `ArenaShellScene.cpp`: `applyReplayJson` reads `"fxInputs"` into `rrfx::Input` and calls `fx_.push`. The anchors cover every hero by slot in the tournament duel and while watching (watching: side A's hero is "me" for the party, with no input).
- Test:
  - `android-cocos/app/src/test/.../CocosDuelAdapterTest.kt`: `tournamentHitsBecomeFxInputs`, `watchingFillsFxInputs`, `twoVTwoInputsCarrySlots`;
  - `CocosReplaySnapshotTest.kt`: the `"fxInputs"` key and its fields;
  - android/net's `ArenaClient` tests (or a new `ArenaClientFxTest`): `castHitAndNoPowerAppendFxInputs`.

**Interfaces:**
- Produces (Kotlin, android/core): `data class DuelFxInput(seq: Long, source: Source, caster: Int, target: Int, aimed: Int = -1, cardId: Int = 0, label: String = "", element: String = "", amount: Int = 0, weakness, blocked, knockedOut, poison, siphon: Boolean = false, reflected: Int = 0, selfEffect: SelfEffect = CAST, healed: Int = 0, power: Int = 0, revived, shielded, guarded: Boolean = false)`, with `enum Source { ARENA_CAST, ARENA_HIT, SELF_CAST, NO_POWER, TOURNEY_HIT, TOURNEY_ASSIST }` and `companion fun of(hit: TourneyWatchHit, cardName: (Int) -> String?, cardElement: (Int) -> String?): DuelFxInput`. The Swift twin is in Task 8, with the same field names.
- [ ] **Step 1: Write the failing tests** listed above, plus `DuelFxInputTest.ofTourneyHitCopiesEveryField`.
- [ ] **Step 2: Run them and see them fail.** Run `./gradlew :android:core:test :android:net:testDebugUnitTest :android-cocos:app:testKotlinDittoDebugUnitTest` (check the net module's test task name with `./gradlew :android:net:tasks`). Expected: FAIL.
- [ ] **Step 3: Implement the Kotlin and C++ changes.** Then confirm that `grep -rn '"BLOCKED!"\|"NO POWER"\|"K.O.!"' android-cocos/app/src/main android-cocos/app/src/kotlinDitto` finds nothing.
- [ ] **Step 4: Run the tests and both builds.** The commands from Step 2, plus Task 6 Step 1's builds. Expected: PASS.
- [ ] **Step 5: Run a quick device check** (ask first; Fold5 or Pixel 10a). Install `-r`. Run an Arena replay (no change from Task 6), then a tournament 1v1 against a host bot.
  - Host: the iPad simulator or the Mac host, Bluetooth only, `RR_TOURNEY=1v1 RR_TOURNEY_BOTS=1 RR_TOURNEY_START=1 RR_TOURNEY_PLAY=auto` — or ask whether the physical iPad is free.
  - Phone: `--es tourney register --ez autoPlay true`.
  - Expected: bolts, pops and bursts on the phone's duel.

  Restore the device.
- [ ] **Step 6: Record the tree id.**

### Task 8: `RRFx` in SwiftPM, the Swift `FxEngine`, and Swift fx inputs

**Files:**
- Create:
  - The symlink `apple/Packages/RRNet/Sources/RRFx` → `../../../../cpp/fx` (decision 2).
  - `apple/Packages/RRNet/Sources/RRFormat/FxEngine.swift`.
  - `apple/Packages/RRNet/Sources/RRFormat/DuelFxInput.swift`.
  - `apple/Packages/RRNet/Sources/RRFormat/DuelDragRule.swift`.
  - Tests: `apple/Packages/RRNet/Tests/RRFormatTests/FxEngineTests.swift`, `DuelFxInputTests.swift`, `DuelDragRuleTests.swift`.
- Modify:
  - `apple/Packages/RRNet/Package.swift`: `.target(name: "RRFx", exclude: ["tests", "CMakeLists.txt"], cxxSettings: [.headerSearchPath(".")])`. RRFormat depends on `"RRFx"`. Add `cxxLanguageStandard: .cxx17` to the package.
  - `RRNet/ArenaClient.swift`: `fxInputs: [DuelFxInput]`, appended at the same four points as the Kotlin twin (:952, :986, :1037, :1068).
  - `RRNet/DuelModel.swift`: `var fxInputs: [DuelFxInput] { get }`, and the `ArenaClient` extension.
  - `RRNet/TourneyMatchClient.swift`: `fxInputs`, mapped from `core.fxHits` with the catalog's name and element.

**Interfaces:**
- Consumes: the C header (Task 3), the core's `fxHits` (Task 5).
- Produces:
  - **`public struct DuelFxInput: Equatable, Sendable`**: the same fields as the Kotlin twin, Swift-cased (`seq: Int64, source: Source, caster, target, aimed: Int, cardID: UInt32, label, element: String, amount: Int, weakness, blocked, knockedOut, poison, siphon: Bool, reflected: Int, selfEffect: SelfEffect, healed, power: Int, revived, shielded, guarded: Bool`), plus `static func from(_ hit: TourneyWatchHit, name: (UInt32) -> String?, element: (UInt32) -> String?) -> DuelFxInput`.
  - **`public final class FxEngine`** (owns `rrfx_engine*`, frees it in `deinit`):
    - setup: `init()`, `units(density: Float = 1, textScale: Float)`, `level: FxLevel` (`.full`/`.reduced`), `anchors(_ : [FxAnchor])`, `handRect(midX:top:)`, `castOrigin(slot:point:)`;
    - feeding: `push(_ : DuelFxInput)`, `push(_ : [DuelFxInput])` (only seqs above the last pushed), `result(_ outcome: Int, center: CGPoint, height: CGFloat)`;
    - stepping: `step(_ dt: TimeInterval)`, `var active: Bool`;
    - reading: `frame(_ body: (FxDrawable) -> Void)` (visits without allocating), `shake: (offset: CGVector, slot: Int)`, `cardFailOffset: CGFloat`;
    - tracks: `setHP(slot:hp:max:)`, `hp(slot:) -> (shown: Float, trail: Float)`, `setPower(slot:milli:refill:max:)`, `power(slot:) -> (shown: Float, flash: Float, pip: Int)`;
    - statics: `static func pulse(_ : FxPulse, clock: Double, level: FxLevel, rgb: UInt32, hovered: Bool, allowed: Bool) -> FxRing`, `static func lift(_ progress: Float) -> (scale: CGFloat, raise: CGFloat)`, `static func springBack(_ age: Float) -> CGFloat`, `static func word(_ : FxWord) -> String`.
  - `FxAnchor(slot:center:radius:layer:isMe:)`, `FxDrawable(shape:layer:center:radius:thickness:segments:rgb:alpha:scale:text:textSize:)`, `FxRing(alpha:pad:thickness:radius:rgb:visible:)`.
  - **`public enum DuelDragRule`**:
    - `static let startDistance: CGFloat = 8, castLift: CGFloat = 90, flickPredicted: CGFloat = -260, velocityLookahead: TimeInterval = 0.2`;
    - `static func started(_ translation: CGVector) -> Bool`;
    - `static func flung(translation: CGVector, velocity: CGVector) -> Bool`, true when `dy < -90` or `dy + vy*0.2 < -260` (screen y-down);
    - `static func aimProgress(oneVOne: Bool, translation: CGVector, overHero: Bool) -> Double`: 1v1 `-dy/150`; 2v2 `overHero ? 1 : hypot/150`.
- [ ] **Step 1: Write the failing tests:**
  - `fxEnginePlaysATourneyHit`: push, `step(0.3)`, a Text drawable "-12".
  - `fxWordsComeFromTheModule`: `FxEngine.word(.blocked) == "BLOCKED!"`.
  - `duelFxInputFromWatchHitCopiesEveryField`, the twin of Kotlin's `ofTourneyHitCopiesEveryField`, with the same values.
  - `dragStartsAtEight`, `flingByDistanceAndByVelocity`, `aimProgressMatchesToday`.
  - RRNetViewTests (`tools/rrnet-view-tests.sh --filter ArenaMockTests`): `arenaFxInputsFollowCastAndHit`, using the existing mock.
- [ ] **Step 2: Run them and see them fail.** Run `swift test --package-path apple/Packages/RRNet --filter RRFormatTests`. Expected: FAIL.
- [ ] **Step 3: Implement the target, the wrappers and the inputs.**
- [ ] **Step 4: Run them and see them pass.** Then build the player and the host for the iOS simulator and for macOS (the four AGENTS.md commands). Expected: BUILD SUCCEEDED ×4.
- [ ] **Step 5: Record the tree id.**

### Task 9: `DuelScene`: drawing and input

**Files:**
- Create, under `apple/Packages/RRNet/Sources/RRNet/Duel/`:
  - `DuelScene.swift`: an `SKScene` with `scaleMode = .resizeFill`, holding a `model: any DuelModel`, `table: TableClient`, `tablet: Bool` and `watchRow: String?`.
  - `DuelSceneView.swift`: a `UIViewRepresentable`/`NSViewRepresentable` wrapper around an `SKView`, as `MeshGraphView.swift:266-334` does, with `ignoresSiblingOrder`, `preferredFramesPerSecond = 60` and the drag source.
  - `DuelNodes.swift`: `NineSliceNode` (an `SKSpriteNode` with `centerRect` from `UIArt.nineSlice`, filtering `.nearest`), `MessageCardNode`, `BackdropNode`, `OpponentCardNode`, `HandCardNode`, `MemberCardNode`, `HPBarNode`, `PowerGaugeNode`, `ClockNode` and `AimBadgesNode`.
  - `DuelTextures.swift`: a cached `SKTexture` per portrait, backdrop, card art and UI frame, from the existing `Portraits`, `BackgroundArt`, `CardArt` and `UIArt` loaders. Plus the disc texture (decision 4).
- Modify: the three call sites, which become `DuelSceneView(model:table:layout:tablet:watchRow:)` (the `.dynamicTypeSize` modifiers go, because the scene caps the text itself):
  - `RRNet/ArenaView.swift:32`;
  - `RRNet/TournamentLobbyView.swift:32`;
  - `RRNet/TournamentLadderView.swift:171`.
- Test: `apple/Packages/RRNetViewTests/Tests/RRNetViewTests/DuelSceneTests.swift`.

**Interfaces:**
- Consumes: `ArenaDuelLayout.of(...)`, `ArenaLayout`, `ArenaMessage.lines`, `ArenaFeedback.newest`, `ArenaChip.statuses` and `PixelLabel`. Plus `DuelModel` and `DuelDragRule` (Task 8).
- Produces:
  - **`DuelScene`:**
    - `func layout(size: CGSize, fontScale: CGFloat)`, called on size or text-size changes.
    - `func refresh()`, called each `update` and only re-setting a node when its value changed.
    - Node names: `"message"`, `"backdrop"`, `"opponent.<slot>"` (1v1: `"opponent.1"`), `"hand.<index>"`, `"member.<slot>"`, `"clock"`, `"watchRow"`.
    - `func heroSlot(at: CGPoint) -> Int?`.
    - Input entry points shared by touch and mouse: `beginPress(at:)`, `movePress(to:at time:)`, `endPress(at:at time:)`, `cancelPress()`.
  - The text scale is `min(fontScale, 1.3)` for the fight and `min(fontScale, 1.15)` for the Message card.
    - iOS: `UIFontMetrics.default.scaledValue(for: 1)` from the view's trait collection.
    - macOS: 1.
- What it draws: everything in the spec's section 3 list, with the same words from the same sources as `ArenaDuelView` (`ArenaView.swift:133-513`, `ArenaViews.swift`), at the sizes `ArenaDuelLayout` gives. Pixel art uses `.nearest` filtering.
- Input: the same behaviour as `ArenaView.swift:404-458`.
  - A tap selects (1v1) or casts to the default target (2v2).
  - A drag starts at `DuelDragRule.started`, aims with `aimProgress`, shows the drop rings from `model.canTarget`, and on release casts per the 1v1 or 2v2 rule. Then `endAim()`.
  - A layout change during a drag calls `cancelPress()`, which runs `endAim()` with no cast.
  - Watching takes no input.
- [ ] **Step 1: Write the failing tests** (headless on the Mac: an `SKView` in an offscreen window; `scene.layout(...)`, then node lookups). Use the mock models: `ArenaClient.startMock` (1v1 and `2v2`), plus a small test double of `DuelModel` for watching.
  - `drawsEveryPartOfA1v1`: the nodes above exist, and the clock shows `m:ss` while live.
  - `drawsFourHeroesIn2v2WithTeamCaptions`.
  - `watchModeHasNoHandAndShowsTheWatchRow`.
  - `tapSelectsIn1v1AndCastsIn2v2`.
  - `dragUpNinetyCasts`, `dragUpEightyNineDoesNot`.
  - `dropOnAHeroCastsAtThatSlot`, `dropOnAHeroThatCantTakeTheCardDoesNot`.
  - `layoutChangeCancelsTheDrag`: no cast, and `endAim` called.
  - `namesNotSlots`: no `PixelLabel` text matches `/\bP\d\b/`.
  - `textScaleIsCapped`: at `fontScale` 2.0 the fight labels use 1.3× and the message 1.15×.
- [ ] **Step 2: Run them and see them fail.** Run `tools/rrnet-view-tests.sh --filter DuelSceneTests`. Expected: FAIL.
- [ ] **Step 3: Implement the scene, the nodes, the wrapper and the call sites.**
- [ ] **Step 4: Run them and see them pass.** Then build the 4 Apple targets. Then take simulator screenshots of the Arena mock 1v1 and 2v2 (`RR_ARENA_MOCK=2v2`) on an iPhone and an iPad simulator, and of the Mac player, next to shots of today's SwiftUI duel from before the change (`RR_VIEWTEST_SHOTS` or `simctl io screenshot`). The controller compares them: the same layout, words and art. Save them to the workspace.
- [ ] **Step 5: Record the tree id.**

### Task 10: `DuelScene`: effects, VoiceOver and Reduce Motion

**Files:**
- Create:
  - `RRNet/Duel/FxNodePool.swift`: draws `FxEngine.frame` with the pool of decision 4, on three layer nodes (`Stage` clipped by an `SKCropNode` to the backdrop, `Party` clipped to the party area, `Overlay` unclipped).
  - `RRNet/Duel/DuelAccessibility.swift`.
  - `RRNet/Duel/MotionPreference.swift`: a live Reduce Motion reader with a change callback, on iOS and macOS.
- Modify: `DuelScene.swift`. Each `update(_:)`:
  - set the anchors from the hero nodes' portrait centres;
  - push `model.fxInputs`;
  - `setHP`/`setPower` from the model;
  - `step(dt)`;
  - draw the pool;
  - apply the shake to the scene's root content node;
  - set the HP bars from `hp(slot:)` (with the gold trail on mine) and the gauge from `power(slot:)` (with the pip gleam);
  - draw the pulses from `FxEngine.pulse` (weakness halo, shields, INCOMING! outline, drop rings, target ring, drag aura), and the card lift and spring-back from `FxEngine.lift`/`springBack`;
  - push the result shimmer on the first FINISHED.

  `setHandRect` is the hand's midX and top. The Arena's `castOrigin` is the cast card's centre.
- Test: `DuelSceneTests.swift` (more cases).

**Interfaces:**
- Consumes: `FxEngine` (Task 8), `DuelScene` (Task 9).
- Produces:
  - `final class DuelAccessibility { init(view: SKView); func rebuild(scene: DuelScene); func announce(_ : String) }`. The elements and their labels, traits and actions are decision 8's list. The 2v2 actions are each hero's affordable, targetable cards: today's `castActions(on:_:)` logic, moved onto the scene and named with `teams.castOn`. Announcements:
    - the watched winner, once per `watchWinnerKey`;
    - INCOMING! when it appears.
  - `MotionPreference.reduced: Bool` and `onChange: (Bool) -> Void`, which sets `FxEngine.level`.
- [ ] **Step 1: Write the failing tests:**
  - `aHitShowsAPopNode`: the mock opponent hits; after `update` steps of 0.3 s, a pool label reads "-N".
  - `nodeCountIsStableAcrossFrames`: the scene's total node count is the same after 300 frames of a busy mock 2v2 as after 10.
  - `reduceMotionFlipsTheEngine`: set `MotionPreference` to reduced mid-match. The bolt disc nodes hide at once, and a hit still shows a plain pop.
  - `accessibilityHasCastActions`: 1v1 hand elements each have a "Cast" action. 2v2 hero elements have "Cast {card} on {name}" with hero names, and running one calls `cast(_:at:)` with that slot.
  - `incomingIsLabelled`: "Incoming Fireball, fire".
  - `watchedWinnerAnnouncedOnce`.
- [ ] **Step 2: Run them and see them fail.**
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run them and see them pass.** Then build the 4 Apple targets. Then check on an iPhone simulator with VoiceOver's accessibility tree (`axe describe-ui` or the `rune-raid-build-and-test` recipe): the cast actions are listed. With Reduce Motion on (`xcrun simctl ui <dev> … ` or Settings), no bolt flies.
- [ ] **Step 5: Record the tree id.**

### Task 11: `BoothDuelScene`: the booth's live match

**Files:**
- Create:
  - `RRNet/Duel/BoothDuelScene.swift`: the stage strip, the fighter cards, the hit log and the watcher strip.
  - `RRNet/Duel/BoothDuelView.swift`: the `SKView` wrapper plus the accessibility elements.
- Modify:
  - `RRNet/HostDuelView.swift`: the body becomes `BoothDuelView(...)`, with the same init parameters, so `HostTournamentBoardView` (`HostTournamentViews.swift:805`) is unchanged.
  - `TournamentHost.swift`: `booth` passes a reader of `matches.core.fxHits`.
- Test: `apple/Packages/RRNetViewTests/Tests/RRNetViewTests/HostDuelViewTests.swift` (rewritten for the scene).

**Interfaces:**
- Consumes:
  - `TourneyWatchFeed`, `TourneyMatchSeat`, `BoothPing` (`track(player:)`, `state(player:)`, `nowMs`), `PingTrack.bins(nowMs:)`, `PingReading.of` and `PingBand`;
  - `TourneyHostText` and the `teamName`, `line` and `watchers` closures;
  - `BoothStyle`;
  - `FxEngine`, `DuelFxInput.from`;
  - `TourneyMatchCore.fxHits` (Task 5).
- Produces: `BoothDuelScene`, with node names `"stage"`, `"banner"`, `"fighter.<slot>"`, `"ping.<slot>"`, `"hitlog.<0..2>"` and `"watchers"`.
- The scene draws what `HostDuelView.swift:60-330` draws today, with the same words, colours and sizes:
  - Banner per phase: `startingIn`, `m:ss`, `boothWins`, `winsByForfeit`, `teamWins`, `teamWinsByForfeit` and `replayLine`.
  - The 1v1 cards are scaled ×1.25. The 2v2 team headers are gold.
  - `BoothHPBar` turns orange under 30 %.
  - The ping graph is an `SKShapeNode` path with `topMs 200`, a dashed line at 150 ms, a gap where a bin is empty, and the `PingBand` colours. No graph for bots.
  - The won card is highlighted gold and the lost card is at 0.75 opacity.
  - The ping graph and the readings refresh once a second, as today.
- Effects (decision 9): one anchor per fighter card portrait on `Overlay`, at `BoothStyle.scale` text scale. The shake applies to the hit card. HP bars come from `hp(slot:)`. Bolts fly between the cards.
- Reduce Motion follows `MotionPreference`.
- Accessibility: each fighter card is one element with today's combined label. The banner is an element with `.updatesFrequently`. The hit log lines are elements.
- [ ] **Step 1: Write the failing tests:**
  - `boothDrawsStageCardsLogAndWatchers`;
  - `boothBannerFollowsThePhase`;
  - `boothPlaysHostHits`: 10 `fxHits` all push, beyond the feed's 6;
  - `boothPingGraphHasAGapWhereNoSample`;
  - `boothNamesNotSlots`;
  - `boothNodeCountStable`.
- [ ] **Step 2: Run them and see them fail.** Run `tools/rrnet-view-tests.sh --filter HostDuelViewTests`.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run them and see them pass.** Then build the host for the iOS simulator and for macOS. Then run the host on the iPad simulator, Bluetooth only, with `RR_TOURNEY=2v2 RR_TOURNEY_BOTS=8 RR_TOURNEY_START=1 RR_TOURNEY_PLAY=auto`, and screenshot a live match next to a shot of today's booth. The controller compares them.
- [ ] **Step 5: Record the tree id.**

### Task 12: Remove the old SwiftUI duel

**Files:**
- Modify: `RRNet/ArenaView.swift` (delete `ArenaDuelView`, L133-513), `RRNet/ArenaViews.swift`, `RRNet/HostDuelView.swift` and `RRNet/BoothViews.swift`. Delete each type that nothing references any more, checking with `grep -rn '<TypeName>' apple/`. Candidates:
  - `ArenaMessageCard`, `OpponentLook`, `OpponentCardFace`, `OpponentHPBar`, `ArenaPartyMember`, `DuelAimBadge(s)`, `DuelCastAction(s)`, `ArenaPartyArea`, `ArenaPartyStack`, `ArenaMemberCard`, `MemberHPBar`, `BoothFighterCard`, `BoothHPBar` and `PingGraph`.
  - Keep anything that the lobby, result, ladder, Raid or booth registration, bracket and champion screens still use (`ArenaArtView`, `ArenaChip`, `PlayingCard`, `BoothCard`, `WatcherChip`, …).
- Modify: the RRNetViewTests that only tested deleted views (`ArenaViewTests`'s `opponentCardKeepsOneHeight`, `partyFitsItsSplit`): move what they checked to `DuelSceneTests`, or delete them if `DuelSceneTests` already covers it.

- [ ] **Step 1: Delete the dead code.**
- [ ] **Step 2: Run the tests and builds.** Run `tools/rrnet-view-tests.sh`, `swift test --package-path apple/Packages/RRNet --filter RRFormatTests`, and the 4 Apple builds. Expected: PASS, BUILD SUCCEEDED ×4, and no new warnings about unused code.
- [ ] **Step 3: Record the tree id.**

### Task 13: Docs, skills and the full check

**Files:**
- Modify:
  - **`AGENTS.md`:**
    - a "Shared C++ (`cpp/`)" bullet in "Where things live": the module, the C bridge, and the rule that new shared code and words go in `cpp/`;
    - the build-all line becomes 13 steps;
    - the cpp-fx test command in the table.
  - **`docs/guide/01-*`:** the new build step.
  - **`docs/guide/06-*`:**
    - the duel scene, the booth scene, the effects table, Reduce Motion as Apple's reduced level, and the C-bridge decision with its reason;
    - remove the booth's "SwiftUI, no SpriteKit, no animated hits" and "Stage 1 adds no motion" lines;
    - "Adding an effect" now starts in `cpp/fx`.
  - **`docs/guide/09-*`:**
    - known limits: the tournament REFLECT has no number, the tournament has no siphon burst, and the bolt starts at the hit;
    - the deployment-target gap;
    - anything deferred.
  - **`docs/guide/02-*`:** the `rrnet-view-tests` scene tests.
  - **`docs/STATUS.md`.**
  - The four `rune-raid-*` skills.
  - **`docs/skill-findings/FINDINGS.md`:** a phase summary, or "none found" (no Ditto code changes here).
  - **`android-cocos/README.md`:** the module.

- [ ] **Step 1: Update the docs.** Every number and name must match the code (grep each one).
- [ ] **Step 2: Run the full check.**
  - `tools/build-all.sh`. Expected: 13 × PASS in `build/logs/summary.txt`.
  - `./gradlew :shared:simulate`, then `./gradlew :shared:simulateArena`. Expected: the gates pass. If `docs/balance-sim.md` and `docs/arena-sim.md` changed only in their headers, revert them.
  - `tools/rrnet-view-tests.sh`. Expected: PASS.
- [ ] **Step 3: Record the tree id.**

### Task 14: The physical lab and the performance gates

**Files:**
- Modify: `docs/STATUS.md`, guide 09's limits if anything new turns up, and the workspace's `task-14-report.md`.

- [ ] **Step 1: Ask for devices, then install.** The controller asks the owner which devices are free: the iPad host, iPhone 14, iPhone 11, Fold5, Pixel 10a, the Mac player, and any others. Back up each one, then install the final build (`adb install -r` on Android, `devicectl` / Xcode on Apple).
- [ ] **Step 2: Run the tournaments.** On the physical iPad host, on LAN, run a 1v1 and then a 2v2 tournament, with the iPhone 14, iPhone 11, Fold5, Pixel 10a and the Mac player as fighters and watchers. Expected:
  - effects on every phone's duel and on the booth;
  - names, never slots;
  - the tournament's bolt lands at the hit.
- [ ] **Step 3: Run an Arena duel** iPhone against iPhone, and Cocos against Cocos.
- [ ] **Step 4: Check accessibility.**
  - VoiceOver on an iPhone: the cast actions, "Cast {card} on {name}" in 2v2, INCOMING!, and the watched winner.
  - TalkBack on the Fold5: "Cast {card} on {name}".
  - Reduce Motion on one iPhone: numbers and words show, and nothing flies or shakes.
- [ ] **Step 5: Run the gates.**
  - **iPhone 11:** 60 fps through a busy 2v2 with full effects. Record with `xcrun xctrace record --template 'Animation Hitches' --device <udid> --attach RuneRaidPlayer --time-limit 60s`. Expected: no hitches over the duel window. If the iPhone 11 isn't free, use the lowest Apple phone that is, and say so.
  - **iPad booth:** the fighters' `max gap ms live` and RTT in the `hub(host): stats` lines are ≤ 28 ms and ≤ 336 ms.
  - **Cocos:** run `tools/perf` (`duel-window.sh`, `measure.sh`; read `tools/perf/README.md`) on the Fold5 in both Game Modes, during a tournament duel with effects. Expected: G1 ≤ 5 %, and FrameTimeline missed deadlines within guide 06's gate.
- [ ] **Step 6: Update STATUS and restore every device.** Record what ran where, and list everything "not verified on hardware". Restore every device (prefs, Game Mode, fold state, settings, HOME). The iPad host ends launched with only `RR_HOST_CODE=LABX`, in RAID, nothing open.
