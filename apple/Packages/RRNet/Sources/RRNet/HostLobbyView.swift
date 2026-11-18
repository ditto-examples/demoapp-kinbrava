import SpriteKit
import SwiftUI

/// The host screen, a NavigationSplitView (docs/guide/06-game-flow-and-screens.md, "Host"):
/// - **main view** (left column): join code, Start room, network summary + NETWORK sheet,
///   players, and the mesh graph icon (top right of the main view). It can be hidden and
///   shown with the sidebar button; it starts open.
/// - **detail view** (right): the raid scene, filling 98% of the space it has.
/// - **inspector** (drawer on the right, off by default): Application Information,
///   Ditto Logs and Application Logs, plus the Ditto log level and the support bundle.
public struct HostLobbyView: View {
    private let table: TableHost
    private let bootstrap: DittoBootstrap
    @State private var columns: NavigationSplitViewVisibility = .all
    @State private var showInspector = false
    @State private var showMesh = ProcessInfo.processInfo.environment["RR_MESH"] == "1" // test runs: open the mesh graph at launch
    @State private var showNetwork = false
    @State private var scene = RaidScene()

    public init(table: TableHost, bootstrap: DittoBootstrap) {
        self.table = table
        self.bootstrap = bootstrap
    }

    public var body: some View {
        NavigationSplitView(columnVisibility: $columns) {
            HostMainView(table: table, bootstrap: bootstrap, showMesh: $showMesh, showNetwork: $showNetwork)
                .navigationSplitViewColumnWidth(min: 300, ideal: 360, max: 480)
        } detail: {
            HostDetailView(scene: scene, table: table)
                .toolbar {
                    ToolbarItem(placement: .primaryAction) {
                        Button { showInspector.toggle() } label: {
                            Label("Inspector", systemImage: "sidebar.right")
                        }
                        .help("Application information and logs")
                        .accessibilityLabel(showInspector ? "Hide the inspector" : "Show the inspector")
                    }
                }
                #if os(iOS)
                .toolbarBackground(.hidden, for: .navigationBar)
                #endif
        }
        .navigationSplitViewStyle(.balanced)
        .inspector(isPresented: $showInspector) {
            HostInspectorView(table: table, bootstrap: bootstrap)
                .inspectorColumnWidth(min: 320, ideal: 420, max: 640)
        }
        .tint(Palette.gold)
        .preferredColorScheme(.dark)
        .font(.px(.body)) // default for text without its own font
        .sheet(isPresented: $showNetwork) {
            HostNetworkSheet(table: table, bootstrap: bootstrap) { showNetwork = false }
                #if os(macOS)
                .frame(minWidth: 460, idealWidth: 520, minHeight: 560, idealHeight: 720)
                #endif
        }
        .meshGraphCover(isPresented: $showMesh, ditto: bootstrap.ditto)
    }
}

/// The detail view: the raid scene (480×360, aspect-fit) in a box 98% of the column's width and
/// height. The space around it is the scene's own background color, so no bars show.
struct HostDetailView: View {
    let scene: RaidScene
    let table: TableHost

    var body: some View {
        GeometryReader { geo in
            SpriteView(scene: scene, preferredFramesPerSecond: 60)
                .aspectRatio(4 / 3, contentMode: .fit)
                .frame(width: geo.size.width * 0.98, height: geo.size.height * 0.98)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .onAppear { scene.table = table }
        }
        .background(Palette.scene.ignoresSafeArea())
    }
}

