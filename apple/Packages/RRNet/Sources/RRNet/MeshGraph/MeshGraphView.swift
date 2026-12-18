import DittoSwift
import SpriteKit
import SwiftUI

/// Pixel-art button (PixelLab `presence` icon) that opens the mesh graph. Sits next to the cog.
public struct MeshGraphButton: View {
    /// The drawn size (the fight's one-line header: 22); the tap area stays at least 40 × 40.
    var drawn: CGFloat = 40
    let action: () -> Void
    public init(drawn: CGFloat = 40, action: @escaping () -> Void) { self.drawn = drawn; self.action = action }

    public var body: some View {
        Button(action: action) {
            Group {
                if let cg = UIArt.icon("presence") {
                    Image(decorative: cg, scale: 1).resizable().interpolation(.none).scaledToFit()
                } else {
                    Image(systemName: "point.3.connected.trianglepath.dotted").font(.title2).foregroundStyle(Palette.gold)
                }
            }
            .frame(width: drawn, height: drawn)
            // An invisible hit area: at least 40 × 40 however small it's drawn (it doesn't take layout room).
            .padding(max(0, (40 - drawn) / 2))
            .contentShape(Rectangle())
            .padding(-max(0, (40 - drawn) / 2))
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Mesh graph")
    }
}

/// The mesh graph screen: who is connected to whom, over which transport. A port of Ditto
/// Edge Studio's presence viewer that always shows the full mesh, and draws players as their
/// hero (portrait + name) once they're in a lobby or game. Left with the back button (`BackButton`, top leading).
public struct MeshGraphView: View {
    private let ditto: () -> Ditto?
    /// Where the back button returns to.
    private let back: BackPlace
    private let onClose: () -> Void
    /// The host's secret entry (`TableHost.secretSearch`): given the search text when the search icon is tapped (or
    /// the search is submitted); true closes the viewer. Nil on phones, whose search is only a search.
    private let onSecretSearch: ((String) -> Bool)?
    @State private var model = MeshGraphViewModel()
    @State private var scene: MeshGraphScene?
    @FocusState private var searchFocused: Bool

    /// `ditto` is read lazily: the screen can open before Ditto has started (it waits for it).
    public init(ditto: @escaping @autoclosure () -> Ditto?, onSecretSearch: ((String) -> Bool)? = nil, back: BackPlace = .menu,
                onClose: @escaping () -> Void) {
        self.ditto = ditto
        self.back = back
        self.onSecretSearch = onSecretSearch
        self.onClose = onClose
    }

    /// The search icon (or Return / the keyboard's Search key): the host's secret entry first, else the first match.
    private func submitSearch() {
        if let onSecretSearch, onSecretSearch(model.searchQuery) {
            model.searchQuery = ""
            searchFocused = false
            onClose()
            return
        }
        model.focusFirstSearchResult()
    }

