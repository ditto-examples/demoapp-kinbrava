# Rune Raid Cocos2d-x Android player

This Android player uses Cocos2d-x v4 for drawing and touch input. Both networking flavors use the
same Kotlin Multiplatform game rules and generated messages as the Apple and Compose apps. The
SwiftUI player supplies the visual reference. See the [original experiment plan](../docs/superpowers/plans/2026-11-25-android-cocos2dx-poc.md)
for the separate renderer and SDK benchmarks.

## Current scope

- The player reads its installed art and Pixelify Sans fonts from `android/player-resources/`.
- The `cppDitto` flavor uses the pinned native Ditto SDK for networking and persistence. The
  `kotlinDitto` flavor uses the Kotlin SDK. Both install on arm64 devices alongside the Compose player.
- The deterministic `rogue_mage_v1` Arena replay exercises the renderer offline. See [REPLAY.md](REPLAY.md).
- Stages 1B–5 passed on physical Android hardware (Pixel Tablet, Pixel 10a, Galaxy Z Fold5 inner
  & cover at 120 Hz, and Galaxy S20+ Android 13 / API 33 including `P2PWiFi`), covering protocol-8
  C++↔Kotlin matches in both peer-key roles, clean/ungraceful recovery (`RC7C`, `RU7A`), 3-peer
  forced TCP relay, fault injection/20-match soak, Stage 2 parity + enhanced animations with user
  visual sign-off (`2026-11-27`), device HWASAN, 30-min soak, and the clean Maven consumer streams.
  See [`docs/ditto-cpp-datastreams/poc-recommendation.md`](../docs/ditto-cpp-datastreams/poc-recommendation.md).

## Android player UI

The Cocos player opens on the branded splash and Main screen. The Main screen uses the
SwiftUI single-column layout and switches to independently scrolling menu buttons beside
the brand in short landscape windows. Raid and Arena open their player lobbies. The
Raid's join screen shows the host code, connection status, and hero shelf. On short landscape
windows the host card and shelf scroll separately. The spellbook shares the player's existing
Kotlin roster, class catalog and name validation.
After the host seats the player, the Cocos Raid scene displays difficulty voting, connection
history, combat, treasure, and room and run results. Taps and drags go through the Kotlin
TableClient. The results screen displays a scannable prize code once the host record has synced.
Settings support human and bot play, class, skill, join code or nearest table, event naming and
effects. See [the current parity checklist](../docs/STATUS.md) for outstanding screens and tests.

