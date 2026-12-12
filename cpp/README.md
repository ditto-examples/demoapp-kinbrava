# cpp/

C++17 code shared by the Apple, Cocos Android and MonoGame apps. New shared logic and shared words go here.

- `rules/` implements Raid, Arena, bot decisions, tournament administration and event records. The C ABI lives in `rules/include/`. MonoGame uses .NET interop, Android uses JNI, and the Apple build links the native archive. Prize code formatting and hashing inputs live in `claims/`. Rules read the shared `balance/balance.json`.
- `fx/`: the duel's effects module (`rrfx`). It maps duel inputs (Arena casts and hits, self cards, NO POWER, tournament hits and assists; heroes by slot) to effects and plays them over time: bolts, bursts, pops, shake, the per-slot HP and power tracks, the card lift, the pulses, the `InputGate`, the effect words (`rrfx/Words.h`) and colours (`rrfx/Palette.h`), and the motion curves (`rrfx/Motion.h`). C++ API in `fx/rrfx/`, C API in `fx/include/rrfx.h` (the only header Swift sees). How it is used: `docs/guide/06-game-flow-and-screens.md`, "The duel scene and hit effects".
  - Android: `android-cocos/app/src/main/cpp/CMakeLists.txt` adds it with `add_subdirectory` (C++17).
  - Apple: the SwiftPM C target `RRFx` in `apple/Packages/RRNet` (`Sources/RRFx` is a directory symlink to `cpp/fx`); `FxEngine` in RRFormat wraps it. No Swift C++ interop: it would spread to every target that imports RRFormat or RRNet.
  - Standalone CMake project with its own tests (`rrfx_tests`; `tools/build-all.sh` step `cpp-fx-test`, CI's apple job):

```sh
cmake -S cpp/fx -B build/cpp-fx -DCMAKE_BUILD_TYPE=Debug && cmake --build build/cpp-fx && ctest --test-dir build/cpp-fx --output-on-failure
```
