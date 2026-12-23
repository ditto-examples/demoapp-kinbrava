# 11 — Game sound: the Director, the players, settings and switches

How the game plays its music, effect sounds, card and button sounds, Raid moments and stings today, on the Apple apps,
the Cocos Android player and the MonoGame desktop game. Where the files come from
(generation, review by ear, installation, the generated catalog) is in [02 — "Sound pipeline"](02-tools-testing-and-art.md#sound-pipeline-toolsaudio).
Design: `docs/superpowers/specs/2026-12-07-game-sound-design.md`.

Nature uses the existing Holy hit sound and Shadow uses Poison. The mapping lives in `cpp/sfx/src/Map.cpp`. Their hit colors are mint (`#52E6B6`) and violet (`#C89DFF`). The setup text and countdown identify each effect independently of color and audio.

## The shape

```
what happened (a screen, a tap, a duel effect)          the shared C++ Director (cpp/sfx)          the platform player
  rrsfx::musicFor*        → music(context, wing)   ─┐                                          ┌─ Apple: RRNet SoundPlayer
  SOUND settings          → settings(...)          ─┤                                          │        (AVAudioEngine)
  other audio playing     → otherAudio(bool)       ─┼→  rrsfx::Director  →  commands  ─────────┼─ Cocos: SoundPlayer.cpp
  a cue id ("ui.tap")     → cue(id)                ─┤   Start / Gain / Stop / StopAll          │        (cocos2d-x AudioEngine)
  an rrfx effect event    → fx(event)              ─┤   (voice ids from 1, only growing)       └─ MonoGame: SoundPlayer.cs
  a Raid moment           → raid(RaidCue)          ─┘                                                   (MonoGame audio, NVorbis)
```

**Every decision is the Director's** (`cpp/sfx/rrsfx/Director.h`, `src/Director.cpp`, 19 tests in `DirectorTests.cpp`),
so a fade, a duck or SOUND OFF behaves the same on every platform. The players only carry its commands out:

- **Music runs only while audible.** When its gain would be 0 (SOUND OFF, Master or Music at 0, other audio playing) the
  track fades out over `kCrossfadeMs` (1500 ms) and stops; it starts from the top when it becomes audible again. A new
  context crossfades over the same 1500 ms (two music voices); a third change inside a crossfade stops the older
  fading track at once, and the one that was current fades out.
- **A slider change** on live music is one Gain command at once (no fade).
- **Stings duck the music** by `kStingDuckDb` (−12 dB): a 200 ms ramp down (`kDuckRampMs`), held for the sting's length,
  200 ms back.
- **Effects, UI cues and stings** go through the existing `rrsfx::Limiter` (6 voices, 3 per cue, 40 ms apart); a cue at
  gain 0 is not started.
- **SOUND OFF** is one `StopAll`; nothing starts while it is off.
- The players call `tick(now)` about 30 times a second **only while the Director is busy** (a fade or a duck).
  Draining allocates nothing when no command waits, and `drainInto` (the Cocos player and the C API) reuses one buffer,
  so a steady drain allocates nothing either (`DirectorAllocTests.cpp`).

The C API (`cpp/sfx/include/rrsfx.h`: `rrsfx_director_*`, `rrsfx_command`, `RRSFX_OP_*`, `RRSFX_MUSIC_*`) is what Swift
and MonoGame use (SwiftPM C target `RRSfx`, no Swift C++ interop; C# P/Invoke into the `rrsfx` shared library). Swift wraps
it in RRFormat's `SoundDirector` (`MusicChoice`, `SoundCommand`, `drain` 16 at a time); the Cocos player calls the C++
class directly; MonoGame's `SoundDirector.cs` is the same wrapper in C#.

## The shared rules (`cpp/sfx`)

What each screen plays and how the settings behave is decided once, in C++. Nothing is copied into Swift, Kotlin or C#.

- **`rrsfx/Rules.h`** (`src/Rules.cpp`, `RulesTests.cpp`, C API `rrsfx_music_player`, `rrsfx_music_host`,
  `rrsfx_arena_sting`, `rrsfx_stings_*`, `rrsfx_slider_step`, `rrsfx_parse_on`, `rrsfx_parse_pct`, `rrsfx_sting_audible`,
  `rrsfx_word`, `rrsfx_row`): `musicForPlayer(screen, raidFighting, tourneyMatch)` and
  `musicForHost(tournamentMode, booth, raidRunning)` return a `MusicContext` (the caller adds the Raid wing),
  `arenaSting(outcome)`, `ResultStings` (a tournament match's sting once, keyed by tournament and match id), the SOUND
  defaults (80 / 60 / 80), the slider step (10, clamped 0…100), the launch-switch parsing (`on` / `off` in any case,
  integers 0…100, spaces trimmed), `stingAudible` and the SOUND words and row text ("MASTER · 80%").
- **`rrsfx/Raid.h`** (`src/RaidHost.cpp`, `src/RaidPhone.cpp`): the Raid moments, below.
- **Thin facades.** Swift (`MusicRule`, `SoundText`, `ArenaSting`, `TourneyResultSting`), Kotlin
  (`SoundRules` over `NativeSfx`, `MusicChoice`, `CocosMusic`, `TourneyResultSting`) and C# (`SoundSettings`) keep their
  public names, so callers and tests did not change, but hold no logic. Decoding saved settings (Codable, prefs) stays per platform.
- **Kotlin reaches it through JNI in `librrrules`.** `cpp/sfx/jni/SfxJni.cpp` is compiled into `librrrules` whenever its
  JNI adapters are on (`ANDROID` or `RR_RULES_JNI`, `cpp/rules/CMakeLists.txt`): the one native library Kotlin already
  loads on the phone and in the JVM tests. `rrsfx` is built with `POSITION_INDEPENDENT_CODE ON` for that. The APK holds
  two copies of `rrsfx`, one in the Cocos library (it drives `SoundPlayer.cpp`) and one in `librrrules` (the Kotlin
  rules); they share no state.
- **MonoGame loads `rrsfx` as a shared library** (`-DRRSFX_SHARED=ON` builds `cpp/sfx` as a shared library for the
  desktop C ABI) and calls `rrsfx.h` through `SoundNative.cs`.
- **Swift builds only the C API.** `Sources/RRSfx` is a symlink to `cpp/sfx`; the `jni` directory is excluded in
  `Package.swift` so SwiftPM does not compile `SfxJni.cpp`.

## Raid moments

Raid combat has its own sounds: a cast hits or kills, a monster hits me, a monster dies, a room is cleared, the run is
won or lost. A **moment** is a `rrsfx::RaidCue {kind, element, weakness}`; `rrsfx::mapRaid` turns one into up to two cues
and the Director plays them. Two detectors in `cpp/sfx/rrsfx/Raid.h` produce them, and the platforms only feed them.

**The rules events.** `raid::Room` (cpp/rules) emits three events for sound, which Kotlin's `RaidEvent` and Swift's
`RaidHostEvent` decode too (an unknown type would make Kotlin's polymorphic decode throw):

| Event | Fields | When |
| --- | --- | --- |
| `RoomStarted` | `roomIndex`, `kind`, `wing`, `runStart` | the end of `Room::start`; `runStart` is true when this room began a run |
| `MonsterDied` | `monsterIndex`, `byId`, `cause` (`card`, `splash`, `poison`) | each card, splash or poison kill; before the `CastLanded` of the same cast |
| `CastLanded` | `byId`, `cardWireId`, `element` (or `none`), `attack`, `weaknessHit`, `kills`, `heal` | once per card cast whose outcome is OK, after its effect |

`attack` means the card targets a monster (a support card can have an element: Divine Shield is holy). `heal` is true
for a card that restores HP or revives (`partyHealPct`, `healCatch`, `revive`, `soloHealPct`, `selfHealPct` above 0),
attack cards that heal included (Holy Nova). Interrupts and potions emit no `CastLanded`: they have
`AbilityInterrupted` and `ItemUsed`.

On a clearing cast the order is `MonsterDied` (card), [`Splash`, `MonsterDied` (splash)], `RoomCleared`, [`LootDropped`],
`ResultsUpdated`, `RaidWon` (boss rooms), then `CastLanded`: `Room::attack` calls `checkClear` before the cast emits it. This
order is not pinned by a test; the tables below do not depend on it.

**The host plays the room.** Stateless: `hostMoments(HostEvent)` for every rules event of the room, host bots included.
The host parses each event's JSON (`hostType` maps the rules' type name; the fields are in `Raid.h`) and never reads
seat 0's feedback.

| Rules event | Moment |
| --- | --- |
| `RoomStarted` | `runStart` → RUN_START; room kind `boss` → BOSS_ENTER (both are possible) |
| `CastLanded` | attack: kills > 0 → CAST_KILL(element), else CAST_HIT(element, weakness). Support: heal → CAST_HEAL, else OWN_CAST |
| `MonsterDied` | cause `card` or `splash` → none (both are in the cast's `CastLanded` kills, so its CAST_KILL has the death; the hosts set `cause_cast` for every cause but `poison`); `poison` → MONSTER_DEATH |
| `MonsterAttack` | blocked, dodged or a guard took it → CAST_BLOCKED; else damage > 0 → HIT_ON_ME; else none |
| `AbilityTelegraph` / `AbilityLanded` / `AbilityInterrupted` | TARGETED / MONSTER_ABILITY when it struck a hero (`hits`, the event's `hits` length, above 0; a monster's heal or a charge whose target left plays nothing) / CAST_BLOCKED |
| `Healed` | quality CAUGHT or PERFECT → CAST_HEAL; anything else none (the cast already played) |
| `HeroDown` / `ItemUsed` / `LootClaimed` / `RoomCleared` | KNOCKED_OUT / OWN_CAST / LOOT_PICKUP / ROOM_CLEARED |
| `Enraged`, `PhaseTwo` / `MonsterRecovered` | ENRAGE / CAST_HEAL |
| `RaidWon` / `RaidLost` | RUN_WON / RUN_LOST |
| `Splash`, `PoisonTick`, `CatchPrompt`, `HeroUp`, `HeroDied`, `LootDropped`, `ResultsUpdated` | none |

**Each phone plays its own hero** (`PhoneRaid`, stateful; bot-mode phones too).

| Input | Moment |
| --- | --- |
| `CastResult` OK, damage > 0 | CAST_KILL(card element) when kills > 0, else CAST_HIT(element, weakness) |
| `CastResult` NO_POWER | CAST_NO_POWER |
| `CastResult` anything else, OK with damage 0, interrupts | none (the screen played `ui.card.cast`) |
| `Hurt` | dodged, blocked, or a guard other than me took it → CAST_BLOCKED; else damage > 0 → HIT_ON_ME |
| `Targeted` | TARGETED |
| `Healed` with me as sender or receiver, amount > 0 | CAST_HEAL |
| `ItemAwarded` mine | LOOT_PICKUP |
| `PhaseChange` LOBBY | resets the detector |
| `PhaseChange` ROOM or BOSS, a room index above the last seen | RUN_START (index 0) and/or BOSS_ENTER (kind BOSS or phase BOSS); the monster baseline starts again |
| `PhaseChange` RESULTS | VICTORY → RUN_WON, DEFEAT → RUN_LOST, once per run, after a ROOM or BOSS phase since the reset; ENDED plays nothing |
| `RoomResults` | ROOM_CLEARED, once per room index, for a room whose start this connection saw |
| `State`, `enraged` false → true | ENRAGE |
| `State`, my hero UP → UNCONSCIOUS | KNOCKED_OUT |
| `State`, a monster's `hp_pct` above 0 → 0 | MONSTER_DEATH, unless my own kill credit covers it |

- **The prime gate.** State edges need a baseline. The first State after a reset only primes the gate (it plays no
  ENRAGE, KNOCKED_OUT or death).
- **A reconnect replays no result.** On a re-Hello the host sends Welcome, then PhaseChange and any open RoomResults on
  `rr_ctrl`, while State comes on `rr_live`, so a State can prime the detector before the replay lands. Results therefore
  don't follow the prime gate. `RoomResults` plays ROOM_CLEARED only for a room whose start this connection saw happen:
  after an earlier room, or room 0 (with or without LOBBY first: a MonoGame host sends Welcome then ROOM 0). The first
  room above 0 of a reconnect is only recorded, so its replayed results are silent. RESULTS plays its sting only after a ROOM or BOSS phase since the reset; a reconnect into the results gets
  RESULTS as its first phase. A normal run sees room 0 first and plays every clear and the sting, State or not.
  The costs: after a reconnect, the clear of the room above 0 it reconnected into is silent; a reconnect while room 0's
  results are open replays ROOM_CLEARED, as it replays RUN_START.
- **A late joiner or a reconnect plays no stale room.** The first room seen since a reset with an index above 0 only
  records the index, whichever of State and PhaseChange came first. A normal run sees room 0 first, so RUN_START still
  plays. The phones reset the detector on every Welcome (a reconnect gets one too), on LOBBY, on leaving, and when the
  session changes. A reconnect during room 0 can replay RUN_START; that is accepted.
- **Kill credit.** A CAST_KILL adds `kills` credits and each death seen in State uses one silently. A death seen in State
  up to `kKillMatchMs` (500 ms) before my CastResult kill turns that CAST_KILL into a CAST_HIT, so a kill never plays two
  death sounds. A new room index clears the monster baseline, so the next State re-baselines without sound.
- **`OWN_CAST` is the screen's `ui.card.cast`.** The scene plays it when my card is cast, and a bot's cast plays it from
  the bot's send path (phone, Cocos and desktop). `mapFx(Cast)` plays nothing, so one cast is one click.
- **`DOOR_CHOSEN` is not wired.** `RaidKind::DoorChosen` maps to `ui.ready`, but nothing feeds it: the doors phase has no
  detector input yet.

Who feeds them:

- **Swift host** (`TableHost`, through `RaidHostSound`): every drained rules event of the room.
  **Swift phone** (`TableClient`, RRFormat's `RaidSoundFeed` over the shared `PhoneRaid`): CastResult, Hurt, Targeted, Healed,
  ItemAwarded, PhaseChange, RoomResults and State, in the order they arrive.
- **Cocos** (`SoundPlayer::raid`, `RaidPage`): Kotlin's `TableClient` runs one `RaidSoundFeed` (the shared `PhoneRaid` through `NativeSfx`,
  JNI) and puts each moment on the snapshot with an increasing id; Kotlin drops sounds older than 2 s from the snapshot.
  `RaidPage` plays the ids above its high-water mark, which lasts as long as the page. Each newly created page decides
  on its first snapshot: mid-run (fight, room results or the run's end) it only primes the mark, so it plays nothing
  old; in the lobby it plays, since the run's RUN_START can arrive while the lobby still shows. Kotlin empties the list on
  every Welcome (before it marks the seat Connected), on LOBBY and on leaving, so a lobby snapshot holds nothing stale.
  The page is rebuilt when the seat drops or the host's CTRL topic closes (`PlayerNavigation` builds RAID_TABLE only
  while the table is Connected with CTRL open). So a Cocos phone plays Raid sounds only while the Raid page is mounted
  (not over SETTINGS or another page); Swift's `TableClient` plays them on any screen.
- **MonoGame host** (`RaidTable`): `RoomSounds`, filled from `RaidWire.Events` (every drained rules event), played in
  `DesktopGame` through `RaidHostSounds` (`RaidSounds.cs`); the host screen skips the player detector. **MonoGame player** (`MeshSession`, the practice
  `RaidSession`): its feedback path (`ReceiveRaidFeedback`) feeds `PhoneRaid` for the player's own hero; a State only
  while seated (between a Welcome and a JoinRefused, Home or a new session), as Swift's `TableClient` does. A practice
  Raid plays the player's moments only: a `RaidSession` computes host moments (`RaidWire.RoomEvent`) only with a table
  configuration, so a practice room makes none and nothing plays twice. Desktop bot casts are
  remembered as a person's casts are, so their CastResult plays the hit moment (the Swift `routeBot` does the same).

## The three players

**Apple — `RRNet/Sound/SoundPlayer.swift`** (`SoundPlayer.shared`, main actor). One `AVAudioEngine` with 6 one-shot
player nodes and 2 music nodes. One-shots (`.caf` effects and UI, `.m4a` stings) are decoded once at `start()` into the
mixer's format; music (`.m4a`) is an `AVAudioFile` scheduled twice back to back, one more queued on each
`.dataConsumed` (no 40 MB decoded buffer). Files: `Bundle.module` `Sound/<cue>.m4a|.caf`. The iOS session is
`.ambient` (the player's own music keeps playing; the ring/silent switch silences the game);
`secondaryAudioShouldBeSilencedHint` and its notification tell the Director other audio is playing. The engine is
restarted after a configuration change or an interruption, paused in the background and recovered in the foreground.
Calls before `start()`: the last music choice is kept and played at start; effects and cues are ignored. Both apps apply
the saved settings (with the launch switches) **before** `start()`, so an `RR_SOUND=off` launch never starts a track.
**Button taps** play on release: the cue is not in the button styles any more. `Tap.sound(_:)` (RRFormat `Tap.swift`)
wraps the action of `PixelButton`, `MenuButton`, `TourneyActionButton` and `HostMenuButton`, so `ui.tap` plays when the button's action
runs and a press dragged off a button never clicks. `Tap.play` is set in `SoundPlayer.start`; before that, taps are silent.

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
false), so the player's own music keeps playing.

**Other audio, followed live.** `MainActivity` registers an `AudioManager.AudioPlaybackCallback` in `onResume` and removes
it in `onPause` (Cocos pauses its own players in the background). Each callback counts the active playbacks with usage
media or game. Other audio counts as playing when that count is above the game's own live players (`OtherAudioGate.observe(activeMedia, ownVoices)`); nothing is subtracted from the count.
The pure `OtherAudioGate` (android/core, `OtherAudioGateTest`) holds a new reading for 1000 ms before it changes the
value, and `MainActivity` looks once more 1050 ms later so a steady reading can commit. `onResume` seeds the gate with
`reportOtherAudio` (`reset(value)`), so the first reading at launch or resume is the baseline.
The game's own players are what `nativeSoundLiveVoices` reports: one shared cocos mixer (+1, always on once the engine
started; cocos2d-x plays every file under 128,000 bytes through it, `AudioPlayerProvider::isSmallFile`, mirrored by
`hasOwnPlayer` in `SoundPlayer.cpp`) plus a live voice for each file of 128,000 bytes or more (the music). With
`soundLog` on, each callback logs `other audio: media=<n> own=<n>` and each change `other audio -> true|false`.

**MonoGame — `monogame/Game/SoundPlayer.cs`** (desktop, `DesktopGame` owns one). MonoGame audio (OpenAL's shared device:
no exclusive mode and no detection of other apps' audio) with NVorbis to decode. The cue files are Android's installed,
hash-checked Ogg files (`android/player-resources/assets/sound/*.ogg`, covered by `install_audio.py --check`); the csproj
ships them as Content, `Assets/Sound/<cue>.ogg`, so there is no third encoding target.
- Effects, UI cues and stings are decoded once at start into 16-bit PCM `SoundEffect`s, so a hit never decodes. There
  are 6 one-shot voices; when all are busy the oldest is stopped and reused.
- Music streams from a `VorbisReader` into 2 `DynamicSoundEffectInstance` voices (the crossfade), 16384-frame buffers
  (about 370 ms each; two queued at start, topped up to 3 by `BufferNeeded` and `Update`, about 1.1 s queued), looping by
  seeking to 0. Nothing allocates per buffer. A file that breaks while streaming (a read, seek or submit throws: a
  corrupt or truncated Ogg) stops its voice; the cue is dropped and logged once to stderr, like a missing file, and never
  throws into `Game.Tick`.
- The Director is only touched from the game thread (the API calls and `Update`); `BufferNeeded` only feeds a voice
  under that voice's lock.
- **Headless mode** (`device: false`, or no audio hardware at start, logged as `SOUND no audio device, headless`): the
  Director still runs and the player records every command in `Log` (the last 512 lines), so the checks and the log work
  on a machine with no sound card.
- Calls: `Apply` (settings), `Music`, `Cue`, `Fx`, `Raid`, and `Update` every frame (it ticks the Director only while it
  is busy and tops up the music voices).
- Taps play on `Press()` dispatch, the mouse-down edge, which is how every desktop button acts.
- The csproj needs `NVorbis` 0.10.4 (MonoGame DesktopGL 3.8.6.1 already brings it) and the `rrsfx` shared library beside
  the binary (`monogame/tools/build.py` builds it with `RRSFX_SHARED`).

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

**MonoGame** reads the same shared rules (`musicForPlayer`, `musicForHost`) and adds the wing for a Raid room:

| Page / state | Music |
| --- | --- |
| Home, Hero, Join, Mesh, Leaderboard, Claims, Prizes | player(MENU) |
| Settings | keeps the current music (no call) |
| Raid, hosting (`RaidTable`) | host(tournamentMode off, raidRunning: a room running and no results) + wing |
| Raid, `MeshSession` or the practice `RaidSession` | player(RAID, fighting: phase ROOM or BOSS and no results) + wing |
| Arena, Duel | player(ARENA) |
| Tournament (player) | player(TOURNAMENT, tourneyMatch: my match counting down or live, or watching one) |
| Booth | host(tournamentMode on, booth: done → CHAMPION, a booth match live → MATCH, else LOBBY) |

SETTINGS over a page keeps that page's music. Swift: the pure `MusicRule.player(...)` / `MusicRule.host(...)` (RRFormat
`SoundRules.swift`, tested in `SoundRulesTests`) read by `PlayerView` and `HostLobbyView` with `.onChange(initial:)`.
Cocos: `CocosMusic.choice(snapshot, behindSettings)` at `CocosReplayBridge.pushLatest` (pages: `page`, `phase`, `wing`;
the `RAID_TABLE` snapshot carries `"wing"`), and `CocosMusic.duel(...)` from the snapshot id in `publishLiveState` (a
live duel, no JSON parse per frame; id `tournament` = a tournament match).

## The cues

The eight classes use the same cast, hit and support events. When testing new cards, listen for the hit when a combo lands, a single impact for Eldritch Blast and the start of Spring Rain. Check that healing ticks remain unobtrusive during a four-player Raid. See [classes and cards](12-classes-and-cards.md) for the card combinations.

| Cue | When | Apple | Cocos | MonoGame |
| --- | --- | --- | --- | --- |
| `ui.tap` | any button press | `Tap.sound` around the actions of `PixelButton`, `MenuButton`, `TourneyActionButton` and the iPad host menu's `HostMenuButton` (on release), `ConfigPick` | `player::kit::pick` (every player-page action), `RaidPage::send` (every Raid button; not cards, targets or gestures), the mesh page, the settings sheet's dismiss | `PressButton` on the mouse-down dispatch (`Press()`); a card, target or gesture is not a button |
| `ui.back` | back | the header chevron | the action `back`; the system back only when it went somewhere (a blocked Back, during my tournament duel or at a connected Raid table, is silent: `CocosBack.systemBack`) | `BackChevron`, the Escape and B back |
| `ui.join` | this phone takes a Raid seat (the Welcome edge) | `TableClient` | `PlayerNavigation` (the table state's seat edge) | the Raid join page leaving for the table (`MeshSession` seat) |
| `ui.ready` | a duel's countdown starts (not when watching) | `ArenaClient`, `TourneyMatchClient` | `ArenaShellScene` (any COUNTDOWN edge, not `spectating`) | the Arena and tournament countdown edge (not when spectating) |
| `ui.card.pickup` / `drag` / `cast` / `return` | touch-down on a card / the drag passes 8 pt (8 dp) / a card is cast (drop or tap) / a dragged card springs back uncast | `DuelScene+Input`, `PlayerView` (Raid) | `ArenaShellScene`, `RaidPage` (a drop; cast for cards, not potions), `CocosRaidActions` (a tap-cast, `CocosRaidSound`) | `DuelInput`, `BattleView`, `DesktopGame` (a card cast: `ui.card.cast`, not potions) |
| `ui.card.draw` | each card new to a hand already showing (not a whole new hand after a reset, a new match or a new room) | `DuelScene`, `PlayerView` | `ArenaShellScene`, `RaidPage` | `DesktopGame`, a card new to a hand already showing |
| `sfx.*` | each effect event of an admitted duel input: `rrsfx::mapFx` (fire/ice/holy/poison/physical/weakness hits, block, shield, heal, knock-out, no power, power gift; a Cast plays nothing here: `ui.card.cast` comes from the screen, so one cast is one click) | `FxEngine.soundSink`, set in `FxHost` (the Arena/tournament duel and the booth's match) | beside `fx_.push` / `fx_.pushEvents` in `ArenaShellScene` | the duel effects engine's sound sink (`DesktopGame` hands it `sound.Fx`) |
| `sting.victory` / `sting.defeat` | the Arena's first result (DRAW: none); a tournament phone's match, once per match of a tournament (`TourneyResultSting`, keyed by tournament and match id, since every bracket reuses `r1m0`…; a booth correction plays nothing; nothing while watching) | `ArenaClient.finish`, `TourneyMatchClient` | `ArenaShellScene` (Arena only), `PocNetworkingLauncher` (tournament) | `ArenaSting` and `TourneyResultSting` in `DesktopGame` (Arena and tournament, as Swift) |
| `sting.youre_up` | YOU'RE UP, when the sting will be heard (`SoundSettings.stingAudible`: SOUND on, Master and Music above 0; Android also needs the media volume above 0; Apple also needs its audio engine running and the sting decoded, `SoundPlayer.stingAudible`); otherwise the system notification sound, as before: a call must be heard at a booth | `CallAlert.play()` | `CocosHaptics.callAlert` → `callAlertSound` | `MatchCall`, when the sting will be heard |

`ui.card.cast` is the Raid's `OWN_CAST` moment too: a person's cast plays it from the screen and a bot's from its send
path (Swift `TableClient`, Cocos, MonoGame `DesktopGame`). Raid moments (hits, deaths, room and run edges) are in "Raid
moments" above.

The priming list after a duel reset plays no effect sounds (the module's `InputGate` / `FxEngine`: only admitted inputs
reach the sink).

## SOUND settings and switches

SETTINGS (the Apple host and player, the Cocos player and the MonoGame desktop game) has a SOUND section after GRAPHICS:
ON / OFF, then MASTER, MUSIC and EFFECTS with − and + in steps of 10 (0…100; defaults 80 / 60 / 80), and the line "Plays
along with your own music and follows the device volume." Changes are saved and applied at once, per field: a press is
the touched field and its value stepped from the value shown (`SoundChange`, RRFormat and android/core twins;
`SettingsStore.setSound` / `PhoneSettingsStore.setSound`; MonoGame `ChangeSound`), and every other field keeps its saved
value on disk and its switched value this launch. So a launch switch on a field nobody touched is never saved, and a
SETTINGS change wins over a launch switch for its own field. Words: `SoundText` (RRFormat and android/core twins; the
words themselves are `rrsfx::word`). Saved as `HostSettings.sound` / `PhoneSettings.sound` (Swift, decoded with a
fallback per field), the keys `soundOn`, `soundMaster`, `soundMusic`, `soundEffects` (Android `PhoneSettingsStore.setSound`)
and the desktop profile's sound settings. Effect and UI cues use Effects × Master; music and stings use Music × Master
(`rrsfx::linearGain`, `categoryPctFor`).

Launch switches, for one launch, never saved (bad values are logged as `sound switch ignored: …` and ignored):

| Apple (environment) | Android (intent extra) | Effect |
| --- | --- | --- |
| `RR_SOUND=off\|on` | `--es sound off\|on` | SOUND OFF / ON |
| `RR_MUSIC=<0-100>` | `--ei music <0-100>` | the Music slider |
| `RR_SFX=<0-100>` | `--ei sfx <0-100>` | the Effects slider |
| `RR_SOUND_LOG=1` | `--ez soundLog true` | log every command |

MonoGame reads the Apple names from the environment. `RR_SOUND`, `RR_MUSIC` and `RR_SFX` go through the shared
`rrsfx_parse_on` / `rrsfx_parse_pct` on every platform; the log switch does not: Swift (both apps) and MonoGame turn the log
on only for exactly `RR_SOUND_LOG=1`, and Android reads the boolean extra `--ez soundLog`. A bad `RR_SOUND`, `RR_MUSIC`
or `RR_SFX` value is logged and ignored on every platform: Swift and MonoGame log `sound switch ignored: RR_MUSIC=150`,
Android `sound switch ignored: --ei music 150`. The Apple and Android launches apply the same rule: the switches are read once at start, shown on the
SETTINGS rows and never written to the saved settings.

## The log

With the log on, every Director command is one line, the same on all three platforms:

```
SOUND start v3 sfx.hit.fire g=0.26     (a voice starts: cue, gain)
SOUND gain v1 g=0.16                   (a fade step or a slider change)
SOUND stop v1 g=0.00                   (a music voice stops after its fade-out)
SOUND stopAll v-1 g=0.00               (SOUND OFF)
```

Apple: os_log subsystem `com.ditto.runeraid`, category `sound` (simulator: `xcrun simctl spawn <udid> log stream --level
debug --predicate 'subsystem == "com.ditto.runeraid" AND category == "sound"'`). Android: `adb logcat -s RRSound`
(with `soundLog`, the other-audio lines `other audio: media=… own=…` and `other audio -> true|false` are there too).
MonoGame: the same lines on stdout with `RR_SOUND_LOG=1`; a missing or undecodable cue file is one line on stderr
(`SOUND no file for <cue>`, `SOUND could not decode <cue>: …`) and the cue is skipped.

## The MonoGame sound check

`RuneRaid --check-sound` (from a published directory, or as one of the checks of `python3 monogame/tools/check.py`,
which runs it with the others) needs no window and no audio device:

- the C# structs match `rrsfx.h`, and the proto enum numbers the phone detector takes match what the .NET protobuf tooling
  generates (the same numbers are pinned on Swift and Kotlin);
- the shared rules load from `rrsfx` beside the binary, the catalog has its 51 cues, and every cue ships as a decodable
  Ogg (a missing or undecodable cue fails the check); the music files share one format and length;
- music starts looped and fades, SOUND OFF stops everything, a cue starts, Raid moments start their cues;
- host events from real rules JSON and the phone detector's vectors give the expected moments (the C++ vectors, copied);
- a table room queues room sounds and a practice room none, the launch switches parse, a missing cue file is skipped
  (the copies are symbolic links, or plain copies where links need a privilege);
- where this machine has an audio device, a short silent pass through MonoGame audio (the voices run at volume 0, at
  least 1 s of music is queued), and a corrupt music file is dropped without throwing;
- `DesktopGame.CheckSoundRules`: card draws, the Arena countdown's `ui.ready`, the music per page, the Arena and
  tournament stings (a match id plays once), a duel hit's effect sounds with no extra `ui.card.cast`, and a Raid State
  reaching the detector only while seated.

## Adding a cue or a music context

- **A cue:** add it to its set in `audio/<set>/<set>.json`, generate, approve by ear and install (guide 02); install
  regenerates `cpp/sfx/src/CatalogData.inc` (never edit it by hand) and copies the files into RRNet `Resources/Sound` and
  `android/player-resources/assets/sound`. Then play it by id where it happens (`SoundPlayer.shared.cue("…")` /
  `SoundPlayer::shared().cue("…")` / `CocosSound.cue("…")` / `sound.Cue("…")`), or map it in `rrsfx::mapFx` / `mapRaid`
  with a test. `SoundPlayerTests.everyCueHasAFile` fails on an Apple cue with no file, and `--check-sound` fails on a
  cue with no Ogg in the MonoGame build.
- **A music context:** add it to `rrsfx::MusicContext` and `musicFor` (with a test), the `RRSFX_MUSIC_*` numbers in
  `rrsfx.h`, and the number lists the platforms keep: Swift `MusicChoice`, Kotlin `MusicChoice` (with `CocosSoundTest`'s
  `contextNumbersMatchTheCHeader`) and the C# constants in `SoundNative.cs`. Which screen plays it is a rule in
  `cpp/sfx/rrsfx/Rules.h` (`musicForPlayer` / `musicForHost`), not in Swift, Kotlin or C#.
- **A Raid moment:** add it to `rrsfx::RaidKind` and `mapRaid`, feed it from `hostMoments` or `PhoneRaid` with a vector
  in `RaidHostTests` / `RaidPhoneTests`, and add the vector to the Swift, Kotlin and C# feeds (`RaidSoundFeedTests`,
  `RaidSoundFeedTest`, `--check-sound`).

## Tests

- `rrsfx_tests` (build-all `cpp-sfx-test`): the Director and its C API, the music, sting and settings rules
  (`RulesTests`), the Raid host and phone detectors (`RaidHostTests`, which drives a real room to pin the event type
  names, and `RaidPhoneTests`), `CApiTests.c` (the header compiled as C).
- cpp/rules `RaidEventsTest`: the three new events.
- Swift: RRFormatTests (`SoundDirectorTests`, `SoundRulesTests`, `DeviceSettingsTests`, `FxEngineTests`,
  `RaidSoundFeedTests`, `TapSoundTests`), the view tests' `SoundPlayerTests` (offline render: an effect renders sound,
  SOUND OFF renders silence, a missing file is skipped, music starts; every cue has a file).
- Kotlin: android/core `DeviceSettingsTest`, `TourneyResultStingTest`, `SoundRulesTest`, `RaidSoundFeedTest` (the same
  vectors as Swift), `OtherAudioGateTest`; android-cocos `CocosSoundTest` / `TournamentWiringTest`.
- MonoGame: `--check-sound`, `--check-settings` (graphical, runs only with `check.py --graphics`: the SOUND rows and the per-field rule), `--check-practice` (practice
  Raid sounds).

Known limits: [09 — "Game sound"](09-known-gaps.md#game-sound-2026-12-12).
