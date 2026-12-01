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
- **"Claimed twice" is unit-tested only.** It needs two hosts offline. `Claims` tests and the "CLAIMED TWICE: …" rendering cover it; it was never seen on two real hosts.

**Open by design or not built**
- **No Big Peer sync yet (SF-011).** The documents are shaped to sync unchanged when server mode works with Data Streams. No server work was done.
- **Test records stay in the mesh.** The lab runs left `runs`, `arenaResults` (events `LabTest`, `LabTest2`) and `claims` documents on the iPad, the phones and the simulators, and they sync to any device that joins. Records played only by bots can now be removed from the host (System Configuration → PRIZES → REMOVE BOT-ONLY RECORDS, or `RR_REMOVE_BOT_RECORDS=1`; guide 10). Still there: records with a person (and their `claims`), and bot-only Arena matches written before the `selfBot` mark (builds before it have no explicit mark, so they are not provably bot-only). A phone offline for more than 7 days can bring a removed record back: run the action again. Filter by an event name, or expect the rest in ALL TIME.
- **The Pixel `Rejected(InvalidTarget)` after a host restart (fixed 2026-11-20).** It was never the iPad. The Pixel was connecting to the Mac host (`pk<peer>`, table FUPH, not running). That host was named by the `tables` document behind its saved bot-mode code FUPH. The launch-only `--es joinCode LABX` was dropped because the app was already running (no `onNewIntent`). The logs printed `pkAocCgk`, which is the same for every peer. Fixed by `TableChoice` (keep the current host while its `rr_ctrl` is open or for 10 s after it closed, else a host in presence; chosen again every second, both platforms), `singleTop` plus `onNewIntent` for the launch switches, and 17-character keys in the hub log (SF-019; report `.superpowers/sdd/2026-11-20-pixel-invalidtarget/report.md`). Still true: `tables` documents are never closed, so a saved code whose only table is gone keeps a phone in `connecting` with `[not in presence]` until it leaves (correct, but the screen doesn't say why).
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
- **Protocol 11** (4 with themed runs, 5 with the room results, 6 with the jungle, 7 with Ditto Office, 8 with the Arena's kill order, 9 with the Arena's agreed start, 10 with the tournament match messages 50–58, 11 with the tournament watching fields (`TourneyHello.watch`, `TourneyRole.SPECTATOR`, `TourneyWelcome.full`)): builds from before can't share a table or an Arena match with new ones (the Hello is ignored, so a protocol-10 phone is refused at the hello; a protocol-9 Arena phone says "Update Rune Raid on both phones to play", an older one just stays in connecting, and a Raid phone never gets a Welcome). Every device must be updated together.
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

## PvP Tournament, phase 4: 1v1 matches (2026-11-29)

Plan `docs/superpowers/plans/2026-11-29-pvp-tournament-phase-4.md`, reports `.superpowers/sdd/2026-11-29-pvp-tournament-phase-4/`. How it works: [03](03-networking.md#the-tournament-match-streams-phase-4-protocol-10-watching-in-11), [04](04-messages.md), [05](05-game-rules.md#playing-a-match-tournamentmatchrunkt-tournamentmatchkt-phase-4), [06](06-game-flow-and-screens.md).

- **Fixed in phase 6: FORFEIT, RESTART MATCH and the RESUME card exist** (section "PvP Tournament, phase 6" below). A fighter who never opens TOURNAMENT is "not here yet" on the host (START MATCH stays greyed) and staff can FORFEIT that seat at once. A failed CANCEL write after the engine stopped leaves the document at `live` until CANCEL is pressed again (the engine keeps waiting for writes still out).
- **Watching is built (phase 5, below)**; a phone that may not watch (not a frozen entrant, a bot, or the cap is full) gets `role: NONE` (+ `full` when the cap is reached); **2v2 matches are phase 7**; **records and claim codes are phase 8** (`TourneyHello.code_hash` is carried and logged only).
- **A fighter must be on the tournament screen.** The match client connects only while that screen is open; a fighter elsewhere is not pulled over, and a phone browsing another card is pulled back to its own running tournament when called (intended).
- **Bots play slowly** (one cast per 1.5 s), so bot-against-bot matches mostly run the full 3 minutes: a whole 1v1 of 8 bots takes about 21 minutes with `RR_TOURNEY_PLAY=auto`.
- **Fixed in phase 4: D1 M2** (a phone with a running tournament of its own keeps it selected: `TourneyPick.kept(... mineRunning)`, twin vectors).
- **Left as is (minor, deferred):** the hello's code hash is read once per start (logging only); the duel's fallback feedback lines ("Your opponent", "Poison: n", "...: not now") are per-platform text, so Android could drift from Apple; a failed `played` write clears the result line; `RR_TOURNEY_ADVANCE` leaves the previous winner line; the greyed START MATCH has no accessibility hint; the called and the next match's outlines are both gold (the UP / LIVE tag tells them apart); a result shown while the document still said `called`, with the host relaunched before it said `live`, is not restarted on the phone; Android's system Back during any duel exits to the launcher (pre-existing Arena behaviour); Android has no hit vibration in the duel and its INCOMING! goes stale after 500 ms (Apple 600 ms); the champion panel replaces the final's "wins" line.
- **Not verified on hardware yet:** the match flow ran on iPad / iPhone simulators and the Android emulator only (isolated, Bluetooth-only with loopback TCP); the physical Pixel 10 only showed the unchanged Arena look. Next: a whole 1v1 tournament on the physical lab (Task 9).

## PvP Tournament, phase 3: bracket (2026-11-28)

Plan `docs/superpowers/plans/2026-11-28-pvp-tournament-phase-3.md`, reports `.superpowers/sdd/2026-11-28-pvp-tournament-phase-3/`. How it works: [03](03-networking.md), [05](05-game-rules.md#start-and-the-ladder-tournamentladderkt), [06](06-game-flow-and-screens.md).

- **START was for lab use in phase-3 builds; since phase 4 it is not a dead end for 1v1** (the host runs the matches, next section). **2v2 stays "later build"**: START draws the bracket and the panel says "2v2 matches come in a later build" (phase 7), so CANCEL TOURNAMENT is still the way out of a started 2v2. START is deliberately not behind a test switch (final review #8).
- **Match play: 1v1 since phase 4 (next section); 2v2 is later; watching is built since phase 5.** `RR_TOURNEY_ADVANCE` results still carry `how: "test"` (`MatchEnd.TEST`) and phase 8's records must skip them.
- **Fixed in phase 6: the RESUME card.** A host relaunch with a running tournament no longer re-adopts it with no button: it shows the RESUME card and writes nothing until RESUME (a live match is then rewritten to `called` and starts again). `RR_TOURNEY=1v1|2v2` is still ignored while one runs. A tournament that is over 24 h old is forgotten and another build's is cancelled.
- **Fixed (final review #2, 2026-11-29): a slow relaunch no longer cancels a running bracket.** The 20 s wait's timeout and every 5 s background retry decide again on a fresh read (`Tourney.afterWait`): a running document read now shows the RESUME card (before phase 6 it was re-adopted); one this host last knew running (UserDefaults `tourneyOpenRunning`, saved with `tourneyOpenID`) that still can't be read is held, never cancelled, and decided again every 5 s until it is read or the documents load without it (forgotten); a finished one is forgotten, never cancelled over. A registration is still cancelled after the timeout, as in phase 2. **Left:** while such a hold lasts (Ditto not running, or its observer never delivering) the host stays in RAID with the seats paused and "Finishing the last registration…"; there is no hand-over to the operator for a running tournament, so a relaunch is the only other way out.
- **Fixed (final review, 2026-11-29):** the running sidebar's ENTRANTS come from the frozen bracket (`Ladder.hostRows`), so a late REGISTER, a withdrawal or a hero change after START no longer shows there, and 2v2 rows show the drawn team; started and finished lobby cards are no longer greyed like "Needs update"; the booth's champion box fits a one-round bracket; REMOVE is greyed while START writes; `RR_TOURNEY=cancel` after a finished tournament goes back to RAID. Report: `.superpowers/sdd/2026-11-28-pvp-tournament-phase-3/final-fix-report.md`.
- **Fixed in phase 6: FORFEIT.** Staff can forfeit either fighter of a called or live match. CANCEL still ends a running tournament (it works on a running one and wins over an in-flight START or final-result write).
- **No WATCH button** on the host or the phones (phase 5), and **no `currentMatchId`** in the document (phase 4 reads the called or live match from `matches` through `Match.current`).
- **No drawn tree on phones**: a stacked list of rounds (the host draws the tree). 32 players on the host scroll vertically; landscape on the iPad was not captured on a simulator.
- **The START document is near the soft 12 KiB target** (9405 B 1v1, 11307 B 2v2 for 32 ASCII names; 12-letter names in 3-byte scripts put a full 2v2 near 12.6 KB). It syncs fine; only the Bluetooth speed of START is affected.
- **Late phones.** A phone that registers after START, or sits on the waiting list, is not in the bracket and reads "This tournament has started. Follow the ladder below."
- **Fixed in phase 6: test bots get unique names** ("Bot Mira", then "Bot Mira 2" and so on; `TourneySwitch.botName`).
- **Not verified on hardware yet:** the host screens on the iPad (taps, landscape), the iPhone ladder, the Galaxy Z Fold5 and Pixel 10a; the dialogs on iPad are popovers without a visible "Not yet" (tap outside). Task 10 is the full hardware run.

## PvP Tournament, phase 2: registration (2026-11-27)

Spec `docs/superpowers/specs/2026-11-25-pvp-tournament-design.md`, plan `docs/superpowers/plans/2026-11-27-pvp-tournament-phase-2.md`, reports `.superpowers/sdd/2026-11-27-pvp-tournament-phase-2/`. How it works: [03](03-networking.md), [05](05-game-rules.md), [06](06-game-flow-and-screens.md).

- **Fixed in phase 3: START TOURNAMENT exists** (next section). Fixed in phase 4: 1v1 matches are played on the host's `ArenaRoom`.
- **2v2 is a test switch only.** The host's 2V2 choice is greyed unless the launch has `RR_TOURNEY=2v2` (until phase 7); phones always follow the document's `format`. There are no 2v2 match rules.
- **Fixed (hardware run, 2026-11-27):** the Android Tournament and Arena lobbies now ask for the Bluetooth / nearby-devices permissions as the Raid lobby does; on a short Android phone the keyboard no longer hides JOIN A TEAM and its action key joins; the iPad host starts with the sidebar hidden, so it can't cover the booth display (open it with the sidebar button). Not checked: the Fold5 cover, Samsung Keyboard, the Mac host's window at runtime.
- **No un-remove.** REMOVE writes the player id into the tournament's `removed` map for good; that entry can't come back into that tournament (it can enter the next). Only a CANCEL ends it. **The lock-out is per player id, not per device** (fix5 N5, owner ruling): CLEAR PLAYERS FROM DEVICE gives the phone a new id, which can register again; the REMOVE question says only "This entry can't come back into this tournament." The operator can REMOVE the new entry too.
- **Fixed (adversarial review, 2026-11-28):** in PVP TOURNAMENT mode the host shows "Raid is paused during the tournament" instead of the JOIN CODE and the Raid table refuses new seats (`JOIN_REFUSAL_TOURNAMENT`); OPEN REGISTRATION is greyed while the Raid table is in use; a relaunch's rewrite that lands after a CANCEL is cancelled again; a demoted phone clears its own code, so it no longer becomes a partner when a member leaves (since fix6 this covers a demoted entry on the waiting list too); the creator of a code always keeps its team (`teamCreator`); a counted creator whose only partner is over the limit reads "Your partner is on the waiting list" (host: "Partner on the waiting list"), and the code is full for everyone else. Report: `.superpowers/sdd/2026-11-27-pvp-tournament-phase-2/adv/fix-report.md`.
- **The seated-phone refusal needs this build on the phone.** A phone from before `JOIN_REFUSAL_TOURNAMENT` is still refused, but reads "This raid has already started. Wait for the next one." The table stays published in tournament mode (so `NEW CODE` and the record of the table are unchanged).
- **Fixed (final review, 2026-11-27): a waiting creator can no longer replace the code they gave out.** CREATE A TEAM is greyed while waiting with a code (shared `PhoneStatus.canCreateTeam`); JOIN, PLAY SOLO and LEAVE TEAM stay. Also fixed: four letters outside the code alphabet ("KHAB") answer "No team with that code.", not "A team code is 4 letters."; a registered phone stays on its own tournament when a newer one opens on the mesh (it is selected before the newest until the person taps another card).
- **A phone whose clock is far off.** Every cutoff and order uses each device's own clock. A phone more than 24 h fast can see an empty lobby (its subscription starts past every tournament). A slow phone is now clamped (`Registration.nextEntry`): its `registeredAt` / `teamAt` are never below the tournament's `createdAt`, so its entry is always inside the subscriptions of every device that holds the tournament (the host does receive it), and never at or before a time it already sees, so it can't jump ahead of an entry already on its screen. **Left:** two phones registering at the same moment, neither having seen the other's entry yet, are still ordered by their own clocks, so a slow one can win the last place over a phone that pressed slightly earlier (at most by the phones' skew, and only in a race). The second slot on a code is not a clock race since fix6: it goes to whichever carrier registered first, so in a race a phone that took the code minutes earlier can lose it to one that registered earlier (see "A team decided by a race"). A host-side receive stamp would remove it; phase 2 keeps every entry single-writer instead. A code's creator is never affected (`teamCreator`).
- **Test entries are never cleaned up by the app.** `RR_TOURNEY_BOTS` entries carry `bot: true`; a CANCEL leaves them and their tournament for the 24 h eviction. Eviction is local (`EVICT`), so each device clears its own copy at its next launch; an app left running for days keeps showing documents up to 24 h older than its launch until it restarts (the shared lobby rule hides tournaments older than 24 h by its own clock). The phase 8 records and clean-up use `bot`.
- **`RR_TOURNEY` / `RR_TOURNEY_BOTS` skip a launch whose saved registration was resolved late.** When a saved registration is held because the Raid table was in use and resolves after the table empties, that launch's test switches are not applied (logged); a relaunch applies them. A relaunch with `RR_TOURNEY_BOTS` rewrites the same bot entries instead of adding more (ids restart at 1).
- **`TournamentSync` subscriptions are fixed at launch** (`since` = launch − 24 h; SF-024). Nothing re-registers them as time passes.
- **Fixed (fix5, 2026-11-28):** a relaunched host cancels a saved registration that another build opened (its `rules` / `protocol` differ: `Tourney.resume` → `.cancel(.otherVersion)`, written like the timed-out wait's cancel), instead of re-adopting it with the old versions (N2); a phone updated after it registered can WITHDRAW the entry the host still counts (N1); a phone's entry writes for one tournament run one after another (`Tourney.WriteChain` / android/net `WriteChain`), so a retried REGISTER can no longer land after CLEAR PLAYERS' withdrawal (N3); OPEN REGISTRATION is greyed with a line while Ditto isn't running and a failed OPEN says so (N4); the Raid seats are paused from launch while a saved registration resolves (N6); a 2v2 code's team is picked among every live taker, so a place opening never breaks a shown team and a partly synced phone agrees with the host (M1, M2); bot mode backs off for 60 s after a tournament refusal (M5); a `JoinRefused_Tournament` fixture and `HelloSeatTests` (M6); the host's System Configuration shows "Raid is paused during the tournament" in place of the JOIN CODE (M7). Report: `.superpowers/sdd/2026-11-27-pvp-tournament-phase-2/fix5-report.md`.
- **A team decided by a race is decided by the place in line (fix6).** `RegistrationView.demoted` holds waiting-list ids too, so phase 3 must not assume it is a subset of `accepted` (pair `toPair`). Two phones that take one code before either sees the other are ranked creator first, then by `registeredAt` (the order the host counts in), not by who took the code first; the one that loses reads DEMOTED once both entries have synced, even if it saw "Team: …" for a moment. So a counted taker always wins over one on the waiting list, and the result is the same wherever a phone's 32 cut falls. A withdrawal or REMOVE that reaches a phone after the entry it affects can still demote it on stale data (it then clears its code).
- **Fixed (fix6, 2026-11-28):** 2v2 seats on a code go by the place in line, so a waiting-list entry never breaks a counted team (P1); a third taker on the waiting list is demoted and clears its code (P2); an entry on the waiting list shows its code, team line and LEAVE TEAM under the FULL line (Q1, R3); a waiting code says only a registered player can join once 32 are counted (Q2); bot mode's tournament back-off is per host, so "nearest" joins another table (P4A, Q5, R1); the launch's seat pause refuses with `JOIN_REFUSAL_STARTING` ("This table is starting up. Try again in a moment.", no back-off) and every host screen, the raid scene included, shows "Raid opens once the last registration is closed" instead of the JOIN CODE (P4B, R2); the pause ending never changes the mode (Q3); `RR_HOST_BOTS` is seated once the saved registration is resolved (P3); a failed cancel of the saved registration is tried again every 5 s with the seats paused (P5); OPEN REGISTRATION redraws when Ditto starts (Q4). fix6b (re-review): a join-code bot counts only tables whose host is in presence; `RR_HOST_BOTS` waits through a re-adopted registration when `RR_TOURNEY=cancel` is set and is seated once it is cancelled; after 3 failed cancels the saved registration is shown in PVP TOURNAMENT with CANCEL TOURNAMENT; the waiting code's line says "already in the 32"; a waiting-list host row names its team. Report: `.superpowers/sdd/2026-11-27-pvp-tournament-phase-2/fix6-report.md`.
- **Not run:** the Mac host at runtime (its Bluetooth could reach the lab devices); the macOS player's TEAM CODE field (an `NSTextField`, built only); landscape on the iPad host simulator (the Mac was locked); a failed CANCEL write (`CancelState.failed`); the 20 s resume-timeout, cancel-failed and no-sync holds (covered by the `LaunchGate` tests only); DEMOTED on a real phone (needs a race between two partners), and with it the automatic code clear; a hero change while in a team at runtime; the waiting list (33 entries) and "Needs update" on a phone; "Pick or make a hero first." on screen; the dark iOS software keyboard; dictation, Scribble and suggestion taps into the code field; Fold5 cover-size and landscape layouts. **Everything above ran on simulators and the emulator, nothing on physical devices** (Task 11).
- **No unit test for the glue.** `TournamentClient` (both platforms) and the two app adapters (`SharedTourneyHostRules`, `SharedTourneyPhoneRules`) need Ditto or an app target, which the RRNet test runner can't load; their decisions are in the tested shared rule and the pure helpers. `PixelLabel` (SpriteKit, no Ditto) is untested for the same reason: RRNet as a whole links Ditto (a Ditto-free target would make it testable). The Android ligature fix (`NO_LIGATURES`) is unverified on a device.
- **`Registration.status`'s `entries` parameter is not read** (the view carries everything); it stays so the `TourneyPhoneRules` signature need not change in phase 3.
- **Art.** The TOURNAMENT menu button, the mode switch and format picker, and the lobby's REGISTER and team buttons draw an empty icon slot until the last task of phase 2 generates the icons.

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

## PvP Tournament, phase 5: watching

- **The cap is a launch switch only** (`RR_TOURNEY_WATCH_CAP`, default 4); no System Configuration field. **0 looks like "full", not "off"**: phones show "Watching is full" and retry every 15 s. The default 4 is safe on LAN only (`docs/tournament-fanout.md`): while the host is on Bluetooth only (the table switched with `TableHost.tableTransports`, or the host's own radios: System Configuration's NETWORK, `RR_TRANSPORTS=ble`) the cap in force is 0 by itself unless `RR_TOURNEY_WATCH_CAP` was given at launch (`TourneyMatchCore.effectiveWatchCap`, logged), because on Bluetooth alone even the fighters failed once the other entrants' phones were on the mesh; staff set nothing, the switch stays as an override. Phones already watching when the host goes Bluetooth only keep their place (a lower cap never drops a spectator; it only turns new ones away).
- **A full phone sees no HP** (no live score is written to the document).
- **The call alert needs the Tournament screen open** (a phone connects only while it is). A phone in a pocket on another screen is not alerted.
- **The booth view is SwiftUI, not SpriteKit**: no animated hits. Its redraw cost on the iPad mini was measured in Task 8 (about 50 % of one core with a live match); a non-final result and the stacked (narrow) layout are **not verified on hardware** yet.
- **Minors parked:** a phone keeps watching if it selects another tournament card (both twins; the watch screen replaces the card list, so it can't happen from the screen); the 2v2 opponent card tappable flag; the watch row does not autosize. The YOU'RE UP alert key is "<tournament> <match>", so a new tournament does alert; the key only lives as long as the process, so a relaunched phone alerts again for a match that is called again.
- **Not yet:** 2v2 (phase 7); records and claim codes (phase 8).

## PvP Tournament, phase 6: when things go wrong

Plan `docs/superpowers/plans/2026-12-01-pvp-tournament-phase-6.md`, reports `.superpowers/sdd/2026-12-01-pvp-tournament-phase-6/`. How it works: [03](03-networking.md#staff-actions-and-resume-phase-6), [05](05-game-rules.md#when-things-go-wrong-tournamentmatchkt-tournamentladderkt-phase-6), [06](06-game-flow-and-screens.md). No stream-message change: protocol stays 11.

**Built:** FORFEIT, RESTART MATCH, CHANGE RESULT and the RESUME card; the phones show forfeits and corrections; the phase-5 leftovers (a stale held CALLED, unique test-bot names, the iOS winner announcement once per result, auto-play waits 4 s before START MATCH after a result) are fixed.

**Behaviour to know (owner decisions, 2026-12-01):**

- **Staff always win.** A confirmed FORFEIT, RESTART or CHANGE is never refused because a player just arrived, a match ended on its own, or a result is being written. One staff action runs at a time; CANCEL TOURNAMENT always stays available.
- **FORFEIT is there from the moment a match is called.** The 60 s no-show clock is only a hint: it counts down on each seat whose person is not ready, and FORFEIT is highlighted when it runs out. Nothing forfeits by itself (only the lab switch `RR_TOURNEY_FORFEIT=auto`). A seat whose phone dropped reads "connection lost".
- **The save is retried until it lands:** 1 s, 2 s, 4 s, then every 5 s; "Still saving" shows after 15 s. FINISHED goes to the phones only after the write lands and the document shows it: the action stays "saving" until then, so NEXT MATCH, START MATCH and an automatic result are never computed from a bracket without it (final fix wave). RESUME's live→called reset goes through the same write path, so a staff action waits for it too. A FORFEIT or RESTART the rule refuses stops nothing. The engine waits with no time limit for writes still out and for the echoes of the action's own match and its fed match (other matches: at most 10 s). CANCEL is the escape, and a failed CANCEL still waits. In the done view, NEW TOURNAMENT is the way out of a stuck save after 15 s.
- **A stale question is refused.** A FORFEIT or RESTART question is refused if its match or its players changed, and an open question closes when its offer goes.
- **CHANGE RESULT is allowed until the fed match has started.** A fed match that is only called goes back to `pending`. PLAY AGAIN puts the match back to `pending`; on the final it reopens the tournament. The final can be changed from the done view or from the bracket. The panel's CHANGE RESULT goes away after a correction; the bracket keeps it.
- **RESUME:** the card shows after a relaunch, nothing is written until RESUME, and the engine stays parked until then (phones keep retrying with `NONE`).
- **Phones:** the forfeit lines, "The booth changed your last result: {a} beat {b}." or "The booth will replay your last match.", and a late or second FINISHED ends on the true result (the document wins).

**Known limits:**

- **A staff action is lost if the host dies before its write lands.** RESUME then shows the match as it was in the document, and staff press the action again.
- **A phone whose replica never shows the forfeit version keeps "lost by forfeit" on its card.** The ladder line, which compares two reads, is right. A real fix needs a revision stamp on the result.
- **A stuck change of the final that lands after NEW TOURNAMENT.** A changed winner (it names a champion) leaves the old tournament `done` with the new champion: the host remembers the tournaments it forgot while they were done and writes no `cancelled` over them (`Tourney.cancelAgain` with `endedHere`). A PLAY AGAIN that lands late turns the old tournament briefly `running`, then `cancelled` (phones may flash RUNNING). Phones list no tournament without its host, and the 24 h eviction removes it.
- **`RR_TOURNEY=cancel` with a held tournament that is read late** leaves the RESUME card with no switch (the switches ran before the card showed). Press CANCEL TOURNAMENT, or relaunch with the switch again.
- **A write that never answers holds the staff action until CANCEL** (deliberate: racing it could land an old write over the new one).
- **Two FINISHED on a phone.** When a staff FORFEIT overwrites a natural end, the phones first get the natural FINISHED, then the forfeit's. They end on the last one or on the document.
- **A spectator's correction after a natural end** shows only if the forfeit's FINISHED reaches it (spectators don't read the document). A corrected result re-shows only while the Tournament screen is open; otherwise the ladder line carries it.
- **Not seen on screen:** the RESUME card with no readable bracket, a question closing itself under an open alert, the iOS winner announcement, the macOS host at runtime.
- **On hardware (Task 8, 2026-12-01).** The iPad mini host (launch switches), with players on the iPhone 14, iPhone 11, Pixel 10a and Galaxy Z Fold5. A phone was dropped by putting it on Bluetooth only (`--es transports ble`) and switching its Bluetooth off; Wi-Fi stays on because the Android lab is driven over wireless adb. These passed:
  - no-show FORFEIT after the clock (10 s, and 20 s after a RESUME, counted from the re-call);
  - "You win: {name} forfeited.", the spectators' "{name} wins by forfeit" and the ladder's "{a} beat {b} by forfeit", on iOS and Android;
  - a dropped seat closed by the host and back in the live match, with its casts counting;
  - RESTART MATCH;
  - CHANGE RESULT of a round-1 match, with the fed final updated and both phones showing "The booth changed your last result";
  - the parked relaunch (nothing written, phones get NONE) and `RR_TOURNEY=resume` with no tap;
  - `RR_TOURNEY_SLOW_WRITES=16000`: writes held 16 s, and FINISHED 9 ms after the landed write.

  **Not verified on hardware:**
  - everything in the iPad's sidebar (the RESUME card, "connection lost", "Saving…" / "Still saving…", the no-show countdown), because the iPad opens detail-only and the sidebar needs a tap;
  - the confirmation dialogs and the START TOURNAMENT popover;
  - the forfeiter's 4 s card "This match went to {name} by forfeit." on screen (logged as `finished … from the document: lost (forfeit)`);
  - a phone's Wi-Fi switched off.

  A cold-relaunched forfeiter shows only the ladder line, not the card. The card is for a phone still running its match. On Bluetooth only, a dropped phone took 38-90 s to come back, so in 2 of 3 drops the opponent won by knockout first.
- **Fixed (final fix wave): `RR_TOURNEY_SLOW_WRITES` with `RR_TOURNEY_CORRECT` over a live match (lab switches only).** A relaunch over a live match needs two held RESUME writes (host document, then live→called), and the staff switches waited only 20 s for the reset, so with 16 s holds CORRECT ran against the still-live fed match and was refused. The wait is now 20 s plus each of RESUME's two holds (`TourneySwitch.resumeWaitMs`: 52 s at 16000 ms), and the reset goes through the engine's write path, so a staff action pressed meanwhile waits for it. **Re-checked on hardware (2026-12-01, after the final fix wave):** on the iPad mini host with the iPhone 14, iPhone 11, Pixel 10a and Fold5, these passed:
  - the slow CHANGE over a live fed final: RESUME, the reset, then the CHANGE applied;
  - the RESUME reset through the engine's write path;
  - RESTART;
  - the no-show FORFEIT, with FINISHED to a phone winner 8 ms after the document showed it and auto-play going on.

  No staff action stayed "saving": the longest gap from a landed write to its confirm was 47 ms. A winner whose streams are not up yet when a short lab no-show clock runs out (10 s right after a host relaunch) gets only the ladder line, not "You win".
