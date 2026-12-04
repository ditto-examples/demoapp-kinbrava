# 001: C++ destruction may clear Android transport state used by another Ditto instance

| Field | Value |
| --- | --- |
| Status | needs investigation |
| Severity | potentially S1; undetermined until reproduced |
| Date | 2026-11-25 |
| Classification | needs investigation; source-code concern, not a confirmed SDK defect |
| PR stack | #28796 → #28827 → #28829 → #28830 |
| Stack SHA | `201d6ef7f3876e4776f8f94cb784f9986b3792d2` |
| Base SDK SHA | `280cb83105671cbd626f9cb33f678ffbe31c0be8` (base recorded for #28796) |
| Native core/library SHA | same checkout; exact built core SHA not yet recorded |
| Upstream report | none |
| Resolution | none |

## Summary

Static source review shows that every Android C++ `Ditto` destruction calls
`ditto_sdk_transports_android_shutdown()`. That function clears process-global Android VM,
application-context, and cached-JNI-object state. A live Kotlin Ditto instance appears to use
the same state. Destroying a C++ instance may therefore break Android transports on a live
Kotlin instance in the same process.

**No Android runtime reproduction has been performed. This is not yet a bug report for the
Data Streams PRs, and there is no evidence yet that the PR stack introduced the behavior.**
The preferred POC architecture avoids mixed SDK instances; this investigation is required only
if a dual-instance document fallback is considered.

## Environment

Runtime environment is not yet applicable: no test has run. The reproduction must record device,
Android version, ABI, NDK/CMake, exact built SHAs, both SDK versions, transports, and build type.
An emulator result, if used for bring-up, must be labelled `not verified on hardware` and repeated
on physical devices before a transport/lifecycle conclusion.

## Static evidence

At stack SHA `201d6ef7f3876e4776f8f94cb784f9986b3792d2`,
`sdks/cpp/src/Ditto.cpp:162-164` contains:

```cpp
#ifdef __ANDROID__
  ditto_sdk_transports_android_shutdown();
#endif /* __ANDROID__ */
```

At the same SHA, `crates/ditto-transports-android-sys/src/lib.rs:161-168` contains:

```rust
/// Called when all instances of Ditto are shut down. This is unused today.
pub fn android_shutdown() {
    (*ANDROID_VM.lock()) = None;
    (*ANDROID_CONTEXT.lock()) = None;
    (*DITTO_JVM_OBJECTS.lock()) = None;

    debug!("android_shutdown done");
}
```

The same file defines those values as process-global statics. Source review also found Android
transport call sites that require the context and report `AndroidContextNotSet` when it is absent.
The Kotlin SDK's instance-destruction path was not found to call `android_shutdown()`.

These facts establish a plausible lifetime hazard, not the user-visible failure or its frequency.

## Expected behavior

If multiple Ditto instances with distinct persistence directories are supported in one process,
destroying one instance must not invalidate process-global state still required by another.
If that arrangement is unsupported, the SDK should explicitly reject or document it rather than
failing later with missing Android context.

## Actual behavior

Not yet measured. The predicted failure is `AndroidContextNotSet` or another transport failure
on the surviving Kotlin instance after the C++ instance is destroyed.

## Minimal reproduction

Build a small Android instrumentation test without Cocos, Data Streams, game rules, or protobuf:

1. In one process, open Kotlin Ditto with persistence directory A and start sync.
2. Verify a transport operation that requires Android context and record its peer key/presence.
3. Open C++ Ditto on the Android main thread with application context and distinct directory B.
4. Verify both instances are alive and have distinct peer keys.
5. Destroy only the C++ instance.
6. Repeat the Kotlin transport operation and attempt discovery/sync with a second physical peer.
7. Capture logs and the exact error; repeat with creation order reversed as a control.
8. Repeat after reinitializing the Kotlin instance to distinguish permanent global teardown from
   a transient transport interruption.

Controls:

- Kotlin instance alone, with no C++ object created;
- C++ instance alone, destroyed and recreated;
- two C++ instances with distinct directories, destroying one;
- same persistence directory, which must instead fail with the documented persistence lock.

Do not share a persistence directory in the supported-multi-instance test. Do not interpret the
expected directory-lock failure as this defect.

## Peer and role matrix

| Test | Local instances | Remote peer | Result |
| --- | --- | --- | --- |
| B1 | Kotlin alive; create then destroy C++ | physical Android Kotlin peer | not run |
| B2 | C++ alive; create then destroy Kotlin | physical Android C++ peer | not run |
| B3 | Kotlin and C++ alive simultaneously | each other and a third physical peer | not run |
| Control | one SDK only | physical peer | not run |

## Base-SDK comparison

Static comparison completed: the same C++ destructor call and Rust `android_shutdown()` body are
present at base SHA `280cb83105671cbd626f9cb33f678ffbe31c0be8` (`Ditto.cpp:157-159` and
`ditto-transports-android-sys/src/lib.rs:161-166`). The concern therefore predates the Data
Streams stack and must not be labelled a PR regression.

The runtime reproduction has not run on either revision. A base runtime control is still required
to establish behavior and frequency; static presence alone does not confirm the failure.

## Documented-semantics checks

- [x] The test uses separate persistence directories.
- [x] The test does not depend on Data Streams or unreliable-delivery semantics.
- [x] Android open occurs on a JVM-attached thread with the correct class loader.
- [ ] Actual support for same-process mixed-SDK instances is confirmed with Ditto reviewers.
- [ ] Transport permissions, discovery, and remote-peer health are independently verified.
- [ ] Process/activity lifecycle and destruction order are controlled and logged.

## Adversarial review

Independent review must attempt to disprove the hypothesis by checking:

1. whether the two SDK packages actually load separate copies of the Rust global state rather
   than sharing it;
2. whether the selected Kotlin transport operation truly rereads the cleared globals;
3. whether Android context is reinitialized lazily before the operation;
4. whether destruction ordering, test harness class loaders, or permissions explain the failure;
5. whether same-process mixed-SDK use is explicitly unsupported, making this a documentation or
   qualification issue rather than a runtime regression.

| Field | Value |
| --- | --- |
| Reviewer | independent adversarial architecture reviewer (`ses_debee270dffewC1dSS7ZcSb7hw`) |
| Review date | 2026-11-25 |
| Verdict | inconclusive; plausible source concern, unreproduced and not a confirmed SDK defect |

### Reviewer conclusion

The reviewer agreed that separate persistence directories solve only the store lock and do not
address duplicate identity/presence, radio/memory cost, or process-global teardown. It explicitly
kept the shutdown concern **unreproduced** and recommended the all-Kotlin networking control, or
stopping the C++ networking claim, as the default if C++ DQL fails. Dual-instance should be tried
only with Ditto confirmation and a passing hardware create/destroy/discovery test.

The review did not run the alternate explanations above or prove shared native globals in a
packaged APK. Those remain open; this report stays `needs investigation` and is not upstream-ready.

## Workaround and cost

Preferred POC design: use one C++ Ditto instance for documents, presence, and streams, with no
Kotlin Ditto SDK in the process. This avoids the suspected interaction but is not presented as a
fix for the underlying SDK lifecycle question.

Do not adopt a dual-instance fallback until this test and Ditto reviewer confirmation are complete.
Separate directories alone do not address process-global teardown, duplicate peer identity,
additional radio traffic, memory, or startup cost.

## Upstream-ready report

Not ready. An upstream report requires the minimal runtime reproduction, exact error output,
library-loading/symbol evidence, base comparison, and independent verdict. If reproduced on base
only, route it to the appropriate C++ Android lifecycle component rather than labelling it a Data
Streams PR regression.

## Resolution verification

Not applicable yet. Rerun B1/B2/B3 and the single-SDK controls against any proposed fix, then
repeat discovery, sync, background/foreground, and process-restart tests on physical hardware.
