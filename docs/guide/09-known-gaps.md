# 09 — Known gaps and loose ends (2026-11-19)

Things the code does differently from the design docs, or leftovers found while writing this guide by reading the code. Nothing here has been changed yet; each item is a candidate task. Remove an item when it's fixed.

## Behaviour vs the design (`01-game-design.md`)

| Area | Design | Code today | Where |
| --- | --- | --- | --- |
| Run structure | Ready button, countdown, doors with votes, boss, results | Host presses "Start room"; a fixed run per difficulty (`difficulties.*.rooms`), then a boss; no doors, Ready or countdown | `RaidRoom`, `balance.json` |
| Wings | A door picks the wing | The run walks its rooms in a fixed order per difficulty; monsters are drawn from the difficulty's group, not the wing | `balance.json` |
| Bosses | Own art, one special move (e.g. fire immunity) | Count Vharos, Gorrax the Thunderjaw and the Iron Tyrant have own art; the unused Lich Queen and Glacial Scholar still borrow an elite's (bosses are drawn 1.4× with a crown); the signature is a bigger charge or slam; the rest of the ability pool, elite affixes and two-phase bosses are slice 2 | `balance.json`, `RaidScene`, `PlayerView` |
| Scaling | Bracket fixed at run start | Re-picked from who is seated at each room and attack | `shared/.../Scaling.kt`, `Raid.kt` |
| Grunt attack timer | Every 4–6 s | Per party size: 20–26 s solo, 25–32 s (2), 7–11 s (3), 3.5–6 s (4), but much harder hits | `balance.json` |
| Hand | Shuffled deck | Always draws in deck order | `Raid.kt` |
| Arena decks | 7 cards for non-Clerics | Rogue 7, Warrior/Mage 6, Cleric 5 | `balance.json` |
| Arena effects | Freeze, combos, Backstab ×2, stuns, items, 2v2, scoring | Not in 1v1: freeze/combos/×2 do nothing, casts always send multiplier 1.0, Divine Shield only self; no 2v2, items, stuns or Arena scoring | `Arena.kt`, `ArenaClient` |
| Names | Typed on Join | Saved heroes made in the spellbook; locked once joined | `CharacterRoster` |

## Bugs

- **Name filter:** `PlayerNames.problem` strips digits before mapping digits to letters (0→o, 1→i…), so the mapping never applies; e.g. `sh1t` passes. No test covers it. (`shared/.../PlayerNames.kt`)

- Folding an Android foldable with the system default "swipe up to continue on fold" locks the cover screen and pauses the app; if that lasts more than 3 s the host's streams close (`silent for 3 s`) and the phone shows "Reconnecting…" until it reconnects. Players who fold mid-game should set *Continue using apps on fold* to *Always*. The iPhone Duo keeps the app running.
- Foldable layouts were checked on simulators/emulators only (iPhone Duo open and closed; Pixel 9 Pro Fold open). Not yet checked: a real Duo or Pixel Fold, the Duo's *Partially Open* (tabletop) posture, which has no layout of its own, and Android battle screens on the cover screen live (the emulator couldn't reach the test host).

## System Configuration (2026-11-20)

- **No whole-table transport picker.** The spec says the host "keeps its table-wide transport switch", but the UI has had none since it was removed earlier; NETWORK shows the whole-table mode and the tour state only. `TableHost.setTableTransports` / `RR_TOUR` remain for test runs.
- **Event is a label.** Records now carry it (`runs.eventName`, `arenaResults.eventName`); see "Event stats" below. `ClaimCodeHistory` and `ClaimBook` are real now, and CLEAR PLAYERS clears them.
- **CLEAR PLAYERS mid-raid:** the phone leaves, but as for any leaver the host keeps that hero's seat (away, in the bubble) until Back to lobby; in the lobby the seat frees after 5 s. The cleared phone has a fresh player id, so it can't reclaim that seat.
- **Closing applies.** Radios and the event apply however the screen closes (CLOSE, a drag down, a tap outside on iPad); there is no cancel. On Android a rotation or fold with the screen open applies them too (the screen stays open).
- **Host bot pickers** (class, skill) in `HostBotsSection` are system menu pickers, not Pixelify (unchanged; now also shown in System Configuration).
- The physical iPad's System Configuration can't be tapped from the Mac; lab runs set its difficulty and event with `RR_DIFFICULTY` / `RR_EVENT` / `RR_TABLE_LABEL` (same code path, not saved).

