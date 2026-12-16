# Production readiness review, 9 December 2026

**Hold the Windows and Linux Steam release.** The review found defects in normal play that the previous green build did not exercise. The fixes and checks below improve the candidate. A native Windows run, Steam-client testing and a physical mixed-device load test remain open.

## Scope and decision rule

Three reviewers independently examined the worktree rooted at `c53958a`. They inventoried the 2,760 tracked paths and traced shipping behavior across the C# desktop app, its Kotlin rules process, the Swift host and player, the Android Cocos player, the shared rules and C++ effects, the protobuf contract and the build and packaging scripts. Review depth was greatest on the desktop release path. Assets were checked by file comparison. A repository-wide inventory and targeted source review do not certify every line, third-party dependency or hardware combination.

Each reviewer then checked the trigger and consequences of the pooled findings against the source. Every finding in the table received three affirmative votes before the corresponding source change. A second reviewer examined each set of fixes. The two problems listed together under Raid voting received separate votes.

| Area | Agreed defect | Regression evidence |
| --- | --- | --- |
| Consecutive Raid prizes | The host retained the previous prize hash after Results, so two runs could share a hash. | Three successive raids included an immediate restart. Each code scanned, resolved to its own run, and could be claimed independently. Further tests interrupted a run, moved the same player to another host, replayed a superseded greeting, and checked that enabling bot mode disqualified the player for that run only. |
| Arena disconnect | When an opponent disappeared, the clock reached zero and the player never received a terminal result. | A controlled match clock crossed the shared timeout. The player saw an unconfirmed result with no prize. The provisional attendance record and a late confirmed result use the same document keys. Retry tests checked that confirmation supersedes provisional attendance and awards one prize. |
| Arena award durability | A failure between the two Ditto writes could leave a public hash without its private code and suppress the result screen. | Fault injection interrupted publication and recovered the award for its original hero. A second check recovered a queued award from an older profile backup before the pending publication could delete its private code. Both public documents can be retried with the same hash. |
| Tournament cancellation | A failing result write blocked the staff cancellation command indefinitely. | In 1v1 and 2v2 the result write failed, the first cancellation attempt failed, and retry cancelled the intended tournament. Fighters never received the abandoned result. |
| Tournament spectators | Each spectator received every 20 Hz simulation snapshot, four times the documented rate. | A timing check verified delivery of fresh public snapshots at up to 5 Hz, including after a reset and a backlog. Physical fan-out remains open. |
| Raid aiming | The desktop host discarded incoming player aim messages. | A networked player set and cleared its reticle on the host. |
| Local profiles | A malformed save stopped the game before the menu appeared. | The original packaged game reproduced the crash. Recovery retained damaged bytes, restored a backup and its prizes, invalidated its old spendable code, and respected a prior player reset. |
| Lobby difficulty | Connected players missed host difficulty changes, and a departed voter's choice could still affect the displayed winner. | Two peers exercised fixed and voting modes, voter departure and rejoin. |
| Treasure loot | Drawing the results screen removed the only controls for claiming the drops. | An actual mouse click on Health Potion in the Linux results screen produced the expected protobuf item claim. The test supplied a deterministic treasure room. |
| Booth ownership | A changed Ditto peer key could orphan an open registration or a running bracket. | Stored tournament identity recovered both cases. A running bracket waited for staff to resume before advertising the new key. |

## Verification on this branch

- All 13 steps of this revision’s repository build passed, including the shared rules, Swift and Kotlin message fixtures, C++ effects, Android debug and release, and both Apple apps. The additional Swift scene and model run passed 60 tests. Both balance simulations completed. A separate C++ effects run passed with AddressSanitizer and UndefinedBehaviorSanitizer enabled.
- Linux ARM64 ran under Apple virtualization. Linux x64 ran under emulation in Valve’s Steam Linux Runtime 4. Both final Linux packages passed the same suite covering the 66 binary protobuf fixtures, profile recovery, offline practice, reliable and unreliable streams, Raid prize redemption and interrupted host changes, 1v1 and 2v2 tournament recovery, provisional attendance and a full two-peer Arena match. A graphical test on ARM drove the treasure control with a mouse and observed the outgoing protobuf claim. The Linux accessibility test activated the hero editor and its Save action through AT-SPI.
- The packaged Linux x64 host accepted a cast from the Kotlin/Cocos Android emulator. A packaged Linux ARM64 player joined the Swift simulator host, received a private hand and cast a card. The physical iPad ran the earlier candidate through a complete raid. This review’s fresh launch was refused while the iPad was locked. The lab Android devices and iPhone 14 were unavailable.
- All files in the three rebuilt archives were checked against their publish directories. The 179 canonical mobile PNG and font files present in those checks matched byte-for-byte on every target. Windows verification covered the package contents and x64 PE architecture.

## What still blocks release

- Run the Windows x64 package on a Windows machine and launch the depots from Steam. The Linux x64 package has run inside Valve’s Steam Linux Runtime under emulation. Native GPU behavior, Steam Deck and physical controller input require hardware.
- Measure spectators and fighters together over the intended network transports. Exercise Bluetooth, Wi-Fi, suspension, reconnects and staff recovery with a full roster. The automated cancellation check injects write errors. A native SDK write that never returns requires a separate test.
- Complete the screen-by-screen mobile parity and accessibility audit, including Narrator, camera capture, and controller-only navigation. The desktop multiplayer checks use the offline-license path. Server authentication and provisioning for a clean Steam install still need an end-to-end acceptance test.
- A legacy booth whose key already changed before it ever saved an owned tournament ID cannot use the new recovery marker. Existing mobile-specific limitations are documented in the project guide. [Known gaps](guide/09-known-gaps.md)

The desktop guide contains the build commands and the executable checks. [Desktop build and verification](../monogame/README.md)
