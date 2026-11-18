import SpriteKit
import SwiftUI

/// Phase 3 host screen: join code, a dot per player that follows their Aim, the stream table
/// and the mesh graph (MeshGraphView, full screen).
public struct HostLobbyView: View {
    private let table: TableHost
    private let bootstrap: DittoBootstrap
    private var status: DittoStatus { bootstrap.status }
    @State private var showMesh = ProcessInfo.processInfo.environment["RR_MESH"] == "1" // test runs: open the mesh graph at launch
    @State private var scene = RaidScene()

    public init(table: TableHost, bootstrap: DittoBootstrap) {
        self.table = table
        self.bootstrap = bootstrap
    }

    public var body: some View {
        GeometryReader { geo in
            let wide = geo.size.width > geo.size.height
            let layout = wide ? AnyLayout(HStackLayout(spacing: 16)) : AnyLayout(VStackLayout(spacing: 16))
            layout {
                SpriteView(scene: scene, preferredFramesPerSecond: 60)
                    .aspectRatio(4 / 3, contentMode: .fit)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .onAppear { scene.table = table }
                sidePanel
                    .frame(width: wide ? min(380, geo.size.width * 0.38) : nil)
            }
            .padding(16)
        }
        .background(Palette.background)
        .font(.px(.body)) // default for text without its own font
        #if os(iOS)
        .fullScreenCover(isPresented: $showMesh) {
            MeshGraphView(ditto: bootstrap.ditto) { showMesh = false }
        }
        #else
        .sheet(isPresented: $showMesh) {
            MeshGraphView(ditto: bootstrap.ditto) { showMesh = false }
                .frame(minWidth: 900, idealWidth: 1200, minHeight: 680, idealHeight: 860)
        }
        #endif
    }

    private var sidePanel: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                HStack {
                    Text("RUNE RAID HOST · PHASE 4").font(.px(.headline)).foregroundStyle(Palette.gold)
                    Spacer()
                    MeshGraphButton { showMesh = true }
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text("JOIN CODE").font(.px(.caption)).foregroundStyle(Palette.muted)
                    Text(table.joinCode)
                        .font(.px(size: 56, .heavy))
                        .foregroundStyle(Palette.gold)
                        .kerning(8)
                        .textSelection(.enabled)
                    Text("table \(TableHost.eventID):\(table.tableNo) · \(table.tablePublished ? "published" : "not published yet")")
                        .font(.px(.caption)).foregroundStyle(Palette.muted)
                }
                if let error = table.error ?? status.error {
                    Text(error).foregroundStyle(Palette.warn).font(.px(.callout))
                }
                if table.hub != nil {
                    Button(table.rules.started ? "Room \((table.snapshot?.roomIndex ?? 0) + 1) in progress" : "Start room") { table.startRoom() }
                        .buttonStyle(.borderedProminent)
                        .disabled(!table.canStart)
                    TransportPicker(title: "TRANSPORTS · WHOLE TABLE", current: status.transportMode) { mode in
                        table.setTour(false, bootstrap: bootstrap)
                        table.setTableTransports(mode, bootstrap: bootstrap)
                    }
                    Toggle("Tour (each mode for \(TableHost.secondsPerMode) s)", isOn: Binding(
                        get: { table.touring },
                        set: { table.setTour($0, bootstrap: bootstrap) }
                    )).foregroundStyle(Palette.text)
                }
                PixelButton("MESH GRAPH", compact: true) { showMesh = true }
                    .accessibilityLabel("Show the mesh graph")
                Text("PLAYERS").font(.px(.caption)).foregroundStyle(Palette.muted)
                if let hub = table.hub {
                    if hub.state.peers.isEmpty {
                        Text("no streams yet").foregroundStyle(Palette.muted).font(.px(.caption))
                    }
                    ForEach(hub.state.peers) { peer in
                        let slot = table.players.values.first { $0.peerKey == peer.peerKey }?.slot
                        PeerCard(peer: peer,
                                 title: slot.map { "P\($0 + 1) · \(peer.deviceName)" },
                                 color: slot.map { Palette.slots[$0 % Palette.slots.count] } ?? Palette.gold)
                    }
                    Text("RTT log: \(hub.state.rttLogPath)").font(.px(.caption2)).foregroundStyle(Palette.muted).textSelection(.enabled)
                    EventLog(events: hub.state.events)
                } else {
                    Text(status.started ? "starting streams…" : "starting Ditto…").foregroundStyle(Palette.muted)
                }
                Text("Ditto \(status.sdkVersion) · \(status.mode) · peer \(String(status.localPeerKey.prefix(12)))…")
                    .font(.px(.caption2)).foregroundStyle(Palette.muted)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}