    public var body: some View {
        VStack(spacing: 0) {
            topBar
            GeometryReader { geo in
                let narrow = geo.size.width < 640
                ZStack(alignment: .bottomLeading) {
                    MeshSceneView(scene: scene, model: model)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                    if model.controlsVisible {
                        // Narrow screens: the legend sits above the controls bar instead of beside it.
                        MeshLegend().padding(12).padding(.bottom, narrow ? 56 : 0).transition(.opacity)
                    }
                    controls
                        .padding(12)
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomTrailing)
                    if let name = model.focusedPeerName { focusBanner(name) }
                    if let detail = model.openPeerDetail {
                        MeshPeerCard(detail: detail, onFocus: model.canFocusOpenPeer ? { model.focusOpenPeer() } : nil,
                                     onClose: { model.dismissDetail() })
                            .frame(maxWidth: .infinity, maxHeight: .infinity)
                            .transition(.opacity.combined(with: .scale(scale: 0.97)))
                    }
                    if model.searchIsActive {
                        MeshSearchResults(query: model.searchQuery, matches: model.searchMatches) { model.focusSearchResult($0) }
                            .padding(.top, 6)
                            .padding(.trailing, 12)
                            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing)
                    }
                }
            }
            .clipped()
        }
        .background(Palette.background)
        .font(.px(.body))
        .foregroundStyle(Palette.text)
        .animation(.easeInOut(duration: 0.2), value: model.focusedPeerName)
        .animation(.easeInOut(duration: 0.15), value: model.detailPeerKey)
        .animation(.easeInOut(duration: 0.15), value: model.controlsVisible)
        #if os(macOS)
        .onExitCommand { if !model.handleEscape() { onClose() } }
        #endif
        // VoiceOver's escape (two-finger scrub): the open card or search first, as Escape does.
        .accessibilityAction(.escape) { if !model.handleEscape() { onClose() } }
        .onAppear { createScene() }
        .task {
            while ditto() == nil, !Task.isCancelled { try? await Task.sleep(for: .milliseconds(300)) }
            model.start(ditto: ditto())
        }
        .onDisappear {
            model.stop()
            scene?.removeAllChildren()
            scene?.removeAllActions()
            scene = nil
        }
    }

    // MARK: Pieces

    private var topBar: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 10) {
                BackButton(place: back, escape: true, action: onClose)
                    .padding(.trailing, 6)
                if let cg = UIArt.icon("presence") {
                    Image(decorative: cg, scale: 1).resizable().interpolation(.none).frame(width: 32, height: 32)
                }
                VStack(alignment: .leading, spacing: 0) {
                    Text("MESH").font(.px(size: 22, .bold)).foregroundStyle(Palette.gold)
                    Text("\(model.peerCount) \(model.peerCount == 1 ? "peer" : "peers") · this device #\(DeviceCode.current)")
                        .font(.px(.caption2)).foregroundStyle(Palette.muted)
                }
                Spacer(minLength: 0)
            }
            .clearsWindowControls()
            searchField
        }
        .padding(.horizontal, 16)
        .padding(.top, 14)
        .padding(.bottom, 10)
        .background(Palette.panel)
        .overlay(alignment: .bottom) { Rectangle().fill(Palette.gold.opacity(0.35)).frame(height: 1) }
    }

    private var searchField: some View {
        HStack(spacing: 6) {
            Button(action: submitSearch) {
                Image(systemName: "magnifyingglass").font(.px(.caption)).foregroundStyle(Palette.muted)
                    .frame(minWidth: 28, minHeight: 28)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Search")
            TextField("", text: $model.searchQuery, prompt: Text("Find a hero, #code or device").foregroundStyle(Palette.muted.opacity(0.7)))
                .textFieldStyle(.plain)
                .font(.px(.callout))
                .foregroundStyle(Palette.text)
                .focused($searchFocused)
                .autocorrectionDisabled()
                #if os(iOS)
                .textInputAutocapitalization(.never)
                .submitLabel(.search)
                #endif
                .onSubmit { submitSearch() }
                .onKeyPress(.escape) { model.handleEscape() ? .handled : .ignored }
                .accessibilityLabel("Search peers in the mesh")
            if model.searchIsActive {
                Button {
                    model.searchQuery = ""
                    searchFocused = true
                } label: {
                    Image(systemName: "xmark.circle.fill").foregroundStyle(Palette.muted)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Clear search")
            }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 7)
        .background(Palette.background, in: RoundedRectangle(cornerRadius: 6))
        .overlay(RoundedRectangle(cornerRadius: 6).stroke(Palette.muted.opacity(0.35)))
    }

    private var controls: some View {
        HStack(spacing: 4) {
            iconButton("scope", label: "Reset view") { model.recenter() }
            if model.controlsVisible {
                iconButton("minus", label: "Zoom out") { model.zoomOut() }.disabled(model.zoomLevel >= 4)
                Text("\(model.zoomPercent)%")
                    .font(.px(.caption, .bold)).monospacedDigit()
                    .frame(width: 44)
                    .accessibilityLabel("Zoom level \(model.zoomPercent) percent")
                iconButton("plus", label: "Zoom in") { model.zoomIn() }.disabled(model.zoomLevel <= 0.5)
            }
            Rectangle().fill(Palette.muted.opacity(0.4)).frame(width: 1, height: 22).padding(.horizontal, 2)
            iconButton(model.backgroundEffectsEnabled ? "sparkles" : "sparkle",
                       label: model.backgroundEffectsEnabled ? "Hide background effects" : "Show background effects") {
                model.backgroundEffectsEnabled.toggle()
            }
            iconButton(model.controlsVisible ? "eye" : "eye.slash",
                       label: model.controlsVisible ? "Hide graph controls" : "Show graph controls") {
                model.controlsVisible.toggle()
            }
        }
        .padding(.horizontal, 6)
        .padding(.vertical, 4)
        .background(Palette.panel.opacity(0.94), in: RoundedRectangle(cornerRadius: 8))
        .overlay(RoundedRectangle(cornerRadius: 8).stroke(Palette.gold.opacity(0.5)))
    }

    private func iconButton(_ symbol: String, label: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol)
                .font(.system(size: 15, weight: .bold))
                .foregroundStyle(Palette.gold)
                .frame(width: 34, height: 34)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
        .help(label)
    }

    private func focusBanner(_ name: String) -> some View {
        VStack {
            HStack(spacing: 8) {
                (Text("FOCUSED ON ").font(.px(.caption)).foregroundStyle(Palette.muted)
                    + Text(name).font(.px(.caption, .bold)).foregroundStyle(Palette.gold))
                Button { model.exitFocusMode() } label: {
                    Image(systemName: "xmark.circle.fill").foregroundStyle(Palette.muted)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Exit focus")
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 7)
            .background(Palette.panel.opacity(0.95), in: Capsule())
            .overlay(Capsule().stroke(Palette.gold.opacity(0.6)))
            Spacer()
        }
        .frame(maxWidth: .infinity)
        .padding(.top, 10)
        .transition(.move(edge: .top).combined(with: .opacity))
    }

    // MARK: Scene

    private func createScene() {
        let s = MeshGraphScene()
        s.size = CGSize(width: 1000, height: 800)
        s.scaleMode = .aspectFill
        s.initialZoomLevel = model.zoomLevel
        s.backgroundEffectsEnabled = model.backgroundEffectsEnabled
        s.onZoomChanged = { [weak model] z in model?.zoomLevel = z }
        s.onFocusChanged = { [weak model] key, name in
            model?.focusedPeerKey = key
            model?.focusedPeerName = name
            if key == nil { model?.dismissDetail() }
        }
        s.onPeerDetailRequested = { [weak model] key in model?.toggleDetail(for: key) }
        s.onDetailDismissRequested = { [weak model] in model?.dismissDetail() }
        scene = s
        model.scene = s
    }
}

// MARK: - SpriteKit host

#if os(macOS)
private final class ScrollableSKView: SKView {
    override var acceptsFirstResponder: Bool { true }
    override func scrollWheel(with event: NSEvent) { scene?.scrollWheel(with: event) }
    override func magnify(with event: NSEvent) { scene?.magnify(with: event) }
}

private struct MeshSceneView: NSViewRepresentable {
    let scene: MeshGraphScene?
    let model: MeshGraphViewModel

    func makeNSView(context: Context) -> ScrollableSKView {
        let v = ScrollableSKView()
        v.ignoresSiblingOrder = true
        v.allowsTransparency = true
        present(scene, in: v)
        return v
    }

    func updateNSView(_ v: ScrollableSKView, context: Context) {
        if let scene, v.scene !== scene { present(scene, in: v) }
    }

    private func present(_ scene: MeshGraphScene?, in v: SKView) {
        guard let scene else { return }
        v.presentScene(scene)
        Task { @MainActor in model.pushToScene() }
    }
}
#else
private struct MeshSceneView: UIViewRepresentable {
    let scene: MeshGraphScene?
    let model: MeshGraphViewModel

    func makeCoordinator() -> Coordinator { Coordinator() }

    func makeUIView(context: Context) -> SKView {
        let v = SKView()
        v.ignoresSiblingOrder = true
        v.allowsTransparency = true
        v.isMultipleTouchEnabled = true
        v.addGestureRecognizer(UIPinchGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.pinch(_:))))
        present(scene, in: v, context: context)
        return v
    }

    func updateUIView(_ v: SKView, context: Context) {
        if let scene, v.scene !== scene { present(scene, in: v, context: context) }
    }

    private func present(_ scene: MeshGraphScene?, in v: SKView, context: Context) {
        guard let scene else { return }
        v.presentScene(scene)
        context.coordinator.scene = scene
        Task { @MainActor in model.pushToScene() }
    }

    @MainActor
    final class Coordinator: NSObject {
        weak var scene: MeshGraphScene?
        @objc func pinch(_ g: UIPinchGestureRecognizer) {
            guard g.state == .changed else { return }
            scene?.adjustZoom(by: g.scale)
            g.scale = 1
        }
    }
}
#endif

