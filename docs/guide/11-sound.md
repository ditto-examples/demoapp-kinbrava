# 11 — Game sound: the Director, the players, settings and switches

How the game plays its music, effect sounds, card and button sounds, and stings today. Where the files come from
(generation, review by ear, installation, the generated catalog) is in [02 — "Sound pipeline"](02-tools-testing-and-art.md#sound-pipeline-toolsaudio).
Design: `docs/superpowers/specs/2026-12-07-game-sound-design.md`. Raid combat sounds (each hero's casts, hits, monster
moments) are not wired yet: that is game-sound plan 4 (`rrsfx::mapRaid` exists, nothing calls it).

## The shape

```
what happened (a screen, a tap, a duel effect)          the shared C++ Director (cpp/sfx)          the platform player
  MusicRule / CocosMusic  → music(context, wing)   ─┐                                          ┌─ Apple: RRNet SoundPlayer
  SOUND settings          → settings(...)          ─┼→  rrsfx::Director  →  commands  ─────────┤        (AVAudioEngine)
  other audio playing     → otherAudio(bool)       ─┤   Start / Gain / Stop / StopAll          └─ Cocos: SoundPlayer.cpp
  a cue id ("ui.tap")     → cue(id)                ─┤   (voice ids from 1, only growing)                (cocos2d-x AudioEngine)
  an rrfx effect event    → fx(event)              ─┘
```

**Every decision is the Director's** (`cpp/sfx/rrsfx/Director.h`, `src/Director.cpp`, 14 tests in `DirectorTests.cpp`),
so a fade, a duck or SOUND OFF behaves the same on both platforms. The players only carry its commands out:

- **Music runs only while audible.** When its gain would be 0 (SOUND OFF, Master or Music at 0, other audio playing) the
  track fades out over `kCrossfadeMs` (1500 ms) and stops; it starts from the top when it becomes audible again. A new
  context crossfades over the same 1500 ms (two music voices).
- **A slider change** on live music is one Gain command at once (no fade).
- **Stings duck the music** by `kStingDuckDb` (−12 dB): a 200 ms ramp down (`kDuckRampMs`), held for the sting's length,
  200 ms back.
- **Effects, UI cues and stings** go through the existing `rrsfx::Limiter` (6 voices, 3 per cue, 40 ms apart); a cue at
  gain 0 is not started.
- **SOUND OFF** is one `StopAll`; nothing starts while it is off.
- The players call `tick(now)` about 30 times a second **only while the Director is busy** (a fade or a duck).

The C API (`cpp/sfx/include/rrsfx.h`: `rrsfx_director_*`, `rrsfx_command`, `RRSFX_OP_*`, `RRSFX_MUSIC_*`) is what Swift
uses (SwiftPM C target `RRSfx`; no Swift C++ interop). Swift wraps it in RRFormat's `SoundDirector` (`MusicChoice`,
`SoundCommand`, `drain` 16 at a time); the Cocos player calls the C++ class directly.

## The two players

**Apple — `RRNet/Sound/SoundPlayer.swift`** (`SoundPlayer.shared`, main actor). One `AVAudioEngine` with 6 one-shot
player nodes and 2 music nodes. One-shots (`.caf` effects and UI, `.m4a` stings) are decoded once at `start()` into the
mixer's format; music (`.m4a`) is an `AVAudioFile` scheduled twice back to back, one more queued on each
`.dataConsumed` (no 40 MB decoded buffer). Files: `Bundle.module` `Sound/<cue>.m4a|.caf`. The iOS session is
`.ambient` (the player's own music keeps playing; the ring/silent switch silences the game);
`secondaryAudioShouldBeSilencedHint` and its notification tell the Director other audio is playing. The engine is
restarted after a configuration change or an interruption, paused in the background and recovered in the foreground.
Calls before `start()`: the last music choice is kept and played at start; effects and cues are ignored. Both apps apply
the saved settings (with the launch switches) **before** `start()`, so an `RR_SOUND=off` launch never starts a track.

**Cocos — `android-cocos/app/src/main/cpp/SoundPlayer.cpp`** (`SoundPlayer::shared()`, the Cocos thread). cocos2d-x
`AudioEngine` (OpenSL ES, Ogg via tremolo): `play2d("sound/<cue>.ogg", loop, gain)`, `setVolume`, `stop`; every
non-music cue is preloaded at start (from `AppDelegate::applicationDidFinishLaunching`); `setFinishCallback` forgets a
finished one-shot's voice. Kotlin reaches it through static natives on `MainActivity` (`nativeSoundSettings`,
`nativeSoundMusic`, `nativeSoundCue`, `nativeSoundOtherAudio`, `nativeSoundLog`), which fill a mutex-guarded inbox that
`tick()` empties on the Cocos thread. Kotlin's side is `CocosSound.kt`: `CocosSound` (drops repeats of the same settings
or music; a call made before the activity loaded the native library is reported undelivered and sent again, and
`MainActivity` calls `CocosSound.nativeReady()` after `super.onCreate`), `SoundSink` (a test fake replaces the natives),
`MusicChoice` (the `RRSFX_MUSIC_*` numbers), `CocosMusic` (which music a published snapshot plays) and
`CocosSoundSection` (the SOUND rows). **The game never takes audio focus** (`Cocos2dxActivity`'s `gainAudioFocus` stays
false), so the player's own music keeps playing; "other audio" is `AudioManager.isMusicActive()` asked in `onResume`
(which also runs at launch). Cocos pauses its own players in the background, so they are not counted.

