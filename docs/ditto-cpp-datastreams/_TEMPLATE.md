# <number>: <short, observable title>

| Field | Value |
| --- | --- |
| Status | needs investigation |
| Severity | S1 / S2 / S3 / undetermined |
| Date | YYYY-MM-DD |
| Classification | confirmed SDK defect / PR regression / application defect / documented behavior / needs investigation |
| PR stack | #28796 → #28827 → #28829 → #28830 |
| Stack SHA | `201d6ef7f3876e4776f8f94cb784f9986b3792d2` |
| Base SDK SHA | `<sha>` |
| Native core/library SHA | `<sha, or same>` |
| Upstream report | `<PR comment/issue link, or none>` |
| Resolution | `<commit and verification, or none>` |

## Summary

One paragraph describing the observable behavior. Do not call the behavior an SDK defect until
the reproduction and adversarial-review sections support that classification.

## Environment

| Field | Value |
| --- | --- |
| Device and ABI | `<model, arm64-v8a/etc.>` |
| Android version | `<version/API>` |
| Build type | `<debug/release; sanitizers>` |
| NDK / CMake / compiler | `<exact versions>` |
| C++ SDK | `<version and SHA>` |
| Peer SDK and version | `<Android C++/Kotlin, version and SHA>` |
| Transports | `<BLE/LAN/P2P/TCP; small-peers/server>` |
| Topics and reliability | `<topic, reliable/unreliable>` |
| Payload and rate | `<bytes, messages/sec, duration>` |
| System parameters | `<non-secret values>` |

State explicitly whether this ran on physical hardware. Emulator-only evidence must be labelled
`not verified on hardware`.

## Expected behavior

Quote or link the public API contract and state the expected result.

## Actual behavior

State the observed result, exact error text, frequency, and whether the failure is deterministic.

## Minimal reproduction

1. `<smallest public-API setup>`
2. `<action>`
3. `<observed result>`

Include the smallest complete source snippet or link to a test commit. Remove Cocos first and
then JNI/session code where possible. Do not substitute the full game for a minimal reproduction.

```cpp
// Minimal public C++ API reproduction.
```

## Peer and role matrix

| Local | Remote | Binder / connector | Topic | Result |
| --- | --- | --- | --- | --- |
| `<C++>` | `<C++>` | `<role>` | `<topic>` | `<pass/fail/not run>` |
| `<C++>` | `<Android Kotlin>` | `<role>` | `<topic>` | `<pass/fail/not run>` |

## Base-SDK comparison

Record the base SHA, identical test result on base, and whether this isolates a PR regression.
If the comparison was not run, say so rather than inferring a regression.

## Evidence

Attach or link raw logs, Perfetto traces, tombstones, ASAN/HWASAN output, packet/timing captures,
and reproduction frequency. Redact secrets and user data.

```text
<exact errors and relevant output>
```

## Documented-semantics checks

- [ ] Reliable and unreliable delivery were not conflated.
- [ ] Loss, reordering, and duplication were considered where the contract permits them.
- [ ] `SENT` was not treated as application-level receipt.
- [ ] Automatic reconnect was not assumed.
- [ ] Topic reservation until actual close was considered.
- [ ] Delayed remote detection after abrupt shutdown was considered.
- [ ] Protobuf bytes, protocol version, balance rules version, and peer keys were checked.
- [ ] Android lifecycle, permissions, discovery, and transport availability were checked.

## Adversarial review

| Field | Value |
| --- | --- |
| Reviewer | `<independent reviewer/session>` |
| Review date | `YYYY-MM-DD` |
| Verdict | `<SDK defect / application defect / documented behavior / inconclusive>` |

### Strongest alternate explanations

1. `<app misuse, lifecycle race, transport issue, expected preview behavior, etc.>`
2. `<another plausible explanation>`

### Tests or source evidence that eliminate them

`<specific evidence; if none, the report remains needs investigation>`

### Reviewer conclusion

`<independent assessment and remaining uncertainty>`

## Workaround and cost

Describe any workaround separately from the diagnosis. Include latency, memory, radio, identity,
reliability, and maintenance costs. Never hide an unresolved high-severity defect behind a silent
application workaround.

## Upstream-ready report

A concise report suitable for a PR comment: title, environment, expected/actual behavior, minimal
reproduction, exact evidence, base comparison, and reviewer verdict. Omit internal POC detail that
is not needed to reproduce the issue.

## Resolution verification

Record the fix commit, rerun the original minimal reproduction and relevant peer matrix, and link
the passing evidence. Keep the original failure evidence unchanged.
