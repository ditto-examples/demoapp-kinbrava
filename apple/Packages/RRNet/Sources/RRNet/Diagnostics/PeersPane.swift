import DittoSwift
import Observation
import SwiftUI
#if canImport(AppKit)
import AppKit
#else
import UIKit
#endif

// The inspector's Peers tab: Edge Studio's "Peers" cards (ConnectedPeersView / PeerCard /
// LocalPeerInfoCard), with Edge Studio's per-transport card colors inside our pixel card frame,
// Kinbrava Pixel text, and pixel art (hero portrait, class or mode icon, radio icons).

/// Presence + `system:data_sync_info`, kept live while the Peers tab is open.
@MainActor
@Observable
final class PeerListModel {
    private(set) var local: MeshPeer?
    private(set) var remotes: [MeshPeer] = []
    private(set) var sync: [String: MeshSyncStatus] = [:]

    @ObservationIgnored private var observer: DittoObserver?
    @ObservationIgnored private var refresher: Task<Void, Never>?

    func start(ditto: Ditto?) {
        guard observer == nil, let ditto else { return }
        local = MeshPeer(ditto.presence.graph.localPeer)
        remotes = ditto.presence.graph.remotePeers.map(MeshPeer.init)
        // Presence delivers on an SDK thread: copy plain values out, then hop (swift-sdk skill, presence.md).
        observer = ditto.presence.observe { @Sendable [weak self] graph in
            let local = MeshPeer(graph.localPeer)
            let remotes = graph.remotePeers.map(MeshPeer.init)
            Task { @MainActor [weak self] in self?.local = local; self?.remotes = remotes }
        }
        // Sync rows change without presence changing (commit ids, last update): poll every 2 s.
        refresher = Task { [weak self] in
            while !Task.isCancelled {
                let rows = await MeshSyncStatus.fetchAll(ditto: ditto)
                self?.sync = rows
                try? await Task.sleep(for: .seconds(2))
            }
        }
    }

    func stop() {
        observer?.stop(); observer = nil
        refresher?.cancel(); refresher = nil
    }

    /// One card per peer this device is connected to right now (at least one live transport link),
    /// in a stable order. Peers that are only reachable through others, or that left but still
    /// have an old `system:data_sync_info` row, get no card.
    var cards: [PeerCardInfo] {
        guard let local else { return [] }
        return remotes.compactMap { peer -> PeerCardInfo? in
            let links = (local.connections + peer.connections)
                .filter { Set([$0.peer1, $0.peer2]) == Set([local.key, peer.key]) }
                .map(\.type)
            guard !links.isEmpty else { return nil }
            var seen: Set<MeshLinkType> = []
            return PeerCardInfo(peer: peer, links: links.filter { seen.insert($0).inserted }, sync: sync[peer.key])
        }
        .sorted { ($0.peer.displayName(isLocal: false).lowercased(), $0.peer.key) < ($1.peer.displayName(isLocal: false).lowercased(), $1.peer.key) }
    }
}

struct PeerCardInfo: Identifiable, Equatable {
    let peer: MeshPeer
    /// Transports between this device and the peer (Edge Studio "Active Connections").
    let links: [MeshLinkType]
    let sync: MeshSyncStatus?
    var id: String { peer.key }

    /// Edge Studio `dominantConnectionType`: the card takes this transport's colors.
    var dominant: MeshLinkType {
        for type in [MeshLinkType.webSocket, .lan, .p2pWiFi, .multicast, .bluetooth] where links.contains(type) { return type }
        return links.contains(.cloud) ? .cloud : .other
    }
}

