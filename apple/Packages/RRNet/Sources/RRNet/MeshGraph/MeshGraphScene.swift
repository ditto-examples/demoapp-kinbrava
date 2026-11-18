import SpriteKit

/// The mesh graph scene: Edge Studio's `PresenceNetworkScene`, always in the full-mesh
/// (expanded) layout. Tap a peer to focus its neighbourhood; in focus, tap a peer for its
/// detail card. Drag peers, pan the canvas, pinch/scroll to zoom.
final class MeshGraphScene: SKScene {
    var initialZoomLevel: CGFloat = 1
    var backgroundEffectsEnabled = true { didSet { backgroundLayer?.isEnabled = backgroundEffectsEnabled } }

    var onZoomChanged: ((CGFloat) -> Void)?
    /// (focused key, focused display name); nil key = focus ended.
    var onFocusChanged: ((String?, String?) -> Void)?
    var onPeerDetailRequested: ((String) -> Void)?
    var onDetailDismissRequested: (() -> Void)?
    /// Set by the host view while a detail card is open, so a canvas tap closes the card first.
    var hasOpenDetailCard = false

    private var backgroundLayer: MeshBackgroundLayer?
    private let connectionsLayer = SKNode()
    private let nodesLayer = SKNode()
    private let cameraNode = SKCameraNode()

    private var peerNodes: [String: MeshNode] = [:]
    private var lines: [String: MeshLine] = [:]
    private var localPeerKey: String?
    static let cloudNodeKey = MeshSearch.cloudKey
    private var isReady = false

    private var lastPeerKeys: Set<String> = []
    private var lastLineKeys: Set<String> = []
    /// Peer keys from the latest push: removed nodes linger 0.3 s while they fade, so liveness
    /// (focus, taps) is answered from here, never from `peerNodes`.
    private var currentModelPeerKeys: Set<String> = []
    private var layoutDirty = false

    private var selectedNode: MeshNode?
    private var isDraggingNode = false
    private var isPanning = false
    private var hoveredNode: MeshNode?
    private var isUserInteracting = false
    private var needsLayoutAfterInteraction = false
    private var pointerDown: CGPoint = .zero
    private var didDrag = false
    private let tapThreshold: CGFloat = 10
    private let fadeDuration: TimeInterval = 0.2
    private let searchDimAlpha: CGFloat = 0.2
    private let searchDimPeerAlpha: CGFloat = 0.35

    private(set) var focusedPeerKey: String?
    private var focusNeighbourhood: Set<String> = []
    private(set) var searchMatchKeys: Set<String>?
    private var preFocusScale: CGFloat?
    private var preFocusPosition: CGPoint?
    private let focusDuration: TimeInterval = 0.3

    private var lastActivityAt: TimeInterval = 0
    private let idleFreezeDelay: TimeInterval = 3

    private let layoutEngine = MeshLayoutEngine()
    /// Keep the whole mesh in view as peers come and go, until the user zooms or pans
    /// (Reset turns it back on).
    private var autoFit = true
    /// Full mesh always: Edge Studio's EXPANDED_RADIUS_SCALE.
    private let radiusScale: CGFloat = 1.75

    static let disappearKey = "peerDisappear"

    // MARK: Lifecycle

    override func didMove(to view: SKView) {
        super.didMove(to: view)
        PixelFont.register()
        backgroundColor = .clear
        addChild(cameraNode)
        camera = cameraNode
        connectionsLayer.zPosition = 0
        nodesLayer.zPosition = 10
        addChild(connectionsLayer)
        addChild(nodesLayer)
        let bg = MeshBackgroundLayer()
        bg.setup(in: self)
        bg.isEnabled = backgroundEffectsEnabled
        backgroundLayer = bg
        cameraNode.setScale(initialZoomLevel)
        lastActivityAt = CACurrentMediaTime()
        run(.repeatForever(.sequence([.wait(forDuration: 1), .run { [weak self] in self?.checkIdleFreeze() }])), withKey: "idle")
        isReady = true
    }

