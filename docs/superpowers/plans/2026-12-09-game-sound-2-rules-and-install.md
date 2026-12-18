# Game Sound 2: the shared sound rules and the installer — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A tested C++17 module `cpp/sfx` (`rrsfx`) that decides which sound plays for every duel effect, Raid
moment and screen, and `tools/audio/install_audio.py`, which encodes the 51 approved sounds into both apps. Nothing
plays yet: the players and the SOUND settings are Plan 3, the Raid wiring Plan 4.

**Architecture:** `rrsfx` is pure logic beside `cpp/fx`: a cue catalog generated from the approved set JSONs, the
effect and Raid mapping tables, music selection, a voice limiter and the gain math, with a C header for Swift. It does
not depend on `rrfx`; `rrfx` gains a small C call that hands out its events, which `rrsfx` maps by number (the kind
numbers are pinned by a test that links both). The installer reads only approved, hash-checked files.

**Tech Stack:** C++17 + CMake/ctest (the `cpp/fx` harness), C99 header, SwiftPM C target, Python 3 via `uv`
(numpy, soundfile), ffmpeg (AAC).

**Spec:** `docs/superpowers/specs/2026-12-07-game-sound-design.md` (sections 1, 1b, 2, 4, Testing). Plan 1:
`docs/superpowers/plans/2026-12-07-game-sound-1-make-and-approve.md` (done, commit a4ad370).

## Global Constraints

- New shared code goes in `cpp/`; Swift reaches C++ only through a C header; **no Swift C++ interop** (AGENTS.md).
- C++17, warnings `-Wall -Wextra -Wpedantic -Wshadow` clean, no exceptions or RTTI needed, no new dependency.
- Cue ids are the set JSONs' `cue` fields, exactly (e.g. `music.wing.crypt`, `sfx.hit.fire`, `ui.card.cast`,
  `sting.victory`); the set JSONs (`audio/<set>/<set>.json`) are the one source of the catalog.
- Every wing in `balance/balance.json` `wings` must have a `music.wing.<wing id>` cue; a test fails on a new wing
  without one.
- Limiter (spec): at most **6** simultaneous effects, at most **3** of one cue, a minimum gap of **40 ms** per cue.
  Reduced motion / effects level never silences sound.
- Encoding (spec 4): Apple music and stings AAC `.m4a` ~**96 kbps**; Apple effects and UI 16-bit LPCM `.caf`
  (no AAC priming delay on short sounds; *planner's call within the spec's ".caf/LPCM or AAC"*); Android Ogg Vorbis
  ~q3 for everything. ~25–30 MB of music per app is a target, not a hard cap.
- The installer copies **only approved takes** and fails on a cue without one (`audiolib.approved_ok`: approved,
  file present, sha256 matches).
- Install destinations: `apple/Packages/RRNet/Sources/RRNet/Resources/Sound/<cue>.<ext>` and
  `android/player-resources/assets/sound/<cue>.ogg` (both committed, as the art is).
- Never edit generated code by hand (`cpp/sfx/src/CatalogData.inc` is generated; `--check` guards it).
- Commit only when the user asks; never commit secrets.

## Decisions this plan makes (the spec left them to the builder)

- **Variants:** Plan 1 approved one take per item, so every cue has one file. The spec's 2–3 round-robin variants
  are not built (YAGNI); the catalog has no variant field. Adding them later means a new set field and a picker.
- **Base gains (dB) by category**, overridable per item with an optional `"gainDb"` in the set JSON: Music 0,
  Sting 0, Effect −4, Ui −10. Tuned by ear after Plan 3's first install.
- **Slider curve:** a slider at p % is amplitude (p/100)² (−12 dB at 50 %). Effective linear gain =
  master² × category² × 10^(cueDb/20), 0 when muted or when either slider is 0.