/// Edge Studio's card gradients (`ConnectionType.cardColor` / `cardDarkColor`).
enum PeerCardColors {
    static func gradient(_ type: MeshLinkType) -> [Color] {
        switch type {
        case .bluetooth: return [Color(red: 0.0, green: 0.40, blue: 0.85), Color(red: 0.0, green: 0.20, blue: 0.60)]
        case .lan: return [Color(red: 0.05, green: 0.52, blue: 0.25), Color(red: 0.02, green: 0.32, blue: 0.14)]
        case .p2pWiFi: return [Color(red: 0.78, green: 0.10, blue: 0.22), Color(red: 0.50, green: 0.04, blue: 0.12)]
        case .webSocket: return [Color(red: 0.85, green: 0.48, blue: 0.00), Color(red: 0.60, green: 0.30, blue: 0.00)]
        case .multicast: return [Color(red: 1.0, green: 0.84, blue: 0.04), Color(red: 0.667, green: 0.49, blue: 0.0)]
        case .cloud: return [Color(red: 0.45, green: 0.15, blue: 0.72), Color(red: 0.28, green: 0.07, blue: 0.48)]
        case .other: return [Color(red: 0.35, green: 0.35, blue: 0.40), Color(red: 0.20, green: 0.20, blue: 0.25)]
        }
    }

    /// Edge Studio `LocalPeerInfoCard`, dark appearance (traffic black → jet black).
    static let local = [Color(red: 0.16, green: 0.16, blue: 0.16), Color(red: 0.05, green: 0.05, blue: 0.05)]

    /// Edge Studio `statusColor(for:)`.
    static func status(_ s: String?) -> Color {
        switch s {
        case "Connected": return .green
        case "Connecting": return .orange
        case "Disconnected": return .red
        default: return .gray
        }
    }

    /// The pixel radio icon for a transport (art/icons), if we have one.
    static func icon(_ type: MeshLinkType) -> String {
        switch type {
        case .lan, .webSocket: return "net_wifi"
        case .p2pWiFi: return "net_p2p"
        case .bluetooth: return "net_bluetooth"
        case .multicast, .cloud, .other: return "presence"
        }
    }
}

struct PeersPane: View {
    let bootstrap: DittoBootstrap
    @State private var model = PeerListModel()
    @State private var copied: String?

    var body: some View {
        ScrollView {
            let cards = model.cards
            VStack(alignment: .leading, spacing: 12) {
                Text(cards.isEmpty ? "NO CONNECTED PEERS YET" : "\(cards.count) CONNECTED \(cards.count == 1 ? "PEER" : "PEERS")")
                    .font(.px(.caption)).foregroundStyle(Palette.muted)
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 280, maximum: 520), spacing: 12)], spacing: 12) {
                    ForEach(cards) { info in
                        PixelPeerCard(info: info, copied: copied, onCopy: copy)
                            .transition(.scale(scale: 0.9).combined(with: .opacity))
                    }
                    if let local = model.local {
                        PixelLocalPeerCard(peer: local, status: bootstrap.status, copied: copied, onCopy: copy)
                    }
                }
                .animation(.spring(duration: 0.5, bounce: 0.2), value: cards.map(\.id))
            }
            .padding(.horizontal, 12).padding(.bottom, 20)
        }
        .onAppear { model.start(ditto: bootstrap.ditto) }
        .onDisappear { model.stop() }
    }

    /// Copy a peer key (double-click on the Mac, as in Edge Studio) and flash it green.
    private func copy(_ text: String) {
        #if canImport(AppKit)
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString(text, forType: .string)
        #else
        UIPasteboard.general.string = text
        #endif
        copied = text
        Task {
            try? await Task.sleep(for: .seconds(1.5))
            if copied == text { copied = nil }
        }
    }
}

/// The pixel card shell: the hero card frame with the Edge Studio gradient inside its border.
private struct PixelCardShell<Content: View>: View {
    let colors: [Color]
    @ViewBuilder let content: () -> Content

    var body: some View {
        content()
            .frame(maxWidth: .infinity, alignment: .leading)
            // The hero card frame's border is ~21 pt wide at this scale; keep text inside it.
            .padding(.horizontal, 26)
            .padding(.vertical, 28)
            .background {
                ZStack {
                    FramePanel("hero_card_frame")
                    LinearGradient(colors: colors, startPoint: .topLeading, endPoint: .bottomTrailing)
                        .clipShape(RoundedRectangle(cornerRadius: 2))
                        .padding(.horizontal, 15)
                        .padding(.top, 17)
                        .padding(.bottom, 16)
                }
            }
    }
}

