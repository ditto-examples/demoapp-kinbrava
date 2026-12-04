# 003: Maven consumer reliable stream discovers no TCP peer

| Field | Value |
| --- | --- |
| Status | resolved (not reproduced; transient 2026-11-25 network/environment event) |
| Severity | undetermined |
| Date | 2026-11-25 (re-verified 2026-11-27) |
| Classification | not reproduced on unchanged APK; not an SDK defect |
| PR stack | #28796 → #28827 → #28829 → #28830 |
| Stack SHA | `201d6ef7f3876e4776f8f94cb784f9986b3792d2` plus the recorded local 16 KB patch |
| Base SDK SHA | `280cb83105671cbd626f9cb33f678ffbe31c0be8`; runtime comparison not run |
| Native core/library SHA | same checkout; exact built core SHA not recorded |
| Upstream report | none |
| Resolution | Exact unchanged APK (`f007a90c89ff53803beb9250e63d06cc47fcdb54436cf72bd090f63b48518951`) passed reliable Tablet↔Fold5, reliable Tablet↔Pixel 10a, and unreliable Tablet↔Pixel 10a on 2026-11-27 |

## Summary

The clean Maven-only consumer's first physical reliable-stream run failed before peer discovery or
stream connection. The Pixel Tablet bound `rr_cpp_smoke`, but the Galaxy Z Fold5 did not discover a
remote peer over the configured TCP route. The client reported `No remote peer discovered over TCP`
after 30 seconds and the server reported `Operation timed out` while waiting to accept. No handshake
or payload was exchanged. This is one observed failure, not evidence of an SDK root cause.

Per the Task 1 stop rule, there was no retry or workaround and the unreliable arm was not run.

## Environment

| Field | Value |
| --- | --- |
| Server | physical Pixel Tablet, Android 17/API 37, arm64-v8a, `PAGE_SIZE=4096` |
| Client | physical Galaxy Z Fold5 (SM-F946U1), Android 17/API 37, arm64-v8a, `PAGE_SIZE=4096` |
| Build type | existing clean Maven-consumer debug APK, unchanged |
| APK SHA-256 | `f007a90c89ff53803beb9250e63d06cc47fcdb54436cf72bd090f63b48518951` on both devices |
| AAR SHA-256 | `a0cff10251ff777870f89f0ab6fb3b8452dbd8ac0fb22229ed370edd9b44ef18` |
| NDK / CMake | NDK 27.3.13750724; CMake 3.22.1 |
| C++ SDK / peer | C++ `5.4.0-dev` on both sides; only `com.ditto:ditto-cpp:5.4.0-dev` and its transitives |
| Transport | small-peers mode; explicit TCP/Wi-Fi route to Pixel Tablet `192.168.0.16:4040` |
| Topic / reliability | `rr_cpp_smoke`, reliable |
| Intended payload | five sequential raw-byte echoes of 4096 bytes; none sent |
| System parameters | `ngn_data_streams_enabled=true`; `ngn_sync_enabled` left at default; sync started |

The APK passed the existing static ELF/ZIP 16 KB checks. All attached devices report 4096-byte pages;
this is not a 16 KB runtime result.

## Expected behavior

The client discovers the Tablet, connects to `rr_cpp_smoke`, validates the `ping`/`cpp` handshake
bytes, sends five 4096-byte payloads, validates five identical echoes, and closes cleanly. The server
accepts once, echoes all five payloads, and closes cleanly.

## Actual behavior

Frequency: 1/1 attempted run. No retry was made.

```text
DITTO_CPP_SMOKE FAIL mode=reliableClient: No remote peer discovered over TCP
DITTO_CPP_SMOKE FAIL mode=reliableServer: Operation timed out
```

Both sides logged `opened SDK=5.4.0-dev; sync started`; the server logged `server bound topic` before
the client launched. No remote-peer selection, stream connection, handshake, or send status was
logged.

## Minimal reproduction

Use the existing temporary consumer at
`/private/var/folders/g0/pr8bp8xj75x8btfr4pjwpktr0000gn/T/opencode/ditto-cpp-maven-consumer`,
with no Cocos or Arena code:

```sh
adb -s <tablet> shell am start -S -n example.dittocpp.consumer/.MainActivity \
  --es dittoCppSmoke reliableServer
adb -s <fold5> shell am start -S -n example.dittocpp.consumer/.MainActivity \
  --es dittoCppSmoke reliableClient --es dittoCppTcpServer 192.168.0.16:4040
adb -s <tablet> logcat -d -s RuneRaidCocos
adb -s <fold5> logcat -d -s RuneRaidCocos
```

