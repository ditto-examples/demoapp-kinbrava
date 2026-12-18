# Game Sound 4: Raid sounds everywhere and MonoGame sound — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Full game sound in every version. The Raid's moments play on the Swift host and player, the Cocos Android player and the
MonoGame desktop host and player. MonoGame gets sound at parity with Swift (music per screen, duel effects, card and
button cues, stings, SOUND settings and switches). The guide-09 sound gaps are closed. The one exception is
`DOOR_CHOSEN`: doors don't exist in the rules, so its cue stays mapped and gets wired when doors exist.

**Architecture:** Three new events in the shared Raid rules (`cpp/rules`: `RoomStarted`, `MonsterDied`, `CastLanded`). One
pure Raid-moment detector in `cpp/sfx` has two faces. The host face is stateless and works from rules events. The
phone face is stateful and works from the feedback messages plus edges in State, with a prime-on-first-State gate. The
detector produces `RaidCue`s that the Director plays (`playRaid` / `rrsfx_director_raid`). The rules that Swift and
Kotlin still had as twins move into `cpp/sfx` with a C API: music per screen, the result stings, and SOUND clamping,
switch parsing and words. Kotlin reaches `cpp/sfx` through a small JNI adapter packaged into the existing `librrrules`.
MonoGame calls a new shared library, `rrsfx` (`RRSFX_SHARED`), through P/Invoke. Its player decodes Android's
installed `.ogg` cues with NVorbis and plays them through MonoGame's OpenAL (`SoundEffect` for one-shots,
`DynamicSoundEffectInstance` for music). Apps keep only thin translation code.

**Tech Stack:** C++17 + ctest (`cpp/rules`, `cpp/sfx`), C99 header, Swift 6 tools / Swift 5 mode (RRFormat, RRNet), Kotlin
(android/core, android/net, android-cocos) + JNI, cocos2d-x v4 `AudioEngine`, C# 15 / .NET 11.0.101 SDK, .NET 10.0.16 runtime,
MonoGame DesktopGL 3.8.6.1 (OpenAL Soft), NVorbis 0.10.4, Python 3 (monogame tools).

**Spec:** `docs/superpowers/specs/2026-12-07-game-sound-design.md` (1b "Raid", 2, 3, Testing, Anti-goals). Plans 1–3 are done on
`game-sound` (`docs/superpowers/plans/2026-12-09-game-sound-2-rules-and-install.md`, `…-3-players-and-settings.md`). Guide 11
describes the shipped Director, players and settings.

## Global Constraints

- All work stays on branch **`game-sound`**. **Never push.** Commit only at the commit steps. Every commit message ends
  with a blank line and then `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`. Never commit secrets
  (`ditto.properties`, `apple/Config/Secrets.xcconfig`, `local.properties`).
- **Never run `tools/audio/make_audio.py`. Never regenerate, move or delete `build/audio/approved`**: it is the only copy. Never
  hand-edit `cpp/sfx/src/CatalogData.inc`. No cue is added in this plan, so the catalog doesn't change.
  `uv run tools/audio/gen_catalog.py --check` must stay clean.
- Shared logic goes in `cpp/`. Swift reaches it only through C headers (**no Swift C++ interop**), Kotlin through JNI,
  and C# through P/Invoke of the C API. No platform keeps a twin of a rule that lives in `cpp/sfx`.
- **No protobuf change** (protobuf comes only from `proto/`). The phone detector takes proto enum *numbers*, pinned by tests on
  Swift, Kotlin and C#.
- Swift/Kotlin parity: the phone detector feed has the same vectors in `RaidSoundFeedTests` (Swift) and
  `RaidSoundFeedTest` (Kotlin).
- Never take over the device's audio. iOS keeps `.ambient`. Android never requests audio focus (Cocos
  `gainAudioFocus` stays `false`). Desktop uses OpenAL's shared device: no exclusive mode and no other-app detection.
- No sound may lag a hit or cost frame rate. Nothing allocates per frame in the duel tick. MonoGame decodes one-shots at
  start and streams music in small buffers.
- `tools/build-all.sh` must end with **16 × PASS** (the step count does not change).
- Swift apps are launched for testing only with `RR_SOUND=off`, except in steps whose point is listening or the
  command log (`RR_SOUND_LOG=1`).
- Existing switches (`RR_SOUND`, `RR_MUSIC`, `RR_SFX`, `RR_SOUND_LOG`, Android `--es sound`, `--ei music`, `--ei sfx`,
  `--ez soundLog`) keep their meaning. MonoGame reads the Apple environment names.

## Decisions this plan makes

- **Rules events (decision 1)**, emitted by `raid::Room`:
  - `RoomStarted {roomIndex, kind, wing, runStart}`, at the end of `Room::start`. `runStart` is true when the room
    started a run (`!started` on entry).
  - `MonsterDied {monsterIndex, byId, cause}`, at each card, splash or poison kill. `cause` is `"card" | "splash" |
    "poison"`. It is one field beyond the brief, so the host doesn't play the death twice for a card kill.
  - `CastLanded {byId, cardWireId, element, attack, weaknessHit, kills, heal}`, once per card cast whose outcome is
    `OK`, after `attack()` / `support()`:
    - `element` is the card's `element` or `"none"`.
    - `attack` means the card targets a monster. This field is also beyond the brief: support cards can have an
      element (`divine_shield` is holy).
    - `heal` is true when the card restores HP or revives (`partyHealPct`, `healCatch`, `revive`, `soloHealPct` or
      `selfHealPct` > 0).
    - Interrupts and potions emit no `CastLanded`. They already have `AbilityInterrupted` and `ItemUsed`.
  - Kotlin's `RaidEvent` and Swift's `RaidHostEvent` gain the three types. Kotlin must decode them, or its
    polymorphic decode throws on unknown types.
