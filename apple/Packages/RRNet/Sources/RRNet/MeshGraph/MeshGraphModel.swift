import CoreGraphics
import DittoSwift
import Foundation

// The mesh graph: a port of Ditto Edge Studio's presence viewer
// (SwiftUI/EdgeStudio/Components/PresenceViewer), always showing the full mesh, with peers drawn
// as heroes (portrait + name) once they're in a lobby or a game.
// Presence API use follows the swift-sdk skill, references/presence.md.

// MARK: - Snapshots

/// Transport of one presence connection (Edge Studio `DittoConnectionType` + its synthetic cloud link).
enum MeshLinkType: String, Sendable, CaseIterable {
    case bluetooth, lan, p2pWiFi, webSocket, multicast, cloud, other

    init(_ type: DittoConnectionType) {
        switch type {
        case .bluetooth: self = .bluetooth
        case .accessPoint: self = .lan
        case .p2pWiFi: self = .p2pWiFi
        case .webSocket: self = .webSocket
        case .multicast: self = .multicast
        @unknown default: self = .other
        }
    }
}

struct MeshConnection: Sendable, Equatable {
    let type: MeshLinkType
    let peer1: String
    let peer2: String
}

/// A presence peer copied out of the SDK callback (plain values, so it can cross to the main actor).
struct MeshPeer: Sendable, Equatable {
    let key: String
    let deviceName: String
    let connections: [MeshConnection]
    let isConnectedToServer: Bool
    let os: String?
    let sdkVersion: String?
    let isCompatible: Bool?
    let metadataJSON: String?
    let metadataKeyCount: Int
    let identityJSON: String?
    let identityKeyCount: Int

    // Rune Raid metadata (DittoBootstrap.applyPlayerMetadata).
    let heroName: String?
    let classID: String?
    let portraitID: Int?
    let code: String?
    let place: PresencePlace?
    let isHost: Bool
    let table: String?

    /// Draw the hero (portrait + name) only once the player is in a lobby or a game.
    var showsHero: Bool { !isHost && heroName != nil && (place ?? .menu) != .menu }

    /// The name everything else uses: hero name in a game, else "#CODE", else the device name.
    func displayName(isLocal: Bool) -> String {
        if isHost { return "HOST · \(table ?? code ?? "?")" }
        if showsHero, let heroName { return heroName }
        if let code { return isLocal ? "ME · #\(code)" : "#\(code)" }
        if isLocal { return "ME" }
        return deviceName.isEmpty ? String(key.prefix(8)) : deviceName
    }

    init(key: String, deviceName: String, connections: [MeshConnection], isConnectedToServer: Bool = false,
         metadata: [String: Any?] = [:]) {
        self.key = key; self.deviceName = deviceName; self.connections = connections
        self.isConnectedToServer = isConnectedToServer
        os = nil; sdkVersion = nil; isCompatible = nil
        (metadataJSON, metadataKeyCount) = Self.encode(metadata)
        identityJSON = nil; identityKeyCount = 0
        (heroName, classID, portraitID, code, place, isHost, table) = Self.parse(metadata)
    }

    init(_ peer: DittoPeer) {
        key = peer.peerKey
        deviceName = peer.deviceName
        connections = peer.connections.map { MeshConnection(type: MeshLinkType($0.type), peer1: $0.peer1, peer2: $0.peer2) }
        isConnectedToServer = peer.isConnectedToDittoServer
        os = Self.osName(peer.os)
        sdkVersion = peer.dittoSDKVersion?.isEmpty == false ? peer.dittoSDKVersion : nil
        isCompatible = peer.isCompatible
        (metadataJSON, metadataKeyCount) = Self.encode(peer.peerMetadata)
        (identityJSON, identityKeyCount) = Self.encode(peer.identityServiceMetadata)
        (heroName, classID, portraitID, code, place, isHost, table) = Self.parse(peer.peerMetadata)
    }

    private static func parse(_ m: [String: Any?]) -> (String?, String?, Int?, String?, PresencePlace?, Bool, String?) {
        func string(_ k: String) -> String? { ((m[k] ?? nil) as? String).flatMap { $0.isEmpty ? nil : $0 } }
        // NSNumber, not `as? Int`: CBOR picks integer widths by value (swift-sdk skill, anti-patterns).
        let portrait = ((m["portrait"] ?? nil) as? NSNumber)?.intValue
        return (string("name"), string("class"), portrait, string("code"), string("at").flatMap(PresencePlace.init),
                string("role") == "host", string("table"))
    }