// MARK: - Legend

/// Connection types with their real dash pattern and color.
struct MeshLegend: View {
    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("CONNECTIONS").font(.px(.caption2, .bold)).foregroundStyle(Palette.gold)
            ForEach([MeshLinkType.bluetooth, .lan, .p2pWiFi, .webSocket, .multicast, .cloud], id: \.self) { type in
                HStack(spacing: 8) {
                    DashSample(type: type).frame(width: 46, height: 6)
                    Text(MeshColors.label(type)).font(.px(.caption2))
                }
            }
        }
        .padding(10)
        .background(Palette.panel.opacity(0.94), in: RoundedRectangle(cornerRadius: 8))
        .overlay(RoundedRectangle(cornerRadius: 8).stroke(Palette.gold.opacity(0.5)))
        .accessibilityElement(children: .combine)
    }

    private struct DashSample: View {
        let type: MeshLinkType
        var body: some View {
            Canvas { ctx, size in
                var p = Path()
                // Inset by the round cap so the first dot isn't clipped.
                p.move(to: CGPoint(x: 1.5, y: size.height / 2))
                p.addLine(to: CGPoint(x: size.width - 1.5, y: size.height / 2))
                ctx.stroke(p, with: .color(MeshColors.line(type)),
                           style: StrokeStyle(lineWidth: 2.5, lineCap: .round, dash: MeshColors.dash(type)))
                if type == .cloud {
                    ctx.fill(Path(ellipseIn: CGRect(x: size.width / 2 - 3, y: size.height / 2 - 3, width: 6, height: 6)),
                             with: .color(MeshColors.line(type)))
                }
            }
        }
    }
}