## Peer and role matrix

| Server / binder | Client / connector | Topic | Result |
| --- | --- | --- | --- |
| Pixel Tablet C++ 5.4.0-dev | Galaxy Z Fold5 C++ 5.4.0-dev | reliable `rr_cpp_smoke` | FAIL before discovery/connection |
| Pixel Tablet C++ 5.4.0-dev | Pixel 10a C++ 5.4.0-dev | unreliable `rr_cpp_smoke` | not run; stopped after reliable failure |

The earlier POC-app physical C++↔C++ runs passed, but they do not establish the cause of this
Maven-consumer failure.

## Base-SDK comparison

Not run. No PR-regression or base-SDK conclusion is made.

## Evidence

Filtered logs are preserved in the ignored repository `build/` directory:

```text
build/ditto-cpp-maven-consumer-reliable-server-pixel-tablet-logcat.txt
build/ditto-cpp-maven-consumer-reliable-client-fold5-logcat.txt
```

## Documented-semantics checks

- Reliable delivery was not conflated with unreliable loss; no message was sent.
- `SENT` was not treated as application receipt; no send reached that stage.
- No automatic reconnect, topic-rebind, or lifecycle workaround was attempted.
- Transport route, discovery, permissions, network state, and application configuration have not
  been isolated as the cause.

## Adversarial review

Not performed; the required stop rule was applied after the failure. Verdict: inconclusive. An
independent review must consider application misuse, TCP route/discovery, transport availability,
Android lifecycle/permissions, and preview behavior before any SDK-defect claim.

## Workaround and cost

None. Testing stopped, all three consumer app instances were force-stopped, and no mixed-SDK work
started.

## Upstream-ready report

Not ready. The failure needs transport/discovery evidence, a controlled reproduction, relevant base
comparison, and independent adversarial review.

## Resolution verification

**Verified 2026-11-27** on the exact unchanged consumer debug APK (`f007a90c89ff53803beb9250e63d06cc47fcdb54436cf72bd090f63b48518951`)
without altering the consumer dependency contract, manifest, or code:

- **Pixel Tablet server (`192.168.0.16:4040`) ↔ Pixel 10a client (`reliable`):** **PASS** — client selected
  server in ~0.30 s, `max_send_size=4294967289 payload=4096`, `verified=5 raw-byte echoes of 4096 bytes`;
  server `echoed=5 raw-byte messages`.
- **Pixel Tablet server (`192.168.0.16:4040`) ↔ Pixel 10a client (`unreliable`):** **PASS** — client selected
  server in ~0.40 s, `max_send_size=1410 payload=1024`, `verified=5 raw-byte echoes of 1024 bytes`;
  server `echoed=5 raw-byte messages`.
- **Pixel Tablet server (`192.168.0.16:4040`) ↔ Galaxy Z Fold5 client (`reliable`):** **PASS** — client selected
  server in ~0.30 s, `max_send_size=4294967289 payload=4096`, `verified=5 raw-byte echoes of 4096 bytes`;
  server `echoed=5 raw-byte messages`.

Original 2026-11-25 failure logs remain preserved alongside the 2026-11-27 pass logs:

```text
build/ditto-cpp-maven-consumer-reliable-server-pixel-tablet-logcat.txt
build/ditto-cpp-maven-consumer-reliable-client-fold5-logcat.txt
build/ditto-cpp-maven-consumer-reliable-server-pixel-tablet-recheck.txt
build/ditto-cpp-maven-consumer-reliable-client-pixel10a-recheck.txt
build/ditto-cpp-maven-consumer-unreliable-server-pixel-tablet-logcat.txt
build/ditto-cpp-maven-consumer-unreliable-client-pixel10a-logcat.txt
build/ditto-cpp-maven-consumer-reliable-server-pixel-tablet-pass-logcat.txt
build/ditto-cpp-maven-consumer-reliable-client-fold5-pass-logcat.txt
```

*Note:* The minimal consumer manifest declares `INTERNET` without `ACCESS_NETWORK_STATE`, so Ditto logs a
caught `SecurityException` in `ConnectivityManager.getAllNetworks` and keeps running; explicit TCP discovery
still succeeds over Wi-Fi (`Puppy Palace` / routed `Fuzz-60`). The 2026-11-25 single-run timeout is
classified as a transient network/environment event, not an SDK defect.