- **Host moments (stateless, every event of the room, host bots included):**

  | Rules event | Moment(s) |
  |---|---|
  | RoomStarted | runStart → RUN_START; kind `boss` → BOSS_ENTER (both possible) |
  | CastLanded | attack: kills > 0 → CAST_KILL(element), else CAST_HIT(element, weakness). Support: heal → CAST_HEAL, else OWN_CAST |
  | MonsterDied | cause `card` → none (CastLanded's CAST_KILL has the death); otherwise MONSTER_DEATH |
  | MonsterAttack | blocked or dodged, or a guard took it → CAST_BLOCKED; damage > 0 → HIT_ON_ME; else none |
  | AbilityTelegraph / AbilityLanded / AbilityInterrupted | TARGETED / MONSTER_ABILITY / CAST_BLOCKED |
  | Healed | quality CAUGHT or PERFECT → CAST_HEAL; anything else none (the cast already played) |
  | HeroDown / ItemUsed / LootClaimed / RoomCleared | KNOCKED_OUT / OWN_CAST / LOOT_PICKUP / ROOM_CLEARED |
  | Enraged, PhaseTwo / MonsterRecovered | ENRAGE / CAST_HEAL |
  | RaidWon / RaidLost | RUN_WON / RUN_LOST |
  | anything else (Splash, PoisonTick, CatchPrompt, HeroUp, HeroDied, LootDropped, ResultsUpdated) | none |

- **Phone moments (stateful `PhoneRaid`, the phone's own hero, bot-mode phones too):**
  - Messages always play:
    - `CastResult`: OK with damage > 0 → CAST_KILL(card element) when kills > 0, else CAST_HIT(card element, weakness).
      NO_POWER → CAST_NO_POWER. Anything else, OK with damage 0, and interrupts → none (the screen played
      `ui.card.cast`).
    - `Hurt`: protected → CAST_BLOCKED; damage > 0 → HIT_ON_ME. "Protected" means dodged, or blocked, or a guard took
      the hit and I'm not that guard.
    - `Targeted` → TARGETED.
    - `Healed` with me as sender or receiver and amount > 0 → CAST_HEAL.
    - `ItemAwarded` mine → LOOT_PICKUP.
  - Edges:
    - `PhaseChange` LOBBY resets the detector.
    - ROOM or BOSS with `room_index` > the last seen index plays RUN_START (index 0) and/or BOSS_ENTER (kind BOSS or
      phase BOSS). The first room seen since a reset with index > 0 (a late joiner or a reconnect, whichever of State and PhaseChange came first: they travel on different streams) only records the index.
    - RESULTS plays VICTORY → RUN_WON or DEFEAT → RUN_LOST, once per run and only once primed. ENDED plays nothing.
    - `RoomResults` plays ROOM_CLEARED once per room index, once primed.
  - State edges (the first State after a reset only primes the gate):
    - `enraged` false → true → ENRAGE.
    - My hero's life UP → UNCONSCIOUS → KNOCKED_OUT.
    - A monster's hp_pct > 0 → 0 → MONSTER_DEATH, unless my own kill credit covers it.
    - A new room (a new room index) clears the monster baseline, so the next State re-baselines without sound.
  - **Kill credit:** CAST_KILL adds `kills` credits, and each death in State uses one silently. A death seen in State
    up to `kKillMatchMs = 500` ms *before* my CastResult kill turns that CAST_KILL into CAST_HIT (no second death sound).
- **OWN_CAST** stays the screen's `ui.card.cast`. A bot's cast on a phone or desktop plays `ui.card.cast` in its send
  path. **Decision 3:** `mapFx(Cast)` plays nothing, which fixes guide 09's double click.
- **Rules moved into `cpp/sfx` (decision 5):**
  - `musicForPlayer(screen, raidFighting, tourneyMatch)` and `musicForHost(tournamentMode, booth, raidRunning)` return a
    `MusicContext`. The caller adds the wing.
  - `arenaSting(outcome)`.
  - `ResultStings` (once per tournament and match id).
  - SOUND defaults: 80 / 60 / 80, step 10, clamp 0…100.
  - Switch parsing (`on`/`off` in any case; integers 0…100).
  - `stingAudible`.
  - The SOUND words and the row text.
  - Swift and Kotlin keep their public type names as thin facades (callers and existing tests don't change), with no
    logic left. Codable/prefs decoding stays per platform (it is serialization). MonoGame uses the C API directly.
- **Kotlin JNI home:** `cpp/sfx/jni/SfxJni.cpp` is compiled into **`librrrules`** whenever its JNI adapters are on
  (`ANDROID` or `RR_RULES_JNI`). That is the one native library Kotlin already loads on the phone and in the JVM tests,
  so there is no new Gradle native task or Android target. `rrsfx` gets `POSITION_INDEPENDENT_CODE ON`.
- **MonoGame cue files:** the csproj ships Android's installed `android/player-resources/assets/sound/*.ogg` as Content
  (`Assets/Sound/<cue>.ogg`). This is the one already hash-checked install (`install_audio.py --check` covers it), and
  Ogg is what NVorbis decodes. A third encoding target in `install_audio.py` would add a copy and a second check for no
  gain. `--check-sound` fails on a missing or undecodable cue.
- **MonoGame player:**
  - Effects, UI and stings are decoded once at start into `SoundEffect` (16-bit PCM). There are 6 one-shot voices; the
    oldest is stopped and reused.
  - Music is streamed from a `VorbisReader` into 2 `DynamicSoundEffectInstance` voices (crossfades), 4096-frame
    buffers, looping by seeking to 0.
  - Headless mode (`device: false`, or `NoAudioHardwareException` at start) still runs the Director and records
    commands for the log and checks.
  - Taps play on `Press()` dispatch. That is the mouse-down edge, which is how every desktop button acts.
- **MonoGame screens → music:**

  | Page / state | Rule |
  |---|---|
  | Home, Hero, Join, Mesh, Leaderboard, Claims, Prizes | player(MENU) |
  | Settings | keep the current music (no call) |
  | Raid, session `RaidTable` (hosting) | host(tournamentMode: false, raidRunning: a room running and no results) + wing |
  | Raid, session `MeshSession` or practice `RaidSession` | player(RAID, fighting: phase ROOM/BOSS and `results == null`) + wing |
  | Arena, Duel | player(ARENA) |
  | Tournament (player) | player(TOURNAMENT, tourneyMatch: my match counting down or live, or watching one) |
  | Booth | host(tournamentMode: true, booth: done → CHAMPION, a booth match live → MATCH, else LOBBY) |

- **MonoGame Raid sources:**
  - The host (`RaidTable`) plays a room-level queue filled from `RaidWire.Events` (every drained rules event), never
    seat 0's `Messages`.
  - A player (`MeshSession`, practice `RaidSession`) uses its feedback path (`ReceiveRaidFeedback`). The host screen
    skips the player detector.
- **Android "other audio" live:** `AudioManager.registerAudioPlaybackCallback` counts active media playbacks. Other
  audio is playing when that count is greater than the game's own live voices (from `SoundPlayer.cpp`), held for 1 s
  before it changes (pure `OtherAudioGate`, tested). The `onResume` check stays as the launch / resume baseline.
- **Swift taps on release:** the button styles no longer play `ui.tap` on `isPressed`. The cue moves into the buttons'
  actions, through one helper, `Tap.sound(_:)`, so a press dragged off a button never clicks.
- **.NET bootstrap:**
  - `monogame/tools/build.py` gains `ensure_dotnet()`. It uses `build/dotnet-11.0.101/dotnet` when it reports
    `11.0.101`.
  - Otherwise it links an existing SDK root that has `sdk/11.0.101` (`~/.dotnet`, `/usr/local/share/dotnet`,
    `/usr/share/dotnet`, `%ProgramFiles%\dotnet`).
  - Otherwise it installs with the official script (`https://dot.net/v1/dotnet-install.sh`, or `.ps1` on Windows,
    `--version 11.0.101 --install-dir build/dotnet-11.0.101`, generic User-Agent).
  - Every `dotnet` call uses that path.

## Review Focus

- **A late joiner or a reconnect mid-room:** no stale RUN_START, BOSS_ENTER, ENRAGE, KNOCKED_OUT, MONSTER_DEATH or
  ROOM_CLEARED (Task 4 tests `firstStatePrimesEdges`, `lateJoinPlaysNoStaleRoom`, `reconnectStateBeforePhase`, `resultsOncePerRoom`). The Cocos
  page primes on its first snapshot (Task 12).
- **A card kill must play exactly one death,** whichever of CastResult and State arrives first (Task 4
  `myCastKillCreditsTheDeath`, `deathBeforeCastResultPlaysTheHitOnly`). On the host, the card's `MonsterDied` plays
  nothing (Task 3 `cardDeathIsTheCastKills`).
- **Rule events that existing tests compare as whole lists:** Task 1 must update them to filter the new types, not
  weaken them. Kotlin must decode the new types; an unknown `type` throws in `kotlinx.serialization`.
- **The proto numbers the detector takes:** pinned on Swift (`RaidSoundFeedTests.protoNumbersMatchTheCHeader`), Kotlin
  (`RaidSoundFeedTest.protoNumbersMatchTheCHeader`) and C# (`--check-sound`).
- **MonoGame settings button names:** the new SOUND picks are named `SOUND ON` / `SOUND OFF` / `MASTER −` / `MASTER +`
  and so on, so `SettingsCheck`'s existing `Press("ON")` / `Press("OFF")` still reach the EVENT section (Task 17).
- **MonoGame threads:** the room-level queue is filled on `RaidSession`'s worker thread and drained only on the game's
  Update thread (`ConcurrentQueue`). `SoundPlayer` is touched only from Update.
- **A missing or undecodable `.ogg`:** a log line and that cue skipped, no crash (`--check-sound` case `missingCueIsSkipped`).
- **Other audio on Android:** the game's own music must not count as "other audio", or it would silence itself (Task 20
  test `ownVoicesAreNotOtherAudio`, plus the Pixel 10a check).

---

## Phase A — the rules events

### Task 1: `RoomStarted`, `MonsterDied`, `CastLanded` in the Raid rules

**Files:**
- Modify: `cpp/rules/src/raid/RaidRoom.cpp` (`Room::start`), `cpp/rules/src/raid/RaidCombat.cpp` (`Room::cast`,
  `Room::attack`'s STEAM_BURST loop, `Room::hitMonster`'s kill branch, `Room::tickPoison`)
- Create: `cpp/rules/tests/RaidEventsTest.cpp`. Modify `cpp/rules/CMakeLists.txt`: add `raid_events_test`, linked to
  `rrrules`, run as `add_test(NAME raid_events COMMAND raid_events_test "${CMAKE_CURRENT_SOURCE_DIR}/../../balance/balance.json")`
  like `game_catalog`.
- Modify: `android/core/src/main/kotlin/com/ditto/runeraid/rules/Raid.kt` (`RaidEvent` subclasses),
  `apple/Packages/RRNet/Sources/RRNet/RaidModel.swift` (`RaidHostEvent` cases),
  `apple/Packages/RRNet/Sources/RRNet/NativeRaid.swift` (`drainEvents` decode), and every exhaustive `switch`/`when` the
  compilers report (e.g. `TableHost.handleRuleEvents`: `case .roomStarted, .monsterDied, .castLanded: break` until Task 8)
- Test (Kotlin): `android/core/src/test/kotlin/com/ditto/runeraid/rules/SoundEventsTest.kt`. Also update the existing
  tests that assert whole `drainEvents()` lists (find them with
  `grep -rn "drainEvents()" android/core/src/test apple/Packages/RRNetViewTests`).

**Interfaces:**
- Produces (rules JSON, `drainEvents`):
  - `{"type":"RoomStarted","roomIndex":int,"kind":"normal|elite|treasure|boss","wing":string,"runStart":bool}`
  - `{"type":"MonsterDied","monsterIndex":int,"byId":string,"cause":"card|splash|poison"}`
  - `{"type":"CastLanded","byId":string,"cardWireId":int,"element":string,"attack":bool,"weaknessHit":bool,"kills":int,"heal":bool}`
  - Order: a card's `MonsterDied` events, then `Splash` and its `MonsterDied`s, then any `Healed`, then `CastLanded`
    last.
- Produces (Kotlin): `RaidEvent.RoomStarted(roomIndex: Int, kind: String, wing: String, runStart: Boolean)`,
  `RaidEvent.MonsterDied(monsterIndex: Int, byId: String, cause: String)`,
  `RaidEvent.CastLanded(byId: String, cardWireId: Int, element: String, attack: Boolean, weaknessHit: Boolean, kills: Int, heal: Boolean)`,
  each `@Serializable @SerialName("<type>")`.
- Produces (Swift): `RaidHostEvent.roomStarted(roomIndex: Int, kind: String, wing: String, runStart: Bool)`,
  `.monsterDied(monsterIndex: Int, byID: String, cause: String)`,
  `.castLanded(byID: String, cardWireID: UInt32, element: String, attack: Bool, weakness: Bool, kills: Int, heal: Bool)`.

- [ ] **Step 1: Write the failing C++ tests** in `RaidEventsTest.cpp`. Use the `GameCatalogTest.cpp` shape: `main`
  takes the balance path, a `check(cond, msg)` helper, and calls through `rr_raid_create` / `rr_raid_command` with
  `{"op":…}` JSON. A helper `castFirstAttack(room, id, nowMs)` reads `view.players[i].hand`, picks the cheapest hand
  card whose balance `target` is absent or `"monster"`, and casts it at monster 0. Cases, each its own function called
  from `main`:
  - `roomStartedMarksTheRunStart`: `addPlayer` a/mage, `startRoom` → drain has one `RoomStarted` with `roomIndex 0`,
    `runStart true` and a non-empty `wing`. Then `clearRoomForTest`, `hostContinue`, `tick` → one `RoomStarted` with
    `roomIndex 1`, `runStart false`.
  - `cardKillEmitsMonsterDiedThenCastLanded`: `setMonsterHpForTest` index 0 to hp 1 → cast → `MonsterDied {monsterIndex
    0, byId "a", cause "card"}` comes before `CastLanded {attack true, kills ≥ 1, element = the card's element}`.
  - `castLandedCarriesWeaknessAndNoKill`: a full-HP monster → `CastLanded.kills == 0`, and `weaknessHit` equals the
    cast result's `weaknessHit`.
  - `supportCastLandedIsHealOrNot`: a priest seat casts `heal` (`allyOrSelf`, on itself) → `CastLanded {attack false,
    heal true}`. A warrior casts `shield_wall` → `heal false`. If a card isn't in the first hand, rotate the deck with
    casts.
  - `refusedCastEmitsNothing`: a NO_POWER cast (set power with repeated casts, or pick a card above the start power) →
    no `CastLanded`.
  - `poisonKillIsMonsterDied`: a poison card on a monster at low hp, then `tick` past `effects.poisonTickMs` → a
    `PoisonTick {killed true}` and a `MonsterDied {cause "poison", byId the caster}`.
  - `splashKillIsMonsterDied`: seat a casts an ice card and seat b a fire card within `combo.windowMs` on a 2-monster
    room, with monster 1 at hp 1 → `Splash` then `MonsterDied {monsterIndex 1, cause "splash"}`. Pick the classes from
    balance: the first classes whose decks contain an ice and a fire attack.
  - `interruptEmitsNoCastLanded`: no `CastLanded` for an interrupt cast (wire `raid.interruptWireId`), whatever its
    outcome.
- [ ] **Step 2: Run** `cmake -S cpp/rules -B build/cpp-rules -DCMAKE_BUILD_TYPE=Debug && cmake --build build/cpp-rules && ctest --test-dir build/cpp-rules --output-on-failure`.
  Expected: `raid_events` FAILS (no `RoomStarted`), `arena_rules` and `game_catalog` pass.
- [ ] **Step 3: Implement** the three emits:
  - In `Room::start`, capture `bool runStart = !started;` on entry and emit at the end.
  - `hitMonster` kill branch: emit with cause `card`.
  - STEAM_BURST loop: inside `if (!m.hp)`, emit with cause `splash` and the caster's id.
  - `tickPoison`: emit when `!m.hp` after the loop, with `p.by`. Read `p.by` before `m.poison.reset()`.
  - `cast`: hold the attack/support result, then emit `CastLanded` when `status == "OK"`. Element via
    `str(*c, "element", "none")`; `attack` via `str(*c, "target", "monster") == "monster"`; `heal` per Decisions.
- [ ] **Step 4: Run** the same command. Expected: 3/3 tests pass.
- [ ] **Step 5: Kotlin and Swift decode.** First write the failing `SoundEventsTest`:
  - `roomStartedDecodes` (a new `RaidRoom`, add a player, `startRoom` → `drainEvents()` contains
    `RaidEvent.RoomStarted(0, "normal", <wing>, true)`).
  - `castLandedDecodes` (mirrors the C++ kill case).

  Run `./gradlew :android:core:test --tests '*SoundEventsTest*'`. Expected: FAIL with a `SerializationException`
  about polymorphic type `RoomStarted`. Add the Kotlin subclasses, the Swift cases and the decoding. Fix every
  exhaustive `when`/`switch` and every whole-list assertion (filter out `RoomStarted`, `MonsterDied` and `CastLanded`
  where a test is about something else).
- [ ] **Step 6: Run** `./gradlew :android:core:test` (Expected: BUILD SUCCESSFUL). Then run
  `swift test --package-path apple/Packages/RRNet --filter RRFormatTests` and
  `tools/rrnet-view-tests.sh --filter NativeGameplayTests`. Expected: PASS.
- [ ] **Step 7: Commit** "Raid rules: RoomStarted, MonsterDied and CastLanded events (C++, Kotlin and Swift decode)".

## Phase B — the shared sound rules (`cpp/sfx`)

### Task 2: no click for the duel's Cast event; `Director::playRaid`; element names

**Files:**
- Modify: `cpp/sfx/src/Map.cpp`, `cpp/sfx/rrsfx/Sfx.h`, `cpp/sfx/rrsfx/Director.h`, `cpp/sfx/src/Director.cpp`,
  `cpp/sfx/include/rrsfx.h`, `cpp/sfx/src/CApi.cpp`
- Test: `cpp/sfx/tests/MapTests.cpp` (rename `fxCastIsTheCardCast` → `fxCastPlaysNothing`), `cpp/sfx/tests/DirectorTests.cpp`,
  `cpp/sfx/tests/CApiTests.c` + `CTest.h` + `CApiTestsHook.cpp` (new C test `rrsfx_c_test_director_raid`)

**Interfaces:**
- Produces (C++): `int elementFrom(std::string_view name);` (`"none"`/`""` → None, `"physical"`, `"fire"`, `"ice"`,
  `"holy"`, `"poison"` → their `Element`; unknown → None). `void Director::playRaid(const RaidCue&, int64_t nowMs);`
  maps through `mapRaid`. Each Play of a Sting cue goes the way `playCue` plays a sting (ducking); the rest go through
  `startOneShot(cue, gainDb, now)`.
- Produces (C): `int32_t rrsfx_element_from(const char* name);`
  `void rrsfx_director_raid(rrsfx_director* d, int32_t kind, int32_t element, bool weakness, int64_t now_ms);`
  `typedef struct rrsfx_raid_cue { int32_t kind; int32_t element; bool weakness; } rrsfx_raid_cue;`
  (used from Task 3 on). The comment above `RRSFX_RAID_DOOR_CHOSEN` reads "mapped (ui.ready); no source until the rules
  have doors".

- [ ] **Step 1: Failing tests:**
  - `fxCastPlaysNothing`: `mapFx(Cast).count == 0`.
  - `raidCastHitPlaysTheHit`: `playRaid({CastHit, Fire, true})` → Starts of `sfx.hit.fire` and `sfx.hit.weakness`.
  - `raidStingDucksMusic`: settled menu music, `playRaid({RunWon})` → Start `sting.victory`, then the duck ramp exactly
    as `stingDucksMusicThenRestores`.
  - `raidSoundOffPlaysNothing`.
  - `raidUnknownKindPlaysNothing` (kind 99).
  - `elementNames`: each name above, `"lava"` → None.
  - C test: `rrsfx_director_raid(NULL, …)` is safe; `RUN_START` drains a Start of `sting.run_start`;
    `rrsfx_element_from("ice") == RRFX_ELEMENT_ICE`, `(NULL) == 0`.
- [ ] **Step 2: Run** `cmake -S cpp/sfx -B build/cpp-sfx -DCMAKE_BUILD_TYPE=Debug && cmake --build build/cpp-sfx && ctest --test-dir build/cpp-sfx --output-on-failure`.
  Expected: compile errors (`playRaid`, `elementFrom` undeclared).
- [ ] **Step 3: Implement.** `mapFx`'s Cast case returns `Plays{}`, with a comment: "the screen plays ui.card.cast for
  my own card; the effect event would click twice (guide 09)".
- [ ] **Step 4: Run** the same command. Expected: all `rrsfx_tests` PASS.
- [ ] **Step 5: Commit** "cpp/sfx: Director plays Raid moments; the duel's Cast event no longer clicks twice".

### Task 3: the host's Raid moments

**Files:**
- Create: `cpp/sfx/rrsfx/Raid.h`, `cpp/sfx/src/RaidHost.cpp`, `cpp/sfx/tests/RaidHostTests.cpp`
- Modify: `cpp/sfx/include/rrsfx.h`, `cpp/sfx/src/CApi.cpp`, `cpp/sfx/tests/CApiTests.c` (+ hook),
  `cpp/sfx/CMakeLists.txt`. Tests only: `if(NOT TARGET rrrules) add_subdirectory(../rules …)`, link `rrrules` into
  `rrsfx_tests`, and add `../rules/third_party` to the test include dirs (nlohmann). `rrsfx` itself never links
  `rrrules`.

**Interfaces:**
- Produces (C++, `rrsfx/Raid.h`):
  ```cpp
  namespace rrsfx {
  constexpr int kMaxRaidCues = 8;
  struct RaidMoments { RaidCue items[kMaxRaidCues]; int count = 0; };
  enum class HostType { RoomStarted, CastLanded, MonsterDied, MonsterAttack, AbilityTelegraph, AbilityLanded,
      AbilityInterrupted, Healed, HeroDown, ItemUsed, LootClaimed, RoomCleared, Enraged, PhaseTwo, MonsterRecovered,
      RaidWon, RaidLost };
  int hostType(std::string_view rulesEventType);  // the rules' "type" string; -1 for any other
  struct HostEvent { int type = -1; int element = 0; int kills = 0; int damage = 0;
      bool weakness = false, attack = false, heal = false, runStart = false, boss = false,
           protectedHit = false, caught = false, causeCard = false; };
  RaidMoments hostMoments(const HostEvent&);       // the Decisions table; pure
  }
  ```
- Produces (C): `RRSFX_HOST_ROOM_STARTED … RRSFX_HOST_RAID_LOST = 0..16` (static_asserted),
  `RRSFX_RAID_MAX_CUES = 8`, `int32_t rrsfx_host_type(const char* name);`
  `typedef struct rrsfx_host_event { int32_t type, element, kills, damage; bool weakness, attack, heal, run_start, boss, protected_hit, caught, cause_card; } rrsfx_host_event;`
  `int32_t rrsfx_raid_host(const rrsfx_host_event* e, rrsfx_raid_cue* out, int32_t cap);` (copies up to `cap`, returns
  the total; NULL → 0).
- Field meanings per type: RoomStarted (`run_start`, `boss` = kind `"boss"`); CastLanded (`element`, `weakness`,
  `kills`, `attack`, `heal`); MonsterDied (`cause_card`); MonsterAttack (`damage`, `protected_hit` = blocked or dodged
  or a non-null `guardId`); Healed (`caught` = quality `CAUGHT` or `PERFECT`).

- [ ] **Step 1: Failing tests** (`RaidHostTests.cpp`), one per Decisions row:
  - `roomStartedRunStartAndBoss` (run start alone; boss alone; both → 2; neither → 0)
  - `castLandedAttackHitAndKill`
  - `castLandedSupportHealOrCast`
  - `cardDeathIsTheCastKills` (cause card → 0; otherwise MONSTER_DEATH)
  - `monsterAttackBlockedHitOrNothing`
  - `abilityMoments`
  - `healedOnlyWhenCaught`
  - `heroItemLootRoom`
  - `enrageAndPhaseTwo`
  - `recoveredHeals`
  - `runEnd`
  - `unknownTypePlaysNothing` (`hostType("ResultsUpdated") == -1`, type 99 → 0)
  - `hostTypeNamesAreTheRulesNames`: drive a real `rr_raid` room as in Task 1 (start, kill monster 0 with a card),
    parse its drain with nlohmann, and check that every event type the host table names (`RoomStarted`, `CastLanded`,
    `MonsterDied`, …) maps to a non-negative `hostType`. This pins the strings across the two modules.
  - C test `rrsfx_c_test_raid_host`: NULL safe; a CastLanded fire weakness → 1 cue `{CAST_HIT, FIRE, true}`; cap 0
    returns the count.
- [ ] **Step 2: Run** the cpp-sfx command from Task 2. Expected: compile errors.
- [ ] **Step 3: Implement** `RaidHost.cpp` and the C layer.
- [ ] **Step 4: Run** it again. Expected: PASS.
- [ ] **Step 5: Commit** "cpp/sfx: the host's Raid moments from the rules events".

### Task 4: the phone's Raid moments (`PhoneRaid`, with the prime gate)

**Files:**
- Modify: `cpp/sfx/rrsfx/Raid.h`, `cpp/sfx/include/rrsfx.h`, `cpp/sfx/src/CApi.cpp`, `cpp/sfx/tests/CApiTests.c` (+ hook)
- Create: `cpp/sfx/src/RaidPhone.cpp`, `cpp/sfx/tests/RaidPhoneTests.cpp`

**Interfaces:**
- Produces (C++):
  ```cpp
  namespace rrsfx {
  // Proto enum numbers (proto/runeraid/v1/messages.proto), pinned by the Swift, Kotlin and C# tests.
  constexpr int kCastOk = 1, kCastNoPower = 2;
  constexpr int kPhaseLobby = 1, kPhaseRoom = 2, kPhaseDoors = 3, kPhaseBoss = 4, kPhaseResults = 5;
  constexpr int kRoomKindBoss = 4;
  constexpr int kOutcomeDefeat = 1, kOutcomeEnded = 2, kOutcomeVictory = 3;
  constexpr int kLifeUp = 1, kLifeUnconscious = 2, kLifeDead = 3;
  constexpr int kKillMatchMs = 500, kMaxMonsters = 16;
  class PhoneRaid {  // fixed storage, no allocation; one per phone; not thread-safe
  public:
      void reset();
      RaidMoments cast(int outcome, int element, bool weakness, int damage, int kills, int64_t nowMs);
      RaidMoments hurt(int damage, bool protectedHit);
      RaidMoments targeted();
      RaidMoments healed(bool mine, int amount);
      RaidMoments item(bool mine);
      RaidMoments phase(int phase, int roomIndex, int roomKind, int outcome);
      RaidMoments results(int roomIndex);
      RaidMoments state(bool enraged, int myLife, const int* monsterHpPct, int monsters, int64_t nowMs);
  };
  }
  ```
- Produces (C): `RRSFX_PROTO_*` constants (the numbers above); `rrsfx_raid_phone* rrsfx_raid_phone_new(void)`,
  `_free`, `_reset`, and one function per method, each `(…, rrsfx_raid_cue* out, int32_t cap)` returning the total.
  `rrsfx_raid_phone_state` takes `const int32_t* monster_hp_pct, int32_t monsters`. Monsters beyond 16 are ignored;
  NULL with a count is treated as 0 monsters.

- [ ] **Step 1: Failing tests** (`RaidPhoneTests.cpp`). These vectors are copied exactly into Tasks 7 and 11:
  - `firstStatePrimesEdges`: reset → state(enraged true, UNCONSCIOUS, [0,50]) → none; the same again → none.
  - `stateEdgesPlayOnce`: prime (false, UP, [100,100]) → state(true, UNCONSCIOUS, [0,100]) → ENRAGE, KNOCKED_OUT,
    MONSTER_DEATH (that order); repeat → none.
  - `myCastKillCreditsTheDeath`: prime [100,100] at t=0; cast(OK, FIRE, false, 40, 1, t=10) → CAST_KILL fire; state
    [0,100] at t=100 → none.
  - `deathBeforeCastResultPlaysTheHitOnly`: prime; state [0,100] at t=0 → MONSTER_DEATH; cast(OK, ICE, false, 30, 1,
    t=200) → CAST_HIT ice; the same at t=600 (another reset run) → CAST_KILL.
  - `castOutcomes`: OK 12 dmg weakness → CAST_HIT weakness; NO_POWER → CAST_NO_POWER; OK 0 dmg → none; NO_TARGET (4)
    → none.
  - `hurtAndTargeted`: hurt(20,false) → HIT_ON_ME; hurt(0,true) → CAST_BLOCKED; hurt(0,false) → none; targeted →
    TARGETED.
  - `healAndLoot`: healed(true,10) → CAST_HEAL; healed(true,0) / healed(false,10) → none; item(true) → LOOT_PICKUP;
    item(false) → none.
  - `phaseRunStartAndBoss`: reset; phase(ROOM,0,NORMAL=1,0) → RUN_START; again → none; state prime; phase(BOSS,3,4,0)
    → BOSS_ENTER; phase(ROOM,0,…) → none (an older index).
  - `lateJoinPlaysNoStaleRoom`: reset; phase(ROOM,2,BOSS) → none; state prime; phase(ROOM,3,NORMAL) → none.
  - `reconnectStateBeforePhase`: reset; state prime; phase(BOSS,4,BOSS) → none; phase(ROOM,5,NORMAL) → none; phase(BOSS,6,BOSS) → BOSS_ENTER.
  - `resultsOncePerRoom`: reset; results(0) → none (not primed); prime; results(1) → ROOM_CLEARED; results(1) → none.
  - `runEnd`: prime; phase(RESULTS,0,0,VICTORY) → RUN_WON; again → none; reset, prime; DEFEAT → RUN_LOST; reset,
    prime; ENDED → none.
  - `lobbyResets`: after RUN_WON, phase(LOBBY) → none, then phase(ROOM,0) → RUN_START.
  - `newRoomRebaselinesMonsters`: prime [0]; phase(ROOM,1,NORMAL) → none; state [100,100] → none; state [0,100] →
    MONSTER_DEATH.
  - `tooManyMonstersIsSafe`: state with 40 monsters → no crash, at most 8 cues.
  - C test `rrsfx_c_test_raid_phone`: NULL safe; prime and edges through C; cap 1 returns the total.
- [ ] **Step 2: Run** the cpp-sfx command. Expected: compile errors.
- [ ] **Step 3: Implement** `RaidPhone.cpp`. State kept: `primed`, `enraged`, `life`, `hp[16]` and a count (-1 = no
  baseline), `lastRoom = -1`, `lastResults = -1`, `runOver`, `killCredit`, and the times of up to 8 unexplained deaths.
- [ ] **Step 4: Run** the cpp-sfx command. Expected: PASS.
- [ ] **Step 5: Commit** "cpp/sfx: the phone's Raid moments, primed on the first State".

### Task 5: music per screen, result stings and SOUND settings rules move into `cpp/sfx`

**Files:**
- Create: `cpp/sfx/rrsfx/Rules.h`, `cpp/sfx/src/Rules.cpp`, `cpp/sfx/tests/RulesTests.cpp`
- Modify: `cpp/sfx/include/rrsfx.h`, `cpp/sfx/src/CApi.cpp`, `cpp/sfx/tests/CApiTests.c` (+ hook)

**Interfaces:**
- Produces (C++): `enum class Screen { Menu, Raid, Arena, Tournament }; enum class Booth { Lobby, Match, Champion };`
  `MusicContext musicForPlayer(Screen, bool raidFighting, bool tourneyMatch);`
  `MusicContext musicForHost(bool tournamentMode, Booth, bool raidRunning);`
  `enum class ArenaOutcome { Win, Lose, Draw }; int arenaSting(ArenaOutcome);` (cue index or -1).
  `class ResultStings { public: int next(std::string_view tournament, std::string_view match, bool won); };` (once per
  `tournament + "/" + match`).
  `constexpr int kDefaultMaster = 80, kDefaultMusic = 60, kDefaultEffects = 80, kSliderStep = 10;`
  `int sliderStep(int value, int delta); bool pctValid(int); int parseOn(std::string_view); int parsePct(std::string_view);`
  `bool stingAudible(bool on, int master, int music);`
  `enum class Word { Section, On, Off, Master, Music, Effects, Footer }; const char* word(Word);`
  `std::string row(std::string_view name, int pct);` (`"MASTER · 80%"`, UTF-8 middle dot).
- Produces (C): `RRSFX_SCREEN_MENU/RAID/ARENA/TOURNAMENT = 0..3`, `RRSFX_BOOTH_LOBBY/MATCH/CHAMPION = 0..2`,
  `RRSFX_ARENA_WIN/LOSE/DRAW = 0..2`, `RRSFX_WORD_SECTION … RRSFX_WORD_FOOTER = 0..6`, `RRSFX_DEFAULT_MASTER/MUSIC/EFFECTS`,
  `RRSFX_SLIDER_STEP`;
  `int32_t rrsfx_music_player(int32_t screen, bool raid_fighting, bool tourney_match);` (→ `RRSFX_MUSIC_*`; an unknown
  screen → MENU) and `int32_t rrsfx_music_host(bool tournament_mode, int32_t booth, bool raid_running);`
  `int32_t rrsfx_arena_sting(int32_t outcome);`
  `rrsfx_stings* rrsfx_stings_new(void); void rrsfx_stings_free(rrsfx_stings*); int32_t rrsfx_stings_next(rrsfx_stings*, const char* tournament, const char* match, bool won);`
  `int32_t rrsfx_slider_step(int32_t value, int32_t delta); bool rrsfx_pct_valid(int32_t v);`
  `int32_t rrsfx_parse_on(const char* raw);` (1 on, 0 off, -1 other; trims spaces, any case),
  `int32_t rrsfx_parse_pct(const char* raw);` (0..100 or -1),
  `bool rrsfx_sting_audible(bool on, int32_t master, int32_t music);`
  `const char* rrsfx_word(int32_t which);` (`""` when unknown),
  `int32_t rrsfx_row(const char* name, int32_t pct, char* out, int32_t cap);` (snprintf semantics: returns the bytes
  needed without the NUL).

- [ ] **Step 1: Failing tests.** Port today's Swift and Kotlin vectors literally:
  - From `SoundRulesTests`: every player and host row, `arenaStings`, `tourneyStingOncePerMatch`.
  - From `DeviceSettingsTests` / `DeviceSettingsTest`: `soundDefaultsAreOn80_60_80`, `stepsAreTensClamped`, the switch
    values (`"OFF"`, `" on "`, `"loud"` → -1; `"0"`, `"100"`, `"150"` → -1, `"abc"` → -1), `soundTextWords` (every
    word, exact, and the footer sentence).
  - `stingAudibleNeedsOnMasterAndMusic`.
  - C test `rrsfx_c_test_rules`: NULL safety and `rrsfx_row` truncation (cap 4 → returns the full length, the output
    NUL-terminated).
- [ ] **Step 2: Run** the cpp-sfx command. Expected: compile errors.
- [ ] **Step 3: Implement** the rules and the C layer.
- [ ] **Step 4: Run** the cpp-sfx command. Expected: PASS.
- [ ] **Step 5: Commit** "cpp/sfx: music per screen, result stings and SOUND settings rules, one copy for every app".

## Phase C — Swift

### Task 6: Swift's sound rules become thin facades over the C API

**Files:**
- Modify: `apple/Packages/RRNet/Sources/RRFormat/SoundRules.swift`, `apple/Packages/RRNet/Sources/RRFormat/SoundSettings.swift`,
  `apple/Packages/RRNet/Sources/RRNet/TourneyMatchClient.swift` (`resultSting` becomes a `let` of a class)
- Test: `apple/Packages/RRNet/Tests/RRFormatTests/SoundRulesTests.swift`, `DeviceSettingsTests.swift`. Every existing
  vector stays unchanged: they prove the move. Add `soundRulesComeFromTheCHeader`.

**Interfaces:**
- Unchanged public API: `MusicRule.player(screen:raidFighting:wing:tourneyMatch:)` and `MusicRule.host(...)` (now map
  `MainMenu.Screen` / `BoothMusic` to `RRSFX_SCREEN_*` / `RRSFX_BOOTH_*`, call the C rule, then attach the wing for
  `RRSFX_MUSIC_RAID_WING`); `ArenaSting.cue(_:)` (`rrsfx_arena_sting` → `SoundDirector.cueIDs[i]`);
  `TourneyResultSting` (now `public final class`, owns an `rrsfx_stings*`, same `next(tournamentID:matchID:won:)`);
  `SoundSettings.stepped`, `withSwitches`, `stingAudible`, defaults (from `RRSFX_DEFAULT_*`); `SoundText` (static
  lets read from `rrsfx_word`; `row` from `rrsfx_row`). `Codable` decoding stays Swift, with `rrsfx_pct_valid` as its
  range check.

- [ ] **Step 1:** Add the failing `soundRulesComeFromTheCHeader` test (`SoundText.footer == String(cString:
  rrsfx_word(RRSFX_WORD_FOOTER))`, `SoundSettings().master == Int(RRSFX_DEFAULT_MASTER)`). Run
  `swift test --package-path apple/Packages/RRNet --filter 'RRFormatTests.(SoundRulesTests|DeviceSettingsTests)'`.
  Expected: it passes vacuously only after the switch, so check that it fails to compile today (`RRSFX_WORD_FOOTER`
  is unknown until RRSfx is rebuilt). If it compiles, temporarily assert against a wrong word to see it fail, then
  restore.
- [ ] **Step 2: Implement** the facades. Delete the Swift logic: the `switch` tables, the `Set` of played matches, the
  clamping and the parsing.
- [ ] **Step 3: Run** `swift test --package-path apple/Packages/RRNet --filter RRFormatTests`. Expected: PASS, with
  every old vector unchanged.
- [ ] **Step 4: Commit** "Swift sound rules call the shared cpp/sfx rules (no Swift twin left)".

### Task 7: Swift Raid-moment wrappers (`RaidHostSound`, `RaidSoundFeed`) and `SoundDirector.raid`

**Files:**
- Create: `apple/Packages/RRNet/Sources/RRFormat/RaidSound.swift`, `apple/Packages/RRNet/Tests/RRFormatTests/RaidSoundFeedTests.swift`
- Modify: `apple/Packages/RRNet/Sources/RRFormat/SoundDirector.swift`

**Interfaces:**
- Produces (Swift, RRFormat):
  ```swift
  public struct RaidMoment: Equatable, Sendable { public let kind: Int32; public let element: Int32; public let weakness: Bool }
  public enum RaidHostSound {           // stateless: one rules event's moments
      public static func moments(_ e: rrsfx_host_event) -> [RaidMoment]
      public static func type(_ rulesName: String) -> Int32          // rrsfx_host_type
      public static func element(_ name: String) -> Int32            // rrsfx_element_from
  }
  public final class RaidSoundFeed {    // owns an rrsfx_raid_phone; the phone's own hero
      public init(); public func reset()
      public func castResult(_ r: Runeraid_V1_CastResult, cardElement: Int32?, nowMs: Int64) -> [RaidMoment] // nil element: an interrupt or a potion → []
      public func hurt(_ h: Runeraid_V1_Hurt, mySlot: Int) -> [RaidMoment]   // protected = dodged || blocked || (guard_slot > 0 && guard_slot-1 != mySlot)
      public func targeted() -> [RaidMoment]
      public func healed(_ h: Runeraid_V1_Healed, mySlot: Int) -> [RaidMoment]
      public func itemAwarded(mine: Bool) -> [RaidMoment]
      public func phase(_ p: Runeraid_V1_PhaseChange) -> [RaidMoment]
      public func roomResults(_ r: Runeraid_V1_RoomResults) -> [RaidMoment]
      public func state(_ s: Runeraid_V1_State, mySlot: Int, nowMs: Int64) -> [RaidMoment]   // my life from heroes[slot]; -1 if absent
  }
  extension SoundDirector { public func raid(_ m: RaidMoment, now: Int64) }   // rrsfx_director_raid
  ```

- [ ] **Step 1: Failing tests** (`RaidSoundFeedTests`):
  - Task 4's thirteen vectors, built from real proto messages (`Runeraid_V1_State` with `monsters[i].hpPct`,
    `heroes` with `slot`/`life`, …).
  - `hostCastLandedFireWeakness` (through `RaidHostSound.moments`).
  - `protoNumbersMatchTheCHeader`: `Runeraid_V1_CastOutcome.ok.rawValue == RRSFX_PROTO_CAST_OK`, and the same for
    NO_POWER, every Phase, RoomKind BOSS, RaidOutcome, HeroLife; also `Runeraid_V1_Element.fire.rawValue ==
    RRFX_ELEMENT_FIRE` (all six).
  - `directorRaidStartsTheCue` (`SoundDirector().raid(RUN_START)` → a `.start` of `sting.run_start`).
- [ ] **Step 2: Run** `swift test --package-path apple/Packages/RRNet --filter RRFormatTests.RaidSoundFeedTests`.
  Expected: build FAIL.
- [ ] **Step 3: Implement** the wrappers. Use one fixed 8-slot `rrsfx_raid_cue` buffer per object, and a stack
  `[Int32]` for the hp list.
- [ ] **Step 4: Run** the same command. Expected: PASS; then the whole `RRFormatTests` passes.
- [ ] **Step 5: Commit** "Swift: Raid moment wrappers over the shared detector".

### Task 8: Swift wiring: the host plays the room, each phone its hero

**Files:**
- Modify: `apple/Packages/RRNet/Sources/RRNet/Sound/SoundPlayer.swift` (`public func raid(_ moments: [RaidMoment])`,
  ignored before `start()`, like `fx`)
- Modify: `apple/Packages/RRNet/Sources/RRNet/TableHost.swift` (`handleRuleEvents`: for every event, build an
  `rrsfx_host_event` (a private `hostSoundEvent(_:)`, with fields per Task 3) and call
  `SoundPlayer.shared.raid(RaidHostSound.moments(e))`, before the existing switch)
- Modify: `apple/Packages/RRNet/Sources/RRNet/TableClient.swift`:
  - `private let raidSounds = RaidSoundFeed()`.
  - In `handle(_:)`: `.castResult` (card element from `pending?.card`; find its element id with
    `grep -n "element" apple/Packages/RRNet/Sources/RRNet/RaidModel.swift` and convert via `RaidHostSound.element`;
    `pending?.interrupt == true` or an item → `nil`), `.hurt`, `.targeted`, `.healed`, `.itemAwarded`, `.phase`,
    `.roomResults`, `.state` (after the `guard case .connected`).
  - `reset()` on `.lobby`, on leaving the table, and on every Welcome (a reconnect to the same host too: the detector's late-joiner rule only guards after a reset).
  - Bot mode: `SoundPlayer.shared.cue("ui.card.cast")` where the bot's cast is sent. Find it with
    `grep -n "botEngine" apple/Packages/RRNet/Sources/RRNet/TableClient.swift`: the bot path that calls `cast(` or
    sends a `Cast` envelope, not the screen's drop.
- Test: `apple/Packages/RRNetViewTests/Tests/RRNetViewTests/SoundPlayerTests.swift` (add `raidMomentRendersSound`: offline
  player, `raid([RaidMoment(CAST_HIT, FIRE, false)])`, render 200 ms → RMS > 0.001).

- [ ] **Step 1:** Add the failing `raidMomentRendersSound`. Run `tools/rrnet-view-tests.sh --filter SoundPlayerTests`.
  Expected: build FAIL.
- [ ] **Step 2: Implement** the three files.
- [ ] **Step 3: Run** `tools/rrnet-view-tests.sh --filter SoundPlayerTests`. Expected: PASS. Then
  `swift test --package-path apple/Packages/RRNet --filter RRFormatTests`. Expected: PASS.
- [ ] **Step 4: Build** both apps for the iOS simulator and macOS (AGENTS.md build commands). Expected: BUILD SUCCEEDED ×4.
- [ ] **Step 5: Check with the log.** Run the Mac host with `RR_SOUND_LOG=1 RR_TCP_LISTEN=4040 RR_TCP_LISTEN_LOCAL=1
  RR_AUTOSTART=1`, plus host bots per the build-and-test skill. Run an iPhone simulator player with
  `RR_SOUND_LOG=1 RR_TCP_CONNECT=127.0.0.1:4040 RR_AUTOPLAY=1`. Play one run. In the host's `sound` log category,
  expect:
  - `start … sting.run_start`;
  - `sfx.hit.*` from bot casts;
  - `sfx.monster.windup`, `sfx.monster.hit`, `sfx.room_cleared`;
  - `sting.victory` or `sting.defeat`.

  The player's log shows its own cast hits, `sfx.monster.hit` when hurt, and no `sting.run_start` after a mid-run
  relaunch of the player. Save the excerpt in the ledger.
- [ ] **Step 6: Commit** "Apple: Raid sounds — the host plays the room, each phone its own hero".

## Phase D — Kotlin and Cocos

### Task 9: `cpp/sfx` through JNI in `librrrules`; Kotlin's sound rules become thin

**Files:**
- Create: `cpp/sfx/jni/SfxJni.cpp` (JNI for `com.ditto.runeraid.sound.NativeSfx`)
- Modify:
  - `cpp/sfx/CMakeLists.txt`: `set_target_properties(rrsfx PROPERTIES POSITION_INDEPENDENT_CODE ON)`; exclude `jni/`
    from the glob (the glob is `src/*.cpp` already).
  - `cpp/rules/CMakeLists.txt`: inside `if(ANDROID OR RR_RULES_JNI)`, do
    `if(NOT TARGET rrsfx) add_subdirectory(${CMAKE_CURRENT_SOURCE_DIR}/../sfx ${CMAKE_BINARY_DIR}/rrsfx) endif()`,
    then `target_sources(rrrules PRIVATE ../sfx/jni/SfxJni.cpp)` and `target_link_libraries(rrrules PRIVATE rrsfx)`.
  - `build.gradle.kts` (root): add `inputs.dir("cpp/sfx")` to `buildHostRules`, and `inputs.file("cpp/sfx/CMakeLists.txt")`
    to `configureHostRules`.
- Create: `android/core/src/main/kotlin/com/ditto/runeraid/sound/NativeSfx.kt`, `…/sound/SoundRules.kt`
- Modify: `android/core/src/main/kotlin/com/ditto/runeraid/net/TourneyResultSting.kt` (delegates to native),
  `android/core/src/main/kotlin/com/ditto/runeraid/net/SoundSettings.kt` (`stepped`, the switch ranges, `stingAudible`,
  defaults, `SoundText` words from native; `const val` → `val` where the value is native),
  `android-cocos/app/src/main/kotlin/com/ditto/runeraid/cocos/CocosSound.kt` (`CocosMusic.choice` keeps its JSON
  reading and asks `SoundRules.musicForPlayer`)
- Test: `android/core/src/test/kotlin/com/ditto/runeraid/sound/SoundRulesTest.kt` (Task 5's vectors, through Kotlin);
  existing `DeviceSettingsTest`, `TourneyResultStingTest`, `CocosSoundTest` unchanged and passing.

**Interfaces:**
- Produces (Kotlin):
  ```kotlin
  object NativeSfx {  // init { System.loadLibrary("rrrules") }
      external fun elementFrom(name: String): Int
      external fun hostType(name: String): Int
      external fun musicPlayer(screen: Int, raidFighting: Boolean, tourneyMatch: Boolean): Int
      external fun musicHost(tournamentMode: Boolean, booth: Int, raidRunning: Boolean): Int
      external fun arenaSting(outcome: Int): String?            // cue id or null
      external fun stingsNew(): Long; external fun stingsFree(h: Long)
      external fun stingsNext(h: Long, tournament: String, match: String, won: Boolean): String?
      external fun sliderStep(value: Int, delta: Int): Int; external fun pctValid(v: Int): Boolean
      external fun parseOn(raw: String): Int; external fun stingAudible(on: Boolean, master: Int, music: Int): Boolean
      external fun word(which: Int): String; external fun row(name: String, pct: Int): String
      external fun defaults(): IntArray                         // [master, music, effects, step]
      external fun phoneNew(): Long; external fun phoneFree(h: Long); external fun phoneReset(h: Long)
      external fun phoneCast(h: Long, outcome: Int, element: Int, weakness: Boolean, damage: Int, kills: Int, nowMs: Long): IntArray
      external fun phoneHurt(h: Long, damage: Int, protectedHit: Boolean): IntArray
      external fun phoneTargeted(h: Long): IntArray
      external fun phoneHealed(h: Long, mine: Boolean, amount: Int): IntArray
      external fun phoneItem(h: Long, mine: Boolean): IntArray
      external fun phasePhone(h: Long, phase: Int, roomIndex: Int, roomKind: Int, outcome: Int): IntArray
      external fun phoneResults(h: Long, roomIndex: Int): IntArray
      external fun phoneState(h: Long, enraged: Boolean, myLife: Int, hpPct: IntArray, nowMs: Long): IntArray
      external fun protoNumbers(): IntArray                     // every RRSFX_PROTO_* in header order, for the pin test
  }
  ```
  Each `IntArray` result holds flat triples `[kind, element, weakness(0|1), …]`.
  `object SoundRules { const val SCREEN_MENU = 0 … ; fun musicForPlayer(...)…; fun musicForHost(...)…; fun arenaSting(...) }`.

- [ ] **Step 1: Failing test** `SoundRulesTest`: Task 5's vectors, plus `musicChoiceFollowsThePage` delegating
  correctly (`CocosSoundTest` already covers it). Run `./gradlew :android:core:test --tests '*SoundRulesTest*'`.
  Expected: FAIL (`NativeSfx` unresolved).
- [ ] **Step 2: Implement** `SfxJni.cpp` (the `phone*` functions are added here too, used in Task 10), the CMake
  changes, the Kotlin object and the facades. Delete the Kotlin logic left in `TourneyResultSting`, `SoundSettings` and
  `CocosMusic`.
- [ ] **Step 3: Run** `./gradlew :android:core:test`, then
  `./gradlew :android-cocos:app:testKotlinDittoDebugUnitTest --tests '*CocosSoundTest*' --tests '*TournamentWiringTest*'`.
  Expected: BUILD SUCCESSFUL. If the android-cocos JVM tests report `UnsatisfiedLinkError: no rrrules`, make sure the
  root `subprojects { tasks.withType<Test>() … }` block reaches that module (it should: same `java.library.path`).
- [ ] **Step 4: Run** `python3 android-cocos/tools/bootstrap.py --kotlin-only --android-x86-64 && ./gradlew :android-cocos:app:assembleKotlinDittoDebug`.
  Expected: BUILD SUCCESSFUL. Check that `unzip -l android-cocos/app/build/outputs/apk/kotlinDitto/debug/*.apk | grep librrrules`
  lists the library for each ABI.
- [ ] **Step 5: Commit** "Kotlin reaches cpp/sfx through librrrules' JNI; its sound rules are thin facades".

### Task 10: Kotlin Raid moments into the Cocos snapshot

**Files:**
- Create: `android/core/src/main/kotlin/com/ditto/runeraid/sound/RaidSoundFeed.kt`,
  `android/core/src/test/kotlin/com/ditto/runeraid/sound/RaidSoundFeedTest.kt`
- Modify:
  - `android/core/src/main/kotlin/com/ditto/runeraid/net/TableModels.kt`:
    `data class RaidSound(val id: Int, val kind: Int, val element: Int, val weakness: Boolean, val atMs: Long)` and
    `UiState.sounds: List<RaidSound> = emptyList()`.
  - `android/net/src/main/kotlin/com/ditto/runeraid/net/TableClient.kt`:
    - Feed each message in `onCastResult` (card element from the pending cast's card via `NativeSfx.elementFrom(card.element)`),
      `onHurt`, `onHealed`, `onItemAwarded`, the `e.targeted` branch, `e.phase` (before the existing `when`),
      `onRoomResults` and `onState`.
    - Append the results as `RaidSound`s with `nextSoundId++`, pruned like pops (`RaidStateMerger.prunePops` rule, 2 s).
    - Clear `sounds` and `feed.reset()` at `PHASE_LOBBY` and on leaving.
    - A bot cast appends `RaidSound(kind = OWN_CAST)`. Find the bot send with
      `grep -n "bot" android/net/src/main/kotlin/com/ditto/runeraid/net/TableClient.kt | grep -i cast`.
  - `android-cocos/app/src/main/kotlin/com/ditto/runeraid/cocos/CocosRaidScreen.kt`: `"sounds"` in **every** stage's
    snapshot, `[{id, kind, element, weakness}]`.

**Interfaces:**
- Produces (Kotlin): `class RaidSoundFeed : AutoCloseable` with the same methods as Swift's `RaidSoundFeed` (Task 7),
  over Wire's `CastResult`, `Hurt`, `Healed`, `PhaseChange`, `RoomResults`, `State`, returning
  `List<RaidMoment>` (`data class RaidMoment(val kind: Int, val element: Int, val weakness: Boolean)`).

- [ ] **Step 1: Failing tests:**
  - `RaidSoundFeedTest`: Task 4's thirteen vectors built from Wire messages, the same as Swift's.
  - `protoNumbersMatchTheCHeader` (`CastOutcome.CAST_OUTCOME_OK.value == NativeSfx.protoNumbers()[0]` … every pinned
    number; `Element.ELEMENT_FIRE.value == 2` …).
  - `CocosSoundTest.raidSnapshotCarriesSounds`: a `RAID_TABLE` snapshot in the `results` stage has `"sounds"`.

  Run `./gradlew :android:core:test --tests '*RaidSoundFeedTest*'` and
  `./gradlew :android-cocos:app:testKotlinDittoDebugUnitTest --tests '*CocosSoundTest*'`. Expected: FAIL.
- [ ] **Step 2: Implement.**
- [ ] **Step 3: Run** both commands. Expected: PASS. Then `./gradlew :android:core:test`. Expected: BUILD SUCCESSFUL.
- [ ] **Step 4: Commit** "Kotlin: each phone's Raid moments ride the Cocos snapshot".

### Task 11: Cocos plays the snapshot's Raid moments once

**Files:**
- Modify: `android-cocos/app/src/main/cpp/SoundPlayer.h`, `SoundPlayer.cpp` (`void raid(int kind, int element, bool weakness);`
  → `Director::playRaid`, Cocos thread),
  `android-cocos/app/src/main/cpp/RaidPage.h` (`int lastSound = -1; bool soundsPrimed = false;`), `RaidPage.cpp`. In
  the snapshot update after the pops loop (`for (const auto& pop : data["pops"].GetArray())`, ~line 1267): on the first
  snapshot since the page was made, set `lastSound` to the newest id and play nothing. After that, play every
  `sounds` entry with `id > lastSound`, in order, once. Keep `lastSound` across stages: Kotlin ids only grow, and
  Kotlin empties the list at the lobby.

- [ ] **Step 1:** Extend `CocosSoundTest` with `soundIdsOnlyGrowAcrossRooms`: two rooms' feeds through `TableClient`'s
  pure append helper (extract `appendSounds(state, moments, nowMs)` to android/core so it is testable). Run it.
  Expected: FAIL until it is extracted.
- [ ] **Step 2: Implement** the C++ and the helper.
- [ ] **Step 3: Run** `./gradlew :android-cocos:app:testKotlinDittoDebugUnitTest` and
  `./gradlew :android-cocos:app:assembleKotlinDittoDebug`. Expected: BUILD SUCCESSFUL.
- [ ] **Step 4: Check on the Pixel 10a** with `--ez soundLog true` against the Mac host (Task 8 Step 5 recipe, phone
  via LAN or `tcpConnect`): `adb logcat -s RRSound` shows `sting.run_start`, its own `sfx.hit.*`, and
  `sfx.monster.hit` / `sfx.block` when hurt. Relaunch mid-room: no `sting.run_start` and no stale death. Save the
  excerpt in the ledger.
- [ ] **Step 5: Commit** "Cocos: play each phone's Raid moments (SoundPlayer::raid, primed per page)".

## Phase E — MonoGame build and player

### Task 12: build `rrsfx` for the desktop, ship the cues, P/Invoke the C API

**Files:**
- Modify:
  - `cpp/sfx/CMakeLists.txt`: `option(RRSFX_SHARED …)`. When ON, `add_library(rrsfx SHARED …)` with
    `WINDOWS_EXPORT_ALL_SYMBOLS ON`, as `cpp/fx` does; MSVC warnings `/W4`.
  - `monogame/tools/build.py`: `game_libraries(rid, stage, fx, rules, sfx)` configures
    `cpp/sfx -DRRSFX_SHARED=ON`, builds it, runs its ctest and copies `{prefix}rrsfx{suffix}`. `native_libraries` and
    `check.py` pass `BUILD/"desktop-sfx"/rid` and `directory/"sfx"`; `main`'s required list adds `"rrsfx"`.
  - `monogame/tools/check.py`.
  - `monogame/tools/vm-native.sh`: build `/cpp/sfx` with `-DRRSFX_SHARED=ON`, copy `librrsfx.so` / `rrsfx.dll`, and run
    its ctest on linux-arm64.
  - `monogame/Game/RuneRaid.csproj`: `<DesktopNativeLibrary Include="rrrules;rrfx;rrsfx" />`; `<PackageReference Include="NVorbis" Version="0.10.4" />`;
    `<Content Include="$(RepoRoot)android/player-resources/assets/sound/*.ogg" Link="Assets/Sound/%(Filename)%(Extension)" CopyToOutputDirectory="PreserveNewest" />`.
  - `monogame/Game/Program.cs`: `--check-sound`.
- Create: `monogame/Game/SoundNative.cs` (every `LibraryImport("rrsfx")` and the structs), `monogame/Game/SoundCheck.cs`

**Interfaces:**
- Produces (C#):
  ```csharp
  internal static unsafe partial class SoundNative {   // structs match cpp/sfx/include/rrsfx.h; C bool = byte
      [StructLayout(LayoutKind.Sequential)] internal struct Cue { public nint Id; public int Category; public float GainDb; public byte Loop; public int DurationMs; }
      [StructLayout(LayoutKind.Sequential)] internal struct Command { public int Op, Voice, Cue; public float Gain; public byte Loop; }
      [StructLayout(LayoutKind.Sequential)] internal struct RaidCue { public int Kind, Element; public byte Weakness; }
      [StructLayout(LayoutKind.Sequential)] internal struct HostEvent { public int Type, Element, Kills, Damage; public byte Weakness, Attack, Heal, RunStart, Boss, ProtectedHit, Caught, CauseCard; }
      // + one LibraryImport per rrsfx_* function used below (cue catalog, director_*, raid_host, raid_phone_*, rules)
      internal static IReadOnlyList<string> CueIds { get; }   // catalog order
  }
  ```
  `SoundCheck.Run()` (headless, no window) is in `check.py`'s non-graphics list.

- [ ] **Step 1: Write the failing check** `SoundCheck.Run()`:
  - `catalogHas51Cues`.
  - `everyCueHasAnOgg`: `Assets/Sound/<id>.ogg` exists beside the binary and opens with `NVorbis.VorbisReader`.
  - `musicFilesShareOneFormatAndLength`: every music file has the same sample rate and channels as the first, and
    `TotalTime` within 50 ms of `duration_ms`.
  - `protoNumbersMatchTheCHeader`: `(int)CastOutcome.Ok`, `Phase.*`, `RoomKind.Boss`, `RaidOutcome.*`, `HeroLife.*`,
    `Element.*` against `RRSFX_PROTO_*` / element numbers. Re-declare the C constants once in `SoundNative` and compare
    them to `rrsfx_raid_host` / `rrsfx_raid_phone_*` behaviour rather than trusting the re-declaration.
  - Each case prints a line; any failure throws `InvalidDataException`.

  Add `"sound"` to `check.py`'s non-graphics list. Run `python3 monogame/tools/check.py`. Expected: FAIL. The first
  run fails at the link of `rrsfx` (not built yet) or at `--check-sound` (unknown argument).
- [ ] **Step 2: Implement** the build changes, the csproj, `SoundNative` and the check.
- [ ] **Step 3: Run** `python3 monogame/tools/check.py`. Expected: exit 0, ending with the `--check-sound` lines and
  every earlier check passing.
- [ ] **Step 4: Commit** "MonoGame: build rrsfx, ship the Ogg cues, call the sound rules".

### Task 13: the MonoGame `SoundPlayer` (NVorbis + MonoGame audio, headless mode)

**Files:**
- Create: `monogame/Game/SoundDirector.cs` (owns an `rrsfx_director*`; the Swift `SoundDirector` API in C#),
  `monogame/Game/SoundPlayer.cs`
- Modify: `monogame/Game/SoundCheck.cs`

**Interfaces:**
- Produces (C#):
  ```csharp
  internal readonly record struct SoundSettings(bool On, int Master, int Music, int Effects) {
      internal static SoundSettings Default { get; }                       // RRSFX_DEFAULT_*
      internal SoundSettings Stepped(int slider /*0 master,1 music,2 effects*/, int delta);   // rrsfx_slider_step
      internal SoundSettings WithSwitches(Func<string, string?> env, Action<string> log);   // RR_SOUND / RR_MUSIC / RR_SFX via rrsfx_parse_on / _pct
      internal bool StingAudible { get; }
  }
  internal sealed class SoundDirector : IDisposable {
      public void Settings(SoundSettings s, long now); public void OtherAudio(bool on, long now);
      public void Music(int context, string? wing, long now); public void Fx(int kind, int element, bool weakness, bool popOnly, long now);
      public void Cue(string id, long now); public void Raid(SoundNative.RaidCue c, long now);
      public void Tick(long now); public void Resume(long now); public bool Busy { get; }
      public List<SoundNative.Command> Drain();          // 16 at a time until empty
  }
  internal sealed class SoundPlayer : IDisposable {
      internal SoundPlayer(string assets, bool device, bool log);   // device false or no hardware: headless
      internal bool HasDevice { get; }
      internal IReadOnlyList<string> Log { get; }                     // every command, "SOUND start v3 sfx.hit.fire g=0.26"
      internal void Apply(SoundSettings s); internal void Music(int context, string? wing);
      internal void Cue(string id); internal void Fx(int kind, int element, bool weakness, bool popOnly);
      internal void Raid(ReadOnlySpan<SoundNative.RaidCue> moments); internal void Update();   // tick while busy; feed music buffers
      internal void Pause(); internal void ResumeAudio();             // window deactivated / activated: no change today (desktop keeps playing); kept for parity hooks
  }
  ```
- Carrying out commands (device mode):
  - Start one-shot: take a free one of 6 `SoundEffectInstance` slots, or stop the oldest; `Volume = gain`; `Play()`.
  - Start music: one of 2 music slots gets a `VorbisReader` and a `DynamicSoundEffectInstance(rate, channels)`; submit
    2 buffers of 4096 frames (float → 16-bit), `BufferNeeded` submits the next, at end of stream `SamplePosition = 0`;
    `Volume = gain`.
  - Gain → `Volume`; Stop → `Stop()` and dispose the reader; StopAll → every slot.
  - One-shot cues are decoded at construction into `SoundEffect` (16-bit PCM). A file that is missing or fails to decode
    is logged once and skipped.
  - Clock: `Environment.TickCount64`.
  - `RR_SOUND_LOG=1` prints each line to stdout too.

- [ ] **Step 1: Failing check cases** in `SoundCheck` (headless player, `device: false`):
  - `musicStartsLoopedAndFades`: `Apply(Default)`, `Music(MENU)` → log `SOUND start v1 music.menu g=0.00`, then
    `Update` at +1500 ms (inject a clock: `SoundPlayer` takes an optional `Func<long> clock`) → a `gain v1` at the
    target.
  - `soundOffStopsAll` → `SOUND stopAll v-1 g=0.00`; then `Cue("ui.tap")` → nothing.
  - `cueStarts`: `ui.tap` → `start … ui.tap`.
  - `raidMomentStarts`: `Raid([{CAST_HIT, FIRE, true}])` → `sfx.hit.fire` and `sfx.hit.weakness` starts.
  - `switchesParse`: `RR_SOUND=OFF`, `RR_MUSIC=150` → off, music unchanged, one log line.
  - `missingCueIsSkipped`: a player over an `assets` copy without `ui.tap.ogg` → construction logs it, `Cue("ui.tap")`
    doesn't throw, `Cue("ui.back")` still starts.
  - `deviceWhenPresent`: try `device: true`. With hardware, `Cue("ui.tap")` then `Update` doesn't throw, and a music
    start produces `BufferNeeded` within 200 ms. Without hardware, print
    `no audio device: device playback not exercised` and pass.
- [ ] **Step 2: Run** `python3 monogame/tools/check.py`. Expected: `--check-sound` FAILS (types missing).
- [ ] **Step 3: Implement** `SoundDirector` and `SoundPlayer`.
- [ ] **Step 4: Run** `python3 monogame/tools/check.py`. Expected: exit 0.
- [ ] **Step 5: Commit** "MonoGame SoundPlayer: NVorbis and MonoGame audio for the shared Director".

### Task 14: MonoGame SOUND settings, switches and the SETTINGS section

**Files:**
- Modify:
  - `monogame/Game/Profile.cs`: `public JsonObject? Sound { get; set; }` and
    `internal SoundSettings SoundSettings { get; set; }`, which reads each field through `SafeJson` with
    `rrsfx_pct_valid` and falls back per field, so a bad value never marks the profile damaged.
  - `monogame/Game/ProfileCheck.cs`.
  - `monogame/Game/SettingsView.cs`: a `Section("SOUND", …)` after GRAPHICS.
    - `Picks` gains an optional `name` per choice. Picks are `("ON","", on, …, name:"SOUND ON")` and
      `("OFF", …, name:"SOUND OFF")`.
    - For each slider: `Note(Row(word, pct))`, then `Picks(("−","", false, down, name:"MASTER −"), ("+", …, name:"MASTER +"))`.
      A disabled step at 0 / 100 is drawn at 55 % opacity and has no action.
    - Then `Note(footer)`.
    - Each change calls `profile.SoundSettings = …; profile.SavePreferences(); sound.Apply(Effective)`.
  - `monogame/Game/SettingsCheck.cs`.
  - `monogame/Game/DesktopGame.cs`:
    - `readonly SoundPlayer sound` (constructed in `LoadContent` with `device: true`,
      `log: RR_SOUND_LOG == "1"`).
    - `SoundSettings Effective => profile.SoundSettings.WithSwitches(Environment.GetEnvironmentVariable, Console.WriteLine)`
      (computed once at start).
    - `sound.Apply(Effective)` before any music call.
    - `sound.Update()` in `Update`.
    - Dispose in `Dispose`.
  - `monogame/tools/check.py`: add `"settings"` to the `--graphics` list.

- [ ] **Step 1: Failing checks:**
  - `ProfileCheck`: `oldProfileLoadsSoundDefaults` (a `desktop.json` without `Sound` → 80/60/80 on);
    `badSoundFieldsFallBack` (`"Sound":{"master":"abc","music":150,"on":true}` → master 80, music 60, profile not
    damaged); `soundSurvivesSave`.
  - `SettingsCheck`: Press `SOUND OFF` → saved off; Press `SOUND ON`; Press `MUSIC −` from 60 → 50 saved; `SOUND ON` is
    drawn as `button_frame_on`; the old `("OFF", true), ("ON", false)` frame assertions still hold (EVENT); every SOUND
    control is reachable in the 1440×900 and 420×660 windows (the existing overflow checks).
- [ ] **Step 2: Run** `python3 monogame/tools/check.py`, then
  `build/desktop-check/osx-arm64/game/RuneRaid --check-settings` (needs a graphical session). Expected: the profile
  check FAILS and `--check-settings` FAILS (`Missing settings control: SOUND OFF`).
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `python3 monogame/tools/check.py --graphics`. Expected: exit 0, including `--check-settings`.
- [ ] **Step 5: Commit** "MonoGame: SOUND settings, RR_SOUND switches and the SETTINGS section".

## Phase F — MonoGame wiring

### Task 15: music per page, buttons, cards, duel effects and stings

**Files:**
- Modify:
  - `monogame/Game/DesktopGame.cs`:
    - A `MusicNow()` per the Decisions table, built from `SoundNative` `rrsfx_music_player` / `rrsfx_music_host`. The
      wing comes from `JsonNamingPolicy.SnakeCaseLower.ConvertName(phase.Wing.ToString())`, as `RaidBattleView` does.
      Call `sound.Music(...)` when the choice changes; skip on `Page.Settings`.
    - Button presses: a field `string? pressSound`. Every `buttons[i].Press()` call site (lines ~304, ~318, ~343)
      goes through `PressButton(int i)`, which sets `pressSound = "ui.tap"`, runs `Press()`, then plays `pressSound`
      if it is not null.
    - `ui.join` on the `Welcome` edge for `MeshSession`; `ui.ready` on the TourneyMatch COUNTDOWN edge when not
      `spectating`.
    - The Arena's first result (`outcome` set from empty) → `rrsfx_arena_sting`; a tournament result →
      `TourneyStings.Next(events.SelectedId, match, won)`.
    - The player bot's cast (`playerBot.Messages` loop, `move.Cast` or `move.TourneyCast`) → `sound.Cue("ui.card.cast")`.
  - `monogame/Game/RaidJoinView.cs` (`BackChevron` sets `pressSound = "ui.back"`), and Escape/B `Home()`/back paths →
    `sound.Cue("ui.back")`.
  - `monogame/Game/BattleView.cs` (`CastAt` sets `pressSound = "ui.card.cast"`, or plays it when not called from a
    press).
  - `monogame/Game/DuelInput.cs`, `DuelView.cs`, `RaidFightView.cs` (~562): `ui.card.pickup` on card mouse-down,
    `ui.card.drag` once past 8 px, `ui.card.return` on release without a target (`DesktopGame.cs` ~348
    `draggedCard = 0` with no cast), `ui.card.draw` for each new card id in `raid.Hand` / `duel.Hand` versus the last
    hand (none when the last hand was empty).
  - `monogame/Game/DuelEffects.cs`: `[LibraryImport("rrfx")] rrfx_map` with an `rrfx_event` struct
    (`long Seq; int Kind, Actor, Target, Element; byte Weakness, PopOnly;`). `Push` maps each pushed input into a
    fixed 4-slot buffer and calls `sound.Fx(...)` per event. `DuelEffects` takes an `Action<…>? sound` from
    `DesktopGame`.
  - `monogame/Game/MatchCall.cs`: `Play` takes `SoundPlayer` and `stingAudible`. If the sting will be heard it cues
    `sting.youre_up`; otherwise it plays the synthesized chime (as today). The vibration is unchanged.
  - Check `grep -n "fx.Push\|DuelEffects" monogame/Game/BoothView.cs monogame/Game/TournamentBooth.cs`. If the booth's
    live match draws without `DuelEffects.Push`, route its inputs through it, so the booth hears hits as Swift's
    `BoothDuelScene` does.
- Create: `monogame/Game/TourneyStings.cs` (owns `rrsfx_stings*`)
- Modify: `monogame/Game/SoundCheck.cs` (`DesktopGame.CheckSoundRules()`: a static partial with access to `Page`)

- [ ] **Step 1: Failing check cases:**
  - `musicPerPage`: every row of the Decisions table through the static `MusicFor(Page, …)` (the pure part of
    `MusicNow`): Home → MENU; Raid hosting with a running room → RAID_WING `crypt`; Raid hosting at results → MENU; a
    player Raid fighting → RAID_WING; Arena → ARENA; Tournament with a live match → TOURNEY_MATCH; Booth done →
    CHAMPION; Booth live → TOURNEY_MATCH; Booth registration → TOURNEY_LOBBY.
  - `arenaAndTourneyStings`: win → `sting.victory`; `r1m0` twice → once.
  - `duelHitPlaysItsSound`: a headless player and a `DuelEffects` pushed one `TourneyHit` (fire, weakness) → log has
    `sfx.hit.fire` and `sfx.hit.weakness`, and no `ui.card.cast`.
- [ ] **Step 2: Run** `python3 monogame/tools/check.py`. Expected: FAIL.
- [ ] **Step 3: Implement** every item above.
- [ ] **Step 4: Run** `python3 monogame/tools/check.py --graphics`. Expected: exit 0 (navigation, duel-input and
  raid-fight checks unaffected).
- [ ] **Step 5: Commit** "MonoGame: music per screen, button, card and duel sounds, stings and YOU'RE UP".

### Task 16: MonoGame Raid moments — the host's room queue and the player's feedback

**Files:**
- Modify:
  - `monogame/Game/RaidWire.cs`: `internal Action<JsonObject>? RoomEvent` invoked for every drained event at the top
    of the `foreach` in `Events`.
  - `monogame/Game/RaidSession.cs`: `internal readonly ConcurrentQueue<SoundNative.HostEvent> RoomSounds = new();`,
    and `wire.RoomEvent = e => RoomSounds.Enqueue(RaidHostSounds.From(e))`.
  - `monogame/Game/RaidTable.cs`: `internal readonly ConcurrentQueue<SoundNative.HostEvent> RoomSounds`. `Poll`
    moves `(game as RaidSession)?.RoomSounds` into it. Not `Messages`.
  - `monogame/Game/DesktopGame.cs`:
    - In `Update`, after `table.Poll()`, drain `table.RoomSounds` → `rrsfx_raid_host` → `sound.Raid`.
    - For a practice `RaidSession` (not under a `RaidTable`), discard `RoomSounds`: the player path plays it.
  - `monogame/Game/RaidFightView.cs` `ReceiveRaidFeedback`:
    - When `session is not RaidTable`, feed `RaidPhoneSounds` (CastResult with `catalog.Element(pending.Card)` →
      `rrsfx_element_from`, interrupts none; Hurt with `slot`; Targeted; Healed with `slot`; ItemAwarded mine; Phase;
      RoomResults; State with `slot`, `Environment.TickCount64`).
    - Play the result.
    - Reset at `Phase.Lobby` and when the session changes.
- Create: `monogame/Game/RaidSounds.cs` (`RaidHostSounds.From(JsonObject)` → `HostEvent` per Task 3's field table;
  `RaidPhoneSounds : IDisposable` with `Feed(Envelope e, uint mySlot, ByteString myPlayerId, Func<uint, int> cardElement, long now)`
  → `RaidCue[]`)
- Modify: `monogame/Game/SoundCheck.cs`

- [ ] **Step 1: Failing check cases:**
  - `hostEventsFromRulesJson`: hand-written JSON objects for `RoomStarted {runStart:true, kind:"boss"}`, `CastLanded`
    fire weakness, `MonsterDied` card, `MonsterAttack` blocked → `RUN_START`+`BOSS_ENTER`, `CAST_HIT fire weak`,
    none, `CAST_BLOCKED`.
  - `phoneFeedVectors`: Task 4's `stateEdgesPlayOnce`, `myCastKillCreditsTheDeath`, `phaseRunStartAndBoss`, built
    from `Envelope`s.
  - `practiceRoomMakesRoomSounds`: a real practice `RaidSession(["mage","warrior","priest","rogue"], null)` with its
    bots, run up to 8 s; `RoomSounds` has a `RoomStarted` with `RunStart` and at least one `CastLanded`.
    `Dispose` then ends it cleanly.
- [ ] **Step 2: Run** `python3 monogame/tools/check.py`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `python3 monogame/tools/check.py --graphics`. Expected: exit 0.
- [ ] **Step 5: Check by log:**
  - Host: `RR_SOUND_LOG=1 build/desktop-check/osx-arm64/game/RuneRaid`, SETTINGS → DESKTOP OPTIONS → HOST A RAID TABLE,
    add bots, start. Stdout shows `sting.run_start`, bot `sfx.hit.*`, `sfx.monster.*`, `sfx.room_cleared`.
  - Player: a second desktop instance with `RR_DESKTOP_DATA=$(mktemp -d)` as a player at that table (or RAID WITH
    BOTS for practice). It shows only its own hero's hits.
  - Save the excerpt in the ledger.
- [ ] **Step 6: Commit** "MonoGame: Raid sounds — the host plays the room, the player its hero".

## Phase G — the other guide-09 gaps

### Task 17: Swift taps click on release, not touch-down

**Files:**
- Modify: `apple/Packages/RRNet/Sources/RRNet/CharacterViews.swift` (delete `tapSound(_:)`, add `enum Tap { static func sound(_ action: @escaping () -> Void) -> () -> Void }`),
  `PixelButton`'s initializer (wraps its action), `MainMenuView.swift` and `TournamentLobbyView.swift` (every
  `Button` styled `MenuPress` / `TourneyPress`: `Button(action: Tap.sound { … })`; find them with
  `grep -n "MenuPress\|TourneyPress" apple/Packages/RRNet/Sources/RRNet/*.swift`)
- Create: `apple/Packages/RRNet/Tests/RRFormatTests/TapSoundTests.swift`. The helper's play hook is injectable: put
  `Tap` in RRFormat with `static var play: (String) -> Void`, set by RRNet to `SoundPlayer.shared.cue`.

- [ ] **Step 1: Failing test** `tapPlaysOnceThenActs`: the wrapped action, when called, plays `ui.tap` once and then
  runs the action; making the wrapper plays nothing. Run
  `swift test --package-path apple/Packages/RRNet --filter RRFormatTests.TapSoundTests`. Expected: FAIL.
- [ ] **Step 2: Implement.** Check `grep -rn "tapSound(" apple/Packages/RRNet/Sources` → no matches. `ConfigPick`
  already plays in its action and stays.
- [ ] **Step 3: Run** the test (Expected: PASS) and build both apps for the iOS simulator (Expected: BUILD SUCCEEDED).
- [ ] **Step 4: Simulator check** with `RR_SOUND_LOG=1`: a press dragged off a menu button logs no `ui.tap`, and a tap
  logs one.
- [ ] **Step 5: Commit** "Swift: button taps click on release, not touch-down".

### Task 18: Android follows other audio live, still without audio focus

**Files:**
- Create: `android/core/src/main/kotlin/com/ditto/runeraid/sound/OtherAudioGate.kt`,
  `android/core/src/test/kotlin/com/ditto/runeraid/sound/OtherAudioGateTest.kt`
- Modify:
  - `android-cocos/app/src/main/java/com/ditto/runeraid/cocos/MainActivity.java`: in `onResume`, register an
    `AudioManager.AudioPlaybackCallback`; unregister in `onPause`. Each callback counts the active configurations
    whose `getAudioAttributes().getUsage()` is `USAGE_MEDIA` or `USAGE_GAME`, then calls
    `gate.observe(count, nativeSoundLiveVoices(), SystemClock.elapsedRealtime())`, and forwards the gate's changes to
    `CocosSound.otherAudio`. Keep `reportOtherAudio()` for launch and resume. Never call
    `setEnableAudioFocusGain(true)`.
  - `SoundPlayer.cpp` (+ native `nativeSoundLiveVoices()`: one-shot and music voices whose `AudioEngine::getState` is
    PLAYING).

**Interfaces:**
- Produces (Kotlin): `class OtherAudioGate(private val holdMs: Long = 1000) { fun observe(activeMedia: Int, ownVoices: Int, nowMs: Long): Boolean? }`.
  It returns the new "other audio playing" value only when it changes after being stable for `holdMs`; otherwise it
  returns null. Other audio means `activeMedia > ownVoices`.

- [ ] **Step 1: Failing tests:**
  - `ownVoicesAreNotOtherAudio`: (2, 2) → never true.
  - `otherAudioAfterHold`: (3, 2) at t=0 → null; t=999 → null; t=1000 → true.
  - `flickerIsIgnored`: (3, 2) at 0, (2, 2) at 500, (3, 2) at 900 → null until 1900.
  - `stopsAfterHold` → false.

  Run `./gradlew :android:core:test --tests '*OtherAudioGateTest*'`. Expected: FAIL.
- [ ] **Step 2: Implement.**
- [ ] **Step 3: Run** the test (Expected: PASS), then `./gradlew :android-cocos:app:assembleKotlinDittoDebug`
  (Expected: BUILD SUCCESSFUL).
- [ ] **Step 4: Pixel 10a check** with `--ez soundLog true`. Open the game with nothing else playing → menu music
  plays. Start a podcast from the notification shade while the game is in front → within ~1–2 s the log shows the
  music fading out, and effects still start. Stop the podcast → the music comes back. Also log the callback's counts
  once (`Log.i("RRSound", "other audio: media=… own=…")`) to confirm the game's own voices appear in the count. If
  they never appear, `ownVoices` stays correct (0 vs 0), but write that down in the ledger.
- [ ] **Step 5: Commit** "Android: follow other audio live (playback callback), still no audio focus".

## Phase H — fresh-clone .NET

### Task 19: `monogame/tools` installs or links the pinned .NET SDK

**Files:**
- Modify: `monogame/tools/build.py`:
  - `DOTNET_VERSION = "11.0.101"`, `DOTNET_DIR = BUILD / f"dotnet-{DOTNET_VERSION}"`.
  - `def ensure_dotnet(runner=subprocess, fetch=urllib.request.urlopen) -> Path`.
  - Every `run("dotnet", …)` becomes `run(ensure_dotnet(), …)`.
  - The environment sets `DOTNET_ROOT` to the SDK root and `DOTNET_CLI_TELEMETRY_OPTOUT=1`.
- Modify: `monogame/tools/check.py` (uses it, and runs the tool tests first:
  `subprocess.run([sys.executable, "-m", "unittest", "discover", "-s", str(ROOT / "monogame/tools"), "-p", "test_*.py"], check=True)`)
- Create: `monogame/tools/test_dotnet.py` (`unittest`, no network: fakes for the runner and the download)

**Interfaces:**
- `ensure_dotnet()` order:
  1. If `DOTNET_DIR/dotnet --version` prints `11.0.101`, return it.
  2. If a known root (`~/.dotnet`, `/usr/local/share/dotnet`, `/usr/share/dotnet`, `%ProgramFiles%\dotnet`, or the
     `dotnet` on PATH's real directory) has `sdk/11.0.101/`, symlink `DOTNET_DIR` → that root (Windows: a directory
     junction via `mklink /J`) and return `DOTNET_DIR/dotnet`.
  3. Otherwise download `https://dot.net/v1/dotnet-install.sh` (or `dotnet-install.ps1`) to `BUILD/` with a generic
     `User-Agent`, run it with `--version 11.0.101 --install-dir DOTNET_DIR --no-path`, check `--version`, and return.
  4. A failure says exactly which step failed.

- [ ] **Step 1: Failing tests** (`test_dotnet.py`): `usesTheLocalSdk`, `linksAHostSdkThatHasTheVersion`,
  `installsWhenNoneHasIt` (the fake download writes a script; the fake runner records
  `--version 11.0.101 --install-dir …/build/dotnet-11.0.101`), `refusesAWrongVersionAfterInstall`. Run
  `python3 -m unittest discover -s monogame/tools -p 'test_*.py'`. Expected: FAIL (`ensure_dotnet` missing).
- [ ] **Step 2: Implement.**
- [ ] **Step 3: Run** the unit tests (Expected: OK). Then prove a clean checkout works:
  `git worktree add /private/tmp/claude-501/s/603697566105/scratchpad/fresh HEAD` (a scratch worktree, no
  `build/dotnet-*`), run `python3 monogame/tools/check.py` there, and expect exit 0 after it links or installs the
  SDK. Then run `git worktree remove /private/tmp/claude-501/s/603697566105/scratchpad/fresh`.
- [ ] **Step 4: Commit** "MonoGame tools: install or link the pinned .NET SDK on a fresh clone".

## Phase I — docs

### Task 20: the docs and skills

**Files:**
- Modify:
  - `docs/guide/11-sound.md`:
    - Remove "Raid combat sounds are not wired".
    - Add "Raid moments": the rules events, the host and phone tables from Decisions, the prime gate, kill credit and
      DOOR_CHOSEN not wired.
    - Add "The MonoGame player": the build, the Ogg content, NVorbis, voices, headless mode, `--check-sound`,
      `RR_SOUND*`.
    - Update "The cues" table with a MonoGame column (OWN_CAST note, decision 3).
    - Add the shared C++ rules: `Rules.h`, `Raid.h`, the JNI in `librrrules`.
    - Tests list.
  - `docs/guide/09-known-gaps.md` "Game sound":
    - Delete the fixed items (Raid not wired, the Android resume-only check, the double click, silent bot casts,
      touch-down taps).
    - Keep per-cue gain tuning.
    - Add "desktop doesn't detect other apps' audio" and "DOOR_CHOSEN waits for doors".
  - `docs/guide/05-game-rules.md` (the event list at line ~323, plus the three new events and their order).
  - `docs/guide/06-game-flow-and-screens.md` (the Sound section: MonoGame; the YOU'RE UP line ~310: the sting when
    audible).
  - `docs/guide/03-networking.md` (~328 call alert: the sting).
  - `docs/guide/01-repo-and-build.md` (the .NET bootstrap).
  - `monogame/README.md` (sound, `--check-sound`, the SDK bootstrap; drop "install the .NET 11.0.101 SDK" as a
    prerequisite).
  - `cpp/README.md` (`sfx/`: detector, rules, JNI, `RRSFX_SHARED`).
  - `AGENTS.md`:
    - The `cpp/sfx` bullet: MonoGame's player, the Raid detector and rules, "Raid combat sounds are plan 4" removed.
    - The switches row: MonoGame reads `RR_SOUND*`.
    - The Commands row for MonoGame checks if one exists.
  - `.agents/skills/rune-raid-overview/SKILL.md`, `rune-raid-build-and-test/SKILL.md` (`--check-sound`, the SDK
    bootstrap, the log), `rune-raid-game-rules/SKILL.md` (the new events), `docs/STATUS.md` (game sound complete
    apart from the tuning).
- [ ] **Step 1:** Write them. Check that every command and switch quoted runs as written:
  `grep -rn "check-sound\|RR_SOUND\|dotnet-install" docs AGENTS.md .agents monogame/README.md`, then run each quoted
  command once.
- [ ] **Step 2: Commit** "Document Raid sounds everywhere and MonoGame sound".

## Phase J — full verification

### Task 21: the full check, hardware and the listening pass

- [ ] **Step 1:** Run `tools/build-all.sh`. Expected: **16 × PASS**, `ALL BUILDS PASSED`. Then
  `./gradlew :android:core:simulate` and `./gradlew :android:core:simulateArena`. Expected: the gates pass and the
  reports are unchanged apart from dates. The new events don't change balance; if a report changes, stop and
  investigate.
- [ ] **Step 2:** Run `uv run tools/audio/gen_catalog.py --check` and `uv run tools/audio/install_audio.py --check`.
  Expected: clean (nothing regenerated). `git status` shows no change under `cpp/sfx/src/CatalogData.inc`, RRNet
  `Resources/Sound` or `android/player-resources/assets/sound`.
- [ ] **Step 3: Perf.** Run `tools/perf` on the Galaxy Z Fold5 in both Game Modes (its README recipe) during a Raid fight
  with sound on. Expected: within the previous gate. Check the iPhone 14 duel frame rate (guide 09). Expected: 60 fps
  held.
- [ ] **Step 4: Physical devices** (for the human, with logs on). Install the final builds on the iPad host, iPhone 14,
  Galaxy Z Fold5 and Pixel 10a. Then:
  - One Raid run against the iPad host, with at least one human or bot phone per platform and one host bot. The host
    plays the room, including bot casts and monster moments. Each phone plays its own hero's moments: no RUN_START
    after a mid-run relaunch, one death per kill.
  - One Arena duel per platform.
  - Your own music keeps playing on the iPhone and the Pixel. On the Pixel, a podcast started mid-game silences the
    game's music within ~1–2 s.
  - Swift: a press dragged off a button doesn't click.
- [ ] **Step 5: Mac MonoGame listening pass** (for the human). Run
  `python3 monogame/tools/build.py` then the app:
  - menu → settings SOUND (ON/OFF, each slider);
  - HOST A RAID TABLE with bots (wing music, room sounds, the stings);
  - a 1V1 DUEL (arena music, hits, the victory or defeat sting);
  - a tournament booth (lobby, match, champion music);
  - a YOU'RE UP call.

  Listen for lag, clicks, loop seams, a crossfade that drops out, and loudness per cue.
- [ ] **Step 6: Leave devices ready:** the iPad host launched with only `RR_HOST_CODE=LABX`; no test switches, bot
  mode or test heroes left on any device.
- [ ] **Step 7: Report.** List what ran where. Anything seen only in a simulator or headless is "not verified on
  hardware". Per-cue gain tuning by ear stays a manual step for the human: edit `gainDb` in `audio/<set>/<set>.json`,
  then `install_audio.py` (it regenerates the catalog from approved files only).

## After this plan

Every Raid moment except DOOR_CHOSEN plays on every app. Doors in the rules would add a `DoorChosen` rules event, a
host row and a phone `PhaseChange` DOORS edge. Per-cue gains are the human's listening pass.