// MARK: - Search results

struct MeshSearchResults: View {
    let query: String
    let matches: [MeshSearchMatch]
    let onPick: (String) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if matches.isEmpty {
                Text("No peers match “\(query.trimmingCharacters(in: .whitespacesAndNewlines))”")
                    .font(.px(.caption)).foregroundStyle(Palette.muted).padding(10)
            } else {
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 1) {
                        ForEach(matches) { m in
                            Button { onPick(m.key) } label: {
                                HStack(alignment: .firstTextBaseline, spacing: 8) {
                                    Text(m.name).font(.px(.caption, .bold)).foregroundStyle(m.isLocal ? Palette.gold : Palette.text).lineLimit(1)
                                    if m.isLocal { Text("(this device)").font(.px(.caption2)).foregroundStyle(Palette.muted) }
                                    Spacer(minLength: 6)
                                    Text(MeshSearch.truncatedKey(m.key)).font(.system(size: 10, design: .monospaced))
                                        .foregroundStyle(Palette.muted).lineLimit(1)
                                }
                                .padding(.horizontal, 10)
                                .padding(.vertical, 7)
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                            .help(m.isLocal ? "Show this device" : "Focus \(m.name) in the mesh")
                        }
                    }
                    .padding(4)
                }
                .frame(maxHeight: 224)
                .fixedSize(horizontal: false, vertical: true)
            }
        }
        .frame(width: 320)
        .background(Palette.panel, in: RoundedRectangle(cornerRadius: 8))
        .overlay(RoundedRectangle(cornerRadius: 8).stroke(Palette.gold.opacity(0.5)))
        .shadow(color: .black.opacity(0.5), radius: 8, y: 4)
    }
}