    private func noteActivity() {
        lastActivityAt = CACurrentMediaTime()
        if backgroundLayer?.isFrozen == true { backgroundLayer?.isFrozen = false }
    }

    private func checkIdleFreeze() {
        guard backgroundEffectsEnabled else { return }
        let freeze = CACurrentMediaTime() - lastActivityAt > idleFreezeDelay
        if freeze != (backgroundLayer?.isFrozen ?? false) { backgroundLayer?.isFrozen = freeze }
    }

    // MARK: Graph updates

    func updatePresenceGraph(local: MeshPeer, remotes: [MeshPeer]) {
        guard isReady else { return }
        noteActivity()
        localPeerKey = local.key
        let newKeys = Set([local.key] + remotes.map(\.key))
        for key in Set(peerNodes.keys).subtracting(newKeys) where key != Self.cloudNodeKey { removePeer(key) }
        updatePeer(local, isLocal: true)
        for p in remotes { updatePeer(p, isLocal: false) }

        // Only the local device's cloud link is knowable from presence.
        let hasCloud = local.isConnectedToServer
        var modelKeys = newKeys
        if hasCloud { modelKeys.insert(Self.cloudNodeKey) }
        currentModelPeerKeys = modelKeys
        if hasCloud, peerNodes[Self.cloudNodeKey] == nil {
            let node = MeshNode(peerKey: Self.cloudNodeKey, isLocal: false, displayName: MeshSearch.cloudName,
                                style: .pill(text: MeshSearch.cloudName, fill: SKColor(MeshColors.line(.cloud))))
            peerNodes[Self.cloudNodeKey] = node
            nodesLayer.addChild(node)
            animateAppearance(node)
        } else if !hasCloud, peerNodes[Self.cloudNodeKey] != nil {
            removePeer(Self.cloudNodeKey)
        }

        updateLines(local: local, remotes: remotes, hasCloud: hasCloud)

        let peerKeys = Set(peerNodes.keys), lineKeys = Set(lines.keys)
        if peerKeys != lastPeerKeys || lineKeys != lastLineKeys || layoutDirty {
            layoutDirty = false
            if isUserInteracting { needsLayoutAfterInteraction = true } else { recalculateLayout() }
            lastPeerKeys = peerKeys
            lastLineKeys = lineKeys
            refreshFocusAfterTopologyChange()
        }
    }

    static func style(for peer: MeshPeer, isLocal: Bool) -> MeshNode.Style {
        if peer.showsHero, let name = peer.heroName {
            return .hero(name: name, portraitID: peer.portraitID ?? 1)
        }
        let fill: SKColor = peer.isHost ? SKColor(Palette.gold)
            : isLocal ? SKColor(red: 0.04, green: 0.52, blue: 1.0, alpha: 1) : SKColor(red: 0.20, green: 0.62, blue: 0.35, alpha: 1)
        return .pill(text: peer.displayName(isLocal: isLocal), fill: fill)
    }

    private func updatePeer(_ peer: MeshPeer, isLocal: Bool) {
        let style = Self.style(for: peer, isLocal: isLocal)
        let name = peer.displayName(isLocal: isLocal)
        if let node = peerNodes[peer.key] {
            let oldSize = node.getSpriteSize()
            node.update(displayName: name, style: style)
            if node.getSpriteSize() != oldSize { layoutDirty = true } // a hero appeared: re-space the rings
            // Came back during its 0.3 s removal fade: cancel it so the peer stays.
            if node.action(forKey: Self.disappearKey) != nil {
                node.removeAction(forKey: Self.disappearKey)
                node.alpha = restingAlpha(forPeer: peer.key)
                node.setScale(1)
                if node.parent == nil { nodesLayer.addChild(node) }
                layoutDirty = true
            }
        } else {
            let node = MeshNode(peerKey: peer.key, isLocal: isLocal, displayName: name, style: style)
            peerNodes[peer.key] = node
            nodesLayer.addChild(node)
            animateAppearance(node)
        }
    }