    private static func encode(_ metadata: [String: Any?]) -> (String?, Int) {
        let filtered = metadata.compactMapValues { $0 }
        guard !filtered.isEmpty, JSONSerialization.isValidJSONObject(filtered),
              let data = try? JSONSerialization.data(withJSONObject: filtered, options: [.prettyPrinted, .sortedKeys]),
              let json = String(data: data, encoding: .utf8) else { return (nil, 0) }
        return (json, filtered.count)
    }

    private static func osName(_ os: DittoPeerOS?) -> String? {
        // `@unknown default` is required (swift-sdk skill, presence.md "DittoPeerOS and exhaustive switches").
        switch os {
        case .iOS: return "iOS"
        case .macOS: return "macOS"
        case .android: return "Android"
        case .linux: return "Linux"
        case .windows: return "Windows"
        case .generic: return "Generic"
        case .tvOS: return "tvOS"
        case .unknown(let name): return name
        case .none: return nil
        @unknown default: return "Unknown"
        }
    }
}

// MARK: - Edges

/// One deduplicated edge (Edge Studio `PresenceEdge`).
struct MeshEdge: Equatable {
    let connectionID: String
    let pairKey: String
    let from: String
    let to: String
    let type: MeshLinkType
}

/// Edge Studio `PresenceEdgeAggregator`, full-mesh only (this app has no "direct only" mode).
enum MeshEdges {
    /// Edges from the local peer AND every remote peer, deduplicated by (sorted pair, type).
    /// The local peer's own list matters: some transports (multicast) are only advertised by one side.
    static func aggregate(local: MeshPeer, remotes: [MeshPeer]) -> [MeshEdge] {
        var seen: Set<String> = []
        var edges: [MeshEdge] = []
        for peer in [local] + remotes {
            for c in peer.connections where !c.peer1.isEmpty && !c.peer2.isEmpty {
                let pairKey = [c.peer1, c.peer2].sorted().joined(separator: "_")
                let id = "\(pairKey)_\(c.type.rawValue)"
                guard seen.insert(id).inserted else { continue }
                edges.append(MeshEdge(connectionID: id, pairKey: pairKey, from: c.peer1, to: c.peer2, type: c.type))
            }
        }
        return edges
    }

    /// Every peer in at least one edge: orphans (discovered, no session yet) aren't drawn.
    static func visibleKeys(local: MeshPeer, remotes: [MeshPeer]) -> Set<String> {
        aggregate(local: local, remotes: remotes).reduce(into: Set<String>()) { $0.insert($1.from); $0.insert($1.to) }
    }

    /// Remote peers this device has a direct connection to (the detail card's sync section).
    static func directKeys(local: MeshPeer, remotes: [MeshPeer]) -> Set<String> {
        var keys: Set<String> = []
        for e in aggregate(local: local, remotes: remotes) where e.from == local.key || e.to == local.key {
            keys.insert(e.from == local.key ? e.to : e.from)
        }
        return keys
    }
}

/// Edge Studio `PresenceFocusPlanner`.
enum MeshFocusPlanner {
    static func neighbourKeys(of key: String, edges: [MeshEdge]) -> [String] {
        var n: Set<String> = []
        for e in edges {
            if e.from == key, e.to != key { n.insert(e.to) }
            if e.to == key, e.from != key { n.insert(e.from) }
        }
        return n.sorted()
    }

    /// Camera scale that fits a layout (SKCamera: larger scale = zoomed out).
    static func fitScale(layoutRadius: CGFloat, maxNodeWidth: CGFloat, viewSize: CGSize, padding: CGFloat) -> CGFloat {
        guard layoutRadius > 0, viewSize.width > 0, viewSize.height > 0 else { return 1 }
        let extent = layoutRadius * 2 + maxNodeWidth + padding * 2
        return max(extent / viewSize.width, extent / viewSize.height)
    }