/// Pixel-art picture for a peer: hero portrait in a lobby or game, else the host's raid icon,
/// a class icon, or the presence icon.
private struct PeerAvatar: View {
    let peer: MeshPeer
    var isLocal = false

    var body: some View {
        Group {
            if peer.showsHero, let id = peer.portraitID, let cg = Portraits.cgImage(id) {
                Image(decorative: cg, scale: 1).resizable().interpolation(.none)
                    .overlay(Rectangle().stroke(Portraits.color(id), lineWidth: 2))
            } else if let cg = UIArt.icon(iconID) {
                Image(decorative: cg, scale: 1).resizable().interpolation(.none).scaledToFit().padding(4)
                    .background(Color.black.opacity(0.35))
                    .overlay(Rectangle().stroke(Palette.gold.opacity(0.6), lineWidth: 2))
            } else {
                Image(systemName: "dot.radiowaves.left.and.right").foregroundStyle(.white)
            }
        }
        .frame(width: 52, height: 52)
        .accessibilityHidden(true)
    }

    private var iconID: String {
        if peer.isHost { return "mode_raid" }
        if let c = peer.classID { return "class_\(c)" }
        return "presence"
    }
}

private let soft = Color.white.opacity(0.80)

private struct PixelPeerCard: View {
    let info: PeerCardInfo
    let copied: String?
    let onCopy: (String) -> Void

    var body: some View {
        let peer = info.peer
        PixelCardShell(colors: PeerCardColors.gradient(info.dominant)) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(alignment: .top, spacing: 10) {
                    PeerAvatar(peer: peer)
                    VStack(alignment: .leading, spacing: 3) {
                        Text(peer.displayName(isLocal: false)).font(.px(size: 17, .bold)).foregroundStyle(.white).fixedSize(horizontal: false, vertical: true)
                        if let sub = subtitle { Text(sub).font(.px(.caption2)).foregroundStyle(soft).fixedSize(horizontal: false, vertical: true) }
                        if let os = peer.os {
                            Text(os).font(.px(.caption2)).foregroundStyle(soft).fixedSize(horizontal: false, vertical: true)
                        }
                    }
                    Spacer(minLength: 4)
                    HStack(spacing: 5) {
                        Rectangle().fill(PeerCardColors.status(info.sync?.sessionStatus)).frame(width: 8, height: 8)
                        Text(info.sync?.sessionStatus ?? "No session").font(.px(.caption, .bold)).foregroundStyle(.white)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
                keyLine(peer.key)
                Rectangle().fill(Color.white.opacity(0.25)).frame(height: 2)

                if let sdk = peer.sdkVersion { line("cube", "Ditto SDK: \(sdk)") }
                metadata("Identity Metadata", peer.identityJSON, count: peer.identityKeyCount)
                metadata("Peer Metadata", peer.metadataJSON, count: peer.metadataKeyCount)

                if !info.links.isEmpty {
                    line("link", "Active Connections (\(info.links.count))")
                    ForEach(info.links, id: \.self) { type in
                        HStack(spacing: 8) {
                            if let cg = UIArt.icon(PeerCardColors.icon(type)) {
                                Image(decorative: cg, scale: 1).resizable().interpolation(.none).frame(width: 22, height: 22)
                            }
                            Text(MeshColors.label(type)).font(.px(.caption, .bold)).foregroundStyle(.white)
                                .fixedSize(horizontal: false, vertical: true)
                            Spacer()
                        }
                        .padding(6)
                        .background(Color.white.opacity(0.12), in: RoundedRectangle(cornerRadius: 2))
                        .overlay(RoundedRectangle(cornerRadius: 2).stroke(Color.white.opacity(0.25), lineWidth: 1.5))
                    }
                }
                if let commit = info.sync?.syncedUpToLocalCommitID { line("checkmark.circle", "Synced to commit: \(commit)") }
                line("clock", "Last update: \(info.sync?.lastUpdateText ?? "never")")
            }
        }
        .accessibilityElement(children: .contain)
    }