    private func removePeer(_ key: String) {
        guard let node = peerNodes[key] else { return }
        let group = SKAction.group([.fadeOut(withDuration: 0.3), .scale(to: 0.5, duration: 0.3), .move(to: .zero, duration: 0.3)])
        group.timingMode = .easeIn
        node.run(.sequence([group, .removeFromParent(), .run { [weak self] in self?.peerNodes.removeValue(forKey: key) }]),
                 withKey: Self.disappearKey)
        for (id, line) in lines where line.fromPeerKey == key || line.toPeerKey == key {
            line.removeFromParent()
            lines.removeValue(forKey: id)
        }
    }

    private func updateLines(local: MeshPeer, remotes: [MeshPeer], hasCloud: Bool) {
        let edges = MeshEdges.aggregate(local: local, remotes: remotes)
        var expected = Set(edges.map(\.connectionID))
        let cloudID = "cloud_\(local.key)"
        if hasCloud { expected.insert(cloudID) }
        guard expected != Set(lines.keys) else { return } // unchanged: no flicker

        lines.values.forEach { $0.removeFromParent() }
        lines.removeAll()

        struct Info { let id: String; let from: String; let to: String; let type: MeshLinkType }
        var byPair: [String: [Info]] = [:]
        for e in edges { byPair[e.pairKey, default: []].append(Info(id: e.connectionID, from: e.from, to: e.to, type: e.type)) }
        if hasCloud {
            byPair[[Self.cloudNodeKey, local.key].sorted().joined(separator: "_"), default: []]
                .append(Info(id: cloudID, from: local.key, to: Self.cloudNodeKey, type: .cloud))
        }
        // Parallel transports between one pair are fanned out side by side.
        for (_, infos) in byPair.sorted(by: { $0.key < $1.key }) {
            let infos = infos.sorted { $0.type.rawValue < $1.type.rawValue }
            let base: CGFloat = 10
            for (i, c) in infos.enumerated() {
                guard let a = peerNodes[c.from], let b = peerNodes[c.to] else { continue }
                var offset: CGFloat = 0
                if infos.count == 2 { offset = i == 0 ? base : -base }
                if infos.count > 2 { offset = base - (base * 2 / CGFloat(infos.count - 1)) * CGFloat(i) }
                let p2p = c.from != local.key && c.to != local.key && c.type != .cloud
                let line = MeshLine(from: c.from, to: c.to, type: c.type, fromPos: a.position, toPos: b.position,
                                    offset: offset, arcOutward: p2p)
                lines[c.id] = line
                connectionsLayer.addChild(line)
                line.alpha = 0
                let fade = SKAction.fadeAlpha(to: restingAlpha(for: line), duration: 0.4)
                fade.timingMode = .easeInEaseOut
                line.run(fade, withKey: "lineDraw")
            }
        }
    }

    private func updateAllLinePaths() {
        for line in lines.values {
            guard let a = peerNodes[line.fromPeerKey], let b = peerNodes[line.toPeerKey] else { continue }
            line.updatePath(fromPos: a.position, toPos: b.position)
        }
    }

    private func updateLines(for node: MeshNode) {
        for line in lines.values where line.fromPeerKey == node.peerKey || line.toPeerKey == node.peerKey {
            guard let a = peerNodes[line.fromPeerKey], let b = peerNodes[line.toPeerKey] else { continue }
            line.updatePath(fromPos: a.position, toPos: b.position)
        }
    }

    // MARK: Layout

    private func footprints() -> [String: CGFloat] { peerNodes.mapValues { $0.getSpriteSize().width } }