- **Music:** crossfade `kCrossfadeMs = 1500`; a sting ducks music by `kStingDuckDb = -12` for its length and never
  loops; asking for the track already playing changes nothing (the player's job, using `sameTrack`).
- **Vorbis encoder:** Homebrew's ffmpeg 9 has no libvorbis (only the experimental native one), so Android files are
  written with soundfile/libsndfile (`format="OGG", subtype="VORBIS", compression_level=0.7` ≈ q3), **in blocks of
  32768 frames**: one big `write` segfaults libsndfile 1.2.2 on a 2-minute loop (seen 2026-12-09).

## Review Focus

- A wing added to `balance.json` with no music: the module must fail its test, not play silence (Task 4 test
  `everyBalanceWingHasMusic`).
- A burst of hits after a reset (2v2 flurry, backlog): never more than 6 voices, never more than 3 of one cue, and a
  cue retriggered inside 40 ms is dropped, not queued (Task 5 tests).
- An event the tables don't know (a future `rrfx::Kind`, element out of range, Raid kind out of range): no sound and
  no crash (Task 3 test `unknownInputsPlayNothing`; Task 6 C test with out-of-range ints).
- An approved file edited or cut short after approval, or an item not approved: the installer refuses before writing
  anything (Task 7 tests `refusesUnapprovedOrChanged`).
- A stale sound left in an app from an old install (renamed cue): the installer removes files that are not in the
  catalog, and `--check` fails when the bundle and the catalog differ (Task 7 tests).

---

### Task 1: `rrfx` hands out its events through the C header

**Files:**
- Modify: `cpp/fx/include/rrfx.h`, `cpp/fx/src/CApi.cpp`
- Test: `cpp/fx/tests/CApiTests.c` (+ register it in `CApiTestsHook.cpp` as the existing C tests are)

**Interfaces:**
- Produces (C): constants `RRFX_KIND_CAST = 0, RRFX_KIND_HIT = 1, RRFX_KIND_HEAL = 2, RRFX_KIND_SHIELD = 3,
  RRFX_KIND_BLOCK = 4, RRFX_KIND_KNOCK_OUT = 5, RRFX_KIND_NO_POWER = 6, RRFX_KIND_POISON = 7,
  RRFX_KIND_POWER_GIFT = 8` (static_assert-ed against `rrfx::Kind` in `CApi.cpp`, as the palette alphas are);
  `typedef struct rrfx_event { int64_t seq; int32_t kind, actor, target, element; bool weakness, pop_only; } rrfx_event;`;
  `int32_t rrfx_map(const rrfx_input* input, rrfx_event* out, int32_t cap);` — runs `rrfx::map`, copies up to `cap`
  events, returns how many `map` produced (may exceed `cap`; NULL input → 0).

- [ ] **Step 1: Write the failing C test** `rrfx_c_test_map_hands_out_events`: an `ARENA_HIT` input (caster 0,
  target 1, element FIRE, amount 12, weakness true) gives ≥1 event, one with `kind == RRFX_KIND_HIT`,
  `element == RRFX_ELEMENT_FIRE`, `weakness`, `target == 1`; `rrfx_map(&in, out, 0)` returns the same count and
  writes nothing; `rrfx_map(NULL, out, 4) == 0`; a `NO_POWER` input gives a `RRFX_KIND_NO_POWER` event.
- [ ] **Step 2: Run** `cmake -S cpp/fx -B build/cpp-fx -DCMAKE_BUILD_TYPE=Debug && cmake --build build/cpp-fx`
  Expected: compile error, `rrfx_map` undeclared.
- [ ] **Step 3: Implement** the constants, struct and `rrfx_map` in `rrfx.h` / `CApi.cpp`, converting the input the
  way `rrfx_push` already does (reuse that conversion; don't copy it).
- [ ] **Step 4: Run** the cpp-fx build + `ctest --test-dir build/cpp-fx --output-on-failure`. Expected: all pass.
- [ ] **Step 5: Commit** "rrfx: hand out mapped events through the C header".

### Task 2: the catalog, generated from the set JSONs

**Files:**
- Create: `tools/audio/gen_catalog.py`, `tools/audio/tests/test_gen_catalog.py`
- Create: `cpp/sfx/CMakeLists.txt`, `cpp/sfx/rrsfx/Sfx.h`, `cpp/sfx/src/Catalog.cpp`,
  `cpp/sfx/src/CatalogData.inc` (generated), `cpp/sfx/tests/` (copy the `cpp/fx` harness: `TestMain.h/.cpp`,
  `CTest.h`, `CApiTestsHook.cpp` pattern), `cpp/sfx/tests/CatalogTests.cpp`

**Interfaces:**
- Produces (Python): `gen_catalog.render(root: Path = ROOT) -> str` (the `.inc` text, deterministic: sets in the order
  music, stings, sfx, ui, items in file order); CLI `gen_catalog.py` writes `cpp/sfx/src/CatalogData.inc`,
  `gen_catalog.py --check` exits 1 when the file differs from `render()`. Each line:
  `{"<cue>", Category::<Music|Sting|Effect|Ui>, <gainDb float>f, <loop true|false>, <durationMs int>},`; `durationMs`
  = the approved take's `preview.seconds` × 1000 rounded; `gainDb` = item `gainDb` else the category default
  (0, 0, −4, −10). Header comment: generated by `tools/audio/gen_catalog.py`, do not edit.
- Produces (C++ `rrsfx/Sfx.h`, namespace `rrsfx`): `enum class Category { Music, Sting, Effect, Ui };`
  `struct Cue { const char* id; Category category; float gainDb; bool loop; int durationMs; };`
  `const Cue* catalog(int* count);` `int cueIndex(std::string_view id);` (−1 if unknown).
- CMake: library `rrsfx` (STATIC, `src/*.cpp`, public include dirs `.` and `include`), tests `rrsfx_tests` only at
  top level; the tests also `add_subdirectory(../fx)` (when `rrfx` isn't a target yet) and link `rrfx`, for Task 3's
  kind-number test. `rrsfx` itself never links `rrfx`.

- [ ] **Step 1: Failing Python tests** in `test_gen_catalog.py` (tmp root with two tiny sets): music item → `Category::Music`,
  `0.0f`, `true`, duration from its approved take; an sfx item with `"gainDb": -2` → `-2.0f`; ui default `-10.0f`;
  output identical on two runs; `--check` returns 1 after the `.inc` is changed and 0 after regenerating.
- [ ] **Step 2: Run** `uv run --with pytest --with numpy --with soundfile pytest tools/audio/tests -q -k catalog`
  Expected: FAIL (no module).
- [ ] **Step 3: Implement** `gen_catalog.py`; run it on the repo. Expected: 51 entries.
- [ ] **Step 4: Failing C++ tests** `CatalogTests.cpp`: `catalogHas51UniqueCues`; `cueIndex("music.arena") >= 0`,
  `cueIndex("nope") == -1`; every `music.*` cue loops and nothing else does; every `sting.*` is `Category::Sting`.
- [ ] **Step 5: Implement** `Sfx.h` / `Catalog.cpp` (`#include "CatalogData.inc"` into a static array) and the
  CMake. Run `cmake -S cpp/sfx -B build/cpp-sfx -DCMAKE_BUILD_TYPE=Debug && cmake --build build/cpp-sfx && ctest --test-dir build/cpp-sfx --output-on-failure`.
  Expected: PASS.
- [ ] **Step 6: Commit** "cpp/sfx: the cue catalog, generated from the approved sets".

### Task 3: the effect and Raid mapping tables

**Files:**
- Modify: `cpp/sfx/rrsfx/Sfx.h`; Create: `cpp/sfx/src/Map.cpp`, `cpp/sfx/tests/MapTests.cpp`

**Interfaces:**
- Produces: `enum class FxKind { Cast, Hit, Heal, Shield, Block, KnockOut, NoPower, Poison, PowerGift };` and
  `enum class Element { None, Physical, Fire, Ice, Holy, Poison };` (same numbers as `rrfx::Kind` / `rrfx::Element`);
  `struct FxEvent { int kind; int element; bool weakness = false, popOnly = false; };` (ints, so any number from the C
  side is safe);
  `struct Play { int cue = -1; float gainDb = 0; };` `struct Plays { Play items[2]; int count = 0; };`
  `Plays mapFx(const FxEvent&);`
  `enum class RaidKind { OwnCast, CastHit, CastHeal, CastBlocked, CastNoPower, CastKill, Targeted, HitOnMe,
  MonsterAbility, MonsterDeath, BossEnter, RoomCleared, Enrage, LootPickup, KnockedOut, RunStart, RunWon, RunLost,
  DoorChosen };`
  `struct RaidCue { int kind; int element = 0; bool weakness = false; };` `Plays mapRaid(const RaidCue&);`
- The table (cue ids; "+" = a second Play):

| Input | Cue(s) |
|---|---|
| FxKind Cast | `ui.card.cast` |
| Hit by element Fire / Ice / Holy / Poison / Physical or None | `sfx.hit.fire` / `.ice` / `.holy` / `.poison` / `.physical`; weakness + `sfx.hit.weakness`; popOnly (a guarded hit): every Play −6 dB |
| Heal / Shield / Block / KnockOut / NoPower / Poison / PowerGift | `sfx.heal` / `sfx.shield` / `sfx.block` / `sfx.knockout` / `sfx.no_power` / `sfx.poison_tick` / `sfx.power_gift` |
| Raid OwnCast | `ui.card.cast` |
| CastHit | the Hit row for its element and weakness |
| CastHeal / CastBlocked / CastNoPower / CastKill | `sfx.heal` / `sfx.block` / `sfx.no_power` / Hit row + `sfx.monster.death` |
| Targeted / HitOnMe / MonsterAbility | `sfx.monster.windup` / `sfx.monster.hit` / `sfx.monster.hit` |
| MonsterDeath / BossEnter / RoomCleared / Enrage / LootPickup / KnockedOut | `sfx.monster.death` / `sfx.boss.enter` / `sfx.room_cleared` / `sfx.enrage` / `sfx.loot_pickup` / `sfx.knockout` |
| RunStart / RunWon / RunLost / DoorChosen | `sting.run_start` / `sting.victory` / `sting.defeat` / `ui.ready` |

  CastKill's Hit row has only the element's hit (no weakness layer) so it stays within 2 Plays.

- [ ] **Step 1: Failing tests** `MapTests.cpp`: one test per table row (by cue id through `cueIndex`); 
  `guardedHitIsQuieter` (popOnly → −6); `kindNumbersMatchRrfx` (`static_cast<int>(rrsfx::FxKind::X) ==
  static_cast<int>(rrfx::Kind::X)` for all 9, and the 6 elements, including `rrfx/Fx.h`); `unknownInputsPlayNothing`
  (kind 99, kind −1, element 42 on a Hit → physical hit, RaidKind 99 → count 0); `everyMappedCueExists` (no Play
  with cue −1 for any valid input).
- [ ] **Step 2: Run** the cpp-sfx build. Expected: compile errors (no `mapFx`).
- [ ] **Step 3: Implement** `Map.cpp` (cue indexes looked up once from ids; an id missing from the catalog is a
  test failure, never a crash: the Play is skipped).
- [ ] **Step 4: Run** ctest. Expected: PASS.
- [ ] **Step 5: Commit** "cpp/sfx: map duel effects and Raid moments to sounds".

### Task 4: music selection

**Files:**
- Modify: `cpp/sfx/rrsfx/Sfx.h`, `cpp/sfx/CMakeLists.txt` (test-only definition
  `RRSFX_BALANCE_JSON="${CMAKE_CURRENT_SOURCE_DIR}/../../balance/balance.json"`); Create: `cpp/sfx/src/Music.cpp`,
  `cpp/sfx/tests/MusicTests.cpp`

**Interfaces:**
- Produces: `enum class MusicContext { Menu, RaidWing, Arena, TourneyLobby, TourneyMatch, Champion };`
  `int musicFor(MusicContext, std::string_view wing = {});` (cue index; RaidWing → `music.wing.<wing>`, an unknown or
  empty wing → `music.menu`; Menu → `music.menu`; Arena → `music.arena`; TourneyLobby → `music.tourney.lobby`;
  TourneyMatch → `music.tourney.match`; Champion → `music.champion`);
  `constexpr int kCrossfadeMs = 1500; constexpr float kStingDuckDb = -12.f;`
  `bool sameTrack(int playingCue, int wantedCue);` (true when equal and ≥ 0).
- Raid lobby and results use `Menu` (spec 1b).

- [ ] **Step 1: Failing tests**: each context's cue; `unknownWingFallsBackToMenu`; `everyBalanceWingHasMusic` reads
  `RRSFX_BALANCE_JSON`, takes the `"wings"` array's `"id"` values (a `std::regex` over the text between `"wings"`
  and its closing `]` is enough; assert it found 13 today, ≥ 1 always) and checks each has a `music.wing.<id>` cue;
  `sameTrack(-1, -1) == false`.
- [ ] **Step 2–4:** run (fail), implement `Music.cpp`, run (pass).
- [ ] **Step 5: Commit** "cpp/sfx: music per mode and per wing".

### Task 5: the voice limiter and the gain math

**Files:**
- Modify: `cpp/sfx/rrsfx/Sfx.h`; Create: `cpp/sfx/src/Limiter.cpp`, `cpp/sfx/src/Gain.cpp`,
  `cpp/sfx/tests/LimiterTests.cpp`, `cpp/sfx/tests/GainTests.cpp`

**Interfaces:**
- Produces: `constexpr int kMaxVoices = 6, kMaxPerCue = 3, kMinGapMs = 40;`
  `class Limiter { public: bool admit(int cue, int64_t nowMs); void reset(); };` — admits only Effect and Ui cues'
  voices into the count (Music and Sting cues always return true and are not counted); a voice ends at
  `nowMs + durationMs` from the catalog; refuses when 6 voices are live, when 3 of that cue are live, or when the
  same cue started less than 40 ms ago; an unknown cue → false. Fixed-size storage (no allocation per call).
  `float linearGain(int masterPct, int categoryPct, float cueDb, bool muted);` (percent clamped to 0–100; curve per
  Decisions) and `int categoryPctFor(Category, int musicPct, int effectsPct);` (Music and Sting use the music slider;
  Effect and Ui use the effects slider).

- [ ] **Step 1: Failing tests**: `sevenHitsAdmitSix` (7 different effect cues at t=0 → 6 true, 1 false);
  `fourOfOneCueAdmitThree` (same cue at t=0,50,100,150 → T,T,T,F); `gapUnder40msIsDropped` (t=0 T, t=39 F, t=40 T);
  `voicesEndAfterTheirLength` (6 live, at `now + longest duration + 1` a new one admits); `musicIsNotCounted`;
  `unknownCueRefused`; `resetClears`. Gain: `linearGain(100,100,0,false) == 1`, `(50,100,0,false) == 0.25`,
  `(50,50,0,false) == 0.0625`, `(100,100,-6,false) ≈ 0.501`, muted → 0, 0 % → 0, 150 % clamps to 1.
- [ ] **Step 2–4:** run (fail), implement, run (pass).
- [ ] **Step 5: Commit** "cpp/sfx: voice limiter and slider gain".

### Task 6: the C header, and building `rrsfx` everywhere

**Files:**
- Create: `cpp/sfx/include/rrsfx.h`, `cpp/sfx/src/CApi.cpp`, `cpp/sfx/tests/CApiTests.c` (registered through a
  `CApiTestsHook.cpp` as in `cpp/fx`)
- Create: symlink `apple/Packages/RRNet/Sources/RRSfx -> ../../../../cpp/sfx`
- Modify: `apple/Packages/RRNet/Package.swift` (target `RRSfx`, exclude `tests`, `CMakeLists.txt`; add to
  `RRFormatTests` dependencies), Create: `apple/Packages/RRNet/Tests/RRFormatTests/SfxCatalogTests.swift`
- Modify: `android-cocos/app/src/main/cpp/CMakeLists.txt` (`add_subdirectory(.../cpp/sfx ${CMAKE_BINARY_DIR}/rrsfx)`
  after `cpp/fx`, link `rrsfx`), `tools/build-all.sh` (step `cpp-sfx-test` after `cpp-fx-test`, which first runs
  `uv run tools/audio/gen_catalog.py --check`), `.github/workflows/ci.yml` (same, apple job)

**Interfaces:**
- Produces (C, prefix `rrsfx_`/`RRSFX_`): category constants `RRSFX_CATEGORY_MUSIC/STING/EFFECT/UI = 0..3`; context
  constants `RRSFX_MUSIC_MENU … RRSFX_MUSIC_CHAMPION = 0..5`; Raid kind constants `RRSFX_RAID_OWN_CAST …
  RRSFX_RAID_DOOR_CHOSEN = 0..18` (all static_assert-ed in `CApi.cpp`);
  `typedef struct rrsfx_cue { const char* id; int32_t category; float gain_db; bool loop; int32_t duration_ms; } rrsfx_cue;`
  `typedef struct rrsfx_play { int32_t cue; float gain_db; } rrsfx_play;`
  `int32_t rrsfx_cue_count(void); bool rrsfx_cue_at(int32_t index, rrsfx_cue* out); int32_t rrsfx_cue_index(const char* id);`
  `int32_t rrsfx_map_fx(int32_t kind, int32_t element, bool weakness, bool pop_only, rrsfx_play* out, int32_t cap);`
  `int32_t rrsfx_map_raid(int32_t kind, int32_t element, bool weakness, rrsfx_play* out, int32_t cap);`
  `int32_t rrsfx_music_for(int32_t context, const char* wing);`
  `rrsfx_limiter* rrsfx_limiter_new(void); void rrsfx_limiter_free(rrsfx_limiter*); bool rrsfx_limiter_admit(rrsfx_limiter*, int32_t cue, int64_t now_ms); void rrsfx_limiter_reset(rrsfx_limiter*);`
  `float rrsfx_gain(int32_t master_pct, int32_t category_pct, float cue_db, bool muted);`
  `int32_t rrsfx_category_pct(int32_t category, int32_t music_pct, int32_t effects_pct);`
  Every function is safe with NULL / out-of-range input (0, −1, false or no-op). Strings point into static storage.

- [ ] **Step 1: Failing C test** `CApiTests.c`: count 51; `rrsfx_cue_at(-1)` and `(51)` false; round-trip
  `rrsfx_cue_index(cue.id)` for every index; `rrsfx_map_fx(RRFX-number of Hit, Fire, true, false, out, 2) == 2`;
  `rrsfx_map_fx(99, …) == 0`; `rrsfx_map_raid(RRSFX_RAID_RUN_WON, …)` gives `sting.victory`;
  `rrsfx_music_for(RRSFX_MUSIC_RAID_WING, "crypt")` is `music.wing.crypt`, `(…, NULL)` is `music.menu`;
  limiter NULL-safe; `rrsfx_gain(50,100,0,false) == 0.25f`.
- [ ] **Step 2–4:** run cpp-sfx (fail), implement `rrsfx.h` / `CApi.cpp`, run (pass).
- [ ] **Step 5: Swift** — failing `SfxCatalogTests` (`import RRSfx`: `rrsfx_cue_count() == 51`,
  `rrsfx_cue_index("music.arena") >= 0`); add the symlink and Package.swift target; run
  `swift test --package-path apple/Packages/RRNet --filter SfxCatalogTests`. Expected: PASS.
- [ ] **Step 6: Android** — wire CMake; run `python3 android-cocos/tools/bootstrap.py --kotlin-only --android-x86-64 && ./gradlew :android-cocos:app:assembleKotlinDittoDebug`. Expected: BUILD SUCCESSFUL.
- [ ] **Step 7:** add the build-all step and the CI lines; update every "13 steps" / "13 × PASS" to 14 (AGENTS.md,
  `docs/guide/01-repo-and-build.md`, `.agents/skills/rune-raid-build-and-test/SKILL.md`).
- [ ] **Step 8: Commit** "cpp/sfx: C header; build it for Swift, Android, build-all and CI".

### Task 7: `install_audio.py`

**Files:**
- Create: `tools/audio/install_audio.py`, `tools/audio/tests/test_install_audio.py`
- Modify: `apple/Packages/RRNet/Package.swift` (resources `.copy("Resources/Sound")`)
- Generated by running it: `apple/Packages/RRNet/Sources/RRNet/Resources/Sound/*`, `android/player-resources/assets/sound/*`

**Interfaces:**
- Consumes: `audiolib.summary`, `approved_ok`, `approved_path`, `load_set`; `gen_catalog.render`.
- Produces: `install(root: Path = ROOT, apple_dir: Path | None = None, android_dir: Path | None = None) -> dict`
  (per platform: files written, total bytes, music bytes); `check(root, apple_dir, android_dir) -> list[str]`
  (problems: missing file per cue per platform, a file with no cue, `CatalogData.inc` out of date); CLI
  `install_audio.py` (install, print sizes) and `install_audio.py --check` (exit 1 on any problem).
- Rules: refuse (exit 1, nothing written) unless every set is complete per `summary()`; Apple Music/Sting →
  `ffmpeg -c:a aac -b:a 96k <cue>.m4a`, Effect/Ui → `ffmpeg -c:a pcm_s16le -f caf <cue>.caf`; Android every cue →
  `<cue>.ogg` via soundfile in 32768-frame blocks (Decisions); write each file to a temp name then rename; remove
  files in the two sound folders that no cue owns; regenerate `CatalogData.inc` if it is out of date.

- [ ] **Step 1: Failing tests** (tmp root, two tiny approved sets made with Plan 1's helpers, real ffmpeg):
  `installsEveryCueForBothPlatforms` (names and extensions as above; Android files decode with soundfile);
  `refusesUnapprovedOrChanged` (a pending item → exit, no files; an approved file changed after approval → exit, no
  files); `removesStaleFiles`; `checkFindsMissingAndExtra`; `longLoopEncodesToVorbis` (a 130 s stereo loop does not
  crash: the block-write rule).
- [ ] **Step 2: Run** `uv run --with pytest --with numpy --with soundfile pytest tools/audio/tests -q -k install`.
  Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** the whole Python suite. Expected: all pass.
- [ ] **Step 5: Run it for real**: `uv run tools/audio/install_audio.py` then `--check`. Expected: 51 files per
  platform, `--check` clean; note the music totals (≈26 MB Apple, ≈31 MB Android from the 2026-12-09 trial) in the
  report. Build both apps (`tools/build-all.sh`, 14 × PASS) so the new resources are bundled.
- [ ] **Step 6: Commit** "Install the approved sounds into both apps" (the two Sound folders, Package.swift, the
  script and tests).

### Task 8: docs

**Files:**
- Modify: `AGENTS.md` (commands row "Sound (local models)": `make_audio.py` → `review_audio.py` →
  `audiolib.py --summary` → `install_audio.py`; a "Shared C++" line for `cpp/sfx`), `cpp/README.md` (`sfx/` section
  like `fx/`), `docs/guide/02-tools-testing-and-art.md` (a "Sound (`tools/audio/`)" section: the generators and their
  licences, where takes and approvals live, back up `build/audio/approved`, the ffmpeg 9 notes, `HF_HUB_DISABLE_XET=1`
  for the ACE-Step download), `.agents/skills/rune-raid-build-and-test/SKILL.md` (the sound commands).
- [ ] **Step 1:** write them; check every command quoted runs as written.
- [ ] **Step 2: Commit** "Document the sound tools and cpp/sfx".

## After this plan

Plan 3: the Apple `SoundPlayer` (AVAudioEngine) and the Cocos `SoundPlayer.cpp`, fed by the duel effects, screens
and music context; SOUND settings (Master / Music / Effects / mute) and the `RR_SOUND` / `RR_MUSIC` / `RR_SFX`
switches; the perf and hardware checks. Plan 4: the Raid's `RaidCue` sources on phones and host.
