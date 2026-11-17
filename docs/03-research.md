# 03 — Research Notes

What we looked into while shaping the concept, what we concluded, and where it came from. Items marked **verify** were from general knowledge, not a source checked during this work.

## Ditto Data Streams (SDK 5.2+, public preview)

Source: https://docs.ditto.live/sdk/latest/sync/data-streams

- **What it is:** a two-way, low-latency connection carrying raw bytes between Ditto peers. Swift (iOS, macOS) and Kotlin (Android) only.
- **Model:** a peer **binds** a topic (gets an acceptor); another peer **connects** to that topic using the binder's peer key from presence. The callback hands you a candidate you open into a stream.
- **Topic names:** `^[a-zA-Z0-9_ ]{1,15}$`.
- **Opt-in:** import the preview API and set `ngn_data_streams_enabled` when Ditto opens (read once).
- **Ephemeral:** streams never write to the store; Ditto doesn't interpret the bytes, so the app defines the format (→ protobuf).
- **Reliable mode:** in order or the connection fails; higher latency; large payloads, optional LZ4.
- **Unreliable mode:** may lose, reorder or duplicate; lowest latency; about one packet (~1 KB) per send.
- **No once-only delivery** in either mode → every message needs an id or seq for dedupe.
- **Send status `sent`** only means the bytes left; the receiver must reply to confirm processing.
- **Multi-hop:** if A reaches C only through B, Ditto routes through B; relays store nothing and need no app code.
- **Limitations that shaped the design:**
  - No automatic reconnect → our backoff + slot hold.
  - One stream per (connecting peer, binding peer, topic); reliability must match → Arena "smaller key connects" rule.
  - Binding peer should not send first → connecting peer sends Hello first.
  - Presence isn't proof the topic is bound → retry with backoff.
  - Receive callback runs on the driver thread → queue and return.
  - Swift needs strong references to streams.
  - Closing an acceptor doesn't close open streams.
  - Timeouts are ambiguous → idempotent retries.
  - Dead peers detected slowly → our own 3 s liveness timeout.
  - Don't connect from presence callbacks.
- **Use-case fit (from the docs):** sensor readings, telemetry, live cursor/position updates, audio frames; reliable for control/RPC; unreliable for loss-tolerant frames; documents when data must persist, be queried or converge. Rune Raid maps directly: aim/hover/state = live position updates; casts/results = RPC; runs/matches = documents.

## Concepts considered and dropped

| Idea | Why dropped |
| --- | --- |
| Battle Tetris party game | Tetris trade dress is actively enforced (Tetris Holding v. Xio, 2012 — **verify**); App Store risk |
| Audio "hum it" game | Players in Bluetooth range can already hear each other; weak reason for streams |
| Apple TV as shared screen | Ditto SDK no longer supports tvOS → iPad/Mac host instead |
| Turn-based dungeon crawler | Turn state belongs in documents; streams wouldn't be the star |
| Free-for-all Arena | Simplified to 1v1 and 2v2 |
| Jackbox-style quiz | Viable fallback (buzzer race, private answers, live doodles), but less memorable than the raid |

## Android animation and effects options

There is no lightweight SpriteKit equivalent that drops cleanly into a Compose app.

| Option | Verdict | Notes |
| --- | --- | --- |
| Compose + AGSL shaders + Canvas particles + Konfetti | **Chosen** | Native, light, AI tools write it well; AGSL needs Android 13+ |
| libGDX in a fragment | Fallback for the monster strip only | Closest to SpriteKit, has a particle editor, but embedding in Compose has known lifecycle bugs (e.g. app killed on pause: https://github.com/libgdx/libgdx/issues/7342) and adding it to an existing project is painful |
| KorGE | Not recommended | Generates its own Android project (https://docs.korge.org/targets/android); latest official release 6.0.0, 7.0 in snapshot (https://github.com/korlibs/korge) |
| Godot Android library | Not recommended | Embeddable via GodotFragment, but one engine instance per process and orientation-change crashes (https://docs.godotengine.org/en/4.5/tutorials/platform/android/android_library.html) |
| Lottie / Rive | Optional for results screens | Requires authored animations; AI can't easily make them |

Pixel art narrows the iOS/Android gap: crisp sprites and simple frame animations look the same in Compose and SpriteKit.

## AI pixel-art tools

General image models produce "pixel-art style" images with uneven grids and too many colors. Use pixel-art-specific tools.

| Tool | Strength | Source |
| --- | --- | --- |
| Retro Diffusion (RD Plus / RD Animation / RD Tile) | Grid-aligned, limited palette, palette input, background removal; MCP server so an AI coding assistant can generate and repair pixel art | https://replicate.com/retro-diffusion/rd-plus · https://mcpservers.org/vi/servers/retro-diffusion/retro-diffusion-mcp |
| PixelLab | Best for animated characters (skeleton-based poses and rotations); browser, Aseprite plugin, MCP, API | https://www.pixellab.ai/llms-full.txt · https://app.cinevva.com/guides/ai-pixel-art-generators |
| Aseprite | Cleanup, frame alignment, palette locking | — |

Confirm commercial-use terms for whichever generator is used.

## Message format: Protocol Buffers

- One `.proto` → generated Swift (swift-protobuf) and Kotlin (protobuf javalite or Wire): no hand-written byte offsets in two languages.
- Field numbering lets older store builds keep working at a booth with mixed versions.
- proto3 can't distinguish 0 from unset → every enum starts at `UNSPECIFIED = 0`; use `optional` where unset matters.
- Encoding isn't guaranteed byte-identical across languages → fixture tests compare decoded values.
- Documents stay plain Ditto fields (not protobuf blobs) so DQL can filter and sort.

## App Store and booth notes

- User-generated content (free-text names) would need filtering/reporting under App Store Review Guideline 1.2 (**verify**) → generated names only.
- Prize contests: post short official rules; check with marketing/legal. Not legal advice.
