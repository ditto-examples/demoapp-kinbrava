# Host fan-out (PvP Tournament, Phase 0)

> **Two runs, both on 2026-11-25.** The first was a simulator run over LAN on one Mac (sections "Setup" to "Run 1"; it is not a hardware measurement). The second, in "Hardware run (Mac host)" below, used physical phones over Bluetooth, P2P Wi-Fi, LAN and all transports, but **a Mac host, not the iPad booth host**, and only 5 phones. Neither run is the full lab-device measurement the plan asks for: the iPad host with the whole Android lab is still owed, and the spectator cap waits for it. **Update 2026-11-30:** the iPad host was measured with tournament spectators in phase 5 ("iPad host, spectators" below); it found 4 spectators safe on LAN and none on Bluetooth only. The default cap stays 4; a host on Bluetooth only (the table switched to Bluetooth, or its own radios set to Bluetooth) has a cap in force of 0 by itself and logs it, so staff set nothing (`RR_TOURNEY_WATCH_CAP` stays an override). A Bluetooth re-measure in the final hardware pass found 0 safe again: "Bluetooth re-measure" below.

Question: how many phones can one host stream the 10 Hz `State` to at once? The PvP Tournament spec, "Watching", calls this an open risk.

## Setup (2026-11-25, simulators)

- **Build:** branch `pvp-tournament-rules` at `4809376`, plus the uncommitted Task 1 switch `RR_FANOUT=1`. Debug builds: `RuneRaidHost` for macOS and `RuneRaidPlayer` for the iOS Simulator.
- **Host:** Mac host app on a MacBook Pro (M5 Max, 18 cores, 128 GB, macOS 27.2).
  - Launched with `RR_HOST_CODE=FANX RR_FANOUT=1 RR_TRANSPORTS=lan RR_SPLASH=0 RR_AUTOSTART=4 RR_DIFFICULTY=hard`.
  - Also passed `-NSAppSleepDisabled YES` as a launch argument (not saved). Without it the Mac host gets App Nap when it is in the background; see "Run 1" below.
- **Phones:** iPhone 17 simulators (iOS 27.0), each launched with `RR_JOIN_CODE=FANX RR_TRANSPORTS=lan RR_HERO=Fan<n>`.
  - Phones 1–4 also had `RR_AUTOPLAY=1` (bots). They took the 4 seats and played a Hard raid.
  - Phones 5 and up were idle and had no seat. They got the State only through the `RR_FANOUT` path.
- **Transports in effect:** LAN only. The host logged `transports: Wi-Fi`.
  - In the 5 s stats lines, each phone reached the host either `via AccessPoint` (direct LAN) or `via routed`. Routed means relayed by another simulator: from 6 phones up, Ditto relayed 1 to 9 of the phones.
  - Bluetooth and P2P Wi-Fi: not available on simulators.
- **Steps:** 4 phones, then 6, 8, 10, 12 and 14. Each step was held 3 minutes after the new phones were streaming.
- **What was on screen:** the raid ran (combat) through the 4- and 6-phone steps and the first ~25 s of the 8-phone step. After that it was won, and the host kept sending the finished room's State at 10 Hz for the remaining steps.
- **Where the numbers come from:**
  - Each phone's `hub(player): stats` line every 5 s: RTT median over the last 20 pings, `recv … live N/s` (messages in the last second, i.e. 10 State plus 1–2 Ping/Pong), and `max gap ms … live`.
  - The host's `hub(host): stats` lines.
  - The host's `hub(host): fanout: <n> peers with rr_live, <sent>/s sent, <refused> refused` line.
  - `silent for` lines (closed by the 3 s peer / 5 s stream silence rules).
  - Mac CPU idle sampled every ~10 s.

## Results (LAN, simulators)

