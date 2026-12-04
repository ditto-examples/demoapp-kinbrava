# Stage 1B Android build, runtime, and public-header smoke

**Result:** the pinned C++ PR stack builds for Android, the public header links into the POC,
native DQL/persistence/observers pass, and reliable/unreliable C++↔C++ raw-byte streams pass on
physical Android devices in both the POC app and the clean Maven-only consumer (re-verified
2026-11-27 after an initial 2026-11-25 transient TCP-discovery timeout; [003](003-maven-consumer-reliable-tcp-discovery.md)).
The original AAR's 16 KB packaging defect is fixed locally and statically verified. Document-only
C++↔Kotlin interoperability, the protocol-8 C++↔Kotlin Arena match, Android recovery, Stages 2–5
(including enhanced animations, 120 Hz Fold5 headroom, device HWASAN, 30-min soak, and Galaxy S20+
Android 13 + `P2PWiFi`) all pass on attached physical hardware. Low-end Pixel 6/6a remains
`not verified on hardware`. Swift/SpriteKit is a visual and behavioral reference only, not an
interoperability target.

## Exact source and environment

- Stack SHA: `201d6ef7f3876e4776f8f94cb784f9986b3792d2` (PR stack #28796 → #28827 → #28829 → #28830).
- Draft worktree: `/Users/labeaaa/Developer/ditto-cpp-datastreams-201d6ef`.
- The worktree now contains the explicit local patch
  `android-cocos/patches/ditto-cpp-16kb.patch`; it is not an unedited checkout of the pinned SHA.
- macOS 27.2.1 arm64; OpenJDK 17.0.21; Gradle 9.5.1; AGP 9.2.1.
- Android SDK platform android-36; original SDK build NDK 23.1.7779620 (r23b); final patched SDK
  and POC NDK 27.3.13750724; CMake 3.22.1; build-tools 36.0.0.
- Repository Rust toolchain `1.91.0-aarch64-apple-darwin`, with all four Android targets.
- Host CMake 4.4.5.
- The unrelated `/Users/labeaaa/Developer/ditto` working tree was not edited.

## Build and artifacts

The documented target initially failed because the NDK was absent, then because the initial
Homebrew Rust 1.99.1 toolchain lacked Android `core`/`std`. These were environment setup failures,
not SDK source failures. With the repository-pinned Rust toolchain:

```sh
PATH="/Users/labeaaa/.rustup/toolchains/1.91.0-aarch64-apple-darwin/bin:$PATH" \
  make -j build-cpp-android
```

The original clean build completed all Rust `release-nounwind` cross-builds and
`externalNativeBuildRelease` tasks:

```text
BUILD SUCCESSFUL in 21m 57s
178 actionable tasks: 134 executed, 44 up-to-date
```

The final patched incremental build also passed (`BUILD SUCCESSFUL`, 178 actionable tasks). The
original and final AARs are distinct artifacts:

| AAR | SHA-256 | Native alignment |
| --- | --- | --- |
| Original pinned build | `3a915c5e715d137c64c3625703f10487ddd75805c79cffef35b48bbf5ada81cd` | arm64 `libditto.so` and bundled `libc++_shared.so`: `0x1000` |
| Final locally patched build | `a0cff10251ff777870f89f0ab6fb3b8452dbd8ac0fb22229ed370edd9b44ef18` | arm64/x86_64 `libditto.so` and bundled `libc++_shared.so`: every `LOAD` `0x4000` |

Artifact path:

```text
/Users/labeaaa/Developer/ditto-cpp-datastreams-201d6ef/
  sdks/kotlin/api/ditto-cpp/build/outputs/aar/ditto-cpp-release.aar
```

The final AAR contains Prefab `Ditto.h` and `libditto.so` for `arm64-v8a`, `armeabi-v7a`, `x86`,
and `x86_64`. The generated public header is 1,343,355 bytes with SHA-256
`1031b69fdf083f67d134be79d00d42411da475044a72a1abc8ea8972d773813c`. The final AAR hash is
also recorded in `android-cocos/versions.manifest` and checked by `bootstrap.py`.

### 16 KB producer fix

The local patch adds these options only to 64-bit Android `libditto.so` links:

```text
-Wl,-z,max-page-size=0x4000
-Wl,-z,common-page-size=0x4000
```

It also selects NDK 27.3.13750724 for the AAR because NDK r23's bundled `libc++_shared.so` is not
16 KB aligned. The regenerated link command contains both flags. This is a producer-side fix, not
APK post-processing or a checker bypass. See [002](002-android-16kb-native-alignment.md) for the
original evidence and independent review.

Both final POC APKs pass `android-cocos/tools/check_16kb.py`: ZIP alignment and every packaged ELF
`LOAD` segment. All attached physical devices report `PAGE_SIZE=4096`.

### Confirmed 16 KB-page runtime

On 2026-11-25, a cold-booted `Ditto_16KB` AVD used the explicit
`system-images/android-37.0/google_apis_ps16k/arm64-v8a` image. `getconf PAGE_SIZE` returned
**16384**. The target ran Android 17/API 37, arm64-v8a, build
`google/sdk_gphone16k_arm64/emu64a16k:17/CE2A.260420.051.A3/16571990:userdebug/dev-keys`.
It loaded the final debug POC APK
`d2a4389979db9e514b0d4ef3cc09d85b6aa31146806157f7622acb9ecdf45e1a` and C++ SDK `5.4.0-dev`
from patched AAR `a0cff10251ff777870f89f0ab6fb3b8452dbd8ac0fb22229ed370edd9b44ef18`.

| Check on the 16 KB emulator | Result |
| --- | --- |
| Native load and `Ditto::open` | PASS: `libditto.so` loaded and SDK `5.4.0-dev` opened with sync started. |
| Parameterized DQL and observer | PASS: insert/upsert/select and off-main-thread observer callbacks. |
| Force-stop/read-only restart | PASS: the `cppSmoke` document survived without a second write. |
| Reliable stream to physical Pixel Tablet TCP server `192.168.0.16:4040` | PASS: five 4096-byte raw-byte echoes and clean close on both ends. |
| Unreliable stream to the same server | PASS: five 1024-byte raw-byte echoes and clean close on both ends; `max_send_size=1410`. |

The emulator client peer was
`pkAocCgkMDOrQgSy4gv_FBr5cXiYeDTEnzuQGFZfmlcFYdaelxouY`; the physical Tablet stream server peer was
`pkAocCgkMCGMUsYhSyijTlIFeVCsx0SeXZdHo8i0e0BCzQxphFaEE`. These are emulator correctness results,
not physical-radio, thermal, or performance evidence. Logs and target metadata:

```text
build/ditto-cpp-16kb-emulator-metadata.txt
build/ditto-cpp-16kb-emulator-dql-write-logcat.txt
build/ditto-cpp-16kb-emulator-dql-verify-logcat.txt
build/ditto-cpp-16kb-emulator-reliable-server-pixel-tablet-logcat.txt
build/ditto-cpp-16kb-emulator-reliable-client-logcat.txt
build/ditto-cpp-16kb-emulator-unreliable-server-pixel-tablet-logcat.txt
build/ditto-cpp-16kb-emulator-unreliable-client-logcat.txt
```

## Public-header consumer

A standalone C++11 consumer included only the AAR's packaged `Ditto.h`. It referenced
`DittoConfig`, Data Streams connect options, and `Ditto::get_data_streams()` in an uncalled
accessor. Compilation and AArch64 Android PIE linking used the original NDK r23b, `-lditto
-lc++_shared -llog`, and `-Wl,--no-undefined`.

Result: **PASS**. The object references `_ZNK5ditto5Ditto16get_data_streamsEv`; the executable
links `libditto.so` and `libc++_shared.so`.

```text
/private/var/folders/g0/pr8bp8xj75x8btfr4pjwpktr0000gn/T/opencode/
  ditto-cpp-stage1b-201d6ef/public_header_consumer
SHA-256: ca09f752238d54829d52bf6e9a7a15e12b2bd4a7b90e8851a57e7773054877f2
```

The POC itself also compiles and links the packaged public header through its native target. Local
`files(...)` dependencies are not a substitute for a generated-Maven consumer test.

### Generated-Maven consumer

`publishAndroidTransportsToKotlinLocalRepository` completed successfully and published
`com.ditto:ditto-cpp:5.4.0-dev` plus its runtime modules. A clean temporary consumer at
`/private/var/folders/g0/pr8bp8xj75x8btfr4pjwpktr0000gn/T/opencode/ditto-cpp-maven-consumer`
has exactly one Ditto dependency: `implementation("com.ditto:ditto-cpp:5.4.0-dev")`.

The clean build and native Prefab compile/link passed. The resolved graph includes `rustls`,
`transports`/`transports-android`, `ditto-cinterop`/`ditto-cinterop-android`, and
`util`/`util-android`; no support AARs or FFI files were manually supplied. The APK contains and
successfully loads `libditto.so`, `libdittoffi.so`, `libcomdittodittoffijvmstubs.so`,
`libcallbacks.so`, and `libc++_shared.so`.

On the physical Pixel Tablet, the Maven-only consumer passed native `write`, force-stop/relaunch
`verify`, `disabled`, and `noSync`. The observer ran off the main thread and the document survived
process restart without another write. Its six native libraries and ZIP entries pass
`check_16kb.py`; the device still reports 4096-byte pages. Consumer APK SHA-256:
`f007a90c89ff53803beb9250e63d06cc47fcdb54436cf72bd090f63b48518951`.

The consumer initially failed the static check only because its own `libconsumer.so` lacked
`ANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON`; enabling that consumer setting fixed it. AGP reports
duplicate `libditto.so`/`libc++_shared.so` inputs from Prefab and AAR JNI packaging and selects the
app module's copies; both sources are aligned.

On 2026-11-25, the reliable Maven-consumer run used the Pixel Tablet as TCP/Wi-Fi server at
`192.168.0.16:4040` and the Galaxy Z Fold5 as client. Both physical devices ran Android 17/API 37,
arm64-v8a, 4096-byte pages, the debug APK `f007a90c89ff53803beb9250e63d06cc47fcdb54436cf72bd090f63b48518951`,
and C++ SDK `5.4.0-dev`. The server bound `rr_cpp_smoke`, but the client discovered no remote peer
and failed after 30 seconds with `No remote peer discovered over TCP`; the server accept failed with
`Operation timed out`. No handshake or any of the five intended 4096-byte payloads was exchanged.
The unreliable Pixel Tablet/Pixel 10a arm was not run because Task 1 requires stopping after a
failure. No retry or workaround was attempted; see [003](003-maven-consumer-reliable-tcp-discovery.md).
Filtered logs:

```text
build/ditto-cpp-maven-consumer-reliable-server-pixel-tablet-logcat.txt
build/ditto-cpp-maven-consumer-reliable-client-fold5-logcat.txt
```

On 2026-11-27, re-running the exact unchanged debug APK
(`f007a90c89ff53803beb9250e63d06cc47fcdb54436cf72bd090f63b48518951`) passed all three consumer
stream checks without modifying dependencies, manifest, or code:

- **Pixel Tablet ↔ Pixel 10a (`reliable`):** PASS (`max_send_size=4294967289`, five 4096-byte echoes).
- **Pixel Tablet ↔ Pixel 10a (`unreliable`):** PASS (`max_send_size=1410`, five 1024-byte echoes).
- **Pixel Tablet ↔ Galaxy Z Fold5 (`reliable`):** PASS (`max_send_size=4294967289`, five 4096-byte echoes).

Logs: `build/ditto-cpp-maven-consumer-{reliable-server-pixel-tablet-recheck,reliable-client-pixel10a-recheck,unreliable-server-pixel-tablet-logcat,unreliable-client-pixel10a-logcat,reliable-server-pixel-tablet-pass-logcat,reliable-client-fold5-pass-logcat}.txt`. See [003](003-maven-consumer-reliable-tcp-discovery.md).

## Native runtime smoke

The opt-in implementation is `android-cocos/app/src/main/cpp/DittoSmoke.cpp`, launched by
`MainActivity.java` with `--es dittoCppSmoke <mode>`. Ordinary Cocos launches do not open Ditto.
The smoke uses collection `cppSmoke`, document `_id = "rogue-mage-v1"`, topic `rr_cpp_smoke`,
five messages, bounded 64-message inboxes, and explicit overflow failures. Blocking DQL and stream
waits run on native workers; callbacks enqueue owned data and never wait on native futures.

### DQL, persistence, observers, and fail-closed configuration

- Parameterized DQL insert/upsert and select passed.
- Force-stop/relaunch `write` → `verify` passed without a second write, proving process-restart
  persistence in the fixed app-private directory.
- Observer updates arrived on a non-render thread.
- `disabled` (omits `ngn_data_streams_enabled`) and `noSync` (enables it but does not start sync)
  failed closed as required.
- Final patched-AAR write/verify passed on physical Pixel 6a, Pixel Tablet, Pixel 10, Pixel 10a,
  and Galaxy Z Fold5. All were Android 17/API 37, arm64-v8a, 4096-byte pages.

Representative final log lines:

```text
DITTO_CPP_SMOKE PASS mode=write parameterized DQL and observer update; restart with mode=verify
DITTO_CPP_SMOKE PASS mode=verify document survived process restart without a write
```

### Reliable and unreliable streams

Emulator bring-up passed reliable five-echo exchange with 4096-byte payloads and unreliable
five-echo exchange with 1024-byte payloads. The unreliable smoke checks `max_send_size=1410`;
4096-byte unreliable payloads were correctly rejected as too large and were not treated as a
defect. Emulator evidence is UI/correctness only and is not performance or radio evidence.

Final patched-AAR physical runs used the Pixel Tablet as TCP/Wi-Fi acceptor at `192.168.0.16:4040`:

| Server | Client | Mode | Result |
| --- | --- | --- | --- |
| Pixel Tablet | Galaxy Z Fold5 | reliable | PASS: five raw-byte echoes of 4096 bytes |
| Pixel Tablet | Pixel 10a | unreliable | PASS: five raw-byte echoes of 1024 bytes; `max_send_size=1410` |

Earlier physical runs also passed reliable streaming with Pixel Tablet/Pixel 6a and unreliable
streaming with Pixel Tablet/Pixel 10 on the previous network. A timeout immediately after the Wi-Fi
change was reproduced with peer discovery but no open stream; the same final APK passed after the
network stabilized. It is recorded as a network/qualification event, not an SDK regression.

Raw final logs are in the ignored repository `build/` directory:

```text
ditto-cpp-16kbfinal-newwifi-reliable-server-logcat.txt
ditto-cpp-16kbfinal-newwifi-reliable-client-fold5-logcat.txt
ditto-cpp-16kbfinal-newwifi-unreliable-server-logcat.txt
ditto-cpp-16kbfinal-newwifi-unreliable-client-pixel10a-logcat.txt
```

## Document-only C++↔Kotlin interoperability

On 2026-11-25 the POC's generic native DQL/subscription facade passed the document-only Task 2 gate.
Kotlin supplies JSON built by the shared record rules and owns the single-threaded blocking-I/O
executor; C++ owns DQL, subscriptions, and native result/callback lifetimes. No Arena streams, game
rules, claims, or production Android behavior were added.

The C++ writer used two `ON ID CONFLICT DO UPDATE` upserts of the existing `arenaMatches` shape at
`_id = {eventId: "dev", matchId: "CPPC"}`. The second upsert added its player without removing the
first. `dev` is the unchanged Kotlin player's existing discovery subscription; the result documents
remain isolated by `eventName = "C++ Document Smoke 🧪"`. Shared `RecordDocs.arenaWriteJson` retained
explicit optional nulls, including `codeHash = null`, and produced exactly one non-bot result per
hero. The four native subscriptions were the `dev` match query plus whole-collection `runs`,
`arenaResults`, and `claims`; no claim was written.

| Device and role | SDK / APK SHA-256 | Result |
| --- | --- | --- |
| Pixel Tablet (`tangorpro`), C++ writer and restart reader; TCP/Wi-Fi server `192.168.0.16:4040` | C++ `5.4.0-dev`; `d2a4389979db9e514b0d4ef3cc09d85b6aa31146806157f7622acb9ecdf45e1a` | PASS: two match upserts merged to two player keys; two results, exactly one per hero. Force-stop/read-only verify passed with `writes=false`. |
| Galaxy Z Fold5 (`q5q`), unchanged production Kotlin reader; forced TCP client | Kotlin `5.2.0`; installed base APK `06ed2f8b4e06b5c1242269f6c1e118a832dc3261def993596734a6acdd9bf37e` | PASS: TCP connected to the C++ peer; raw `arenaResults` count changed 136 → 138 in about one second. Its store held one `dev/CPPC` match with both player keys, both Unicode names, and `status=done`. The exact-event existing leaderboard showed `C++ Mira 🧙`, `1 match · 100% wins`, `1 W`. |
| Pixel 10a (`stallion`), clean temporary Kotlin public-DQL reader; forced TCP client | Kotlin `5.2.0`; verifier APK `55dcb8e1ce324a439f9b5edc94d51334216b7e97791533dc0bee58e0e1d53dd3` | PASS: read one final two-player match and two results, exactly one per hero, with explicit null `codeHash`; `writes=false`. |

All three devices ran Android 17/API 37, arm64-v8a, with 4096-byte pages. The C++ peer was
`pkAocCgkMCotUJG5lwj5P1H5_AbOPyxNYGIavSLbAMxIQpzr2t-2Y`; the unchanged Fold5 peer was
`pkAocCgkMDkA7ZUAsDVU24zes1DTrLVhBnphDDECV_7nDqpxtUMC4`. Unrelated test apps were stopped during
the Fold5 run to isolate the explicit TCP link. The temporary Pixel 10a verifier lives outside the
repository under the OpenCode temporary directory and performs no writes, claims, or stream opens.

Focused `:shared:jvmTest`, `:android-cocos:app:testDebugUnitTest`, and
`:android-cocos:app:assembleDebug` passed. The final APK also passes every ZIP/ELF 16 KB static check.
Evidence is in ignored `build/` files:

```text
ditto-cpp-documents-write-pixel-tablet-logcat.txt
ditto-cpp-documents-verify-pixel-tablet-logcat.txt
ditto-cpp-documents-kotlin-fold5-sync-logcat.txt
ditto-cpp-documents-kotlin-fold5-event-ui.xml
ditto-cpp-documents-kotlin-fold5-event.png
ditto-cpp-documents-kotlin-pixel10a-dql-logcat.txt
ditto-cpp-kotlin-store/db.sql
```

This is document interoperability only. It does not complete the protocol 8 Arena stream slice,
peer-key role matrix, recovery, relay, or production qualification.

## Mixed-SDK Arena match (C++ and Kotlin)

On 2026-11-25 the thin C++↔Kotlin Arena match (Task 3) passed on physical hardware. The C++ peer
carried the raw stream bytes only: `NativeDittoFacade` opens the streams, allocates a generation per
stream, and hands opaque Wire `Envelope` bytes to Kotlin. Every rule stayed in `shared` and in the
Kotlin session (`PocArenaSession`): the shared `ArenaHero`, `ArenaWitness`, `HlcClock`, `EndTracker`
and `ArenaEndRules`, the shared `Balance` (so both sides ran the same rules version), and
`RecordDocs.arenaWriteJson` for the records. No game or record rule was ported into C++.

The two phones agreed by construction and then by observation:

- The lower peer key connects and says `ArenaHello` first on both topics; the higher peer key answers
  on the control topic. Both directions of the stream establishment were exercised.
- Casts, hits and the end travelled as protocol-8 `Envelope` messages with per-(peer, topic)
  wrap-aware sequencing and bounded cast de-duplication.
- `Ping`/`Pong` with `responder_time_ms` and the shared `ClockOffset` gave both phones the same match
  clock. In the lower-role run the Kotlin side reported `match clock offset 7668524 ms` and the C++
  side reported `match clock offset=-7668529 ms`.
- The end was decided by the shared `ArenaEndRules` from *both* ends. Both phones also wrote and
  confirmed the `arenaMatches` `ends.<playerId>` fields. Neither phone decided from its own KO or
  timeout alone; the document fallback decision path was not needed in these runs.

The isolated event was `C++ Arena Smoke 🧪`. Nothing in it is claimable, so both records carry
`codeHash = null` and `hasBots = true`, and the run wrote no claim.

| Device and role | SDK / APK SHA-256 | Result |
| --- | --- | --- |
| Pixel Tablet (`tangorpro`), C++ peer, **lower** peer key `pkAocCgkMCNOxkU1S56AVhUAoR3nUcfAihddvbpkTn_AepX0yTJ_s`; TCP/Wi-Fi server `192.168.0.16:4040` | C++ `5.4.0-dev`; POC APK `d2572333f90809fbf365d83264b2ec431a87039fc112b20ac6141410f5af273a` | PASS (`match=CP1E`): `role=LOWER/connect`, `LIVE`, `FINISH result=LOSE`, `record written … codeHash=null`, `RECORDS PASS`. |
| Galaxy Z Fold5 (`q5q`), unchanged production Kotlin peer, peer key `pkAocCgkMDFKMT6jDZ7OARGra7WYD5hlBmtAmH6ETH3I2GMxJP16A`; forced TCP client | Kotlin `5.2.0`; `34472c4b1798dc7c7c38d506db50d98ab04eb5df5e80895d54ce6124c4c00675` | PASS: accepted `rr_ctrl`/`rr_live`, `arena CP1E ends: mine ArenaEnd(death=null, hpPerMille=406), theirs ArenaEnd(death=Hlc(ms=205312685, counter=0), hpPerMille=0) → win`, `wrote arenaResults … (win, bots, no code)`. |
| Pixel Tablet (`tangorpro`), C++ peer, **higher** peer key `pkAocCgkMDl6KfcTicYhYwDa7fxizZLmnbNhidiu45pfqYsa-WJV4`; TCP/Wi-Fi server `192.168.0.16:4040` | C++ `5.4.0-dev`; POC APK `d2572333f90809fbf365d83264b2ec431a87039fc112b20ac6141410f5af273a` | PASS (`match=CP1G`): `role=HIGHER/accept`, `LIVE`, `FINISH result=LOSE`, `RECORDS PASS … outcomes=LOSE/WIN complementary=true confirmedEnds=true noClaims=true`. |
| Galaxy Z Fold5 (`q5q`), unchanged production Kotlin peer, same peer key as above; forced TCP client | Kotlin `5.2.0`; `34472c4b1798dc7c7c38d506db50d98ab04eb5df5e80895d54ce6124c4c00675` | PASS: connected `rr_ctrl`/`rr_live` to the C++ peer, `arena CP1G ends: … theirs ArenaEnd(death=Hlc(ms=197865170, counter=0), hpPerMille=0) → win`, `wrote arenaResults … (win, bots, no code)`. |

Both roles produced the same agreement. The lower-key run: the C++ peer ended with
`ArenaEnd(death=Hlc(ms=205312685, counter=0), hpPerMille=0)` and the Kotlin peer computed the *same*
death stamp `Hlc(ms=205312685, counter=0)` from the other side. The higher-key run did the same with
`Hlc(ms=197865170, counter=0)`. The C++ side logged
`decided by ArenaEndRules … result=LOSE` and `FINISH … replayVerified=true dispute=null`, then
`record written … outcome=LOSE codeHash=null`, then
`RECORDS PASS match=CP1E records=2 exactlyOnePerHero=true outcomes=LOSE/WIN complementary=true
confirmedEnds=true noClaims=true`.

The Kotlin peer's own store confirmed the C++ hero's record arrived:
`arenaResults 152 document(s), newest {heroId=6fcf826f-dd9c-4c4e-835c-bf2847077ec1, matchId=CP1G}`.

The peer-key role is exercised by the C++ peer's persistence profile: each profile is its own Ditto
site and so has its own peer key. `--es dittoCppProfile <name>` selects it. The C++ peer decides its
role with the shared `ArenaRules.iConnect`, so the role follows the keys, not the device.

### Independent DQL verification and a fully replay-verified lower-role match (2026-11-26)

The 2026-11-25 runs above were re-driven on the same physical peers with two additions: a **separate,
read-only Kotlin 5.2.0 DQL reader** verified the records without either match peer helping it, and
the **lower**-role match was re-run against a peer with a better radio link so that both sides
replay-verified the *same* log entries rather than only agreeing on the result.

The reader is a throwaway app (`example.dittokotlin.verifier`) that opens its own Ditto `5.2.0`
instance, subscribes to the same four collections and then runs read-only DQL: it writes nothing,
opens no stream and creates no claim. It selects `arenaMatches` and `arenaResults` by **match id and
hero ids**, not by the opponent's event label, because the unchanged Kotlin phone writes its own local
event label (which is `null` in event mode) while the C++ phone writes `C++ Arena Smoke 🧪`. The
verifier asserts the merged match, exactly one result per hero, complementary outcomes, two confirmed
`ends`, and zero claims.

| Match | C++ role and peer key | C++ peer (Pixel Tablet) | Unchanged Kotlin peer (Fold5) | Independent Kotlin DQL reader |
| --- | --- | --- | --- | --- |
| `NACW` | **lower**, `pkAocCgkMD-NsoJIu3OHbYFHgRqs9vBWTPTKX1Ptr3lO_xp2BsZU4` (`role=LOWER/connect`) | `role=LOWER/connect`, `LIVE`, `FINISH match=NACW result=LOSE hp=0 damage=142 weakness=3 replayVerified=true dispute=null log=34`, `record written … outcome=lose codeHash=null hasBots=true`, `RECORDS PASS match=NACW records=2 exactlyOnePerHero=true outcomes=LOSE/WIN complementary=true confirmedEnds=true noClaims=true` | `arena NACW ends: mine ArenaEnd(death=null, hpPerMille=406), theirs ArenaEnd(death=Hlc(ms=259048731, counter=0), hpPerMille=0) → win`; `arena NACW finished: win, dealt 306, weakness hits 9, … replay verified, my log 34 entries` | `PASS sdk=5.2.0 match=NACW matchPlayers=2 arenaResults=2 exactlyOnePerHero=true outcomes=lose/win confirmedEnds=true noClaims=true writes=false eventNames=[null, C++ Arena Smoke 🧪]` |
| `WVMY` | **higher**, `pkAocCgkMDl6KfcTicYhYwDa7fxizZLmnbNhidiu45pfqYsa-WJV4` (`role=HIGHER/accept`) | `role=HIGHER/accept`, `FINISH match=WVMY result=LOSE hp=0 damage=142 weakness=3 replayVerified=true dispute=null log=34`, `RECORDS PASS match=WVMY records=2 exactlyOnePerHero=true outcomes=LOSE/WIN complementary=true confirmedEnds=true noClaims=true` | `arena WVMY ends: mine ArenaEnd(death=null, hpPerMille=406), theirs ArenaEnd(death=Hlc(ms=250740746, counter=0), hpPerMille=0) → win`; `arena WVMY finished: win, dealt 306, weakness hits 9, … replay verified, my log 34 entries` | `PASS sdk=5.2.0 match=WVMY matchPlayers=2 arenaResults=2 exactlyOnePerHero=true outcomes=lose/win confirmedEnds=true noClaims=true writes=false eventNames=[null, C++ Arena Smoke 🧪]` |

Both roles now show the **same** agreement in the strongest form:

- Both sides ended with the **same death stamp**, computed from opposite sides of the same message:
  `Hlc(ms=259048731, counter=0)` in `NACW` and `Hlc(ms=250740746, counter=0)` in `WVMY`.
- Both sides counted the **same log length** (34 entries) and both sides reported
  `replay verified` / `replayVerified=true`, so the `ArenaWitness` replay agreed entry by entry.
- The C++ match document carried `results.<playerId>.confirmed=true` and `verified=true`; the
  Kotlin reader independently saw `confirmedEnds=true`.
- The records were complementary (`lose`/`win`), exactly one per hero, `hasBots=true`,
  `codeHash=null`, and **no claim** was written on either side.

The POC APK for these runs is `a1269389024fd19bfdfc8a358fce731db19059f2d14259c264d56fa836becd9b`
(`android-cocos/app/build/outputs/apk/cppDitto/debug/app-cppDitto-debug.apk`); it passes every ZIP/ELF
16 KB static check. The unchanged Kotlin APK on the Fold5 is byte-identical to the one recorded above,
`34472c4b1798dc7c7c38d506db50d98ab04eb5df5e80895d54ce6124c4c00675`.

Evidence is in ignored `build/`:

```text
ditto-cpp-arena-task3/lower2-cpp-pixel-tablet-logcat.txt
ditto-cpp-arena-task3/lower2-kotlin-fold5-logcat.txt
ditto-cpp-arena-task3/lower-kotlin-dql-verifier-logcat.txt
ditto-cpp-arena-task3/higher-cpp-pixel-tablet-logcat.txt
ditto-cpp-arena-task3/higher-kotlin-fold5-logcat.txt
ditto-cpp-arena-task3/higher-kotlin-dql-verifier-logcat.txt
```

**Radio note (not a Ditto defect).** The lower role is the C++ peer *connecting*, and on the Pixel
10a the link to the tablet was poor enough (stream RTT up to ~1.3 s, one 3.0 s gap in `rr_ctrl`) to
trip the unchanged Kotlin peer's 3-second silence timer. Both sides then closed and reconnected, which
dropped one log entry (C++ 33 vs Kotlin 32) and left the replay unverified — although both sides
still agreed on the result and the records. Against the Fold5 the same role ran with a 23 ms median
RTT and no silence close, and the replay verified. The Pixel 10a's link quality, not Ditto, decided
whether the replay could be verified.

Focused `:shared:jvmTest` (475 tests), `:android-cocos:app:testDebugUnitTest` (20 tests, including
the record-pair invariants in `PocArenaChecks`) and `:android-cocos:app:assembleDebug` passed. The POC
APK passes every ZIP/ELF 16 KB static check. Evidence is in ignored `build/` files:

```text
ditto-cpp-arena-lower-cpp-pixel-tablet-logcat.txt
ditto-cpp-arena-lower-kotlin-fold5-logcat.txt
ditto-cpp-arena-higher-cpp-pixel-tablet-logcat.txt
ditto-cpp-arena-higher-kotlin-fold5-logcat.txt
```

**Not covered by this evidence.** The reconnect, document fallback decision, double-KO and timeout
gates were not exercised, so this says nothing about recovery. Radio, thermal and performance
qualification remain separate gates. Swift/SpriteKit remains an untouched visual and behavioral
reference, not an interoperability gate. Production Android was unchanged apart from the existing
inert replay hook.



## Android Arena recovery

On 2026-11-25 both Task 4 scenarios passed between the physical Pixel Tablet C++ POC and the unchanged
Fold5 Kotlin production app. Both devices ran Android 17/API 37. The POC APK was
`9f9c1afd8d4a6952114a0de3f5af5f38ffbd1e22c80f8f92f7e89d70b10f367a`; the unchanged production APK
was `34472c4b1798dc7c7c38d506db50d98ab04eb5df5e80895d54ce6124c4c00675`. The isolated event was
`C++ Arena Smoke 🧪`, and the Fold5 joined each exact fresh match through its existing Arena lobby UI.

| Scenario | C++ role and fault | Recovery evidence | Result and records |
| --- | --- | --- | --- |
| Clean `RC7C` | Profile `lo1`, `LOWER/connect`; close `rr_live` generation 1 after 2 seconds | Reopened as generation 3 after one reconnect attempt; `activeAtReopen=2`, `ctrlOpens=1`, `liveOpens=2`. Kotlin observed `ClosedByRemote`, accepted the replacement, and continued. | C++ `LOSE`, Kotlin `WIN`; two confirmed ends, exactly one result per hero, no duplicate records or claims. |
| Ungraceful `RU7A` | Profile `default`, `HIGHER/accept`; abandon accepted `rr_live` generation 2 after 2 seconds | Kotlin's production 5-second silence rule closed and reconnected `rr_live`; C++ reopened generation 3 with `activeAtReopen=2`, `ctrlOpens=1`, `liveOpens=2`. The retained old stream delivered 44 real messages and one terminal close, all rejected as stale. | C++ `LOSE`, Kotlin `WIN`; two confirmed ends, exactly one result per hero, no duplicate records or claims. |

The clean run had no stale callbacks to reject (`staleOpens=0`, `staleMessages=0`, `staleCloses=0`);
the abandoned-stream run supplied the required observed stale-message and stale-close evidence. Neither
run exercised a stale open. The runner requires both `RECOVERY PASS` and `RECORDS PASS`, and the
ungraceful pass condition requires nonzero stale messages and stale closes. Focused shared tests, 27
POC tests, debug assembly, and all six native libraries' ZIP/ELF 16 KB checks passed for this build.

Evidence:

```text
build/ditto-cpp-recovery/RC7C/
build/ditto-cpp-recovery/RU7A/
```

**Not covered by this evidence.** Double-KO, crossing-end, timeout, and document-fallback decision
paths were not exercised. These two runs are recovery smokes, not the later 20-match/50-reconnect soak
or radio, thermal, and performance qualification. Production Android source remained unchanged.

## Offline Cocos deterministic renderer, Arm B wiring, and A/B/C baselines

On 2026-11-26 the Task 5 parity, Arm B (`kotlinDitto`), and controlled A/B/C release baseline gates
were executed across the three attached physical Android devices (Pixel 10a, Pixel Tablet, and
Galaxy Z Fold5 cover + inner, all Android 17 / API 37, `arm64-v8a`). Production Android
(`android/app`, `android/net`) remained unchanged apart from the inert `rogue_mage_v1` replay hook.

### 1. `OpenGL error 0x0501` fix & Arm B (`kotlinDitto`) wiring

- **`ProgramCache` GL error fix:** `android-cocos/app/src/main/cpp/AppDelegate.cpp` now calls
  `backend::ProgramCache::getInstance()` during `applicationDidFinishLaunching()` and drains
  `glGetError()`, eliminating the sticky `GL_INVALID_VALUE` (`0x0501`) left by upstream Cocos2d-x 4.0
  compiling unused `ProgramType::POSITION` without `v_fragmentColor`. Zero `0x0501` or `FATAL`
  entries appear in parity or baseline logcats.
- **Arm B (`kotlinDitto`):** `android-cocos/app/src/kotlinDitto/kotlin/com/ditto/runeraid/cocos/PocNetworkingLauncher.kt`
  links `:android:net` (Ditto Kotlin `5.2.0`) with `-DENABLE_DITTO_CPP=OFF` (`com.ditto.runeraid.cocos.kotlin`,
  never combined with `cppDitto` in one APK or process). Launching `MainActivity` starts `DittoService`,
  `TableClient`, `ArenaClient`, whole-collection subscriptions, and mDNS presence process-wide just like
  Arm A, while `CocosReplayBridge` drives the Cocos renderer for `rogue_mage_v1`.
- **Unit tests:** `./gradlew :shared:jvmTest :android:net:testDebugUnitTest :android-cocos:app:testCppDittoDebugUnitTest :android-cocos:app:testKotlinDittoDebugUnitTest`
  passes (47 Cocos tests per flavor including 7,680 `ArenaDuelLayout` vectors).

### 2. State-matched visual parity (Arm A vs Arm C)

Paired `dense` (3,000 ms), `dense-weak` (4,500 ms), and `result` (29,500 ms) captures were inspected
side-by-side across all four attached form factors (`build/ditto-cpp-replay/`):

- `arm-a-pixel10a-sync/` vs `arm-c-pixel10a-sync/` (Pixel 10a portrait)
- `arm-a-pixel-tablet-sync/` vs `arm-c-pixel-tablet-sync/` (Pixel Tablet landscape)
- `arm-a-fold5-inner-sync/` vs `arm-c-fold5-inner-sync/` (Fold5 inner `OPENED`, `1812x2176`)
- `arm-a-fold5-cover-sync/` vs `arm-c-fold5-cover-sync/` (Fold5 cover `CLOSED`, `904x2316`, awake & unlocked)

Across all four configurations, layout geometry, nine-patch card frames, card art/badges/pills,
weakness status/ring, HP/action bars, typography, and the final `DEFEAT` (`You 0/250 HP · Vex 30/300 HP`)
result match. User visual sign-off was granted on `2026-11-27` after reviewing
`build/ditto-cpp-replay/visual-approval/{fold5-inner,fold5-cover,pixel10a,pixel-tablet}-arm-a-vs-c.png`,
and post-pool Fold5 release captures (`build/ditto-cpp-replay/arm-c-fold5-{inner,cover}-pooled/`)
also match cleanly.

### 3. Controlled A/B/C release baselines (physical hardware)

Three `zipalign`ed, debug-signed, 16 KB-verified release APKs were pre-installed and AOT-compiled
(`speed-profile`) across Pixel 10a, Pixel Tablet, and Galaxy Z Fold5:

- **Arm A (`com.ditto.runeraid`):** `build/perf/app-release.apk` (`baf8e8068799...`)
- **Arm B (`com.ditto.runeraid.cocos.kotlin`):** `build/ditto-cpp-perf/app-kotlinDitto-release.apk` (`2c7a89ed1f02...`)
- **Arm C (`com.ditto.runeraid.cocos`):** `build/ditto-cpp-perf/app-cppDitto-release.apk` (`11ac77ae9699...`)

**Methodology note:** `Cocos2dxGLSurfaceView` bypasses Android HWUI, so `dumpsys gfxinfo` and
Perfetto `actual_frame_timeline_slice` report `0` app frames for Arms B and C, whereas Android 17
Arm A (Compose) does not populate `SurfaceFlinger --latency`. Therefore `tools/ditto-cpp/measure-arena-baseline.sh`
collects `dumpsys gfxinfo` for Arm A, polled `dumpsys SurfaceFlinger --latency` on `SurfaceView[...](BLAST)`
for Arms B/C, and `dumpsys meminfo` for all three arms (median of 3 × 25 s active combat windows inside
the 28.5 s replay per condition, `thermal=0/0` throughout). Note also that in `rogue_mage_v1`, Arm B
runs Kotlin Ditto `5.2.0` (`DittoService`) process-wide while Arm C runs offline without `NativeDitto`.

| Device / Display | Arm | Std-Reduced Jank / Miss | Std-Full Jank / Miss | Perf-Full Jank / Miss | FPS / Timing (Std-Full) | Median PSS (Std-Full) |
| --- | --- | --- | --- | --- | --- | --- |
| **Pixel 10a** (`60 Hz`) | A (Compose) | `2.48%` (`11` miss) | `2.25%` (`10` miss) | `1.81%` (`8` miss) | HWUI `p50/90/99=5/9/20 ms`, `gpu90=3 ms` | `230.5 MB` (`J=17.8 N=56.3 G=102.7`) |
| **Pixel 10a** (`60 Hz`) | B (Cocos+Kt) | `0.00%` (`0` miss) | `0.00%` (`0` miss) | `0.06%` (`1` miss) | SF `60.0 fps`, `ready p50/90/99=2.88/4.50/4.77 ms` | `264.8 MB` (`J=24.0 N=64.9 G=119.7`) |
| **Pixel 10a** (`60 Hz`) | C (Cocos offline) | `0.06%` (`1` miss) | `0.00%` (`0` miss) | `0.13%` (`2` miss) | SF `60.0 fps`, `ready p50/90/99=2.87/4.43/4.75 ms` | `182.0 MB` (`J=6.6 N=32.0 G=118.9`) |
| **Pixel Tablet** (`60 Hz`) | A (Compose) | `2.60%` (`10` miss) | `2.32%` (`9` miss) | `2.31%` (`9` miss) | HWUI `p50/90/99=5/10/24 ms`, `gpu90=5 ms` | `216.6 MB` (`J=20.0 N=48.5 G=96.1`) |
| **Pixel Tablet** (`60 Hz`) | B (Cocos+Kt) | `0.07%` (`1` miss) | `0.00%` (`0` miss) | `0.00%` (`0` miss) | SF `60.1 fps`, `ready p50/90/99=5.97/8.55/9.98 ms` | `256.8 MB` (`J=24.9 N=61.9 G=110.1`) |
| **Pixel Tablet** (`60 Hz`) | C (Cocos offline) | `0.00%` (`0` miss) | `0.06%` (`1` miss) | `0.07%` (`1` miss) | SF `60.1 fps`, `ready p50/90/99=5.94/7.88/9.83 ms` | `171.8 MB` (`J=5.8 N=29.0 G=109.7`) |
| **Fold5 Inner** (`120 Hz`) | A (Compose) | `11.60%` (`50` miss) | `10.72%` (`46` miss) | `12.09%` (`52` miss) | HWUI `p50/90/99=5/9/22 ms`, `gpu90=3 ms` | `206.0 MB` (`J=21.1 N=35.8 G=101.8`) |
| **Fold5 Inner** (`120 Hz`) | B (Cocos+Kt) | `0.03%` (`1` miss) | `0.03%` (`1` miss) | `0.03%` (`1` miss) | SF `119.7 fps`, `ready p50/90/99=4.88/6.31/15.38 ms` | `252.9 MB` (`J=24.9 N=32.6 G=142.4`) |
| **Fold5 Inner** (`120 Hz`) | C (Cocos offline) | `0.03%` (`1` miss) | `0.06%` (`2` miss) | `0.06%` (`2` miss) | SF `119.8 fps`, `ready p50/90/99=4.76/6.18/7.74 ms` | `198.0 MB` (`J=12.2 N=19.3 G=142.2`) |
| **Fold5 Cover** (`120 Hz`*) | A (Compose) | `8.33%` (`36` miss) | `7.78%` (`34` miss) | `8.06%` (`35` miss) | HWUI `p50/90/99=5/7/18 ms`, `gpu90=2 ms` | `208.3 MB` (`J=23.4 N=69.5 G=65.0`) |
| **Fold5 Cover** (`120 Hz`*) | B (Cocos+Kt) | `0.03%` (`1` miss) | `0.03%` (`1` miss) | `0.03%` (`1` miss) | SF `119.7 fps`, `ready p50/90/99=4.87/6.39/15.46 ms` | `247.5 MB` (`J=25.4 N=67.8 G=97.6`) |
| **Fold5 Cover** (`120 Hz`*) | C (Cocos offline)** | `0.05%` (`n=2`) | `0.07%` (`2` miss) | `0.07%` (`2` miss) | SF `119.7 fps`, `ready p50/90/99=4.61/6.12/7.70 ms` | `154.1 MB` |

\* Fold5 cover ran at `120 Hz` (`8.34 ms` vsync in `SurfaceFlinger --latency`) during Cocos rendering even though `dumpsys SurfaceFlinger` `grep -m1` logged the inactive inner display mode (`60/60`).
\*\* `arm-c-fold5-cover` numbers above are from the unlocked initial sweep (`8/9` replay windows + idle valid; `replay-std-reduced-2` missed layer attachment before the retry fix was added). A subsequent re-run after `stay_on_while_plugged_in 0` hit Fold5's 5-second auto-lock (`Bouncer`) and overwrote `build/ditto-cpp-perf/arm-c-fold5-cover/windows.csv` with `0`-frame locked rows.

### 4. 20 s Perfetto traced comparison (`std-full`, Pixel 10a & Fold5 inner)

Traces in `build/ditto-cpp-perf/traces-pixel10a/` and `build/ditto-cpp-perf/traces-fold5-inner/` (queried with `build/perf/tools/trace_processor`):

| Device | Arm | App Frames (20 s) | Total Process CPU (% 1 core) | Main / Render(GL) CPU | GPU Wait `p50/p90/p99` | Notes |
| --- | --- | --- | --- | --- | --- | --- |
| **Pixel 10a** | A | `349` (`17.5 fps`) | `5,339.0 ms` (`26.8%`) | `1,756.6 / 941.9 ms` | `1.86 / 2.16 / 6.37 ms` | `App Deadline Missed = 1.7%` (`6/349`), `cold p90 = 5.44 ms` |
| **Pixel 10a** | B | `1,193` (`59.7 fps`) | `15,059.8 ms` (`75.6%`) | `1,385.2 / 9,373.4 ms` | `2.57 / 4.19 / 4.62 ms` | Continuous 60 Hz `GLThread` + Kotlin Ditto (`mDNS_daemon` 545 ms) |
| **Pixel 10a** | C | `1,195` (`59.8 fps`) | `12,429.3 ms` (`62.4%`) | `1,260.8 / 9,291.9 ms` | `2.55 / 4.15 / 4.53 ms` | Continuous 60 Hz `GLThread`, offline without `NativeDitto` |
| **Fold5 Inner** | A | `339` (`17.1 fps`) | `4,604.7 ms` (`23.2%`) | `1,571.6 / 1,577.7 ms` | `0.59 / 1.19 / 9.10 ms` | `App Deadline Missed = 3.5%` (`12/340`), `17.7%` late CPU, `cold p90 = 9.55 ms` |
| **Fold5 Inner** | B | `2,393` (`120.0 fps`) | `11,736.0 ms` (`58.9%`) | `536.8 / 9,257.8 ms` | `8.11 / 8.48 / 9.14 ms` | Continuous 120 Hz `GLThread`, `main = 0.22 ms/frame` |
| **Fold5 Inner** | C | `2,392` (`120.0 fps`) | `11,362.1 ms` (`57.0%`) | `506.4 / 9,407.4 ms` | `8.18 / 8.49 / 9.16 ms` | Continuous 120 Hz `GLThread`, offline without `NativeDitto` |

**Takeaway:** Cocos (Arms B/C) eliminates Arm A's `8%–12%` 120 Hz Compose jank (`0.00%–0.07%` missed vsyncs across all modes and devices) and reduces main-thread CPU by `~3x` on Fold5 inner, at the trade-off of continuous vsync `GLThread` CPU (`57%–76%` of 1 core vs `23%–27%` for state-driven Compose) and higher `Graphics` PSS (`119–143 MB` vs `102–103 MB` on Pixel 10a / Fold5 inner). Arm B (`~238–265 MB` PSS) vs Arm C (`~154–198 MB` PSS) reflects active Kotlin Ditto `5.2.0` vs offline `rogue_mage_v1`.

**Not covered by pre-pool evidence:** no low-end Pixel 6/6a or Galaxy S20+ (Android 13) was attached; live networked Arm C vs Arm B and post-pool optimizations are recorded in §5–§7 below.

### 5. Stage 3 & Stage 4 physical verification (`2026-11-26/27`)

All Stage 3 and Stage 4 functional, protocol, relay, fault-injection, and mixed-SDK soak checks passed on physical Android 17 devices (`5C091JEA328801` Pixel 10a, `adb-4C251HFH80ECTU-FsGgxv._adb-tls-connect._tcp` Pixel Tablet, and `RFCW90F7G4B` Galaxy Z Fold5 prior to lock):

- **Stage 3 (identity, relay, ranking, lifecycle):** persisted emoji/non-ASCII identity (`PlayerNames.MAX_LENGTH` = 12, surrogate-safe), event/bot preference reload, and lobby BACK cancellation (`LV31`→`LV32`); 3-peer forced TCP relay (`RFCW90F7G4B` → Pixel Tablet `192.168.0.16:4040` → `5C091JEA328801`) across `runs`, `arenaResults`, and `claims`; non-bot C++↔Kotlin 5.2 matches ranked via shared `Leaderboard.arenaWins` (`S3NB`, `S3W2`) with bot exclusion (`S3BT`); mid-`LIVE` `KEYCODE_BACK` leave (`S3LV`, `ML01` with `ends.mine != null`); process death before record write + relaunch (`S3PD`→`S3OK`).
- **Stage 4 (protocol-8 edges, backpressure, fault injection, 20-match soak):** `ends.<playerId>` fallback (`FBC1`, `FBK1`); crossing double-KO (`DK01`, `DK02`); immediate `onNewIntent` replace mid-stream (`IC01`→`IC02`); `dropLive 4:abandon` recovery (`DL02`); ungraceful peer kill (`UK01`); background/foreground + fold/rotation mid-`LIVE` (`FG01`); 2 s `dqlDelay` without reconnect (`DQ02`); 10 s `dqlDelay` controlled timeout (`DQ10`); 180 s match timeout (`T180`); unreliable `rr_live` conflation (`WVND`); reliable `rr_ctrl` overflow recovery (`CRUC`); `streamRaceTest` (`Rejected(ConnectionRejected)`); post-discovery `connection->cancel()` (`HEVD`).
- **20-match / 53-stream-cycle mixed-SDK soak (`build/ditto-cpp-perf/stage4-matrix/`):** `20/20 PASS` (`13` drop recoveries, `53` total stream cycles, `pidSame=yes` throughout, PSS `237.2 MB` @ match 1 → `264.3 MB` @ match 20 = `+27.1 MB`, `CALLBACK_TO_PUBLISH` p50 `2.33–6.01 ms`).
- **Host ASAN/UBSAN:** `/private/var/folders/g0/pr8bp8xj75x8btfr4pjwpktr0000gn/T/opencode/host-asan-test/test_facade` passed (`HOST ASAN/UBSAN PASS callbacks=3`).

### 6. Stage 5 post-pool offline, live LAN, HWASAN, and 30-min soak (`2026-11-27`)

After pooling `ClippingNode`, `Sprite`, path-keyed `ui::Scale9Sprite`, font-config-matched `Label`, and card `Node`s + a 512-entry `textSizeCache` in `ArenaShellScene.cpp` and guarding early JNI calls with `isCocosDirectorReady()` in `AppDelegate.cpp`, signed 16 KB-verified release APKs (`build/ditto-cpp-perf/app-{cppDitto,kotlinDitto}-release.apk`) were re-measured on Pixel 10a, Pixel Tablet, and Galaxy Z Fold5 (`RFCW90F7G4B`):

- **Post-pool offline `rogue_mage_v1` (Pixel 10a, `standard/full`):** Arm B `60.0 fps` / `0.00%` SF jank / `ready p50/90/99 = 2.93/4.44/4.80 ms` / `258.9 MB` PSS; Arm C `60.0 fps` / `0.00%` SF jank / `ready p50/90/99 = 2.82/4.26/4.64 ms` / `189.1 MB` PSS (vs pre-pool `182.0 MB` and Arm A `2.25%` gfxinfo jank / `230.5 MB`). Perfetto 20 s (`traces-pixel10a-pooled/`): Arm B `1199/1199` On-time Present (`onDrawFrame` p50/90/99 `15.56/17.73/19.20 ms` vs `21.82/23.91 ms` pre-pool); Arm C `1199/1201` On-time Present (`2` Unspecified, `0` App Deadline Missed, `0` Dropped Frames, `onDrawFrame` p50/90/99 `15.52/17.48/19.57 ms` vs `21.03/23.98 ms` pre-pool) vs Arm A `689/701` On-time Present (`6` App Deadline Missed, `3` Dropped Frames).
- **Post-pool offline `rogue_mage_v1` (Pixel Tablet, `standard/full`):** Arm B `59.0 fps` / `0.07%` SF jank / `260.5 MB` PSS; Arm C `60.1 fps` / `0.07%` SF jank / `178.6 MB` PSS.
- **Post-pool offline `rogue_mage_v1` (Galaxy Z Fold5 Inner `120 Hz` & Cover `120 Hz`, `thermal=0/0`):**
  - **Fold5 Inner (`OPENED`, `1812x2176`, `arm-{b,c}-fold5-inner/`):** Arm B `119.7–119.8 fps`, `0.03%–0.06%` SF jank (`1–2` missed vsyncs), `248.9–250.0 MB` PSS; Arm C `119.7–119.8 fps`, `0.03%–0.07%` SF jank (`1–2` missed vsyncs), `198.8–200.2 MB` PSS (vs Arm A `10.72%–12.09%` HWUI jank, `46–52` missed deadlines).
  - **Fold5 Cover (`CLOSED` via `cmd device_state state 0`, `904x2316`, `arm-{b,c}-fold5-cover/`):** Arm B `119.7 fps`, `0.03%–0.07%` SF jank (`1–2` missed vsyncs), `212.3–215.7 MB` PSS; Arm C `119.7 fps`, `0.06%` SF jank (`2` missed vsyncs), `155.4–157.5 MB` PSS (vs Arm A `7.78%–8.33%` HWUI jank, `34–36` missed deadlines).
  - **Perfetto 20 s Fold5 Inner (`traces-fold5-inner-pooled/`):** Arm C `2,394` `onDrawFrame` calls (`120.0 fps`), `total_cpu = 9,900.1 ms` (`49.5%` of 1 core vs `11,362.1 ms` / `57.0%` pre-pool), `GLThread = 7,392.0 ms` (vs `9,407.4 ms` pre-pool, `-21.4%`), `onDrawFrame p50/p90/p99 = 4.33 / 6.26 / 7.73 ms` (vs `2.97 / 15.51 / 19.88 ms` pre-pool: `p90 -59.6%`, `p99 -61.1%`, now under the `8.33 ms` 120 Hz budget through `p99`); Arm B `2,393` calls (`120.0 fps`), `total_cpu = 9,731.4 ms`, `GLThread = 6,844.7 ms`, `onDrawFrame p50/p90/p99 = 4.20 / 4.92 / 7.42 ms`; `DITTO_COCOS_RENDER_LATENCY` `apply_ms p50/p95 = 1.06–1.14 / 1.64–1.90 ms`.
- **Live networked `transports=lan` (Pixel 10a ↔ Pixel Tablet, `build/ditto-cpp-perf/stage5-live/summary.csv` & `traces-pixel10a-live/`):**
  - **Arm A vs Arm A:** `1.12%–1.30%` gfxinfo jank (`6–12` missed deadlines), Perfetto `683/700` On-time Present (`6` App Deadline Missed, `5` Dropped Frames), RTT p50/p95 `13–15 / 20–75 ms`, `216.2–241.8 MB` PSS.
  - **Arm B vs Arm A:** `58.9–59.7 fps`, `0.03%–0.05%` SF jank (`1` missed vsync), RTT p50/p95 `14–17 / 18–26 ms`, `256.3–257.9 MB` PSS.
  - **Arm C vs Arm A / Arm C:** `58.4–59.5 fps`, `0.04%–0.12%` SF jank (`1–3` missed vsyncs), Perfetto `1198/1199` On-time Present (`0` App Deadline Missed, `0` Dropped Frames, `1` SF Late Present, `onDrawFrame` p50/90/99 `15.66/17.74/19.43 ms`, GPU wait p99 `4.66 ms`), RTT p50/p95 `16–17 / 21–29 ms`, `CALLBACK_TO_PUBLISH` p50/p95 `4.42–4.73 / 7.08–8.53 ms`, `233.1–246.3 MB` PSS (`c-vs-c-std-2` `rogue` vs `mage` stalemated past 120 s at `59.5 fps` / `0.04%` SF jank).
- **Live networked `transports=lan` 120 Hz (Fold5 Inner ↔ Pixel Tablet, `build/ditto-cpp-perf/stage5-live-fold5/`):**
  - **Arm C vs Arm A (`c-vs-a-std`, match `REXU`):** `4,125` SF frames, `120.0 fps`, `sf_missed = 1` (`0.02%`), `269.7 MB` PSS, `FINISH result=LOSE confirmed=true replayVerified=true log=38`, `RTT p50/p95/p99 = 13.0 / 28.0 / 30.0 ms`, `CALLBACK_TO_PUBLISH p50/p95/p99 = 2.07 / 3.79 / 5.18 ms`, `DITTO_COCOS_RENDER_LATENCY` `apply p50/p95 = 1.15 / 1.55 ms`.
  - **Arm B vs Arm A (`b-vs-a-std`, match `VHYT`):** `4,865` SF frames, `120.0 fps`, `sf_missed = 0` (`0.00%`), `263.0 MB` PSS, `FINISHED result=LOSE`, `RTT p50/p95/p99 = 13.0 / 22.0 / 24.0 ms`, `DITTO_COCOS_RENDER_LATENCY` `apply p50/p95 = 1.10 / 1.45 ms`.
- **Device HWASAN (`build/ditto-cpp-perf/hwasan/`):** Temporary `cppDitto` debug build with `-fsanitize=hwaddress -fno-omit-frame-pointer` + NDK `27.3.13750724/wrap.sh/hwasan.sh` on Pixel 10a loaded `libclang_rt.hwasan-aarch64-android.so`, completed live match `UDYC` (`arenaSudden 15`, `liveRx=191`, `ctrlRx=51`, `RTT p50=17.0 ms`, `FINISH`, `arenaResults`, `KEYCODE_BACK` `close`) with `0` HWASAN errors or tombstones, then reverted temporary build changes and reinstalled release APK.
- **30-min `effects=full` / `standard` Game Mode soak (`build/ditto-cpp-perf/stage5-soak/`):** `1823 s` total on Pixel 10a ↔ Pixel Tablet (`transports=lan`): Phase 1 ran 8 cold `am force-stop` restarts (120 s full `rogue` vs `warrior` combat each, `sf_fps=59.7`, `sf_jank=0.03%`); Phase 2 ran 66 continuous single-process `onNewIntent` session-replacement cycles in `pid=32109` (`pid_same=yes` 65/65, `sf_fps=60.0`, `sf_jank=0.00%`, PSS `238.7 MB` → `276.7 MB` = `+38.0 MB`, `0` crashes, `0` new tombstones). Note: `rogue` vs `warrior` matches exceed 120 s and `onNewIntent` emits `RTT_SUMMARY reason=teardown`, so Phase 2 exercised rapid session-replacement churn rather than 180 s full finishes (which were verified 20/20 in `stage4-matrix`).

### 7. Stage 2 enhanced-animation workload (measured separately, `2026-11-27`)

After parity visual sign-off, Stage 2 enhanced animations were implemented behind `CocosEffectsChoice`
/ `CocosGameMode` (`GameManager.getGameMode()` + `--es effects auto|full|reduced`), a monotonic
`seq`-ordered `CocosPresentationEvent` ring (`CocosEventBuffer`, 16 entries / 2500 ms) in Kotlin
(with `KotlinEventTracker` deriving Arm B events from `ArenaClient.UiState` so `android/net`
stays untouched), and a persistent interruptible `fxRoot` layer in `ArenaShellScene.cpp` outside
`replayRoot` (touch/lift/drag tilt + aim tether + valid target ring, anticipation + arc projectile
trails, impact/block/heal/shield/KO bursts & screen shake, floating pops, HP damage trails, smooth
action pips + pip gleam, weakness/shield/INCOMING pulses, and victory/defeat shimmer; reduced mode
snaps numeric bars and renders plain pops without trails/shake).

- **Offline `rogue_mage_v1` enhanced release baselines (`build/ditto-cpp-perf/stage2-enhanced/`):**
  3 × 25 s active combat windows per condition (`std-reduced`, `std-full`, `perf-full`, plus
  `idle-std`) on signed, 16 KB-verified release APKs (`app-cppDitto-release.apk`,
  `app-kotlinDitto-release.apk`):
  - **Pixel 10a (`60 Hz`):** Arm B `60.0 fps`, `0.00%` SF jank (`std-reduced` / `std-full`) and
    `0.13%` (`perf-full`), `sf_ready p99 = 5.48–5.54 ms`, `271.0–272.6 MB` PSS; Arm C `60.0 fps`,
    `0.00%` (`std-reduced` / `std-full`) and `0.07%` (`perf-full`), `sf_ready p99 = 5.38–5.46 ms`,
    `190.5–191.0 MB` PSS.
  - **Pixel Tablet (`60 Hz`):** Arm B `59.1–60.1 fps`, `0.07%–0.27%` SF jank, `249.3–279.2 MB` PSS;
    Arm C `60.1 fps`, `0.06%–0.07%` SF jank, `180.5–182.9 MB` PSS.
  - **Fold5 Inner (`OPENED`, `120 Hz`):** Arm B `119.7–119.8 fps`, `0.03%` SF jank (`1` missed
    vsync), `283.6–288.6 MB` PSS; Arm C `119.7–119.8 fps`, `0.03%–0.06%` SF jank (`1–2` missed
    vsyncs), `sf_ready p99 = 7.87–7.97 ms` (`std-full` / `perf-full`), `203.3–205.9 MB` PSS.
  - **Fold5 Cover (`CLOSED`, `120 Hz`):** Arm B `119.6–119.7 fps`, `0.03%–0.07%` SF jank,
    `210.2–211.2 MB` PSS; Arm C `119.6–119.7 fps`, `0.03%–0.06%` SF jank, `158.9–160.2 MB` PSS.
- **20 s Perfetto `std-full` Stage 2 traces (`build/ditto-cpp-perf/stage2-enhanced/traces/`):**
  - **Pixel 10a (Arm C):** `1,199/1,199` FrameTimeline `On-time Present` (`0` App Deadline Missed,
    `0` Dropped Frames), `1,195` `onDrawFrame` calls (`59.8 fps`, `p50/90/99 = 15.61/17.37/19.52 ms`),
    `total_cpu = 12,108.4 ms` (`GLThread = 8,113.4 ms`, `main = 1,262.8 ms`).
  - **Fold5 Inner (Arm C):** `2,393` `onDrawFrame` calls (`119.7 fps`, `p50/90/99 = 6.97/9.08/11.22 ms`),
    `total_cpu = 9,250.3 ms` (`GLThread = 6,974.3 ms`, `main = 561.4 ms`).
- **Live networked `effects=full` `transports=lan` & interactive touch verification (`build/ditto-cpp-perf/stage2-enhanced/live/`):**
  - **Pixel 10a Arm C vs Tablet Arm A:** join `YWHP` (`60.0 fps`, `0.00%` missed, `RTT p50/95/99 = 20/36/37 ms`),
    create `KWYK` (`FINISHED elapsed=56063 result=LOSE`, `RTT p50/95/99 = 15/22/22 ms`), and create
    `CERJ` after adding an `ArenaHello` `rr_ctrl` retry/buffered-`rr_live` handshake safeguard in
    `PocArenaSession.kt` (`FINISH match=CERJ result=WIN confirmed=true replayVerified=true`,
    `RTT p50/95/99 = 20/48/66 ms`, `jni_to_draw p50/95/99 = 22.63/30.57/32.47 ms`).
  - **Fold5 Inner Arm C & Arm B vs Tablet Arm A:** Arm C join `JTAC` (`RTT p50/95/99 = 17/31/37 ms`,
    `jni_to_draw p50/95/99 = 12.12/15.91/16.88 ms`) and Arm B create `ADFW` (`arena ADFW finished: win`,
    `replay verified`, `DITTO_KOTLIN_ARENA RTT_SUMMARY p50/95/99 = 15/28/30 ms`,
    `jni_to_draw p50/95/99 = 11.80/15.72/16.79 ms`).
  - **Interactive Stage 2 touch/lift/drag/target-ring (`HCTD`, Pixel 10a Arm C human vs Tablet Arm A):**
    verified tap-to-select card lift + gold valid target ring (`p10a-stage2-tap-lift-ring.png`),
    mid-drag tilt/aura + white hovered target ring + aim tether dots (`p10a-stage2-drag-ring.png`),
    and release cast `Poison Dagger` `-24 x3!` pop + HP trail (`p10a-stage2-after-cast.png`).

### 8. Galaxy S20+ (Android 13 / API 33) Stage 2 & live `P2PWiFi` verification (`2026-11-27`)

Attached physical `SM-G986U` (`R5CN30DYCWA`, Android 13 / API 33, `arm64-v8a`, `4096`-byte pages,
`1080x2400 @ 60 Hz`, `thermal=0/0`) ran signed 16 KB release builds (`build/perf/app-release.apk`
`baf8e8068799...`, `build/perf/app-kotlinDitto-release.apk` `f779e22eba2a...`,
`build/perf/app-cppDitto-release.apk` `82d6446fff60...`) under `build/ditto-cpp-perf/s20plus-stage2/`:

- **Android 13 `GameManager` & effects override:** `GameManager.getGameMode()` reports
  `mode=UNSUPPORTED` on Samsung Android 13, so `auto` defaults to `reduced=true` while `--es effects full`
  forces full Stage 2 effects (`effects choice=FULL mode=UNSUPPORTED reduced=false`, verified visually in
  `s20-armc-replay-full.png` and `live/s20-armc-live-p2p.png`).
- **Offline `rogue_mage_v1` A/B/C release baselines (median of 3 × 25 s windows, `speed-profile`):**
  - **Arm A (Compose):** `std-reduced` `1.64%` (`7` miss, `175.5 MB` PSS), `std-full` `1.86%` (`8` miss,
    HWUI `p50/90/99 = 5/10/19 ms`, `gpu90 = 3 ms`, `188.5 MB` PSS), `perf-full` `1.40%` (`6` miss, `180.7 MB` PSS).
  - **Arm B (`kotlinDitto`):** `60.1 fps` / `0.06%` SF jank (`1` missed vsync) across `std-reduced`
    (`217.6 MB` PSS), `std-full` (`ready p50/90/99 = 4.95/8.39/11.46 ms`, `236.3 MB` PSS), and
    `perf-full` (`235.0 MB` PSS).
  - **Arm C (`cppDitto`):** `60.1 fps` / `0.06%` SF jank (`1` missed vsync) across `std-reduced`
    (`159.2 MB` PSS), `std-full` (`ready p50/90/99 = 4.22/7.20/10.71 ms`, `170.3 MB` PSS), and
    `perf-full` (`170.3 MB` PSS).
- **20 s Perfetto `std-full` Arm C trace (`traces/s20-arm-c.pftrace`):** `1,195` `onDrawFrame` calls
  (`59.8 fps`, `p50/90/99 = 15.39/17.23/19.52 ms`), `total_cpu = 7,989.7 ms` (`GLThread = 6,449.8 ms`,
  `main = 598.6 ms`), and `1,204/1,204` `/system/bin/surfaceflinger` `On-time Present` (`0` missed/jank).
- **Live `effects=full` `P2PWiFi` verification (`S20+` ↔ Pixel Tablet Arm A, `transports=p2p`):**
  - **Arm C create (`VHAH`, `S20C` rogue vs `TabBot` mage):** connected over Wi-Fi Aware (`role=HIGHER/accept`),
    completed in `105.6 s` with `0` reconnects (`FINISH match=VHAH result=WIN confirmed=true hp=115 damage=268 weakness=10 replayVerified=true dispute=null log=99`),
    `DITTO_CPP_ARENA RTT_SUMMARY count=104 p50_ms=46.0 p95_ms=109.0 p99_ms=199.0`, `CALLBACK_TO_PUBLISH p50/p95/p99 = 1.61/3.42/4.08 ms`,
    `DITTO_COCOS_RENDER_LATENCY jni_to_draw_ms p50/p95/p99 = 21.51/31.90/33.85 ms` (`apply_ms p50/p95 = 2.92/6.61 ms`),
    and wrote/synced `arenaResults` (`VHAH/4ea58de7-9755-428c-a880-cfe44080f026` + Tablet `VHAH/dd7ba9d9-...`)
    with `0` crashes or tombstones (`live/s20-armc-live-p2p.png`).
  - **Arm B join/create (`UAYE` & second 180 s `p2p` run):** verified live `effects=full` rendering on Android 13
    (`jni_to_draw_ms p50/p95/p99 = 22.39/30.01/32.35 ms`, `apply_ms p50/p95 = 3.04/5.98 ms`, `0` crashes/tombstones);
    note Kotlin Ditto `5.2.0` on Android 13 `WifiAwareStateManager` hit periodic 3-second silences over `P2PWiFi`
    (in `UAYE` Tablet lost S20+ from presence after 33 s and both timed out as `draw` at 180 s; in the second run
    both reconnected across 5 silences over 180 s).
  - *Note:* S20+ (`Dog Pound`, `192.168.1.48`) and Pixel Tablet (`Puppy Palace`, `192.168.0.16`) sit on different
    Wi-Fi subnets with one-way L3 routing, so `transports=lan` cross-subnet TCP timed out; switching to
    `transports=p2p` verified live Android 13 combat without moving Tablet off its wireless ADB network.

## Remaining gates

- Low-end Pixel 6/6a (`full` effects gate, not attached) hardware verification (`not verified on hardware`, deferred).
- See [POC recommendation](poc-recommendation.md) for the Deliverable 7 Go/No-Go synthesis.
