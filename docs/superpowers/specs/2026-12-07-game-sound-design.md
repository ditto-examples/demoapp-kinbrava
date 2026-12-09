# Game sound: music and sound effects — design

Date: 2026-12-07 · Branch: `game-sound` · Status: approved 2026-12-07

## Why

Rune Raid has no sound today (the only sound is the system beep in `TourneyCallAlert` when a tournament phone is
called). It is an adventure game shown at events, and it should feel like one: modern music that calls back to the
8-bit and 16-bit era of fantasy RPGs (the Final Fantasy SNES feel), and sound effects for attacks, healing, cards and the
interface.

## Goals

- Music on every device (iPad / Mac host, iPhone and iPad player, Android Cocos player), a different track per mode,
  and **its own track for each of the 13 Raid wings**.
- Sound effects for combat (attacks per element, heal, shield, block, knockout, no power, poison, power gift), cards
  (pick up, drag, cast, snap back, draw) and the interface (tap, back, join, ready).
- Volume settings on every device: Master, Music, Effects and a mute, saved, plus launch switches for tests.
- The same event plays the same sound on Apple and Android, decided in one place.
- A repeatable asset pipeline (like `tools/art`) that builds the sounds from prompt files with local models where they
  are good enough, and installs them into both apps.

## Non-goals

- Booth sound mixing: every device plays music; the staff set volumes at the booth by hand. No "only the host plays
  music" rule, no network sync of music between devices.
- No stream message or protocol change: sound is decided locally from what each device already knows.
- Voice, lyrics, spoken lines.
- Adaptive / layered music (stems that change with intensity). One loop per context.

## Anti-goals (would make this a failure even if it works)

- Sound that lags the hit it belongs to, or stutters the duel's frame rate (the iPhone 11 / iOS 27 60 fps work, and the
  Android perf gate on the Galaxy Z Fold5, must not regress).
- Audible clicks at loop seams or between tracks.
- Taking over the phone's audio: the game never stops the user's own music or podcast, and obeys the silent switch /
  media volume as a game normally does.
- Apple and Android playing different sounds for the same event.

## Constraints found in the code

- `cpp/fx` (`rrfx`) already maps every duel input to an effect `Event` with a `Kind` (`Cast, Hit, Heal, Shield, Block,
  KnockOut, NoPower, Poison, PowerGift`) and an `Element`. It is used by the Arena, tournament and watched duels on
  both platforms and by the booth's `BoothDuelScene`. AGENTS.md: new shared code goes in
  `cpp/`; Swift reaches C++ only through a C header (`include/rrfx.h`), no Swift C++ interop.
- The Cocos player is cocos2d-x v4; `cocos/audio/include` is already on the include path. Its Android `AudioEngine`
  decodes Ogg Vorbis and MP3 (not Opus).
- Apple: AVFoundation is available; Ogg is not a native format on Apple, AAC (`.m4a`) is.
- The Raid wing reaches phones and host as `Wing` in `PhaseChange.wing` / the room messages
  (`proto/runeraid/v1/messages.proto`); 13 wings are listed in `balance/balance.json` `wings`.
- Today `rrfx::map` is fed only by the duels (Arena, tournament, watched, booth). The Raid does not use it: the Cocos
  `RaidPage.cpp` uses only its motion constants, and the Swift `RaidScene` / player Raid battle not at all. Raid
  combat sounds therefore need their own input path into `cpp/sfx` (section 1b).
- Settings live in System Configuration on the host (`SystemConfigView.swift`, GRAPHICS section; saved through
  `GraphicsSetting`) and in the phones' SETTINGS page (Swift player settings; Android `PlayerNavigation.kt` /
  `SettingsSheet.cpp`, GRAPHICS under NETWORK). Launch switches follow `RR_EFFECTS` / `--es effects`.
- The release APK is already ~250 MB; the music budget is ~25–30 MB per app.

## Approaches considered

| | Approach | Trade-off |
|---|---|---|
| **A (picked)** | A shared C++ sound-rules module `cpp/sfx`; each platform plays files with its native engine | One source of truth with tests, follows the `cpp/` rule; two thin players to write |
| B | The mapping written twice, Swift and Kotlin | Faster start; drifts, against the parity rules |
| C | One shared C++ mixer (e.g. miniaudio) playing everywhere | One mixer, but a new dependency that fights `AVAudioSession` and SpriteKit, little gain |

The user picked **A**.

## Design

### 1. The rules module: `cpp/sfx` (`rrsfx`, C++17)

Pure logic, no audio I/O, beside `cpp/fx` and built and tested the same way (CMake + `ctest`, a build-all step, a
C target in the RRNet package through a directory symlink with a C header, `add_subdirectory` in the Android CMake).

