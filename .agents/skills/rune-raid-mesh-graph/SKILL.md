---
name: rune-raid-mesh-graph
description: >
  Use when changing Rune Raid's mesh graph (the presence viewer ported from Ditto Edge Studio):
  how peers are drawn (hero portrait vs device-code pill vs host pill), presence peer metadata keys
  (name, class, portrait, code, at, role, table), connection line styles, layout, focus mode, the
  detail card and system:data_sync_info, search, zoom/pan/trackpad gestures, or the graph's entry
  icon on host, player and Android. Keeps the Swift (SpriteKit) and Android (Compose) versions in step.
---

# Mesh graph

Full reference: [docs/guide/08-mesh-graph.md](../../../docs/guide/08-mesh-graph.md). Source port:
Ditto Edge Studio's presence viewer (`~/Developer/ditto-edge-studio`, SwiftUI `Components/PresenceViewer`,
Android `ui/mainstudio/presence`). It always shows the **full mesh** — don't add "direct only" back.

## Files

| | Apple (`apple/Packages/RRNet/Sources/RRNet/`) | Android |
| --- | --- | --- |
| Model, edges, search, layout | `MeshGraph/MeshGraphModel.swift` | `android/net/.../MeshPresence.kt`, `android/core/.../net/PresenceGraphState.kt`, `PresenceGraphLayout.kt` (Edge Studio's BFS rings with the Apple numbers), `PresencePeerSearch.kt` |
| Drawing | `MeshGraph/MeshGraphScene.swift`, `MeshGraphNodes.swift` (SpriteKit) | Cocos: `CocosMeshScreen.kt` (page JSON, `parallelOffset`), `android-cocos/.../cpp/MeshPage.cpp`, `SmoothInk.h` (anti-aliased shapes); `ConnectionStyles.kt` (= Apple `MeshColors`). Keep sizes, strokes and colours equal to the Apple nodes and lines |
| State | `MeshGraph/MeshGraphViewModel.swift` | `presence/PresenceScreen.kt` |
| Chrome | `MeshGraph/MeshGraphView.swift` | `presence/PresenceUi.kt`, `PeerDetailCard.kt` |
| Entry | `MeshGraphButton` in `PlayerView.header` and the host's main view (`HostMainView`) | `PresenceButton` in `NetworkSheet.kt`, wired in `MainActivity.kt` |
| Metadata | `DittoBootstrap.setPlayer/setPlace/setHost`, `Characters.swift` (`PlayerMetadata`, `PresencePlace`, `DeviceCode`) | `DittoService.setPlayer/setPlace/deviceCode`, `Characters.kt` (`PlayerMetadata`, `Place`) |

## The metadata contract (cross-platform — change both sides)

- Player: `{name, class, portrait, code, at}`; `at` ∈ `menu | lobby | raid | arena`. Before any hero exists: `{code, at}`.
- Host: `{role: "host", code, table}`.
- Hero look only when `at != menu` and `name` is present; otherwise a pill `#CODE` (`ME · #CODE` locally); host = gold `HOST · TABLE`.
- `code`: 4 chars from `ABCDEFGHJKMNPQRSTUVWXYZ23456789`, persisted (`deviceCode`), shown on the intro screen.
- Keep metadata small; it travels with every presence update. `name` must stay (hosts read it).
- `setPlace` re-publishes only on change; changes reach connected peers live (SF-012).

## Secret entry (host only)

The search icon (magnifying glass) is a button: it and Return run `submitSearch()`. On the host, `MeshGraphView(onSecretSearch:)` (via `meshGraphCover(…) { table.secretSearch($0) }` in `HostLobbyView`) gets the text first; `adam_fish` (trimmed, any case: `SecretEntry`) in the lobby closes the viewer and makes the next run Ditto Office. Phones pass no handler. Android's presence search is unchanged (no secret there).

The Cocos player uses the same Android core model, radial layout, search and connection styles.
Its snapshot adapter lives in `CocosMeshScreen.kt` and its retained Cocos renderer in `MeshPage.cpp`.
Open it with the Android launch extra `--ez mesh true`. Check the native search font with the
keyboard open and dismissed, and verify that focus and search survive display changes.

## Recipes

**Add a metadata field:** add it to `PlayerMetadata.dictionary` (Swift) and `PlayerMetadata.toMap()` (Kotlin); parse it in `MeshPeer.parse` and the Android snapshot builder; show it in `MeshPeerCard` and `PeerDetailCard`; update this skill and the guide table.

**Change a node's look:** Swift `MeshGraphScene.style(for:isLocal:)` + `MeshNode.build()`; Android `PresenceGraphRenderer`. Node size feeds layout footprints — a size change should mark layout dirty (Swift does this in `updatePeer`).

**Change line styles:** Swift `MeshColors.line/dash`; Android `ConnectionStyles.kt`; keep the legend in sync (`MeshLegend`, `PresenceUi`).

**Test it:** Apple `RR_MESH=1` opens it at launch. Multi-peer recipe: Mac host (`RR_HOST_CODE=MESH RR_MESH=1`), Mac player (`RR_HERO=Freya RR_JOIN_CODE=MESH`), simulators via `SIMCTL_CHILD_RR_*` env, tap with `axe tap -x … -y … --udid …`, screenshot with `xcrun simctl io <udid> screenshot`. See `rune-raid-build-and-test`.

## Pitfalls already hit

- Swift presence callbacks are off-main: copy into `MeshPeer` inside the `@Sendable` callback, then hop to the main actor (swift-sdk skill, presence.md). Draw `ditto.presence.graph` once before observing.
- The graph can open before Ditto starts: `MeshGraphView(ditto:)` takes an autoclosure and waits.
- Android: a second `presence.observe()` collector gets no first graph for seconds (SF-014) — keep the `.onStart { emit(ditto.presence.graph) }` seed.
- `system:data_sync_info` has rows only for direct peers; `last_update_received_time` may be s or ms — accept both. Swift skill doesn't cover it (SF-013). Read numbers as `NSNumber` on Swift.
- macOS trackpad: ignore scroll events with zero delta, scale the camera directly per event (`applyZoom`); animating per event was jerky and once zoomed in on every gesture. `ScrollableSKView` forwards `scrollWheel` and `magnify` to the scene.
- Any user zoom/pan turns auto-fit off (`userMovedCamera`); Reset turns it back on.