    /// Zoom in to at least 1.25×, never past the fit, within the [0.5, 4.0] camera range.
    static func focusCameraScale(fitScale: CGFloat, currentScale: CGFloat) -> CGFloat {
        min(4.0, max(0.5, max(fitScale, min(currentScale, 0.8))))
    }

    static let contextPeerAlpha: CGFloat = 0.08
    static let contextLineAlpha: CGFloat = 0.04
}

// MARK: - Search

struct MeshSearchMatch: Identifiable, Equatable, Sendable {
    let key: String
    let name: String
    let detail: String
    let isLocal: Bool
    var id: String { key }
}

/// Edge Studio `PresencePeerSearch`, also matching hero name, device code and device name.
enum MeshSearch {
    static let cloudKey = "ditto-cloud-node"
    static let cloudName = "Ditto Cloud"

    static func candidates(local: MeshPeer?, remotes: [MeshPeer]) -> [MeshSearchMatch] {
        var seen: Set<String> = []
        var result: [MeshSearchMatch] = []
        func add(_ match: MeshSearchMatch) {
            guard !match.key.isEmpty, seen.insert(match.key).inserted else { return }
            result.append(match)
        }
        func detail(_ p: MeshPeer) -> String {
            [p.code.map { "#\($0)" }, p.heroName, p.deviceName].compactMap { $0 }.joined(separator: " ")
        }
        for p in remotes { add(MeshSearchMatch(key: p.key, name: p.displayName(isLocal: false), detail: detail(p), isLocal: false)) }
        if local?.isConnectedToServer == true { add(MeshSearchMatch(key: cloudKey, name: cloudName, detail: "", isLocal: false)) }
        if let local { add(MeshSearchMatch(key: local.key, name: local.displayName(isLocal: true), detail: detail(local), isLocal: true)) }
        return result
    }

    static func matches(in candidates: [MeshSearchMatch], query: String) -> [MeshSearchMatch] {
        var needle = query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !needle.isEmpty else { return [] }
        if needle.hasPrefix("#") && needle.count > 1 { needle.removeFirst() }
        return candidates.filter {
            $0.name.lowercased().contains(needle) || $0.detail.lowercased().contains(needle) || $0.key.lowercased().contains(needle)
        }
    }

    static func isActive(_ query: String) -> Bool { !query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }

    static func truncatedKey(_ key: String) -> String { key.count > 24 ? "\(key.prefix(24))…" : key }
}

// MARK: - Detail card

/// Per-peer sync row from `system:data_sync_info` (only exists for directly connected peers).
struct MeshSyncStatus: Sendable, Equatable {
    let syncedUpToLocalCommitID: Int?
    let lastUpdateReceivedTime: TimeInterval?
    let sessionStatus: String?

    /// Every row of `system:data_sync_info`, keyed by peer key (empty on error).
    // SKILL-FINDING SF-013: swift-sdk skill has nothing on system:data_sync_info
    @MainActor
    static func fetchAll(ditto: Ditto) async -> [String: MeshSyncStatus] {
        var lookup: [String: MeshSyncStatus] = [:]
        do {
            let result = try await ditto.store.execute(query: "SELECT * FROM system:data_sync_info")
            for item in result.items {
                let value = item.value
                guard let key = (value["_id"] ?? nil) as? String else { continue }
                let raw = value["documents"] ?? nil
                let docs: [String: Any?] = (raw as? [String: Any?]) ?? ((raw as? [String: Any])?.mapValues { Optional($0) } ?? [:])
                // NSNumber, not `as? Int` (CBOR integer widths; swift-sdk skill anti-patterns).
                lookup[key] = MeshSyncStatus(
                    syncedUpToLocalCommitID: ((docs["synced_up_to_local_commit_id"] ?? nil) as? NSNumber)?.intValue,
                    lastUpdateReceivedTime: ((docs["last_update_received_time"] ?? nil) as? NSNumber)?.doubleValue,
                    sessionStatus: (docs["sync_session_status"] ?? nil) as? String
                )
                item.dematerialize()
            }
        } catch {
            AppLog.log("system:data_sync_info unavailable: \(error)", level: .warning)
        }
        return lookup
    }