/// The main view (left column).
struct HostMainView: View {
    let table: TableHost
    let bootstrap: DittoBootstrap
    @Binding var showMesh: Bool
    @Binding var showNetwork: Bool
    @State private var confirmNewCode = false
    private var status: DittoStatus { bootstrap.status }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                HStack {
                    Text("RUNE RAID HOST").font(.px(.headline)).foregroundStyle(Palette.gold)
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
                // Start room and New code: pixel-art buttons on one row.
                HStack(spacing: 12) {
                    if table.hub != nil {
                        PixelButton(table.rules.started ? "ROOM \((table.snapshot?.roomIndex ?? 0) + 1) IN PROGRESS" : "START ROOM",
                                    icon: table.rules.started ? "hourglass" : "play.fill", compact: true) { table.startRoom() }
                            .disabled(!table.canStart)
                    }
                    PixelButton("NEW CODE", icon: "arrow.triangle.2.circlepath", compact: true) { confirmNewCode = true }
                        .disabled(table.hub == nil)
                        .accessibilityLabel("Generate a new join code")
                        .confirmationDialog("Generate a new join code?", isPresented: $confirmNewCode, titleVisibility: .visible) {
                            Button("New join code") { Task { await table.newJoinCode(bootstrap: bootstrap) } }
                            Button("Cancel", role: .cancel) {}
                        } message: {
                            Text("Players already at the table stay connected. Anyone joining from now on needs the new code; the old one stops working.")
                        }
                }
                if let error = table.error ?? status.error {
                    Text(error).foregroundStyle(Palette.warn).font(.px(.callout))
                }
                NetworkSummary(table: table, status: status) { showNetwork = true }
                Text("PLAYERS").font(.px(.caption)).foregroundStyle(Palette.muted)
                if let hub = table.hub {
                    if hub.state.peers.isEmpty {
                        Text("no streams yet").foregroundStyle(Palette.muted).font(.px(.caption))
                    }
                    ForEach(hub.state.peers) { peer in
                        // Players by hero name only (presence metadata); the slot color tells them apart in the scene.
                        let slot = table.players.values.first { $0.peerKey == peer.peerKey }?.slot
                        PeerCard(peer: peer, color: slot.map { Palette.slots[$0 % Palette.slots.count] } ?? Palette.gold)
                    }
                    EventLog(events: hub.state.events)
                } else {
                    Text(status.started ? "starting streams…" : "starting Ditto…").foregroundStyle(Palette.muted)
                }
            }
            .padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .background(Palette.background.ignoresSafeArea())
    }
}

/// The main view's NETWORK card: which radios are on, and the cog that opens the sheet.
struct NetworkSummary: View {
    let table: TableHost
    let status: DittoStatus
    let open: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("NETWORK").font(.px(.caption)).foregroundStyle(Palette.muted)
                Spacer()
                CogButton(action: open)
            }
            HStack(spacing: 6) {
                chip("Wi-Fi", icon: "net_wifi", on: status.transportSet.wifi)
                chip("P2P Wi-Fi", icon: "net_p2p", on: status.transportSet.p2pWifi)
                chip("Bluetooth", icon: "net_bluetooth", on: status.transportSet.bluetooth)
            }
            if table.touring {
                Text("Tour running: the whole table changes every \(TableHost.secondsPerMode) s")
                    .font(.px(.caption2, .bold)).foregroundStyle(Palette.warn)
            } else if let mode = table.tableTransports {
                Text("Whole table: \(mode.label)").font(.px(.caption2)).foregroundStyle(Palette.muted)
            }
        }
        .padding(10)
        .background(Palette.panel, in: RoundedRectangle(cornerRadius: 8))
        .contentShape(Rectangle())
        .onTapGesture(perform: open)
        .accessibilityElement(children: .combine)
        .accessibilityLabel("Network: \(status.transportSet.label)")
        .accessibilityAddTraits(.isButton)
        .accessibilityAction(named: "Change network", open)
    }

    private func chip(_ name: String, icon: String, on: Bool) -> some View {
        HStack(spacing: 4) {
            Group {
                if let cg = UIArt.icon(icon) {
                    Image(decorative: cg, scale: 1).resizable().interpolation(.none).scaledToFit()
                } else {
                    Image(systemName: "antenna.radiowaves.left.and.right")
                }
            }
            .frame(width: 18, height: 18)
            .saturation(on ? 1 : 0)
            .opacity(on ? 1 : 0.45)
            Text(name).font(.px(.caption2, .bold)).lineLimit(1).minimumScaleFactor(0.7)
                .foregroundStyle(on ? Palette.gold : Palette.muted)
                .strikethrough(!on, color: Palette.muted)
        }
        .padding(.horizontal, 6).padding(.vertical, 4)
        .frame(maxWidth: .infinity)
        .background(on ? Palette.ok.opacity(0.15) : Color.black.opacity(0.3), in: Capsule())
    }
}

/// The host's network sheet: the same radio toggles as the players' sheet, for this host.
struct HostNetworkSheet: View {
    let table: TableHost
    let bootstrap: DittoBootstrap
    let onClose: () -> Void
    /// The radios when the sheet opened: only a change made with the toggles is applied on CLOSE.
    @State private var opened: TransportSet

    init(table: TableHost, bootstrap: DittoBootstrap, onClose: @escaping () -> Void) {
        self.table = table; self.bootstrap = bootstrap; self.onClose = onClose
        _opened = State(initialValue: bootstrap.status.transportSet)
    }

    var body: some View {
        TransportSheet(status: bootstrap.status,
                       intro: "Choose which radios this host uses to find players. Turn some off to see how each one performs.",
                       notice: table.touring ? "The transport tour is running; closing with a change stops it." : nil) { choice in
            if choice != opened {
                table.setTour(false, bootstrap: bootstrap)
                choice.save()
                Task { await bootstrap.setTransports(choice) }
            }
            onClose()
        } extra: {
            EmptyView()
        }
    }
}
