# cpp/

C++17 code shared by the Apple, Cocos Android and MonoGame apps. New shared logic and shared words go here.

- `rules/` implements Raid, Arena, bot decisions, tournament administration and event records. The C ABI lives in `rules/include/`. MonoGame uses .NET interop, Android uses JNI, and the Apple build links the native archive. Prize code formatting and hashing inputs live in `claims/`. Rules read the shared `balance/balance.json`.
- `fx/`: the duel's effects module (`rrfx`). It maps duel inputs (Arena casts and hits, self cards, NO POWER, tournament hits and assists; heroes by slot) to effects and plays them over time: bolts, bursts, pops, shake, the per-slot HP and power tracks, the card lift, the card flight (`cardFlies`, `cardFlightAt`), the pulses, the `InputGate`, the effect words (`rrfx/Words.h`) and colours (`rrfx/Palette.h`), and the motion curves (`rrfx/Motion.h`). C++ API in `fx/rrfx/`, C API in `fx/include/rrfx.h` (the only header Swift sees). How it is used: `docs/guide/06-game-flow-and-screens.md`, "The duel scene and hit effects".
  - Android: `android-cocos/app/src/main/cpp/CMakeLists.txt` adds it with `add_subdirectory` (C++17).
  - Apple: the SwiftPM C target `RRFx` in `apple/Packages/RRNet` (`Sources/RRFx` is a directory symlink to `cpp/fx`); `FxEngine` in RRFormat wraps it. No Swift C++ interop: it would spread to every target that imports RRFormat or RRNet.
  - Standalone CMake project with its own tests (`rrfx_tests`; `tools/build-all.sh` step `cpp-fx-test`, CI's apple job):

```sh
cmake -S cpp/fx -B build/cpp-fx -DCMAKE_BUILD_TYPE=Debug && cmake --build build/cpp-fx && ctest --test-dir build/cpp-fx --output-on-failure
```

- `sfx/`: the sound rules (`rrsfx`). No audio I/O: it decides which sound plays and how loud, and the players (game-sound plan 3) play the file named by the cue id. The cue catalog (`src/CatalogData.inc`, **generated** by `tools/audio/gen_catalog.py` from the approved `audio/<set>/<set>.json`; never edit it), the effect mapping (`mapFx`: an `rrfx` event's kind and element → up to 2 cues; the kind numbers are pinned against `rrfx::Kind` by a test that links both, `rrsfx` itself never links `rrfx`), the Raid moments (`mapRaid`, `RaidKind`), music per context and per wing (`musicFor`; every wing in `balance/balance.json` must have a `music.wing.<id>` cue, a test fails otherwise), the voice limiter (`Limiter`: 6 voices, 3 of one cue, 40 ms gap; music and stings not counted) and the slider gain (`linearGain`: a slider at p % is (p/100)²). C++ API in `sfx/rrsfx/Sfx.h`, C API in `sfx/include/rrsfx.h`. `rrfx_map` (in `fx/include/rrfx.h`) hands a player the effect events to map.
  - The **Director** (`rrsfx/Director.h`) decides every music, fade, duck and SOUND OFF command; the players only carry them out.
  - The **shared sound rules** (`rrsfx/Rules.h`): music per screen (`musicForPlayer`, `musicForHost`), the Arena and tournament stings, the SOUND defaults, slider step, launch-switch parsing, `stingAudible` and the SOUND words. Swift, Kotlin and C# are thin facades over them.
  - The **Raid detectors** (`rrsfx/Raid.h`): `hostMoments` (one rules event of the room to moments, stateless) and `PhoneRaid` (one phone's messages and State edges to moments for its own hero: the prime gate, no stale room on a reconnect, kill credit). Guide 11, "Raid moments".
  - Android: added with `add_subdirectory` after `cpp/fx` (the Cocos library). Kotlin's rules reach it through `jni/SfxJni.cpp`, compiled into `librrrules` (`cpp/rules/CMakeLists.txt`, `ANDROID` or `RR_RULES_JNI`); `rrsfx` is built position-independent for that.
  - Apple: the SwiftPM C target `RRSfx` (`Sources/RRSfx` is a directory symlink to `cpp/sfx`), C header only; the `jni` directory is excluded.
  - MonoGame: `-DRRSFX_SHARED=ON` builds the shared library (`monogame/tools/build.py`); C# calls `rrsfx.h` through P/Invoke.
  - Tests (`rrsfx_tests`; build-all step `cpp-sfx-test`, which first runs `uv run tools/audio/gen_catalog.py --check`; CI's apple job):

```sh
cmake -S cpp/sfx -B build/cpp-sfx -DCMAKE_BUILD_TYPE=Debug && cmake --build build/cpp-sfx && ctest --test-dir build/cpp-sfx --output-on-failure
```