    private func recalculateLayout() {
        guard let localKey = localPeerKey else { return }
        let result = layoutEngine.calculateLayout(
            localPeerKey: localKey,
            allPeers: Array(peerNodes.keys),
            connections: lines.values.map { .init(fromPeer: $0.fromPeerKey, toPeer: $0.toPeerKey) },
            radiusScale: radiusScale,
            peerFootprints: footprints()
        )
        let duration: TimeInterval = 0.5
        for (key, target) in result.positions {
            guard let node = peerNodes[key] else { continue }
            if focusedPeerKey != nil, focusNeighbourhood.contains(key) { continue } // focus owns these
            node.removeAction(forKey: "focusMove")
            let move = SKAction.move(to: target, duration: duration)
            move.timingMode = .easeInEaseOut
            node.run(move, withKey: "layoutMove")
        }
        if autoFit, focusedPeerKey == nil { fit(result.positions) }
        run(.customAction(withDuration: duration) { [weak self] _, _ in self?.updateAllLinePaths() }, withKey: "lineUpdate")
        run(.sequence([.wait(forDuration: duration + 0.1), .run { [weak self] in self?.updateAllLinePaths() }]), withKey: "lineFinal")
    }

    /// Scene units visible at camera scale 1 (the scene is a fixed 1000×800, aspect-fill).
    private func visibleSceneSize(_ viewSize: CGSize) -> CGSize {
        let s = max(viewSize.width / size.width, viewSize.height / size.height)
        guard s > 0, s.isFinite else { return viewSize }
        return CGSize(width: viewSize.width / s, height: viewSize.height / s)
    }

    /// Zoom so every node is on screen (never closer than 100%), centred on the local peer.
    private func fit(_ positions: [String: CGPoint]) {
        guard let view else { return }
        var maxX: CGFloat = 0, maxY: CGFloat = 0
        for (key, p) in positions {
            let s = peerNodes[key]?.getSpriteSize() ?? CGSize(width: 80, height: 80)
            maxX = max(maxX, abs(p.x) + s.width / 2)
            maxY = max(maxY, abs(p.y) + s.height / 2)
        }
        let visible = visibleSceneSize(view.bounds.size)
        guard maxX > 0, maxY > 0, visible.width > 0, visible.height > 0 else { return }
        let fit = max(maxX / max(1, visible.width / 2 - 24), maxY / max(1, visible.height / 2 - 24))
        let target = min(4, max(1, fit))
        let zoom = SKAction.group([.scale(to: target, duration: 0.4), .move(to: .zero, duration: 0.4)])
        zoom.timingMode = .easeInEaseOut
        cameraNode.run(zoom, withKey: "fit")
        onZoomChanged?(target)
    }

    /// Stop auto-fitting: the user took over the camera.
    private func userMovedCamera() {
        autoFit = false
        cameraNode.removeAction(forKey: "fit")
    }

    // MARK: Animations and alpha

    private func animateAppearance(_ node: MeshNode) {
        node.alpha = 0
        node.setScale(0.5)
        node.position = .zero
        let fade = SKAction.fadeAlpha(to: restingAlpha(forPeer: node.peerKey), duration: 0.4)
        fade.timingMode = .easeOut
        let scale = SKAction.scale(to: 1, duration: 0.4)
        scale.timingMode = .easeOut
        // Separate keys: a dim pass replaces the fade but must leave the scale-up running.
        node.run(fade, withKey: "appearFade")
        node.run(scale, withKey: "appearScale")
    }

    /// Focus beats search; both dim everything outside their set.
    func restingAlpha(for line: MeshLine) -> CGFloat {
        if let f = focusedPeerKey {
            return line.fromPeerKey == f || line.toPeerKey == f ? 1 : MeshFocusPlanner.contextLineAlpha
        }
        if let m = searchMatchKeys {
            return m.contains(line.fromPeerKey) || m.contains(line.toPeerKey) ? 1 : searchDimAlpha
        }
        return 1
    }

