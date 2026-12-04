# Status — handoff (2026-11-23)

Where the Rune Raid prototype stands, for the next agent session (Claude Code on the Mac).
Read `AGENTS.md` first, then this file, then `docs/07-prototype-plan.md` (Phase 0 checklist).

## Android Cocos player UI (2026-12-02, branch `android-cplusplus`)

- The Android CI job, build-all script and setup guide now build the Kotlin-networked Cocos
  player. Its side-by-side ID is `com.ditto.runeraid.player`. The earlier
  `com.ditto.runeraid.cocos.kotlin` experiment on two lab devices had incompatible signatures.
  The new ID installed alongside existing apps. The default APK covers ARM64, ARMv7, x86 and
  x86_64. All 16 shared libraries passed the 16 KB alignment check. All 164 packaged assets
  matched the prior APK byte for byte after moving Android art and fonts to
  `android/player-resources/`. The Compose UI module has been retired. Revision
  `2158818` retains the buildable reference player. All 18 instrumentation tests passed separately
  on Pixel 6a and Pixel 10a. Lab artifacts are in `build/parity/cutover/`.
- Pixel 10 and Pixel 6a completed all three Easy rooms against the physical iPad host using scripted
  card drags with bot mode off. Both the Android and iPad Top Teams screens showed Fern · Rhea
  with 3,764 points.
- On December 3, the physical iPad Pro scanned the Fold5’s prize QR and opened Briar’s unclaimed
  Ditto Office raid. The host now starts camera capture on appearance, resumes after interruptions,
  and displays camera failures in the scan view.
- The physical iPad and an isolated macOS host independently claimed the same prize from the
  three-player Easy raid. The iPad still showed it as unclaimed after the isolated Mac had
  written its claim. Reconnecting the two hosts over LAN displayed CLAIMED TWICE with both
  entries on the iPad.

- The preceding side-by-side Kotlin Ditto build used **Kinbrava Cocos**
  (`com.ditto.runeraid.cocos.kotlin`) and **Kinbrava Mesh** (`com.ditto.runeraid`) both
  launched independently on the physical Pixel 6a and Pixel 10. Their Android UIDs and local
  player stores are separate. Legacy signing certificates are only relevant to the optional
  in-place upgrade. The APK and device results are in `build/parity/side-by-side/`.

- Ordinary launches now show the timed, skippable branded splash and the Cocos Main screen. The
  menu uses the six entries defined by this revision of `MainMenu`. Short landscape windows split
  the brand and scrolling buttons. Resize and fold events redraw against the current surface and
  its safe insets. The spellbook keeps its draft while the window changes size.
- Raid join now shows the branded header, host code, live join status, hero shelf and spellbook
  actions. Short landscape uses independently scrolling host and hero columns. On the Pixel 6a
  emulator, checked opening the spellbook, Back, and launching with a saved hero and join code.
  Compared the empty shelf with the PR's iPhone simulator in both orientations. Captures:
  `build/parity/raid-join-comparison.png`. Routine UI checks use virtual devices until the
  full performance passes. The Pixel Fold AVD retained Raid through cover
  rotation and unfolding; opening the spellbook and using Android Back worked on both displays.
- Physical UI smoke test on Pixel 6, Pixel 3a XL, Galaxy S20+ (SM-G986U, wireless ADB)
  and Pixel Tablet: opened Raid and the spellbook in portrait, rotated with the book open, and
  used Back to reach Raid and Main in landscape. On the tablet, corrected portrait row height
  to match the SwiftUI book and checked selecting a second-row face after rotation.
  All four Android devices completed the offline Arena replay with the same outcome at 28.5 s.
  The iPad Pro 11-inch (M4) host published LABX. Xcode reached the iPhone 13 Pro but lacked
  a current provisioning profile for the player. Local captures are in `build/parity/lab-requested/`.
- Navigation now reaches the Raid and Arena lobbies, hero creation/editing, and initial settings,
  leaderboard and peer views. Create/join and results return are wired to the existing Arena
  session. Once a host welcomes the player, Raid shows its seated lobby, fight, room scoreboard,
  treasure, continue and final results. Card and potion taps and drags, interrupts, heal catches and
  difficulty votes use the existing Kotlin TableClient. The final prize card waits for the synced
  record before revealing the code and QR. System Configuration can start or stop a Raid bot,
  choose its class, skill and table, and edit the event. The one-launch autoplay uses the same bot.
- Device tests publish local table states to the real Cocos scene, rotate the surface, capture
  each phase, and distinguish a pending prize from a QR confirmed by a fixture record. Pixel 6,
  Pixel 3a XL, Galaxy S20+ and Pixel Tablet ran the suite. Cover and inner layouts ran on the API
  35 Pixel Fold emulator. SwiftUI comparisons use the same two heroes and an iPhone simulator.
  Test evidence is in `build/parity/raid-fixtures/` and `build/parity/raid-table/`. Pixel 6a
  emulator touch tests exercised bot settings, launch-only autoplay, and event naming.
- Animated monster sheets use the existing Kotlin MonsterAnimator to choose the clip and frame.
  Cocos draws each cropped pose at its position in the original canvas. The hidden boss's
  wind-up, reduced-motion pose, freeze and thaw were checked using consecutive GL captures;
  per-device timestamps and changed-pixel counts are in `boss-motion/frames.csv` beside the
  screen captures.
- Two full three-room Raids ran against a physical iPad Pro 11-inch (M4). In the first, a Pixel 6
  bot and a manually controlled Pixel Tablet cleric reached the boss and lost. Casting Heal spent
  power and replaced the card, Continue advanced the rooms, and the tablet's prize QR decoded
  after the host record synced. In the second, a landscape Galaxy S20+ and a SwiftUI iPhone
  simulator played together and won with 5,449 points. Closing the S20+'s live stream during
  combat triggered a reconnect in 327 ms while the control stream stayed up. The warrior dealt
  447 damage, continued after both intermediate rooms, and displayed a QR matching the saved claim.
  Captures are local under `build/parity/live-rcqa/`. The iPad was returned to LABX.
- Raid results now use the SwiftUI score columns, seat colors, ready indicators and whole-run
  labels. In short landscape windows, the rankings and prize/continue controls scroll independently.
  On the S20+, scrolling the prize panel left the ranking rows stationary. Confirmed fixture prize
  codes scanned in both orientations, and pending codes stayed hidden. The ready check and
  victory crown were verified on the S20+ in both orientations.
- On the Android victory and room scoreboards, each numeric column now aligns to its right edge.
  A leader's star sits beside the measured number, including thousands separators. The physical
  Pixel 6a and Pixel Tablet verified single-digit leaders, ties and long scores in both orientations.
  On the Fold5 cover, the star left 9 pixels before `1,689` and 8 pixels before `1,234,567`.
  All eleven Raid screen tests passed on the Pixel 10a, including a pixel check for the gap.
  See `build/parity/victory-stars/phone/portrait-victory-stars.jpg` for the before-and-after.
- The Cocos leaderboard opens from Main, Settings, or the launch switch. It shows up to ten
  entries per board with score, rank, portrait and details. On the S20+, the event filter showed
  the correct empty state, All Time showed synced damage, healing and Arena wins, and both routes
  returned to their originating screen. A deterministic ranked dataset checked the ten-row limit,
  event filtering and bot exclusion on the Pixel Fold emulator's cover and inner displays.
  Captures are in `build/parity/leaderboard/`.
- My Codes opens from Settings or the `--es stats codes` launch switch. It follows the selected
  hero's local history and the synced Raid/Arena records. Registered codes support QR expand/hide
  and long-press copy. Pending codes stay hidden. On the physical Pixel Tablet, Rowan's completed
  Raid against the iPad host produced a scannable saved code. Copy and the QR matched the saved
  claim. Fern had empty history; returning to Rowan showed the earlier result. The S20+ passed
  navigation and the synthetic Arena, pending and claimed-twice fixture. The same QR scanned
  on the cover and inner displays of the Pixel Fold emulator. Local captures and the SwiftUI
  empty-state references are in `build/parity/my-codes/`.
- Settings now draws the Network, Player, Event, Prizes, Clear Players, Effects and Extras panels
  in Cocos. Radio selections use the existing Kotlin transport controller on dismissal. On the S20+,
  a Wi-Fi-only draft survived rotation; attempting to turn off the last radio left Wi-Fi enabled.
  Closing applied the choice, and a cold launch restored it. On a physical Pixel Tablet joined to
  LABX, the iPad host card showed live RTT, a changing graph and receive rates through rotation.
  Closing Settings returned to the seated lobby. A confirmed Clear Players returned
  the disposable Fold emulator to hero creation and removed both test heroes and their local
  prize history while preserving event settings. Cancel preserved the data. Settings captures
  are in `build/parity/settings/`.
- The Cocos Presence Viewer draws the live mesh with transport-specific edges, hero portraits,
  host and device pills, search, peer and sync details, and animated focus. It supports peer drag,
  camera pan and pinch zoom. On the physical S20+ the keyboard searched live hosts and pinch
  reached 200%. On the Pixel Tablet a seated hero changed to a device pill after leaving LABX.
  Both orientations were checked against the SwiftUI simulator. The Pixel Fold emulator retained
  the selected peer and query across a cover/inner display change. IME text matched the rendered
  text on both devices. As in the compact iPhone reference, open search results can cover the
  focus banner. Clear the query to reveal it. Captures are in `build/parity/mesh/`.
- TalkBack can focus and activate Cocos controls, including the hero shelf, spellbook, Settings,
  mesh peers, combat cards and targets. The S20+ opened Settings by touch exploration and double-tap,
  then scrolled in landscape. On the Pixel Tablet an accessibility action selected Cleave, targeted
  Adam Fish, landed damage, drew a replacement, and returned to Join after the Raid against the iPad.
  The Pixel Fold emulator verified focus, scroll, selected and disabled controls, and the native
  host-code dialog on the cover and inner displays. Device evidence is in `build/parity/accessibility/`.
- Raid and Arena now use SwiftUI’s 150 ms ease-out for selecting and deselecting cards. The
  bottom edge rises 14 dp and the card grows to 1.06×. Drag releases use the 200 ms spring.
  Raid hand replacements and HP bars, including the Arena opponent’s bar, ease over 200 ms.
  Raid damage uses the attacking monster’s color. The flash fades over 500 ms and the number
  rises 40 dp and fades by 1.2 s. Room results and the next fight appear directly. These timings
  apply with Full effects. Reduced keeps the immediate card pose and simpler hit feedback.
- The iPhone simulator reference measured 147 ms for Raid selection, 145 ms for Arena selection
  and 200 ms for Arena opponent HP. In the Pixel Fold emulator recording the Raid card rose in
  152 ms, a health bar moved in 188 ms, and a released drag reached its original pixel position
  in 225 ms. Both displays passed portrait and landscape Raid checks. The Arena replay reached
  the defeat screen across inner → cover → inner. On first launch with the recorder running,
  the Arena game surface was black through 4.2 s. A process relaunch showed the countdown by 1 s.
- A physical Pixel Tablet warrior cleared all three rooms against the physical iPad host.
  The recording covers selection, a canceled drag, casts, damage, both intermediate results,
  and both room changes. The live run preceded a final cleanup for canceled Arena gestures
  and stale Raid flashes. The tablet then passed the selection/deselection PixelCopy test on
  the final APK. Local recordings and timing data are in `build/parity/combat-motion/` and
  `build/parity/motion/fold/`. The iPad returned to LABX.
- The final Android instrumentation suite passed all seven tests on both the physical Fold5
  and Pixel 10a. The Arena regression checked the resting and selected card bounds across
  a fresh state update, cast on an opponent, and checked the return to the resting bounds.
  The Pixel 3a XL passed Raid’s frame regression. Its Arena accessibility test timed out
  finding the menu, and wireless ADB disconnected during diagnosis. The Pixel 6 stayed at
  the lock screen during its Raid test.
- Arena card taps select attacks and support cards. Target taps and upward flicks submit the cast
  to the shared rules, including when power is low. Rotating during a drag ends the aim. The
  existing 2v2 preview now draws both opponents and the visible party through rotation. A physical
  Pixel Tablet matched the layout of the SwiftUI iPad preview in portrait and landscape. The
  corrected Arena backdrop fills the whole window after rotating. Screenshots and comparisons
  are in `build/parity/arena-claims/`. The SwiftUI 2v2 preview also uses local fixtures.
  All seven instrumentation tests passed on the final Pixel 10 build.
- Arena results show a pending prize until the matching synced record arrives. A live Fold5
  versus Pixel 10 match wrote both results, and the prize on the Pixel 10 scanned. Fixture captures
  on both phones yielded a QR only after confirmation. The same panel handles already-claimed
  and unranked results through the existing My Codes model.
- The opt-in Cocos update preserves the Compose package, launcher, backup settings and local store.
  An offline emulator upgraded a seeded Compose v1 install to Cocos v2 and reopened the original
  launcher with the same two heroes, selected hero, identity, claim history and registered prize.
  The installed UID and all three synced collection counts were preserved. A physical Pixel 6a
  ran the ARMv7 release process and reached the expected Arena defeat at 28.5 s. See
  `android-cocos/tools/check_compose_upgrade.py` and `build/parity/upgrade/`.
- The upgrade APK and app bundle now cover all four Compose ABIs. The Intel 64-bit build
  uses the pinned Android NDK to compile the 17 archives missing from Cocos v4. All 16 ELF
  libraries in the APK passed the 16 KB checks. Bundletool validated the production-ID bundle
  and its generated ABI splits passed the same checks. The ARM64, ARMv7 and 32-bit Intel
  libraries matched the previous release rehearsal byte for byte. Build and split evidence
  is in `build/parity/four-abi/`. A clean download and build passed, as did offline verification.
  A fresh arm64 emulator installed the four-ABI debug update over Compose with the host stopped
  and networking disabled. Both heroes, the selected hero, device identity, package UID and the
  registered prize survived. See `build/parity/four-abi/offline-upgrade/result.txt`.
- An isolated Android 11 x86_64 guest ran the same signed release in both Intel modes. Android
  selected a 64-bit process for x86_64 and a 32-bit process when forced to x86. Both rendered
  the Arena battle and reached the expected defeat at 28.5 s. An ordinary x86_64 launch opened
  Settings and returned to Main using Android Back. The 32-bit launch exceeded the shell's wait
  timeout under software emulation before rendering normally. See `build/parity/x86-runtime/`.
- The four-ABI release ran on a physical Pixel 6a. Settings survived rotation and Back, the Arena
  replay finished at 28.5 s, and the phone cleared the Ditto Office boss with the physical iPad
  host over Wi-Fi. The Pixel 10a opened Settings in portrait before another lab session took
  the phone. The iPad returned to LABX with four open seats. Screenshots and logs are in
  `build/parity/four-abi-lab/`.
- The Pixel 6a and Pixel 10a each completed two 180-second live Arena matches on the release
  build, one per Game Mode, using Auto effects. At 60 Hz, the Pixel 6a sustained 59.94 fps in
  Standard and 59.92 in Performance. The Pixel 10a sustained 60.02 fps in both. Across all four
  runs the 95th-percentile frame interval was 16.71–16.85 ms. Thermal status was normal at the
  beginning and end of each run. The deterministic offline replay also finished at 28.5 s on both.
  Per-device data and measurement details are in `build/parity/sustained-arena/candidate/`.
- The PR's signed SwiftUI player ran on the physical iPhone 13 Pro alongside the Cocos Pixel 6a
  against the physical iPad Pro 11-inch host. Both phone bots cast attacks in the one-room
  Ditto Office Raid. Both phones and the host reported defeat, 0/1 rooms and 1,300 points.
  The host recorded two bot seats and zero prize codes.
- Comparing that run's screenshots exposed missing empty belt slots, unframed cast feedback,
  and differences in cards, hero tiles and defeat results. The Cocos combat panel now grows to
  fill portrait height. The hand shows cost, rules text and target tags. Party and You tiles
  lay out the portrait beside health and power. The belt follows the shared slot count,
  supports selecting duplicate potions by slot, and validates the slot again on drop.
  Defeat displays the pixel skull, room total, score and a compact Leave button.
