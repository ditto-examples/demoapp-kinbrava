# Game Sound 3: the players and the SOUND settings — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Every device plays the approved sounds: music per screen and per Raid wing, the duel's hit effects, card
and button sounds, the result and YOU'RE UP stings, with Master / Music / Effects / SOUND ON-OFF settings and launch
switches, on the Apple host and player and the Cocos Android player. Raid combat sounds (`RaidCue` sources and the
run-start sting) are Plan 4.

**Architecture:** One more piece of shared C++, `rrsfx::Director`, makes every playback decision: which voice starts,
at what gain, every fade step, ducking, sound off, other audio playing. It hands out plain commands (start / gain /
stop / stop all) that the two thin players carry out: `SoundPlayer` (RRNet, AVAudioEngine) and `SoundPlayer.cpp` (Cocos,
cocos2d-x `AudioEngine`). The screens only say what happened (a context, an effect event, a cue id); the settings are
twins in RRFormat and `android/core`, as `EffectsChoice` is.

**Tech Stack:** C++17 + ctest (`cpp/sfx`), C99 header, Swift 6 tools / Swift 5 mode (RRFormat, RRNet, AVFoundation),
Kotlin (android/core, android-cocos), cocos2d-x v4 `AudioEngine` (OpenSL ES, Ogg via tremolo; already built and linked).

**Spec:** `docs/superpowers/specs/2026-12-07-game-sound-design.md` (sections 2, 3, Testing, Anti-goals). Plans 1–2 are
done (`a4ad370`; `df550ff`..`53c61b9` on `game-sound`): `cpp/sfx` (`include/rrsfx.h`), the 51 installed sounds
(`RRNet/Resources/Sound/<cue>.m4a|.caf`, `android/player-resources/assets/sound/<cue>.ogg`), `rrfx_map`.

## Global Constraints

- Shared logic goes in `cpp/`; Swift reaches it only through the C header; **no Swift C++ interop** (AGENTS.md).
- Never take over the phone's audio: iOS `AVAudioSession` category **`.ambient`** (mixes, obeys the silent switch);
  Android takes **no audio focus** (Cocos `gainAudioFocus` stays `false`: never call `setEnableAudioFocusGain(true)`).
  While other audio plays the game's **music** is silenced; effects keep playing.
- No sound may lag its hit or cost frame rate: the duel's per-frame tick allocates nothing new; decoding happens at
  start (effects) or off the hit path (music). The iPhone 60 fps duel and the Fold5 perf gate must not regress.