    /// "Just now", "3 min ago", … or a date (Edge Studio `formattedLastUpdate`).
    var lastUpdateText: String? {
        guard var t = lastUpdateReceivedTime, t > 0 else { return nil }
        if t > 100_000_000_000 { t /= 1000 } // milliseconds (Edge Studio) or seconds (docs example)
        let elapsed = Date().timeIntervalSince(Date(timeIntervalSince1970: t))
        switch elapsed {
        case ..<0: return Date(timeIntervalSince1970: t).formatted(date: .abbreviated, time: .shortened)
        case ..<60: return "Just now"
        case ..<3600: return "\(Int(elapsed / 60)) min ago"
        case ..<86400: return "\(Int(elapsed / 3600)) hr ago"
        default: return Date(timeIntervalSince1970: t).formatted(date: .abbreviated, time: .shortened)
        }
    }
}

/// Edge Studio `PresencePeerDetail`.
struct MeshPeerDetail: Equatable {
    let peer: MeshPeer
    let isLocal: Bool
    let isCloud: Bool
    let isDirectlyConnected: Bool
    let sync: MeshSyncStatus?

    var title: String { isCloud ? MeshSearch.cloudName : peer.displayName(isLocal: isLocal) }
}

// MARK: - Layout

/// BFS ring layout: Edge Studio `NetworkLayoutEngine`, ported as-is (kept in lockstep with
/// its VS Code / Android twins so the graph reads the same everywhere).
final class MeshLayoutEngine {
    struct LayoutResult {
        let positions: [String: CGPoint]
        let ringAssignments: [Int: [String]]
        let ringRadii: [Int: CGFloat]
    }

    struct ConnectionInfo {
        let fromPeer: String
        let toPeer: String
    }

    // Edge Studio's pills are ~22 pt tall; our hero nodes are bigger, so the rings start wider.
    private let baseRadius: CGFloat = 150
    private let radiusIncrement: CGFloat = 120
    private let peerDiameter: CGFloat = 80
    private let peerSpacing: CGFloat = 24
    private let expandedNodeFootprint: CGFloat = 130
    private let maxVisualRings = 32

    func calculateLayout(localPeerKey: String, allPeers: [String], connections: [ConnectionInfo],
                         radiusScale: CGFloat = 1, peerFootprints: [String: CGFloat]? = nil) -> LayoutResult {
        let graph = buildAdjacencyGraph(connections)
        var (bfsRings, parentMap) = performBFS(localPeer: localPeerKey, graph: graph, allPeers: allPeers)
        let expanded = radiusScale > 1
        if expanded, let ring1 = bfsRings[1], ring1.count > 1 {
            bfsRings[1] = sortRing1Peers(ring1, graph: graph)
        }
        let rings = expanded ? packBfsRings(bfsRings, radiusScale: radiusScale, footprints: peerFootprints) : bfsRings
        let radii = calculateRingRadii(rings, radiusScale: radiusScale, footprints: peerFootprints)
        let positions = calculatePositions(rings, radii: radii, localPeer: localPeerKey, parentMap: parentMap,
                                           graph: graph, expanded: expanded)
        return LayoutResult(positions: positions, ringAssignments: rings, ringRadii: radii)
    }

    private func buildAdjacencyGraph(_ connections: [ConnectionInfo]) -> [String: Set<String>] {
        var graph: [String: Set<String>] = [:]
        for c in connections {
            graph[c.fromPeer, default: []].insert(c.toPeer)
            graph[c.toPeer, default: []].insert(c.fromPeer)
        }
        return graph
    }

    private func performBFS(localPeer: String, graph: [String: Set<String>], allPeers: [String]) -> ([Int: [String]], [String: String]) {
        var rings: [Int: [String]] = [0: [localPeer]]
        var parent: [String: String] = [:]
        var visited: Set<String> = [localPeer]
        var queue: [(String, Int)] = [(localPeer, 0)]
        while !queue.isEmpty {
            let (current, ring) = queue.removeFirst()
            guard let neighbours = graph[current] else { continue }
            for n in neighbours.sorted() where !visited.contains(n) {
                visited.insert(n)
                parent[n] = current
                rings[ring + 1, default: []].append(n)
                queue.append((n, ring + 1))
            }
        }
        let disconnected = Set(allPeers).subtracting(visited)
        if !disconnected.isEmpty {
            rings[(rings.keys.max() ?? 0) + 1] = disconnected.sorted()
        }
        return (rings, parent)
    }

