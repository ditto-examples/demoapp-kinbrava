import DittoSwift
import Foundation
import Observation

/// State behind the mesh graph screen (Edge Studio `PresenceViewerSK.ViewModel`).
@MainActor
@Observable
final class MeshGraphViewModel {
    /// SKCamera scale (inverse of magnification): 0.5…4.0 = 200%…25%.
    var zoomLevel: CGFloat = 1
    var zoomPercent: Int { zoomLevel > 0 ? Int((100 / zoomLevel).rounded()) : 100 }

    var focusedPeerKey: String?
    var focusedPeerName: String?
    var detailPeerKey: String?
    var controlsVisible = true
    var backgroundEffectsEnabled = true { didSet { scene?.backgroundEffectsEnabled = backgroundEffectsEnabled } }

    var searchQuery = "" { didSet { if searchQuery != oldValue { pushSearchMatches() } } }
    var searchIsActive: Bool { MeshSearch.isActive(searchQuery) }
    var searchMatches: [MeshSearchMatch] { MeshSearch.matches(in: searchCandidates, query: searchQuery) }
    private var searchCandidates: [MeshSearchMatch] = []

    /// How many peers are drawn (the header counter).
    private(set) var peerCount = 0

    weak var scene: MeshGraphScene?
    private var presenceObserver: DittoObserver?
    private var pushTask: Task<Void, Never>?
    private(set) var local: MeshPeer?
    private(set) var remotes: [MeshPeer] = []
    private var syncByPeer: [String: MeshSyncStatus] = [:]
    private weak var ditto: Ditto?

    // MARK: Presence

    func start(ditto: Ditto?) {
        guard presenceObserver == nil, let ditto else { return }
        self.ditto = ditto
        apply(ditto.presence.graph)
        // Presence delivers on an SDK thread: copy plain values out, then hop (swift-sdk skill, presence.md).
        presenceObserver = ditto.presence.observe { @Sendable [weak self] graph in
            let local = MeshPeer(graph.localPeer)
            let remotes = graph.remotePeers.map(MeshPeer.init)
            Task { @MainActor [weak self] in self?.receive(local: local, remotes: remotes) }
        }
    }

    func stop() {
        presenceObserver?.stop()
        presenceObserver = nil
        pushTask?.cancel()
        pushTask = nil
    }

    private func apply(_ graph: DittoPresenceGraph) {
        receive(local: MeshPeer(graph.localPeer), remotes: graph.remotePeers.map(MeshPeer.init))
    }

    /// Fixed 250 ms window (Edge Studio's presence coalesce): flapping links can't thrash the layout.
    private func receive(local: MeshPeer, remotes: [MeshPeer]) {
        self.local = local
        self.remotes = remotes
        guard pushTask == nil else { return }
        pushTask = Task { @MainActor [weak self] in
            try? await Task.sleep(for: .milliseconds(250))
            guard let self, !Task.isCancelled else { return }
            pushTask = nil
            pushToScene()
            await refreshSyncStatus()
        }
    }

    /// Called when the scene is ready (or rebuilt) to draw the latest graph at once.
    func pushToScene() {
        guard let local else { return }
        let visible = MeshEdges.visibleKeys(local: local, remotes: remotes)
        let shown = remotes.filter { visible.contains($0.key) }
        searchCandidates = MeshSearch.candidates(local: local, remotes: shown)
        peerCount = shown.count + 1
        guard let scene else { return }
        scene.updatePresenceGraph(local: local, remotes: shown)
        pushSearchMatches()
    }

    // MARK: Search

    private func pushSearchMatches() {
        scene?.setSearchMatches(searchIsActive ? Set(searchMatches.map(\.key)) : nil)
    }

    func focusSearchResult(_ key: String) {
        guard key != local?.key else {
            toggleDetail(for: key)
            return
        }
        dismissDetail()
        scene?.focusPeer(key)
    }

    func focusFirstSearchResult() {
        if let first = searchMatches.first(where: { !$0.isLocal }) { focusSearchResult(first.key) }
    }

    /// Escape: close the card first, then clear the search; focus survives both.
    @discardableResult
    func handleEscape() -> Bool {
        if detailPeerKey != nil { dismissDetail(); return true }
        if searchIsActive { searchQuery = ""; return true }
        if focusedPeerKey != nil { exitFocusMode(); return true }
        return false
    }

    // MARK: Focus and detail

    func exitFocusMode() {
        dismissDetail()
        scene?.exitFocusMode()
    }

    func toggleDetail(for key: String) {
        detailPeerKey = detailPeerKey == key ? nil : key
        scene?.hasOpenDetailCard = detailPeerKey != nil
    }

    func dismissDetail() {
        detailPeerKey = nil
        scene?.hasOpenDetailCard = false
    }

    var openPeerDetail: MeshPeerDetail? {
        guard let key = detailPeerKey, let local else { return nil }
        if key == MeshSearch.cloudKey {
            let cloud = MeshPeer(key: key, deviceName: MeshSearch.cloudName, connections: [])
            return MeshPeerDetail(peer: cloud, isLocal: false, isCloud: true, isDirectlyConnected: true, sync: nil)
        }
        let isLocal = key == local.key
        guard let peer = isLocal ? local : remotes.first(where: { $0.key == key }) else { return nil }
        let direct = MeshEdges.directKeys(local: local, remotes: remotes).contains(key)
        return MeshPeerDetail(peer: peer, isLocal: isLocal, isCloud: false, isDirectlyConnected: !isLocal && direct,
                              sync: isLocal ? nil : syncByPeer[key])
    }

    var canFocusOpenPeer: Bool {
        guard let key = detailPeerKey else { return false }
        return key != focusedPeerKey && key != local?.key && (scene?.canFocusPeer(key) ?? false)
    }

    func focusOpenPeer() {
        guard let key = detailPeerKey else { return }
        dismissDetail()
        scene?.focusPeer(key)
    }

    // MARK: Zoom

    func zoomIn() { updateZoom(max(0.5, zoomLevel - 0.1)) }
    func zoomOut() { updateZoom(min(4, zoomLevel + 0.1)) }

    func updateZoom(_ level: CGFloat) {
        zoomLevel = level
        scene?.setZoom(level)
    }

    func recenter() { scene?.resetCameraAndRelayout() }

    // MARK: Sync rows

    /// Per-peer sync progress for the detail card. `system:data_sync_info` is local-only and has
    /// rows only for peers this device syncs with directly. The swift-sdk skill has no section on
    /// it; shape from the kotlin-sdk skill (references/sync.md) and
    /// https://docs.ditto.live/sdk/latest/sync/monitoring-sync-status.
    // SKILL-FINDING SF-013: swift-sdk skill has nothing on system:data_sync_info
    private func refreshSyncStatus() async {
        guard let ditto else { return }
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
            print("[RuneRaid] mesh graph: system:data_sync_info unavailable: \(error)")
        }
        syncByPeer = lookup
    }
}