    func restingAlpha(forPeer key: String) -> CGFloat {
        if focusedPeerKey != nil { return focusNeighbourhood.contains(key) ? 1 : MeshFocusPlanner.contextPeerAlpha }
        if let m = searchMatchKeys { return m.contains(key) ? 1 : searchDimPeerAlpha }
        return 1
    }

    private func reapplyRestingAlpha(duration: TimeInterval? = nil) {
        let d = duration ?? fadeDuration
        for line in lines.values {
            line.removeAction(forKey: "lineDraw")
            line.run(.fadeAlpha(to: restingAlpha(for: line), duration: d), withKey: "focusFade")
        }
        for (key, node) in peerNodes where node.action(forKey: Self.disappearKey) == nil {
            node.removeAction(forKey: "appearFade")
            node.run(.fadeAlpha(to: restingAlpha(forPeer: key), duration: d), withKey: "focusFade")
        }
    }

    /// nil = no search; an empty set = a query with no hits (dims everything).
    func setSearchMatches(_ keys: Set<String>?) {
        guard keys != searchMatchKeys else { return }
        searchMatchKeys = keys
        guard focusedPeerKey == nil else { return }
        reapplyRestingAlpha()
    }

    private func refreshFocusAfterTopologyChange() {
        guard let f = focusedPeerKey else { return }
        if currentModelPeerKeys.contains(f) { enterFocusMode(f) } else { clearFocusMode(restoreLayout: false) }
    }

    // MARK: Focus

    func handlePeerTap(_ node: MeshNode) {
        let key = node.peerKey
        guard currentModelPeerKeys.contains(key) else { return } // a dying node
        if focusedPeerKey != nil {
            onPeerDetailRequested?(key) // in focus, a tap means "show me this peer"
            return
        }
        guard key != localPeerKey else {
            // The local peer is never focusable; show its card instead.
            onPeerDetailRequested?(key)
            return
        }
        enterFocusMode(key)
    }

    private func handleCanvasTap() {
        if hasOpenDetailCard, let dismiss = onDetailDismissRequested {
            dismiss()
            return
        }
        if focusedPeerKey != nil { clearFocusMode() }
    }

    func canFocusPeer(_ key: String) -> Bool {
        peerNodes[key] != nil && key != localPeerKey && currentModelPeerKeys.contains(key)
    }

    private func enterFocusMode(_ key: String) {
        guard canFocusPeer(key), let focused = peerNodes[key] else { return }
        let edges = lines.map { MeshEdge(connectionID: $0.key, pairKey: "", from: $0.value.fromPeerKey, to: $0.value.toPeerKey, type: $0.value.type) }
        let neighbours = MeshFocusPlanner.neighbourKeys(of: key, edges: edges)
        let focusKeys = [key] + neighbours
        let layout = layoutEngine.calculateLayout(
            localPeerKey: key, allPeers: focusKeys,
            connections: edges.filter { $0.from == key || $0.to == key }.map { .init(fromPeer: $0.from, toPeer: $0.to) },
            radiusScale: 1, peerFootprints: footprints()
        )
        focusedPeerKey = key
        focusNeighbourhood = Set(focusKeys)
        for (k, target) in layout.positions {
            guard let node = peerNodes[k] else { continue }
            node.removeAction(forKey: "layoutMove")
            let move = SKAction.move(to: target, duration: focusDuration)
            move.timingMode = .easeInEaseOut
            node.run(move, withKey: "focusMove")
        }
        run(.customAction(withDuration: focusDuration) { [weak self] _, _ in self?.updateAllLinePaths() }, withKey: "focusLines")
        reapplyRestingAlpha(duration: focusDuration)

        if preFocusScale == nil {
            preFocusScale = cameraNode.xScale
            preFocusPosition = cameraNode.position
        }
        let fit = MeshFocusPlanner.fitScale(layoutRadius: layout.ringRadii.values.max() ?? 0,
                                            maxNodeWidth: peerNodes.values.map { $0.getSpriteSize().width }.max() ?? 80,
                                            viewSize: visibleSceneSize(view?.bounds.size ?? .zero), padding: 88)
        let target = MeshFocusPlanner.focusCameraScale(fitScale: fit, currentScale: cameraNode.xScale)
        let zoom = SKAction.group([.scale(to: target, duration: focusDuration), .move(to: .zero, duration: focusDuration)])
        zoom.timingMode = .easeInEaseOut
        cameraNode.run(zoom, withKey: "focusZoom")
        onZoomChanged?(target)
        onFocusChanged?(key, focused.displayName)
    }