// MARK: - Detail card

/// Edge Studio's peer detail card, in the hero card frame.
struct MeshPeerCard: View {
    let detail: MeshPeerDetail
    let onFocus: (() -> Void)?
    let onClose: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 10) {
                if detail.peer.showsHero, let id = detail.peer.portraitID, let cg = Portraits.cgImage(id) {
                    Image(decorative: cg, scale: 1).resizable().interpolation(.none).frame(width: 48, height: 48)
                        .overlay(RoundedRectangle(cornerRadius: 3).stroke(Portraits.color(id), lineWidth: 2))
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text(detail.title).font(.px(size: 18, .bold)).foregroundStyle(Palette.gold).lineLimit(2)
                    if let sub = subtitle { Text(sub).font(.px(.caption2)).foregroundStyle(Palette.muted) }
                }
                Spacer(minLength: 4)
                Button(action: onClose) { Image(systemName: "xmark.circle.fill").foregroundStyle(Palette.muted) }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Close details")
            }
            divider
            if !detail.isCloud {
                row("Device code", detail.peer.code.map { "#\($0)" }, missing: "none")
                row("Hero", heroText, missing: "not chosen")
                row("Where", placeText, missing: "—")
                row("Device", detail.peer.deviceName.isEmpty ? nil : detail.peer.deviceName, missing: "not reported")
                divider
            }
            row("Peer key", detail.peer.key, monospaced: true, missing: "not reported")
            row("OS", detail.peer.os, missing: "not yet known")
            row("Ditto SDK", detail.peer.sdkVersion, missing: "not yet known")
            row("Cloud link", detail.isCloud ? "—" : (detail.peer.isConnectedToServer ? "Connected" : "None"))
            row("Compatible", detail.peer.isCompatible.map { $0 ? "Yes" : "No" }, missing: "not yet known")
            divider
            row("Peer metadata", metadataSummary(detail.peer.metadataKeyCount, detail.peer.metadataJSON))
            row("Identity metadata", metadataSummary(detail.peer.identityKeyCount, detail.peer.identityJSON))
            divider
            syncSection
            if let onFocus {
                divider
                Button(action: onFocus) {
                    Text("FOCUS THIS PEER").font(.px(.callout, .bold)).foregroundStyle(Palette.gold)
                }
                .buttonStyle(.plain)
            }
        }
        // The hero card frame's border is ~20 pt wide; keep text inside it.
        .padding(.horizontal, 30)
        .padding(.vertical, 28)
        .frame(width: 360, alignment: .leading)
        .background { FramePanel("hero_card_frame") }
        .shadow(color: .black.opacity(0.6), radius: 14)
    }

    private var subtitle: String? {
        if detail.isLocal { return "this device" }
        if detail.peer.isHost { return "table host" }
        return nil
    }

    private var heroText: String? {
        guard let name = detail.peer.heroName else { return nil }
        return [name, detail.peer.classID?.capitalized].compactMap { $0 }.joined(separator: " · ")
    }

    private var placeText: String? {
        if detail.peer.isHost { return "Hosting table \(detail.peer.table ?? "?")" }
        switch detail.peer.place {
        case .menu: return "Main menu"
        case .lobby: return "Raid lobby"
        case .raid: return "In a raid"
        case .arena: return "In the arena"
        case nil: return nil
        }
    }

    private var divider: some View { Rectangle().fill(Palette.muted.opacity(0.3)).frame(height: 1).padding(.vertical, 8) }

    @ViewBuilder
    private var syncSection: some View {
        if detail.isLocal {
            Text("This device").font(.px(.callout)).foregroundStyle(Palette.muted)
            Text("Sync progress is tracked per remote peer, not for this device.")
                .font(.px(.caption2)).foregroundStyle(Palette.muted).padding(.top, 2)
        } else if detail.isDirectlyConnected {
            row("Synced to commit", detail.sync?.syncedUpToLocalCommitID.map(String.init), missing: "nothing yet")
            row("Last update", lastUpdate, missing: "never")
        } else {
            Text("No sync session: not directly connected").font(.px(.callout)).foregroundStyle(Palette.muted)
            Text("Commit progress is only tracked for peers this device syncs with directly.")
                .font(.px(.caption2)).foregroundStyle(Palette.muted).padding(.top, 2)
        }
    }

    private func row(_ label: String, _ value: String?, monospaced: Bool = false, missing: String = "—") -> some View {
        HStack(alignment: .top, spacing: 8) {
            Text(label).font(.px(.caption)).foregroundStyle(Palette.muted).frame(width: 112, alignment: .leading)
            Text(value ?? missing)
                .font(monospaced ? .system(size: 11, design: .monospaced) : .px(.caption))
                .foregroundStyle(value == nil ? Palette.muted : Palette.text)
                .lineLimit(monospaced ? 2 : 1)
                .truncationMode(.middle)
                .frame(maxWidth: .infinity, alignment: .leading)
                .textSelection(.enabled)
        }
        .padding(.vertical, 2)
    }

    private func metadataSummary(_ count: Int, _ json: String?) -> String? {
        if count > 0 { return count == 1 ? "1 key" : "\(count) keys" }
        if let json, !json.isEmpty, json.trimmingCharacters(in: .whitespacesAndNewlines) != "{}" { return "present" }
        return nil
    }

    private var lastUpdate: String? { detail.sync?.lastUpdateText }
}