## Event stats, prize codes and leaderboard (2026-11-20)

Guide: [10-records-leaderboard-claims.md](10-records-leaderboard-claims.md).

**Still to check by a person**
- **A camera SCAN on the physical iPad** has never run. SCAN is compiled only; the QR content was checked by decoding screenshots, and the lookup is the same one ENTER CODE uses (checked on the iPad and the Mac host). The first use needs someone to tap Allow on the camera prompt.
- **A won human run with no bots, so TOP TEAMS shows on hardware.** Only a won run makes a team board. Three scripted, bot-free Easy runs all lost (rooms 2 and 3), and bot runs never rank. The rule is in `LeaderboardTest`, and TOP TEAMS uses the same board code as TOP DAMAGE, TOP HEALING and ARENA, which were seen on hardware. One person playing one Easy run with two phones closes this.

A physical Mac host and physical iPad host each marked the same test prize in isolation. On
reconnection the iPad displayed CLAIMED TWICE with both host entries. Evidence is in
`build/parity/cutover/claims/`.

**Open by design or not built**
- **No Big Peer sync yet (SF-011).** The documents are shaped to sync unchanged when server mode works with Data Streams. No server work was done.
- **Test records stay in the mesh.** The lab runs left `runs`, `arenaResults` (events `LabTest`, `LabTest2`) and `claims` documents on the iPad, the phones and the simulators, and they sync to any device that joins. Removing them needs a mesh-wide `DELETE`, which wasn't run. Filter by an event name, or expect them in ALL TIME.
- **The Pixel `Rejected(InvalidTarget)` after a host restart (fixed 2026-11-20).** It was never the iPad. The Pixel was connecting to the Mac host (`pkAocCgkMDKv_o063…`, table FUPH, not running). That host was named by the `tables` document behind its saved bot-mode code FUPH. The launch-only `--es joinCode LABX` was dropped because the app was already running (no `onNewIntent`). The logs printed `pkAocCgk`, which is the same for every peer. Fixed by `TableChoice` (keep the current host while its `rr_ctrl` is open or for 10 s after it closed, else a host in presence; chosen again every second, both platforms), `singleTop` plus `onNewIntent` for the launch switches, and 17-character keys in the hub log (SF-019; report `.superpowers/sdd/2026-11-20-pixel-invalidtarget/report.md`). Still true: `tables` documents are never closed, so a saved code whose only table is gone keeps a phone in `connecting` with `[not in presence]` until it leaves (correct, but the screen doesn't say why).
- **Saved Raid bot mode doesn't flag an Arena match (by design).** Only launch-time autoplay does (`ArenaHello.bot_mode`): the Arena is never driven by the saved Raid bot mode, so a human playing it gets a code and ranks. Don't add Raid bot mode to `ArenaHello.bot_mode`: it would unrank human matches.
- **Old builds rank bot phones.** The protocol stays 6, so an older phone in bot mode sends no `bot_mode` and its row is a human row. Every lab device must run the same build.
- **The phone's copy of its run totals is lower than the host's.** It uses the last room results, so a defeat or End raid misses the unfinished room. The host's record is the one that ranks. MY CODES shows the score, not the damage.
- **A short window without a hash.** Hello goes out before the first hash is ready (about 160 ms on Android, 15 ms on Apple). If a phone drops inside that window its row has no code. A phone that drops before the first room never commits its code.
- **Codes are in device backups** (Android auto-backup, iOS backups).
- **Hash cost on Android.** About 70 to 190 ms per code in debug builds, off the main thread.

**Minor, deferred (Task 3 review)**
- The Android leaderboard reads the event name once, when it opens.
- Full re-parse of every collection per change; the Swift leaderboard is rebuilt per redraw.
- ENTER CODE: `RR` plus 9 characters without a separator can read as complete (1 in 31) and run one empty lookup, which clears on the next key. A body that starts with RR, typed without the prefix, with a typo in the 11th character reads as partial, not TYPO.
- `RR_CLAIM_MARK`'s wait loop can mark a later lookup, and outlives the CLAIM screen. Test launches only.
- Monospaced codes: codes use a monospaced font on purpose (2/8 and 5/S looked alike in Pixelify); this was done by the builder and still needs the user's sign-off.

## Configuration

- **Server-mode fallback:** with no offline license configured, both apps open in server mode (`DittoSettings.fromInfoPlist`, `RuneRaidApp.kt`), where Data Streams fail (SF-011). `apple/Config/Secrets.xcconfig.example` still calls server mode "recommended"; `ditto.properties.example` doesn't list `dittoUseServer`.

## Networking / messages

- **StreamHub parity:** Swift `HubPeer.secondsSinceSeen` has no Kotlin twin; Swift `connectLoop` closes a stream that connects after cancellation, Kotlin doesn't.
- **Declared but never sent:** `Vote`, `DoorHover`, `ArenaStun`, `ArenaStunResult`; `ArenaState` stun fields never set; `PhaseChange.doors` unused.
- **No automated wire parity check between the Swift host and `SimHost`.** The Swift `TableHost` and the JVM `SimHost` fill the new State / MonsterState / PhaseChange / Hurt / Targeted fields the same way by reading, not by a test; a drift would only show on devices.
- **The 1v1 Arena is fair, not cheat-proof (by decision, 2026-11-25).** Each phone reports its own hits and its own end and the other uses the report, so two phones always show the same result. The replay check (guide 05) only logs a dispute when a report and the rules differ; it changes nothing on screen, in the result or on the leaderboard. A referee comes with the Tournament mode (a host).
- **`ArenaKo.knocked_out_by`** carries UTF-8 of the hex player id, not the raw 16 bytes `ArenaHello.player_id` uses (nothing reads it yet).
- **Proto comment** says stale `seq` is dropped on `rr_live`; both hubs dedupe on both topics.
- **`tables` document:** `status` is always `"open"`, `updatedAt` only set at launch; nothing closes the table. `joinCode` changes every launch while `tableNo` stays per install.
- **Host "All" transports** puts phones on all radios rather than back on each player's saved network-sheet choice.

## UI / code leftovers

- Unused `ClassPortraitPicker` (`ArenaView.swift`, `MainActivity.kt`) and `DiagnosticsView.swift`.
- `RaidCatalog.shared` is duplicated in both Apple app files.
- The heal catch's 0.6 sweet spot is a hand-kept number on both phones (`HealCatchGrade.sweet` in RRFormat, `HealCatchGrade.SWEET` in android/net, tested with the same vectors). The heal percentages themselves now come from `balance.heal` (`CardText.summary` / `CardText.healCatch`).
- `tools/build-all.sh --help` isn't handled (it starts the full build).

## Challenge engine, slice 1 (deferred, 2026-11-19)

- **Phone `roomCount`** isn't reset on leave or in the lobby (both clients). Harmless today: the next PhaseChange always carries it.
- **Thin balance margins** (`docs/balance-sim.md`, after the quiet-gap retune): Easy Good × 2 at 93 % (gate ≥ 90), Hard Masher × 3 at 5 % (≤ 5; Hard `hpPct` 176 since Treasure moved to the clear), Hard Expert × 3 at 82 % (≥ 80); the independent 60-run `BalanceGatesTest` sample has Easy Good × 2–3 at 92 %. The weak party is warrior + mage + rogue (no cleric: on Hard, Expert bots win well under half of those runs). Ordinary attacks are ~70–80 % of damage taken, and Good leans on heals, revives and treasure potions (10–12 per treasure room) that Masher never uses. Normal's quiet gap is 3.5 s for parties of 2–4 (Easy 5–9 s, Hard 4–6.5 s). Not yet playtested by people.
- **Not seen on a device yet:** a telegraph on a frozen monster (icy ring "ICE" on the host, "FROZEN" on the phone); the Interrupt lock's 2 s timeout after a lost Cast (unit tests only); a treasure room during a warning (treasure monsters have no abilities in today's data, so it can't happen yet); the guard's-phone text "You took CHARGE for a teammate".

## Themed runs (2026-11-20)

- **Thin gate margins** (`docs/balance-sim.md`, 200 runs; `BalanceGatesTest`, 60 runs): Hard Expert × 3 wins +1 point (report 81 %) and +3 (test 83 %), Hard Expert × 2 +7 / +7; Easy Good gate test +2 (92 %, report +5); Hard Masher × 3 report 1 %, test 2 % (limit 5).
- **The Lich Queen (315) and `bone_storm` are unused** by every difficulty (data kept for the dungeon group).
- **Protocol 8** (4 with themed runs, 5 with the room results, 6 with the jungle, 7 with Ditto Office, 8 with the Arena's kill order): builds from before can't share a table or an Arena match with new ones (the Hello is ignored). Every device must be updated together.
- **Hard and Normal numbers moved** to absorb the random draw: Forge Warden HP 200 (now Hard only: Normal draws from the jungle), Hard `hpPct` 172, `abilityEveryMs` 4.5 s, Iron Tyrant 160 HP / 32 damage.
- **Minor, deferred:** a deck that ran dry would reshuffle and could repeat silently if the rules outgrow validation; no test pins distinct elite/boss weaknesses for castle; the castle and dungeon Ghouls share the name "Ghoul".
- **Not seen on a physical device:** castle and lava-throne art, Blood Tithe, a full Hard run on the real iPad/phones (see `docs/STATUS.md`). The jungle (Normal) has been played on the iPad Pro 11, iPhone 14 and Pixel 10a.

## Greenmaw jungle on Normal (2026-11-20)

- **Grunt hit ordering has no slack at the top:** Normal grunts with damage 16 hit for 24, exactly Hard's lowest grunt hit (24; the rule is "max Normal ≤ min Hard"). Raising any jungle grunt to 17, or lowering Hard's `damagePct`, breaks `RunTest.monstersScaleWithTheDifficulty`.
- **The Glacial Scholar (325) and `glacial_crush` are now unused** (like the Lich Queen): Normal's boss is Gorrax. Both stay in the dungeon group's data.
- **Thunder Rush is a charge**, not a stomp: a slam signature (tried at 64 and 40–44 damage) cost Good parties of 2 too much (55–85 % wins); as a charge Good bots counter ~89 % of them.
- **Whole-peer 3 s rule vs host stalls:** in the final raid run, at raid start (lobby to raid) the phone's 3 s whole-peer silence rule closed all its streams during a host pause (`K-pixel-final-raid.log:11–15`; the host saw `closedByRemote` on both). It reconnected, but the 3 s whole-peer limit has not been tested against host stalls.
- **`rr_live` refused after a drop (Pixel 10a, Jungle Normal run A):** `Rejected(ConnectionRejected)` on every retry for the rest of the run while rr_ctrl worked (stale monsters). Cause: Ditto refuses a new stream while the host's end of the old one is still open (SF-016). Fixed 2026-11-20 by per-stream silence rules on both StreamHubs (03-networking §Silence), proven on the iPad + Pixel for both shown triggers: a reconnect whose handshake timed out after the host opened it (SF-017; `RR_DROP_LIVE=…:orphan`) and a phone end that vanished (`…:abandon`, run only on the earlier 3 s round-0 build, not the final 5 s build); each recovers in about 4–10 s. Still open: what made the phone's end vanish in the field run is not known (no host log was kept then); the fix needs the new build on the **host** (an older host keeps a stale end forever); a physical iPhone hasn't run the forced drops (the iPhone Duo simulator has).
- **Gorrax's name is cut** on the Pixel's boss tile ("GORRAX THE THUNDERJ…").
- **Both jungle elites carry charge + slam** (a charge-only Trihorn made the elite and boss rooms too costly for parties of 2).

## Room results (2026-11-20)

- **Not seen on a device:** a rejoin during the results (the host replays `RoomResults`; the gate's `onWelcome` resets the sent flag), a player going away or coming back during the results, a heal-catch prompt arriving over the results: code review and unit tests only. The finisher's "+N" refill number is covered by unit tests only.
- **Dead heroes are waited for.** Their phones show CONTINUE, but a table with a dead hero still waits for that player (or the 10 s timeout).
- **Only a heal catch can count toward stats during the results:** casts are refused (a Treasure room's potions can be claimed then, which adds score, not stats), so a heal catch answered over the results is the one thing that moves stats (as healing, toward the next room); a room's points on the screen never include it.
- **A lost `PhaseChange` leaves a bot idle:** a bot resumes only on a higher-index `PhaseChange` after its results; if that message is lost the bot sits out a room.
- **Next-room State before PhaseChange:** a phone can see the next room's first State a moment before its `PhaseChange` (the results screen stays up until the `PhaseChange`; only the "+N" refill number can be lost, because the held power is overwritten by that State). Cosmetic.
- **Actions are refused between rooms** (except claiming a Treasure room's potions): players can't pre-buff or heal while reading; they get `betweenRoomPower` 6 and the next room instead.
- **Thin Hard margin:** `betweenRoomPower` 6 keeps Hard Expert x 3 above its gate by a small margin (see `docs/balance-sim.md`); 5 failed it, 8 broke other Hard gates.
- **The boss room's results are sent once** (the `ResultsUpdated` at the clear; the duplicate send in `TableHost.finish` was removed).

## Ditto Office and animated monsters (2026-11-21)

- **iOS keeps an animated monster's sheets for the app's life** (about 13 MB for Adam). The spec says to free clips that
  aren't needed, and Android does: it recycles them 5 s after the last tile. Ruled acceptable for one animated monster;
  revisit before animating more.
- **The art installer needs ImageMagick** (`magick`) for animated sets. It is a dev-only tool and fails loudly on a Mac
  without it.
- **Android's two-row monster status clips at a font scale of 1.25 or more** (the fixed text block under the art).
- **Android: the recovery's compact title truncates while frozen** ("EXECUTIVE RE… FROZEN" on the Pixel 10a, `task-4-shots/14_*`): the FROZEN tag takes the room the title needs. Cosmetic; the counters row still says IT HEALS · INTERRUPT · FREEZE.
- **Return also triggers the secret.** The spec says "tap the search icon"; Return / Search on the keyboard does the same.
  If the icon alone is wanted, `onSubmit` should go back to `focusFirstSearchResult()`.
- **No hint under `RR_DITTO_OFFICE=1` after BACK TO NORMAL.** The test switch asks for Ditto Office again in the next
  lobby, and nothing on screen says so.
- **`TableHost.secretSearch` / `backToNormal` have no unit test** (they need Ditto). The rules' lobby-only guards are
  tested, and the wiring was checked on simulators and the physical iPad.
- **Host scene drawn at about half width, once, after a fast autostart** (Task 3, shot `07c`). It did not reproduce in
  10 instrumented relaunches with `RR_AUTOSTART`, phones and host bots (frames at 4–10 fps). The only transient seen is
  the SpriteView's grey placeholder for under 0.25 s before its first frame. The layout is plain SwiftUI
  (`GeometryReader` → 98 % box → `aspectRatio(4/3, .fit)` → `SpriteView`), with no stored sizes in our code. Not fixed;
  if it comes back, note what was on screen just before (a sheet, the mesh viewer, the inspector).
- **Android Java heap grows with uptime: a Ditto 5.2.0 leak ([SF-020](../skill-findings/SF-020.md)), not the animations.**
  - **Cause.** Ditto's native network-interface sweep (`ditto-transports-android-sys`, about once a second) leaves
    every `ConnectivityManager` result (`Network[]`, `NetworkCapabilities` with `WifiInfo`, `LinkProperties`,
    `LinkAddress`, …) as a JNI local reference. Heap dumps show them under `ROOT_JNI_LOCAL`, about one sweep per second.
  - **Rate.** Live Java heap rises about 8 MB an hour (15 → 17 MB in 14 minutes on the Pixel), whether the app is idle
    on the join screen, in a lobby, on a results screen or in a fight.
  - **Control.** The Fold5 sat 39 minutes on the join screen (no table, no room, no animation) and held 2,320 sweeps.
  - **Task 4's "step"** (15 → 84 / 110 MB between fight 1 and fight 2) was about 10 hours of this.
  - **Not the game.** Fights don't grow it: two dumps a fight apart were 26 MB reachable each, the same on debug
    (28 / 28 MB). The animation sheets are HARDWARE bitmaps in Graphics, released after each fight.
  - **Workaround:** none in our code. Relaunch the phone apps daily at long events; report it to Ditto.
  - **The one `Skipped 69 frames`** (Pixel, 10 s into a fight after that 10-hour idle) came 1 s after a 170 ms
    `NativeAlloc` GC that freed 54 MB with about 116 MB live. That is consistent with the GC working through the leaked heap. Neither
    profileable fight at normal heap, nor the soak, logged a skipped frame.
- **iOS landscape fixes not seen in landscape** (Task 4): the room-results side panel width now comes from the row
  (`PlayerLayout.sideWidth`), RUNE RAID no longer wraps beside the BOT badge, and the RAID tile subtitle no longer
  wraps. Rotating a simulator (DeviceHub, `axe rotate`) and `axe` on the physical iPhone failed while the Mac was
  locked.

## Player fight screen (2026-11-21)

Design `docs/superpowers/specs/2026-11-21-player-fight-screen-design.md`; reports `.superpowers/sdd/2026-11-21-player-fight-screen/`.

- **Heal-catch strip not captured in pixels on hardware.** On the Pixel 10a the catch ran over the cards row (the accessibility tree showed "HEAL INCOMING FROM P1 · TAP OR SWIPE UP …" and the Message card then read "Healed +60 · missed"), but every screencap landed after it resolved. Seen on the Duo simulator only.
- **Ditto Office, party of 4: median win about 218 s, past the 180 s clock**, so a four-player table usually beats Adam while he is ENRAGED. The gates pass (Casual/Good ×4 ≥ ×3 − 3, Expert ×4 83–87 %), but the clock is not what ends most four-player fights.
- **Thin margin on the "recovery noticed half the time" gate** (23 % vs the 20 % floor): a small Adam retune can break it.
- **Expert ×4 Ditto Office band was widened by ruling (60–90 %)**, against guide 05's "never by widening a gate"; see the note there.
- **5+ heroes in Ditto Office** would get the unpaced 4-player bracket with less HP (only matters if seats can exceed 4).
- **Small Swift/Kotlin naming drift:** Swift `HealCatchGrade.answer(progress:)` returns `(success, accuracy)` as a tuple of Bool and Double, Kotlin `HealCatchGrade.answer(progress)` a `Pair<Boolean, Float>`; Swift `FightSection.canDropOnYou(target:)` vs Kotlin top-level `canDropOnYou(target)`; the element test hard-codes elements instead of reading `balance.json`.
- **Android only:** `HoldHandoff` keeps the previous room background held until the next one has decoded (fixed 2026-11-21; it could draw a recycled bitmap if a decode took over 5 s). iOS draws through `BackgroundArt`'s cache and has no such window.
- **Tooling:** `stretch_frames.py` hard-codes the 0.4 scale / 78 × 120 target that `KindFrame.pixelScale` also states; `install_art.py`'s approval gating is per set for monsters/backgrounds/cards and per item for `ui` (unify); re-running `make_ui.py` on a card frame drops the lengthening.
- **iOS `dropReason`** stays until the next tap or drag; iOS VoiceOver's Cast action on Heal always casts it on you.
- **The fight-screen layout regressions run outside `build-all.sh`:** the iOS hand-width test (`tools/rrnet-view-tests.sh`, `CardWidthTests`) needs RRNet and DittoSwift linked on the Mac (it signs SwiftPM's unsigned framework copy ad hoc), and the Android stale-picture test (`./gradlew :android:app:testDebugUnitTest`, `CardPictureTest`) runs a headless Compose runtime. Run them after touching `PlayingCard` / `PlayingCardFace`.
- **Older items above may be superseded** by the new monster panel: "Android's two-row monster status clips at a font scale ≥ 1.25" and "the recovery's compact title truncates while frozen" were about the old per-tile text block; recheck before working on them.

## Docs / housekeeping

- `docs/STATUS.md` has an orphaned fragment near the top and Phase 1–3 "open items" that are already done; the unrelated Android skills in `.agents/skills/` haven't been pruned.
- **Foldables, still open (review 2026-11-18):** support cards can't be dropped on a teammate (tap the card, then the teammate); no tabletop/book posture handling (on a half-open Pixel Fold the hinge can cross a monster tile); thresholds are hand-rolled points/dp, not `WindowSizeClass`; on Android phones in landscape the on-screen keyboard can cover the join-code field (the mode tiles sit outside the scroll); Arena aim build-up on Android is a fixed value (Apple scales with the drag).

## Messages, treasure and names (2026-11-21)

Design `docs/superpowers/specs/2026-11-21-messages-treasure-names-design.md`; reports `.superpowers/sdd/2026-11-21-messages-treasure-names/`.

- **The Message card is exactly two text lines** (62 pt/dp at the default size, the user's layout of 2026-11-22: a warning is one line with a compact INTERRUPT; the heal-catch timing hint is only read by VoiceOver / TalkBack), and the fight header is one line (no RUNE RAID title; 5 taps on the room label open System Configuration). Monster panel on an iPhone 17e: 208 → 280 pt at the default text size, 158 → 266 pt at the largest; Android at Pixel 10a size 240 → 291 dp, Fold5 cover 199 → 250 dp (font 1.0) and 126 → 223 dp (font 1.3). A warning and a heal catch on screen together was not captured in a screenshot (rare: a heal thrown inside a wind-up, 1.5 s window).
- **FULL potion buttons not captured with potions left over**: on iOS the bots emptied the floor in the same second the belt filled (the "BELT FULL" subtitle was seen). Same flag on both phones.
- **Untaken potions vanish with CONTINUE**: a player who reads slowly can lose them to faster players or to the 10 s timeout (by design: "gone by the time the next battle starts").
- **The host scene's loot float** ("NAME HEALTH +50") still fires during the results, under the results overlay.
- **"Someone else grabbed <potion>"** (a claim that lost the race) doesn't name the winner.
- **Not verified on hardware yet** (simulator and emulator only at the time of writing): the Message card's heal catch during a warning, the TREASURE row, the monster panel's floor layout, the Fold5 cover and font scale 1.3.