    private func clearFocusMode(restoreLayout: Bool = true) {
        guard focusedPeerKey != nil else {
            onFocusChanged?(nil, nil)
            return
        }
        focusedPeerKey = nil
        focusNeighbourhood = []
        reapplyRestingAlpha()
        let scale = preFocusScale ?? 1, position = preFocusPosition ?? .zero
        preFocusScale = nil
        preFocusPosition = nil
        cameraNode.removeAction(forKey: "focusZoom")
        let restore = SKAction.group([.scale(to: scale, duration: focusDuration), .move(to: position, duration: focusDuration)])
        restore.timingMode = .easeInEaseOut
        cameraNode.run(restore, withKey: "focusZoom")
        onZoomChanged?(scale)
        onFocusChanged?(nil, nil)
        if restoreLayout { recalculateLayout() }
    }

    func exitFocusMode() { clearFocusMode() }

    /// Focus a peer as tapping it would (search results, the card's "Focus this peer").
    /// Re-picking the focused peer toggles focus off; switching keeps the pre-focus camera.
    func focusPeer(_ key: String) {
        guard isReady else { return }
        if focusedPeerKey == key {
            clearFocusMode()
            return
        }
        guard canFocusPeer(key) else { return }
        if focusedPeerKey != nil {
            let s = preFocusScale, p = preFocusPosition
            clearFocusMode()
            preFocusScale = s
            preFocusPosition = p
        }
        enterFocusMode(key)
    }

    // MARK: Camera

    func resetCameraAndRelayout() {
        if focusedPeerKey != nil {
            cameraNode.run(.group([.scale(to: 1, duration: 0.3), .move(to: .zero, duration: 0.3)]), withKey: "focusZoom")
            onZoomChanged?(1)
            return
        }
        autoFit = true
        recalculateLayout()
    }

    func setZoom(_ scale: CGFloat) {
        userMovedCamera()
        cameraNode.setScale(scale)
    }

    func adjustZoom(by pinch: CGFloat) {
        noteActivity()
        userMovedCamera()
        applyZoom(cameraNode.xScale / pinch)
    }

    /// Set the camera scale at once (clamped to 0.5…4 = 200%…25%). Continuous gestures call this
    /// per event; an animation per event would be cut short by the next one and feel jerky.
    private func applyZoom(_ scale: CGFloat) {
        let s = max(0.5, min(4, scale))
        cameraNode.removeAction(forKey: "pinchZoom")
        cameraNode.removeAction(forKey: "scrollZoom")
        cameraNode.setScale(s)
        onZoomChanged?(s)
    }

    // MARK: Input

    private func meshNode(at location: CGPoint) -> MeshNode? {
        for n in nodes(at: location) {
            var cur: SKNode? = n
            while let c = cur {
                if let m = c as? MeshNode { return m }
                cur = c.parent
            }
        }
        return nil
    }

    private func pointerBegan(at location: CGPoint) {
        noteActivity()
        isUserInteracting = true
        pointerDown = location
        didDrag = false
        if let node = meshNode(at: location) {
            selectedNode = node
            isDraggingNode = true
        } else {
            isPanning = true
        }
    }