extension View {
    /// Shows the mesh graph over the whole screen: a full-screen cover on iPhone/iPad, and on the
    /// Mac an overlay that fills the window below its title bar and toolbar (a sheet there is a small fixed-size
    /// panel). The back button or Escape (`.cancelAction`) dismisses it.
    /// `onSecretSearch`: the host's secret entry (nil on phones). `back`: where the back button returns to.
    public func meshGraphCover(isPresented: Binding<Bool>, ditto: @escaping @autoclosure () -> Ditto?, back: BackPlace = .menu,
                               onSecretSearch: ((String) -> Bool)? = nil) -> some View {
        #if os(iOS)
        fullScreenCover(isPresented: isPresented) {
            MeshGraphView(ditto: ditto(), onSecretSearch: onSecretSearch, back: back) { isPresented.wrappedValue = false }
        }
        #else
        overlay {
            if isPresented.wrappedValue {
                MeshGraphOverlay(ditto: ditto, onSecretSearch: onSecretSearch, back: back) { isPresented.wrappedValue = false }
                    .transition(.opacity)
            }
        }
        .animation(.easeInOut(duration: 0.2), value: isPresented.wrappedValue)
        #endif
    }
}

#if os(macOS)
/// The Mac's full-window mesh graph. It takes keyboard focus when it opens so Escape reaches it
/// to MeshGraphView's own `onExitCommand` (in an overlay the window's cancel shortcut doesn't).
private struct MeshGraphOverlay: View {
    let ditto: () -> Ditto?
    let onSecretSearch: ((String) -> Bool)?
    let back: BackPlace
    let onClose: () -> Void
    @FocusState private var focused: Bool

    var body: some View {
        // Stays inside the safe area: below the title bar and toolbar (window buttons, sidebar and
        // inspector toggles), filling the rest of the window.
        MeshGraphView(ditto: ditto(), onSecretSearch: onSecretSearch, back: back, onClose: onClose)
            .focusable()
            .focusEffectDisabled()
            .focused($focused)
            .onAppear { focused = true }
    }
}
#endif