- Settings (spec 3): Master, Music, Effects **0–100, step 10**, SOUND **ON/OFF**, per device, saved, applied live.
  Defaults *(planner's call)*: ON, Master **80**, Music **60**, Effects **80**.
- Switches, never saved: `RR_SOUND=off|on`, `RR_MUSIC=<0-100>`, `RR_SFX=<0-100>` (Apple env, host and player);
  Android `--es sound off|on`, `--ei music <0-100>`, `--ei sfx <0-100>`. Bad values are logged and ignored.
- Reduced motion / the effects level never silences sound.
- No stream message or protocol change. Never edit generated code (`CatalogData.inc`, protobuf output).
- Commit only as the commit steps say; never push; never commit secrets.

## Decisions this plan makes (the spec left them to the builder)

- **The Director is shared C++**, so the fade curve, ducking and "sound off" behave the same on both platforms and are
  tested once. Players keep no rules.
- **Music runs only while audible:** when its gain reaches 0 (SOUND OFF, Master or Music at 0, other audio playing) the
  track fades out over `kCrossfadeMs` and stops; it restarts from the top when it becomes audible again.
- **Ducking:** a sting ramps music down by `kStingDuckDb` (−12 dB) over `kDuckRampMs = 200`, holds for the sting's
  `duration_ms`, and ramps back over 200 ms. Fades are linear in amplitude, stepped by `tick` (players tick at ~30 Hz).
- **Slider changes** apply to live music at once (one gain command, no fade).
- **Apple music loops** by scheduling the `AVAudioFile` back to back (two segments queued, one more on each
  `.dataConsumed`), not as one decoded buffer (a 2-minute stereo float buffer is ~42 MB). Effects, UI and stings are
  decoded once at start into the main mixer's format.
- **Android "other audio":** checked with `AudioManager.isMusicActive()` at launch and in `MainActivity.onResume`
  before Cocos resumes its own players, so only other apps count. A podcast started while the game is in front is not
  noticed until the next resume (guide 09 known gap).
- **Which screen plays which music:**

  | Device | Showing | Context |
  |---|---|---|
  | Phone | main menu, hero, settings' owner page, codes, leaderboards, Raid join panel, Raid lobby, Raid results | MENU |
  | Phone | Raid fight (a room is running) | RAID_WING(the room's wing id) |
  | Phone | Arena (lobby, waiting, countdown, duel, result) | ARENA |
  | Phone | Tournament page (lobby, ladder, result card) | TOURNEY_LOBBY |
  | Phone | my tournament match counting down or live, or watching one | TOURNEY_MATCH |
  | Host | Raid lobby, Raid results | MENU |
  | Host | a Raid room running | RAID_WING(the room's wing id) |
  | Host | tournament registration, bracket | TOURNEY_LOBBY |
  | Host | booth match (`HostDuelView`) | TOURNEY_MATCH |
  | Host | champion (done view) | CHAMPION |

  The SETTINGS page over another page keeps that page's music.
- **UI cues:** `ui.tap` on every button press (Swift `PixelButton`, `ConfigPick`, the Main menu's `MenuPress`, the
  tournament's `TourneyPress` buttons; Cocos every `pick` action), `ui.back` for back (header chevron, Android system
  back, the action `back`). `ui.join` when this phone takes a seat at a Raid table (the edge into connected).
  `ui.ready` when a duel's countdown starts (Arena and tournament match, not when watching).
- **Card cues** (duel and Raid battle, both platforms): `ui.card.pickup` on touch-down on a card, `ui.card.drag` once
  when the drag starts (the existing 8 pt / 8 dp threshold), `ui.card.cast` when a card is cast (drop or tap cast),
  `ui.card.return` when a dragged card springs back uncast, `ui.card.draw` for each card that enters the hand — not for
  the first hand after a reset or a new match.
- **Stings:** Arena: the first result of a match: WIN → `sting.victory`, LOSE → `sting.defeat`, DRAW → none (a later
  confirmation that changes the result plays nothing). Tournament phone: once per match id, won → `sting.victory`,
  lost → `sting.defeat` (a booth correction plays nothing). YOU'RE UP: `sting.youre_up` replaces the system sound when
  SOUND is ON; with SOUND OFF the old system sound still plays (a call must be heard at a booth). The vibration stays.
- **A command log** for tests and lab checks without listening: `RR_SOUND_LOG=1` (Apple) / `--ez soundLog true`
  (Android) logs every command as `SOUND start v3 sfx.hit.fire g=0.41` (`os_log` category `sound`, logcat tag
  `RRSound`).

## Review Focus

- A burst after a reset (the first fx list, a 2v2 flurry): the first list primes and plays nothing; later bursts never
  exceed the limiter (Task 4 test `primedListPlaysNoSound`; Task 1 test `effectsPassTheLimiter`).
- A slider dragged to 0 and back, SOUND OFF and ON, other audio starting and stopping, mid-crossfade: music always ends
  at the right gain or stopped, never two tracks left playing (Task 1 tests `offDuringCrossfadeStopsBoth`,
  `musicRestartsWhenAudibleAgain`).
- The app sent to the background and back, an iOS interruption (a call) or an audio-route change: music comes back on
  the right track, nothing duplicated (Task 1 `resumeRestartsTheCurrentTrackOnce`; Task 5 lifecycle step).
- A command for a cue whose file is missing or fails to decode: no crash, a log line, the rest keeps playing (Task 5
  test `missingFileIsSkipped`).
- Settings saved by an older build (no sound fields) or a corrupt value: the defaults load, nothing crashes (Task 3
  tests `oldSettingsLoadSoundDefaults` on both platforms).

---

### Task 1: `rrsfx::Director` — every playback decision, as commands

**Files:**
- Create: `cpp/sfx/rrsfx/Director.h`, `cpp/sfx/src/Director.cpp`, `cpp/sfx/tests/DirectorTests.cpp`
- Modify: `cpp/sfx/CMakeLists.txt` (add the source and the test file)

**Interfaces:**
- Consumes: `catalog()`, `cueAt`, `cueIndex`, `mapFx`, `musicFor`, `Limiter`, `linearGain`, `categoryPctFor`,
  `kCrossfadeMs`, `kStingDuckDb` (`rrsfx/Sfx.h`).
- Produces:
  ```cpp
  namespace rrsfx {
  constexpr int kDuckRampMs = 200;
  struct Settings { int masterPct = 80, musicPct = 60, effectsPct = 80; bool soundOn = true; };
  enum class Op { Start, Gain, Stop, StopAll };
  struct Command { Op op; int voice = -1; int cue = -1; float gain = 0; bool loop = false; };
  class Director {
  public:
    void setSettings(const Settings&, int64_t nowMs);
    void setOtherAudio(bool playing, int64_t nowMs);
    void setMusic(MusicContext, const std::string& wing, int64_t nowMs);
    void playFx(const FxEvent&, int64_t nowMs);
    void playCue(int cue, int64_t nowMs);   // Ui, Effect and Sting cues; a Music cue or a bad index does nothing
    void tick(int64_t nowMs);               // fade and duck steps, stops after fade-outs, unducking
    void resume(int64_t nowMs);             // the player lost every voice: start the current track again (fade in)
    bool busy() const;                      // a fade or duck is in progress (players tick only while busy)
    std::vector<Command> drain();           // every command since the last drain, in order
  };
  }
  ```
  Voice ids start at 1 and only grow. A Start for a one-shot carries its final gain; music Starts at gain 0, loop true.

- [ ] **Step 1: Write the failing tests** in `DirectorTests.cpp` (the `cpp/sfx` harness, registered as the other
  test files are). Gains are compared with `linearGain` from the same settings; `T(c)` below is the music target
  `linearGain(m, music, cueAt(c).gainDb)`.
  - `firstMusicStartsLoopedAndFadesIn`: `setMusic(Menu,"",0)` → one Start {cue `music.menu`, gain 0, loop}; `tick(750)`
    → Gain ≈ T/2 (±0.02); `tick(1500)` → Gain = T; then `busy()` false.
  - `sameTrackChangesNothing`: Menu twice → second drain empty; `RaidWing "crypt"` twice → second empty.
  - `newTrackCrossfades`: Menu settled, `setMusic(Arena,"",2000)` → Start new (gain 0); `tick(2750)` → new ≈ T/2, old ≈
    T/2; `tick(3500)` → new = T, then Stop old.
  - `effectsPassTheLimiter`: `playFx({Hit, Fire})` → Start {`sfx.hit.fire`, gain = `linearGain(80, 80, cueDb+playDb)`,
    loop false}; four more at the same ms → none (40 ms gap); seven different cues within 1 ms → 6 Starts.
  - `stingDucksMusicThenRestores`: music at T, `playCue(sting.victory, t)` → Start sting; `tick(t+200)` → music Gain =
    T × 10^(−12/20); `tick(t+dur)` → still ducked; `tick(t+dur+100)` → halfway back; `tick(t+dur+200)` → T.
  - `soundOffStopsAllAndDropsCues`: `setSettings(on=false)` → StopAll; `playFx`, `playCue` → nothing;
    `setMusic(Arena)` while off → nothing; `setSettings(on=true)` → Start `music.arena` fading in.
  - `offDuringCrossfadeStopsBoth`: mid-crossfade, SOUND OFF → StopAll; later ticks emit nothing.
  - `musicRestartsWhenAudibleAgain`: Music slider 0 → music fades to 0 then Stop; slider 50 → a new Start (new voice).
  - `otherAudioSilencesMusicOnly`: `setOtherAudio(true)` → music fades out and stops; `playFx` still Starts;
    `setOtherAudio(false)` → music Starts again.
  - `sliderChangeRegainsLiveMusicAtOnce`: settled music, Music 60 → 30 → one Gain with the new T, no fade.
  - `resumeRestartsTheCurrentTrackOnce`: `resume` → exactly one Start of the current track; a second `resume` in the
    same ms → none extra; no music context yet → nothing.
  - `badCuesPlayNothing`: `playCue(-1)`, `playCue(count)`, `playCue(music.menu)` → nothing.

- [ ] **Step 2: Run** `cmake --build build/cpp-sfx && ctest --test-dir build/cpp-sfx` — Expected: build FAIL
  (`Director.h` missing).
- [ ] **Step 3: Implement** `Director` in `Director.h` / `Director.cpp`: a list of at most two music voices
  {voice, cue, from, to, startMs, endMs, stopAtEnd}, the duck state, an owned `Limiter`, the pending command vector.
  Music target = `linearGain(master, music, cueDb) × duck`, 0 when off / other audio. No allocation in `tick` beyond
  appending to the command vector (reserve 16 in the constructor).
- [ ] **Step 4: Run** the same command — Expected: all `rrsfx_tests` PASS (37 old + 12 new).
- [ ] **Step 5: Commit** "cpp/sfx: Director turns events into player commands".

### Task 2: the Director in the C header and in Swift (`SoundDirector`, RRFormat)

**Files:**
- Modify: `cpp/sfx/include/rrsfx.h`, `cpp/sfx/src/CApi.cpp`, `cpp/sfx/tests/CApiTests.c`,
  `apple/Packages/RRNet/Package.swift` (RRFormat depends on `RRSfx`)
- Create: `apple/Packages/RRNet/Sources/RRFormat/SoundDirector.swift`,
  `apple/Packages/RRNet/Tests/RRFormatTests/SoundDirectorTests.swift`

**Interfaces:**
- Produces (C): `RRSFX_OP_START = 0, RRSFX_OP_GAIN = 1, RRSFX_OP_STOP = 2, RRSFX_OP_STOP_ALL = 3` (static_asserted
  against `Op`), `RRSFX_DUCK_RAMP_MS = 200`;
  `typedef struct rrsfx_command { int32_t op, voice, cue; float gain; bool loop; } rrsfx_command;`
  `rrsfx_director* rrsfx_director_new(void); void rrsfx_director_free(rrsfx_director*);`
  `void rrsfx_director_settings(d, int32_t master, int32_t music, int32_t effects, bool on, int64_t now_ms);`
  `void rrsfx_director_other_audio(d, bool playing, int64_t now_ms);`
  `void rrsfx_director_music(d, int32_t context, const char* wing, int64_t now_ms);`
  `void rrsfx_director_fx(d, int32_t kind, int32_t element, bool weakness, bool pop_only, int64_t now_ms);`
  `void rrsfx_director_cue(d, int32_t cue, int64_t now_ms); void rrsfx_director_tick(d, int64_t now_ms);`
  `void rrsfx_director_resume(d, int64_t now_ms); bool rrsfx_director_busy(const rrsfx_director*);`
  `int32_t rrsfx_director_drain(d, rrsfx_command* out, int32_t cap);` — copies up to `cap`, removes what it copied,
  returns the number copied; the rest waits for the next call. Every function is a no-op for NULL.
- Produces (Swift, RRFormat): `public struct SoundSettings` (Task 3), and
  ```swift
  public struct SoundCommand: Equatable, Sendable { public enum Op { case start, gain, stop, stopAll }
      public let op: Op; public let voice: Int; public let cueID: String?; public let gain: Float; public let loop: Bool }
  public struct MusicChoice: Equatable, Sendable { public let context: Int32; public let wing: String?
      public static let menu, arena, tourneyLobby, tourneyMatch, champion: MusicChoice
      public static func raid(_ wing: String) -> MusicChoice }
  public final class SoundDirector {           // not thread-safe: one per player, main actor in RRNet
      public init(); public func settings(_ s: SoundSettings, now: Int64); public func otherAudio(_ on: Bool, now: Int64)
      public func music(_ c: MusicChoice, now: Int64); public func fx(kind: Int32, element: Int32, weakness: Bool,
          popOnly: Bool, now: Int64); public func cue(_ id: String, now: Int64); public func tick(now: Int64)
      public func resume(now: Int64); public var busy: Bool { get }; public func drain() -> [SoundCommand]
      public static var cueIDs: [String] { get }   // every catalog id, index order
  }
  ```
  `cue(_:)` with an unknown id does nothing.

- [ ] **Step 1: Write the failing tests.** C (`CApiTests.c`): `rrsfx_c_director_null_is_safe` (every call with NULL,
  `drain` returns 0), `rrsfx_c_director_drains_in_pieces` (`music(MENU)` then a 1-slot drain returns 1 Start of
  `music.menu`, the next returns 0). Swift (`SoundDirectorTests`): `menuThenArenaCrossfades` (Start, Start, then after
  `tick(now: 1500)` a `.stop` of the first voice), `unknownCueDoesNothing`, `cueIDsAreTheCatalog` (51 ids, first and
  last equal `rrsfx_cue_at`), `musicChoiceRaidKeepsWing`.
- [ ] **Step 2: Run** `ctest --test-dir build/cpp-sfx` and `swift test --package-path apple/Packages/RRNet --filter
  RRFormatTests.SoundDirectorTests` — Expected: both FAIL to build.
- [ ] **Step 3: Implement** the C functions (copy-in / copy-out over `Director`) and `SoundDirector` (owns the
  `OpaquePointer`, frees it in `deinit`; `drain` loops 16 at a time until 0).
- [ ] **Step 4: Run** both — Expected: PASS; `swift test --package-path apple/Packages/RRNet --filter RRFormatTests`
  all PASS.
- [ ] **Step 5: Commit** "rrsfx: Director in the C header; SoundDirector for Swift".

### Task 3: SOUND settings and switches, Swift and Kotlin twins

**Files:**
- Modify: `apple/Packages/RRNet/Sources/RRFormat/DeviceSettings.swift`, `…/Tests/RRFormatTests/DeviceSettingsTests.swift`,
  `android/core/src/main/kotlin/com/ditto/runeraid/net/DeviceSettings.kt`,
  `android/core/src/test/kotlin/com/ditto/runeraid/net/DeviceSettingsTest.kt`
- Create: `apple/Packages/RRNet/Sources/RRFormat/SoundSettings.swift`,
  `android/core/src/main/kotlin/com/ditto/runeraid/net/SoundSettings.kt`

**Interfaces:**
- Produces (both, same names and values):
  `SoundSettings(on: Bool = true, master: Int = 80, music: Int = 60, effects: Int = 80)` with
  `stepped(_ slider: SoundSlider, by delta: Int) -> SoundSettings` (±10, clamped 0…100), `SoundSlider { master, music,
  effects }`, and the launch parse `withSwitches(sound: String?, music: String?, sfx: String?, log: (String) -> Void)
  -> SoundSettings` (Kotlin: `music: Int?, sfx: Int?`, from `--ei`; out of range logged and ignored) (`on`/`off` any case; integers 0…100; anything else logged as `sound switch ignored: RR_MUSIC=abc`
  and ignored). Words `SoundText`: `section = "SOUND"`, `on = "ON"`, `off = "OFF"`, `master = "MASTER"`,
  `music = "MUSIC"`, `effects = "EFFECTS"`, `footer = "Plays along with your own music and follows the device volume."`,
  `row(name, pct) = "\(name) · \(pct)%"`.
  Swift: `HostSettings.sound` / `PhoneSettings.sound` (decoded with a fallback to `SoundSettings()`), switches in both
  `applyLaunchSwitches` (`RR_SOUND`, `RR_MUSIC`, `RR_SFX`). Kotlin: `PhoneSettings.sound`, keys `soundOn`, `soundMaster`,
  `soundMusic`, `soundEffects` (missing or unparsable = default), `PhoneSettingsStore.setSound(SoundSettings)` with
  `setEffects`' save rule.

- [ ] **Step 1: Write the failing tests**, the same vectors on both platforms:
  `soundDefaultsAreOn80_60_80`; `stepsAreTensClamped` (master 80 +10 → 90, +10 → 100, +10 → 100; music 0 −10 → 0);
  `switchesWinWithoutBeingSaved` (`sound=OFF music=0 sfx=30` → off, 0, 30; saved unchanged);
  `badSwitchesAreLoggedAndIgnored` (`music=150`, `sfx=abc`, `sound=loud` → unchanged, three log lines);
  `oldSettingsLoadSoundDefaults` (Swift: decode `{"effects":"full"}`; Kotlin: a store with only `effects` and one with
  `soundMaster=abc`); `soundTextWords` (every word above, exact).
- [ ] **Step 2: Run** `swift test --package-path apple/Packages/RRNet --filter RRFormatTests.DeviceSettingsTests` and
  `./gradlew :android:core:test --tests '*DeviceSettingsTest*'` — Expected: FAIL (types missing).
- [ ] **Step 3: Implement** both twins.
- [ ] **Step 4: Run** both — Expected: PASS.
- [ ] **Step 5: Commit** "SOUND settings and RR_SOUND / RR_MUSIC / RR_SFX switches (Swift and Kotlin)".

### Task 4: the Swift rules: music per screen, result stings, effect sounds from `FxEngine`

**Files:**
- Create: `apple/Packages/RRNet/Sources/RRFormat/SoundRules.swift`,
  `apple/Packages/RRNet/Tests/RRFormatTests/SoundRulesTests.swift`,
  `android/core/src/main/kotlin/com/ditto/runeraid/net/TourneyResultSting.kt`,
  `android/core/src/test/kotlin/com/ditto/runeraid/net/TourneyResultStingTest.kt`
- Modify: `apple/Packages/RRNet/Sources/RRFormat/FxEngine.swift`, `…/Tests/RRFormatTests/FxEngineTests.swift`

**Interfaces:**
- Produces (Swift):
  `MusicRule.player(screen: MainMenu.Screen, raidFighting: Bool, wing: String, tourneyMatch: Bool) -> MusicChoice`,
  `MusicRule.host(tournamentMode: Bool, booth: BoothMusic, raidRunning: Bool, wing: String?) -> MusicChoice` with
  `enum BoothMusic { case lobby, match, champion }` (the table in Decisions);
  `ArenaSting.cue(_ outcome: ArenaOutcome) -> String?`;
  `struct TourneyResultSting { mutating func next(matchID: String, won: Bool) -> String? }` (once per match id);
  `FxEngine.soundSink: ((rrfx_event) -> Void)?` — called once per event of each **admitted** input
  (`rrfx_map` on the input `push(_ list:)` admits; nothing for the priming list or a re-pushed seq).
- Produces (Kotlin, `android/core`): `class TourneyResultSting { fun next(matchId: String, won: Boolean): String? }`,
  same vectors.

- [ ] **Step 1: Write the failing tests.** `SoundRulesTests`: one case per row of the Decisions table
  (`playerRaidFightPlaysTheWing`: raid, fighting, "crypt" → `.raid("crypt")`; raid not fighting → `.menu`; arena →
  `.arena`; tournament → `.tourneyLobby`, with `tourneyMatch` → `.tourneyMatch`; host rows likewise);
  `arenaStings` (win → `sting.victory`, lose → `sting.defeat`, draw → nil);
  `tourneyStingOncePerMatch` (`r1m0` won → victory; `r1m0` lost → nil; `r1m1` lost → defeat) — the same vector in
  `TourneyResultStingTest`. `FxEngineTests`: `primedListPlaysNoSound` (first list of 3 hits → sink not called),
  `newInputPlaysItsEvents` (next list adds one fire hit → sink gets kind `RRFX_KIND_HIT`, element fire, once; pushing
  the same list again → nothing).
- [ ] **Step 2: Run** `swift test --package-path apple/Packages/RRNet --filter 'RRFormatTests.(SoundRulesTests|FxEngineTests)'`
  and `./gradlew :android:core:test --tests '*TourneyResultStingTest*'` — Expected: FAIL.
- [ ] **Step 3: Implement.** The sink call goes right after the admitted `push(input)` in `push(_ list:)`, with a
  fixed 4-slot `rrfx_event` buffer held by the engine (no per-hit allocation).
- [ ] **Step 4: Run** both — Expected: PASS, and every other `RRFormatTests` still passes.
- [ ] **Step 5: Commit** "Sound rules: music per screen, result stings, effect sounds from FxEngine".

### Task 5: the Apple `SoundPlayer` (RRNet, AVAudioEngine)

**Files:**
- Create: `apple/Packages/RRNet/Sources/RRNet/Sound/SoundPlayer.swift`,
  `apple/Packages/RRNetViewTests/Tests/RRNetViewTests/SoundPlayerTests.swift`
- Modify: `apple/Packages/RRNet/Package.swift` (RRNet gets RRSfx through RRFormat; nothing else unless the build says
  so)

**Interfaces:**
- Consumes: `SoundDirector`, `SoundCommand`, `MusicChoice`, `SoundSettings` (Tasks 2–3).
- Produces:
  ```swift
  @MainActor public final class SoundPlayer {
      public static let shared: SoundPlayer          // the apps' player; started by start()
      public init(offline: Bool = false)             // offline: manual rendering, for tests
      public func start()                            // session (iOS .ambient), load effects, start the engine
      public func apply(_ s: SoundSettings); public func music(_ c: MusicChoice)
      public func fx(_ e: rrfx_event); public func cue(_ id: String)
      public static func url(forCue id: String) -> URL?   // Bundle.module, Sound/<id>.m4a or .caf
      public var log: Bool                           // RR_SOUND_LOG=1
  }
  ```
- Carrying out commands: 6 one-shot `AVAudioPlayerNode`s (voice → node; when all are busy the oldest is stopped and
  reused) and 2 music nodes; Gain → `node.volume`; Stop → `node.stop()`; StopAll → every node. Music: `AVAudioFile`
  scheduled twice, one more on each `.dataConsumed` completion, ignored once the voice has changed. Effects, UI and
  stings: decoded at `start()` with `AVAudioConverter` into `engine.mainMixerNode.outputFormat(forBus: 0)`. A 30 Hz
  `Timer` calls `tick` only while `busy`. Clock: `ProcessInfo.processInfo.systemUptime` in ms.
- iOS lifecycle: `secondaryAudioShouldBeSilencedHint` at start and `silenceSecondaryAudioHintNotification` →
  `otherAudio`; `AVAudioEngineConfigurationChange`, `interruptionNotification` (ended), and `willEnterForeground` →
  restart the engine if stopped, then `resume`; `didEnterBackground` → pause the engine. macOS: no session.

- [ ] **Step 1: Write the failing tests** (`SoundPlayerTests`, run by `tools/rrnet-view-tests.sh --filter
  SoundPlayerTests`): `everyCueHasAFile` (every `SoundDirector.cueIDs` has `url(forCue:)`; music and stings `.m4a`,
  the rest `.caf`); `musicFilesShareOneFormatAndLength` (every music file's `processingFormat` equals the first's; its
  `length / sampleRate` is within 50 ms of the catalog `duration_ms` — this pins AAC priming handling, the loop seam);
  `anEffectRendersSound` (offline player, `apply(SoundSettings())`, `fx` a fire hit, render 200 ms → RMS > 0.001);
  `soundOffRendersSilence` (same with `on: false` → RMS == 0); `missingFileIsSkipped` (`cue("ui.nope")` and a Start for
  a cue whose URL is nil in a test hook → no crash, later `fx` still renders).
- [ ] **Step 2: Run** `tools/rrnet-view-tests.sh --filter SoundPlayerTests` — Expected: build FAIL.
- [ ] **Step 3: Implement** `SoundPlayer`.
- [ ] **Step 4: Run** it again — Expected: PASS; then the whole `tools/rrnet-view-tests.sh` PASS.
- [ ] **Step 5: Commit** "Apple SoundPlayer: AVAudioEngine player for the sound Director".

### Task 6: Apple wiring: settings, music, effects, cards, buttons, stings

**Files:**
- Modify: `SystemConfigView.swift` (a `SoundSection` after `GraphicsSection` in `PlayerConfigSheet` and
  `HostConfigSheet`), `TableClient.swift` and `TableHost.swift` (apply `settings.effective.sound` where
  `GraphicsSetting.choice` is set; a `setSound` beside `setEffects`; `ui.join` on the edge into `connected`),
  `apple/RuneRaidHost/RuneRaidHostApp.swift`, `apple/RuneRaidPlayer/RuneRaidPlayerApp.swift` (`SoundPlayer.shared.start()`,
  `log` from `RR_SOUND_LOG`), `PlayerView.swift` (music `.onChange` of `MusicRule.player(...)`; Raid hand card cues;
  back chevron `ui.back`), `HostLobbyView.swift` / `HostTournamentViews.swift` (music from `MusicRule.host(...)`),
  `Duel/DuelScene+Fx.swift`, `Duel/BoothDuelScene+Fx.swift` (set `fx.engine.soundSink`), `Duel/DuelScene+Input.swift`
  and `DuelScene.swift` (card cues), `CharacterViews.swift` (`PixelButton`), `SystemConfigView.swift` (`ConfigPick`),
  `MainMenuView.swift`, `TournamentLobbyView.swift` (taps), `ArenaClient.swift` (`finish`, first result → sting;
  countdown edge → `ui.ready`), `TournamentClient.swift` (`CallAlert.play()`; finished step → `TourneyResultSting`;
  countdown edge → `ui.ready`). All paths under `apple/Packages/RRNet/Sources/RRNet/` unless shown.
- Test: `DeviceSettingsTests` (Task 3) already cover the values; this task is checked in the simulator with the log.

**Interfaces:**
- Consumes: everything from Tasks 2–5. `SoundSection(settings: SoundSettings, change: (SoundSettings) -> Void)` uses
  `ConfigPick` for ON/OFF and a `− row +` line per slider (`SoundText.row`), each step `stepped(_:by: ±10)`.

- [ ] **Step 1: Wire** each place listed, following the Decisions table and cue rules exactly. The duel card cues use
  the existing moments: press on a card (`beginPress`), `p.dragging = true`, the `m.cast` calls, `springBack` when no
  cast happened, new keys in `k.hand` vs `built.hand` (skipped when `built.hand` was empty). Raid battle: the
  `DragGesture` `.onChanged` first call, `.onEnded` outcomes, the spring back, `client.raid?.hand` gains.
- [ ] **Step 2: Build** both apps for the iOS simulator and macOS (AGENTS.md build commands) — Expected: BUILD
  SUCCEEDED ×4.
- [ ] **Step 3: Check in the simulator** with `RR_SOUND_LOG=1`: Mac host + iPhone simulator player (the
  `RR_TCP_LISTEN` / `RR_TCP_CONNECT` recipe in the build-and-test skill): menu → `music.menu`; join a table →
  `ui.join`; start a run → `music.wing.<wing>` crossfade; an Arena duel (`RR_ARENA=create` / `join`, `RR_AUTOPLAY=1` on
  one side) → `music.arena`, `ui.ready`, hit cues, a victory or defeat sting; SETTINGS: SOUND OFF → `stopAll`, Music 0
  → music stops; `RR_SOUND=off` launch → no Start lines. Expected: each line seen; save the log excerpt in the ledger.
- [ ] **Step 4: Run** `swift test --package-path apple/Packages/RRNet --filter RRFormatTests` and
  `tools/rrnet-view-tests.sh` — Expected: PASS.
- [ ] **Step 5: Commit** "Apple: play music, effects, card and button sounds; SOUND settings".

### Task 7: the Cocos `SoundPlayer.cpp`, its JNI and the Kotlin `CocosSound`

**Files:**
- Create: `android-cocos/app/src/main/cpp/SoundPlayer.h`, `SoundPlayer.cpp` (player + JNI),
  `android-cocos/app/src/main/kotlin/com/ditto/runeraid/cocos/CocosSound.kt`,
  `android-cocos/app/src/test/kotlin/com/ditto/runeraid/cocos/CocosSoundTest.kt`
- Modify: `android-cocos/app/src/main/cpp/CMakeLists.txt` (the new source), `MainActivity.java` (the natives; other
  audio in `onResume` and at launch; `ui.back` in `onBackPressed`), `PocNetworkingLauncher.kt` (collect
  `tableClient.settings.effective` → `CocosSound.settings`; the `sound` / `music` / `sfx` / `soundLog` extras via
  `launchOverride`), `LaunchExtras.kt`, `CocosRaidScreen.kt` (add `"wing"` to the `RAID_TABLE` snapshot), the publish
  point that calls `nativeRenderReplay` (`CocosSound.music(CocosMusic.choice(json, behindSettings))`).

**Interfaces:**
- Produces (C++): `class SoundPlayer { static SoundPlayer& shared(); void tick(); void fx(const rrfx::Event&);
  void cue(const std::string& id); }` — created on the Cocos thread, preloads every non-music cue
  (`AudioEngine::preload("sound/<id>.ogg")`), schedules `tick` on the Cocos `Scheduler` at 1/30 s; `tick` first drains
  a mutex-guarded inbox the JNI calls fill (settings, music, cue, other audio), then `Director::tick`, then carries out
  the commands (`play2d(path, loop, gain)` → voice → audio id; Gain `setVolume`; Stop `stop`; StopAll `stopAll`);
  `setFinishCallback` forgets a one-shot's voice. With the log on: `__android_log_print(…, "RRSound", …)`.
  JNI (static natives on `MainActivity`): `nativeSoundSettings(int master, int music, int effects, boolean on)`,
  `nativeSoundMusic(int context, String wing)`, `nativeSoundCue(String id)`, `nativeSoundOtherAudio(boolean playing)`,
  `nativeSoundLog(boolean on)`.
- Produces (Kotlin): `object CocosSound { var sink: SoundSink; fun settings(s: SoundSettings); fun music(c: MusicChoice);
  fun cue(id: String); fun otherAudio(on: Boolean) }` (repeats of the same settings or music are not sent),
  `interface SoundSink` (the default calls the natives; tests use a fake), `data class MusicChoice(val context: Int,
  val wing: String?)` with `MENU = 0, RAID_WING = 1, ARENA = 2, TOURNEY_LOBBY = 3, TOURNEY_MATCH = 4, CHAMPION = 5`
  (the `RRSFX_MUSIC_*` numbers), and `object CocosMusic { fun choice(snapshot: JSONObject, behindSettings: JSONObject?):
  MusicChoice }` from the snapshot's `page`, `phase`, `wing`, `tournament`.

- [ ] **Step 1: Write the failing tests** (`CocosSoundTest`): `musicChoiceFollowsThePage` — one JSON per phone row of
  the Decisions table (`MENU`, `RAID_TABLE`+`fight`+`wing:"crypt"` → RAID_WING "crypt", `RAID_TABLE`+`results` → MENU,
  `ARENA` → ARENA, a duel snapshot (no `page`) → ARENA, with `tournament:true` → TOURNEY_MATCH, `TOURNAMENT` →
  TOURNEY_LOBBY, `SETTINGS` over an `ARENA` page → ARENA); `contextNumbersMatchTheCHeader` (0…5 as listed);
  `repeatsAreNotSent` (same settings twice, same music twice → the fake sink got one each);
  `raidSnapshotCarriesTheWing` (`CocosRaidScreen` fight snapshot has `"wing"`).
- [ ] **Step 2: Run** `./gradlew :android-cocos:app:testKotlinDittoDebugUnitTest --tests '*CocosSoundTest*'` —
  Expected: FAIL.
- [ ] **Step 3: Implement** the Kotlin side, then `SoundPlayer.cpp` and the natives.
- [ ] **Step 4: Run** the test — Expected: PASS; then `./gradlew :android-cocos:app:assembleKotlinDittoDebug` —
  Expected: BUILD SUCCESSFUL.
- [ ] **Step 5: Commit** "Cocos SoundPlayer: AudioEngine player for the sound Director, fed from Kotlin".

### Task 8: Cocos wiring: effects, cards, taps, stings, the SOUND section

**Files:**
- Modify: `ArenaShellScene.cpp` (beside `fx_.push(in)` at the admitted input: `for (auto& e : rrfx::map(in))
  SoundPlayer::shared().fx(e)`, the same beside `fx_.pushEvents(mapped)`; card cues at the touch moments; the FINISHED
  edge → victory / defeat; COUNTDOWN edge when not spectating → `ui.ready`; new `PlayingCard` faces → `ui.card.draw`
  except after `resetFxState`), `RaidPage.cpp` (card cues at `touch()` began / drag start / `drop/` send /
  `cancelGesture` / the added-card FadeIn spot), `PlayerPage.cpp` (one `player::pick(action)` that plays `ui.back` for
  `back` and `ui.tap` otherwise, then calls the bridge; `playerAction`, `button`, `textHit` and the other callers use
  it), `PlayerNavigation.kt` (a SOUND section after GRAPHICS: `picks` ON/OFF `sound/on|off`, per slider a
  `label` `SoundText.row` and `picks` `−` / `+` with actions `sound/master/down|up` etc., then `note(SoundText.footer)`; the actions call
  `table.setSound(...)`), `android/net/.../TableClient.kt` (`setSound`, `launchSound`; `ui.join` on the seat edge via
  `CocosSound.cue` — or in `PlayerNavigation` where the seat edge is seen), `CocosHaptics.kt` (`callAlert`: the sting when
  sound is on, else the ringtone as today), the tournament wiring (`KotlinDittoTournament`: `TourneyResultSting` on
  `TourneyMatchStep.Finished`).
- Test: `CocosSoundTest` (add `soundSectionActions`: the SETTINGS JSON has the SOUND section with the six step actions
  and `sound/on`, `sound/off`; tapping `sound/music/down` from 60 saves 50), `TournamentWiringTest` (add
  `callAlertPlaysTheStingWhenSoundIsOn`, `…TheRingtoneWhenOff`, with the existing fakes).

- [ ] **Step 1: Write the failing tests** above.
- [ ] **Step 2: Run** `./gradlew :android-cocos:app:testKotlinDittoDebugUnitTest` — Expected: the new tests FAIL.
- [ ] **Step 3: Wire** every place listed.
- [ ] **Step 4: Run** the unit tests — Expected: PASS; `assembleKotlinDittoDebug` — Expected: BUILD SUCCESSFUL.
- [ ] **Step 5: Check on a lab phone** (Pixel 10a) with `--ez soundLog true`: menu, settings ON/OFF and sliders, an
  Arena duel against the Mac host's player or a second phone, a tournament page; `adb logcat -s RRSound` shows the same
  command lines as Task 6 Step 3. Expected: each seen; excerpt in the ledger.
- [ ] **Step 6: Commit** "Cocos: play music, effects, card and button sounds; SOUND settings".

### Task 9: docs

**Files:**
- Create: `docs/guide/11-sound.md` (the Director and its commands, the two players, which screen plays what, the cue
  rules, settings and switches, the log, how to add a cue or a context)
- Modify: `AGENTS.md` (the `cpp/sfx` line: the Director and both players, "Nothing plays yet" removed; the switches
  `RR_SOUND`, `RR_MUSIC`, `RR_SFX`, `RR_SOUND_LOG` and the Android twins in the switches row), `docs/guide/README.md`,
  `docs/guide/09-known-gaps.md` (Android other-audio checked only on resume; Raid combat sounds are Plan 4; per-cue
  gains still to tune by ear), `docs/guide/06-game-flow-and-screens.md` (a pointer to 11),
  `.agents/skills/rune-raid-build-and-test/SKILL.md` and `rune-raid-overview` (the switches, the log, guide 11).
- [ ] **Step 1:** write them; every command and switch quoted is one this plan built.
- [ ] **Step 2: Commit** "Document game sound: the players, settings and switches".

### Task 10: the full check, perf and hardware

- [ ] **Step 1:** `tools/build-all.sh` — Expected: 14 × PASS. `./gradlew :shared:simulate` and
  `./gradlew :shared:simulateArena` — Expected: gates pass, report unchanged apart from dates.
- [ ] **Step 2: Perf with sound on:** `tools/perf` on the Galaxy Z Fold5 in both Game Modes (its README recipe) —
  Expected: within the gate it had before this branch (compare with `main`'s last recorded numbers). The iPhone duel
  frame-rate check (guide 09, "SpriteKit duel and PvP hit effects") on the iPhone 14 — Expected: 60 fps held.
- [ ] **Step 3: Hardware:** install on the iPad host, iPhone 14, Galaxy Z Fold5, Pixel 10a; one Raid run (wing music)
  and one Arena duel per platform against the iPad host, with `RR_SOUND_LOG` / `soundLog` on; check the user's own music
  keeps playing when the game opens (iPhone and Pixel) and the game's music stays silent while it plays.
- [ ] **Step 4: Leave devices ready:** the iPad host launched with only `RR_HOST_CODE=LABX`; no test switches, no
  bot mode.
- [ ] **Step 5: Hand the listening pass to the user** in the final report: lag, clicks, loop seams and per-cue
  loudness can only be judged by ear (spec Testing). Report what ran where and anything seen only in a simulator as
  "not verified on hardware".

## After this plan

Plan 4: the Raid's `RaidCue` sources (each phone's own hero, the host's room via `RaidRules` events) and the run-start
sting, played through the same `Director` (`playRaid` and `rrsfx_director_raid` are added there).