- In a second Raid, two manually controlled phones and two host bots registered 1,500 points,
  0/1 rooms and two prize codes. On the iPhone 13 Pro, dragging Smite onto the boss dealt
  36 damage. On the Pixel 6a, Flame Brand replaced the card and spent four power; Shield Wall
  targeted the player. On each phone, the result QR matched that hero's new entry in My Codes.
  `build/parity/signed-iphone-raid/combat-comparison.png` pairs combat captures from that run.
- The final Cocos build shows each class's named resource and offers Watch and Leave when a
  hero dies. Watch dismisses the choices while the player follows the remaining party.
  All four Raid device tests passed on the physical Pixel Tablet, including portrait and landscape
  captures of a fallen hero, spectating and defeat. Hardware captures verified ACTION, MANA and
  HOLY LIGHT for the four classes. In a separate test, the tablet received a fixture of a connected
  dead player. Tapping Watch kept the client connected and the party visible. Tapping Leave from
  a fresh death prompt cleared the table and returned to Raid join. The test drove real touchscreen
  events, Cocos controls, navigation and the Kotlin client with synthetic incoming state.
  Captures are in `build/parity/raid-tablet-death-final/` and `build/parity/raid-tablet-death-taps/`.
- The final release also joined a live Raid on the physical Pixel 6a. During 30.47 seconds in
  Standard Game Mode at 60 Hz, SurfaceFlinger presented the Cocos layer at 59.69 fps. The p95
  interval was 16.85 ms, and 9 of 1,819 intervals exceeded 1.5 refresh periods. The live death
  prompt appeared before the party wiped. A later run displayed the mage resource and reconnected
  after a Wi-Fi stream timeout and player relaunch. The iPad host returned to LABX with four seats open.
- Raid now uses a single two-row message frame for warnings, the heal catch and status text.
  It shares Kotlin's message priority with Compose. The countdown, Interrupt and independently
  tappable or swipeable heal meter can coexist without moving the hand or the monster panel.
  Cocos displays the downed, spectator, selected-card and refused-drop messages in the same frame.
  Fresh SwiftUI portrait and landscape captures are under `build/parity/raid-message/apple/`.
  SwiftUI's portrait idle hint adds 22 pt above the monster compared with a single warning in the
  reference fixture. Cocos keeps that height fixed across idle and warning to preserve target positions.
- The Pixel 6a in Standard Game Mode reproduced a still Adam Fish during live combat. Auto used the
  reduced decorative effects tier, which had also pinned the boss to the first idle cell. Auto now
  plays the idle blink and all four ability sprite sheets using the existing Kotlin pose clock.
  An explicit Reduced effects choice keeps the still pose. Freezing an ability holds its wind-up pose.
  A mixed physical Raid with the iPad Pro 11 host and SwiftUI iPhone 13 Pro captured the Android
  chop, held pose and return to idle in `build/parity/raid-panel-phone/pixel6a-karate-chop.gif`.
  The Pixel 6a also captured a natural idle blink. Both phones finished the raid in victory at 4,675 points.
  A Pixel 10a fixture sampled only the boss pixels and verified the idle blink, Karate Chop,
  Always Rock, Vulcan Salute, Executive Recovery, freeze and thaw. The timestamp sent to the Kotlin
  pose clock uses an explicit 64-bit JNI argument on every Android ABI.
- The Cocos Raid screen now lifts and drags the bot's actual card or potion to its live target.
  It draws the same touch indicator as SwiftUI and uses the shared bot's press and release times.
  Standard Game Mode with Auto effects now shows damage and healing numbers rising over their
  targets. Own attack results and hero HP changes use points. Other observed monster HP changes,
  including recovery, use the percentages the host sends. Explicit Reduced holds the numbers still.
- The SwiftUI, Cocos and Compose players now scale and position Adam with the Office backdrop.
  All use the SpriteKit host's composition: a 220-unit canvas centered at (240, 190) in its
  480×360 scene. In the 576×432 source background, the idle sprite extends from y≈77 to y≈332.
  Both Android players place damage and healing beside or above the full set of animation poses.
  Rotation and folding change the crop of the room as a whole. The physical iPhone 14, Pixel 6a,
  Pixel Tablet, and Fold5 (cover, inner portrait and inner landscape) matched the iPad Pro host's
  head and foot positions to within one source pixel. The iPad host, iPhone 14, Cocos Fold5 and
  Compose tablet finished a mixed raid at 6,350 points.
- On the physical iPad Pro 11 host, the Pixel Tablet cleric, Pixel 6a warrior, iPhone 14 mage and
  iPhone 11 rogue defeated Adam twice. The first run reproduced the missing card motion despite
  77 cleric casts and 83 warrior casts. In the corrected 7,175-point run the Pixel 6a recorded Cleave
  crossing its empty hand slot toward Adam, and the tablet recorded cleric card travel in landscape.
  Both the orange −10 over Adam and the green +36 on the warrior rose in successive frames.
  The warrior interrupted Executive Recovery. A separate physical Pixel 10a fixture changed Adam's
  HP from 40% to 56% and captured the green +16% rising over his sprite.
  Recordings and the paired number crops are in `build/parity/adam-casts/`.
- Compared Adam's crossed-arm pose on the Pixel 6a, Pixel Tablet and SwiftUI iPhone 14. The thin
  peach highlight along his left shirt shoulder is present in the shared idle sheet and on both
  platforms. Cocos had uniformly darkened the Office wall and floor. Raid backdrops now retain
  their original colors above the midpoint and shade the floor to 55% black like SwiftUI.
  All 299 sampled shoulder pixels on the Pixel 6a retained their RGB values across the lighting
  change. The fixed-pose comparison is in `build/parity/adam-line/shoulder-comparison.png`.
- The Cocos Raid HUD shows the pixel crown and BOSS tag, the monster-colored HP border, weakness,
  freeze, poison, mark and defeat. The 1.4× boss width in mixed monster rows follows SwiftUI.
  Shields sit on hero portraits. The local hero has protection chips, teammates have guard/taunt
  icons, and the charge target carries TARGET! until the target changes or goes down. The bot tag
  stays next to the hero's name. Semantic descriptions include the same states.
- Verified on the physical Pixel 6a and Pixel Tablet in both orientations; all eight Raid screen
  instrumentation tests passed on the Pixel 10a. Six Pixel Fold emulator layouts covered both
  displays and narrow covers. At 320dp a long boss name can use two lines to remain legible.
  The Fold5 lock screen prevented a physical badge check during this pass. Visual evidence is in
  `build/parity/combat-badges/` and `build/parity/badges-fold/boss-fold-four-layouts.jpg`.
- Wide Raid fights now place the room header above the monsters and anchor the hand and You card
  to the bottom of the right column. Short windows place the belt beside You. Taller windows stack
  the belt above You and arrange teammates two per row. Changing party size, dying or choosing Watch
  preserves the footer. The room clock advances between snapshots; five room-title taps or one BOT
  tap open System Configuration.
- The physical Pixel 6a and SwiftUI iPhone 14 displayed the same Always Rock warning at 1.8 s.
  Both and the Pixel Tablet finished the Adam fight on the iPad Pro 11-inch host at 7,675 points.
  The Pixel 6a and tablet also passed cross-column drops, both Settings shortcuts, Interrupt, Catch,
  Watch and rotation. All eight Raid screen tests passed on Pixel 10a. The Pixel Fold emulator
  covered unfolding, refolding and narrow-cover portrait behavior. The physical Fold5 was locked.
  See `build/parity/short-landscape/apple/physical-landscape.png` and
  `build/parity/short-fight-fold/candidate-fold-four-layouts.jpg`.
- The Raid hand draws each card at display resolution with cropped artwork, its element's name
  banner, Pixelify rules text and an overlaid cost gem and tag. Below the card's cost the whole
  face uses 25% saturation and 55% opacity, and TalkBack includes “not enough power.” The card
  remains selectable and draggable while the hero is up. The You meter and hand advance together
  from the host's last power reading and refill rate. Between rooms the display holds that reading.
- The Pixel 6a and Pixel Tablet verified zero, mixed and full power in portrait and landscape,
  including a return to full color without another room snapshot. All nine Raid screen tests
  passed on the physical Pixel 10a, including a pixel-color and accessibility regression.
  The SwiftUI iPhone 14 comparison captured two 3-cost cards changing together as mana fell
  from 3 to 2. On the Pixel Fold emulator the card faces and hit targets survived unfolding,
  refolding and going Home and back. The 320dp, 344dp and standard covers showed all four cost
  gems. The Fold5 was locked during that pass; its later hardware check is recorded below. Captures are under `build/parity/low-power/`,
  including `pixel6a-power-threshold.jpg` and `apple/pows/iphone14-2-to-3-mana.png`.
- The final release defeated Adam for 6,250 points with a physical iPad Pro host, SwiftUI iPhone
  14, Cocos Pixel 6a and Pixel Tablet. In an 18.8-second combat sample the Pixel 6a in Standard
  mode averaged 60.03 fps (p95 frame interval 16.83 ms). The tablet in Performance mode averaged
  60.01 fps over 18.7 seconds (p95 16.69 ms).
- Raid cards now show the elemental color around their silhouette when a living monster has the
  matching active weakness. A frozen primary monster gives physical attacks an ice glow. Selecting
  or dragging the card, or the bot pressing it, takes precedence with a broader gold glow. When the
  press ends, the current hint returns. The shadow includes the cost gem and tag and remains
  visible behind a translucent low-power card. SwiftUI rendering references and device captures
  are under `build/parity/raid-hand-glow/`.
- The unlocked physical Galaxy Z Fold5 verified low power and the new shadows on its 904×2316
  cover and 1812×2176 inner display. Android's posture override switched the real active panel
  during a fight; the hinge sensor stayed open. The cover retains portrait during combat. Inner
  portrait and landscape, low-power refill, native drags, refolding and all four cost gems passed.
  A cover screenshot exposed a cropped gold edge on the leftmost card. The scroll viewport now
  extends into the side padding while the cards keep their touch bounds. See
  `fold/gutter-cover-glow-states.jpg` in the same evidence directory.
- The Pixel 6a and Pixel Tablet verified all five elemental colors, shatter and gold selection
  in portrait and landscape. Comparisons with the compiled SwiftUI card showed a small difference
  in the fade at the outer edge. At 12 dp from the selected card, the Pixel 6a's measured gold
  opacity was 0.14 and SwiftUI measured 0.11 at 12 pt. All ten Raid screen tests passed on Pixel 10a.
- The physical iPhone 14, Galaxy Z Fold5, Pixel 6a and Pixel Tablet defeated Adam on the iPad
  host at 6,900 points. During 25.9 seconds of combat the Fold5 inner display presented 120.01 fps
  (p95 interval 8.33 ms). The Pixel 6a and Pixel Tablet each averaged about 60 fps in 19-second
  combat samples. Results and recordings are under `build/parity/raid-hand-glow/`.
- Arena and Raid now share the Cocos card face. Arena caches the visible faces across duel updates.
  The primary opponent's active weakness colors matching cards. Tapping or dragging overrides that
  hint with gold. Low power desaturates and dims the entire face, including the gem and artwork.
  A tap selection stays armed when a different card is dragged to cast. Resizing during a drag ends aim.
  Each card exposes a single TalkBack target with its name, cost, rules and low-power status.
- The physical Pixel 6a and Pixel Tablet verified power thresholds, weakness changes and casts in
  portrait and landscape. The Galaxy Z Fold5 verified them on its cover and inner displays and
  canceled active aims without casting during Android posture changes. The physical SwiftUI iPhone
  14 showed Poison Dagger resting, selected, low on power and dragged. Captures are in
  `build/parity/arena-hand/`. Both accessibility tests and all eleven Raid screen tests passed
  on the Pixel 10a.
- The Arena lobby now shares the Raid hero shelf. Saved heroes show their portrait, class, name
  and selection marker. Tapping a hero animates the selection in place over 150 ms. Holding a hero
  opens their spellbook. The shelf centers the selected hero on entry and retains its position
  when nearby matches change. Match invitations show the creator, class, portrait, match ID and
  compatibility below the create buttons. As in SwiftUI, creating a live 2v2 match is unavailable.
- The Galaxy Z Fold5 kept the selected hero across both displays in portrait and landscape. A
  120 fps recording of a tap showed the selection fade reaching 98% in about 142 ms. From the
  nearby match list, the Fold5 joined a physical SwiftUI iPhone 14. Both devices showed Rhea
  winning the Sky Bridge duel at 300/300 HP with Briar at 0/250. All three accessibility tests
  and eleven Raid screen tests passed on the Pixel 10 and 10a. The Pixel 10 also passed the mesh
  screen test. The Pixel 6a exposed a short-landscape touch bug. Vertical drags starting on
  a hero or a create button now reach the nearby matches. On the fixed build the Fold5 scrolled to
  a second iPhone invitation in cover landscape and cast attacks in the Mushroom Grove duel.
  Both devices reported Rhea at 208/300 HP and Briar at 0/250. The Fold5 and iPhone also completed
  a four-seat Office raid on the physical iPad Pro. Adam defeated the party at 5,425 points.
  Screenshots and recordings are in `build/parity/arena-shelf/`.
- Five taps within a rolling three seconds now open System Configuration from the Kinbrava
  Mesh logo in either lobby, the seated Raid header, and the active Arena match header. The Raid
  fight room title uses the same timing. On the physical SwiftUI iPhone 14, taps one through five
  spanning 3.201 seconds kept the seated lobby open. Tap six opened settings when taps two
  through six spanned 2.249 seconds. Android exposes the logo as one TalkBack target.
- Close and Android Back return to the originating lobby or current match phase. The Pixel 10
  and 10a passed all four accessibility tests and eleven Raid tests. The Arena test opens settings
  from a waiting match, advances the match while settings is open, then returns and casts a card.
  The Pixel 10 also passed the mesh screen test. On the Pixel 6a, Back restored the partly entered
  host code and the exact horizontal bounds of three browsed hero cards. During a four-player
  Office raid, the physical Fold5 and SwiftUI iPhone 14 each opened settings from the boss room
  title, returned to combat and defeated Adam on the iPad Pro host for 6,775 points.
  The Pixel Tablet kept Arena invitation HHHN open through Close and Back. The Pixel 6a joined
  while Settings was open, and the tablet showed the opponent’s live connection there.
  Device captures are in `build/parity/lobby-shortcut/`.
- The Cocos System Configuration sheet slides over the current lobby or match. Compact portrait
  places the grabber below Android’s mandatory gesture inset. Compact landscape fills the window.
  A large window shows a centered form up to 580 × 660 dp, measured on the SwiftUI iPad Pro.
  The list scrolls independently. A short pull restores the form. Releasing a long pull saves
  the settings through the same path as Close and Android Back. TalkBack focus stays in the sheet.
  The Fold5 cover recorded a 480 ms opening slide at 120 Hz. The SwiftUI iPad recording measured
  483 ms. A physical Fold5 and Pixel 6a both exposed a conflict between the original grabber
  position and Android's mandatory system gestures. The Galaxy S20+ also passed the regression
  that swipes through the OS input dispatcher. A release launch with system animations disabled
  returned from the sheet to Main. The Pixel 6a and Pixel Tablet retained the selected hero and edited event
  name after swipe dismissal in both orientations. The Pixel 10 and 10a each passed the five
  accessibility tests and eleven Raid tests. Captures are in `build/parity/settings-sheet/`.
- System Configuration now uses the shaped Pixelify Sans Bold title and Regular SDK version on
  the same baseline. The portrait title measured 245.3 dp on Pixel 6a and 245.0 dp on Pixel Tablet,
  compared with 245.7 pt on the SwiftUI iPhone. On the Fold5 cover the two labels fit with a
  9.9 dp gap. At large text sizes a narrow window can place the version on a second row.
  Screenshots and typography regression results are in `build/parity/settings-title/`.
- Live Arena snapshots now redraw the board beneath System Configuration. On the physical
  Pixel Tablet, a screenshot regression samples both sides of the open sheet as an opponent
  joins. It failed against the previous APK and passed against the fix. Closing the sheet then
  exposed the live hand and the test cast Backstab through the same match driver. Results are
  in `build/parity/arena-backdrop/`.
