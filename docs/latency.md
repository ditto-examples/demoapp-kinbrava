# Stream latency (Phase 3)

Round trip = Ping on `rr_ctrl` (reliable) → Pong back, measured by the sender with a monotonic clock. Every device writes one CSV row per round trip (`StreamHub` → `RttLog`); `tools/latency/summarize.py` turns the CSVs into the tables below (see the script header for how to pull files off each device).

"Connections" is what Ditto presence reports as direct links between the two devices at that moment. NGN picks the route itself and doesn't tell us which of those links carried the packet.

## Run 1: baseline, one desk, Wi-Fi on (2026-11-17)

Mac host (MacBook Pro, macOS 27.2) + iPhone 14 player + Pixel 10a player, all within 1 m, same Wi-Fi network, Bluetooth on. Ditto 5.2.0, small-peers mode (see SF-011). Players sent Aim at 15 Hz (`RR_AUTOAIM`); the host received 14–16 Aim/s from each.

| Player | Connections to host | Samples | Median ms | p95 ms | Max ms |
| --- | --- | --- | --- | --- | --- |
| iPhone 14 | Wi-Fi LAN + Bluetooth + Wi-Fi P2P (AWDL) | 101 | 9 | 129 | 238 |
| Pixel 10a | Wi-Fi LAN + Bluetooth | 168 | 42 | 327 | 881 |

Mac player ↔ Mac host on the same machine: median 1 ms.

Notes:
- The Pixel's RTT swings (15–440 ms between consecutive pings). Likely Bluetooth carrying part of the traffic, or Android Wi-Fi power save; next runs should separate them (Wi-Fi off, Bluetooth off).
- Killing the Pixel app didn't close its streams on the host; the 3 s silence rule did (`Pixel 10a silent for 3 s, closing its streams`), and the relaunched app reconnected and got Aim flowing again within a few seconds.

## Run 2: iPad host, one desk, Wi-Fi on (2026-11-17 13:51–13:54)

iPad Pro 11" (M4) host + iPhone 14 + Pixel 10a, within 1 m, same Wi-Fi network, Bluetooth on. Both directions are measured (each side pings the other). Rows with fewer than 10 samples left out.

| Measured by | Peer | Connections | Samples | Median ms | p95 ms | Max ms |
| --- | --- | --- | --- | --- | --- | --- |
| iPad (host) | iPhone 14 | Wi-Fi LAN + Bluetooth + AWDL | 169 | 10 | 219 | 275 |
| iPhone 14 | iPad | Wi-Fi LAN + Bluetooth + AWDL | 171 | 17 | 226 | 289 |
| iPad (host) | Pixel 10a | Wi-Fi LAN + Bluetooth | 162 | 252 | 1032 | 1913 |
| Pixel 10a | iPad | Wi-Fi LAN + Bluetooth | 167 | 208 | 904 | 1902 |

## Run 3: iPad host, one desk, Bluetooth only (2026-11-17 13:54–13:57)

Same devices and places. Ditto's Wi-Fi transports turned off in the app on all three (`RR_TRANSPORTS=ble` / `--es transports ble`: LAN, AWDL and Wi-Fi Aware disabled through `updateTransportConfig`); the phones' Wi-Fi radios stayed on (adb to the Pixel runs over Wi-Fi). Presence showed only Bluetooth links.

| Measured by | Peer | Connections | Samples | Median ms | p95 ms | Max ms |
| --- | --- | --- | --- | --- | --- | --- |
| iPad (host) | iPhone 14 | Bluetooth | 177 | 58 | 103 | 196 |
| iPhone 14 | iPad | Bluetooth | 178 | 57 | 104 | 286 |
| iPad (host) | Pixel 10a | Bluetooth | 169 | 101 | 162 | 279 |
| Pixel 10a | iPad | Bluetooth | 174 | 111 | 180 | 243 |

Aim arrived at 15/s from both phones in both runs.

## Run 6: iPad host + Pixel only, Wi-Fi on (2026-11-17 14:44–14:49)