    /// Flatten BFS layers in hop order and spread them over balanced visual rings.
    private func packBfsRings(_ bfsRings: [Int: [String]], radiusScale: CGFloat, footprints: [String: CGFloat]?) -> [Int: [String]] {
        var packed: [Int: [String]] = [0: bfsRings[0] ?? []]
        let ordered = bfsRings.keys.filter { $0 > 0 }.sorted().flatMap { bfsRings[$0] ?? [] }
        guard !ordered.isEmpty else { return packed }
        let capacities = ringCapacities(ordered, radiusScale: radiusScale, footprints: footprints)
        let counts = distribute(total: ordered.count, capacities: capacities)
        var offset = 0
        for (i, count) in counts.enumerated() where count > 0 {
            packed[i + 1] = Array(ordered[offset..<(offset + count)])
            offset += count
        }
        return packed
    }

    private func ringCapacities(_ peers: [String], radiusScale: CGFloat, footprints: [String: CGFloat]?) -> [Int] {
        var capacities: [Int] = []
        var seated = 0
        var ring = 1
        while seated < peers.count, ring <= maxVisualRings {
            let c = peersPerRing(ring, radiusScale: radiusScale, peers: peers, footprints: footprints)
            capacities.append(c)
            seated += c
            ring += 1
        }
        if seated < peers.count, !capacities.isEmpty { capacities[capacities.count - 1] += peers.count - seated }
        return capacities
    }

    /// Largest-remainder split of `total` in proportion to `capacities`.
    private func distribute(total: Int, capacities: [Int]) -> [Int] {
        var counts = [Int](repeating: 0, count: capacities.count)
        let sum = capacities.reduce(0, +)
        guard sum > 0, total > 0 else { return counts }
        let exact = capacities.map { CGFloat(total) * CGFloat($0) / CGFloat(sum) }
        for i in counts.indices { counts[i] = Int(exact[i].rounded(.down)) }
        let byRemainder = exact.indices.sorted {
            let l = exact[$0] - exact[$0].rounded(.down), r = exact[$1] - exact[$1].rounded(.down)
            return l == r ? $0 < $1 : l > r
        }
        var remaining = total - counts.reduce(0, +)
        var progressed = true
        while remaining > 0, progressed {
            progressed = false
            for i in byRemainder where remaining > 0 && counts[i] < capacities[i] {
                counts[i] += 1; remaining -= 1; progressed = true
            }
        }
        return counts
    }

    private func peersPerRing(_ ring: Int, radiusScale: CGFloat, peers: [String], footprints: [String: CGFloat]?) -> Int {
        let radius = (baseRadius + CGFloat(ring - 1) * radiusIncrement) * radiusScale
        let widest = peers.reduce(CGFloat(0)) { max($0, footprints?[$1] ?? 0) }
        let footprint = max(expandedNodeFootprint, widest + peerSpacing)
        var capacity = max(1, Int((2 * .pi * radius) / footprint))
        while capacity > 1, 2 * radius * sin(.pi / CGFloat(capacity)) < footprint { capacity -= 1 }
        return capacity
    }

    /// Ring radii, grown (arc and chord floors) when a ring is crowded.
    private func calculateRingRadii(_ rings: [Int: [String]], radiusScale: CGFloat, footprints: [String: CGFloat]?) -> [Int: CGFloat] {
        var radii: [Int: CGFloat] = [0: 0]
        for ring in rings.keys.sorted() where ring > 0 {
            let peers = rings[ring] ?? []
            let base = (baseRadius + CGFloat(ring - 1) * radiusIncrement) * radiusScale
            let circumference = peers.reduce(CGFloat(0)) { $0 + max(peerDiameter, footprints?[$1] ?? 0) + peerSpacing }
            var minimum = circumference / (2 * .pi)
            if peers.count > 1 {
                let widest = peers.reduce(CGFloat(0)) { max($0, max(peerDiameter, footprints?[$1] ?? 0)) } + peerSpacing
                minimum = max(minimum, widest / (2 * sin(.pi / CGFloat(peers.count))))
            }
            radii[ring] = max(base, minimum)
        }
        return radii
    }