The `kotlinDitto` player also plays PvP tournaments with a host, at Swift parity through phase 7 Task 6
([plan](../docs/superpowers/plans/2026-12-03-pvp-tournament-cocos-parity.md)). TOURNAMENT on the Main screen
opens one page with the lobby (1v1 REGISTER, 2v2 teams and the TEAM CODE dialog), the ladder, YOU'RE UP
with the call alert, the result card and the watch card. `CocosTournamentScreen.kt` builds it as JSON and
`TournamentPage.cpp` draws it. The 1v1 and 2v2 duel and the watched duel reuse the Arena's `ArenaShellScene`
through `CocosDuelAdapter.kt`. The flavor's `KotlinDittoTournament` connects the `CocosTournament` seam to
`TournamentClient` and `TourneyMatchClient` in `android/net`. The `cppDitto` flavor has no tournament.
Launch extras `--es tourney register|create|solo|join:CODE`, `--ez tourneyWatch true` and `--ez autoPlay true`
with `--es tourney` are read only when `MainActivity` is created afresh (`onCreate` with no saved state; a
running activity's new intent re-runs only Arena intents): force-stop the app first or use `am start -S`. Guide 06
and guide 09 ("PvP Tournament on the Cocos player") have the details and the known gaps.

The duel's hit effects (pops, bursts, bolts, shake, the HP and power tracks, the pulses and the effect words) come
from the shared C++17 module [`cpp/fx`](../cpp/README.md), which the Apple apps also use through its C header.
`app/src/main/cpp/CMakeLists.txt` adds it with `add_subdirectory` and builds `runeraid_cocos` at C++17;
`ArenaShellScene.cpp` keeps only the drawing (its `DrawNode`s and pooled labels) and calls the C++ API (`rrfx::Engine`,
`rrfx::pulse`, `rrfx/Motion.h`, which replaced `CombatMotion.h`; `RaidPage` uses it too). It takes the snapshot's
`fxInputs` (the Arena client's own events, or the tournament cores' `fxHits` through `CocosDuelAdapter`) and the
side-based `events` that the offline replay and `cppDitto` still send. The Arena replay
(`--es arenaReplay rogue_mage_v1`) is its regression check. Effect rules and words go in `cpp/fx`, not here (guide 06,
"The duel scene and hit effects"); the module's own tests run with
`cmake -S cpp/fx -B build/cpp-fx && cmake --build build/cpp-fx && ctest --test-dir build/cpp-fx`.

To build and exercise the shared renderer using the Kotlin Ditto SDK from Maven:

```sh
python3 android-cocos/tools/bootstrap.py --kotlin-only --android-x86-64
./gradlew :android-cocos:app:assembleKotlinDittoDebug :android-cocos:app:testKotlinDittoDebugUnitTest
```

The Main screen and spellbook work offline. Joining a real table or starting a match
uses the lab configuration in the ignored root `ditto.properties`. To exercise Raid rendering
without a host, install the Kotlin Ditto debug app and its instrumentation APK on a dedicated
test device. From the repository root, Gradle can install and run both with
`./gradlew :android-cocos:app:connectedKotlinDittoDebugAndroidTest`. The Raid test captures
portrait and landscape PNGs under the app's external files directory in `raid-screen-test/`.

For the lab, install the default `kotlinDitto` build alongside Compose. Its launcher is
**Kinbrava Cocos** (`com.ditto.runeraid.player`). Compose keeps its **Kinbrava Mesh**
launcher (`com.ditto.runeraid`). The two apps have separate local heroes, settings and prize
histories. Use the same lab signing key for subsequent updates to the Cocos app. Older prototype IDs, including `com.ditto.runeraid.cocos.kotlin`, keep their own local data.

## Compose installation upgrade

Build the Kotlin networking flavor with `-PcocosPlayerUpgrade=true` to use the Compose application
ID `com.ditto.runeraid`, version code 2, and the original launcher component. The launcher alias
opens the Cocos activity. Android retains the package's UID, the `runeraid` SharedPreferences
(roster, selected hero, device identity and claim history), and the Kotlin SDK's `files/ditto`
store. The upgrade package also inherits Compose’s platform-default backup configuration.
Both apps use minSdk 29 and targetSdk 36.

For the Compose baseline, run `git worktree add --detach ../kinbrava-compose 2158818` and build `:android:app:assembleDebug` in that checkout with the lab configuration. For a rehearsal, install its debug Compose APK on a disposable arm64 emulator, select a hero, and
finish a human Raid or Arena match. Wait until My Codes shows its registered prize. Disable Wi-Fi
and mobile data on that emulator so the candidate must reopen the previously synced record.
From the repository root, run the following commands with `ANDROID_HOME` set.

```sh
python3 android-cocos/tools/bootstrap.py --kotlin-only --android-x86-64
./gradlew -PcocosPlayerUpgrade=true :android-cocos:app:assembleKotlinDittoDebug
python3 android-cocos/tools/check_compose_upgrade.py emulator-5554 \
    android-cocos/app/build/outputs/apk/kotlinDitto/debug/app-kotlinDitto-debug.apk
```

The check replaces the installed debug app, launches the original component, compares the saved
roster, selection and history, and verifies that the same registered prize appears offline in
both UIs. Both APKs must use the same application ID and a compatible signing identity. A store
release also needs a version code higher than the highest published version.

The upgrade flavor targets the four Compose ABIs: `arm64-v8a`, `armeabi-v7a`, `x86` and
`x86_64`. For x86_64, the bootstrap command builds the missing Cocos v4 libraries from
SHA-256-pinned sources with the project's NDK. It also generates the matching OpenSSL, curl and
libwebsockets headers. Set `ANDROID_HOME` to the SDK with the versions below. The build uses
Git, tar, Perl, and make. Run `bootstrap.py --kotlin-only --android-x86-64 --check` to verify
the cached files offline. The other three ABIs use the original Cocos archives. To check an upgrade APK against a
universal Compose APK, run `python3 android-cocos/tools/check_16kb.py candidate.apk --upgrade-from compose.apk`.
This checks for the Cocos renderer in every original ABI as well as ZIP and ELF alignment.

## Bootstrap

Requirements: macOS, Python 3, Git, Java 17, the Android SDK, and the pinned draft C++ PR-stack
checkout. Install the native tools with the Android CLI (or Android Studio):

```sh
android sdk install ndk/23.1.7779620 ndk/27.3.13750724 cmake/3.22.1 build-tools/36.0.0
```

The original draft AAR is not 16 KB compatible. Apply the recorded producer-side patch to the exact
stack SHA, then build it. The patch adds 16 KB linker alignment for 64-bit `libditto.so` and uses an
NDK whose bundled `libc++_shared.so` is also aligned:

```sh
export DITTO_CPP_STACK=/path/to/ditto-cpp-datastreams-201d6ef
git -C "$DITTO_CPP_STACK" apply android-cocos/patches/ditto-cpp-16kb.patch
PATH="$HOME/.rustup/toolchains/1.91.0-aarch64-apple-darwin/bin:$PATH" \
  make -C "$DITTO_CPP_STACK" -j build-cpp-android
```

Install the verified artifacts and Cocos dependencies:

```sh
python3 android-cocos/tools/bootstrap.py \
  --ditto-aar "$DITTO_CPP_STACK/sdks/kotlin/api/ditto-cpp/build/outputs/aar/ditto-cpp-release.aar" \
  --ditto-ffi "$DITTO_CPP_STACK/sdks/kotlin/ditto-cinterop/build/dittoffi/android/arm64-v8a/libdittoffi.so" \
  --ditto-support-aar "$DITTO_CPP_STACK/sdks/kotlin/ditto-internal/transports/build/outputs/aar/transports-release.aar" \
  --ditto-support-aar "$DITTO_CPP_STACK/sdks/kotlin/ditto-internal/rustls/build/outputs/aar/rustls-release.aar" \
  --ditto-support-aar "$DITTO_CPP_STACK/sdks/kotlin/ditto-internal/util/build/outputs/aar/util-release.aar" \
  --ditto-support-aar "$DITTO_CPP_STACK/sdks/kotlin/ditto-cinterop/build/outputs/aar/ditto-cinterop-release.aar"
```

The bootstrap uses only the Python standard library, verifies exact source/artifact hashes, and keeps
all downloaded/generated content under ignored `android-cocos/build/`. The standalone-AAR setup must
explicitly include the support AARs: local `files(...)` dependencies discard Maven transitives. An
independent review classified the initially missing FFI/runtime classes as a consumer integration
error, not a confirmed SDK packaging defect. A clean Maven-only consumer passes dependency
resolution, native loading, DQL/restart/configuration smokes, static 16 KB checks, and reliable /
unreliable stream runs (`docs/ditto-cpp-datastreams/003-maven-consumer-reliable-tcp-discovery.md`).

To verify an existing setup without downloading:

```sh
python3 android-cocos/tools/bootstrap.py --check
```

The git-ignored root `ditto.properties` must provide `dittoDatabaseId` and `dittoOfflineLicense` for
native smoke launches. Never commit it.

## Build and inspect

From the repository root:

```sh
./gradlew :android-cocos:app:assembleCppDittoDebug :android-cocos:app:assembleCppDittoRelease
python3 android-cocos/tools/check_16kb.py \
  android-cocos/app/build/outputs/apk/cppDitto/debug/app-cppDitto-debug.apk
python3 android-cocos/tools/check_16kb.py \
  android-cocos/app/build/outputs/apk/cppDitto/release/app-cppDitto-release-unsigned.apk
```

Both APKs pass ZIP alignment and ELF `PT_LOAD` checks for every packaged native library after the
patch. A cold-booted Android 17/API 37 arm64 emulator confirmed `PAGE_SIZE=16384` and passed native
load, DQL/restart, and both raw-byte stream modes. Physical devices used for those regression runs
report 4096-byte pages; emulator results remain correctness evidence, not hardware performance or
radio evidence.

The release build is intentionally unminified during the POC. Install a debug build for UI/correctness
checks:

```sh
./gradlew :android-cocos:app:installCppDittoDebug
adb shell am start -n com.ditto.runeraid.cocos/.MainActivity
```

The scene logs `RuneRaidCocos` touch, inset, surface, and lifecycle events. Touch, rotation,
fold-sized recreation, ordinary background/foreground, and forced EGL recreation have passed on the
emulator. Physical replay passes cover the Fold5 inner and awake/unlocked cover displays, Pixel 10a
portrait/landscape, Pixel Tablet landscape, and Galaxy S20+ (Android 13), including font scale 1.3
cases. Repeated launch and activity/EGL recreation preserve the active replay. Emulator results are
not performance, radio, thermal, or hardware-validation evidence.

For a one-shot forced activity/EGL recreation diagnostic:

```sh
adb shell am start -S -n com.ditto.runeraid.cocos/.MainActivity --ez cocosEglRecreate true
```

## Native Ditto smokes

Run each mode with a force-stop/start so `verify` proves process-restart persistence without writing:

```sh
adb shell am start -S -n com.ditto.runeraid.cocos/.MainActivity --es dittoCppSmoke write
adb shell am start -S -n com.ditto.runeraid.cocos/.MainActivity --es dittoCppSmoke verify
adb shell am start -S -n com.ditto.runeraid.cocos/.MainActivity --es dittoCppSmoke disabled
adb shell am start -S -n com.ditto.runeraid.cocos/.MainActivity --es dittoCppSmoke noSync
adb logcat -d -s RuneRaidCocos
```

`disabled` omits `ngn_data_streams_enabled`; `noSync` enables it but deliberately does not start sync.
Both must fail closed. DQL and stream waits run on a native worker, never on the Cocos render thread.
Callbacks use bounded queues.

For two emulators, start `reliableServer` or `unreliableServer` on the first, then the matching client
on the second. The server listens on TCP 4040 and the client defaults to `10.0.2.2:4040`; set
`adb -s <server> forward tcp:4040 tcp:4040` first. On physical devices, pass the server's actual
Wi-Fi address instead:

```sh
adb -s <client> shell am start -S -n com.ditto.runeraid.cocos/.MainActivity \
  --es dittoCppSmoke reliableClient --es dittoCppTcpServer 192.168.1.75:4040
```

Use `unreliableServer`/`unreliableClient` for the other arm. Reliable sends five 4096-byte echoes;
unreliable sends five 1024-byte echoes and checks `max_send_size`. These are raw-byte C++↔C++ tests,
not mixed-SDK Arena interoperability.

## Arena recovery smoke

The POC binds both Arena topics; the lower peer key connects. `--es dittoCppRecovery <seconds>:close`
closes its current `rr_live` generation and exercises connector recovery. `<seconds>:abandon` instead
retains that native stream without closing it, retires its generation locally, and leaves the peer to
detect the half-open stream. `rr_ctrl` remains up. The abandoned stream's real old-generation messages
and terminal close must be rejected and logged before the ungraceful scenario can pass.

Use the physical runner with a fresh match ID; it selects the required complementary roles and fails
if either the recovery or record marker is absent:

```sh
zsh tools/ditto-cpp/run-arena-recovery.sh clean <fresh-id> RFCW90F7G4B
zsh tools/ditto-cpp/run-arena-recovery.sh ungraceful <fresh-id> RFCW90F7G4B
```

The clean run uses C++ profile `lo1` (lower/connect); the ungraceful run uses `default`
(higher/accept). Both use the unchanged Fold5 Kotlin app and event `C++ Arena Smoke 🧪`. Logs and
metadata are written under ignored `build/ditto-cpp-recovery/<match-id>/`. These controls are POC-only;
production Android has no new recovery hook.

## Native variants

The planned arms remain separate:

- **A:** existing Compose/Kotlin player.
- **B:** Cocos renderer with the existing Kotlin Ditto/StreamHub control.
- **C:** Cocos renderer with one C++ Ditto instance for documents, presence, and streams.

Arms B and C must never be combined in one APK or process. Arm C must not depend on `:android:net`;
it uses `:shared` and `:android:proto` only. Stages 1C–5 (including C++↔Kotlin matches, recovery,
3-peer relay, Stage 2 parity + enhanced animations, Fold5 120 Hz cover/inner, Galaxy S20+ Android 13,
controlled A/B/C release measurements, HWASAN, and 30-min soak) are complete on attached hardware;
Pixel 6/6a low-end hardware was deferred (`not verified on hardware`). See
[`docs/ditto-cpp-datastreams/poc-recommendation.md`](../docs/ditto-cpp-datastreams/poc-recommendation.md).