Two devices, same desk, to explain the Pixel numbers in Run 2. iPad on all transports both times; the Pixel's Ditto transports set in the app (`--es transports …`). About 2 minutes each.

| Pixel transports | Measured by | Connections | Samples | Median ms | p95 ms | Max ms |
| --- | --- | --- | --- | --- | --- | --- |
| a: all (LAN + Bluetooth + Wi-Fi Aware) | Pixel | Wi-Fi LAN + Bluetooth | 134 | 56 | 155 | 1042 |
| a: all | iPad | Wi-Fi LAN + Bluetooth | 130 | 73 | 246 | 894 |
| b: Wi-Fi LAN only | Pixel | Wi-Fi LAN | 136 | 17 | 85 | 105 |
| b: Wi-Fi LAN only | iPad | Wi-Fi LAN | 133 | 19 | 93 | 101 |

## Run 7: Arena duel, direct vs multi-hop (2026-11-17 16:14–16:19)

iPhone 14 vs Pixel 10a, 1v1 Arena, no host, both auto-playing. ArenaState at ~10 Hz each way.

| Path | Measured by | Connections | Samples | Median ms | p95 ms | Max ms |
| --- | --- | --- | --- | --- | --- | --- |
| a: direct, all transports | iPhone | Wi-Fi LAN + Bluetooth | 99 | 19 | 161 | 487 |
| a: direct, all transports | Pixel | Wi-Fi LAN + Bluetooth | 101 | 35 | 164 | 362 |
| b: multi-hop via iPad | iPhone | none (routed) | 122 | 87 | 153 | 199 |
| b: multi-hop via iPad | Pixel | none (routed) | 125 | 100 | 168 | 193 |

Run b: iPhone on Bluetooth only, Pixel on Wi-Fi LAN only (Ditto transports set in the app), iPad running the host app with all transports between them. The phones share no transport, so presence shows no direct link and every stream message (and the `arenaMatches` lobby document) goes through the iPad. The hop adds ~60–70 ms at the median; the tail is no worse than the direct mixed-transport path.

## What the runs say

- **Apple ↔ Apple is fast with Wi-Fi** (median ~10 ms) and fine on Bluetooth alone (~58 ms, p95 ~100 ms).
- **Bluetooth only works across iOS and Android** with no Wi-Fi or server: Pixel ↔ iPad median ~105 ms, p95 ~170 ms.
- **For the Pixel, Bluetooth running next to Wi-Fi is what hurts.** Wi-Fi LAN only: median 18 ms, p95 ~90 ms (the best Pixel numbers of any run). Wi-Fi + Bluetooth: median 56–73 ms, p95 155–246 ms, spikes to ~1 s. Wi-Fi + Bluetooth with the iPhone also on the iPad (Run 2): median ~230 ms, p95 ~1 s. So when both links exist, some stream traffic still goes over Bluetooth, and it gets worse as more phones share the host's Bluetooth. (Not proven: Ditto doesn't report the route per packet. Phase 0 also saw Bluetooth connections to the host restart 12–17 times in 90 s, which fits.)
- Options for Phase 4, to decide with real play: (1) players turn Bluetooth off while a Wi-Fi LAN path to the host exists and back on if it drops; (2) ask Ditto whether NGN can prefer LAN for streams; (3) accept it. Option 1 loses the automatic fallback, so it needs the reconnect path tested.

## Still to run (needs people and space)

| Run | Setup | Status |
| --- | --- | --- |
| 4 | Across a large room (10–20 m), Wi-Fi on | ⏳ |
| 5 | Across a large room, Bluetooth only | ⏳ |

**Decision point (combo window 1.0 s, catch windows 1.5 s / 1.0 s):** keep them. Combos are judged by host arrival order, so what matters is the spread of one-way delay between two players. On Wi-Fi LAN, or Bluetooth only, every p95 RTT is ≤ 230 ms, well inside 1.0 s. The bad case is Android with Wi-Fi + Bluetooth mixed next to several phones (p95 ~1 s); deal with that through the transport choice above, not by widening the windows.