- A physical SwiftUI iPhone 14 joined separate Arena matches advertised by a Fold5 and a Pixel
  Tablet while each Android player had System Configuration open. The board redrew behind the
  sheet on both. The Fold5 kept the sheet on its cover and rotated inner display, and the tablet
  kept it through rotation. After Back, each Android player cast Backstab on Rhea. Both peers
  showed 14 damage and 286/300 HP. Each Android player reached Defeat and the iPhone reached
  Victory. Screenshots and the tablet recording are in `build/parity/arena-peer-sheet/`.
- Rehearsed the Compose v1 → Cocos v2 upgrade again on a disposable arm64 emulator. A human
  Compose hero played a raid against an iPad simulator, received a registered prize, and selected
  Reduced effects in Settings. With networking disabled, installing the candidate over Compose
  retained both heroes, selection, identity, Android UID, saved settings and the same visible
  prize. This used matching debug signatures and the rehearsal package ID. The checker now
  compares optional event, effects, bot and last-join settings for older installs as well.
- The primary Arena opponent's red HP gauge now animates on its own Cocos draw node. Its
  previous gold damage trail remained visible after the red fill settled. In a physical
  Pixel Tablet versus iPhone 14 match, the updated gauge showed just the moving red fill.
  Sampling the middle 80% of the visible width change gave 134 ms on the tablet and 125 ms
  in the SwiftUI iPhone simulator recording. These are single hits with different damage
  amounts. The recordings and sampled frames are in `build/parity/production-motion/`.
- Checked release APK updates under the real `com.ditto.runeraid` ID on a disposable emulator.
  The Mac-signed Compose and Cocos releases retained the UID, two heroes and Reduced effects
  offline. APKs copied from the lab show two earlier signing certificates. The Pixel 6, 6a,
  10, 10a and Fold5 share one, and the Pixel Tablet and S20+ share the other. Android rejected
  the Mac-signed update over a copy from each group. Preserving the installed player data
  during a rollout requires signing for the corresponding group. The SM-X400 and A51 had no
  installation under that ID at inspection. All tests used copies of the distributed APKs.
- Xcode signed the player and host with the lab team's development credentials. The full build
  script passed all 12 steps, including iOS hardware and macOS builds. All 18 Raid balance gates
  passed. The separate Cocos four-ABI Kotlin Ditto release passed APK and ELF 16 KB alignment
  checks. Cross-platform captures and logs are local under `build/parity/signed-iphone-raid/`.
- Menu captures in `build/parity/` compare a SwiftUI iPhone simulator build of the PR with physical
  Android phones in portrait and landscape. The Pixel 3a XL, Galaxy A51, Pixel 6a and Pixel 10a
  displayed the menu; the Galaxy Z Fold5 displayed it on cover and inner screens. On the Pixel 10a,
  tested opening Arena and the spellbook, rotating
  while the book was open, and using system Back twice to return to the Main screen.
- The Galaxy A51 (SM-A515U) and Galaxy S20+ ran the current Cocos release on Android 13.
  Both completed the Arena replay at 28.5 seconds with the expected 0/250 versus 30/300 HP.
  Both passed Arena selection and casting. The A51 exposed a cold-start race in the Adam
  recovery test. Waiting for the native menu before publishing its Office fixture passed on
  cold starts in both A51 orientations, on the Pixel 10a and on the Galaxy Z Fold5.
  Both Samsung phones won a 7,225-point Office raid with an iPhone 14 and iPad Pro host.
  The A51 averaged 59.72 fps over
  17.87 seconds in portrait and 59.83 fps over 17.68 seconds in landscape. The S20+ averaged
  60.18 fps over 14.72 seconds in landscape. The 95th-percentile frame intervals were 16.84,
  16.85 and 16.70 ms respectively. Logs and screenshots are in `build/parity/samsung-check/`.
- On the SM-X400 (Android 17), tapping Arena on the cold-launch menu opened the lobby. The
  signed release completed the reference Arena replay at 28.5 seconds in portrait and landscape.
  Touch and accessibility checks covered card selection, targeted casts and canceling a drag on
  rotation. Adam’s rising +16% heal cleared his sprite in both orientations. Measured against
  the original Office backdrop, his head and soles matched the iPad host within one source pixel.
  The tablet and SwiftUI iPhone 14 won a 7,500-point raid on the iPad Pro host. During 16.7-second
  combat samples the tablet presented 89.56 fps in each orientation. The 95th-percentile frame
  interval was 11.37 ms in portrait and 11.35 ms in landscape. Screenshots, frame timestamps
  and test results are in `build/parity/samsung-check/x400/`.
- Three short portrait runs of the signed `kotlinDitto` release with the deterministic Arena replay
  and full effects sampled SurfaceFlinger presentation times for about four seconds of live replay
  per run. FPS ranges: Pixel 3a XL 56.7–58.5, SM-A515U 59.1–59.6, Pixel 6a 59.7, Pixel 10a 60.0.
  One Pixel 3a XL run reached 33.27 ms at p95. These short samples cover the offline replay.
  Per-run values are in `build/parity/offline-arena-release.csv`.
- The installed physical iPhone 14 has an additional Tournament menu entry absent from the checked-out
  SwiftUI and shared sources. Tournament is separate work. PR #6 is the agreed parity reference. The `cppDitto` build requires its pinned SDK artifacts.

## Android Cocos2d-x/C++ POC (2026-11-25, branch `android-cplusplus`)

- **Scope:** the target is Android running C++. C++ interoperates with the unchanged Kotlin Android
  player; Swift/SpriteKit is only the visual and behavioral reference. There is no C++↔Swift gate,
  no Apple code change, and no Apple-device requirement. Production Android remains unchanged apart
  from the existing inert `rogue_mage_v1` replay hook.
- **Passed:** Task 2 document interoperability and Task 3 thin protocol-8 C++↔Kotlin Arena matches on
  the physical Pixel Tablet and Galaxy Z Fold5, with C++ in both peer-key roles (`CP1E` lower/connect,
  `CP1G` higher/accept). C++ carries opaque Wire `Envelope` bytes only; Kotlin/`shared` owns all game,
  HLC, witness, ending, and record rules. Both sides derived identical death stamps and complementary
  outcomes and wrote exactly one non-claimable result per hero, with no claims. Final Task 3 POC APK
  SHA-256: `d2572333f90809fbf365d83264b2ec431a87039fc112b20ac6141410f5af273a`.
- **Recovery passed:** clean lower-key reconnect `RC7C` and ungraceful higher-key disappearance `RU7A`
  passed on the physical Pixel Tablet C++ POC and unchanged Fold5 Kotlin app. Both retained one
  `rr_ctrl`, reopened `rr_live` once with two active streams, and wrote exactly two complementary
  confirmed results with no claims. `RU7A` observed 44 stale messages and one stale close rejected by
  generation. Recovery POC APK SHA-256:
  `9f9c1afd8d4a6952114a0de3f5af5f38ffbd1e22c80f8f92f7e89d70b10f367a`.
- **Stages 3, 4 & Stage 5 (Pixel 10a + Pixel Tablet) complete (2026-11-26/27):**
  - **Stage 3/4:** persisted emoji/non-ASCII identity and event/bot prefs, 3-peer forced TCP relay (`RFCW90F7G4B`→`192.168.0.16:4040`→`5C091JEA328801` across `runs`, `arenaResults`, `claims`), shared `Leaderboard.arenaWins` with bot exclusion, `ends.<playerId>` fallback (`FBC1`, `FBK1`), crossing double-KO (`DK01`, `DK02`), 2 s / 10 s `dqlDelay` fault injection (`DQ02`, `DQ10`), 180 s timeout (`T180`), `rr_live` conflation (`WVND`), `rr_ctrl` overflow recovery (`CRUC`), refused duplicate streams (`streamRaceTest`), host ASAN/UBSAN (`callbacks=3`), and a 20-match / 53-stream-cycle mixed-SDK soak (`20/20 PASS`, `pidSame=yes`, `+27.1 MB` PSS) all passed.
  - **Stage 5 (pooled release, Pixel 10a + Pixel Tablet + Galaxy Z Fold5):** `ArenaShellScene.cpp` pooling + `AppDelegate.cpp` `isCocosDirectorReady()` guard. On Pixel 10a `standard/full`, Cocos (Arms B/C) hits `60.0–60.1 fps` / `0.00%` SF jank / `0` App Deadline Missed (`1199/1199` On-time Present) vs Arm A `2.25%` gfxinfo jank / `6` App Deadline Missed / `3` Dropped Frames. Live `transports=lan` Pixel 10a ↔ Pixel Tablet: Arm C `58.4–59.5 fps`, `0.04–0.12%` SF jank, `1198/1199` On-time Present (`0` App Deadline Missed, `0` Dropped Frames), RTT p50/p95 `16–17 / 21–29 ms` (vs Arm A `13–15 / 20–75 ms`, `6` App Deadline Missed), `CALLBACK_TO_PUBLISH` p50 `4.42–4.73 ms`. On **Galaxy Z Fold5 (`RFCW90F7G4B`)** post-pool: Inner (`1812x2176`, `120 Hz`) & Cover (`904x2316`, `120 Hz`) both hit `119.7–119.8 fps` / `0.03%–0.07%` SF jank; Perfetto 20 s Fold5 Inner cut Arm C `onDrawFrame` `p90/p99` from `15.51 / 19.88 ms` to `6.26 / 7.73 ms` (`-59.6% / -61.1%`, under `8.33 ms`) and `GLThread` CPU `-21.4%`; live 120 Hz `transports=lan` Fold5 ↔ Pixel Tablet hit `120.0 fps` / `0.02%` SF jank (`REXU`, Arm C, `RTT p50/p95 = 13/28 ms`) and `120.0 fps` / `0.00%` SF jank (`VHYT`, Arm B, `RTT p50/p95 = 13/22 ms`). User visually approved the parity sheets (`build/ditto-cpp-replay/visual-approval/`). Device HWASAN (`UDYC`) passed with `0` errors/tombstones, and a 30-min `effects=full` / `standard` soak (`1823 s`) completed 8 cold restarts + 66 continuous `onNewIntent` cycles (`0` crashes, `0` new tombstones, `60.0 fps` / `0.00%` SF jank, `+38.0 MB` PSS).
  - **Stage 2 enhanced-animation workload (measured separately, 2026-11-27):** Implemented behind `CocosEffectsChoice`/`CocosGameMode`, `CocosEventBuffer` (16-entry / 2500 ms `seq` ring), `KotlinEventTracker`, and an interruptible `fxRoot` layer in `ArenaShellScene.cpp` with unchanged shared gameplay timing. Signed 16 KB release baselines (`build/ditto-cpp-perf/stage2-enhanced/` & `s20plus-stage2/`) hold `60.0 fps` / `0.00%–0.13%` SF jank on Pixel 10a, `59.1–60.1 fps` / `0.06%–0.27%` on Pixel Tablet, `119.6–119.8 fps` / `0.03%–0.07%` on Fold5 inner/cover, and `60.1 fps` / `0.06%` on **Galaxy S20+** (`SM-G986U`, Android 13 / API 33, `1.40%–1.86%` HWUI jank on Arm A; `GameManager` `UNSUPPORTED` uses `--es effects full`). 20 s Perfetto `std-full` traces report `1,199/1,199` On-time Present (`0` App Deadline Missed) on Pixel 10a, `2,393` `onDrawFrame` calls (`119.7 fps`) on Fold5 inner, and `1,195` `onDrawFrame` calls / `1,204/1,204` SF `On-time Present` on Galaxy S20+. Live `effects=full` matches completed across Pixel 10a Arm C (`YWHP`, `KWYK`, `CERJ`), Fold5 Arm C (`JTAC`), Fold5 Arm B (`ADFW`), Galaxy S20+ Arm C over `P2PWiFi` (`VHAH`: `WIN`, `replayVerified=true`, `RTT p50/p95/p99 = 46/109/199 ms`, `0` crashes/tombstones), plus interactive tap-lift/drag/target-ring verification (`HCTD`).
  - **Clean Maven consumer streams (`003`, 2026-11-27):** Exact unchanged consumer APK (`f007a90c...`) passed reliable Tablet↔Pixel 10a (`5 × 4096 B`), unreliable Tablet↔Pixel 10a (`5 × 1024 B`, `max_send_size=1410`), and reliable Tablet↔Fold5 (`5 × 4096 B`); `003` marked resolved (transient 2026-11-25 network/environment event).
  - **POC Go/No-Go Recommendation (Deliverable 7):** See `docs/ditto-cpp-datastreams/poc-recommendation.md` (Conditional GO on Cocos + C++ Ditto `Arm C` with `Arm B` control retained until `002` 16 KB alignment lands upstream).
  - **Deferred / not verified on hardware:** low-end Pixel 6/6a (not attached). Details: `docs/ditto-cpp-datastreams/next-tasks.md` and `stage1b-android-build.md`.

## Player Main screen and mode lobbies (2026-11-24, branch `new-main-screen`)