    private func pointerMoved(to location: CGPoint, panDelta: CGPoint) {
        noteActivity()
        if hypot(location.x - pointerDown.x, location.y - pointerDown.y) > tapThreshold { didDrag = true }
        if isDraggingNode, let node = selectedNode {
            node.removeAction(forKey: "layoutMove")
            node.removeAction(forKey: "focusMove")
            node.position = location
            updateLines(for: node)
        } else if isPanning {
            userMovedCamera()
            cameraNode.position.x -= panDelta.x
            cameraNode.position.y -= panDelta.y
        }
    }

    private func pointerEnded() {
        if !didDrag {
            if let node = selectedNode { handlePeerTap(node) } else { handleCanvasTap() }
        }
        endInteraction()
    }

    private func endInteraction() {
        selectedNode = nil
        isDraggingNode = false
        isPanning = false
        isUserInteracting = false
        didDrag = false
        if needsLayoutAfterInteraction {
            needsLayoutAfterInteraction = false
            recalculateLayout()
        }
    }

    #if os(macOS)
    override func mouseDown(with event: NSEvent) { pointerBegan(at: event.location(in: self)) }

    override func mouseDragged(with event: NSEvent) {
        // Event deltas are in view points; the camera moves in scene units.
        let s = cameraNode.xScale * (size.width / max(1, view?.bounds.width ?? size.width))
        pointerMoved(to: event.location(in: self), panDelta: CGPoint(x: event.deltaX * s, y: -event.deltaY * s))
    }

    override func mouseUp(with event: NSEvent) { pointerEnded() }

    override func mouseMoved(with event: NSEvent) {
        if let node = meshNode(at: event.location(in: self)) {
            if hoveredNode !== node {
                hoveredNode?.setHighlighted(false)
                hoveredNode = node
                node.setHighlighted(true)
                NSCursor.pointingHand.set()
            }
        } else if let h = hoveredNode {
            h.setHighlighted(false)
            hoveredNode = nil
            NSCursor.arrow.set()
        }
    }

    override func mouseExited(with event: NSEvent) {
        hoveredNode?.setHighlighted(false)
        hoveredNode = nil
        NSCursor.arrow.set()
    }

    /// Two-finger scroll / mouse wheel zooms (scroll up = zoom out, as in Edge Studio). Applied
    /// directly and in proportion to the delta, so a trackpad feels smooth; events with no
    /// vertical movement (gesture begin/end, sideways scrolls) are ignored.
    override func scrollWheel(with event: NSEvent) {
        let dy = event.scrollingDeltaY
        guard dy != 0 else { return }
        noteActivity()
        userMovedCamera()
        let step = event.hasPreciseScrollingDeltas ? dy * 0.01 : (dy > 0 ? 0.08 : -0.08)
        applyZoom(cameraNode.xScale * exp(step))
    }

    /// Trackpad pinch: spread = zoom in, pinch = zoom out.
    override func magnify(with event: NSEvent) {
        guard event.magnification != 0 else { return }
        noteActivity()
        userMovedCamera()
        applyZoom(cameraNode.xScale / max(0.2, 1 + event.magnification))
    }

    override func didChangeSize(_ oldSize: CGSize) {
        super.didChangeSize(oldSize)
        guard let view else { return }
        for area in view.trackingAreas { view.removeTrackingArea(area) }
        view.addTrackingArea(NSTrackingArea(rect: view.bounds, options: [.activeInActiveApp, .mouseMoved, .mouseEnteredAndExited, .inVisibleRect],
                                            owner: view, userInfo: nil))
    }
    #else
    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let t = touches.first, (event?.allTouches?.count ?? 1) == 1 else { return }
        pointerBegan(at: t.location(in: self))
    }

    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let t = touches.first else { return }
        if (event?.allTouches?.count ?? 1) > 1 { // pinching: stop dragging/panning
            isDraggingNode = false
            isPanning = false
            didDrag = true
            return
        }
        let loc = t.location(in: self), prev = t.previousLocation(in: self)
        pointerMoved(to: loc, panDelta: CGPoint(x: loc.x - prev.x, y: loc.y - prev.y))
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) { pointerEnded() }
    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) { endInteraction() }
    #endif
}