RTT is measured on the phones (each phone's 5 s median). "Median" is the median of those values across all phones and samples. "Worst" is the largest single 5 s median on any phone.

| Mode | Phones (seated + fan-out) | Host fan-out sent | RTT median / worst ms | Lowest `live` recv on any phone | Longest `max gap ms live` | Streams closed for silence | Host `refused` | Mac CPU idle | Safe? |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| LAN | 4 (4 + 0) | 0/s | 1 / 1 | 11/s | 123 | 0 | 0 | 58–71 % | yes |
| LAN | 6 (4 + 2) | 19/s | 1 / 2 | 10/s | 167 | 0 | 0 | 46–68 % | yes |
| LAN | 8 (4 + 4) | 38/s | 1 / 2 | 11/s | 237 | 0 | 0 | 54–78 % | yes |
| LAN | 10 (4 + 6) | 57–58/s | 1 / 3 | 10/s | 710 | 0 | 0 | 39–66 % | yes |
| LAN | 12 (4 + 8) | 76–77/s | 1 / 4 | 11/s | 285 | 0 | 0 | 48–62 % | yes |
| LAN | 14 (4 + 10), hold 1 (started right after 2 simulators booted) | 95–97/s | 3 / 16 | **0/s** (one phone), 5/s (another) | 1389 | 0 | 0 | **0.9**–64 % | **no** |
| LAN | 14 (4 + 10), hold 2 (the 3 minutes after hold 1) | 95–97/s | 2 / 6 | 10/s | 619 | 0 | 0 | **1.4**–63 % | yes |
| Bluetooth only (`ble`) | — | — | — | — | — | — | — | — | not run on simulators (no Bluetooth); see "Hardware run (Mac host)" |
| P2P Wi-Fi (`p2p`) | — | — | — | — | — | — | — | — | not run on simulators (no AWDL); see "Hardware run (Mac host)" |

- **Host-side RTT** (measured by the host) was a little higher than on the phones but stayed in single digits. The worst 5 s median per step was 2, 2, 4, 5, 5, 12 and 8 ms.
- **The host kept its rate at every step.** Fan-out sent/s divided by fan-out peers stayed at 9.5–9.7 State per peer per second. No send was refused.
- **14 phones, hold 1.** The low `live` counts all came in the first ~20 s. That is the moment the two new phones joined, right after two simulators booted. In the same seconds the Mac's CPU idle fell to 3–16 %.
  - One phone showed `live` 0/s with a 1076 ms gap; another showed 5/s with a 679 ms gap.
  - In the same seconds, gaps on those two phones reached 1384 and 1389 ms.
- **14 phones, hold 2.** It met the rule, but the Mac was saturated: CPU idle swung between 1 % and 63 %. Its longest `live` gap was 619 ms.
  - The longest gap did not grow steadily with phone count: 123, 167, 237, 710, 285, 1389 and 619 ms across the steps in table order.
- **Where it stopped.** This is where the simulators themselves became the bottleneck, so no more phones were added (16 was not run).

### Safe rule and verdict

A step is **safe** when, for the whole 3 minutes:
- no stream was closed for silence;
- every phone's `live` recv stayed ≥ 8/s;
- the worst RTT median was ≤ 200 ms.

The safe count per mode is the largest safe step. On LAN, K = 12: the first 3-minute hold at 14 broke the `live` ≥ 8/s rule. Because the Mac was saturated, the passing second hold at 14 isn't counted.

**Simulators, LAN only: 12 phones stayed safe.** Bluetooth-only and P2P Wi-Fi were not measured on simulators.

The plan's verdict line appears only once in this doc, in "Hardware run (Mac host)" below.

Caveats on K = 12 (LAN, simulators):

- **It counts every phone, the 4 fighters included.** At 12 phones, 4 were the seated bot phones and 8 were fan-out spectators.
- **It is a floor for the software path, not a radio result.** All peers shared one machine's CPU and loopback/LAN. Bluetooth (the worst case) has not been measured, so the spectator cap must come from the hardware run. Our expectation, not a measurement, is that Bluetooth carries fewer.
- **It was not measured under combat load.** The raid was won about 25 s into the 8-phone hold. Most of the 8-phone hold, and all of the 10-, 12- and 14-phone holds, carried the finished room's State (still 10 Hz). Only the 4- and 6-phone holds carried live combat State.
  - Combat States may be larger. State size per message: not collected (the tools don't log it).
- **Most spectators were relayed, not linked to the host.** At 10, 12 and 14 phones, 5 of 6, 7 of 8 and 9 of 10 fan-out phones reached the host `via routed`, i.e. relayed through another simulator. Every routed phone was a fan-out phone. The host kept sending 9.5–9.7 State per peer per second at every step, so receive gaps on those phones can reflect CPU starvation of the relaying simulators rather than the host's fan-out.
  - At 14 phones, the Mac's CPU idle fell to 0.9 %.
  - The host's DNS-SD registration failed all through the run: 995 × `DNS-SD failed to register UDP service … NoAuth` in the run-2 host log. Phones still connected, directly or relayed. This was not investigated and may be why so many were relayed.
  - On real devices the routes, and so the load on the host, may differ.

## Hardware run (Mac host, 2026-11-25)

> **Physical phones, but a Mac host and only 5 phones.** The iPad mini was meant to be the host, but a freshly installed host app stops at the iOS Bluetooth and Local Network permission prompts, which need a hand on the iPad. So the Mac host app ran the table and the iPad mini joined as a phone. The lab iPad Pro, iPhone 14, Galaxy Z Fold5 and Pixel 10a were not reachable. The Pixel 6 was reachable over adb but locked (fingerprint/PIN), so it was not used. **K here is at most 5**, against the simulator run's 12. Nothing below is extrapolated to more phones. **One iOS simulator running the player app was also on the host Mac for the whole run.** It was not joined to the table and never opened a stream to the host, but as a Ditto peer on the same app id it shared the Mac's network stack and could take connection slots or relay traffic (see the LAN notes).

### Setup

- **Build:** working tree on `pvp-tournament-rules` at `4809376` with the uncommitted Task 1 `RR_FANOUT` switch. Android: debug APK from the working tree. Apple: debug builds of the same tree, except that the new, untracked `shared/.../tournament/` package and `rules/ArenaRoom.kt` were left out, because `Teams.kt` did not compile for Kotlin/Native at the time of the run (fixed since). The apps don't use either file.
- **Host:** the Mac host app on the MacBook Pro (M5 Max, macOS 27.2.1), in the background with App Nap off (`-NSAppSleepDisabled YES`). Launched with `RR_HOST_CODE=LABX RR_FANOUT=1 RR_TRANSPORTS=<mode> RR_SPLASH=0 RR_AUTOSTART=1 RR_DIFFICULTY=hard RR_HOST_BOTS=<3 host bots>`. A fresh host and a fresh Hard raid for each mode.
- **Phones:**

  | Phone | OS | Role |
  | --- | --- | --- |
  | Pixel 10 | Android 17 | the seated phone (`--ez autoPlay true --es classId cleric`): its Hello starts the raid; with the 3 host bots the table is full |
  | Galaxy S20+ (SM-G986U) | Android 13 | fan-out spectator |
  | Pixel 6a | Android 17 | fan-out spectator |
  | iPhone 11 | iOS 27.2.1 | fan-out spectator |
  | iPad mini (6th gen.) | iPadOS 27.2 | fan-out spectator (5th phone); the seated phone on P2P Wi-Fi |

  Every phone joined with `--es joinCode LABX --es transports <mode>` (Android) or `RR_JOIN_CODE=LABX RR_TRANSPORTS=<mode>` (Apple). Spectators had no seat; the host logged `fanout: no seat for … (raid in progress), not refused (RR_FANOUT)` and sent them the seated phone's State at 10 Hz.
- **Steps:** 4 phones, then 5 (every phone available). Bluetooth failed at 4, so I also stepped down to 3 and 2 on Bluetooth. P2P Wi-Fi links only Apple devices (AWDL and Wi-Fi Aware don't interoperate), so on P2P only the iPad and iPhone could join. Each hold is 3 minutes, counted from when every phone was streaming.
- **Numbers:** as in the simulator run (each phone's 5 s `stats` line, the host's `fanout:` line, `silent for` lines). "Closes" counts silence-rule close events (`… silent for 3 s, closing its streams` or `rr_* … silent for 5 s …`) on the host and on the phones.

### Results (hardware, Mac host)

| Mode | Phones (seated + fan-out) | Raid | Host fan-out sent | RTT median / worst ms | Lowest `live` recv | Longest `max gap ms live` | Closed for silence (host / phones) | Host `refused` | Safe? |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Bluetooth (`ble`) | 1 (1 + 0), 1 min 45 s before the others joined | combat | 0/s | 84 / 88 | 11/s | 198 | 0 / 0 | 0 | (not a full hold) |
| Bluetooth | 4 (1 + 3) | combat | 28/s | 242 / **9860** | **0/s** | 2403 | 0 / 0 | 0 | **no** |
| Bluetooth | 5 (1 + 4) | won at the start of the hold | 4–28/s (0–3 peers left streaming) | 2494 / **16034** | **0/s** | 2667 | **19 / 10** | 0 | **no** (the iPad never got a stream) |
| Bluetooth | 3 (1 + 2), after stepping down from 5 | finished | 9–19/s | 1021 / **3693** | **0/s** | 996 | **7 / 2** | 3 | **no** |
| Bluetooth | 2 (1 + 1) | finished | 9–10/s | 80 / 120 | 10/s | 272 | 0 / 0 | 0 | **yes** |
| Bluetooth | 3 (1 + 2), again | finished | 9–19/s | 117 / **632** | **0/s** | 2217 | **7 / 3** | 2 | **no** |
| P2P Wi-Fi (`p2p`) | 2 (iPad seated + iPhone) | combat | 10/s | 81 / **249** | 11/s | 346 | 0 / 0 | 0 | **no** (RTT only) |
| P2P Wi-Fi | 1 (iPad seated) | finished | 0/s | 87 / **216** | 11/s | 330 | 0 / 0 | 0 | **no** (RTT only) |
| LAN (`lan`) | 4 (1 + 3) | combat | 28–29/s | 15 / 19 | 10/s | 182 | 0 / 0 | 0 | yes |
| LAN | 5 (1 + 4) | combat (won 25 s before the end) | 38/s | 13 / 17 | 10/s | 354 | 0 / 0 | 0 | yes |
| All transports (`all`) | 4 (1 + 3) | combat | 28–29/s | 23 / **1269** | **2/s** | 1530 | 0 / 0 | 0 | **no** |
| All transports | 5 (1 + 4) | combat | 38–39/s | 63 / **326** | **3/s** | 1522 | 0 / 0 | 0 | **no** |

- **Bluetooth.** The host kept its 10 Hz per peer whenever a peer was streaming, so the problem is the radio, not the host loop.
  - At 4 phones, the S20+ and the iPhone were linked straight to the Mac over Bluetooth. The Pixel 10 and the Pixel 6a were `routed` through another phone, and they carried the high RTT (5 s medians of 0.3–10 s) and the drops to 0–1 `live`/s.
  - Joining the 3 spectators already cost a silence close before the hold: the Pixel 10 closed its streams (22:43:33) and the host closed the S20+'s (22:43:39). It took about a minute to reconnect.
  - At 5 phones the mesh never settled: streams kept closing and reopening, and the iPad never got one.
  - 3 phones failed twice. Each time a phone ended up routed or kept dropping its link. Only 2 phones (the seated Pixel 10 and the iPhone, both linked directly) held cleanly.
- **P2P Wi-Fi (Apple only).** `live` held at 11–12/s with gaps ≤ 346 ms and nothing closed. What broke the rule was RTT: the iPad's 5 s medians went over 200 ms in 7 of 35 samples with 2 phones (worst 249 ms), and in 4 of 34 samples with the iPad alone (worst 216 ms). The iPhone went over 200 ms in 3 of 35 samples (worst 207 ms). So this is AWDL latency between this Mac and these devices, not fan-out load: one phone failed as well. The Android phones can't take part on P2P with an Apple host.
- **LAN.** Clean at 4 and 5: RTT ≤ 19 ms, `live` ≥ 10/s, gaps ≤ 354 ms. At 5, the iPhone was `routed` (relayed through another device on the LAN) and still had a 10 ms RTT. This is the most hardware we had, so it is not a ceiling.
  - **The simulator on the host Mac.** One extra Ditto peer on the host's own machine. It didn't stream, but it could hold one of the host's LAN connections or act as the relay for a `routed` phone. The logs can't tell either way. The LAN numbers are therefore for "5 phones plus one idle peer on the host machine", not for a clean table.
  - **`peer rejected connection with AtCapacity` (TCP).** Ditto logged these warnings in every LAN and "all" hold:

    | Hold | Warnings | Where |
    | --- | --- | --- |
    | LAN, 4 phones | 4 | iPhone |
    | LAN, 5 phones | 19 | iPad 14, iPhone 3, Mac host 2 |
    | all, 4 phones | 20 | iPhone 18, host 2 |
    | all, 5 phones | 22 | iPhone 15, iPad 6, host 1 |

    - Each one is a TCP connection attempt that the far peer refused because its LAN connection budget was full; Ditto then backs off 10–40 s.
    - They didn't break the safe rule: no stream closed and `live` and RTT stayed within the rule, in both LAN holds.
    - Whose capacity was full is **unknown**: the warning names only a numeric `network_id`, which no other log line maps to a device. The Android logs (tag `RuneRaid` only) don't include Ditto's lines at all.
- **All transports is worse than LAN alone.** With every transport on, Ditto put some phones' streams on Bluetooth even though LAN was there. The Pixel 6a reached the host `via Bluetooth` only. The Pixel 10 went `via AccessPoint+Bluetooth`, with RTT medians of 84–111 ms, and fell to 2–3 `live`/s with 1.5 s gaps in both holds. At 5 phones the iPad's RTT was high as well (median 129 ms, worst 326 ms; 12 of 35 samples over 200 ms), but its `live` held. The S20+ and the iPhone stayed clean (RTT ≤ 28 ms).
- **Combat vs. finished raid.** The table's Raid column shows which holds carried live combat State. Bluetooth 2 and 3 carried the finished room's State (still 10 Hz).

### Verdict (hardware, Mac host)

The same safe rule as above. The largest safe step per mode:

**Safe phones per host: 2 (Bluetooth-only), 0 (P2P Wi-Fi), 5 (LAN) — Mac host, physical phones, 2026-11-25**

- **Bluetooth-only: 2.** 3, 4 and 5 failed, 3 of them twice. K counts every phone, the seated one included.
- **P2P Wi-Fi: 0.** Even one iPad failed, and only on the RTT rule; `live` and silence were fine at 1 and 2. Only Apple phones can join a P2P-only Apple host.
- **LAN: 5.** Every phone available was safe. 5 is what we could test, not a limit, with two caveats: an idle simulator peer ran on the host Mac throughout, and TCP `AtCapacity` rejections (whose, unknown) appeared in both LAN holds without breaking the rule.
- **All transports (not one of the three numbers): unsafe from 4 phones up**, because Ditto routed some streams over Bluetooth. Steps below 4 were not run.
- **What this doesn't settle:** the booth host is the iPad, whose Bluetooth and Wi-Fi radios differ from a MacBook's. The Mac host also needs no permission prompts. The iPad host run with the whole Android lab is still owed. Until then the spec keeps the open risk and sets no cap. If the iPad host matches the Mac's Bluetooth number of 2, the spec's formula (Bluetooth number minus the 2 or 4 fighters, at least 0) gives a spectator cap of 0.
- **Raw logs:** not kept in the repo.
- **Side effect of `RR_FANOUT=1` on phones without a seat:** the host sends them the run's phase changes (the run starting and ending) as well as the State, so each of those phones records the run and saves a prize claim code for a raid it did not play. The codes cannot be claimed (the host holds no hash for them in its run records) and only clutter MY CODES; this run left 4 on the iPhone and 3 on the iPad mini. With the switch off a phone without a seat is refused and leaves. It is a reason to keep spectators out of run records when WATCH is built (tournament phase 5).

## iPad host, spectators (phase 5, 2026-11-30)

> **The booth host at last: the iPad mini, physical phones, tournament spectators.** This is the measurement phase 5 owed: how many phones may **watch** a tournament match (the `TourneyMatchCore` spectator cap) while two phones fight it. It sets `TourneyMatchCore.defaultWatchCap`.

### Setup

- **Build:** branch `pvp-tournament-rules`, working tree at the phase-5 Task 8 base (Debug builds; `tools/build-all.sh` 12 x PASS on it), protocol 11.
- **Host:** the iPad mini (6th gen), launched by switch only: `RR_HOST_CODE=LABX RR_TRANSPORTS=<mode> RR_TOURNEY_PLAY=auto RR_TOURNEY_WATCH_CAP=40`. A player app process was also present on the iPad (in the background, not started by us).
- **Tournament:** a 1v1 of 8 (6 phones + 2 host bots), started with `RR_TOURNEY_START=1`. The measured match was a round-1 match between two **phones that don't cast** (the Pixel 10a and the Galaxy Z Fold5, folded): with no damage both end at full HP, the time/HP tie replays, so the same match ran again every 3:03 (3 s countdown + 3 min). The fighters get the State at 10 Hz, every spectator at 5 Hz (no hand, no power).
- **Spectators:** the iPhone 14, iPhone 11, iPad Pro 11-inch (M4) and Pixel 6a, added **one at a time** about every 3 min 20 s by relaunching the phone with `RR_TOURNEY=register RR_TOURNEY_WATCH=1` (`--es tourney register --ez tourneyWatch true`) and the same `RR_TRANSPORTS`. 4 is the most this lab allowed with two phones fighting: the Pixel 10 dropped off adb during the run, the Pixel 6 and the Pixel Tablet are locked.
- **Numbers:** each phone's 5 s `hub(player): stats iPad …` line (RTT median of the last 20 pings, `live` messages per second, longest `live` gap) and every `silent for 3 s` close on the host and on the phones. Each hold starts when the newest spectator got its watching welcome. Left out of the numbers: the first 30 s after a spectator joins (the join; it also hides the 10 s that a spectator whose first hello the host dropped needs to say hello again, a host bug found in this run), and the 5 s windows within 8 s before or 10 s after a replay starts (no State in the countdown). Closes are counted over the whole hold.
- **Safe rule (phase 0, for spectators):** for the whole hold, no stream closed for silence; every spectator's `live` ≥ 4/s (State at 5 Hz plus pings); both fighters' `live` ≥ 8/s; the worst 5 s RTT median ≤ 200 ms on any phone.

### Results (iPad host)

| Mode | Spectators (+ 2 phone fighters) | Hold | Lowest spectator `live` | Lowest fighter `live` | Worst RTT median, ms | Longest `live` gap, ms | Closed for silence | Safe? |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| LAN (`lan`) | 0 | 6 min 27 s (two matches) | — | 9/s | 17 | 231 | 0 | yes |
| LAN | 1 | 3 min 39 s | 6/s | 9/s | 14 | 309 | 0 | yes |
| LAN | 2 | 3 min 13 s | 6/s | 10/s | 14 | 333 | 0 | yes |
| LAN | 3 | 3 min 02 s | 6/s | 10/s | 14 | 366 | 0 | yes |
| LAN | 4 | 3 min 08 s | 6/s | 9/s | 33 | 374 | 0 | yes |
| Bluetooth (`ble`), all 6 phones on the mesh | 0 | 4 min 21 s | — | **5/s** | **3744** | 635 | **8 (host 4, phones 4)** | **no** |
| Bluetooth, all 6 phones | 1 | 3 min 29 s | **1/s** | **0/s** | **2330** | 2041 | **8 (host 4, phones 4)** | **no** |
| Bluetooth, all 6 phones | 2 | 2 min 39 s (stopped there) | **0/s** | **3/s** | **2198** | 1826 | **4 (host 3, a spectator 1)** | **no** |
| Bluetooth, only the fighters' and spectators' apps running | 0 | 3 min 02 s | — | 10/s | 155 | 244 | 0 | yes |
| Bluetooth, only fighters + spectators | 1 | 2 min 25 s (cut short by the next add) | 5/s | 10/s | **203** | 474 | **1 (host closed a fighter)** | **no** |
| Bluetooth, only fighters + spectators | 2 | 3 min 09 s | **0/s** | **0/s** | **6631** | 2898 | 0 | **no** |
| Bluetooth, only fighters + spectators | 1, again | 3 min 33 s | 5/s | **0/s** | **2670** | 1662 | **5 (host 2, phones 3)** | **no** |

- **LAN:** every step met the rule with room to spare (RTT ≤ 33 ms, every spectator 6-7 `live`/s, fighters 9-12/s, nothing closed). Every phone reached the iPad `via AccessPoint`. 4 is the most we could test, not a ceiling. The host logged TCP `at capacity` warnings (128 lines over the LAN run) without breaking the rule, as in phase 0.
- **Bluetooth, all phones on the mesh** (the phones not watching sat on their ladder with Bluetooth only, as entrants at a booth would): even the two fighters alone failed. Both fighters' streams were closed for silence about every 2 min, twice within a few seconds of the replay's document write; RTT medians reached 3-4 s and some links were `routed` through another phone. "Closed for silence" counts close events (`… silent for 3 s, closing its streams`) on the host and on the phones; the closes caused by stopping apps between runs are left out.
- **Bluetooth, only the phones in the match** (every other app stopped; the Pixel 10, which we could no longer reach, still ran on all transports nearby): the two fighters alone held for 3 minutes (RTT ≤ 155 ms). With one spectator it failed twice: the host closed a fighter for silence (once at a replay, once mid-match) and a fighter's RTT median went to 2.7 s. Two spectators failed outright.
- **Host CPU** (Activity Monitor trace on the iPad, 30 s each, during the all-transports whole-tournament run with 4-5 phones watching): the host app averaged 50 % of one core with the booth view showing a live match (max 77 %) and 30 % with the booth showing the result and the bracket. The fighters' `live` rate stayed ≥ 10/s throughout, so drawing the booth view does not starve the match loop.

### Verdict (iPad host, spectators)

**Safe spectators per host: 0 (Bluetooth only), 4 (LAN, the most tested) — iPad mini host, two phones fighting, 2026-11-30**

- **Bluetooth only: 0.** Only the two fighters with nothing else running were safe; one spectator failed twice. This matches the Mac host's Bluetooth number of 2 phones in total and the spec's formula (2 minus the 2 fighters = 0).
- So `TourneyMatchCore.defaultWatchCap` stays **4** (safe on LAN here; Task 8 first set 0, and the ruling after it put 4 back). While the host is on Bluetooth only (the table switched with `TableHost.tableTransports`, or the host's own radios: System Configuration's NETWORK, `RR_TRANSPORTS=ble`), its cap in force is 0 by itself (`TourneyMatchCore.effectiveWatchCap`, final fix wave), unless `RR_TOURNEY_WATCH_CAP` was given at launch: on Bluetooth alone even the fighters failed once the other entrants' phones were on the mesh, so no spectator should add to that. A lower default couldn't make that case safe anyway, and booth staff set nothing.
- **Not measured:** P2P Wi-Fi and all transports as separate holds (the whole-tournament run in phase 5 used all transports with 5 spectators and stayed watchable, but it wasn't a measured hold), more than 4 spectators, spectators with a bot fighting.
- **Raw logs:** not kept in the repo (the phase-5 Task 8 workspace has them).

### Bluetooth re-measure (phase 5 final hardware pass, 2026-11-30)

The Task 8 Bluetooth numbers were taken while another session's Ditto app ran on a lab phone. This pass measured Bluetooth only again, on the final phase-5 build (fix round 1 and the final fix wave in).

- **Host:** the iPad mini, `RR_HOST_CODE=LABX RR_TRANSPORTS=ble RR_TOURNEY_PLAY=auto RR_TOURNEY_WATCH_CAP=40` (the cap given, because on Bluetooth only the cap in force is otherwise 0).
- **Tournament:** a 1v1 of 4, four phones and no bots, all launched with `RR_TRANSPORTS=ble` / `--es transports ble`. The measured match was r1m0: the Galaxy Z Fold5 (folded) against the iPhone 14, neither casting. The time/HP tie replays every 3:03, as above.
- **Spectators:** the iPhone 11, then the Pixel 10a, each launched with `RR_TOURNEY=register RR_TOURNEY_WATCH=1`. With 0 spectators their apps were stopped.
- **What else ran:** the app was stopped on every lab device we could reach. Two lab phones we could no longer reach over adb still ran Rune Raid from earlier launches, on all transports: the Pixel 10 and the Pixel 6a. Both were in the phones' presence. The iPad Pro had a host app open that we didn't start. So "only the match's phones" wasn't fully met, the same caveat as Task 8.
- **Windows and rule:** as above. The first 30 s after a join or host relaunch and the replay countdowns are left out. The first pass's spectator-1 window was spoiled: Android brought the stopped Pixel 10a app back from its task stack, so it joined early. That window was taken again in a second pass.

| Spectators (+ 2 phone fighters) | Hold | Lowest spectator `live` | Lowest fighter `live` | Worst RTT median, ms | Longest `live` gap, ms | Closed for silence | Safe? |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 0 (first pass) | 2 min 03 s (cut short by the next add) | — | **6/s** (Fold5, just after it reconnected) | 125 | 872 | 0 in the window; the host closed the Fold5 26 s before it and again 10 s after it, as the iPhone 11 joined | **no** |
| 0 (second pass) | 3 min 40 s | — | **0/s** | **239** | 2168 | **2 on the host (the Fold5 at the replay, the iPhone 14 mid-match), 1 on each fighter** | **no** |
| 1 | 3 min 38 s | **0/s** | **0/s** | **5935** (5.2 s median on all three phones) | 2393 | **3 on the host (the spectator); both fighters closed `rr_ctrl` once** | **no** |
| 2 | 3 min 18 s | **0/s** | **0/s** | **2384** | 3316 | **3 on the host (a spectator and both fighters), 1 on each of the 4 phones** | **no** |

- **Verdict, unchanged: safe spectators on Bluetooth only = 0.** This time even the two fighters alone failed the rule in a full 3-minute hold, with two other Rune Raid phones on the mesh. No spectator count is safe, so the cap in force on Bluetooth only stays 0 (`TourneyMatchCore.effectiveWatchCap`), and the code is unchanged.
- The cap behaviour itself was checked in the same session. With no `RR_TOURNEY_WATCH_CAP`, the Bluetooth-only host logged `the host is on Bluetooth only: the spectator cap is 0 (RR_TOURNEY_WATCH_CAP not given)` and answered `watching is full (0 of 0)`. With `RR_TOURNEY_WATCH_CAP=1`, one watcher got in and the other got the full line.
- **Raw logs:** not kept in the repo (the phase-5 workspace's `hw2/logs`).

## Run 1: App Nap on the Mac host (simulator run, discarded)

The first pass used the same setup without `-NSAppSleepDisabled YES`, and its 6- and 8-phone holds aren't counted in the table.

- The 4-phone hold matched the table: RTT 1/1 ms, `live` ≥ 11/s, gap ≤ 114 ms.
- Near the end of the 6-phone hold (about 18:08:45) the host window went into the background, and macOS App Nap throttled the host's 50 ms game loop. Three seated phones dropped to `live` 5–6/s at once, with 294 ms gaps.
- In the 8-phone hold that followed, the host's State rate fell to about 3.5 Hz, then about 2 Hz (`fanout: 4 peers with rr_live, 15/s sent` → `9/s sent`). The host process dropped to 7 % CPU.
  - Phones saw `live` 0–6/s, gaps up to 2.8 s and RTT medians up to 1332 ms.
  - While two more simulators booted (Mac load average above 400), the host closed streams for silence: `Fan5 silent for 3 s, closing its streams`, and `rr_live` from the four seated bots `silent for 5 s`.
- Bringing the host window to the front restored 10 Hz at once (`38/s sent` for 4 peers). An 8-phone hold with the host in front was clean (RTT 1/2 ms, `live` ≥ 11/s, gap ≤ 155 ms).
- For run 2 (the table) the host was launched with App Nap off instead, and nothing was closed for silence.

Anyone measuring with a Mac host must keep it from napping. The booth host is the iPad, which doesn't nap in the foreground, so this is a test-setup issue, not a game finding.
