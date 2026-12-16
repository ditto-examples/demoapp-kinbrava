# MonoGame production review, 13 December 2026

**Decision: hold the Steam release.** Five reviewers assessed commit `7588f49` in PR #9. They examined the desktop client, the shared native rules and platform adapters, SDK integration, packaging, continuous integration, and the Swift player and host screens. They also reviewed the available screenshots and runtime evidence. All five withheld release approval. The panel did not establish complete visual parity or production readiness on the target hardware.

## Findings that met the three-reviewer threshold

Numbers identify individual reviewers. Each row counts reviewers who confirmed that particular defect against the implementation. Hardware verification is recorded separately.

| Finding | Reviewers who confirmed it | Correction |
| --- | --- | --- |
| The Raid heal catch graded 50% of the window as perfect, hid its timing feedback and could disappear before the player answered. | 1, 2, 3, 4, 5 | Use the shared 60% rule, draw the moving marker in combat and during room results, and send a miss at expiry. |
| Raid results used room-only statistics for the boss. Readiness, the host advance action and the final reward presentation differed from Swift. | 2, 3, 4, 5 confirmed the results discrepancy. 3, 4, 5 specifically confirmed the missing host advance and final prize card. | Render room and whole-run totals from the correct protobuf fields, show readiness and countdown, and support the host’s Continue action and the player’s prize card. |
| A 2v2 card tap or a directional drag released off a tile could fail to cast. | 1, 4, 5 | Match SpriteKit’s tap, targeting and directional release behavior with the shared C++ card rules. |
| Cold launch went directly to Home. | 2, 3, 4, 5 | Show the branded, skippable splash and consume the dismissing input before the main menu accepts input. |
| Navigation could wait for slow network or store operations on the render thread. | 1, 2, 3, 4, 5 | Render and accept Back while the previous owner releases the database. Open only the latest requested screen after cleanup completes. |
| Leaderboards, claims and prize screens repeatedly read and parsed all records while idle. | 2, 4, 5 | Refresh from store changes and explicit user requests. |
| macOS exposed no game-control accessibility tree. | 3, 4, 5 | Connect the existing control tree to AppKit through AccessKit. |
| A pull request could pass all build checks with a broken C# client. | 1, 2, 3, 4, 5 | Compile and exercise the desktop client on hosted Windows and Linux and in the Mac aggregate check. CI uses the public package for the exact pinned Ditto API. Release packaging builds the SDK from source. |

## Verification after the fixes

- On macOS, all five new regression checks passed. They exercise the splash and its first input, 1v1 and 2v2 tap/drag/flick targets, timed and expired healing catches, room and final results, and navigation while the old store is deliberately held open.
- A separate macOS process used AppKit accessibility APIs to locate Settings, hit-test its Retina bounds, set focus, activate it, and return to Home. Manual spoken VoiceOver output remains unverified.
- The graphical audit captured 36 MonoGame states at 420 × 660, 1440 × 900 and 3840 × 2160. Swift iPad simulator references were available for 17 screens and states. Later bracket, results and prize screens use seeded data where a matching live Swift session was unavailable.
- A wallet peer observed redemptions written by another peer, and an idle leaderboard retained its projection until a filter or the underlying records changed. The final Raid prize card exposed a redeemable code after the matching host record arrived. Peer Arena and both tournament formats completed local network checks. One 1v1 run with other peers visible timed out linking the fighter and spectator. An isolated TCP rerun of 1v1 and 2v2 passed. The cause of the first timeout remains open.
- The Windows x64 job compiled and exercised the native rules and headless managed client. The Linux x64 job also exercised the renderer under Xvfb. These jobs ran on GitHub-hosted runners. [Windows job](https://github.com/ditto-examples/demoapp-kinbrava/actions/runs/49155313251/job/151211363278) · [Linux job](https://github.com/ditto-examples/demoapp-kinbrava/actions/runs/49155313251/job/151211363281)

## Release evidence still needed

- Launch the release depot through Steam on a physical Windows system and native Linux GPU, including display scaling and controller input.
- Exercise the scanner with a camera and verify spoken screen-reader navigation. An accessibility tree and a successful action establish the integration; spoken feedback is a separate observation.
- Exercise interruption and recovery across real radios with desktop and mobile peers. The lab iPad was unavailable for this review.
- Compare the remaining populated and transitional screen states with equivalent Swift sessions. The screenshot audit includes fixtures for later states. Layout checks and side-by-side captures cannot establish every animation, input path or gameplay interaction.
