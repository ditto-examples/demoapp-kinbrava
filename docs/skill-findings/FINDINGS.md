# Skill Findings Log

| ID | Title | Skill(s) | Type | Sev | Status | Phase | Issue |
| --- | --- | --- | --- | --- | --- | --- | --- |
| [SF-001](SF-001.md) | Skills say Ditto doesn't document Data Streams for Swift; the docs now do | swift-sdk, data-streams | Outdated | S3 | Observed | Planning | — |
| [SF-002](SF-002.md) | Kotlin skill cites the docs for a 5.1.0 floor; docs now say 5.2.0 (API is in the 5.1.0 package) | kotlin-sdk, data-streams | Outdated citation | S3 | Deprioritized: we use the latest (5.2.0) | Planning | — |
| [SF-003](SF-003.md) | Kotlin 5.2.0 setup sample uses deprecated NGN parameter names | kotlin-sdk | Inconsistent | S2 | Observed | Planning | — |
| [SF-004](SF-004.md) | Skills set `ngn_sync_enabled = false`; docs say leave the default | data-streams, swift-sdk, kotlin-sdk | Inconsistent | S3 | Not a bug (docs: default is `false`) | Planning | — |
| [SF-005](SF-005.md) | Issue template can't record SDK 5.2.x | repo tooling | Tooling | S3 | Observed | Planning | — |
| [SF-006](SF-006.md) | Minified Android release build fails in R8 on 5.2.0 with only the documented keep rules | kotlin-sdk | Missing | **S1** | Verified (build) | Phase 0 | — |
| [SF-007](SF-007.md) | "Pin compileSdk 36" conflicts with current AndroidX (needs 37) | kotlin-sdk | Outdated | S3 | Verified (build) | Phase 0 | — |
| [SF-008](SF-008.md) | Kotlin skill calls the portal's development token a "playground" token | kotlin-sdk | Outdated (terminology) | S3 | Observed | Phase 0 | — |
| [SF-009](SF-009.md) | arm64-only note covers generic Simulator builds but not generic macOS or SwiftPM package targets | swift-sdk | Missing | S3 | Verified (build) | Phase 0 | — |

## Verified correct

Skill claims we checked and found right. Worth recording so the report covers what works, not only what doesn't.

| Claim | Skill / location | How checked | Result |
| --- | --- | --- | --- |
| Android `minSdk` 24 | kotlin-sdk `references/setup.md` line 35 | `AndroidManifest.xml` in `ditto-kotlin-android` 5.1.0 and 5.2.0 AARs: `minSdkVersion="24"` | Correct |
| 5.1.0 and 5.2.0 depend on `kotlin-stdlib` 2.3.21, coroutines 1.9.0 | kotlin-sdk `references/versions.md` lines 42–44 | Gradle `.module` metadata for `ditto-kotlin` / `ditto-kotlin-android` 5.1.0 and 5.2.0 | Correct |
| Data Streams classes ship in 5.1.0 | kotlin-sdk `references/data-streams.md` line 26 | `classes.jar` listing, 5.1.0 vs 5.2.0: same Data Streams classes | Correct |
| `systemParameters` is 5.2.0+ only | kotlin-sdk `references/data-streams.md` line 66 | `javap com.ditto.kotlin.DittoConfig`: present in 5.2.0, absent in 5.1.0 | Correct |
| Transport permissions are auto-merged; declare none yourself | kotlin-sdk `references/setup.md` CAP-02 | Merged debug manifest contains BLUETOOTH_*, NEARBY_WIFI_DEVICES, location, Wi-Fi/network permissions from `ditto-internal-android` | Correct |
| AGP 9: built-in Kotlin, don't apply `org.jetbrains.kotlin.android`; select KGP 2.4.21 via buildscript classpath | kotlin-sdk `references/setup.md`, `gradle-project-generation.md` rule 3 | Phase 0 app + KMP module build with AGP 9.5.1 | Correct |
| Data Streams opt-in (`@file:OptIn(PreviewDataStreams)`) and `ditto.dataStreams` | kotlin-sdk `references/data-streams.md` | Compiles on 5.2.0 | Correct |
| `DittoFactory.create(config)` (not suspend), `auth.expirationHandler` property + `login(token, development())`, `presence.observe()` Flow, `DittoSyncPermissions(context).missingPermissions()`, `refreshPermissions()` | kotlin-sdk `connect.md`, `presence.md`, `setup.md` | Compiles on 5.2.0 | Correct |
| 5.1.0+ xcframework has no `x86_64` slice; generic builds fail with `unsupported Swift architecture` | swift-sdk `references/setup.md` lines 22–24, `versions.md` line 213 | 5.2.0 xcframework `Info.plist`: all four slices `arm64` only; same error text in our build | Correct (fix incomplete: SF-009) |
| Swift 5.2.0: `DittoConfig(… systemParameters:)`, `Ditto.open(config:)`, `auth?.expirationHandler` + `login(token:provider: .development)`, `@_spi(PreviewDataStreams)` + `ditto.dataStreams`, `presence.observe`, large-stack `sync.start()` | swift-sdk `SKILL.md`, `connect.md`, `data-streams.md` | RRNet compiles for iOS device, iOS Simulator and macOS (Xcode 27.2) with no warnings | Correct (compile only; runtime pending) |

## Phase summaries

- **Phase 0, Apple build (2026-11-17):** all 9 `tools/build-all.sh` builds pass on the Mac (Xcode 27.2). 1 new finding, SF-009 (S3, Missing): the skill's arm64-only note leaves out generic macOS builds, and doesn't say `ARCHS=arm64` must go on the `xcodebuild` command line (a project setting doesn't reach SwiftPM package targets). The Swift setup written from the swift-sdk skill compiled first time apart from that; 2 Swift claims verified correct. Runtime on devices is still pending.
- **Phase 0 (2026-11-16) — Android verified, Apple pending a Mac build:** 2 new findings. SF-006 (S1): a minified release build fails in R8 with only the documented keep rules; fixed with R8's generated `-dontwarn` rules. SF-007 (S3): the compileSdk 36 pin is too low for current AndroidX. SF-008 (S3): the skill's "playground token" wording led us to name config keys after a label the portal no longer uses. 4 more Kotlin claims verified correct by building. Swift/Apple setup was written from the swift-sdk and native-app-config skills but couldn't be compiled here (no Xcode); verify on the Mac and log anything found.
- **Planning (2026-11-16):** 5 findings from reading the Swift, Kotlin and data-streams skills against https://docs.ditto.live/sdk/latest/sync/data-streams. SF-002 checked against the published Kotlin packages: the package supports the skill's 5.1.0 claim, but its docs citation is out of date. 4 Kotlin setup claims verified correct from the packages. SF-004 closed as not a bug after the docs stated the default is `false`; SF-003 strengthened (docs now call the env vars deprecated). SF-003 gets verified in Phase 0.