## Which screen plays what

| Device | Showing | Music |
| --- | --- | --- |
| Phone | main menu, hero book, codes, leaderboards, Raid join panel, Raid lobby, the run's results | `music.menu` |
| Phone | a Raid room being fought, and its room results | `music.wing.<wing id>` (the room's wing; an unknown wing plays `music.menu`) |
| Phone | Arena (lobby, waiting, countdown, duel, result) | `music.arena` |
| Phone | Tournament page (lobby, ladder, result card) | `music.tourney.lobby` |
| Phone | my tournament match counting down or live, or one I watch | `music.tourney.match` |
| Host | Raid lobby, Raid results | `music.menu` |
| Host | a Raid room running | `music.wing.<wing id>` |
| Host | tournament registration, bracket | `music.tourney.lobby` |
| Host | the booth match (`HostDuelView`) | `music.tourney.match` |
| Host | the champion (done view) | `music.champion` |

SETTINGS over a page keeps that page's music. Swift: the pure `MusicRule.player(...)` / `MusicRule.host(...)` (RRFormat
`SoundRules.swift`, tested in `SoundRulesTests`) read by `PlayerView` and `HostLobbyView` with `.onChange(initial:)`.
Cocos: `CocosMusic.choice(snapshot, behindSettings)` at `CocosReplayBridge.pushLatest` (pages: `page`, `phase`, `wing`;
the `RAID_TABLE` snapshot carries `"wing"`), and `CocosMusic.duel(...)` from the snapshot id in `publishLiveState` (a
live duel, no JSON parse per frame; id `tournament` = a tournament match).

## The cues