- **Main screen (both player apps):** after the splash, a centred column over a backdrop: Kinbrava Mesh wordmark, emblem, six buttons with pixel art (DEMO, RAID W/HOST, ARENA PVP, LEADERBOARDS, SETTINGS, PRESENCE VIEWER), the device code and the Ditto credit. DEMO does nothing yet; LEADERBOARDS opens the existing leaderboard. Rules and text are twins (`MainMenu`, tested on both).
- **Lobbies:** the RAID / ARENA tiles are gone. Raid join screen: back arrow, brand, "RAID · WITH A HOST", the host card (CODE + JOIN), the hero shelf. Arena lobby: brand, "ARENA PVP · NO HOST", the hero shelf, CREATE A 1V1 MATCH, CREATE A 2V2 MATCH (shown, does nothing: 2v2 isn't built), open matches. The cog and the mesh-graph icon are gone from the lobbies and the fight header; Settings and the Presence Viewer open from the Main screen only (the 5-tap shortcut and the BOT badge still open Settings).
- **Launch:** a remembered join code no longer joins by itself (the phone opens on the Main screen); `RR_JOIN_CODE` / `--es joinCode`, the Arena switches and a saved bot still go straight to play.
- **After play:** LEAVE (Raid lobby, results) lands on the Raid join screen, "Back to the lobby" on the Arena lobby; each has the back arrow to the Main screen (the Raid one also while a join is still looking or connecting).
- **Art (PixelLab, 5 generations, 2026-11-24):** `art/icons` `menu_demo` (spellbook) and `menu_leaderboards` (trophy), and the backdrop `art/menu` (a moonlit fantasy castle, `background_menu.png`; third try: the first had teal "mesh" beams the user asked to drop, the second stray light rays), installed in both apps.
- **Checked:** `tools/build-all.sh` 12/12 PASS; RRFormat `MainMenuTests`, android/net `MainMenuTest`. A raid on a Mac host with a physical Pixel 10a and the iPhone 18 Pro simulator as bots (Easy, won in 3:12), then both as humans: LEAVE on VICTORY → Raid join screen → back → Main screen. Pixel 10a: Arena match created, Cancel → Arena lobby → back → Main screen.
- **Not verified:** a full Arena duel and "Back to the lobby" after it (needs two physical phones); the iPad host, iPhone 14, Fold5 and the other lab devices (not attached); `:shared:simulate` not run (no rules changed).

## Launch splash (2026-11-23, branch `start-screen`)

- **What:** every cold launch of the host, the Apple player and the Android player opens on a Kinbrava Mesh splash (wordmark, emblem, "Powered by", Ditto logo; navy-to-black glow), ~2.8 s, tap to skip. One splash: the iOS launch screen and the Android 12+ system splash are plain black and lead into it. Details: guide 06, "Launch splash". Skip switch: `RR_SPLASH=0` / `--ez splash false`.
- **Verified on hardware:** iPad Pro host and iPhone 11 player (iPhone 14 wasn't connected); Pixel 10, Pixel Tablet, Galaxy Z Fold5 inner screen and S20+ (Android 13) splash screenshots; a Pixel 10 cold-launch recording shows black, then the splash, then the menu (no second splash); tap-to-skip and no replay on rotation (Pixel 10). Installed on every Android lab device. Not run: a raid on the new build.

## PvP equal attack decks (2026-11-23)

- **What:** every class has exactly 4 attacks in the PvP Arena, through a per-class `arenaDeck` in `balance/balance.json` (replaces `arenaCard`; Raid decks unchanged). Taunt is out of every PvP deck. New Arena-only cards: Shield Bash (108), Judgment (407), Scorch (209), Mana Shield (208), with approved PixelLab art installed in both apps. Siphon is 17 damage; Mage Arena HP 300; Mage weaknesses poison + ice, Rogue fire + ice (every class has a weakness another class can hit). `Balance.validate()` rejects a file with an unequal attack count. Fix wave: Shield Bash is cost 1, 8 physical; balance version 5 is the Arena rules version, written as `rules` in each `arenaMatches` document, and the lobby shows a match from another version as "needs update" (not joinable; auto-join skips it). Small fixes (2026-11-23): the Arena auto-play bot and `ArenaSim` share `ArenaBot` with a "stale card" rule (an attack held for 5 of its casts is played at 6+ power), so Shield Bash and Radiant Mark get cast; Rogue Arena HP 270 → 250 keeps every class 0.40–0.60; balance version 6.
- **Balance:** new `./gradlew :shared:simulateArena` (bot-vs-bot 1v1) writes `docs/arena-sim.md`; win rates Warrior .50, Mage .50, Cleric .55, Rogue .45 (target 0.40-0.60). Plan: `docs/superpowers/plans/2026-11-23-pvp-equal-attack-decks.md`; reports: `.superpowers/sdd/2026-11-23-pvp-equal-attack-decks/`.
- **Docs:** game design (Arena mode), guides 02, 05 and 06, the game-rules and build-and-test skills, AGENTS.md.
- **Verified:** see `.superpowers/sdd/2026-11-23-pvp-equal-attack-decks/task-3-report.md` (mock-2v2 hands on a physical Android phone and an iOS simulator). The Android-vs-iOS match on the physical lab devices is not yet run.

## Kinbrava Mesh branding (2026-11-23)

Approved artwork is installed into Apple host/player and Android. Native menu titles and Ditto credit use the approved art; app display names use Kinbrava Mesh. Apple uses the layered Icon Composer file, Android adaptive + monochrome icons. The six-button starting screen remains a design preview; existing navigation is retained. Validation: all 12 builds/checks and 18 balance gates pass; physical iPad + iPhone 14 + Pixel 10a + Fold5 raid won with all three rooms cleared. See [branding integration and validation](kinbrava-branding.md).

## Android fight performance: Game Mode support and cheap frames (2026-11-22)

- **What:**
  - The Android app is a game (Game Mode). Full effects in performance mode, reduced effects otherwise; System Configuration shows the mode and has an Auto/Full/Reduced override.
  - The fight redraws only what changes: per-State reads, no fight-wide recomposition at 20 Hz (the FightClock still ticks every 50 ms, read only in draw and layout), cached chrome and cards, property-only motion, Adam's loop sleeping between poses.
  - Spec: `docs/superpowers/specs/2026-11-22-android-fight-performance-design.md`. Plan: `docs/superpowers/plans/2026-11-22-android-fight-performance.md`. Reports: `.superpowers/sdd/2026-11-22-android-fight-performance/`. Tools and full tables: `tools/perf/`, guide 02 §Android animation performance. iOS unchanged.
- **Before → after** (Fold5 inner, 120 Hz, thermal 0, release, untraced median of 3 × 30 s; janky %):

  | Mode (effects) | Idle | Real play |
  | --- | --- | --- |
  | performance (full) | 15.2 → **4.4** | 5.3 → **1.6** |
  | standard (reduced) | 31.7 → **7.6–10.4** (red) | 12.2 → **3.7** |

  - Cover, real play: 1.2 % (performance) and 3.4 % (standard). Bot mode: 0.6 %.
  - Draw ops per frame: about 102 → 33–42. No saveLayer in every frame.
  - Still red:
    - G3 p99: 5.5–7.2 ms against 4.
    - G4: 3.0–4.2 ms against 3.0. Over in standard idle (4.16), bot mode (3.64), standard play (3.17) and performance play (3.15); performance idle is 2.98.
    - G7 (cold frames): 8.5–9.4 ms against 7.5.
    - G2 in idle, in traced 20 s windows:
      - standard: 5.7 % (63 misses a minute) against the baseline's 1.5 % (45 a minute);
      - performance: 4.6 % (90 a minute) against 5.7 % (144 a minute).
      - The standard rise is mostly a ratio effect: 62 % fewer frames, and 21 against 15 misses is within single-trace noise. Real play passes G2.
    - Standard idle stays red on G1 because isolated frames at the floor clock are late.
  - Pixel 10a not measured (locked).
- **Verified:**
  - `tools/build-all.sh` 12 × PASS; `:shared:simulate` 18/18; Android unit tests green; `tools/rrnet-view-tests.sh` green.
  - A Normal run on the physical iPad host through the Treasure room. The Fold5 played as a human in performance mode, then one room in standard; the iPhone 14 was a bot.
  - Game Mode switched with the app in the background mid-fight: effects changed on resume, with no restart.
  - Fold and unfold mid-fight at font scale 1.3: nothing stale.
  - Not covered:
    - In the iPad run the Fold5 claimed no Treasure potion: the tap missed the 7 s window. The TREASURE row and the bot's claims did show.
    - Bot mode was measured in performance mode only.

## Messages in the Message card, treasure after the fight, names not slots (2026-11-21)

- **What** (user feedback on the new fight screen; spec `docs/superpowers/specs/2026-11-21-messages-treasure-names-design.md`, plan `docs/superpowers/plans/2026-11-21-messages-treasure-names.md`, reports `.superpowers/sdd/2026-11-21-messages-treasure-names/`):
  - **Every fight message is in the Message card**, up to two rows (warning, then heal catch, then the latest other message). The heal catch ("HEAL FROM <NAME>" + timing bar) is caught by tapping or swiping up on the card; nothing covers the cards, belt or You card. ROOM CLEARED moved into the card. A heal of 0 shows no line (it was "Healed +0").
  - **Treasure after the fight:** a Treasure room fights like a normal room; its 10–12 potions and the 50 % party heal come at the clear. Phones claim potions from the TREASURE row on the results screen (FULL when the belt is full); the host's results show who took each. No loot buttons during a fight.
  - **Your claim shows (final fix wave):** on the phones a taken potion stays in the TREASURE row, greyed and labelled "YOU" (green) or with the taker's name, and the header shows your belt ("BELT 2/4 · TAP ONE · +50"). The taker travels as `LootDrop.claimed_by` (field 4, appended; fixtures regenerated). Also: Android's heal catch now matches iOS (a tap or a ≥ 30 dp swipe up; sideways or down does nothing; the results strip grades at the release, not with a stale progress), and Android party frames keep the name's case like iOS.
  - **Names, not slots:** hero name, else class, everywhere players read (heal catch, heal and guard lines, warnings, party frames, results rows); the lobby status line no longer says "Player N". AGENTS.md has the rule.
  - **Monsters stand on the floor** in the phone's monster panel with name, HP bar and status above them (as on the host); no wind-up line on the tile.
- **Done:** shared rules (Task 1), helpers (Task 2), iOS (Task 3), Android and docs (Task 4: Message card, TREASURE row, names, monster panel, `HealLine` / `HealCatchGrade` twins with the Swift vectors). Android checked on the emulator (Pixel-10a size and a Fold5-cover-size window / font scale 1.3) against a Mac host.
- **Verified:** `tools/build-all.sh` 12 × PASS and `:shared:simulate` 18 of 18 gates (before the final fix wave; after it: RRNet / RRFormat 158 tests, android/net 138, shared jvmTest 416, fixtures check, both Apple schemes and the Android debug build).
- **In progress:** the physical run (iPad host, iPhone 14, Pixel 10a, Fold5: a Normal run through the Treasure room with a heal catch during a fight). Until it lands every item above is **not verified on hardware**.
- **Open:** `docs/guide/09-known-gaps.md` §Messages, treasure and names.

## Player fight screen: a game screen, not a hybrid app (2026-11-21)

- **What:** the phone's Raid fight is rebuilt as a game screen on iOS and Android.
  - Spec: `docs/superpowers/specs/2026-11-21-player-fight-screen-design.md`. Plan: `docs/superpowers/plans/2026-11-21-player-fight-screen.md`. Reports: `.superpowers/sdd/2026-11-21-player-fight-screen/`.
  - Order: Header · Message · Monsters (in the room's background art) · Party (the others only) · Cards · Belt · You. Wide: monsters left, the rest right.
  - Cards are pixel trading cards: a frame per kind (steel, fire, ice, gold, poison, support) + one picture per card (27, user-approved) + live cost, name, rules and tag.
  - The You card is a drop target. A helping card let go over a monster casts on you (the user's rule). Heal may now target yourself (30 %, no catch); Ditto Office got a party-of-4 pace and HP.
  - How it works: guide 06 §Raid battle; art: guide 02 (`cards` set, card frames, `stretch_frames.py`).
- **Fixed in the final pass (Task 6):**
  - iOS: on every non-tight portrait iPhone (390–402 pt: iPhone 14, iPhone 17) the fight was wider than the screen once the card art was installed (a filled picture sized its card). Seen on the physical iPhone 14, reproduced on an iPhone 17 simulator, fixed (`PlayingCard` picture as an overlay) and rechecked on both.
  - Android: a hand slot kept the previous card's picture under the new card's name after a cast (`produceState` kept its value across keys). Fixed and rechecked on the Pixel.
  - Android: the room background panel keeps the old room held until the new image arrives (`HoldHandoff`, unit tested), so a slow decode can't draw a recycled bitmap.
- **Verified:** `tools/build-all.sh` 12 × PASS; `:shared:simulate` 18 of 18 gates; android/net unit tests 130/0.
  - Hardware (physical iPad Pro 11 host, iPhone 14 human seat, Pixel 10a human-driven, Fold5 bot): normal Easy raids and a Ditto Office fight. On the Pixel: Heal dropped on a monster healed the caster; Divine Shield dropped on the You card shielded the caster; Heal / Divine Shield on a teammate; attacks; knocked-down state; telegraph with INTERRUPT and TARGET! on the You card. Fold5 inner screen: the wide layout and Ditto Office with Adam animating.
  - Not verified on hardware: a self-cast drop on the physical iPhone (it can't be tapped from the Mac; its seat was a human one that didn't play); the heal-catch strip in pixels.
- **Open:** `docs/guide/09-known-gaps.md` §Player fight screen.

## Ditto Office: the hidden Adam Fish level (2026-11-21)

- **What:** a hidden one-room level with Ditto's CEO, Adam Fish, as the boss. He is the first animated monster.
  - Spec: `docs/superpowers/specs/2026-11-20-ditto-office-adam-design.md`.
  - Plan: `docs/superpowers/plans/2026-11-20-ditto-office-adam.md`.
  - Reports: `.superpowers/sdd/2026-11-20-ditto-office-adam/`.
- **Secret entry.** In the host's presence viewer, type `adam_fish` and tap the search icon (Return also works).
  - Case and surrounding spaces are ignored.
  - Host only and lobby only; phones and runs treat it as an ordinary search.
  - The host lobby shows a DITTO OFFICE banner ("It takes a team to beat the CEO.") with BACK TO NORMAL; phones show a DITTO OFFICE card.
  - The mode lasts one run. Test switch: `RR_DITTO_OFFICE=1`.
- **Fight.** Fixed Hard-level numbers, the same on every table.
  - Gates: an Expert team of 3 wins 40–60 % and a solo Expert 10–20 %, and the win rate rises with party size.
  - Moves: Karate Chop, Always Rock (three counts) and Vulcan Salute, then once Executive Recovery (heals to 75 %, can be interrupted) and phase two.
  - Phones' header reads "BOSS · ROOM 1/1 · DITTO OFFICE". Records are labelled DITTO OFFICE and get their own TOP TEAMS board.
- **Animations** on the host, the iOS phone and the Android phone.
  - Format: one JSON description per monster plus a cropped sheet per clip, played from the State (presentation only).
  - It is the prototype for animating more monsters: `docs/guide/02-tools-testing-and-art.md` §Animated monsters.
  - The host's weakness glow is now a silhouette outline for every monster.
- **Android performance** (release builds on the physical phones; budgets in the spec):
  - **Jank:** every fight window was ≤ 2.3 % (≤ 1.2 % outside the fold transitions themselves), against 0.07–0.95 % in normal rooms.
  - **Skipped frames:** one Choreographer warning, 69 frames on the Pixel, 1 s after a 170 ms GC at about 116 MB live heap (about 100 MB of it leak; below). None in the other fight windows, or in two profileable-release fights at normal heap.
  - **Memory:** the animations pass. The sheets (Graphics) are released after each fight, and fights don't grow the Java heap: two dumps a fight apart were 26 MB reachable each.
    - The release build's live Java heap does grow about 8 MB an hour with uptime, in any screen, from a Ditto 5.2.0 JNI-local leak in its network-interface sweep (SF-020; control: 39 minutes idle on the join screen shows the same).
    - Over a 10-hour idle that reached 84–110 MB, over the spec's 40 MB heap budget. That budget is not met while the SDK leaks; the workaround is to relaunch the phone apps daily at events.
  - **RTT:** the same in normal rooms and Adam fights.
  - **Not reproduced:** the 21.76 % Fold5 spike.
  - Full tables: `task-4-report.md`.
- **Phone protocol 8** (the Arena's kill order). Every device at a table needs this generation.
- **Open:** `docs/guide/09-known-gaps.md` §Ditto Office.

## Pixel `Rejected(InvalidTarget)`: phones join a table whose host is in presence (2026-11-20)

- **Root cause:** the Pixel was never connecting to the iPad. Ditto's DEBUG log shows every failing connect aimed at the Mac host `pkAocCgkMDKv_o063…` (table FUPH, not running): "Failed to find next hop … NoRoute" → `Rejected(InvalidTarget)`. The phone's saved bot mode joins FUPH, and that table's document (status `open` forever) named the gone Mac. The launch-only `--es joinCode LABX` was silently dropped when the app was already running (`am start`: "intent has been delivered to currently running top-most instance"; no `onNewIntent`). The hub log printed `pkAocCgk` for every peer, so it looked like the iPad. The same failure hits any phone when a newer `tables` document with the same code belongs to a gone host (reproduced with an iPad simulator host).
- **Fix:**
  - `TableChoice` (RRFormat + `android/net`, twin tests). `rr_ctrl` to the current host open: never switch (also with no document after NEW CODE). Closed: keep it 10 s from the close, then another host in presence wins; with none, keep reconnecting. Joining: a host in presence first, then newest. Both `TableClient`s choose again every second (`repickTable`) and log the choice (`table LABX: … → iPad [pkAocCgkMCTbI49Lg] in presence …`). A seated phone moves about 13 s after its host quits (fix rounds 1–3, `report.md`).
  - Android `MainActivity` is `singleTop` and applies launch switches in `onNewIntent`.
  - Both StreamHubs log 17-character keys (Ditto's prefix) and add `[not in presence]` to failed connects.
  - SF-019: no skill lists `InvalidTarget`.
- **Verified:**
  - `TableChoiceTest` / `TableChoiceTests`, 8 each: 4 red on the old rule, then green.
  - `tools/build-all.sh`: 12 × PASS. `:shared:simulate`: 10/10 gates.
  - Hardware (iPad Pro 11 M4 host, Pixel 10a, Fold5, iPhone 14), with a gone simulator host's LABX table in the mesh:
    - 3 host restarts × 2 Android phones: all joined without a relaunch, 0.4–6.4 s after Ditto started, every connect aimed at the iPad.
    - 2 runs where the gone table was newer: both phones connected on attempt 1, 1.1–2.4 s after start. The old build stayed on the gone host for good.
    - A warm `am start` with switches on the Pixel: joined on attempt 1.
    - The iPhone 14 (Swift path) joined.
    - An Easy bot raid (Pixel + iPhone 14) was won.
  - Report: `.superpowers/sdd/2026-11-20-pixel-invalidtarget/report.md`.
- **Device state:**
  - iPad: final host build, only `RR_HOST_CODE=LABX`.
  - Pixel: final build, prefs identical to the backup (saved bot mode FUPH, which now matches no table, so it sits looking up).
  - Fold5: final build, prefs restored (a fresh `claimCodeNext` on launch, as for any human phone).
  - iPhone 14: final player build, the test hero "Bot Warrior" removed, "Fourteen" selected.
  - iPad Pro 13" M5 simulator: its host table moved to code SIMX, app stopped.

## Stream reconnect: a half-open `rr_live` no longer blocks a phone (2026-11-20, fix round 1)

- **What:** fixes the Pixel 10a's `rr_live` being refused with `Rejected(ConnectionRejected)` for the rest of a run (Jungle Normal run A). **Root cause:** Ditto refuses a new stream on a (peer, topic) while the other side's end of an old one is still open, before the bind callback runs (SF-016). The host closed streams only when a whole peer went silent, and `rr_ctrl` Pings kept the peer "alive", so a dead `rr_live` stayed open on the host for good. **Two triggers shown on hardware:**
  - (a) a phone reconnect whose handshake timed out (`Rejected(HandshakeTimedOut)`) after the host had already opened the stream. The reliable orphan ends `closedByRemote`; the unreliable one stays open (SF-017). This one is in a lab log.
  - (b) the phone's end vanishing without the host hearing (reproduced with `abandon`; what does it in the field is unknown).
- **Fix (both StreamHubs, `StreamLiveness` in RRFormat / `android/net`):**
  - Ping/Pong go on every open stream (Pong on the same topic; RTT from `rr_ctrl` only).
  - Peer rule unchanged: 3 s.
  - Per-stream rules, 5 s, while the peer still talks on the other topic: a topic the peer pings on (remembered across reopens) that goes quiet, or an **accepted** stream that never hears its Hello (every build sends Hello first on each stream it connects). Either is closed alone.
  - Never closed alone: a connected stream that hears nothing, or an accepted one that got a Hello from a non-pinging (older) peer. So no protocol bump; the field case needs the new **host**.
  - Why 5 s: in a Bluetooth-only Normal raid the longest gap on any stream was 1.1 s, with 0 closes; 5 s allows 4 lost Pings in a row.
  - Kept diagnostics: accept/connect attempts and results, every close with its cause and status, open streams and `max gap ms` per stream in the `stats` line.
  - Test switch `RR_DROP_LIVE=<s>:close|abandon|dup|orphan` / `--es dropLive …`.
  - Docs: 03-networking §Silence; SF-016, SF-017; report `.superpowers/sdd/2026-11-20-stream-reconnect/report.md`.
- **Verified:**
  - Tests: twin `StreamLivenessTests` / `StreamLivenessTest`, 10 each. Red first: a compile error, then 3 failing assertions per platform (the accepted rule, sticky pinging, the stream limit) before the rules were added. RRFormatTests 41, `:android:net` 42; all 12 `tools/build-all.sh` steps PASS.
  - **Physical iPad Pro 11 M4 host + Pixel 10a:**
    - `orphan` against the previous host: stuck for good (`live 0/s`, refused every 4 s).
    - `orphan` against the new host: the host closed the never-heard `rr_live` and the phone reconnected in 4.2 s (3 s limit) and 9.9 s (final 5 s limit).
    - `abandon` recovered in 4.5 s (round-0 build, 3 s limit only; not re-run on the final 5 s build).
    - A Bluetooth-only Normal raid: won, 0 stream closes.
    - A final full Normal raid with a forced `orphan` drop: all 4 rooms, the phone live again after the drop. It ended in DEFEAT at the boss (gameplay, with 2 Good host bots + the bot phone), and no other stream closes or refusals except one whole-peer 3 s close at raid start during a host pause (it reconnected; the 3 s peer limit is untested against host stalls).
  - iOS phone path: iPhone Duo **simulator** vs the physical iPad, `abandon` recovered. `orphan` didn't trigger there: the 25 ms handshake finished in time.
- **Not verified:** a physical iPhone (the iPhone 14 is still unavailable to devicectl); the field cause of trigger (b); the host's end dying while the phone keeps its own (unit tests only); an older host (it keeps the bug).
- **Device state at handoff:**
  - iPad host: final build, launched with only `RR_HOST_CODE=LABX`.
  - Pixel 10a: final build, prefs byte-identical (bot mode FUPH), launched.
  - Fold5: final build, prefs unchanged, launched normally.
  - iPhone Duo simulator: final build, prefs byte-identical, launched.
  - iPhone 14: unavailable, not touched.
  - Other simulators: untouched.

## System Configuration screen (2026-11-20)

- **What:** the cog opens **System Configuration** on the host and both phones (spec project 1: `docs/superpowers/specs/2026-11-20-settings-events-stats-design.md`; screens: `docs/guide/06-game-flow-and-screens.md`). Host: NETWORK (its radios), GAME (difficulty PLAYERS VOTE / EASY / NORMAL / HARD; a fixed pick overrides the votes, never mid-run: `RaidRoom.setHostDifficulty` holds a change made during a run until Back to lobby; host bots), EVENT (off by default; event name + table label), EXTRAS (mesh graph, logs & support bundle). Phones: NETWORK, PLAYER (HUMAN / BOT with skill, class, nearest or code: replaces the BOT MODE sheet; 5 taps on the title and the BOT badge open the screen), EVENT (name), **CLEAR PLAYERS FROM DEVICE** (confirmation; bot off, leaves the table/Arena, every hero + selection + claim-code hook + remembered join code gone, a fresh player id so the old seat can't be reclaimed, lands on hero creation; network and event stay), EXTRAS. Settings are saved per device (`SettingsStore` in RRFormat, `PhoneSettingsStore` / `BotModeStore` in `android/net`); `RR_DIFFICULTY`, `RR_AUTOPLAY`, `RR_EVENT`, `RR_TABLE_LABEL` (`--ez autoPlay`, `--es event`) win for one launch and are never saved. The host shares event name + table label in the `tables` document (`eventName`, `tableLabel`; a label, discovery stays `_id.eventId = "dev"`); phones show "Table 4 · DevCon" in the lobby. New `PhaseChange.difficulty_set_by_host` (field 11, appended: no protocol bump; fixture regenerated): phones show "DIFFICULTY · SET BY HOST" and stop voting. New test switches: `RR_CONFIG=1` / `--ez config true`, `RR_AUTOSTART=<seats>`. Doc fix: the jungle has 6 different weakness pairs, not 7.
- **Verified:** 276 shared JVM tests (new `RunTest.aHostPickDuringARunAppliesFromTheNextRun`, `playersVoteHandsTheDifficultyBack`), 32 `:android:net` tests (new `DeviceSettingsTest`: persistence, launch switch not saved, bot mode store, CLEAR keeps network/event), `RRFormatTests` 31 (new `DeviceSettingsTests`), all 12 `tools/build-all.sh` steps PASS. Simulators: the host screen on the iPad Pro 13" simulator (difficulty HARD from the screen → "SET BY HOST", event typed into the screen → "Table 4 · DevCon 2026" under the join code), the Duo player lobby showing the label and SET BY HOST, the player screen and CLEAR PLAYERS (→ "A NEW HERO", presence back to `{code, at}`) on a temporary player install on the iPad simulator. **Physical:** iPad host (LABX, Easy + event via the launch switches, `RR_AUTOSTART=3`) with iPhone 14 (`RR_AUTOPLAY`), Pixel 10a (`autoPlay`, launch-only: its saved FUPH bot stayed saved) and Galaxy Z Fold5 (bot mode started **from the new screen**: CLERIC, CODE LABX) won an Easy run (VICTORY, 3 seats); lobby on the Fold showed "Table 4 · DevCon" and SET BY HOST; then CLEAR PLAYERS on the Fold in the lobby: heroes, selection and bot keys gone, spellbook opened, and the host freed the seat (the Pixel's lobby went from 2 adventurers to 1). Devices restored afterwards (prefs backed up and put back).
- **Not verified on hardware:** the host's System Configuration screen itself (the physical iPad can't be tapped from the Mac; its difficulty/event came from the same `TableHost` path through the switches), a mid-run difficulty change on a device (unit tests only), CLEAR PLAYERS mid-raid and in an Arena match (code review only), the iPhone's PLAYER/CLEAR screen on a physical iPhone (simulator only), macOS apps (builds only). Known gaps added to `docs/guide/09-known-gaps.md` (no whole-table transport picker, event not yet stamped on records, closing applies settings).
- **Device state at handoff:** iPad host on plain `RR_HOST_CODE=LABX` (nothing saved in its System Configuration), Pixel back in its saved FUPH bot mode, Fold5 prefs restored (hero Fold), iPhone Duo / iPad simulators restored. The iPhone 14's prefs file was restored, but iOS kept the old values cached (the app still showed the test hero "Bot Warrior"), so it was rebooted to drop the cache; after the reboot it stayed "unavailable" to devicectl, so its state after the reboot and the final build (the dismiss-applies fix) are not confirmed there. Lesson for the build-and-test recipe: on iOS, restore prefs with the app's own code or reinstall, not by copying the plist.
- **Found and fixed during the run:** on Android the `autoPlay` extra (now launch-only) was overridden by the saved bot when Ditto attached; `TableClient.launchBot` now wins for that launch. On iPad a tap outside the form sheet closed it without applying the event; both screens now apply on any dismissal.

## Event stats: run records, prize codes, leaderboard, claims (2026-11-20)

- **What:** every Raid run and Arena match is saved as a record that syncs over the mesh (`runs` written by the host, `arenaResults` by each phone, `claims` by a host). Each human player gets a secret prize code (`RR-XXXX-XXXX-XXX`, QR + text); only its hash (50,000-round SHA-256) is ever synced. Phones show the code card on VICTORY, DEFEAT, END RAID and the Arena result, plus MY CODES and a LEADERBOARD (System Configuration, PRIZES). The host has a LEADERBOARD and a CLAIM screen (SCAN, ENTER CODE, SEARCH, MARK CLAIMED). Rankings: TOP TEAMS per difficulty (best won run), TOP DAMAGE, TOP HEALING, ARENA most wins; runs and matches with a bot are saved but never ranked. `Hello` carries `hero_id`, `code_hash`, `bot_mode`; `PhaseChange` carries `run_id` (protocol stays 6). Codes are shown in a monospaced font on purpose. Spec: `docs/superpowers/specs/2026-11-20-settings-events-stats-design.md`; guide: `docs/guide/10-records-leaderboard-claims.md`.
- **Verified:** 348 shared JVM tests, 57 `:android:net` tests, 82 RRFormat tests; `tools/build-all.sh` 12 × PASS. **Physical:** the iPad host with the Fold5 and Pixel (and the iPhone 14 for hash timing) wrote and synced run and Arena records, the phone cards matched the hashes in the host's records, ENTER CODE found a run and MARK CLAIMED synced to the phones' MY CODES, SEARCH and the leaderboard (bot runs hidden) showed on the iPad. The Mac host was typed by hand and MARK CLAIMED clicked.
- **User checks still open:** (1) a camera SCAN on the iPad (needs a person to tap Allow and aim); (2) one human-played won Easy run with no bots, so TOP TEAMS shows on hardware (scripted play couldn't win). "Claimed twice" is unit-tested only. Big Peer sync waits for SF-011.
- **Left in the mesh:** test `runs`, `arenaResults` (events `LabTest`, `LabTest2`) and `claims` records on the lab devices. The Pixel's `Rejected(InvalidTarget)` after a host restart is queued for investigation. Deferred minors and the rest are in `docs/guide/09-known-gaps.md`, "Event stats".
- **Testing note:** when restoring a phone's prefs backup, drop `claimCodeNext` or a spent code is reused.

## Normal = the Greenmaw jungle (2026-11-20)

- **What:** Normal now walks its own four jungle rooms, Overgrown Trail (normal) → Ruin Crossing (treasure) → Temple Courtyard (elite) → Thunderjaw's Crater (boss), and draws only from a new `jungle` group: 8 grunts, 2 elites (Crownhorn Trihorn, Bramblehide Clubtail; both charge + slam) and Gorrax the Thunderjaw (boss; own art; signature **Thunder Rush**, a charge, 65 damage, not lethal on Normal). Every jungle monster has its own weaknesses (6 different pairs, none physical). Wire ids 351–361, ability 707, `Wing` 9–12, **protocol version 6**, balance.json version 4, 38 fixtures (new `PhaseChange_Jungle`). The approved `art/jungle_monsters` (11) and `art/jungle_rooms` (4) are installed (`install_art.py` set lists). Normal's `hpPct` / `damagePct` and timings are unchanged; the jungle's own numbers carry the tuning. Hard (dungeon group) and Easy are unchanged. Rules: `docs/guide/05-game-rules.md`; known gaps: `docs/guide/09-known-gaps.md`.
- **Verified:** 274 shared JVM tests (new: `ThemedRunTest.normalIsTheGreenmawJungle`, `theJungleGroupIsTheApprovedSet`, the jungle pool size for a party of 4; `SimHostTest` jungle wings), `BalanceGatesTest` and the simulator 10 of 10 gates (Normal 200-run report: Good 92 / 95 / 100 %, Masher 4 / 9 / 9 %, run 288 / 272 / 272 s; Easy and Hard unchanged), fixtures + Swift and Kotlin message tests, all 12 `tools/build-all.sh` steps (12 × PASS). Simulators: a Normal raid won on the iPad Pro 13-inch (M5) simulator host (3 Good host bots) with the iPhone Duo simulator as a Good bot phone: all four jungle rooms, 8 different monsters, Gorrax, Thunder Rush (dodged and interrupted), VICTORY, on host and phone. **Physical (three Normal raids, all won, iPad Pro 11 host with 3 Good host bots + one bot phone each):** with the iPhone 14 (all four rooms, "THUNDER RUSH ON YOU", VICTORY on the phone and the iPad); with the Pixel 10a twice (second run: all four rooms with sprites, Thunder Rush on the phone, VICTORY; first run: see below). Screenshots: `.superpowers/sdd/2026-11-20-jungle-normal/shots/`.
- **Not verified / problems:** in the first Pixel 10a run the `rr_live` stream dropped during room 1 and every reconnect for the rest of the run was refused (`Failed to connect stream: Rejected(ConnectionRejected)`, every 4 s), so the Pixel's tiles stayed on room 1's monsters while `rr_ctrl` kept the header, results and VICTORY current (its bot dealt 6 damage in the run). The repeat run on the same build had no failure. Likely a Data Streams reconnect problem, not jungle content; not yet explained (host log not captured). Gorrax's name is cut to "GORRAX THE THUNDERJ…" on the Pixel's boss tile. The Galaxy Z Fold5 had the build installed and launched only. A human playtest of the jungle's feel; an old (protocol 5) phone being refused on a real table (logic only).

## Room results screen after every room (2026-11-20)

- **What:** after every cleared room all screens show a results table (design: `docs/superpowers/specs/2026-11-20-room-results-design.md`; rules: `docs/guide/05-game-rules.md` "Results phase"; screens: `docs/guide/06-game-flow-and-screens.md`). `RaidRoom` counts per-hero **damage** (HP actually removed), **healing** (HP actually restored) and **saves** for the room and the run. The next room starts when every seated non-away player taps CONTINUE, after 10 s, or when the host taps CONTINUE. Actions are refused during the results; power is frozen and the next room adds `betweenRoomPower` 6; revive windows and other combat timers are paused. `raid.nextRoomDelayMs` (5 s) is gone. Messages `RoomResults` (41) and `ContinueRoom` (18), **protocol version 5**, 37 fixtures. Host and phones (iOS, Android) show the table with stars, ranks, "n/N READY" and "+6" on the power bar; bots tap CONTINUE after a reading time; after the boss the same table is VICTORY with the whole run's totals. Polish: result rows say ", bot" to VoiceOver / TalkBack, the Android CONTINUE button has the forward icon, the boss room's results are sent once.
- **Verified:** 270 shared JVM tests, `BalanceGatesTest` and the simulator 10 of 10 gates (Hard Expert x 3 is thin; `betweenRoomPower` 5 failed it, 8 broke other Hard gates), 37 fixtures + Swift and Kotlin message tests, 22 `:android:net` tests, `RRFormatTests`, all 12 `tools/build-all.sh` steps (12 x PASS, 2026-11-20). Seen running (iPad Pro 13" M5 simulator host with bots, iPhone Duo simulator, Pixel 10a; three raids won, screenshots in `.superpowers/sdd/2026-11-20-room-results/task-2-shots/`): results after each room, ready marks, the 10 s timeout, all-ready start, the host's CONTINUE, "+6" on the power bar, VICTORY with run totals. Final builds installed on the iPad Pro 11 host (code LABX), iPhone 14, Fold5, Pixel 10a and the two simulators (launched, not played).
- **Not verified:** a rejoin, a player going away or a heal-catch prompt arriving during the results: only by code review and unit tests. The finisher's "+N" refill number: only by unit tests. The macOS host and player (builds only). The accessibility ", bot" label and the Android forward icon were built, not looked at on a device. A real-people playtest of the 10 s pace.

## Themed runs: Easy = Morrowgrave castle, monster groups, Hard boss art (2026-11-20)

- **What:** each difficulty draws its monsters from a **group** (`dungeon` or `castle`) with a seeded, no-repeat deck at run start (`RunDraw`; same seed, same run). **Easy** is the Morrowgrave castle (Great Hall → Chapel Crypt elite → Throne Room, Count Vharos with the signature Blood Tithe; 9 castle monsters with their own weaknesses, none physical). **Hard**'s Iron Tyrant has its own art and a new boss room, `lava_throne` (Obsidian Throne Hall). `Wing` 5–8 added, **protocol version 4**, balance.json version 3. `install_art.py` installs only the listed sets and only items marked `approved`. Retunes: Easy `hpPct` 67; Hard `hpPct` 172, `abilityEveryMs` 4.5 s, Iron Tyrant 160 HP / 32 damage, Forge Warden 200 HP (also affects Normal). Design: `docs/superpowers/specs/2026-11-19-themed-runs-design.md`; rules: `docs/guide/05-game-rules.md`; known gaps: `docs/guide/09-known-gaps.md`.
- **Verified:** 234 shared JVM tests, balance simulator 10 of 10 gates (thin: Hard Expert × 3 +1 to +3, Easy Good gate test +2), 35 fixtures + Swift and Kotlin message tests, all 12 `tools/build-all.sh` builds (12 x PASS, 2026-11-20), and host screenshots of an Easy run (all three castle rooms, Count Vharos, victory) and a Hard run (Lava Forge, the Iron Tyrant in the lava throne, victory) on the iPad Pro 13-inch (M5) simulator, and phone screenshots of the Easy run only on the iPhone Duo simulator.
- **Not verified:** the castle and lava-throne art on the physical devices (final builds installed and launched on the iPad Pro 11 host (code LABX), iPhone 14, Fold5 and Pixel 10a; not played); Normal (still the dungeon: the jungle art is made and approved for monsters but not installed, 3 of 4 jungle rooms await approval); a human playtest of Easy's feel; an older (protocol 3) build refusing the new one on a real table (logic only).

## Challenge engine, slice 1: telegraphs, bosses, difficulty runs (2026-11-19)

- **What:** the Raid is now a run that ends at a boss (design: `docs/superpowers/specs/2026-11-18-challenge-engine-design.md`; rules: `docs/guide/05-game-rules.md`; screens: `docs/guide/06-game-flow-and-screens.md`). Each difficulty is a profile in `balance.json` → `difficulties`: Easy = Fungal Cavern → Crypt elite → the Lich Queen; Normal adds a Crypt treasure room and ends at the Glacial Scholar; Hard walks all four wings to the Iron Tyrant (`raid.roomCycle` / `startWing` are gone). Killing the boss is **VICTORY** (boss 1,000 − 10/s from the boss room's start, floor 200; full clear +500 = no hero dead). Non-weakness hits do 50 % (`resistPct`); a damaging hit does at least 1. Each room has a **clock** (Easy 60 s, Normal 100 s, Hard 130 s; boss 90 / 140 / 180 s); past it the monsters **enrage** (×2 damage, attack twice as often; the clock also runs while every hero is away). Elites and bosses **telegraph** a charge (one hero) or a slam (everyone) on a timer that counts from when the last one ended, one per room at a time, with at least `minQuietMs` of quiet after each (Easy 5 s, Normal 3.5 s, Hard 4 s; final-review fix: before, with 3–4 heroes the next wind-up could start within 0.2 s), and each boss has a signature (Bone Storm, Glacial Crush, Molten Charge) that is lethal only on Hard. Counters: block, dodge, Guard Ally (half), Taunt, freeze (pauses the wind-up), and **Interrupt** (one per hero per run, a phone button sent as a Cast with card id 900; refused with no telegraph, a second time, or while down). While a charge winds up on a hero, ordinary attacks go for someone else. Party scaling is now HP × (0.1 + 0.65 × players) with per-party attack and ability rates. Bots counter by skill (Good/Expert save power for a counter, never Guard/Taunt into a knockout, don't re-guard the same ally); the simulator plays whole runs and gates them (`BalanceGatesTest`). Host: telegraph name + countdown ring + target over the monster, boss 1.4× with a crown (placeholder: the wing's elite art), room clock / ENRAGED, VICTORY. Phones: full-width warning on the target (+ buzz; a slam warns all), teammate line and TARGET! tag, countdowns on monster tiles, INTERRUPT button (pending lock, 2 s timeout), compact party cards in elite/boss/loot rooms, the boss ≈ 1.4× its neighbours with a BOSS tag by its name, VICTORY results. Messages: protocol version **3**; new State / MonsterState / PhaseChange / Hurt fields, `Targeted` now sent, `ROOM_KIND_BOSS`, `RAID_OUTCOME_VICTORY`; 33 fixtures. New host test switch `RR_DIFFICULTY=easy|normal|hard`.
- **Final-review fix wave (2026-11-19):** quiet gap + retune (numbers in `balance.json`, `minQuietMs` added to each difficulty profile; treasure rooms now drop 10–12 potions, shown as 4-to-a-row chips on phones so the monster art keeps its height on Android and iOS); Heal card and catch overlay read `balance.heal` (`CardText.summary(card, heal)`, `CardText.healCatch`); `messages.proto` comments fixed (no wire change); the host's start button names the result (VICTORY / DEFEAT / RAID OVER) on the results screen; bots no longer Taunt a Hard lethal signature (it would knock out the taunter).
- **Follow-up fixes (2026-11-19, after the final re-review):** one number format everywhere: scores, HP, damage and heals read "8,202" on every platform and locale (`NumberText.grouped`: shared Kotlin for Android, RRNet's Swift twin in `Sources/RRFormat` with its own `swift test` target). No ordinary (unwarned) attack takes more than 80 % of the smallest hero's HP, even enraged (new `AbilityTest` case; the Glacial Scholar's damage 64 → 50, its HP 240 → 260 to keep Normal's Masher gate; Normal's boss room now 76–81 s). The host's `RR_DIFFICULTY` is sticky for the session (`RaidRoom.lockDifficulty`; votes and leavers no longer replace it). Short one-column screens (closed iPhone Duo, short Android phones) in elite and boss rooms: a two-row warning banner, one feedback line (the newer of the last hit and the last cast result, cleared each room), single-row HP and power bars and no idle hint, so the monster art keeps its height during warnings (Duo cover: boss ≈ 75 pt, neighbour ≈ 54 pt, was ≈ 46 / 36). New test: the room's quiet gap after a monster dies mid-wind-up. Report: `.superpowers/sdd/2026-11-18-challenge-engine-slice1/followup-report.md`.
- **Verified:** 213 shared JVM tests (AbilityTest 26, BotBrainTest 31, BalanceTest incl. the heal text, BalanceGatesTest), `android/net` InterruptGateTest 6, fixtures and both message tests; all 12 `tools/build-all.sh` builds (2026-11-19, after the fix wave). Simulator: 10 of 10 gates pass in the 200-run report and in the independent 60-run test (Easy runs ≈ 2.6 min, Normal ≈ 4.2, Hard ≈ 7.5). Pixel 10a (bot) against a Mac host on Normal with 2 host bots: the treasure room's 12 potions as chips with both monster sprites visible. iPad simulator host with 4 Good host bots: telegraph ring and target, boss signature with crown, ENRAGED, VICTORY (Easy won in ≈ 2 min 20 s). Pixel 10a (human) + iPhone Duo simulator (bot) against a simulator host: charge-on-you and teammate warnings, slam warning, TARGET! tags, a human Interrupt in the boss room, INTERRUPT USED, a double tap sending one Interrupt, the boss larger than its neighbours on both phones, ENRAGED, VICTORY and DEFEAT results. Installed on the iPad host, iPhone 14, Galaxy Z Fold5, Pixel 10a and the iPhone Duo simulator; the iPad is back on plain `RR_HOST_CODE=LABX`.
- **Not verified:** a telegraph on a frozen monster (icy ring / FROZEN banner); the Interrupt lock's 2 s timeout after a lost Cast on a device (unit tests only); a treasure room during a warning (treasure monsters have no abilities today); the guard's-phone text ("You took CHARGE for a teammate"); a human playtest of the new balance (the damage now comes mostly from ordinary attacks, 21–24 per grunt hit, and Good survives on heals, revives and 10–12 treasure potions). Thin simulator gate margins: Easy Good × 2 at 93 % (≥ 90; 92 % in the 60-run test), Hard Masher × 3 at 3 % (≤ 5), Hard Expert × 3 at 85 % (≥ 80); Hard boss rooms run 100–101 s, Normal's boss room 76–81 s. The physical iPad host, iPhone 14 and Fold5 haven't played a slice-1 run yet.

## Demo bots (2026-11-18)

- **What:** one shared bot brain (`shared/.../bot/`: `BotBrain` decides by priority, `BotPlayer` reads and writes the real envelopes and reports finger gestures; numbers in the `bots` block of `balance.json`). Used three ways: **phone bot mode** on Android and iPhone (5 taps on the RUNE RAID title → BOT MODE sheet: Casual / Good / Expert, class, nearest table or a code; hero "Bot <Class>", BOT badge, a touch dot that drags each card to its target while the card follows; remembered until stopped; turned away mid-raid it retries); **host bots** ("+ ADD BOT" in the host's main view before the start, × to remove; players see a BOT tag via `HeroState.bot = 17`); and the **balance simulator** (`./gradlew :shared:simulate` → `docs/balance-sim.md`). Wire codegen moved to a new KMP module `:shared:proto` (kept out of the RRShared header: with it inside, `Difficulty` became `Difficulty_` in Swift). `RR_AUTOPLAY=1` / `--ez autoPlay true` now mean bot mode (Good) in the Raid; new `RR_HOST_BOTS`. Design: `docs/superpowers/specs/2026-11-18-demo-bots-design.md`.
- **Simulator finding:** parties of 2–4 win the 6-room raid 100 % at every skill and difficulty, including the button-masher; only solo play separates skills (endurance, up to 60 rooms: Masher 17, Casual 48, Good 58, Expert 60 rooms; survives all 60: 0 / 70 / 90 / 99 %). Difficulty changes nothing in the numbers (it only sets the revive window). The Raid isn't a challenge yet: monster abilities, telegraphs or harder scaling are next.
- **Verified:** 136 shared JVM tests (15 BotBrain, 12 BotPlayer, 3 SimHost new; the final review's three fixes are covered: no second cast from a stale State, a heal catch interrupts a move, no Cleric reserve with nobody to save); fixtures and both message tests; Pixel 10a bot (sheet, nearest join, refused + retry, drag screenshot, defeat screen); iPhone Duo simulator bot (drag screenshot; found and fixed two iOS drag bugs); iOS sheet on a fresh simulator; real iPad host + Fold5 + 2 host bots to room 9; iPad simulator host with 4 bots (combos, reticles, Back to lobby keeps them).
- **Not verified:** the iPad's reticle during a phone bot's drag (no iPad screenshots from the Mac); a bot falling and being saved live (parties almost never fall); the iPhone 14 and the real Duo (not installed); Casual/Expert bots on a phone.

## Hero death, belts and the locked table (2026-11-18)

- **What:** D&D-style death in the Raid (design: `docs/superpowers/specs/2026-11-18-hero-death-design.md`, approved). 0 HP = unconscious with a revive window per difficulty (players vote Easy 30 s / Normal 20 s / Hard 12 s in the lobby; majority wins, ties go to the easier), saved by Revive, any heal or a belt Health Potion; otherwise dead for the raid (skull card, Watch or Leave). Potions go into a 2-slot belt and are used on anyone (sent as a Cast with the loot wire id). Disconnected heroes are protected (no hits, clock paused, room rescaled) with a golden "DISCONNECTED" bubble, then "AWAY". Lost when no connected hero is up; the host also has End raid; results on every screen, then Back to lobby. The table locks at the start (`JoinRefused`). Monsters have their own outline colors and color the damage numbers they deal. Protocol version 2 (both platforms).
- **Verified:** 105 shared tests (13 new in `DeathTest.kt`), fixtures and both message tests; all 12 builds; installed on the iPad host, iPhone 14, Galaxy Z Fold5 and Pixel 10a, all three players in the LABX lobby. **Not yet seen running:** a death, a save, the belt, the bubble, the results screen.
- **Build note:** a Gradle daemon running VS Code's Java runtime (no `jlink`) breaks Android builds in `tools/build-all.sh`; workaround `JAVA_HOME=<Gradle's Temurin 25> ./gradlew --no-daemon -Dorg.gradle.java.home=…`, or stop that daemon.

## Foldables, landscape and screen sizes (2026-11-18)

- **What:** the player apps (Apple and Android) now adapt to the space they get, so they play on the iPhone Duo and Android foldables open or closed, and in landscape. One rule on both platforms, `PlayerLayout` (by size, never by device): **wide** (≥ 600 wide and not much taller than wide) puts the monsters (or Arena opponent) on the left with your hand right under them (drag up to cast, as on a phone) and you and the party on the right (last cast and hit, HP, power, party, loot), with bigger monster art and side-by-side lobby panels; **tight** (short screens) uses one-line party cards and shorter hand cards. Monster art always shrinks first so the hand stays on screen; the main screen and Arena lobby scroll. Dropping a card on a monster (or the opponent) casts at it. (The first version put the hand on the right, beside the monsters; changed after trying it on a Galaxy Z Fold5 because dragging sideways to the monster was awkward.) Tall phones in portrait keep the original layout; shorter ones (under 720 pt/dp of height, e.g. iPhone SE, many Android phones with 3-button navigation) get the tight cards. Details: `docs/guide/06-game-flow-and-screens.md` §Screen sizes, rotation and foldables.
- **Orientation:** the iPhone plist allows landscape; Android no longer locks portrait. Android survives the activity being recreated on fold/unfold/rotate: the RAID/ARENA choice is saved, launch extras run only on a fresh start (they used to re-join), selections, the network sheet choice and the spellbook form are `rememberSaveable`. A fold or rotation mid-drag ends the aim (no stuck aim marker on the host or "INCOMING!" for an Arena opponent). Adversarial review (2026-11-18) fixes: drop targets read the live monster list on Android, spare height goes to the monster art instead of empty space, the heal catch is compact in landscape.
- **Testing foldables:** iPhone Duo in Xcode 27's DeviceHub (`tools/foldables/duo_fold.js Open|Closed`, screenshots with `--display=1|3`); Android AVD `pixel_9_pro_fold` with `adb emu fold|unfold`. Recipes in `docs/guide/02-tools-testing-and-art.md` §Foldables and landscape.
- **Verified (simulators, screenshots):** iPhone Duo **open** (Raid battle in two columns, whole hand on screen; before, the hand was cut off) and **closed** (battle and Arena duel in one column, compact party, whole hand visible; before, the hand was cut off); iPhone 17 portrait Arena unchanged; Pixel 9 Pro Fold **open** Raid battle in two columns, playing with the Duo at one table. All 12 `tools/build-all.sh` builds pass.
- **Not verified yet:** phone landscape and the Arena / lobby in the wide layout (DeviceHub stopped exposing windows, so rotate/hinge couldn't be driven); Android cover-screen battle live and the fold → recreation → reconnect path end to end (the emulator couldn't reach the shared test host: "Remote peer is at capacity"); real devices; the Duo's Partially Open (tabletop) posture, which has no layout of its own. Android's default "swipe up to continue" on fold pauses the app long enough to drop the host streams (`docs/guide/09-known-gaps.md`).

## Host split view, inspector and support bundle (2026-11-18)

- **Layout:** the host is a `NavigationSplitView`. The **main view** (left; join code, Start room, NETWORK card, players by hero name, event log, mesh graph icon top right) can be hidden with the sidebar button and starts open. The **detail view** (right) is the raid scene, 98% of the column, aspect-fit, with no visible bars. The old MESH GRAPH text button and the P1–P4 labels are gone (scene included). Details: `docs/guide/06-game-flow-and-screens.md` §Host.
- **New join code:** NEW CODE under the join code (with a confirmation) rewrites the `tables` document's `joinCode` and the host presence metadata. Seated players stay connected. Verified on the iPad simulator (RTRF → FPEV, scene text follows); not yet tested with a player joining by the new code.
- **Inspector Peers tab:** Edge Studio's Peers cards in the game's style: Edge Studio colors inside the pixel card frame, Pixelify text, hero portraits / class / raid icons and pixel radio icons. Only peers connected right now get a card. Verified on iPad (5 peers, live sync rows) and on the Mac host through the accessibility tree (2 connected peers; before the filter it also listed 9 peers with no live link).
- **Mesh graph on the Mac:** it is no longer a fixed-size sheet. `meshGraphCover` puts it over the whole window below the title bar and toolbar (host and player); Escape and CLOSE dismiss it. iOS keeps the full-screen cover. Checked on the Mac host through the accessibility tree (window-sized, Escape closes it); the look was confirmed by hand.
- **Start room / New code:** pixel-art buttons on one row under the join code.
- **Network sheet:** the players' sheet, shared as `TransportSheet`, and nothing else. On the host the toggles set the host's own radios. The old whole-table picker (`TransportPicker`) is removed. Table-wide switching remains only as the `RR_TOUR=1` test switch (`TableHost.setTour` / `setTableTransports`).
- **Inspector** (toolbar button, off by default): App Info (versions, peer key, paths, Ditto log level, GENERATE SUPPORT BUNDLE), Ditto Logs and App Logs terminals. App `print`s now go through `AppLog.log` (still printed), in both apps.
- **Support bundle:** `system_request_support_bundle()` → attachment fetch → tar + app log + app info, zipped and saved where the person picks. Logged as SF-015.
- **Verified:** iPad Pro 13" simulator. Split view, inspector tabs with live Ditto logs, network sheet toggles applied on CLOSE, and a bundle saved to On My iPad with the expected contents. All 12 `tools/build-all.sh` builds pass. Mac host checked with System Events (inspector tabs, live Ditto logs, NEW CODE, mesh graph size and Escape). Scene with a seated player checked on iPad (hero name "Bran" in seat and player card).

## Mesh graph (2026-11-17)

- **What:** a port of Ditto Edge Studio's presence viewer, always showing the full mesh (no "direct only" mode). Opened from a pixel-art graph icon (`art/icons/presence.png`) next to the player's cog, and on the host from the icon top right of the main view (it replaces the old "Show the mesh" text overlay). Full screen, CLOSE to dismiss. Everything in Pixelify Sans and the game palette.
- **Nodes:** players in a lobby or game are their hero (portrait in a frame + name, YOU on this device); players on the menu are Edge-Studio pills with their **device code** (`#K7Q2`, random per install, shown on the Main screen as "DEVICE CODE · #K7Q2"); the host is a gold "HOST · ABCD" pill; Ditto Cloud appears if this device has a server link.
- **Kept from Edge Studio:** BFS ring layout with expanded packing, per-transport line colors + dash patterns, parallel-edge fan-out, outward arcs, legend, pan / drag nodes / pinch / scroll / +− zoom with %, reset, focus mode with banner, detail card (peer key, OS, SDK, cloud link, compatible, metadata, sync rows from `system:data_sync_info`, "Focus this peer"), peer search with dimming, background motes (toggle, idle freeze), controls toggle, 250 ms presence throttle, Escape on Mac. Added: auto-fit as peers come and go (until you zoom/pan; Reset re-enables), and tapping your own node opens its card.
- **Presence metadata contract** (both platforms): players `{name, class, portrait, code, at}` with `at` ∈ `menu|lobby|raid|arena`; hosts `{role: "host", code, table}`. A change (e.g. leaving a lobby) reaches open graphs live.
- **Code:** Apple `apple/Packages/RRNet/Sources/RRNet/MeshGraph/` (model + layout, SpriteKit scene/nodes, view model, view); Android `android/app/.../android/presence/` (screen, graph, layout copied from Edge Studio) and `android/net/.../MeshPresence.kt` (snapshots). Test switch `RR_MESH=1` opens it at launch (Apple).
- **Verified:** iPhone 18 Pro simulator with a Mac host, a Mac player and a second simulator: heroes, LAN + P2P Wi-Fi lines, focus, detail card with live sync rows, search, hero→code pill on leaving a lobby. Mac host/player and iPad builds pass; the Mac rendering and mouse/scroll/Escape weren't driven in a test.
- **Skill findings:** SF-013 (swift-sdk has nothing on `system:data_sync_info`), SF-014 (Android: a second presence collector gets no first graph; seeded with the current graph).
- **Android verified** on the emulator with one remote peer: open/close, code on the join screen, hero and pill looks for the local node, LAN line, focus, detail card with sync rows, search, zoom, pan, reset. Not driven: pinch, node drag, host pill, multi-peer graphs.

## Art, font and heroes (2026-11-17)

- **PixelLab art** (`art/`, `tools/art/`, see `docs/05-art-direction.md`): 24 portraits (320×320), 16 monsters (256×256), 4 room backgrounds, mode and class icons, and UI panels (hero card frame, pixel button, spellbook page, all 9-slice). Installed into both apps by `tools/art/install_art.py`.
- **Font:** Pixelify Sans everywhere (Apple `Font.px(...)`, Android `Pixelify` typography).
- **Heroes:** players make named heroes (name, class, portrait) on a spellbook page and pick one from "YOUR HEROES" cards on the main screen; several heroes per device, stored locally (`CharacterRoster`, Swift and Kotlin). The selected hero's name/class/portrait go into **Ditto presence peer metadata**; hosts, the mesh overlay and Arena opponents show that name. Name rules are shared Kotlin (`PlayerNames`). A metadata change reaches connected peers live (SF-012). Join and Create match need a hero.
- **Network sheet (players):** pixel cog, top right → a sheet with Wi-Fi / P2P Wi-Fi / Bluetooth pixel toggles (any mix, at least one on; radios Ditto didn't start with are greyed). Close saves the choice (`TransportSet`, UserDefaults / SharedPreferences) and applies it with read-modify-write `updateTransportConfig`; it's re-applied at every launch. The host's table-wide switch still overrides it, and the 8 s safety net now returns to the player's own choice instead of All. The old NETWORK section at the bottom is gone (its host link card is in the sheet).
- **Lobby (players, after Join):** "LOBBY · TABLE ABCD", every seated hero as a framed card (name from presence metadata, sent by the host in `HeroState.name`; one row, compact cards at 4 players), and "YOUR CONNECTION TO THE HOST": big ping, link type, the host's gold line graph (60 s, dashed 100 ms line), median / worst / jitter / messages per second. LEAVE (pixel button next to the cog) disconnects; before the room starts the host frees a seat after 5 s without streams. Hero is locked once joined. Verified with 4 clients: Mac player, iPhone 18 Pro, iPhone 17e simulators and the Android emulator.
- **Android emulator against a Mac host:** the emulator can't discover peers over mDNS; start the host with `RR_TCP_LISTEN=4040` and the app with `--es tcpConnect 10.0.2.2:4040` (TRANSPORTS_DISCOVERED_PEERS, type force).
- Test switches: `RR_HERO=Name`, `RR_RENAME_AFTER=20:Beta`, `RR_HOST_CODE=ABCD` (Apple); `--es hero Name` (Android).

 — rules, messages and both apps done; device test pending

**Full combat (2026-11-17):** *Superseded in part by challenge engine slice 1 (above): `raid.roomCycle` is gone (each difficulty has a fixed run of rooms, then a boss), the party brackets and monster attack timings were retuned (`scaling.brackets`), and the heal catch is now 30 / 70 / 100 %. The numbers below are as they were on 2026-11-17.*
- **Rules (shared Kotlin, 94 JVM tests):** all 4 classes with 6-card Raid decks (24 cards) plus the 3 Arena-only self-heals (superseded 2026-11-23: see PvP decks); Divine Shield replaces Blessing. Card effects are data in `balance.json` (block, dodge, guard, taunt, poison, mark, party heal, heal catch, power gift, revive, backstab, always-weak). All four cross-player combos: Shatter, Steam Burst (ice then fire, 25 to all), Toxic Flare (fire on poison: the rest of the poison lands now), Judgment (a hit on another player's Radiant Mark: +100% instead of +50%). Monsters come from the current wing (4 wings, 3 grunts + 1 elite each); a monster's weaknesses come from its wing.
- **Raid room:** 1–3 monsters per room by party size (brackets in `scaling.brackets`), each attacking a random standing hero every 5–7 s (1–2 players) or 4–6 s (3–4 players) (frozen monsters wait). Shield Wall / Divine Shield block and Shadowstep dodges the next hit within 4 s; Guard Ally takes a teammate's next hit at half damage; Taunt draws the next attack. 0 HP = unconscious; saved by Revive, any heal or a belt potion within the revive window, else dead for the raid (see the top section). Heal: the recipient's phone gets a catch prompt (1.5 s timing bar): perfect 45 %, caught 30 %, missed/no answer 15 %. Room kinds cycle normal → treasure → elite (`raid.roomCycle`) until door votes exist: treasure rooms have weaker monsters, heal the party 30 % and drop 1–2 potions (first tap on any phone wins, judged by arrival order); elite rooms add the wing's elite and score ×1.5. Scoring per the design table (kills, weakness hits, combos, clean rooms, loot).
- **Arena:** the same cards work 1v1 (`ArenaHero.deck`: teammate-only cards dropped, Heal heals yourself 30 %, plus the class's Arena card; superseded 2026-11-23: see PvP decks); shields and dodges block, Taunt reflects half of the next hit (`ArenaHit.reflected`), poison ticks on the target, Siphon heals the attacker, marks boost the next hit.
- **Messages:** new `Hurt` (27), `Healed` (28), `HeroState` / `LootDrop` in `State`, combos/kills/catch_id in `CastResult`, room kind in `PhaseChange`, `ArenaHit.reflected`, cast outcomes NO_TARGET / KNOCKED_DOWN. 31 fixtures.
- **Host scene:** up to 3 monsters with glow, frost, POISONED / MARKED, elite ★; party lineup with HP and power bars and SHIELD / DODGE / TAUNT / GUARD / DOWN tags; monster lunges, hit / block / dodge numbers, heals, all four combo banners, potions, score.
- **Phones (SwiftUI + Compose):** 4-class picker; monster list (tap to target; drag-release picks the monster under the finger); party strip (tap a teammate for support cards; "Cast on me" for self cards); your HP and knocked-down state; hit feedback with a buzz; heal catch overlay (tap or swipe up in the gold zone); potion buttons; card faces show a one-line effect from the shared `CardText`.
- **Not in this milestone:** bosses, telegraphs, Interrupt and the dive-behind catch (milestone 5, Run structure); Guard Ally on grunts applies without a dive. Typed names and the ready countdown are also milestone 5.
- **Verified (auto-play, 2026-11-17):** Mac host + Mac player (Cleric) + iPhone simulator (Rogue), 12 rooms: normal / treasure / elite cycle, Judgment combo, Backstab ×2, Radiant Mark +50 %, heal catches answered on the other phone, monster hits and "Healed" feedback on the phone, clean-room and elite ×1.5 scoring. Screens checked by simulator screenshot. All 12 `tools/build-all.sh` builds pass.
- **Gotcha fixed:** a Kotlin enum value named `SELF` crashes the Apple apps at launch (Kotlin/Native exports it as `self`, shadowing NSObject's `-self`: endless recursion in `getOrCreateClass`). It's `CardTarget.CASTER` now (JSON still `"self"`). Avoid Kotlin names that clash with NSObject (`self`, `description`, `hash`, `class`) in anything Swift sees.
- **Still to do:** the physical devices (iPad host, iPhones, Pixel; none were attached), including Android, and a by-hand play test.

### Phase 5 (1v1 Arena spike) — done with auto-play

**Phase 5 (2026-11-17):**
- **Rules (shared Kotlin):** `ArenaHero` (each phone's own hero: arena HP, power, hand, weakness glowing 2 s on / 2 s off from `arenaWeaknesses`; `prepareCast` on the attacker, `receiveHit` on the target at arrival, tallies for results) and `ArenaRules` (result by KO, else HP %; pair rule). `balance.json` gained an `arena` block (3-minute match, 3 s countdown, glow timings) and per-class `arenaWeaknesses`. 63 JVM tests.
- **Lobby:** `arenaMatches` documents, `_id` {eventId, matchId}, `players` and `results` maps keyed by playerId; each phone upserts only its own key (`INSERT … ON ID CONFLICT DO UPDATE`), and the per-key MAP merge kept both entries. Players see "open matches nearby" and tap Join; creators can cancel. Hosts subscribe to `arenaMatches` too so they can relay it.
- **Streams:** a separate `StreamHub` (role arena) per match; both phones bind, the smaller peer key connects and sends ArenaHello, the other answers; 3 s countdown; ArenaState ~10 Hz, ArenaAim while dragging (INCOMING banner on the target in the card's element), ArenaCast → target applies → ArenaHit, ArenaKo; results written to my own key.
- **Screens:** Raid / Arena switch on the player (SwiftUI + Compose); Arena lobby, waiting, countdown, duel (opponent portrait with weakness glow ring, HP, timer, INCOMING, your HP / weakness / power / hand, drag-up or tap-then-target casting), result.
- **Verified (auto-play):** iPhone vs Mac, iPhone vs Pixel direct (median 19–35 ms), and iPhone (Bluetooth only) vs Pixel (Wi-Fi only) relayed through the iPad (median 87–100 ms, p95 ~160 ms, "routed"). Both phones agree on the winner every time.
- **Not done (prototype scope):** items, stuns, 2v2, self-heal cards, real out-of-range test with distance.
- Test switches: Apple `RR_ARENA=create|join` (+ `RR_AUTOPLAY`, `RR_CLASS`, `RR_TRANSPORTS`); Android `--es arena create|join`.

### Phase 4 (Raid slice) — playable; human feel check pending


**Phase 4 (2026-11-17):**
- **Rules (shared Kotlin):** `RaidRoom` (seats with power bar and hand, cast = power check → damage/freeze/Shatter, room cycle with a 3 s pause, `view()` for State) and `Hand` (hold 4, played card to the bottom). `balance.json` now has wire ids for cards and monsters, a `raid` block (hand size 4, next-room delay), and Fireball + Blizzard so the Mage has a real hand of 4. The Warrior deck is still 3 cards (its other design cards need monster attacks). 55 JVM tests.
- **Host (iPad/Mac):** SpriteKit scene at 480×360 (`RaidScene`): gray-box monster with weakness glow, frost overlay, HP bar, damage numbers, SHATTER! banner, combo counter, aim reticles, party lineup with placeholder portrait and power bar. `TableHost` seats players on Hello, answers Cast with CastResult (dedupe by cast_id), sends a tailored State to each phone at 10 Hz, PhaseChange on each room. RRNet can't link the Gradle-built RRShared, so it defines a `RaidRules` protocol and the host app adapts the Kotlin `RaidRoom` to it (`RuneRaidHostApp.swift`).
- **Phones (SwiftUI + Compose):** join with class (Warrior/Mage) and one of 4 placeholder portraits; monster strip (HP, glowing weakness with word + icon, FROZEN hint), cast feedback, power bar that refills between States, hand: drag a card up or flick it to cast, or tap a card then the monster (also an accessibility "Cast" action); aim reticle on the host while dragging. Network details folded into a "NETWORK" section.
- **Verified:** iPad host + iPhone 14 (Warrior) + Pixel 10a (Mage) with auto-play: 31 casts, 10 kills, 9 Shatters in 60 s, combos judged by arrival order across iOS and Android. Screens checked with `RR_SNAPSHOT=1` / `adb exec-out screencap`.
- **Still to do for the Phase 4 exit:** two or three people play it by hand and judge the 1.0 s combo window (auto-play reacts within ~100 ms, people won't).
- New test switches: Apple `RR_AUTOSTART=1` (host starts when the first player joins), `RR_AUTOPLAY=1`, `RR_CLASS=warrior|mage`, `RR_SNAPSHOT=1` (iOS: window PNG every 10 s to Documents/snapshots); Android `--es classId mage --ez autoPlay true`.

### Phase 3 (stream spike) — done except the large-room runs


**Phase 3 (2026-11-17):** StreamHub on both platforms (`apple/Packages/RRNet/Sources/RRNet/StreamHub.swift`, `android/net/.../StreamHub.kt`), same behavior: host binds `rr_ctrl` (reliable) + `rr_live` (unreliable); players connect with backoff 250 ms → 4 s and send Hello first; seq dedupe; Ping every 1 s both ways; streams closed after 3 s of silence; RTT CSV on every device; stats line in the console every 5 s.

- **Host** (RuneRaidHost, Mac/iPad): shows a 4-letter join code, writes `tables` {`_id`: {eventId: "dev", tableNo}, hostPeerKey, joinCode, status, updatedAt}, assigns slots on Hello (Welcome back), draws one dot per player from Aim, peer table with RTT/transport/msgs per second, "Show the mesh" toggle.
- **Players** (RuneRaidPlayer on iPhone/Mac, Android app): subscribe to `tables` for the event, observe by join code, connect, drag on the pad → Aim at 15 Hz. New `:android:net` module holds DittoService (moved from the app), StreamHub, TableClient.
- **Verified 2026-11-17:** Mac host + iPhone 14 + Pixel 10a at one desk, Wi-Fi on: both phones connected, Aim 14–16/s at the host from each, RTT median 9 ms (iPhone) / 42 ms (Pixel). Pixel kill → host closed its streams after 3 s → relaunch reconnected. Numbers in `docs/latency.md`.
- **SF-011 (S1):** Data Streams fail in server mode (Ditto server + development token): no NGN X.509 identity from the server (`MissingIdentity`, `no server certificate chain resolved`, `Rejected(PeerNotFound|HandshakeFailed)`). Apps now default to small peers + offline license; server sync is off until that's solved (opt in: `RR_USE_SERVER=1` / `dittoUseServer=true`).
- **iPad host runs (2026-11-17):** Wi-Fi on and Bluetooth only (Ditto Wi-Fi transports off in the app via `RR_TRANSPORTS=ble` / `--es transports ble`), iPad + iPhone 14 + Pixel 10a. Bluetooth only works across iOS/Android: Pixel ↔ iPad median ~105 ms, p95 ~170 ms; iPhone ↔ iPad ~58 / ~100 ms. Pixel ↔ iPad with Wi-Fi on was worse (median ~230 ms, p95 ~1 s); Run 6 traced it to Bluetooth running alongside Wi-Fi: Pixel on Wi-Fi LAN only gets median 18 ms, p95 ~90 ms. Phase 4 options in `docs/latency.md`. Tables in `docs/latency.md`.
- **Still to do for the Phase 3 exit:** the large-room runs (needs someone to carry devices). Combo/catch windows: keep (see `docs/latency.md`). Xcode GUI builds will ask once to trust the swift-protobuf plugin (RRNet now depends on RRProto); command-line builds pass `-skipPackagePluginValidation`.
- **Transport demo control (2026-11-17):** host "TRANSPORTS · WHOLE TABLE" picker (All / Wi-Fi / P2P Wi-Fi / Bluetooth) sends `SetTransports` (new message, field 40) to every phone, then switches the host 0.4 s later; phones joining a switched table get the table mode after Welcome. Each phone also has its own picker. "Tour" toggle (or `RR_TOUR=1`) cycles the table through all four modes, 20 s each. Host shows a card per player with big RTT, link names and a 60-second RTT graph; phones show the same for the host. Safety net: after a table switch, a phone that can't reach the host for 8 s reverts to All (needed for P2P Wi-Fi, where Android's Wi-Fi Aware can't reach an Apple host). "All" restores the transports Ditto started with. Verified on iPad host + iPhone 14 + Pixel 10a through two full tours: streams mostly survive a switch (Ditto reroutes); Wi-Fi: iPhone 5–15 ms, Pixel 12–16 ms; Bluetooth: 30–100 ms; P2P Wi-Fi: iPhone stays on, Pixel drops, reverts, and rejoins on the next mode (~17 s, mostly Bluetooth discovery).
- Test switches: Apple `RR_JOIN_CODE=ABCD RR_AUTOAIM=1 RR_TRANSPORTS=ble|lan|p2p RR_TOUR=1` (host) (scheme environment or `devicectl … -e`), Android `adb shell am start -n com.ditto.runeraid/com.ditto.runeraid.android.MainActivity --es joinCode ABCD --ez autoAim true --es transports ble|lan|p2p`.

### Phase 2 (shared rules) — done

**Phase 2 (2026-11-17):** `balance/balance.json` holds every game number: Warrior and Mage, 6 cards (Cleave, Shatter Strike, Flame Brand, Firebolt, Frost Lance, Arcane Spark), 1 grunt (Spore Toad, weak to Fire then Ice), weakness 2.0 s glow / 1.5 s dark, combo window 1.0 s, power 0–10 starting at 5, refilling 1/s. The `:shared` build embeds the file as a generated Kotlin constant, so every platform reads the same data without file access. Rules in `shared/src/commonMain/.../rules/`: `Balance` (parse + validate, kotlinx-serialization 1.12.0), `Weakness`, `PowerBar`, `Combat` (damage, freeze, Shatter), `Scaling`, `SeededRng` (SplitMix64, checked against reference values). 41 JVM tests. Mac host and Pixel (minified release) both print the engine's result at launch: `Spore Toad 84 HP; Frost Lance 36 (weakness), Cleave 24 (shatter), 24 HP left`.

Design calls made in code (revisit in playtests): the Shatter combo needs a Physical hit from a *different* player within 1.0 s of the freezing hit. Shatter Strike shatters any frozen target (×2, ends the freeze) but only scores as a combo under that same rule. A new freeze extends the old one and resets who set up the combo. A frozen monster doesn't attack; its weakness cycle keeps running. Multipliers stack (weakness ×3 × shatter ×2). Time is host milliseconds; the host applies casts in arrival order.

**Phase 1 (2026-11-17):** `messages.proto` generates Swift (`apple/Packages/RRProto`, swift-protobuf 1.41.0) and Kotlin (`android/proto`, Wire 7.2.2). `tools/fixturegen` writes 28 fixtures to `proto/fixtures`. Swift and Kotlin both decode every fixture to the expected values and re-encode identical bytes. All of it runs in `tools/build-all.sh`. Not yet used by the apps: RRProto joins the Xcode project and `:android:proto` joins the Android app in Phase 3. Xcode will then ask once to trust the swift-protobuf plugin; `xcodebuild` will need `-skipPackagePluginValidation`.

### Phase 0 (repo foundation) — done except the iPad player permission check

**CI deferred (2026-11-17):** no git remote until the app does something worth showing. Use `tools/build-all.sh` locally instead. `.github/workflows/ci.yml` is ready for when a remote is added.

**Exit check:** all apps build, launch on real devices, show their Ditto peer key, and see each other as remote peers. CI green.

## Do this first

1. ✅ **`tools/build-all.sh` prints `ALL BUILDS PASSED`** (2026-11-17, Xcode 27.2). It builds:
   - `shared-jvmTest`, `android-debug`, `android-release` (Gradle)
   - `RuneRaidHost` and `RuneRaidPlayer` × iOS simulator, iOS device, macOS (xcodebuild)
   - Logs: `build/logs/<name>.log`; summary: `build/logs/summary.txt`.
2. ~~Make the first git commit~~ (done). Keep checking `git status` shows no `ditto.properties` or `apple/Config/Secrets.xcconfig`.
3. ✅ **Device run (2026-11-17):** Mac host, Mac player, iPhone 14 player and Pixel 10a all start Ditto 5.2.0 with Data Streams on, show their peer key, and connect to each other and to the Ditto server (see table below). Still to do: host and player on an **iPad**.
   Was: run on real devices (iPad + Mac host, iPhone/iPad/Mac player, Pixel) and confirm the Phase 0 exit check. Simulators/emulators have no Bluetooth.
4. Log any Ditto-skill problems in `docs/skill-findings/` (rules in `AGENTS.md`), then write the Phase 0 summary in `FINDINGS.md`.

## What is verified vs not

| Area | State |
| --- | --- |
| Shared KMP rules (`shared/`) | ✅ `:shared:jvmTest` passed (Linux build, 2026-11-16) |
| Android debug + minified release | ✅ Built on the Mac (2026-11-17, Ditto 5.2.0) |
| Apple host + player, all destinations | ✅ Built: iOS device, iOS Simulator, macOS (2026-11-17, Xcode 27.2). Needed `ARCHS=arm64` (SF-009) |
| Kotlin/Native `RRShared` framework for Apple | ✅ Built by the Xcode pre-build phase (`./gradlew :shared:embedAndSignAppleFrameworkForXcode`) |
| Runtime on devices | ✅ Mac host, Mac player, iPhone 14 player, Pixel 10a (2026-11-17). ⏳ iPad not run |

Direct connections seen in 60 seconds of logs (2026-11-17). Every pair connected; all four also connected to the Ditto server over WebSocket.

| | Mac host | Mac player | iPhone 14 | Pixel 10a |
| --- | --- | --- | --- | --- |
| Mac host | — | Wi-Fi P2P (AWDL), TCP | AWDL, TCP, Bluetooth | TCP, Bluetooth |
| Mac player | | — | AWDL, TCP, Bluetooth | TCP |
| iPhone 14 | | | — | TCP, Bluetooth |

## Setup already done

- **Versions:** Ditto 5.2.0 (Swift `DittoSwiftPackage` exact; Kotlin `com.ditto:ditto-kotlin`), Kotlin 2.4.21, AGP 9.5.1, Gradle 9.8.2, compileSdk 37 / targetSdk 36 / minSdk 29, iOS 17 / macOS 14.
- **Apple project:** `apple/RuneRaid.xcodeproj` is checked in and is the source of truth (first generated by XcodeGen 2.47.0 from `apple/project.yml`, which is now reference only — don't regenerate over the project).
  - `RuneRaidHost`: one target, iPad (landscape) + native macOS.
  - `RuneRaidPlayer`: one target, iPhone (portrait) + iPad (all orientations) + native macOS.
  - Mac entitlements per target (`*-macOS.entitlements`): sandbox, network client/server, Bluetooth. Xcode's `ENABLE_*` sandbox build settings were corrected to match (network in/out YES, Bluetooth YES, camera NO) — keep them in sync with the entitlements files.
  - `LD_RUNPATH_SEARCH_PATHS[sdk=macosx*] = @executable_path/../Frameworks` added so DittoSwift loads on macOS.
  - `DEVELOPMENT_TEAM` is set in the project (set in Xcode).
  - Pre-build phase runs Gradle → needs a JDK visible to Xcode (`JAVA_HOME`, e.g. Android Studio's JBR).
- **Ditto config (git-ignored):** `ditto.properties` (Android) and `apple/Config/Secrets.xcconfig` (Apple) hold the database ID, connect URL, **development token** (the portal's current name — never "playground") and optional offline license. `apple/Config/Shared.xcconfig` is committed and must stay blank. In xcconfig, URLs are written `https:/$()/…`.
- **Data Streams:** enabled with `ngn_data_streams_enabled = true` only (no env vars, `ngn_sync_enabled` left at default). Swift starts sync on a 64 MB-stack thread.
- **Agent setup:** `AGENTS.md` holds all instructions (`CLAUDE.md` imports it). Skills live in `.agents/skills/` (56: 8 pinned Ditto skills via `tools/install-ditto-skills.sh`, Xcode skills via `xcrun agent skills export`, Android skills via `android skills add --all`) and are symlinked into `.claude/skills/` by `tools/link-skills.sh`.

## Known gotchas (already handled — don't undo)

- **Android Studio: open the repo root**, not `android/` or `android/app`. The run configuration is `android.app`.
- **Pixel asleep or locked:** Android blocks app network access, so Ditto login fails with `dns error … failed to lookup address`. Keep the screen on while testing.
- On a fresh install, grant Bluetooth and nearby-devices permissions on Android, and tap Allow for Bluetooth and Local Network on iOS. Debug shortcut: `adb shell pm grant com.ditto.runeraid android.permission.<NAME>`.
- In `Secrets.xcconfig`, write the URL as `https:/$()/host`. `https://host` becomes `https:` (the app now says so).
- `NSBonjourServices` needs `_http-alt._udp.` as well as `_tcp.` with Data Streams on (SF-010). Still open: the macOS apps log UDP mDNS `NoAuth` every 5 seconds; they connect anyway.

- R8 release build needs the `-dontwarn` rules in `android/app/proguard-rules.pro` (SF-006).
- Current AndroidX needs compileSdk 37 (SF-007).
- Ditto 5.1+ is arm64-only: pass `ARCHS=arm64` to `xcodebuild` for generic Simulator/macOS destinations. The project also sets it, but SwiftPM packages (RRNet) ignore that (SF-009).
- `DittoStatus` is `@MainActor`; create it inside main-actor code, not as a default argument.
- After opening the project, Xcode may add `ENABLE_*` sandbox settings with network/Bluetooth **off** — check them if Mac sync fails.

## Skill findings so far (`docs/skill-findings/FINDINGS.md`)

| ID | Sev | Status | Summary |
| --- | --- | --- | --- |
| SF-001 | S3 | Observed | Skills say Ditto doesn't document Swift Data Streams; the docs now do |
| SF-002 | S3 | Deprioritized | Kotlin 5.1.0 floor cites docs that now say 5.2.0 (irrelevant: we use latest) |
| SF-003 | S2 | Observed | Kotlin 5.2.0 sample uses deprecated NGN parameter names / env vars |
| SF-004 | — | Not a bug | `ngn_sync_enabled = false` matches the documented default |
| SF-005 | S3 | Observed | agent-skills issue template has no 5.2.x option |
| SF-006 | **S1** | Verified | Minified Android release fails in R8 with only the documented keep rules |
| SF-007 | S3 | Verified | "Pin compileSdk 36" conflicts with current AndroidX (needs 37) |
| SF-008 | S3 | Observed | Kotlin skill calls the development token a "playground" token |
| SF-010 | S2 (provisional) | Observed | With Data Streams on, Ditto also uses `_http-alt._udp.`; skills declare only `_tcp.` (macOS `NoAuth` still unexplained) |
| SF-009 | S3 | Verified | arm64-only note omits generic macOS builds and that `ARCHS` must be on the `xcodebuild` command line |
| SF-011 | **S1** | Verified | Data Streams fail in server-connected mode; skills show small-peers only |
| SF-012 | S3 | Verified | Kotlin skill says peer metadata only goes out at handshake; changes reach peers live |
| SF-013 | S3 | Verified | swift-sdk has nothing on `system:data_sync_info` |
| SF-014 | S2 | Observed | Kotlin: a second `presence.observe()` collector gets no first graph for seconds |

Full list: `docs/skill-findings/FINDINGS.md`.

Ready to file at getditto/agent-skills: SF-006 first, then SF-001, 003, 005, 007, 008, 009.

## Open items after Phase 0

- Prune unrelated Android skills from `.agents/skills/` (cars, TV, glasses, LiteRT, ML Kit, etc.) and re-run `tools/link-skills.sh`.
- Phase 1: protobuf codegen (swift-protobuf, Wire/javalite) from `proto/runeraid/v1/messages.proto`, cross-platform fixtures.
- Then Phase 2 (shared rules), Phase 3 (Data Streams spike + latency), per `docs/07-prototype-plan.md`.

## Links

- Design docs: `docs/README.md` · UI mockups: https://claude.ai/artifact/2kx43SyThVKkDQxupKL1Wo
- Ditto Data Streams: https://docs.ditto.live/sdk/latest/sync/data-streams · Ditto skills: https://github.com/getditto/agent-skills
