# 002: Draft Android C++ AAR shipped native libraries without 16 KB ELF alignment

| Field | Value |
| --- | --- |
| Status | resolved locally; upstream fix not committed |
| Severity | S1 for a 16 KB-page Android target; 4 KB targets unaffected |
| Date | 2026-11-25 |
| Classification | confirmed SDK defect |
| PR stack | #28796 → #28827 → #28829 → #28830 |
| Stack SHA | `201d6ef7f3876e4776f8f94cb784f9986b3792d2` |
| Base SDK SHA | not runtime-compared; this is not classified as a PR regression |
| Native core/library SHA | same checkout; original and rebuilt AAR hashes below |
| Upstream report | none |
| Resolution | local producer patch `android-cocos/patches/ditto-cpp-16kb.patch`; static and confirmed 16 KB emulator runtime verification passed |

## Summary

The original draft Android C++ AAR at the pinned stack SHA contained an arm64 `libditto.so`
whose ELF `PT_LOAD` segments used `0x1000` alignment. Its bundled NDK r23
`libc++_shared.so` also used `0x1000`. The POC's APK checker correctly rejected the former;
the latter was initially masked when AGP selected the POC's aligned NDK 27 STL copy.

The local producer fix adds 16 KB `max-page-size` and `common-page-size` link options for
64-bit Android `libditto.so`, and builds the AAR with NDK `27.3.13750724` so its bundled STL is
aligned too. The rebuilt AAR and both POC APKs pass static ELF/ZIP checks. A later cold-booted
Android 17 arm64 `google_apis_ps16k` emulator reported `PAGE_SIZE=16384` and passed native load,
DQL/restart, and both stream modes; see [Stage 1B](stage1b-android-build.md#confirmed-16-kb-page-runtime).

## Environment

| Field | Value |
| --- | --- |
| Device and ABI | Static AAR/APK inspection; runtime regression on Pixel 6a, Pixel Tablet, Pixel 10, Pixel 10a, and Galaxy Z Fold5, all arm64-v8a |
| Android version | Android 17 / API 37 on the physical runtime devices |
| Build type | Draft SDK release AAR; POC debug and unminified release APKs |
| NDK / CMake / compiler | Original AAR: NDK 23.1.7779620; fixed AAR: NDK 27.3.13750724; CMake 3.22.1; Android Clang |
| C++ SDK | `5.4.0-dev`, stack `201d6ef7f3876e4776f8f94cb784f9986b3792d2` plus the local patch |
| Peer SDK and version | C++↔C++ raw-byte smoke only; Android Kotlin interoperability not run in this report |
| Transports | Physical TCP/Wi-Fi stream smoke; small-peers mode with offline license |
| Topics and reliability | `rr_cpp_smoke`; reliable and unreliable |
| Payload and rate | Five echoes; reliable 4096 bytes, unreliable 1024 bytes |
| System parameters | `ngn_data_streams_enabled=true`; default `ngn_sync_enabled`; sync started |

The original runtime regression results above are physical-hardware results. Those devices report
`getconf PAGE_SIZE = 4096`. The subsequent 16 KB emulator runtime is recorded separately in Stage 1B.

## Expected behavior

Every 64-bit native shared library delivered for Android 16 KB-page support must have compatible
ELF load-segment alignment, and the AAR must not rely on a consumer happening to replace one of
its bundled libraries. Android's 16 KB guidance for NDK r27 and lower includes both
`-Wl,-z,max-page-size=16384` and `-Wl,-z,common-page-size=16384`.

## Actual behavior

Original AAR:

```text
SHA-256 3a915c5e715d137c64c3625703f10487ddd75805c79cffef35b48bbf5ada81cd
arm64 libditto.so:       PT_LOAD alignment 0x1000
arm64 libc++_shared.so:  PT_LOAD alignment 0x1000
```

The POC initially failed `tools/check_16kb.py` on `lib/arm64-v8a/libditto.so`; ZIP alignment
passed independently. After only the `libditto.so` link fix, independent review found that the
AAR's own `libc++_shared.so` was still `0x1000`, even though the POC APK passed by using its own
NDK 27 STL.

Fixed AAR:

```text
SHA-256 a0cff10251ff777870f89f0ab6fb3b8452dbd8ac0fb22229ed370edd9b44ef18
arm64 and x86_64 libditto.so:       every PT_LOAD alignment 0x4000
arm64 and x86_64 libc++_shared.so:  every PT_LOAD alignment 0x4000
```

## Minimal reproduction

1. Check out the exact pinned stack and build the unpatched Android AAR with
   `make -j build-cpp-android`.
2. Extract `jni/arm64-v8a/libditto.so` and `jni/arm64-v8a/libc++_shared.so` from the AAR.
3. Run `llvm-readelf -lW` on each and inspect every `LOAD` line.
4. Observe `0x1000` alignment without any Cocos, JNI session, game, or protobuf code.
5. Apply `android-cocos/patches/ditto-cpp-16kb.patch`, rebuild, and repeat; observe `0x4000`.
6. Run `android-cocos/tools/check_16kb.py` against both final POC APKs to check every packaged
   native library and ZIP alignment.

This is a producer/build reproduction, not a claim that the Data Streams public API caused the
alignment. No base-SDK runtime comparison was needed to establish the packaging defect, and no
PR-regression claim is made.

## Peer and role matrix

| Local | Remote | Binder / connector | Topic | Result |
| --- | --- | --- | --- | --- |
| C++ Pixel Tablet | C++ Galaxy Z Fold5 | Tablet / Fold5 | `rr_cpp_smoke`, reliable | PASS, five 4096-byte echoes |
| C++ Pixel Tablet | C++ Pixel 10a | Tablet / Pixel 10a | `rr_cpp_smoke`, unreliable | PASS, five 1024-byte echoes; `max_send_size=1410` |
| C++ Pixel Tablet | C++ 16 KB emulator | Tablet / emulator | `rr_cpp_smoke`, reliable | PASS, five 4096-byte echoes |
| C++ Pixel Tablet | C++ 16 KB emulator | Tablet / emulator | `rr_cpp_smoke`, unreliable | PASS, five 1024-byte echoes; `max_send_size=1410` |
| C++ | Android Kotlin 5.2 | not run in this report | Arena topics | not run in this report |

An earlier run on the old Wi-Fi network timed out after peer discovery. Repeating the same final
APK after the network change passed; that transient network result is not evidence of an SDK
regression.

## Evidence

- Original source: `sdks/cpp/CMakeLists.txt` had no Android 16 KB link option; generated
  `build.ninja` had no `max-page-size` flag.
- Local patch: `sdks/cpp/CMakeLists.txt` adds both flags only for `arm64-v8a` and `x86_64`;
  `sdks/kotlin/api/ditto-cpp/build.gradle.kts` selects NDK 27.3.13750724.
- Final generated link command contains `-Wl,-z,max-page-size=0x4000` and
  `-Wl,-z,common-page-size=0x4000`.
- Final AAR SHA-256: `a0cff10251ff777870f89f0ab6fb3b8452dbd8ac0fb22229ed370edd9b44ef18`.
- Final POC debug and release APKs: `check_16kb.py` PASS for ZIP and every ELF `LOAD` segment.
- Final physical DQL write/restart-verify PASS on Pixel 6a, Pixel Tablet, Pixel 10, Pixel 10a,
  and Galaxy Z Fold5; observer callbacks were off the render thread.
- Final physical reliable/unreliable stream logs are under the ignored `build/` directory as
  `ditto-cpp-16kbfinal-newwifi-*-logcat.txt`.

## Adversarial review

| Field | Value |
| --- | --- |
| Reviewer | Independent adversarial reviewer `ses_deb71f9aaffeIWpIGzobaTA0SC` |
| Review date | 2026-11-25 |
| Verdict | Confirmed SDK build/packaging defect; minimal producer fix was correct but initially incomplete |

### Strongest alternate explanations

1. POC relinking, stale APK contents, or ZIP alignment could explain a bad `libditto.so`.
2. The NDK-provided STL, rather than the C++ target, could remain misaligned after the link fix.
3. Static ELF alignment could be mistaken for proof of runtime 16 KB compatibility.

### Tests or source evidence that eliminate them

Direct inspection of the original AAR and regenerated producer `build.ninja` established that the
flag was absent upstream and present after the local patch. Direct inspection of every AAR JNI
copy found the separate STL problem. The final check covers every native library in both APKs.
The reviewer explicitly required a real 16384-page runtime test before making that stronger claim.

### Reviewer conclusion

The original alignment is an SDK build/packaging defect, not a POC issue. The final local patch
addresses both native libraries in the AAR. Runtime page-size assumptions and an actual 16 KB
device/emulator remain unqualified.

## Workaround and cost

The POC uses the locally patched AAR recorded in `versions.manifest`; it does not post-process or
relink `libditto.so`. The patch is a maintenance cost and must be upstreamed or carried explicitly
when the draft stack changes. NDK 27 changes the producer toolchain and bundled STL, so the 4 KB
runtime regression matrix was rerun. No credentials or application secrets are in the patch.

## Upstream-ready report

**Title:** Android C++ AAR needs 16 KB alignment for `libditto.so` and bundled STL.

At stack `201d6ef7f3876e4776f8f94cb784f9986b3792d2`, the release AAR's arm64
`libditto.so` and NDK r23 `libc++_shared.so` have `PT_LOAD` alignment `0x1000`. Add
`-Wl,-z,max-page-size=0x4000` and `-Wl,-z,common-page-size=0x4000` to the 64-bit Android
`libditto.so` link and use an aligned NDK/STL. The rebuilt arm64/x86_64 libraries all report
`0x4000`; static APK checks and 4 KB physical DQL/stream regression tests pass. A true 16 KB
runtime test remains outstanding.

## Resolution verification

Local resolution is verified statically and by 4 KB runtime regression only. Before closing the
upstream issue, run the same AAR inspection from a clean build, install on a confirmed
`PAGE_SIZE=16384` target, load the library, open Ditto, execute DQL, and run both stream modes.
Mixed-SDK interoperability, reconnect/disappearance recovery, stress/soak, radio, thermal, and
performance remain separate gates.