| Cue | When | Apple | Cocos |
| --- | --- | --- | --- |
| `ui.tap` | any button press | `tapSound` on the button styles' pressed edge (`PixelButton`'s `PressedScale`, `MenuPress`, `TourneyPress`), `ConfigPick` | `player::kit::pick` (every player-page action), `RaidPage::send` (every Raid button; not cards, targets or gestures), the mesh page, the settings sheet's dismiss |
| `ui.back` | back | the header chevron | the action `back`; the system back when the app handled it |
| `ui.join` | this phone takes a Raid seat (the Welcome edge) | `TableClient` | `PlayerNavigation` (the table state's seat edge) |
| `ui.ready` | a duel's countdown starts (not when watching) | `ArenaClient`, `TourneyMatchClient` | `ArenaShellScene` (any COUNTDOWN edge, not `spectating`) |
| `ui.card.pickup` / `drag` / `cast` / `return` | touch-down on a card / the drag passes 8 pt (8 dp) / a card is cast (drop or tap) / a dragged card springs back uncast | `DuelScene+Input`, `PlayerView` (Raid) | `ArenaShellScene`, `RaidPage` (a drop; cast for cards, not potions), `CocosRaidActions` (a tap-cast, `CocosRaidSound`) |
| `ui.card.draw` | each card new to a hand already showing (not a whole new hand after a reset, a new match or a new room) | `DuelScene`, `PlayerView` | `ArenaShellScene`, `RaidPage` |
| `sfx.*` | each effect event of an admitted duel input: `rrsfx::mapFx` (fire/ice/holy/poison/physical/weakness hits, block, shield, heal, knock-out, no power, power gift; a Cast plays `ui.card.cast`) | `FxEngine.soundSink`, set in `FxHost` (the Arena/tournament duel and the booth's match) | beside `fx_.push` / `fx_.pushEvents` in `ArenaShellScene` |
| `sting.victory` / `sting.defeat` | the Arena's first result (DRAW: none); a tournament phone's match, once per match of a tournament (`TourneyResultSting`, keyed by tournament and match id, since every bracket reuses `r1m0`…; a booth correction plays nothing; nothing while watching) | `ArenaClient.finish`, `TourneyMatchClient` | `ArenaShellScene` (Arena only), `PocNetworkingLauncher` (tournament) |
| `sting.youre_up` | YOU'RE UP, when the sting will be heard (`SoundSettings.stingAudible`: SOUND on, Master and Music above 0; Android also needs the media volume above 0); otherwise the system notification sound, as before: a call must be heard at a booth | `CallAlert.play()` | `CocosHaptics.callAlert` → `callAlertSound` |

The priming list after a duel reset plays no effect sounds (the module's `InputGate` / `FxEngine`: only admitted inputs
reach the sink).

## SOUND settings and switches

SETTINGS (both apps, phone and host) has a SOUND section after GRAPHICS: ON / OFF, then MASTER, MUSIC and EFFECTS with −
and + in steps of 10 (0…100; defaults 80 / 60 / 80), and the line "Plays along with your own music and follows the
device volume." Changes are saved and applied at once, per field: a press is the touched field and its value stepped
from the value shown (`SoundChange`, RRFormat and android/core twins; `SettingsStore.setSound` /
`PhoneSettingsStore.setSound`; MonoGame `ChangeSound`), and every other field keeps its saved value on disk and its
switched value this launch, so a launch switch on a field nobody touched is never saved. Words: `SoundText` (RRFormat and android/core twins). Saved as
`HostSettings.sound` / `PhoneSettings.sound` (Swift, decoded with a fallback per field) and the keys `soundOn`,
`soundMaster`, `soundMusic`, `soundEffects` (Android `PhoneSettingsStore.setSound`). Effect and UI cues use Effects ×
Master; music and stings use Music × Master (`rrsfx::linearGain`, `categoryPctFor`).

Launch switches, for one launch, never saved (bad values are logged as `sound switch ignored: …` and ignored):

| Apple (environment) | Android (intent extra) | Effect |
| --- | --- | --- |
| `RR_SOUND=off\|on` | `--es sound off\|on` | SOUND OFF / ON |
| `RR_MUSIC=<0-100>` | `--ei music <0-100>` | the Music slider |
| `RR_SFX=<0-100>` | `--ei sfx <0-100>` | the Effects slider |
| `RR_SOUND_LOG=1` | `--ez soundLog true` | log every command |

## The log

With the log on, every Director command is one line, the same on both platforms:

```
SOUND start v3 sfx.hit.fire g=0.26     (a voice starts: cue, gain)
SOUND gain v1 g=0.16                   (a fade step or a slider change)
SOUND stop v1 g=0.00                   (a music voice stops after its fade-out)
SOUND stopAll v-1 g=0.00               (SOUND OFF)
```

Apple: os_log subsystem `com.ditto.runeraid`, category `sound` (simulator: `xcrun simctl spawn <udid> log stream --level
debug --predicate 'subsystem == "com.ditto.runeraid" AND category == "sound"'`). Android: `adb logcat -s RRSound`.

## Adding a cue or a music context

- **A cue:** add it to its set in `audio/<set>/<set>.json`, generate, approve by ear and install (guide 02); install
  regenerates `cpp/sfx/src/CatalogData.inc` (never edit it by hand) and copies the files into RRNet `Resources/Sound` and
  `android/player-resources/assets/sound`. Then play it by id where it happens (`SoundPlayer.shared.cue("…")` /
  `SoundPlayer::shared().cue("…")` / `CocosSound.cue("…")`), or map it in `rrsfx::mapFx` / `mapRaid` with a test.
  `SoundPlayerTests.everyCueHasAFile` fails on an Apple cue with no file.
- **A music context:** add it to `rrsfx::MusicContext` and `musicFor` (with a test), the `RRSFX_MUSIC_*` numbers in
  `rrsfx.h`, Swift `MusicChoice` and `MusicRule`, Kotlin `MusicChoice` and `CocosMusic` (with `CocosSoundTest`'s
  `contextNumbersMatchTheCHeader`).

## Tests

`rrsfx_tests` (build-all `cpp-sfx-test`: the Director and its C API), RRFormatTests (`SoundDirectorTests`,
`SoundRulesTests`, `DeviceSettingsTests`, `FxEngineTests`), the view tests' `SoundPlayerTests` (offline render: an
effect renders sound, SOUND OFF renders silence, a missing file is skipped, music starts; every cue has a file),
android/core `DeviceSettingsTest` / `TourneyResultStingTest`, and android-cocos `CocosSoundTest` / `TournamentWiringTest`.
Known limits: [09 — "Game sound"](09-known-gaps.md#game-sound-2026-12-12).