    private func calculatePositions(_ rings: [Int: [String]], radii: [Int: CGFloat], localPeer: String,
                                    parentMap: [String: String], graph: [String: Set<String>], expanded: Bool) -> [String: CGPoint] {
        var positions: [String: CGPoint] = [localPeer: .zero]
        for ring in rings.keys.sorted() where ring > 0 {
            guard let peers = rings[ring], let radius = radii[ring], !peers.isEmpty else { continue }
            if expanded || ring == 1 {
                let ordered = ring == 1 ? sortRing1Peers(peers, graph: graph) : peers
                let angles = optimalAngles(ordered.count, ringIndex: ring)
                for (i, key) in ordered.enumerated() {
                    positions[key] = CGPoint(x: radius * cos(angles[i]), y: radius * sin(angles[i]))
                }
                continue
            }
            // Compact ring 2+ (used by focus mode): children sit behind their BFS parent.
            var byParent: [String: [String]] = [:]
            for key in peers { byParent[parentMap[key] ?? localPeer, default: []].append(key) }
            let parentAngles = byParent.keys.compactMap { k -> CGFloat? in positions[k].map { atan2($0.y, $0.x) } }.sorted()
            for (parentKey, children) in byParent.sorted(by: { $0.key < $1.key }) {
                let p = positions[parentKey] ?? .zero
                let angle = atan2(p.y, p.x)
                var halfGap: CGFloat = .pi / 3
                if parentAngles.count > 1, let idx = parentAngles.firstIndex(of: angle) {
                    let prev = parentAngles[(idx + parentAngles.count - 1) % parentAngles.count]
                    let next = parentAngles[(idx + 1) % parentAngles.count]
                    var left = angle - prev, right = next - angle
                    if left < 0 { left += 2 * .pi }
                    if right < 0 { right += 2 * .pi }
                    halfGap = min(min(left, right) * 0.8, .pi / 3)
                }
                let spread: CGFloat = children.count > 1 ? max(halfGap * 2 / CGFloat(children.count - 1), .pi / 12) : 0
                let start = angle - spread * CGFloat(children.count - 1) / 2
                for (i, child) in children.enumerated() {
                    let a = start + spread * CGFloat(i)
                    positions[child] = CGPoint(x: radius * cos(a), y: radius * sin(a))
                }
            }
        }
        return positions
    }

    /// Greedy double-ended path so ring-1 peers connected to each other sit side by side.
    private func sortRing1Peers(_ peers: [String], graph: [String: Set<String>]) -> [String] {
        guard peers.count > 2 else { return peers }
        let set = Set(peers)
        var degree: [String: Int] = [:]
        for p in peers { degree[p] = (graph[p] ?? []).filter { set.contains($0) }.count }
        if degree.values.allSatisfy({ $0 == 0 }) { return peers }
        func best(_ candidates: [String]) -> String? {
            candidates.sorted {
                let d0 = degree[$0] ?? 0, d1 = degree[$1] ?? 0
                return d0 != d1 ? d0 > d1 : $0 < $1
            }.first
        }
        var remaining = set
        var path: [String] = []
        let start = best(peers) ?? peers[0]
        path.append(start); remaining.remove(start)
        while !remaining.isEmpty {
            if let tail = path.last, let next = best((graph[tail] ?? []).filter { remaining.contains($0) }) {
                path.append(next); remaining.remove(next); continue
            }
            if let head = path.first, let prev = best((graph[head] ?? []).filter { remaining.contains($0) }) {
                path.insert(prev, at: 0); remaining.remove(prev); continue
            }
            guard let fallback = best(Array(remaining)) else { break }
            path.append(fallback); remaining.remove(fallback)
        }
        return path
    }

    /// Even angles from the top; each ring is staggered by half a step so first peers don't stack.
    private func optimalAngles(_ count: Int, ringIndex: Int) -> [CGFloat] {
        guard count > 0 else { return [] }
        let step = 2 * .pi / CGFloat(count)
        let start = .pi / 2 + step * 0.5 * CGFloat(ringIndex - 1)
        return (0..<count).map { start + step * CGFloat($0) }
    }
}