    private var subtitle: String? {
        if info.peer.isHost { return "table host" }
        if info.peer.showsHero, let c = info.peer.classID { return c.capitalized }
        return info.peer.deviceName.isEmpty ? nil : info.peer.deviceName
    }

    private func keyLine(_ key: String) -> some View {
        Text(key).font(.px(.caption2))
            .foregroundStyle(copied == key ? .green : soft)
            .fixedSize(horizontal: false, vertical: true)
            .textSelection(.enabled)
            #if os(macOS)
            .help("Double-click to copy the peer key")
            .onTapGesture(count: 2) { onCopy(key) }
            #endif
    }
}

private struct PixelLocalPeerCard: View {
    let peer: MeshPeer
    let status: DittoStatus
    let copied: String?
    let onCopy: (String) -> Void

    var body: some View {
        PixelCardShell(colors: PeerCardColors.local) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 10) {
                    PeerAvatar(peer: peer, isLocal: true)
                    VStack(alignment: .leading, spacing: 3) {
                        Text("LOCAL PEER").font(.px(size: 17, .bold)).foregroundStyle(Palette.gold)
                        Text(peer.displayName(isLocal: true)).font(.px(.caption2)).foregroundStyle(soft).fixedSize(horizontal: false, vertical: true)
                    }
                    Spacer()
                }
                Rectangle().fill(Color.white.opacity(0.15)).frame(height: 2)
                row("Device", peer.deviceName.isEmpty ? "—" : peer.deviceName)
                row("Platform", peer.os ?? AppInfo.platform)
                row("SDK", "Swift \(status.sdkVersion)")
                row("Transports", status.transportSet.label)
                Text(peer.key).font(.px(.caption2))
                    .foregroundStyle(copied == peer.key ? .green : soft)
                    .fixedSize(horizontal: false, vertical: true)
                    .textSelection(.enabled)
                    #if os(macOS)
                    .help("Double-click to copy the peer key")
                    .onTapGesture(count: 2) { onCopy(peer.key) }
                    #endif
            }
        }
    }

    private func row(_ label: String, _ value: String) -> some View {
        HStack(alignment: .firstTextBaseline) {
            Text(label.uppercased()).font(.px(.caption2)).foregroundStyle(soft).frame(width: 92, alignment: .leading)
                .fixedSize(horizontal: false, vertical: true)
            Text(value).font(.px(.caption)).foregroundStyle(.white).fixedSize(horizontal: false, vertical: true)
        }
    }
}

// MARK: Shared rows

private func line(_ symbol: String, _ text: String) -> some View {
    HStack(spacing: 6) {
        Image(systemName: symbol).font(.system(size: 11, weight: .bold)).foregroundStyle(soft).frame(width: 14)
        Text(text).font(.px(.caption)).foregroundStyle(soft).fixedSize(horizontal: false, vertical: true)
    }
}

/// Edge Studio's collapsible metadata section, in the pixel font.
@ViewBuilder
private func metadata(_ title: String, _ json: String?, count: Int) -> some View {
    if let json, count > 0 {
        DisclosureGroup {
            ScrollView {
                Text(json).font(.px(.caption2)).foregroundStyle(soft).textSelection(.enabled)
                    .frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, 4)
            }
            .frame(maxHeight: 150)
        } label: {
            HStack(spacing: 6) {
                Image(systemName: "info.circle").font(.system(size: 11, weight: .bold)).foregroundStyle(soft).frame(width: 14)
                Text("\(title) (\(count))").font(.px(.caption)).foregroundStyle(soft)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .tint(.white)
    }
}