- **Cue catalog:** stable string ids for every sound (`sfx.hit.fire`, `sfx.heal`, `sfx.card.cast`, `ui.tap`,
  `music.wing.crypt`, `music.arena`, `sting.victory`, …) with per-cue base gain, category (Music / Effects / Ui /
  Sting) and, for effects, variants (2–3 takes picked round-robin so repeats don't sound robotic).
- **Effects mapping:** `rrfx::Event` → cue (by `Kind`, then `Element` for hits; weakness and blocked change the cue or
  its gain). This is the one table both platforms use. UI and card cues are called by name from the screens.
- **Music selection:** a context (`Menu`, `RaidWing(wing)`, `Arena`, `TourneyLobby`, `TourneyMatch`, `Champion`, …)
  → track id, and the transition (crossfade time; stings duck the music and do not loop).
- **Voice limiting:** at most N simultaneous effects (start: 6), at most 3 of one cue, a minimum gap per cue (start:
  40 ms), so a 2v2 flurry or the backlog after a reset doesn't stack into noise. Reduced motion / effects level does not
  silence sound.
- **Mixing math:** effective gain = master × category × cue, mute, and the dB/linear curve the sliders use, so a slider
  at 50 % sounds the same on both platforms.
- Tests: mapping per `Kind`/`Element`, music per wing (every wing in `balance.json` has a track; a test fails on a new
  wing without one), limiter behaviour, gain math.

### 1b. Raid combat sounds

The Raid is in scope (user's decision). Who plays what *(designer's call, to avoid one hit sounding five times out of
step at a full table)*:

- **Each phone: its own hero.** My cast (on `Cast` sent), its outcome from `CastResult` (hit per element, weakness,
  combo, kill, heal, blocked / no power), a monster winding up on me (`Targeted`, `MonsterState.ability_target` = my
  slot + 1 or 0 = all), the hit landing on me (my `HeroState` / `hero_hp_pct` drop), loot picked up, my knockout.
- **Host: the room.** Monster and boss abilities landing, monster deaths, the boss entrance, room cleared, enrage,
  run won / lost, door vote result. Fed from the host's `RaidRoom` adapter (`RaidRules`) events, not from the wire.
- **Music on every device:** the wing track from `PhaseChange.wing`; lobby / results use the Menu track.

`cpp/sfx` gets a second input type beside `rrfx::Event`: a small `RaidCue` input (`OwnCast`, `CastOutcome`,
`Targeted`, `HitOnMe`, `MonsterAbility`, `MonsterDeath`, `BossEnter`, `RoomCleared`, `Enrage`, `RunEnd`, …) with
element and flags, mapped to cues by the same table, so Apple and Android phones agree. No proto change.

### 2. Players (thin, per platform)

- **Apple (`RRNet`, `SoundPlayer`):** `AVAudioEngine` with a small pool of `AVAudioPlayerNode`s for effects (buffers
  decoded once at launch), two music players for crossfades (looped buffer scheduling so loops are gapless).
  `AVAudioSession` category `.ambient` (respects the silent switch, mixes with the user's audio); while other audio
  plays (`secondaryAudioShouldBeSilencedHint`) the game's music is silenced and its effects keep playing. Android
  takes no audio focus and does the same with its equivalent. *(Designer's call.)* The Mac host needs no session. Fed by `FxHost` / `DuelModel.fxInputs` for duel effects, by
  the screens for UI and card cues, by navigation / `RaidScene` wing changes for music.
- **Android Cocos (`SoundPlayer.cpp`):** cocos2d-x `AudioEngine` (`preload` the effects, `play2d` with volume, a pair
  of music ids faded by a scheduled tick for crossfades). Fed from the same places `rrfx` is fed in
  `ArenaShellScene.cpp` and `RaidPage.cpp`, and from the page taps. Pause on `onPause`, resume on `onResume`.
- The Kotlin `android/core` / `android/net` side needs no audio code; settings values reach C++ the way GRAPHICS
  does today.

### 3. Settings

- Master, Music, Effects (0–100, step 10) and SOUND ON/OFF, per device, saved, applied live.
- Host: a SOUND section in System Configuration next to GRAPHICS. Phones: a SOUND section in SETTINGS (Swift player
  and Cocos `SettingsSheet`).
- Launch switches (never saved, like every `RR_*`): `RR_SOUND=off|on`, `RR_MUSIC=<0-100>`, `RR_SFX=<0-100>`;
  Android twins `--es sound off`, `--ei music 0`, `--ei sfx 0`. Test runs on lab devices default to whatever is saved;
  the lab recipes set `RR_SOUND=off` where a silent lab is wanted (builder's call per recipe).

### 4. The asset pipeline: `tools/audio`

Mirrors `tools/art`: prompts in `audio/<set>/<set>.json` (sets: `sfx`, `ui`, `music`, `stings`), raw takes kept out of
the apps, a gallery to listen and pick, an installer.

**Only free, commercially usable sources** (user's decision: Stable Audio is not cleared for Ditto, so the ttrpg-sfx
tool's Stable Audio models are not used for shipped sounds; PixelLab and paid services are not used either). Each
source's license is checked against its official LICENSE file before its first sound ships.

- **Sound effects, two sources:**
  - **MOSS-SoundEffect v2** (OpenMOSS, Apache 2.0, 48 kHz mono, up to 30 s): for impacts, spells, monsters, ambience-
    like one-shots. It is slow on a Mac (~10 s of audio in ~55 s with the MPS patch in the user's ttrpg-sfx repo,
    `moss-sfx`), which is fine for ~60 short sounds. The ttrpg-sfx repo's own scripts (trim, normalize, encode) are
    reused; only its Stable Audio models are not. Path from an env var (`TTRPG_SFX_HOME`).
  - **A procedural 8-bit generator (sfxr family)**, rendered offline by a script, for UI blips, card snaps, pickups,
    power-ups and the chip layer of stings: free, exact, repeatable from saved parameters, and on-theme for the 8-bit
    callback. (Which implementation: builder's call, MIT / public domain only.)
  - Short game sounds: 0.1–1.5 s, trimmed tight, peak-normalized, edge fades baked; MOSS's mono output stays mono.
- **Music: ACE-Step 1.5** (MIT, its own docs: native MLX backend on Apple Silicon; generated music may be used
  commercially per the model card). First an **audition round**: the Crypt theme and the Arena theme, a few takes each,
  for the user to judge by ear before the full set. Fallback if the style doesn't land: ACE-Step v1 (Apache 2.0).
  Instrumental only.
- **Style brief for every track:** modern production, 16-bit JRPG instrumentation (square / pulse leads, SNES-style
  strings, harp arpeggios, timpani, light chip percussion), instrumental, ~90–150 s, seamless loop. Per wing a mood from
  its place (Crypt: low organ and bells; Lava Forge: anvils and driving drums; Frozen Library: music-box and celesta;
  jungle wings: marimba and hand drums; boss wings — Obsidian Throne Hall, Throne Room, Thunderjaw's Crater — a boss
  battle theme; Ditto Office Cubes, the hidden one-room level with its boss, a playful boss theme *(designer's call)*).
- **Processing:** loop (crossfade tail over head, as `make-loop.sh`), loudness −18 LUFS for music, peak −1 dBFS for
  effects, then encode per platform: Apple AAC `.m4a` (~96 kbps stereo music, effects as `.caf`/LPCM or AAC), Android
  Ogg Vorbis (~q3). ~25–30 MB is a target, not a hard cap: if it runs over, loops get shorter before quality drops
  *(designer's call)*. Install into the Apple app bundles and the Cocos assets.
- **Every sound is approved by ear before it is used** (user's decision). Each set's JSON keeps, per sound, its takes
  and a `status`: `pending`, `approved` (which take) or `rejected` (with a note that feeds the next prompt). The
  gallery plays every take of a sound side by side, in the processed form the game will use (looped music plays
  through its seam), and records the choice. The installer copies **only approved takes** into the apps and fails
  if a cue the catalog needs has none, so nothing unheard ships. Generation is never part of a build.
- **Licensing recorded** per set in its JSON (model or generator, its license, version, date), and a short
  `audio/LICENSES.md`.

### Track list (first pass, 18 loops + 4 stings)

Menu · Raid: 13 wings (Crypt, Fungal Cavern, Frozen Library, Lava Forge, Obsidian Throne Hall, Great Hall, Chapel
Crypt, Throne Room, Overgrown Trail, Ruin Crossing, Temple Courtyard, Thunderjaw's Crater, Ditto Office Cubes) · Arena
duel · Tournament match (its own battle theme, a second Arena-style take; chosen 2026-12-07) · Tournament lobby · Champion fanfare (loop on the booth's done view) ·
Stings: victory, defeat / knocked out, YOU'RE UP, run start.

## Testing

- `rrsfx_tests` in build-all (becomes 14 steps) and CI's apple job.
- Players: a headless test that every cue id in the catalog has a file in each app bundle / assets; the Apple view tests
  check the player is fed (no audio output needed).
- Perf: `tools/perf` on Android in both Game Modes, and the iOS 60 fps duel check, with sound on, before done.
- Hardware: a run on the iPad host, iPhone 14, Galaxy Z Fold5 and Pixel 10a with sound on (per AGENTS.md); listen for
  lag, clicks and loop seams.

## Left to the builder

- Exact cue list and the per-cue gains (tuned by ear after the first install).
- AVAudioEngine vs `AVAudioPlayer` details, buffer formats, how the C header exposes the catalog.
- Where in each screen the UI cues fire.
- Docs: a guide section (06 or a new 11 "Sound"), AGENTS.md lines for `cpp/sfx`, `tools/audio` and the switches,
  and the `rune-raid-*` skills.
